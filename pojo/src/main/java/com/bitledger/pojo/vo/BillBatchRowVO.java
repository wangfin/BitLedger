package com.bitledger.pojo.vo;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 批量账单草稿行展示（不含来源明文/完整备注/姓名账号）
 */
@Data
public class BillBatchRowVO {

    private Long id;
    private Integer rowNo;
    private LocalDateTime occurredAt;
    private Integer direction;
    private BigDecimal amount;
    private String summary;
    private Integer status;
    private String reasonCode;
    private String reasonText;
    private Long categoryId;
    private Long walletId;
    private Boolean manualEdited;
    private Long billId;
    /**
     * 限定窗口内同方向同金额候选（弱告警，不是拒绝依据；不含备注/账号/交易号）。
     */
    private String warningText;
}
