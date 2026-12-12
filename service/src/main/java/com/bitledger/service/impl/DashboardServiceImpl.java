package com.bitledger.service.impl;

import com.bitledger.mapper.BillMapper;
import com.bitledger.mapper.BudgetMapper;
import com.bitledger.mapper.CategoryMapper;
import com.bitledger.mapper.DashboardCardMapper;
import com.bitledger.mapper.LambdaQueryWrapperX;
import com.bitledger.mapper.StatsMapper;
import com.bitledger.pojo.Bill;
import com.bitledger.pojo.Category;
import com.bitledger.pojo.DashboardCard;
import com.bitledger.pojo.bo.DashboardCardBO;
import com.bitledger.pojo.vo.BudgetMonthVO;
import com.bitledger.pojo.vo.BudgetProgressVO;
import com.bitledger.pojo.vo.DashboardCardVO;
import com.bitledger.pojo.vo.StatsCategorySummaryVO;
import com.bitledger.pojo.vo.StatsSummaryVO;
import com.bitledger.pojo.vo.StatsTrendVO;
import com.bitledger.pojo.vo.dashboard.CategoryPieCardVO;
import com.bitledger.pojo.vo.dashboard.BudgetWarningCardVO;
import com.bitledger.pojo.vo.dashboard.CalendarHeatmapCardVO;
import com.bitledger.pojo.vo.dashboard.CategoryCompareCardVO;
import com.bitledger.pojo.vo.dashboard.DashboardBundleVO;
import com.bitledger.pojo.vo.dashboard.Last7DaysCardVO;
import com.bitledger.pojo.vo.dashboard.LeaderboardCardVO;
import com.bitledger.pojo.vo.dashboard.MonthBudgetCardVO;
import com.bitledger.pojo.vo.dashboard.MonthSimpleCardVO;
import com.bitledger.pojo.vo.dashboard.TodayCardVO;
import com.bitledger.service.BudgetService;
import com.bitledger.service.DashboardService;
import com.bitledger.service.LedgerService;
import com.bitledger.service.LoginUserContext;
import com.bitledger.utils.MoneyUtils;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 首页数据小卡片 Service 实现
 */
@Service
public class DashboardServiceImpl implements DashboardService {

    /**
     * 类型：支出
     */
    private static final int TYPE_EXPENSE = 1;

    /**
     * 类型：收入
     */
    private static final int TYPE_INCOME = 2;

    /**
     * 日期格式（近 7 日键，yyyy-MM-dd）
     */
    private static final DateTimeFormatter DATE_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    /**
     * 近 7 日卡片的天数
     */
    private static final int LAST_7_DAYS = 7;

    /**
     * 分类占比 top 数量
     */
    private static final int CATEGORY_TOP_N = 5;

    /**
     * 分类排行展示项数
     */
    private static final int LEADERBOARD_TOP_N = 8;

    /**
     * 分类对比展示项数（增 / 减各 Top N）
     */
    private static final int CATEGORY_COMPARE_TOP_N = 5;

    /** 首页预算预警最多展示项数 */
    private static final int BUDGET_WARNING_TOP_N = 3;

    /**
     * 15 张卡片定义（10 真实 + 5 占位）
     */
    private static final List<CardDef> CARD_DEFS = buildCardDefs();

    @Resource
    private DashboardCardMapper dashboardCardMapper;

    @Resource
    private StatsMapper statsMapper;

    @Resource
    private BudgetMapper budgetMapper;

    @Resource
    private BillMapper billMapper;

    @Resource
    private CategoryMapper categoryMapper;

    @Resource
    private LedgerService ledgerService;

    @Resource
    private BudgetService budgetService;

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public DashboardBundleVO getBundle(Long ledgerId) {
        // 校验账本归属
        ledgerService.validateLedgerOwner(ledgerId);
        Long userId = LoginUserContext.getUserId();
        // 卡片启用状态（无记录时按默认：10 真实启用 + 5 占位禁用）
        Map<String, CardDef> defsByCode = CARD_DEFS.stream()
                .collect(Collectors.toMap(CardDef::getCode, d -> d));
        List<DashboardCard> configs = loadConfigs(userId);
        Set<String> enabledCodes = resolveEnabled(configs, defsByCode);
        YearMonth current = YearMonth.now();
        String month = current.toString();
        BudgetMonthVO budgetMonth = null;
        if (enabledCodes.contains("month_budget") || enabledCodes.contains("budget_warning")) {
            budgetMonth = budgetService.getMonthProgress(ledgerId, month);
        }
        // 组装聚合 VO，仅真实且启用的卡填充数据
        DashboardBundleVO vo = new DashboardBundleVO();
        if (enabledCodes.contains("month_budget")) {
            vo.setMonthBudget(buildMonthBudget(budgetMonth));
        }
        if (enabledCodes.contains("budget_warning")) {
            vo.setBudgetWarning(buildBudgetWarning(budgetMonth, month));
        }
        if (enabledCodes.contains("month_expense")) {
            vo.setMonthExpense(buildMonthSimple(ledgerId, TYPE_EXPENSE));
        }
        if (enabledCodes.contains("month_income")) {
            vo.setMonthIncome(buildMonthSimple(ledgerId, TYPE_INCOME));
        }
        if (enabledCodes.contains("today")) {
            vo.setToday(buildToday(ledgerId));
        }
        if (enabledCodes.contains("last7")) {
            vo.setLast7(buildLast7(ledgerId));
        }
        if (enabledCodes.contains("category_pie")) {
            vo.setCategoryPie(buildCategoryPie(ledgerId));
        }
        if (enabledCodes.contains("calendar_heatmap")) {
            vo.setCalendarHeatmap(buildCalendarHeatmap(ledgerId, current));
        }
        if (enabledCodes.contains("leaderboard")) {
            vo.setLeaderboard(buildLeaderboard(ledgerId, current));
        }
        if (enabledCodes.contains("category_compare")) {
            vo.setCategoryCompare(buildCategoryCompare(ledgerId, current));
        }
        vo.setEnabledCodes(new ArrayList<>(enabledCodes));
        return vo;
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public List<DashboardCardVO> listAllCards(Long ledgerId) {
        // 校验账本归属
        ledgerService.validateLedgerOwner(ledgerId);
        Long userId = LoginUserContext.getUserId();
        List<DashboardCard> configs = loadConfigs(userId);
        Map<String, Integer> enabledMap = configs.stream()
                .collect(Collectors.toMap(DashboardCard::getCardCode,
                        c -> c.getEnabled() == null ? 0 : c.getEnabled(), (a, b) -> a));
        Map<String, Integer> sortMap = configs.stream()
                .collect(Collectors.toMap(DashboardCard::getCardCode,
                        c -> c.getSort() == null ? 0 : c.getSort(), (a, b) -> a));
        List<DashboardCardVO> result = new ArrayList<>();
        for (CardDef def : CARD_DEFS) {
            DashboardCardVO vo = new DashboardCardVO();
            vo.setCardCode(def.getCode());
            vo.setCardName(def.getName());
            vo.setCardCategory(def.getCategory());
            vo.setComingSoon(!def.isReal());
            // 未显式配置的卡沿用默认状态（真实启用 + 占位禁用），仅显式写入的卡以配置为准
            vo.setEnabled(enabledMap.getOrDefault(def.getCode(), def.isReal() ? 1 : 0));
            vo.setSort(sortMap.getOrDefault(def.getCode(), 0));
            // 管理页不填真实数据
            vo.setData(null);
            result.add(vo);
        }
        result.sort(Comparator.comparingInt(DashboardCardVO::getSort));
        return result;
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public void updateEnabled(DashboardCardBO bo) {
        // 校验账本归属
        ledgerService.validateLedgerOwner(bo.getLedgerId());
        Long userId = LoginUserContext.getUserId();
        if (bo.getItems() == null || bo.getItems().isEmpty()) {
            return;
        }
        for (DashboardCardBO.CardEnabled item : bo.getItems()) {
            if (item == null || item.getCardCode() == null || item.getCardCode().isEmpty()) {
                continue;
            }
            // 开关仅提交 {cardCode, enabled} 时 sort 为空，必须保留每项当前 sort，避免被重置为 0
            Integer sort = item.getSort();
            if (sort == null) {
                sort = getExistingSort(userId, item.getCardCode());
            }
            upsertCard(userId, item.getCardCode(), item.getEnabled() == null ? 0 : item.getEnabled(), sort);
        }
    }

    /**
     * 列出全部已知卡片编码（含真实与占位卡），用于备份导入的已知 code 校验
     */
    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public List<String> listKnownCardCodes() {
        List<String> codes = new ArrayList<>();
        for (CardDef def : CARD_DEFS) {
            codes.add(def.getCode());
        }
        return codes;
    }

    /**
     * 按 cardCode 将卡片配置合并到指定用户（用户级；存在则覆盖 enabled/sort，不存在则插入）。
     * <p>与 {@link #updateEnabled} 的 upsert 语义一致，供备份导入复用（不信任账本级概念）。
     */
    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public void mergeCardConfig(Long userId, String cardCode, int enabled, int sort) {
        if (userId == null || cardCode == null || cardCode.isEmpty()) {
            return;
        }
        DashboardCard existing = dashboardCardMapper.selectOne(new LambdaQueryWrapperX<DashboardCard>()
                .eq(DashboardCard::getUserId, userId)
                .eq(DashboardCard::getCardCode, cardCode)
                .eq(DashboardCard::getDeleted, false));
        if (existing != null) {
            DashboardCard update = new DashboardCard();
            update.setId(existing.getId());
            update.setEnabled(enabled);
            update.setSort(sort);
            dashboardCardMapper.updateById(update);
        } else {
            DashboardCard card = new DashboardCard();
            card.setUserId(userId);
            card.setCardCode(cardCode);
            card.setEnabled(enabled);
            card.setSort(sort);
            dashboardCardMapper.insert(card);
        }
    }

    /**
     * 查询用户某张卡片已有的排序值（未配置过时返回 0）
     */
    private int getExistingSort(Long userId, String cardCode) {
        DashboardCard existing = dashboardCardMapper.selectOne(new LambdaQueryWrapperX<DashboardCard>()
                .eq(DashboardCard::getUserId, userId)
                .eq(DashboardCard::getCardCode, cardCode)
                .eq(DashboardCard::getDeleted, false));
        return existing == null || existing.getSort() == null ? 0 : existing.getSort();
    }

    /**
     * 加载当前用户全部卡片配置
     */
    private List<DashboardCard> loadConfigs(Long userId) {
        if (userId == null) {
            return new ArrayList<>();
        }
        return dashboardCardMapper.selectList(new LambdaQueryWrapperX<DashboardCard>()
                .eq(DashboardCard::getUserId, userId)
                .in(DashboardCard::getCardCode, CARD_DEFS.stream().map(CardDef::getCode).collect(Collectors.toList()))
                .eq(DashboardCard::getDeleted, false));
    }

    /**
     * 解析启用卡片编码集合（仅真实且启用；占位卡即便 enabled=1 也不计入）
     */
    private Set<String> resolveEnabled(List<DashboardCard> configs, Map<String, CardDef> defsByCode) {
        Map<String, Integer> enabledMap = new HashMap<>();
        if (configs != null) {
            for (DashboardCard c : configs) {
                enabledMap.put(c.getCardCode(), c.getEnabled() == null ? 0 : c.getEnabled());
            }
        }
        return CARD_DEFS.stream()
                .filter(CardDef::isReal)
                // 未显式配置的真实卡默认启用，仅显式置 0 时关闭
                .filter(d -> enabledMap.getOrDefault(d.getCode(), 1) == 1)
                .map(CardDef::getCode)
                .collect(Collectors.toSet());
    }

    /**
     * 单张卡片配置写入（存在则更新，不存在则插入）
     */
    private void upsertCard(Long userId, String cardCode, int enabled, int sort) {
        DashboardCard existing = dashboardCardMapper.selectOne(new LambdaQueryWrapperX<DashboardCard>()
                .eq(DashboardCard::getUserId, userId)
                .eq(DashboardCard::getCardCode, cardCode)
                .eq(DashboardCard::getDeleted, false));
        if (existing != null) {
            DashboardCard update = new DashboardCard();
            update.setId(existing.getId());
            update.setEnabled(enabled);
            update.setSort(sort);
            dashboardCardMapper.updateById(update);
        } else {
            DashboardCard card = new DashboardCard();
            card.setUserId(userId);
            card.setCardCode(cardCode);
            card.setEnabled(enabled);
            card.setSort(sort);
            dashboardCardMapper.insert(card);
        }
    }

    /**
     * 本月预算卡：复用 BudgetService 的月度预算进度
     */
    private MonthBudgetCardVO buildMonthBudget(BudgetMonthVO budgetMonth) {
        MonthBudgetCardVO vo = new MonthBudgetCardVO();
        // 预算总额：整账本预算优先，否则汇总各分类预算
        BigDecimal budget;
        BigDecimal spent;
        if (budgetMonth == null) {
            budget = BigDecimal.ZERO;
            spent = BigDecimal.ZERO;
        } else {
            BudgetProgressVO totalVO = budgetMonth.getTotalVO();
            if (totalVO != null) {
                budget = totalVO.getBudgetAmount();
                spent = totalVO.getSpentAmount();
            } else {
                budget = budgetMonth.getCategoryList().stream()
                        .map(BudgetProgressVO::getBudgetAmount)
                        .filter(Objects::nonNull)
                        .reduce(BigDecimal.ZERO, BigDecimal::add);
                spent = budgetMonth.getTotalSpentAmount();
            }
        }
        budget = MoneyUtils.priceScale(budget);
        spent = MoneyUtils.priceScale(spent);
        vo.setBudget(budget);
        vo.setSpent(spent);
        vo.setRemaining(MoneyUtils.priceSubtract(budget, spent));
        // 进度百分比 0-100
        int percent = budget.compareTo(BigDecimal.ZERO) > 0
                ? Math.min(100, spent.multiply(BigDecimal.valueOf(100)).divide(budget, 0, RoundingMode.HALF_UP).intValue())
                : 0;
        vo.setPercent(percent);
        // 分类预算
        List<MonthBudgetCardVO.CategoryBudget> categories = new ArrayList<>();
        if (budgetMonth != null && budgetMonth.getCategoryList() != null) {
            for (BudgetProgressVO p : budgetMonth.getCategoryList()) {
                MonthBudgetCardVO.CategoryBudget cb = new MonthBudgetCardVO.CategoryBudget();
                cb.setName(p.getCategoryName());
                cb.setSpent(MoneyUtils.priceScale(p.getSpentAmount()));
                cb.setBudget(MoneyUtils.priceScale(p.getBudgetAmount()));
                categories.add(cb);
            }
        }
        vo.setCategories(categories);
        return vo;
    }

    /** 预算预警仅筛选 BudgetService 已计算的进度，不重新统计账单。 */
    private BudgetWarningCardVO buildBudgetWarning(BudgetMonthVO budgetMonth, String month) {
        if (budgetMonth == null || budgetMonth.getCategoryList() == null || budgetMonth.getHasBudget() == null) {
            return null;
        }
        BudgetWarningCardVO vo = new BudgetWarningCardVO();
        vo.setMonth(month);
        vo.setHasBudget(budgetMonth.getHasBudget());
        List<BudgetProgressVO> warnings = new ArrayList<>();
        if (Boolean.TRUE.equals(budgetMonth.getHasBudget())) {
            if (budgetMonth.getTotalVO() != null && isBudgetWarning(budgetMonth.getTotalVO())) {
                warnings.add(budgetMonth.getTotalVO());
            }
            for (BudgetProgressVO progress : budgetMonth.getCategoryList()) {
                if (progress != null && isBudgetWarning(progress)) warnings.add(progress);
            }
        }
        warnings.sort(Comparator
                .comparingInt((BudgetProgressVO p) -> Boolean.TRUE.equals(p.getOverBudget()) ? 0
                        : p.getRatio() != null && p.getRatio().compareTo(BigDecimal.ONE) >= 0 ? 1 : 2)
                .thenComparing(BudgetProgressVO::getRatio, Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(BudgetProgressVO::getBudgetId, Comparator.nullsLast(Comparator.naturalOrder())));
        vo.setWarningCount(warnings.size());
        vo.setRemainingCount(Math.max(0, warnings.size() - BUDGET_WARNING_TOP_N));
        vo.setItems(new ArrayList<>(warnings.subList(0, Math.min(warnings.size(), BUDGET_WARNING_TOP_N))));
        return vo;
    }

    private boolean isBudgetWarning(BudgetProgressVO progress) {
        return Boolean.TRUE.equals(progress.getOverBudget())
                || progress.getRatio() != null && progress.getRatio().compareTo(new BigDecimal("0.8")) >= 0;
    }

    /**
     * 本月支出 / 本月收入卡：复用 StatsMapper 月度汇总
     */
    private MonthSimpleCardVO buildMonthSimple(Long ledgerId, int type) {
        YearMonth current = YearMonth.now();
        YearMonth last = current.minusMonths(1);
        StatsSummaryVO cur = statsMapper.selectSummary(ledgerId,
                current.atDay(1).atStartOfDay(), current.plusMonths(1).atDay(1).atStartOfDay());
        StatsSummaryVO prev = statsMapper.selectSummary(ledgerId,
                last.atDay(1).atStartOfDay(), current.atDay(1).atStartOfDay());
        BigDecimal amount = type == TYPE_EXPENSE
                ? (cur == null ? BigDecimal.ZERO : cur.getTotalExpense())
                : (cur == null ? BigDecimal.ZERO : cur.getTotalIncome());
        BigDecimal lastAmount = type == TYPE_EXPENSE
                ? (prev == null ? BigDecimal.ZERO : prev.getTotalExpense())
                : (prev == null ? BigDecimal.ZERO : prev.getTotalIncome());
        MonthSimpleCardVO vo = new MonthSimpleCardVO();
        vo.setAmount(MoneyUtils.priceScale(amount));
        vo.setLastMonthAmount(MoneyUtils.priceScale(lastAmount));
        vo.setGrowthPercent(growthPercent(amount, lastAmount));
        return vo;
    }

    /**
     * 今日卡：lambda 查 bill 表今日收支
     */
    private TodayCardVO buildToday(Long ledgerId) {
        LocalDate today = LocalDate.now();
        LocalDateTime todayStart = today.atStartOfDay();
        LocalDateTime tomorrowStart = today.plusDays(1).atStartOfDay();
        List<Bill> bills = queryBills(ledgerId, todayStart, tomorrowStart);
        BigDecimal expense = BigDecimal.ZERO;
        BigDecimal income = BigDecimal.ZERO;
        int statCount = 0;
        for (Bill bill : bills) {
            // 不计入收支的账单跳过累加，也不计入参与统计的条数
            if (bill.getExcludeFromStat() != null && bill.getExcludeFromStat() == 1) {
                continue;
            }
            statCount++;
            BigDecimal amount = bill.getAmount() == null ? BigDecimal.ZERO : bill.getAmount();
            if (TYPE_EXPENSE == bill.getType()) {
                expense = expense.add(amount);
            } else if (TYPE_INCOME == bill.getType()) {
                income = income.add(amount);
            }
        }
        // 昨日支出用于环比
        LocalDate yesterday = today.minusDays(1);
        List<Bill> yesterdayBills = queryBills(ledgerId, yesterday.atStartOfDay(), todayStart);
        BigDecimal yesterdayExpense = BigDecimal.ZERO;
        for (Bill bill : yesterdayBills) {
            // 不计入收支的账单跳过累加
            if (bill.getExcludeFromStat() != null && bill.getExcludeFromStat() == 1) {
                continue;
            }
            if (TYPE_EXPENSE == bill.getType() && bill.getAmount() != null) {
                yesterdayExpense = yesterdayExpense.add(bill.getAmount());
            }
        }
        TodayCardVO vo = new TodayCardVO();
        vo.setExpense(MoneyUtils.priceScale(expense));
        vo.setIncome(MoneyUtils.priceScale(income));
        vo.setBillCount(statCount);
        vo.setYesterdayExpense(MoneyUtils.priceScale(yesterdayExpense));
        vo.setGrowthPercent(growthPercent(expense, yesterdayExpense));
        return vo;
    }

    /**
     * 近 7 日卡：lambda 查最近 7 天账单按日分组
     */
    private Last7DaysCardVO buildLast7(Long ledgerId) {
        LocalDate today = LocalDate.now();
        LocalDate startDate = today.minusDays(LAST_7_DAYS - 1);
        List<Bill> bills = queryBills(ledgerId, startDate.atStartOfDay(), today.plusDays(1).atStartOfDay());
        // 按日期分组统计收支
        Map<String, BigDecimal[]> byDate = new HashMap<>();
        for (Bill bill : bills) {
            // 不计入收支的账单跳过累加
            if (bill.getExcludeFromStat() != null && bill.getExcludeFromStat() == 1) {
                continue;
            }
            String date = bill.getBillTime().toLocalDate().format(DATE_FORMATTER);
            BigDecimal[] pair = byDate.computeIfAbsent(date, k -> new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO});
            BigDecimal amount = bill.getAmount() == null ? BigDecimal.ZERO : bill.getAmount();
            if (TYPE_EXPENSE == bill.getType()) {
                pair[0] = pair[0].add(amount);
            } else if (TYPE_INCOME == bill.getType()) {
                pair[1] = pair[1].add(amount);
            }
        }
        // 补全每一天（升序）
        List<Last7DaysCardVO.DayPoint> points = new ArrayList<>();
        BigDecimal totalExpense = BigDecimal.ZERO;
        BigDecimal totalIncome = BigDecimal.ZERO;
        LocalDate cursor = startDate;
        for (int i = 0; i < LAST_7_DAYS; i++) {
            String date = cursor.format(DATE_FORMATTER);
            BigDecimal[] pair = byDate.getOrDefault(date, new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO});
            Last7DaysCardVO.DayPoint point = new Last7DaysCardVO.DayPoint();
            point.setDate(date.substring(5)); // MM-DD
            point.setExpense(MoneyUtils.priceScale(pair[0]));
            point.setIncome(MoneyUtils.priceScale(pair[1]));
            points.add(point);
            totalExpense = totalExpense.add(pair[0]);
            totalIncome = totalIncome.add(pair[1]);
            cursor = cursor.plusDays(1);
        }
        Last7DaysCardVO vo = new Last7DaysCardVO();
        vo.setTotalExpense(MoneyUtils.priceScale(totalExpense));
        vo.setTotalIncome(MoneyUtils.priceScale(totalIncome));
        vo.setAvgDailyExpense(MoneyUtils.priceDivide(totalExpense, BigDecimal.valueOf(LAST_7_DAYS)));
        vo.setPoints(points);
        return vo;
    }

    /**
     * 分类占比卡：lambda 查当月 type=1 按 categoryId 分组聚合，top 5 其余合并为"其他"
     */
    private CategoryPieCardVO buildCategoryPie(Long ledgerId) {
        YearMonth current = YearMonth.now();
        List<Bill> bills = billMapper.selectList(new LambdaQueryWrapperX<Bill>()
                .eq(Bill::getLedgerId, ledgerId)
                .eq(Bill::getType, TYPE_EXPENSE)
                .ge(Bill::getBillTime, current.atDay(1).atStartOfDay())
                .lt(Bill::getBillTime, current.plusMonths(1).atDay(1).atStartOfDay()));
        // 按分类聚合金额
        Map<Long, BigDecimal> byCategory = new HashMap<>();
        BigDecimal totalExpense = BigDecimal.ZERO;
        for (Bill bill : bills) {
            // 不计入收支的账单跳过累加
            if (bill.getExcludeFromStat() != null && bill.getExcludeFromStat() == 1) {
                continue;
            }
            BigDecimal amount = bill.getAmount() == null ? BigDecimal.ZERO : bill.getAmount();
            Long categoryId = bill.getCategoryId() == null ? 0L : bill.getCategoryId();
            byCategory.merge(categoryId, amount, BigDecimal::add);
            totalExpense = totalExpense.add(amount);
        }
        // 金额降序
        List<Map.Entry<Long, BigDecimal>> sorted = byCategory.entrySet().stream()
                .sorted(Map.Entry.<Long, BigDecimal>comparingByValue().reversed())
                .collect(Collectors.toList());
        List<CategoryPieCardVO.Slice> slices = new ArrayList<>();
        BigDecimal otherAmount = BigDecimal.ZERO;
        int shown = 0;
        for (Map.Entry<Long, BigDecimal> entry : sorted) {
            if (shown < CATEGORY_TOP_N) {
                CategoryPieCardVO.Slice slice = new CategoryPieCardVO.Slice();
                Category category = categoryMapper.selectById(entry.getKey());
                slice.setName(category == null ? "未分类" : category.getName());
                slice.setIcon(category == null ? "" : category.getIcon());
                slice.setAmount(MoneyUtils.priceScale(entry.getValue()));
                slice.setPercent(percentOf(entry.getValue(), totalExpense));
                slices.add(slice);
                shown++;
            } else {
                otherAmount = otherAmount.add(entry.getValue());
            }
        }
        if (otherAmount.compareTo(BigDecimal.ZERO) > 0) {
            CategoryPieCardVO.Slice other = new CategoryPieCardVO.Slice();
            other.setName("其他");
            other.setIcon("");
            other.setAmount(MoneyUtils.priceScale(otherAmount));
            other.setPercent(percentOf(otherAmount, totalExpense));
            slices.add(other);
        }
        CategoryPieCardVO vo = new CategoryPieCardVO();
        vo.setSlices(slices);
        vo.setTotalExpense(MoneyUtils.priceScale(totalExpense));
        return vo;
    }

    /**
     * 记账日历热力图卡：与 /stats/calendar-month 同口径（StatsMapper 按月汇总 + 按日趋势），
     * 补全当月 1 号至月末每一天，空日为 0。
     */
    private CalendarHeatmapCardVO buildCalendarHeatmap(Long ledgerId, YearMonth current) {
        LocalDateTime start = current.atDay(1).atStartOfDay();
        LocalDateTime end = current.plusMonths(1).atDay(1).atStartOfDay();
        StatsSummaryVO summary = statsMapper.selectSummary(ledgerId, start, end);
        List<StatsTrendVO> trends = statsMapper.selectTrend(ledgerId, "day", start, end);
        Map<String, StatsTrendVO> trendMap = new HashMap<>();
        if (trends != null) {
            for (StatsTrendVO t : trends) {
                trendMap.put(t.getPeriod(), t);
            }
        }
        List<CalendarHeatmapCardVO.DayPoint> days = new ArrayList<>();
        LocalDate cursor = current.atDay(1);
        while (cursor.getMonth() == current.getMonth()) {
            CalendarHeatmapCardVO.DayPoint point = new CalendarHeatmapCardVO.DayPoint();
            point.setDate(cursor.format(DATE_FORMATTER));
            StatsTrendVO t = trendMap.get(point.getDate());
            point.setExpense(MoneyUtils.priceScale(t == null ? null : t.getExpenseAmount()));
            point.setIncome(MoneyUtils.priceScale(t == null ? null : t.getIncomeAmount()));
            days.add(point);
            cursor = cursor.plusDays(1);
        }
        CalendarHeatmapCardVO vo = new CalendarHeatmapCardVO();
        vo.setMonth(current.toString());
        vo.setTotalExpense(MoneyUtils.priceScale(summary == null ? null : summary.getTotalExpense()));
        vo.setTotalIncome(MoneyUtils.priceScale(summary == null ? null : summary.getTotalIncome()));
        vo.setDays(days);
        return vo;
    }

    /**
     * 分类排行卡：复用分类汇总 SQL（支出分类，金额降序），取 Top 8 并计算占比。
     */
    private LeaderboardCardVO buildLeaderboard(Long ledgerId, YearMonth current) {
        LocalDateTime start = current.atDay(1).atStartOfDay();
        LocalDateTime end = current.plusMonths(1).atDay(1).atStartOfDay();
        List<StatsCategorySummaryVO> rows = statsMapper.selectCategorySummary(ledgerId, TYPE_EXPENSE, start, end);
        BigDecimal totalExpense = BigDecimal.ZERO;
        if (rows != null) {
            for (StatsCategorySummaryVO row : rows) {
                if (row.getTotalAmount() != null) {
                    totalExpense = totalExpense.add(row.getTotalAmount());
                }
            }
        }
        List<LeaderboardCardVO.Item> items = new ArrayList<>();
        if (rows != null) {
            for (StatsCategorySummaryVO row : rows) {
                if (items.size() >= LEADERBOARD_TOP_N) {
                    break;
                }
                BigDecimal amount = row.getTotalAmount() == null ? BigDecimal.ZERO : row.getTotalAmount();
                Long categoryId = row.getCategoryId();
                LeaderboardCardVO.Item item = new LeaderboardCardVO.Item();
                item.setCategoryId(categoryId == null ? 0L : categoryId);
                item.setName(row.getCategoryName() == null ? "未分类" : row.getCategoryName());
                item.setIcon(row.getCategoryIcon() == null ? "" : row.getCategoryIcon());
                item.setAmount(MoneyUtils.priceScale(amount));
                item.setPercent(percentOf(amount, totalExpense));
                items.add(item);
            }
        }
        LeaderboardCardVO vo = new LeaderboardCardVO();
        vo.setMonth(current.toString());
        vo.setTotalExpense(MoneyUtils.priceScale(totalExpense));
        vo.setItems(items);
        return vo;
    }

    /**
     * 分类对比卡：本月与上月支出分类差额，分别取增加 / 减少 Top 5（差额为 0 的项不展示）。
     */
    private CategoryCompareCardVO buildCategoryCompare(Long ledgerId, YearMonth current) {
        YearMonth last = current.minusMonths(1);
        List<StatsCategorySummaryVO> currentRows = statsMapper.selectCategorySummary(ledgerId, TYPE_EXPENSE,
                current.atDay(1).atStartOfDay(), current.plusMonths(1).atDay(1).atStartOfDay());
        List<StatsCategorySummaryVO> lastRows = statsMapper.selectCategorySummary(ledgerId, TYPE_EXPENSE,
                last.atDay(1).atStartOfDay(), current.atDay(1).atStartOfDay());
        Map<Long, BigDecimal> currentMap = new HashMap<>();
        Map<Long, BigDecimal> lastMap = new HashMap<>();
        Map<Long, String> nameMap = new HashMap<>();
        mergeCategorySummary(currentRows, currentMap, nameMap);
        mergeCategorySummary(lastRows, lastMap, nameMap);
        Set<Long> categoryIds = new HashSet<>(currentMap.keySet());
        categoryIds.addAll(lastMap.keySet());
        List<CategoryCompareCardVO.Item> increased = new ArrayList<>();
        List<CategoryCompareCardVO.Item> decreased = new ArrayList<>();
        for (Long categoryId : categoryIds) {
            BigDecimal amount = currentMap.getOrDefault(categoryId, BigDecimal.ZERO);
            BigDecimal lastAmount = lastMap.getOrDefault(categoryId, BigDecimal.ZERO);
            BigDecimal diff = amount.subtract(lastAmount);
            if (diff.compareTo(BigDecimal.ZERO) == 0) {
                continue;
            }
            CategoryCompareCardVO.Item item = new CategoryCompareCardVO.Item();
            item.setName(nameMap.getOrDefault(categoryId, "未分类"));
            item.setAmount(MoneyUtils.priceScale(amount));
            item.setLastMonthAmount(MoneyUtils.priceScale(lastAmount));
            item.setDiff(MoneyUtils.priceScale(diff));
            if (diff.compareTo(BigDecimal.ZERO) > 0) {
                increased.add(item);
            } else {
                decreased.add(item);
            }
        }
        increased.sort(Comparator.comparing(CategoryCompareCardVO.Item::getDiff).reversed());
        decreased.sort(Comparator.comparing(CategoryCompareCardVO.Item::getDiff));
        CategoryCompareCardVO vo = new CategoryCompareCardVO();
        vo.setMonth(current.toString());
        vo.setLastMonth(last.toString());
        vo.setIncreased(new ArrayList<>(increased.subList(0, Math.min(increased.size(), CATEGORY_COMPARE_TOP_N))));
        vo.setDecreased(new ArrayList<>(decreased.subList(0, Math.min(decreased.size(), CATEGORY_COMPARE_TOP_N))));
        return vo;
    }

    /**
     * 合并分类汇总行到金额与名称映射（同分类多行时金额累加，名称取最后一次非空值）
     */
    private void mergeCategorySummary(List<StatsCategorySummaryVO> rows, Map<Long, BigDecimal> amountMap,
                                      Map<Long, String> nameMap) {
        if (rows == null) {
            return;
        }
        for (StatsCategorySummaryVO row : rows) {
            Long categoryId = row.getCategoryId() == null ? 0L : row.getCategoryId();
            BigDecimal amount = row.getTotalAmount() == null ? BigDecimal.ZERO : row.getTotalAmount();
            amountMap.merge(categoryId, amount, BigDecimal::add);
            if (row.getCategoryName() != null) {
                nameMap.put(categoryId, row.getCategoryName());
            }
        }
    }

    /**
     * lambda 查 bill 表区间内收支账单（type IN 1,2）
     */
    private List<Bill> queryBills(Long ledgerId, LocalDateTime start, LocalDateTime end) {
        return billMapper.selectList(new LambdaQueryWrapperX<Bill>()
                .eq(Bill::getLedgerId, ledgerId)
                .in(Bill::getType, Arrays.asList(TYPE_EXPENSE, TYPE_INCOME))
                .ge(Bill::getBillTime, start)
                .lt(Bill::getBillTime, end));
    }

    /**
     * 环比增长 %（保留 1 位小数；基数 0 时返回 null）
     */
    private Double growthPercent(BigDecimal current, BigDecimal last) {
        if (last == null || last.compareTo(BigDecimal.ZERO) == 0) {
            return null;
        }
        BigDecimal diff = (current == null ? BigDecimal.ZERO : current).subtract(last);
        return diff.multiply(BigDecimal.valueOf(100)).divide(last, 1, RoundingMode.HALF_UP).doubleValue();
    }

    /**
     * 金额占比百分比（保留 1 位小数）
     */
    private Double percentOf(BigDecimal amount, BigDecimal total) {
        if (total == null || total.compareTo(BigDecimal.ZERO) == 0) {
            return 0.0;
        }
        return amount.multiply(BigDecimal.valueOf(100)).divide(total, 1, RoundingMode.HALF_UP).doubleValue();
    }

    /**
     * 15 张卡片定义：10 真实 + 5 占位（即将上线）
     */
    private static List<CardDef> buildCardDefs() {
        List<CardDef> defs = new ArrayList<>();
        defs.add(new CardDef("month_budget", "本月预算", "metrics", true));
        defs.add(new CardDef("month_expense", "本月支出", "metrics", true));
        defs.add(new CardDef("month_income", "本月收入", "metrics", true));
        defs.add(new CardDef("today", "今日", "metrics", true));
        defs.add(new CardDef("last7", "近7日", "chart", true));
        defs.add(new CardDef("category_pie", "分类占比", "chart", true));
        defs.add(new CardDef("calendar_heatmap", "记账日历热力图", "chart", true));
        defs.add(new CardDef("category_compare", "分类对比", "chart", true));
        // 5 张占位卡（即将上线）
        defs.add(new CardDef("asset_trend", "资产走势", "chart", false));
        defs.add(new CardDef("weekly_report", "周报", "chart", false));
        defs.add(new CardDef("monthly_report", "月报", "chart", false));
        defs.add(new CardDef("yearly_report", "年报", "chart", false));
        defs.add(new CardDef("budget_warning", "预算预警", "metrics", true));
        defs.add(new CardDef("quick_add", "快捷记账面板", "quick", false));
        defs.add(new CardDef("leaderboard", "排行", "chart", true));
        return defs;
    }

    /**
     * 卡片定义
     */
    private static class CardDef {
        private final String code;
        private final String name;
        private final String category;
        private final boolean real;

        CardDef(String code, String name, String category, boolean real) {
            this.code = code;
            this.name = name;
            this.category = category;
            this.real = real;
        }

        String getCode() {
            return code;
        }

        String getName() {
            return name;
        }

        String getCategory() {
            return category;
        }

        boolean isReal() {
            return real;
        }
    }
}
