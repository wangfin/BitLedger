package com.bitledger.config;

import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 客户端 IP 解析：验证生产 Nginx 追加 X-Forwarded-For 时不会被客户端伪造的最左段绕过。
 */
class ClientIpResolverTest {

    private HttpServletRequest request(String realIp, String forwardedFor, String remoteAddr) {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getHeader("X-Real-IP")).thenReturn(realIp);
        when(request.getHeader("X-Forwarded-For")).thenReturn(forwardedFor);
        when(request.getRemoteAddr()).thenReturn(remoteAddr);
        return request;
    }

    @Test
    void xRealIpFromNginx_winsOverSpoofableForwardedFor() {
        HttpServletRequest request = request("203.0.113.9", "1.2.3.4, 10.0.0.5", "127.0.0.1");
        assertEquals("203.0.113.9", ClientIpResolver.resolve(request));
    }

    @Test
    void forwardedFor_takesRightmostProxyAppendedAddress_notClientSuppliedLeftmost() {
        HttpServletRequest request = request(null, "1.2.3.4, 10.0.0.5", "127.0.0.1");
        assertEquals("10.0.0.5", ClientIpResolver.resolve(request));
    }

    @Test
    void forwardedFor_skipsInvalidRightmostCandidate() {
        HttpServletRequest request = request(null, "1.2.3.4, unknown", "127.0.0.1");
        assertEquals("1.2.3.4", ClientIpResolver.resolve(request));
    }

    @Test
    void invalidRealIp_fallsBackToForwardedFor() {
        HttpServletRequest request = request("not-an-ip", "198.51.100.7", "127.0.0.1");
        assertEquals("198.51.100.7", ClientIpResolver.resolve(request));
    }

    @Test
    void noProxyHeaders_fallsBackToRemoteAddr() {
        HttpServletRequest request = request(null, null, "192.0.2.10");
        assertEquals("192.0.2.10", ClientIpResolver.resolve(request));
    }

    @Test
    void nonLoopbackPeer_ignoresSpoofedProxyHeaders() {
        HttpServletRequest request = request("1.2.3.4", "5.6.7.8", "192.0.2.10");
        assertEquals("192.0.2.10", ClientIpResolver.resolve(request));
    }

    @Test
    void ipv6Literal_isAccepted() {
        HttpServletRequest request = request("2001:db8::1", null, "127.0.0.1");
        assertEquals("2001:db8::1", ClientIpResolver.resolve(request));
    }

    @Test
    void hostnameOrInjectedText_isRejected() {
        HttpServletRequest request = request("evil.example.com\nforged", null, "also-bad");
        assertNull(ClientIpResolver.resolve(request));
    }

}
