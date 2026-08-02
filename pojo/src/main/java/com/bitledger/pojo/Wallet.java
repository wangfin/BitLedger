package com.bitledger.pojo;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;

/**
 * 钱包
 */
@TableName("wallet")
@Data
@EqualsAndHashCode(callSuper = true)
public class Wallet extends BaseDO {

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

}
