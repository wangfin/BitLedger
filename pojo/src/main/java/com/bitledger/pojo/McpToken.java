package com.bitledger.pojo;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * MCP 只读授权 Token（服务端只存 Token 明文 SHA-256 摘要，明文仅创建时展示一次）
 */
@TableName("system_mcp_token")
@Data
@EqualsAndHashCode(callSuper = true)
public class McpToken extends BaseDO {

    /**
     * 授权编号
     */
    private Long id;

    /**
     * 所属用户编号
     */
    private Long userId;

    /**
     * 授权名称（用户自定义备注，用于列表识别）
     */
    private String name;

    /**
     * Token 明文 SHA-256 摘要（64 位十六进制，唯一；明文不落库）
     */
    private String tokenHash;

    /**
     * Token 明文前缀（用于列表展示识别，如 bmcp_a1b2...，不泄露完整 Token）
     */
    private String tokenPrefix;

    /**
     * 授权账本编号（JSON 数组文本，如 [1,2,3]；空数组=无账本）
     */
    private String ledgerIds;

    /**
     * 授权作用域（read 只读不含备注；read_with_remark 只读含账单备注）
     */
    private String scope;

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
     * 最近一次使用时间（请求鉴权成功时更新）
     */
    private LocalDateTime lastUsedTime;

}
