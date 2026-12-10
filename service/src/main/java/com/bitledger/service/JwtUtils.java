package com.bitledger.service;

import cn.hutool.jwt.JWT;
import cn.hutool.jwt.JWTUtil;
import com.bitledger.utils.GlobalErrorCodeConstants;
import com.bitledger.utils.ServiceExceptionUtil;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * JWT 工具类：基于 Hutool JWT 封装，签发与校验访问令牌
 */
@Component
public class JwtUtils {

    /**
     * 载荷 Key：用户编号
     */
    private static final String CLAIM_USER_ID = "userId";

    /**
     * 载荷 Key：用户名
     */
    private static final String CLAIM_USERNAME = "username";

    /**
     * 载荷 Key：普通登录会话编号（sid）
     */
    private static final String CLAIM_SID = "sid";

    private static final String CLAIM_DEVICE_REVOKE_HASH = "deviceRevokeHash";
    private static final Pattern DEVICE_REVOKE_HASH_PATTERN = Pattern.compile("[0-9a-fA-F]{64}");

    /**
     * JWT 签名密钥
     */
    @Value("${bitledger.jwt.secret}")
    private String secret;

    /**
     * token 有效期（小时）
     * <p>保留兼容：新流程统一走 {@code bitledger.jwt.access-expire-hours}（建议 12 小时内存使用），
     * 未配置时回退到旧 {@code bitledger.jwt.expire-hours}（7 天），但新流程不允许将 7 天 token 持久化。
     */
    @Value("${bitledger.jwt.expire-hours}")
    private Long expireHours;

    /**
     * 访问令牌有效期（小时，适合内存使用）
     */
    @Value("${bitledger.jwt.access-expire-hours:12}")
    private Long accessExpireHours;

    /**
     * 签发访问令牌（access-expire-hours 配置生效，适合内存使用）
     *
     * @param userId   用户编号
     * @param username 用户名
     * @return JWT 字符串
     */
    public String createToken(Long userId, String username) {
        return createToken(userId, username, null);
    }

    /**
     * 签发访问令牌（带普通登录会话编号 sid，用于服务端会话有效性校验）
     *
     * @param userId   用户编号
     * @param username 用户名
     * @param sid      会话编号（可为 null，表示旧无状态 token）
     * @return JWT 字符串
     */
    public String createToken(Long userId, String username, String sid) {
        Long hours = accessExpireHours != null ? accessExpireHours : expireHours;
        Date expireAt = new Date(System.currentTimeMillis() + hours * 3600L * 1000L);
        JWT jwt = JWT.create()
                .setPayload(CLAIM_USER_ID, userId)
                .setPayload(CLAIM_USERNAME, username)
                .setExpiresAt(expireAt);
        if (sid != null && !sid.isBlank()) {
            jwt.setPayload(CLAIM_SID, sid);
        }
        return jwt.setKey(secret.getBytes(StandardCharsets.UTF_8)).sign();
    }

    /** Decorate an already valid token without changing its identity, SID, or expiration. */
    public String withDeviceRevokeHash(String token, String hash) {
        if (parseToken(token) == null) {
            throw ServiceExceptionUtil.exception(GlobalErrorCodeConstants.UNAUTHORIZED);
        }
        if (hash == null || (!hash.isEmpty() && !DEVICE_REVOKE_HASH_PATTERN.matcher(hash).matches())) {
            throw ServiceExceptionUtil.exception(GlobalErrorCodeConstants.UNAUTHORIZED);
        }
        Map<String, Object> payloads = JWTUtil.parseToken(token).getPayloads();
        JWT decorated = JWT.create();
        payloads.forEach(decorated::setPayload);
        decorated.setPayload(CLAIM_DEVICE_REVOKE_HASH, hash);
        return decorated.setKey(secret.getBytes(StandardCharsets.UTF_8)).sign();
    }

    /** Return null for the legacy claim-absent protocol, and preserve an explicit empty claim. */
    public String getDeviceRevokeHash(String token) {
        if (parseToken(token) == null) {
            throw ServiceExceptionUtil.exception(GlobalErrorCodeConstants.UNAUTHORIZED);
        }
        Map<String, Object> payloads = JWTUtil.parseToken(token).getPayloads();
        if (!payloads.containsKey(CLAIM_DEVICE_REVOKE_HASH)) {
            return null;
        }
        Object claim = payloads.get(CLAIM_DEVICE_REVOKE_HASH);
        if (!(claim instanceof String)) {
            throw ServiceExceptionUtil.exception(GlobalErrorCodeConstants.UNAUTHORIZED);
        }
        String hash = (String) claim;
        if (!hash.isEmpty() && !DEVICE_REVOKE_HASH_PATTERN.matcher(hash).matches()) {
            throw ServiceExceptionUtil.exception(GlobalErrorCodeConstants.UNAUTHORIZED);
        }
        return hash;
    }

    /**
     * 解析校验访问令牌，验签 + 过期校验
     *
     * @param token JWT 字符串
     * @return 登录用户；token 无效或已过期时返回 null
     */
    public LoginUserContext.LoginUser parseToken(String token) {
        try {
            // 验签
            if (!JWTUtil.verify(token, secret.getBytes(StandardCharsets.UTF_8))) {
                return null;
            }
            JWT jwt = JWTUtil.parseToken(token).setKey(secret.getBytes(StandardCharsets.UTF_8));
            // 过期校验
            if (!jwt.validate(0)) {
                return null;
            }
            Long userId = jwt.getPayload(CLAIM_USER_ID) == null ? null
                    : ((Number) jwt.getPayload(CLAIM_USER_ID)).longValue();
            String username = jwt.getPayload(CLAIM_USERNAME) == null
                    ? null : String.valueOf(jwt.getPayload(CLAIM_USERNAME));
            String sid = jwt.getPayload(CLAIM_SID) == null
                    ? null : String.valueOf(jwt.getPayload(CLAIM_SID));
            if (userId == null) {
                return null;
            }
            return new LoginUserContext.LoginUser(userId, username, sid);
        } catch (Exception e) {
            return null;
        }
    }

}
