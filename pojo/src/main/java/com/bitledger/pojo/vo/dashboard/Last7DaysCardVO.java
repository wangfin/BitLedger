package com.bitledger.pojo.vo.dashboard;

import lombok.Data;

import java.math.BigDecimal;
import java.util.List;

/**
 * 近 7 日卡片 出参对象
 */
@Data
public class Last7DaysCardVO {

    /**
     * 7 日总支出
     */
    private BigDecimal totalExpense;

    /**
     * 7 日总收入
     */
    private BigDecimal totalIncome;

    /**
     * 日均支出
     */
    private BigDecimal avgDailyExpense;

    /**
     * 每日收支点
     */
    private List<DayPoint> points;

    /**
     * 每日收支点
     */
    @Data
    public static class DayPoint {
        /**
         * 日期（MM-DD）
         */
        private String date;

        /**
         * 当日支出
         */
        private BigDecimal expense;

        /**
         * 当日收入
         */
        private BigDecimal income;
    }
}
