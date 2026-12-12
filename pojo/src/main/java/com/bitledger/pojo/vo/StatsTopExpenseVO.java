package com.bitledger.pojo.vo;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 统计大额支出 出参对象
 */
@Data
public class StatsTopExpenseVO {

    /**
     * 账单编号
     */
    private Long billId;

    /**
     * 账单时间
     */
    private LocalDateTime billTime;

    /**
     * 支出金额
     */
    private BigDecimal amount;

    /**
     * 分类名称（分类已删除或无法识别时为空）
     */
    private String categoryName;

    /**
     * 钱包名称（钱包已删除或无法识别时为空）
     */
    private String walletName;

}
