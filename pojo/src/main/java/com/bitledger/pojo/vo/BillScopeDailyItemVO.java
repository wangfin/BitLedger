package com.bitledger.pojo.vo;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 多账本全天账单明细项 出参对象（含来源账本与安全显示数据）
 */
@Data
public class BillScopeDailyItemVO {

    /**
     * 账单编号（wire 字符串，避免大整数精度丢失）
     */
    private String id;

    /**
     * 来源账本编号（wire 字符串）
     */
    private String ledgerId;

    /**
     * 来源账本名称
     */
    private String ledgerName;

    /**
     * 钱包编号（wire 字符串）
     */
    private String walletId;

    /**
     * 钱包名称
     */
    private String walletName;

    /**
     * 主钱包币种（无法确认时为 null）
     */
    private String walletCurrency;

    /**
     * 关联钱包编号（特殊类型使用；"0" 表示无）
     */
    private String fromWalletId;

    /**
     * 关联钱包名称
     */
    private String fromWalletName;

    /**
     * 关联钱包币种
     */
    private String fromWalletCurrency;

    /**
     * 分类编号（wire 字符串）
     */
    private String categoryId;

    /**
     * 分类名称（特殊类型或分类已删除时为 null）
     */
    private String categoryName;

    /**
     * 分类图标（特殊类型或分类已删除时为 null）
     */
    private String categoryIcon;

    /**
     * 类型（1支出 2收入 3转账 4借出 5借入 6还款 7退款）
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
     * 不计入收支（0否 1是）
     */
    private Integer excludeFromStat;

    /**
     * 记录方式（1页面添加 2导入 3AI识图 4周期记账 5模板记账）
     */
    private Integer sourceType;
}
