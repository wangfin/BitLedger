package com.bitledger.pojo.vo.dashboard;

import lombok.Data;

import java.math.BigDecimal;
import java.util.List;

/**
 * 本月预算卡片 出参对象
 */
@Data
public class MonthBudgetCardVO {

    /**
     * 本月预算总额
     */
    private BigDecimal budget;

    /**
     * 本月已支出
     */
    private BigDecimal spent;

    /**
     * 剩余（预算 - 支出）
     */
    private BigDecimal remaining;

    /**
     * 进度百分比 0-100
     */
    private Integer percent;

    /**
     * 分类预算列表
     */
    private List<CategoryBudget> categories;

    /**
     * 分类预算
     */
    @Data
    public static class CategoryBudget {
        private String name;
        private BigDecimal spent;
        private BigDecimal budget;
    }
}
