package com.bitledger.pojo.vo;

import lombok.Data;

/**
 * 分类关键词映射 出参对象
 */
@Data
public class CategoryKeywordVO {

    /**
     * 分类关键词规则编号
     */
    private Long id;

    /**
     * 所属账本编号
     */
    private Long ledgerId;

    /**
     * 关键词
     */
    private String keyword;

    /**
     * 映射分类编号
     */
    private Long categoryId;

    /**
     * 映射分类名称
     */
    private String categoryName;

    /**
     * 映射分类类型（1支出 2收入）
     */
    private Integer categoryType;

    /**
     * 排序
     */
    private Integer sort;

}