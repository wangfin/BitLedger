package com.bitledger.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 会话链来源（CSRF/Origin）校验拦截器测试
 * <p>覆盖：可信 Origin 放行、外来源 403、无 Origin 仅 same-origin 且 request authority 精确匹配配置 origin 才放行、
 * authority 不匹配/缺 Host/两者缺失拒绝、cross-site Fetch Metadata 拒绝、伪造 X-Forwarded-Host 不被信任、
 * 功能关闭时不误 403（保留旧 logout）、login 软路径仅标记不下发、Cache-Control: no-store。
 */
class SessionOriginInterceptorTest {

    private SessionOriginInterceptor interceptor;
    private LoginSessionProperties properties;

    @BeforeEach
    void setUp() {
        properties = new LoginSessionProperties();
        properties.setEnabled(true);
        properties.setOrigins(Collections.singletonList("https://app.example.com"));
        interceptor = new SessionOriginInterceptor();
        inject(interceptor, "properties", properties);
        inject(interceptor, "objectMapper", new ObjectMapper());
    }

    private static void inject(Object target, String field, Object value) {
        try {
            java.lang.reflect.Field f = target.getClass().getDeclaredField(field);
            f.setAccessible(true);
            f.set(target, value);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private MockHttpServletRequest request(String uri) {
        MockHttpServletRequest req = new MockHttpServletRequest("POST", uri);
        req.setRequestURI(uri);
        return req;
    }

    /**
     * 请求 authority 与配置 origin 一致的请求（https://app.example.com:443）
     */
    private MockHttpServletRequest matchingAuthorityRequest(String uri) {
        MockHttpServletRequest req = request(uri);
        req.setScheme("https");
        req.setServerName("app.example.com");
        req.setServerPort(443);
        return req;
    }

    @Test
    void hardPath_trustedOrigin_allowed_andNoStore() throws Exception {
        MockHttpServletRequest req = request("/auth/session/restore");
        req.addHeader("Origin", "https://app.example.com");
        MockHttpServletResponse resp = new MockHttpServletResponse();

        assertTrue(interceptor.preHandle(req, resp, null));
        assertEquals(Boolean.TRUE, req.getAttribute(SessionOriginInterceptor.ATTR_TRUSTED_ORIGIN));
        assertEquals("no-store", resp.getHeader("Cache-Control"));
    }

    @Test
    void hardPath_foreignOrigin_rejected403() throws Exception {
        MockHttpServletRequest req = request("/auth/session/lock");
        req.addHeader("Origin", "https://evil.example.com");
        MockHttpServletResponse resp = new MockHttpServletResponse();

        assertFalse(interceptor.preHandle(req, resp, null));
        assertEquals(403, resp.getStatus());
    }

    @Test
    void hardPath_noOrigin_sameSite_authorityMatches_allowed() throws Exception {
        MockHttpServletRequest req = matchingAuthorityRequest("/auth/logout");
        req.addHeader("Sec-Fetch-Site", "same-origin");
        MockHttpServletResponse resp = new MockHttpServletResponse();

        assertTrue(interceptor.preHandle(req, resp, null));
    }

    @Test
    void hardPath_noOrigin_sameSite_authorityMismatch_rejected() throws Exception {
        MockHttpServletRequest req = request("/auth/session/restore");
        req.setScheme("https");
        req.setServerName("evil.example.com"); // 目标 host 与配置 origin 不一致
        req.setServerPort(443);
        req.addHeader("Sec-Fetch-Site", "same-origin");
        MockHttpServletResponse resp = new MockHttpServletResponse();

        assertFalse(interceptor.preHandle(req, resp, null));
        assertEquals(403, resp.getStatus());
    }

    @Test
    void hardPath_noOrigin_forgedForwardedHost_ignored_rejected() throws Exception {
        MockHttpServletRequest req = request("/auth/session/restore");
        req.setScheme("https");
        req.setServerName("evil.example.com");
        req.setServerPort(443);
        // 伪造转发头指向配置 origin：不得被信任
        req.addHeader("X-Forwarded-Host", "app.example.com");
        req.addHeader("X-Forwarded-Proto", "https");
        req.addHeader("Sec-Fetch-Site", "same-origin");
        MockHttpServletResponse resp = new MockHttpServletResponse();

        assertFalse(interceptor.preHandle(req, resp, null));
    }

    @Test
    void hardPath_missingBothOriginAndFetchMetadata_rejected() throws Exception {
        MockHttpServletRequest req = matchingAuthorityRequest("/auth/session/restore");
        MockHttpServletResponse resp = new MockHttpServletResponse();

        assertFalse(interceptor.preHandle(req, resp, null));
        assertEquals(403, resp.getStatus());
    }

    @Test
    void hardPath_crossSiteFetchMetadata_rejectedEvenWithTrustedOrigin() throws Exception {
        MockHttpServletRequest req = request("/auth/session/restore");
        req.addHeader("Origin", "https://app.example.com");
        req.addHeader("Sec-Fetch-Site", "cross-site");
        MockHttpServletResponse resp = new MockHttpServletResponse();

        assertFalse(interceptor.preHandle(req, resp, null));
    }

    @Test
    void hardPath_fetchSiteSameSite_rejectedEvenWithTrustedOrigin() throws Exception {
        // same-site（仅同 registrable domain）不等于同源：有 Fetch Metadata 时必须 same-origin
        MockHttpServletRequest req = request("/auth/session/restore");
        req.addHeader("Origin", "https://app.example.com");
        req.addHeader("Sec-Fetch-Site", "same-site");
        MockHttpServletResponse resp = new MockHttpServletResponse();

        assertFalse(interceptor.preHandle(req, resp, null));
        assertEquals(403, resp.getStatus());
    }

    @Test
    void hardPath_fetchSiteNone_rejected() throws Exception {
        MockHttpServletRequest req = request("/auth/session/lock");
        req.addHeader("Origin", "https://app.example.com");
        req.addHeader("Sec-Fetch-Site", "none");
        MockHttpServletResponse resp = new MockHttpServletResponse();

        assertFalse(interceptor.preHandle(req, resp, null));
        assertEquals(403, resp.getStatus());
    }

    @Test
    void hardPath_noOrigin_sameOrigin_wrongPort_rejected() throws Exception {
        MockHttpServletRequest req = request("/auth/session/restore");
        req.setScheme("https");
        req.setServerName("app.example.com");
        req.setServerPort(8443); // 配置 origin 为 443，端口不一致
        req.addHeader("Sec-Fetch-Site", "same-origin");
        MockHttpServletResponse resp = new MockHttpServletResponse();

        assertFalse(interceptor.preHandle(req, resp, null));
        assertEquals(403, resp.getStatus());
    }

    @Test
    void hardPath_noOrigin_sameOrigin_wrongProtocol_rejected() throws Exception {
        MockHttpServletRequest req = request("/auth/session/restore");
        req.setScheme("http");
        req.setServerName("app.example.com");
        req.setServerPort(80); // 配置 origin 为 https，协议/端口不一致
        req.addHeader("Sec-Fetch-Site", "same-origin");
        MockHttpServletResponse resp = new MockHttpServletResponse();

        assertFalse(interceptor.preHandle(req, resp, null));
        assertEquals(403, resp.getStatus());
    }

    @Test
    void hardPath_featureDisabled_noOrigin_notRejected_keepsLegacyLogout() throws Exception {
        // 功能关闭：不做来源硬校验（避免开关关闭导致旧设备登出被 403）
        properties.setEnabled(false);
        MockHttpServletRequest req = request("/auth/logout");
        MockHttpServletResponse resp = new MockHttpServletResponse();

        assertTrue(interceptor.preHandle(req, resp, null));
        assertEquals(Boolean.FALSE, req.getAttribute(SessionOriginInterceptor.ATTR_TRUSTED_ORIGIN));
    }

    @Test
    void softPath_login_untrustedOrigin_allowedButMarkedFalse() throws Exception {
        MockHttpServletRequest req = request("/auth/login");
        req.addHeader("Origin", "https://evil.example.com");
        MockHttpServletResponse resp = new MockHttpServletResponse();

        assertTrue(interceptor.preHandle(req, resp, null));
        assertEquals(Boolean.FALSE, req.getAttribute(SessionOriginInterceptor.ATTR_TRUSTED_ORIGIN));
        assertEquals("no-store", resp.getHeader("Cache-Control"));
    }

}
