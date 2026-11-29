-- =====================================================================
-- 迭代五：接单实名 + 违约金欠款 + 实名黑名单
-- 适用：已经执行过 01-schema.sql 的旧库（新库直接跑 01 即可，不需要本文件）
-- 说明：后端启动时会自动执行等价迁移（SchemaMigrator），
--       只有自动迁移失败（例如数据库账号没有 ALTER 权限）时才需要手工执行本文件。
-- =====================================================================

USE `wsw`;

-- 1. 钱包：违约金欠款的补齐截止时间
--    已经有该列时先删掉本句再执行，或忽略 1060 错误
ALTER TABLE `wallet_account`
    ADD COLUMN `debt_due_at` DATETIME NULL
        COMMENT '违约金欠款补齐截止时间' AFTER `debt`;

-- 2. 实名身份黑名单
CREATE TABLE IF NOT EXISTS `identity_blacklist`
(
    `id`         BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    `student_no` VARCHAR(32)              DEFAULT NULL COMMENT '学号',
    `real_name`  VARCHAR(32)              DEFAULT NULL COMMENT '真实姓名',
    `user_id`    BIGINT UNSIGNED NOT NULL COMMENT '原账号 id',
    `reason`     VARCHAR(255)             DEFAULT NULL,
    `created_at` DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_student` (`student_no`),
    KEY `idx_user` (`user_id`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='实名身份黑名单';

-- 3. 新增配置项
INSERT IGNORE INTO `system_config` (`cfg_key`, `value`, `remark`)
VALUES ('abandonPenaltyPercent', '10', '放弃任务违约金比例（成交额百分比）'),
       ('platformPenaltySharePercent', '50', '违约金平台分成比例（其余给发布人）'),
       ('debtRepayDays', '7', '违约金欠款补齐期限（天），逾期永久封禁');