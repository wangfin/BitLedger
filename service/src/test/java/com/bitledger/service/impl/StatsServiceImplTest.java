package com.bitledger.service.impl;

import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.mapper.StatsMapper;
import com.bitledger.pojo.vo.DailyAverageVO;
import com.bitledger.pojo.vo.StatsSummaryVO;
import com.bitledger.pojo.vo.StatsTopExpenseVO;
import com.bitledger.service.BudgetService;
import com.bitledger.service.LedgerService;
import com.bitledger.utils.ServiceException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 统计 Service 日均收支回归测试（第 3 批）
 * <p>Mockito mock Mapper，不启动 Spring 容器、不连库；验证日均天数与 SQL 左闭右开 [start,end) 对齐：
 * 天数 = 结束日 - 开始日（不做无条件 +1），零长度/非法区间按 STATS_TIME_RANGE_INVALID 处理。
 */
class StatsServiceImplTest {

    private StatsServiceImpl statsService;
    private StatsMapper statsMapper;
    private LedgerService ledgerService;
    private BudgetService budgetService;

    @BeforeEach
    void setUp() {
        statsService = new StatsServiceImpl();
        statsMapper = Mockito.mock(StatsMapper.class);
        ledgerService = Mockito.mock(LedgerService.class);
        budgetService = Mockito.mock(BudgetService.class);
        inject(statsService, "statsMapper", statsMapper);
        inject(statsService, "ledgerService", ledgerService);
        inject(statsService, "budgetService", budgetService);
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

    private StatsSummaryVO summary(String expense, String income) {
        StatsSummaryVO vo = new StatsSummaryVO();
        vo.setTotalExpense(new BigDecimal(expense));
        vo.setTotalIncome(new BigDecimal(income));
        return vo;
    }

    @Test
    void getDailyAverage_oneDayIntervalDaysIsOne() {
        // 单日区间 [2026-09-01 00:00, 2026-09-02 00:00)：天数 = 1（SQL 左闭右开，end 不计）
        when(statsMapper.selectSummary(any(), any(), any()))
                .thenReturn(summary("100.00", "50.00"));
        DailyAverageVO vo = statsService.getDailyAverage(
                10L,
                LocalDateTime.of(2026, 9, 1, 0, 0),
                LocalDateTime.of(2026, 9, 2, 0, 0));
        assertEquals(1, vo.getDays());
        assertEquals(0, new BigDecimal("100.00").compareTo(vo.getAvgExpense()));
        assertEquals(0, new BigDecimal("50.00").compareTo(vo.getAvgIncome()));
    }

    @Test
    void getDailyAverage_monthIntervalDaysIsCalendarLength() {
        // 2026-09 全月 [09-01 00:00, 10-01 00:00)：天数 = 30（9 月 30 天，不做 +1 错算为 31）
        when(statsMapper.selectSummary(any(), any(), any()))
                .thenReturn(summary("300.00", "0.00"));
        DailyAverageVO vo = statsService.getDailyAverage(
                10L,
                LocalDateTime.of(2026, 9, 1, 0, 0),
                LocalDateTime.of(2026, 10, 1, 0, 0));
        assertEquals(30, vo.getDays());
        assertEquals(0, new BigDecimal("10.00").compareTo(vo.getAvgExpense()));
        assertEquals(0, BigDecimal.ZERO.compareTo(vo.getAvgIncome()));
    }

    @Test
    void getDailyAverage_zeroLengthIntervalRejected() {
        // 零长度区间（start == end）无统计意义，按非法时间范围处理（避免除数 0）
        ServiceException e = assertThrows(ServiceException.class, () -> statsService.getDailyAverage(
                10L,
                LocalDateTime.of(2026, 9, 1, 0, 0),
                LocalDateTime.of(2026, 9, 1, 0, 0)));
        assertEquals(ErrorCodeConstants.STATS_TIME_RANGE_INVALID.getCode(), e.getCode());
    }

    @Test
    void getDailyAverage_sameCalendarDayRejected() {
        // start/end 同一天但时间不同（如 end=当日 23:59:59）：左闭右开天数 = 0，按非法时间范围处理
        ServiceException e = assertThrows(ServiceException.class, () -> statsService.getDailyAverage(
                10L,
                LocalDateTime.of(2026, 9, 1, 0, 0),
                LocalDateTime.of(2026, 9, 1, 23, 59, 59)));
        assertEquals(ErrorCodeConstants.STATS_TIME_RANGE_INVALID.getCode(), e.getCode());
    }

    @Test
    void getDailyAverage_reversedIntervalRejected() {
        // end 早于 start：非法区间
        ServiceException e = assertThrows(ServiceException.class, () -> statsService.getDailyAverage(
                10L,
                LocalDateTime.of(2026, 9, 2, 0, 0),
                LocalDateTime.of(2026, 9, 1, 0, 0)));
        assertEquals(ErrorCodeConstants.STATS_TIME_RANGE_INVALID.getCode(), e.getCode());
    }

    @Test
    void getDailyAverage_nullRangeRejected() {
        // start 为 null：非空校验拦截
        ServiceException e = assertThrows(ServiceException.class, () -> statsService.getDailyAverage(
                10L, null, LocalDateTime.of(2026, 9, 1, 0, 0)));
        assertEquals(ErrorCodeConstants.STATS_TIME_RANGE_INVALID.getCode(), e.getCode());
    }

    @Test
    void getTopExpenses_ownerCheckedAndDefaultLimitTenPassedToMapper() {
        LocalDateTime start = LocalDateTime.of(2026, 9, 1, 0, 0);
        LocalDateTime end = LocalDateTime.of(2026, 10, 1, 0, 0);
        StatsTopExpenseVO row = new StatsTopExpenseVO();
        row.setBillId(99L);
        row.setAmount(new BigDecimal("88.00"));
        when(statsMapper.selectTopExpenses(eq(10L), eq(start), eq(end), eq(10))).thenReturn(List.of(row));

        List<StatsTopExpenseVO> result = statsService.getTopExpenses(10L, start, end, null);

        assertEquals(1, result.size());
        assertSame(row, result.get(0));
        verify(ledgerService).validateLedgerOwner(10L);
        verify(statsMapper).selectTopExpenses(10L, start, end, 10);
    }

    @Test
    void getTopExpenses_rejectsLimitOutsideOneToTen() {
        LocalDateTime start = LocalDateTime.of(2026, 9, 1, 0, 0);
        LocalDateTime end = LocalDateTime.of(2026, 9, 2, 0, 0);
        for (Integer limit : new Integer[] {0, 11, -1}) {
            ServiceException e = assertThrows(ServiceException.class,
                    () -> statsService.getTopExpenses(10L, start, end, limit));
            assertEquals(ErrorCodeConstants.STATS_LIMIT_INVALID.getCode(), e.getCode());
        }
    }

    @Test
    void getTopExpenses_rejectsInvalidRangeBeforeQuery() {
        LocalDateTime start = LocalDateTime.of(2026, 9, 2, 0, 0);
        LocalDateTime end = LocalDateTime.of(2026, 9, 1, 0, 0);
        ServiceException e = assertThrows(ServiceException.class,
                () -> statsService.getTopExpenses(10L, start, end, 10));
        assertEquals(ErrorCodeConstants.STATS_TIME_RANGE_INVALID.getCode(), e.getCode());
        ServiceException nul = assertThrows(ServiceException.class,
                () -> statsService.getTopExpenses(10L, null, end, 10));
        assertEquals(ErrorCodeConstants.STATS_TIME_RANGE_INVALID.getCode(), nul.getCode());
    }

    @Test
    void getTopExpenses_emptyResultBecomesEmptyList() {
        when(statsMapper.selectTopExpenses(any(), any(), any(), any())).thenReturn(null);
        List<StatsTopExpenseVO> result = statsService.getTopExpenses(10L,
                LocalDateTime.of(2026, 9, 1, 0, 0), LocalDateTime.of(2026, 9, 2, 0, 0), 5);
        assertEquals(0, result.size());
    }
}
