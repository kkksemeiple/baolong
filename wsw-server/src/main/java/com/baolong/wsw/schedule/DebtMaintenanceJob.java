package com.baolong.wsw.schedule;

import com.baolong.wsw.entity.User;
import com.baolong.wsw.entity.WalletAccount;
import com.baolong.wsw.enums.UserStatus;
import com.baolong.wsw.mapper.UserMapper;
import com.baolong.wsw.mapper.WalletAccountMapper;
import com.baolong.wsw.service.IdentityService;
import com.baolong.wsw.service.NotificationService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 违约金逾期处理。
 *
 * <p>规则：接单人放弃任务后，违约金（成交额 10%）中平台垫付的部分记成欠款，
 * 必须在 7 天内补齐；到期仍未补齐的，账号永久封禁，实名身份写入黑名单，
 * 之后无法再用同一实名重新注册。
 *
 * <p>每分钟扫一次。封禁后把 {@code debt_due_at} 清空（欠款保留），
 * 避免同一个账号每分钟被重复处理。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DebtMaintenanceJob {

    private static final int BATCH = 200;

    private final WalletAccountMapper walletAccountMapper;
    private final UserMapper userMapper;
    private final IdentityService identityService;
    private final NotificationService notificationService;

    @Scheduled(fixedDelay = 60_000, initialDelay = 45_000)
    public void run() {
        try {
            List<WalletAccount> overdue = walletAccountMapper.selectList(
                    Wrappers.<WalletAccount>lambdaQuery()
                            .gt(WalletAccount::getDebt, 0)
                            .isNotNull(WalletAccount::getDebtDueAt)
                            .lt(WalletAccount::getDebtDueAt, LocalDateTime.now())
                            .last("LIMIT " + BATCH));
            for (WalletAccount account : overdue) {
                try {
                    ban(account);
                } catch (Exception e) {
                    log.warn("违约金逾期封禁失败: userId={}", account.getUserId(), e);
                }
            }
        } catch (Exception e) {
            log.error("违约金逾期扫描失败", e);
        }
    }

    private void ban(WalletAccount account) {
        User user = userMapper.selectById(account.getUserId());
        if (user == null) {
            walletAccountMapper.clearDebtDueAfterBan(account.getUserId());
            return;
        }
        if (!UserStatus.BANNED.name().equals(user.getStatus())) {
            user.setStatus(UserStatus.BANNED.name());
            user.setUpdatedAt(LocalDateTime.now());
            userMapper.updateById(user);
            identityService.blacklist(user, "违约金逾期未补齐，账号永久封禁");
            log.info("违约金逾期，永久封禁: userId={}, debt={}", user.getId(), account.getDebt());
            notificationService.pushSystem(user.getId(), "账号已被永久封禁",
                    "违约金 " + account.getDebt() + " 屋币逾期未补齐，账号已永久封禁，"
                            + "该实名身份无法再次注册。");
        }
        walletAccountMapper.clearDebtDueAfterBan(account.getUserId());
    }
}