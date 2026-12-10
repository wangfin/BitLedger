package com.bitledger.pojo.bo;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

import java.util.List;

/**
 * 多账本统计整页快照 入参对象
 */
@Data
public class StatsScopeBO {

    /**
     * 账本范围（ALL=当前用户全部启用账本；SELECTED=按 ledgerIds 固定选集）
     */
    @NotBlank(message = "账本范围不能为空")
    private String scope;

    /**
     * 自选账本编号列表（wire 字符串；仅 SELECTED 必填且非空，ALL 不得携带非空列表）
     */
    private List<String> ledgerIds;

    /**
     * 统计开始时间（含，格式 yyyy-MM-dd HH:mm:ss）
     */
    @NotBlank(message = "统计开始时间不能为空")
    private String billTimeStart;

    /**
     * 统计结束时间（不含，格式 yyyy-MM-dd HH:mm:ss）
     */
    @NotBlank(message = "统计结束时间不能为空")
    private String billTimeEnd;

    /**
     * 趋势粒度（day 按日、month 按月）
     */
    @NotBlank(message = "统计粒度不能为空")
    private String granularity;
}
