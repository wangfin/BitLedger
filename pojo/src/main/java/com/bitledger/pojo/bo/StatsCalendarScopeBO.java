package com.bitledger.pojo.bo;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

import java.util.List;

/**
 * 多账本日历月视图查询 入参对象
 */
@Data
public class StatsCalendarScopeBO {

    /**
     * 账本范围（ALL=当前用户全部启用账本；SELECTED=按 ledgerIds 固定选集）
     */
    @NotBlank(message = "账本范围不能为空")
    private String scope;

    /**
     * 自选账本编号列表（wire 字符串，避免大整数精度丢失；仅 SELECTED 必填且非空，ALL 不得携带非空列表）
     */
    private List<String> ledgerIds;

    /**
     * 月份（格式 yyyy-MM）
     */
    @NotBlank(message = "月份不能为空")
    private String month;
}
