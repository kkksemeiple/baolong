package com.baolong.wsw.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 启动时的轻量结构自检 / 迁移。
 *
 * <p>课程项目没有引入 Flyway，而新功能（违约金欠款期限、实名黑名单）需要加一列和一张表。
 * 这里在启动时先查 information_schema 再执行 DDL，保证：
 * <ul>
 *   <li>老库能自动升级，不需要手工跑 SQL；</li>
 *   <li>新库 / 重复启动时幂等，不会重复加列或重复插配置；</li>
 *   <li>迁移失败直接让启动失败，而不是让应用带着缺列的结构跑出满屏 500。</li>
 * </ul>
 * 对应的手工脚本见 {@code sql/03-violation-debt.sql}。
 */
@Slf4j
@Component
@Order(0)
@RequiredArgsConstructor
public class SchemaMigrator implements ApplicationRunner {

    private final JdbcTemplate jdbcTemplate;

    @Override
    public void run(ApplicationArguments args) {
        try {
            if (!columnExists("wallet_account", "debt_due_at")) {
                jdbcTemplate.execute("""
                        ALTER TABLE wallet_account
                            ADD COLUMN debt_due_at DATETIME NULL
                                COMMENT '违约金欠款补齐截止时间' AFTER debt
                        """);
                log.info("迁移：wallet_account 增加 debt_due_at");
            }
            if (!tableExists("identity_blacklist")) {
                jdbcTemplate.execute("""
                        CREATE TABLE identity_blacklist
                        (
                            id         BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
                            student_no VARCHAR(32)              DEFAULT NULL COMMENT '学号',
                            real_name  VARCHAR(32)              DEFAULT NULL COMMENT '真实姓名',
                            user_id    BIGINT UNSIGNED NOT NULL COMMENT '原账号 id',
                            reason     VARCHAR(255)             DEFAULT NULL,
                            created_at DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
                            PRIMARY KEY (id),
                            KEY idx_student (student_no),
                            KEY idx_user (user_id)
                        ) ENGINE = InnoDB
                          DEFAULT CHARSET = utf8mb4 COMMENT ='实名身份黑名单'
                        """);
                log.info("迁移：创建 identity_blacklist");
            }
            for (String[] row : new String[][]{
                    {"abandonPenaltyPercent", "10", "放弃任务违约金比例（成交额百分比）"},
                    {"platformPenaltySharePercent", "50", "违约金平台分成比例（其余给发布人）"},
                    {"debtRepayDays", "7", "违约金欠款补齐期限（天），逾期永久封禁"}}) {
                jdbcTemplate.update("""
                        INSERT IGNORE INTO system_config (cfg_key, value, remark)
                        VALUES (?, ?, ?)
                        """, row[0], row[1], row[2]);
            }
        } catch (Exception e) {
            throw new IllegalStateException(
                    "数据库结构自检失败，请手工执行 sql/03-violation-debt.sql 后重启", e);
        }
    }

    private boolean columnExists(String table, String column) {
        Integer count = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM information_schema.COLUMNS
                 WHERE TABLE_SCHEMA = DATABASE()
                   AND TABLE_NAME = ?
                   AND COLUMN_NAME = ?
                """, Integer.class, table, column);
        return count != null && count > 0;
    }

    private boolean tableExists(String table) {
        Integer count = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM information_schema.TABLES
                 WHERE TABLE_SCHEMA = DATABASE()
                   AND TABLE_NAME = ?
                """, Integer.class, table);
        return count != null && count > 0;
    }
}