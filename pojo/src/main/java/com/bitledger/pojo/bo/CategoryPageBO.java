package com.bitledger.pojo.bo;

import com.bitledger.utils.PageParam;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 收支分类分页查询 入参对象
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class CategoryPageBO extends PageParam {

    /**
     * 所属账本编号（0=预置分类，全局可用）
     */
    private Long ledgerId;

    /**
     * 类型（1支出 2收入）
     */
    private Integer type;

    /**
     * 父分类编号（0=一级分类）
     */
    private Long parentId;

}