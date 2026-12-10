package com.bitledger.config;

import org.junit.jupiter.api.Test;

import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 普通登录会话配置校验测试
 * <p>覆盖：关闭时不校验；启用时期限不得放宽（≤12h/≤30min）、origins 必填、prod 下 Secure 强制。
 */
class LoginSessionPropertiesTest {

    private static void setField(Object target, String field, Object value) {
        try {
            java.lang.reflect.Field f = target.getClass().getDeclaredField(field);
            f.setAccessible(true);
            f.set(target, value);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private LoginSessionProperties enabledProps() {
        LoginSessionProperties p = new LoginSessionProperties();
        p.setEnabled(true);
        p.setAbsoluteHours(12);
        p.setIdleMinutes(30);
        p.setCookieName("bitledger_session");
        p.setCookieSecure(true);
        p.setOrigins(Collections.singletonList("https://app.example.com"));
        return p;
    }

    @Test
    void disabled_skipsValidation_evenWithoutOrigins() {
        LoginSessionProperties p = new LoginSessionProperties();
        p.setEnabled(false);
        assertDoesNotThrow(p::validate);
    }

    @Test
    void enabled_validConfig_passes() {
        assertDoesNotThrow(enabledProps()::validate);
    }

    @Test
    void enabled_absoluteTooLong_rejected() {
        LoginSessionProperties p = enabledProps();
        p.setAbsoluteHours(13);
        assertThrows(IllegalStateException.class, p::validate);
    }

    @Test
    void enabled_idleTooLong_rejected() {
        LoginSessionProperties p = enabledProps();
        p.setIdleMinutes(31);
        assertThrows(IllegalStateException.class, p::validate);
    }

    @Test
    void enabled_missingOrigins_rejected() {
        LoginSessionProperties p = enabledProps();
        p.setOrigins(Collections.emptyList());
        assertThrows(IllegalStateException.class, p::validate);
    }

    @Test
    void enabled_prodWithoutSecure_rejected() {
        LoginSessionProperties p = enabledProps();
        p.setCookieSecure(false);
        setField(p, "activeProfile", "prod");
        assertThrows(IllegalStateException.class, p::validate);
    }

}
