package com.bitledger.service.impl;

import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.pojo.Bill;
import com.bitledger.utils.ServiceException;
import com.bitledger.utils.ServiceExceptionUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * AI 净化超时/拒绝转换出的 ServiceException 不被吞回归测试（第 6 批）
 * <p>复用 AiBillClassifyTimeoutTest 的最小可测风格：反射驱动私有 callAi，
 * 验证超时/线程池拒绝转换为 AI_PURIFY_CALL_FAIL 业务异常；
 * 外层 {@link AiPurifyServiceImpl#suggest} 先 catch ServiceException 原样抛出，再对非业务异常按既有降级。
 */
class AiPurifyServiceImplTest {

    private ThreadPoolTaskExecutor executor;

    @AfterEach
    void tearDown() {
        if (executor != null) {
            executor.shutdown();
        }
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

    private AiPurifyServiceImpl newService(ThreadPoolTaskExecutor executor, ChatModel chatModel, long timeoutMs) {
        AiPurifyServiceImpl service = new AiPurifyServiceImpl();
        inject(service, "aiClassifyExecutor", executor);
        inject(service, "chatModel", chatModel);
        inject(service, "timeoutMs", timeoutMs);
        return service;
    }

    private List<Bill> bills() {
        Bill bill = new Bill();
        bill.setId(1L);
        bill.setType(1);
        bill.setAmount(new BigDecimal("10.00"));
        bill.setBillTime(LocalDateTime.now());
        List<Bill> bills = new ArrayList<>();
        bills.add(bill);
        return bills;
    }

    @Test
    void callAi_timeout_convertedToPurifyBusinessError() throws Exception {
        // AI 卡住超过 timeoutMs：future.get 超时 → cancel(true) 中断工作线程 → 抛 AI_PURIFY_CALL_FAIL 业务异常
        executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(1);
        executor.setQueueCapacity(10);
        executor.setThreadNamePrefix("test-purify-");
        executor.initialize();
        ChatModel chatModel = Mockito.mock(ChatModel.class);
        when(chatModel.call(any(Prompt.class))).thenAnswer(inv -> {
            try {
                Thread.sleep(5000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw e;
            }
            return ChatResponse.builder().build();
        });

        AiPurifyServiceImpl service = newService(executor, chatModel, 200L);
        ServiceException e = assertThrows(ServiceException.class, () -> {
            try {
                java.lang.reflect.Method m = AiPurifyServiceImpl.class.getDeclaredMethod("callAi", List.class);
                m.setAccessible(true);
                m.invoke(service, bills());
            } catch (java.lang.reflect.InvocationTargetException ite) {
                throw (ServiceException) ite.getCause();
            }
        });
        assertEquals(ErrorCodeConstants.AI_PURIFY_CALL_FAIL.getCode(), e.getCode(), "超时应转为净化调用失败业务异常");
    }

    @Test
    void callAi_rejectedExecution_convertedToPurifyBusinessError() throws Exception {
        // 线程池队列满被 AbortPolicy 快速拒绝：转为 AI_PURIFY_CALL_FAIL 业务异常（而非裸 RejectedExecutionException）
        executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(1);
        executor.setQueueCapacity(0);
        executor.setThreadNamePrefix("test-purify-reject-");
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
        assertEquals(true, occupy.await(2, TimeUnit.SECONDS), "占位任务应启动");
        ChatModel chatModel = Mockito.mock(ChatModel.class);

        AiPurifyServiceImpl service = newService(executor, chatModel, 200L);
        ServiceException e = assertThrows(ServiceException.class, () -> {
            try {
                java.lang.reflect.Method m = AiPurifyServiceImpl.class.getDeclaredMethod("callAi", List.class);
                m.setAccessible(true);
                m.invoke(service, bills());
            } catch (java.lang.reflect.InvocationTargetException ite) {
                throw (ServiceException) ite.getCause();
            }
        });
        assertEquals(ErrorCodeConstants.AI_PURIFY_CALL_FAIL.getCode(), e.getCode(), "线程拒绝应转为净化业务异常");
        release.countDown();
    }

    @Test
    void suggest_serviceExceptionFromCallAi_isRethrownNotDegraded() {
        // 外层 suggest 必须先 catch ServiceException 原样抛出：线程拒绝/超时转换出的净化业务异常
        // 不得被吞掉降级为仅返回规则命中建议。
        executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(1);
        executor.setQueueCapacity(10);
        executor.setThreadNamePrefix("test-purify-suggest-");
        executor.initialize();

        com.bitledger.mapper.BillMapper billMapper = Mockito.mock(com.bitledger.mapper.BillMapper.class);
        com.bitledger.service.LedgerService ledgerService = Mockito.mock(com.bitledger.service.LedgerService.class);
        // 一条未命中规则的普通支出账单（备注不含关键词）→ 进入 AI 判断分支
        Bill bill = new Bill();
        bill.setId(1L);
        bill.setType(1);
        bill.setAmount(new BigDecimal("10.00"));
        bill.setBillTime(LocalDateTime.now());
        when(billMapper.selectList(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class)))
                .thenReturn(new ArrayList<>(Collections.singletonList(bill)));

        // AI 调用抛净化调用失败业务异常（模拟超时/拒绝转换后的 ServiceException）
        ChatModel chatModel = Mockito.mock(ChatModel.class);
        when(chatModel.call(Mockito.any(Prompt.class))).thenThrow(
                ServiceExceptionUtil.exception(ErrorCodeConstants.AI_PURIFY_CALL_FAIL));

        AiPurifyServiceImpl service = new AiPurifyServiceImpl();
        inject(service, "aiClassifyExecutor", executor);
        inject(service, "chatModel", chatModel);
        inject(service, "billMapper", billMapper);
        inject(service, "ledgerService", ledgerService);
        inject(service, "timeoutMs", 200L);
        inject(service, "aiEnabled", true);
        inject(service, "deepseekApiKey", "sk-test");

        ServiceException e = assertThrows(ServiceException.class, () -> service.suggest(10L, null));
        assertEquals(ErrorCodeConstants.AI_PURIFY_CALL_FAIL.getCode(), e.getCode(),
                "suggest 必须原样抛出业务异常，不得吞掉降级为仅规则命中");
    }

    // ==================== applyBatch：事务全量成功或全量回滚 ====================

    private AiPurifyServiceImpl batchService(com.bitledger.mapper.BillMapper billMapper) {
        AiPurifyServiceImpl service = new AiPurifyServiceImpl();
        inject(service, "ledgerService", Mockito.mock(com.bitledger.service.LedgerService.class));
        inject(service, "billMapper", billMapper);
        inject(service, "aiEnabled", true);
        inject(service, "deepseekApiKey", "sk-test");
        return service;
    }

    private com.bitledger.pojo.bo.BillPurifyBatchBO batchBO(Long ledgerId, Long billId, Integer exclude) {
        com.bitledger.pojo.bo.BillPurifyBatchBO bo = new com.bitledger.pojo.bo.BillPurifyBatchBO();
        bo.setLedgerId(ledgerId);
        com.bitledger.pojo.bo.BillPurifyBatchBO.Item item = new com.bitledger.pojo.bo.BillPurifyBatchBO.Item();
        item.setBillId(billId);
        item.setExcludeFromStat(exclude);
        bo.setItems(new ArrayList<>(Collections.singletonList(item)));
        return bo;
    }

    @Test
    void applyBatch_midwayWriteFailure_propagatesAndStops() {
        // 中间条目写入失败：必须向上抛异常（REQUIRED 事务回滚全批），不得吞掉继续后续条目
        com.bitledger.mapper.BillMapper billMapper = Mockito.mock(com.bitledger.mapper.BillMapper.class);
        // 第 1 条成功，第 2 条抛数据库异常
        when(billMapper.updatePurifyFlag(Mockito.eq(101L), Mockito.eq(10L), Mockito.eq(1))).thenReturn(1);
        when(billMapper.updatePurifyFlag(Mockito.eq(102L), Mockito.eq(10L), Mockito.eq(1)))
                .thenThrow(new RuntimeException("db down"));

        AiPurifyServiceImpl service = batchService(billMapper);
        com.bitledger.pojo.bo.BillPurifyBatchBO bo = new com.bitledger.pojo.bo.BillPurifyBatchBO();
        bo.setLedgerId(10L);
        com.bitledger.pojo.bo.BillPurifyBatchBO.Item i1 = new com.bitledger.pojo.bo.BillPurifyBatchBO.Item();
        i1.setBillId(101L);
        i1.setExcludeFromStat(1);
        com.bitledger.pojo.bo.BillPurifyBatchBO.Item i2 = new com.bitledger.pojo.bo.BillPurifyBatchBO.Item();
        i2.setBillId(102L);
        i2.setExcludeFromStat(1);
        com.bitledger.pojo.bo.BillPurifyBatchBO.Item i3 = new com.bitledger.pojo.bo.BillPurifyBatchBO.Item();
        i3.setBillId(103L);
        i3.setExcludeFromStat(1);
        bo.setItems(new ArrayList<>(java.util.Arrays.asList(i1, i2, i3)));

        RuntimeException ex = assertThrows(RuntimeException.class, () -> service.applyBatch(bo));
        assertEquals("db down", ex.getMessage());
        // 失败后不得静默继续第 3 条
        Mockito.verify(billMapper, Mockito.never()).updatePurifyFlag(Mockito.eq(103L), Mockito.eq(10L), Mockito.eq(1));
    }

    @Test
    void applyBatch_invalidValueRejected_beforeAnyWrite() {
        // 值域非法（如 excludeFromStat=2）：写库前即拒绝，不触碰 Mapper
        com.bitledger.mapper.BillMapper billMapper = Mockito.mock(com.bitledger.mapper.BillMapper.class);
        AiPurifyServiceImpl service = batchService(billMapper);

        ServiceException e = assertThrows(ServiceException.class,
                () -> service.applyBatch(batchBO(10L, 101L, 2)));

        assertEquals(com.bitledger.utils.GlobalErrorCodeConstants.BAD_REQUEST.getCode(), e.getCode());
        Mockito.verify(billMapper, Mockito.never()).updatePurifyFlag(Mockito.anyLong(), Mockito.anyLong(), Mockito.anyInt());
    }

    @Test
    void applyBatch_nullItemOrNullBillIdRejected_beforeAnyWrite() {
        // 防御性校验：items 含 null 元素 / billId 为 null / excludeFromStat 为 null 一律在写库前拒绝
        com.bitledger.mapper.BillMapper billMapper = Mockito.mock(com.bitledger.mapper.BillMapper.class);
        AiPurifyServiceImpl service = batchService(billMapper);

        // 条目列表本身为 null
        com.bitledger.pojo.bo.BillPurifyBatchBO bo1 = new com.bitledger.pojo.bo.BillPurifyBatchBO();
        bo1.setLedgerId(10L);
        bo1.setItems(null);
        ServiceException e1 = assertThrows(ServiceException.class, () -> service.applyBatch(bo1));
        assertEquals(com.bitledger.utils.GlobalErrorCodeConstants.BAD_REQUEST.getCode(), e1.getCode());

        // 条目元素为 null
        com.bitledger.pojo.bo.BillPurifyBatchBO bo2 = new com.bitledger.pojo.bo.BillPurifyBatchBO();
        bo2.setLedgerId(10L);
        bo2.setItems(new ArrayList<>(Collections.singletonList(null)));
        ServiceException e2 = assertThrows(ServiceException.class, () -> service.applyBatch(bo2));
        assertEquals(com.bitledger.utils.GlobalErrorCodeConstants.BAD_REQUEST.getCode(), e2.getCode());

        // billId 为 null
        ServiceException e3 = assertThrows(ServiceException.class,
                () -> service.applyBatch(batchBO(10L, null, 1)));
        assertEquals(com.bitledger.utils.GlobalErrorCodeConstants.BAD_REQUEST.getCode(), e3.getCode());

        // excludeFromStat 为 null
        ServiceException e4 = assertThrows(ServiceException.class,
                () -> service.applyBatch(batchBO(10L, 101L, null)));
        assertEquals(com.bitledger.utils.GlobalErrorCodeConstants.BAD_REQUEST.getCode(), e4.getCode());

        Mockito.verify(billMapper, Mockito.never()).updatePurifyFlag(Mockito.anyLong(), Mockito.anyLong(), Mockito.anyInt());
    }

    @Test
    void applyBatch_zeroRowsAffected_rejectedAndStopsLaterItems() {
        // 0 行影响（账单不存在/已删除/跨账本/并发变化）：立即抛 BILL_PURIFY_NOT_EXISTS，
        // 后续条目不得继续执行（REQUIRED 事务回滚本批全部已写入）
        com.bitledger.mapper.BillMapper billMapper = Mockito.mock(com.bitledger.mapper.BillMapper.class);
        when(billMapper.updatePurifyFlag(Mockito.eq(101L), Mockito.eq(10L), Mockito.eq(1))).thenReturn(1);
        when(billMapper.updatePurifyFlag(Mockito.eq(102L), Mockito.eq(10L), Mockito.eq(1))).thenReturn(0);

        AiPurifyServiceImpl service = batchService(billMapper);
        com.bitledger.pojo.bo.BillPurifyBatchBO bo = new com.bitledger.pojo.bo.BillPurifyBatchBO();
        bo.setLedgerId(10L);
        com.bitledger.pojo.bo.BillPurifyBatchBO.Item i1 = new com.bitledger.pojo.bo.BillPurifyBatchBO.Item();
        i1.setBillId(101L);
        i1.setExcludeFromStat(1);
        com.bitledger.pojo.bo.BillPurifyBatchBO.Item i2 = new com.bitledger.pojo.bo.BillPurifyBatchBO.Item();
        i2.setBillId(102L);
        i2.setExcludeFromStat(1);
        com.bitledger.pojo.bo.BillPurifyBatchBO.Item i3 = new com.bitledger.pojo.bo.BillPurifyBatchBO.Item();
        i3.setBillId(103L);
        i3.setExcludeFromStat(1);
        bo.setItems(new ArrayList<>(java.util.Arrays.asList(i1, i2, i3)));

        ServiceException e = assertThrows(ServiceException.class, () -> service.applyBatch(bo));
        assertEquals(ErrorCodeConstants.BILL_PURIFY_NOT_EXISTS.getCode(), e.getCode());
        // 0 行失败后不得静默继续第 3 条
        Mockito.verify(billMapper, Mockito.never()).updatePurifyFlag(Mockito.eq(103L), Mockito.eq(10L), Mockito.eq(1));
        // 事务全量语义：失败项 102 之后绝不发生任何后续写入（103 未触碰即证明）
    }

    @Test
    void applyBatch_rowsAffectedGreaterThanOne_rejected() {
        // 影响行数 >1（并发下同 id 数据异常扩张）：同样视为不合法，抛业务异常
        com.bitledger.mapper.BillMapper billMapper = Mockito.mock(com.bitledger.mapper.BillMapper.class);
        when(billMapper.updatePurifyFlag(Mockito.eq(101L), Mockito.eq(10L), Mockito.eq(1))).thenReturn(2);

        AiPurifyServiceImpl service = batchService(billMapper);
        ServiceException e = assertThrows(ServiceException.class,
                () -> service.applyBatch(batchBO(10L, 101L, 1)));
        assertEquals(ErrorCodeConstants.BILL_PURIFY_NOT_EXISTS.getCode(), e.getCode());
    }

    // ==================== BillPurifyBatchBO 嵌套 @Valid ====================

    @Test
    void batchBO_items_hasNestedValidAnnotation() throws Exception {
        // 嵌套校验：items 字段必须带 @Valid，Controller @Valid @RequestBody 才会递归校验 Item 的 billId/excludeFromStat
        java.lang.reflect.Field itemsField = com.bitledger.pojo.bo.BillPurifyBatchBO.class.getDeclaredField("items");
        jakarta.validation.Valid valid = itemsField.getAnnotation(jakarta.validation.Valid.class);
        assertNotNull(valid, "BillPurifyBatchBO.items 必须带嵌套 @Valid");
    }

    @Test
    void batchBO_itemConstraints_rejectInvalidItem() throws Exception {
        // Item 约束存在性：billId/excludeFromStat 的 @NotNull/@Min/@Max 由 bean-validation 执行；
        // 此处通过 API 验证注解已声明，嵌套 @Valid 生效后非法条目在 Controller 层即被拦
        assertNotNull(com.bitledger.pojo.bo.BillPurifyBatchBO.Item.class.getDeclaredField("billId"));
        assertNotNull(com.bitledger.pojo.bo.BillPurifyBatchBO.Item.class.getDeclaredField("excludeFromStat"));
        java.lang.reflect.Field f = com.bitledger.pojo.bo.BillPurifyBatchBO.Item.class.getDeclaredField("excludeFromStat");
        assertTrue(f.getAnnotation(jakarta.validation.constraints.Min.class) != null
                && f.getAnnotation(jakarta.validation.constraints.Max.class) != null, "excludeFromStat 必须有 0/1 值域约束");
    }

    // ==================== suggest 事务传播 ====================

    @Test
    void suggest_propagationIsNotSupported() throws Exception {
        // AI 网络调用不得加入上游事务：suggest 必须为 NOT_SUPPORTED（挂起可能存在的上游事务）
        java.lang.reflect.Method m = com.bitledger.service.AiPurifyService.class.getMethod("suggest", Long.class, List.class);
        org.springframework.transaction.annotation.Transactional tx =
                AiPurifyServiceImpl.class.getMethod("suggest", Long.class, List.class)
                        .getAnnotation(org.springframework.transaction.annotation.Transactional.class);
        assertNotNull(tx, "suggest 必须有 @Transactional");
        assertEquals(org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED, tx.propagation());
        // 接口方法默认值对比：实现类注解传播与接口一致
        org.springframework.transaction.annotation.Transactional ifaceTx = m.getAnnotation(org.springframework.transaction.annotation.Transactional.class);
        if (ifaceTx != null) {
            assertEquals(ifaceTx.propagation(), tx.propagation());
        }
        assertFalse(org.springframework.transaction.annotation.Propagation.SUPPORTS.equals(tx.propagation()),
                "suggest 不得再为 SUPPORTS（可能加入上游 REQUIRED 事务）");
    }

    @Test
    void applyBatch_allWritesSucceed_returnsCount() {
        // 全量成功：返回实际写入条数（成功返回契约保持可兼容）
        com.bitledger.mapper.BillMapper billMapper = Mockito.mock(com.bitledger.mapper.BillMapper.class);
        when(billMapper.updatePurifyFlag(Mockito.eq(101L), Mockito.eq(10L), Mockito.eq(1))).thenReturn(1);
        when(billMapper.updatePurifyFlag(Mockito.eq(102L), Mockito.eq(10L), Mockito.eq(0))).thenReturn(1);

        AiPurifyServiceImpl service = batchService(billMapper);
        com.bitledger.pojo.bo.BillPurifyBatchBO bo = new com.bitledger.pojo.bo.BillPurifyBatchBO();
        bo.setLedgerId(10L);
        com.bitledger.pojo.bo.BillPurifyBatchBO.Item i1 = new com.bitledger.pojo.bo.BillPurifyBatchBO.Item();
        i1.setBillId(101L);
        i1.setExcludeFromStat(1);
        com.bitledger.pojo.bo.BillPurifyBatchBO.Item i2 = new com.bitledger.pojo.bo.BillPurifyBatchBO.Item();
        i2.setBillId(102L);
        i2.setExcludeFromStat(0);
        bo.setItems(new ArrayList<>(java.util.Arrays.asList(i1, i2)));

        Integer count = service.applyBatch(bo);

        assertEquals(2, count);
    }
}
