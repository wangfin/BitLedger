package com.bitledger.pojo.vo;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 批量账单批次头摘要（MCP 批次发现最小出参）。
 * <p>仅批次头元数据/状态/版本/时间/去向计数；不包含来源行、交易号、账号、完整备注或金额。
 */
@Data
public class BillBatchSummaryVO {

    private Long id;

    private Long ledgerId;

    private String sourceType;

    private String sourceAccountAlias;

    private Integer status;

    private Integer version;

    private String contentHash;

    private Integer totalRows;

    private Integer readyRows;

    private Integer pendingRows;

    private Integer excludedRows;

    private LocalDateTime expiresTime;

    private LocalDateTime submittedTime;

    private LocalDateTime createTime;
}
