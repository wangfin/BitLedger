package com.bitledger.pojo.vo;

import lombok.Data;

import java.math.BigDecimal;

/**
 * 多账本统计分类占比项 出参对象（wire 分类编号为字符串）
 */
@Data
public class StatsScopeCategoryVO {

    /**
     * 分类编号（wire 字符串；公共预置分类同 ID 合并，自建分类按 ID 区分）
     */
    private String categoryId;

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
     * 该分类金额占选集该类型实际总额比例（0-1，保留 4 位）
     */
    private BigDecimal ratio;
}
