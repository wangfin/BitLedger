package com.bitledger.config;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 普通登录会话恢复 Cookie 构建测试
 * <p>覆盖：属性完整（HostOnly 无 Domain / Path / HttpOnly / SameSite=Strict / Secure）、
 * Max-Age 硬上限（≤12h）、清 Cookie（Max-Age=0）、secure 可关。
 */
class LoginSessionCookieBuilderTest {

    private LoginSessionProperties props(boolean secure) {
        LoginSessionProperties p = new LoginSessionProperties();
        p.setCookieName("bitledger_session");
        p.setCookiePath("/api/auth");
        p.setCookieSecure(secure);
        p.setAbsoluteHours(12);
        return p;
    }

    @Test
    void addCookie_hasExpectedAttributes_andNoDomain() {
        LoginSessionCookieBuilder builder = new LoginSessionCookieBuilder(props(true));
        MockHttpServletResponse response = new MockHttpServletResponse();
        builder.addCookie(response, "SECRET", System.currentTimeMillis() + 3_601_000L);

        String header = response.getHeader("Set-Cookie");
        assertTrue(header.startsWith("bitledger_session=SECRET"), "Cookie 名与值");
        assertTrue(header.contains("Path=/api/auth"));
        assertTrue(header.contains("HttpOnly"));
        assertTrue(header.contains("SameSite=Strict"));
        assertTrue(header.contains("Secure"));
        assertFalse(header.contains("Domain="), "HostOnly：不得写 Domain");
        assertTrue(header.contains("Max-Age=3601"));
    }

    @Test
    void addCookie_maxAgeCappedAtAbsoluteHours() {
        LoginSessionCookieBuilder builder = new LoginSessionCookieBuilder(props(false));
        MockHttpServletResponse response = new MockHttpServletResponse();
        // 传入远超绝对有效期的到期时间，必须被硬上限截断为 12h=43200s
        builder.addCookie(response, "S", System.currentTimeMillis() + 100L * 3600_000L);
        assertTrue(response.getHeader("Set-Cookie").contains("Max-Age=43200"));
        assertFalse(response.getHeader("Set-Cookie").contains("Secure"), "secure=false 不带 Secure");
    }

    @Test
    void clearCookie_maxAgeZero() {
        LoginSessionCookieBuilder builder = new LoginSessionCookieBuilder(props(true));
        MockHttpServletResponse response = new MockHttpServletResponse();
        builder.clearCookie(response);
        String header = response.getHeader("Set-Cookie");
        assertTrue(header.contains("Max-Age=0"));
        assertTrue(header.startsWith("bitledger_session="));
    }

}
