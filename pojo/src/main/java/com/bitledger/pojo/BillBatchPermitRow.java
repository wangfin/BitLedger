package com.bitledger.pojo;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 批量账单一次性入账许可行：绑定不可变金额/方向/时间与同源跨别名摘要。
 */
@TableName("bill_batch_permit_row")
@Data
@EqualsAndHashCode(callSuper = true)
public class BillBatchPermitRow extends BaseDO {

    /** 许可行编号 */
    private Long id;

    /** 许可编号 */
    private Long permitId;

    /** 所属用户编号 */
    private Long userId;

    /** 所属账本编号 */
    private Long ledgerId;

    /** 派生草稿行号（1 起） */
    private Integer rowNo;

    /** 来源批次编号 */
    private Long sourceBatchId;

    /** 来源批次行号 */
    private Integer sourceRowNo;

    /** 来源类型 */
    private String sourceType;

    /** 来源账户别名 */
    private String sourceAccountAlias;

    /** 完整交易标识 SHA-256（不存明文） */
    private String sourceRefHash;

    /** 同源跨已登记别名哈希（JSON 数组，摘要） */
    private String aliasVariants;

    /** 平台+完整交易号（不含别名）摘要 */
    private String canonicalSourceKey;

    /** 消费时写入的唯一同源键（并发下仅允许一次） */
    private String consumedCanonicalKey;

    /** 许可绑定的既定分类 */
    private Long categoryId;

    /** 许可绑定的既定钱包 */
    private Long walletId;

    /** 不可变金额（正数） */
    private BigDecimal amount;

    /** 不可变方向（1支出 2收入） */
    private Integer direction;

    /** 不可变交易时间 */
    private LocalDateTime occurredAt;

}
