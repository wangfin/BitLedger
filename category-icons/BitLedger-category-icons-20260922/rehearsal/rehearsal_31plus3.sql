-- =====================================================================
-- BitLedger 生产 category.icon 补齐 —— 最终返修版 SQL（供 Reviewer 审核，未执行）
-- 2026-09-23  |  Reviewer BLOCK 返修后 V2
-- 目标口径：34（日常账本 ledger_id=2092527586858618882 下：32 被未删除账单引用的
--          空 icon 分类 + 2 个分类树所需的空 icon 父分类）；不凑 35，不改其他分类。
--
-- 返修落实（V2 → V3）：
--  1) UPDATE 仅 SET c.icon=t.icon，不显式写 update_time（该列 ON UPDATE CURRENT_TIMESTAMP
--     由 MySQL 自动维护，属审计列，前后指纹排除之——已只读核对 DDL）。
--  2) 临时映射表含 ledger_id；加锁/断言/UPDATE 全部显式 c.ledger_id=t.ledger_id
--     且 t.ledger_id=2092527586858618882（= 生产实时确认的「日常」账本 id）。
--  3) 新增批准 icon 集合白名单临时表，断言每个映射 icon ∈ 白名单（非仅非空）。
--  4) 非目标 category 全业务字段（id/ledger_id/parent_id/name/type/icon/sort/status/
--     creator/updater/deleted，排除 create_time/update_time 时间审计列）稳定排序
--     完整 SHA-256 前后指纹 + 行数一致；34 目标除 icon 外同字段前后指纹，
--     确保 UPDATE 只改变 icon（update_time 自动审计除外）。
--  5) 并发门禁：外部受控执行脚本停后端并验证（SQL 内仍 FOR UPDATE 锁目标，不用全表锁）。
--  6) 精确组成断言（V3 新增）：直接被未删除 bill 引用的目标恰 32；父类目标恰 2；
--     两集合互斥（A∩B=0）；合计 34。父类断言强制 cc.ledger_id=c.ledger_id，
--     子分类 bill 按目标账本口径（b2.ledger_id=2092527586858618882）。
--  7) 执行顺序/强校验/finally 重启见 category_icon_fix_run.sh（仓库外）。
--
-- 安全：单事务；会话 TEMPORARY 表（不建持久对象）；无 IGNORE/UPSERT；
--       任一断言失败 → 查询不存在表制造错误 → 客户端非零 → 事务回滚；成功输出 COMMIT_OK。
-- =====================================================================

START TRANSACTION;

-- [31+3 演练变体] A=31(移除4037), B=3(加入4045) → 断言3a=32 失败 → 回滚
-- 断言 0：目标账本存在且状态正常（status=0, deleted=0）
-- 注：ledger_id=2092527586858618882 由生产只读确认即「日常」账本（name='日常'），
--     SQL 内避免中文字面量以防客户端连接字符集差异导致断言失效（名称核对见审阅记录）。
SELECT COUNT(*) INTO @l FROM ledger
WHERE id=2092527586858618882 AND status=0 AND CAST(deleted AS UNSIGNED)=0;
SET @abort_sql := IF(@l=1, 'SELECT 1', 'SELECT * FROM __abort__ledger_status__');
PREPARE s FROM @abort_sql; EXECUTE s; DEALLOCATE PREPARE s;

-- 会话级临时映射表（含 ledger_id，不创建持久对象）
CREATE TEMPORARY TABLE tmp_icon_map (
  cat_id BIGINT PRIMARY KEY,
  ledger_id BIGINT NOT NULL,
  icon VARCHAR(64) NOT NULL
) ENGINE=InnoDB;

INSERT INTO tmp_icon_map (cat_id, ledger_id, icon) VALUES
  (2091896517125804036,2092527586858618882,'qitazafei'),
  (2091896517125804038,2092527586858618882,'zhangben'),
  (2091896517125804039,2092527586858618882,'yao'),
  (2091896517125804042,2092527586858618882,'canyinmeishi'),
  (2091896517125804046,2092527586858618882,'chongwu'),
  (2091896517125804048,2092527586858618882,'yinhang'),
  (2091896517125804049,2092527586858618882,'liwu'),
  (2091896517125804050,2092527586858618882,'hongbao'),
  (2091896517125804051,2092527586858618882,'gouwu'),
  (2091896517125804053,2092527586858618882,'jiaotongchuhang'),
  (2091896517125804054,2092527586858618882,'cunkuan'),
  (2091896517125804056,2092527586858618882,'canyinmeishi'),
  (2091896517125804057,2092527586858618882,'jiaotongchuhang1'),
  (2091896517125804063,2092527586858618882,'chongwu'),
  (2091896517125804066,2092527586858618882,'hongbao'),
  (2091896517125804068,2092527586858618882,'chongwu'),
  (2091896517125804069,2092527586858618882,'canyinmeishi'),
  (2091896517125804070,2092527586858618882,'canyinmeishi'),
  (2091896517125804074,2092527586858618882,'dianying'),
  (2091896517125804077,2092527586858618882,'xizaomeirong'),
  (2091896517125804079,2092527586858618882,'zhuanzhang'),
  (2091896517125804083,2092527586858618882,'xuexi'),
  (2091896517125804084,2092527586858618882,'dangao'),
  (2091896517125804085,2092527586858618882,'qinjujiaju'),
  (2091896517125804086,2092527586858618882,'daiyangshoukuan'),
  (2091896517125804087,2092527586858618882,'shenghuojiaofei'),
  (2091896517125804089,2092527586858618882,'yinhang'),
  (2091896517125804092,2092527586858618882,'chongwu'),
  (2091896517125804093,2092527586858618882,'canyinmeishi'),
  (2091896517125804095,2092527586858618882,'xinyongkahuankuan'),
  (2091896517125804097,2092527586858618882,'gouwuxiaofei'),
  (2091896517125804100,2092527586858618882,'hongbao'),
  (2091896517125804101,2092527586858618882,'hongbao'),
  (2091896517125804045,2092527586858618882,'chongwu');

-- 会话级 icon 白名单临时表：本次批准 icon 集合（与 manifest 一致）
CREATE TEMPORARY TABLE tmp_icon_whitelist (
  icon VARCHAR(64) PRIMARY KEY
) ENGINE=InnoDB;

INSERT INTO tmp_icon_whitelist (icon) VALUES
  ('baoxian'),('canyinmeishi'),('chongwu'),('cunkuan'),('daiyangshoukuan'),
  ('dangao'),('dianying'),('gouwu'),('gouwuxiaofei'),('hongbao'),
  ('jiaotongchuhang'),('jiaotongchuhang1'),('liwu'),('qinjujiaju'),('qitazafei'),
  ('shenghuojiaofei'),('xinyongkahuankuan'),('xizaomeirong'),('xuexi'),('yao'),
  ('yinhang'),('zhangben'),('zhuanzhang');

-- 更新前加锁：锁定目标账本下的全部目标分类行（按 ledger_id + cat_id）
SELECT id FROM category c JOIN tmp_icon_map t ON t.cat_id=c.id AND t.ledger_id=c.ledger_id
WHERE c.ledger_id=2092527586858618882 FOR UPDATE;

-- 断言 1：目标数 = 34
SELECT COUNT(*) INTO @n FROM tmp_icon_map WHERE ledger_id=2092527586858618882;
SET @abort_sql := IF(@n=34, 'SELECT 1', 'SELECT * FROM __abort__target_count__');
PREPARE s FROM @abort_sql; EXECUTE s; DEALLOCATE PREPARE s;

-- 断言 2：全部目标存在、属于目标账本、未删除、icon 仍空
SELECT COUNT(*) INTO @m FROM category c JOIN tmp_icon_map t ON t.cat_id=c.id AND t.ledger_id=c.ledger_id
WHERE c.ledger_id=2092527586858618882 AND c.deleted=0 AND (c.icon IS NULL OR c.icon='');
SET @abort_sql := IF(@m=@n, 'SELECT 1', 'SELECT * FROM __abort__target_state__');
PREPARE s FROM @abort_sql; EXECUTE s; DEALLOCATE PREPARE s;

-- 断言 3：精确组成断言 —— 目标集合 = A(直接被未删除 bill 引用的目标，恰 32) ∪ B(父类目标，恰 2)，
--          A∩B=∅，合计 34。父类定义：不直接被引用，但存在同账本(cc.ledger_id=c.ledger_id)
--          且其子分类被「目标账本口径」未删除 bill 引用（b2.ledger_id=2092527586858618882）。
-- 3a) A：直接被目标账本未删除 bill 引用的目标分类数（=32）
SELECT COUNT(*) INTO @rA FROM category c JOIN tmp_icon_map t ON t.cat_id=c.id AND t.ledger_id=c.ledger_id
WHERE c.ledger_id=2092527586858618882
  AND EXISTS (SELECT 1 FROM bill b WHERE b.category_id=c.id AND b.deleted=0 AND b.ledger_id=c.ledger_id);
SET @abort_sql := IF(@rA=32, 'SELECT 1', 'SELECT * FROM __abort__ref_direct_32__');
PREPARE s FROM @abort_sql; EXECUTE s; DEALLOCATE PREPARE s;

-- 3b) B：父类目标数（不直接被引用，但有同账本被引用子分类；子分类 bill 属目标账本口径）（=2）
SELECT COUNT(*) INTO @rB FROM category c JOIN tmp_icon_map t ON t.cat_id=c.id AND t.ledger_id=c.ledger_id
WHERE c.ledger_id=2092527586858618882
  AND NOT EXISTS (SELECT 1 FROM bill b WHERE b.category_id=c.id AND b.deleted=0 AND b.ledger_id=c.ledger_id)
  AND EXISTS (SELECT 1 FROM category cc
              WHERE cc.parent_id=c.id AND cc.deleted=0 AND cc.ledger_id=c.ledger_id
                AND EXISTS (SELECT 1 FROM bill b2
                            WHERE b2.category_id=cc.id AND b2.deleted=0
                              AND b2.ledger_id=2092527586858618882 AND b2.ledger_id=cc.ledger_id));
SET @abort_sql := IF(@rB=2, 'SELECT 1', 'SELECT * FROM __abort__parent_2__');
PREPARE s FROM @abort_sql; EXECUTE s; DEALLOCATE PREPARE s;

-- 3c) 集合划分完备 + 互斥：既不被直接引用、也不是（有被引用子分类的）父类的目标数=0
--     （A=直接引用、B=不直接引用的父类，二者条件互斥：B 显式排除直接引用；
--      完备性=每个目标至少落入其一，故 A+B=34 且无"两者皆非"即互斥无重叠）
SELECT COUNT(*) INTO @rAB FROM category c JOIN tmp_icon_map t ON t.cat_id=c.id AND t.ledger_id=c.ledger_id
WHERE c.ledger_id=2092527586858618882
  AND NOT EXISTS (SELECT 1 FROM bill b WHERE b.category_id=c.id AND b.deleted=0 AND b.ledger_id=c.ledger_id)
  AND NOT EXISTS (SELECT 1 FROM category cc
                  WHERE cc.parent_id=c.id AND cc.deleted=0 AND cc.ledger_id=c.ledger_id
                    AND EXISTS (SELECT 1 FROM bill b2
                                WHERE b2.category_id=cc.id AND b2.deleted=0
                                  AND b2.ledger_id=2092527586858618882 AND b2.ledger_id=cc.ledger_id));
SET @abort_sql := IF(@rAB=0, 'SELECT 1', 'SELECT * FROM __abort__ref_parent_overlap__');
PREPARE s FROM @abort_sql; EXECUTE s; DEALLOCATE PREPARE s;

-- 3d) 合计：A+B=34（=@n，临时映射表全量）
SET @abort_sql := IF(@rA+@rB=@n AND @n=34, 'SELECT 1', 'SELECT * FROM __abort__composition_total__');
PREPARE s FROM @abort_sql; EXECUTE s; DEALLOCATE PREPARE s;

-- 断言 4：每个映射 icon ∈ 批准白名单（非仅非空）
SELECT COUNT(*) INTO @w FROM tmp_icon_map t
LEFT JOIN tmp_icon_whitelist w ON w.icon=t.icon
WHERE w.icon IS NULL;
SET @abort_sql := IF(@w=0, 'SELECT 1', 'SELECT * FROM __abort__icon_whitelist__');
PREPARE s FROM @abort_sql; EXECUTE s; DEALLOCATE PREPARE s;

-- 快照（UPDATE 前）：
--   a) bill 行数与金额汇总（断言 UPDATE 后不变）
SELECT COUNT(*), COALESCE(SUM(amount),0) INTO @b_cnt, @b_sum
FROM bill WHERE ledger_id=2092527586858618882 AND deleted=0;

--   b) 非目标 category 全业务字段稳定排序 SHA-256 指纹 + 行数
--      （排除 create_time/update_time 时间审计列；deleted 即 delete_flag）
SET SESSION group_concat_max_len = 1048576;
SELECT COUNT(*) INTO @nt_cnt FROM category c
LEFT JOIN tmp_icon_map t ON t.cat_id=c.id AND t.ledger_id=c.ledger_id
WHERE c.ledger_id=2092527586858618882 AND c.deleted=0 AND t.cat_id IS NULL;
SELECT SHA2(GROUP_CONCAT(
         CONCAT_WS('|',
           c.id, c.ledger_id, c.parent_id, c.name, c.type, c.icon, c.sort,
           c.status, c.creator, c.updater, CAST(c.deleted AS UNSIGNED))
         ORDER BY c.id SEPARATOR '\n'
       ), 256) INTO @nt_fp
FROM category c
LEFT JOIN tmp_icon_map t ON t.cat_id=c.id AND t.ledger_id=c.ledger_id
WHERE c.ledger_id=2092527586858618882 AND c.deleted=0 AND t.cat_id IS NULL;

-- 未截断断言：单行 SUM（不重复 join 临时表，规避 MySQL 1137 临时表 reopen 限制），
--            估算长度 = SUM(LENGTH(concat)) + 行数*分隔符长度 ≤ group_concat_max_len
SELECT SUM(LENGTH(CONCAT_WS('|',
         c.id, c.ledger_id, c.parent_id, c.name, c.type, c.icon, c.sort,
         c.status, c.creator, c.updater, CAST(c.deleted AS UNSIGNED)))) + @nt_cnt * 2
       INTO @nt_fp_len
FROM category c
LEFT JOIN tmp_icon_map t ON t.cat_id=c.id AND t.ledger_id=c.ledger_id
WHERE c.ledger_id=2092527586858618882 AND c.deleted=0 AND t.cat_id IS NULL;
SET @abort_sql := IF(IFNULL(@nt_fp_len,0) <= 1048576, 'SELECT 1', 'SELECT * FROM __abort__nt_group_concat_truncated__');
PREPARE s FROM @abort_sql; EXECUTE s; DEALLOCATE PREPARE s;

--   c) 34 目标除 icon 外字段稳定排序 SHA-256 指纹 + 行数
SELECT COUNT(*) INTO @tg_cnt FROM tmp_icon_map WHERE ledger_id=2092527586858618882;
SELECT SHA2(GROUP_CONCAT(
         CONCAT_WS('|',
           c.id, c.ledger_id, c.parent_id, c.name, c.type, c.sort,
           c.status, c.creator, c.updater, CAST(c.deleted AS UNSIGNED))
         ORDER BY c.id SEPARATOR '\n'
       ), 256) INTO @tg_fp
FROM category c JOIN tmp_icon_map t ON t.cat_id=c.id AND t.ledger_id=c.ledger_id
WHERE c.ledger_id=2092527586858618882;
SELECT SUM(LENGTH(CONCAT_WS('|',
         c.id, c.ledger_id, c.parent_id, c.name, c.type, c.sort,
         c.status, c.creator, c.updater, CAST(c.deleted AS UNSIGNED)))) + @tg_cnt * 2
       INTO @tg_fp_len
FROM category c JOIN tmp_icon_map t ON t.cat_id=c.id AND t.ledger_id=c.ledger_id
WHERE c.ledger_id=2092527586858618882;
SET @abort_sql := IF(IFNULL(@tg_fp_len,0) <= 1048576, 'SELECT 1', 'SELECT * FROM __abort__tg_group_concat_truncated__');
PREPARE s FROM @abort_sql; EXECUTE s; DEALLOCATE PREPARE s;

-- UPDATE 仅改 category.icon（update_time 由 ON UPDATE CURRENT_TIMESTAMP 自动维护，审计列）
UPDATE category c JOIN tmp_icon_map t ON t.cat_id=c.id AND t.ledger_id=c.ledger_id
SET c.icon=t.icon
WHERE c.ledger_id=2092527586858618882 AND c.deleted=0 AND (c.icon IS NULL OR c.icon='');

-- 断言 5：ROW_COUNT = 34
SET @rc := ROW_COUNT();
SET @abort_sql := IF(@rc=34, 'SELECT 1', 'SELECT * FROM __abort__rowcount__');
PREPARE s FROM @abort_sql; EXECUTE s; DEALLOCATE PREPARE s;

-- 断言 6：更新后目标账本「被引用空 icon」= 0
SELECT COUNT(*) INTO @e FROM category c
WHERE c.deleted=0 AND (c.icon IS NULL OR c.icon='') AND c.ledger_id=2092527586858618882
  AND EXISTS (SELECT 1 FROM bill b WHERE b.category_id=c.id AND b.deleted=0 AND b.ledger_id=c.ledger_id);
SET @abort_sql := IF(@e=0, 'SELECT 1', 'SELECT * FROM __abort__remaining_empty__');
PREPARE s FROM @abort_sql; EXECUTE s; DEALLOCATE PREPARE s;

-- 断言 7：bill 行数与金额汇总不变
SELECT COUNT(*), COALESCE(SUM(amount),0) INTO @b_cnt2, @b_sum2
FROM bill WHERE ledger_id=2092527586858618882 AND deleted=0;
SET @abort_sql := IF(@b_cnt2=@b_cnt AND @b_sum2=@b_sum, 'SELECT 1', 'SELECT * FROM __abort__bill_unchanged__');
PREPARE s FROM @abort_sql; EXECUTE s; DEALLOCATE PREPARE s;

-- 断言 8a：非目标 category 指纹不变（行数 + SHA-256）
SELECT COUNT(*) INTO @nt_cnt2 FROM category c
LEFT JOIN tmp_icon_map t ON t.cat_id=c.id AND t.ledger_id=c.ledger_id
WHERE c.ledger_id=2092527586858618882 AND c.deleted=0 AND t.cat_id IS NULL;
SELECT SHA2(GROUP_CONCAT(
         CONCAT_WS('|',
           c.id, c.ledger_id, c.parent_id, c.name, c.type, c.icon, c.sort,
           c.status, c.creator, c.updater, CAST(c.deleted AS UNSIGNED))
         ORDER BY c.id SEPARATOR '\n'
       ), 256) INTO @nt_fp2
FROM category c
LEFT JOIN tmp_icon_map t ON t.cat_id=c.id AND t.ledger_id=c.ledger_id
WHERE c.ledger_id=2092527586858618882 AND c.deleted=0 AND t.cat_id IS NULL;
SET @abort_sql := IF(@nt_cnt2=@nt_cnt AND @nt_fp2=@nt_fp, 'SELECT 1', 'SELECT * FROM __abort__nontarget_changed__');
PREPARE s FROM @abort_sql; EXECUTE s; DEALLOCATE PREPARE s;

-- 断言 8b：34 目标除 icon 外字段指纹不变（行数 + SHA-256；仅 icon 改变）
SELECT COUNT(*) INTO @tg_cnt2 FROM tmp_icon_map WHERE ledger_id=2092527586858618882;
SELECT SHA2(GROUP_CONCAT(
         CONCAT_WS('|',
           c.id, c.ledger_id, c.parent_id, c.name, c.type, c.sort,
           c.status, c.creator, c.updater, CAST(c.deleted AS UNSIGNED))
         ORDER BY c.id SEPARATOR '\n'
       ), 256) INTO @tg_fp2
FROM category c JOIN tmp_icon_map t ON t.cat_id=c.id AND t.ledger_id=c.ledger_id
WHERE c.ledger_id=2092527586858618882;
SET @abort_sql := IF(@tg_cnt2=@tg_cnt AND @tg_fp2=@tg_fp, 'SELECT 1', 'SELECT * FROM __abort__target_other_fields_changed__');
PREPARE s FROM @abort_sql; EXECUTE s; DEALLOCATE PREPARE s;

-- 全部断言通过 → COMMIT
COMMIT;
SELECT 'COMMIT_OK' AS result;
