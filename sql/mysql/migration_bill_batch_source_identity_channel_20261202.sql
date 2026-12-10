-- BitLedger 批量草稿行私有规范来源身份/支付渠道（2026-12-02，additive，可重复执行）
-- 只新增 nullable 列与“提交时占用”的唯一键；不改旧列/旧键、不回填历史、不删除数据。
-- 未提交草稿 canonical_committed_key 保持 NULL，可在同一规范来源上并存；
-- 选择写入时在同一事务内设置该键，由唯一索引跨批次/跨别名兜底只写一次。
-- 旧代码可继续运行并保留新增列；回退旧代码不会自动删除列/索引。
-- 幂等：先查 information_schema；列/索引已存在且结构兼容时跳过；
-- 已存在但类型/可空性/索引形状不兼容时，用 JSON_EXTRACT 触发明确错误，不静默跳过。
-- MySQL 8.0.29 不支持 ADD COLUMN IF NOT EXISTS，也不支持 PREPARE SIGNAL，故用 JSON_EXTRACT 报错。

-- 1) source_identity_hash
SET @col_exists := (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bill_batch_row'
      AND COLUMN_NAME = 'source_identity_hash'
);
SET @col_bad := (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bill_batch_row'
      AND COLUMN_NAME = 'source_identity_hash'
      AND (DATA_TYPE <> 'char' OR CHARACTER_MAXIMUM_LENGTH <> 64 OR IS_NULLABLE <> 'YES')
);
SET @ddl := IF(@col_bad > 0,
    'SELECT JSON_EXTRACT(''structure incompatible: source_identity_hash'', ''$'')',
    IF(@col_exists = 0,
        'ALTER TABLE `bill_batch_row` ADD COLUMN `source_identity_hash` char(64) DEFAULT NULL COMMENT ''私有规范来源身份摘要（账户/平台命名空间+交易身份派生，不存明文）''',
        'SELECT 1'));
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 2) canonical_committed_key
SET @col_exists := (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bill_batch_row'
      AND COLUMN_NAME = 'canonical_committed_key'
);
SET @col_bad := (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bill_batch_row'
      AND COLUMN_NAME = 'canonical_committed_key'
      AND (DATA_TYPE <> 'char' OR CHARACTER_MAXIMUM_LENGTH <> 64 OR IS_NULLABLE <> 'YES')
);
SET @ddl := IF(@col_bad > 0,
    'SELECT JSON_EXTRACT(''structure incompatible: canonical_committed_key'', ''$'')',
    IF(@col_exists = 0,
        'ALTER TABLE `bill_batch_row` ADD COLUMN `canonical_committed_key` char(64) DEFAULT NULL COMMENT ''提交时占用的规范来源唯一键（未提交为 NULL）''',
        'SELECT 1'));
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 3) source_channel
SET @col_exists := (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bill_batch_row'
      AND COLUMN_NAME = 'source_channel'
);
SET @col_bad := (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bill_batch_row'
      AND COLUMN_NAME = 'source_channel'
      AND (DATA_TYPE <> 'varchar' OR CHARACTER_MAXIMUM_LENGTH <> 16 OR IS_NULLABLE <> 'YES')
);
SET @ddl := IF(@col_bad > 0,
    'SELECT JSON_EXTRACT(''structure incompatible: source_channel'', ''$'')',
    IF(@col_exists = 0,
        'ALTER TABLE `bill_batch_row` ADD COLUMN `source_channel` varchar(16) DEFAULT NULL COMMENT ''规范化支付渠道/资金轨道（私有，仅用于钱包轨道校验）''',
        'SELECT 1'));
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 4) canonical unique index
SET @idx_exists := (
    SELECT COUNT(*) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bill_batch_row'
      AND INDEX_NAME = 'uk_bill_batch_canonical_committed'
);
SET @idx_bad := (
    SELECT COUNT(*) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bill_batch_row'
      AND INDEX_NAME = 'uk_bill_batch_canonical_committed'
      AND (NON_UNIQUE <> 0 OR COLUMN_NAME <> 'canonical_committed_key' OR SEQ_IN_INDEX <> 1)
);
SET @ddl := IF(@idx_bad > 0,
    'SELECT JSON_EXTRACT(''structure incompatible: uk_bill_batch_canonical_committed'', ''$'')',
    IF(@idx_exists = 0,
        'ALTER TABLE `bill_batch_row` ADD UNIQUE KEY `uk_bill_batch_canonical_committed` (`canonical_committed_key`)',
        'SELECT 1'));
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
