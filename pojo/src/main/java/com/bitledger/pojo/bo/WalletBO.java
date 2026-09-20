package com.bitledger.pojo.bo;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.math.BigDecimal;

/**
 * 钱包 创建/修改 入参对象
 */
@Data
public class WalletBO {

    /**
     * 钱包编号（修改时必填）
     */
    private Long id;

    /**
     * 所属账本编号
     */
    @NotNull(message = "所属账本不能为空")
    private Long ledgerId;

    /**
     * 钱包名称
     */
    @NotBlank(message = "钱包名称不能为空")
    @Size(max = 32, message = "钱包名称长度不能超过 32 个字符")
    private String name;

    /**
     * 余额
     */
    @NotNull(message = "余额不能为空")
    @DecimalMin(value = "0", message = "余额不能小于 0")
    private BigDecimal balance;

    /**
     * 币种
     */
    private String currency;

    /**
     * 钱包类型（11现金 12支付宝 13微信 14银行卡 21信用卡 22花呗 23白条 等）
     */
    private Integer type;

    /**
     * 钱包分组（1资金 2信贷 3充值 4理财 5二手货物 6债务，后端按 type 推导覆盖）
     */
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
