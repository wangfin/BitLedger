package com.bitledger.pojo;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * 可信设备会话（WebAuthn 解锁凭证）
 */
@TableName("system_device_session")
@Data
@EqualsAndHashCode(callSuper = true)
public class DeviceSession extends BaseDO {

    /**
     * 会话编号
     */
    private Long id;

    /**
     * 所属用户编号
     */
    private Long userId;

    /**
     * 关联的 WebAuthn 凭据编号
     */
    private Long webauthnCredentialId;

    /**
     * Cookie 明文 secret 的 SHA-256（CHAR(64)，唯一）
     */
    private String secretHash;

    /**
     * 会话过期时间（绝对 30 天，不滑动）
     */
    private LocalDateTime expiresTime;

    /**
     * 最近一次使用时间
     */
    private LocalDateTime lastUsedTime;

    /**
     * 撤销时间（登出/关闭设备验证/并发轮换失效时填写）
     */
    private LocalDateTime revokedTime;

}
