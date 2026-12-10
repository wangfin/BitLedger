package com.bitledger.pojo.bo;

import lombok.Data;

import java.util.List;

/**
 * 运维签发一次性奖励许可的规格（由本机受控入口读取；不进入任何 HTTP/MCP 请求）。
 * <p>只包含摘要与结构化字段；原件路径由运维在本机提供，签发后不再保存路径。
 */
@Data
public class RewardPermitIssueSpec {

    /** owner 用户编号（必须与 Token 归属一致） */
    private Long ownerUserId;

    /** 目标账本编号（必须在 Token 授权范围内） */
    private Long ledgerId;

    /** 绑定的现有 MCP 写 Token 编号 */
    private Long tokenId;

    /** 运维提供的 owner 执行授权标识（审计字段，不含敏感信息） */
    private String ownerAuthorizationRef;

    /** 许可有效期（分钟，1~1440） */
    private Integer expiresMinutes;

    /** 活动标识（结构化对方/说明必须包含；由运维按原件选择，不在代码中硬编码） */
    private String activityMarker;

    /** 期望的原结构化类型（例如“其他”） */
    private String expectedType;

    /** 许可绑定的既定分类（必填；派生草稿与入账均不得改用其他分类） */
    private Long categoryId;

    /** 许可绑定的既定钱包（必填；派生草稿与入账均不得改用其他钱包） */
    private Long walletId;

    /** 来源原件（本机路径 + 期望 SHA-256） */
    private List<SourceFile> sourceFiles;

    /** 来源批次及其选集（行号、完整来源哈希与不可变字段） */
    private List<SourceBatch> sourceBatches;

    @Data
    public static class SourceFile {

        /** 本机原件路径（仅签发时读取） */
        private String path;

        /** 期望的 SHA-256（须与来源批次 input_hash 一致） */
        private String sha256;
    }

    @Data
    public static class SourceBatch {

        private Long batchId;

        private Integer expectedVersion;

        private String expectedContentHash;

        private List<Row> rows;
    }

    @Data
    public static class Row {

        private Integer rowNo;

        /** 完整来源哈希（SHA-256） */
        private String sourceRefHash;

        /** 不可变金额（正数，最多 2 位小数） */
        private String amount;

        /** 不可变方向（1支出 2收入） */
        private Integer direction;

        /** 不可变交易时间（yyyy-MM-dd HH:mm:ss） */
        private String occurredAt;
    }
}
