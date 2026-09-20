package com.bitledger.pojo.vo;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 多账本场景组合 出参对象
 * <p>所有金额/笔数/账本小计均由后端统计层计算（过滤 deleted、exclude_from_stat，只统计 type1/2），
 * AI 仅对已聚合数字生成 3~5 句解释；场景不持久化、不自动打标签。
 */
@Data
public class AiSceneReportVO {

    /**
     * 场景名称（透传入参）
     */
    private String sceneName;

    /**
     * 统计开始时间（含）
     */
    private LocalDateTime start;

    /**
     * 统计结束时间（不含）
     */
    private LocalDateTime end;

    /**
     * 合并总支出
     */
    private BigDecimal totalIncome;

    /**
     * 合并总收入
     */
    private BigDecimal totalExpense;

    /**
     * 合并结余（总收入 - 总支出）
     */
    private BigDecimal balance;

    /**
     * 合并账单笔数（type1/2 合计）
     */
    private Long billCount;

    /**
     * 各账本小计（每账本收入/支出/结余/笔数）
     */
    private List<LedgerSummary> ledgerList;

    /**
     * AI 生成的 3~5 句场景解释（只引用后端聚合数字）
     */
    private String summary;

    /**
     * 单账本小计
     */
    @Data
    public static class LedgerSummary {
        /** 账本编号 */
        private Long ledgerId;
        /** 账本名称 */
        private String ledgerName;
        /** 账本收入 */
        private BigDecimal income;
        /** 账本支出 */
        private BigDecimal expense;
        /** 账本结余（收入 - 支出） */
        private BigDecimal balance;
        /** 账本账单笔数（type1/2 合计） */
        private Long billCount;
        /** 账本收入占比（占合并总收入百分比，后端计算，保留 2 位小数，如 65.00 表示 65%） */
        private BigDecimal incomeRatio;
        /** 账本支出占比（占合并总支出百分比，后端计算，保留 2 位小数） */
        private BigDecimal expenseRatio;
    }

}
