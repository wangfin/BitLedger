package com.bitledger.pojo;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.ToString;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 批量账单草稿行
 */
@TableName("bill_batch_row")
@Data
@EqualsAndHashCode(callSuper = true)
public class BillBatchRow extends BaseDO {

    /**
     * 草稿行编号
     */
    private Long id;

    /**
     * 批次编号
     */
    private Long batchId;

    /**
     * 所属用户编号
     */
    private Long userId;

    /**
     * 所属账本编号
     */
    private Long ledgerId;

    /**
     * 来源交易行号（1 起）
     */
    private Integer rowNo;

    /**
     * 来源类型
     */
    private String sourceType;

    /**
     * 完整交易标识 SHA-256（不存明文）
     */
    private String sourceRefHash;

    /**
     * 来源账户别名
     */
    private String sourceAccountAlias;

    /**
     * 交易时间
     */
    private LocalDateTime occurredAt;

    /**
     * 方向（1支出 2收入 0未知/不计收支）
     */
    private Integer direction;

    /**
     * 来源金额（正数）
     */
    private BigDecimal amount;

    /**
     * 脱敏摘要（类型/分类，不含姓名/账号/完整备注）
     */
    private String summary;

    /**
     * 原账单有意义备注（私有；缺失商品说明时为空；不进 VO/日志）
     */
    @ToString.Exclude
    private String sourceRemark;

    /**
     * 去向（0待处理 1可提交 2明确不导入）
     */
    private Integer status;

    /**
     * 原因码
     */
    private String reasonCode;

    /**
     * 原因说明
     */
    private String reasonText;

    /**
     * 最终分类
     */
    private Long categoryId;

    /**
     * 最终钱包
     */
    private Long walletId;

    /**
     * owner 是否手工改过（迟到建议不得覆盖）
     */
    private Boolean manualEdited;

    /**
     * 确认后生成的账单编号
     */
    private Long billId;

    /**
     * 已提交来源唯一键（仅确认时写入；逻辑删除不释放）
     */
    private String committedSourceKey;

    /**
     * 私有规范来源身份摘要（nullable；解析期从可信原件账户/平台命名空间+交易身份派生，
     * 不存交易号/账户明文，不进 VO/MCP/日志）。
     */
    @ToString.Exclude
    private String sourceIdentityHash;

    /**
     * 提交时占用的规范来源唯一键（nullable；仅在选择写入时设置，未提交草稿保持 NULL）。
     */
    @ToString.Exclude
    private String canonicalCommittedKey;

    /**
     * 规范化支付渠道/资金轨道（nullable；如 HUABEI/WECHAT/ALIPAY/BANK/CREDIT_CARD/CASH），
     * 私有，仅用于写入前钱包轨道校验，不进 VO/MCP/日志。
     */
    @ToString.Exclude
    private String sourceChannel;

}
