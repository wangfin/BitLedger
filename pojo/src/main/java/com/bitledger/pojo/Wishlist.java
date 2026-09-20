package com.bitledger.pojo;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 愿望清单
 */
@TableName("wishlist")
@Data
@EqualsAndHashCode(callSuper = true)
public class Wishlist extends BaseDO {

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

}