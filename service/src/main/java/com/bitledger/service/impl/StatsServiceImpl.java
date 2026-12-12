package com.bitledger.service.impl;

import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.mapper.StatsMapper;
import com.bitledger.pojo.Ledger;
import com.bitledger.pojo.bo.StatsCalendarScopeBO;
import com.bitledger.pojo.bo.StatsQueryBO;
import com.bitledger.pojo.bo.StatsScopeBO;
import com.bitledger.pojo.vo.BudgetMonthVO;
import com.bitledger.pojo.vo.CalendarMonthScopeVO;
import com.bitledger.pojo.vo.CalendarMonthVO;
import com.bitledger.pojo.vo.DailyAverageVO;
import com.bitledger.pojo.vo.HomeSummaryVO;
import com.bitledger.pojo.vo.ScopeLedgerVO;
import com.bitledger.pojo.vo.StatsCategorySummaryVO;
import com.bitledger.pojo.vo.StatsScopeCategoryVO;
import com.bitledger.pojo.vo.StatsScopeTagVO;
import com.bitledger.pojo.vo.StatsScopeVO;
import com.bitledger.pojo.vo.StatsSummaryVO;
import com.bitledger.pojo.vo.StatsTagSummaryVO;
import com.bitledger.pojo.vo.StatsTopExpenseVO;
import com.bitledger.pojo.vo.StatsTrendVO;
import com.bitledger.service.BudgetService;
import com.bitledger.service.LedgerService;
import com.bitledger.service.LoginUserContext;
import com.bitledger.service.StatsService;
import com.bitledger.utils.MoneyUtils;
import com.bitledger.utils.ServiceExceptionUtil;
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
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 统计报表 Service 实现
 */
@Service
public class StatsServiceImpl implements StatsService {

    /**
     * 统计类型：支出
     */
    private static final int TYPE_EXPENSE = 1;

    /**
     * 统计类型：收入
     */
    private static final int TYPE_INCOME = 2;

    /**
     * 日期格式（日历月视图每日项）
     */
    private static final DateTimeFormatter DATE_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    /**
     * 多账本统计整页的周期时间格式（与 H5 既有 start/end 一致）
     */
    private static final DateTimeFormatter SCOPE_TIME_FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    /**
     * 多账本统计整页单次范围上限（天）：覆盖日/周/月/年周期，防止无界趋势/排名请求
     */
    private static final long MAX_SCOPE_DAYS = 366L;

    /**
     * 大额支出默认条数
     */
    private static final int TOP_EXPENSES_DEFAULT_LIMIT = 10;

    /**
     * 大额支出最大条数
     */
    private static final int TOP_EXPENSES_MAX_LIMIT = 10;

    @Resource
    private StatsMapper statsMapper;

    @Resource
    private LedgerService ledgerService;

    @Resource
    private BudgetService budgetService;

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public List<StatsCategorySummaryVO> getCategorySummary(StatsQueryBO queryBO) {
        // 校验账本存在
        validateLedgerExists(queryBO.getLedgerId());
        // type 为空默认统计支出
        Integer type = queryBO.getType() == null ? TYPE_EXPENSE : queryBO.getType();
        List<StatsCategorySummaryVO> list = statsMapper.selectCategorySummary(
                queryBO.getLedgerId(), type, queryBO.getBillTimeStart(), queryBO.getBillTimeEnd());
        // 计算各分类占比：totalAmount / 区间该类型总额
        BigDecimal total = list.stream()
                .map(StatsCategorySummaryVO::getTotalAmount)
                .filter(v -> v != null)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        for (StatsCategorySummaryVO vo : list) {
            BigDecimal amount = vo.getTotalAmount() == null ? BigDecimal.ZERO : vo.getTotalAmount();
            BigDecimal ratio = BigDecimal.ZERO;
            if (total.compareTo(BigDecimal.ZERO) > 0) {
                ratio = amount.divide(total, 4, RoundingMode.HALF_UP);
            }
            vo.setRatio(ratio);
        }
        return list;
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public List<StatsTagSummaryVO> getTagSummary(StatsQueryBO queryBO) {
        // 校验账本归属
        validateLedgerExists(queryBO.getLedgerId());
        // type 为空默认统计支出
        Integer type = queryBO.getType() == null ? TYPE_EXPENSE : queryBO.getType();
        List<StatsTagSummaryVO> list = statsMapper.selectTagSummary(
                queryBO.getLedgerId(), type, queryBO.getBillTimeStart(), queryBO.getBillTimeEnd());
        // 计算各标签占比：totalAmount / 区间该类型总额（复用 selectSummary，占比之和可大于 100%）
        StatsSummaryVO summary = statsMapper.selectSummary(
                queryBO.getLedgerId(), queryBO.getBillTimeStart(), queryBO.getBillTimeEnd());
        BigDecimal total = type == TYPE_EXPENSE
                ? (summary == null ? BigDecimal.ZERO : summary.getTotalExpense())
                : (summary == null ? BigDecimal.ZERO : summary.getTotalIncome());
        total = total == null ? BigDecimal.ZERO : total;
        for (StatsTagSummaryVO vo : list) {
            BigDecimal amount = vo.getTotalAmount() == null ? BigDecimal.ZERO : vo.getTotalAmount();
            BigDecimal ratio = BigDecimal.ZERO;
            if (total.compareTo(BigDecimal.ZERO) > 0) {
                ratio = amount.divide(total, 4, RoundingMode.HALF_UP);
            }
            vo.setRatio(ratio);
        }
        return list;
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public List<StatsTrendVO> getTrend(StatsQueryBO queryBO, String granularity) {
        // 校验账本存在
        validateLedgerExists(queryBO.getLedgerId());
        // 校验统计粒度
        if (!"day".equals(granularity) && !"month".equals(granularity)) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.STATS_GRANULARITY_INVALID);
        }
        return statsMapper.selectTrend(
                queryBO.getLedgerId(), granularity, queryBO.getBillTimeStart(), queryBO.getBillTimeEnd());
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public StatsSummaryVO getSummary(StatsQueryBO queryBO) {
        // 校验账本存在
        validateLedgerExists(queryBO.getLedgerId());
        StatsSummaryVO vo = statsMapper.selectSummary(
                queryBO.getLedgerId(), queryBO.getBillTimeStart(), queryBO.getBillTimeEnd());
        // 无数据时返回全 0 对象
        if (vo == null) {
            vo = new StatsSummaryVO();
            vo.setTotalExpense(BigDecimal.ZERO);
            vo.setTotalIncome(BigDecimal.ZERO);
        }
        // 处理空值并计算结余
        BigDecimal expense = vo.getTotalExpense() == null ? BigDecimal.ZERO : vo.getTotalExpense();
        BigDecimal income = vo.getTotalIncome() == null ? BigDecimal.ZERO : vo.getTotalIncome();
        vo.setTotalExpense(expense);
        vo.setTotalIncome(income);
        vo.setBalance(income.subtract(expense).setScale(2, RoundingMode.HALF_UP));
        return vo;
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public CalendarMonthVO getCalendarMonth(Long ledgerId, String month) {
        // 校验账本存在及归属
        ledgerService.validateLedgerOwner(ledgerId);
        // 解析月份，格式非法抛统计时间范围异常
        YearMonth yearMonth;
        try {
            yearMonth = YearMonth.parse(month);
        } catch (DateTimeParseException e) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.STATS_TIME_RANGE_INVALID);
        }
        // 月起止左闭右开，与 StatsMapper SQL 语义一致
        LocalDateTime start = yearMonth.atDay(1).atStartOfDay();
        LocalDateTime end = yearMonth.plusMonths(1).atDay(1).atStartOfDay();
        // 组装统计查询条件
        StatsQueryBO queryBO = new StatsQueryBO();
        queryBO.setLedgerId(ledgerId);
        queryBO.setBillTimeStart(start);
        queryBO.setBillTimeEnd(end);
        // 查询月汇总与每日收支
        StatsSummaryVO summary = statsMapper.selectSummary(ledgerId, start, end);
        List<StatsTrendVO> trends = statsMapper.selectTrend(ledgerId, "day", start, end);
        // 组装 CalendarMonthVO
        CalendarMonthVO vo = new CalendarMonthVO();
        vo.setMonth(month);
        BigDecimal expense = summary == null || summary.getTotalExpense() == null ? BigDecimal.ZERO : summary.getTotalExpense();
        BigDecimal income = summary == null || summary.getTotalIncome() == null ? BigDecimal.ZERO : summary.getTotalIncome();
        BigDecimal expenseScaled = MoneyUtils.priceScale(expense);
        BigDecimal incomeScaled = MoneyUtils.priceScale(income);
        vo.setTotalExpense(expenseScaled);
        vo.setTotalIncome(incomeScaled);
        vo.setBalance(incomeScaled.subtract(expenseScaled).setScale(2, RoundingMode.HALF_UP));
        // 按 period 建立每日收支映射
        Map<String, StatsTrendVO> trendMap = new HashMap<>();
        if (trends != null) {
            for (StatsTrendVO t : trends) {
                trendMap.put(t.getPeriod(), t);
            }
        }
        // 补全当月 1~月末每一天，按日期升序
        List<CalendarMonthVO.DayItem> days = new ArrayList<>();
        LocalDate cursor = yearMonth.atDay(1);
        while (cursor.getMonth() == yearMonth.getMonth()) {
            CalendarMonthVO.DayItem item = new CalendarMonthVO.DayItem();
            String dateStr = cursor.format(DATE_FORMATTER);
            item.setDate(dateStr);
            StatsTrendVO t = trendMap.get(dateStr);
            item.setExpenseAmount(MoneyUtils.priceScale(t == null ? null : t.getExpenseAmount()));
            item.setIncomeAmount(MoneyUtils.priceScale(t == null ? null : t.getIncomeAmount()));
            days.add(item);
            cursor = cursor.plusDays(1);
        }
        vo.setDays(days);
        return vo;
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED, readOnly = true)
    public CalendarMonthScopeVO getCalendarMonthScope(StatsCalendarScopeBO scopeBO) {
        // 统一从可信登录身份解析实际账本集合；ALL 每次重算，SELECTED 整组原子校验
        List<Ledger> ledgers = ledgerService.resolveReadableLedgerScope(scopeBO.getScope(), scopeBO.getLedgerIds());
        // 解析月份，格式非法抛统计时间范围异常（与旧单账本接口一致）
        YearMonth yearMonth;
        try {
            yearMonth = YearMonth.parse(scopeBO.getMonth());
        } catch (DateTimeParseException e) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.STATS_TIME_RANGE_INVALID);
        }
        // 月起止左闭右开，与旧统计 SQL 语义一致
        LocalDateTime start = yearMonth.atDay(1).atStartOfDay();
        LocalDateTime end = yearMonth.plusMonths(1).atDay(1).atStartOfDay();
        CalendarMonthScopeVO vo = new CalendarMonthScopeVO();
        vo.setMonth(scopeBO.getMonth());
        vo.setScope(scopeBO.getScope());
        vo.setLedgerIds(toScopeLedgerIds(ledgers));
        vo.setLedgers(toScopeLedgerRefs(ledgers));
        boolean amountsAvailable = true;
        BigDecimal expense = BigDecimal.ZERO;
        BigDecimal income = BigDecimal.ZERO;
        Map<String, StatsTrendVO> trendMap = new HashMap<>();
        if (!ledgers.isEmpty()) {
            // 空范围不下发空 IN、也不 fallback 到当前账本
            List<Long> ledgerIds = toLedgerIds(ledgers);
            // 账单无逐笔币种，按主钱包谨慎判断：存在非人民币/无法确认币种的参与合计账单时，金额合计不可用
            Long nonCnyCount = statsMapper.selectScopeNonCnyCount(ledgerIds, start, end);
            amountsAvailable = nonCnyCount == null || nonCnyCount == 0;
            if (amountsAvailable) {
                StatsSummaryVO summary = statsMapper.selectScopeSummary(ledgerIds, start, end);
                expense = summary == null || summary.getTotalExpense() == null
                        ? BigDecimal.ZERO : summary.getTotalExpense();
                income = summary == null || summary.getTotalIncome() == null
                        ? BigDecimal.ZERO : summary.getTotalIncome();
                List<StatsTrendVO> trends = statsMapper.selectScopeTrend(ledgerIds, "day", start, end);
                if (trends != null) {
                    for (StatsTrendVO t : trends) {
                        trendMap.put(t.getPeriod(), t);
                    }
                }
            }
        }
        vo.setAmountsAvailable(amountsAvailable);
        if (amountsAvailable) {
            BigDecimal expenseScaled = MoneyUtils.priceScale(expense);
            BigDecimal incomeScaled = MoneyUtils.priceScale(income);
            vo.setTotalExpense(expenseScaled);
            vo.setTotalIncome(incomeScaled);
            vo.setBalance(incomeScaled.subtract(expenseScaled).setScale(2, RoundingMode.HALF_UP));
        }
        // 补全当月 1~月末每一天，按日期升序；合计不可用时每日金额明确为 null
        List<CalendarMonthVO.DayItem> days = new ArrayList<>();
        LocalDate cursor = yearMonth.atDay(1);
        while (cursor.getMonth() == yearMonth.getMonth()) {
            CalendarMonthVO.DayItem item = new CalendarMonthVO.DayItem();
            String dateStr = cursor.format(DATE_FORMATTER);
            item.setDate(dateStr);
            if (amountsAvailable) {
                StatsTrendVO t = trendMap.get(dateStr);
                item.setExpenseAmount(MoneyUtils.priceScale(t == null ? null : t.getExpenseAmount()));
                item.setIncomeAmount(MoneyUtils.priceScale(t == null ? null : t.getIncomeAmount()));
            }
            days.add(item);
            cursor = cursor.plusDays(1);
        }
        vo.setDays(days);
        return vo;
    }

    /**
     * 账本实体转 wire 字符串编号集合（保持服务层返回顺序）
     */
    private List<String> toScopeLedgerIds(List<Ledger> ledgers) {
        List<String> ids = new ArrayList<>(ledgers.size());
        for (Ledger ledger : ledgers) {
            ids.add(String.valueOf(ledger.getId()));
        }
        return ids;
    }

    /**
     * 账本实体转账本引用出参（编号 + 名称）
     */
    private List<ScopeLedgerVO> toScopeLedgerRefs(List<Ledger> ledgers) {
        List<ScopeLedgerVO> refs = new ArrayList<>(ledgers.size());
        for (Ledger ledger : ledgers) {
            ScopeLedgerVO ref = new ScopeLedgerVO();
            ref.setId(String.valueOf(ledger.getId()));
            ref.setName(ledger.getName());
            refs.add(ref);
        }
        return refs;
    }

    /**
     * 账本实体转长整型编号集合（仅用于 SQL 参数）
     */
    private List<Long> toLedgerIds(List<Ledger> ledgers) {
        List<Long> ids = new ArrayList<>(ledgers.size());
        for (Ledger ledger : ledgers) {
            ids.add(ledger.getId());
        }
        return ids;
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED, readOnly = true)
    public StatsScopeVO getStatsScope(StatsScopeBO scopeBO) {
        // 可信身份 + 账本范围一次解析；ALL 动态、SELECTED 整组校验
        List<Ledger> ledgers = ledgerService.resolveReadableLedgerScope(scopeBO.getScope(), scopeBO.getLedgerIds());
        // 周期解析：沿用既有左闭右开语义；单次范围限制 1~366 天（H5 日/周/月/年周期均满足）
        LocalDateTime start = parseScopeTime(scopeBO.getBillTimeStart());
        LocalDateTime end = parseScopeTime(scopeBO.getBillTimeEnd());
        String granularity = scopeBO.getGranularity();
        if (!"day".equals(granularity) && !"month".equals(granularity)) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.STATS_GRANULARITY_INVALID);
        }
        if (!end.isAfter(start)) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.STATS_TIME_RANGE_INVALID);
        }
        long dayCount = ChronoUnit.DAYS.between(start.toLocalDate(), end.toLocalDate());
        if (dayCount < 1 || dayCount > MAX_SCOPE_DAYS) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.STATS_TIME_RANGE_INVALID);
        }
        StatsScopeVO vo = new StatsScopeVO();
        vo.setScope(scopeBO.getScope());
        vo.setBillTimeStart(scopeBO.getBillTimeStart());
        vo.setBillTimeEnd(scopeBO.getBillTimeEnd());
        vo.setGranularity(granularity);
        vo.setDays((int) dayCount);
        vo.setLedgerIds(toScopeLedgerIds(ledgers));
        vo.setLedgers(toScopeLedgerRefs(ledgers));
        if (ledgers.isEmpty()) {
            // 零账本真空态：返回零汇总与空列表，不下发空 IN、不 fallback
            vo.setAmountsAvailable(true);
            vo.setSummary(zeroSummary());
            vo.setTrend(new ArrayList<>());
            vo.setDailyAverage(scopeDailyAverage(BigDecimal.ZERO, BigDecimal.ZERO, (int) dayCount));
            vo.setCategoryExpense(new ArrayList<>());
            vo.setCategoryIncome(new ArrayList<>());
            vo.setTagExpense(new ArrayList<>());
            vo.setTagIncome(new ArrayList<>());
            return vo;
        }
        Long userId = LoginUserContext.getUserId();
        List<Long> ledgerIds = toLedgerIds(ledgers);
        // 同一只读快照事务内先做币种门；任一参与收支非 CNY/未知则不返回任何可相加金额/排名
        Long nonCnyCount = statsMapper.selectScopedNonCnyCount(userId, ledgerIds, start, end);
        if (nonCnyCount != null && nonCnyCount > 0) {
            vo.setAmountsAvailable(false);
            return vo;
        }
        vo.setAmountsAvailable(true);
        StatsSummaryVO rawSummary = statsMapper.selectScopedSummary(userId, ledgerIds, start, end);
        BigDecimal expense = rawSummary == null || rawSummary.getTotalExpense() == null
                ? BigDecimal.ZERO : rawSummary.getTotalExpense();
        BigDecimal income = rawSummary == null || rawSummary.getTotalIncome() == null
                ? BigDecimal.ZERO : rawSummary.getTotalIncome();
        StatsSummaryVO summary = new StatsSummaryVO();
        summary.setTotalExpense(MoneyUtils.priceScale(expense));
        summary.setTotalIncome(MoneyUtils.priceScale(income));
        summary.setBalance(MoneyUtils.priceScale(income).subtract(MoneyUtils.priceScale(expense))
                .setScale(2, RoundingMode.HALF_UP));
        vo.setSummary(summary);
        List<StatsTrendVO> trend = statsMapper.selectScopedTrend(userId, ledgerIds, granularity, start, end);
        vo.setTrend(trend == null ? new ArrayList<>() : trend);
        vo.setDailyAverage(scopeDailyAverage(expense, income, (int) dayCount));
        // 分类/标签均按真实 ID 分组；比例分母使用选集该类型实际总额，不用分类行合计
        List<StatsScopeCategoryVO> categoryExpense =
                statsMapper.selectScopedCategorySummary(userId, ledgerIds, TYPE_EXPENSE, start, end);
        applyCategoryRatios(categoryExpense, expense);
        vo.setCategoryExpense(categoryExpense == null ? new ArrayList<>() : categoryExpense);
        List<StatsScopeCategoryVO> categoryIncome =
                statsMapper.selectScopedCategorySummary(userId, ledgerIds, TYPE_INCOME, start, end);
        applyCategoryRatios(categoryIncome, income);
        vo.setCategoryIncome(categoryIncome == null ? new ArrayList<>() : categoryIncome);
        List<StatsScopeTagVO> tagExpense =
                statsMapper.selectScopedTagSummary(userId, ledgerIds, TYPE_EXPENSE, start, end);
        applyTagRatios(tagExpense, expense);
        vo.setTagExpense(tagExpense == null ? new ArrayList<>() : tagExpense);
        List<StatsScopeTagVO> tagIncome =
                statsMapper.selectScopedTagSummary(userId, ledgerIds, TYPE_INCOME, start, end);
        applyTagRatios(tagIncome, income);
        vo.setTagIncome(tagIncome == null ? new ArrayList<>() : tagIncome);
        return vo;
    }

    /**
     * 解析整页统计周期时间（严格 yyyy-MM-dd HH:mm:ss）。
     */
    private LocalDateTime parseScopeTime(String value) {
        if (value == null || value.isBlank()) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.STATS_TIME_RANGE_INVALID);
        }
        try {
            return LocalDateTime.parse(value.trim(), SCOPE_TIME_FORMATTER);
        } catch (DateTimeParseException e) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.STATS_TIME_RANGE_INVALID);
        }
    }

    /**
     * 零汇总对象。
     */
    private StatsSummaryVO zeroSummary() {
        StatsSummaryVO summary = new StatsSummaryVO();
        summary.setTotalExpense(MoneyUtils.priceScale(BigDecimal.ZERO));
        summary.setTotalIncome(MoneyUtils.priceScale(BigDecimal.ZERO));
        summary.setBalance(MoneyUtils.priceScale(BigDecimal.ZERO));
        return summary;
    }

    /**
     * 整页日均：分母固定为周期日历天数，不乘账本数。
     */
    private DailyAverageVO scopeDailyAverage(BigDecimal expense, BigDecimal income, int days) {
        DailyAverageVO average = new DailyAverageVO();
        average.setDays(days);
        average.setAvgExpense(MoneyUtils.priceDivide(expense, BigDecimal.valueOf(days)));
        average.setAvgIncome(MoneyUtils.priceDivide(income, BigDecimal.valueOf(days)));
        return average;
    }

    /**
     * 分类比例：分母使用选集该类型实际总额。
     */
    private void applyCategoryRatios(List<StatsScopeCategoryVO> list, BigDecimal total) {
        if (list == null) {
            return;
        }
        BigDecimal denominator = total == null ? BigDecimal.ZERO : total;
        for (StatsScopeCategoryVO item : list) {
            BigDecimal amount = item.getTotalAmount() == null ? BigDecimal.ZERO : item.getTotalAmount();
            item.setRatio(denominator.compareTo(BigDecimal.ZERO) > 0
                    ? amount.divide(denominator, 4, RoundingMode.HALF_UP) : BigDecimal.ZERO);
        }
    }

    /**
     * 标签比例：分母使用选集该类型实际总额；多标签口径下占比之和可大于 1。
     */
    private void applyTagRatios(List<StatsScopeTagVO> list, BigDecimal total) {
        if (list == null) {
            return;
        }
        BigDecimal denominator = total == null ? BigDecimal.ZERO : total;
        for (StatsScopeTagVO item : list) {
            BigDecimal amount = item.getTotalAmount() == null ? BigDecimal.ZERO : item.getTotalAmount();
            item.setRatio(denominator.compareTo(BigDecimal.ZERO) > 0
                    ? amount.divide(denominator, 4, RoundingMode.HALF_UP) : BigDecimal.ZERO);
        }
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public HomeSummaryVO getHomeSummary(Long ledgerId, String month) {
        // 校验账本归属
        ledgerService.validateLedgerOwner(ledgerId);
        // month 为空取当前月
        String targetMonth = month == null || month.trim().isEmpty() ? YearMonth.now().toString() : month;
        // 解析月份，格式非法抛统计时间范围异常
        YearMonth yearMonth;
        try {
            yearMonth = YearMonth.parse(targetMonth);
        } catch (DateTimeParseException e) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.STATS_TIME_RANGE_INVALID);
        }
        // 月起止左闭右开
        LocalDateTime monthStart = yearMonth.atDay(1).atStartOfDay();
        LocalDateTime nextMonthStart = yearMonth.plusMonths(1).atDay(1).atStartOfDay();
        // 复用区间汇总
        StatsSummaryVO summary = statsMapper.selectSummary(ledgerId, monthStart, nextMonthStart);
        BigDecimal expense = summary == null || summary.getTotalExpense() == null ? BigDecimal.ZERO : summary.getTotalExpense();
        BigDecimal income = summary == null || summary.getTotalIncome() == null ? BigDecimal.ZERO : summary.getTotalIncome();
        // 组装首页月汇总
        HomeSummaryVO vo = new HomeSummaryVO();
        vo.setTotalExpense(MoneyUtils.priceScale(expense));
        vo.setTotalIncome(MoneyUtils.priceScale(income));
        vo.setBalance(MoneyUtils.priceSubtract(income, expense));
        // 注入剩余预算与是否有预算
        BudgetMonthVO budgetMonth = budgetService.getMonthProgress(ledgerId, targetMonth);
        if (budgetMonth != null && Boolean.TRUE.equals(budgetMonth.getHasBudget()) && budgetMonth.getTotalVO() != null) {
            vo.setBudgetRemain(budgetMonth.getTotalVO().getRemainAmount());
            vo.setHasBudget(true);
        } else {
            vo.setBudgetRemain(null);
            vo.setHasBudget(budgetMonth != null && Boolean.TRUE.equals(budgetMonth.getHasBudget()));
        }
        return vo;
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public DailyAverageVO getDailyAverage(Long ledgerId, LocalDateTime start, LocalDateTime end) {
        // 校验账本归属
        ledgerService.validateLedgerOwner(ledgerId);
        // start/end 非空校验
        if (start == null || end == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.STATS_TIME_RANGE_INVALID);
        }
        // end 不晚于 start 校验（拒绝反向区间）
        if (!end.isAfter(start)) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.STATS_TIME_RANGE_INVALID);
        }
        // 复用区间汇总（SQL 语义左闭右开 [start, end)：bill_time >= start 且 < end）
        StatsSummaryVO summary = statsMapper.selectSummary(ledgerId, start, end);
        BigDecimal expense = summary == null || summary.getTotalExpense() == null ? BigDecimal.ZERO : summary.getTotalExpense();
        BigDecimal income = summary == null || summary.getTotalIncome() == null ? BigDecimal.ZERO : summary.getTotalIncome();
        // 统计天数 = 结束日 - 开始日（与 SQL 左闭右开一致，end 不计入，不做无条件 +1）；
        // 结束日与开始日同一天时天数为 0（零长度区间无统计意义），按非法时间范围处理
        long days = ChronoUnit.DAYS.between(start.toLocalDate(), end.toLocalDate());
        if (days < 1) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.STATS_TIME_RANGE_INVALID);
        }
        // 组装日均
        DailyAverageVO vo = new DailyAverageVO();
        vo.setDays((int) days);
        vo.setAvgExpense(MoneyUtils.priceDivide(expense, BigDecimal.valueOf(days)));
        vo.setAvgIncome(MoneyUtils.priceDivide(income, BigDecimal.valueOf(days)));
        return vo;
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public List<StatsTopExpenseVO> getTopExpenses(Long ledgerId, LocalDateTime start, LocalDateTime end, Integer limit) {
        // 校验账本归属
        ledgerService.validateLedgerOwner(ledgerId);
        // start/end 非空与方向校验，口径与日均/趋势一致（左闭右开）
        if (start == null || end == null || !end.isAfter(start)) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.STATS_TIME_RANGE_INVALID);
        }
        // 条数默认 10，显式越界拒绝（不静默截断）
        int size = limit == null ? TOP_EXPENSES_DEFAULT_LIMIT : limit;
        if (size < 1 || size > TOP_EXPENSES_MAX_LIMIT) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.STATS_LIMIT_INVALID);
        }
        List<StatsTopExpenseVO> list = statsMapper.selectTopExpenses(ledgerId, start, end, size);
        return list == null ? new ArrayList<>() : list;
    }

    /**
     * 校验账本存在且归属当前用户
     *
     * @param ledgerId 账本编号
     */
    private void validateLedgerExists(Long ledgerId) {
        ledgerService.validateLedgerOwner(ledgerId);
    }

}