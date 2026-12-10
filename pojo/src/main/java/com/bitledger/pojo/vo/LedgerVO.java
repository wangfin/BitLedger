package com.bitledger.pojo.vo;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 账本 出参对象
 */
@Data
public class LedgerVO {

    /**
     * 账本编号
     */
    private Long id;

    /**
     * 账本名称
     */
    private String name;

    /**
     * 备注
     */
    private String remark;

    /**
     * 排序
     */
    private Integer sort;

    /**
     * 状态（0开启 1关闭）
     */
    private Integer status;

    /**
     * 创建时间
     */
    private LocalDateTime createTime;

}