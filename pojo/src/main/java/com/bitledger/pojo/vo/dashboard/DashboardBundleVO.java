package com.bitledger.pojo.vo.dashboard;

import lombok.Data;

import java.util.List;

/**
 * dashboard 数据聚合 出参对象
 */
@Data
public class DashboardBundleVO {

    /**
     * 本月预算卡
     */
    private MonthBudgetCardVO monthBudget;

    /** 本月预算预警卡 */
    private BudgetWarningCardVO budgetWarning;

    /**
     * 本月支出卡
     */
    private MonthSimpleCardVO monthExpense;

    /**
     * 本月收入卡
     */
    private MonthSimpleCardVO monthIncome;

    /**
     * 今日卡
     */
    private TodayCardVO today;

    /**
     * 近 7 日卡
     */
    private Last7DaysCardVO last7;

    /**
     * 分类占比卡
     */
    private CategoryPieCardVO categoryPie;

    /**
     * 记账日历热力图卡
     */
    private CalendarHeatmapCardVO calendarHeatmap;

    /**
     * 分类排行卡
     */
    private LeaderboardCardVO leaderboard;

    /**
     * 分类对比卡
     */
    private CategoryCompareCardVO categoryCompare;

    /**
     * 启用的 cardCode 列表（仅真实且启用；占位卡即便 enabled=1 也不计入）
     */
    private List<String> enabledCodes;
}
