package com.bitledger.config;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * JwtProperties 校验测试
 * <p>验证：仅 prod profile 下强制 JWT_SECRET 非空、足够长度且不等于开发默认值（fail-closed）；
 * 非 prod 保持公共默认可启动；校验失败信息不泄露 secret 值。
 */
class JwtPropertiesTest {

    private static final String DEV_DEFAULT = "bitledger-dev-secret-2026";

    private static JwtProperties props(String secret, String profile) {
        JwtProperties p = new JwtProperties();
        setField(p, "secret", secret);
        setField(p, "activeProfile", profile);
        return p;
    }

    private static void setField(JwtProperties p, String field, String value) {
        try {
            java.lang.reflect.Field f = JwtProperties.class.getDeclaredField(field);
            f.setAccessible(true);
            f.set(p, value);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void prodProfile_blankSecret_failsFast() {
        JwtProperties p = props("", "prod");
        IllegalStateException ex = assertThrows(IllegalStateException.class, p::validate);
        assertTrue(ex.getMessage().contains("JWT_SECRET"), "缺失 JWT_SECRET 必须被拒绝");
        assertTrue(ex.getMessage().contains("prod"), "提示需包含 profile 语义");
    }

    @Test
    void prodProfile_nullSecret_failsFast() {
        JwtProperties p = props(null, "prod");
        IllegalStateException ex = assertThrows(IllegalStateException.class, p::validate);
        assertTrue(ex.getMessage().contains("JWT_SECRET"));
    }

    @Test
    void prodProfile_shortSecret_failsFast() {
        JwtProperties p = props("1234567890", "prod");
        IllegalStateException ex = assertThrows(IllegalStateException.class, p::validate);
        assertTrue(ex.getMessage().contains("32"), "长度不足必须被拒绝");
    }

    @Test
    void prodProfile_devDefaultSecret_failsFast() {
        JwtProperties p = props(DEV_DEFAULT, "prod");
        IllegalStateException ex = assertThrows(IllegalStateException.class, p::validate);
        assertTrue(ex.getMessage().contains("开发"), "使用开发占位默认值必须被拒绝");
    }

    @Test
    void prodProfile_validStrongSecret_ok() {
        JwtProperties p = props("0123456789abcdef0123456789abcdef", "prod");
        assertDoesNotThrow(p::validate);
    }

    @Test
    void devProfile_devDefaultSecret_allowed() {
        // 公共开发默认在 dev 继续可用
        JwtProperties p = props(DEV_DEFAULT, "dev");
        assertDoesNotThrow(p::validate);
    }

    @Test
    void prodProfile_failureMessage_doesNotContainSecretValue() {
        // 安全：错误信息不得包含 secret 本身（即使注入非法值也不回显）
        String bad = "0123456789";
        JwtProperties p = props(bad, "prod");
        IllegalStateException ex = assertThrows(IllegalStateException.class, p::validate);
        assertTrue(!ex.getMessage().contains(bad), "校验错误信息不得泄露 secret 值");
    }

    @Test
    void multiProfile_containsProd_failsFast() {
        JwtProperties p = props(DEV_DEFAULT, "common,prod");
        IllegalStateException ex = assertThrows(IllegalStateException.class, p::validate);
        assertTrue(ex.getMessage().contains("JWT_SECRET"), "多 profile 含 prod 同样强制");
    }
}
