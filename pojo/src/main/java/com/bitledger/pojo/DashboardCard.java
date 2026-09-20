package com.bitledger.pojo;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 首页数据小卡片配置
 */
@TableName("dashboard_card")
@Data
@EqualsAndHashCode(callSuper = true)
public class DashboardCard extends BaseDO {

    /**
     * 卡片配置编号
     */
    private Long id;

    /**
     * 所属用户编号
     */
    private Long userId;

    /**
     * 卡片编码（前端固定：month_budget/month_expense/month_income/today/last7/category_pie/asset_trend/...）
     */
    private String cardCode;

    /**
     * 是否启用（0否 1是）
     */
    private Integer enabled;

    /**
     * 排序（前端可改）
     */
    private Integer sort;

}
