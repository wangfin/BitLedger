package com.bitledger.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.core.io.ClassPathResource;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 验证文档承诺的两个 ENV（BILL_BATCH_FAST_APPLY_ENABLED / BILL_BATCH_UNKNOWN_TYPE_EXCEPTION_ENABLED）
 * 是否真实绑定到 {@link BillBatchProperties}。使用合成 systemEnvironment + 真实 application.yaml，
 * 仅走 Spring Boot Binder，不创建连接池、不启动应用上下文。
 */
class BillBatchEnvBindingTest {

    @Test
    void missingEnvKeepsBothNewSwitchesOff() throws Exception {
        BillBatchProperties properties = bind(Map.of());
        assertFalse(properties.isFastApplyEnabled());
        assertFalse(properties.isUnknownTypeExceptionEnabled());
        assertFalse(properties.isStructuredEnabled());
    }

    @Test
    void structuredEnvEnablesOnlyStructured() throws Exception {
        BillBatchProperties properties = bind(Map.of("BILL_BATCH_STRUCTURED_ENABLED", "true"));
        assertTrue(properties.isStructuredEnabled(), "BILL_BATCH_STRUCTURED_ENABLED 未绑定 structured-enabled");
        assertFalse(properties.isFastApplyEnabled());
        assertFalse(properties.isAutonomousEnabled());
    }

    @Test
    void prodExampleAlsoBindsStructuredEnv() throws Exception {
        BillBatchProperties properties = bind("application-prod-example.yaml",
                Map.of("BILL_BATCH_STRUCTURED_ENABLED", "true"));
        assertTrue(properties.isStructuredEnabled(), "application-prod-example.yaml 未映射 structured-enabled");
        assertFalse(properties.isFastApplyEnabled());
    }

    @Test
    void fastApplyEnvEnablesOnlyFastApply() throws Exception {
        BillBatchProperties properties = bind(Map.of("BILL_BATCH_FAST_APPLY_ENABLED", "true"));
        assertTrue(properties.isFastApplyEnabled(), "BILL_BATCH_FAST_APPLY_ENABLED 未绑定 fast-apply-enabled");
        assertFalse(properties.isUnknownTypeExceptionEnabled());
    }

    @Test
    void unknownTypeExceptionEnvEnablesOnlyException() throws Exception {
        BillBatchProperties properties = bind(Map.of("BILL_BATCH_UNKNOWN_TYPE_EXCEPTION_ENABLED", "true"));
        assertTrue(properties.isUnknownTypeExceptionEnabled(), "BILL_BATCH_UNKNOWN_TYPE_EXCEPTION_ENABLED 未绑定 unknown-type-exception-enabled");
        assertFalse(properties.isFastApplyEnabled());
    }

    @Test
    void existingSwitchesStillBind() throws Exception {
        BillBatchProperties properties = bind(Map.of(
                "BILL_BATCH_ENABLED", "true",
                "BILL_BATCH_AUTONOMOUS_ENABLED", "true",
                "BILL_BATCH_INGRESS_ENABLED", "true"));
        assertTrue(properties.isEnabled());
        assertTrue(properties.isAutonomousEnabled());
        assertTrue(properties.isIngressEnabled());
    }

    private static BillBatchProperties bind(Map<String, Object> environmentVariables) throws Exception {
        return bind("application.yaml", environmentVariables);
    }

    /**
     * 读写档总闸（bitledger.mcp-write）ENV 绑定：项目历史上出过 ENV 未映射缺陷，必须锁定
     * MCP_WRITE_ENABLED → mcp-write.enabled 在 dev/base 与 prod 示例配置中都真实生效。
     */
    @Test
    void mcpWriteEnvBindsToMcpWriteProperties() throws Exception {
        assertFalse(bindMcpWrite("application.yaml", Map.of()).isEnabled(), "缺省必须为关闭");
        assertTrue(bindMcpWrite("application.yaml", Map.of("MCP_WRITE_ENABLED", "true")).isEnabled(),
                "application.yaml 未映射 MCP_WRITE_ENABLED");
        assertFalse(bindMcpWrite("application.yaml", Map.of("MCP_WRITE_ENABLED", "false")).isEnabled());
        assertTrue(bindMcpWrite("application-prod-example.yaml", Map.of("MCP_WRITE_ENABLED", "true")).isEnabled(),
                "application-prod-example.yaml 未映射 MCP_WRITE_ENABLED");
    }

    private static McpWriteProperties bindMcpWrite(String resource, Map<String, Object> environmentVariables)
            throws Exception {
        StandardEnvironment env = new StandardEnvironment();
        env.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        env.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        env.getPropertySources().addFirst(new SystemEnvironmentPropertySource("synthetic-env", environmentVariables));
        List<org.springframework.core.env.PropertySource<?>> loaded = new YamlPropertySourceLoader()
                .load("application", new ClassPathResource(resource));
        loaded.forEach(env.getPropertySources()::addLast);
        return Binder.get(env).bind("bitledger.mcp-write", Bindable.of(McpWriteProperties.class))
                .orElseThrow(() -> new IllegalStateException("Missing bound mcp-write properties"));
    }


    private static BillBatchProperties bind(String resource, Map<String, Object> environmentVariables) throws Exception {
        StandardEnvironment env = new StandardEnvironment();
        env.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        env.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        env.getPropertySources().addFirst(new SystemEnvironmentPropertySource("synthetic-env", environmentVariables));
        List<org.springframework.core.env.PropertySource<?>> loaded = new YamlPropertySourceLoader()
                .load("application", new ClassPathResource(resource));
        loaded.forEach(env.getPropertySources()::addLast);
        return Binder.get(env).bind("bitledger.bill-batch", Bindable.of(BillBatchProperties.class))
                .orElseThrow(() -> new IllegalStateException("Missing bound properties"));
    }
}
