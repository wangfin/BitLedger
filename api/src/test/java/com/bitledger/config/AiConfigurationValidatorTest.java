package com.bitledger.config;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * AiConfigurationValidator 校验测试
 * <p>验证三态：
 * <ul>
 *   <li>AI 关闭（bitledger.ai.enabled=false，默认）：sentinel/空 key 均允许，普通业务可启动</li>
 *   <li>AI 启用但 key 缺失/为空/仍为 sentinel：启动期 fail-fast（IllegalStateException）</li>
 *   <li>AI 启用且注入真实非空 key：通过</li>
 * </ul>
 * 校验失败信息不得包含 api-key 值（安全，不回显）。
 */
class AiConfigurationValidatorTest {

    private static AiConfigurationValidator validator(boolean enabled, String apiKey) {
        AiConfigurationValidator v = new AiConfigurationValidator();
        setField(v, "aiEnabled", enabled);
        setField(v, "apiKey", apiKey);
        return v;
    }

    private static void setField(AiConfigurationValidator v, String field, Object value) {
        try {
            java.lang.reflect.Field f = AiConfigurationValidator.class.getDeclaredField(field);
            f.setAccessible(true);
            f.set(v, value);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void disabled_placeholderKey_allowed() {
        // 默认关闭 + sentinel 占位 key：必须允许启动（spring-ai bean 可构造但不外呼）
        AiConfigurationValidator v = validator(false, AiConfigurationValidator.DISABLED_PLACEHOLDER);
        assertDoesNotThrow(v::validate);
    }

    @Test
    void disabled_blankKey_allowed() {
        // 关闭 + 空 key：同样允许启动
        AiConfigurationValidator v = validator(false, "");
        assertDoesNotThrow(v::validate);
    }

    @Test
    void disabled_nullKey_allowed() {
        AiConfigurationValidator v = validator(false, null);
        assertDoesNotThrow(v::validate);
    }

    @Test
    void enabled_blankKey_failsFast() {
        AiConfigurationValidator v = validator(true, "");
        IllegalStateException ex = assertThrows(IllegalStateException.class, v::validate);
        assertTrue(ex.getMessage().contains("AI_API_KEY"), "缺失 AI_API_KEY 必须被拒绝");
    }

    @Test
    void enabled_nullKey_failsFast() {
        AiConfigurationValidator v = validator(true, null);
        IllegalStateException ex = assertThrows(IllegalStateException.class, v::validate);
        assertTrue(ex.getMessage().contains("AI_API_KEY"));
    }

    @Test
    void enabled_placeholderKey_failsFast() {
        // 启用但仍为 sentinel：必须拒绝，防止以占位值外呼
        AiConfigurationValidator v = validator(true, AiConfigurationValidator.DISABLED_PLACEHOLDER);
        IllegalStateException ex = assertThrows(IllegalStateException.class, v::validate);
        assertTrue(ex.getMessage().contains("AI_API_KEY"), "sentinel 占位 key 必须被拒绝");
    }

    @Test
    void enabled_whitespaceKey_failsFast() {
        AiConfigurationValidator v = validator(true, "   ");
        IllegalStateException ex = assertThrows(IllegalStateException.class, v::validate);
        assertTrue(ex.getMessage().contains("AI_API_KEY"));
    }

    @Test
    void enabled_realKey_allowed() {
        // 真实非空且非 sentinel：通过（测试值不是真实 key，可公开）
        AiConfigurationValidator v = validator(true, "sk-test-not-a-real-key");
        assertDoesNotThrow(v::validate);
    }

    @Test
    void failureMessage_doesNotContainApiKeyValue() {
        // 安全：启用 + 非法（sentinel）值时校验失败，错误信息不得回显原始 key 值
        AiConfigurationValidator v = validator(true, AiConfigurationValidator.DISABLED_PLACEHOLDER);
        IllegalStateException ex = assertThrows(IllegalStateException.class, v::validate);
        assertTrue(!ex.getMessage().contains(AiConfigurationValidator.DISABLED_PLACEHOLDER),
                "校验错误信息不得泄露 api-key 值");
    }

    @Test
    void disabled_realKey_allowed() {
        // 关闭状态即使注入了真实 key 也允许（服务层入口仍会拒绝调用）
        AiConfigurationValidator v = validator(false, "sk-test-not-a-real-key");
        assertDoesNotThrow(v::validate);
    }
}
