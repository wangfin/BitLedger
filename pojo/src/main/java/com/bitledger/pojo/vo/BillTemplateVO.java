package com.bitledger.pojo.vo;

import lombok.Data;

import java.math.BigDecimal;

/**
 * 模板记账候选 出参对象（由最近支出账单去重组合而来）
 */
@Data
public class BillTemplateVO {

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
     * 钱包编号
     */
    private Long walletId;

    /**
     * 钱包名称
     */
    private String walletName;

    /**
     * 备注（模板主键）
     */
    private String remark;

    /**
     * 金额
     */
    private BigDecimal amount;

}
