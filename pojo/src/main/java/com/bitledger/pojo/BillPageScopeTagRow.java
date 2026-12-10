package com.bitledger.pojo;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 多账本账单流标签联表内部行
 */
@Data
public class BillPageScopeTagRow {
    private String billId;
    private String id;
    private String ledgerId;
    private String name;
    private LocalDateTime createTime;
}
