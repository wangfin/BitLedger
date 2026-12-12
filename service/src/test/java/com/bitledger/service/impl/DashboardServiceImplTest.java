package com.bitledger.service.impl;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.bitledger.mapper.BillMapper;
import com.bitledger.mapper.BudgetMapper;
import com.bitledger.mapper.CategoryMapper;
import com.bitledger.mapper.DashboardCardMapper;
import com.bitledger.mapper.LambdaQueryWrapperX;
import com.bitledger.mapper.StatsMapper;
import com.bitledger.pojo.DashboardCard;
import com.bitledger.pojo.bo.DashboardCardBO;
import com.bitledger.pojo.vo.BudgetMonthVO;
import com.bitledger.pojo.vo.BudgetProgressVO;
import com.bitledger.pojo.vo.StatsCategorySummaryVO;
import com.bitledger.pojo.vo.StatsSummaryVO;
import com.bitledger.pojo.vo.StatsTrendVO;
import com.bitledger.pojo.vo.dashboard.CalendarHeatmapCardVO;
import com.bitledger.pojo.vo.dashboard.CategoryCompareCardVO;
import com.bitledger.pojo.vo.dashboard.DashboardBundleVO;
import com.bitledger.pojo.vo.dashboard.BudgetWarningCardVO;
import com.bitledger.pojo.vo.dashboard.LeaderboardCardVO;
import com.bitledger.service.BudgetService;
import com.bitledger.service.LedgerService;
import com.bitledger.service.LoginUserContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class DashboardServiceImplTest {
    private DashboardServiceImpl service;
    private DashboardCardMapper cardMapper;
    private LedgerService ledgerService;
    private BudgetService budgetService;
    private StatsMapper statsMapper;
    private BudgetMapper budgetMapper;
    private BillMapper billMapper;
    private CategoryMapper categoryMapper;

    @BeforeEach
    void setUp() {
        initLambdaCache(DashboardCard.class);
        service = new DashboardServiceImpl();
        cardMapper = mock(DashboardCardMapper.class);
        ledgerService = mock(LedgerService.class);
        budgetService = mock(BudgetService.class);
        statsMapper = mock(StatsMapper.class);
        budgetMapper = mock(BudgetMapper.class);
        billMapper = mock(BillMapper.class);
        categoryMapper = mock(CategoryMapper.class);
        inject("dashboardCardMapper", cardMapper);
        inject("ledgerService", ledgerService);
        inject("budgetService", budgetService);
        inject("statsMapper", statsMapper);
        inject("budgetMapper", budgetMapper);
        inject("billMapper", billMapper);
        inject("categoryMapper", categoryMapper);
        LoginUserContext.set(new LoginUserContext.LoginUser(42L, "test-user"));
    }

    private static void initLambdaCache(Class<?>... entities) {
        com.baomidou.mybatisplus.core.MybatisConfiguration configuration = new com.baomidou.mybatisplus.core.MybatisConfiguration();
        org.apache.ibatis.builder.MapperBuilderAssistant assistant = new org.apache.ibatis.builder.MapperBuilderAssistant(configuration, "");
        for (Class<?> entity : entities) com.baomidou.mybatisplus.core.metadata.TableInfoHelper.initTableInfo(assistant, entity);
    }

    @AfterEach
    void clearContext() { LoginUserContext.clear(); }

    private void inject(String field, Object value) {
        try {
            java.lang.reflect.Field f = DashboardServiceImpl.class.getDeclaredField(field);
            f.setAccessible(true);
            f.set(service, value);
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }

    private DashboardCard config(String code, int enabled, int sort) {
        DashboardCard c = new DashboardCard(); c.setUserId(42L); c.setCardCode(code); c.setEnabled(enabled); c.setSort(sort); return c;
    }

    private BudgetProgressVO progress(long id, long categoryId, String name, String budget, String spent,
                                      String remain, String ratio, boolean over) {
        BudgetProgressVO p = new BudgetProgressVO(); p.setBudgetId(id); p.setMonth(YearMonth.now().toString());
        p.setCategoryId(categoryId); p.setCategoryName(name); p.setBudgetAmount(new BigDecimal(budget));
        p.setSpentAmount(new BigDecimal(spent)); p.setRemainAmount(new BigDecimal(remain));
        p.setRatio(new BigDecimal(ratio)); p.setOverBudget(over); return p;
    }

    private BudgetMonthVO month(BudgetProgressVO total, List<BudgetProgressVO> categories, String spentTotal, boolean hasBudget) {
        BudgetMonthVO m = new BudgetMonthVO(); m.setMonth(YearMonth.now().toString()); m.setTotalVO(total);
        m.setCategoryList(categories); m.setTotalSpentAmount(new BigDecimal(spentTotal)); m.setHasBudget(hasBudget); return m;
    }

    private List<DashboardCard> onlyBudgetCards(boolean month, boolean warning) {
        List<DashboardCard> rows = new ArrayList<>();
        for (String code : List.of("month_budget", "budget_warning", "month_expense", "month_income", "today", "last7", "category_pie",
                "calendar_heatmap", "category_compare", "leaderboard")) {
            int enabled = code.equals("month_budget") ? (month ? 1 : 0)
                    : code.equals("budget_warning") ? (warning ? 1 : 0) : 0;
            rows.add(config(code, enabled, 0));
        }
        return rows;
    }

    // 仅开启指定卡片，其余真实卡显式关闭，避免新增卡的查询互相干扰
    private List<DashboardCard> onlyEnabled(String target) {
        List<DashboardCard> rows = new ArrayList<>();
        for (String code : List.of("month_budget", "month_expense", "month_income", "today", "last7", "category_pie",
                "budget_warning", "calendar_heatmap", "category_compare", "leaderboard")) {
            rows.add(config(code, code.equals(target) ? 1 : 0, 0));
        }
        return rows;
    }

    private StatsCategorySummaryVO categorySummary(long categoryId, String name, String icon, String amount) {
        StatsCategorySummaryVO vo = new StatsCategorySummaryVO();
        vo.setCategoryId(categoryId);
        vo.setCategoryName(name);
        vo.setCategoryIcon(icon);
        vo.setTotalAmount(new BigDecimal(amount));
        return vo;
    }

    @Test
    void ownerIsValidatedBeforeReadingAnyConfigOrBudgetData() {
        doThrow(new IllegalStateException("owner rejected")).when(ledgerService).validateLedgerOwner(9L);
        assertThrows(IllegalStateException.class, () -> service.getBundle(9L));
        verifyNoInteractions(cardMapper, budgetService, statsMapper, budgetMapper, billMapper, categoryMapper);
    }

    @Test
    void publicBundleScopesConfigToCurrentUserAndSharesSingleMonthQueryAcrossFourEnableCombinations() {
        when(cardMapper.selectList(any())).thenReturn(onlyBudgetCards(true, true));
        when(budgetService.getMonthProgress(anyLong(), anyString())).thenReturn(month(null, List.of(), "0", true));
        DashboardBundleVO both = service.getBundle(77L);
        assertNotNull(both.getMonthBudget()); assertNotNull(both.getBudgetWarning());
        verify(ledgerService).validateLedgerOwner(77L);
        verify(budgetService, times(1)).getMonthProgress(eq(77L), eq(YearMonth.now().toString()));
        ArgumentCaptor<LambdaQueryWrapperX> wrapper = ArgumentCaptor.forClass(LambdaQueryWrapperX.class);
        verify(cardMapper).selectList(wrapper.capture());
        String configSql = wrapper.getValue().getSqlSegment();
        Map<String, Object> params = wrapper.getValue().getParamNameValuePairs();
        assertTrue(configSql.contains("user_id"), "config query is user-scoped: " + configSql);
        assertTrue(params.containsValue(42L), "config query must bind LoginUserContext userId; captured=" + params);

        for (boolean enableMonth : List.of(false, true)) {
            for (boolean enableWarning : List.of(false, true)) {
                reset(cardMapper, budgetService, statsMapper);
                when(cardMapper.selectList(any())).thenReturn(onlyBudgetCards(enableMonth, enableWarning));
                when(budgetService.getMonthProgress(anyLong(), anyString())).thenReturn(month(null, List.of(), "0", false));
                DashboardBundleVO result = service.getBundle(77L);
                assertEquals(enableMonth, result.getMonthBudget() != null);
                assertEquals(enableWarning, result.getBudgetWarning() != null);
                verify(budgetService, times(enableMonth || enableWarning ? 1 : 0)).getMonthProgress(anyLong(), anyString());
            }
        }
    }

    @Test
    void warningDefaultAndExplicitTogglePlusLegacyCardDefinitionsRemainCompatible() {
        when(cardMapper.selectList(any())).thenReturn(new ArrayList<>());
        List<?> all = service.listAllCards(1L);
        assertEquals(15, all.size());
        assertEquals(10L, all.stream().filter(x -> !((com.bitledger.pojo.vo.DashboardCardVO) x).getComingSoon()).count());
        assertEquals(5L, all.stream().filter(x -> ((com.bitledger.pojo.vo.DashboardCardVO) x).getComingSoon()).count());
        com.bitledger.pojo.vo.DashboardCardVO warning = (com.bitledger.pojo.vo.DashboardCardVO) all.stream()
                .filter(x -> "budget_warning".equals(((com.bitledger.pojo.vo.DashboardCardVO) x).getCardCode())).findFirst().orElseThrow();
        assertEquals(1, warning.getEnabled()); assertFalse(warning.getComingSoon());
        // 新转真实的三张卡：默认启用且不再标记即将上线
        for (String code : List.of("calendar_heatmap", "category_compare", "leaderboard")) {
            com.bitledger.pojo.vo.DashboardCardVO row = (com.bitledger.pojo.vo.DashboardCardVO) all.stream()
                    .filter(x -> code.equals(((com.bitledger.pojo.vo.DashboardCardVO) x).getCardCode())).findFirst().orElseThrow();
            assertEquals(1, row.getEnabled(), code + " default enabled");
            assertFalse(row.getComingSoon(), code + " no longer coming soon");
        }
        when(budgetService.getMonthProgress(anyLong(), anyString())).thenReturn(month(null, List.of(), "0", false));
        when(statsMapper.selectSummary(any(), any(), any())).thenReturn(null);
        when(statsMapper.selectTrend(any(), any(), any(), any())).thenReturn(List.of());
        when(statsMapper.selectCategorySummary(any(), any(), any(), any())).thenReturn(List.of());
        when(billMapper.selectList(any())).thenReturn(List.of());
        DashboardBundleVO defaults = service.getBundle(1L);
        assertNotNull(defaults.getBudgetWarning());
        assertNotNull(defaults.getMonthBudget());
        assertNotNull(defaults.getMonthExpense()); assertNotNull(defaults.getMonthIncome());
        assertNotNull(defaults.getToday()); assertNotNull(defaults.getLast7()); assertNotNull(defaults.getCategoryPie());
        assertNotNull(defaults.getCalendarHeatmap());
        assertNotNull(defaults.getLeaderboard());
        assertNotNull(defaults.getCategoryCompare());
        verify(budgetService, times(1)).getMonthProgress(eq(1L), eq(YearMonth.now().toString()));
        List<String> realCodes = List.of("month_budget", "month_expense", "month_income", "today", "last7", "category_pie",
                "budget_warning", "calendar_heatmap", "category_compare", "leaderboard");
        List<DashboardCard> explicit = new ArrayList<>();
        for (int i = 0; i < realCodes.size(); i++) explicit.add(config(realCodes.get(i), i % 2, 20 + i));
        when(cardMapper.selectList(any())).thenReturn(explicit);
        List<com.bitledger.pojo.vo.DashboardCardVO> rows = service.listAllCards(1L);
        for (int i = 0; i < realCodes.size(); i++) {
            String code = realCodes.get(i);
            com.bitledger.pojo.vo.DashboardCardVO row = rows.stream().filter(x -> code.equals(x.getCardCode())).findFirst().orElseThrow();
            assertEquals(i % 2, row.getEnabled(), code + " explicit enabled remains unchanged");
            assertEquals(20 + i, row.getSort(), code + " explicit sort remains unchanged");
        }
    }

    @Test
    void updateEnabledPreservesExistingSortAndMergeRetainsEnabledSortUpsertSemantics() {
        DashboardCard existing = config("budget_warning", 0, 19); existing.setId(8L);
        when(cardMapper.selectOne(any())).thenReturn(existing);
        DashboardCardBO bo = new DashboardCardBO(); bo.setLedgerId(5L);
        DashboardCardBO.CardEnabled item = new DashboardCardBO.CardEnabled(); item.setCardCode("budget_warning"); item.setEnabled(1);
        bo.setItems(List.of(item)); service.updateEnabled(bo);
        ArgumentCaptor<DashboardCard> updated = ArgumentCaptor.forClass(DashboardCard.class);
        verify(cardMapper).updateById(updated.capture());
        assertEquals(8L, updated.getValue().getId()); assertEquals(1, updated.getValue().getEnabled()); assertEquals(19, updated.getValue().getSort());
        reset(cardMapper); when(cardMapper.selectOne(any())).thenReturn(existing);
        service.mergeCardConfig(42L, "budget_warning", 0, 27);
        verify(cardMapper).updateById(updated.capture());
        assertEquals(0, updated.getValue().getEnabled()); assertEquals(27, updated.getValue().getSort());
    }

    @Test
    void publicWarningCountsOverlapSeparatelyAndPassesOriginalBigDecimals() {
        BudgetProgressVO total = progress(10, 0, "", "100.001", "101.234", "-1.233", "1.0123", true);
        BudgetProgressVO category = progress(11, 4, "餐饮", "50.005", "40.004", "10.001", "0.8000", false);
        when(cardMapper.selectList(any())).thenReturn(onlyBudgetCards(false, true));
        when(budgetService.getMonthProgress(anyLong(), anyString())).thenReturn(month(total, List.of(category), "140.00", true));
        DashboardBundleVO result = service.getBundle(77L);
        BudgetWarningCardVO warning = result.getBudgetWarning();
        assertEquals(2, warning.getWarningCount()); assertEquals(2, warning.getItems().size());
        assertSame(total, warning.getItems().get(0)); assertSame(category, warning.getItems().get(1));
        assertEquals(new BigDecimal("100.001"), warning.getItems().get(0).getBudgetAmount());
        assertEquals(new BigDecimal("101.234"), warning.getItems().get(0).getSpentAmount());
        assertEquals(new BigDecimal("-1.233"), warning.getItems().get(0).getRemainAmount());
        verify(statsMapper, never()).selectSummary(any(), any(), any());
    }

    @Test
    void oldMonthBudgetTotalPriorityAndCategoryFallbackSemanticsStayUnchanged() {
        BudgetProgressVO category = progress(3, 6, "交通", "20.126", "7.111", "13.015", "0.35", false);
        when(cardMapper.selectList(any())).thenReturn(onlyBudgetCards(true, false));
        when(budgetService.getMonthProgress(anyLong(), anyString())).thenReturn(month(null, List.of(category), "31.777", true));
        var fallback = service.getBundle(77L).getMonthBudget();
        assertEquals(new BigDecimal("20.13"), fallback.getBudget());
        assertEquals(new BigDecimal("31.78"), fallback.getSpent());
        assertEquals(new BigDecimal("-11.65"), fallback.getRemaining());
        assertEquals(100, fallback.getPercent());
        assertEquals("交通", fallback.getCategories().get(0).getName());
        assertEquals(new BigDecimal("7.11"), fallback.getCategories().get(0).getSpent());

        BudgetProgressVO total = progress(4, 0, "", "80", "30", "50", "0.375", false);
        when(budgetService.getMonthProgress(anyLong(), anyString())).thenReturn(month(total, List.of(category), "99", true));
        var totalCard = service.getBundle(77L).getMonthBudget();
        assertEquals(new BigDecimal("80.00"), totalCard.getBudget()); assertEquals(new BigDecimal("30.00"), totalCard.getSpent());
        assertEquals(new BigDecimal("50.00"), totalCard.getRemaining());
    }

    @Test
    void warningHandlesNoBudgetNormalZeroBudgetOverFlagAndFullStableTopThreeOrder() {
        when(cardMapper.selectList(any())).thenReturn(onlyBudgetCards(false, true));
        when(budgetService.getMonthProgress(anyLong(), anyString())).thenReturn(month(null, List.of(), "0", false));
        assertEquals(0, service.getBundle(7L).getBudgetWarning().getWarningCount());
        BudgetProgressVO below = progress(9, 9, "below", "100", "79.99", "20.01", "0.7999", false);
        BudgetProgressVO at80 = progress(8, 8, "80", "100", "80", "20", "0.8000", false);
        BudgetProgressVO exhausted = progress(7, 7, "100", "100", "100", "0", "1.0000", false);
        BudgetProgressVO zeroBudget = progress(6, 6, "zero", "0", "1", "-1", "0", true);
        BudgetProgressVO extra = progress(5, 5, "extra", "100", "90", "10", "0.9000", false);
        when(budgetService.getMonthProgress(anyLong(), anyString())).thenReturn(month(null, List.of(below, at80, exhausted, zeroBudget, extra), "0", true));
        BudgetWarningCardVO warning = service.getBundle(7L).getBudgetWarning();
        assertEquals(4, warning.getWarningCount()); assertEquals(1, warning.getRemainingCount());
        assertEquals(List.of(6L, 7L, 5L), warning.getItems().stream().map(BudgetProgressVO::getBudgetId).toList());
        when(budgetService.getMonthProgress(anyLong(), anyString())).thenReturn(month(null, List.of(), "0", true));
        assertEquals(0, service.getBundle(7L).getBudgetWarning().getWarningCount());
        BudgetProgressVO tieHigh = progress(10, 1, "", "100", "80", "20", "0.8000", false);
        BudgetProgressVO tieLow = progress(3, 2, "", "100", "80", "20", "0.8000", false);
        BudgetProgressVO tieMiddle = progress(8, 3, "", "100", "80", "20", "0.8000", false);
        when(budgetService.getMonthProgress(anyLong(), anyString())).thenReturn(month(null, List.of(tieHigh, tieLow, tieMiddle), "0", true));
        assertEquals(List.of(3L, 8L, 10L), service.getBundle(7L).getBudgetWarning().getItems().stream()
                .map(BudgetProgressVO::getBudgetId).toList());
        when(budgetService.getMonthProgress(anyLong(), anyString())).thenReturn(null);
        assertNull(service.getBundle(7L).getBudgetWarning());
    }

    @Test
    void calendarHeatmapKeepsEveryDayOfMonthAndFillsMissingDaysWithZero() {
        YearMonth month = YearMonth.now();
        when(cardMapper.selectList(any())).thenReturn(onlyEnabled("calendar_heatmap"));
        StatsSummaryVO summary = new StatsSummaryVO();
        summary.setTotalExpense(new BigDecimal("125.5"));
        summary.setTotalIncome(new BigDecimal("300"));
        when(statsMapper.selectSummary(any(), any(), any())).thenReturn(summary);
        StatsTrendVO first = new StatsTrendVO();
        first.setPeriod(month.atDay(1).toString());
        first.setExpenseAmount(new BigDecimal("20.125"));
        StatsTrendVO third = new StatsTrendVO();
        third.setPeriod(month.atDay(3).toString());
        third.setIncomeAmount(new BigDecimal("100"));
        when(statsMapper.selectTrend(eq(1L), eq("day"), any(), any())).thenReturn(List.of(first, third));

        CalendarHeatmapCardVO vo = service.getBundle(1L).getCalendarHeatmap();
        assertEquals(month.toString(), vo.getMonth());
        assertEquals(new BigDecimal("125.50"), vo.getTotalExpense());
        assertEquals(new BigDecimal("300.00"), vo.getTotalIncome());
        assertEquals(month.lengthOfMonth(), vo.getDays().size());
        assertEquals(month.atDay(1).toString(), vo.getDays().get(0).getDate());
        assertEquals(new BigDecimal("20.13"), vo.getDays().get(0).getExpense());
        assertEquals(new BigDecimal("0.00"), vo.getDays().get(0).getIncome());
        // 2 号无账单：补 0 而不是缺失
        assertEquals(month.atDay(2).toString(), vo.getDays().get(1).getDate());
        assertEquals(0, vo.getDays().get(1).getExpense().compareTo(BigDecimal.ZERO));
        assertEquals(month.atDay(3).toString(), vo.getDays().get(2).getDate());
        assertEquals(new BigDecimal("100.00"), vo.getDays().get(2).getIncome());
        assertEquals(month.atDay(month.lengthOfMonth()).toString(), vo.getDays().get(vo.getDays().size() - 1).getDate());
        // 空数据：仍返回整月 0 值
        when(statsMapper.selectSummary(any(), any(), any())).thenReturn(null);
        when(statsMapper.selectTrend(any(), any(), any(), any())).thenReturn(null);
        CalendarHeatmapCardVO empty = service.getBundle(1L).getCalendarHeatmap();
        assertEquals(month.lengthOfMonth(), empty.getDays().size());
        assertEquals(0, empty.getTotalExpense().compareTo(BigDecimal.ZERO));
        assertEquals(0, empty.getDays().get(0).getExpense().compareTo(BigDecimal.ZERO));
    }

    @Test
    void leaderboardKeepsTopEightRowsWithPercentAndUncategorizedFallback() {
        when(cardMapper.selectList(any())).thenReturn(onlyEnabled("leaderboard"));
        List<StatsCategorySummaryVO> rows = new ArrayList<>();
        for (int i = 9; i >= 1; i--) {
            // 8 号行模拟分类被删除（名称为空）以覆盖兜底
            rows.add(i == 8 ? categorySummary(i, null, null, String.valueOf(i * 10))
                    : categorySummary(i, "分类" + i, "icon" + i, String.valueOf(i * 10)));
        }
        when(statsMapper.selectCategorySummary(eq(1L), eq(1), any(), any())).thenReturn(rows);
        LeaderboardCardVO vo = service.getBundle(1L).getLeaderboard();
        assertEquals(YearMonth.now().toString(), vo.getMonth());
        assertEquals(new BigDecimal("450.00"), vo.getTotalExpense());
        assertEquals(8, vo.getItems().size());
        LeaderboardCardVO.Item top = vo.getItems().get(0);
        assertEquals(9L, top.getCategoryId());
        assertEquals("分类9", top.getName());
        assertEquals("icon9", top.getIcon());
        assertEquals(new BigDecimal("90.00"), top.getAmount());
        assertEquals(20.0, top.getPercent().doubleValue());
        LeaderboardCardVO.Item fallback = vo.getItems().get(1);
        assertEquals("未分类", fallback.getName());
        assertEquals("", fallback.getIcon());
        // 第 9 名（10 元）不进入 Top 8
        assertEquals(2L, vo.getItems().get(7).getCategoryId());
        // 空数据：空列表且合计 0
        when(statsMapper.selectCategorySummary(any(), any(), any(), any())).thenReturn(List.of());
        LeaderboardCardVO empty = service.getBundle(1L).getLeaderboard();
        assertTrue(empty.getItems().isEmpty());
        assertEquals(0, empty.getTotalExpense().compareTo(BigDecimal.ZERO));
    }

    @Test
    void categoryCompareSplitsIncreaseAndDecreaseTopFiveWithMissingLastMonth() {
        when(cardMapper.selectList(any())).thenReturn(onlyEnabled("category_compare"));
        List<StatsCategorySummaryVO> currentRows = List.of(
                categorySummary(1, "餐饮", "canyin", "100"),
                categorySummary(2, "交通", "", "50"),
                categorySummary(3, "购物", "", "20.005"));
        List<StatsCategorySummaryVO> lastRows = List.of(
                categorySummary(1, "餐饮", "canyin", "60"),
                categorySummary(2, "交通", "", "50"),
                categorySummary(4, "住房", "", "30"));
        when(statsMapper.selectCategorySummary(any(), any(), any(), any())).thenReturn(currentRows, lastRows);
        CategoryCompareCardVO vo = service.getBundle(1L).getCategoryCompare();
        assertEquals(YearMonth.now().toString(), vo.getMonth());
        assertEquals(YearMonth.now().minusMonths(1).toString(), vo.getLastMonth());
        // 增加：餐饮 +40、购物 +20.01；差额为 0 的交通不出现
        assertEquals(2, vo.getIncreased().size());
        assertEquals("餐饮", vo.getIncreased().get(0).getName());
        assertEquals(new BigDecimal("100.00"), vo.getIncreased().get(0).getAmount());
        assertEquals(new BigDecimal("60.00"), vo.getIncreased().get(0).getLastMonthAmount());
        assertEquals(new BigDecimal("40.00"), vo.getIncreased().get(0).getDiff());
        assertEquals("购物", vo.getIncreased().get(1).getName());
        assertEquals(new BigDecimal("20.01"), vo.getIncreased().get(1).getDiff());
        // 减少：住房 -30
        assertEquals(1, vo.getDecreased().size());
        assertEquals("住房", vo.getDecreased().get(0).getName());
        assertEquals(0, vo.getDecreased().get(0).getAmount().compareTo(BigDecimal.ZERO));
        assertEquals(new BigDecimal("-30.00"), vo.getDecreased().get(0).getDiff());

        // 上月无数据：本月所有分类都算增加，减少组为空
        when(statsMapper.selectCategorySummary(any(), any(), any(), any())).thenReturn(currentRows, List.of());
        CategoryCompareCardVO noLast = service.getBundle(1L).getCategoryCompare();
        assertEquals(3, noLast.getIncreased().size());
        assertTrue(noLast.getDecreased().isEmpty());

        // 超过 5 项只保留差额最大的 5 项
        List<StatsCategorySummaryVO> many = new ArrayList<>();
        for (int i = 1; i <= 6; i++) many.add(categorySummary(i, "分类" + i, "", String.valueOf(i * 10)));
        when(statsMapper.selectCategorySummary(any(), any(), any(), any())).thenReturn(many, List.of());
        CategoryCompareCardVO capped = service.getBundle(1L).getCategoryCompare();
        assertEquals(5, capped.getIncreased().size());
        assertEquals("分类6", capped.getIncreased().get(0).getName());
        assertEquals("分类2", capped.getIncreased().get(4).getName());
    }
}
