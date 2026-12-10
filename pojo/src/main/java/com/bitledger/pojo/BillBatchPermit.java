package com.bitledger.pojo;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * 批量账单一次性入账许可（服务端运维签发；只存摘要与核准字段）。
 */
@TableName("bill_batch_permit")
@Data
@EqualsAndHashCode(callSuper = true)
public class BillBatchPermit extends BaseDO {

    /** 许可编号 */
    private Long id;

    /** 所属用户编号 */
    private Long userId;

    /** 所属账本编号 */
    private Long ledgerId;

    /** 绑定的现有 MCP 写 Token 编号 */
    private Long tokenId;

    /** 派生草稿批次编号（只含许可选集） */
    private Long derivedBatchId;

    /** 来源批次编号（升序，逗号分隔） */
    private String sourceBatchIds;

    /** 来源原件 SHA-256（升序，逗号分隔） */
    private String sourceFileSha;

    /** 签发规格规范化摘要 */
    private String specHash;

    /** 签发时已登记别名集合摘要（检测签发后新增别名） */
    private String aliasWatermark;

    /** 状态（0有效 1已消费 2已撤销） */
    private Integer status;

    /** 许可过期时间 */
    private LocalDateTime expiresTime;

    /** 运维提供的 owner 执行授权标识（审计用） */
    private String ownerAuthRef;

    /** 消费时间 */
    private LocalDateTime consumedTime;

}
