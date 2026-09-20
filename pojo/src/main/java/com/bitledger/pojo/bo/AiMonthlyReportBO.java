package com.bitledger.pojo.bo;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * AI 月度报告 入参对象
 */
@Data
public class AiMonthlyReportBO {

    /**
     * 账本编号
     */
    @NotNull(message = "账本编号不能为空")
    private Long ledgerId;

    /**
     * 月份（格式 yyyy-MM，可空，空取当前月）
     */
    private String month;

}