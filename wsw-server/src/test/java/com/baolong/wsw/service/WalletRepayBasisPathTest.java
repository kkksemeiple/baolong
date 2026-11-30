package com.baolong.wsw.service;

import com.baolong.wsw.common.BizException;
import com.baolong.wsw.entity.WalletAccount;
import com.baolong.wsw.entity.WalletTransaction;
import com.baolong.wsw.enums.TransType;
import com.baolong.wsw.mapper.WalletAccountMapper;
import com.baolong.wsw.mapper.WalletTransactionMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 白盒测试：基本路径测试法（Basis Path Testing）——偿还欠款。
 *
 * <p>{@code repayDebt} 是「违约金欠款」闭环的最后一环：违约金把差额挂成欠款后，
 * 用户只能靠这里把欠款还掉、解除接单限制。它有三条出口（正常返回、余额不足、并发冲突），
 * 每一条都对应一个真实的钱的状态，所以是账务模块里最值得逐路径验证的方法。
 *
 * <h3>一、控制流图</h3>
 * <pre>
 *   requireAccount(userId)                     账户不存在直接抛错（不计入本方法判定）
 *         │
 *   ① debt == null ? ────────T──────▶ debt = 0
 *         │F                              │
 *         └──▶ debt = account.debt        │
 *                     │                   │
 *   ② debt &lt;= 0 ? ─────T─────────────────┴──▶ return 0
 *         │F
 *   ③ available == null ? ──T──▶ available = 0
 *         │F                              │
 *         └──▶ available = account.available
 *                     │
 *   ④ requested &lt;= 0 ? ──T──▶ target = debt
 *         │F
 *         └──▶ target = min(requested, debt)
 *                     │
 *              pay = min(target, available)
 *                     │
 *   ⑤ pay &lt;= 0 ? ────────T──────────────▶ throw「可用余额不足」
 *         │F
 *   ⑥ repayDebt() 影响行数 == 0 ? ──T────▶ throw「余额或欠款已变化」
 *         │F
 *         record(REPAY, amount = 0)      ← 关键：还款不改变 available − debt
 *                     │
 *   ⑦ clearDebtDue() 影响行数 == 0 ? ─T──▶ 打日志（没还清，保留期限）
 *         │F
 *         └──▶ return pay
 *
 *   判定节点 V = 7，V(G) = V + 1 = 8
 * </pre>
 *
 * <h3>二、基本路径集</h3>
 * <pre>
 *   RP-01  ①T ②T                        debt 为 null，等同无欠款，返回 0
 *   RP-02  ①F ②T                        debt = 0，返回 0
 *   RP-03  ②F ③T ④T ⑤T                 available 为 null 且 requested = 0，pay = 0，抛余额不足
 *   RP-04  ②F ③F ④F ⑤T                 available = 0，pay = 0，抛余额不足
 *   RP-05  ⑤F ⑥T                       条件 UPDATE 影响 0 行，抛并发冲突
 *   RP-06  ⑥F ⑦T                        未还清，clearDebtDue 影响 0 行，保留期限后返回
 *   RP-07  ⑥F ⑦F                        还清并解除期限，返回实还金额
 *   RP-08  ④T ⑤F ⑥F ⑦F                 requested = 0 表示全额还款，返回全部欠款
 * </pre>
 *
 * <p>八条路径覆盖全部 14 条分支边（七个判定的真、假各至少一次），满足基本路径覆盖。
 *
 * <h3>三、为什么还款流水记 0</h3>
 * <p>还款让 available 和 debt 同额减少，{@code available − debt} 的净变化是 0，
 * 而流水之和必须等于这个净变化，所以只能记 0；还款金额写在 remark 里留痕。
 * 如果记成 {@code -pay}，账户会立刻凭空少一笔钱，对账必然失败。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("白盒-基本路径：WalletService 偿还欠款")
class WalletRepayBasisPathTest {

    private static final Long USER_ID = 7L;

    @Mock
    private WalletAccountMapper accountMapper;

    @Mock
    private WalletTransactionMapper txMapper;

    @Mock
    private ConfigService configService;

    @InjectMocks
    private WalletService walletService;

    private WalletAccount account(Long available, Long debt) {
        WalletAccount account = new WalletAccount();
        account.setId(20L);
        account.setUserId(USER_ID);
        account.setAvailable(available);
        account.setDebt(debt);
        account.setFrozen(0L);
        account.setVersion(1);
        return account;
    }

    private WalletTransaction capturedTx() {
        ArgumentCaptor<WalletTransaction> captor = ArgumentCaptor.forClass(WalletTransaction.class);
        verify(txMapper).insert(captor.capture());
        return captor.getValue();
    }

    @Test
    @DisplayName("RP-01 路径①T②T：debt 为 null，视为无欠款，返回 0 且不写流水")
    void nullDebtReturnsZero() {
        when(accountMapper.selectOne(any())).thenReturn(account(100L, null));

        long paid = walletService.repayDebt(USER_ID, 0);

        assertEquals(0L, paid);
        verify(accountMapper, never()).repayDebt(anyLong(), anyLong());
        verify(txMapper, never()).insert(any(WalletTransaction.class));
    }

    @Test
    @DisplayName("RP-02 路径①F②T：debt 为 0，返回 0 且不写流水")
    void zeroDebtReturnsZero() {
        when(accountMapper.selectOne(any())).thenReturn(account(100L, 0L));

        long paid = walletService.repayDebt(USER_ID, 50);

        assertEquals(0L, paid);
        verify(accountMapper, never()).repayDebt(anyLong(), anyLong());
        verify(txMapper, never()).insert(any(WalletTransaction.class));
    }

    @Test
    @DisplayName("RP-03 路径②F③T④T⑤T：available 为 null 且请求全额还款，pay=0，抛余额不足")
    void nullAvailableTreatedAsZero() {
        when(accountMapper.selectOne(any())).thenReturn(account(null, 20L));

        BizException ex = assertThrows(BizException.class, () -> walletService.repayDebt(USER_ID, 0));

        assertTrue(ex.getMessage().contains("可用余额不足"), "实际提示：" + ex.getMessage());
        verify(accountMapper, never()).repayDebt(anyLong(), anyLong());
    }

    @Test
    @DisplayName("RP-04 路径②F③F④F⑤T：available=0、请求还 10，pay=0，抛余额不足")
    void zeroAvailableRejectsPartialRepay() {
        when(accountMapper.selectOne(any())).thenReturn(account(0L, 20L));

        BizException ex = assertThrows(BizException.class, () -> walletService.repayDebt(USER_ID, 10));

        assertTrue(ex.getMessage().contains("可用余额不足"), "实际提示：" + ex.getMessage());
        verify(accountMapper, never()).repayDebt(anyLong(), anyLong());
    }

    @Test
    @DisplayName("RP-05 路径⑤F⑥T：条件 UPDATE 影响 0 行（并发被抢先），抛冲突且不写流水")
    void concurrentChangeThrowsConflict() {
        when(accountMapper.selectOne(any())).thenReturn(account(50L, 20L));
        when(accountMapper.repayDebt(USER_ID, 10L)).thenReturn(0);

        BizException ex = assertThrows(BizException.class, () -> walletService.repayDebt(USER_ID, 10));

        assertTrue(ex.getMessage().contains("余额或欠款已变化"), "实际提示：" + ex.getMessage());
        // 关键：扣款没成功就绝不能留流水，否则账面上会多出一笔不存在的还款
        verify(txMapper, never()).insert(any(WalletTransaction.class));
    }

    @Test
    @DisplayName("RP-06 路径⑥F⑦T：还了 10 但没还清，clearDebtDue 影响 0 行，保留补齐期限")
    void partialRepayKeepsDueDate() {
        when(accountMapper.selectOne(any()))
                .thenReturn(account(50L, 20L))
                .thenReturn(account(40L, 10L));
        when(accountMapper.repayDebt(USER_ID, 10L)).thenReturn(1);
        when(accountMapper.clearDebtDue(USER_ID)).thenReturn(0);

        long paid = walletService.repayDebt(USER_ID, 10);

        assertEquals(10L, paid);
        WalletTransaction tx = capturedTx();
        assertEquals(0L, tx.getAmount(), "还款让 available 与 debt 同额减少，净变化为 0，流水必须记 0");
        assertEquals(TransType.REPAY.name(), tx.getTransType());
        assertNull(tx.getIdemKey(), "还款不参与业务幂等，幂等键必须留空，否则同类还款只能做一次");
        assertTrue(tx.getRemark().contains("10"), "实还金额要留在备注里，否则用户看不出还了多少");
        verify(accountMapper).clearDebtDue(USER_ID);
    }

    @Test
    @DisplayName("RP-07 路径⑥F⑦F：还清欠款并解除接单限制，返回实还金额")
    void fullRepayClearsDueDate() {
        when(accountMapper.selectOne(any()))
                .thenReturn(account(50L, 10L))
                .thenReturn(account(40L, 0L));
        when(accountMapper.repayDebt(USER_ID, 10L)).thenReturn(1);
        when(accountMapper.clearDebtDue(USER_ID)).thenReturn(1);

        long paid = walletService.repayDebt(USER_ID, 10);

        assertEquals(10L, paid);
        assertEquals(0L, capturedTx().getAmount());
        verify(accountMapper).repayDebt(USER_ID, 10L);
    }

    @Test
    @DisplayName("RP-08 路径④T⑤F⑥F⑦F：requested=0 表示全额还清，pay 取整个欠款")
    void zeroRequestMeansPayAll() {
        when(accountMapper.selectOne(any()))
                .thenReturn(account(100L, 20L))
                .thenReturn(account(80L, 0L));
        when(accountMapper.repayDebt(USER_ID, 20L)).thenReturn(1);
        when(accountMapper.clearDebtDue(USER_ID)).thenReturn(1);

        long paid = walletService.repayDebt(USER_ID, 0);

        assertEquals(20L, paid, "requested<=0 是「能还多少还多少」的约定，不是「不还」");
        verify(accountMapper).repayDebt(USER_ID, 20L);
    }
}
