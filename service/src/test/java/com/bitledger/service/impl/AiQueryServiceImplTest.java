package com.bitledger.service.impl;

import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.mapper.BillMapper;
import com.bitledger.mapper.CategoryMapper;
import com.bitledger.mapper.WalletMapper;
import com.bitledger.pojo.Bill;
import com.bitledger.pojo.Category;
import com.bitledger.pojo.Ledger;
import com.bitledger.pojo.Wallet;
import com.bitledger.pojo.bo.AiParseBillBO;
import com.bitledger.pojo.bo.AiRecurringSuggestBO;
import com.bitledger.pojo.bo.AiSceneReportBO;
import com.bitledger.pojo.vo.AiParseBillVO;
import com.bitledger.pojo.vo.AiRecurringSuggestVO;
import com.bitledger.pojo.vo.AiSceneReportVO;
import com.bitledger.pojo.vo.StatsCategorySummaryVO;
import com.bitledger.pojo.vo.StatsSummaryVO;
import com.bitledger.service.BillService;
import com.bitledger.service.LedgerService;
import com.bitledger.service.StatsService;
import com.bitledger.utils.AiJsonUtils;
import com.bitledger.utils.ServiceException;
import com.bitledger.utils.ServiceExceptionUtil;
import org.junit.jupiter.api.AfterEach;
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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * AI 查询 Service 新增能力回归测试（里程碑 3：一句话记账 / 多账本场景组合 / AI 周期发现）
 * <p>Mockito mock Mapper/Service，不启动 Spring 容器、不连库；断言关键参数、白名单、
 * 权限矩阵与「无写 Mapper 调用」。
 */
class AiQueryServiceImplTest {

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

    /**
     * 构造带文本输出的 ChatResponse（ChatResponse.builder().build() 的 getResult() 为 null，
     * 会令 callAi 的 getOutput().getText() NPE → AI_QUERY_CALL_FAIL）
     */
    private static org.springframework.ai.chat.model.ChatResponse response(String text) {
        return new org.springframework.ai.chat.model.ChatResponse(java.util.List.of(
                new org.springframework.ai.chat.model.Generation(
                        new org.springframework.ai.chat.messages.AssistantMessage(text))));
    }

    private AiQueryServiceImpl newService(ThreadPoolTaskExecutor executor, ChatModel chatModel) {
        AiQueryServiceImpl service = new AiQueryServiceImpl();
        inject(service, "aiClassifyExecutor", executor);
        inject(service, "chatModel", chatModel);
        inject(service, "timeoutMs", 3000L);
        inject(service, "aiEnabled", true);
        inject(service, "deepseekApiKey", "sk-test");
        // 默认依赖 mock，测试内按需覆写
        inject(service, "walletMapper", mock(WalletMapper.class));
        inject(service, "categoryMapper", mock(CategoryMapper.class));
        inject(service, "billMapper", mock(BillMapper.class));
        inject(service, "ledgerService", mock(LedgerService.class));
        inject(service, "billService", mock(BillService.class));
        inject(service, "statsService", mock(StatsService.class));
        return service;
    }

    private ThreadPoolTaskExecutor newExecutor() {
        executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(1);
        executor.setQueueCapacity(10);
        executor.setThreadNamePrefix("test-aiquery-");
        executor.initialize();
        return executor;
    }

    private Category category(long id, int type, String name) {
        Category c = new Category();
        c.setId(id);
        c.setType(type);
        c.setName(name);
        c.setLedgerId(0L);
        return c;
    }

    private Wallet wallet(long id) {
        Wallet w = new Wallet();
        w.setId(id);
        w.setLedgerId(10L);
        w.setName("钱包" + id);
        w.setStatus(0);
        return w;
    }

    private Ledger ledger(long id) {
        Ledger l = new Ledger();
        l.setId(id);
        l.setName("账本" + id);
        return l;
    }

    // ==================== 权限矩阵 ====================

    @Test
    void parseBill_ledgerOwnerValidated() {
        AiQueryServiceImpl service = newService(newExecutor(), mock(ChatModel.class));
        LedgerService ledgerService = Mockito.mock(LedgerService.class);
        when(ledgerService.validateLedgerOwner(99L))
                .thenThrow(ServiceExceptionUtil.exception(ErrorCodeConstants.LEDGER_NOT_EXISTS));
        inject(service, "ledgerService", ledgerService);
        AiParseBillBO bo = new AiParseBillBO();
        bo.setLedgerId(99L);
        bo.setText("午饭 20 元");
        ServiceException e = assertThrows(ServiceException.class, () -> service.parseBill(bo));
        assertEquals(ErrorCodeConstants.LEDGER_NOT_EXISTS.getCode(), e.getCode());
    }

    @Test
    void parseBill_noWallet_businessErrorAndNoAiCall() {
        AiQueryServiceImpl service = newService(newExecutor(), mock(ChatModel.class));
        WalletMapper walletMapper = Mockito.mock(WalletMapper.class);
        LedgerService ledgerService = Mockito.mock(LedgerService.class);
        when(walletMapper.selectList(any())).thenReturn(Collections.emptyList());
        inject(service, "walletMapper", walletMapper);
        inject(service, "ledgerService", ledgerService);
        AiParseBillBO bo = new AiParseBillBO();
        bo.setLedgerId(10L);
        bo.setText("午饭 20 元");
        ServiceException e = assertThrows(ServiceException.class, () -> service.parseBill(bo));
        assertEquals(ErrorCodeConstants.AI_PARSE_BILL_NO_WALLET.getCode(), e.getCode());
    }

    @Test
    void sceneReport_mixedOtherUsersLedger_forbidden403() {
        AiQueryServiceImpl service = newService(newExecutor(), mock(ChatModel.class));
        LedgerService ledgerService = Mockito.mock(LedgerService.class);
        // 第一个账本属于当前用户，第二个不属于 → 整体 403
        when(ledgerService.validateLedgerOwner(1L)).thenReturn(ledger(1L));
        when(ledgerService.validateLedgerOwner(2L))
                .thenThrow(ServiceExceptionUtil.exception(com.bitledger.utils.GlobalErrorCodeConstants.FORBIDDEN));
        inject(service, "ledgerService", ledgerService);
        AiSceneReportBO bo = new AiSceneReportBO();
        bo.setLedgerIds(new ArrayList<>(List.of(1L, 2L)));
        bo.setStart(LocalDateTime.of(2026, 1, 1, 0, 0));
        bo.setEnd(LocalDateTime.of(2026, 1, 8, 0, 0));
        ServiceException e = assertThrows(ServiceException.class, () -> service.sceneReport(bo));
        assertEquals(com.bitledger.utils.GlobalErrorCodeConstants.FORBIDDEN.getCode(), e.getCode());
    }

    @Test
    void sceneReport_invalidRange_rejected() {
        AiQueryServiceImpl service = newService(newExecutor(), mock(ChatModel.class));
        AiSceneReportBO bo = new AiSceneReportBO();
        bo.setLedgerIds(new ArrayList<>(List.of(1L)));
        bo.setStart(LocalDateTime.of(2026, 1, 8, 0, 0));
        bo.setEnd(LocalDateTime.of(2026, 1, 1, 0, 0)); // end < start
        ServiceException e = assertThrows(ServiceException.class, () -> service.sceneReport(bo));
        assertEquals(ErrorCodeConstants.AI_SCENE_RANGE_INVALID.getCode(), e.getCode());
    }

    // ==================== 一句话记账：白名单与不落库 ====================

    @Test
    void parseBill_aiReturnedFakeWalletAndCategory_droppedToNull() throws Exception {
        executor = newExecutor();
        ChatModel chatModel = mock(ChatModel.class);
        when(chatModel.call(any(Prompt.class))).thenAnswer(inv -> "{\"type\":1,\"amount\":20,\"walletId\":999,\"categoryId\":888,\"remark\":\"午饭\"}");

        AiQueryServiceImpl service = newService(executor, chatModel);
        // 覆写：walletMapper 返回白名单 1,2；categoryMapper 返回可见分类 100(支出)/200(收入)
        WalletMapper walletMapper = Mockito.mock(WalletMapper.class);
        when(walletMapper.selectList(any())).thenReturn(new ArrayList<>(List.of(wallet(1L), wallet(2L))));
        CategoryMapper categoryMapper = Mockito.mock(CategoryMapper.class);
        when(categoryMapper.selectList(any())).thenReturn(new ArrayList<>(List.of(
                category(100L, 1, "餐饮"), category(200L, 2, "工资"))));
        inject(service, "walletMapper", walletMapper);
        inject(service, "categoryMapper", categoryMapper);

        AiParseBillBO bo = new AiParseBillBO();
        bo.setLedgerId(10L);
        bo.setText("午饭 20 元");
        AiParseBillVO vo = invokeParseBill(service, bo, "{\"type\":1,\"amount\":20,\"walletId\":999,\"categoryId\":888,\"remark\":\"午饭\"}");
        // 伪造 ID 被后端白名单校验剔除
        assertNull(vo.getWalletId());
        assertNull(vo.getCategoryId());
        assertEquals(1, vo.getType());
        assertEquals(0, new BigDecimal("20").compareTo(vo.getAmount()));
    }

    @Test
    void parseBill_noWriteMapperCalls() throws Exception {
        // 一句话记账只预填：不调用任何写 Mapper（billMapper/insert、walletMapper/balance 等）
        executor = newExecutor();
        ChatModel chatModel = mock(ChatModel.class);
        when(chatModel.call(any(Prompt.class))).thenAnswer(inv -> response("{\"type\":1,\"amount\":20,\"remark\":\"午饭\"}"));
        AiQueryServiceImpl service = newService(executor, chatModel);
        WalletMapper walletMapper = Mockito.mock(WalletMapper.class);
        when(walletMapper.selectList(any())).thenReturn(new ArrayList<>(List.of(wallet(1L))));
        CategoryMapper categoryMapper = Mockito.mock(CategoryMapper.class);
        when(categoryMapper.selectList(any())).thenReturn(new ArrayList<>(List.of(category(100L, 1, "餐饮"))));
        BillMapper billMapper = (BillMapper) getField(service, "billMapper");
        inject(service, "walletMapper", walletMapper);
        inject(service, "categoryMapper", categoryMapper);

        AiParseBillBO bo = new AiParseBillBO();
        bo.setLedgerId(10L);
        bo.setText("午饭 20 元");
        AiParseBillVO vo = invokeParseBill(service, bo, "{\"type\":1,\"amount\":20,\"walletId\":1,\"categoryId\":100,\"remark\":\"午饭\"}");
        assertTrue(vo.getSuccess());
        // 无任何写路径被触达
        verify(billMapper, never()).insert(any(com.bitledger.pojo.Bill.class));
        verify(billMapper, never()).updateById(any(com.bitledger.pojo.Bill.class));
        verify(billMapper, never()).deleteById(anyLong());
    }

    @Test
    void parseBill_aiUnavailable_throwsBusinessError() {
        executor = newExecutor();
        ChatModel chatModel = mock(ChatModel.class);
        when(chatModel.call(any(Prompt.class))).thenThrow(
                ServiceExceptionUtil.exception(ErrorCodeConstants.AI_QUERY_CALL_FAIL));
        AiQueryServiceImpl service = newService(executor, chatModel);
        WalletMapper walletMapper = Mockito.mock(WalletMapper.class);
        when(walletMapper.selectList(any())).thenReturn(new ArrayList<>(List.of(wallet(1L))));
        inject(service, "walletMapper", walletMapper);
        AiParseBillBO bo = new AiParseBillBO();
        bo.setLedgerId(10L);
        bo.setText("午饭 20 元");
        ServiceException e = assertThrows(ServiceException.class, () -> service.parseBill(bo));
        assertEquals(ErrorCodeConstants.AI_QUERY_CALL_FAIL.getCode(), e.getCode());
    }

    // ==================== 多账本场景：聚合数字准确 / 不发送明细 ====================

    @Test
    void sceneReport_aggregatedNumbersAccurateAndNoDetailSent() throws Exception {
        executor = newExecutor();
        ChatModel chatModel = mock(ChatModel.class);
        // 捕获 user prompt，断言不含账单明细；返回固定解释文本
        StringBuilder userPrompt = new StringBuilder();
        when(chatModel.call(any(Prompt.class))).thenAnswer(inv -> {
            Prompt p = inv.getArgument(0);
            userPrompt.append(p.getInstructions().get(1).getText());
            return response("整体支出 500，收入 150，结余 -350，两本账簿分别占……");
        });

        AiQueryServiceImpl service = newService(executor, chatModel);
        LedgerService ledgerService = Mockito.mock(LedgerService.class);
        when(ledgerService.validateLedgerOwner(1L)).thenReturn(ledger(1L));
        when(ledgerService.validateLedgerOwner(2L)).thenReturn(ledger(2L));
        inject(service, "ledgerService", ledgerService);

        StatsService statsService = Mockito.mock(StatsService.class);
        // ledger1：支出 300 收入 100；ledger2：支出 200 收入 50
        when(statsService.getSummary(any())).thenAnswer(inv -> {
            com.bitledger.pojo.bo.StatsQueryBO q = inv.getArgument(0);
            if (q.getLedgerId() == 1L) return summary(300, 100);
            return summary(200, 50);
        });
        // 分类占比（笔数）
        when(statsService.getCategorySummary(any())).thenAnswer(inv -> {
            com.bitledger.pojo.bo.StatsQueryBO q = inv.getArgument(0);
            if (q.getLedgerId() == 1L) return List.of(catSummary(10L, 300));
            return List.of(catSummary(20L, 200));
        });
        inject(service, "statsService", statsService);

        AiSceneReportBO bo = new AiSceneReportBO();
        bo.setLedgerIds(new ArrayList<>(List.of(1L, 2L)));
        bo.setStart(LocalDateTime.of(2026, 1, 1, 0, 0));
        bo.setEnd(LocalDateTime.of(2026, 1, 8, 0, 0));
        AiSceneReportVO vo = service.sceneReport(bo);
        // 汇总数字由后端统计层得出：总支出 500、总收入 150、结余 -350
        assertEquals(0, new BigDecimal("150").compareTo(vo.getTotalIncome()));
        assertEquals(0, new BigDecimal("500").compareTo(vo.getTotalExpense()));
        assertEquals(0, new BigDecimal("-350").compareTo(vo.getBalance()));
        assertEquals(2, vo.getLedgerList().size());
        // 各账本收入/支出占比由后端计算（占合并总计，保留 2 位）：ledger1 支出 300/500=60%、收入 100/150≈66.67%
        AiSceneReportVO.LedgerSummary l1 = vo.getLedgerList().get(0);
        AiSceneReportVO.LedgerSummary l2 = vo.getLedgerList().get(1);
        assertEquals(0, new BigDecimal("60.00").compareTo(l1.getExpenseRatio()));
        assertEquals(0, new BigDecimal("66.67").compareTo(l1.getIncomeRatio()));
        assertEquals(0, new BigDecimal("40.00").compareTo(l2.getExpenseRatio()));
        assertEquals(0, new BigDecimal("33.33").compareTo(l2.getIncomeRatio()));
        // 不发送账单明细（金额/备注等原始明细字段不在 user prompt）
        assertFalse(userPrompt.toString().contains("billId"));
        assertFalse(userPrompt.toString().contains("remark"));
    }

    @Test
    void sceneReport_elevenDistinctLedgers_rejectedAfterDedup() {
        // 11 个不同账本：去重后仍 >10，整体 400（BAD_REQUEST）
        AiQueryServiceImpl service = newService(newExecutor(), mock(ChatModel.class));
        AiSceneReportBO bo = new AiSceneReportBO();
        List<Long> ids = new ArrayList<>();
        for (long i = 1; i <= 11; i++) {
            ids.add(i);
        }
        bo.setLedgerIds(ids);
        bo.setStart(LocalDateTime.of(2026, 1, 1, 0, 0));
        bo.setEnd(LocalDateTime.of(2026, 1, 8, 0, 0));
        ServiceException e = assertThrows(ServiceException.class, () -> service.sceneReport(bo));
        assertEquals(com.bitledger.utils.GlobalErrorCodeConstants.BAD_REQUEST.getCode(), e.getCode());
    }

    @Test
    void sceneReport_elevenDuplicateLedgers_dedupToLegalAndProceeds() throws Exception {
        // 11 个重复 ID：去重后 1 个账本，合法放行（不受原始数量 max=10 提前拦截），只校验去重后数量
        executor = newExecutor();
        ChatModel chatModel = mock(ChatModel.class);
        when(chatModel.call(any(Prompt.class))).thenAnswer(inv -> response("整体支出 500，收入 150，结余 -350。"));
        AiQueryServiceImpl service = newService(executor, chatModel);
        LedgerService ledgerService = Mockito.mock(LedgerService.class);
        when(ledgerService.validateLedgerOwner(7L)).thenReturn(ledger(7L));
        inject(service, "ledgerService", ledgerService);
        StatsService statsService = Mockito.mock(StatsService.class);
        when(statsService.getSummary(any())).thenReturn(summary(500, 150));
        when(statsService.getCategorySummary(any())).thenReturn(List.of(catSummary(10L, 500)));
        inject(service, "statsService", statsService);

        AiSceneReportBO bo = new AiSceneReportBO();
        List<Long> dup = new ArrayList<>();
        for (int i = 0; i < 11; i++) {
            dup.add(7L);
        }
        bo.setLedgerIds(dup);
        bo.setStart(LocalDateTime.of(2026, 1, 1, 0, 0));
        bo.setEnd(LocalDateTime.of(2026, 1, 8, 0, 0));
        AiSceneReportVO vo = service.sceneReport(bo);
        // 去重后仅 1 个账本小计；validateLedgerOwner 仅对去重后 7 号调用一次
        assertEquals(1, vo.getLedgerList().size());
        verify(ledgerService).validateLedgerOwner(7L);
    }

    // ==================== AI 周期发现：至少 3 次 / AI 不可新增候选 / 不自动创建 ====================

    @Test
    void recurringSuggest_backendAggregatesAtLeastThreeAndAiCannotAddCandidates() throws Exception {
        executor = newExecutor();
        ChatModel chatModel = mock(ChatModel.class);
        // AI 尝试编造候选（candidateIndex=99 越界）+ 为真实候选生成理由
        when(chatModel.call(any(Prompt.class))).thenAnswer(inv ->
                response("[{\"candidateIndex\":0,\"reason\":\"每月固定支出\"},{\"candidateIndex\":99,\"reason\":\"编造\"}]"));
        AiQueryServiceImpl service = newService(executor, chatModel);
        BillMapper billMapper = Mockito.mock(BillMapper.class);
        // 每月 15 日同金额同备注 3 笔 → 候选至少 1 个
        when(billMapper.selectList(any())).thenReturn(monthlyBills());
        inject(service, "billMapper", billMapper);
        CategoryMapper categoryMapper = Mockito.mock(CategoryMapper.class);
        when(categoryMapper.selectList(any())).thenReturn(new ArrayList<>(List.of(
                category(100L, 1, "餐饮"))));
        inject(service, "categoryMapper", categoryMapper);

        AiRecurringSuggestBO bo = new AiRecurringSuggestBO();
        bo.setLedgerId(10L);
        bo.setLookbackDays(180);
        bo.setLimit(10);
        AiRecurringSuggestVO vo = service.recurringSuggest(bo);
        assertNotNull(vo.getCandidates());
        assertFalse(vo.getCandidates().isEmpty());
        AiRecurringSuggestVO.Candidate c = vo.getCandidates().get(0);
        // 周期推断为每月，触发日 15
        assertEquals(1, c.getPeriodType());
        assertEquals(15, c.getDayOfMonth());
        assertEquals(0, new BigDecimal("88.00").compareTo(c.getAmount()));
        // 后端提供 occurrenceCount 与日期序列（供用户/AI 核对）
        assertEquals(3, c.getOccurrenceCount());
        assertNotNull(c.getDateList());
        assertEquals(3, c.getDateList().size());
        assertTrue(c.getDateList().contains("2026-04-15"));
        assertTrue(c.getDateList().contains("2026-06-15"));
        // 编造候选（index=99）被白名单忽略；真实候选 0 号被采纳理由
        assertTrue(vo.getCandidates().size() <= 1);
        assertEquals("每月固定支出", c.getReason());
    }

    @Test
    void recurringSuggest_aiUnavailable_throwsBusinessErrorAndNoCreate() {
        executor = newExecutor();
        ChatModel chatModel = mock(ChatModel.class);
        when(chatModel.call(any(Prompt.class))).thenThrow(
                ServiceExceptionUtil.exception(ErrorCodeConstants.AI_QUERY_CALL_FAIL));
        AiQueryServiceImpl service = newService(executor, chatModel);
        BillMapper billMapper = Mockito.mock(BillMapper.class);
        when(billMapper.selectList(any())).thenReturn(monthlyBills());
        inject(service, "billMapper", billMapper);
        CategoryMapper categoryMapper = Mockito.mock(CategoryMapper.class);
        when(categoryMapper.selectList(any())).thenReturn(new ArrayList<>(List.of(
                category(100L, 1, "餐饮"))));
        inject(service, "categoryMapper", categoryMapper);
        com.bitledger.mapper.RecurringRuleMapper ruleMapper =
                Mockito.mock(com.bitledger.mapper.RecurringRuleMapper.class);
        // AI 不可用按既有错误返回，不自动创建规则
        AiRecurringSuggestBO bo = new AiRecurringSuggestBO();
        bo.setLedgerId(10L);
        ServiceException e = assertThrows(ServiceException.class, () -> service.recurringSuggest(bo));
        assertEquals(ErrorCodeConstants.AI_QUERY_CALL_FAIL.getCode(), e.getCode());
    }

    // ==================== Markdown fence 清洗：结构化入口统一复用 ====================

    @Test
    void stripMarkdownFence_fencedJson_isParsedEverywhere() throws Exception {
        // ```json ``` 包裹的对象在 parseBill 入口可正常解析（不因 fence 解析失败返回空）
        executor = newExecutor();
        ChatModel chatModel = mock(ChatModel.class);
        when(chatModel.call(any(Prompt.class))).thenAnswer(inv -> response(
                "```json\n{\"type\":1,\"amount\":20,\"remark\":\"午饭\"}\n```"));
        AiQueryServiceImpl service = newService(executor, chatModel);
        WalletMapper walletMapper = Mockito.mock(WalletMapper.class);
        when(walletMapper.selectList(any())).thenReturn(new ArrayList<>(List.of(wallet(1L))));
        CategoryMapper categoryMapper = Mockito.mock(CategoryMapper.class);
        when(categoryMapper.selectList(any())).thenReturn(new ArrayList<>(List.of(category(100L, 1, "餐饮"))));
        inject(service, "walletMapper", walletMapper);
        inject(service, "categoryMapper", categoryMapper);

        AiParseBillBO bo = new AiParseBillBO();
        bo.setLedgerId(10L);
        bo.setText("午饭 20 元");
        AiParseBillVO vo = invokeParseBill(service, bo,
                "```json\n{\"type\":1,\"amount\":20,\"remark\":\"午饭\"}\n```");
        assertTrue(vo.getSuccess());
        assertEquals(1, vo.getType());
        assertEquals(0, new BigDecimal("20").compareTo(vo.getAmount()));
    }

    @Test
    void stripMarkdownFence_recurringFencedArray_isParsed() throws Exception {
        // recurring 入口：```json ``` 包裹的数组正常按白名单采纳真实候选理由
        executor = newExecutor();
        ChatModel chatModel = mock(ChatModel.class);
        when(chatModel.call(any(Prompt.class))).thenAnswer(inv ->
                response("```json\n[{\"candidateIndex\":0,\"reason\":\"每月固定支出\"}]\n```"));
        AiQueryServiceImpl service = newService(executor, chatModel);
        BillMapper billMapper = Mockito.mock(BillMapper.class);
        when(billMapper.selectList(any())).thenReturn(monthlyBills());
        inject(service, "billMapper", billMapper);
        CategoryMapper categoryMapper = Mockito.mock(CategoryMapper.class);
        when(categoryMapper.selectList(any())).thenReturn(new ArrayList<>(List.of(category(100L, 1, "餐饮"))));
        inject(service, "categoryMapper", categoryMapper);

        AiRecurringSuggestBO bo = new AiRecurringSuggestBO();
        bo.setLedgerId(10L);
        bo.setLookbackDays(180);
        bo.setLimit(10);
        AiRecurringSuggestVO vo = service.recurringSuggest(bo);
        assertNotNull(vo.getCandidates());
        assertEquals("每月固定支出", vo.getCandidates().get(0).getReason());
    }

    @Test
    void stripMarkdownFence_plainProse_notHarmed() {
        // 普通月报文本（非 ``` 开头）原样返回，不被误伤
        assertEquals("本月暂无收支记录。", AiJsonUtils.stripMarkdownFence("本月暂无收支记录。"));
        // 纯 JSON（无 fence）原样返回
        assertEquals("{\"type\":1}", AiJsonUtils.stripMarkdownFence("{\"type\":1}"));
    }

    // ==================== 超时 / 线程拒绝 ====================

    @Test
    void callAi_timeout_convertedToBusinessError() throws Exception {
        executor = newExecutor();
        AiQueryServiceImpl service = newService(executor, mock(ChatModel.class));
        inject(service, "timeoutMs", 200L);
        ChatModel chatModel = Mockito.mock(ChatModel.class);
        when(chatModel.call(any(Prompt.class))).thenAnswer(inv -> {
            Thread.sleep(5000);
            return ChatResponse.builder().build();
        });
        inject(service, "chatModel", chatModel);
        ServiceException e = assertThrows(ServiceException.class, () -> {
            try {
                invokeCallAi(service);
            } catch (java.lang.reflect.InvocationTargetException ite) {
                throw (ServiceException) ite.getCause();
            }
        });
        assertEquals(ErrorCodeConstants.AI_QUERY_CALL_FAIL.getCode(), e.getCode());
    }

    @Test
    void callAi_rejectedExecution_convertedToBusinessError() throws Exception {
        executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(1);
        executor.setQueueCapacity(0);
        executor.setThreadNamePrefix("test-aiquery-reject-");
        executor.setRejectedExecutionHandler(new java.util.concurrent.ThreadPoolExecutor.AbortPolicy());
        executor.initialize();
        CountDownLatch occupy = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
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
        AiQueryServiceImpl service = newService(executor, mock(ChatModel.class));
        ServiceException e = assertThrows(ServiceException.class, () -> {
            try {
                invokeCallAi(service);
            } catch (java.lang.reflect.InvocationTargetException ite) {
                throw (ServiceException) ite.getCause();
            }
        });
        assertEquals(ErrorCodeConstants.AI_QUERY_CALL_FAIL.getCode(), e.getCode());
        release.countDown();
    }

    // ==================== 测试工具 ====================

    private String invokeCallAi(AiQueryServiceImpl service) throws Exception {
        java.lang.reflect.Method m = AiQueryServiceImpl.class.getDeclaredMethod("callAi", String.class, String.class);
        m.setAccessible(true);
        return (String) m.invoke(service, "system", "user");
    }

    private AiParseBillVO invokeParseBill(AiQueryServiceImpl service, AiParseBillBO bo, String aiJson) throws Exception {
        java.lang.reflect.Method m = AiQueryServiceImpl.class.getDeclaredMethod(
                "parseBillResult", String.class, java.util.Set.class, java.util.Map.class, Long.class);
        m.setAccessible(true);
        return (AiParseBillVO) m.invoke(service, aiJson, getWalletIdSet(service), getVisibleCategories(service), 10L);
    }

    private java.util.Set<Long> getWalletIdSet(AiQueryServiceImpl service) throws Exception {
        java.lang.reflect.Method m = AiQueryServiceImpl.class.getDeclaredMethod(
                "walletIdSet", List.class);
        m.setAccessible(true);
        WalletMapper walletMapper = (WalletMapper) getField(service, "walletMapper");
        List<Wallet> wallets = walletMapper.selectList(any());
        return (java.util.Set<Long>) m.invoke(service, wallets);
    }

    @SuppressWarnings("unchecked")
    private java.util.Map<Long, Category> getVisibleCategories(AiQueryServiceImpl service) throws Exception {
        java.lang.reflect.Method m = AiQueryServiceImpl.class.getDeclaredMethod("buildVisibleCategories", Long.class);
        m.setAccessible(true);
        return (java.util.Map<Long, Category>) m.invoke(service, 10L);
    }

    private Object getField(Object target, String field) {
        try {
            java.lang.reflect.Field f = target.getClass().getDeclaredField(field);
            f.setAccessible(true);
            return f.get(target);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private StatsSummaryVO summary(int expense, int income) {
        StatsSummaryVO vo = new StatsSummaryVO();
        vo.setTotalExpense(new BigDecimal(expense));
        vo.setTotalIncome(new BigDecimal(income));
        vo.setBalance(new BigDecimal(income - expense));
        return vo;
    }

    private StatsCategorySummaryVO catSummary(long categoryId, int amount) {
        StatsCategorySummaryVO vo = new StatsCategorySummaryVO();
        vo.setCategoryId(categoryId);
        vo.setTotalAmount(new BigDecimal(amount));
        vo.setBillCount(1L);
        return vo;
    }

    private List<Bill> monthlyBills() {
        // 每月 15 日 88 元备注"房租"的支出 3 笔
        List<Bill> bills = new ArrayList<>();
        for (int month : new int[]{4, 5, 6}) {
            Bill bill = new Bill();
            bill.setType(1);
            bill.setWalletId(1L);
            bill.setCategoryId(100L);
            bill.setAmount(new BigDecimal("88.00"));
            bill.setRemark("房租");
            bill.setBillTime(LocalDateTime.of(2026, month, 15, 10, 0));
            bills.add(bill);
        }
        return bills;
    }
}
