package com.bitledger.pojo.vo;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 钱包 出参对象
 */
@Data
public class WalletVO {

    /**
     * 钱包编号
     */
    private Long id;

    /**
     * 钱包名称
     */
    private String name;

    /**
     * 余额
     */
    private BigDecimal balance;

    /**
     * 币种
     */
    private String currency;

    /**
     * 状态（0开启 1关闭）
     */
    private Integer status;

    /**
     * 创建时间
     */
    private LocalDateTime createTime;

}
