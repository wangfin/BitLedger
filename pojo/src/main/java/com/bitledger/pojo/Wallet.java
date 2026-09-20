package com.bitledger.pojo;

import com.baomidou.mybatisplus.annotation.TableField;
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
     * 所属账本编号
     */
    private Long ledgerId;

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
     * 钱包类型（11现金 12支付宝 13微信 14银行卡 21信用卡 22花呗 23白条 31会员卡 等）
     */
    private Integer type;

    /**
     * 钱包分组（1资金 2信贷 3充值 4理财 5二手货物 6债务）
     */
    @TableField("`group`")
    private Integer groupType;

    /**
     * 图标
     */
    private String icon;

    /**
     * 状态（0开启 1关闭）
     */
    private Integer status;

}
