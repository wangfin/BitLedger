package com.bitledger.service.impl;

import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.mapper.StatsMapper;
import com.bitledger.pojo.Ledger;
import com.bitledger.pojo.bo.StatsScopeBO;
import com.bitledger.pojo.vo.StatsScopeCategoryVO;
import com.bitledger.pojo.vo.StatsScopeTagVO;
import com.bitledger.pojo.vo.StatsScopeVO;
import com.bitledger.pojo.vo.StatsSummaryVO;
import com.bitledger.pojo.vo.StatsTrendVO;
import com.bitledger.service.BudgetService;
import com.bitledger.service.LedgerService;
import com.bitledger.service.LoginUserContext;
import com.bitledger.utils.ServiceException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 多账本统计整页 Service 单元测试（Mockito mock Mapper/LedgerService，不连库）。
 * <p>覆盖零账本真空态、非 CNY/未知 unavailable 不伪 0、选集实际分母比例、
 * 周期日历天数日均、分类/标签双类型、owner userId 下传、范围/粒度限制。
 */
class StatsScopeServiceTest {

    private static final long USER_ID = 950_001L;
    private static final long LEDGER_A = 950_010L;
    private static final long LEDGER_B = 950_011L;
    private static final String START = "2026-12-01 00:00:00";
    private static final String END = "2027-01-01 00:00:00";

    private StatsServiceImpl statsService;
    private StatsMapper statsMapper;
    private LedgerService ledgerService;

    @BeforeEach
    void setUp() {
        statsService = new StatsServiceImpl();
        statsMapper = Mockito.mock(StatsMapper.class);
        ledgerService = Mockito.mock(LedgerService.class);
        inject(statsService, "statsMapper", statsMapper);
        inject(statsService, "ledgerService", ledgerService);
        inject(statsService, "budgetService", Mockito.mock(BudgetService.class));
        LoginUserContext.set(new LoginUserContext.LoginUser(USER_ID, "stats_scope_user"));
    }

    @AfterEach
    void tearDown() {
        LoginUserContext.clear();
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

    private Ledger ledger(long id, String name) {
        Ledger ledger = new Ledger();
        ledger.setId(id);
        ledger.setName(name);
        ledger.setStatus(0);
        return ledger;
    }

    private StatsScopeBO bo(String scope, List<String> ids, String start, String end, String granularity) {
        StatsScopeBO bo = new StatsScopeBO();
        bo.setScope(scope);
        bo.setLedgerIds(ids);
        bo.setBillTimeStart(start);
        bo.setBillTimeEnd(end);
        bo.setGranularity(granularity);
        return bo;
    }

    private StatsSummaryVO summary(String expense, String income) {
        StatsSummaryVO summary = new StatsSummaryVO();
        summary.setTotalExpense(new BigDecimal(expense));
        summary.setTotalIncome(new BigDecimal(income));
        return summary;
    }

    private StatsScopeCategoryVO category(String id, String amount) {
        StatsScopeCategoryVO vo = new StatsScopeCategoryVO();
        vo.setCategoryId(id);
        vo.setCategoryName("分类" + id);
        vo.setTotalAmount(new BigDecimal(amount));
        vo.setBillCount(1L);
        return vo;
    }

    private StatsScopeTagVO tag(String id, String amount) {
        StatsScopeTagVO vo = new StatsScopeTagVO();
        vo.setTagId(id);
        vo.setTagName("标签" + id);
        vo.setTotalAmount(new BigDecimal(amount));
        vo.setBillCount(1L);
        return vo;
    }

    @Test
    void zeroLedgersReturnsZeroWholePageAndSkipsSql() {
        when(ledgerService.resolveReadableLedgerScope(eq("ALL"), any())).thenReturn(Collections.emptyList());

        StatsScopeVO vo = statsService.getStatsScope(bo("ALL", null, START, END, "day"));

        assertTrue(vo.getAmountsAvailable());
        assertTrue(vo.getLedgerIds().isEmpty());
        assertEquals(31, vo.getDays());
        assertEquals(0, BigDecimal.ZERO.compareTo(vo.getSummary().getTotalExpense()));
        assertEquals(0, BigDecimal.ZERO.compareTo(vo.getSummary().getTotalIncome()));
        assertEquals(0, BigDecimal.ZERO.compareTo(vo.getSummary().getBalance()));
        assertTrue(vo.getTrend().isEmpty());
        assertEquals(31, vo.getDailyAverage().getDays());
        assertEquals(0, BigDecimal.ZERO.compareTo(vo.getDailyAverage().getAvgExpense()));
        assertTrue(vo.getCategoryExpense().isEmpty());
        assertTrue(vo.getTagIncome().isEmpty());
        verify(statsMapper, never()).selectScopedSummary(any(), any(), any(), any());
        verify(statsMapper, never()).selectScopedTrend(any(), any(), any(), any(), any());
        verify(statsMapper, never()).selectScopedCategorySummary(any(), any(), any(), any(), any());
        verify(statsMapper, never()).selectScopedTagSummary(any(), any(), any(), any(), any());
    }

    @Test
    void nonCnyMakesWholePageUnavailableWithoutFakeZero() {
        when(ledgerService.resolveReadableLedgerScope(eq("ALL"), any()))
                .thenReturn(Arrays.asList(ledger(LEDGER_A, "日常"), ledger(LEDGER_B, "旅行")));
        when(statsMapper.selectScopedNonCnyCount(eq(USER_ID), any(), any(), any())).thenReturn(1L);

        StatsScopeVO vo = statsService.getStatsScope(bo("ALL", null, START, END, "day"));

        assertFalse(vo.getAmountsAvailable());
        assertEquals(Arrays.asList(String.valueOf(LEDGER_A), String.valueOf(LEDGER_B)), vo.getLedgerIds());
        assertEquals(31, vo.getDays());
        assertNull(vo.getSummary());
        assertNull(vo.getTrend());
        assertNull(vo.getDailyAverage());
        assertNull(vo.getCategoryExpense());
        assertNull(vo.getCategoryIncome());
        assertNull(vo.getTagExpense());
        assertNull(vo.getTagIncome());
        verify(statsMapper, never()).selectScopedSummary(any(), any(), any(), any());
        verify(statsMapper, never()).selectScopedTrend(any(), any(), any(), any(), any());
        verify(statsMapper, never()).selectScopedTagSummary(any(), any(), any(), any(), any());
    }

    @Test
    void ratiosUseSelectedActualTotalAndDaysAreCalendarDays() {
        when(ledgerService.resolveReadableLedgerScope(eq("SELECTED"), any()))
                .thenReturn(Arrays.asList(ledger(LEDGER_A, "日常"), ledger(LEDGER_B, "旅行")));
        when(statsMapper.selectScopedNonCnyCount(eq(USER_ID), any(), any(), any())).thenReturn(0L);
        when(statsMapper.selectScopedSummary(eq(USER_ID), any(), any(), any()))
                .thenReturn(summary("100.00", "20.00"));
        StatsTrendVO trend = new StatsTrendVO();
        trend.setPeriod("2026-12-05");
        trend.setExpenseAmount(new BigDecimal("10.00"));
        trend.setIncomeAmount(BigDecimal.ZERO);
        when(statsMapper.selectScopedTrend(eq(USER_ID), any(), eq("day"), any(), any()))
                .thenReturn(Collections.singletonList(trend));
        when(statsMapper.selectScopedCategorySummary(eq(USER_ID), any(), eq(1), any(), any()))
                .thenReturn(Collections.singletonList(category("9000030", "10.00")));
        when(statsMapper.selectScopedCategorySummary(eq(USER_ID), any(), eq(2), any(), any()))
                .thenReturn(Collections.singletonList(category("9000031", "4.00")));
        when(statsMapper.selectScopedTagSummary(eq(USER_ID), any(), eq(1), any(), any()))
                .thenReturn(Collections.singletonList(tag("9000040", "10.00")));
        when(statsMapper.selectScopedTagSummary(eq(USER_ID), any(), eq(2), any(), any()))
                .thenReturn(Collections.singletonList(tag("9000041", "5.00")));

        StatsScopeVO vo = statsService.getStatsScope(bo("SELECTED",
                Arrays.asList(String.valueOf(LEDGER_A), String.valueOf(LEDGER_B)), START, END, "day"));

        assertTrue(vo.getAmountsAvailable());
        assertEquals(31, vo.getDays());
        assertEquals(0, new BigDecimal("-80.00").compareTo(vo.getSummary().getBalance()));
        // 日均分母为周期日历天数 31，不乘账本数 2
        assertEquals(31, vo.getDailyAverage().getDays());
        assertEquals(0, new BigDecimal("3.23").compareTo(vo.getDailyAverage().getAvgExpense()));
        assertEquals(0, new BigDecimal("0.65").compareTo(vo.getDailyAverage().getAvgIncome()));
        // 比例分母为选集实际总额：支出 100、收入 20
        assertEquals(0, new BigDecimal("0.1000").compareTo(vo.getCategoryExpense().get(0).getRatio()));
        assertEquals(0, new BigDecimal("0.2000").compareTo(vo.getCategoryIncome().get(0).getRatio()));
        assertEquals(0, new BigDecimal("0.1000").compareTo(vo.getTagExpense().get(0).getRatio()));
        assertEquals(0, new BigDecimal("0.2500").compareTo(vo.getTagIncome().get(0).getRatio()));
        assertEquals("9000030", vo.getCategoryExpense().get(0).getCategoryId());
        assertEquals("9000040", vo.getTagExpense().get(0).getTagId());
        verify(statsMapper).selectScopedSummary(eq(USER_ID), eq(Arrays.asList(LEDGER_A, LEDGER_B)), any(), any());
    }

    @Test
    void invalidGranularityAndOutOfBoundRangeRejected() {
        when(ledgerService.resolveReadableLedgerScope(eq("ALL"), any())).thenReturn(Collections.emptyList());

        ServiceException granularity = assertThrows(ServiceException.class,
                () -> statsService.getStatsScope(bo("ALL", null, START, END, "week")));
        assertEquals(ErrorCodeConstants.STATS_GRANULARITY_INVALID.getCode(), granularity.getCode());

        ServiceException badTime = assertThrows(ServiceException.class,
                () -> statsService.getStatsScope(bo("ALL", null, "2026-12-01", END, "day")));
        assertEquals(ErrorCodeConstants.STATS_TIME_RANGE_INVALID.getCode(), badTime.getCode());

        ServiceException sameTime = assertThrows(ServiceException.class,
                () -> statsService.getStatsScope(bo("ALL", null, START, START, "day")));
        assertEquals(ErrorCodeConstants.STATS_TIME_RANGE_INVALID.getCode(), sameTime.getCode());

        ServiceException tooLong = assertThrows(ServiceException.class,
                () -> statsService.getStatsScope(bo("ALL", null,
                        "2026-01-01 00:00:00", "2027-01-03 00:00:00", "day")));
        assertEquals(ErrorCodeConstants.STATS_TIME_RANGE_INVALID.getCode(), tooLong.getCode());
    }
}
