package com.bitledger.pojo.vo;

import lombok.Data;

import java.math.BigDecimal;

/**
 * 分类收支占比 出参对象
 */
@Data
public class StatsCategorySummaryVO {

    /**
     * 分类编号
     */
    private Long categoryId;

    /**
     * 分类名称
     */
    private String categoryName;

    /**
     * 分类图标
     */
    private String categoryIcon;

    /**
     * 分类累计金额
     */
    private BigDecimal totalAmount;

    /**
     * 分类账单笔数
     */
    private Long billCount;

    /**
     * 该分类金额占区间总额比例（0-1，保留 4 位）
     */
    private BigDecimal ratio;

}