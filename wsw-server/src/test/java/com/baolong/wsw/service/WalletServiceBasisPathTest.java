package com.baolong.wsw.service;

import com.baolong.wsw.common.BizException;
import com.baolong.wsw.entity.WalletAccount;
import com.baolong.wsw.entity.WalletTransaction;
import com.baolong.wsw.enums.BizType;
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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 白盒测试：基本路径测试法（Basis Path Testing）。
 *
 * <p>被测对象是账务的两个入口：{@code freeze}（冻结报酬）和 {@code penalty}（违约金扣罚）。
 * 这两个方法决定了「钱什么时候离开可用余额」，是账务恒等式的起点，属于核心代码。
 *
 * <h3>一、freeze 的控制流与环形复杂度</h3>
 * <pre>
 *   ① amount &lt;= 0 ?  ──T──▶ throw
 *        │F
 *   ② alreadyRecorded ? ──T──▶ return（幂等，重复调用不重复冻结）
 *        │F
 *   ③ freeze() 影响行数 == 0 ? ──T──▶ throw（可用余额不足）
 *        │F
 *   ④ record() 写流水 ──▶ 结束
 *
 *   判定节点 V = 3，V(G) = V + 1 = 4
 *   基本路径集：P1(①T)  P2(①F②T)  P3(①F②F③T)  P4(①F②F③F)
 * </pre>
 *
 * <h3>二、penalty 的控制流与环形复杂度</h3>
 * <pre>
 *   ① amount &lt;= 0 ?      ──T──▶ return
 *        │F
 *   ② alreadyRecorded ?  ──T──▶ return
 *        │F
 *   ③ available == null ? ──T──▶ available = 0
 *        │                      │
 *        └──────────┬───────────┘
 *                   ▼
 *   ④ available &lt; amount ? ──T──▶ 打日志（差额将挂成欠款）
 *        │F
 *   ⑤ chargeOff() 扣款 ──▶ record() 写流水 ──▶ 结束
 *
 *   判定节点 V = 4，V(G) = V + 1 = 5
 *   基本路径集：P1(①T)  P2(①F②T)  P3(①F②F③T④T)  P4(①F②F③F④T)  P5(①F②F③F④F)
 * </pre>
 *
 * <p>说明：这里对 Mapper 使用 Mockito 打桩，只验证「服务层的控制流与调用顺序」，
 * 不验证 SQL 本身的原子性——后者由 {@code WalletAccountMapper} 上的条件 UPDATE 保证，
 * 需要真库才能测，属于集成测试的范围，不在基本路径测试的讨论内。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("白盒-基本路径：WalletService 冻结与违约金")
class WalletServiceBasisPathTest {

    private static final Long USER_ID = 1L;

    @Mock
    private WalletAccountMapper accountMapper;

    @Mock
    private WalletTransactionMapper txMapper;

    @Mock
    private ConfigService configService;

    @InjectMocks
    private WalletService walletService;

    private WalletAccount account(long available, long frozen) {
        WalletAccount account = new WalletAccount();
        account.setId(10L);
        account.setUserId(USER_ID);
        account.setAvailable(available);
        account.setFrozen(frozen);
        account.setDebt(0L);
        account.setVersion(0);
        return account;
    }

    private WalletTransaction capturedTx() {
        ArgumentCaptor<WalletTransaction> captor = ArgumentCaptor.forClass(WalletTransaction.class);
        verify(txMapper).insert(captor.capture());
        return captor.getValue();
    }

    // ================================================================ freeze
    // V(G) = 4，4 条基本路径

    @Test
    @DisplayName("FP-01 路径①T：金额为 0，直接拒绝，不碰数据库")
    void freezeRejectsNonPositiveAmount() {
        BizException ex = assertThrows(BizException.class,
                () -> walletService.freeze(USER_ID, 0, BizType.TASK, 100L, "发布任务", null, null));

        assertTrue(ex.getMessage().contains("冻结金额必须大于 0"), "实际提示：" + ex.getMessage());
        verifyNoInteractions(accountMapper, txMapper);
    }

    @Test
    @DisplayName("FP-02 路径①F②T：同一业务已记过账，幂等返回，不重复冻结")
    void freezeIsIdempotentWhenAlreadyRecorded() {
        when(txMapper.selectCount(any())).thenReturn(1L);

        walletService.freeze(USER_ID, 50, BizType.TASK, 100L, "发布任务", "TASK", 100L);

        verify(accountMapper, never()).freeze(anyLong(), anyLong());
        verify(txMapper, never()).insert(any(WalletTransaction.class));
    }

    @Test
    @DisplayName("FP-03 路径①F②F③T：可用余额不足，原子 UPDATE 影响 0 行，抛错且不写流水")
    void freezeFailsWhenAvailableNotEnough() {
        when(txMapper.selectCount(any())).thenReturn(0L);
        when(accountMapper.freeze(USER_ID, 50L)).thenReturn(0);

        BizException ex = assertThrows(BizException.class,
                () -> walletService.freeze(USER_ID, 50, BizType.TASK, 100L, "发布任务", "TASK", 100L));

        assertTrue(ex.getMessage().contains("可用余额不足"), "实际提示：" + ex.getMessage());
        // 关键：冻结失败时绝不能留下一条 -50 的流水，否则账面对不上
        verify(txMapper, never()).insert(any(WalletTransaction.class));
    }

    @Test
    @DisplayName("FP-04 路径①F②F③F：冻结成功，流水记 -50，并带幂等键")
    void freezeSucceedsAndWritesNegativeTransaction() {
        when(txMapper.selectCount(any())).thenReturn(0L);
        when(accountMapper.freeze(USER_ID, 50L)).thenReturn(1);
        when(accountMapper.selectOne(any())).thenReturn(account(150L, 50L));

        walletService.freeze(USER_ID, 50, BizType.TASK, 100L, "发布任务", "TASK", 100L);

        WalletTransaction tx = capturedTx();
        assertEquals(-50L, tx.getAmount(), "冻结必须记负数：可用余额减少");
        assertEquals(TransType.FREEZE.name(), tx.getTransType());
        assertEquals("FREEZE:TASK:100:1", tx.getIdemKey(), "幂等键格式必须与 alreadyRecorded 一致");
        assertEquals(150L, tx.getBalanceAfter(), "流水要记下变动后的余额，便于用户核对");
    }

    // ================================================================ penalty
    // V(G) = 5，5 条基本路径

    @Test
    @DisplayName("PN-01 路径①T：扣罚金额为 0，直接返回，不碰数据库")
    void penaltyRejectsNonPositiveAmount() {
        walletService.penalty(USER_ID, 0, BizType.TASK, 100L, "违约扣罚", null, null);

        verifyNoInteractions(accountMapper, txMapper);
    }

    @Test
    @DisplayName("PN-02 路径①F②T：同一违约已扣过，幂等返回")
    void penaltyIsIdempotentWhenAlreadyRecorded() {
        when(txMapper.selectCount(any())).thenReturn(1L);

        walletService.penalty(USER_ID, 20, BizType.TASK, 100L, "违约扣罚", "TASK", 100L);

        verify(accountMapper, never()).chargeOff(anyLong(), anyLong());
        verify(txMapper, never()).insert(any(WalletTransaction.class));
    }

    @Test
    @DisplayName("PN-03 路径①F②F③T④T：可用余额为 null，按 0 处理，全额挂欠款")
    void penaltyTreatsNullAvailableAsZero() {
        WalletAccount account = account(0L, 0L);
        account.setAvailable(null);
        when(txMapper.selectCount(any())).thenReturn(0L);
        when(accountMapper.selectOne(any())).thenReturn(account);

        walletService.penalty(USER_ID, 20, BizType.TASK, 100L, "违约扣罚", "TASK", 100L);

        verify(accountMapper).chargeOff(USER_ID, 20L);
        assertEquals(-20L, capturedTx().getAmount(), "扣罚流水记全额负数，差额由 chargeOff 转成欠款");
    }

    @Test
    @DisplayName("PN-04 路径①F②F③F④T：可用 5 小于应扣 20，部分扣款，差额挂欠款")
    void penaltyPartiallyCoveredByBalance() {
        when(txMapper.selectCount(any())).thenReturn(0L);
        when(accountMapper.selectOne(any())).thenReturn(account(5L, 0L));

        walletService.penalty(USER_ID, 20, BizType.TASK, 100L, "违约扣罚", "TASK", 100L);

        verify(accountMapper).chargeOff(USER_ID, 20L);
        // 流水仍记 -20：等式 available - debt 的变化量就是 -20，
        // 与「扣 5 + 欠 15」等价，所以流水不能只记 -5
        assertEquals(-20L, capturedTx().getAmount());
    }

    @Test
    @DisplayName("PN-05 路径①F②F③F④F：可用 50 足够扣 20，不进欠款分支")
    void penaltyFullyCoveredByBalance() {
        when(txMapper.selectCount(any())).thenReturn(0L);
        when(accountMapper.selectOne(any())).thenReturn(account(50L, 0L));

        walletService.penalty(USER_ID, 20, BizType.TASK, 100L, "违约扣罚", "TASK", 100L);

        // 与 PN-04 的外部可见行为相同：都是「扣款成功 + 流水 -20」。
        // 两者的唯一差别是 ④ 分支走真还是走假（走真才打那条差额日志）。
        // 日志无法被断言，所以这两条用例靠「分支被执行」来证明路径覆盖，
        // 靠「流水金额恒为 -20」来证明两条路径的记账口径一致。
        verify(accountMapper).chargeOff(USER_ID, 20L);
        assertEquals(-20L, capturedTx().getAmount());
    }
}
