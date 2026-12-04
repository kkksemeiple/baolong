package com.baolong.wsw.service;

import com.baolong.wsw.dto.AdminDto;
import com.baolong.wsw.entity.User;
import com.baolong.wsw.entity.WalletAccount;
import com.baolong.wsw.enums.BizType;
import com.baolong.wsw.mapper.TaskMapper;
import com.baolong.wsw.mapper.UserMapper;
import com.baolong.wsw.mapper.WalletAccountMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 冻结余额对账/校准。
 *
 * <p>{@code wallet_account.frozen} 是「冻结中任务报酬」的镜像缓存，
 * 历史上只要有一笔任务在终态时漏解冻、或者按错误的 reward 多退，
 * 这个字段就会和任务表对不上，表现为「冻结 X 但明细为空」。
 *
 * <p>这里按任务表重算应冻结额：
 * <ul>
 *   <li>{@code delta > 0}：缓存比应冻结多，把多出的部分退回可用余额；</li>
 *   <li>{@code delta < 0}：缓存少了，从可用余额补冻差额；</li>
 *   <li>调整都走 {@link WalletService} 的正规流水，保证
 *       {@code available - debt = SUM(amount)} 不被破坏。</li>
 * </ul>
 * 只由管理员显式触发（后台/运维接口），不做自动定时改账。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WalletReconcileService {

    /** 校准流水的来源序号：保证每次调整都是独立的一次幂等键 */
    private static final AtomicLong ADJUST_SEQ = new AtomicLong();

    private final TaskMapper taskMapper;
    private final UserMapper userMapper;
    private final WalletAccountMapper accountMapper;
    private final WalletService walletService;

    public List<AdminDto.FrozenAuditVO> auditAll() {
        List<AdminDto.FrozenAuditVO> result = new ArrayList<>();
        for (WalletAccount account : accountMapper.selectList(null)) {
            result.add(auditOne(account));
        }
        return result;
    }

    public List<AdminDto.FrozenAuditVO> audit(Long userId) {
        List<AdminDto.FrozenAuditVO> result = new ArrayList<>();
        if (userId == null) {
            return auditAll();
        }
        WalletAccount account = accountMapper.selectByUserId(userId);
        if (account == null) {
            return result;
        }
        result.add(auditOne(account));
        return result;
    }

    /**
     * 校准冻结余额。userId 为空表示全站。
     * <p>返回校准后的对账结果；单账户调整失败只记录日志，不影响其他账户。
     */
    public List<AdminDto.FrozenAuditVO> reconcile(Long userId) {
        List<WalletAccount> accounts;
        if (userId == null) {
            accounts = accountMapper.selectList(null);
        } else {
            WalletAccount one = accountMapper.selectByUserId(userId);
            accounts = one == null ? List.of() : List.of(one);
        }
        List<AdminDto.FrozenAuditVO> result = new ArrayList<>();
        for (WalletAccount account : accounts) {
            try {
                adjustOne(account);
            } catch (RuntimeException e) {
                log.warn("冻结对账校准失败: userId={}", account.getUserId(), e);
            }
            WalletAccount fresh = accountMapper.selectByUserId(account.getUserId());
            result.add(auditOne(fresh == null ? account : fresh));
        }
        return result;
    }

    private void adjustOne(WalletAccount account) {
        long expected = taskMapper.sumHoldingReward(account.getUserId());
        long actual = account.getFrozen() == null ? 0 : account.getFrozen();
        long delta = actual - expected;
        if (delta == 0) {
            return;
        }
        long originId = nextOriginId();
        if (delta > 0) {
            // 缓存里多出来的冻结：退回到可用余额
            walletService.unfreeze(account.getUserId(), delta, BizType.ADMIN, null,
                    "冻结对账校准（退回）", "FROZEN_RECONCILE", originId);
        } else {
            // 缓存少于应冻结：从可用余额补冻
            walletService.freeze(account.getUserId(), -delta, BizType.ADMIN, null,
                    "冻结对账校准（补冻）", "FROZEN_RECONCILE", originId);
        }
    }

    private AdminDto.FrozenAuditVO auditOne(WalletAccount account) {
        long expected = taskMapper.sumHoldingReward(account.getUserId());
        long actual = account.getFrozen() == null ? 0 : account.getFrozen();
        User user = userMapper.selectById(account.getUserId());
        String username = user == null ? "-" : user.getUsername();
        return new AdminDto.FrozenAuditVO(account.getUserId(), username, actual, expected, actual - expected);
    }

    private long nextOriginId() {
        return (System.currentTimeMillis() << 10) | (ADJUST_SEQ.getAndIncrement() & 0x3FF);
    }
}