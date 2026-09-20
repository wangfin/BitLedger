package com.bitledger.pojo;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 分类关键词映射
 */
@TableName("category_keyword")
@Data
@EqualsAndHashCode(callSuper = true)
public class CategoryKeyword extends BaseDO {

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
     * 排序
     */
    private Integer sort;

}