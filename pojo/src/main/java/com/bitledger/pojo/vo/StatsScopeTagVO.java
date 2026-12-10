package com.bitledger.pojo.vo;

import lombok.Data;

import java.math.BigDecimal;

/**
 * 多账本统计标签占比项 出参对象（wire 标签编号为字符串）
 */
@Data
public class StatsScopeTagVO {

    /**
     * 标签编号（wire 字符串；自建标签按真实 ID 区分，不按同名拼）
     */
    private String tagId;

    /**
     * 标签名称
     */
    private String tagName;

    /**
     * 标签累计金额
     */
    private BigDecimal totalAmount;

    /**
     * 标签账单笔数
     */
    private Long billCount;

    /**
     * 该标签金额占选集该类型实际总额比例（0-1，保留 4 位；多标签口径下可大于 1）
     */
    private BigDecimal ratio;
}
