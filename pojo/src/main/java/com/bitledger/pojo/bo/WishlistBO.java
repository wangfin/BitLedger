package com.bitledger.pojo.bo;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 愿望清单 创建/修改 入参对象
 */
@Data
public class WishlistBO {

    /**
     * 愿望编号（修改时必填）
     */
    private Long id;

    /**
     * 所属账本编号
     */
    @NotNull(message = "所属账本不能为空")
    private Long ledgerId;

    /**
     * 愿望名称
     */
    @NotBlank(message = "愿望名称不能为空")
    @Size(max = 64, message = "愿望名称长度不能超过 64 个字符")
    private String name;

    /**
     * 目标金额
     */
    @NotNull(message = "目标金额不能为空")
    @DecimalMin(value = "0.01", message = "目标金额必须大于0")
    private BigDecimal targetAmount;

    /**
     * 已存金额（可选，默认 0）
     */
    private BigDecimal savedAmount;

    /**
     * 截止日期（可选）
     */
    private LocalDate deadline;

    /**
     * 备注
     */
    @Size(max = 255, message = "备注长度不能超过 255 个字符")
    private String remark;

}