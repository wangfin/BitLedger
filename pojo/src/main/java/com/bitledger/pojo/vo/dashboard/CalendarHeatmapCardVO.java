package com.bitledger.pojo.vo.dashboard;

import lombok.Data;

import java.math.BigDecimal;
import java.util.List;

/**
 * 记账日历热力图卡片 出参对象
 *
 * <p>口径与 /stats/calendar-month 一致：月起始左闭右开，过滤 excludeFromStat=1，
 * 并补全当月 1 号至月末每一天（无账单的日期金额为 0）。
 */
@Data
public class CalendarHeatmapCardVO {

    /**
     * 月份（yyyy-MM）
     */
    private String month;

    /**
     * 当月支出合计
     */
    private BigDecimal totalExpense;

    /**
     * 当月收入合计
     */
    private BigDecimal totalIncome;

    /**
     * 当月每日收支（按日期升序，含空日 0）
     */
    private List<DayPoint> days;

    /**
     * 每日收支
     */
    @Data
    public static class DayPoint {

        /**
         * 日期（yyyy-MM-dd）
         */
        private String date;

        /**
         * 当日支出金额
         */
        private BigDecimal expense;

        /**
         * 当日收入金额
         */
        private BigDecimal income;
    }
}
