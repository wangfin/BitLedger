package com.bitledger.config;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 可信设备 Cookie 构建器测试
 * <p>验证：HttpOnly + Secure（prod 强制 / dev localhost 可配 false）+ SameSite=Strict + Path=/api/auth + 绝对 Max-Age。
 */
class WebAuthnCookieBuilderTest {

    private WebAuthnProperties properties;

    @BeforeEach
    void setUp() {
        properties = new WebAuthnProperties();
        properties.setCookieName("bitledger_device");
        properties.setCookiePath("/api/auth");
        properties.setCookieSecure(true);
    }

    @Test
    void addCookie_secureMode_headerHasHttpOnlyStrictAndSecure() {
        WebAuthnCookieBuilder builder = new WebAuthnCookieBuilder(properties);
        MockHttpServletResponse response = new MockHttpServletResponse();

        LocalDateTime expires = LocalDateTime.now().plusDays(30);
        builder.addCookie(response, "secret-value", expires);

        String header = response.getHeader("Set-Cookie");
        assertNotNull(header);
        assertTrue(header.startsWith("bitledger_device=secret-value"));
        assertTrue(header.contains("Path=/api/auth"));
        assertTrue(header.contains("HttpOnly"));
        assertTrue(header.contains("SameSite=Strict"));
        assertTrue(header.contains("Secure"));
        assertTrue(header.contains("Max-Age="));
        // 绝对 30 天 = 2592000 秒（允许小偏差）
        String maxAge = header.replaceAll(".*Max-Age=(\\d+).*", "$1");
        int ma = Integer.parseInt(maxAge);
        assertTrue(ma > 2590000 && ma <= 2592000, "Max-Age 应为约 30 天，实际 " + ma);
    }

    @Test
    void addCookie_devInsecureMode_noSecureAttribute() {
        properties.setCookieSecure(false);
        WebAuthnCookieBuilder builder = new WebAuthnCookieBuilder(properties);
        MockHttpServletResponse response = new MockHttpServletResponse();

        builder.addCookie(response, "secret-value", LocalDateTime.now().plusDays(1));

        String header = response.getHeader("Set-Cookie");
        assertNotNull(header);
        assertTrue(header.contains("HttpOnly"));
        assertTrue(header.contains("SameSite=Strict"));
        assertTrue(!header.contains("; Secure"), "dev localhost 模式不应带 Secure");
    }

    @Test
    void clearCookie_setsMaxAgeZero() {
        WebAuthnCookieBuilder builder = new WebAuthnCookieBuilder(properties);
        MockHttpServletResponse response = new MockHttpServletResponse();

        builder.clearCookie(response);

        String header = response.getHeader("Set-Cookie");
        assertNotNull(header);
        assertTrue(header.contains("Max-Age=0"));
        assertTrue(header.contains("HttpOnly"));
        assertTrue(header.contains("SameSite=Strict"));
    }
}
