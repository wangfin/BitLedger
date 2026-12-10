package com.bitledger.pojo;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 批量账单草稿批次
 */
@TableName("bill_batch")
@Data
@EqualsAndHashCode(callSuper = true)
public class BillBatch extends BaseDO {

    /**
     * 批次编号
     */
    private Long id;

    /**
     * 所属用户编号
     */
    private Long userId;

    /**
     * 所属账本编号
     */
    private Long ledgerId;

    /**
     * 来源类型（ALIPAY_DETAIL / ALIPAY_FLOW / WECHAT_XLSX）
     */
    private String sourceType;

    /**
     * 用户显式选择的来源账户别名（不是钱包）
     */
    private String sourceAccountAlias;

    /**
     * 上传请求幂等键
     */
    private String requestKey;

    /**
     * 原始上传字节 SHA-256
     */
    private String inputHash;

    /**
     * 当前草稿内容 SHA-256
     */
    private String contentHash;

    /**
     * 状态（0草稿 1已提交）
     */
    private Integer status;

    /**
     * 草稿版本
     */
    private Integer version;

    /**
     * 源交易行数
     */
    private Integer totalRows;

    /**
     * 可提交行数
     */
    private Integer readyRows;

    /**
     * 待处理行数
     */
    private Integer pendingRows;

    /**
     * 明确不导入行数
     */
    private Integer excludedRows;

    /**
     * 收入方向金额
     */
    private BigDecimal incomeAmount;

    /**
     * 支出方向金额
     */
    private BigDecimal expenseAmount;

    /**
     * 方向未知金额
     */
    private BigDecimal unknownAmount;

    /**
     * 草稿不可继续使用时间
     */
    private LocalDateTime expiresTime;

    /**
     * 确认入账时间
     */
    private LocalDateTime submittedTime;

    /**
     * 稳定提交回执 JSON
     */
    private String receipt;

    /**
     * 最近一次 prepare 请求键
     */
    private String lastRequestKey;

    /**
     * 最近一次 prepare 请求内容摘要
     */
    private String lastRequestHash;

}
