package com.bitledger.config;

import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * WebAuthn + 可信设备 配置属性
 * <p>回滚开关 {@code bitledger.webauthn.enabled} 默认关闭：关闭时所有相关接口返回业务错误，不参与认证链。
 * <p>启用但缺少 rp-id / origins 时启动失败（fail-closed，不提供危险默认值）。
 */
@Component
@ConfigurationProperties(prefix = "bitledger.webauthn")
public class WebAuthnProperties {

    /**
     * WebAuthn 功能开关（默认 false，回滚开关）
     */
    private boolean enabled = false;

    /**
     * Relying Party ID（默认 localhost；生产必须配置）
     */
    private String rpId = "localhost";

    /**
     * Relying Party 展示名称
     */
    private String rpName = "BitLedger";

    /**
     * 允许的请求来源（精确匹配 origin，逗号分隔）
     */
    private List<String> origins = new ArrayList<>();

    /**
     * challenge 有效期（秒，默认 120）
     */
    private long challengeTtlSeconds = 120;

    /**
     * 可信设备会话有效期（天，默认 30）
     */
    private int trustedDays = 30;

    /**
     * 可信设备 Cookie 名称
     */
    private String cookieName = "bitledger_device";

    /**
     * 可信设备 Cookie 路径
     */
    private String cookiePath = "/api/auth";

    /**
     * 可信设备 Cookie 是否 Secure（dev localhost 可配 false；prod 必须 true）
     */
    private boolean cookieSecure = true;

    /**
     * 当前激活的 Spring profile（注入最小只读字段，仅用于 prod cookieSecure fail-fast 校验）
     */
    @Value("${spring.profiles.active:}")
    private String activeProfile;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getRpId() {
        return rpId;
    }

    public void setRpId(String rpId) {
        this.rpId = rpId;
    }

    public String getRpName() {
        return rpName;
    }

    public void setRpName(String rpName) {
        this.rpName = rpName;
    }

    public List<String> getOrigins() {
        return origins;
    }

    public void setOrigins(List<String> origins) {
        this.origins = origins;
    }

    public long getChallengeTtlSeconds() {
        return challengeTtlSeconds;
    }

    public void setChallengeTtlSeconds(long challengeTtlSeconds) {
        this.challengeTtlSeconds = challengeTtlSeconds;
    }

    public int getTrustedDays() {
        return trustedDays;
    }

    public void setTrustedDays(int trustedDays) {
        this.trustedDays = trustedDays;
    }

    public String getCookieName() {
        return cookieName;
    }

    public void setCookieName(String cookieName) {
        this.cookieName = cookieName;
    }

    public String getCookiePath() {
        return cookiePath;
    }

    public void setCookiePath(String cookiePath) {
        this.cookiePath = cookiePath;
    }

    public boolean isCookieSecure() {
        return cookieSecure;
    }

    public void setCookieSecure(boolean cookieSecure) {
        this.cookieSecure = cookieSecure;
    }

    /**
     * 启用后校验关键配置：rp-id 与 origins 必须显式配置，缺失则启动失败。
     */
    @PostConstruct
    public void validate() {
        if (enabled) {
            if (rpId == null || rpId.isBlank()) {
                throw new IllegalStateException("bitledger.webauthn.enabled=true 但未配置 bitledger.webauthn.rp-id，拒绝启动");
            }
            if (origins == null || origins.stream().noneMatch(s -> s != null && !s.isBlank())) {
                throw new IllegalStateException("bitledger.webauthn.enabled=true 但未配置 bitledger.webauthn.origins，拒绝启动");
            }
            if (trustedDays <= 0 || trustedDays > 365) {
                throw new IllegalStateException("bitledger.webauthn.trusted-days 必须在 1~365 之间");
            }
            if (cookieName == null || cookieName.isBlank()) {
                throw new IllegalStateException("bitledger.webauthn.cookie-name 不能为空");
            }
            // prod profile 下 Cookie Secure 必须为 true（fail-fast，不依赖部署方自觉）
            if (isProdProfile() && !cookieSecure) {
                throw new IllegalStateException(
                        "prod profile 下 bitledger.webauthn.cookie-secure 必须为 true，拒绝在非 HTTPS 下下发可信设备 Cookie");
            }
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
