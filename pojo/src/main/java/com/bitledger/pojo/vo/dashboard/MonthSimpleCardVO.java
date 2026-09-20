package com.bitledger.pojo.vo.dashboard;

import lombok.Data;

import java.math.BigDecimal;

/**
 * 月度简单卡片（本月支出 / 本月收入共用）出参对象
 */
@Data
public class MonthSimpleCardVO {

    /**
     * 本月金额
     */
    private BigDecimal amount;

    /**
     * 上月金额（对比）
     */
    private BigDecimal lastMonthAmount;

    /**
     * 环比增长 %
     */
    private Double growthPercent;
}
