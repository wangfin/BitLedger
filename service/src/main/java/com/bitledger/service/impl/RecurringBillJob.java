package com.bitledger.service.impl;

import com.bitledger.service.RecurringRuleService;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDate;

/**
 * 周期记账定时任务：每天 00:05 扫描命中触发日的规则并生成账单
 */
@Component
@Slf4j
public class RecurringBillJob {

    @Resource
    private RecurringRuleService recurringRuleService;

    /**
     * 每天 00:05 执行；单线程调度池天然防并发，幂等靠 bill 表唯一索引兜底。
     * cron 由属性占位控制（默认保持 0 5 0 * * ? 每天 00:05）；
     * 运维如需安全停用：--bitledger.recurring-job.cron=- 传入 Spring CRON_DISABLED 完全禁用。
     */
    @Scheduled(cron = "${bitledger.recurring-job.cron:0 5 0 * * ?}")
    public void runDaily() {
        try {
            LocalDate today = LocalDate.now();
            recurringRuleService.scanAndGenerate(today);
            log.info("[RecurringBillJob] 每日周期记账扫描完成 date={}", today);
        } catch (Exception e) {
            log.error("[RecurringBillJob] 每日周期记账扫描失败", e);
        }
    }

}