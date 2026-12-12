package com.bitledger.config;

import jakarta.annotation.PostConstruct;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 密码登录失败限流配置
 * <p>账号与 IP 双维度各自使用同一个窗口与阈值；默认 15 分钟内失败 5 次即拒绝登录。
 * <p>限流只约束密码登录（{@code POST /auth/login}），不改变 WebAuthn unlock 路径。
 */
@Component
@ConfigurationProperties(prefix = "bitledger.auth.login-rate-limit")
public class LoginRateLimitProperties {

    /**
     * 登录失败限流开关（默认开启；关闭仅作应急回滚，不改变其它认证行为）
     */
    private boolean enabled = true;

    /**
     * 失败计数窗口（分钟，1~1440）
     */
    private int windowMinutes = 15;

    /**
     * 窗口内账号或 IP 维度允许的最大失败次数（1~100）
     */
    private int maxFailures = 5;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public int getWindowMinutes() {
        return windowMinutes;
    }

    public void setWindowMinutes(int windowMinutes) {
        this.windowMinutes = windowMinutes;
    }

    public int getMaxFailures() {
        return maxFailures;
    }

    public void setMaxFailures(int maxFailures) {
        this.maxFailures = maxFailures;
    }

    /**
     * 启用时校验边界，避免误配成 0 阈值或无限窗口。
     */
    @PostConstruct
    public void validate() {
        if (!enabled) {
            return;
        }
        if (windowMinutes < 1 || windowMinutes > 1440) {
            throw new IllegalStateException("bitledger.auth.login-rate-limit.window-minutes 必须在 1~1440 之间");
        }
        if (maxFailures < 1 || maxFailures > 100) {
            throw new IllegalStateException("bitledger.auth.login-rate-limit.max-failures 必须在 1~100 之间");
        }
    }

}
