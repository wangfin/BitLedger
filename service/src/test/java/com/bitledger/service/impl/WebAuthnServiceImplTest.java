package com.bitledger.service.impl;

import com.bitledger.config.WebAuthnProperties;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.mapper.DeviceSessionMapper;
import com.bitledger.mapper.UserMapper;
import com.bitledger.mapper.WebauthnCredentialMapper;
import com.bitledger.pojo.DeviceSession;
import com.bitledger.pojo.User;
import com.bitledger.pojo.WebauthnCredential;
import com.bitledger.pojo.vo.WebAuthnOptionsVO;
import com.bitledger.pojo.vo.WebAuthnStatusVO;
import com.bitledger.pojo.vo.WebAuthnUnlockResultVO;
import com.bitledger.service.JwtUtils;
import com.bitledger.service.LoginUserContext;
import com.bitledger.service.LoginUserContext.LoginUser;
import com.bitledger.utils.ServiceException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.upokecenter.cbor.CBORObject;
import com.yubico.webauthn.AssertionResult;
import com.yubico.webauthn.RelyingParty;
import com.yubico.webauthn.data.AuthenticatorAssertionResponse;
import com.yubico.webauthn.data.ByteArray;
import com.yubico.webauthn.data.ClientAssertionExtensionOutputs;
import com.yubico.webauthn.data.PublicKeyCredential;
import com.yubico.webauthn.data.PublicKeyCredentialCreationOptions;
import com.yubico.webauthn.exception.InvalidSignatureCountException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.interfaces.ECPublicKey;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * WebAuthn 平台认证器 + 可信设备 Service 测试
 * <p>验证：challenge 一次性/过期/操作绑定、feature flag、单凭据策略、凭据越权、session 过期/撤销、
 * secret CAS 轮换、counter 0/增长/回退撤销、logout/disable 语义，以及一条基于 Yubico 库真实校验的合法向量
 * （none attestation + 自生成 ES256 密钥对：rpIdHash/UP/UV/challenge/origin/COSE key 解析全部由库完成，测试不手写验签）。
 * <p>Mockito mock Mapper/Redis，不启动 Spring 容器、不连库。
 */
class WebAuthnServiceImplTest {

    private WebAuthnServiceImpl service;
    private WebAuthnProperties properties;
    private WebauthnCredentialMapper credentialMapper;
    private DeviceSessionMapper deviceSessionMapper;
    private UserMapper userMapper;
    private JwtUtils jwtUtils;
    private com.bitledger.service.LoginSessionService loginSessionService;
    private StringRedisTemplate redis;
    private ValueOperations<String, String> valueOps;
    private ObjectMapper objectMapper;

    private static String sha256Hex(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(digest);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @BeforeEach
    void setUp() {
        service = new WebAuthnServiceImpl();
        properties = new WebAuthnProperties();
        properties.setEnabled(true);
        properties.setRpId("localhost");
        properties.setRpName("BitLedger");
        properties.setOrigins(Collections.singletonList("http://localhost:5173"));
        properties.setChallengeTtlSeconds(120);
        properties.setTrustedDays(30);

        credentialMapper = mock(WebauthnCredentialMapper.class);
        deviceSessionMapper = mock(DeviceSessionMapper.class);
        userMapper = mock(UserMapper.class);
        jwtUtils = mock(JwtUtils.class);
        loginSessionService = mock(com.bitledger.service.LoginSessionService.class);
        redis = mock(StringRedisTemplate.class);
        valueOps = mock(ValueOperations.class);
        objectMapper = new ObjectMapper();

        inject(service, "properties", properties);
        inject(service, "credentialMapper", credentialMapper);
        inject(service, "deviceSessionMapper", deviceSessionMapper);
        inject(service, "userMapper", userMapper);
        inject(service, "jwtUtils", jwtUtils);
        inject(service, "loginSessionService", loginSessionService);
        inject(service, "stringRedisTemplate", redis);
        inject(service, "objectMapper", objectMapper);

        when(redis.opsForValue()).thenReturn(valueOps);
        service.init();
    }

    @AfterEach
    void tearDown() {
        LoginUserContext.clear();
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

    private void login(Long userId, String username) {
        LoginUserContext.set(new LoginUser(userId, username));
    }

    private static ByteArray b64dec(String v) {
        try {
            return ByteArray.fromBase64Url(v);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    // ==================== feature flag ====================

    @Test
    void disabledFlag_allOpsRejected() {
        properties.setEnabled(false);
        service.init();
        assertThrows(ServiceException.class, service::startRegister);
        assertThrows(ServiceException.class, service::startTrust);
        assertThrows(ServiceException.class, () -> service.startUnlock("secret"));
    }

    // ==================== 单凭据策略 ====================

    @Test
    void startRegister_existingCredential_rejected() {
        login(7L, "user7");
        when(credentialMapper.selectList(any())).thenReturn(List.of(credential(10L, 7L, "Y3JlZDE", 0L)));
        ServiceException ex = assertThrows(ServiceException.class, service::startRegister);
        assertEquals(ErrorCodeConstants.WEBAUTHN_CREDENTIAL_EXISTS.getCode(), ex.getCode());
    }

    @Test
    void startRegister_noExisting_returnsOptions() {
        login(7L, "user7");
        when(credentialMapper.selectList(any())).thenReturn(Collections.emptyList());
        org.mockito.Mockito.doNothing().when(valueOps).set(anyString(), anyString(), eq(120L), any(TimeUnit.class));
        WebAuthnOptionsVO vo = service.startRegister();
        assertNotNull(vo.getOptionsJson());
        assertTrue(vo.getOptionsJson().contains("\"public-key\""));
        verify(valueOps).set(contains("webauthn:challenge:"), anyString(), eq(120L), any(TimeUnit.class));
    }

    // ==================== 合法向量：注册（库真实验签 + 结构校验） ====================

    @Test
    void legitimateRegistration_noneAttestation_finishesAndCreatesSession() throws Exception {
        login(7L, "user7");
        when(credentialMapper.selectList(any())).thenReturn(Collections.emptyList());
        org.mockito.Mockito.doNothing().when(valueOps).set(anyString(), anyString(), eq(120L), any(TimeUnit.class));

        WebAuthnOptionsVO opts = service.startRegister();
        PublicKeyCredentialCreationOptions parsed = PublicKeyCredentialCreationOptions.fromJson(opts.getOptionsJson());

        // 构造合法注册向量（ES256 + none attestation），challenge 与 options 一致
        String registrationJson = buildNoneAttestationRegistration(
                properties.getRpId(), "http://localhost:5173", parsed.getChallenge());

        // GETDEL 返回注册 challenge 绑定（key 与 startRegister 保存的一致：challenge b64）
        String chB64 = parsed.getChallenge().getBase64Url();
        String binding = "{\"op\":\"register\",\"userId\":\"7\",\"deviceSessionId\":\"\","
                + "\"credentialId\":\"" + chB64 + "\",\"challenge\":\"" + chB64 + "\",\"rpId\":\"localhost\"}";
        when(valueOps.getAndDelete("webauthn:challenge:" + chB64)).thenReturn(binding);
        when(credentialMapper.insert(any(WebauthnCredential.class))).thenAnswer(inv -> {
            WebauthnCredential c = inv.getArgument(0);
            c.setId(10L);
            return 1;
        });
        when(deviceSessionMapper.insert(any(DeviceSession.class))).thenAnswer(inv -> 1);

        com.bitledger.pojo.vo.DeviceTrustResultVO result = service.finishRegister(registrationJson);

        assertNotNull(result.getCookieValue());
        assertNotNull(result.getExpiresTime());
        verify(credentialMapper).insert(any(WebauthnCredential.class));
        verify(deviceSessionMapper).insert(any(DeviceSession.class));
    }

    // ==================== challenge 一次性/绑定 ====================

    @Test
    void challengeConsumedTwice_rejected() throws Exception {
        String binding = "{\"op\":\"unlock\",\"userId\":\"7\",\"deviceSessionId\":\"9\","
                + "\"credentialId\":\"Y3JlZDE\",\"challenge\":\"ch1\",\"rpId\":\"localhost\"}";
        when(valueOps.getAndDelete("webauthn:challenge:Y3JlZDE")).thenReturn(binding).thenReturn(null);

        DeviceSession session = session(9L, 7L, "hash-old", LocalDateTime.now().plusDays(20));
        when(deviceSessionMapper.selectOne(any())).thenReturn(session);
        WebauthnCredential cred = credential(10L, 7L, "Y3JlZDE", 0L);
        when(credentialMapper.selectById(10L)).thenReturn(cred);

        RelyingParty rp = mock(RelyingParty.class);
        when(rp.finishAssertion(any())).thenThrow(new com.yubico.webauthn.exception.AssertionFailedException(new IllegalArgumentException("mock failure")));
        inject(service, "relyingParty", rp);

        assertThrows(ServiceException.class, () -> service.finishUnlock("secret-old", assertionJson("Y3JlZDE")));
        // 第二次：GETDEL 返回 null → CHALLENGE_INVALID
        ServiceException ex2 = assertThrows(ServiceException.class,
                () -> service.finishUnlock("secret-old", assertionJson("Y3JlZDE")));
        assertEquals(ErrorCodeConstants.WEBAUTHN_CHALLENGE_INVALID.getCode(), ex2.getCode());
        verify(valueOps, Mockito.times(2)).getAndDelete("webauthn:challenge:Y3JlZDE");
    }

    @Test
    void challengeWrongOperation_rejected() throws Exception {
        String binding = "{\"op\":\"trust\",\"userId\":\"7\",\"deviceSessionId\":\"\","
                + "\"credentialId\":\"Y3JlZDE\",\"challenge\":\"ch1\",\"rpId\":\"localhost\"}";
        when(valueOps.getAndDelete("webauthn:challenge:Y3JlZDE")).thenReturn(binding);

        DeviceSession session = session(9L, 7L, "hash-old", LocalDateTime.now().plusDays(20));
        when(deviceSessionMapper.selectOne(any())).thenReturn(session);
        WebauthnCredential cred = credential(10L, 7L, "Y3JlZDE", 0L);
        when(credentialMapper.selectById(10L)).thenReturn(cred);

        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.finishUnlock("secret-old", assertionJson("Y3JlZDE")));
        assertEquals(ErrorCodeConstants.WEBAUTHN_CHALLENGE_MISMATCH.getCode(), ex.getCode());
    }

    @Test
    void challengeExpired_getAndDeleteNull_rejected() throws Exception {
        when(valueOps.getAndDelete(anyString())).thenReturn(null);
        DeviceSession session = session(9L, 7L, "hash-old", LocalDateTime.now().plusDays(20));
        when(deviceSessionMapper.selectOne(any())).thenReturn(session);
        WebauthnCredential cred = credential(10L, 7L, "Y3JlZDE", 0L);
        when(credentialMapper.selectById(10L)).thenReturn(cred);

        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.finishUnlock("secret-old", assertionJson("Y3JlZDE")));
        assertEquals(ErrorCodeConstants.WEBAUTHN_CHALLENGE_INVALID.getCode(), ex.getCode());
    }

    // ==================== counter 策略 ====================

    @Test
    void counter_storedZero_newZero_noUpdate() {
        when(credentialMapper.selectOne(any())).thenReturn(credential(10L, 7L, "Y3JlZDE", 0L));
        assertTrue(invokeUpdateCounter("Y3JlZDE", 0, 7L));
        verify(credentialMapper, never()).updateSignatureCountIfGreater(any(), any(Long.class));
    }

    @Test
    void counter_storedZero_newPositive_updated() {
        when(credentialMapper.selectOne(any())).thenReturn(credential(10L, 7L, "Y3JlZDE", 0L));
        when(credentialMapper.updateSignatureCountIfGreater(10L, 5L)).thenReturn(1);
        assertTrue(invokeUpdateCounter("Y3JlZDE", 5, 7L));
        verify(credentialMapper).updateSignatureCountIfGreater(10L, 5L);
    }

    @Test
    void counter_casFails_updateReturnsFalse() {
        when(credentialMapper.selectOne(any())).thenReturn(credential(10L, 7L, "Y3JlZDE", 9L));
        when(credentialMapper.updateSignatureCountIfGreater(10L, 5L)).thenReturn(0);
        assertTrue(!invokeUpdateCounter("Y3JlZDE", 5, 7L));
    }

    @Test
    void counter_rollback_triggersSessionRevoke() throws Exception {
        DeviceSession session = session(9L, 7L, "hash-old", LocalDateTime.now().plusDays(20));
        when(deviceSessionMapper.selectOne(any())).thenReturn(session);
        WebauthnCredential cred = credential(10L, 7L, "Y3JlZDE", 10L);
        when(credentialMapper.selectById(10L)).thenReturn(cred);

        String binding = "{\"op\":\"unlock\",\"userId\":\"7\",\"deviceSessionId\":\"9\","
                + "\"credentialId\":\"Y3JlZDE\",\"challenge\":\"ch1\",\"rpId\":\"localhost\"}";
        when(valueOps.getAndDelete("webauthn:challenge:Y3JlZDE")).thenReturn(binding);

        RelyingParty rp = mock(RelyingParty.class);
        when(rp.finishAssertion(any()))
                .thenThrow(new InvalidSignatureCountException(new ByteArray("Y3JlZDE".getBytes()), 11, 5));
        inject(service, "relyingParty", rp);

        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.finishUnlock("secret-old", assertionJson("Y3JlZDE")));
        assertEquals(ErrorCodeConstants.WEBAUTHN_COUNTER_ERROR.getCode(), ex.getCode());
        verify(deviceSessionMapper).revokeIfActiveHash(9L, 7L, "hash-old");
    }

    // ==================== session 过期/撤销/越权 ====================

    @Test
    void session_expired_rejectedAndRevoked() {
        when(deviceSessionMapper.selectOne(any())).thenReturn(session(9L, 7L, "hash", LocalDateTime.now().minusDays(1)));
        ServiceException ex = assertThrows(ServiceException.class, () -> service.startUnlock("secret"));
        assertEquals(ErrorCodeConstants.DEVICE_SESSION_EXPIRED.getCode(), ex.getCode());
        verify(deviceSessionMapper).revokeIfActiveHash(9L, 7L, "hash");
    }

    @Test
    void session_missingCookie_rejected() {
        ServiceException ex = assertThrows(ServiceException.class, () -> service.startUnlock(null));
        assertEquals(ErrorCodeConstants.DEVICE_COOKIE_MISSING.getCode(), ex.getCode());
    }

    @Test
    void session_unknownSecret_rejected() {
        when(deviceSessionMapper.selectOne(any())).thenReturn(null);
        ServiceException ex = assertThrows(ServiceException.class, () -> service.startUnlock("unknown"));
        assertEquals(ErrorCodeConstants.DEVICE_SESSION_INVALID.getCode(), ex.getCode());
    }

    // ==================== status：当前设备状态语义（仅本浏览器） ====================

    @Test
    void status_missingCookie_deviceSessionInactive() {
        // 已登录 + 有凭据，但未携带 Cookie → credentialEnabled=true，deviceSessionActive=false，
        // 且不得执行会话查询（无 Cookie 不查询，避免按空值统计/泄露）
        login(7L, "user7");
        when(credentialMapper.selectCount(any())).thenReturn(1L);
        WebAuthnStatusVO vo = service.getStatus(null);
        assertEquals(true, vo.getEnabled());
        assertEquals(true, vo.getCredentialEnabled());
        assertEquals(false, vo.getDeviceSessionActive());
        verify(deviceSessionMapper, never()).selectOne(any());
    }

    @Test
    void status_emptyCookie_deviceSessionInactive() {
        login(7L, "user7");
        when(credentialMapper.selectCount(any())).thenReturn(1L);
        WebAuthnStatusVO vo = service.getStatus("");
        assertEquals(false, vo.getDeviceSessionActive());
        verify(deviceSessionMapper, never()).selectOne(any());
    }

    @Test
    void status_validCookieForCurrentUser_active() {
        // 当前用户自己的会话：未撤销 + 未过期 + 关联凭据仍启用 → true
        login(7L, "user7");
        when(credentialMapper.selectCount(any())).thenReturn(1L);
        when(deviceSessionMapper.selectOne(any()))
                .thenReturn(session(9L, 7L, "hash", LocalDateTime.now().plusDays(20)));
        WebauthnCredential cred = credential(10L, 7L, "Y3JlZDE", 1L);
        when(credentialMapper.selectById(10L)).thenReturn(cred);

        WebAuthnStatusVO vo = service.getStatus("cookie-secret");
        assertEquals(true, vo.getCredentialEnabled());
        assertEquals(true, vo.getDeviceSessionActive());
    }

    @Test
    void status_expiredCookie_inactive() {
        login(7L, "user7");
        when(credentialMapper.selectCount(any())).thenReturn(1L);
        when(deviceSessionMapper.selectOne(any()))
                .thenReturn(session(9L, 7L, "hash", LocalDateTime.now().minusDays(1)));
        WebAuthnStatusVO vo = service.getStatus("cookie-secret");
        assertEquals(false, vo.getDeviceSessionActive());
    }

    @Test
    void status_revokedSession_inactive() {
        // 会话已撤销：按未撤销过滤查不到 → selectOne 返回 null → false，不抛错
        login(7L, "user7");
        when(credentialMapper.selectCount(any())).thenReturn(1L);
        when(deviceSessionMapper.selectOne(any())).thenReturn(null);
        WebAuthnStatusVO vo = service.getStatus("cookie-secret");
        assertEquals(false, vo.getDeviceSessionActive());
    }

    @Test
    void status_otherUsersCookie_inactive() {
        // 他人会话的 Cookie：只返回 false，不得撤销他人会话、不泄露存在性
        login(7L, "user7");
        when(credentialMapper.selectCount(any())).thenReturn(1L);
        when(deviceSessionMapper.selectOne(any()))
                .thenReturn(session(8L, 8L, "hash", LocalDateTime.now().plusDays(20)));
        WebAuthnStatusVO vo = service.getStatus("other-users-cookie");
        assertEquals(false, vo.getDeviceSessionActive());
        verify(deviceSessionMapper, never()).revoke(any(), any());
    }

    @Test
    void status_credentialRevoked_inactive() {
        // 会话有效但关联凭据已关闭/撤销 → 不可信
        login(7L, "user7");
        when(credentialMapper.selectCount(any())).thenReturn(1L);
        when(deviceSessionMapper.selectOne(any()))
                .thenReturn(session(9L, 7L, "hash", LocalDateTime.now().plusDays(20)));
        WebauthnCredential cred = credential(10L, 7L, "Y3JlZDE", 1L);
        cred.setStatus(1);
        when(credentialMapper.selectById(10L)).thenReturn(cred);
        WebAuthnStatusVO vo = service.getStatus("cookie-secret");
        assertEquals(false, vo.getDeviceSessionActive());
    }

    @Test
    void status_credentialOfOtherUser_inactive() {
        // 会话属于当前用户但凭据归属他人（数据异常/越权残留）→ 不可信
        login(7L, "user7");
        when(credentialMapper.selectCount(any())).thenReturn(1L);
        when(deviceSessionMapper.selectOne(any()))
                .thenReturn(session(9L, 7L, "hash", LocalDateTime.now().plusDays(20)));
        WebauthnCredential cred = credential(10L, 8L, "Y3JlZDE", 1L);
        when(credentialMapper.selectById(10L)).thenReturn(cred);
        WebAuthnStatusVO vo = service.getStatus("cookie-secret");
        assertEquals(false, vo.getDeviceSessionActive());
    }

    @Test
    void status_notLoggedIn_credentialAndSessionInactive() {
        // 未登录（无 JWT）：不查询凭据/会话，仅返回功能开关
        LoginUserContext.clear();
        WebAuthnStatusVO vo = service.getStatus("cookie-secret");
        assertEquals(true, vo.getEnabled());
        assertEquals(false, vo.getCredentialEnabled());
        assertEquals(false, vo.getDeviceSessionActive());
        verify(credentialMapper, never()).selectCount(any());
        verify(deviceSessionMapper, never()).selectOne(any());
    }

    @Test
    void status_featureDisabled_enabledFalse() {
        properties.setEnabled(false);
        service.init();
        login(7L, "user7");
        WebAuthnStatusVO vo = service.getStatus("cookie-secret");
        assertEquals(false, vo.getEnabled());
        assertEquals(false, vo.getCredentialEnabled());
        assertEquals(false, vo.getDeviceSessionActive());
    }

    // ==================== secret CAS 轮换 ====================

    private void prepareUnlockOk(DeviceSession session, WebauthnCredential cred, String binding) throws Exception {
        when(deviceSessionMapper.selectOne(any())).thenReturn(session);
        when(credentialMapper.selectById(session.getWebauthnCredentialId())).thenReturn(cred);
        when(credentialMapper.selectOne(any())).thenReturn(cred);
        when(credentialMapper.updateSignatureCountIfGreater(any(), any(Long.class))).thenReturn(1);
        when(valueOps.getAndDelete("webauthn:challenge:" + binding)).thenReturn(bindingJson(binding));
        RelyingParty rp = mock(RelyingParty.class);
        when(rp.finishAssertion(any())).thenReturn(okAssertionResult(binding));
        inject(service, "relyingParty", rp);
    }

    @Test
    void unlock_success_rotatesSecretCasAndIssuesJwt() throws Exception {
        DeviceSession session = session(9L, 7L, "old-hash", LocalDateTime.now().plusDays(20));
        WebauthnCredential cred = credential(10L, 7L, "Y3JlZDE", 1L);
        prepareUnlockOk(session, cred, "Y3JlZDE");

        User user = new User();
        user.setId(7L);
        user.setUsername("user7");
        user.setStatus(0);
        when(userMapper.selectById(7L)).thenReturn(user);
        when(jwtUtils.createToken(7L, "user7")).thenReturn("jwt-token");
        when(deviceSessionMapper.rotateSecretIfActive(eq(9L), eq(7L), anyString(), anyString())).thenReturn(1);

        WebAuthnUnlockResultVO vo = service.finishUnlock("old-secret", assertionJson("Y3JlZDE"));

        assertEquals("jwt-token", vo.getToken());
        assertNotNull(vo.getCookieValue());
        assertTrue(vo.getCookieValue().length() >= 32);
        verify(deviceSessionMapper).rotateSecretIfActive(eq(9L), eq(7L), anyString(), anyString());
    }

    @Test
    void unlock_casRotationFails_rejected() throws Exception {
        DeviceSession session = session(9L, 7L, "old-hash", LocalDateTime.now().plusDays(20));
        WebauthnCredential cred = credential(10L, 7L, "Y3JlZDE", 1L);
        prepareUnlockOk(session, cred, "Y3JlZDE");
        when(deviceSessionMapper.rotateSecretIfActive(eq(9L), eq(7L), anyString(), anyString())).thenReturn(0);

        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.finishUnlock("old-secret", assertionJson("Y3JlZDE")));
        assertEquals(ErrorCodeConstants.DEVICE_SESSION_INVALID.getCode(), ex.getCode());
    }

    // ==================== logout / disable ====================

    @Test
    void logout_revokesSessionByCookieSecretWithoutLogin() {
        // 公开登出：不依赖 LoginUserContext，仅按高熵 cookie secret 定位并撤销
        LoginUserContext.clear();
        when(deviceSessionMapper.selectOne(any())).thenReturn(session(9L, 7L, "hash", LocalDateTime.now().plusDays(20)));
        service.logout("secret");
        verify(deviceSessionMapper).revokeIfActiveHash(eq(9L), eq(7L), anyString());
    }

    @Test
    void logout_unknownSecret_idempotentNoLeak() {
        LoginUserContext.clear();
        when(deviceSessionMapper.selectOne(any())).thenReturn(null);
        // 未知 secret：幂等成功，不抛错、不泄露 session 是否存在
        service.logout("unknown-secret");
        verify(deviceSessionMapper, never()).revoke(any(), any());
    }

    @Test
    void logout_nullOrEmptyCookie_idempotent() {
        LoginUserContext.clear();
        service.logout(null);
        service.logout("");
        verify(deviceSessionMapper, never()).revoke(any(), any());
    }

    @Test
    void logout_validOldProofWithMissingRotatedCookieIsTargetedNoop() {
        when(deviceSessionMapper.selectOne(any())).thenReturn(null);
        service.logout("old-rotated-secret", "old-valid-proof");
        verify(loginSessionService).validateDeviceRevokeProof("old-valid-proof", "logout");
        verify(deviceSessionMapper, never()).revokeIfActiveHash(any(), any(), anyString());
    }

    @Test
    void logoutOldProofNeverRetargetsCurrentCookieSession() {
        String currentCookie = "current-device-cookie";
        String currentHash = sha256Hex(currentCookie);
        DeviceSession current = session(12L, 7L, currentHash, LocalDateTime.now().plusDays(2));
        when(deviceSessionMapper.selectOne(any())).thenReturn(current);
        when(loginSessionService.verifyDeviceRevokeProof(7L, 12L, currentHash, "old-proof", "logout")).thenReturn(false);
        service.logout(currentCookie, "old-proof");
        verify(deviceSessionMapper, never()).revokeIfActiveHash(any(), any(), anyString());
    }

    @Test
    void logoutRetryAfterDeviceStoreFailureUsesSameProofAndTarget() {
        String cookie = "device-cookie-for-retry";
        String hash = sha256Hex(cookie);
        DeviceSession target = session(15L, 7L, hash, LocalDateTime.now().plusDays(2));
        when(deviceSessionMapper.selectOne(any())).thenReturn(target);
        when(loginSessionService.verifyDeviceRevokeProof(7L, 15L, hash, "same-proof", "logout")).thenReturn(true);
        when(deviceSessionMapper.revokeIfActiveHash(15L, 7L, hash))
                .thenThrow(new org.springframework.dao.TransientDataAccessResourceException("temporary"))
                .thenReturn(1);
        assertThrows(org.springframework.dao.TransientDataAccessResourceException.class,
                () -> service.logout(cookie, "same-proof"));
        service.logout(cookie, "same-proof");
        verify(deviceSessionMapper, org.mockito.Mockito.times(2)).revokeIfActiveHash(15L, 7L, hash);
    }

    @Test
    void disable_noCredential_rejected() throws Exception {
        login(7L, "user7");
        when(credentialMapper.selectList(any())).thenReturn(Collections.emptyList());
        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.disable(assertionJson("Y3JlZDE")));
        assertEquals(ErrorCodeConstants.WEBAUTHN_CREDENTIAL_NOT_FOUND.getCode(), ex.getCode());
    }

    @Test
    void disable_assertionFailed_rejected() throws Exception {
        login(7L, "user7");
        when(credentialMapper.selectList(any())).thenReturn(List.of(credential(10L, 7L, "Y3JlZDE", 1L)));
        String binding = "{\"op\":\"disable\",\"userId\":\"7\",\"deviceSessionId\":\"\","
                + "\"credentialId\":\"Y3JlZDE\",\"challenge\":\"ch1\",\"rpId\":\"localhost\"}";
        when(valueOps.getAndDelete("webauthn:challenge:Y3JlZDE")).thenReturn(binding);
        RelyingParty rp = mock(RelyingParty.class);
        when(rp.finishAssertion(any())).thenThrow(new com.yubico.webauthn.exception.AssertionFailedException(new IllegalArgumentException("mock failure")));
        inject(service, "relyingParty", rp);

        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.disable(assertionJson("Y3JlZDE")));
        assertEquals(ErrorCodeConstants.WEBAUTHN_ASSERTION_INVALID.getCode(), ex.getCode());
        verify(credentialMapper, never()).revoke(any());
    }

    @Test
    void disable_wrongCredentialId_rejected() throws Exception {
        login(7L, "user7");
        when(credentialMapper.selectList(any())).thenReturn(List.of(credential(10L, 7L, "Y3JlZDE", 1L)));
        String binding = "{\"op\":\"disable\",\"userId\":\"7\",\"deviceSessionId\":\"\","
                + "\"credentialId\":\"Y3JlZDE\",\"challenge\":\"ch1\",\"rpId\":\"localhost\"}";
        when(valueOps.getAndDelete("webauthn:challenge:Y3JlZDE")).thenReturn(binding);

        // 客户端 credentialId 与期望凭据不一致 → 在 consumeChallenge 前即被拒
        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.disable(assertionJson("T3RoZXJJZA")));
        assertEquals(ErrorCodeConstants.WEBAUTHN_CREDENTIAL_REVOKED.getCode(), ex.getCode());
        verify(credentialMapper, never()).revoke(any());
    }

    @Test
    void startDisable_savesOpDisableBindingForCurrentCredential() {
        login(7L, "user7");
        when(credentialMapper.selectList(any())).thenReturn(List.of(credential(10L, 7L, "Y3JlZDE", 1L)));
        org.mockito.Mockito.doNothing().when(valueOps).set(anyString(), anyString(), eq(120L), any(TimeUnit.class));

        WebAuthnOptionsVO vo = service.startDisable();
        assertNotNull(vo.getOptionsJson());
        // 绑定必须为 OP_DISABLE（不能错用 trust）
        org.mockito.ArgumentCaptor<String> keyCaptor = org.mockito.ArgumentCaptor.forClass(String.class);
        org.mockito.ArgumentCaptor<String> valCaptor = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(valueOps).set(keyCaptor.capture(), valCaptor.capture(), eq(120L), any(TimeUnit.class));
        assertTrue(keyCaptor.getValue().contains("webauthn:challenge:Y3JlZDE"), "challenge key 应为 credentialId");
        assertTrue(valCaptor.getValue().contains("\"op\":\"disable\""), "disable options 必须绑定 OP_DISABLE");
        assertTrue(valCaptor.getValue().contains("\"userId\":\"7\""), "必须绑定当前用户");
    }

    // ==================== 真实 ES256 assertion（不 mock RelyingParty，完整走 Yubico finishAssertion） ====================

    /**
     * 真实正向测试：注册同一 key/userHandle 后，用真实 authenticatorData（clientData hash 签名）+ UV/UP +
     * exact origin/rp/challenge 完成 unlock，走真实 RelyingParty.finishAssertion，验证签发 token + CAS 轮换。
     */
    @Test
    void realAssertion_es256_unlockIssuesTokenAndRotatesSecret() throws Exception {
        login(7L, "user7");
        // 1) 构造真实 ES256 keypair + COSE 公钥 + 固定 credentialId
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
        kpg.initialize(256);
        KeyPair kp = kpg.generateKeyPair();
        ECPublicKey pub = (ECPublicKey) kp.getPublic();
        byte[] coseKey = toCoseEcPublicKey(pub);
        byte[] credIdBytes = new byte[16];
        new SecureRandom().nextBytes(credIdBytes);
        ByteArray credId = new ByteArray(credIdBytes);
        byte[] userHandle = deriveUserHandle(7L);

        // 2) 服务端凭据（DB 侧）：真实 COSE 公钥 + 稳定 userHandle + stored counter=0
        WebauthnCredential credential = new WebauthnCredential();
        credential.setId(10L);
        credential.setUserId(7L);
        credential.setCredentialId(credIdBytes);
        credential.setUserHandle(userHandle);
        credential.setPublicKey(coseKey);
        credential.setSignatureCount(0L);
        credential.setStatus(0);
        when(credentialMapper.selectById(10L)).thenReturn(credential);
        when(credentialMapper.selectOne(any())).thenReturn(credential);
        when(credentialMapper.updateSignatureCountIfGreater(10L, 1L)).thenReturn(1);

        // 3) 会话 + Cookie + 用户（库通过 userHandle 反查 username）
        DeviceSession session = session(9L, 7L, "old-hash", LocalDateTime.now().plusDays(20));
        when(deviceSessionMapper.selectOne(any())).thenReturn(session);
        when(deviceSessionMapper.rotateSecretIfActive(eq(9L), eq(7L), anyString(), anyString())).thenReturn(1);
        when(userMapper.selectOne(any())).thenReturn(user());

        // 4) unlock options（真实 startUnlock 生成 challenge 并保存绑定）
        org.mockito.Mockito.doNothing().when(valueOps).set(anyString(), anyString(), eq(120L), any(TimeUnit.class));
        WebAuthnOptionsVO opts = service.startUnlock("old-secret");
        String challengeB64 = objectMapper.readTree(opts.getOptionsJson()).path("publicKey").get("challenge").asText();
        assertNotNull(challengeB64);

        // 5) 客户端 assertion：真实 authenticatorData（rpIdHash + UP|UV + signCount=1）+
        //    clientData(challenge/origin/type 与请求一致) + ES256 签名（authenticatorData || sha256(clientData)）
        String clientDataJson = "{\"type\":\"webauthn.get\",\"challenge\":\"" + challengeB64
                + "\",\"origin\":\"http://localhost:5173\"}";
        byte[] rpIdHash = MessageDigest.getInstance("SHA-256").digest("localhost".getBytes(StandardCharsets.UTF_8));
        ByteArray authData = new ByteArray(rpIdHash)
                .concat(new ByteArray(new byte[]{0x05})) // UP(0x01) | UV(0x04)
                .concat(new ByteArray(new byte[]{0, 0, 0, 1})); // signCount=1
        byte[] clientDataHash = MessageDigest.getInstance("SHA-256")
                .digest(clientDataJson.getBytes(StandardCharsets.UTF_8));
        byte[] signedBytes = authData.concat(new ByteArray(clientDataHash)).getBytes();
        byte[] signature = signDerEs256(signedBytes, kp.getPrivate());
        // 自检：本地 JCA 必须能验证该 DER 签名（与库同一验签通路；W3C L2 §6.5.5 要求 ES256 assertion 为 ASN.1 DER Ecdsa-Sig-Value）
        assertTrue(verifyDerEs256(signedBytes, signature, pub), "本地 JCA 应能验证 DER ES256 签名");
        // 格式检查：Ecdsa-Sig-Value 是 ASN.1 SEQUENCE，DER 编码首字节必为 0x30（不假设固定 70 字节长度）
        assertTrue(signature.length > 0 && (signature[0] & 0xFF) == 0x30,
                "ES256 assertion 签名必须是 ASN.1 DER Ecdsa-Sig-Value（SEQUENCE 首字节 0x30）");

        String assertionJson = buildAssertionJson(credId, authData, clientDataJson, signature);

        // 6) verify：GETDEL 返回 challenge 绑定（op=unlock + 用户/会话/凭据绑定）
        String binding = "{\"op\":\"unlock\",\"userId\":\"7\",\"deviceSessionId\":\"9\","
                + "\"credentialId\":\"" + credId.getBase64Url() + "\",\"challenge\":\"" + challengeB64
                + "\",\"rpId\":\"localhost\"}";
        when(valueOps.getAndDelete("webauthn:challenge:" + credId.getBase64Url())).thenReturn(binding);

        User user = new User();
        user.setId(7L);
        user.setUsername("user7");
        user.setStatus(0);
        when(userMapper.selectById(7L)).thenReturn(user);
        when(jwtUtils.createToken(7L, "user7")).thenReturn("jwt-token");

        WebAuthnUnlockResultVO vo = service.finishUnlock("old-secret", assertionJson);

        assertEquals("jwt-token", vo.getToken());
        assertNotNull(vo.getCookieValue());
        assertTrue(vo.getCookieValue().length() >= 32);
        verify(deviceSessionMapper).rotateSecretIfActive(eq(9L), eq(7L), anyString(), anyString());
        verify(credentialMapper).updateSignatureCountIfGreater(10L, 1L);
    }

    /**
     * 真实断言：客户端 credentialId 与会话绑定凭据不一致 → 拒绝（credential 绑定校验）
     */
    @Test
    void realAssertion_wrongCredentialId_rejected() throws Exception {
        login(7L, "user7");
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
        kpg.initialize(256);
        KeyPair kp = kpg.generateKeyPair();
        byte[] coseKey = toCoseEcPublicKey((ECPublicKey) kp.getPublic());
        byte[] credIdBytes = new byte[16];
        new SecureRandom().nextBytes(credIdBytes);
        ByteArray expectedCredId = new ByteArray(credIdBytes);

        WebauthnCredential credential = new WebauthnCredential();
        credential.setId(10L);
        credential.setUserId(7L);
        credential.setCredentialId(credIdBytes);
        credential.setUserHandle(deriveUserHandle(7L));
        credential.setPublicKey(coseKey);
        credential.setSignatureCount(0L);
        credential.setStatus(0);
        when(credentialMapper.selectById(10L)).thenReturn(credential);
        when(deviceSessionMapper.selectOne(any()))
                .thenReturn(session(9L, 7L, "hash", LocalDateTime.now().plusDays(20)));

        // 客户端回传了另一把凭据的 credentialId
        byte[] otherCredIdBytes = new byte[16];
        new SecureRandom().nextBytes(otherCredIdBytes);
        String wrongId = new ByteArray(otherCredIdBytes).getBase64Url();
        String clientDataJson = "{\"type\":\"webauthn.get\",\"challenge\":\"chX\",\"origin\":\"http://localhost:5173\"}";
        ByteArray authData = new ByteArray(new byte[37]);
        String assertionJson = buildAssertionJson(b64dec(wrongId), authData, clientDataJson, new byte[64]);

        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.finishUnlock("old-secret", assertionJson));
        assertEquals(ErrorCodeConstants.WEBAUTHN_CREDENTIAL_REVOKED.getCode(), ex.getCode());
        verify(credentialMapper, never()).updateSignatureCountIfGreater(any(), any(Long.class));
    }

    /**
     * 真实断言：客户端 assertion 响应携带与请求不一致的 userHandle → 库拒绝（userHandle 绑定校验）
     */
    @Test
    void realAssertion_wrongUserHandleInResponse_rejected() throws Exception {
        login(7L, "user7");
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
        kpg.initialize(256);
        KeyPair kp = kpg.generateKeyPair();
        byte[] coseKey = toCoseEcPublicKey((ECPublicKey) kp.getPublic());
        byte[] credIdBytes = new byte[16];
        new SecureRandom().nextBytes(credIdBytes);
        ByteArray credId = new ByteArray(credIdBytes);

        WebauthnCredential credential = new WebauthnCredential();
        credential.setId(10L);
        credential.setUserId(7L);
        credential.setCredentialId(credIdBytes);
        credential.setUserHandle(deriveUserHandle(7L));
        credential.setPublicKey(coseKey);
        credential.setSignatureCount(0L);
        credential.setStatus(0);
        when(credentialMapper.selectById(10L)).thenReturn(credential);
        when(credentialMapper.selectOne(any())).thenReturn(credential);
        when(deviceSessionMapper.selectOne(any()))
                .thenReturn(session(9L, 7L, "hash", LocalDateTime.now().plusDays(20)));
        User user = new User();
        user.setId(7L);
        user.setUsername("user7");
        user.setStatus(0);
        when(userMapper.selectById(7L)).thenReturn(user);
        when(userMapper.selectOne(any())).thenReturn(user);

        // 生成与请求一致的 challenge 与合法签名，但响应 userHandle 错误（攻击者伪造句柄）
        org.mockito.Mockito.doNothing().when(valueOps).set(anyString(), anyString(), eq(120L), any(TimeUnit.class));
        WebAuthnOptionsVO opts = service.startUnlock("old-secret");
        String challengeB64 = objectMapper.readTree(opts.getOptionsJson()).path("publicKey").get("challenge").asText();
        String clientDataJson = "{\"type\":\"webauthn.get\",\"challenge\":\"" + challengeB64
                + "\",\"origin\":\"http://localhost:5173\"}";
        byte[] rpIdHash = MessageDigest.getInstance("SHA-256").digest("localhost".getBytes(StandardCharsets.UTF_8));
        ByteArray authData = new ByteArray(rpIdHash)
                .concat(new ByteArray(new byte[]{0x05}))
                .concat(new ByteArray(new byte[]{0, 0, 0, 1}));
        byte[] clientDataHash = MessageDigest.getInstance("SHA-256")
                .digest(clientDataJson.getBytes(StandardCharsets.UTF_8));
        byte[] signedBytes = authData.concat(new ByteArray(clientDataHash)).getBytes();
        byte[] signature = signDerEs256(signedBytes, kp.getPrivate());
        // 响应 userHandle = 他人句柄（不等于请求句柄）
        byte[] wrongHandle = MessageDigest.getInstance("SHA-256")
                .digest("other-user".getBytes(StandardCharsets.UTF_8));
        String assertionJson = buildAssertionJsonWithUserHandle(
                credId, authData, clientDataJson, signature, new ByteArray(wrongHandle));

        String binding = "{\"op\":\"unlock\",\"userId\":\"7\",\"deviceSessionId\":\"9\","
                + "\"credentialId\":\"" + credId.getBase64Url() + "\",\"challenge\":\"" + challengeB64
                + "\",\"rpId\":\"localhost\"}";
        when(valueOps.getAndDelete("webauthn:challenge:" + credId.getBase64Url())).thenReturn(binding);

        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.finishUnlock("old-secret", assertionJson));
        assertEquals(ErrorCodeConstants.WEBAUTHN_ASSERTION_INVALID.getCode(), ex.getCode());
        verify(credentialMapper, never()).updateSignatureCountIfGreater(any(), any(Long.class));
    }

    private static byte[] toCoseEcPublicKey(ECPublicKey pub) {
        CBORObject cose = CBORObject.NewMap();
        cose.set(CBORObject.FromObject(1), CBORObject.FromObject(2));   // kty EC2
        cose.set(CBORObject.FromObject(3), CBORObject.FromObject(-7));  // alg ES256
        cose.set(CBORObject.FromObject(-1), CBORObject.FromObject(1));  // crv P-256
        cose.set(CBORObject.FromObject(-2), CBORObject.FromObject(trimLeadingZeroes(pub.getW().getAffineX().toByteArray())));
        cose.set(CBORObject.FromObject(-3), CBORObject.FromObject(trimLeadingZeroes(pub.getW().getAffineY().toByteArray())));
        return cose.EncodeToBytes();
    }

    /**
     * 生成 ES256 断言签名（W3C WebAuthn L2 §6.5.5：ES256/ECDSA assertion 的签名值 MUST 是
     * ASN.1 DER 编码的 Ecdsa-Sig-Value；JDK 的 SHA256withECDSA 输出正是 DER 编码，
     * 与 Yubico 库（走同一 JCA SHA256withECDSA 验签通路）完全一致。禁止添加任何 P1363 转换）。
     * <p>解析/格式检查仅用于测试自检，不在此实现任何验签逻辑（真实验签由库完成）。
     */
    private static byte[] signDerEs256(byte[] data, java.security.PrivateKey priv) throws Exception {
        java.security.Signature sig = java.security.Signature.getInstance("SHA256withECDSA");
        sig.initSign(priv);
        sig.update(data);
        return sig.sign();
    }

    /**
     * 本地自检验签 DER ES256 签名（仅测试内部断言；真实验签由 Yubico 库完成）。
     */
    private static boolean verifyDerEs256(byte[] data, byte[] sigBytes, ECPublicKey pub) throws Exception {
        java.security.Signature sig = java.security.Signature.getInstance("SHA256withECDSA");
        sig.initVerify(pub);
        sig.update(data);
        return sig.verify(sigBytes);
    }

    private static String buildAssertionJson(ByteArray credId, ByteArray authData, String clientDataJson, byte[] signature) {
        return buildAssertionJsonWithUserHandle(credId, authData, clientDataJson, signature, null);
    }

    private static String buildAssertionJsonWithUserHandle(ByteArray credId, ByteArray authData,
                                                           String clientDataJson, byte[] signature,
                                                           ByteArray userHandle) {
        StringBuilder sb = new StringBuilder();
        sb.append("{\"id\":\"").append(credId.getBase64Url()).append("\",")
                .append("\"rawId\":\"").append(credId.getBase64Url()).append("\",")
                .append("\"type\":\"public-key\",")
                .append("\"response\":{")
                .append("\"authenticatorData\":\"").append(authData.getBase64Url()).append("\",")
                .append("\"signature\":\"").append(new ByteArray(signature).getBase64Url()).append("\",")
                .append("\"clientDataJSON\":\"")
                .append(new ByteArray(clientDataJson.getBytes(StandardCharsets.UTF_8)).getBase64Url()).append("\"");
        if (userHandle != null) {
            sb.append(",\"userHandle\":\"").append(userHandle.getBase64Url()).append("\"");
        }
        sb.append("},\"clientExtensionResults\":{}}");
        return sb.toString();
    }

    // ==================== 辅助方法 ====================

    private boolean invokeUpdateCounter(String credIdB64, long newCount, Long userId) {
        try {
            java.lang.reflect.Method m = WebAuthnServiceImpl.class.getDeclaredMethod("updateCredentialCounter",
                    ByteArray.class, long.class, Long.class);
            m.setAccessible(true);
            return (boolean) m.invoke(service, b64dec(credIdB64), newCount, userId);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private DeviceSession session(Long id, Long userId, String secretHash, LocalDateTime expires) {
        DeviceSession s = new DeviceSession();
        s.setId(id);
        s.setUserId(userId);
        s.setWebauthnCredentialId(10L);
        s.setSecretHash(secretHash);
        s.setExpiresTime(expires);
        s.setLastUsedTime(LocalDateTime.now());
        return s;
    }

    private static User user() {
        User u = new User();
        u.setId(7L);
        u.setUsername("user7");
        u.setStatus(0);
        return u;
    }

    private WebauthnCredential credential(Long id, Long userId, String credIdB64, long counter) {
        WebauthnCredential c = new WebauthnCredential();
        c.setId(id);
        c.setUserId(userId);
        c.setCredentialId(b64dec(credIdB64).getBytes());
        c.setUserHandle(deriveUserHandle(userId));
        c.setPublicKey("pk".getBytes(StandardCharsets.UTF_8));
        c.setSignatureCount(counter);
        c.setStatus(0);
        return c;
    }

    /**
     * 与生产实现一致的稳定 userHandle 派生（SHA-256("bitledger-webauthn-user:" + userId)）
     */
    private static byte[] deriveUserHandle(Long userId) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return digest.digest(("bitledger-webauthn-user:" + userId).getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private String bindingJson(String credIdB64) {
        return "{\"op\":\"unlock\",\"userId\":\"7\",\"deviceSessionId\":\"9\","
                + "\"credentialId\":\"" + credIdB64 + "\",\"challenge\":\"ch1\",\"rpId\":\"localhost\"}";
    }

    /**
     * 构造一个可被库解析的 assertion JSON（credentialId 必须是合法 base64url；
     * authenticatorData 为 37 字节合法结构（rpIdHash32+flags1+signCount4），库边界用例由 mock RelyingParty 控制校验结果）
     */
    private String assertionJson(String credIdB64) {
        // 37 字节 0 的 base64url（50 字符）
        String authData = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA";
        String clientDataJson = "{\"type\":\"webauthn.get\",\"challenge\":\"ch1\",\"origin\":\"http://localhost:5173\"}";
        String clientDataB64 = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(clientDataJson.getBytes(StandardCharsets.UTF_8));
        return "{\"id\":\"" + credIdB64 + "\",\"rawId\":\"" + credIdB64 + "\","
                + "\"type\":\"public-key\","
                + "\"response\":{\"authenticatorData\":\"" + authData + "\",\"signature\":\"" + authData + "\","
                + "\"clientDataJSON\":\"" + clientDataB64 + "\"},"
                + "\"clientExtensionResults\":{}}";
    }

    private AssertionResult okAssertionResult(String credIdB64) throws Exception {
        // 直接用库 Builder 构造 credentialResponse 对象再 JSON 反序列化，保证结构合法
        ByteArray credId = b64dec(credIdB64);
        String clientDataJson = "{\"type\":\"webauthn.get\",\"challenge\":\"ch1\",\"origin\":\"http://localhost:5173\"}";
        com.yubico.webauthn.data.AuthenticatorAssertionResponse response =
                com.yubico.webauthn.data.AuthenticatorAssertionResponse.builder()
                        .authenticatorData(b64dec("AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"))
                        .clientDataJSON(new ByteArray(clientDataJson.getBytes(StandardCharsets.UTF_8)))
                        .signature(b64dec("AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"))
                        .build();
        PublicKeyCredential<AuthenticatorAssertionResponse, ClientAssertionExtensionOutputs> credential =
                PublicKeyCredential.<AuthenticatorAssertionResponse, ClientAssertionExtensionOutputs>builder()
                        .id(credId)
                        .response(response)
                        .clientExtensionResults(ClientAssertionExtensionOutputs.builder().build())
                        .build();
        // 用 Yubico 库自身 codec 序列化（构造 assertion 字符串），避免项目 ObjectMapper 缺 Yubico 模块
        String credentialJson = com.yubico.internal.util.JacksonCodecs.json().writeValueAsString(credential);
        String json = "{\"success\":true,"
                + "\"credentialResponse\":" + credentialJson + ","
                + "\"credential\":{\"credentialId\":\"" + credIdB64 + "\","
                + "\"userHandle\":\"aGFuZGxl\",\"publicKeyCose\":\"cGs\",\"signatureCount\":2},"
                + "\"username\":\"user7\",\"signatureCounterValid\":true}";
        return objectMapper.readValue(json, AssertionResult.class);
    }

    /**
     * 构造 ES256 + none attestation 的合法注册响应 JSON（完整走 Yubico 库真实验证链路）
     */
    private String buildNoneAttestationRegistration(String rpId, String origin, ByteArray challenge) throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
        kpg.initialize(256);
        KeyPair kp = kpg.generateKeyPair();
        ECPublicKey pub = (ECPublicKey) kp.getPublic();

        CBORObject cose = CBORObject.NewMap();
        cose.set(CBORObject.FromObject(1), CBORObject.FromObject(2));   // kty EC2
        cose.set(CBORObject.FromObject(3), CBORObject.FromObject(-7));  // alg ES256
        cose.set(CBORObject.FromObject(-1), CBORObject.FromObject(1));  // crv P-256
        cose.set(CBORObject.FromObject(-2), CBORObject.FromObject(trimLeadingZeroes(pub.getW().getAffineX().toByteArray())));
        cose.set(CBORObject.FromObject(-3), CBORObject.FromObject(trimLeadingZeroes(pub.getW().getAffineY().toByteArray())));
        byte[] coseKey = cose.EncodeToBytes();

        byte[] rpIdHash = MessageDigest.getInstance("SHA-256").digest(rpId.getBytes(StandardCharsets.UTF_8));
        byte[] credId = new byte[16];
        new SecureRandom().nextBytes(credId);
        byte[] aaguid = new byte[16];

        ByteArray authData = new ByteArray(rpIdHash)
                .concat(new ByteArray(new byte[]{0x45})) // UP(0x01) | UV(0x04) | AT(0x40) = 0x45，含 attestedCredentialData
                .concat(new ByteArray(new byte[]{0, 0, 0, 0})) // signCount=0
                .concat(new ByteArray(aaguid))
                .concat(new ByteArray(new byte[]{(byte) (credId.length >> 8), (byte) credId.length}))
                .concat(new ByteArray(credId))
                .concat(new ByteArray(coseKey));

        CBORObject attObj = CBORObject.NewMap();
        attObj.set("fmt", CBORObject.FromObject("none"));
        attObj.set("attStmt", CBORObject.NewMap());
        attObj.set("authData", CBORObject.FromObject(authData.getBytes()));
        byte[] attestationObject = attObj.EncodeToBytes();

        String cdJson = "{\"type\":\"webauthn.create\",\"challenge\":\"" + challenge.getBase64Url()
                + "\",\"origin\":\"" + origin + "\"}";

        return "{\"id\":\"" + new ByteArray(credId).getBase64Url() + "\","
                + "\"rawId\":\"" + new ByteArray(credId).getBase64Url() + "\","
                + "\"type\":\"public-key\","
                + "\"response\":{\"attestationObject\":\"" + new ByteArray(attestationObject).getBase64Url() + "\","
                + "\"clientDataJSON\":\"" + new ByteArray(cdJson.getBytes(StandardCharsets.UTF_8)).getBase64Url() + "\","
                + "\"transports\":[]},"
                + "\"clientExtensionResults\":{}}";
    }

    private static byte[] trimLeadingZeroes(byte[] in) {
        int i = 0;
        while (i < in.length - 1 && in[i] == 0) {
            i++;
        }
        byte[] out = new byte[in.length - i];
        System.arraycopy(in, i, out, 0, out.length);
        return out;
    }

}

