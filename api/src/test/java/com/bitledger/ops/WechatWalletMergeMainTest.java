package com.bitledger.ops;

import com.bitledgerops.WechatWalletMergeMain;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;

import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * 微信钱包合并离线入口的隔离性：显式启动时无 HTTP 服务、无定时任务注解处理器。
 */
class WechatWalletMergeMainTest {

    @Test
    void offlineRunnerStartsWithoutWebServerOrScheduling() {
        try (ConfigurableApplicationContext context = new SpringApplicationBuilder(WechatWalletMergeMain.class)
                .web(WebApplicationType.NONE)
                .profiles("test")
                .properties(
                        "spring.autoconfigure.exclude=com.github.xiaoymin.knife4j.spring.configuration.Knife4jAutoConfiguration",
                        // 本测试只验证离线入口的隔离性，不需要真实库；默认 dev 配置可能指向本机 3306。
                        // 延迟连接池校验，避免无库环境启动即失败（不改变生产/真实 IT 的库校验）。
                        "spring.datasource.dynamic.datasource.master.hikari.initialization-fail-timeout=-1",
                        "spring.datasource.dynamic.datasource.master.hikari.minimum-idle=0")
                .run()) {
            assertFalse(context instanceof WebServerApplicationContext,
                    "ops runner must not start an HTTP server");
            assertFalse(context.containsBean("org.springframework.context.annotation.internalScheduledAnnotationProcessor"),
                    "ops runner must not enable scheduled tasks");
        }
    }
}
