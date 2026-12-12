package com.bitledger.pojo.vo.dashboard;

import lombok.Data;

import java.math.BigDecimal;
import java.util.List;

/**
 * 分类对比卡片 出参对象：本月 vs 上月支出分类 Top 5 增 / 减
 */
@Data
public class CategoryCompareCardVO {

    /**
     * 本月（yyyy-MM）
     */
    private String month;

    /**
     * 上月（yyyy-MM）
     */
    private String lastMonth;

    /**
     * 支出增加 Top 5（差额降序）
     */
    private List<Item> increased;

    /**
     * 支出减少 Top 5（差额升序）
     */
    private List<Item> decreased;

    /**
     * 对比项
     */
    @Data
    public static class Item {

        /**
         * 分类名称
         */
        private String name;

        /**
         * 本月支出
         */
        private BigDecimal amount;

        /**
         * 上月支出
         */
        private BigDecimal lastMonthAmount;

        /**
         * 差额（本月 - 上月；正数=增加，负数=减少）
         */
        private BigDecimal diff;
    }
}
