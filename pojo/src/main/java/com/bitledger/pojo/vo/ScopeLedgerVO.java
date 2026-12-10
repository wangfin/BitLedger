package com.bitledger.pojo.vo;

import lombok.Data;

/**
 * 账本范围中的账本引用 出参对象
 */
@Data
public class ScopeLedgerVO {

    /**
     * 账本编号（wire 字符串，避免大整数精度丢失）
     */
    private String id;

    /**
     * 账本名称
     */
    private String name;
}
