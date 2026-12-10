package com.bitledger.pojo.vo;

import lombok.Data;

import java.math.BigDecimal;

/**
 * 多账本全天账单聚合（总数 + 日小计 + 非人民币/未知币种计数）内部出参对象
 */
@Data
public class ScopeDailyAggregateVO {

    /**
     * 全天账单总数（包含特殊类型与不计收支账单）
     */
    private Long total;

    /**
     * 全天支出小计（仅 type=1 且 exclude_from_stat=0）
     */
    private BigDecimal dayExpense;

    /**
     * 全天收入小计（仅 type=2 且 exclude_from_stat=0）
     */
    private BigDecimal dayIncome;

    /**
     * 参与小计的账单中，主钱包非人民币或无法确认币种的条数
     */
    private Long nonCnyCount;
}
