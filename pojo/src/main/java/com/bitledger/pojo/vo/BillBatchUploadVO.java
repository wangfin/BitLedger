package com.bitledger.pojo.vo;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 批量账单上传/预览结果（不含原文件、来源明文或完整备注）
 */
@Data
public class BillBatchUploadVO {

    private Long batchId;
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
    private java.math.BigDecimal incomeAmount;
    private java.math.BigDecimal expenseAmount;
    private java.math.BigDecimal unknownAmount;
    private LocalDateTime expiresTime;
}
