package com.bitledger.pojo.vo;

import lombok.Data;

/**
 * 多账本账单流钱包筛选项（不含余额）
 */
@Data
public class BillPageScopeWalletVO {
    private String id;
    private String ledgerId;
    private String name;
    private Integer status;
    private Boolean archivedMergeSource;
}
