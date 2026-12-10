package com.bitledger.service.impl;

import com.bitledger.config.LoginSessionProperties;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.mapper.UserMapper;
import com.bitledger.pojo.User;
import com.bitledger.service.LoginSessionService;
import com.bitledger.utils.BeanUtils;
import com.bitledger.utils.ServiceExceptionUtil;
import com.bitledger.utils.ServiceException;
import com.bitledger.utils.GlobalErrorCodeConstants;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.Resource;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Collections;
import java.util.concurrent.TimeUnit;

/**
 * 普通登录会话 Service 实现
 * <p>安全要点：
 * <ul>
 *   <li>Cookie 明文 secret >=256bit，Redis 只存 SHA-256 索引与记录；记录内 sid 为独立随机值，sid 本身不是认证凭据。</li>
 *   <li>密码版本指纹 = HMAC-SHA256(签名密钥, 域分隔前缀 + userId + ":" + BCrypt 哈希)，不存 BCrypt 原文/用户密码。</li>
 *   <li>校验与 touch 使用 Redis Lua 原子执行：Redis 时钟（TIME）判定绝对/空闲，KEEPTTL 不续期绝对 TTL，不重建已删除记录。</li>
 *   <li>Redis 不可用时抛受控业务错误（不记录底层异常/地址/secret）。</li>
 * </ul>
 */
@Slf4j
@Service
public class LoginSessionServiceImpl implements LoginSessionService {

    /**
     * 会话记录 key 前缀：login:session:{sid}
     */
    private static final String SESSION_KEY_PREFIX = "login:session:";

    /**
     * 恢复 Cookie 哈希索引 key 前缀：login:session:idx:{sha256(secret)}
     */
    private static final String INDEX_KEY_PREFIX = "login:session:idx:";

    /**
     * 密码版本指纹域分隔前缀（避免与其它 HMAC 用途混用）
     */
    private static final String FINGERPRINT_DOMAIN = "bitledger-login-session-pwd:v1:";

    private static final String REVOKE_PROOF_DOMAIN = "bitledger-auth-revoke-proof:v1:";
    private static final String DEVICE_VERSION_DOMAIN = "bitledger-device-version:v1:";
    private static final String COOKIE_BINDING_DOMAIN = "bitledger-auth-cookie-binding:v1:";

    /**
     * 状态：启用
     */
    private static final int STATUS_ENABLE = 0;

    /**
     * Azure 校验 + touch/删除 Lua：绝对/空闲/指纹全部以「当前 record + Redis TIME」权威判定；
     * 过期/空闲/指纹不一致时直接删除（不重建），仅全部通过时更新 lastValidActivity（KEEPTTL，不续期）。
     * 返回：1=通过；0=记录缺失/损坏已删；-1=绝对过期已删；-2=空闲超时已删；-3=指纹不一致已删。
     * <p>所有时间判定均使用 Redis 时钟，避免 JVM 时钟偏差与旧 snapshot 误删并发 touch 的会话。
     */
    private static final String VALIDATE_TOUCH_LUA =
            "local json = redis.call('GET', KEYS[1]) "
            + "if not json then return 0 end "
            + "local ok, t = pcall(cjson.decode, json) "
            + "if not ok or type(t) ~= 'table' then redis.call('DEL', KEYS[1]); return 0 end "
            + "local time = redis.call('TIME') "
            + "local now = tonumber(time[1]) * 1000 + math.floor(tonumber(time[2]) / 1000) "
            + "local abs = tonumber(t.absoluteExpiresAt) "
            + "local last = tonumber(t.lastValidActivity) "
            + "if abs == nil or last == nil then redis.call('DEL', KEYS[1]); return 0 end "
            + "if now > abs then redis.call('DEL', KEYS[1]); return -1 end "
            + "if now - last > tonumber(ARGV[1]) then redis.call('DEL', KEYS[1]); return -2 end "
            + "if tostring(t.pwdFingerprint) ~= ARGV[2] then redis.call('DEL', KEYS[1]); return -3 end "
            + "if ARGV[3] == '1' then "
            + "t.lastValidActivity = string.format('%.0f', now) "
            + "redis.call('SET', KEYS[1], cjson.encode(t), 'KEEPTTL') "
            + "end "
            + "return 1";

    /**
     * Redis 服务器时钟（epoch 毫秒），用于会话创建时写入 absolute/lastActivity，消除 JVM 时钟偏差。
     */
    private static final String TIME_LUA =
            "local t = redis.call('TIME') "
            + "return t[1] * 1000 + math.floor(t[2] / 1000)";

    private static final String REVOKE_SESSION_LUA = "if redis.call('GET', KEYS[2]) == ARGV[1] then "
            + "redis.call('DEL', KEYS[1]); redis.call('DEL', KEYS[2]); return 1 end; return 0";

    @Resource
    private LoginSessionProperties properties;

    @Resource
    private UserMapper userMapper;

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    @Resource
    private ObjectMapper objectMapper;

    /**
     * 指纹签名密钥（复用现有 JWT 签名密钥，不新增凭据配置项）
     */
    @Value("${bitledger.jwt.secret}")
    private String signingSecret;

    private final SecureRandom secureRandom = new SecureRandom();

    @Override
    public boolean isEnabled() {
        return properties.isEnabled();
    }

    @Override
    public IssuedSession create(Long userId, String username, String passwordHash) {
        if (!properties.isEnabled()) {
            return null;
        }
        long now = redisNowMillis();
        long absoluteExpiresAt = now + properties.getAbsoluteHours() * 3600_000L;
        String sid = randomUrlToken();
        String cookieSecret = randomUrlToken();

        SessionRecord record = new SessionRecord();
        record.setSid(sid);
        record.setUserId(userId);
        record.setUsername(username);
        record.setPwdFingerprint(fingerprint(userId, passwordHash));
        record.setAbsoluteExpiresAt(String.valueOf(absoluteExpiresAt));
        record.setLastValidActivity(String.valueOf(now));
        record.setCreatedAt(String.valueOf(now));

        String json = serialize(record);
        String indexKey = indexKey(sha256Hex(cookieSecret));
        try {
            // 会话记录与索引同一绝对 TTL，均不滑动
            stringRedisTemplate.opsForValue().set(sessionKey(sid), json,
                    properties.getAbsoluteHours(), TimeUnit.HOURS);
            stringRedisTemplate.opsForValue().set(indexKey, sid,
                    properties.getAbsoluteHours(), TimeUnit.HOURS);
        } catch (DataAccessException e) {
            // 不记录底层异常（可能含连接地址等），统一受控错误
            log.warn("[login-session] 创建会话失败：Redis 存储不可用");
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.LOGIN_SESSION_STORE_UNAVAILABLE);
        }

        IssuedSession issued = new IssuedSession();
        issued.setSid(sid);
        issued.setCookieSecret(cookieSecret);
        issued.setExpiresAtEpochMillis(absoluteExpiresAt);
        return issued;
    }

    @Override
    public SessionPrincipal validateAndTouch(String sid) {
        if (!properties.isEnabled() || sid == null || sid.isBlank()) {
            return null;
        }
        // 仅读取现记录用于定位用户；绝不基于 JVM 时钟/旧 snapshot 做删除
        SessionRecord record = readRecord(sessionKey(sid));
        if (record == null) {
            return null;
        }
        // DB 权威：账号存在且启用，否则该会话确定性失效，按精确 sid 删除（非凭猜删他人会话）
        User user = userMapper.selectById(record.getUserId());
        if (user == null || !Integer.valueOf(STATUS_ENABLE).equals(user.getStatus())) {
            safeDelete(sessionKey(sid));
            return null;
        }
        // 绝对/空闲/指纹 的判定与 touch/删除 全部在 Redis Lua 内基于 Redis 时钟原子完成：
        // 并发另一标签页 touch 后，本请求用当前 record 判定，不会误删刚续活的会话
        String expectedFingerprint = fingerprint(record.getUserId(), user.getPassword());
        if (!validateRecord(sessionKey(sid), idleMillis(), expectedFingerprint, true)) {
            return null;
        }
        return toPrincipal(record, user);
    }

    @Override
    public SessionPrincipal restoreByCookie(String cookieSecret) {
        if (!properties.isEnabled() || cookieSecret == null || cookieSecret.isBlank()) {
            return null;
        }
        String hash = sha256Hex(cookieSecret);
        if (hash == null) {
            return null;
        }
        String sid = safeGet(indexKey(hash));
        if (sid == null || sid.isBlank()) {
            return null;
        }
        return validateWithoutTouch(sid);
    }

    @Override
    public void lockByCookie(String cookieSecret) {
        // 功能关闭时无普通会话可撤：幂等 no-op（不影响旧设备 Cookie 登出）
        if (!properties.isEnabled()) {
            return;
        }
        if (cookieSecret == null || cookieSecret.isBlank()) {
            // 幂等：无 Cookie 视为已锁定
            return;
        }
        String hash = sha256Hex(cookieSecret);
        if (hash == null) {
            return;
        }
        String indexKey = indexKey(hash);
        String sid = safeGet(indexKey);
        if (sid == null || sid.isBlank()) {
            return;
        }
        RedisScript<Long> script = new DefaultRedisScript<>(REVOKE_SESSION_LUA, Long.class);
        try {
            stringRedisTemplate.execute(script, java.util.Arrays.asList(sessionKey(sid), indexKey), sid);
        } catch (DataAccessException e) {
            log.warn("[login-session] 定向退役旧会话失败：Redis 存储不可用");
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.LOGIN_SESSION_STORE_UNAVAILABLE);
        }
    }

    @Override
    public String issueRevokeProof(String cookieSecret, String purpose) {
        if (!"lock".equals(purpose) && !"logout".equals(purpose)) {
            return null;
        }
        String hash = sha256Hex(cookieSecret);
        String sid = hash == null ? null : safeGet(indexKey(hash));
        SessionRecord record = sid == null ? null : readRecord(sessionKey(sid));
        if (record == null || record.getUserId() == null || !sid.equals(record.getSid())) {
            return null;
        }
        String cookieBinding = Base64.getUrlEncoder().withoutPadding().encodeToString(hmac(COOKIE_BINDING_DOMAIN + cookieSecret));
        String payload = "1|" + purpose + "|" + record.getUserId() + "|" + sid + "|||" + cookieBinding + "|"
                + record.getAbsoluteExpiresAt();
        return Base64.getUrlEncoder().withoutPadding().encodeToString(payload.getBytes(StandardCharsets.UTF_8))
                + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(hmac(REVOKE_PROOF_DOMAIN + payload));
    }

    @Override
    public void revokeByProof(String cookieSecret, String proof, String purpose) {
        validateRevokeProof(proof, purpose);
        if (cookieSecret == null || cookieSecret.isBlank()) return;
        String[] parts = proof.split("\\.", -1);
        if (parts.length != 2) throw ServiceExceptionUtil.exception(GlobalErrorCodeConstants.FORBIDDEN);
        try {
            String payload = new String(Base64.getUrlDecoder().decode(parts[0]), StandardCharsets.UTF_8);
            byte[] supplied = Base64.getUrlDecoder().decode(parts[1]);
            if (!MessageDigest.isEqual(supplied, hmac(REVOKE_PROOF_DOMAIN + payload))) {
                throw ServiceExceptionUtil.exception(GlobalErrorCodeConstants.FORBIDDEN);
            }
            String[] fields = payload.split("\\|", -1);
            String binding = Base64.getUrlEncoder().withoutPadding().encodeToString(hmac(COOKIE_BINDING_DOMAIN + cookieSecret));
            if (fields.length != 8 || !"1".equals(fields[0]) || !purpose.equals(fields[1])
                    || !fields[4].isEmpty() || !fields[5].isEmpty()
                    || Long.parseLong(fields[7]) < System.currentTimeMillis()) {
                throw ServiceExceptionUtil.exception(GlobalErrorCodeConstants.FORBIDDEN);
            }
            if (!MessageDigest.isEqual(fields[6].getBytes(StandardCharsets.UTF_8), binding.getBytes(StandardCharsets.UTF_8))) return;
            // Only the original cookie index may still select this SID. Never resolve a new target on retry.
            String indexHash = sha256Hex(cookieSecret);
            String indexedSid = safeGet(indexKey(indexHash));
            if (!fields[3].equals(indexedSid)) return;
            RedisScript<Long> script = new DefaultRedisScript<>(REVOKE_SESSION_LUA, Long.class);
            stringRedisTemplate.execute(script, java.util.Arrays.asList(sessionKey(fields[3]), indexKey(indexHash)), fields[3]);
        } catch (ServiceException e) {
            throw e;
        } catch (DataAccessException e) {
            log.warn("[login-session] proof 撤销失败：Redis 存储不可用");
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.LOGIN_SESSION_STORE_UNAVAILABLE);
        } catch (Exception e) {
            throw ServiceExceptionUtil.exception(GlobalErrorCodeConstants.FORBIDDEN);
        }
    }

    @Override
    public void validateRevokeProof(String cookieSecret, String proof, String purpose) {
        validateRevokeProof(proof, purpose);
    }

    @Override
    public void validateRevokeProof(String proof, String purpose) {
        if (proof == null || proof.isBlank()) throw ServiceExceptionUtil.exception(GlobalErrorCodeConstants.FORBIDDEN);
        try {
            String[] parts = proof.split("\\.", -1);
            if (parts.length != 2) throw new IllegalArgumentException();
            String payload = new String(Base64.getUrlDecoder().decode(parts[0]), StandardCharsets.UTF_8);
            if (!MessageDigest.isEqual(Base64.getUrlDecoder().decode(parts[1]), hmac(REVOKE_PROOF_DOMAIN + payload))) throw new IllegalArgumentException();
            String[] f = payload.split("\\|", -1);
            if (f.length != 8 || !"1".equals(f[0]) || !purpose.equals(f[1]) || !f[4].isEmpty() || !f[5].isEmpty()
                    || Long.parseLong(f[7]) < System.currentTimeMillis()) throw new IllegalArgumentException();
        } catch (Exception e) {
            if (e instanceof ServiceException) throw (ServiceException) e;
            throw ServiceExceptionUtil.exception(GlobalErrorCodeConstants.FORBIDDEN);
        }
    }

    @Override
    public boolean hasRevokeTarget(String cookieSecret) {
        if (!properties.isEnabled() || cookieSecret == null || cookieSecret.isBlank()) return false;
        String hash = sha256Hex(cookieSecret);
        String sid = hash == null ? null : safeGet(indexKey(hash));
        SessionRecord record = sid == null ? null : readRecord(sessionKey(sid));
        if (record == null || !sid.equals(record.getSid())) return false;
        User user = userMapper.selectById(record.getUserId());
        if (user == null || !Integer.valueOf(STATUS_ENABLE).equals(user.getStatus())) return false;
        return validateRecord(sessionKey(sid), idleMillis(), fingerprint(record.getUserId(), user.getPassword()), false);
    }

    @Override
    public String issueDeviceRevokeProof(Long userId, Long deviceId, String secretHash, String purpose, long expiresAtEpochMillis) {
        if (userId == null || deviceId == null || secretHash == null || !"logout".equals(purpose)) return null;
        String version = Base64.getUrlEncoder().withoutPadding().encodeToString(hmac(DEVICE_VERSION_DOMAIN + secretHash));
        String binding = Base64.getUrlEncoder().withoutPadding().encodeToString(hmac(COOKIE_BINDING_DOMAIN + secretHash));
        String payload = "1|logout|" + userId + "||" + deviceId + "|" + version + "|" + binding + "|" + expiresAtEpochMillis;
        return Base64.getUrlEncoder().withoutPadding().encodeToString(payload.getBytes(StandardCharsets.UTF_8))
                + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(hmac(REVOKE_PROOF_DOMAIN + payload));
    }

    @Override
    public boolean verifyDeviceRevokeProof(Long userId, Long deviceId, String secretHash, String proof, String purpose) {
        if (userId == null || deviceId == null || secretHash == null || proof == null || proof.isBlank()) {
            throw ServiceExceptionUtil.exception(GlobalErrorCodeConstants.FORBIDDEN);
        }
        String[] parts = proof.split("\\.", -1);
        try {
            if (parts.length != 2) throw new IllegalArgumentException();
            String payload = new String(Base64.getUrlDecoder().decode(parts[0]), StandardCharsets.UTF_8);
            byte[] mac = Base64.getUrlDecoder().decode(parts[1]);
            if (!MessageDigest.isEqual(mac, hmac(REVOKE_PROOF_DOMAIN + payload))) throw new IllegalArgumentException();
            String[] f = payload.split("\\|", -1);
            String version = Base64.getUrlEncoder().withoutPadding().encodeToString(hmac(DEVICE_VERSION_DOMAIN + secretHash));
            String binding = Base64.getUrlEncoder().withoutPadding().encodeToString(hmac(COOKIE_BINDING_DOMAIN + secretHash));
            if (f.length != 8 || !"1".equals(f[0]) || !purpose.equals(f[1]) || !"logout".equals(f[1])
                    || Long.parseLong(f[7]) < System.currentTimeMillis()) {
                throw new IllegalArgumentException();
            }
            return String.valueOf(userId).equals(f[2]) && f[3].isEmpty() && String.valueOf(deviceId).equals(f[4])
                    && version.equals(f[5]) && binding.equals(f[6]);
        } catch (Exception e) {
            if (e instanceof ServiceException) throw (ServiceException) e;
            throw ServiceExceptionUtil.exception(GlobalErrorCodeConstants.FORBIDDEN);
        }
    }

    @Override
    public void validateDeviceRevokeProof(String proof, String purpose) {
        if (proof == null || proof.isBlank()) throw ServiceExceptionUtil.exception(GlobalErrorCodeConstants.FORBIDDEN);
        try {
            String[] parts = proof.split("\\.", -1);
            if (parts.length != 2) throw new IllegalArgumentException();
            String payload = new String(Base64.getUrlDecoder().decode(parts[0]), StandardCharsets.UTF_8);
            if (!MessageDigest.isEqual(Base64.getUrlDecoder().decode(parts[1]), hmac(REVOKE_PROOF_DOMAIN + payload))) throw new IllegalArgumentException();
            String[] f = payload.split("\\|", -1);
            if (f.length != 8 || !"1".equals(f[0]) || !purpose.equals(f[1]) || !"logout".equals(f[1])
                    || !f[3].isEmpty() || f[4].isEmpty() || f[5].isEmpty() || f[6].isEmpty()
                    || Long.parseLong(f[7]) < System.currentTimeMillis()) throw new IllegalArgumentException();
        } catch (Exception e) {
            throw ServiceExceptionUtil.exception(GlobalErrorCodeConstants.FORBIDDEN);
        }
    }

    // ==================== 私有方法 ====================

    private long idleMillis() {
        return properties.getIdleMinutes() * 60_000L;
    }

    /**
     * Redis 服务器时钟（epoch 毫秒）：创建会话的 absolute/lastActivity 以此为准，避免 JVM 时钟偏差。
     */
    private long redisNowMillis() {
        try {
            RedisScript<Long> script = new DefaultRedisScript<>(TIME_LUA, Long.class);
            Long ms = stringRedisTemplate.execute(script, Collections.emptyList());
            if (ms == null) {
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.LOGIN_SESSION_STORE_UNAVAILABLE);
            }
            return ms;
        } catch (DataAccessException e) {
            log.warn("[login-session] 读取 Redis 时钟失败：Redis 存储不可用");
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.LOGIN_SESSION_STORE_UNAVAILABLE);
        }
    }

    private String sessionKey(String sid) {
        return SESSION_KEY_PREFIX + sid;
    }

    private String indexKey(String hash) {
        return INDEX_KEY_PREFIX + hash;
    }

    private SessionRecord readRecord(String key) {
        String json = safeGet(key);
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(json, SessionRecord.class);
        } catch (Exception e) {
            // 记录损坏：视为无效，避免异常泄漏（不含正文）
            log.warn("[login-session] 会话记录反序列化失败");
            return null;
        }
    }

    private String serialize(SessionRecord record) {
        try {
            return objectMapper.writeValueAsString(record);
        } catch (Exception e) {
            throw new IllegalStateException("会话记录序列化失败");
        }
    }

    private SessionPrincipal toPrincipal(SessionRecord record, User user) {
        SessionPrincipal principal = new SessionPrincipal();
        principal.setUserId(record.getUserId());
        principal.setUsername(user.getUsername());
        principal.setSid(record.getSid());
        principal.setUser(BeanUtils.toBean(user, com.bitledger.pojo.vo.UserVO.class));
        return principal;
    }

    /**
     * 原子校验（Redis 时钟）+ touch/删除：仅在记录存在、未超绝对/空闲、指纹一致时 touch（KEEPTTL）；
     * 过期/空闲/指纹不一致由 Lua 直接删除。返回 true 表示通过。
     */
    private SessionPrincipal validateWithoutTouch(String sid) {
        if (!properties.isEnabled() || sid == null || sid.isBlank()) {
            return null;
        }
        SessionRecord record = readRecord(sessionKey(sid));
        if (record == null) {
            return null;
        }
        User user = userMapper.selectById(record.getUserId());
        if (user == null || !Integer.valueOf(STATUS_ENABLE).equals(user.getStatus())) {
            safeDelete(sessionKey(sid));
            return null;
        }
        if (!validateRecord(sessionKey(sid), idleMillis(), fingerprint(record.getUserId(), user.getPassword()), false)) {
            return null;
        }
        return toPrincipal(record, user);
    }

    private boolean validateRecord(String key, long idleMillis, String expectedFingerprint, boolean touch) {
        try {
            RedisScript<Long> script = new DefaultRedisScript<>(VALIDATE_TOUCH_LUA, Long.class);
            Long result = stringRedisTemplate.execute(script, Collections.singletonList(key),
                    String.valueOf(idleMillis), expectedFingerprint, touch ? "1" : "0");
            return result != null && result == 1L;
        } catch (DataAccessException e) {
            log.warn("[login-session] 会话校验失败：Redis 存储不可用");
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.LOGIN_SESSION_STORE_UNAVAILABLE);
        }
    }

    private String safeGet(String key) {
        try {
            return stringRedisTemplate.opsForValue().get(key);
        } catch (DataAccessException e) {
            log.warn("[login-session] 读取会话失败：Redis 存储不可用");
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.LOGIN_SESSION_STORE_UNAVAILABLE);
        }
    }

    private void safeDelete(String key) {
        try {
            stringRedisTemplate.delete(key);
        } catch (DataAccessException e) {
            log.warn("[login-session] 删除会话失败：Redis 存储不可用");
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.LOGIN_SESSION_STORE_UNAVAILABLE);
        }
    }

    /**
     * 派生密码版本指纹：HMAC-SHA256(签名密钥, 域分隔 + userId + ":" + BCrypt 哈希) 的小写十六进制。
     * <p>不存 BCrypt 原文；密码变更后 DB 哈希变化 → 指纹变化 → 旧会话自动失效。
     */
    private String fingerprint(Long userId, String passwordHash) {
        if (userId == null || passwordHash == null) {
            return "";
        }
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(signingSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] out = mac.doFinal((FINGERPRINT_DOMAIN + userId + ":" + passwordHash)
                    .getBytes(StandardCharsets.UTF_8));
            return toHex(out);
        } catch (Exception e) {
            throw new IllegalStateException("登录会话指纹计算失败");
        }
    }

    private byte[] hmac(String value) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(signingSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return mac.doFinal(value.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException("撤销 proof 签名失败");
        }
    }

    private String randomUrlToken() {
        byte[] bytes = new byte[32];
        secureRandom.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private String sha256Hex(String value) {
        if (value == null) {
            return null;
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return toHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            log.warn("[login-session] SHA-256 计算失败");
            return null;
        }
    }

    private static String toHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }

    /**
     * 会话记录（Redis JSON 值；时间字段以字符串存储，避免 Lua number 精度/格式问题）
     */
    @Data
    public static class SessionRecord {
        /** 会话编号（随机，非秘密） */
        private String sid;
        /** 用户编号 */
        private Long userId;
        /** 用户名 */
        private String username;
        /** 密码版本指纹（HMAC-SHA256 十六进制） */
        private String pwdFingerprint;
        /** 绝对到期时间（epoch 毫秒字符串，不滑动） */
        private String absoluteExpiresAt;
        /** 最近有效活动时间（epoch 毫秒字符串） */
        private String lastValidActivity;
        /** 创建时间（epoch 毫秒字符串） */
        private String createdAt;
    }

}
