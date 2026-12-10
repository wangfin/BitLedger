package com.bitledger.pojo.vo;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 一次性许可签发结果（只含编号/摘要/计数/程序金额，不含来源标识或敏感文本）。
 */
@Data
public class RewardPermitResult {

    private Long permitId;

    private Long derivedBatchId;

    private Integer version;

    private String contentHash;

    private Integer rowCount;

    private BigDecimal totalAmount;

    private LocalDateTime expiresTime;
}
