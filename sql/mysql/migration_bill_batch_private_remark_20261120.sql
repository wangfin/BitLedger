-- BitLedger 批量账单草稿行私有备注列（2026-11-20）
-- 增量迁移：只新增可空列，不回填、不改旧值、不新增索引/表；历史行为 NULL 保持为空。
-- 幂等：先查 information_schema，再执行 ALTER；可重复执行（MySQL 8.0.29 不支持 ADD COLUMN IF NOT EXISTS）。
SET @col_exists := (
    SELECT COUNT(*)
    FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'bill_batch_row'
      AND COLUMN_NAME = 'source_remark'
);
SET @ddl := IF(@col_exists = 0,
    'ALTER TABLE `bill_batch_row` ADD COLUMN `source_remark` varchar(255) DEFAULT NULL COMMENT ''原账单有意义备注（私有；缺失商品说明时为空）'' AFTER `summary`',
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
