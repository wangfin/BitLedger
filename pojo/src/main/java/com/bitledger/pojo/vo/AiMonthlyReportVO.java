package com.bitledger.pojo.vo;

import lombok.Data;

import java.util.List;

/**
 * AI 月度报告 出参对象
 */
@Data
public class AiMonthlyReportVO {

    /**
     * 月份（yyyy-MM）
     */
    private String month;

    /**
     * AI 生成的月度报告文本
     */
    private String report;

    /**
     * 本月收支汇总
     */
    private StatsSummaryVO currentSummary;

    /**
     * 上月收支汇总
     */
    private StatsSummaryVO lastSummary;

    /**
     * 本月分类占比快照（前 5，支出）
     */
    private List<StatsCategorySummaryVO> categoryList;

    /**
     * 本月支出趋势提炼（上/中/下旬合计 + 单日最高）
     */
    private TrendSummary trendSummary;

    /**
     * 分类环比异常清单（本月 vs 上月变化最大，增长/下降各 Top3）
     */
    private List<CategoryCompare> categoryCompare;

    /**
     * 本月标签占比 Top（支出）
     */
    private List<StatsTagSummaryVO> tagList;

    /**
     * 本月支出趋势提炼
     */
    @Data
    public static class TrendSummary {
        /** 上旬（1-10 日）支出合计 */
        private java.math.BigDecimal firstPeriodExpense;
        /** 中旬（11-20 日）支出合计 */
        private java.math.BigDecimal midPeriodExpense;
        /** 下旬（21-月末）支出合计 */
        private java.math.BigDecimal lastPeriodExpense;
        /** 单日最高支出日期（yyyy-MM-dd） */
        private String peakDay;
        /** 单日最高支出金额 */
        private java.math.BigDecimal peakDayExpense;
    }

    /**
     * 分类环比对比项
     */
    @Data
    public static class CategoryCompare {
        /** 分类名称 */
        private String categoryName;
        /** 本月金额 */
        private java.math.BigDecimal currentAmount;
        /** 上月金额 */
        private java.math.BigDecimal lastAmount;
        /** 变化金额（本月-上月） */
        private java.math.BigDecimal changeAmount;
        /** 变化率（小数，如 0.38 表示 +38%；上月为 0 时取 null） */
        private java.math.BigDecimal changeRate;
    }

}