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
            if (!columnExists("report", "target_role")) {
                jdbcTemplate.execute("""
                        ALTER TABLE report
                            ADD COLUMN target_role VARCHAR(16) NULL
                                COMMENT '举报对象：PUBLISHER/CLAIMANT（仅任务举报）' AFTER post_id
                        """);
                log.info("迁移：report 增加 target_role");
            }
            // 同一用户对同一任务 / 帖子只能举报一次。先清掉历史重复（保留最早一条），
            // 再补两个唯一索引：task_id/post_id 各自为 NULL 时 MySQL 不参与唯一性判断，
            // 所以两个索引分别管“任务举报”和“帖子举报”。
            int dedupTask = jdbcTemplate.update("""
                    DELETE r1 FROM report r1
                      JOIN report r2
                        ON r1.reporter_id = r2.reporter_id
                       AND r1.task_id = r2.task_id
                       AND r1.id > r2.id
                     WHERE r1.task_id IS NOT NULL AND r2.task_id IS NOT NULL
                    """);
            int dedupPost = jdbcTemplate.update("""
                    DELETE r1 FROM report r1
                      JOIN report r2
                        ON r1.reporter_id = r2.reporter_id
                       AND r1.post_id = r2.post_id
                       AND r1.id > r2.id
                     WHERE r1.post_id IS NOT NULL AND r2.post_id IS NOT NULL
                    """);
            if (dedupTask + dedupPost > 0) {
                log.info("迁移：清理重复举报 {} 条（任务 {} / 帖子 {}）", dedupTask + dedupPost, dedupTask, dedupPost);
            }
            if (!indexExists("report", "uk_reporter_task")) {
                jdbcTemplate.execute("""
                        ALTER TABLE report
                            ADD UNIQUE KEY uk_reporter_task (reporter_id, task_id)
                        """);
                log.info("迁移：report 增加唯一索引 uk_reporter_task");
            }
            if (!indexExists("report", "uk_reporter_post")) {
                jdbcTemplate.execute("""
                        ALTER TABLE report
                            ADD UNIQUE KEY uk_reporter_post (reporter_id, post_id)
                        """);
                log.info("迁移：report 增加唯一索引 uk_reporter_post");
            }
            // 用户名不存在时也要能记一条失败日志（风控审计），所以 user_id 必须可空
            if (tableExists("login_log") && !columnNullable("login_log", "user_id")) {
                jdbcTemplate.execute("ALTER TABLE login_log MODIFY COLUMN user_id BIGINT UNSIGNED NULL");
                log.info("迁移：login_log.user_id 允许 NULL");
            }
            for (String[] row : new String[][]{
                    {"abandonPenaltyPercent", "10", "放弃任务违约金比例（成交额百分比）"},
                    {"platformPenaltySharePercent", "50", "违约金平台分成比例（其余给发布人）"},
                    {"debtRepayDays", "7", "违约金欠款补齐期限（天），逾期将禁用发布任务和发帖"}}) {
                jdbcTemplate.update("""
                        INSERT IGNORE INTO system_config (cfg_key, value, remark)
                        VALUES (?, ?, ?)
                        """, row[0], row[1], row[2]);
            }
            // 旧版“注销”把账号置为 BANNED + nickname=已注销用户 + phone=DEL...；
            // 新版拆出独立的 DELETED 状态并从用户管理列表过滤，启动时把历史数据迁过去。
            int migrated = jdbcTemplate.update("""
                    UPDATE `user` SET status = 'DELETED'
                     WHERE status = 'BANNED' AND phone LIKE 'DEL%'
                    """);
            if (migrated > 0) {
                log.info("迁移：{} 个历史注销账号从 BANNED 改为 DELETED", migrated);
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

    private boolean columnNullable(String table, String column) {
        String nullable = jdbcTemplate.queryForObject("""
                SELECT IS_NULLABLE FROM information_schema.COLUMNS
                 WHERE TABLE_SCHEMA = DATABASE()
                   AND TABLE_NAME = ?
                   AND COLUMN_NAME = ?
                """, String.class, table, column);
        return "YES".equalsIgnoreCase(nullable);
    }

    private boolean tableExists(String table) {
        Integer count = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM information_schema.TABLES
                 WHERE TABLE_SCHEMA = DATABASE()
                   AND TABLE_NAME = ?
                """, Integer.class, table);
        return count != null && count > 0;
    }

    private boolean indexExists(String table, String index) {
        Integer count = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM information_schema.STATISTICS
                 WHERE TABLE_SCHEMA = DATABASE()
                   AND TABLE_NAME = ?
                   AND INDEX_NAME = ?
                """, Integer.class, table, index);
        return count != null && count > 0;
    }
}