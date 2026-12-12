package com.bitledger.config;

import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * JWT 配置属性（仅承载启动期 fail-fast 校验，不参与签发/解析）
 * <p>prod profile 下强制要求 {@code bitledger.jwt.secret} 非空且长度不小于 32 字节，
 * 缺失或过弱直接拒绝启动（fail-closed）；仓内不提供任何默认密钥，dev/local 的密钥由仓外受保护配置
 * （{@code BitLedger-local/config/application-local.yaml}）或环境变量注入。
 * <p>安全：校验逻辑绝不打印/记录 secret 的值。
 */
@Component
public class JwtProperties {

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
     * prod profile 下校验 JWT_SECRET：非空且长度足够；否则拒绝启动。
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
