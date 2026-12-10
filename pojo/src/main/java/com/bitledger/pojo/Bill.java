package com.bitledger.pojo;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 收支账单
 */
@TableName("bill")
@Data
@EqualsAndHashCode(callSuper = true)
public class Bill extends BaseDO {

    /**
     * 账单编号
     */
    private Long id;

    /**
     * 所属账本编号
     */
    private Long ledgerId;

    /**
     * 钱包编号（特殊类型时为关联钱包的参照主钱包）
     */
    private Long walletId;

    /**
     * 关联钱包编号（type=3 转入 / type=4 应收款 / type=5,6 应付款，0=非特殊类型）
     */
    @TableField("from_wallet_id")
    private Long fromWalletId;

    /**
     * 分类编号
     */
    private Long categoryId;

    /**
     * 类型（1支出 2收入）
     */
    private Integer type;

    /**
     * 金额
     */
    private BigDecimal amount;

    /**
     * 账单时间
     */
    private LocalDateTime billTime;

    /**
     * 备注
     */
    private String remark;

    /**
     * 导入指纹（去重唯一键，应用层生成；非导入数据为 NULL）
     */
    private String uniqueKey;

    /**
     * 周期记账规则编号（仅周期生成账单填充，可空）
     */
    private Long recurringRuleId;

    /**
     * 周期记账期次标识（如 2026-08 / 2026-W34，仅周期生成账单填充，可空）
     */
    private String recurringPeriod;

    /**
     * 不计入预算（0否 1是）
     */
    private Integer excludeFromBudget;

    /**
     * 不计入收支（0否 1是）
     */
    private Integer excludeFromStat;

    /**
     * 记录方式（1页面添加 2导入 3AI识图 4周期记账 5模板记账）
     */
    private Integer sourceType;

}