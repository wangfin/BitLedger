package com.bitledger.pojo.vo;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 预算 出参对象
 */
@Data
public class BudgetVO {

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

    /**
     * 创建时间
     */
    private LocalDateTime createTime;

}