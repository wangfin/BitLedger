package com.bitledger.service.impl;

import cn.hutool.json.JSONUtil;
import com.bitledger.config.WebAuthnProperties;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.mapper.DeviceSessionMapper;
import com.bitledger.mapper.LambdaQueryWrapperX;
import com.bitledger.mapper.UserMapper;
import com.bitledger.mapper.WebauthnCredentialMapper;
import com.bitledger.pojo.DeviceSession;
import com.bitledger.pojo.User;
import com.bitledger.pojo.WebauthnCredential;
import com.bitledger.pojo.vo.DeviceTrustResultVO;
import com.bitledger.pojo.vo.WebAuthnOptionsVO;
import com.bitledger.pojo.vo.WebAuthnStatusVO;
import com.bitledger.pojo.vo.WebAuthnUnlockResultVO;
import com.bitledger.service.JwtUtils;
import com.bitledger.service.LoginSessionService;
import com.bitledger.service.LoginUserContext;
import com.bitledger.service.WebAuthnService;
import com.bitledger.utils.ServiceExceptionUtil;
import com.bitledger.utils.GlobalErrorCodeConstants;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yubico.webauthn.AssertionRequest;
import com.yubico.webauthn.AssertionResult;
import com.yubico.webauthn.FinishAssertionOptions;
import com.yubico.webauthn.FinishRegistrationOptions;
import com.yubico.webauthn.RegisteredCredential;
import com.yubico.webauthn.RegistrationResult;
import com.yubico.webauthn.RelyingParty;
import com.yubico.webauthn.StartAssertionOptions;
import com.yubico.webauthn.StartRegistrationOptions;
import com.yubico.webauthn.data.AttestationConveyancePreference;
import com.yubico.webauthn.data.AuthenticatorAssertionResponse;
import com.yubico.webauthn.data.AuthenticatorAttachment;
import com.yubico.webauthn.data.AuthenticatorAttestationResponse;
import com.yubico.webauthn.data.AuthenticatorSelectionCriteria;
import com.yubico.webauthn.data.AuthenticatorTransport;
import com.yubico.webauthn.data.ByteArray;
import com.yubico.webauthn.data.ClientAssertionExtensionOutputs;
import com.yubico.webauthn.data.ClientRegistrationExtensionOutputs;
import com.yubico.webauthn.data.PublicKeyCredential;
import com.yubico.webauthn.data.PublicKeyCredentialCreationOptions;
import com.yubico.webauthn.data.PublicKeyCredentialDescriptor;
import com.yubico.webauthn.data.PublicKeyCredentialRequestOptions;
import com.yubico.webauthn.data.RelyingPartyIdentity;
import com.yubico.webauthn.data.ResidentKeyRequirement;
import com.yubico.webauthn.data.UserIdentity;
import com.yubico.webauthn.data.UserVerificationRequirement;
import com.yubico.webauthn.exception.AssertionFailedException;
import com.yubico.webauthn.exception.InvalidSignatureCountException;
import com.yubico.webauthn.exception.RegistrationFailedException;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * WebAuthn 平台认证器 + 可信设备 Service 实现
 * <p>安全要点：
 * <ul>
 *   <li>禁用手写 WebAuthn 密码学：全部由 Yubico java-webauthn-server 严格校验 challenge/type/origin/RP ID hash/签名/UP/UV；UV 缺失拒绝。</li>
 *   <li>challenge 用 SecureRandom 生成，Redis TTL 120s，verify 开始时用 GETDEL（getAndDelete）原子取出并删除，
 *       值内绑定 operation/userId/sessionId/credentialId/rpId；重复/过期/错操作拒绝。</li>
 *   <li>私钥/生物模板不上传：服务端只存 credentialId/publicKey/userHandle/signCount/transports。</li>
 *   <li>signCount 策略由库实现（both0 接受、stored0/new>0 接受并更新、stored>0 严格增大）；异常拒绝并撤销 session。</li>
 *   <li>日志不记录 credential 正文、cookie secret、JWT、challenge、clientData、用户文本。</li>
 * </ul>
 */
@Slf4j
@Service
public class WebAuthnServiceImpl implements WebAuthnService {

    /**
     * challenge Redis key 前缀
     */
    private static final String CHALLENGE_KEY_PREFIX = "webauthn:challenge:";

    /**
     * Cookie secret 生成长度（字节，256 bit 随机）
     */
    private static final int COOKIE_SECRET_BYTES = 32;

    /**
     * 状态：启用
     */
    private static final int STATUS_ENABLE = 0;

    /**
     * 用户句柄派生前缀（稳定、不可逆，32 字节 = SHA-256("bitledger-webauthn-user:" + userId)）
     */
    private static final String USER_HANDLE_PREFIX = "bitledger-webauthn-user:";

    /**
     * 操作：注册（register）
     */
    private static final String OP_REGISTER = "register";

    /**
     * 操作：重新信任（trust）
     */
    private static final String OP_TRUST = "trust";

    /**
     * 操作：解锁（unlock）
     */
    private static final String OP_UNLOCK = "unlock";

    /**
     * 操作：关闭（disable）
     */
    private static final String OP_DISABLE = "disable";

    @Resource
    private WebAuthnProperties properties;

    @Resource
    private WebauthnCredentialMapper credentialMapper;

    @Resource
    private DeviceSessionMapper deviceSessionMapper;

    @Resource
    private UserMapper userMapper;

    @Resource
    private JwtUtils jwtUtils;

    @Resource
    private LoginSessionService loginSessionService;

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    @Resource
    private ObjectMapper objectMapper;

    private final SecureRandom secureRandom = new SecureRandom();

    /**
     * RelyingParty（延迟构建，避免配置缺失时启动失败）
     */
    private RelyingParty relyingParty;

    @PostConstruct
    public void init() {
        if (!properties.isEnabled()) {
            return;
        }
        RelyingPartyIdentity rpIdentity = RelyingPartyIdentity.builder()
                .id(properties.getRpId())
                .name(properties.getRpName())
                .build();
        Set<String> origins = new HashSet<>();
        for (String origin : properties.getOrigins()) {
            String trim = origin == null ? "" : origin.trim();
            if (!trim.isEmpty()) {
                origins.add(trim);
            }
        }
        this.relyingParty = RelyingParty.builder()
                .identity(rpIdentity)
                .credentialRepository(new CredentialRepositoryAdapter())
                .origins(origins)
                .attestationConveyancePreference(AttestationConveyancePreference.NONE)
                .allowUntrustedAttestation(true)
                .validateSignatureCounter(true)
                .build();
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public WebAuthnStatusVO getStatus(String deviceCookieValue) {
        Long userId = LoginUserContext.getUserId();
        WebAuthnStatusVO vo = new WebAuthnStatusVO();
        vo.setEnabled(properties.isEnabled());
        boolean credEnabled = false;
        boolean sessionActive = false;
        if (userId != null) {
            Long credCount = credentialMapper.selectCount(new LambdaQueryWrapperX<WebauthnCredential>()
                    .eq(WebauthnCredential::getUserId, userId)
                    .eq(WebauthnCredential::getStatus, STATUS_ENABLE));
            credEnabled = credCount != null && credCount > 0;
            // 只评估当前浏览器是否可信：按当前 Cookie 哈希定位会话，
            // 仅当该会话属于当前登录用户、未撤销、未过期且关联凭据仍启用时为 true。
            // Cookie 缺失/无效/属于其他用户时一律 false，不抛错、不泄露细节、不统计其他设备。
            sessionActive = deviceSessionActive(deviceCookieValue, userId);
        }
        vo.setCredentialEnabled(credEnabled);
        vo.setDeviceSessionActive(sessionActive);
        return vo;
    }

    /**
     * 判断当前浏览器（Cookie）是否处于可信状态。
     * <p>复用既有安全 resolve 逻辑（secretHash + 未撤销 + 未过期），并追加两道绑定：
     * 会话必须属于当前登录用户，且关联凭据必须仍启用。
     * Cookie 缺失/无效/过期/已撤销/属他人会话/凭据被关闭时一律返回 false。
     */
    private boolean deviceSessionActive(String deviceCookieValue, Long userId) {
        if (deviceCookieValue == null || deviceCookieValue.isEmpty() || userId == null) {
            return false;
        }
        String secretHash = sha256Hex(deviceCookieValue);
        if (secretHash == null) {
            return false;
        }
        DeviceSession session = deviceSessionMapper.selectOne(new LambdaQueryWrapperX<DeviceSession>()
                .eq(DeviceSession::getSecretHash, secretHash)
                .isNull(DeviceSession::getRevokedTime));
        if (session == null) {
            return false;
        }
        // 只评估当前登录用户自己的会话，不因他人/无效 Cookie 抛错或泄露
        if (!userId.equals(session.getUserId())) {
            return false;
        }
        if (session.getExpiresTime() == null || session.getExpiresTime().isBefore(LocalDateTime.now())) {
            return false;
        }
        // 关联凭据必须仍启用（关闭设备验证/凭据被撤销后会话不再可信）
        if (session.getWebauthnCredentialId() == null) {
            return false;
        }
        WebauthnCredential credential = credentialMapper.selectById(session.getWebauthnCredentialId());
        return credential != null && credential.getStatus() != null
                && credential.getStatus() == STATUS_ENABLE
                && userId.equals(credential.getUserId());
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public WebAuthnOptionsVO startRegister() {
        requireEnabled();
        Long userId = LoginUserContext.getUserId();
        String username = LoginUserContext.getUsername();

        List<WebauthnCredential> existing = credentialMapper.selectList(new LambdaQueryWrapperX<WebauthnCredential>()
                .eq(WebauthnCredential::getUserId, userId)
                .eq(WebauthnCredential::getStatus, STATUS_ENABLE));
        // 单凭据策略：已有启用凭据时不允许重复注册，改用 trust（重新信任）复用现有凭据
        if (!existing.isEmpty()) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WEBAUTHN_CREDENTIAL_EXISTS);
        }

        UserIdentity userIdentity = UserIdentity.builder()
                .name(username)
                .displayName(username)
                .id(deriveUserHandle(userId))
                .build();

        PublicKeyCredentialCreationOptions options = relyingParty.startRegistration(
                StartRegistrationOptions.builder()
                        .user(userIdentity)
                        .authenticatorSelection(AuthenticatorSelectionCriteria.builder()
                                .authenticatorAttachment(AuthenticatorAttachment.PLATFORM)
                                .residentKey(ResidentKeyRequirement.DISCOURAGED)
                                .userVerification(UserVerificationRequirement.REQUIRED)
                                .build())
                        .timeout(120000)
                        .build());

        saveChallenge(options.getChallenge(), OP_REGISTER, userId, null, null);
        return toOptionsVO(options);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public DeviceTrustResultVO finishRegister(String credentialJson) {
        requireEnabled();
        Long userId = LoginUserContext.getUserId();

        final PublicKeyCredential<AuthenticatorAttestationResponse, ClientRegistrationExtensionOutputs> credential;
        try {
            credential = PublicKeyCredential.parseRegistrationResponseJson(credentialJson);
        } catch (Exception e) {
            log.warn("[webauthn] 注册断言 JSON 解析失败");
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WEBAUTHN_ASSERTION_INVALID);
        }

        // 注册流程无既有 credentialId：challenge key 采用客户端回显的 challenge（从 clientDataJSON 提取）
        String challengeB64 = consumeChallenge(extractChallengeFromClientData(credential), OP_REGISTER, userId, null);
        PublicKeyCredentialCreationOptions request = buildRegistrationRequest(challengeB64, userId);

        try {
            RegistrationResult result = relyingParty.finishRegistration(
                    FinishRegistrationOptions.builder()
                            .request(request)
                            .response(credential)
                            .build());

            // 私钥/生物模板不上传：只存 credentialId/publicKey/userHandle/signCount/transports
            WebauthnCredential entity = new WebauthnCredential();
            entity.setUserId(userId);
            entity.setCredentialId(result.getKeyId().getId().getBytes());
            entity.setPublicKey(result.getPublicKeyCose().getBytes());
            entity.setUserHandle(request.getUser().getId().getBytes());
            entity.setSignatureCount(result.getSignatureCount());
            // transports 为 SortedSet<AuthenticatorTransport>，转字符串列表存储
            List<String> transportNames = new java.util.ArrayList<>();
            for (AuthenticatorTransport t : result.getKeyId().getTransports().orElse(java.util.Collections.emptySortedSet())) {
                transportNames.add(t.getId());
            }
            entity.setTransports(JSONUtil.toJsonStr(transportNames));
            entity.setStatus(STATUS_ENABLE);
            credentialMapper.insert(entity);
            log.info("[webauthn] 用户 {} 注册设备验证成功 credentialIdLen={}", userId,
                    result.getKeyId().getId().getBytes().length);
            // 注册成功即建立可信设备会话
            return createTrustSession(userId, entity.getId(), entity.getCredentialId());
        } catch (RegistrationFailedException e) {
            log.warn("[webauthn] 注册断言校验失败");
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WEBAUTHN_ASSERTION_INVALID);
        }
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public WebAuthnOptionsVO startTrust() {
        requireEnabled();
        Long userId = LoginUserContext.getUserId();
        WebauthnCredential credential = findActiveCredential(userId);
        if (credential == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WEBAUTHN_CREDENTIAL_NOT_FOUND);
        }
        ByteArray credentialId = new ByteArray(credential.getCredentialId());
        PublicKeyCredentialRequestOptions options = buildAssertionRequestOptions(credentialId);
        saveChallenge(options.getChallenge(), OP_TRUST, userId, null, credentialId.getBase64Url());
        return toOptionsVO(options);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public DeviceTrustResultVO finishTrust(String credentialJson) {
        requireEnabled();
        Long userId = LoginUserContext.getUserId();
        WebauthnCredential credential = findActiveCredential(userId);
        if (credential == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WEBAUTHN_CREDENTIAL_NOT_FOUND);
        }

        final PublicKeyCredential<AuthenticatorAssertionResponse, ClientAssertionExtensionOutputs> response;
        try {
            response = PublicKeyCredential.parseAssertionResponseJson(credentialJson);
        } catch (Exception e) {
            log.warn("[webauthn] 重新信任断言 JSON 解析失败");
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WEBAUTHN_ASSERTION_INVALID);
        }
        String challengeB64 = consumeChallenge(response.getId().getBase64Url(), OP_TRUST, userId, null);
        AssertionRequest request = buildAssertionRequest(challengeB64, response.getId(),
                new ByteArray(credential.getUserHandle()));

        try {
            AssertionResult result = relyingParty.finishAssertion(
                    FinishAssertionOptions.builder()
                            .request(request)
                            .response(response)
                            .build());
            if (!result.isSuccess()) {
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.WEBAUTHN_ASSERTION_INVALID);
            }
            // 校验该凭据确属当前用户（credentialId + owner 双绑定）
            if (!result.getCredential().getCredentialId().equals(new ByteArray(credential.getCredentialId()))
                    || !credential.getUserId().equals(userId)) {
                log.warn("[webauthn] 重新信任凭据不属于当前用户");
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.WEBAUTHN_CREDENTIAL_REVOKED);
            }
            // CAS 落库：回退/竞争失败按 counter 异常处理（不建立新会话）
            if (!updateCredentialCounter(response.getId(), result.getSignatureCount(), userId)) {
                log.warn("[webauthn] 重新信任凭据签名计数器 CAS 更新失败 userId={}", userId);
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.WEBAUTHN_COUNTER_ERROR);
            }
            // 用现有凭据建立新会话，不重复 create
            return createTrustSession(userId, credential.getId(), credential.getCredentialId());
        } catch (InvalidSignatureCountException e) {
            log.warn("[webauthn] 重新信任断言签名计数器异常 userId={}", userId);
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WEBAUTHN_COUNTER_ERROR);
        } catch (AssertionFailedException e) {
            log.warn("[webauthn] 重新信任断言校验失败");
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WEBAUTHN_ASSERTION_INVALID);
        }
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public WebAuthnOptionsVO startUnlock(String deviceCookieValue) {
        requireEnabled();
        // 必须先有可信设备 Cookie
        DeviceSession session = resolveSession(deviceCookieValue);
        WebauthnCredential credential = credentialMapper.selectById(session.getWebauthnCredentialId());
        if (credential == null || credential.getStatus() != STATUS_ENABLE
                || !credential.getUserId().equals(session.getUserId())) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WEBAUTHN_CREDENTIAL_REVOKED);
        }

        ByteArray credentialId = new ByteArray(credential.getCredentialId());
        PublicKeyCredentialRequestOptions options = buildAssertionRequestOptions(credentialId);
        saveChallenge(options.getChallenge(), OP_UNLOCK, session.getUserId(), session.getId(), credentialId.getBase64Url());
        // 显式校验凭据可达且归属一致（DB lookup 双绑定在 verify 由库完成，这里防御性前置校验）
        if (!credential.getUserId().equals(session.getUserId())) {
            log.warn("[webauthn] 解锁凭据不属于会话用户 sessionId={}", session.getId());
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WEBAUTHN_CREDENTIAL_REVOKED);
        }
        return toOptionsVO(options);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public WebAuthnUnlockResultVO finishUnlock(String deviceCookieValue, String credentialJson) {
        return finishUnlock(deviceCookieValue, credentialJson, false);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public WebAuthnUnlockResultVO finishUnlock(String deviceCookieValue, String credentialJson, boolean recoverySupported) {
        requireEnabled();
        // Cookie 必须有效
        DeviceSession session = resolveSession(deviceCookieValue);
        WebauthnCredential credential = credentialMapper.selectById(session.getWebauthnCredentialId());
        if (credential == null || credential.getStatus() != STATUS_ENABLE
                || !credential.getUserId().equals(session.getUserId())) {
            log.warn("[webauthn] 解锁凭据不可达/已撤销/归属不一致 sessionId={}", session.getId());
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WEBAUTHN_CREDENTIAL_REVOKED);
        }

        final PublicKeyCredential<AuthenticatorAssertionResponse, ClientAssertionExtensionOutputs> credentialResp;
        try {
            credentialResp = PublicKeyCredential.parseAssertionResponseJson(credentialJson);
        } catch (Exception e) {
            log.warn("[webauthn] 解锁断言 JSON 解析失败");
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WEBAUTHN_ASSERTION_INVALID);
        }

        // 显式校验客户端 credentialId == 期望凭据（session 绑定）
        if (!credentialResp.getId().equals(new ByteArray(credential.getCredentialId()))) {
            log.warn("[webauthn] 解锁 credentialId 与会话绑定凭据不一致 sessionId={}", session.getId());
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WEBAUTHN_CREDENTIAL_REVOKED);
        }

        String challengeB64 = consumeChallenge(credentialResp.getId().getBase64Url(), OP_UNLOCK,
                session.getUserId(), session.getId());
        AssertionRequest request = buildAssertionRequest(challengeB64, credentialResp.getId(),
                new ByteArray(credential.getUserHandle()));

        try {
            AssertionResult result = relyingParty.finishAssertion(
                    FinishAssertionOptions.builder()
                            .request(request)
                            .response(credentialResp)
                            .build());
            if (!result.isSuccess()) {
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.WEBAUTHN_ASSERTION_INVALID);
            }
            // 更新凭据签名计数器（库已校验策略，此处 CAS 落库；回退/竞争失败拒绝并撤销 session）
            if (!updateCredentialCounter(credentialResp.getId(), result.getSignatureCount(), session.getUserId())) {
                log.warn("[webauthn] 解锁凭据签名计数器 CAS 更新失败，撤销设备会话 sessionId={}", session.getId());
                deviceSessionMapper.revokeIfActiveHash(session.getId(), session.getUserId(), session.getSecretHash());
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.WEBAUTHN_COUNTER_ERROR);
            }
            // unlock 成功后原子轮换 secret（旧 secret 立即失效）
            String newSecret = rotateSecret(session, deviceCookieValue);
            // 签发 JWT 前复核用户当前仍启用（不只依赖后续拦截器）
            User user = userMapper.selectById(session.getUserId());
            if (user == null || !Integer.valueOf(STATUS_ENABLE).equals(user.getStatus())) {
                log.warn("[webauthn] 解锁用户不存在/已禁用，拒绝签发 JWT userId={}", session.getUserId());
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.USER_DISABLED);
            }
            String username = user.getUsername() == null ? "" : user.getUsername();
            // 创建普通登录会话（启用时）：与密码登录同策略，指纹绑定当前 BCrypt
            LoginSessionService.IssuedSession issued = recoverySupported
                    ? loginSessionService.create(session.getUserId(), username, user.getPassword()) : null;
            String token = issued == null
                    ? jwtUtils.createToken(session.getUserId(), username)
                    : jwtUtils.createToken(session.getUserId(), username, issued.getSid());

            WebAuthnUnlockResultVO vo = new WebAuthnUnlockResultVO();
            vo.setToken(token);
            vo.setCookieValue(newSecret);
            vo.setExpiresTime(session.getExpiresTime());
            vo.setDeviceRevokeProof(issueLogoutProof(newSecret));
            if (issued != null) {
                vo.setRecoveryEnabled(true);
                vo.setSessionCookieSecret(issued.getCookieSecret());
                vo.setSessionExpiresAtEpochMillis(issued.getExpiresAtEpochMillis());
                vo.setLockRevokeProof(loginSessionService.issueRevokeProof(issued.getCookieSecret(), "lock"));
                vo.setLogoutRevokeProof(loginSessionService.issueRevokeProof(issued.getCookieSecret(), "logout"));
            }
            return vo;
        } catch (InvalidSignatureCountException e) {
            // counter 回退：异常拒绝并撤销 session
            log.warn("[webauthn] 凭据签名计数器异常（回退），撤销设备会话 userId={}", session.getUserId());
            deviceSessionMapper.revokeIfActiveHash(session.getId(), session.getUserId(), session.getSecretHash());
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WEBAUTHN_COUNTER_ERROR);
        } catch (AssertionFailedException e) {
            // 不记录异常正文：库的 message 可能含 userHandle/credentialId，违反日志隐私口径
            log.warn("[webauthn] 解锁断言校验失败");
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WEBAUTHN_ASSERTION_INVALID);
        }
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public WebAuthnOptionsVO startDisable() {
        requireEnabled();
        Long userId = LoginUserContext.getUserId();
        WebauthnCredential credential = findActiveCredential(userId);
        if (credential == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WEBAUTHN_CREDENTIAL_NOT_FOUND);
        }
        // 关闭设备验证：绑定 OP_DISABLE + 当前用户 + 该凭据（deviceSessionId 空，按凭据定位）
        ByteArray credentialId = new ByteArray(credential.getCredentialId());
        PublicKeyCredentialRequestOptions options = buildAssertionRequestOptions(credentialId);
        saveChallenge(options.getChallenge(), OP_DISABLE, userId, null, credentialId.getBase64Url());
        return toOptionsVO(options);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public void disable(String credentialJson) {
        requireEnabled();
        Long userId = LoginUserContext.getUserId();
        List<WebauthnCredential> creds = credentialMapper.selectList(new LambdaQueryWrapperX<WebauthnCredential>()
                .eq(WebauthnCredential::getUserId, userId)
                .eq(WebauthnCredential::getStatus, STATUS_ENABLE));
        if (creds.isEmpty()) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WEBAUTHN_CREDENTIAL_NOT_FOUND);
        }
        WebauthnCredential credential = creds.get(0);

        // 关闭设备验证需要一次新 assertion（当前用户 + 该凭据）
        final PublicKeyCredential<AuthenticatorAssertionResponse, ClientAssertionExtensionOutputs> response;
        try {
            response = PublicKeyCredential.parseAssertionResponseJson(credentialJson);
        } catch (Exception e) {
            log.warn("[webauthn] 关闭断言 JSON 解析失败");
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WEBAUTHN_ASSERTION_INVALID);
        }
        // 显式校验客户端 credentialId == 期望凭据；deviceSessionId 固定为空（disable 无 deviceSession 绑定）
        if (!response.getId().equals(new ByteArray(credential.getCredentialId()))) {
            log.warn("[webauthn] 关闭凭据与期望不符 userId={}", userId);
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WEBAUTHN_CREDENTIAL_REVOKED);
        }
        String challengeB64 = consumeChallenge(response.getId().getBase64Url(), OP_DISABLE, userId, null);
        AssertionRequest request = buildAssertionRequest(challengeB64, response.getId(),
                new ByteArray(credential.getUserHandle()));

        try {
            AssertionResult result = relyingParty.finishAssertion(
                    FinishAssertionOptions.builder()
                            .request(request)
                            .response(response)
                            .build());
            if (!result.isSuccess()) {
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.WEBAUTHN_ASSERTION_INVALID);
            }
        } catch (InvalidSignatureCountException e) {
            log.warn("[webauthn] 关闭断言签名计数器异常 userId={}", userId);
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WEBAUTHN_COUNTER_ERROR);
        } catch (AssertionFailedException e) {
            log.warn("[webauthn] 关闭断言校验失败");
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WEBAUTHN_ASSERTION_INVALID);
        }

        // 撤销当前凭据及其所有会话、清 Cookie
        credentialMapper.revoke(credential.getId());
        deviceSessionMapper.revokeAllByUserId(userId);
        log.info("[webauthn] 用户 {} 关闭设备验证，已撤销凭据及全部会话", userId);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public void logout(String deviceCookieValue) {
        // 公开登出：只按高熵 cookie secret 定位 active session 并撤销该 session；
        // 不接受客户端 userId，不依赖 LoginUserContext，不可能撤销他人会话。
        // 重复登出/未知 secret/无效 cookie 一律幂等成功，不泄露 session 是否存在。
        if (deviceCookieValue == null || deviceCookieValue.isEmpty()) {
            return;
        }
        String secretHash = sha256Hex(deviceCookieValue);
        if (secretHash == null) {
            return;
        }
        DeviceSession session = findActiveSessionByHash(secretHash);
        if (session != null) {
            deviceSessionMapper.revokeIfActiveHash(session.getId(), session.getUserId(), secretHash);
        }
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public String issueLogoutProof(String deviceCookieValue) {
        if (deviceCookieValue == null || deviceCookieValue.isEmpty()) return null;
        String hash = sha256Hex(deviceCookieValue);
        DeviceSession session = hash == null ? null : deviceSessionMapper.selectOne(new LambdaQueryWrapperX<DeviceSession>()
                .eq(DeviceSession::getSecretHash, hash));
        if (session == null) return null;
        return loginSessionService.issueDeviceRevokeProof(session.getUserId(), session.getId(), hash, "logout",
                session.getExpiresTime().atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli());
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public void logout(String deviceCookieValue, String revokeProof) {
        loginSessionService.validateDeviceRevokeProof(revokeProof, "logout");
        if (deviceCookieValue == null || deviceCookieValue.isEmpty()) return;
        validateLogoutProofForCookie(deviceCookieValue, revokeProof);
        String hash = sha256Hex(deviceCookieValue);
        DeviceSession session = deviceSessionMapper.selectOne(new LambdaQueryWrapperX<DeviceSession>()
                .eq(DeviceSession::getSecretHash, hash));
        if (session != null) {
            if (loginSessionService.verifyDeviceRevokeProof(session.getUserId(), session.getId(), hash, revokeProof, "logout")) {
                deviceSessionMapper.revokeIfActiveHash(session.getId(), session.getUserId(), hash);
            }
        }
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public void validateLogoutProof(String deviceCookieValue, String revokeProof) {
        loginSessionService.validateDeviceRevokeProof(revokeProof, "logout");
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public void validateLogoutProof(String revokeProof) {
        loginSessionService.validateDeviceRevokeProof(revokeProof, "logout");
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public boolean hasLogoutTarget(String deviceCookieValue) {
        if (deviceCookieValue == null || deviceCookieValue.isBlank()) return false;
        return findActiveSessionByHash(sha256Hex(deviceCookieValue)) != null;
    }

    private void validateLogoutProofForCookie(String deviceCookieValue, String revokeProof) {
        String hash = sha256Hex(deviceCookieValue);
        DeviceSession session = hash == null ? null : deviceSessionMapper.selectOne(new LambdaQueryWrapperX<DeviceSession>()
                .eq(DeviceSession::getSecretHash, hash));
        if (session != null) loginSessionService.verifyDeviceRevokeProof(session.getUserId(), session.getId(), hash, revokeProof, "logout");
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public DeviceTrustResultVO rotateForPassword(Long userId, String deviceCookieValue) {
        if (userId == null || deviceCookieValue == null || deviceCookieValue.isEmpty()) return null;
        String hash = sha256Hex(deviceCookieValue);
        DeviceSession session = hash == null ? null : findActiveSessionByHash(hash);
        if (session == null || !userId.equals(session.getUserId()) || session.getExpiresTime() == null
                || !session.getExpiresTime().isAfter(LocalDateTime.now())) return null;
        WebauthnCredential credential = credentialMapper.selectById(session.getWebauthnCredentialId());
        if (credential == null || credential.getStatus() != STATUS_ENABLE || !userId.equals(credential.getUserId())) return null;
        String newSecret = rotateSecret(session, deviceCookieValue); // CAS conflict is a rejected authentication result
        DeviceTrustResultVO result = new DeviceTrustResultVO();
        result.setCookieValue(newSecret);
        result.setExpiresTime(session.getExpiresTime());
        result.setDeviceRevokeProof(issueLogoutProof(newSecret));
        return result;
    }

    // ==================== 私有方法 ====================

    private void requireEnabled() {
        if (!properties.isEnabled()) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WEBAUTHN_NOT_ENABLED);
        }
    }

    private byte[] randomBytes(int length) {
        byte[] bytes = new byte[length];
        secureRandom.nextBytes(bytes);
        return bytes;
    }

    /**
     * 建立可信设备会话：生成 >=256bit 随机 secret，DB 只存 SHA-256（hex 64），绝对 30 天不过期不滑动。
     *
     * @return 含明文 secret（本次响应唯一一次下发）与过期时间的 VO
     */
    private DeviceTrustResultVO createTrustSession(Long userId, Long credentialId, byte[] credentialIdBytes) {
        String secret = generateSecretHex();
        String hash = sha256Hex(secret);
        if (hash == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WEBAUTHN_CHALLENGE_INVALID);
        }
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime expires = now.plusDays(properties.getTrustedDays());
        DeviceSession session = new DeviceSession();
        session.setUserId(userId);
        session.setWebauthnCredentialId(credentialId);
        session.setSecretHash(hash);
        session.setExpiresTime(expires);
        session.setLastUsedTime(now);
        deviceSessionMapper.insert(session);

        DeviceTrustResultVO vo = new DeviceTrustResultVO();
        vo.setCookieValue(secret);
        vo.setExpiresTime(expires);
        vo.setDeviceRevokeProof(loginSessionService.issueDeviceRevokeProof(userId, session.getId(), hash, "logout",
                expires.atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()));
        return vo;
    }

    /**
     * 保存 challenge 到 Redis，值内绑定 operation/userId/deviceSessionId/credentialId/rpId。
     * <p>key 采用 credentialId（WebAuthn credentialId 唯一且稳定）；注册流程无既有凭据时改用 challenge 本身。
     * verify 时 GETDEL 取出，重建请求并让库与响应 challenge 严格比对。
     */
    private void saveChallenge(ByteArray challenge, String operation, Long userId, Long deviceSessionId, String credentialIdB64) {
        if (credentialIdB64 == null) {
            credentialIdB64 = challenge.getBase64Url();
        }
        String key = CHALLENGE_KEY_PREFIX + credentialIdB64;
        ChallengeBinding binding = new ChallengeBinding();
        binding.setOp(operation);
        binding.setUserId(userId == null ? "" : String.valueOf(userId));
        binding.setDeviceSessionId(deviceSessionId == null ? "" : String.valueOf(deviceSessionId));
        binding.setCredentialId(credentialIdB64);
        binding.setChallenge(challenge.getBase64Url());
        binding.setRpId(properties.getRpId());
        String json;
        try {
            json = objectMapper.writeValueAsString(binding);
        } catch (Exception e) {
            log.error("[webauthn] challenge 绑定序列化失败", e);
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WEBAUTHN_CHALLENGE_INVALID);
        }
        stringRedisTemplate.opsForValue().set(key, json, properties.getChallengeTtlSeconds(), TimeUnit.SECONDS);
        log.debug("[webauthn] challenge 已保存 userId={} op={} ttl={}s", userId, operation,
                properties.getChallengeTtlSeconds());
    }

    /**
     * GETDEL 原子取出并删除 challenge，校验 operation/userId/deviceSessionId 绑定；重复/过期/错操作均拒绝。
     *
     * @return challenge 的 base64url（用于重建请求，交由库与响应 challenge 严格比对）
     */
    private String consumeChallenge(String credentialIdB64, String operation, Long userId, Long deviceSessionId) {
        if (credentialIdB64 == null || credentialIdB64.isEmpty()) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WEBAUTHN_CHALLENGE_INVALID);
        }
        String key = CHALLENGE_KEY_PREFIX + credentialIdB64;
        // getAndDelete = Redis GETDEL（原子取出并删除），一次性；
        // Redis 6.0 不支持 GETDEL 时回退到原子 Lua（GET+DEL 同脚本），语义不变
        String json = consumeAndDelete(key);
        if (json == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WEBAUTHN_CHALLENGE_INVALID);
        }
        ChallengeBinding binding;
        try {
            binding = objectMapper.readValue(json, new TypeReference<ChallengeBinding>() {
            });
        } catch (Exception e) {
            log.warn("[webauthn] challenge 绑定反序列化失败");
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WEBAUTHN_CHALLENGE_MISMATCH);
        }
        if (binding == null || !operation.equals(binding.getOp())) {
            log.warn("[webauthn] challenge 操作绑定不匹配");
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WEBAUTHN_CHALLENGE_MISMATCH);
        }
        String expectUser = String.valueOf(userId == null ? "" : userId);
        String expectSession = String.valueOf(deviceSessionId == null ? "" : deviceSessionId);
        if (!expectUser.equals(binding.getUserId()) || !expectSession.equals(binding.getDeviceSessionId())) {
            log.warn("[webauthn] challenge 用户/会话绑定不匹配");
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WEBAUTHN_CHALLENGE_MISMATCH);
        }
        if (!credentialIdB64.equals(binding.getCredentialId())) {
            log.warn("[webauthn] challenge 凭据绑定不匹配");
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WEBAUTHN_CHALLENGE_MISMATCH);
        }
        if (binding.getChallenge() == null || binding.getChallenge().isEmpty()) {
            log.warn("[webauthn] challenge 值为空");
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WEBAUTHN_CHALLENGE_MISMATCH);
        }
        return binding.getChallenge();
    }

    /**
     * 原子取出并删除 Redis 字符串值（一次性消费，优先 GETDEL）。
     * <p>GETDEL 为 Redis 6.2 新增命令，生产 Redis 6.0 会返回 {@code ERR unknown command GETDEL}。
     * 仅当异常链明确为该根因时，回退到等价的原子 Lua 脚本（GET+DEL 同一脚本内执行），
     * 其余异常（断连、认证失败、超时等）一律原样抛出，不吞掉。
     * <p>与登录验证码消费共用同款兼容策略。
     *
     * @param key 要消费的 key
     * @return 原值；key 不存在返回 null
     */
    private String consumeAndDelete(String key) {
        try {
            return stringRedisTemplate.opsForValue().getAndDelete(key);
        } catch (DataAccessException ex) {
            if (!isUnknownGetDel(ex)) {
                throw ex;
            }
            RedisScript<String> lua = new DefaultRedisScript<>(GET_DELETE_LUA, String.class);
            List<String> keys = Collections.singletonList(key);
            return stringRedisTemplate.execute(lua, keys);
        }
    }

    /**
     * 判断异常链是否明确为「未知命令 GETDEL」。
     * <p>按 Redis 未知命令标准错误格式解析，兼容两种 Token 包裹风格：
     * <ul>
     *   <li>Redis 6.0.x：{@code unknown command `GETDEL`, with args beginning with: ...}（反引号，生产 6.0.20 实际格式）</li>
     *   <li>Redis 6.2+：{@code unknown command 'GETDEL', with args beginning with: ...}（单引号）</li>
     * </ul>
     * 两种风格均要求被解析出的命令 Token 恰为 GETDEL（大小写不敏感），
     * 避免把「GETDEL 之外的未知命令」「参数带 GETDEL 字样的其他错误」误判为 GETDEL 缺失；
     * 仅此根因才回退 Lua，其他异常原样抛出。
     */
    private static boolean isUnknownGetDel(Throwable ex) {
        for (Throwable t = ex; t != null; t = t.getCause()) {
            Matcher m = UNKNOWN_COMMAND_PATTERN.matcher(t.getMessage() == null ? "" : t.getMessage());
            if (m.find() && "GETDEL".equalsIgnoreCase(m.group(2))) {
                return true;
            }
        }
        return false;
    }

    /**
     * Redis 未知命令标准错误格式：{@code unknown command '<TOKEN>', with args beginning with: ...}。
     * <p>Token 由匹配的成对引号包裹（group(1)=定界符，group(2)=Token）：反引号 {@code `TOKEN`}（Redis 6.0）
     * 或单引号 {@code 'TOKEN'}（Redis 6.2+），须紧邻 {@code unknown command } 出现。
     */
    private static final Pattern UNKNOWN_COMMAND_PATTERN =
            Pattern.compile("unknown command ([`'])([^`']*)\\1,?");

    /**
     * 原子 GET+DEL 等价 Lua 脚本（Redis 6.0 兼容，GETDEL 不可用时回退；同脚本内取出并删除，保持一次性消费）
     */
    private static final String GET_DELETE_LUA = "local v = redis.call('GET', KEYS[1]); "
            + "if v then redis.call('DEL', KEYS[1]); end; return v";

    private PublicKeyCredentialCreationOptions buildRegistrationRequest(String challengeB64, Long userId) {
        UserIdentity userIdentity = UserIdentity.builder()
                .name(LoginUserContext.getUsername())
                .displayName(LoginUserContext.getUsername())
                .id(stableUserHandle(userId))
                .build();
        Set<PublicKeyCredentialDescriptor> exclude = new HashSet<>();
        List<WebauthnCredential> existing = credentialMapper.selectList(new LambdaQueryWrapperX<WebauthnCredential>()
                .eq(WebauthnCredential::getUserId, userId)
                .eq(WebauthnCredential::getStatus, STATUS_ENABLE));
        for (WebauthnCredential c : existing) {
            exclude.add(PublicKeyCredentialDescriptor.builder()
                    .id(new ByteArray(c.getCredentialId()))
                    .build());
        }
        return PublicKeyCredentialCreationOptions.builder()
                .rp(RelyingPartyIdentity.builder().id(properties.getRpId()).name(properties.getRpName()).build())
                .user(userIdentity)
                .challenge(fromBase64UrlSafe(challengeB64))
                .pubKeyCredParams(java.util.List.of(
                        com.yubico.webauthn.data.PublicKeyCredentialParameters.ES256,
                        com.yubico.webauthn.data.PublicKeyCredentialParameters.RS256))
                .excludeCredentials(exclude)
                .authenticatorSelection(AuthenticatorSelectionCriteria.builder()
                        .authenticatorAttachment(AuthenticatorAttachment.PLATFORM)
                        .residentKey(ResidentKeyRequirement.DISCOURAGED)
                        .userVerification(UserVerificationRequirement.REQUIRED)
                        .build())
                .timeout(120000)
                .build();
    }

    /**
     * 用户句柄统一策略：始终派生稳定 32 字节 SHA-256，不再两次 random。
     * <p>已有启用凭据时严格复用 DB 中的 userHandle（与注册阶段保持一致，避免用户句柄漂移）。
     */
    private ByteArray stableUserHandle(Long userId) {
        List<WebauthnCredential> existing = credentialMapper.selectList(new LambdaQueryWrapperX<WebauthnCredential>()
                .eq(WebauthnCredential::getUserId, userId)
                .eq(WebauthnCredential::getStatus, STATUS_ENABLE));
        if (!existing.isEmpty() && existing.get(0).getUserHandle() != null) {
            return new ByteArray(existing.get(0).getUserHandle());
        }
        return deriveUserHandle(userId);
    }

    /**
     * 稳定 32 字节 userHandle：SHA-256("bitledger-webauthn-user:" + userId)（UTF-8）。
     * <p>同一 userId 永远派生同一 userHandle，注册 options 与 finish 请求保持一致。
     */
    private ByteArray deriveUserHandle(Long userId) {
        String seed = USER_HANDLE_PREFIX + userId;
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return new ByteArray(digest.digest(seed.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            log.error("[webauthn] userHandle 派生失败 userId={}", userId, e);
            throw new IllegalStateException("userHandle 派生失败");
        }
    }

    /**
     * 从注册响应的 clientDataJSON 中提取 challenge（仅 JSON 字段读取，不做任何密码学操作）。
     */
    private String extractChallengeFromClientData(
            PublicKeyCredential<AuthenticatorAttestationResponse, ClientRegistrationExtensionOutputs> credential) {
        try {
            String clientDataJson = credential.getResponse().getClientDataJSON().getBase64Url();
            // clientDataJSON 是 base64url 编码的 UTF-8 JSON
            byte[] bytes = Base64.getUrlDecoder().decode(clientDataJson);
            var node = objectMapper.readTree(bytes);
            String challenge = node.path("challenge").asText(null);
            if (challenge == null || challenge.isEmpty()) {
                log.warn("[webauthn] clientData 缺少 challenge 字段");
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.WEBAUTHN_CHALLENGE_INVALID);
            }
            return challenge;
        } catch (Exception e) {
            log.warn("[webauthn] clientData challenge 提取失败");
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WEBAUTHN_CHALLENGE_INVALID);
        }
    }

    /**
     * 构建 assertion request options（指定单凭据 + UV required + 120s 超时）。
     * <p>仅用于浏览器端生成 options JSON，不参与 verify 重建请求。
     */
    private PublicKeyCredentialRequestOptions buildAssertionRequestOptions(ByteArray credentialId) {
        List<PublicKeyCredentialDescriptor> allow = java.util.Collections.singletonList(
                PublicKeyCredentialDescriptor.builder().id(credentialId).build());
        return PublicKeyCredentialRequestOptions.builder()
                .challenge(new ByteArray(randomBytes(32)))
                .rpId(properties.getRpId())
                .allowCredentials(allow)
                .userVerification(UserVerificationRequirement.REQUIRED)
                .timeout(120000)
                .build();
    }

    /**
     * 构建 verify 用的 AssertionRequest：显式绑定 DB 凭据的 userHandle 与 credentialId（Yubico 2.5.4 真实 API），
     * 库通过 credentialRepository.lookup(credentialId, userHandle) 双绑定取公钥验签，并校验响应 userHandle 一致。
     */
    private AssertionRequest buildAssertionRequest(String challengeB64, ByteArray credentialId, ByteArray userHandle) {
        if (userHandle == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WEBAUTHN_CREDENTIAL_REVOKED);
        }
        List<PublicKeyCredentialDescriptor> allow = java.util.Collections.singletonList(
                PublicKeyCredentialDescriptor.builder().id(credentialId).build());
        PublicKeyCredentialRequestOptions options = PublicKeyCredentialRequestOptions.builder()
                .challenge(fromBase64UrlSafe(challengeB64))
                .rpId(properties.getRpId())
                .allowCredentials(allow)
                .userVerification(UserVerificationRequirement.REQUIRED)
                .timeout(120000)
                .build();
        return AssertionRequest.builder()
                .publicKeyCredentialRequestOptions(options)
                .userHandle(userHandle)
                .build();
    }

    private WebauthnCredential findActiveCredential(Long userId) {
        List<WebauthnCredential> existing = credentialMapper.selectList(new LambdaQueryWrapperX<WebauthnCredential>()
                .eq(WebauthnCredential::getUserId, userId)
                .eq(WebauthnCredential::getStatus, STATUS_ENABLE));
        return existing.isEmpty() ? null : existing.get(0);
    }

    /**
     * 更新凭据签名计数器（CAS：stored/new 均 0 不更新；stored0/new&gt;0 更新；stored&gt;0 严格增长）。
     *
     * @return true 表示计数已按策略接受（无需更新或 CAS 更新成功）；false 表示 CAS 更新失败（回退/并发竞争）
     */
    private boolean updateCredentialCounter(ByteArray credentialId, long newCount, Long userId) {
        WebauthnCredential entity = credentialMapper.selectOne(new LambdaQueryWrapperX<WebauthnCredential>()
                .eq(WebauthnCredential::getUserId, userId)
                .eq(WebauthnCredential::getCredentialId, credentialId.getBytes())
                .eq(WebauthnCredential::getStatus, STATUS_ENABLE));
        if (entity == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WEBAUTHN_CREDENTIAL_REVOKED);
        }
        // both0 接受（不更新）；newCount>0 走数据库 CAS（signature_count < newCount），回退/竞争时更新 0 行
        if (newCount <= 0) {
            return true;
        }
        return credentialMapper.updateSignatureCountIfGreater(entity.getId(), newCount) == 1;
    }

    /**
     * 并发安全轮换 secret：CAS（oldHash + active + unexpired + 未撤销）。
     *
     * @return 新的明文 secret（供 Set-Cookie）
     */
    private String rotateSecret(DeviceSession session, String oldCookieValue) {
        String newSecret = generateSecretHex();
        String newHash = sha256Hex(newSecret);
        String oldHash = sha256Hex(oldCookieValue);
        if (oldHash == null || newHash == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.DEVICE_SESSION_INVALID);
        }
        int rows = deviceSessionMapper.rotateSecretIfActive(session.getId(), session.getUserId(), oldHash, newHash);
        if (rows != 1) {
            // 并发已轮换/过期/撤销：拒绝本次解锁，防重放
            log.warn("[webauthn] secret CAS 轮换失败（并发/过期/撤销）sessionId={}", session.getId());
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.DEVICE_SESSION_INVALID);
        }
        return newSecret;
    }

    /**
     * 根据 Cookie 解析有效的可信设备会话（secretHash + active + unexpired + 未撤销）。
     */
    private DeviceSession resolveSession(String deviceCookieValue) {
        if (deviceCookieValue == null || deviceCookieValue.isEmpty()) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.DEVICE_COOKIE_MISSING);
        }
        String secretHash = sha256Hex(deviceCookieValue);
        if (secretHash == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.DEVICE_COOKIE_MISSING);
        }
        DeviceSession session = deviceSessionMapper.selectOne(new LambdaQueryWrapperX<DeviceSession>()
                .eq(DeviceSession::getSecretHash, secretHash)
                .isNull(DeviceSession::getRevokedTime));
        if (session == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.DEVICE_SESSION_INVALID);
        }
        if (session.getExpiresTime() == null || session.getExpiresTime().isBefore(LocalDateTime.now())) {
            // 已过期：撤销该会话
            deviceSessionMapper.revokeIfActiveHash(session.getId(), session.getUserId(), session.getSecretHash());
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.DEVICE_SESSION_EXPIRED);
        }
        return session;
    }

    private DeviceSession findActiveSessionByHash(String secretHash) {
        return deviceSessionMapper.selectOne(new LambdaQueryWrapperX<DeviceSession>()
                .eq(DeviceSession::getSecretHash, secretHash)
                .isNull(DeviceSession::getRevokedTime));
    }

    private String generateSecretHex() {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes(COOKIE_SECRET_BYTES));
    }

    /**
     * SHA-256 十六进制（64 字符），与表 secret_hash CHAR(64) 对齐。
     */
    private String sha256Hex(String value) {
        if (value == null) {
            return null;
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            log.error("[webauthn] SHA-256 计算失败", e);
            return null;
        }
    }

    private WebAuthnOptionsVO toOptionsVO(String optionsJson) {
        WebAuthnOptionsVO vo = new WebAuthnOptionsVO();
        vo.setOptionsJson(optionsJson);
        return vo;
    }

    /**
     * 序列化 WebAuthn options 为 JSON 并包装出参（序列化失败属内部异常，不记录 options 正文）
     */
    private WebAuthnOptionsVO toOptionsVO(com.yubico.webauthn.data.PublicKeyCredentialCreationOptions options) {
        try {
            return toOptionsVO(options.toJson());
        } catch (Exception e) {
            throw new IllegalStateException("WebAuthn options 序列化失败");
        }
    }

    private WebAuthnOptionsVO toOptionsVO(com.yubico.webauthn.data.PublicKeyCredentialRequestOptions options) {
        try {
            return toOptionsVO(options.toCredentialsGetJson());
        } catch (Exception e) {
            throw new IllegalStateException("WebAuthn options 序列化失败");
        }
    }

    /**
     * base64url 安全解析（值源自 Redis 绑定中我们自产的 challenge，恒合法；解析失败属内部异常，不记录原值）
     */
    private ByteArray fromBase64UrlSafe(String b64) {
        try {
            return ByteArray.fromBase64Url(b64);
        } catch (Exception e) {
            throw new IllegalStateException("challenge 解析失败");
        }
    }

    /**
     * CredentialRepository 适配器：接入 Yubico 库的凭据查询接口（只读查询，凭据存储仍走本项目表）。
     * <p>unlock/trust/disable 均显式指定 allowCredentials（单凭据），库通过 lookup/lookupAll 按 credentialId+userHandle 双绑定取公钥验签。
     */
    private class CredentialRepositoryAdapter implements com.yubico.webauthn.CredentialRepository {

        @Override
        public Set<PublicKeyCredentialDescriptor> getCredentialIdsForUsername(String username) {
            // 本项目为单凭据 + 显式 credentialId 策略，不按 username 发现凭据
            return Collections.emptySet();
        }

        @Override
        public Optional<ByteArray> getUserHandleForUsername(String username) {
            if (username == null) {
                return Optional.empty();
            }
            User user = userMapper.selectOne(new LambdaQueryWrapperX<User>()
                    .eq(User::getUsername, username)
                    .eq(User::getStatus, STATUS_ENABLE));
            if (user == null) {
                return Optional.empty();
            }
            return Optional.of(deriveUserHandle(user.getId()));
        }

        @Override
        public Optional<String> getUsernameForUserHandle(ByteArray userHandle) {
            if (userHandle == null) {
                return Optional.empty();
            }
            // 按稳定 userHandle 反查启用凭据 → 用户
            WebauthnCredential entity = credentialMapper.selectOne(new LambdaQueryWrapperX<WebauthnCredential>()
                    .eq(WebauthnCredential::getUserHandle, userHandle.getBytes())
                    .eq(WebauthnCredential::getStatus, STATUS_ENABLE));
            if (entity == null) {
                return Optional.empty();
            }
            User user = userMapper.selectById(entity.getUserId());
            if (user == null) {
                return Optional.empty();
            }
            return Optional.ofNullable(user.getUsername());
        }

        @Override
        public Optional<RegisteredCredential> lookup(ByteArray credentialId, ByteArray userHandle) {
            // 严格按 credentialId + userHandle 双绑定查询，防止越权
            WebauthnCredential entity = credentialMapper.selectOne(new LambdaQueryWrapperX<WebauthnCredential>()
                    .eq(WebauthnCredential::getCredentialId, credentialId.getBytes())
                    .eq(WebauthnCredential::getUserHandle, userHandle.getBytes())
                    .eq(WebauthnCredential::getStatus, STATUS_ENABLE));
            if (entity == null) {
                return Optional.empty();
            }
            return Optional.of(toRegisteredCredential(entity));
        }

        @Override
        public Set<RegisteredCredential> lookupAll(ByteArray credentialId) {
            List<WebauthnCredential> list = credentialMapper.selectList(new LambdaQueryWrapperX<WebauthnCredential>()
                    .eq(WebauthnCredential::getCredentialId, credentialId.getBytes())
                    .eq(WebauthnCredential::getStatus, STATUS_ENABLE));
            Set<RegisteredCredential> result = new HashSet<>();
            for (WebauthnCredential entity : list) {
                result.add(toRegisteredCredential(entity));
            }
            return result;
        }

        private RegisteredCredential toRegisteredCredential(WebauthnCredential entity) {
            return RegisteredCredential.builder()
                    .credentialId(new ByteArray(entity.getCredentialId()))
                    .userHandle(new ByteArray(entity.getUserHandle()))
                    .publicKeyCose(new ByteArray(entity.getPublicKey()))
                    .signatureCount(entity.getSignatureCount() == null ? 0 : entity.getSignatureCount())
                    .build();
        }
    }

    /**
     * challenge 绑定信息（存 Redis 值，参与一次性/操作/用户/会话/凭据/RP 绑定校验）
     */
    public static class ChallengeBinding {
        private String op;
        private String userId;
        private String deviceSessionId;
        private String credentialId;
        private String challenge;
        private String rpId;

        public String getOp() {
            return op;
        }

        public void setOp(String op) {
            this.op = op;
        }

        public String getUserId() {
            return userId;
        }

        public void setUserId(String userId) {
            this.userId = userId;
        }

        public String getDeviceSessionId() {
            return deviceSessionId;
        }

        public void setDeviceSessionId(String deviceSessionId) {
            this.deviceSessionId = deviceSessionId;
        }

        public String getCredentialId() {
            return credentialId;
        }

        public void setCredentialId(String credentialId) {
            this.credentialId = credentialId;
        }

        public String getChallenge() {
            return challenge;
        }

        public void setChallenge(String challenge) {
            this.challenge = challenge;
        }

        public String getRpId() {
            return rpId;
        }

        public void setRpId(String rpId) {
            this.rpId = rpId;
        }
    }
}


