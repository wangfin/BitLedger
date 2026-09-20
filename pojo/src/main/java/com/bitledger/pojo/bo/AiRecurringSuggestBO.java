package com.bitledger.pojo.bo;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * AI 周期发现 入参对象
 * <p>只建议（返回候选供前端预填创建表单），不自动创建周期规则。
 */
@Data
public class AiRecurringSuggestBO {

    /**
     * 账本编号
     */
    @NotNull(message = "账本编号不能为空")
    private Long ledgerId;

    /**
     * 回看天数（默认 180，范围 30~365）
     */
    @Min(value = 30, message = "回看天数不能小于 30")
    @Max(value = 365, message = "回看天数不能大于 365")
    private Integer lookbackDays = 180;

    /**
     * 建议候选数量上限（默认 10，最大 20）
     */
    @Min(value = 1, message = "候选数量不能小于 1")
    @Max(value = 20, message = "候选数量不能大于 20")
    private Integer limit = 10;

}
