package com.bitledger.pojo;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;

/**
 * 预算
 */
@TableName("budget")
@Data
@EqualsAndHashCode(callSuper = true)
public class Budget extends BaseDO {

    /**
     * 预算编号
     */
    private Long id;

    /**
     * 所属账本编号
     */
    private Long ledgerId;

    /**
     * 预算月份（格式 yyyy-MM）
     */
    private String month;

    /**
     * 预算金额
     */
    private BigDecimal amount;

    /**
     * 分类编号（0=整账本预算，>0=该分类预算）
     */
    private Long categoryId;

}