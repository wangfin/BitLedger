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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 验证生产的两个非 secret ENV（BILL_REMARK_REPAIR_ENABLED / BILL_REMARK_REPAIR_MANIFEST_SHA256）
 * 是否真实绑定到 {@link BillRemarkRepairProperties}：使用合成 systemEnvironment + 真实 application.yaml，
 * 仅走 Spring Boot Binder，不创建连接池、不启动应用上下文。
 */
class BillRemarkRepairEnvBindingTest {

    private static final String DIGEST = "418223989011f855cd17b8e75fad7362353cc8a15cac8600c4c20309fb9c6b5a";

    @Test
    void missingEnvKeepsRemarkRepairOffAndManifestEmpty() throws Exception {
        BillRemarkRepairProperties properties = bind(Map.of());
        assertFalse(properties.isEnabled());
        assertEquals("", properties.getManifestSha256());
    }

    @Test
    void enabledEnvBinds() throws Exception {
        BillRemarkRepairProperties properties = bind(Map.of("BILL_REMARK_REPAIR_ENABLED", "true"));
        assertTrue(properties.isEnabled(), "BILL_REMARK_REPAIR_ENABLED 未绑定 enabled");
        assertEquals("", properties.getManifestSha256());
    }

    @Test
    void manifestEnvBinds() throws Exception {
        BillRemarkRepairProperties properties = bind(Map.of("BILL_REMARK_REPAIR_MANIFEST_SHA256", DIGEST));
        assertEquals(DIGEST, properties.getManifestSha256(), "BILL_REMARK_REPAIR_MANIFEST_SHA256 未绑定 manifest-sha256");
        assertFalse(properties.isEnabled());
    }

    @Test
    void bothBindWithoutAffectingBillBatchSwitches() throws Exception {
        StandardEnvironment env = environment(Map.of(
                "BILL_REMARK_REPAIR_ENABLED", "true",
                "BILL_REMARK_REPAIR_MANIFEST_SHA256", DIGEST));
        BillRemarkRepairProperties properties = Binder.get(env)
                .bind("bitledger.bill-remark-repair", Bindable.of(BillRemarkRepairProperties.class))
                .orElseThrow(() -> new IllegalStateException("Missing bound properties"));
        assertTrue(properties.isEnabled());
        assertEquals(DIGEST, properties.getManifestSha256());

        BillBatchProperties billBatch = Binder.get(env)
                .bind("bitledger.bill-batch", Bindable.of(BillBatchProperties.class))
                .orElseThrow(() -> new IllegalStateException("Missing bound properties"));
        assertFalse(billBatch.isEnabled());
        assertFalse(billBatch.isAutonomousEnabled());
        assertFalse(billBatch.isIngressEnabled());
        assertFalse(billBatch.isFastApplyEnabled());
        assertFalse(billBatch.isUnknownTypeExceptionEnabled());
    }

    private static BillRemarkRepairProperties bind(Map<String, Object> environmentVariables) throws Exception {
        return Binder.get(environment(environmentVariables))
                .bind("bitledger.bill-remark-repair", Bindable.of(BillRemarkRepairProperties.class))
                .orElseThrow(() -> new IllegalStateException("Missing bound properties"));
    }

    private static StandardEnvironment environment(Map<String, Object> environmentVariables) throws Exception {
        StandardEnvironment env = new StandardEnvironment();
        env.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        env.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        env.getPropertySources().addFirst(new SystemEnvironmentPropertySource("synthetic-env", environmentVariables));
        List<org.springframework.core.env.PropertySource<?>> loaded = new YamlPropertySourceLoader()
                .load("application", new ClassPathResource("application.yaml"));
        loaded.forEach(env.getPropertySources()::addLast);
        return env;
    }
}
