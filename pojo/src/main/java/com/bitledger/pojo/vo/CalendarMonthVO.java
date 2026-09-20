package com.bitledger.pojo.vo;

import lombok.Data;

import java.math.BigDecimal;
import java.util.List;

/**
 * 日历月视图 出参对象
 */
@Data
public class CalendarMonthVO {

    /**
     * 月份（yyyy-MM）
     */
    private String month;

    /**
     * 月总支出
     */
    private BigDecimal totalExpense;

    /**
     * 月总收入
     */
    private BigDecimal totalIncome;

    /**
     * 月结余（总收入 - 总支出）
     */
    private BigDecimal balance;

    /**
     * 当月每日收支列表（补全所有日期，按日期升序）
     */
    private List<DayItem> days;

    /**
     * 每日收支项
     */
    @Data
    public static class DayItem {

        /**
         * 日期（yyyy-MM-dd）
         */
        private String date;

        /**
         * 当日支出金额
         */
        private BigDecimal expenseAmount;

        /**
         * 当日收入金额
         */
        private BigDecimal incomeAmount;
    }

}