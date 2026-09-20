package com.bitledger.pojo;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 周期记账规则
 */
@TableName("recurring_rule")
@Data
@EqualsAndHashCode(callSuper = true)
public class RecurringRule extends BaseDO {

    /**
     * 周期规则编号
     */
    private Long id;

    /**
     * 所属账本编号
     */
    private Long ledgerId;

    /**
     * 钱包编号
     */
    private Long walletId;

    /**
     * 分类编号
     */
    private Long categoryId;

    /**
     * 类型（1支出 2收入）
     */
    private Integer type;

    /**
     * 金额
     */
    private BigDecimal amount;

    /**
     * 周期类型（1每月 2每周）
     */
    private Integer periodType;

    /**
     * 每月触发日（period_type=1，1-31）
     */
    private Integer dayOfMonth;

    /**
     * 每周触发星期（period_type=2，1-7，1=周一）
     */
    private Integer dayOfWeek;

    /**
     * 备注
     */
    private String remark;

    /**
     * 最近一次生成账单时间
     */
    private LocalDateTime lastGenerateTime;

}