package com.bitledger.pojo.vo;

import lombok.Data;

import java.math.BigDecimal;

/**
 * 标签收支占比 出参对象
 *
 * 统计口径：一账单多标签时，账单金额分别计入各标签，因此各标签占比之和可大于 100%。
 */
@Data
public class StatsTagSummaryVO {

    /**
     * 标签编号
     */
    private Long tagId;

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
     * 该标签金额占区间该类型总额比例（0-1，保留 4 位；多标签口径下各标签占比之和可大于 1）
     */
    private BigDecimal ratio;

}