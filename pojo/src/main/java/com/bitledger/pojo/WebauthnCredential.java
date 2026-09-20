package com.bitledger.pojo;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * WebAuthn 平台认证凭据
 */
@TableName("system_webauthn_credential")
@Data
@EqualsAndHashCode(callSuper = true)
public class WebauthnCredential extends BaseDO {

    /**
     * 凭据编号
     */
    private Long id;

    /**
     * 所属用户编号
     */
    private Long userId;

    /**
     * 凭据 ID（WebAuthn credentialId，VARBINARY(1024)）
     */
    private byte[] credentialId;

    /**
     * 公钥（COSE 编码 publicKey，BLOB）
     */
    private byte[] publicKey;

    /**
     * 用户句柄（userHandle，VARBINARY(64)，等价服务端生成并稳定保存的用户标识）
     */
    private byte[] userHandle;

    /**
     * 签名计数器（signatureCount，防回退）
     */
    private Long signatureCount;

    /**
     * 传输方式（JSON 数组文本，如 ["internal","hybrid"]）
     */
    private String transports;

    /**
     * 状态（0启用 1关闭/撤销）
     */
    private Integer status;

    /**
     * 最近一次使用时间
     */
    private LocalDateTime lastUsedTime;

    /**
     * 撤销时间（status=1 时填写）
     */
    private LocalDateTime revokedTime;

}
