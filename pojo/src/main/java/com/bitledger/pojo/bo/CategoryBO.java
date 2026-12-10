package com.bitledger.pojo.bo;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 收支分类 创建/修改 入参对象
 */
@Data
public class CategoryBO {

    /**
     * 分类编号（修改时必填）
     */
    private Long id;

    /**
     * 所属账本编号（0=预置分类，全局可用）
     */
    @NotNull(message = "所属账本不能为空")
    private Long ledgerId;

    /**
     * 父分类编号（0=一级分类）
     */
    private Long parentId;

    /**
     * 分类名称
     */
    @NotBlank(message = "分类名称不能为空")
    @Size(max = 32, message = "分类名称长度不能超过 32 个字符")
    private String name;

    /**
     * 类型（1支出 2收入）
     */
    @NotNull(message = "分类类型不能为空")
    private Integer type;

    /**
     * 图标
     */
    private String icon;

    /**
     * 排序
     */
    private Integer sort;

    /**
     * 状态（0开启 1关闭）
     */
    private Integer status;

}