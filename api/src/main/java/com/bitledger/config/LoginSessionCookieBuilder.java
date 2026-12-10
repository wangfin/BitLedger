package com.bitledger.config;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;

/**
 * 普通登录会话恢复 Cookie 构建器
 * <p>属性：HostOnly（不写 Domain）+ Path=/api/auth + HttpOnly + Secure（prod 强制，dev localhost 可配 false）
 * + SameSite=Strict + 绝对 Max-Age（≤12h，不滑动）。
 * <p>与可信设备 Cookie 相互独立：统一手写单个 {@code Set-Cookie} 响应头（addHeader），避免与 addCookie 重复或互相吞并。
 * <p>Cookie 值为 >=256bit 随机 secret（明文），服务端只存 SHA-256。
 */
@Component
public class LoginSessionCookieBuilder {

    private final LoginSessionProperties properties;

    public LoginSessionCookieBuilder(LoginSessionProperties properties) {
        this.properties = properties;
    }

    /**
     * 写入恢复 Cookie（绝对 Max-Age，不滑动）
     *
     * @param response            HTTP 响应
     * @param secret              明文 secret
     * @param expiresAtEpochMillis 会话绝对到期时间（epoch 毫秒）
     */
    public void addCookie(HttpServletResponse response, String secret, long expiresAtEpochMillis) {
        long maxAgeSeconds = Math.max(0, (expiresAtEpochMillis - System.currentTimeMillis()) / 1000);
        // 硬上限：绝不超过配置的绝对有效期
        long cap = properties.getAbsoluteHours() * 3600L;
        if (maxAgeSeconds > cap) {
            maxAgeSeconds = cap;
        }
        response.addHeader("Set-Cookie", cookieHeader(secret, maxAgeSeconds));
    }

    /**
     * 清理恢复 Cookie（Max-Age=0）
     */
    public void clearCookie(HttpServletResponse response) {
        response.addHeader("Set-Cookie", cookieHeader("", 0));
    }

    private String cookieHeader(String value, long maxAgeSeconds) {
        StringBuilder sb = new StringBuilder();
        sb.append(properties.getCookieName()).append('=').append(value);
        sb.append("; Max-Age=").append(maxAgeSeconds);
        if (properties.getCookiePath() != null && !properties.getCookiePath().isEmpty()) {
            sb.append("; Path=").append(properties.getCookiePath());
        }
        if (properties.isCookieSecure()) {
            sb.append("; Secure");
        }
        sb.append("; HttpOnly; SameSite=Strict");
        return sb.toString();
    }

}
