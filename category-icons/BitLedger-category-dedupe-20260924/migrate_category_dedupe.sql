-- ====================================================================
-- BitLedger 生产分类迁移（受控 SQL v3.1，2026-09-24，基于实时只读快照）
-- 目标: 「日常」账本 55 个私有分类全部同 type 归并到 114 预置分类
-- 实时快照(2026-09-24 23:12 CST): bill_total=7913, daily_active=7574
--   daily_ie=7560, daily_t7=14, min=2021-12-30 08:33:00, max=2026-09-21 08:03:10
--   daily_wallets=23, 待迁移 bill 引用=4113, budget/kw/rr 全库=0
-- 结构: 单事务 + 临时映射表 + 全量断言; 任何断言失败 mysql 非 force 退出,
--       连接关闭自动 ROLLBACK。
-- v3.1 (2026-09-24): 唯一成功标记 MIGRATION_OK 移至 COMMIT 之后——
--       所有断言(含更新量/引用归零/业务指纹)在 COMMIT 前完成; 只有 COMMIT
--       客户端成功后才输出标记, COMMIT 后无任何可能失败的语句。
--       标记缺失(如 COMMIT 后断连) = 提交状态未知, 需只读核验, 禁止自动回滚。
-- 安全红线: 不物理删除(仅逻辑删除); 预置零修改; bill 只改 category_id;
--       budget/category_keyword/recurring_rule 实时为 0, 仅断言不写入。
-- 注: 本文件含真实分类 ID（仅存在于受控 SQL，不进 mapping.json）。
-- ====================================================================

START TRANSACTION;

-- 目标账本: 「日常」
SET @ledger_id = 2092527586858618882;

-- ---------------------------------------------------------------
-- 0. 临时映射表: 55 源私有分类 -> 预置目标(含实时活动引用数)
-- ---------------------------------------------------------------
DROP TEMPORARY TABLE IF EXISTS _tmp_cat_map;
CREATE TEMPORARY TABLE _tmp_cat_map (
  src_id BIGINT PRIMARY KEY,
  tgt_id BIGINT NOT NULL,
  src_ref BIGINT NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
INSERT INTO _tmp_cat_map (src_id, tgt_id, src_ref) VALUES
  (2091896517125804036, 16, 3),
  (2091896517125804038, 16, 0),
  (2091896517125804045, 12, 0),
  (2091896517125804052, 3, 0),
  (2091896517125804055, 1, 0),
  (2091896517125804073, 6, 0),
  (2091896517125804096, 2, 0),
  (2091896517125804102, 8, 0),
  (2091896517125804037, 16, 1),
  (2091896517125804058, 94, 3),
  (2091896517125804091, 95, 3),
  (2091896517125804039, 90, 26),
  (2091896517125804042, 21, 2089),
  (2091896517125804049, 72, 25),
  (2091896517125804054, 16, 8),
  (2091896517125804057, 4, 446),
  (2091896517125804059, 6, 191),
  (2091896517125804060, 60, 13),
  (2091896517125804061, 74, 6),
  (2091896517125804062, 95, 26),
  (2091896517125804076, 96, 16),
  (2091896517125804077, 61, 8),
  (2091896517125804079, 16, 98),
  (2091896517125804082, 73, 42),
  (2091896517125804083, 11, 57),
  (2091896517125804084, 25, 6),
  (2091896517125804085, 5, 63),
  (2091896517125804086, 16, 3),
  (2091896517125804087, 48, 37),
  (2091896517125804090, 94, 21),
  (2091896517125804094, 25, 318),
  (2091896517125804095, 16, 1),
  (2091896517125804101, 15, 61),
  (2091896517125804046, 82, 4),
  (2091896517125804063, 84, 3),
  (2091896517125804068, 83, 1),
  (2091896517125804092, 83, 2),
  (2091896517125804053, 34, 4),
  (2091896517125804056, 24, 4),
  (2091896517125804069, 25, 6),
  (2091896517125804070, 21, 1),
  (2091896517125804093, 25, 41),
  (2091896517125804074, 6, 2),
  (2091896517125804097, 2, 1),
  (2091896517125804103, 71, 14),
  (2091896517125804047, 17, 0),
  (2091896517125804050, 19, 0),
  (2091896517125804048, 20, 2),
  (2091896517125804078, 113, 192),
  (2091896517125804088, 114, 9),
  (2091896517125804089, 20, 10),
  (2091896517125804100, 19, 74),
  (2091896517125804051, 20, 2),
  (2091896517125804066, 111, 112),
  (2091896517125804067, 20, 58);

-- ---------------------------------------------------------------
-- 1. 前置断言: 范围/基数/映射合法性（任一失败中止回滚）
-- ---------------------------------------------------------------
SET @a_private_cnt = (SELECT COUNT(*) FROM category WHERE ledger_id = @ledger_id AND deleted = 0);
SET @a_preset_cnt  = (SELECT COUNT(*) FROM category WHERE ledger_id = 0 AND deleted = 0);
SET @a_map_cnt     = (SELECT COUNT(*) FROM _tmp_cat_map);
SET @a_bill_rows   = (SELECT COUNT(*) FROM bill WHERE ledger_id = @ledger_id AND deleted = 0);
SET @a_ierows      = (SELECT COUNT(*) FROM bill WHERE ledger_id = @ledger_id AND deleted = 0 AND type IN (1,2));
SET @a_t7rows      = (SELECT COUNT(*) FROM bill WHERE ledger_id = @ledger_id AND deleted = 0 AND type = 7);
SET @a_sum_amount  = (SELECT COALESCE(SUM(amount),0) FROM bill WHERE ledger_id = @ledger_id AND deleted = 0);
SET @a_bill_min    = (SELECT MIN(bill_time) FROM bill WHERE ledger_id = @ledger_id AND deleted = 0);
SET @a_bill_max    = (SELECT MAX(bill_time) FROM bill WHERE ledger_id = @ledger_id AND deleted = 0);
SET @a_wallets     = (SELECT COUNT(DISTINCT wallet_id) FROM bill WHERE ledger_id = @ledger_id AND deleted = 0);
SET @a_budget_cnt  = (SELECT COUNT(*) FROM budget WHERE deleted = 0);
SET @a_kw_cnt      = (SELECT COUNT(*) FROM category_keyword WHERE deleted = 0);
SET @a_rr_cnt      = (SELECT COUNT(*) FROM recurring_rule WHERE deleted = 0);

SET @sql = IF(@a_private_cnt = 55, 'SELECT 1', 'SELECT * FROM __abort__pre_private_active');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @sql = IF(@a_preset_cnt = 114, 'SELECT 1', 'SELECT * FROM __abort__pre_preset_active');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @sql = IF(@a_map_cnt = 55, 'SELECT 1', 'SELECT * FROM __abort__pre_map_cnt');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @sql = IF(@a_bill_rows = 7574, 'SELECT 1', 'SELECT * FROM __abort__pre_bill_rows');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @sql = IF(@a_ierows = 7560, 'SELECT 1', 'SELECT * FROM __abort__pre_income_expense_rows');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @sql = IF(@a_t7rows = 14, 'SELECT 1', 'SELECT * FROM __abort__pre_type7_rows');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @sql = IF(@a_sum_amount = 3582672.06, 'SELECT 1', 'SELECT * FROM __abort__pre_sum_amount');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @sql = IF(@a_bill_min = '2021-12-30 08:33:00', 'SELECT 1', 'SELECT * FROM __abort__pre_bill_min_time');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @sql = IF(@a_bill_max = '2026-09-21 08:03:10', 'SELECT 1', 'SELECT * FROM __abort__pre_bill_max_time');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @sql = IF(@a_wallets = 23, 'SELECT 1', 'SELECT * FROM __abort__pre_wallets');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @sql = IF(@a_budget_cnt = 0, 'SELECT 1', 'SELECT * FROM __abort__pre_budget_total');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @sql = IF(@a_kw_cnt = 0, 'SELECT 1', 'SELECT * FROM __abort__pre_keyword_total');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @sql = IF(@a_rr_cnt = 0, 'SELECT 1', 'SELECT * FROM __abort__pre_recurring_total');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- ---------------------------------------------------------------
-- 2. 映射断言: 每个源属于目标账本且存在; 目标属于预置且启用; 同 type;
--    实时引用数 == 临时映射表 src_ref（任一不一致中止）
-- ---------------------------------------------------------------
-- 源: 必须属于目标账本且 deleted=0
SET @sql = IF((SELECT COUNT(*) FROM _tmp_cat_map m LEFT JOIN category c ON c.id = m.src_id AND c.ledger_id = @ledger_id AND c.deleted = 0 WHERE c.id IS NULL) = 0, 'SELECT 1', 'SELECT * FROM __abort__map_src_scope');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
-- 目标: 必须属于预置(ledger_id=0)且 status=0 且 deleted=0
SET @sql = IF((SELECT COUNT(*) FROM _tmp_cat_map m LEFT JOIN category c ON c.id = m.tgt_id AND c.ledger_id = 0 AND c.status = 0 AND c.deleted = 0 WHERE c.id IS NULL) = 0, 'SELECT 1', 'SELECT * FROM __abort__map_tgt_preset');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
-- 同 type: 源私有 type = 目标预置 type（不跨 type）
SET @sql = IF((SELECT COUNT(*) FROM _tmp_cat_map m JOIN category s ON s.id = m.src_id JOIN category t ON t.id = m.tgt_id WHERE s.type <> t.type) = 0, 'SELECT 1', 'SELECT * FROM __abort__map_same_type');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
-- 实时引用数 == src_ref（逐组），且预算/关键词/周期引用必须全 0
SET @sql = IF((SELECT COUNT(*) FROM _tmp_cat_map m WHERE m.src_ref <> (SELECT COUNT(*) FROM bill b WHERE b.category_id = m.src_id AND b.deleted = 0)) = 0, 'SELECT 1', 'SELECT * FROM __abort__map_ref_bill');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @sql = IF((SELECT COUNT(*) FROM _tmp_cat_map m WHERE (SELECT COUNT(*) FROM budget bg WHERE bg.category_id = m.src_id AND bg.deleted = 0) <> 0) = 0, 'SELECT 1', 'SELECT * FROM __abort__map_ref_budget');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @sql = IF((SELECT COUNT(*) FROM _tmp_cat_map m WHERE (SELECT COUNT(*) FROM category_keyword ck WHERE ck.category_id = m.src_id AND ck.deleted = 0) <> 0) = 0, 'SELECT 1', 'SELECT * FROM __abort__map_ref_kw');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @sql = IF((SELECT COUNT(*) FROM _tmp_cat_map m WHERE (SELECT COUNT(*) FROM recurring_rule rr WHERE rr.category_id = m.src_id AND rr.deleted = 0) <> 0) = 0, 'SELECT 1', 'SELECT * FROM __abort__map_ref_rr');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- ---------------------------------------------------------------
-- 3. 更新 bill.category_id: 仅目标账本 deleted=0 且 category_id 命中源私有
--    只改 category_id + update_time(自动审计); 其它业务字段不主动改
-- ---------------------------------------------------------------
UPDATE bill b
JOIN _tmp_cat_map m ON b.category_id = m.src_id
SET b.category_id = m.tgt_id, b.update_time = now()
WHERE b.ledger_id = @ledger_id AND b.deleted = 0;
SET @u_affected = ROW_COUNT();
-- 影响行数必须等于总引用数 4113（缺一行即中止）
SET @sql = IF(@u_affected = 4113, 'SELECT 1', 'SELECT * FROM __abort__update_affected');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- ---------------------------------------------------------------
-- 4. 收尾断言: bill 指纹守恒(仅 category_id 与自动审计变化); 源引用归零;
--    预置活动数不变; 非目标分类引用不变; 引用表守恒
-- ---------------------------------------------------------------
SET @p_bill_rows  = (SELECT COUNT(*) FROM bill WHERE ledger_id = @ledger_id AND deleted = 0);
SET @p_ierows     = (SELECT COUNT(*) FROM bill WHERE ledger_id = @ledger_id AND deleted = 0 AND type IN (1,2));
SET @p_t7rows     = (SELECT COUNT(*) FROM bill WHERE ledger_id = @ledger_id AND deleted = 0 AND type = 7);
SET @p_sum_amount = (SELECT COALESCE(SUM(amount),0) FROM bill WHERE ledger_id = @ledger_id AND deleted = 0);
SET @p_bill_min   = (SELECT MIN(bill_time) FROM bill WHERE ledger_id = @ledger_id AND deleted = 0);
SET @p_bill_max   = (SELECT MAX(bill_time) FROM bill WHERE ledger_id = @ledger_id AND deleted = 0);
SET @p_wallets    = (SELECT COUNT(DISTINCT wallet_id) FROM bill WHERE ledger_id = @ledger_id AND deleted = 0);
-- 源私有分类引用归零
SET @p_src_refs = (
  SELECT COUNT(*) FROM bill b
   JOIN category c ON b.category_id = c.id
  WHERE b.ledger_id = @ledger_id AND b.deleted = 0
    AND c.ledger_id = @ledger_id AND c.deleted = 0
);
-- 预置活动数不变(零修改)
SET @p_preset_cnt = (SELECT COUNT(*) FROM category WHERE ledger_id = 0 AND deleted = 0);
-- 非目标分类(其它账本私有)引用不变(仍为 0)
SET @p_other_cat_refs = (
  SELECT COUNT(*) FROM bill b
   JOIN category c ON b.category_id = c.id
  WHERE b.ledger_id = @ledger_id AND b.deleted = 0
    AND c.ledger_id NOT IN (0, @ledger_id) AND c.deleted = 0
);

SET @sql = IF(@p_bill_rows = 7574, 'SELECT 1', 'SELECT * FROM __abort__post_bill_rows');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @sql = IF(@p_ierows = 7560, 'SELECT 1', 'SELECT * FROM __abort__post_income_expense_rows');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @sql = IF(@p_t7rows = 14, 'SELECT 1', 'SELECT * FROM __abort__post_type7_rows');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @sql = IF(@p_sum_amount = 3582672.06, 'SELECT 1', 'SELECT * FROM __abort__post_sum_amount');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @sql = IF(@p_bill_min = '2021-12-30 08:33:00', 'SELECT 1', 'SELECT * FROM __abort__post_bill_min_time');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @sql = IF(@p_bill_max = '2026-09-21 08:03:10', 'SELECT 1', 'SELECT * FROM __abort__post_bill_max_time');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @sql = IF(@p_wallets = 23, 'SELECT 1', 'SELECT * FROM __abort__post_wallets');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @sql = IF(@p_src_refs = 0, 'SELECT 1', 'SELECT * FROM __abort__post_src_refs_zero');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @sql = IF(@p_preset_cnt = 114, 'SELECT 1', 'SELECT * FROM __abort__post_preset_cnt');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @sql = IF(@p_other_cat_refs = 0, 'SELECT 1', 'SELECT * FROM __abort__post_other_cat_refs');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- ---------------------------------------------------------------
-- 5. 逻辑删除 55 个源私有分类（不物理删除; 预置零修改）
-- ---------------------------------------------------------------
UPDATE category c
JOIN _tmp_cat_map m ON c.id = m.src_id
SET c.deleted = 1, c.update_time = now()
WHERE c.ledger_id = @ledger_id AND c.deleted = 0;
SET @d_affected = ROW_COUNT();
SET @sql = IF(@d_affected = 55, 'SELECT 1', 'SELECT * FROM __abort__delete_cats');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @f_private_cnt = (SELECT COUNT(*) FROM category WHERE ledger_id = @ledger_id AND deleted = 0);
SET @sql = IF(@f_private_cnt = 0, 'SELECT 1', 'SELECT * FROM __abort__final_private_cnt');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

DROP TEMPORARY TABLE IF EXISTS _tmp_cat_map;

-- ---------------------------------------------------------------
-- 6. 提交与唯一成功标记
--    所有静态与运行断言（前置/映射/更新量/收尾/逻辑删除）均在 COMMIT 前完成。
--    COMMIT 成功后才输出唯一成功标记: 标记可达即证明 COMMIT 已成功持久化。
--    COMMIT 之后仅剩此 SELECT，不存在任何可能失败的语句。
--    若客户端在 COMMIT 后断连导致标记未送达，属「提交状态未知」，
--    必须做只读核验确认提交状态，禁止自动重跑/自动回滚。
-- ---------------------------------------------------------------
COMMIT;

SELECT 'MIGRATION_OK' AS status, @ledger_id AS ledger_id, 55 AS mapped_count, 4113 AS migrated_bill_refs;
