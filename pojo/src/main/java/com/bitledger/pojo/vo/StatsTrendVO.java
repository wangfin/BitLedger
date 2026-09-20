package com.bitledger.pojo.vo;

import lombok.Data;

import java.math.BigDecimal;

/**
 * 收支趋势 出参对象
 */
@Data
public class StatsTrendVO {

    /**
     * 统计周期（日 yyyy-MM-dd 或 月 yyyy-MM）
     */
    private String period;

    /**
     * 周期内支出金额
     */
    private BigDecimal expenseAmount;

    /**
     * 周期内收入金额
     */
    private BigDecimal incomeAmount;

}