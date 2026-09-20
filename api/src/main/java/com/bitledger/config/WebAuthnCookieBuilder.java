package com.bitledger.config;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

/**
 * 可信设备 Cookie 构建器
 * <p>属性：HttpOnly + Secure（prod 强制，dev localhost 可配 false）+ SameSite=Strict + Path=/api/auth + 绝对 Max-Age。
 * <p>Cookie 保存 >=256bit 随机 secret（明文），DB 只存 SHA-256。
 * <p>注意：Servlet 标准 {@code response.addCookie} 不支持 SameSite，这里统一手写单个 Set-Cookie 响应头，
 * 避免 addCookie 与 addHeader 重复产生两个 Set-Cookie。
 */
@Component
public class WebAuthnCookieBuilder {

    private final WebAuthnProperties properties;

    public WebAuthnCookieBuilder(WebAuthnProperties properties) {
        this.properties = properties;
    }

    /**
     * 写入可信设备 Cookie
     *
     * @param response    HTTP 响应
     * @param secret      明文 secret
     * @param expiresTime 绝对过期时间
     */
    public void addCookie(HttpServletResponse response, String secret, LocalDateTime expiresTime) {
        // 绝对 Max-Age（秒），不滑动
        long maxAge = Math.max(0, ChronoUnit.SECONDS.between(LocalDateTime.now(), expiresTime));
        String header = cookieHeader(secret, maxAge);
        response.addHeader("Set-Cookie", header);
    }

    /**
     * 清理可信设备 Cookie
     */
    public void clearCookie(HttpServletResponse response) {
        String header = cookieHeader("", 0);
        response.addHeader("Set-Cookie", header);
    }

    private String cookieHeader(String value, long maxAge) {
        StringBuilder sb = new StringBuilder();
        sb.append(properties.getCookieName()).append('=').append(value);
        sb.append("; Max-Age=").append(maxAge);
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
