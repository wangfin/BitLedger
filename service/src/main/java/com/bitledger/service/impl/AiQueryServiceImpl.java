package com.bitledger.service.impl;

import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.mapper.BillMapper;
import com.bitledger.mapper.CategoryMapper;
import com.bitledger.mapper.WalletMapper;
import com.bitledger.pojo.Bill;
import com.bitledger.pojo.Category;
import com.bitledger.pojo.Ledger;
import com.bitledger.pojo.Wallet;
import com.bitledger.pojo.bo.AiMonthlyReportBO;
import com.bitledger.pojo.bo.AiParseBillBO;
import com.bitledger.pojo.bo.AiQueryBillBO;
import com.bitledger.pojo.bo.AiRecurringSuggestBO;
import com.bitledger.pojo.bo.AiSceneReportBO;
import com.bitledger.pojo.bo.BillPageBO;
import com.bitledger.pojo.bo.StatsQueryBO;
import com.bitledger.pojo.vo.AiMonthlyReportVO;
import com.bitledger.pojo.vo.AiParseBillVO;
import com.bitledger.pojo.vo.AiQueryResultVO;
import com.bitledger.pojo.vo.AiRecurringSuggestVO;
import com.bitledger.pojo.vo.AiSceneReportVO;
import com.bitledger.pojo.vo.BillVO;
import com.bitledger.pojo.vo.StatsCategorySummaryVO;
import com.bitledger.pojo.vo.StatsSummaryVO;
import com.bitledger.pojo.vo.StatsTagSummaryVO;
import com.bitledger.pojo.vo.StatsTrendVO;
import com.bitledger.service.AiQueryService;
import com.bitledger.service.BillService;
import com.bitledger.service.LedgerService;
import com.bitledger.service.StatsService;
import com.bitledger.utils.AiJsonUtils;
import com.bitledger.utils.BeanUtils;
import com.bitledger.utils.GlobalErrorCodeConstants;
import com.bitledger.utils.PageResult;
import com.bitledger.utils.ServiceException;
import com.bitledger.utils.ServiceExceptionUtil;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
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
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * AI 自然语言查账 / 智能洞察 Service 实现
 */
@Service
@Slf4j
public class AiQueryServiceImpl implements AiQueryService {

    /**
     * 类型：支出
     */
    private static final int TYPE_EXPENSE = 1;

    /**
     * 类型：收入
     */
    private static final int TYPE_INCOME = 2;

    /**
     * 分类占比快照条数上限
     */
    private static final int CATEGORY_TOP = 5;

    /**
     * 标签占比快照条数上限
     */
    private static final int TAG_TOP = 3;

    /**
     * 查询账单页大小（前 20 条）
     */
    private static final int QUERY_PAGE_SIZE = 20;

    /**
     * 相对时间范围枚举：本月
     */
    private static final String RANGE_THIS_MONTH = "this_month";

    /**
     * 相对时间范围枚举：上月
     */
    private static final String RANGE_LAST_MONTH = "last_month";

    /**
     * 相对时间范围枚举：今年
     */
    private static final String RANGE_THIS_YEAR = "this_year";

    /**
     * 相对时间范围枚举：近 7 天
     */
    private static final String RANGE_LAST_7_DAYS = "last_7_days";

    /**
     * 相对时间范围枚举：全部
     */
    private static final String RANGE_ALL = "all";

    /**
     * 账单时间格式（AI 输出约定 yyyy-MM-dd HH:mm:ss）
     */
    private static final DateTimeFormatter BILL_TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    /**
     * 周期类型：每月
     */
    private static final int PERIOD_TYPE_MONTHLY = 1;

    /**
     * 周期类型：每周
     */
    private static final int PERIOD_TYPE_WEEKLY = 2;

    /**
     * 周期发现候选最低出现次数
     */
    private static final int RECURRING_MIN_OCCURRENCES = 3;

    /**
     * 多账本场景时间跨度上限（天）
     */
    private static final long SCENE_MAX_DAYS = 366;

    @Resource(name = "aiClassifyExecutor")
    private ThreadPoolTaskExecutor aiClassifyExecutor;

    @Resource
    private ChatModel chatModel;

    @Resource
    private CategoryMapper categoryMapper;

    @Resource
    private WalletMapper walletMapper;

    @Resource
    private BillMapper billMapper;

    @Resource
    private LedgerService ledgerService;

    @Resource
    private BillService billService;

    @Resource
    private StatsService statsService;

    @Value("${bitledger.ai.enabled:false}")
    private boolean aiEnabled;

    @Value("${spring.ai.openai.api-key:}")
    private String deepseekApiKey;

    @Value("${bitledger.ai.timeout-ms:15000}")
    private long timeoutMs;

    @Override
    public AiQueryResultVO queryBills(AiQueryBillBO queryBillBO) {
        Long ledgerId = queryBillBO.getLedgerId();
        // 校验账本存在且归属当前用户
        ledgerService.validateLedgerOwner(ledgerId);
        // 校验 AI 查询功能启用
        validateAiEnabled();
        // 组装可见分类清单（全局预置 ledgerId=0 + 本账本私有）
        Map<Long, Category> visibleCategories = buildVisibleCategories(ledgerId);
        // 组装 system + user prompt 调用 AI（Future.get 超时）
        String aiResponse = callAi(buildQuerySystemPrompt(visibleCategories),
                buildQueryUserPrompt(queryBillBO.getQuestion()));
        // 解析 AI 返回的 JSON 结构，非法抛解析失败
        JSONObject parsed;
        try {
            // 统一剥离 ```json ``` 等 Markdown code fence
            parsed = JSONUtil.parseObj(AiJsonUtils.stripMarkdownFence(aiResponse));
        } catch (Exception e) {
            log.warn("[queryBills] AI 返回解析失败 ledgerId={} resp={}", ledgerId, AiJsonUtils.safeRespMetadata(aiResponse), e);
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.AI_QUERY_PARSE_FAIL);
        }
        // 提取查询条件
        Integer type = parseType(parsed.getStr("type"), ledgerId);
        String timeRange = parseTimeRange(parsed.getStr("timeRange"), ledgerId);
        String keyword = StrUtil.blankToDefault(parsed.getStr("keyword"), null);
        // 时间范围枚举 -> 绝对时间（左闭右开）
        LocalDateTime start = null;
        LocalDateTime end = null;
        String rangeStartDesc = "";
        String rangeEndDesc = "";
        if (!RANGE_ALL.equals(timeRange)) {
            LocalDateTime[] range = resolveTimeRange(timeRange);
            start = range[0];
            end = range[1];
            rangeStartDesc = start.toLocalDate().toString();
            rangeEndDesc = end.toLocalDate().toString();
        }
        // 分类名匹配：优先本账本私有、其次预置；匹配不到忽略条件
        Long categoryId = null;
        String categoryName = null;
        if (StrUtil.isNotBlank(parsed.getStr("categoryName"))) {
            String rawCategoryName = parsed.getStr("categoryName").trim();
            Category matched = matchCategoryByName(visibleCategories, rawCategoryName);
            if (matched != null) {
                categoryId = matched.getId();
                categoryName = matched.getName();
            } else {
                // AI 派生的分类名不得原文进日志，只记录长度 + 不可逆摘要
                log.info("[queryBills] 分类名未匹配账本 {} 可见分类，忽略该条件 name={}",
                        ledgerId, AiJsonUtils.safeRespMetadata(rawCategoryName));
            }
        }
        // 组装分页查询条件并查库
        BillPageBO pageBO = new BillPageBO();
        pageBO.setLedgerId(ledgerId);
        pageBO.setPageNo(1);
        pageBO.setPageSize(QUERY_PAGE_SIZE);
        pageBO.setType(type);
        pageBO.setCategoryId(categoryId);
        pageBO.setKeyword(keyword);
        pageBO.setBillTimeStart(start);
        pageBO.setBillTimeEnd(end);
        PageResult<?> pageResult = billService.getBillPage(pageBO);
        // 区间收支汇总（对应查询条件：时间区间 + type）
        StatsQueryBO summaryBO = new StatsQueryBO();
        summaryBO.setLedgerId(ledgerId);
        summaryBO.setBillTimeStart(start);
        summaryBO.setBillTimeEnd(end);
        summaryBO.setType(type);
        StatsSummaryVO summary = statsService.getSummary(summaryBO);
        // 组装 VO
        AiQueryResultVO vo = new AiQueryResultVO();
        vo.setType(type);
        vo.setTimeRange(timeRange);
        vo.setBillTimeStart(start);
        vo.setBillTimeEnd(end);
        vo.setCategoryName(categoryName);
        vo.setKeyword(keyword);
        vo.setSummary(summary);
        vo.setBills(BeanUtils.toBeanList(pageResult.getList(), BillVO.class));
        vo.setTotal(pageResult.getTotal());
        vo.setDescription(buildDescription(type, categoryName, keyword, timeRange,
                summary, pageResult.getTotal(), start == null ? null : rangeStartDesc));
        return vo;
    }

    @Override
    public AiMonthlyReportVO monthlyReport(AiMonthlyReportBO monthlyReportBO) {
        Long ledgerId = monthlyReportBO.getLedgerId();
        // 校验账本存在且归属当前用户
        ledgerService.validateLedgerOwner(ledgerId);
        // 校验 AI 查询功能启用
        validateAiEnabled();
        // month 默认当前月（yyyy-MM）
        String targetMonth = monthlyReportBO.getMonth() == null || monthlyReportBO.getMonth().trim().isEmpty()
                ? YearMonth.now().toString() : monthlyReportBO.getMonth();
        YearMonth yearMonth;
        try {
            yearMonth = YearMonth.parse(targetMonth);
        } catch (DateTimeParseException e) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.STATS_TIME_RANGE_INVALID);
        }
        // 本月 / 上月 起止（左闭右开）
        LocalDateTime currentStart = yearMonth.atDay(1).atStartOfDay();
        LocalDateTime currentEnd = yearMonth.plusMonths(1).atDay(1).atStartOfDay();
        LocalDateTime lastStart = yearMonth.minusMonths(1).atDay(1).atStartOfDay();
        LocalDateTime lastEnd = yearMonth.atDay(1).atStartOfDay();
        // 本月汇总 + 上月汇总 + 本月分类占比（支出，前 5）
        StatsSummaryVO currentSummary = statsService.getSummary(buildSummaryBO(ledgerId, currentStart, currentEnd, null));
        StatsSummaryVO lastSummary = statsService.getSummary(buildSummaryBO(ledgerId, lastStart, lastEnd, null));
        List<StatsCategorySummaryVO> categoryTop = statsService.getCategorySummary(
                buildSummaryBO(ledgerId, currentStart, currentEnd, TYPE_EXPENSE));
        List<StatsCategorySummaryVO> categoryTop5 = categoryTop == null
                ? Collections.emptyList()
                : categoryTop.stream().limit(CATEGORY_TOP).collect(Collectors.toList());
        boolean noData = isNoData(currentSummary);
        // 三个统计维度：趋势提炼 / 分类环比异常 / 标签 Top（统计层算好喂给 AI）
        AiMonthlyReportVO.TrendSummary trendSummary = buildTrendSummary(ledgerId, currentStart, currentEnd);
        List<AiMonthlyReportVO.CategoryCompare> categoryCompare =
                buildCategoryCompare(ledgerId, currentStart, currentEnd, lastStart, lastEnd);
        List<StatsTagSummaryVO> tagTop3 = buildTagTop3(ledgerId, currentStart, currentEnd);
        // 组装聚合 JSON 喂 AI 生成中文报告
        Map<String, Object> payload = new HashMap<>();
        payload.put("month", targetMonth);
        payload.put("currentMonth", summarize(currentSummary));
        payload.put("lastMonth", summarize(lastSummary));
        List<Map<String, Object>> catPayload = categoryTop5.stream().map(c -> {
            Map<String, Object> m = new HashMap<>();
            m.put("name", c.getCategoryName());
            m.put("amount", c.getTotalAmount());
            m.put("ratio", c.getRatio());
            return m;
        }).collect(Collectors.toList());
        payload.put("categoryTop", catPayload);
        // 趋势提炼转 Map（无数据为 null）
        Map<String, Object> trendPayload = null;
        if (trendSummary != null) {
            trendPayload = new HashMap<>();
            trendPayload.put("first", trendSummary.getFirstPeriodExpense());
            trendPayload.put("mid", trendSummary.getMidPeriodExpense());
            trendPayload.put("last", trendSummary.getLastPeriodExpense());
            trendPayload.put("peakDay", trendSummary.getPeakDay());
            trendPayload.put("peakDayExpense", trendSummary.getPeakDayExpense());
        }
        payload.put("trend", trendPayload);
        // 分类环比异常转 Map 列表
        List<Map<String, Object>> comparePayload = categoryCompare.stream().map(c -> {
            Map<String, Object> m = new HashMap<>();
            m.put("name", c.getCategoryName());
            m.put("currentAmount", c.getCurrentAmount());
            m.put("lastAmount", c.getLastAmount());
            m.put("changeAmount", c.getChangeAmount());
            m.put("changeRate", c.getChangeRate());
            return m;
        }).collect(Collectors.toList());
        payload.put("categoryCompare", comparePayload);
        // 标签 Top 转 Map 列表
        List<Map<String, Object>> tagPayload = tagTop3.stream().map(t -> {
            Map<String, Object> m = new HashMap<>();
            m.put("name", t.getTagName());
            m.put("amount", t.getTotalAmount());
            m.put("ratio", t.getRatio());
            return m;
        }).collect(Collectors.toList());
        payload.put("tagTop", tagPayload);
        String aiResponse = callAi(buildReportSystemPrompt(noData),
                "请对以下账本 " + targetMonth + " 月的收支情况生成月度报告。数据 JSON:\n" + JSONUtil.toJsonStr(payload));
        // 组装 VO
        AiMonthlyReportVO vo = new AiMonthlyReportVO();
        vo.setMonth(targetMonth);
        vo.setCurrentSummary(currentSummary);
        vo.setLastSummary(lastSummary);
        vo.setCategoryList(categoryTop5);
        vo.setTrendSummary(trendSummary);
        vo.setCategoryCompare(categoryCompare);
        vo.setTagList(tagTop3);
        vo.setReport(StrUtil.trim(aiResponse));
        return vo;
    }

    @Override
    // 外部网络调用（DeepSeek）不能处于 REQUIRED 长事务中：NOT_SUPPORTED 挂起可能存在的上游事务，
    // 保证 AI 调用全程不持有 DB 事务；本接口只读不落库，无任何写路径。
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public AiParseBillVO parseBill(AiParseBillBO parseBillBO) {
        Long ledgerId = parseBillBO.getLedgerId();
        // 校验账本存在且归属当前用户
        ledgerService.validateLedgerOwner(ledgerId);
        // 校验 AI 查询功能启用
        validateAiEnabled();
        // 加载该账本可用钱包及"预置 + 该账本"分类作为白名单
        List<Wallet> wallets = walletMapper.selectList(new LambdaQueryWrapper<Wallet>()
                .eq(Wallet::getLedgerId, ledgerId)
                .eq(Wallet::getStatus, 0));
        if (wallets == null || wallets.isEmpty()) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.AI_PARSE_BILL_NO_WALLET);
        }
        Map<Long, Category> visibleCategories = buildVisibleCategories(ledgerId);
        // 调用 AI 解析（只允许返回 JSON 字段，ID 必须取白名单）
        String aiResponse = callAi(buildParseBillSystemPrompt(wallets, visibleCategories),
                buildParseBillUserPrompt(parseBillBO.getText()));
        // 解析并做白名单归属/类型一致性二次校验
        return parseBillResult(aiResponse, walletIdSet(wallets), visibleCategories, ledgerId);
    }

    @Override
    // 外部网络调用（DeepSeek）不能处于 REQUIRED 长事务中：NOT_SUPPORTED 挂起可能存在的上游事务，
    // 保证 AI 调用全程不持有 DB 事务；本接口只读不落库，无任何写路径。
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public AiSceneReportVO sceneReport(AiSceneReportBO sceneReportBO) {
        // 时间范围校验：start < end 且跨度最长 366 天（左闭右开）
        LocalDateTime start = sceneReportBO.getStart();
        LocalDateTime end = sceneReportBO.getEnd();
        if (start == null || end == null || !end.isAfter(start)) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.AI_SCENE_RANGE_INVALID);
        }
        long days = ChronoUnit.DAYS.between(start.toLocalDate(), end.toLocalDate());
        if (days < 1 || days > SCENE_MAX_DAYS) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.AI_SCENE_RANGE_INVALID);
        }
        // 去重后 1~10 个账本，逐一校验归属；混入他人账本整体 403
        // （BO 原始列表只做 min=1 校验，11 个重复 ID 去重后合法；此处按去重后数量做 1~10 校验）
        List<Long> ledgerIds = sceneReportBO.getLedgerIds() == null
                ? Collections.emptyList() : sceneReportBO.getLedgerIds().stream().distinct().collect(Collectors.toList());
        if (ledgerIds.isEmpty() || ledgerIds.size() > 10) {
            throw ServiceExceptionUtil.exception(GlobalErrorCodeConstants.BAD_REQUEST);
        }
        Map<Long, Ledger> ledgers = new LinkedHashMap<>();
        for (Long ledgerId : ledgerIds) {
            ledgers.put(ledgerId, ledgerService.validateLedgerOwner(ledgerId));
        }
        // 校验 AI 查询功能启用
        validateAiEnabled();
        // 各账本小计 + 合并总计，全部由现有 StatsService 聚合计算
        BigDecimal totalIncome = BigDecimal.ZERO;
        BigDecimal totalExpense = BigDecimal.ZERO;
        long totalBillCount = 0;
        List<AiSceneReportVO.LedgerSummary> ledgerList = new ArrayList<>();
        for (Map.Entry<Long, Ledger> entry : ledgers.entrySet()) {
            Long ledgerId = entry.getKey();
            Ledger ledger = entry.getValue();
            StatsQueryBO queryBO = buildSummaryBO(ledgerId, start, end, null);
            StatsSummaryVO summary = statsService.getSummary(queryBO);
            StatsSummaryVO expenseSummary = statsService.getSummary(buildSummaryBO(ledgerId, start, end, TYPE_EXPENSE));
            StatsSummaryVO incomeSummary = statsService.getSummary(buildSummaryBO(ledgerId, start, end, TYPE_INCOME));
            // 笔数：分类占比统计按类型聚合的 COUNT 之和（type1 + type2）
            long count = countOf(statsService.getCategorySummary(buildSummaryBO(ledgerId, start, end, TYPE_EXPENSE)))
                    + countOf(statsService.getCategorySummary(buildSummaryBO(ledgerId, start, end, TYPE_INCOME)));
            BigDecimal income = nullSafe(incomeSummary == null ? null : incomeSummary.getTotalIncome());
            BigDecimal expense = nullSafe(expenseSummary == null ? null : expenseSummary.getTotalExpense());
            BigDecimal balance = nullSafe(summary == null ? null : summary.getBalance());
            AiSceneReportVO.LedgerSummary item = new AiSceneReportVO.LedgerSummary();
            item.setLedgerId(ledgerId);
            item.setLedgerName(ledger.getName());
            item.setIncome(income.setScale(2, RoundingMode.HALF_UP));
            item.setExpense(expense.setScale(2, RoundingMode.HALF_UP));
            item.setBalance(balance.setScale(2, RoundingMode.HALF_UP));
            item.setBillCount(count);
            ledgerList.add(item);
            totalIncome = totalIncome.add(income);
            totalExpense = totalExpense.add(expense);
            totalBillCount += count;
        }
        // 各账本收入/支出占比（占合并总计的比例，百分比后端算好，保留 2 位小数）；分母为 0 时为 0
        for (AiSceneReportVO.LedgerSummary ls : ledgerList) {
            ls.setIncomeRatio(percentRatio(ls.getIncome(), totalIncome));
            ls.setExpenseRatio(percentRatio(ls.getExpense(), totalExpense));
        }
        // 组装 VO（先返回后端聚合数字，前端可核对）
        AiSceneReportVO vo = new AiSceneReportVO();
        vo.setSceneName(sceneReportBO.getSceneName());
        vo.setStart(start);
        vo.setEnd(end);
        vo.setTotalIncome(totalIncome.setScale(2, RoundingMode.HALF_UP));
        vo.setTotalExpense(totalExpense.setScale(2, RoundingMode.HALF_UP));
        vo.setBalance(totalIncome.subtract(totalExpense).setScale(2, RoundingMode.HALF_UP));
        vo.setBillCount(totalBillCount);
        vo.setLedgerList(ledgerList);
        // AI 仅对已聚合数字生成 3~5 句解释（不发送账单明细）
        String aiSummary = callAi(buildSceneSystemPrompt(),
                buildSceneUserPrompt(sceneReportBO.getSceneName(), sceneReportBO.getQuestion(), vo));
        vo.setSummary(StrUtil.trim(aiSummary));
        return vo;
    }

    @Override
    // 外部网络调用（DeepSeek）不能处于 REQUIRED 长事务中：NOT_SUPPORTED 挂起可能存在的上游事务，
    // 保证 AI 调用全程不持有 DB 事务；本接口只读不落库，无任何写路径。
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public AiRecurringSuggestVO recurringSuggest(AiRecurringSuggestBO suggestBO) {
        Long ledgerId = suggestBO.getLedgerId();
        // 校验账本存在且归属当前用户
        ledgerService.validateLedgerOwner(ledgerId);
        // 校验 AI 查询功能启用
        validateAiEnabled();
        int lookbackDays = suggestBO.getLookbackDays() == null ? 180 : suggestBO.getLookbackDays();
        if (lookbackDays < 30 || lookbackDays > 365) {
            throw ServiceExceptionUtil.exception(GlobalErrorCodeConstants.BAD_REQUEST);
        }
        int limit = suggestBO.getLimit() == null ? 10 : suggestBO.getLimit();
        if (limit < 1 || limit > 20) {
            throw ServiceExceptionUtil.exception(GlobalErrorCodeConstants.BAD_REQUEST);
        }
        // 只查当前账本 type1/2、deleted=0，建议排除 exclude_from_stat；按回看窗口取原始账单
        LocalDateTime start = LocalDate.now().minusDays(lookbackDays).atStartOfDay();
        List<Bill> bills = billMapper.selectList(new LambdaQueryWrapper<Bill>()
                .eq(Bill::getLedgerId, ledgerId)
                .in(Bill::getType, TYPE_EXPENSE, TYPE_INCOME)
                .eq(Bill::getDeleted, false)
                .ge(Bill::getBillTime, start)
                .orderByAsc(Bill::getBillTime));
        if (bills == null || bills.isEmpty()) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.AI_RECURRING_NO_DATA);
        }
        // 后端按 type+wallet+category+规范化 remark/amount 聚合出候选（至少 3 次）及日期序列
        List<AiRecurringSuggestVO.Candidate> candidates = buildRecurringCandidates(bills, limit);
        if (candidates.isEmpty()) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.AI_RECURRING_NO_DATA);
        }
        // AI 仅对候选排序/生成理由（不能凭空新增候选或 ID，applyRecurringAiRanking 白名单校验候选 index）
        try {
            String aiResponse = callAi(buildRecurringSystemPrompt(),
                    buildRecurringUserPrompt(candidates));
            candidates = applyRecurringAiRanking(aiResponse, candidates);
        } catch (ServiceException e) {
            // AI 不可用（未配置/未启用/超时/拒绝等已转换为业务异常）：按既有错误返回，不自动创建规则
            throw e;
        }
        // 组装 VO，限制最多 limit 条
        AiRecurringSuggestVO vo = new AiRecurringSuggestVO();
        vo.setCandidates(candidates.stream().limit(limit).collect(Collectors.toList()));
        return vo;
    }

    /**
     * 校验 AI 查询功能已启用且已配置密钥
     */
    private void validateAiEnabled() {
        if (!aiEnabled) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.AI_QUERY_NOT_ENABLED);
        }
        if (StrUtil.isBlank(deepseekApiKey)) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.AI_QUERY_NOT_CONFIGURED);
        }
    }

    // ==================== 一句话记账（只预填）====================

    /**
     * 组装一句话记账 system Prompt：只允许返回 JSON，ID 必须取白名单
     */
    private String buildParseBillSystemPrompt(List<Wallet> wallets, Map<Long, Category> visibleCategories) {
        String walletList = wallets.stream()
                .map(w -> w.getId() + ":" + w.getName())
                .collect(Collectors.joining("\n"));
        String categoryList = visibleCategories.values().stream()
                .sorted((a, b) -> {
                    if (!a.getType().equals(b.getType())) {
                        return Integer.compare(a.getType(), b.getType());
                    }
                    return Long.compare(a.getId(), b.getId());
                })
                .map(c -> c.getId() + ":" + (c.getType() == TYPE_EXPENSE ? "支出" : "收入") + ":" + c.getName())
                .collect(Collectors.joining("\n"));
        return "你是个人记账助手。根据用户的一句话记账文本，解析出一笔账单的字段，只输出一个 JSON 对象，不要其他文字、不要 Markdown 代码块。\n"
                + "JSON 字段：\n"
                + "type：整数，1支出 2收入，无法判断则不填。\n"
                + "amount：数字（正数），如 35.50，无法判断则不填。\n"
                + "billTime：字符串 yyyy-MM-dd HH:mm:ss，无法判断则不填（后端会回退当前时间）。\n"
                + "walletId：只能取下面钱包清单中的 id，无法判断则不填，禁止编造清单外 id。\n"
                + "categoryId：只能取下面分类清单中的 id，且分类类型必须与 type 一致，无法判断则不填，禁止编造清单外 id。\n"
                + "remark：字符串，一句话记账原文或整理后的备注，无则空字符串。\n"
                + "识别不出或不确定的字段一律省略，绝不编造。\n"
                + "可用钱包清单（格式：钱包id:名称）：\n" + walletList + "\n"
                + "可用分类清单（格式：分类id:类型:名称）：\n" + categoryList;
    }

    /**
     * 组装一句话记账 user Prompt：今天日期 + 记账文本
     */
    private String buildParseBillUserPrompt(String text) {
        return "今天是 " + LocalDate.now().toString() + "。记账文本：" + text;
    }

    /**
     * 解析一句话记账 AI 返回：白名单归属校验、分类 type 一致性、金额/时间合法；
     * AI 缺省或不合法字段返回空值（可编辑的明确缺省），不伪造 ID。
     */
    private AiParseBillVO parseBillResult(String aiResponse, Set<Long> walletIds,
                                          Map<Long, Category> visibleCategories, Long ledgerId) {
        AiParseBillVO vo = new AiParseBillVO();
        vo.setSuccess(false);
        if (StrUtil.isBlank(aiResponse)) {
            log.warn("[parseBill] AI 返回为空 ledgerId={}", ledgerId);
            return vo;
        }
        JSONObject parsed;
        try {
            // 统一剥离 ```json ``` 等 Markdown code fence
            parsed = JSONUtil.parseObj(AiJsonUtils.stripMarkdownFence(aiResponse));
        } catch (Exception e) {
            log.warn("[parseBill] AI 返回解析失败 ledgerId={} resp={}", ledgerId, AiJsonUtils.safeRespMetadata(aiResponse), e);
            return vo;
        }
        vo.setType(parseType(parsed.getStr("type"), ledgerId));
        vo.setAmount(parsePositiveAmount(parsed.getStr("amount")));
        vo.setBillTime(parseBillTime(parsed.getStr("billTime")));
        vo.setRemark(StrUtil.blankToDefault(parsed.getStr("remark"), null));
        // 钱包：必须命中该账本可用钱包白名单，否则空
        Long walletId = parsed.getLong("walletId");
        vo.setWalletId(walletId != null && walletIds.contains(walletId) ? walletId : null);
        // 分类：必须命中可见分类白名单且与 type 一致，否则空（type 为空时不校验一致性，命中即取）
        Long categoryId = parsed.getLong("categoryId");
        if (categoryId != null) {
            Category category = visibleCategories.get(categoryId);
            if (category != null && (vo.getType() == null || category.getType().equals(vo.getType()))) {
                vo.setCategoryId(categoryId);
            }
        }
        // 至少解析出一个有效字段（含钱包/分类/remark）即视为成功
        vo.setSuccess(vo.getType() != null || vo.getAmount() != null || vo.getBillTime() != null
                || vo.getWalletId() != null || vo.getCategoryId() != null || vo.getRemark() != null);
        return vo;
    }

    /**
     * 将钱包列表转成 id 集合
     */
    private Set<Long> walletIdSet(List<Wallet> wallets) {
        Set<Long> set = new HashSet<>();
        if (wallets != null) {
            for (Wallet w : wallets) {
                set.add(w.getId());
            }
        }
        return set;
    }

    /**
     * 解析金额为正数 BigDecimal，非法/空/非正返回 null
     */
    private BigDecimal parsePositiveAmount(String str) {
        try {
            if (StrUtil.isBlank(str)) {
                return null;
            }
            BigDecimal v = new BigDecimal(str.trim());
            return v.compareTo(BigDecimal.ZERO) > 0 ? v : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * 解析 billTime 为 LocalDateTime（yyyy-MM-dd HH:mm:ss），非法或空返回 null
     */
    private LocalDateTime parseBillTime(String str) {
        try {
            if (StrUtil.isBlank(str)) {
                return null;
            }
            return LocalDateTime.parse(str.trim(), BILL_TIME_FORMAT);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    // ==================== 多账本场景组合（后端算数、AI 解释）====================

    /**
     * 统计分类占比列表的笔数合计（count 为空计 0）
     */
    private long countOf(List<StatsCategorySummaryVO> list) {
        long total = 0;
        if (list != null) {
            for (StatsCategorySummaryVO vo : list) {
                total += vo.getBillCount() == null ? 0 : vo.getBillCount();
            }
        }
        return total;
    }

    /**
     * 空值安全取 BigDecimal
     */
    private BigDecimal nullSafe(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    /**
     * 计算占比（百分比数值，保留 2 位小数，如 65.00 表示 65%）；分母为 0 时返回 0
     */
    private BigDecimal percentRatio(BigDecimal part, BigDecimal whole) {
        if (part == null || whole == null || whole.compareTo(BigDecimal.ZERO) <= 0) {
            return BigDecimal.ZERO;
        }
        return part.multiply(new BigDecimal("100")).divide(whole, 2, RoundingMode.HALF_UP);
    }

    /**
     * 组装场景解释 system Prompt：只引用后端聚合数字，3~5 句；AI 禁止自行计算任何数字
     */
    private String buildSceneSystemPrompt() {
        return "你是个人记账财务顾问。根据提供的一段多账本场景聚合数字（收入/支出/结余/笔数/各账本小计/占比），"
                + "生成 3-5 句中文解释。必须引用真实数字，覆盖：整体收支与结余、各账本占比/对比、"
                + "可能的省钱建议。只输出报告文本，不要 JSON，不要额外格式。"
                + "禁止自行计算或新增任何数字：百分比、金额、笔数一律只用上面提供的已计算值直接引用，"
                + "不得推导、换算、新增或四舍五入出未提供的数字。";
    }

    /**
     * 组装场景解释 user Prompt：只含已聚合数字，不含任何账单明细
     */
    private String buildSceneUserPrompt(String sceneName, String question, AiSceneReportVO vo) {
        Map<String, Object> payload = new HashMap<>();
        payload.put("sceneName", sceneName == null ? "" : sceneName);
        payload.put("start", vo.getStart() == null ? "" : vo.getStart().toLocalDate().toString());
        payload.put("end", vo.getEnd() == null ? "" : vo.getEnd().toLocalDate().toString());
        payload.put("totalIncome", vo.getTotalIncome());
        payload.put("totalExpense", vo.getTotalExpense());
        payload.put("balance", vo.getBalance());
        payload.put("billCount", vo.getBillCount());
        List<Map<String, Object>> ledgers = new ArrayList<>();
        if (vo.getLedgerList() != null) {
            for (AiSceneReportVO.LedgerSummary ls : vo.getLedgerList()) {
                Map<String, Object> m = new HashMap<>();
                m.put("ledgerName", ls.getLedgerName());
                m.put("income", ls.getIncome());
                m.put("expense", ls.getExpense());
                m.put("balance", ls.getBalance());
                m.put("billCount", ls.getBillCount());
                m.put("incomeRatio", ls.getIncomeRatio());
                m.put("expenseRatio", ls.getExpenseRatio());
                ledgers.add(m);
            }
        }
        payload.put("ledgers", ledgers);
        payload.put("question", question == null ? "" : question);
        return "请对以下多账本场景生成解释。聚合数据 JSON（所有数字与百分比均已经由后端计算，请直接引用，不得自行计算或新增任何数字）：\n"
                + JSONUtil.toJsonStr(payload);
    }

    // ==================== AI 周期发现（只建议）====================

    /**
     * 后端按 type+wallet+category+规范化 remark/amount 聚合出至少 3 次候选及日期序列。
     * <p>候选数字（周期类型/触发日/星期/稳定金额/置信度）全部由后端推断，AI 不得新增候选或 ID。
     */
    private List<AiRecurringSuggestVO.Candidate> buildRecurringCandidates(List<Bill> bills, int limit) {
        // 按 类型+钱包+分类+规范化备注 分组
        Map<String, List<Bill>> groups = new LinkedHashMap<>();
        for (Bill bill : bills) {
            if (bill.getExcludeFromStat() != null && bill.getExcludeFromStat() == 1) {
                continue;
            }
            if (bill.getAmount() == null || bill.getBillTime() == null) {
                continue;
            }
            String key = bill.getType() + "|" + nullSafeId(bill.getWalletId()) + "|"
                    + nullSafeId(bill.getCategoryId()) + "|" + normalizeRemark(bill.getRemark());
            groups.computeIfAbsent(key, k -> new ArrayList<>()).add(bill);
        }
        List<AiRecurringSuggestVO.Candidate> candidates = new ArrayList<>();
        for (List<Bill> group : groups.values()) {
            // 稳定金额 = 出现次数最多的原金额
            BigDecimal stableAmount = mostFrequentAmount(group);
            // 排除金额不稳定的组（金额离散性大不适合建周期规则）
            if (stableAmount == null) {
                continue;
            }
            // 尝试按金额 + 备注二次分组得到日期序列（同一组内再按金额聚合成日期列表，保证至少 3 次）
            for (List<Bill> subGroup : splitByAmount(group, stableAmount)) {
                if (subGroup.size() < RECURRING_MIN_OCCURRENCES) {
                    continue;
                }
                AiRecurringSuggestVO.Candidate candidate = inferCandidate(subGroup, stableAmount);
                if (candidate != null) {
                    candidates.add(candidate);
                }
            }
        }
        // 置信度（离散系数，越小越稳定）升序取前 limit
        candidates.sort(Comparator.comparing(AiRecurringSuggestVO.Candidate::getConfidence,
                Comparator.nullsLast(Comparator.naturalOrder())));
        return candidates.stream().limit(limit).collect(Collectors.toList());
    }

    /**
     * 规范化备注：null/空串统一为 ""，去除首尾空白
     */
    private String normalizeRemark(String remark) {
        return StrUtil.blankToDefault(remark, "").trim();
    }

    /**
     * id 空值安全（null 归 0）
     */
    private long nullSafeId(Long id) {
        return id == null ? 0L : id;
    }

    /**
     * 取组内出现次数最多的原金额；全部金额为 0 或离散性过大时返回 null
     */
    private BigDecimal mostFrequentAmount(List<Bill> bills) {
        Map<BigDecimal, Integer> freq = new HashMap<>();
        for (Bill bill : bills) {
            BigDecimal amount = bill.getAmount().setScale(2, RoundingMode.HALF_UP);
            freq.put(amount, freq.getOrDefault(amount, 0) + 1);
        }
        Map.Entry<BigDecimal, Integer> best = null;
        for (Map.Entry<BigDecimal, Integer> e : freq.entrySet()) {
            if (best == null || e.getValue() > best.getValue()) {
                best = e;
            }
        }
        if (best == null || best.getValue() < RECURRING_MIN_OCCURRENCES
                || best.getKey().compareTo(BigDecimal.ZERO) <= 0) {
            return null;
        }
        return best.getKey();
    }

    /**
     * 按稳定金额拆分子组（金额偏差在 1% 内视为同组，返回日期序列）
     */
    private List<List<Bill>> splitByAmount(List<Bill> group, BigDecimal stableAmount) {
        List<List<Bill>> result = new ArrayList<>();
        List<Bill> current = new ArrayList<>();
        // 组内按时间升序已保证；把金额接近稳定金额的账单收进同一序列
        for (Bill bill : group) {
            BigDecimal amount = bill.getAmount().setScale(2, RoundingMode.HALF_UP);
            boolean close = stableAmount.compareTo(BigDecimal.ZERO) != 0
                    && amount.subtract(stableAmount).abs()
                    .compareTo(stableAmount.abs().multiply(new BigDecimal("0.01"))) <= 0;
            if (close) {
                current.add(bill);
            } else if (!current.isEmpty()) {
                result.add(current);
                current = new ArrayList<>();
            }
        }
        if (!current.isEmpty()) {
            result.add(current);
        }
        return result.isEmpty() ? Collections.singletonList(new ArrayList<>(group)) : result;
    }

    /**
     * 由同一金额/备注的日期序列推断周期：先试每月（dayOfMonth 分布稳定），再试每周（dayOfWeek 稳定）
     */
    private AiRecurringSuggestVO.Candidate inferCandidate(List<Bill> subGroup, BigDecimal stableAmount) {
        // 日期序列按时间升序
        List<LocalDate> dates = subGroup.stream()
                .map(b -> b.getBillTime().toLocalDate())
                .sorted()
                .collect(Collectors.toList());
        // 每月：日号相同
        Map<Integer, Integer> domFreq = new HashMap<>();
        for (LocalDate d : dates) {
            domFreq.put(d.getDayOfMonth(), domFreq.getOrDefault(d.getDayOfMonth(), 0) + 1);
        }
        int dom = mostFrequentKey(domFreq, dates.size());
        if (dom > 0 && domFreq.getOrDefault(dom, 0) >= RECURRING_MIN_OCCURRENCES) {
            return buildCandidate(subGroup.get(0), stableAmount, PERIOD_TYPE_MONTHLY, dom, null, dates);
        }
        // 每周：星期相同
        Map<Integer, Integer> dowFreq = new HashMap<>();
        for (LocalDate d : dates) {
            int dow = d.getDayOfWeek().getValue();
            dowFreq.put(dow, dowFreq.getOrDefault(dow, 0) + 1);
        }
        int dow = mostFrequentKey(dowFreq, dates.size());
        if (dow > 0 && dowFreq.getOrDefault(dow, 0) >= RECURRING_MIN_OCCURRENCES) {
            return buildCandidate(subGroup.get(0), stableAmount, PERIOD_TYPE_WEEKLY, null, dow, dates);
        }
        return null;
    }

    /**
     * 取出现次数最多的键；无（频率不足半数）返回 0
     */
    private int mostFrequentKey(Map<Integer, Integer> freq, int total) {
        int bestKey = 0;
        int bestCount = 0;
        for (Map.Entry<Integer, Integer> e : freq.entrySet()) {
            if (e.getValue() > bestCount) {
                bestCount = e.getValue();
                bestKey = e.getKey();
            }
        }
        return bestKey;
    }

    /**
     * 组装候选对象：字段与 RecurringRuleBO 直接可映射
     */
    private AiRecurringSuggestVO.Candidate buildCandidate(Bill sample, BigDecimal stableAmount,
                                                          int periodType, Integer dayOfMonth, Integer dayOfWeek,
                                                          List<LocalDate> dates) {
        AiRecurringSuggestVO.Candidate candidate = new AiRecurringSuggestVO.Candidate();
        candidate.setType(sample.getType());
        candidate.setWalletId(sample.getWalletId());
        candidate.setCategoryId(sample.getCategoryId());
        candidate.setAmount(stableAmount.setScale(2, RoundingMode.HALF_UP));
        candidate.setPeriodType(periodType);
        candidate.setDayOfMonth(dayOfMonth);
        candidate.setDayOfWeek(dayOfWeek);
        candidate.setRemark(sample.getRemark());
        // 出现次数 = 序列账单数；日期序列按时间升序（供用户/AI 核对）
        candidate.setOccurrenceCount(dates.size());
        candidate.setDateList(dates.stream()
                .map(d -> d.toString())
                .collect(Collectors.toList()));
        // 置信度 = 触发日/星期出现次数占比（越小越稳定）
        int n = dates.size();
        BigDecimal confidence = BigDecimal.ZERO;
        if (n > 0) {
            // 命中次数 = 出现次数最多的触发日/星期
            Map<Integer, Integer> freq = new HashMap<>();
            for (LocalDate d : dates) {
                int key = periodType == PERIOD_TYPE_WEEKLY ? d.getDayOfWeek().getValue() : d.getDayOfMonth();
                freq.put(key, freq.getOrDefault(key, 0) + 1);
            }
            int maxCount = freq.values().stream().max(Integer::compareTo).orElse(0);
            confidence = BigDecimal.ONE.subtract(
                    BigDecimal.valueOf(maxCount).divide(BigDecimal.valueOf(n), 4, RoundingMode.HALF_UP));
        }
        candidate.setConfidence(confidence);
        candidate.setReason("");
        return candidate;
    }

    /**
     * 组装周期发现 system Prompt：AI 只能对候选排序/生成理由，不得新增候选或 ID，
     * 禁止生成未提供的次数、月份跨度、金额等数字
     */
    private String buildRecurringSystemPrompt() {
        return "你是个人记账周期规则发现助手。下面是由后端根据历史账单聚合出的周期候选（编号、类型、钱包、分类、金额、周期、触发日/星期、备注、置信度、出现次数、日期序列摘要）。"
                + "请为每个候选生成一句简短中文理由（基于候选自身的真实性，如\"近 6 个月每月 15 日稳定支出\"），"
                + "并按可信度从高到低排序。只输出 JSON 数组：[{\"candidateIndex\": 数字(候选顺序号), \"reason\": \"一句话理由\"}]。"
                + "禁止新增候选、禁止修改任何候选的金额/类型/钱包/分类/周期/触发日/星期/备注/次数/日期。"
                + "禁止计算或生成未提供的次数、月份跨度、金额等数字：理由只能直接引用候选里已有的 amount/occurrenceCount/日期摘要，不得推导出额外数字。"
                + "只输出 JSON，不要其他文字。";
    }

    /**
     * 组装周期发现 user Prompt：候选聚合 JSON（含出现次数 occurrenceCount 与日期序列 dateList 摘要，无原始账单明细）
     */
    private String buildRecurringUserPrompt(List<AiRecurringSuggestVO.Candidate> candidates) {
        List<Map<String, Object>> rows = new ArrayList<>();
        int i = 0;
        for (AiRecurringSuggestVO.Candidate c : candidates) {
            Map<String, Object> m = new HashMap<>();
            m.put("candidateIndex", i);
            m.put("type", c.getType());
            m.put("amount", c.getAmount());
            m.put("periodType", c.getPeriodType());
            m.put("dayOfMonth", c.getDayOfMonth());
            m.put("dayOfWeek", c.getDayOfWeek());
            m.put("remark", c.getRemark());
            m.put("confidence", c.getConfidence());
            m.put("occurrenceCount", c.getOccurrenceCount());
            m.put("dateList", c.getDateList());
            rows.add(m);
            i++;
        }
        return "周期候选（顺序为当前排序，请按可信度重排并给理由；出现次数/日期序列已由后端提供，直接引用即可）：\n" + JSONUtil.toJsonStr(rows);
    }

    /**
     * 应用 AI 对候选的排序/理由：白名单校验（候选必须在后端已生成集合内），
     * AI 非法/编造候选一律忽略，只保留后端真实候选。
     */
    private List<AiRecurringSuggestVO.Candidate> applyRecurringAiRanking(String aiResponse,
                                                                         List<AiRecurringSuggestVO.Candidate> candidates) {
        if (StrUtil.isBlank(aiResponse)) {
            return candidates;
        }
        JSONArray parsed;
        try {
            // 统一剥离 ```json ``` 等 Markdown code fence
            parsed = JSONUtil.parseArray(AiJsonUtils.stripMarkdownFence(aiResponse));
        } catch (Exception e) {
            log.warn("[recurringSuggest] AI 返回解析失败 resp={}", AiJsonUtils.safeRespMetadata(aiResponse), e);
            return candidates;
        }
        // 收集 AI 的排序索引与理由；白名单：只认后端候选数量范围内的索引
        Map<Integer, String> indexToReason = new HashMap<>();
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < parsed.size(); i++) {
            try {
                JSONObject obj = parsed.getJSONObject(i);
                Integer idx = obj.getInt("candidateIndex");
                String reason = obj.getStr("reason");
                if (idx == null || idx < 0 || idx >= candidates.size()) {
                    continue;
                }
                indexToReason.put(idx, reason);
                order.add(idx);
            } catch (Exception e) {
                log.debug("[recurringSuggest] AI 返回单条非法 index={}", i);
            }
        }
        // 排序：AI 排在前面的在前，未被 AI 提及的按原顺序排在后面
        List<AiRecurringSuggestVO.Candidate> result = new ArrayList<>();
        Set<Integer> used = new HashSet<>();
        for (Integer idx : order) {
            if (!used.add(idx)) {
                continue;
            }
            AiRecurringSuggestVO.Candidate c = candidates.get(idx);
            c.setReason(StrUtil.blankToDefault(indexToReason.get(idx), ""));
            result.add(c);
        }
        for (int i = 0; i < candidates.size(); i++) {
            if (used.contains(i)) {
                continue;
            }
            result.add(candidates.get(i));
        }
        return result;
    }

    /**
     * 构建当前账本可见分类清单（全局预置 + 本账本私有）
     */
    private Map<Long, Category> buildVisibleCategories(Long ledgerId) {
        List<Category> list = categoryMapper.selectList(new LambdaQueryWrapper<Category>()
                .in(Category::getLedgerId, 0L, ledgerId));
        Map<Long, Category> map = new HashMap<>();
        for (Category c : list) {
            map.put(c.getId(), c);
        }
        return map;
    }

    /**
     * 调用 AI 并对返回施加超时控制
     * <p>线程池拒绝/超时/中断/调用异常均转为业务异常；超时/中断/调用异常时一律
     * {@code cancel(true)} 取消任务，中断时恢复线程中断标志；业务错误（ServiceException）不吞掉。
     */
    private String callAi(String systemText, String userText) {
        SystemMessage system = new SystemMessage(systemText);
        UserMessage user = new UserMessage(userText);
        Future<String> future;
        try {
            future = aiClassifyExecutor.submit(() -> {
                ChatResponse response = chatModel.call(new Prompt(system, user));
                return response.getResult().getOutput().getText();
            });
        } catch (java.util.concurrent.RejectedExecutionException e) {
            log.warn("[aiQuery] AI 线程池已满被拒绝");
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.AI_QUERY_CALL_FAIL);
        }
        try {
            return future.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (java.util.concurrent.TimeoutException e) {
            future.cancel(true);
            log.warn("[aiQuery] AI 调用超时 timeout={}ms", timeoutMs);
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.AI_QUERY_CALL_FAIL);
        } catch (InterruptedException e) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.AI_QUERY_CALL_FAIL);
        } catch (java.util.concurrent.ExecutionException e) {
            future.cancel(true);
            log.warn("[aiQuery] AI 调用失败", e);
            if (e.getCause() instanceof ServiceException) {
                throw (ServiceException) e.getCause();
            }
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.AI_QUERY_CALL_FAIL);
        }
    }

    /**
     * 组装查账 system Prompt：只输出 JSON 查询条件对象
     */
    private String buildQuerySystemPrompt(Map<Long, Category> visibleCategories) {
        String categories = visibleCategories.values().stream()
                .sorted((a, b) -> {
                    if (!a.getType().equals(b.getType())) {
                        return Integer.compare(a.getType(), b.getType());
                    }
                    return Long.compare(a.getId(), b.getId());
                })
                .map(c -> c.getId() + ":" + (c.getType() == TYPE_EXPENSE ? "支出" : "收入") + ":" + c.getName())
                .collect(Collectors.joining("\n"));
        return "你是个人记账查账助手。根据用户的自然语言问题，返回一句话查询条件 JSON 对象，不要其他文字。\n"
                + "JSON 字段：\n"
                + "type：整数，1 支出、2 收入；无法判断时不填。\n"
                + "timeRange：字符串，只能取 this_month / last_month / this_year / last_7_days / all 之一，默认 this_month。\n"
                + "categoryName：字符串，用户提到的分类名称（只能取下面分类清单中的名称，禁止编造清单外分类名）；商家名或无法识别时留空字符串。\n"
                + "keyword：字符串，用户提到的商家名、店名或明细关键词，用于备注模糊检索；无则留空字符串。\n"
                + "商家名入 keyword，不选分类；识别不出就省略，绝不编造。\n"
                + "仅输出 JSON 对象，例如 {\"type\":1,\"timeRange\":\"last_month\",\"categoryName\":\"餐饮\",\"keyword\":\"\"}。\n"
                + "可用分类清单（格式：分类id:类型:名称）：\n" + categories;
    }

    /**
     * 组装查账 user Prompt：今天日期 + 用户问题
     */
    private String buildQueryUserPrompt(String question) {
        return "今天是 " + LocalDate.now().toString() + "。用户问题：" + question;
    }

    /**
     * 组装月度报告 system Prompt：3-5 句中文报告，必须引用真实数字
     */
    private String buildReportSystemPrompt(boolean noData) {
        if (noData) {
            return "你是个人记账财务顾问。本月暂无收支记录时，只输出固定文案「本月暂无收支记录」。";
        }
        return "你是个人记账财务顾问。根据提供的账面数据生成 3-6 句中文月度报告，必须引用真实数字，"
                + "覆盖以下维度：整体收支（支出/收入/结余）、分类结构（占比最高的分类）、"
                + "趋势（上旬/中旬/下旬支出与单日最高支出）、环比异常（哪个分类较上月涨/跌了多少金额与幅度）、"
                + "标签（占比靠前的标签）、省钱建议。只输出报告文本，不要 JSON，不要额外格式。";
    }

    /**
     * 提炼本月支出趋势：上/中/下旬支出合计 + 单日最高支出（统计层算好，不喂原始 30 天数据）
     *
     * @param ledgerId 账本编号
     * @param start    统计开始时间（含）
     * @param end      统计结束时间（不含）
     * @return 趋势提炼对象；本月无按日支出数据时返回 null
     */
    private AiMonthlyReportVO.TrendSummary buildTrendSummary(Long ledgerId, LocalDateTime start, LocalDateTime end) {
        List<StatsTrendVO> trendList = statsService.getTrend(
                buildSummaryBO(ledgerId, start, end, TYPE_EXPENSE), "day");
        if (trendList == null || trendList.isEmpty()) {
            return null;
        }
        BigDecimal first = BigDecimal.ZERO;
        BigDecimal mid = BigDecimal.ZERO;
        BigDecimal last = BigDecimal.ZERO;
        String peakDay = null;
        BigDecimal peakExpense = BigDecimal.ZERO;
        for (StatsTrendVO item : trendList) {
            BigDecimal expense = item.getExpenseAmount() == null ? BigDecimal.ZERO : item.getExpenseAmount();
            // 按日期（yyyy-MM-dd）划分上/中/下旬（日<=10 上旬，11-20 中旬，>=21 下旬）
            int day = LocalDate.parse(item.getPeriod()).getDayOfMonth();
            if (day <= 10) {
                first = first.add(expense);
            } else if (day <= 20) {
                mid = mid.add(expense);
            } else {
                last = last.add(expense);
            }
            // 记录单日支出最高日
            if (peakDay == null || expense.compareTo(peakExpense) > 0) {
                peakDay = item.getPeriod();
                peakExpense = expense;
            }
        }
        AiMonthlyReportVO.TrendSummary summary = new AiMonthlyReportVO.TrendSummary();
        summary.setFirstPeriodExpense(first.setScale(2, RoundingMode.HALF_UP));
        summary.setMidPeriodExpense(mid.setScale(2, RoundingMode.HALF_UP));
        summary.setLastPeriodExpense(last.setScale(2, RoundingMode.HALF_UP));
        summary.setPeakDay(peakDay);
        summary.setPeakDayExpense(peakExpense.setScale(2, RoundingMode.HALF_UP));
        return summary;
    }

    /**
     * 计算分类环比异常：本月 vs 上月各分类的金额差与变化率，取变化最大的 Top3 增长 + Top3 下降
     *
     * @param ledgerId  账本编号
     * @param curStart  本月开始时间（含）
     * @param curEnd    本月结束时间（不含）
     * @param lastStart 上月开始时间（含）
     * @param lastEnd   上月结束时间（不含）
     * @return 分类环比对比项列表（最多 6 条，可空）
     */
    private List<AiMonthlyReportVO.CategoryCompare> buildCategoryCompare(Long ledgerId, LocalDateTime curStart,
                                                                        LocalDateTime curEnd, LocalDateTime lastStart,
                                                                        LocalDateTime lastEnd) {
        // 本月 / 上月 各分类支出金额映射
        Map<Long, BigDecimal> currentMap = categoryAmountMap(statsService.getCategorySummary(
                buildSummaryBO(ledgerId, curStart, curEnd, TYPE_EXPENSE)));
        Map<Long, BigDecimal> lastMap = categoryAmountMap(statsService.getCategorySummary(
                buildSummaryBO(ledgerId, lastStart, lastEnd, TYPE_EXPENSE)));
        if (currentMap.isEmpty() && lastMap.isEmpty()) {
            return Collections.emptyList();
        }
        // 收集本月或上月出现过且名称可识别的分类，算环比（上月为 0 时变化率取 null）
        List<AiMonthlyReportVO.CategoryCompare> compares = new ArrayList<>();
        Map<Long, String> nameMap = buildVisibleCategories(ledgerId).entrySet().stream()
                .collect(Collectors.toMap(Map.Entry::getKey, e -> e.getValue().getName()));
        currentMap.forEach((categoryId, cur) -> {
            if (nameMap.containsKey(categoryId)) {
                compares.add(buildCategoryCompareItem(nameMap.get(categoryId), cur, lastMap.getOrDefault(categoryId, BigDecimal.ZERO)));
            }
        });
        lastMap.forEach((categoryId, last) -> {
            if (nameMap.containsKey(categoryId) && !currentMap.containsKey(categoryId)) {
                compares.add(buildCategoryCompareItem(nameMap.get(categoryId), BigDecimal.ZERO, last));
            }
        });
        if (compares.isEmpty()) {
            return Collections.emptyList();
        }
        // 按变化金额绝对值降序，取 Top3 增长 + Top3 下降（各方向不足则只取有的一边）
        compares.sort((a, b) -> b.getChangeAmount().abs().compareTo(a.getChangeAmount().abs()));
        List<AiMonthlyReportVO.CategoryCompare> result = new ArrayList<>();
        compares.stream().filter(c -> c.getChangeAmount().compareTo(BigDecimal.ZERO) > 0)
                .limit(3).forEach(result::add);
        compares.stream().filter(c -> c.getChangeAmount().compareTo(BigDecimal.ZERO) < 0)
                .limit(3).forEach(result::add);
        return result;
    }

    /**
     * 本月标签占比 Top（支出）
     *
     * @param ledgerId 账本编号
     * @param start    统计开始时间（含）
     * @param end      统计结束时间（不含）
     * @return 标签占比列表（前 TAG_TOP 条，可空）
     */
    private List<StatsTagSummaryVO> buildTagTop3(Long ledgerId, LocalDateTime start, LocalDateTime end) {
        List<StatsTagSummaryVO> tagList = statsService.getTagSummary(
                buildSummaryBO(ledgerId, start, end, TYPE_EXPENSE));
        return tagList == null ? Collections.emptyList()
                : tagList.stream().limit(TAG_TOP).collect(Collectors.toList());
    }

    /**
     * 将分类占比列表转成 分类id -> 金额 映射
     */
    private Map<Long, BigDecimal> categoryAmountMap(List<StatsCategorySummaryVO> list) {
        Map<Long, BigDecimal> map = new HashMap<>();
        if (list == null) {
            return map;
        }
        for (StatsCategorySummaryVO vo : list) {
            if (vo.getCategoryId() != null) {
                map.put(vo.getCategoryId(), vo.getTotalAmount() == null ? BigDecimal.ZERO : vo.getTotalAmount());
            }
        }
        return map;
    }

    /**
     * 组装单条分类环比对比项（金额保留 2 位，变化率保留 4 位；上月为 0 时变化率取 null）
     */
    private AiMonthlyReportVO.CategoryCompare buildCategoryCompareItem(String categoryName, BigDecimal currentAmount,
                                                                       BigDecimal lastAmount) {
        BigDecimal cur = currentAmount == null ? BigDecimal.ZERO : currentAmount;
        BigDecimal last = lastAmount == null ? BigDecimal.ZERO : lastAmount;
        BigDecimal change = cur.subtract(last);
        AiMonthlyReportVO.CategoryCompare compare = new AiMonthlyReportVO.CategoryCompare();
        compare.setCategoryName(categoryName);
        compare.setCurrentAmount(cur.setScale(2, RoundingMode.HALF_UP));
        compare.setLastAmount(last.setScale(2, RoundingMode.HALF_UP));
        compare.setChangeAmount(change.setScale(2, RoundingMode.HALF_UP));
        // 上月为 0 时变化率无意义，取 null；否则 变化金额/上月金额 保留 4 位
        if (last.compareTo(BigDecimal.ZERO) != 0) {
            compare.setChangeRate(change.divide(last, 4, RoundingMode.HALF_UP));
        }
        return compare;
    }

    /**
     * 解析 type 字段为 1 或 2，非法或空返回 null（不过滤类型）
     */
    private Integer parseType(String str, Long ledgerId) {
        try {
            if (StrUtil.isBlank(str)) {
                return null;
            }
            int v = Integer.parseInt(str.trim());
            if (v == TYPE_EXPENSE || v == TYPE_INCOME) {
                return v;
            }
            return null;
        } catch (NumberFormatException e) {
            // AI 派生的 type 值不得原文进日志，只记录长度 + 不可逆摘要
            log.warn("[queryBills] type 非法 ledgerId={} value={}", ledgerId, AiJsonUtils.safeRespMetadata(str));
            return null;
        }
    }

    /**
     * 解析 timeRange 字段，非法或空返回默认 this_month
     */
    private String parseTimeRange(String str, Long ledgerId) {
        if (RANGE_THIS_MONTH.equals(str) || RANGE_LAST_MONTH.equals(str)
                || RANGE_THIS_YEAR.equals(str) || RANGE_LAST_7_DAYS.equals(str)
                || RANGE_ALL.equals(str)) {
            return str;
        }
        // AI 派生的 timeRange 值不得原文进日志，只记录长度 + 不可逆摘要
        log.warn("[queryBills] timeRange 非法回退 this_month ledgerId={} value={}", ledgerId, AiJsonUtils.safeRespMetadata(str));
        return RANGE_THIS_MONTH;
    }

    /**
     * 将相对时间枚举映射为绝对起止时间（左闭右开）
     */
    private LocalDateTime[] resolveTimeRange(String timeRange) {
        LocalDate today = LocalDate.now();
        LocalDateTime[] range = new LocalDateTime[2];
        switch (timeRange) {
            case RANGE_THIS_MONTH:
                range[0] = YearMonth.now().atDay(1).atStartOfDay();
                range[1] = YearMonth.now().plusMonths(1).atDay(1).atStartOfDay();
                break;
            case RANGE_LAST_MONTH:
                range[0] = YearMonth.now().minusMonths(1).atDay(1).atStartOfDay();
                range[1] = YearMonth.now().atDay(1).atStartOfDay();
                break;
            case RANGE_THIS_YEAR:
                range[0] = today.withDayOfYear(1).atStartOfDay();
                range[1] = today.plusYears(1).withDayOfYear(1).atStartOfDay();
                break;
            case RANGE_LAST_7_DAYS:
                range[0] = today.minusDays(7).atStartOfDay();
                range[1] = today.plusDays(1).atStartOfDay();
                break;
            default:
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.AI_QUERY_PARSE_FAIL);
        }
        return range;
    }

    /**
     * 在当前账本可见分类中按名称匹配：优先本账本私有、其次预置，返回 null 表示未匹配
     */
    private Category matchCategoryByName(Map<Long, Category> visibleCategories, String name) {
        return visibleCategories.values().stream()
                .filter(c -> c.getName() != null && c.getName().equals(name))
                .sorted((a, b) -> {
                    // 本账本私有（ledgerId=本账本）优先于预置（ledgerId=0）
                    if (a.getLedgerId() == 0L && b.getLedgerId() != 0L) {
                        return 1;
                    }
                    if (b.getLedgerId() == 0L && a.getLedgerId() != 0L) {
                        return -1;
                    }
                    return Long.compare(a.getId(), b.getId());
                })
                .findFirst()
                .orElse(null);
    }

    /**
     * 后端模板生成查询结果描述（确定性，零 token）
     */
    private String buildDescription(Integer type, String categoryName, String keyword, String timeRange,
                                    StatsSummaryVO summary, Long total,
                                    String rangeStartDesc) {
        if (total == null || total == 0) {
            return "未查询到符合条件的账单";
        }
        String typeText = type == null ? ""
                : type == TYPE_EXPENSE ? "支出" : "收入";
        StringBuilder sb = new StringBuilder("已为您查询");
        if (StrUtil.isNotBlank(typeText)) {
            sb.append(typeText);
        }
        if (RANGE_ALL.equals(timeRange)) {
            sb.append("全部时间");
        } else {
            sb.append(rangeStartDesc).append("起").append(typeText).append("记录");
        }
        if (StrUtil.isNotBlank(categoryName)) {
            sb.append("，分类【").append(categoryName).append("】");
        }
        if (StrUtil.isNotBlank(keyword)) {
            sb.append("，含关键词「").append(keyword).append("」");
        }
        // 金额数字采用合并统计口径的同比字段（用支出或收入）
        BigDecimal amount = type == TYPE_EXPENSE
                ? (summary == null ? BigDecimal.ZERO : summary.getTotalExpense())
                : type == TYPE_INCOME
                ? (summary == null ? BigDecimal.ZERO : summary.getTotalIncome())
                : BigDecimal.ZERO;
        sb.append("共 ").append(total).append(" 笔，合计 ¥")
                .append(amount == null ? BigDecimal.ZERO : amount.setScale(2, RoundingMode.HALF_UP))
                .append("，以下为前 ").append(QUERY_PAGE_SIZE).append(" 条明细。");
        return sb.toString();
    }

    /**
     * 组装统计查询条件
     */
    private StatsQueryBO buildSummaryBO(Long ledgerId, LocalDateTime start, LocalDateTime end, Integer type) {
        StatsQueryBO queryBO = new StatsQueryBO();
        queryBO.setLedgerId(ledgerId);
        queryBO.setBillTimeStart(start);
        queryBO.setBillTimeEnd(end);
        queryBO.setType(type);
        return queryBO;
    }

    /**
     * 是否本月无任何收支数据（支出与收入均为 0 或空）
     */
    private boolean isNoData(StatsSummaryVO summary) {
        if (summary == null) {
            return true;
        }
        BigDecimal expense = summary.getTotalExpense() == null ? BigDecimal.ZERO : summary.getTotalExpense();
        BigDecimal income = summary.getTotalIncome() == null ? BigDecimal.ZERO : summary.getTotalIncome();
        return expense.compareTo(BigDecimal.ZERO) == 0 && income.compareTo(BigDecimal.ZERO) == 0;
    }

    /**
     * 将汇总对象转成 Map 喂给 AI（金额均保留 2 位）
     */
    private Map<String, Object> summarize(StatsSummaryVO vo) {
        Map<String, Object> m = new HashMap<>();
        if (vo == null) {
            m.put("expense", BigDecimal.ZERO);
            m.put("income", BigDecimal.ZERO);
            m.put("balance", BigDecimal.ZERO);
            return m;
        }
        m.put("expense", vo.getTotalExpense() == null ? BigDecimal.ZERO : vo.getTotalExpense().setScale(2, RoundingMode.HALF_UP));
        m.put("income", vo.getTotalIncome() == null ? BigDecimal.ZERO : vo.getTotalIncome().setScale(2, RoundingMode.HALF_UP));
        m.put("balance", vo.getBalance() == null ? BigDecimal.ZERO : vo.getBalance().setScale(2, RoundingMode.HALF_UP));
        return m;
    }

}