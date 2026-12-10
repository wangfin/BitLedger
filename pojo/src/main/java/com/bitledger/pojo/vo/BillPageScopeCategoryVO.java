package com.bitledger.pojo.vo;

import lombok.Data;

/**
 * 多账本账单流分类筛选项
 */
@Data
public class BillPageScopeCategoryVO {
    private String id;
    private String ledgerId;
    private String name;
    private String icon;
    private Integer type;
    private Integer status;
    /** 父分类编号（0=顶级分类，wire 字符串） */
    private String parentId;
}
