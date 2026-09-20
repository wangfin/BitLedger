package com.bitledger.pojo.vo;

import lombok.Data;

import java.math.BigDecimal;

/**
 * 区间收支汇总 出参对象
 */
@Data
public class StatsSummaryVO {

    /**
     * 区间总支出
     */
    private BigDecimal totalExpense;

    /**
     * 区间总收入
     */
    private BigDecimal totalIncome;

    /**
     * 区间结余（总收入 - 总支出）
     */
    private BigDecimal balance;

}