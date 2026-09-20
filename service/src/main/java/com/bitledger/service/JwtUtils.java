package com.bitledger.service;

import cn.hutool.jwt.JWT;
import cn.hutool.jwt.JWTUtil;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.Date;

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
        Long hours = accessExpireHours != null ? accessExpireHours : expireHours;
        Date expireAt = new Date(System.currentTimeMillis() + hours * 3600L * 1000L);
        return JWT.create()
                .setPayload(CLAIM_USER_ID, userId)
                .setPayload(CLAIM_USERNAME, username)
                .setExpiresAt(expireAt)
                .setKey(secret.getBytes(StandardCharsets.UTF_8))
                .sign();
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
            if (userId == null) {
                return null;
            }
            return new LoginUserContext.LoginUser(userId, username);
        } catch (Exception e) {
            return null;
        }
    }

}