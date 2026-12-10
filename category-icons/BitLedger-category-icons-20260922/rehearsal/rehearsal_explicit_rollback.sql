-- =====================================================================
-- BitLedger category.icon 补齐 —— 本地演练：显式 ROLLBACK 路径（V2 风格）
-- 演练库: bl_cat_icon_rehearsal
-- 验证：UPDATE（仅 icon）→ 事务内可见 → ROLLBACK → 完全恢复（无脏数据）
-- =====================================================================
START TRANSACTION;

CREATE TEMPORARY TABLE tmp_icon_map (cat_id BIGINT PRIMARY KEY, ledger_id BIGINT NOT NULL, icon VARCHAR(64) NOT NULL) ENGINE=InnoDB;
INSERT INTO tmp_icon_map (cat_id, ledger_id, icon) VALUES (2091896517125804036,2092527586858618882,'qitazafei');

SELECT id FROM category c JOIN tmp_icon_map t ON t.cat_id=c.id AND t.ledger_id=c.ledger_id
WHERE c.ledger_id=2092527586858618882 FOR UPDATE;

UPDATE category c JOIN tmp_icon_map t ON t.cat_id=c.id AND t.ledger_id=c.ledger_id
SET c.icon=t.icon
WHERE c.ledger_id=2092527586858618882 AND c.deleted=0 AND (c.icon IS NULL OR c.icon='');

SELECT 'UPDATED_IN_TXN' AS status, icon FROM category WHERE id=2091896517125804036;

ROLLBACK;
SELECT 'AFTER_ROLLBACK' AS status, IFNULL(icon,'<NULL>') AS icon FROM category WHERE id=2091896517125804036;
