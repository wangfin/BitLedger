-- ====================================================================
-- BitLedger 记账项目 - MySQL 建库脚本（完整可重放）
-- 编码：UTF-8  | 字符集：utf8mb4  | 引擎：InnoDB
-- 说明：本脚本包含全部 12 张表的完整结构（含钱包/分类/账本/账单等核心表），
--       新库直接执行即可得到与当前联调库一致的结构。
-- ====================================================================
--
-- !!! 重要：本文件仅用于「空库初始化」，包含多处 DROP TABLE IF EXISTS 破坏性语句，
--     禁止对现有生产库整文件执行（会清空重建既有表）。老库升级只能逐段手动执行
--     文件中的「幂等升级段」（information_schema 探查 + 动态 SQL，列/索引已存在则跳过），
--     且执行前先核对目标库实际结构，绝不盲跑。
-- ====================================================================

-- 创建数据库
CREATE DATABASE IF NOT EXISTS `bitledger` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;

USE `bitledger`;

-- ======================== 钱包表 ========================
DROP TABLE IF EXISTS `wallet`;
CREATE TABLE `wallet` (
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

-- ======================== 收支分类表 ========================
DROP TABLE IF EXISTS `category`;
CREATE TABLE `category` (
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

-- ======================== 账本表 ========================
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
) ENGINE = InnoDB AUTO_INCREMENT = 1 DEFAULT CHARSET = utf8mb4 COMMENT = '账本表';

-- ======================== 系统用户表 ========================
DROP TABLE IF EXISTS `system_user`;
CREATE TABLE `system_user` (
    `id`          bigint       NOT NULL AUTO_INCREMENT COMMENT '用户编号',
    `username`    varchar(32)  NOT NULL COMMENT '登录用户名',
    `password`    varchar(64)  NOT NULL COMMENT '密码（BCrypt 加密）',
    `nickname`    varchar(32)  DEFAULT '' COMMENT '昵称',
    `status`      tinyint      NOT NULL DEFAULT 0 COMMENT '状态（0开启 1关闭）',
    `theme`       varchar(8)   NOT NULL DEFAULT 'A' COMMENT '主题 A/B/C/D/E',
    `create_time` datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `creator`     varchar(64)  DEFAULT '' COMMENT '创建者',
    `updater`     varchar(64)  DEFAULT '' COMMENT '更新者',
    `deleted`     bit(1)       NOT NULL DEFAULT b'0' COMMENT '是否删除（0否 1是）',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_username` (`username`)
) ENGINE = InnoDB AUTO_INCREMENT = 1 DEFAULT CHARSET = utf8mb4 COMMENT = '系统用户表';

-- ======================== 收支账单表 ========================
DROP TABLE IF EXISTS `bill`;
CREATE TABLE `bill` (
    `id`              bigint         NOT NULL AUTO_INCREMENT COMMENT '账单编号',
    `ledger_id`       bigint         NOT NULL COMMENT '所属账本编号',
    `wallet_id`       bigint         NOT NULL COMMENT '钱包编号（特殊类型时为关联钱包的参照主钱包）',
    `from_wallet_id`  bigint         NOT NULL DEFAULT 0 COMMENT '关联钱包编号（type=3 转入 / type=4 应收款 / type=5,6 应付款，0=非特殊类型）',
    `category_id`     bigint         NOT NULL COMMENT '分类编号',
    `type`            tinyint        NOT NULL COMMENT '类型（1支出 2收入）',
    `amount`          decimal(15, 2) NOT NULL COMMENT '金额',
    `bill_time`       datetime       NOT NULL COMMENT '账单时间',
    `remark`          varchar(255)   DEFAULT '' COMMENT '备注',
    `exclude_from_stat` tinyint      NOT NULL DEFAULT 0 COMMENT '不计入收支（0否 1是）',
    `unique_key`      varchar(64)    DEFAULT NULL COMMENT '导入指纹（去重唯一键，应用层生成；非导入数据 NULL）',
    `recurring_rule_id`  bigint      DEFAULT NULL COMMENT '周期记账规则编号（仅周期生成账单填充，可空）',
    `recurring_period`   varchar(10) DEFAULT NULL COMMENT '周期记账期次标识（如 2026-08 / 2026-W34，仅周期生成账单填充，可空）',
    `create_time`     datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time`     datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `creator`         varchar(64)    DEFAULT '' COMMENT '创建者',
    `updater`         varchar(64)    DEFAULT '' COMMENT '更新者',
    `deleted`         bit(1)         NOT NULL DEFAULT b'0' COMMENT '是否删除（0否 1是）',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_recurring` (`recurring_rule_id`, `recurring_period`),
    UNIQUE KEY `uk_unique_key` (`unique_key`),
    KEY `idx_ledger_time` (`ledger_id`, `bill_time`),
    KEY `idx_wallet_time` (`wallet_id`, `bill_time`)
) ENGINE = InnoDB AUTO_INCREMENT = 1 DEFAULT CHARSET = utf8mb4 COMMENT = '收支账单表';

-- ======================== 账单图片/小票附件表 ========================
DROP TABLE IF EXISTS `bill_attachment`;
CREATE TABLE `bill_attachment` (
    `id`          bigint       NOT NULL AUTO_INCREMENT COMMENT '附件编号',
    `ledger_id`   bigint       NOT NULL COMMENT '所属账本编号（冗余，用于校验归属）',
    `bill_id`     bigint       NOT NULL COMMENT '账单编号',
    `file_name`   varchar(128) NOT NULL COMMENT '原始文件名',
    `file_path`   varchar(255) NOT NULL COMMENT '相对存储根目录的存储路径（/attachment/yyyyMM/ledgerId/uuid.ext）',
    `file_size`   bigint       NOT NULL COMMENT '文件大小（字节）',
    `create_time` datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `creator`     varchar(64)  DEFAULT '' COMMENT '创建者',
    `updater`     varchar(64)  DEFAULT '' COMMENT '更新者',
    `deleted`     bit(1)       NOT NULL DEFAULT b'0' COMMENT '是否删除（0否 1是）',
    PRIMARY KEY (`id`),
    KEY `idx_bill_id` (`bill_id`),
    KEY `idx_ledger_id` (`ledger_id`)
) ENGINE = InnoDB AUTO_INCREMENT = 1 DEFAULT CHARSET = utf8mb4 COMMENT = '账单图片/小票附件表';

-- ======================== 标签表 ========================
DROP TABLE IF EXISTS `tag`;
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
) ENGINE = InnoDB AUTO_INCREMENT = 1 DEFAULT CHARSET = utf8mb4 COMMENT = '标签表';

-- ======================== 账单标签关联表 ========================
DROP TABLE IF EXISTS `bill_tag`;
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
) ENGINE = InnoDB AUTO_INCREMENT = 1 DEFAULT CHARSET = utf8mb4 COMMENT = '账单标签关联表';

-- ======================== 分类关键词映射表 ========================
DROP TABLE IF EXISTS `category_keyword`;
CREATE TABLE `category_keyword` (
    `id`          bigint       NOT NULL AUTO_INCREMENT COMMENT '分类关键词规则编号',
    `ledger_id`   bigint       NOT NULL COMMENT '所属账本编号',
    `keyword`     varchar(32)  NOT NULL COMMENT '关键词',
    `category_id` bigint       NOT NULL COMMENT '映射分类编号',
    `sort`        int          NOT NULL DEFAULT 0 COMMENT '排序（越小越优先）',
    `create_time` datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `creator`     varchar(64)  DEFAULT '' COMMENT '创建者',
    `updater`     varchar(64)  DEFAULT '' COMMENT '更新者',
    `deleted`     bit(1)       NOT NULL DEFAULT b'0' COMMENT '是否删除（0否 1是）',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_ledger_keyword` (`ledger_id`, `keyword`),
    KEY `idx_ledger_id` (`ledger_id`)
) ENGINE = InnoDB AUTO_INCREMENT = 1 DEFAULT CHARSET = utf8mb4 COMMENT = '分类关键词映射表';

-- ======================== 预算表 ========================
DROP TABLE IF EXISTS `budget`;
CREATE TABLE `budget` (
    `id`          bigint         NOT NULL AUTO_INCREMENT COMMENT '预算编号',
    `ledger_id`   bigint         NOT NULL COMMENT '所属账本编号',
    `month`       varchar(10)    NOT NULL COMMENT '预算月份（格式 yyyy-MM）',
    `amount`      decimal(15, 2) NOT NULL COMMENT '预算金额',
    `category_id` bigint         NOT NULL DEFAULT 0 COMMENT '分类编号（0=整账本预算，>0=该分类预算）',
    `create_time` datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `creator`     varchar(64)    DEFAULT '' COMMENT '创建者',
    `updater`     varchar(64)    DEFAULT '' COMMENT '更新者',
    `deleted`     bit(1)         NOT NULL DEFAULT b'0' COMMENT '是否删除（0否 1是）',
    PRIMARY KEY (`id`),
    KEY `idx_ledger_id` (`ledger_id`),
    UNIQUE KEY `uk_ledger_month_category` (`ledger_id`, `month`, `category_id`, `deleted`)
) ENGINE = InnoDB AUTO_INCREMENT = 1 DEFAULT CHARSET = utf8mb4 COMMENT = '预算表';

-- ======================== 周期记账规则表 ========================
DROP TABLE IF EXISTS `recurring_rule`;
CREATE TABLE `recurring_rule` (
    `id`                 bigint        NOT NULL AUTO_INCREMENT COMMENT '周期记账规则编号',
    `ledger_id`          bigint        NOT NULL COMMENT '所属账本编号',
    `wallet_id`          bigint        NOT NULL COMMENT '钱包编号',
    `category_id`        bigint        NOT NULL COMMENT '分类编号',
    `type`               tinyint       NOT NULL COMMENT '类型（1支出 2收入）',
    `amount`             decimal(15,2) NOT NULL COMMENT '金额',
    `period_type`        tinyint       NOT NULL COMMENT '周期类型（1每月 2每周）',
    `day_of_month`       tinyint       DEFAULT NULL COMMENT '每月触发日（period_type=1，1-31）',
    `day_of_week`        tinyint       DEFAULT NULL COMMENT '每周触发星期（period_type=2，1-7，1=周一）',
    `remark`             varchar(255)  DEFAULT '' COMMENT '备注',
    `last_generate_time` datetime      DEFAULT NULL COMMENT '最近一次生成账单时间',
    `create_time`        datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time`        datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `creator`            varchar(64)   DEFAULT '' COMMENT '创建者',
    `updater`            varchar(64)   DEFAULT '' COMMENT '更新者',
    `deleted`            bit(1)        NOT NULL DEFAULT b'0' COMMENT '是否删除（0否 1是）',
    PRIMARY KEY (`id`),
    KEY `idx_ledger_id` (`ledger_id`)
) ENGINE = InnoDB AUTO_INCREMENT = 1 DEFAULT CHARSET = utf8mb4 COMMENT = '周期记账规则表';

-- ======================== 愿望清单表 ========================
DROP TABLE IF EXISTS `wishlist`;
CREATE TABLE `wishlist` (
    `id`            bigint        NOT NULL AUTO_INCREMENT COMMENT '愿望编号',
    `ledger_id`     bigint        NOT NULL COMMENT '所属账本编号',
    `name`          varchar(64)   NOT NULL COMMENT '愿望名称',
    `target_amount` decimal(15,2) NOT NULL COMMENT '目标金额',
    `saved_amount`  decimal(15,2) NOT NULL DEFAULT 0.00 COMMENT '已存金额',
    `deadline`      date          DEFAULT NULL COMMENT '截止日期',
    `status`        tinyint       NOT NULL DEFAULT 0 COMMENT '状态（0进行中 1已完成）',
    `remark`        varchar(255)  DEFAULT '' COMMENT '备注',
    `create_time`   datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time`   datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `creator`       varchar(64)   DEFAULT '' COMMENT '创建者',
    `updater`       varchar(64)   DEFAULT '' COMMENT '更新者',
    `deleted`       bit(1)        NOT NULL DEFAULT b'0' COMMENT '是否删除（0否 1是）',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_ledger_name` (`ledger_id`, `name`),
    KEY `idx_ledger_id` (`ledger_id`)
) ENGINE = InnoDB AUTO_INCREMENT = 1 DEFAULT CHARSET = utf8mb4 COMMENT = '愿望清单表';
-- ======================== 预置分类数据 ========================
-- 说明：114 条预置分类 seed 数据，ledger_id=0 全局可见。id 固定写入，跨环境幂等。

INSERT INTO category (id, ledger_id, parent_id, name, type, icon, sort, status)
VALUES
  (1, 0, 0, '食品餐饮', 1, 'canyinmeishi', 1, 0),
  (2, 0, 0, '购物消费', 1, 'gouwuxiaofei', 2, 0),
  (3, 0, 0, '出行交通', 1, 'jiaotongchuhang', 3, 0),
  (4, 0, 0, '汽车', 1, 'jiaotongchuhang1', 4, 0),
  (5, 0, 0, '居家生活', 1, 'qinjujiaju', 5, 0),
  (6, 0, 0, '休闲娱乐', 1, 'dianying', 6, 0),
  (7, 0, 0, '装修', 1, 'jiaju', 7, 0),
  (8, 0, 0, '软件', 1, 'bangong', 8, 0),
  (9, 0, 0, '送礼人情', 1, 'liwu', 9, 0),
  (10, 0, 0, '理财亏损', 1, 'bodongfenxi', 10, 0),
  (11, 0, 0, '文化教育', 1, 'xuexi', 11, 0),
  (12, 0, 0, '宠物', 1, 'chongwu', 12, 0),
  (13, 0, 0, '运动健身', 1, 'jianshen', 13, 0),
  (14, 0, 0, '健康医疗', 1, 'yiyuan', 14, 0),
  (15, 0, 0, '红包支出', 1, 'hongbao', 15, 0),
  (16, 0, 0, '其他支出', 1, 'qitazafei', 16, 0),
  (17, 0, 0, '收入', 2, 'yinhang', 1, 0),
  (18, 0, 0, '理财盈利', 2, 'licai', 2, 0),
  (19, 0, 0, '红包收入', 2, 'hongbao', 3, 0),
  (20, 0, 0, '其他收入', 2, 'qitazafei', 4, 0),
  (21, 0, 1, '三餐', 1, 'zhongcan', 1, 0),
  (22, 0, 1, '外卖', 1, 'hanbao', 2, 0),
  (23, 0, 1, '餐馆', 1, 'mianguan', 3, 0),
  (24, 0, 1, '咖啡奶茶', 1, 'kafeiyinpin', 4, 0),
  (25, 0, 1, '零食水果', 1, 'shuiguo', 5, 0),
  (26, 0, 1, '请客吃饭', 1, 'chushi', 6, 0),
  (27, 0, 2, '淘宝', 1, 'gouwu', 1, 0),
  (28, 0, 2, '超市', 1, 'gouwu-2', 2, 0),
  (29, 0, 2, '拼多多', 1, 'gouwu', 3, 0),
  (30, 0, 2, '京东', 1, 'gouwu', 4, 0),
  (31, 0, 2, '伴手礼', 1, 'gouwuchebanshouli', 5, 0),
  (32, 0, 2, '手机数码', 1, 'zhinengshebei', 6, 0),
  (33, 0, 3, '地铁', 1, 'deshi', 1, 0),
  (34, 0, 3, '公交', 1, 'buhang', 2, 0),
  (35, 0, 3, '打车', 1, 'deshi', 3, 0),
  (36, 0, 3, '火车', 1, 'huoche', 4, 0),
  (37, 0, 3, '高铁', 1, 'huochegaotie', 5, 0),
  (38, 0, 3, '飞机', 1, 'feiji', 6, 0),
  (39, 0, 3, '自行车', 1, 'danche', 7, 0),
  (40, 0, 3, '电瓶车', 1, 'motuo', 8, 0),
  (41, 0, 4, '停车费', 1, 'jiaotongchuhang', 1, 0),
  (42, 0, 4, '充电', 1, 'dian', 2, 0),
  (43, 0, 4, '过路费', 1, 'jiaotongchuhang', 3, 0),
  (44, 0, 4, '加油', 1, 'jiayou', 4, 0),
  (45, 0, 4, '车贷', 1, 'xinyongka', 5, 0),
  (46, 0, 4, '保养', 1, 'weixiu', 6, 0),
  (47, 0, 4, '车险', 1, 'baoxianzhengjian', 7, 0),
  (48, 0, 5, '房租房贷', 1, 'fangdai', 1, 0),
  (49, 0, 5, '电费', 1, 'dian', 2, 0),
  (50, 0, 5, '水费', 1, 'shenghuojiaofei', 3, 0),
  (51, 0, 5, '话费宽带', 1, 'shoujihuafei', 4, 0),
  (52, 0, 5, '物业费', 1, 'wuyeshenpi', 5, 0),
  (53, 0, 5, '燃气费', 1, 'kongtiaodinuan', 6, 0),
  (54, 0, 5, '家政清洁', 1, 'qingjiechuwei', 7, 0),
  (55, 0, 6, '电影', 1, 'dianying', 1, 0),
  (56, 0, 6, '游戏', 1, 'shoubing', 2, 0),
  (57, 0, 6, '演出', 1, 'maikefeng', 3, 0),
  (58, 0, 6, '旅游度假', 1, 'jingdianmenpiao', 4, 0),
  (59, 0, 6, '门票', 1, 'jingdianmenpiao', 5, 0),
  (60, 0, 6, '住宿', 1, 'zhusu', 6, 0),
  (61, 0, 6, '足浴按摩', 1, 'xizaomeirong', 7, 0),
  (62, 0, 7, '家具', 1, 'jiaju', 1, 0),
  (63, 0, 7, '家电', 1, 'jiadian', 2, 0),
  (64, 0, 7, '建材', 1, 'jiancaizhucai', 3, 0),
  (65, 0, 7, '软装', 1, 'ruanzhuangbuzhi', 4, 0),
  (66, 0, 7, '灯具', 1, 'dengjuzhaoming', 5, 0),
  (67, 0, 7, '窗帘', 1, 'qinjujiaju', 6, 0),
  (68, 0, 7, '卫浴', 1, 'weiyujieju', 7, 0),
  (69, 0, 7, '电路', 1, 'shuidiangaizao', 8, 0),
  (70, 0, 8, '会员', 1, 'quanyi', 1, 0),
  (71, 0, 8, '软件订阅', 1, 'shubiao', 2, 0),
  (72, 0, 9, '礼物', 1, 'liwu', 1, 0),
  (73, 0, 9, '请客', 1, 'hongbaolijin', 2, 0),
  (74, 0, 9, '随礼', 1, 'hongbaolijin', 3, 0),
  (75, 0, 9, '借出', 1, 'tonghangshoukuan', 4, 0),
  (76, 0, 10, '股票', 1, 'bodongfenxi', 1, 0),
  (77, 0, 10, '基金', 1, 'jijin', 2, 0),
  (78, 0, 10, '利息', 1, 'zhaiquan', 3, 0),
  (79, 0, 11, '学习资料', 1, 'tushu', 1, 0),
  (80, 0, 11, '培训考试', 1, 'bangong', 2, 0),
  (81, 0, 11, '学费', 1, 'xuexi', 3, 0),
  (82, 0, 12, '宠物粮食', 1, 'chongliangzhushi', 1, 0),
  (83, 0, 12, '宠物用品', 1, 'wanjudouchong', 2, 0),
  (84, 0, 12, '宠物医疗', 1, 'yimiaoquchong', 3, 0),
  (85, 0, 12, '宠物美容', 1, 'xizaomeirong', 4, 0),
  (86, 0, 13, '游泳', 1, 'jianshen', 1, 0),
  (87, 0, 13, '健身', 1, 'jianshen', 2, 0),
  (88, 0, 13, '跑步', 1, 'yundongzhuangbei', 3, 0),
  (89, 0, 14, '医院', 1, 'yiyuan', 1, 0),
  (90, 0, 14, '买药', 1, 'yao', 2, 0),
  (91, 0, 14, '体检', 1, 'yingyangbaojianpin', 3, 0),
  (92, 0, 15, '微信红包', 1, 'hongbao', 1, 0),
  (93, 0, 15, '活动红包', 1, 'butiehongbao', 2, 0),
  (94, 0, 16, '党费', 1, 'huiyi', 1, 0),
  (95, 0, 16, '快递', 1, 'baoguo', 2, 0),
  (96, 0, 16, '手续费', 1, 'qiandai', 3, 0),
  (97, 0, 16, '罚款赔偿', 1, 'peichangweiyuejin', 4, 0),
  (98, 0, 17, '工资', 2, 'jiangjinbutie', 1, 0),
  (99, 0, 17, '奖金', 2, 'jiangjinbutie', 2, 0),
  (100, 0, 17, '兼职外快', 2, 'bangong', 3, 0),
  (101, 0, 17, '补贴', 2, 'butiebaoxiao', 4, 0),
  (102, 0, 17, '退款', 2, 'tuikuanfanxian', 5, 0),
  (103, 0, 17, '收款', 2, 'tonghangshoukuan', 6, 0),
  (104, 0, 17, '报销', 2, 'baoxiaotuikuan', 7, 0),
  (105, 0, 17, '二手闲置', 2, 'ershouzhuanmai', 8, 0),
  (106, 0, 18, '债券', 2, 'zhaiquan', 1, 0),
  (107, 0, 18, '股票', 2, 'zoushishuju', 2, 0),
  (108, 0, 18, '基金', 2, 'jijin', 3, 0),
  (109, 0, 18, '利息', 2, 'licaichanpin', 4, 0),
  (110, 0, 18, '存款', 2, 'cunkuan', 5, 0),
  (111, 0, 19, '微信红包', 2, 'hongbao', 1, 0),
  (112, 0, 19, '活动红包', 2, 'butiehongbao', 2, 0),
  (113, 0, 20, '转账', 2, 'zhuanzhang', 1, 0),
  (114, 0, 20, '群收款', 2, 'daiyangshoukuan', 2, 0)
ON DUPLICATE KEY UPDATE
  name=VALUES(name),
  parent_id=VALUES(parent_id),
  type=VALUES(type),
  icon=VALUES(icon),
  sort=VALUES(sort),
  status=VALUES(status);

-- ======================== M1 账单字段补充（幂等升级段） ========================
-- 说明：M1 账单详情页 + 退款 + 不计入预算。为 bill 表补充 exclude_from_budget / source_type
--       两个列（初始化建表段未含这两列，仅含 exclude_from_stat）。
-- 老库升级幂等写法：MySQL 8.0 不支持 ADD COLUMN IF NOT EXISTS，故用 information_schema
--       探查 + 动态 SQL，列已存在则跳过；本段可重复执行（不会因列已存在而报错）。
-- 注意：本段是「老库升级段」，不能对整文件在现有生产库执行（上方 CREATE TABLE 含 DROP），
--       只允许单独复制本段到目标库执行。
SET @bill_cols = (
  SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE()
    AND TABLE_NAME = 'bill'
    AND COLUMN_NAME IN ('exclude_from_budget', 'source_type')
);
SET @ddl = IF(@bill_cols = 0,
  'ALTER TABLE bill '
  '  ADD COLUMN exclude_from_budget TINYINT NOT NULL DEFAULT 0 '
  '    COMMENT ''不计入预算（0否 1是）'' AFTER remark, '
  '  ADD COLUMN source_type TINYINT NOT NULL DEFAULT 1 '
  '    COMMENT ''记录方式（1页面添加 2导入 3AI识图 4周期记账 5模板记账）'' AFTER exclude_from_budget',
  IF((SELECT COUNT(*) FROM information_schema.COLUMNS
      WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bill' AND COLUMN_NAME = 'exclude_from_budget') = 0
      OR (SELECT COUNT(*) FROM information_schema.COLUMNS
          WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bill' AND COLUMN_NAME = 'source_type') = 0,
    'SELECT * FROM __abort__bill_m1_partial_columns__', -- 仅缺其中一列：需人工核对结构后手工补齐
    'SELECT 1')); -- 两列均已存在则跳过
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ======================== E2 账单"不计入收支"字段幂等迁移 ========================
-- 适用于老库升级：新增 bill.exclude_from_stat（不计入收支）
-- MySQL 通用幂等写法：MySQL 8.0 不支持 ADD COLUMN IF NOT EXISTS，
-- 故用 information_schema 探查 + 动态 SQL，列已存在则跳过（与上方用户主题字段迁移一致）。
SET @col_exists = (
  SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE()
    AND TABLE_NAME = 'bill'
    AND COLUMN_NAME = 'exclude_from_stat'
);
SET @ddl = IF(@col_exists = 0,
  'ALTER TABLE bill ADD COLUMN exclude_from_stat TINYINT NOT NULL DEFAULT 0 COMMENT ''不计入收支（0否 1是）'' AFTER remark',
  'SELECT 1'); -- 已存在则跳过
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ======================== M4 数据小卡片 ========================
CREATE TABLE IF NOT EXISTS dashboard_card (
  id BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
  user_id BIGINT NOT NULL COMMENT '用户编号',
  card_code VARCHAR(64) NOT NULL COMMENT '卡片编码（前端固定：month_budget/month_expense/month_income/today/last7/category_pie/asset_trend/...）',
  enabled TINYINT NOT NULL DEFAULT 1 COMMENT '是否启用（0否 1是）',
  sort INT NOT NULL DEFAULT 0 COMMENT '排序（前端可改）',
  creator VARCHAR(64) DEFAULT NULL COMMENT '创建人',
  create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  updater VARCHAR(64) DEFAULT NULL COMMENT '更新人',
  update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  deleted TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除',
  PRIMARY KEY (id),
  UNIQUE KEY uk_user_card (user_id, card_code, deleted)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='首页数据小卡片配置';

-- ======================== 用户主题字段幂等迁移 ========================
-- 适用于老库升级：2026-08-27 M6 主题切换新增 system_user.theme
-- MySQL 通用幂等写法：MySQL 8.0 不支持 ADD COLUMN IF NOT EXISTS
-- （真实运行证据：MySQL 8.0.29 实测该语法报 ERROR 1064，IF NOT EXISTS 是 MariaDB 方言），
-- 故用 information_schema 探查 + 动态 SQL，列已存在则跳过。
SET @col_exists = (
  SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE()
    AND TABLE_NAME = 'system_user'
    AND COLUMN_NAME = 'theme'
);
SET @ddl = IF(@col_exists = 0,
  'ALTER TABLE system_user ADD COLUMN theme varchar(8) NOT NULL DEFAULT ''A'' COMMENT ''主题 A/B/C/D/E''',
  'SELECT 1'); -- 已存在则跳过
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
-- ======================== 2026-08-28 数据治理：越权防御 + 硬编码整改 + 历史脏数据 ========================
-- 本节脚本为修复脚本，不在初始化建表路径内；老库可按需手动执行。

-- 一、清理同源 type=7 重复退款（按 remark 前缀分组，每组保留 create_time 最早一条，其余逻辑删）
-- 原理：M1 退款链路的"查 bill 表 type=7 + remark like 退款-原账单[id]%" 防重是按当前快照查，
-- 历史脏数据（已存在的两条同源退款）不会被自动清理，需手动修复。
-- 安全：仅动 type=7，deleted=0 的记录；物理删除前先 SELECT 确认。
-- 修复前先看脏数据：
-- SELECT remark, COUNT(*) cnt FROM bill
--   WHERE type = 7 AND deleted = 0 AND remark LIKE '退款-原账单%'
--   GROUP BY remark HAVING cnt > 1;

-- 修复（保留每组最早一条，按 create_time ASC + id ASC 取首条后逻辑删同组其他）：
UPDATE bill
   SET deleted = 1, update_time = NOW()
 WHERE deleted = 0
   AND type = 7
   AND remark LIKE '退款-原账单%'
   AND id NOT IN (
       SELECT min_id FROM (
           SELECT MIN(id) AS min_id
             FROM bill
            WHERE deleted = 0
              AND type = 7
              AND remark LIKE '退款-原账单%'
            GROUP BY remark
       ) AS t
   );

-- 修复后核对（同源重复应全部为 1）：
-- SELECT remark, COUNT(*) cnt FROM bill
--   WHERE type = 7 AND deleted = 0 AND remark LIKE '退款-原账单%'
--   GROUP BY remark HAVING cnt > 1;
-- 预期：0 行。

-- 二、重置 admin (id=1) 密码为 admin123
-- 重要：BCrypt 哈希是随机的（每次 hashpw 盐不同），不能直接抄网上的"通用哈希"。
-- 正确流程：先用以下 Java 片段生成 1 次，再把结果填到下方 UPDATE。
--
-- 生成片段（在项目根目录执行，依赖 service 模块的 hutool-crypto）：
-- ```java
-- import cn.hutool.crypto.digest.BCrypt;
-- public class GenAdminHash {
--     public static void main(String[] args) {
--         System.out.println(BCrypt.hashpw("admin123"));
--     }
-- }
-- ```
-- 把 println 输出（60 字符，$2a$10$ 开头）粘贴到下方 :new_hash 占位符。

-- 修复前确认 admin 存在：
-- SELECT id, username FROM system_user WHERE id = 1;

-- 修复（把 :new_hash 替换为上面生成的哈希）：
-- UPDATE system_user
--    SET password = ':new_hash', update_time = NOW()
--  WHERE id = 1 AND username = 'admin';
--
-- 验证（密码应为 admin123，登录后立即改密）：
-- SELECT id, username, LEFT(password, 7) AS hash_prefix FROM system_user WHERE id = 1;
-- 预期 hash_prefix = '$2a$10$'

-- 三、本次 SQL 变更不自动执行（用户决策：只追加不执行）
-- 运维手动执行顺序：先 SELECT 看现状 → 跑 UPDATE → 再 SELECT 核对。
-- 执行后请回填本节状态到 docs/开发功能记录.md 阶段记录。

-- ====================================================================
-- 安全收尾第 1/2 批：账务与数据库唯一性幂等升级段（2026-09-05）
-- ====================================================================
-- 背景：tag/category_keyword/wishlist 逻辑删除后因唯一键无法重建同名记录；
--       bill_tag 因 uk_bill_tag(bill_id,tag_id,deleted) 多次逻辑删后冲突；
--       budget 同账本同月同分类缺数据库级"活动记录唯一"保障。
-- 方案：与代码层"复用/恢复历史逻辑删除行"配套（服务层已实现 restore-or-insert）：
--   - tag/category_keyword/wishlist/bill_tag：不重建索引，靠服务层复用历史行解决。
--     老库若存在"同一自然键多行（含已删除行）"的历史冲突，会阻碍复用/恢复，
--     下方检测到冲突将中止（制造错误）并提示人工处理，绝不自动删除用户数据。
--   - budget：新增唯一索引 uk_ledger_month_category(ledger_id,month,category_id,deleted)，
--     保证同一账本同月同分类最多一条活动记录；同样先检测历史重复，冲突则中止。
-- 幂等写法：information_schema 探查 + PREPARE 动态 SQL（MySQL 8.0 不支持 ADD/DROP ... IF EXISTS）。

-- 一、budget 活动记录唯一索引（幂等创建；历史冲突则中止）
-- 检测历史冲突：同一账本同月同分类存在 >1 条物理记录（含活动与已删除行）。
-- 说明：含 deleted 的唯一键 (ledger_id,month,category_id,deleted) 只允许"1 活动 + 1 删除"，
--       无法支持任意次数重建；配套的服务层 restore-or-insert 保证每个自然键至多一条物理记录，
--       故迁移必须中止"同自然键多行"（含活动+删除并存）的历史数据，需人工合并去重后重跑。
SET @budget_conflict = (
  SELECT COUNT(*) FROM (
    SELECT ledger_id, month, category_id
      FROM budget
     GROUP BY ledger_id, month, category_id
    HAVING COUNT(*) > 1
  ) t
);
-- 有冲突时制造必然错误中止迁移（该表不存在），提示人工处理，不自动删数据
SET @budget_idx_exists = (
  SELECT COUNT(*) FROM information_schema.STATISTICS
   WHERE TABLE_SCHEMA = DATABASE()
     AND TABLE_NAME = 'budget'
     AND INDEX_NAME = 'uk_ledger_month_category'
);
SET @ddl = IF(@budget_conflict = 0 AND @budget_idx_exists = 0,
  'ALTER TABLE budget ADD UNIQUE INDEX uk_ledger_month_category (ledger_id, month, category_id, deleted)',
  IF(@budget_conflict = 0,
    'SELECT 1', -- 索引已存在则跳过
    'SELECT * FROM __abort__budget_duplicate_natural_key_rows__'));
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
-- 说明：若执行报 "Table '__abort__budget_duplicate_natural_key_rows__' doesn't exist"，
--       表示预算存在历史同自然键多行（含活动与已删除行），需先人工合并去重
--       （同自然键保留一条活动记录、其余逻辑删）后再重跑本节，绝不自动删除用户数据。
-- 人工核对 SQL：
-- SELECT ledger_id, month, category_id, deleted, COUNT(*) cnt
--   FROM budget GROUP BY ledger_id, month, category_id, deleted
--   ORDER BY ledger_id, month, category_id;
-- SELECT ledger_id, month, category_id, COUNT(*) cnt
--   FROM budget GROUP BY ledger_id, month, category_id HAVING COUNT(*) > 1;

-- 二、tag 历史冲突检测（同一账本同名存在 >1 行，含已删除行）→ 冲突中止并提示人工处理
SET @tag_conflict = (
  SELECT COUNT(*) FROM (
    SELECT ledger_id, name FROM tag GROUP BY ledger_id, name HAVING COUNT(*) > 1
  ) t
);
SET @ddl = IF(@tag_conflict = 0,
  'SELECT 1',
  'SELECT * FROM __abort__tag_duplicate_ledger_name_rows__');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
-- 说明：报错即表示标签存在历史重复行（含已删除），需人工合并去重后重跑；
--       若库中尚无此类冲突，本节静默通过，代码层 restore-or-insert 即可支持任意次数重建。
-- 人工核对 SQL：
-- SELECT ledger_id, name, COUNT(*) cnt
--   FROM tag GROUP BY ledger_id, name HAVING COUNT(*) > 1;

-- 三、category_keyword 历史冲突检测 → 冲突中止并提示人工处理
SET @ck_conflict = (
  SELECT COUNT(*) FROM (
    SELECT ledger_id, keyword FROM category_keyword GROUP BY ledger_id, keyword HAVING COUNT(*) > 1
  ) t
);
SET @ddl = IF(@ck_conflict = 0,
  'SELECT 1',
  'SELECT * FROM __abort__category_keyword_duplicate_ledger_keyword_rows__');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
-- 人工核对 SQL：
-- SELECT ledger_id, keyword, COUNT(*) cnt
--   FROM category_keyword GROUP BY ledger_id, keyword HAVING COUNT(*) > 1;

-- 四、wishlist 历史冲突检测 → 冲突中止并提示人工处理
SET @wl_conflict = (
  SELECT COUNT(*) FROM (
    SELECT ledger_id, name FROM wishlist GROUP BY ledger_id, name HAVING COUNT(*) > 1
  ) t
);
SET @ddl = IF(@wl_conflict = 0,
  'SELECT 1',
  'SELECT * FROM __abort__wishlist_duplicate_ledger_name_rows__');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
-- 人工核对 SQL：
-- SELECT ledger_id, name, COUNT(*) cnt
--   FROM wishlist GROUP BY ledger_id, name HAVING COUNT(*) > 1;

-- 五、bill_tag 历史冲突检测（同一 bill_id+tag_id 存在 >1 行，含已删除行）→ 冲突中止并提示人工处理
SET @bt_conflict = (
  SELECT COUNT(*) FROM (
    SELECT bill_id, tag_id FROM bill_tag GROUP BY bill_id, tag_id HAVING COUNT(*) > 1
  ) t
);
SET @ddl = IF(@bt_conflict = 0,
  'SELECT 1',
  'SELECT * FROM __abort__bill_tag_duplicate_bill_tag_rows__');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
-- 人工核对 SQL：
-- SELECT bill_id, tag_id, COUNT(*) cnt
--   FROM bill_tag GROUP BY bill_id, tag_id HAVING COUNT(*) > 1;

-- 注：以上全部为"检测即中止/静默通过"，绝不自动删除用户数据。
--     新库直接执行上方 CREATE TABLE（budget 已含唯一索引），无需跑本段检测。

-- ====================================================================
-- B 批 WebAuthn 平台认证器 + 可信设备（2026-09-09）
-- ====================================================================
-- 说明：仅 CREATE TABLE IF NOT EXISTS 两张空表，不改现有表/行；重复执行幂等。
-- 安全：私钥/生物模板不上传；服务端只存 credentialId/publicKey/userHandle/signCount/transports；
--       cookie 明文 secret 只存 SHA-256（secret_hash CHAR(64)）。
-- 索引：credential_id 唯一；secret_hash 唯一；user_id 常规索引；webauthn_credential_id 常规索引。

-- ======================== WebAuthn 平台认证凭据表 ========================
CREATE TABLE IF NOT EXISTS `system_webauthn_credential` (
    `id`                bigint       NOT NULL AUTO_INCREMENT COMMENT '凭据编号',
    `user_id`           bigint       NOT NULL COMMENT '所属用户编号',
    `credential_id`     varbinary(1024) NOT NULL COMMENT 'WebAuthn 凭据 ID（credentialId）',
    `public_key`        blob         NOT NULL COMMENT '公钥（COSE 编码 publicKey）',
    `user_handle`       varbinary(64) NOT NULL COMMENT '用户句柄（userHandle，服务端生成并稳定保存）',
    `signature_count`   bigint       NOT NULL DEFAULT 0 COMMENT '签名计数器（signatureCount，防回退）',
    `transports`        varchar(255) NOT NULL DEFAULT '' COMMENT '传输方式（JSON 数组文本，如 ["internal","hybrid"]）',
    `status`            tinyint      NOT NULL DEFAULT 0 COMMENT '状态（0启用 1关闭/撤销）',
    `last_used_time`    datetime     DEFAULT NULL COMMENT '最近一次使用时间',
    `revoked_time`      datetime     DEFAULT NULL COMMENT '撤销时间（status=1 时填写）',
    `create_time`       datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time`       datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `creator`           varchar(64)  DEFAULT '' COMMENT '创建者',
    `updater`           varchar(64)  DEFAULT '' COMMENT '更新者',
    `deleted`           bit(1)       NOT NULL DEFAULT b'0' COMMENT '是否删除（0否 1是）',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_credential_id` (`credential_id`),
    KEY `idx_user_id` (`user_id`)
) ENGINE = InnoDB AUTO_INCREMENT = 1 DEFAULT CHARSET = utf8mb4 COMMENT = 'WebAuthn 平台认证凭据表';

-- ======================== 可信设备会话表 ========================
CREATE TABLE IF NOT EXISTS `system_device_session` (
    `id`                    bigint       NOT NULL AUTO_INCREMENT COMMENT '会话编号',
    `user_id`               bigint       NOT NULL COMMENT '所属用户编号',
    `webauthn_credential_id` bigint      NOT NULL COMMENT '关联的 WebAuthn 凭据编号',
    `secret_hash`           char(64)     NOT NULL COMMENT 'Cookie 明文 secret 的 SHA-256（64 位十六进制，唯一）',
    `expires_time`          datetime     NOT NULL COMMENT '会话过期时间（绝对 30 天，不滑动）',
    `last_used_time`        datetime     DEFAULT NULL COMMENT '最近一次使用时间',
    `revoked_time`          datetime     DEFAULT NULL COMMENT '撤销时间（登出/关闭设备验证/并发轮换失效时填写）',
    `create_time`           datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time`           datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `creator`               varchar(64)  DEFAULT '' COMMENT '创建者',
    `updater`               varchar(64)  DEFAULT '' COMMENT '更新者',
    `deleted`               bit(1)       NOT NULL DEFAULT b'0' COMMENT '是否删除（0否 1是）',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_secret_hash` (`secret_hash`),
    KEY `idx_user_id` (`user_id`),
    KEY `idx_credential_id` (`webauthn_credential_id`)
) ENGINE = InnoDB AUTO_INCREMENT = 1 DEFAULT CHARSET = utf8mb4 COMMENT = '可信设备会话表（WebAuthn 解锁凭证）';

-- ====================================================================
-- MCP 只读授权 Token（2026-09-30）
-- ====================================================================
-- 说明：仅 CREATE TABLE IF NOT EXISTS 空表，不改现有表/行；重复执行幂等。
-- 安全：Token 高熵明文仅创建时展示一次，服务端只存 SHA-256 摘要（token_hash 唯一）+ 展示前缀；
--      授权绑定明确 ledger_ids（JSON 数组文本），不自动授权未来账本；scope 区分是否含账单备注；
--      普通 REST（JWT）不接受 MCP Token。本表不纳入数据备份（备份不含授权 secret，即使导出也只有摘要）。
-- ======================== MCP 只读授权 Token 表 ========================
CREATE TABLE IF NOT EXISTS `system_mcp_token` (
    `id`            bigint       NOT NULL AUTO_INCREMENT COMMENT '授权编号',
    `user_id`       bigint       NOT NULL COMMENT '所属用户编号',
    `name`          varchar(64)  NOT NULL COMMENT '授权名称（用户自定义备注，用于列表识别）',
    `token_hash`    char(64)     NOT NULL COMMENT 'Token 明文 SHA-256 摘要（64 位十六进制，唯一；明文不落库）',
    `token_prefix`  varchar(16)  NOT NULL COMMENT 'Token 明文前缀（用于列表识别，如 bmcp_a1b2c3d4e5，不泄露完整 Token）',
    `ledger_ids`    varchar(1024) NOT NULL COMMENT '授权账本编号（JSON 数组文本，如 [1,2,3]；空数组=无账本）',
    `scope`         varchar(32)  NOT NULL DEFAULT 'read' COMMENT '授权作用域（read 只读不含备注；read_with_remark 只读含账单备注）',
    `expires_time`  datetime     DEFAULT NULL COMMENT '过期时间（NULL=永不过期；当前实现创建时必填过期天数）',
    `status`        tinyint      NOT NULL DEFAULT 0 COMMENT '状态（0启用 1撤销/禁用）',
    `revoked_time`  datetime     DEFAULT NULL COMMENT '撤销时间（status=1 时填写）',
    `last_used_time` datetime    DEFAULT NULL COMMENT '最近一次使用时间（鉴权成功时更新）',
    `create_time`   datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time`   datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `creator`       varchar(64)  DEFAULT '' COMMENT '创建者',
    `updater`       varchar(64)  DEFAULT '' COMMENT '更新者',
    `deleted`       bit(1)       NOT NULL DEFAULT b'0' COMMENT '是否删除（0否 1是）',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_token_hash` (`token_hash`),
    KEY `idx_user_id` (`user_id`)
) ENGINE = InnoDB AUTO_INCREMENT = 1 DEFAULT CHARSET = utf8mb4 COMMENT = 'MCP 只读授权 Token 表';

-- ======================== 批量账单草稿（2026-11-16；仅结构同步，生产使用独立幂等迁移） ========================
DROP TABLE IF EXISTS `bill_batch`;
CREATE TABLE `bill_batch` (
    `id`                    bigint         NOT NULL AUTO_INCREMENT COMMENT '批次编号',
    `user_id`               bigint         NOT NULL COMMENT '所属用户编号',
    `ledger_id`             bigint         NOT NULL COMMENT '所属账本编号',
    `source_type`           varchar(32)    NOT NULL COMMENT '来源类型（ALIPAY_DETAIL/ALIPAY_FLOW/WECHAT_XLSX）',
    `source_account_alias`  varchar(64)    NOT NULL COMMENT '用户显式选择的来源账户别名（不是钱包）',
    `request_key`           varchar(64)    DEFAULT NULL COMMENT '上传请求幂等键（同键异内容拒绝）',
    `input_hash`            char(64)       NOT NULL COMMENT '原始上传字节 SHA-256',
    `content_hash`          char(64)       NOT NULL COMMENT '当前草稿内容 SHA-256',
    `status`                tinyint        NOT NULL DEFAULT 0 COMMENT '状态（0草稿 1已提交）',
    `version`               int            NOT NULL DEFAULT 0 COMMENT '草稿版本',
    `total_rows`            int            NOT NULL DEFAULT 0 COMMENT '源交易行数',
    `ready_rows`            int            NOT NULL DEFAULT 0 COMMENT '可提交行数',
    `pending_rows`          int            NOT NULL DEFAULT 0 COMMENT '待处理行数',
    `excluded_rows`         int            NOT NULL DEFAULT 0 COMMENT '明确不导入行数',
    `income_amount`         decimal(15, 2) NOT NULL DEFAULT 0.00 COMMENT '收入方向金额',
    `expense_amount`        decimal(15, 2) NOT NULL DEFAULT 0.00 COMMENT '支出方向金额',
    `unknown_amount`        decimal(15, 2) NOT NULL DEFAULT 0.00 COMMENT '方向未知金额',
    `expires_time`          datetime       NOT NULL COMMENT '草稿不可继续使用时间',
    `submitted_time`        datetime       DEFAULT NULL COMMENT '确认入账时间',
    `receipt`               text           COMMENT '稳定提交回执 JSON',
    `last_request_key`      varchar(64)    DEFAULT NULL COMMENT '最近一次 prepare 请求键',
    `last_request_hash`     char(64)       DEFAULT NULL COMMENT '最近一次 prepare 请求内容摘要',
    `create_time`           datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time`           datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `creator`               varchar(64)    DEFAULT '' COMMENT '创建者',
    `updater`               varchar(64)    DEFAULT '' COMMENT '更新者',
    `deleted`               bit(1)         NOT NULL DEFAULT b'0' COMMENT '是否删除（0否 1是）',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_bill_batch_request` (`user_id`, `ledger_id`, `request_key`),
    KEY `idx_bill_batch_owner` (`user_id`, `ledger_id`, `status`)
) ENGINE = InnoDB AUTO_INCREMENT = 1 DEFAULT CHARSET = utf8mb4 COMMENT = '批量账单草稿批次表';

DROP TABLE IF EXISTS `bill_batch_row`;
CREATE TABLE `bill_batch_row` (
    `id`                    bigint         NOT NULL AUTO_INCREMENT COMMENT '草稿行编号',
    `batch_id`              bigint         NOT NULL COMMENT '批次编号',
    `user_id`               bigint         NOT NULL COMMENT '所属用户编号',
    `ledger_id`             bigint         NOT NULL COMMENT '所属账本编号',
    `row_no`                int            NOT NULL COMMENT '来源交易行号（1 起）',
    `source_type`           varchar(32)    NOT NULL COMMENT '来源类型',
    `source_ref_hash`       char(64)       NOT NULL COMMENT '完整交易标识 SHA-256',
    `source_account_alias`  varchar(64)    NOT NULL COMMENT '来源账户别名',
    `occurred_at`           datetime       DEFAULT NULL COMMENT '交易时间',
    `direction`             tinyint        NOT NULL DEFAULT 0 COMMENT '方向（1支出 2收入 0未知）',
    `amount`                decimal(15, 2) DEFAULT NULL COMMENT '来源金额（正数）',
    `summary`               varchar(512)   NOT NULL DEFAULT '' COMMENT '脱敏摘要',
    `source_remark`         varchar(255)   DEFAULT NULL COMMENT '原账单有意义备注（私有；缺失商品说明时为空）',
    `status`                tinyint        NOT NULL DEFAULT 0 COMMENT '去向（0待处理 1可提交 2不导入）',
    `reason_code`           varchar(32)    DEFAULT NULL COMMENT '原因码',
    `reason_text`           varchar(255)   DEFAULT NULL COMMENT '原因说明',
    `category_id`           bigint         DEFAULT NULL COMMENT '最终分类',
    `wallet_id`             bigint         DEFAULT NULL COMMENT '最终钱包',
    `manual_edited`         bit(1)         NOT NULL DEFAULT b'0' COMMENT 'owner 手工改过',
    `bill_id`               bigint         DEFAULT NULL COMMENT '生成账单编号',
    `committed_source_key`  char(64)       DEFAULT NULL COMMENT '已提交来源唯一键',
    `create_time`           datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time`           datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `creator`               varchar(64)    DEFAULT '' COMMENT '创建者',
    `updater`               varchar(64)    DEFAULT '' COMMENT '更新者',
    `deleted`               bit(1)         NOT NULL DEFAULT b'0' COMMENT '是否删除（0否 1是）',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_bill_batch_row_no` (`batch_id`, `row_no`),
    UNIQUE KEY `uk_bill_batch_committed_source` (`committed_source_key`),
    KEY `idx_bill_batch_row_status` (`batch_id`, `status`)
) ENGINE = InnoDB AUTO_INCREMENT = 1 DEFAULT CHARSET = utf8mb4 COMMENT = '批量账单草稿行表';


