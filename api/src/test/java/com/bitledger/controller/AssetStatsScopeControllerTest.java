package com.bitledger.controller;

import com.bitledger.config.GlobalExceptionHandler;
import com.bitledger.config.GlobalResponseAdvice;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.pojo.bo.StatsScopeBO;
import com.bitledger.pojo.bo.WalletScopeBO;
import com.bitledger.pojo.vo.DailyAverageVO;
import com.bitledger.pojo.vo.ScopeLedgerVO;
import com.bitledger.pojo.vo.StatsScopeCategoryVO;
import com.bitledger.pojo.vo.StatsScopeTagVO;
import com.bitledger.pojo.vo.StatsScopeVO;
import com.bitledger.pojo.vo.StatsSummaryVO;
import com.bitledger.pojo.vo.StatsTrendVO;
import com.bitledger.pojo.vo.WalletAssetScopeVO;
import com.bitledger.service.StatsService;
import com.bitledger.service.WalletService;
import com.bitledger.utils.ServiceExceptionUtil;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 多账本资产/统计整页端点 MockMvc 契约测试（Service 为 mock，不连库）。
 */
class AssetStatsScopeControllerTest {

    private static final String LEDGER_A = "2092527587194163240";
    private static final String LEDGER_B = "2092527587194163241";

    private MockMvc mvc;
    private WalletService walletService;
    private StatsService statsService;
    private ObjectMapper objectMapper;
    private LocalValidatorFactoryBean validatorFactory;

    @BeforeEach
    void setUp() throws Exception {
        walletService = mock(WalletService.class);
        statsService = mock(StatsService.class);
        WalletController walletController = new WalletController();
        StatsController statsController = new StatsController();
        inject(walletController, "walletService", walletService);
        inject(statsController, "statsService", statsService);
        objectMapper = new ObjectMapper();
        validatorFactory = new LocalValidatorFactoryBean();
        validatorFactory.afterPropertiesSet();
        mvc = MockMvcBuilders.standaloneSetup(walletController, statsController)
                .setControllerAdvice(new GlobalResponseAdvice(), new GlobalExceptionHandler())
                .setValidator(validatorFactory)
                .build();
    }

    @AfterEach
    void tearDown() {
        if (validatorFactory != null) {
            validatorFactory.close();
        }
    }

    private static void inject(Object target, String fieldName, Object value) throws Exception {
        var field = target.getClass().getDeclaredField(fieldName);
        field.setAccessible(true);
        field.set(target, value);
    }

    @Test
    void assetScopeReturnsPerLedgerStringIdsAndNoCrossLedgerTotals() throws Exception {
        WalletAssetScopeVO responseVO = new WalletAssetScopeVO();
        responseVO.setScope("SELECTED");
        responseVO.setSnapshot(true);
        responseVO.setLedgerIds(Arrays.asList(LEDGER_A, LEDGER_B));
        WalletAssetScopeVO.WalletItem wallet = new WalletAssetScopeVO.WalletItem();
        wallet.setId("9000000000000000001");
        wallet.setName("现金");
        wallet.setType(11);
        wallet.setTypeName("现金");
        wallet.setBalance(new BigDecimal("100.00"));
        wallet.setCurrency("CNY");
        WalletAssetScopeVO.GroupItem group = new WalletAssetScopeVO.GroupItem();
        group.setGroup(1);
        group.setGroupName("资金");
        group.setSubtotal(new BigDecimal("100.00"));
        group.setWallets(Collections.singletonList(wallet));
        WalletAssetScopeVO.LedgerItem ledger = new WalletAssetScopeVO.LedgerItem();
        ledger.setLedgerId(LEDGER_A);
        ledger.setLedgerName("日常");
        ledger.setAmountsAvailable(true);
        ledger.setCurrency("CNY");
        ledger.setCurrencies(Collections.singletonList("CNY"));
        ledger.setTotalAsset(new BigDecimal("100.00"));
        ledger.setTotalDebt(BigDecimal.ZERO);
        ledger.setNetAsset(new BigDecimal("100.00"));
        ledger.setGroups(Collections.singletonList(group));
        responseVO.setLedgers(Collections.singletonList(ledger));
        when(walletService.getAssetScope(any(WalletScopeBO.class))).thenReturn(responseVO);

        String body = "{\"scope\":\"SELECTED\",\"ledgerIds\":[\"" + LEDGER_A + "\",\"" + LEDGER_B + "\"]}";
        String response = mvc.perform(post("/wallet/asset-summary/scope")
                        .contentType("application/json").content(body))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode data = objectMapper.readTree(response).path("data");
        assertEquals(0, objectMapper.readTree(response).path("code").asInt());
        assertTrue(data.path("totalAsset").isMissingNode());
        assertTrue(data.path("netAsset").isMissingNode());
        assertTrue(data.path("snapshot").asBoolean());
        assertEquals(LEDGER_A, data.path("ledgerIds").get(0).asText());
        assertEquals(LEDGER_A, data.path("ledgers").get(0).path("ledgerId").asText());
        assertEquals("9000000000000000001", data.path("ledgers").get(0).path("groups").get(0)
                .path("wallets").get(0).path("id").asText());
        ArgumentCaptor<WalletScopeBO> captor = ArgumentCaptor.forClass(WalletScopeBO.class);
        verify(walletService).getAssetScope(captor.capture());
        assertEquals(Arrays.asList(LEDGER_A, LEDGER_B), captor.getValue().getLedgerIds());
    }

    @Test
    void assetScopeMixedCurrencyKeepsDetailsAndNullsTotals() throws Exception {
        WalletAssetScopeVO responseVO = new WalletAssetScopeVO();
        responseVO.setScope("ALL");
        responseVO.setSnapshot(true);
        responseVO.setLedgerIds(Collections.singletonList(LEDGER_A));
        WalletAssetScopeVO.LedgerItem ledger = new WalletAssetScopeVO.LedgerItem();
        ledger.setLedgerId(LEDGER_A);
        ledger.setLedgerName("日常");
        ledger.setAmountsAvailable(false);
        ledger.setCurrency(null);
        ledger.setCurrencies(Arrays.asList("CNY", "USD"));
        ledger.setTotalAsset(null);
        ledger.setTotalDebt(null);
        ledger.setNetAsset(null);
        WalletAssetScopeVO.WalletItem cny = new WalletAssetScopeVO.WalletItem();
        cny.setId("1");
        cny.setName("同钱包");
        cny.setBalance(new BigDecimal("10.00"));
        cny.setCurrency("CNY");
        WalletAssetScopeVO.WalletItem usd = new WalletAssetScopeVO.WalletItem();
        usd.setId("2");
        usd.setName("同钱包");
        usd.setBalance(new BigDecimal("20.00"));
        usd.setCurrency("USD");
        WalletAssetScopeVO.GroupItem group = new WalletAssetScopeVO.GroupItem();
        group.setGroup(1);
        group.setGroupName("资金");
        group.setSubtotal(null);
        group.setWallets(Arrays.asList(cny, usd));
        ledger.setGroups(Collections.singletonList(group));
        responseVO.setLedgers(Collections.singletonList(ledger));
        when(walletService.getAssetScope(any(WalletScopeBO.class))).thenReturn(responseVO);

        String response = mvc.perform(post("/wallet/asset-summary/scope")
                        .contentType("application/json").content("{\"scope\":\"ALL\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode data = objectMapper.readTree(response).path("data");
        JsonNode item = data.path("ledgers").get(0);
        assertEquals(false, item.path("amountsAvailable").asBoolean());
        assertTrue(item.path("totalAsset").isNull());
        assertTrue(item.path("groups").get(0).path("subtotal").isNull());
        assertEquals("CNY", item.path("groups").get(0).path("wallets").get(0).path("currency").asText());
        assertEquals("USD", item.path("groups").get(0).path("wallets").get(1).path("currency").asText());
        assertEquals("同钱包", item.path("groups").get(0).path("wallets").get(0).path("name").asText());
    }

    @Test
    void statsScopeReturnsWholePageWithBothTypesAndStringIds() throws Exception {
        StatsScopeVO responseVO = new StatsScopeVO();
        responseVO.setScope("SELECTED");
        responseVO.setLedgerIds(Arrays.asList(LEDGER_A, LEDGER_B));
        ScopeLedgerVO ref = new ScopeLedgerVO();
        ref.setId(LEDGER_A);
        ref.setName("日常");
        responseVO.setLedgers(Collections.singletonList(ref));
        responseVO.setBillTimeStart("2026-12-01 00:00:00");
        responseVO.setBillTimeEnd("2027-01-01 00:00:00");
        responseVO.setGranularity("day");
        responseVO.setDays(31);
        responseVO.setAmountsAvailable(true);
        StatsSummaryVO summary = new StatsSummaryVO();
        summary.setTotalExpense(new BigDecimal("100.00"));
        summary.setTotalIncome(new BigDecimal("20.00"));
        summary.setBalance(new BigDecimal("-80.00"));
        responseVO.setSummary(summary);
        StatsTrendVO trend = new StatsTrendVO();
        trend.setPeriod("2026-12-05");
        trend.setExpenseAmount(new BigDecimal("10.00"));
        trend.setIncomeAmount(BigDecimal.ZERO);
        responseVO.setTrend(Collections.singletonList(trend));
        DailyAverageVO avg = new DailyAverageVO();
        avg.setDays(31);
        avg.setAvgExpense(new BigDecimal("3.23"));
        avg.setAvgIncome(new BigDecimal("0.65"));
        responseVO.setDailyAverage(avg);
        StatsScopeCategoryVO category = new StatsScopeCategoryVO();
        category.setCategoryId("9400030");
        category.setCategoryName("餐饮");
        category.setTotalAmount(new BigDecimal("10.00"));
        category.setBillCount(1L);
        category.setRatio(new BigDecimal("0.1000"));
        responseVO.setCategoryExpense(Collections.singletonList(category));
        responseVO.setCategoryIncome(Collections.emptyList());
        StatsScopeTagVO tag = new StatsScopeTagVO();
        tag.setTagId("9400040");
        tag.setTagName("旅行");
        tag.setTotalAmount(new BigDecimal("5.00"));
        tag.setBillCount(1L);
        tag.setRatio(new BigDecimal("0.5000"));
        responseVO.setTagExpense(Collections.singletonList(tag));
        responseVO.setTagIncome(Collections.emptyList());
        when(statsService.getStatsScope(any(StatsScopeBO.class))).thenReturn(responseVO);

        String body = "{\"scope\":\"SELECTED\",\"ledgerIds\":[\"" + LEDGER_A + "\",\"" + LEDGER_B
                + "\"],\"billTimeStart\":\"2026-12-01 00:00:00\",\"billTimeEnd\":\"2027-01-01 00:00:00\","
                + "\"granularity\":\"day\"}";
        String response = mvc.perform(post("/stats/scope")
                        .contentType("application/json").content(body))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode data = objectMapper.readTree(response).path("data");
        assertEquals(0, objectMapper.readTree(response).path("code").asInt());
        assertEquals(31, data.path("days").asInt());
        assertEquals("9400030", data.path("categoryExpense").get(0).path("categoryId").asText());
        assertEquals("9400040", data.path("tagExpense").get(0).path("tagId").asText());
        assertTrue(data.path("categoryIncome").isArray());
        assertTrue(data.path("tagIncome").isArray());
        assertEquals(0.1, data.path("categoryExpense").get(0).path("ratio").asDouble(), 0.0001);
        ArgumentCaptor<StatsScopeBO> captor = ArgumentCaptor.forClass(StatsScopeBO.class);
        verify(statsService).getStatsScope(captor.capture());
        assertEquals("day", captor.getValue().getGranularity());
        assertEquals(Arrays.asList(LEDGER_A, LEDGER_B), captor.getValue().getLedgerIds());
    }

    @Test
    void statsScopeUnavailableReturnsNullSectionsButMetadata() throws Exception {
        StatsScopeVO responseVO = new StatsScopeVO();
        responseVO.setScope("ALL");
        responseVO.setLedgerIds(Collections.singletonList(LEDGER_A));
        responseVO.setBillTimeStart("2026-12-01 00:00:00");
        responseVO.setBillTimeEnd("2027-01-01 00:00:00");
        responseVO.setGranularity("day");
        responseVO.setDays(31);
        responseVO.setAmountsAvailable(false);
        when(statsService.getStatsScope(any(StatsScopeBO.class))).thenReturn(responseVO);

        String response = mvc.perform(post("/stats/scope")
                        .contentType("application/json")
                        .content("{\"scope\":\"ALL\",\"billTimeStart\":\"2026-12-01 00:00:00\","
                                + "\"billTimeEnd\":\"2027-01-01 00:00:00\",\"granularity\":\"day\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode data = objectMapper.readTree(response).path("data");
        assertEquals(false, data.path("amountsAvailable").asBoolean());
        assertTrue(data.path("summary").isNull());
        assertTrue(data.path("trend").isNull());
        assertTrue(data.path("categoryExpense").isNull());
        assertTrue(data.path("tagExpense").isNull());
        assertEquals(31, data.path("days").asInt());
    }

    @Test
    void assetScopeMissingScopeIs400AndServiceNotCalled() throws Exception {
        String response = mvc.perform(post("/wallet/asset-summary/scope")
                        .contentType("application/json").content("{\"scope\":\"\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertEquals(400, objectMapper.readTree(response).path("code").asInt());
        verify(walletService, never()).getAssetScope(any(WalletScopeBO.class));
    }

    @Test
    void statsScopeMissingGranularityIs400AndServiceNotCalled() throws Exception {
        String response = mvc.perform(post("/stats/scope")
                        .contentType("application/json")
                        .content("{\"scope\":\"ALL\",\"billTimeStart\":\"2026-12-01 00:00:00\","
                                + "\"billTimeEnd\":\"2027-01-01 00:00:00\",\"granularity\":\"\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertEquals(400, objectMapper.readTree(response).path("code").asInt());
        verify(statsService, never()).getStatsScope(any(StatsScopeBO.class));
    }

    @Test
    void scopeInvalidLedgerReturnsStableBusinessCode() throws Exception {
        when(walletService.getAssetScope(any(WalletScopeBO.class)))
                .thenThrow(ServiceExceptionUtil.exception(ErrorCodeConstants.LEDGER_SCOPE_INVALID));
        String response = mvc.perform(post("/wallet/asset-summary/scope")
                        .contentType("application/json")
                        .content("{\"scope\":\"SELECTED\",\"ledgerIds\":[\"" + LEDGER_A + "\"]}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertEquals(ErrorCodeConstants.LEDGER_SCOPE_INVALID.getCode(),
                objectMapper.readTree(response).path("code").asInt());
    }
}
