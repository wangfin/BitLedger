package com.bitledger.pojo.bo;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 自然语言查账 入参对象
 */
@Data
public class AiQueryBillBO {

    /**
     * 账本编号
     */
    @NotNull(message = "账本编号不能为空")
    private Long ledgerId;

    /**
     * 自然语言查询问题
     */
    @NotBlank(message = "查询问题不能为空")
    private String question;

}