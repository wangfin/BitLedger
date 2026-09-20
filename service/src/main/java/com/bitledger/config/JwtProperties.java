package com.bitledger.config;

import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * JWT 配置属性（仅承载启动期 fail-fast 校验，不参与签发/解析）
 * <p>prod profile 下强制要求 {@code bitledger.jwt.secret} 非空、长度不小于 32 且不等于开发占位默认值，
 * 缺失或过弱直接拒绝启动（fail-closed）；非 prod（dev/local 等）保持公共默认值可启动。
 * <p>安全：校验逻辑绝不打印/记录 secret 的值。
 */
@Component
public class JwtProperties {

    /**
     * 开发占位默认值（与 application.yaml 公共默认一致；prod 下视为不安全的默认，拒绝使用）
     */
    static final String DEV_DEFAULT_SECRET = "bitledger-dev-secret-2026";

    /**
     * prod 下 JWT 密钥最小长度（字节），与模板注释「32 字节以上随机串」一致
     */
    private static final int MIN_SECRET_LENGTH = 32;

    /**
     * JWT 签名密钥（不记录值）
     */
    @Value("${bitledger.jwt.secret}")
    private String secret;

    /**
     * 当前激活的 Spring profile（注入最小只读字段，仅用于 prod fail-fast 校验）
     */
    @Value("${spring.profiles.active:}")
    private String activeProfile;

    /**
     * prod profile 下校验 JWT_SECRET：非空、不等于开发占位默认值、长度足够；否则拒绝启动。
     */
    @PostConstruct
    public void validate() {
        if (!isProdProfile()) {
            return;
        }
        if (secret == null || secret.isBlank()) {
            throw new IllegalStateException(
                    "prod profile 下未配置 bitledger.jwt.secret（JWT_SECRET），拒绝启动：生产环境必须注入 32 字节以上随机串");
        }
        if (DEV_DEFAULT_SECRET.equals(secret)) {
            throw new IllegalStateException(
                    "prod profile 下 bitledger.jwt.secret（JWT_SECRET）使用了开发占位默认值，拒绝启动");
        }
        if (secret.getBytes(java.nio.charset.StandardCharsets.UTF_8).length < MIN_SECRET_LENGTH) {
            throw new IllegalStateException(
                    "prod profile 下 bitledger.jwt.secret（JWT_SECRET）长度不足（需至少 32 字节），拒绝启动");
        }
    }

    private boolean isProdProfile() {
        if (activeProfile == null || activeProfile.isBlank()) {
            return false;
        }
        for (String p : activeProfile.split(",")) {
            String trim = p == null ? "" : p.trim();
            if ("prod".equalsIgnoreCase(trim) || trim.toLowerCase().startsWith("prod")) {
                return true;
            }
        }
        return false;
    }

}
