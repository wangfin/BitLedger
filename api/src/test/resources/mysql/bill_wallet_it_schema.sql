-- 仅用于 BillWalletMysqlIT 的专用合成库 bitledger_bill_wallet_it（默认端口 3318）。
-- 从 sql/mysql/bitledger.sql 摘取本次账单/钱包联动所需的非 MCP 表定义，
-- bill 取含 exclude_from_budget / source_type 的最终形状；不包含任何 DROP 语句。
-- 该文件只允许由测试连到专用回环库后执行，不对任何现有库整份执行。

CREATE TABLE IF NOT EXISTS `ledger` (
    `id`          bigint       NOT NULL AUTO_INCREMENT COMMENT '账本编号',
    `user_id`     bigint       NOT NULL DEFAULT 0 COMMENT '所属用户编号',
    `name`        varchar(32)  NOT NULL COMMENT '账本名称',
    `remark`      varchar(255) DEFAULT '' COMMENT '备注',
    `sort`        int          NOT NULL DEFAULT 0 COMMENT '排序',
    `status`      tinyint      NOT NULL DEFAULT 0 COMMENT '状态（0开启 1关闭）',
    `create_time` datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `creator`     varchar(64)  DEFAULT '' COMMENT '创建者',
    `updater`     varchar(64)  DEFAULT '' COMMENT '更新者',
    `deleted`     bit(1)       NOT NULL DEFAULT b'0' COMMENT '是否删除（0否 1是）',
    PRIMARY KEY (`id`),
    KEY `idx_user_id` (`user_id`)
) ENGINE = InnoDB AUTO_INCREMENT = 1 DEFAULT CHARSET = utf8mb4 COMMENT = '账本表';

CREATE TABLE IF NOT EXISTS `wallet` (
    `id`          bigint         NOT NULL AUTO_INCREMENT COMMENT '钱包编号',
    `ledger_id`   bigint         NOT NULL COMMENT '所属账本编号',
    `name`        varchar(32)    NOT NULL COMMENT '钱包名称',
    `balance`     decimal(15, 2) NOT NULL DEFAULT 0.00 COMMENT '余额',
    `currency`    varchar(8)     NOT NULL DEFAULT 'CNY' COMMENT '币种',
    `type`        tinyint        NOT NULL DEFAULT 11 COMMENT '类型（11现金 12支付宝 13微信 14银行卡 21信用卡 22花呗 23白条 31会员卡 等）',
    `group`       tinyint        NOT NULL DEFAULT 1 COMMENT '钱包分组（1资金 2信贷 3充值 4理财 5二手货物 6债务）',
    `icon`        varchar(64)    DEFAULT '' COMMENT '图标',
    `status`      tinyint        NOT NULL DEFAULT 0 COMMENT '状态（0开启 1关闭）',
    `create_time` datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `creator`     varchar(64)    DEFAULT '' COMMENT '创建者',
    `updater`     varchar(64)    DEFAULT '' COMMENT '更新者',
    `deleted`     bit(1)         NOT NULL DEFAULT b'0' COMMENT '是否删除（0否 1是）',
    PRIMARY KEY (`id`)
) ENGINE = InnoDB AUTO_INCREMENT = 1 DEFAULT CHARSET = utf8mb4 COMMENT = '钱包表';

CREATE TABLE IF NOT EXISTS `category` (
    `id`          bigint       NOT NULL AUTO_INCREMENT COMMENT '分类编号',
    `ledger_id`   bigint       NOT NULL DEFAULT 0 COMMENT '所属账本编号（0=预置分类，全局可用）',
    `parent_id`   bigint       NOT NULL DEFAULT 0 COMMENT '父分类编号（0=一级分类）',
    `name`        varchar(32)  NOT NULL COMMENT '分类名称',
    `type`        tinyint      NOT NULL COMMENT '类型（1支出 2收入）',
    `icon`        varchar(64)  DEFAULT '' COMMENT '图标',
    `sort`        int          NOT NULL DEFAULT 0 COMMENT '排序',
    `status`      tinyint      NOT NULL DEFAULT 0 COMMENT '状态（0开启 1关闭）',
    `create_time` datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `creator`     varchar(64)  DEFAULT '' COMMENT '创建者',
    `updater`     varchar(64)  DEFAULT '' COMMENT '更新者',
    `deleted`     bit(1)       NOT NULL DEFAULT b'0' COMMENT '是否删除（0否 1是）',
    PRIMARY KEY (`id`)
) ENGINE = InnoDB AUTO_INCREMENT = 1 DEFAULT CHARSET = utf8mb4 COMMENT = '收支分类表';

CREATE TABLE IF NOT EXISTS `bill` (
    `id`                 bigint         NOT NULL AUTO_INCREMENT COMMENT '账单编号',
    `ledger_id`          bigint         NOT NULL COMMENT '所属账本编号',
    `wallet_id`          bigint         NOT NULL COMMENT '钱包编号（特殊类型时为关联钱包的参照主钱包）',
    `from_wallet_id`     bigint         NOT NULL DEFAULT 0 COMMENT '关联钱包编号（0=非特殊类型）',
    `category_id`        bigint         NOT NULL COMMENT '分类编号',
    `type`               tinyint        NOT NULL COMMENT '类型（1支出 2收入 3转账 4借出 5借入 6还款 7退款）',
    `amount`             decimal(15, 2) NOT NULL COMMENT '金额',
    `bill_time`          datetime       NOT NULL COMMENT '账单时间',
    `remark`             varchar(255)   DEFAULT '' COMMENT '备注',
    `exclude_from_stat`  tinyint        NOT NULL DEFAULT 0 COMMENT '不计入收支（0否 1是）',
    `exclude_from_budget` tinyint       NOT NULL DEFAULT 0 COMMENT '不计入预算（0否 1是）',
    `source_type`        tinyint        NOT NULL DEFAULT 1 COMMENT '记录方式（1页面添加 2导入 3AI识图 4周期记账 5模板记账）',
    `unique_key`         varchar(64)    DEFAULT NULL COMMENT '导入指纹（去重唯一键，应用层生成；非导入数据 NULL）',
    `recurring_rule_id`  bigint         DEFAULT NULL COMMENT '周期记账规则编号（仅周期生成账单填充，可空）',
    `recurring_period`   varchar(10)    DEFAULT NULL COMMENT '周期记账期次标识（如 2026-08，仅周期生成账单填充，可空）',
    `create_time`        datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time`        datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `creator`            varchar(64)    DEFAULT '' COMMENT '创建者',
    `updater`            varchar(64)    DEFAULT '' COMMENT '更新者',
    `deleted`            bit(1)         NOT NULL DEFAULT b'0' COMMENT '是否删除（0否 1是）',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_recurring` (`recurring_rule_id`, `recurring_period`),
    UNIQUE KEY `uk_unique_key` (`unique_key`),
    KEY `idx_ledger_time` (`ledger_id`, `bill_time`),
    KEY `idx_wallet_time` (`wallet_id`, `bill_time`)
) ENGINE = InnoDB AUTO_INCREMENT = 1 DEFAULT CHARSET = utf8mb4 COMMENT = '收支账单表';
