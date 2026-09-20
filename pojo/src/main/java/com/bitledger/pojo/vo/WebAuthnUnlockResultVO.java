package com.bitledger.pojo.vo;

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
    private String cookieValue;

    /**
     * 会话绝对过期时间（30 天，不滑动）
     */
    private LocalDateTime expiresTime;

}
