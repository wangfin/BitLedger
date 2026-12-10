package com.bitledger.pojo.vo;

import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/**
 * MCP 只读授权 列表项 出参对象（不返回 Token 明文，仅摘要前缀用于识别）
 */
@Data
public class McpTokenVO {

    /**
     * 授权编号
     */
    private Long id;

    /**
     * 授权名称
     */
    private String name;

    /**
     * Token 明文前缀（仅用于识别，如 bmcp_a1b2...，不含完整 Token）
     */
    private String tokenPrefix;

    /**
     * 授权账本编号列表
     */
    private List<Long> ledgerIds;

    /**
     * 授权作用域（新签为 read / write 两档；旧 Token 原值回显，便于区分旧授权能力）
     */
    private String scope;

    /**
     * 备注出站勾选（新签两档返回；旧 Token 为 null）
     */
    private Boolean includeRemark;

    /**
     * 过期时间（NULL=永不过期）
     */
    private LocalDateTime expiresTime;

    /**
     * 状态（0启用 1撤销/禁用）
     */
    private Integer status;

    /**
     * 撤销时间（status=1 时填写）
     */
    private LocalDateTime revokedTime;

    /**
     * 最近一次使用时间
     */
    private LocalDateTime lastUsedTime;

    /**
     * 创建时间
     */
    private LocalDateTime createTime;

}
