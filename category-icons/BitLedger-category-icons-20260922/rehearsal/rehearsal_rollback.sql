-- =====================================================================
-- BitLedger category.icon 补齐 —— 本地演练：断言失败路径（V2 风格）
-- 演练库: bl_cat_icon_rehearsal
-- 验证：断言制造错误 → 后续 UPDATE/COMMIT 不执行 → 事务自动回滚 → 数据不变
-- =====================================================================
START TRANSACTION;

CREATE TEMPORARY TABLE tmp_icon_map (cat_id BIGINT PRIMARY KEY, ledger_id BIGINT NOT NULL, icon VARCHAR(64) NOT NULL) ENGINE=InnoDB;
INSERT INTO tmp_icon_map (cat_id, ledger_id, icon) VALUES
  (2091896517125804036,2092527586858618882,'qitazafei'),
  (2091896517125804037,2092527586858618882,'baoxian');

-- 故意错误断言：目标数应为 99（实际 2）→ 查询不存在表 → 报错 → 事务中断回滚
SELECT COUNT(*) INTO @n FROM tmp_icon_map WHERE ledger_id=2092527586858618882;
SET @abort_sql := IF(@n=99, 'SELECT 1', 'SELECT * FROM __abort__target_count_mismatch__');
PREPARE s FROM @abort_sql; EXECUTE s; DEALLOCATE PREPARE s;

-- 下面不会执行（断言已失败）
UPDATE category c JOIN tmp_icon_map t ON t.cat_id=c.id AND t.ledger_id=c.ledger_id
SET c.icon=t.icon
WHERE c.ledger_id=2092527586858618882 AND c.deleted=0 AND (c.icon IS NULL OR c.icon='');
COMMIT;
SELECT 'UNREACHABLE' AS result;
