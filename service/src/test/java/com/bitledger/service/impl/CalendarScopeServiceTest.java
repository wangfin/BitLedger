package com.bitledger.service.impl;

import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.mapper.BillMapper;
import com.bitledger.mapper.StatsMapper;
import com.bitledger.pojo.Ledger;
import com.bitledger.pojo.bo.BillCalendarDayScopeBO;
import com.bitledger.pojo.bo.StatsCalendarScopeBO;
import com.bitledger.pojo.vo.BillCalendarDayScopeVO;
import com.bitledger.pojo.vo.BillScopeDailyItemVO;
import com.bitledger.pojo.vo.CalendarMonthScopeVO;
import com.bitledger.pojo.vo.ScopeDailyAggregateVO;
import com.bitledger.pojo.vo.StatsSummaryVO;
import com.bitledger.pojo.vo.StatsTrendVO;
import com.bitledger.service.BudgetService;
import com.bitledger.service.LedgerService;
import com.bitledger.utils.ServiceException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 多账本日历范围 Service 单元测试（Mockito mock Mapper/账本解析，不连库）。
 * <p>覆盖零账本真空态不下发空 IN、金额可用性三态（可用/非人民币/未知）、全天小计不只本页、
 * 分页偏移与固定自选不变 ALL。
 */
class CalendarScopeServiceTest {

    private StatsServiceImpl statsService;
    private BillServiceImpl billService;
    private StatsMapper statsMapper;
    private BillMapper billMapper;
    private LedgerService ledgerService;

    @BeforeEach
    void setUp() {
        statsService = new StatsServiceImpl();
        billService = new BillServiceImpl();
        statsMapper = Mockito.mock(StatsMapper.class);
        billMapper = Mockito.mock(BillMapper.class);
        ledgerService = Mockito.mock(LedgerService.class);
        inject(statsService, "statsMapper", statsMapper);
        inject(statsService, "ledgerService", ledgerService);
        inject(statsService, "budgetService", Mockito.mock(BudgetService.class));
        inject(billService, "billMapper", billMapper);
        inject(billService, "ledgerService", ledgerService);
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

    private StatsCalendarScopeBO monthBO(String scope, List<String> ids, String month) {
        StatsCalendarScopeBO bo = new StatsCalendarScopeBO();
        bo.setScope(scope);
        bo.setLedgerIds(ids);
        bo.setMonth(month);
        return bo;
    }

    private BillCalendarDayScopeBO dayBO(String scope, List<String> ids, String date, int pageNo, int pageSize) {
        BillCalendarDayScopeBO bo = new BillCalendarDayScopeBO();
        bo.setScope(scope);
        bo.setLedgerIds(ids);
        bo.setDate(date);
        bo.setPageNo(pageNo);
        bo.setPageSize(pageSize);
        return bo;
    }

    @Test
    void monthScopeZeroLedgersIsVacuousEmptyAndSkipsAllSql() {
        when(ledgerService.resolveReadableLedgerScope(eq("ALL"), any())).thenReturn(Collections.emptyList());

        CalendarMonthScopeVO vo = statsService.getCalendarMonthScope(monthBO("ALL", null, "2026-12"));

        assertTrue(vo.getLedgerIds().isEmpty());
        assertTrue(vo.getLedgers().isEmpty());
        assertTrue(vo.getAmountsAvailable());
        assertEquals(0, BigDecimal.ZERO.compareTo(vo.getTotalExpense()));
        assertEquals(31, vo.getDays().size());
        assertEquals("2026-12-01", vo.getDays().get(0).getDate());
        assertEquals(0, BigDecimal.ZERO.compareTo(vo.getDays().get(0).getExpenseAmount()));
        verify(statsMapper, never()).selectScopeSummary(any(), any(), any());
        verify(statsMapper, never()).selectScopeTrend(any(), any(), any(), any());
        verify(statsMapper, never()).selectScopeNonCnyCount(any(), any(), any());
    }

    @Test
    void monthScopeNonCnyMakesTotalsAndDayAmountsUnavailableButKeepsDates() {
        when(ledgerService.resolveReadableLedgerScope(eq("SELECTED"), any()))
                .thenReturn(Arrays.asList(ledger(11L, "日常"), ledger(12L, "旅行")));
        when(statsMapper.selectScopeNonCnyCount(any(), any(), any())).thenReturn(1L);

        CalendarMonthScopeVO vo = statsService.getCalendarMonthScope(
                monthBO("SELECTED", Arrays.asList("11", "12"), "2026-02"));

        assertFalse(vo.getAmountsAvailable());
        assertNull(vo.getTotalExpense());
        assertNull(vo.getTotalIncome());
        assertNull(vo.getBalance());
        assertEquals(28, vo.getDays().size());
        assertNull(vo.getDays().get(0).getExpenseAmount());
        assertNull(vo.getDays().get(0).getIncomeAmount());
        // 非人民币时不查询合计/趋势，避免返回可能被误用的金额
        verify(statsMapper, never()).selectScopeSummary(any(), any(), any());
        verify(statsMapper, never()).selectScopeTrend(any(), any(), any(), any());
    }

    @Test
    void monthScopeCnyUsesScopeSummaryAndTrend() {
        when(ledgerService.resolveReadableLedgerScope(eq("ALL"), any()))
                .thenReturn(Collections.singletonList(ledger(11L, "日常")));
        when(statsMapper.selectScopeNonCnyCount(any(), any(), any())).thenReturn(0L);
        StatsSummaryVO summary = new StatsSummaryVO();
        summary.setTotalExpense(new BigDecimal("100.00"));
        summary.setTotalIncome(new BigDecimal("30.00"));
        when(statsMapper.selectScopeSummary(any(), any(), any())).thenReturn(summary);
        StatsTrendVO trend = new StatsTrendVO();
        trend.setPeriod("2026-12-05");
        trend.setExpenseAmount(new BigDecimal("10.00"));
        trend.setIncomeAmount(new BigDecimal("5.00"));
        when(statsMapper.selectScopeTrend(any(), any(), any(), any())).thenReturn(Collections.singletonList(trend));

        CalendarMonthScopeVO vo = statsService.getCalendarMonthScope(monthBO("ALL", null, "2026-12"));

        assertTrue(vo.getAmountsAvailable());
        assertEquals(0, new BigDecimal("100.00").compareTo(vo.getTotalExpense()));
        assertEquals(0, new BigDecimal("30.00").compareTo(vo.getTotalIncome()));
        assertEquals(0, new BigDecimal("-70.00").compareTo(vo.getBalance()));
        com.bitledger.pojo.vo.CalendarMonthVO.DayItem day5 = vo.getDays().stream()
                .filter(d -> "2026-12-05".equals(d.getDate())).findFirst().orElseThrow();
        assertEquals(0, new BigDecimal("10.00").compareTo(day5.getExpenseAmount()));
        assertEquals(0, new BigDecimal("5.00").compareTo(day5.getIncomeAmount()));
    }

    @Test
    void dayScopeZeroLedgersSkipsSqlAndReturnsEmptyPage() {
        when(ledgerService.resolveReadableLedgerScope(eq("ALL"), any())).thenReturn(Collections.emptyList());

        BillCalendarDayScopeVO vo = billService.getCalendarDayScope(dayBO("ALL", null, "2026-12-05", 1, 50));

        assertTrue(vo.getAmountsAvailable());
        assertEquals(0L, vo.getTotal());
        assertTrue(vo.getList().isEmpty());
        assertEquals(0, BigDecimal.ZERO.compareTo(vo.getDayExpense()));
        assertEquals(0, BigDecimal.ZERO.compareTo(vo.getDayIncome()));
        verify(billMapper, never()).selectScopeDailyBillPage(any(), any(), any(), anyLong(), any());
        verify(billMapper, never()).selectScopeDailyAggregate(any(), any(), any());
    }

    @Test
    void dayScopeGlobalSubtotalAndPaginationOffsetAreNotPageLocal() {
        when(ledgerService.resolveReadableLedgerScope(eq("SELECTED"), any()))
                .thenReturn(Arrays.asList(ledger(11L, "日常"), ledger(12L, "旅行")));
        BillScopeDailyItemVO item = new BillScopeDailyItemVO();
        item.setId("9000000000000000001");
        item.setLedgerId("11");
        when(billMapper.selectScopeDailyBillPage(any(), any(), any(), eq(2L), eq(2)))
                .thenReturn(Collections.singletonList(item));
        ScopeDailyAggregateVO aggregate = new ScopeDailyAggregateVO();
        aggregate.setTotal(7L);
        aggregate.setDayExpense(new BigDecimal("100.00"));
        aggregate.setDayIncome(new BigDecimal("20.00"));
        aggregate.setNonCnyCount(0L);
        when(billMapper.selectScopeDailyAggregate(any(), any(), any())).thenReturn(aggregate);

        BillCalendarDayScopeVO vo = billService.getCalendarDayScope(
                dayBO("SELECTED", Arrays.asList("11", "12"), "2026-12-05", 2, 2));

        assertEquals(7L, vo.getTotal());
        assertEquals(1, vo.getList().size());
        assertEquals(0, new BigDecimal("100.00").compareTo(vo.getDayExpense()));
        assertEquals(0, new BigDecimal("20.00").compareTo(vo.getDayIncome()));
        verify(billMapper).selectScopeDailyBillPage(any(), eq(LocalDateTime.of(2026, 12, 5, 0, 0)),
                eq(LocalDateTime.of(2026, 12, 6, 0, 0)), eq(2L), eq(2));
    }

    @Test
    void invalidMonthAndDateUseStatsTimeRangeError() {
        when(ledgerService.resolveReadableLedgerScope(eq("ALL"), any())).thenReturn(Collections.emptyList());

        ServiceException monthError = org.junit.jupiter.api.Assertions.assertThrows(ServiceException.class,
                () -> statsService.getCalendarMonthScope(monthBO("ALL", null, "2026-13")));
        assertEquals(ErrorCodeConstants.STATS_TIME_RANGE_INVALID.getCode(), monthError.getCode());

        ServiceException dayError = org.junit.jupiter.api.Assertions.assertThrows(ServiceException.class,
                () -> billService.getCalendarDayScope(dayBO("ALL", null, "2026-13-01", 1, 10)));
        assertEquals(ErrorCodeConstants.STATS_TIME_RANGE_INVALID.getCode(), dayError.getCode());
    }

    @Test
    void dayScopeNonCnyKeepsDetailsButNullsSubtotal() {
        when(ledgerService.resolveReadableLedgerScope(eq("ALL"), any()))
                .thenReturn(Arrays.asList(ledger(11L, "日常"), ledger(12L, "旅行")));
        BillScopeDailyItemVO item = new BillScopeDailyItemVO();
        item.setId("9000000000000000002");
        item.setWalletCurrency("USD");
        when(billMapper.selectScopeDailyBillPage(any(), any(), any(), anyLong(), any()))
                .thenReturn(Collections.singletonList(item));
        ScopeDailyAggregateVO aggregate = new ScopeDailyAggregateVO();
        aggregate.setTotal(1L);
        aggregate.setDayExpense(new BigDecimal("20.00"));
        aggregate.setDayIncome(BigDecimal.ZERO);
        aggregate.setNonCnyCount(1L);
        when(billMapper.selectScopeDailyAggregate(any(), any(), any())).thenReturn(aggregate);

        BillCalendarDayScopeVO vo = billService.getCalendarDayScope(dayBO("ALL", null, "2026-12-05", 1, 50));

        assertFalse(vo.getAmountsAvailable());
        assertNull(vo.getDayExpense());
        assertNull(vo.getDayIncome());
        assertEquals(1, vo.getList().size());
        assertEquals("USD", vo.getList().get(0).getWalletCurrency());
    }
}
