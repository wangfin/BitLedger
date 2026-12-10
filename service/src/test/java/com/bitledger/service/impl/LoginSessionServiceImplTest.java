package com.bitledger.service.impl;

import com.bitledger.config.LoginSessionProperties;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.mapper.UserMapper;
import com.bitledger.pojo.User;
import com.bitledger.service.LoginSessionService;
import com.bitledger.utils.ServiceException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 普通登录会话 Service 测试（Mockito，不连真实 Redis）
 * <p>覆盖：创建只存哈希索引不存明文、有效会话校验+touch、绝对过期/空闲超时/禁用/改密指纹不匹配拒绝、
 * Lua touch 失败拒绝、空 sid 拒绝、恢复索引缺失、锁定清理、Redis 不可用受控错误、功能关闭不创建。
 * <p>真实 Lua/并发由独立真实 Redis 集成测试覆盖（见测试报告），本类仅验证 Java 侧编排。
 */
class LoginSessionServiceImplTest {

    private LoginSessionServiceImpl service;
    private LoginSessionProperties properties;
    private UserMapper userMapper;
    private StringRedisTemplate redis;
    private ValueOperations<String, String> valueOps;
    private ObjectMapper objectMapper;

    private static final String HASH_A = "$2a$10$abcdefghijklmnopqrstuvAAAABBBBCCCCDDDDEEEEFFFFGGGG";

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        service = new LoginSessionServiceImpl();
        properties = new LoginSessionProperties();
        properties.setEnabled(true);
        properties.setCookieName("bitledger_session");
        properties.setCookiePath("/api/auth");
        properties.setAbsoluteHours(12);
        properties.setIdleMinutes(30);
        userMapper = mock(UserMapper.class);
        redis = mock(StringRedisTemplate.class);
        valueOps = mock(ValueOperations.class);
        objectMapper = new ObjectMapper();
        when(redis.opsForValue()).thenReturn(valueOps);
        // Redis 时钟（TIME Lua）走 2 参 execute 重载
        when(redis.execute(any(), anyList())).thenReturn(1_700_000_000_000L);
        inject(service, "properties", properties);
        inject(service, "userMapper", userMapper);
        inject(service, "stringRedisTemplate", redis);
        inject(service, "objectMapper", objectMapper);
        inject(service, "signingSecret", "unit-test-signing-secret-which-is-long-enough-0001");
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

    private String sha256Hex(String value) {
        try {
            MessageDigest d = MessageDigest.getInstance("SHA-256");
            byte[] h = d.digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : h) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * 通过 create() 落库并捕获会话 JSON（取 session key 那条），同时校验索引只含哈希。
     */
    private String createAndCaptureJson(LoginSessionService.IssuedSession issued) {
        ArgumentCaptor<String> keyCap = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> valCap = ArgumentCaptor.forClass(String.class);
        verify(valueOps, times(2)).set(keyCap.capture(), valCap.capture(), eq(12L), eq(TimeUnit.HOURS));
        List<String> keys = keyCap.getAllValues();
        List<String> vals = valCap.getAllValues();
        String sessionJson = null;
        String expectedIndexKey = "login:session:idx:" + sha256Hex(issued.getCookieSecret());
        for (int i = 0; i < keys.size(); i++) {
            if (keys.get(i).startsWith("login:session:idx:")) {
                assertEquals(expectedIndexKey, keys.get(i), "索引 key 必须为 cookie secret 的 SHA-256");
                assertEquals(issued.getSid(), vals.get(i), "索引值应为 sid");
                assertFalse(vals.get(i).contains(issued.getCookieSecret()), "索引值不得含明文 secret");
            } else {
                assertEquals("login:session:" + issued.getSid(), keys.get(i));
                sessionJson = vals.get(i);
            }
        }
        assertNotNull(sessionJson);
        assertFalse(sessionJson.contains(issued.getCookieSecret()), "会话记录不得含明文 cookie secret");
        assertFalse(sessionJson.toLowerCase().contains("password"), "会话记录不得含 password");
        return sessionJson;
    }

    private User user(long id, int status, String hash) {
        User u = new User();
        u.setId(id);
        u.setStatus(status);
        u.setUsername("alice");
        u.setPassword(hash);
        return u;
    }

    @Test
    void create_storesHashIndex_only() {
        LoginSessionService.IssuedSession issued = service.create(5L, "alice", HASH_A);
        assertNotNull(issued);
        assertEquals(43, issued.getCookieSecret().length(), "32 字节 base64url 无填充 = 43 字符");
        createAndCaptureJson(issued);
    }

    @Test
    void create_disabled_returnsNull() {
        properties.setEnabled(false);
        assertNull(service.create(5L, "alice", HASH_A));
    }

    @Test
    void validateAndTouch_validSession_touchesAndReturnsPrincipal() {
        LoginSessionService.IssuedSession issued = service.create(5L, "alice", HASH_A);
        String json = createAndCaptureJson(issued);
        when(valueOps.get("login:session:" + issued.getSid())).thenReturn(json);
        when(userMapper.selectById(5L)).thenReturn(user(5L, 0, HASH_A));
        when(redis.execute(any(), anyList(), any(), any(), any())).thenReturn(1L);

        LoginSessionService.SessionPrincipal principal = service.validateAndTouch(issued.getSid());

        assertNotNull(principal);
        assertEquals(Long.valueOf(5L), principal.getUserId());
        assertEquals("alice", principal.getUsername());
        assertEquals(issued.getSid(), principal.getSid());
        verify(redis).execute(any(), anyList(), any(), any(), eq("1"));
    }

    @Test
    void validateAndTouch_touchScriptRejects_returnsNull() {
        LoginSessionService.IssuedSession issued = service.create(5L, "alice", HASH_A);
        String json = createAndCaptureJson(issued);
        when(valueOps.get("login:session:" + issued.getSid())).thenReturn(json);
        when(userMapper.selectById(5L)).thenReturn(user(5L, 0, HASH_A));
        when(redis.execute(any(), anyList(), any(), any(), any())).thenReturn(0L);

        assertNull(service.validateAndTouch(issued.getSid()));
    }

    @Test
    void validateAndTouch_nullSid_returnsNull() {
        assertNull(service.validateAndTouch(null));
        assertNull(service.validateAndTouch(""));
    }

    @Test
    void validateAndTouch_staleExpiredSnapshot_doesNotDeleteByJava_luaAuthoritative() throws Exception {
        // Java 读到「已过期」旧 snapshot，但绝不自行删除；权威判定在 Redis Lua（Redis 时钟）
        LoginSessionServiceImpl.SessionRecord rec = new LoginSessionServiceImpl.SessionRecord();
        rec.setSid("sid1");
        rec.setUserId(5L);
        rec.setPwdFingerprint("stale");
        rec.setAbsoluteExpiresAt("1");
        rec.setLastValidActivity("1");
        when(valueOps.get("login:session:sid1")).thenReturn(objectMapper.writeValueAsString(rec));
        when(userMapper.selectById(5L)).thenReturn(user(5L, 0, HASH_A));
        // Lua 判定过期（-1）
        when(redis.execute(any(), anyList(), any(), any(), any())).thenReturn(-1L);

        assertNull(service.validateAndTouch("sid1"));
        // Java 不基于旧 timestamp 删除（避免误删并发另一标签页刚 touch 的会话）
        verify(redis, never()).delete("login:session:sid1");
    }

    @Test
    void validateAndTouch_idleExceeded_luaRejects_noJavaDelete() throws Exception {
        LoginSessionServiceImpl.SessionRecord rec = new LoginSessionServiceImpl.SessionRecord();
        rec.setSid("sid2");
        rec.setUserId(5L);
        rec.setPwdFingerprint("stale");
        rec.setAbsoluteExpiresAt("9999999999999");
        rec.setLastValidActivity("1");
        when(valueOps.get("login:session:sid2")).thenReturn(objectMapper.writeValueAsString(rec));
        when(userMapper.selectById(5L)).thenReturn(user(5L, 0, HASH_A));
        when(redis.execute(any(), anyList(), any(), any(), any())).thenReturn(-2L);

        assertNull(service.validateAndTouch("sid2"));
        verify(redis, never()).delete("login:session:sid2");
    }

    @Test
    void validateAndTouch_concurrentTouchByOtherTab_luaReturns1_noJavaDelete() throws Exception {
        // 另一标签页刚 touch：Java 读到旧 lastActivity，但 Lua 用当前 record + Redis 时钟判定有效 → 放行，绝不误删
        LoginSessionServiceImpl.SessionRecord rec = new LoginSessionServiceImpl.SessionRecord();
        rec.setSid("sidA");
        rec.setUserId(5L);
        rec.setPwdFingerprint("fp");
        rec.setAbsoluteExpiresAt("9999999999999");
        rec.setLastValidActivity("1");
        when(valueOps.get("login:session:sidA")).thenReturn(objectMapper.writeValueAsString(rec));
        when(userMapper.selectById(5L)).thenReturn(user(5L, 0, HASH_A));
        when(redis.execute(any(), anyList(), any(), any(), any())).thenReturn(1L);

        LoginSessionService.SessionPrincipal principal = service.validateAndTouch("sidA");
        assertNotNull(principal);
        assertEquals(Long.valueOf(5L), principal.getUserId());
        verify(redis, never()).delete("login:session:sidA");
    }

    @Test
    void validateAndTouch_disabledUser_rejectsAndDeletes() throws Exception {
        LoginSessionServiceImpl.SessionRecord rec = new LoginSessionServiceImpl.SessionRecord();
        rec.setSid("sid3");
        rec.setUserId(5L);
        rec.setPwdFingerprint("whatever");
        rec.setAbsoluteExpiresAt(String.valueOf(System.currentTimeMillis() + 3_600_000));
        rec.setLastValidActivity(String.valueOf(System.currentTimeMillis()));
        when(valueOps.get("login:session:sid3")).thenReturn(objectMapper.writeValueAsString(rec));
        when(userMapper.selectById(5L)).thenReturn(user(5L, 1, HASH_A));

        assertNull(service.validateAndTouch("sid3"));
        verify(redis).delete("login:session:sid3");
    }

    @Test
    void validateAndTouch_passwordChanged_fingerprintMismatch_rejects() {
        LoginSessionService.IssuedSession issued = service.create(5L, "alice", HASH_A);
        String json = createAndCaptureJson(issued);
        when(valueOps.get("login:session:" + issued.getSid())).thenReturn(json);
        // DB 密码已变为另一个哈希 → 指纹不匹配
        when(userMapper.selectById(5L)).thenReturn(user(5L, 0, HASH_A.replace("AAAA", "ZZZZ")));

        assertNull(service.validateAndTouch(issued.getSid()));
    }

    @Test
    void restoreByCookie_indexMissing_returnsNull() {
        when(valueOps.get(any())).thenReturn(null);
        assertNull(service.restoreByCookie("no-such-secret"));
    }

    @Test
    void restoreByCookie_valid_returnsPrincipal() {
        LoginSessionService.IssuedSession issued = service.create(5L, "alice", HASH_A);
        String json = createAndCaptureJson(issued);
        when(valueOps.get("login:session:idx:" + sha256Hex(issued.getCookieSecret()))).thenReturn(issued.getSid());
        when(valueOps.get("login:session:" + issued.getSid())).thenReturn(json);
        when(userMapper.selectById(5L)).thenReturn(user(5L, 0, HASH_A));
        when(redis.execute(any(), anyList(), any(), any(), any())).thenReturn(1L);

        LoginSessionService.SessionPrincipal principal = service.restoreByCookie(issued.getCookieSecret());
        assertNotNull(principal);
        assertEquals(Long.valueOf(5L), principal.getUserId());
        verify(redis).execute(any(), anyList(), any(), any(), eq("0"));
    }

    @Test
    void hasRevokeTarget_staleIdleSnapshot_butCurrentRedisRecordWasTouched_returnsTrueWithoutTouch() throws Exception {
        String secret = "race-cookie-secret";
        String sid = "sid-race";
        LoginSessionServiceImpl.SessionRecord stale = new LoginSessionServiceImpl.SessionRecord();
        stale.setSid(sid);
        stale.setUserId(5L);
        stale.setPwdFingerprint("old-snapshot-fingerprint");
        stale.setAbsoluteExpiresAt("9999999999999");
        stale.setLastValidActivity("1"); // 旧 snapshot 看似 idle
        when(valueOps.get("login:session:idx:" + sha256Hex(secret))).thenReturn(sid);
        when(valueOps.get("login:session:" + sid)).thenReturn(objectMapper.writeValueAsString(stale));
        when(userMapper.selectById(5L)).thenReturn(user(5L, 0, HASH_A));
        when(redis.execute(any(), anyList(), any(), any(), any())).thenReturn(1L); // 当前 Redis record 经原子判定仍 active

        assertTrue(service.hasRevokeTarget(secret));
        verify(redis).execute(any(), anyList(), any(), any(), eq("0"));
    }

    @Test
    void hasRevokeTarget_currentRedisRecordExpired_returnsFalse() throws Exception {
        String secret = "expired-cookie-secret";
        LoginSessionServiceImpl.SessionRecord record = new LoginSessionServiceImpl.SessionRecord();
        record.setSid("sid-expired");
        record.setUserId(5L);
        record.setPwdFingerprint("fp");
        record.setAbsoluteExpiresAt("9999999999999");
        record.setLastValidActivity("1");
        when(valueOps.get("login:session:idx:" + sha256Hex(secret))).thenReturn("sid-expired");
        when(valueOps.get("login:session:sid-expired")).thenReturn(objectMapper.writeValueAsString(record));
        when(userMapper.selectById(5L)).thenReturn(user(5L, 0, HASH_A));
        when(redis.execute(any(), anyList(), any(), any(), any())).thenReturn(-2L);

        assertFalse(service.hasRevokeTarget(secret));
        verify(redis).execute(any(), anyList(), any(), any(), eq("0"));
    }

    @Test
    void hasRevokeTarget_redisUnavailable_throwsControlledError() throws Exception {
        String secret = "redis-error-cookie";
        LoginSessionServiceImpl.SessionRecord record = new LoginSessionServiceImpl.SessionRecord();
        record.setSid("sid-error");
        record.setUserId(5L);
        record.setPwdFingerprint("fp");
        record.setAbsoluteExpiresAt("9999999999999");
        record.setLastValidActivity("1");
        when(valueOps.get("login:session:idx:" + sha256Hex(secret))).thenReturn("sid-error");
        when(valueOps.get("login:session:sid-error")).thenReturn(objectMapper.writeValueAsString(record));
        when(userMapper.selectById(5L)).thenReturn(user(5L, 0, HASH_A));
        when(redis.execute(any(), anyList(), any(), any(), any())).thenThrow(new RedisConnectionFailureException("unavailable"));

        ServiceException ex = assertThrows(ServiceException.class, () -> service.hasRevokeTarget(secret));
        assertEquals(ErrorCodeConstants.LOGIN_SESSION_STORE_UNAVAILABLE.getCode(), ex.getCode());
    }

    @Test
    void revokeProof_isPurposeAndOriginalCookieBound() {
        when(redis.execute(any(), anyList())).thenReturn(System.currentTimeMillis());
        LoginSessionService.IssuedSession issued = service.create(5L, "alice", HASH_A);
        String json = createAndCaptureJson(issued);
        String hash = sha256Hex(issued.getCookieSecret());
        when(valueOps.get("login:session:idx:" + hash)).thenReturn(issued.getSid());
        when(valueOps.get("login:session:" + issued.getSid())).thenReturn(json);
        String proof = service.issueRevokeProof(issued.getCookieSecret(), "lock");
        assertNotNull(proof);
        String proofPayload = new String(java.util.Base64.getUrlDecoder().decode(proof.split("\\.")[0]), StandardCharsets.UTF_8);
        assertTrue(proofPayload.endsWith(String.valueOf(issued.getExpiresAtEpochMillis())));
        assertTrue(issued.getExpiresAtEpochMillis() - System.currentTimeMillis() > 30 * 60_000L);
        service.validateRevokeProof("different-cookie", proof, "lock");
        service.revokeByProof("different-cookie", proof, "lock");
        ServiceException wrongUse = assertThrows(ServiceException.class,
                () -> service.revokeByProof(issued.getCookieSecret(), proof, "logout"));
        assertEquals(403, wrongUse.getCode());
        service.revokeByProof(issued.getCookieSecret(), proof, "lock");
        verify(redis).execute(any(), anyList(), eq(issued.getSid()));
    }

    @Test
    void revokeByProof_lateProofCannotRevokeNewTargetAfterCookieIndexRotated() {
        when(redis.execute(any(), anyList())).thenReturn(System.currentTimeMillis());
        LoginSessionService.IssuedSession issued = service.create(5L, "alice", HASH_A);
        String json = createAndCaptureJson(issued);
        String hash = sha256Hex(issued.getCookieSecret());
        when(valueOps.get("login:session:idx:" + hash)).thenReturn(issued.getSid());
        when(valueOps.get("login:session:" + issued.getSid())).thenReturn(json);
        String proof = service.issueRevokeProof(issued.getCookieSecret(), "lock");

        // 旧响应迟到时同一 Cookie 索引可能已指向轮换后的新 SID：proof 只能匹配其原 SID
        when(valueOps.get("login:session:idx:" + hash)).thenReturn("sid-new");
        service.revokeByProof(issued.getCookieSecret(), proof, "lock");
        verify(redis, org.mockito.Mockito.never()).execute(any(), anyList(), eq(issued.getSid()));
    }

    @Test
    void deviceRevokeProof_usesOpaqueVersionAndPurposeBinding() {
        String storedHash = sha256Hex("device-cookie-secret");
        String proof = service.issueDeviceRevokeProof(5L, 7L, storedHash, "logout", System.currentTimeMillis() + 3_600_000L);
        assertNotNull(proof);
        assertFalse(new String(java.util.Base64.getUrlDecoder().decode(proof.split("\\.")[0]), StandardCharsets.UTF_8)
                .contains(storedHash));
        service.verifyDeviceRevokeProof(5L, 7L, storedHash, proof, "logout");
        assertFalse(service.verifyDeviceRevokeProof(5L, 8L, storedHash, proof, "logout"));
    }

    @Test
    void deviceRevokeProofValidationDoesNotNeedCookieAndRejectsForgedExpiredOrWrongPurpose() {
        String hash = sha256Hex("device-secret");
        String valid = service.issueDeviceRevokeProof(5L, 7L, hash, "logout", System.currentTimeMillis() + 60_000L);
        service.validateDeviceRevokeProof(valid, "logout");
        assertThrows(ServiceException.class, () -> service.validateDeviceRevokeProof(valid, "lock"));
        assertThrows(ServiceException.class, () -> service.validateDeviceRevokeProof(valid + "x", "logout"));
        String expired = service.issueDeviceRevokeProof(5L, 7L, hash, "logout", System.currentTimeMillis() - 1L);
        assertThrows(ServiceException.class, () -> service.validateDeviceRevokeProof(expired, "logout"));
    }

    @Test
    void lockByCookie_atomicallyDeletesSessionAndIndex() {
        String secret = "some-secret";
        String hash = sha256Hex(secret);
        when(valueOps.get("login:session:idx:" + hash)).thenReturn("sid9");
        service.lockByCookie(secret);
        verify(redis).execute(any(), anyList(), eq("sid9"));
    }

    @Test
    void lockByCookie_null_isIdempotent() {
        service.lockByCookie(null);
        service.lockByCookie("");
        // 无异常即通过
    }

    @Test
    void validateAndTouch_redisUnavailable_throwsControlledError() {
        when(valueOps.get(any())).thenThrow(new RedisConnectionFailureException("connection refused"));
        ServiceException ex = assertThrows(ServiceException.class, () -> service.validateAndTouch("sid-x"));
        assertEquals(ErrorCodeConstants.LOGIN_SESSION_STORE_UNAVAILABLE.getCode(), ex.getCode());
    }

}
