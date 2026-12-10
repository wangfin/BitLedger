package com.bitledger.pojo.vo;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 批量账单精确选集入账结果（最小稳定回执；不含来源明文、账号、交易号或完整备注）。
 */
@Data
public class BillBatchApplyVO {

    private Long batchId;
    private Long ledgerId;
    private Integer status;
    private Integer version;
    private String contentHash;
    private String requestKey;
    private Boolean closed;
    private Integer submittedCount;
    private BigDecimal incomeAmount;
    private BigDecimal expenseAmount;
    private LocalDateTime submittedTime;
    private List<RowResult> rows;

    @Data
    public static class RowResult {

        private Integer rowNo;

        /**
         * WRITTEN / ALREADY_COMMITTED / DELETED_SOURCE / EXCLUDED / NOT_ELIGIBLE / REJECTED
         */
        private String result;

        private String reasonCode;

        private String reasonText;

        private Long billId;
    }
}
