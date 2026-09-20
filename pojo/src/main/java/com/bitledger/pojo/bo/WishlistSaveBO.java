package com.bitledger.pojo.bo;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.math.BigDecimal;

/**
 * 愿望清单 存一笔/取一笔 入参对象
 */
@Data
public class WishlistSaveBO {

    /**
     * 愿望编号
     */
    @NotNull(message = "愿望不能为空")
    private Long id;

    /**
     * 金额（正数存、负数取，不能为 0）
     */
    @NotNull(message = "金额不能为空")
    private BigDecimal amount;

}