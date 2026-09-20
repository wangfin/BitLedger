package com.bitledger.pojo.vo;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 标签 出参对象
 */
@Data
public class TagVO {

    /**
     * 标签编号
     */
    private Long id;

    /**
     * 所属账本编号
     */
    private Long ledgerId;

    /**
     * 标签名称
     */
    private String name;

    /**
     * 创建时间
     */
    private LocalDateTime createTime;

}