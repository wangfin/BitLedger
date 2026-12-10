package com.bitledger.pojo.vo;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 多账本账单流标签 出参对象
 */
@Data
public class BillPageScopeTagVO {
    private String id;
    private String ledgerId;
    private String name;
    private LocalDateTime createTime;
}
