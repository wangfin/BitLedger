package com.bitledger.config;

import com.baomidou.dynamic.datasource.creator.DataSourceProperty;
import com.baomidou.dynamic.datasource.creator.hikaricp.HikariCpConfig;
import com.baomidou.dynamic.datasource.spring.boot.autoconfigure.DynamicDataSourceProperties;
import com.baomidou.dynamic.datasource.toolkit.ConfigMergeCreator;
import com.zaxxer.hikari.HikariConfig;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.web.ServerProperties;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.ByteArrayResource;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** 本地候选低内存配置的真实属性绑定与优先级测试，不创建连接池或启动应用上下文。 */
class LowMemoryBindingTest {
    private static final String GLOBAL = "spring.datasource.dynamic.hikari.";
    private static final String MASTER = "spring.datasource.dynamic.datasource.master.hikari.";

    @Test
    void lowMemoryYamlBindsTomcatAndMapsMasterHikariConfig() throws Exception {
        ConfigurableEnvironment env = environmentWithProfile();
        ServerProperties server = Binder.get(env).bind("server", ServerProperties.class).orElseThrow(() -> new IllegalStateException("Missing bound properties"));
        assertEquals(2, server.getTomcat().getThreads().getMinSpare());
        assertEquals(32, server.getTomcat().getThreads().getMax());

        DynamicDataSourceProperties properties = Binder.get(env)
                .bind("spring.datasource.dynamic", DynamicDataSourceProperties.class).orElseThrow(() -> new IllegalStateException("Missing bound properties"));
        DataSourceProperty master = properties.getDatasource().get("master");
        HikariConfig mapped = mapHikari(properties.getHikari(), master.getHikari());
        assertEquals(1, mapped.getMinimumIdle());
        assertEquals(4, mapped.getMaximumPoolSize());
    }

    @Test
    void profileOverlayChangesMasterButLeavesGlobalConfigUntouched() throws Exception {
        ConfigurableEnvironment env = overlay(true, null);
        DynamicDataSourceProperties props = Binder.get(env).bind("spring.datasource.dynamic", DynamicDataSourceProperties.class).orElseThrow(() -> new IllegalStateException("Missing bound properties"));
        HikariConfig global = mapHikari(props.getHikari(), new HikariCpConfig());
        assertEquals(10, global.getMaximumPoolSize());
        assertEquals(5, global.getMinimumIdle());
        HikariConfig master = mapHikari(props.getHikari(), props.getDatasource().get("master").getHikari());
        assertEquals(1, master.getMinimumIdle());
        assertEquals(4, master.getMaximumPoolSize());
    }

    @Test
    void noProfileLeavesBaseValuesAndHigherPriorityNumericOverrideWins() throws Exception {
        ConfigurableEnvironment base = overlay(false, null);
        DynamicDataSourceProperties baseProps = Binder.get(base).bind("spring.datasource.dynamic", DynamicDataSourceProperties.class).orElseThrow(() -> new IllegalStateException("Missing bound properties"));
        HikariConfig baseGlobal = mapHikari(baseProps.getHikari(), new HikariCpConfig());
        assertEquals(10, baseGlobal.getMaximumPoolSize());
        assertEquals(5, baseGlobal.getMinimumIdle());
        HikariConfig baseMaster = mapHikari(baseProps.getHikari(), baseProps.getDatasource().get("master").getHikari());
        assertEquals(2, baseMaster.getMinimumIdle());
        assertEquals(8, baseMaster.getMaximumPoolSize());

        ConfigurableEnvironment overridden = overlay(true, 6);
        DynamicDataSourceProperties props = Binder.get(overridden).bind("spring.datasource.dynamic", DynamicDataSourceProperties.class).orElseThrow(() -> new IllegalStateException("Missing bound properties"));
        HikariConfig effective = mapHikari(props.getHikari(), props.getDatasource().get("master").getHikari());
        assertEquals(6, effective.getMaximumPoolSize());
        assertEquals(1, effective.getMinimumIdle());
    }

    private static StandardEnvironment numericEnvironment() {
        StandardEnvironment env = new StandardEnvironment();
        env.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        env.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        return env;
    }

    private static ConfigurableEnvironment environmentWithProfile() throws Exception {
        StandardEnvironment env = numericEnvironment();
        List<org.springframework.core.env.PropertySource<?>> loaded = new YamlPropertySourceLoader()
                .load("low-memory", new ClassPathResource("application-low-memory.yaml"));
        env.getPropertySources().addFirst(loaded.get(0));
        return env;
    }

    private static ConfigurableEnvironment overlay(boolean includeProfile, Integer higherPriorityMaximum) throws Exception {
        StandardEnvironment env = numericEnvironment();
        env.getPropertySources().addFirst(new MapPropertySource("synthetic-base", Map.of(
                GLOBAL + "min-idle", 5, GLOBAL + "max-pool-size", 10,
                MASTER + "minimum-idle", 2, MASTER + "maximum-pool-size", 8)));
        if (includeProfile) {
            List<org.springframework.core.env.PropertySource<?>> profile = new YamlPropertySourceLoader()
                    .load("low-memory", new ClassPathResource("application-low-memory.yaml"));
            env.getPropertySources().addFirst(profile.get(0));
        }
        if (higherPriorityMaximum != null) {
            env.getPropertySources().addFirst(new MapPropertySource("higher-priority-override",
                    Map.of(MASTER + "maximum-pool-size", higherPriorityMaximum)));
        }
        return env;
    }

    @SuppressWarnings("unchecked")
    private static HikariConfig mapHikari(HikariCpConfig global, HikariCpConfig local) throws Exception {
        // 4.3.1 仅在 creator 内暴露配置合并器；直接调用该实际映射逻辑，但不调用 createDataSource。
        Field field = com.baomidou.dynamic.datasource.creator.hikaricp.HikariDataSourceCreator.class
                .getDeclaredField("MERGE_CREATOR");
        field.setAccessible(true);
        ConfigMergeCreator<HikariCpConfig, HikariConfig> mapper =
                (ConfigMergeCreator<HikariCpConfig, HikariConfig>) field.get(null);
        return mapper.create(global, local);
    }
}
