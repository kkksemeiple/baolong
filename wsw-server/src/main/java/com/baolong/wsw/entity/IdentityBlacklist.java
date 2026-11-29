package com.baolong.wsw.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 实名身份黑名单。
 * <p>违约金逾期未补齐被永久封禁的账号，其学号 / 真实姓名会记在这里，
 * 之后用同一实名身份注册或再次提交认证都会被拒绝。
 */
@Data
@TableName("identity_blacklist")
public class IdentityBlacklist {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 学号（主要识别依据） */
    private String studentNo;

    /** 真实姓名（辅助核对） */
    private String realName;

    /** 被永久封禁的账号 id */
    private Long userId;

    private String reason;

    private LocalDateTime createdAt;
}