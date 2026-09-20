package com.bitledger.service.impl;

import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.mapper.BillMapper;
import com.bitledger.pojo.Bill;
import com.bitledger.pojo.bo.BillPurifyBatchBO;
import com.bitledger.pojo.vo.AiPurifySuggestVO;
import com.bitledger.service.AiPurifyService;
import com.bitledger.service.LedgerService;
import com.bitledger.utils.AiJsonUtils;
import com.bitledger.utils.GlobalErrorCodeConstants;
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
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * AI 净化打标 Service 实现
 */
@Service
@Slf4j
public class AiPurifyServiceImpl implements AiPurifyService {

    /**
     * 类型：支出
     */
    private static final int TYPE_EXPENSE = 1;

    /**
     * 类型：收入
     */
    private static final int TYPE_INCOME = 2;

    /**
     * 建议来源：关键词规则命中
     */
    private static final String SOURCE_RULE = "RULE";

    /**
     * 建议来源：大模型判断
     */
    private static final String SOURCE_AI = "AI";

    /**
     * 建议值：建议不计入收支
     */
    private static final int SUGGEST_EXCLUDE = 1;

    /**
     * 建议值：建议正常计入
     */
    private static final int SUGGEST_INCLUDE = 0;

    /**
     * 无 billIds 时最多处理的最近账单条数（避免全量调 AI 成本过高）
     */
    private static final int MAX_PROCESS_BILLS = 200;

    /**
     * 规则未命中账单中送入 AI 判断的最大条数（取金额最大/异常的）
     */
    private static final int MAX_AI_BATCH = 30;

    /**
     * 账单时间格式（用于向 AI 描述）
     */
    private static final DateTimeFormatter BILL_TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    /**
     * 规则关键词（大小写不敏感匹配备注，覆盖"一次性/非日常"语义）
     */
    private static final String[] RULE_KEYWORDS = {
            "退款", "保险", "押金", "房贷", "车贷", "税款", "罚款", "礼金", "红包", "报销",
            "垫付", "借出", "借入", "转账", "公积金", "学费", "捐款", "理赔", "保证金",
            "赔偿", "返现", "退税", "补贴", "安置费", "违约金", "预存款", "年费", "罚息",
            "赠款", "分红", "中奖", "遗产", "礼金退回"
    };

    /**
     * system Prompt：约束 AI 只判断是否属于一次性/非日常消费并输出 JSON 数组
     */
    private static final String SYSTEM_PROMPT = "你是记账数据清洗助手。下面是一些普通收支账单（备注/金额/时间）。"
            + "请判断哪些属于「一次性/非日常消费」（如保险、押金、大额购物、偶然收入等），"
            + "这些通常应不计入日常收支统计。只输出 JSON 数组：[{\"billId\": 数字, \"exclude\": 1或0, \"reason\": \"一句话理由\"}]。"
            + "只对确实应排除的标 exclude=1，拿不准的标 0。不要输出其他文字。";

    @Resource(name = "aiClassifyExecutor")
    private ThreadPoolTaskExecutor aiClassifyExecutor;

    @Resource
    private ChatModel chatModel;

    @Resource
    private LedgerService ledgerService;

    @Resource
    private BillMapper billMapper;

    @Value("${bitledger.ai.enabled:false}")
    private boolean aiEnabled;

    @Value("${spring.ai.openai.api-key:}")
    private String deepseekApiKey;

    @Value("${bitledger.ai.timeout-ms:15000}")
    private long timeoutMs;

    @Override
    // 外部网络调用（DeepSeek）不能处于 REQUIRED 长事务中：NOT_SUPPORTED 挂起可能存在的上游事务，
    // 保证 AI 调用全程不持有 DB 事务；本方法只读不落库，无任何写路径。
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public AiPurifySuggestVO suggest(Long ledgerId, List<Long> billIds) {
        // 校验账本存在且归属当前用户
        ledgerService.validateLedgerOwner(ledgerId);
        // 校验 AI 净化功能启用且已配置密钥
        validateAiEnabled();
        // 查询普通收支账单（type=1/2），不过滤 exclude_from_stat（可对已标记的也重判）
        LambdaQueryWrapper<Bill> wrapper = new LambdaQueryWrapper<Bill>()
                .eq(Bill::getLedgerId, ledgerId)
                .in(Bill::getType, TYPE_EXPENSE, TYPE_INCOME)
                .eq(Bill::getDeleted, false);
        if (billIds != null && !billIds.isEmpty()) {
            wrapper.in(Bill::getId, billIds);
        } else {
            // 无 billIds：仅取最近 200 条，避免全量调 AI 成本过高
            wrapper.orderByDesc(Bill::getBillTime).last("LIMIT " + MAX_PROCESS_BILLS);
        }
        List<Bill> bills = billMapper.selectList(wrapper);
        List<AiPurifySuggestVO.Item> ruleItems = new ArrayList<>();
        List<Bill> unMatched = new ArrayList<>();
        // 规则优先：备注含任一关键词即建议不计入收支，不调 AI
        for (Bill bill : bills) {
            String remark = StrUtil.trim(bill.getRemark());
            String hit = matchRuleKeyword(remark);
            if (hit != null) {
                ruleItems.add(buildItem(bill, SUGGEST_EXCLUDE, SOURCE_RULE, "备注命中关键词「" + hit + "」"));
            } else {
                unMatched.add(bill);
            }
        }
        List<AiPurifySuggestVO.Item> aiItems = new ArrayList<>();
        // AI 补充：对规则未命中的账单，取金额最大/异常的 min(未命中数, 30) 条判断
        if (!unMatched.isEmpty()) {
            try {
                List<Bill> aiBills = unMatched.stream()
                        .sorted(Comparator.comparing(Bill::getAmount, Comparator.nullsLast(Comparator.reverseOrder())))
                        .limit(Math.min(unMatched.size(), MAX_AI_BATCH))
                        .collect(java.util.stream.Collectors.toList());
                String aiResponse = callAi(aiBills);
                aiItems = parseAiResponse(aiResponse, aiBills);
            } catch (ServiceException e) {
                // 线程池拒绝/超时/中断等已转换为业务异常：原样抛出，不吞掉，避免前端收到 500 而非精确业务错误
                throw e;
            } catch (Exception e) {
                // AI 调用失败/解析失败（非业务异常）：降级，仅返回规则命中的建议，不抛异常
                log.warn("[purify] AI 净化调用降级 ledgerId={} 命中规则 {} 条", ledgerId, ruleItems.size(), e);
            }
        }
        // 组装 VO：规则建议在前，AI 建议在后；只返回建议排除（suggestExclude=1）的条目
        List<AiPurifySuggestVO.Item> items = new ArrayList<>();
        for (AiPurifySuggestVO.Item item : ruleItems) {
            if (item.getSuggestExclude() == SUGGEST_EXCLUDE) {
                items.add(item);
            }
        }
        for (AiPurifySuggestVO.Item item : aiItems) {
            if (item.getSuggestExclude() == SUGGEST_EXCLUDE) {
                items.add(item);
            }
        }
        AiPurifySuggestVO vo = new AiPurifySuggestVO();
        vo.setItems(items);
        vo.setSuggestCount(items.size());
        vo.setTotalCount(bills.size());
        return vo;
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public Integer applyBatch(BillPurifyBatchBO batchBO) {
        // 校验账本存在且归属当前用户
        ledgerService.validateLedgerOwner(batchBO.getLedgerId());
        // 校验 AI 净化功能启用且已配置密钥（净化功能的一部分）
        validateAiEnabled();
        // 值域服务端二次校验（Controller @Valid 已拦第一道，此处防内部调用直接传非法值）
        List<BillPurifyBatchBO.Item> items = batchBO.getItems();
        if (items == null || items.isEmpty()) {
            throw ServiceExceptionUtil.exception(GlobalErrorCodeConstants.BAD_REQUEST);
        }
        for (BillPurifyBatchBO.Item item : items) {
            if (item == null || item.getBillId() == null
                    || item.getExcludeFromStat() == null
                    || (item.getExcludeFromStat() != 0 && item.getExcludeFromStat() != 1)) {
                throw ServiceExceptionUtil.exception(GlobalErrorCodeConstants.BAD_REQUEST);
            }
        }
        // 事务全量成功或全量回滚：任一写入抛异常直接向上抛出（GlobalExceptionHandler 兜底），
        // 由 REQUIRED 事务回滚本批全部已写入，绝不吞掉单条异常静默继续
        int written = 0;
        for (BillPurifyBatchBO.Item item : batchBO.getItems()) {
            // 每条必须恰好影响 1 行：0 行表示账单不存在/已删除/跨账本/并发已变化，一律视为失败，
            // 抛业务异常使 REQUIRED 事务回滚，绝不把 0 行当成功继续后续
            int rows = billMapper.updatePurifyFlag(item.getBillId(), batchBO.getLedgerId(), item.getExcludeFromStat());
            if (rows != 1) {
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_PURIFY_NOT_EXISTS);
            }
            written += rows;
        }
        return written;
    }

    /**
     * 校验 AI 净化功能已启用且已配置密钥
     */
    private void validateAiEnabled() {
        if (!aiEnabled) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.AI_PURIFY_NOT_ENABLED);
        }
        if (StrUtil.isBlank(deepseekApiKey)) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.AI_PURIFY_NOT_CONFIGURED);
        }
    }

    /**
     * 备注大小写不敏感匹配规则关键词，命中返回关键词，未命中返回 null
     */
    private String matchRuleKeyword(String remark) {
        if (StrUtil.isBlank(remark)) {
            return null;
        }
        String lower = remark.toLowerCase();
        for (String keyword : RULE_KEYWORDS) {
            if (lower.contains(keyword.toLowerCase())) {
                return keyword;
            }
        }
        return null;
    }

    /**
     * 组装建议条目
     */
    private AiPurifySuggestVO.Item buildItem(Bill bill, int suggestExclude, String source, String reason) {
        AiPurifySuggestVO.Item item = new AiPurifySuggestVO.Item();
        item.setBillId(bill.getId());
        item.setRemark(bill.getRemark());
        item.setAmount(bill.getAmount());
        item.setBillTime(bill.getBillTime() == null ? "" : bill.getBillTime().format(BILL_TIME_FORMAT));
        item.setSuggestExclude(suggestExclude);
        item.setSource(source);
        item.setReason(reason);
        return item;
    }

    /**
     * 调用 AI 并对返回施加超时控制；失败抛 AI 净化调用失败
     * <p>线程池拒绝/超时/中断/调用异常均转为业务异常；超时/中断/调用异常时一律
     * {@code cancel(true)} 取消任务，中断时恢复线程中断标志；业务错误（ServiceException）不吞掉。
     * <p>调用方 {@link #suggest(Long, java.util.List)} 外层已先 {@code catch (ServiceException e) { throw e; }}
     * 原样透传，再对其它非业务异常按既有降级处理。
     */
    private String callAi(List<Bill> bills) {
        SystemMessage system = new SystemMessage(SYSTEM_PROMPT);
        UserMessage user = new UserMessage(buildUserPrompt(bills));
        Future<String> future;
        try {
            future = aiClassifyExecutor.submit(() -> {
                ChatResponse response = chatModel.call(new Prompt(system, user));
                return response.getResult().getOutput().getText();
            });
        } catch (java.util.concurrent.RejectedExecutionException e) {
            log.warn("[purify] AI 线程池已满被拒绝");
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.AI_PURIFY_CALL_FAIL);
        }
        try {
            return future.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (java.util.concurrent.TimeoutException e) {
            future.cancel(true);
            log.warn("[purify] AI 调用超时 timeout={}ms", timeoutMs);
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.AI_PURIFY_CALL_FAIL);
        } catch (InterruptedException e) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.AI_PURIFY_CALL_FAIL);
        } catch (java.util.concurrent.ExecutionException e) {
            future.cancel(true);
            log.warn("[purify] AI 调用失败（超时/网络/非 2xx）", e);
            if (e.getCause() instanceof ServiceException) {
                throw (ServiceException) e.getCause();
            }
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.AI_PURIFY_CALL_FAIL);
        }
    }

    /**
     * 组装 user Prompt：今天日期 + 待判断账单 JSON
     */
    private String buildUserPrompt(List<Bill> bills) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Bill b : bills) {
            Map<String, Object> row = new HashMap<>();
            row.put("billId", b.getId());
            row.put("remark", b.getRemark());
            row.put("amount", b.getAmount());
            row.put("billTime", b.getBillTime() == null ? "" : b.getBillTime().format(BILL_TIME_FORMAT));
            rows.add(row);
        }
        return "今天是 " + LocalDate.now() + "。待判断的普通收支账单：" + JSONUtil.toJsonStr(rows);
    }

    /**
     * 解析 AI 返回的 JSON 数组，仅保留 AI 建议不计入收支（exclude=1）的条目
     */
    private List<AiPurifySuggestVO.Item> parseAiResponse(String aiResponse, List<Bill> bills) {
        List<AiPurifySuggestVO.Item> items = new ArrayList<>();
        if (StrUtil.isBlank(aiResponse)) {
            log.warn("[purify] AI 返回为空");
            return items;
        }
        JSONArray parsed;
        try {
            // 统一剥离 ```json ``` 等 Markdown code fence（与 queryBills/parseBill/recurring 等入口共用清洗工具）
            parsed = JSONUtil.parseArray(AiJsonUtils.stripMarkdownFence(aiResponse));
        } catch (Exception e) {
            log.warn("[purify] AI 返回解析失败 resp={}", AiJsonUtils.safeRespMetadata(aiResponse), e);
            return items;
        }
        Map<Long, Bill> billMap = new HashMap<>();
        for (Bill b : bills) {
            billMap.put(b.getId(), b);
        }
        Set<Long> added = new HashSet<>();
        for (int i = 0; i < parsed.size(); i++) {
            try {
                JSONObject obj = parsed.getJSONObject(i);
                Long billId = obj.getLong("billId");
                Integer exclude = obj.getInt("exclude");
                String reason = obj.getStr("reason");
                if (billId == null || exclude == null || exclude != SUGGEST_EXCLUDE) {
                    continue;
                }
                Bill bill = billMap.get(billId);
                if (bill == null || !added.add(billId)) {
                    continue;
                }
                items.add(buildItem(bill, SUGGEST_EXCLUDE, SOURCE_AI, StrUtil.blankToDefault(reason, "AI 判断为一次性/非日常消费")));
            } catch (Exception e) {
                // 单条非法则跳过
                log.debug("[purify] AI 返回单条非法 index={}", i);
            }
        }
        return items;
    }
}
