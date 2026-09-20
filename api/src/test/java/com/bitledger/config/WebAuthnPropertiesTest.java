package com.bitledger.config;

import org.junit.jupiter.api.Test;

import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * WebAuthnProperties 校验测试
 * <p>验证：prod profile 下 cookie-secure=false 必须 fail-fast（不依赖部署方自觉）。
 */
class WebAuthnPropertiesTest {

    private static WebAuthnProperties props(boolean enabled, boolean cookieSecure, String profile) {
        WebAuthnProperties p = new WebAuthnProperties();
        p.setEnabled(enabled);
        p.setRpId("ledger.example.com");
        p.setOrigins(Collections.singletonList("https://ledger.example.com"));
        p.setCookieSecure(cookieSecure);
        p.setCookieName("bitledger_device");
        p.setTrustedDays(30);
        setProfile(p, profile);
        return p;
    }

    private static void setProfile(WebAuthnProperties p, String profile) {
        try {
            java.lang.reflect.Field f = WebAuthnProperties.class.getDeclaredField("activeProfile");
            f.setAccessible(true);
            f.set(p, profile);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void prodProfile_cookieSecureFalse_failsFast() {
        WebAuthnProperties p = props(true, false, "prod");
        IllegalStateException ex = assertThrows(IllegalStateException.class, p::validate);
        assertTrue(ex.getMessage().contains("cookie-secure"), "prod cookieSecure=false 必须被拒绝");
    }

    @Test
    void prodProfile_cookieSecureTrue_ok() {
        WebAuthnProperties p = props(true, true, "prod");
        assertDoesNotThrow(p::validate);
    }

    @Test
    void devProfile_cookieSecureFalse_allowed() {
        // dev localhost 可 false
        WebAuthnProperties p = props(true, false, "dev");
        assertDoesNotThrow(p::validate);
    }

    @Test
    void multiProfile_containsProd_failsFast() {
        // spring.profiles.active 可逗号分隔多 profile，任一 prod 都必须强制 secure
        WebAuthnProperties p = props(true, false, "common,prod");
        IllegalStateException ex = assertThrows(IllegalStateException.class, p::validate);
        assertTrue(ex.getMessage().contains("cookie-secure"));
    }
}
