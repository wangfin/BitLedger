package com.bitledger.pojo.vo.dashboard;

import com.bitledger.pojo.vo.BudgetProgressVO;
import lombok.Data;

import java.util.List;

/** 预算预警卡出参对象 */
@Data
public class BudgetWarningCardVO {
    /** 预算月份（yyyy-MM） */
    private String month;
    /** 当前月份是否设置预算 */
    private Boolean hasBudget;
    /** 全部预警预算项数 */
    private Integer warningCount;
    /** 未展示的预警预算项数 */
    private Integer remainingCount;
    /** 展示的预算进度项（最多 3 项） */
    private List<BudgetProgressVO> items;
}
