package com.bitledger.pojo.vo;

import lombok.Data;

import java.math.BigDecimal;
import java.util.List;

/**
 * 账单日分组 出参对象
 */
@Data
public class BillDailyGroupVO {

    /**
     * 日期（格式 yyyy-MM-dd）
     */
    private String date;

    /**
     * 当日支出合计
     */
    private BigDecimal dayExpense;

    /**
     * 当日收入合计
     */
    private BigDecimal dayIncome;

    /**
     * 当日账单列表
     */
    private List<BillVO> bills;
}