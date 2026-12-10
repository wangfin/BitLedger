package com.bitledger.pojo.vo;

import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 设备解锁 出参对象（unlock verify 成功）
 * <p>返回新 JWT（内存使用）+ 轮换后的可信设备 Cookie 明文 secret（服务端只存 SHA-256）。
 */
@Data
public class WebAuthnUnlockResultVO {

    /**
     * 新 JWT（内存使用，不持久化）
     */
    private String token;

    /**
     * 轮换后的可信设备 Cookie 明文 secret（仅本次响应下发）
     */
    @JsonIgnore
    private String cookieValue;

    /**
     * 会话绝对过期时间（30 天，不滑动）
     */
    private LocalDateTime expiresTime;

    /** 是否已建立普通会话并可恢复。 */
    private boolean recoveryEnabled;

    /** 撤销操作 proof（lock/logout 分用途）。 */
    private String lockRevokeProof;

    /** 撤销操作 proof（logout 用途）。 */
    private String logoutRevokeProof;

    /** logout 用途的可信设备撤销 proof。 */
    private String deviceRevokeProof;

    /**
     * 普通登录会话恢复 Cookie 明文 secret（仅服务端回写下发，绝不序列化给浏览器 JS）
     */
    @JsonIgnore
    private String sessionCookieSecret;

    /**
     * 普通登录会话绝对到期时间（epoch 毫秒；不序列化给浏览器 JS）
     */
    @JsonIgnore
    private Long sessionExpiresAtEpochMillis;

}
