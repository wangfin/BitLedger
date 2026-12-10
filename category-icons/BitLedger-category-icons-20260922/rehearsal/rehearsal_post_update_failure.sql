-- =====================================================================
-- BitLedger category.icon 补齐 —— 本地演练：UPDATE 后断言失败 → ROLLBACK
-- 演练库: bl_cat_icon_rehearsal
-- 验证最危险场景：UPDATE 已执行（部分写入），但后续断言（ROW_COUNT 校验）失败
-- → 事务整体回滚 → UPDATE 不生效 → 数据不变
-- =====================================================================
START TRANSACTION;

CREATE TEMPORARY TABLE tmp_icon_map (cat_id BIGINT PRIMARY KEY, ledger_id BIGINT NOT NULL, icon VARCHAR(64) NOT NULL) ENGINE=InnoDB;
INSERT INTO tmp_icon_map (cat_id, ledger_id, icon) VALUES (2091896517125804036,2092527586858618882,'qitazafei');

SELECT id FROM category c JOIN tmp_icon_map t ON t.cat_id=c.id AND t.ledger_id=c.ledger_id
WHERE c.ledger_id=2092527586858618882 FOR UPDATE;

-- UPDATE 会真实修改 1 行（icon → qitazafei）
UPDATE category c JOIN tmp_icon_map t ON t.cat_id=c.id AND t.ledger_id=c.ledger_id
SET c.icon=t.icon
WHERE c.ledger_id=2092527586858618882 AND c.deleted=0 AND (c.icon IS NULL OR c.icon='');

-- 故意错误断言：ROW_COUNT 应为 99（实际 1）→ 查询不存在表 → 报错
SET @rc := ROW_COUNT();
SET @abort_sql := IF(@rc=99, 'SELECT 1', 'SELECT * FROM __abort__rowcount_mismatch__');
PREPARE s FROM @abort_sql; EXECUTE s; DEALLOCATE PREPARE s;

COMMIT;
SELECT 'UNREACHABLE' AS result;
