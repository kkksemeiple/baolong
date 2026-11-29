package com.baolong.wsw.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 钱包账户。
 * <p>恒等式：{@code available + frozen - debt = 该账户下所有流水 amount 之和}。
 * 任何一个字段单独变动都是 bug，必须走 {@code WalletService} 的记账方法。
 */
@Data
@TableName("wallet_account")
public class WalletAccount {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    /** 可用余额 */
    private Long available;

    /** 冻结余额 */
    private Long frozen;

    /** 欠款 */
    private Long debt;

    /**
     * 违约金欠款的补齐截止时间。
     * <p>只有「主动放弃任务」产生的欠款才会写这个字段；到期仍未补齐时，
     * 账号会被永久封禁并把实名身份写入黑名单。举报罚款等其它欠款不受此期限约束。
     */
    private LocalDateTime debtDueAt;

    @Version
    private Integer version;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
