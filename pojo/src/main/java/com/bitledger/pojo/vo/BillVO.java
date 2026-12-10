package com.bitledger.pojo.vo;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 收支账单 出参对象
 */
@Data
public class BillVO {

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
    private Long fromWalletId;

    /**
     * 分类编号
     */
    private Long categoryId;

    /**
     * 类型（1支出 2收入 3转账 4借出 5借入 6还款）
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
     * 创建时间
     */
    private LocalDateTime createTime;

    /**
     * 标签列表
     */
    private List<TagVO> tags;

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

    /**
     * 记录方式中文名（前端展示用）
     */
    private String sourceTypeName;

    /**
     * 关联账单编号（退款生成的账单指向原账单；当前表无字段，存于 remark "退款-原账单[xxx]"，前端解析即可）
     */
    private Long relatedBillId;

    /**
     * 退款标志（true=该账单是某原账单的退款记录；前端禁用再退款）
     */
    private Boolean isRefund;

}