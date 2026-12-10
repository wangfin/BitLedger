package com.bitledger.pojo.vo;

import lombok.Data;

import java.util.List;

/**
 * 多账本账单流 出参对象
 */
@Data
public class BillPageScopeVO {
    private String scope;
    private List<String> ledgerIds;
    private List<ScopeLedgerVO> ledgers;
    private List<BillPageScopeItemVO> list;
    private Boolean hasMore;
    private String nextCursor;
    private List<BillPageScopeWalletVO> wallets;
    private List<BillPageScopeCategoryVO> categories;
}
