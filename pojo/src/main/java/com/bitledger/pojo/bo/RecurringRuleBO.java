package com.bitledger.pojo.bo;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.math.BigDecimal;

/**
 * 周期记账规则 创建/修改 入参对象
 */
@Data
public class RecurringRuleBO {

    /**
     * 周期规则编号（修改时必填）
     */
    private Long id;

    /**
     * 所属账本编号
     */
    @NotNull(message = "所属账本不能为空")
    private Long ledgerId;

    /**
     * 钱包编号
     */
    @NotNull(message = "钱包不能为空")
    private Long walletId;

    /**
     * 分类编号
     */
    @NotNull(message = "分类不能为空")
    private Long categoryId;

    /**
     * 类型（1支出 2收入）
     */
    @NotNull(message = "类型不能为空")
    private Integer type;

    /**
     * 金额
     */
    @NotNull(message = "金额不能为空")
    @DecimalMin(value = "0.01", message = "金额不能小于 0.01")
    private BigDecimal amount;

    /**
     * 周期类型（1每月 2每周）
     */
    @NotNull(message = "周期类型不能为空")
    private Integer periodType;

    /**
     * 每月触发日（period_type=1 必填，1-31）
     */
    private Integer dayOfMonth;

    /**
     * 每周触发星期（period_type=2 必填，1-7，1=周一）
     */
    private Integer dayOfWeek;

    /**
     * 备注
     */
    @Size(max = 255, message = "备注长度不能超过 255 个字符")
    private String remark;

}