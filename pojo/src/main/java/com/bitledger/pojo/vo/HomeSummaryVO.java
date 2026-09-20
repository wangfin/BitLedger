package com.bitledger.pojo.vo;

import lombok.Data;

import java.math.BigDecimal;

/**
 * 首页月汇总 出参对象
 */
@Data
public class HomeSummaryVO {

    /**
     * 月总支出
     */
    private BigDecimal totalExpense;

    /**
     * 月总收入
     */
    private BigDecimal totalIncome;

    /**
     * 本月结余（收入 - 支出）
     */
    private BigDecimal balance;

    /**
     * 剩余预算（无预算时为 null）
     */
    private BigDecimal budgetRemain;

    /**
     * 本月是否已设任一预算
     */
    private Boolean hasBudget;
}