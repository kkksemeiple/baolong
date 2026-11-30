package com.baolong.wsw.service;

import com.baolong.wsw.entity.User;
import com.baolong.wsw.entity.UserCredit;
import com.baolong.wsw.enums.CreditLevel;
import com.baolong.wsw.enums.UserStatus;
import com.baolong.wsw.mapper.CreditMapper;
import com.baolong.wsw.mapper.UserCreditMapper;
import com.baolong.wsw.mapper.UserMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 白盒测试：基本路径测试法（Basis Path Testing）——信誉重算与接单权限联动。
 *
 * <p>{@code CreditService.refresh} 干三件事：取 90 天窗口的统计量 → 交给
 * {@link com.baolong.wsw.algorithm.CreditCalculator} 算分 → 落库并同步 {@code user.status}。
 * 前两件是纯计算，第三件会直接改变「这个人还能不能接单」，所以路径必须逐条验证。
 *
 * <h3>一、控制流图</h3>
 * <pre>
 *   ① userId == null ? ──T──▶ return null
 *        │F
 *   取窗口配置、聚合统计、算分（无分支）
 *        │
 *   ② if (create)  ──T──▶ insert(user_credit)
 *        │F
 *        └──▶ updateById(user_credit)
 *                     │
 *                     ▼
 *   ③ user == null ? ──T──▶ return（只落库，不动账号状态）
 *        │F
 *   ④ status == BANNED ? ──T──▶ return（封禁是管理员行为，不因分数自动解除）
 *        │F
 *   ⑤ level.canAccept() ? ──T──▶ want = NORMAL
 *        │F
 *        └──▶ want = LIMITED
 *                     │
 *   ⑥ want != 当前 status ? ──T──▶ setStatus + updateById(user)
 *        │F
 *        └──▶ 不写库
 *
 *   判定节点 V = 6，V(G) = V + 1 = 7
 * </pre>
 *
 * <h3>二、基本路径集</h3>
 * <pre>
 *   CR-01  ①T                              userId 为空，直接返回 null
 *   CR-02  ②T ③T                          首次建档 + 用户不存在，只 insert
 *   CR-03  ②T ④T                          首次建档 + 已封禁，insert 但不动状态
 *   CR-04  ②T ⑤T ⑥T                       首次建档 + 应转 NORMAL，当前是 LIMITED → 改回 NORMAL
 *   CR-05  ②F ⑤F ⑥T                       已有档案 + 分数跌破 → 从 NORMAL 改成 LIMITED
 *   CR-06  ②F ⑤T ⑥F                       已有档案 + 已经是 NORMAL → 不重复写 user
 *   CR-07  ②F ③T                          已有档案 + 用户不存在 → 只更新档案
 * </pre>
 *
 * <p>七条路径覆盖全部 12 条分支边。分数用两组固定输入驱动：
 * 零样本 → 109.2 分（GOOD，可接单）；20 单全未完成且无评价 → 78.0 分（LIMITED，不可接单）。
 * 这样 ⑤ 的两个分支都不是靠打桩硬造的，而是算法真实算出来的。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("白盒-基本路径：CreditService 信誉重算与状态联动")
class CreditRefreshBasisPathTest {

    private static final Long USER_ID = 9L;

    @Mock
    private CreditMapper creditMapper;

    @Mock
    private UserCreditMapper userCreditMapper;

    @Mock
    private UserMapper userMapper;

    @Mock
    private ConfigService configService;

    @InjectMocks
    private CreditService creditService;

    /** 零样本：先验分 109.2 → GOOD → 可接单 */
    private void stubZeroSample() {
        when(configService.getInt(anyString(), anyInt())).thenReturn(90);
        when(creditMapper.claimStats(any(), any(LocalDateTime.class))).thenReturn(Map.of());
        when(creditMapper.disputeCount(any(), any(LocalDateTime.class))).thenReturn(0);
    }

    /** 20 单全未完成、无评价：78.0 → LIMITED → 不可接单 */
    private void stubFailingSample() {
        when(configService.getInt(anyString(), anyInt())).thenReturn(90);
        when(creditMapper.claimStats(any(), any(LocalDateTime.class)))
                .thenReturn(Map.of("total", 20));
        when(creditMapper.disputeCount(any(), any(LocalDateTime.class))).thenReturn(0);
    }

    private User user(String status) {
        User user = new User();
        user.setId(USER_ID);
        user.setUsername("zhaoboshan");
        user.setRole("USER");
        user.setStatus(status);
        return user;
    }

    private UserCredit existingCredit() {
        UserCredit credit = new UserCredit();
        credit.setUserId(USER_ID);
        credit.setVersion(1);
        return credit;
    }

    @Test
    @DisplayName("CR-01 路径①T：userId 为空，直接返回 null，不碰任何 mapper")
    void nullUserIdReturnsNull() {
        assertNull(creditService.refresh(null));

        verifyNoInteractions(configService, creditMapper, userCreditMapper, userMapper);
    }

    @Test
    @DisplayName("CR-02 路径②T③T：首次建档 + 用户不存在，只插档案不动状态")
    void createCreditWithMissingUser() {
        stubZeroSample();
        when(userCreditMapper.selectById(USER_ID)).thenReturn(null);
        when(userMapper.selectById(USER_ID)).thenReturn(null);

        UserCredit credit = creditService.refresh(USER_ID);

        assertNotNull(credit);
        assertEquals(USER_ID, credit.getUserId());
        assertEquals(109.2, credit.getCreditScore().doubleValue(), 1e-9);
        assertEquals(CreditLevel.GOOD.name(), credit.getLevel());
        verify(userCreditMapper).insert(any(UserCredit.class));
        verify(userCreditMapper, never()).updateById(any(UserCredit.class));
        verify(userMapper, never()).updateById(any(User.class));
    }

    @Test
    @DisplayName("CR-03 路径②T④T：首次建档 + 已封禁，插档案但不解除封禁")
    void bannedUserStatusIsNeverTouched() {
        stubZeroSample();
        when(userCreditMapper.selectById(USER_ID)).thenReturn(null);
        when(userMapper.selectById(USER_ID)).thenReturn(user(UserStatus.BANNED.name()));

        creditService.refresh(USER_ID);

        verify(userCreditMapper).insert(any(UserCredit.class));
        // 封禁是管理员行为，分数再高也不能自动恢复
        verify(userMapper, never()).updateById(any(User.class));
    }

    @Test
    @DisplayName("CR-04 路径②T⑤T⑥T：应转 NORMAL，当前是 LIMITED，改回 NORMAL")
    void limitedUserIsRestoredToNormal() {
        stubZeroSample();
        when(userCreditMapper.selectById(USER_ID)).thenReturn(null);
        when(userMapper.selectById(USER_ID)).thenReturn(user(UserStatus.LIMITED.name()));

        creditService.refresh(USER_ID);

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userMapper).updateById(captor.capture());
        assertEquals(UserStatus.NORMAL.name(), captor.getValue().getStatus(),
                "109.2 分属于 GOOD，必须解除接单限制");
    }

    @Test
    @DisplayName("CR-05 路径②F⑤F⑥T：已有档案 + 分数跌到 78，从 NORMAL 改成 LIMITED")
    void failingScoreRestrictsUser() {
        stubFailingSample();
        when(userCreditMapper.selectById(USER_ID)).thenReturn(existingCredit());
        when(userMapper.selectById(USER_ID)).thenReturn(user(UserStatus.NORMAL.name()));

        UserCredit credit = creditService.refresh(USER_ID);

        assertEquals(78.0, credit.getCreditScore().doubleValue(), 1e-9);
        assertEquals(CreditLevel.LIMITED.name(), credit.getLevel());
        verify(userCreditMapper).updateById(any(UserCredit.class));
        verify(userCreditMapper, never()).insert(any(UserCredit.class));

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userMapper).updateById(captor.capture());
        assertEquals(UserStatus.LIMITED.name(), captor.getValue().getStatus(),
                "78 分跌破 80，必须收回接单权限");
    }

    @Test
    @DisplayName("CR-06 路径②F⑤T⑥F：已有档案且状态已是 NORMAL，不重复写 user")
    void unchangedStatusSkipsUserUpdate() {
        stubZeroSample();
        when(userCreditMapper.selectById(USER_ID)).thenReturn(existingCredit());
        when(userMapper.selectById(USER_ID)).thenReturn(user(UserStatus.NORMAL.name()));

        creditService.refresh(USER_ID);

        verify(userCreditMapper).updateById(any(UserCredit.class));
        // 状态没变就不写库：每次结算都 update 一次 user 表，纯属白白制造行锁竞争
        verify(userMapper, never()).updateById(any(User.class));
    }

    @Test
    @DisplayName("CR-07 路径②F③T：已有档案但用户记录不存在，只更新档案")
    void updateCreditWithMissingUser() {
        stubZeroSample();
        when(userCreditMapper.selectById(USER_ID)).thenReturn(existingCredit());
        when(userMapper.selectById(USER_ID)).thenReturn(null);

        UserCredit credit = creditService.refresh(USER_ID);

        assertNotNull(credit);
        verify(userCreditMapper).updateById(any(UserCredit.class));
        verify(userMapper, never()).updateById(any(User.class));
    }
}
