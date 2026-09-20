package com.bitledger.pojo.vo.dashboard;

import lombok.Data;

import java.math.BigDecimal;

/**
 * 今日卡片 出参对象
 */
@Data
public class TodayCardVO {

    /**
     * 今日支出
     */
    private BigDecimal expense;

    /**
     * 今日收入
     */
    private BigDecimal income;

    /**
     * 今日账单笔数
     */
    private Integer billCount;

    /**
     * 昨日支出（对比）
     */
    private BigDecimal yesterdayExpense;

    /**
     * 环比增长 %
     */
    private Double growthPercent;
}
