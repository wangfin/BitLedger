package com.bitledger.pojo.bo;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.Data;

import java.math.BigDecimal;

/**
 * 预算 创建/修改 入参对象
 */
@Data
public class BudgetBO {

    /**
     * 预算编号（修改时必填）
     */
    private Long id;

    /**
     * 所属账本编号
     */
    @NotNull(message = "所属账本不能为空")
    private Long ledgerId;

    /**
     * 预算月份（格式 yyyy-MM）
     */
    @NotBlank(message = "预算月份不能为空")
    @Pattern(regexp = "^\\d{4}-\\d{2}$", message = "月份格式应为 yyyy-MM")
    private String month;

    /**
     * 预算金额
     */
    @NotNull(message = "预算金额不能为空")
    @DecimalMin(value = "0.01", message = "预算金额必须大于0")
    private BigDecimal amount;

    /**
     * 分类编号（0=整账本预算，>0=该分类预算；可选，默认 0）
     */
    private Long categoryId;

}