package com.bitledger.pojo.vo;

import lombok.Data;

import java.io.Serializable;

/**
 * 数据备份导入结果 出参对象（各表成功/跳过数）
 */
@Data
public class BackupImportResultVO implements Serializable {

    /**
     * 钱包导入成功数
     */
    private Integer wallets;

    /**
     * 钱包跳过数（目标账本已存在同名回收复用）
     */
    private Integer walletsSkipped;

    /**
     * 分类导入成功数
     */
    private Integer categories;

    /**
     * 分类跳过数（目标账本已存在同名复用）
     */
    private Integer categoriesSkipped;

    /**
     * 账单导入成功数
     */
    private Integer bills;

    /**
     * 账单跳过数（按重算唯一键命中已存在）
     */
    private Integer billsSkipped;

    /**
     * 预算导入成功数
     */
    private Integer budgets;

    /**
     * 标签导入成功数
     */
    private Integer tags;

    /**
     * 标签跳过数（目标账本已存在同名复用）
     */
    private Integer tagsSkipped;

    /**
     * 账单标签关联导入成功数
     */
    private Integer billTags;

    /**
     * 分类关键词映射导入成功数
     */
    private Integer categoryKeywords;

    /**
     * 分类关键词映射跳过数（撞 uk_ledger_keyword 唯一键）
     */
    private Integer categoryKeywordsSkipped;

    /**
     * 周期记账规则导入成功数
     */
    private Integer recurringRules;

    /**
     * 愿望清单导入成功数
     */
    private Integer wishlists;

    /**
     * 愿望清单跳过数（撞 uk_ledger_name 唯一键）
     */
    private Integer wishlistsSkipped;

    /**
     * 附件导入成功数（v2 写入磁盘并落库；v1 为 0）
     */
    private Integer attachments;

    /**
     * 附件跳过数（v2 目标账单+文件哈希/文件名命中既有附件，幂等去重）
     */
    private Integer attachmentsSkipped;

    /**
     * 首页数据卡片合并写入数（v2 用户级配置按 cardCode 合并；含新增+覆盖）
     */
    private Integer dashboardCards;

}