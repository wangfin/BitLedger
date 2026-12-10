package com.bitledger.pojo.bo;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 账本 创建/修改 入参对象
 */
@Data
public class LedgerBO {

    /**
     * 账本编号（修改时必填）
     */
    private Long id;

    /**
     * 账本名称
     */
    @NotBlank(message = "账本名称不能为空")
    @Size(max = 32, message = "账本名称长度不能超过 32 个字符")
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
     * 修改排序时必填：客户端看到的库内旧排序值（用于防止旧页面覆盖新顺序）
     */
    private Integer expectedSort;

    /**
     * 状态（0开启 1关闭）
     */
    private Integer status;

}