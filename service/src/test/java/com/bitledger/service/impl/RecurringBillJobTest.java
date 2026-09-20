package com.bitledger.service.impl;

import org.junit.jupiter.api.Test;
import org.springframework.scheduling.annotation.Scheduled;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * RecurringBillJob 调度配置回归测试
 * <p>验证：cron 必须由 Spring 属性占位 ${bitledger.recurring-job.cron} 控制（可外部覆盖/CRON_DISABLED 停用），
 * 且缺省值保持原计划每天 00:05（"0 5 0 * * ?"），防止硬编码回退。
 */
class RecurringBillJobTest {

    private static final String CRON_PLACEHOLDER_DEFAULT = "${bitledger.recurring-job.cron:0 5 0 * * ?}";
    private static final String ORIGINAL_CRON = "0 5 0 * * ?";

    private static Scheduled scheduledOnRunDaily() throws Exception {
        Method m = RecurringBillJob.class.getMethod("runDaily");
        Scheduled annotation = m.getAnnotation(Scheduled.class);
        assertNotNull(annotation, "runDaily 必须标注 @Scheduled");
        return annotation;
    }

    @Test
    void runDaily_cronUsesPropertyPlaceholderWithOriginalDefault() throws Exception {
        Scheduled annotation = scheduledOnRunDaily();
        String cron = annotation.cron();
        assertFalse(cron.isEmpty(), "cron 不能为空");
        assertEquals(CRON_PLACEHOLDER_DEFAULT, cron,
                "cron 必须为可配置占位且缺省保持每天 00:05");
    }

    @Test
    void runDaily_cronPlaceholderAllowsSpringCronDisabled() throws Exception {
        Scheduled annotation = scheduledOnRunDaily();
        String cron = annotation.cron();
        assertTrue(cron.startsWith("${bitledger.recurring-job.cron:"),
                "cron 必须可被外部属性覆盖");
        assertTrue(cron.contains(":" + ORIGINAL_CRON + "}"),
                "占位缺省值必须与原计划一致");
        // 说明性断言：Spring 官方约定 CRON_DISABLED 即 "-"，传入该值即可完全停用
        assertEquals("-", Scheduled.CRON_DISABLED);
    }
}
