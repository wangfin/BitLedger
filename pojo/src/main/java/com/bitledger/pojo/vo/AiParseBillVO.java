package com.bitledger.pojo.vo;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * AI 一句话记账解析结果 出参对象
 * <p>仅用于前端 `pages/bill/add.vue` 表单预填：不创建账单、不更新余额；
 * 用户确认后继续走现有 `/bill/create`（sourceType 保持现有页面记账语义）。
 */
@Data
public class AiParseBillVO {

    /**
     * 解析是否成功（false 时各字段为空，前端直接忽略预填）
     */
    private Boolean success;

    /**
     * 类型（1支出 2收入）；AI 缺省或不合法时为空，前端保留用户当前选择
     */
    private Integer type;

    /**
     * 金额（正数，BigDecimal）；AI 缺省或不合法时为空，前端保留用户当前输入
     */
    private BigDecimal amount;

    /**
     * 账单时间（yyyy-MM-dd HH:mm:ss）；AI 缺省或不合法时为空，前端保留当前时间
     */
    private LocalDateTime billTime;

    /**
     * 钱包编号（必须取自该账本可用钱包白名单）；AI 缺省或伪造时为空，不能伪造 ID
     */
    private Long walletId;

    /**
     * 分类编号（必须取自"预置 + 该账本"分类白名单且与 type 类型一致）；AI 缺省或伪造时为空
     */
    private Long categoryId;

    /**
     * 备注
     */
    private String remark;

}
