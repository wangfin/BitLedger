package com.bitledger.pojo.vo;

import lombok.Data;

/**
 * 批量账单来源只读核对结果（单行）。
 */
@Data
public class BillSourceReconcileVO {

    /**
     * 批次行号。
     */
    private Integer rowNo;

    /**
     * 结论码；不代表“确定缺失”。
     */
    private String conclusion;

    /**
     * 面向 MCP 的简短原因，不包含来源交易号/备注/账号。
     */
    private String reason;

    /**
     * 唯一有效命中的账单编号；无有效命中时为空。
     */
    private Long billId;
}
