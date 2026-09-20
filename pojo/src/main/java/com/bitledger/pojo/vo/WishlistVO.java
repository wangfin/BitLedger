package com.bitledger.pojo.vo;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 愿望清单 出参对象
 */
@Data
public class WishlistVO {

    /**
     * 愿望编号
     */
    private Long id;

    /**
     * 所属账本编号
     */
    private Long ledgerId;

    /**
     * 愿望名称
     */
    private String name;

    /**
     * 目标金额
     */
    private BigDecimal targetAmount;

    /**
     * 已存金额
     */
    private BigDecimal savedAmount;

    /**
     * 截止日期
     */
    private LocalDate deadline;

    /**
     * 状态（0进行中 1已完成）
     */
    private Integer status;

    /**
     * 备注
     */
    private String remark;

    /**
     * 创建时间
     */
    private LocalDateTime createTime;

    /**
     * 完成比例（saved/target，可超 1）
     */
    private BigDecimal ratio;

    /**
     * 剩余金额（target - saved，可为负=超存）
     */
    private BigDecimal remainAmount;

    /**
     * 是否已完成（saved >= target）
     */
    private Boolean completed;

}