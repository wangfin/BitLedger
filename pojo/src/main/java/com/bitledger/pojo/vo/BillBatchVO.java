package com.bitledger.pojo.vo;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 批量账单草稿展示
 */
@Data
public class BillBatchVO {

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
    private BigDecimal incomeAmount;
    private BigDecimal expenseAmount;
    private BigDecimal unknownAmount;
    private LocalDateTime expiresTime;
    private LocalDateTime submittedTime;
    private String receipt;
    private List<BillBatchRowVO> rows;
}
