package com.bitledger.pojo.vo;

import lombok.Data;

import java.math.BigDecimal;

/**
 * 预算进度 出参对象
 */
@Data
public class BudgetProgressVO {

    /**
     * 预算编号
     */
    private Long budgetId;

    /**
     * 预算月份（格式 yyyy-MM）
     */
    private String month;

    /**
     * 分类编号（0=整账本预算，>0=该分类预算）
     */
    private Long categoryId;

    /**
     * 分类名称（整账本预算可为空串）
     */
    private String categoryName;

    /**
     * 预算金额
     */
    private BigDecimal budgetAmount;

    /**
     * 当月已支出
     */
    private BigDecimal spentAmount;

    /**
     * 剩余金额（预算 - 支出，可为负）
     */
    private BigDecimal remainAmount;

    /**
     * 已花比例（spent / budget）
     */
    private BigDecimal ratio;

    /**
     * 是否超支
     */
    private Boolean overBudget;

}