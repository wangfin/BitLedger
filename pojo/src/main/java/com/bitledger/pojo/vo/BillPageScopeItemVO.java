package com.bitledger.pojo.vo;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 多账本账单流明细 出参对象
 */
@Data
public class BillPageScopeItemVO {
    private String id;
    private String ledgerId;
    private String ledgerName;
    private String walletId;
    private String walletName;
    private String walletCurrency;
    private String fromWalletId;
    private String fromWalletName;
    private String fromWalletCurrency;
    private String categoryId;
    private String categoryName;
    private String categoryIcon;
    private Integer type;
    private BigDecimal amount;
    private LocalDateTime billTime;
    private String remark;
    private Integer excludeFromBudget;
    private Integer excludeFromStat;
    private Integer sourceType;
    private String sourceTypeName;
    private Boolean isRefund;
    private String relatedBillId;
    private List<BillPageScopeTagVO> tags;
}
