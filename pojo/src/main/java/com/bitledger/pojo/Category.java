package com.bitledger.pojo;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 收支分类
 */
@TableName("category")
@Data
@EqualsAndHashCode(callSuper = true)
public class Category extends BaseDO {

    /**
     * 分类编号
     */
    private Long id;

    /**
     * 所属账本编号（0=预置分类，全局可用）
     */
    private Long ledgerId;

    /**
     * 父分类编号（0=一级分类）
     */
    private Long parentId;

    /**
     * 分类名称
     */
    private String name;

    /**
     * 类型（1支出 2收入）
     */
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