package com.bitledger.pojo.vo;

import lombok.Data;

import java.io.Serializable;

/**
 * 数据备份导入预览 出参对象（各表条数汇总）
 */
@Data
public class BackupImportPreviewVO implements Serializable {

    /**
     * 备份文件格式版本
     */
    private Integer version;

    /**
     * 备份文件导出的源账本名称
     */
    private String sourceLedgerName;

    /**
     * 钱包条数
     */
    private Integer wallets;

    /**
     * 分类条数
     */
    private Integer categories;

    /**
     * 账单条数
     */
    private Integer bills;

    /**
     * 预算条数
     */
    private Integer budgets;

    /**
     * 标签条数
     */
    private Integer tags;

    /**
     * 账单标签关联条数
     */
    private Integer billTags;

    /**
     * 分类关键词映射条数
     */
    private Integer categoryKeywords;

    /**
     * 周期记账规则条数
     */
    private Integer recurringRules;

    /**
     * 愿望清单条数
     */
    private Integer wishlists;

    /**
     * 附件条数（仅 v2 ZIP 备份携带；v1 JSON 为 null/0）
     */
    private Integer attachments;

    /**
     * 首页数据卡片配置条数（仅 v2 ZIP 备份携带；用户级配置）
     */
    private Integer dashboardCards;

}