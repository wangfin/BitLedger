-- ====================================================================
-- 微信钱包一次性合并迁移：目标范围只读预览（2026-12-03 批准清单）
-- 只读脚本：仅 SET 会话变量 + SELECT，不执行任何 INSERT/UPDATE/DELETE/DDL。
-- 建议使用只读账号在目标库执行，逐段核对后再决定是否进入受控 APPLY。
-- 批准范围：日常 / 旅行 / 房车 / 投资 四个账本，绝不跨账本或 owner。
-- ====================================================================

SET @daily_ledger        := 2092527586858618882;
SET @daily_old           := 2092527587194163240;
SET @daily_target        := 2092527587194163241;

SET @travel_ledger       := 2092527586858618885;
SET @travel_old          := 2092527587194163225;
SET @travel_target       := 2092527587194163226;

SET @caravan_ledger      := 2092527586858618883;
SET @caravan_wallet      := 2092527587194163207;

SET @invest_ledger       := 2092527586858618884;
SET @invest_wallet       := 2092527587194163217;

-- 1. 六个合并/改名/核对钱包快照（旧钱包/目标钱包/房车/投资）
SELECT 'SNAPSHOT' AS section, id, ledger_id, name, balance, currency, type, `group` AS group_type, status,
       CASE WHEN deleted = b'1' THEN 1 ELSE 0 END AS deleted
FROM wallet
WHERE id IN (@daily_old, @daily_target, @travel_old, @travel_target, @caravan_wallet, @invest_wallet)
ORDER BY ledger_id, id;

-- 2. 每个账本当前启用的微信钱包（合并前日常/旅行应恰为旧+目标两枚；房车/投资应恰为一枚）
SELECT 'ACTIVE_WECHAT' AS section, ledger_id, id, name, balance, status
FROM wallet
WHERE ledger_id IN (@daily_ledger, @travel_ledger, @caravan_ledger, @invest_ledger)
  AND type = 13 AND status = 0 AND deleted = 0
ORDER BY ledger_id, id;

-- 3. 日常：账单引用分类计数（含软删历史；used by service preview hash）
SELECT 'DAILY_COUNTS' AS section, 'ordinary_1_2' AS metric, COUNT(*) AS cnt FROM bill
WHERE ledger_id = @daily_ledger AND wallet_id = @daily_old AND type IN (1, 2)
UNION ALL SELECT 'DAILY_COUNTS', 'refund_7', COUNT(*) FROM bill
WHERE ledger_id = @daily_ledger AND wallet_id = @daily_old AND type = 7
UNION ALL SELECT 'DAILY_COUNTS', 'transfer_main_link', COUNT(*) FROM bill
WHERE ledger_id = @daily_ledger AND type = 3 AND wallet_id = @daily_old
  AND from_wallet_id NOT IN (@daily_old, @daily_target) AND from_wallet_id <> 0
UNION ALL SELECT 'DAILY_COUNTS', 'transfer_related_link', COUNT(*) FROM bill
WHERE ledger_id = @daily_ledger AND type = 3 AND from_wallet_id = @daily_old
  AND wallet_id NOT IN (@daily_old, @daily_target) AND wallet_id <> 0
UNION ALL SELECT 'DAILY_COUNTS', 'transfer_self_pair_kept', COUNT(*) FROM bill
WHERE ledger_id = @daily_ledger AND type = 3
  AND ((wallet_id = @daily_old AND from_wallet_id = @daily_target)
    OR (wallet_id = @daily_target AND from_wallet_id = @daily_old))
UNION ALL SELECT 'DAILY_COUNTS', 'debt_main_4_5_6', COUNT(*) FROM bill
WHERE ledger_id = @daily_ledger AND type IN (4, 5, 6) AND wallet_id = @daily_old
  AND from_wallet_id NOT IN (@daily_old, @daily_target) AND from_wallet_id <> 0
UNION ALL SELECT 'DAILY_COUNTS', 'total_references', COUNT(*) FROM bill
WHERE ledger_id = @daily_ledger AND (wallet_id = @daily_old OR from_wallet_id = @daily_old);

-- 4. 日常：中止级异常计数（任一 >0 时不得执行）
SELECT 'DAILY_BLOCKERS' AS section, 'unknown_type_refs' AS metric, COUNT(*) AS cnt FROM bill
WHERE ledger_id = @daily_ledger AND (wallet_id = @daily_old OR from_wallet_id = @daily_old)
  AND type NOT IN (1, 2, 3, 4, 5, 6, 7)
UNION ALL SELECT 'DAILY_BLOCKERS', 'ordinary_with_related_port', COUNT(*) FROM bill
WHERE ledger_id = @daily_ledger AND (wallet_id = @daily_old OR from_wallet_id = @daily_old)
  AND type IN (1, 2, 7) AND from_wallet_id <> 0
UNION ALL SELECT 'DAILY_BLOCKERS', 'self_loop_3_4_5_6', COUNT(*) FROM bill
WHERE ledger_id = @daily_ledger AND type IN (3, 4, 5, 6)
  AND wallet_id = @daily_old AND from_wallet_id = @daily_old
UNION ALL SELECT 'DAILY_BLOCKERS', 'transfer_missing_related', COUNT(*) FROM bill
WHERE ledger_id = @daily_ledger AND type = 3 AND wallet_id = @daily_old AND from_wallet_id = 0
UNION ALL SELECT 'DAILY_BLOCKERS', 'transfer_missing_main', COUNT(*) FROM bill
WHERE ledger_id = @daily_ledger AND type = 3 AND from_wallet_id = @daily_old AND wallet_id = 0
UNION ALL SELECT 'DAILY_BLOCKERS', 'debt_wrong_port', COUNT(*) FROM bill
WHERE ledger_id = @daily_ledger AND type IN (4, 5, 6) AND from_wallet_id = @daily_old
UNION ALL SELECT 'DAILY_BLOCKERS', 'debt_target_or_missing_port', COUNT(*) FROM bill
WHERE ledger_id = @daily_ledger AND type IN (4, 5, 6) AND wallet_id = @daily_old
  AND (from_wallet_id = @daily_target OR from_wallet_id = 0)
UNION ALL SELECT 'DAILY_BLOCKERS', 'foreign_ledger_refs', COUNT(*) FROM bill
WHERE ledger_id <> @daily_ledger
  AND (wallet_id IN (@daily_old, @daily_target) OR from_wallet_id IN (@daily_old, @daily_target))
UNION ALL SELECT 'DAILY_BLOCKERS', 'invalid_counterparty_wallets', COUNT(*) FROM bill b
LEFT JOIN wallet w1 ON b.wallet_id = w1.id
LEFT JOIN wallet w2 ON b.from_wallet_id = w2.id AND b.from_wallet_id <> 0
WHERE b.ledger_id = @daily_ledger
  AND (b.wallet_id IN (@daily_old, @daily_target) OR b.from_wallet_id IN (@daily_old, @daily_target))
  AND ((b.wallet_id IN (@daily_old, @daily_target) AND (w1.id IS NULL OR w1.ledger_id <> b.ledger_id))
    OR (b.from_wallet_id IN (@daily_old, @daily_target) AND (w2.id IS NULL OR w2.ledger_id <> b.ledger_id)));

-- 5. 旅行：账单引用分类计数
SELECT 'TRAVEL_COUNTS' AS section, 'ordinary_1_2' AS metric, COUNT(*) AS cnt FROM bill
WHERE ledger_id = @travel_ledger AND wallet_id = @travel_old AND type IN (1, 2)
UNION ALL SELECT 'TRAVEL_COUNTS', 'refund_7', COUNT(*) FROM bill
WHERE ledger_id = @travel_ledger AND wallet_id = @travel_old AND type = 7
UNION ALL SELECT 'TRAVEL_COUNTS', 'transfer_main_link', COUNT(*) FROM bill
WHERE ledger_id = @travel_ledger AND type = 3 AND wallet_id = @travel_old
  AND from_wallet_id NOT IN (@travel_old, @travel_target) AND from_wallet_id <> 0
UNION ALL SELECT 'TRAVEL_COUNTS', 'transfer_related_link', COUNT(*) FROM bill
WHERE ledger_id = @travel_ledger AND type = 3 AND from_wallet_id = @travel_old
  AND wallet_id NOT IN (@travel_old, @travel_target) AND wallet_id <> 0
UNION ALL SELECT 'TRAVEL_COUNTS', 'transfer_self_pair_kept', COUNT(*) FROM bill
WHERE ledger_id = @travel_ledger AND type = 3
  AND ((wallet_id = @travel_old AND from_wallet_id = @travel_target)
    OR (wallet_id = @travel_target AND from_wallet_id = @travel_old))
UNION ALL SELECT 'TRAVEL_COUNTS', 'debt_main_4_5_6', COUNT(*) FROM bill
WHERE ledger_id = @travel_ledger AND type IN (4, 5, 6) AND wallet_id = @travel_old
  AND from_wallet_id NOT IN (@travel_old, @travel_target) AND from_wallet_id <> 0
UNION ALL SELECT 'TRAVEL_COUNTS', 'total_references', COUNT(*) FROM bill
WHERE ledger_id = @travel_ledger AND (wallet_id = @travel_old OR from_wallet_id = @travel_old);

-- 6. 旅行：中止级异常计数（任一 >0 时不得执行）
SELECT 'TRAVEL_BLOCKERS' AS section, 'unknown_type_refs' AS metric, COUNT(*) AS cnt FROM bill
WHERE ledger_id = @travel_ledger AND (wallet_id = @travel_old OR from_wallet_id = @travel_old)
  AND type NOT IN (1, 2, 3, 4, 5, 6, 7)
UNION ALL SELECT 'TRAVEL_BLOCKERS', 'ordinary_with_related_port', COUNT(*) FROM bill
WHERE ledger_id = @travel_ledger AND (wallet_id = @travel_old OR from_wallet_id = @travel_old)
  AND type IN (1, 2, 7) AND from_wallet_id <> 0
UNION ALL SELECT 'TRAVEL_BLOCKERS', 'self_loop_3_4_5_6', COUNT(*) FROM bill
WHERE ledger_id = @travel_ledger AND type IN (3, 4, 5, 6)
  AND wallet_id = @travel_old AND from_wallet_id = @travel_old
UNION ALL SELECT 'TRAVEL_BLOCKERS', 'transfer_missing_related', COUNT(*) FROM bill
WHERE ledger_id = @travel_ledger AND type = 3 AND wallet_id = @travel_old AND from_wallet_id = 0
UNION ALL SELECT 'TRAVEL_BLOCKERS', 'transfer_missing_main', COUNT(*) FROM bill
WHERE ledger_id = @travel_ledger AND type = 3 AND from_wallet_id = @travel_old AND wallet_id = 0
UNION ALL SELECT 'TRAVEL_BLOCKERS', 'debt_wrong_port', COUNT(*) FROM bill
WHERE ledger_id = @travel_ledger AND type IN (4, 5, 6) AND from_wallet_id = @travel_old
UNION ALL SELECT 'TRAVEL_BLOCKERS', 'debt_target_or_missing_port', COUNT(*) FROM bill
WHERE ledger_id = @travel_ledger AND type IN (4, 5, 6) AND wallet_id = @travel_old
  AND (from_wallet_id = @travel_target OR from_wallet_id = 0)
UNION ALL SELECT 'TRAVEL_BLOCKERS', 'foreign_ledger_refs', COUNT(*) FROM bill
WHERE ledger_id <> @travel_ledger
  AND (wallet_id IN (@travel_old, @travel_target) OR from_wallet_id IN (@travel_old, @travel_target))
UNION ALL SELECT 'TRAVEL_BLOCKERS', 'invalid_counterparty_wallets', COUNT(*) FROM bill b
LEFT JOIN wallet w1 ON b.wallet_id = w1.id
LEFT JOIN wallet w2 ON b.from_wallet_id = w2.id AND b.from_wallet_id <> 0
WHERE b.ledger_id = @travel_ledger
  AND (b.wallet_id IN (@travel_old, @travel_target) OR b.from_wallet_id IN (@travel_old, @travel_target))
  AND ((b.wallet_id IN (@travel_old, @travel_target) AND (w1.id IS NULL OR w1.ledger_id <> b.ledger_id))
    OR (b.from_wallet_id IN (@travel_old, @travel_target) AND (w2.id IS NULL OR w2.ledger_id <> b.ledger_id)));

-- 7. 周期规则（有效规则将被切到目标；软删规则保持原样）
SELECT 'RECURRING' AS section, ledger_id, wallet_id,
       CASE WHEN deleted = b'1' THEN 'deleted' ELSE 'active' END AS state, COUNT(*) AS cnt
FROM recurring_rule
WHERE (ledger_id = @daily_ledger AND wallet_id = @daily_old)
   OR (ledger_id = @travel_ledger AND wallet_id = @travel_old)
GROUP BY ledger_id, wallet_id, deleted
ORDER BY ledger_id, deleted;

-- 8. 仍映射到旧钱包的活草稿行（只列出，不静默改写；提交时应按既有入口重新选择）
SELECT 'LIVE_DRAFTS' AS section, r.ledger_id, r.batch_id, COUNT(*) AS rows_count
FROM bill_batch_row r JOIN bill_batch b ON b.id = r.batch_id
WHERE r.ledger_id IN (@daily_ledger, @travel_ledger)
  AND r.wallet_id IN (@daily_old, @travel_old)
  AND b.status = 0 AND b.deleted = 0 AND r.deleted = 0
GROUP BY r.ledger_id, r.batch_id
ORDER BY r.ledger_id, r.batch_id;

-- 9. 房车/投资的跨账本或缺失对端异常（改名/核对前必须为 0）
SELECT 'OTHER_BLOCKERS' AS section, 'caravan_foreign_ledger_refs' AS metric, COUNT(*) AS cnt FROM bill
WHERE ledger_id <> @caravan_ledger
  AND (wallet_id = @caravan_wallet OR from_wallet_id = @caravan_wallet)
UNION ALL SELECT 'OTHER_BLOCKERS', 'caravan_invalid_counterparty', COUNT(*) FROM bill b
LEFT JOIN wallet w1 ON b.wallet_id = w1.id
LEFT JOIN wallet w2 ON b.from_wallet_id = w2.id AND b.from_wallet_id <> 0
WHERE b.ledger_id = @caravan_ledger
  AND (b.wallet_id = @caravan_wallet OR b.from_wallet_id = @caravan_wallet)
  AND ((b.wallet_id = @caravan_wallet AND (w1.id IS NULL OR w1.ledger_id <> b.ledger_id))
    OR (b.from_wallet_id = @caravan_wallet AND (w2.id IS NULL OR w2.ledger_id <> b.ledger_id)))
UNION ALL SELECT 'OTHER_BLOCKERS', 'invest_foreign_ledger_refs', COUNT(*) FROM bill
WHERE ledger_id <> @invest_ledger
  AND (wallet_id = @invest_wallet OR from_wallet_id = @invest_wallet)
UNION ALL SELECT 'OTHER_BLOCKERS', 'invest_invalid_counterparty', COUNT(*) FROM bill b
LEFT JOIN wallet w1 ON b.wallet_id = w1.id
LEFT JOIN wallet w2 ON b.from_wallet_id = w2.id AND b.from_wallet_id <> 0
WHERE b.ledger_id = @invest_ledger
  AND (b.wallet_id = @invest_wallet OR b.from_wallet_id = @invest_wallet)
  AND ((b.wallet_id = @invest_wallet AND (w1.id IS NULL OR w1.ledger_id <> b.ledger_id))
    OR (b.from_wallet_id = @invest_wallet AND (w2.id IS NULL OR w2.ledger_id <> b.ledger_id)));
