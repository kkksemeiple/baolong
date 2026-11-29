-- =====================================================================
-- 屋币账务修复：旧 chargeOff 在 MySQL 下多记的违约金欠款
-- ---------------------------------------------------------------------
-- 背景：
--   旧版 chargeOff 的 SQL 形如
--     SET available = available - LEAST(available, ?),
--         debt      = debt + (? - LEAST(available, ?))
--   MySQL 的单表 UPDATE 赋值是从左到右生效的：第二处 LEAST 读到的
--   已经是扣完后的 available（0），于是欠款被记成「全额」而不是「差额」。
--   例如可用 15、罚金 20：正确欠款 5，旧实现记成 20。
--
-- 修复口径（与 WalletService 的恒等式一致）：
--   available - debt = SUM(wallet_transaction.amount)
--   => debt = available - SUM(amount)
--
-- 本脚本幂等，可重复执行；只改动「欠款与流水不一致」的账户。
-- 执行前建议备份：mysqldump wsw wallet_account > wallet_account.bak.sql
-- =====================================================================

USE `wsw`;

-- 1) 预检：列出需要修复的账户（正常库应只剩历史测试数据）
SELECT a.user_id,
       a.available,
       a.debt                                   AS debt_before,
       t.total                                  AS tx_sum,
       GREATEST(0, a.available - t.total)       AS debt_after,
       a.debt - GREATEST(0, a.available - t.total) AS diff
  FROM wallet_account a
  JOIN (SELECT account_id, SUM(amount) AS total
          FROM wallet_transaction
         GROUP BY account_id) t ON t.account_id = a.id
 WHERE a.debt <> GREATEST(0, a.available - t.total);

-- 2) 按流水重算欠款
UPDATE wallet_account a
  JOIN (SELECT account_id, SUM(amount) AS total
          FROM wallet_transaction
         GROUP BY account_id) t ON t.account_id = a.id
   SET a.debt       = GREATEST(0, a.available - t.total),
       a.version    = a.version + 1,
       a.updated_at = NOW()
 WHERE a.debt <> GREATEST(0, a.available - t.total);

-- 3) 欠款已清零的账户，解除「补齐期限」限制
UPDATE wallet_account
   SET debt_due_at = NULL,
       version     = version + 1,
       updated_at  = NOW()
 WHERE debt <= 0
   AND debt_due_at IS NOT NULL;

-- 4) 事后校验：应返回 0 行
SELECT a.user_id, a.available, a.debt, t.total AS tx_sum
  FROM wallet_account a
  JOIN (SELECT account_id, SUM(amount) AS total
          FROM wallet_transaction
         GROUP BY account_id) t ON t.account_id = a.id
 WHERE a.debt <> GREATEST(0, a.available - t.total);