package com.bitledger.pojo.vo;

import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/**
 * MCP 只读授权 创建结果 出参对象（含一次性展示的 Token 明文，服务端不持久化明文）
 */
@Data
public class McpTokenCreateVO {

    /**
     * 授权编号
     */
    private Long id;

    /**
     * 授权名称
     */
    private String name;

    /**
     * Token 明文（仅本次创建展示一次，请立即保存；服务端只存 SHA-256 摘要，无法二次找回）
     */
    private String token;

    /**
     * Token 明文前缀（用于列表识别）
     */
    private String tokenPrefix;

    /**
     * 授权账本编号列表
     */
    private List<Long> ledgerIds;

    /**
     * 授权作用域（新签为 read / write 两档；旧 Token 原值回显）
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

}
