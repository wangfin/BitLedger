package com.bitledger.pojo.vo.dashboard;

import lombok.Data;

import java.math.BigDecimal;
import java.util.List;

/**
 * 排行卡片 出参对象：当月支出分类 Top 8
 */
@Data
public class LeaderboardCardVO {

    /**
     * 月份（yyyy-MM）
     */
    private String month;

    /**
     * 当月总支出（占比分母）
     */
    private BigDecimal totalExpense;

    /**
     * 支出分类排行（金额降序，最多 8 项）
     */
    private List<Item> items;

    /**
     * 排行项
     */
    @Data
    public static class Item {

        /**
         * 分类 id（未分类为 0）
         */
        private Long categoryId;

        /**
         * 分类名称
         */
        private String name;

        /**
         * 分类图标
         */
        private String icon;

        /**
         * 当月支出金额
         */
        private BigDecimal amount;

        /**
         * 占当月总支出百分比（0-100，保留 1 位小数）
         */
        private Double percent;
    }
}
