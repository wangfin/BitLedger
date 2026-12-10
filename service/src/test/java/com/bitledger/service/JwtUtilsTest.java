package com.bitledger.service;

import cn.hutool.jwt.JWT;
import cn.hutool.jwt.JWTUtil;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * JwtUtils sid 载荷回归测试：带 sid 签发后解析可回读；不带 sid 时保持旧无状态（sid=null）。
 */
class JwtUtilsTest {

    private static void setField(Object target, String field, Object value) {
        try {
            java.lang.reflect.Field f = target.getClass().getDeclaredField(field);
            f.setAccessible(true);
            f.set(target, value);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private JwtUtils jwtUtils() {
        JwtUtils u = new JwtUtils();
        setField(u, "secret", "unit-test-jwt-secret-which-is-long-enough-000001");
        setField(u, "expireHours", 168L);
        setField(u, "accessExpireHours", 12L);
        return u;
    }

    @Test
    void createTokenWithSid_parseReturnsSid() {
        JwtUtils u = jwtUtils();
        String token = u.createToken(7L, "alice", "sid-123");
        LoginUserContext.LoginUser loginUser = u.parseToken(token);
        assertNotNull(loginUser);
        assertEquals(Long.valueOf(7L), loginUser.getUserId());
        assertEquals("alice", loginUser.getUsername());
        assertEquals("sid-123", loginUser.getSid());
    }

    @Test
    void createTokenWithoutSid_parseReturnsNullSid() {
        JwtUtils u = jwtUtils();
        String token = u.createToken(7L, "alice");
        LoginUserContext.LoginUser loginUser = u.parseToken(token);
        assertNotNull(loginUser);
        assertNull(loginUser.getSid());
    }

    @Test
    void tamperedToken_returnsNull() {
        JwtUtils u = jwtUtils();
        String token = u.createToken(7L, "alice", "sid-123");
        assertNull(u.parseToken(token + "x"));
    }

    @Test
    void deviceRevokeHash_roundTripsHashAndExplicitEmpty() {
        JwtUtils u = jwtUtils();
        String token = u.createToken(7L, "alice", "sid-123");
        String hash = "a".repeat(64);
        String decorated = u.withDeviceRevokeHash(token, hash);
        assertEquals(hash, u.getDeviceRevokeHash(decorated));
        assertEquals("", u.getDeviceRevokeHash(u.withDeviceRevokeHash(token, "")));
        assertEquals("sid-123", u.parseToken(decorated).getSid());
    }

    @Test
    void deviceRevokeHash_legacyClaimIsAbsent() {
        JwtUtils u = jwtUtils();
        assertNull(u.getDeviceRevokeHash(u.createToken(7L, "alice", "sid-123")));
    }

    @Test
    void deviceRevokeHash_rejectsNullAndMalformedClaims() {
        JwtUtils u = jwtUtils();
        String token = u.createToken(7L, "alice", "sid-123");
        assertThrows(RuntimeException.class, () -> u.withDeviceRevokeHash(token, null));
        assertThrows(RuntimeException.class, () -> u.withDeviceRevokeHash(token, "not-a-hash"));
        assertThrows(RuntimeException.class, () -> u.getDeviceRevokeHash(signedWithClaim(u, "bad")));
        assertThrows(RuntimeException.class, () -> u.getDeviceRevokeHash(signedWithClaim(u, 42)));
    }

    @Test
    void deviceRevokeHash_rejectsTamperedAndExpiredTokens() {
        JwtUtils u = jwtUtils();
        String token = u.createToken(7L, "alice", "sid-123");
        assertThrows(RuntimeException.class, () -> u.getDeviceRevokeHash(token + "x"));
        assertThrows(RuntimeException.class, () -> u.withDeviceRevokeHash(token + "x", ""));
        Map<String, Object> payloads = new HashMap<>();
        payloads.put("userId", 7L);
        payloads.put("username", "alice");
        payloads.put("sid", "sid-123");
        JWT expiredJwt = JWT.create();
        payloads.forEach(expiredJwt::setPayload);
        String expired = expiredJwt.setExpiresAt(new Date(1L))
                .setKey("unit-test-jwt-secret-which-is-long-enough-000001".getBytes(StandardCharsets.UTF_8)).sign();
        assertThrows(RuntimeException.class, () -> u.getDeviceRevokeHash(expired));
        assertThrows(RuntimeException.class, () -> u.withDeviceRevokeHash(expired, ""));
    }

    @Test
    void decoratingToken_preservesSignedPayloadIncludingExpiration() {
        JwtUtils u = jwtUtils();
        String original = u.createToken(7L, "alice", "sid-123");
        String decorated = u.withDeviceRevokeHash(original, "b".repeat(64));
        assertEquals(JWTUtil.parseToken(original).getPayloads().get("userId").toString(),
                JWTUtil.parseToken(decorated).getPayloads().get("userId").toString());
        assertEquals(JWTUtil.parseToken(original).getPayloads().get("sid"),
                JWTUtil.parseToken(decorated).getPayloads().get("sid"));
        assertEquals(JWTUtil.parseToken(original).getPayloads().get("exp").toString(),
                JWTUtil.parseToken(decorated).getPayloads().get("exp").toString());
        assertFalse(JWTUtil.parseToken(decorated).getPayloads().containsKey("secret"));
        assertNotNull(u.parseToken(decorated));
    }

    private String signedWithClaim(JwtUtils u, Object claim) {
        String original = u.createToken(7L, "alice", "sid-123");
        Map<String, Object> payloads = new HashMap<>(JWTUtil.parseToken(original).getPayloads());
        JWT malformed = JWT.create();
        payloads.forEach(malformed::setPayload);
        malformed.setPayload("deviceRevokeHash", claim);
        return malformed.setKey("unit-test-jwt-secret-which-is-long-enough-000001".getBytes(StandardCharsets.UTF_8)).sign();
    }

}
