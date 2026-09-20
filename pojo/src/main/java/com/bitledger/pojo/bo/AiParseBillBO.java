package com.bitledger.pojo.bo;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * AI 一句话记账 入参对象
 * <p>只负责解析预填（返回 VO 供前端表单预填），不创建账单、不更新余额。
 */
@Data
public class AiParseBillBO {

    /**
     * 账本编号
     */
    @NotNull(message = "账本编号不能为空")
    private Long ledgerId;

    /**
     * 一句话记账文本（建议 1~200 字）
     */
    @NotBlank(message = "记账文本不能为空")
    @Size(max = 200, message = "记账文本长度不能超过 200 字")
    private String text;

}
