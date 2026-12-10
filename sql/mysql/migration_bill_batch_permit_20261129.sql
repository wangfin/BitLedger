-- BitLedger 微信活动奖励一次性许可（2026-11-29，本地未发布）
-- 目的：为已提交批次中经运维签发的“其他/已到账/收入”逐笔原件提供一次性、短期、可撤销的入账许可，
--       只记录摘要与核准字段，不保存交易号明文、完整备注、凭据或配置。
-- 边界：只新增两张许可持久记录表；不改既有表结构、不改认证/权限、不改变普通草稿语义。
-- 幂等：CREATE TABLE IF NOT EXISTS；可重复执行。
CREATE TABLE IF NOT EXISTS `bill_batch_permit` (
    `id`                bigint       NOT NULL AUTO_INCREMENT COMMENT '许可编号',
    `user_id`           bigint       NOT NULL COMMENT '所属用户编号',
    `ledger_id`         bigint       NOT NULL COMMENT '所属账本编号',
    `token_id`          bigint       NOT NULL COMMENT '绑定的现有 MCP 写 Token 编号',
    `derived_batch_id`  bigint       NOT NULL COMMENT '派生草稿批次编号（只含许可选集）',
    `source_batch_ids`  varchar(255) NOT NULL COMMENT '来源批次编号（升序，逗号分隔）',
    `source_file_sha`   varchar(255) NOT NULL COMMENT '来源原件 SHA-256（升序，逗号分隔）',
    `spec_hash`         char(64)     NOT NULL COMMENT '签发规格规范化摘要',
    `alias_watermark`   char(64)     NOT NULL COMMENT '签发时已登记别名集合摘要（检测签发后新增别名）',
    `status`            tinyint      NOT NULL DEFAULT 0 COMMENT '状态（0有效 1已消费 2已撤销）',
    `expires_time`      datetime     NOT NULL COMMENT '许可过期时间',
    `owner_auth_ref`    varchar(128) NOT NULL COMMENT '运维提供的 owner 执行授权标识（审计用，不含敏感信息）',
    `consumed_time`     datetime     DEFAULT NULL COMMENT '消费时间',
    `create_time`       datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time`       datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `creator`           varchar(64)  DEFAULT '' COMMENT '创建者',
    `updater`           varchar(64)  DEFAULT '' COMMENT '更新者',
    `deleted`           bit(1)       NOT NULL DEFAULT b'0' COMMENT '是否删除（0否 1是）',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_permit_derived_batch` (`derived_batch_id`),
    KEY `idx_permit_token_status` (`token_id`, `status`)
) ENGINE = InnoDB AUTO_INCREMENT = 1 DEFAULT CHARSET = utf8mb4 COMMENT = '批量账单一次性入账许可';

CREATE TABLE IF NOT EXISTS `bill_batch_permit_row` (
    `id`                    bigint       NOT NULL AUTO_INCREMENT COMMENT '许可行编号',
    `permit_id`             bigint       NOT NULL COMMENT '许可编号',
    `user_id`               bigint       NOT NULL COMMENT '所属用户编号',
    `ledger_id`             bigint       NOT NULL COMMENT '所属账本编号',
    `row_no`                int          NOT NULL COMMENT '派生草稿行号（1 起）',
    `source_batch_id`       bigint       NOT NULL COMMENT '来源批次编号',
    `source_row_no`         int          NOT NULL COMMENT '来源批次行号',
    `source_type`           varchar(32)  NOT NULL COMMENT '来源类型',
    `source_account_alias`  varchar(64)  NOT NULL COMMENT '来源账户别名',
    `source_ref_hash`       char(64)     NOT NULL COMMENT '完整交易标识 SHA-256（不存明文）',
    `alias_variants`        text         NOT NULL COMMENT '同源跨已登记别名哈希（JSON 数组，摘要）',
    `canonical_source_key`  char(64)     NOT NULL COMMENT '平台+完整交易号（不含别名）摘要，用于跨许可同源争抢',
    `consumed_canonical_key` char(64)    DEFAULT NULL COMMENT '消费时写入的唯一同源键（并发下仅允许一次）',
    `category_id`           bigint       NOT NULL COMMENT '许可绑定的既定分类',
    `wallet_id`             bigint       NOT NULL COMMENT '许可绑定的既定钱包',
    `amount`                decimal(15, 2) NOT NULL COMMENT '不可变金额（正数）',
    `direction`             tinyint      NOT NULL COMMENT '不可变方向（1支出 2收入）',
    `occurred_at`           datetime     NOT NULL COMMENT '不可变交易时间',
    `create_time`           datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time`           datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `creator`               varchar(64)  DEFAULT '' COMMENT '创建者',
    `updater`               varchar(64)  DEFAULT '' COMMENT '更新者',
    `deleted`               bit(1)       NOT NULL DEFAULT b'0' COMMENT '是否删除（0否 1是）',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_permit_row_no` (`permit_id`, `row_no`),
    UNIQUE KEY `uk_permit_source_row` (`permit_id`, `source_batch_id`, `source_row_no`),
    UNIQUE KEY `uk_permit_consumed_canonical` (`consumed_canonical_key`)
) ENGINE = InnoDB AUTO_INCREMENT = 1 DEFAULT CHARSET = utf8mb4 COMMENT = '批量账单一次性入账许可行';
