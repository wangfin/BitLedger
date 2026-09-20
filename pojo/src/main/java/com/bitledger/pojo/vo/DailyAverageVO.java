package com.bitledger.pojo.vo;

import lombok.Data;

import java.math.BigDecimal;

/**
 * 日均收支 出参对象
 */
@Data
public class DailyAverageVO {

    /**
     * 日均支出
     */
    private BigDecimal avgExpense;

    /**
     * 日均收入
     */
    private BigDecimal avgIncome;

    /**
     * 统计天数
     */
    private Integer days;
}