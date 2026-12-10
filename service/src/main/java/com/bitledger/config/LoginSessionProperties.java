package com.bitledger.config;

import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 普通登录会话（网页恢复 Cookie）配置属性
 * <p>回滚开关 {@code bitledger.login-session.enabled} 默认关闭：关闭时不创建普通会话、不下发恢复 Cookie，
 * 认证链回落为纯内存 JWT（旧行为）。
 * <p>期限为硬边界（absolute-hours ≤ 12、idle-minutes ≤ 30），校验拒绝放宽，避免部署方误配成弱会话。
 * <p>prod profile 下 Cookie Secure 必须为 true（fail-closed）。
 */
@Component
@ConfigurationProperties(prefix = "bitledger.login-session")
public class LoginSessionProperties {

    /**
     * 普通登录会话开关（默认 false，回滚开关）
     */
    private boolean enabled = false;

    /**
     * 恢复 Cookie 名称
     */
    private String cookieName = "bitledger_session";

    /**
     * 恢复 Cookie 路径（与可信设备 Cookie 同路径前缀，仅 /api/auth/** 携带）
     */
    private String cookiePath = "/api/auth";

    /**
     * 恢复 Cookie 是否 Secure（dev localhost 可配 false；prod 必须 true）
     */
    private boolean cookieSecure = true;

    /**
     * 会话绝对有效期（小时，固定不滑动；上限 12）
     */
    private int absoluteHours = 12;

    /**
     * 会话空闲锁定（分钟；超过该时长无有效认证请求即失效；上限 30）
     */
    private int idleMinutes = 30;

    /**
     * 允许的请求来源（精确匹配 origin，逗号分隔；用于 restore/lock/logout 的 CSRF 校验）
     */
    private List<String> origins = new ArrayList<>();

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

    public int getAbsoluteHours() {
        return absoluteHours;
    }

    public void setAbsoluteHours(int absoluteHours) {
        this.absoluteHours = absoluteHours;
    }

    public int getIdleMinutes() {
        return idleMinutes;
    }

    public void setIdleMinutes(int idleMinutes) {
        this.idleMinutes = idleMinutes;
    }

    public List<String> getOrigins() {
        return origins;
    }

    public void setOrigins(List<String> origins) {
        this.origins = origins;
    }

    /**
     * 启用后校验关键配置：期限不得放宽、Cookie 名称非空、origins 必须显式配置。
     */
    @PostConstruct
    public void validate() {
        if (!enabled) {
            return;
        }
        if (absoluteHours <= 0 || absoluteHours > 12) {
            throw new IllegalStateException("bitledger.login-session.absolute-hours 必须在 1~12 之间（固定绝对期限，不允许放宽）");
        }
        if (idleMinutes <= 0 || idleMinutes > 30) {
            throw new IllegalStateException("bitledger.login-session.idle-minutes 必须在 1~30 之间（空闲锁定，不允许放宽）");
        }
        if (cookieName == null || cookieName.isBlank()) {
            throw new IllegalStateException("bitledger.login-session.cookie-name 不能为空");
        }
        if (origins == null || origins.stream().noneMatch(s -> s != null && !s.isBlank())) {
            throw new IllegalStateException(
                    "bitledger.login-session.enabled=true 但未配置 bitledger.login-session.origins，拒绝启动");
        }
        if (isProdProfile() && !cookieSecure) {
            throw new IllegalStateException(
                    "prod profile 下 bitledger.login-session.cookie-secure 必须为 true，拒绝在非 HTTPS 下下发恢复 Cookie");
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
