-- 账本整组排序 MySQL 集成测试专用 schema（仅合成库使用，不连接任何业务库）
DROP TABLE IF EXISTS `bill`;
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
    `currency`    varchar(8)     DEFAULT 'CNY' COMMENT '币种',
    `type`        tinyint        NOT NULL DEFAULT 0 COMMENT '钱包类型',
    `group`       tinyint        NOT NULL DEFAULT 0 COMMENT '分组',
    `status`      tinyint        NOT NULL DEFAULT 0 COMMENT '状态（0开启 1关闭）',
    `create_time` datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `creator`     varchar(64)    DEFAULT '' COMMENT '创建者',
    `updater`     varchar(64)    DEFAULT '' COMMENT '更新者',
    `deleted`     bit(1)         NOT NULL DEFAULT b'0' COMMENT '是否删除（0否 1是）',
    PRIMARY KEY (`id`),
    KEY `idx_ledger_id` (`ledger_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '钱包表';

CREATE TABLE `bill` (
    `id`          bigint         NOT NULL AUTO_INCREMENT COMMENT '账单编号',
    `ledger_id`   bigint         NOT NULL COMMENT '所属账本编号',
    `wallet_id`   bigint         NOT NULL DEFAULT 0 COMMENT '钱包编号',
    `category_id` bigint         NOT NULL DEFAULT 0 COMMENT '分类编号',
    `type`        tinyint        NOT NULL DEFAULT 0 COMMENT '类型',
    `amount`      decimal(15, 2) NOT NULL DEFAULT 0.00 COMMENT '金额',
    `bill_time`   datetime       DEFAULT NULL COMMENT '账单时间',
    `remark`      varchar(255)   DEFAULT '' COMMENT '备注',
    `create_time` datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `creator`     varchar(64)    DEFAULT '' COMMENT '创建者',
    `updater`     varchar(64)    DEFAULT '' COMMENT '更新者',
    `deleted`     bit(1)         NOT NULL DEFAULT b'0' COMMENT '是否删除（0否 1是）',
    PRIMARY KEY (`id`),
    KEY `idx_ledger_id` (`ledger_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '账单表';
