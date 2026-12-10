-- 多账本日历范围 MySQL 集成测试专用 schema（仅合成库使用，不连接任何业务库）
DROP TABLE IF EXISTS `bill_tag`;
DROP TABLE IF EXISTS `tag`;
DROP TABLE IF EXISTS `bill`;
DROP TABLE IF EXISTS `category`;
DROP TABLE IF EXISTS `wallet`;
DROP TABLE IF EXISTS `ledger`;

CREATE TABLE `ledger` (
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
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '账本表';

CREATE TABLE `wallet` (
    `id`          bigint         NOT NULL AUTO_INCREMENT COMMENT '钱包编号',
    `ledger_id`   bigint         NOT NULL COMMENT '所属账本编号',
    `name`        varchar(32)    NOT NULL COMMENT '钱包名称',
    `balance`     decimal(15, 2) NOT NULL DEFAULT 0.00 COMMENT '余额',
    `currency`    varchar(8)     NOT NULL DEFAULT 'CNY' COMMENT '币种',
    `type`        tinyint        NOT NULL DEFAULT 11 COMMENT '钱包类型',
    `group`       tinyint        NOT NULL DEFAULT 1 COMMENT '分组',
    `icon`        varchar(64)    DEFAULT '' COMMENT '图标',
    `status`      tinyint        NOT NULL DEFAULT 0 COMMENT '状态（0开启 1关闭）',
    `create_time` datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `creator`     varchar(64)    DEFAULT '' COMMENT '创建者',
    `updater`     varchar(64)    DEFAULT '' COMMENT '更新者',
    `deleted`     bit(1)         NOT NULL DEFAULT b'0' COMMENT '是否删除（0否 1是）',
    PRIMARY KEY (`id`),
    KEY `idx_ledger_id` (`ledger_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '钱包表';

CREATE TABLE `category` (
    `id`          bigint       NOT NULL AUTO_INCREMENT COMMENT '分类编号',
    `ledger_id`   bigint       NOT NULL DEFAULT 0 COMMENT '所属账本编号（0=预置分类）',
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
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '收支分类表';

CREATE TABLE `tag` (
    `id`          bigint       NOT NULL AUTO_INCREMENT COMMENT '标签编号',
    `ledger_id`   bigint       NOT NULL COMMENT '所属账本编号',
    `name`        varchar(32)  NOT NULL COMMENT '标签名称',
    `create_time` datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `creator`     varchar(64)  DEFAULT '' COMMENT '创建者',
    `updater`     varchar(64)  DEFAULT '' COMMENT '更新者',
    `deleted`     bit(1)       NOT NULL DEFAULT b'0' COMMENT '是否删除（0否 1是）',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_ledger_name` (`ledger_id`, `name`),
    KEY `idx_ledger_id` (`ledger_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '标签表';

CREATE TABLE `bill_tag` (
    `id`          bigint       NOT NULL AUTO_INCREMENT COMMENT '编号',
    `ledger_id`   bigint       NOT NULL COMMENT '所属账本编号（冗余）',
    `bill_id`     bigint       NOT NULL COMMENT '账单编号',
    `tag_id`      bigint       NOT NULL COMMENT '标签编号',
    `create_time` datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `creator`     varchar(64)  DEFAULT '' COMMENT '创建者',
    `updater`     varchar(64)  DEFAULT '' COMMENT '更新者',
    `deleted`     bit(1)       NOT NULL DEFAULT b'0' COMMENT '是否删除（0否 1是）',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_bill_tag` (`bill_id`, `tag_id`, `deleted`),
    KEY `idx_ledger_tag` (`ledger_id`, `tag_id`),
    KEY `idx_bill_id` (`bill_id`),
    KEY `idx_tag_id` (`tag_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '账单标签关联表';

CREATE TABLE `bill` (
    `id`                bigint         NOT NULL AUTO_INCREMENT COMMENT '账单编号',
    `ledger_id`         bigint         NOT NULL COMMENT '所属账本编号',
    `wallet_id`         bigint         NOT NULL COMMENT '钱包编号',
    `from_wallet_id`    bigint         NOT NULL DEFAULT 0 COMMENT '关联钱包编号',
    `category_id`       bigint         NOT NULL COMMENT '分类编号',
    `type`              tinyint        NOT NULL COMMENT '类型',
    `amount`            decimal(15, 2) NOT NULL COMMENT '金额',
    `bill_time`         datetime       NOT NULL COMMENT '账单时间',
    `remark`            varchar(255)   DEFAULT '' COMMENT '备注',
    `exclude_from_stat` tinyint        NOT NULL DEFAULT 0 COMMENT '不计入收支（0否 1是）',
    `exclude_from_budget` tinyint      NOT NULL DEFAULT 0 COMMENT '不计入预算（0否 1是）',
    `source_type`       tinyint        NOT NULL DEFAULT 1 COMMENT '记录方式（1页面添加 2导入 3AI识图 4周期记账 5模板记账）',
    `unique_key`        varchar(64)    DEFAULT NULL COMMENT '导入指纹',
    `recurring_rule_id` bigint         DEFAULT NULL COMMENT '周期记账规则编号',
    `recurring_period`  varchar(10)    DEFAULT NULL COMMENT '周期记账期次标识',
    `create_time`       datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time`       datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `creator`           varchar(64)    DEFAULT '' COMMENT '创建者',
    `updater`           varchar(64)    DEFAULT '' COMMENT '更新者',
    `deleted`           bit(1)         NOT NULL DEFAULT b'0' COMMENT '是否删除（0否 1是）',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_unique_key` (`unique_key`),
    UNIQUE KEY `uk_recurring` (`recurring_rule_id`, `recurring_period`),
    KEY `idx_ledger_time` (`ledger_id`, `bill_time`),
    KEY `idx_wallet_time` (`wallet_id`, `bill_time`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '收支账单表';
