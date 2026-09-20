package com.bitledger.pojo.vo;

import lombok.Data;

/**
 * 数据卡片 出参对象（管理页列表用）
 */
@Data
public class DashboardCardVO {

    /**
     * 卡片编码
     */
    private String cardCode;

    /**
     * 卡片名称
     */
    private String cardName;

    /**
     * 卡片分类（metrics(指标) | chart(图表) | quick(快捷)）
     */
    private String cardCategory;

    /**
     * 是否启用（0否 1是）
     */
    private Integer enabled;

    /**
     * 排序（前端可改）
     */
    private Integer sort;

    /**
     * 是否占位（true=即将上线）
     */
    private Boolean comingSoon;

    /**
     * 卡片数据（真实卡填数据，占位卡为 null）
     */
    private Object data;
}
