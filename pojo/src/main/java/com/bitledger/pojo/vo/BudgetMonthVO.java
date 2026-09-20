package com.bitledger.pojo.vo;

import lombok.Data;

import java.math.BigDecimal;
import java.util.List;

/**
 * 预算月汇总 出参对象
 */
@Data
public class BudgetMonthVO {

    /**
     * 预算月份（格式 yyyy-MM）
     */
    private String month;

    /**
     * 整账本预算进度（可为 null）
     */
    private BudgetProgressVO totalVO;

    /**
     * 各分类预算进度列表
     */
    private List<BudgetProgressVO> categoryList;

    /**
     * 当月该账本全部支出总额（用于整账本无预算时展示）
     */
    private BigDecimal totalSpentAmount;

    /**
     * 当月是否已设任一预算
     */
    private Boolean hasBudget;

}