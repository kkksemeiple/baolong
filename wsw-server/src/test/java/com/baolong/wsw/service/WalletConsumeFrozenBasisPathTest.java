package com.baolong.wsw.service;

import com.baolong.wsw.common.BizException;
import com.baolong.wsw.entity.WalletTransaction;
import com.baolong.wsw.mapper.WalletAccountMapper;
import com.baolong.wsw.mapper.WalletTransactionMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * 白盒测试：基本路径测试法（Basis Path Testing）——结算时扣除委托方冻结额。
 *
 * <p>{@code consumeFrozen} 是「任务结算」里委托方那一侧的动作：钱在发布任务时就被冻结了，
 * 结算时只把冻结额扣掉，可用余额不再变化。它本身不写流水——委托方的流水在 FREEZE 时就记过了。
 *
 * <h3>一、控制流图</h3>
 * <pre>
 *   ① amount &lt;= 0 ? ──T──▶ return（无事可做）
 *        │F
 *   ② consumeFrozen() 影响行数 == 0 ? ──T──▶ throw「冻结余额不足，无法完成结算」
 *        │F
 *        └──▶ 正常返回（不写流水）
 *
 *   判定节点 V = 2，V(G) = V + 1 = 3
 * </pre>
 *
 * <h3>二、基本路径集</h3>
 * <pre>
 *   CF-01  ①T        金额非正，直接返回，不触库
 *   CF-02  ①F ②T     冻结额不足，抛冲突（调用方随后必须回滚，不能继续打款）
 *   CF-03  ①F ②F     扣减成功，且不写流水
 * </pre>
 *
 * <p><b>为什么 ②T 必须抛异常而不是打日志</b>：以前这里只 log.warn 就返回，调用方接着给接单方
 * {@code income(amount)}，等于委托方没扣钱、接单方却收了钱 —— 凭空印钱。
 * 这条断言就是防止有人把 {@code throw} 改回 {@code log}。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("白盒-基本路径：WalletService 结算扣冻结")
class WalletConsumeFrozenBasisPathTest {

    private static final Long USER_ID = 3L;

    @Mock
    private WalletAccountMapper accountMapper;

    @Mock
    private WalletTransactionMapper txMapper;

    @Mock
    private ConfigService configService;

    @InjectMocks
    private WalletService walletService;

    @Test
    @DisplayName("CF-01 路径①T：金额非正，直接返回，不触发任何 SQL")
    void nonPositiveAmountIsNoop() {
        walletService.consumeFrozen(USER_ID, 0);
        walletService.consumeFrozen(USER_ID, -5);

        verifyNoInteractions(accountMapper, txMapper);
    }

    @Test
    @DisplayName("CF-02 路径①F②T：冻结额不足，必须抛异常让事务回滚")
    void insufficientFrozenThrows() {
        when(accountMapper.consumeFrozen(USER_ID, 30L)).thenReturn(0);

        BizException ex = assertThrows(BizException.class, () -> walletService.consumeFrozen(USER_ID, 30));

        assertTrue(ex.getMessage().contains("冻结余额不足"), "实际提示：" + ex.getMessage());
        verify(txMapper, never()).insert(any(WalletTransaction.class));
    }

    @Test
    @DisplayName("CF-03 路径①F②F：扣减成功，委托方这一侧不再写流水")
    void successWritesNoTransaction() {
        when(accountMapper.consumeFrozen(USER_ID, 30L)).thenReturn(1);

        walletService.consumeFrozen(USER_ID, 30);

        verify(accountMapper).consumeFrozen(USER_ID, 30L);
        // 委托方的钱在 freeze 时就记了 -30，这里再记一笔就是重复扣减
        verify(txMapper, never()).insert(any(WalletTransaction.class));
        verifyNoMoreInteractions(accountMapper);
    }
}
