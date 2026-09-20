package com.bitledger.service.impl;

import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.mapper.StatsMapper;
import com.bitledger.pojo.bo.StatsQueryBO;
import com.bitledger.pojo.vo.BudgetMonthVO;
import com.bitledger.pojo.vo.CalendarMonthVO;
import com.bitledger.pojo.vo.DailyAverageVO;
import com.bitledger.pojo.vo.HomeSummaryVO;
import com.bitledger.pojo.vo.StatsCategorySummaryVO;
import com.bitledger.pojo.vo.StatsSummaryVO;
import com.bitledger.pojo.vo.StatsTagSummaryVO;
import com.bitledger.pojo.vo.StatsTrendVO;
import com.bitledger.service.BudgetService;
import com.bitledger.service.LedgerService;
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
     * 日期格式（日历月视图每日项）
     */
    private static final DateTimeFormatter DATE_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd");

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

    /**
     * 校验账本存在且归属当前用户
     *
     * @param ledgerId 账本编号
     */
    private void validateLedgerExists(Long ledgerId) {
        ledgerService.validateLedgerOwner(ledgerId);
    }

}