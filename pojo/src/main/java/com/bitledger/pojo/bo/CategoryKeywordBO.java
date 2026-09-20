package com.bitledger.pojo.bo;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 分类关键词映射 创建/修改 入参对象
 */
@Data
public class CategoryKeywordBO {

    /**
     * 分类关键词规则编号（修改时必填）
     */
    private Long id;

    /**
     * 所属账本编号
     */
    @NotNull(message = "所属账本不能为空")
    private Long ledgerId;

    /**
     * 关键词
     */
    @NotBlank(message = "关键词不能为空")
    @Size(max = 32, message = "关键词长度不能超过 32 个字符")
    private String keyword;

    /**
     * 映射分类编号
     */
    @NotNull(message = "映射分类不能为空")
    private Long categoryId;

    /**
     * 排序
     */
    private Integer sort;

}