package com.bitledger.service.impl;

import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.pojo.Category;
import com.bitledger.pojo.Bill;
import com.bitledger.utils.ServiceException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * AI 调用超时 cancel / 线程拒绝回归测试（第 4 批）
 * <p>通过反射驱动私有 callAi 的最小可测核心：超时时 cancel(true) 中断工作线程并转业务异常；
 * 线程池拒绝（AbortPolicy）转为业务异常而非裸 500。
 */
class AiBillClassifyTimeoutTest {

    private ThreadPoolTaskExecutor executor;

    @AfterEach
    void tearDown() {
        if (executor != null) {
            executor.shutdown();
        }
    }

    private AiBillClassifyServiceImpl newService(ThreadPoolTaskExecutor executor, ChatModel chatModel, long timeoutMs) {
        AiBillClassifyServiceImpl service = new AiBillClassifyServiceImpl();
        inject(service, "aiClassifyExecutor", executor);
        inject(service, "chatModel", chatModel);
        inject(service, "timeoutMs", timeoutMs);
        return service;
    }

    private static void inject(Object target, String field, Object value) {
        try {
            java.lang.reflect.Field f = target.getClass().getDeclaredField(field);
            f.setAccessible(true);
            f.set(target, value);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private String invokeCallAi(AiBillClassifyServiceImpl service) throws Exception {
        Method m = AiBillClassifyServiceImpl.class.getDeclaredMethod("callAi", Long.class, List.class, Map.class);
        m.setAccessible(true);
        Bill bill = new Bill();
        bill.setId(1L);
        bill.setType(1);
        bill.setAmount(new BigDecimal("10.00"));
        bill.setBillTime(LocalDateTime.now());
        List<Bill> bills = new ArrayList<>();
        bills.add(bill);
        Map<Long, Category> categories = new HashMap<>();
        Category c = new Category();
        c.setId(1L);
        c.setType(1);
        c.setName("餐饮");
        categories.put(1L, c);
        return (String) m.invoke(service, 10L, bills, categories);
    }

    @Test
    void callAi_timeout_cancelsTaskAndThrowsBusinessError() throws Exception {
        // AI 卡住超过 timeoutMs：future.get 超时 → cancel(true) 中断工作线程 → 抛 AI_CALL_FAIL 业务异常
        executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(1);
        executor.setQueueCapacity(10);
        executor.setThreadNamePrefix("test-ai-");
        executor.initialize();
        AtomicBoolean interrupted = new AtomicBoolean(false);
        ChatModel chatModel = Mockito.mock(ChatModel.class);
        when(chatModel.call(any(Prompt.class))).thenAnswer(inv -> {
            try {
                Thread.sleep(5000);
            } catch (InterruptedException e) {
                // cancel(true) 已中断工作线程
                interrupted.set(true);
                throw e;
            }
            // 实际因超时中断不会走到此处
            return ChatResponse.builder().build();
        });

        AiBillClassifyServiceImpl service = newService(executor, chatModel, 200L);
        ServiceException e = assertThrows(ServiceException.class, () -> {
            try {
                invokeCallAi(service);
            } catch (java.lang.reflect.InvocationTargetException ite) {
                throw (ServiceException) ite.getCause();
            }
        });
        assertEquals(ErrorCodeConstants.AI_CALL_FAIL.getCode(), e.getCode(), "超时应转为 AI 调用失败业务异常");
        // 等待工作线程被中断（cancel(true) 生效的旁证）
        long deadline = System.currentTimeMillis() + 3000;
        while (!interrupted.get() && System.currentTimeMillis() < deadline) {
            Thread.sleep(50);
        }
        assertTrue(interrupted.get(), "超时后 cancel(true) 应中断仍在执行的 AI 工作线程");
    }

    @Test
    void callAi_rejectedExecution_convertedToBusinessError() throws Exception {
        // 线程池队列满被 AbortPolicy 快速拒绝：转为 AI_CALL_FAIL 业务异常（而非裸 RejectedExecutionException）
        executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(1);
        executor.setQueueCapacity(0);
        executor.setThreadNamePrefix("test-ai-reject-");
        executor.setRejectedExecutionHandler(new java.util.concurrent.ThreadPoolExecutor.AbortPolicy());
        executor.initialize();
        CountDownLatch occupy = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        // 占满唯一工作线程
        executor.submit(() -> {
            occupy.countDown();
            try {
                release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return null;
        });
        assertTrue(occupy.await(2, TimeUnit.SECONDS), "占位任务应启动");
        ChatModel chatModel = Mockito.mock(ChatModel.class);

        AiBillClassifyServiceImpl service = newService(executor, chatModel, 200L);
        ServiceException e = assertThrows(ServiceException.class, () -> {
            try {
                invokeCallAi(service);
            } catch (java.lang.reflect.InvocationTargetException ite) {
                throw (ServiceException) ite.getCause();
            }
        });
        assertEquals(ErrorCodeConstants.AI_CALL_FAIL.getCode(), e.getCode(), "线程拒绝应转为业务异常");
        release.countDown();
    }

    @Test
    void classify_businessErrorFromCallAi_isRethrownNotCountedAsFail() throws Exception {
        // 外层批处理不得吞掉 callAi 转换后的业务异常（线程拒绝/超时/中断均转换为 ServiceException）：
        // 单批抛 ServiceException 时必须原样向上抛，而不是累计 failCount 后返回统计结果
        executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(1);
        executor.setQueueCapacity(10);
        executor.setThreadNamePrefix("test-ai-batch-");
        executor.initialize();

        com.bitledger.mapper.CategoryMapper categoryMapper = Mockito.mock(com.bitledger.mapper.CategoryMapper.class);
        com.bitledger.mapper.BillMapper billMapper = Mockito.mock(com.bitledger.mapper.BillMapper.class);
        com.bitledger.service.LedgerService ledgerService = Mockito.mock(com.bitledger.service.LedgerService.class);
        com.bitledger.service.CategoryKeywordService keywordService =
                Mockito.mock(com.bitledger.service.CategoryKeywordService.class);

        // 兜底分类：支出(id=2,type=1) / 收入(id=3,type=2)；可见分类清单仅这两条
        Category expense = new Category();
        expense.setId(2L);
        expense.setType(1);
        expense.setName("其他支出");
        expense.setParentId(0L);
        expense.setLedgerId(0L);
        Category income = new Category();
        income.setId(3L);
        income.setType(2);
        income.setName("其他收入");
        income.setParentId(0L);
        income.setLedgerId(0L);
        // findFallbackCategory / buildVisibleCategories 均走 selectList
        when(categoryMapper.selectList(Mockito.any(com.baomidou.mybatisplus.core.conditions.Wrapper.class)))
                .thenReturn(new ArrayList<>(java.util.Arrays.asList(expense, income)));

        // 一条仍在兜底分类的待分类支出账单
        Bill bill = new Bill();
        bill.setId(1L);
        bill.setType(1);
        bill.setCategoryId(2L);
        bill.setAmount(new BigDecimal("10.00"));
        bill.setBillTime(LocalDateTime.now());
        when(billMapper.selectList(Mockito.any(com.baomidou.mybatisplus.core.conditions.Wrapper.class)))
                .thenReturn(new ArrayList<>(java.util.Arrays.asList(bill)));

        // 关键词不命中
        when(keywordService.matchByKeyword(Mockito.anyLong(), Mockito.any(), Mockito.any())).thenReturn(null);

        // AI 调用抛业务异常（模拟线程拒绝/超时转换后的 ServiceException）
        ChatModel chatModel = Mockito.mock(ChatModel.class);
        when(chatModel.call(Mockito.any(Prompt.class))).thenThrow(
                com.bitledger.utils.ServiceExceptionUtil.exception(ErrorCodeConstants.AI_CALL_FAIL));

        AiBillClassifyServiceImpl service = new AiBillClassifyServiceImpl();
        inject(service, "aiClassifyExecutor", executor);
        inject(service, "chatModel", chatModel);
        inject(service, "categoryMapper", categoryMapper);
        inject(service, "billMapper", billMapper);
        inject(service, "ledgerService", ledgerService);
        inject(service, "categoryKeywordService", keywordService);
        inject(service, "timeoutMs", 200L);
        inject(service, "aiEnabled", true);
        inject(service, "deepseekApiKey", "sk-test");

        ServiceException e = assertThrows(ServiceException.class,
                () -> service.classify(10L, null));
        assertEquals(ErrorCodeConstants.AI_CALL_FAIL.getCode(), e.getCode(),
                "批处理必须原样抛出业务异常，不得吞掉转为统计失败");
    }
}
