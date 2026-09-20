package com.bitledger.service.impl;

import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.mapper.BillMapper;
import com.bitledger.mapper.CategoryMapper;
import com.bitledger.pojo.Bill;
import com.bitledger.pojo.Category;
import com.bitledger.pojo.vo.AiClassifyResultVO;
import com.bitledger.service.AiBillClassifyService;
import com.bitledger.service.CategoryKeywordService;
import com.bitledger.service.LedgerService;
import com.bitledger.utils.AiJsonUtils;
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
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * AI 账单批量分类 Service 实现
 */
@Service
@Slf4j
public class AiBillClassifyServiceImpl implements AiBillClassifyService {

    /**
     * 类型：支出
     */
    private static final int TYPE_EXPENSE = 1;

    /**
     * 类型：收入
     */
    private static final int TYPE_INCOME = 2;

    /**
     * 账单时间格式（用于向 AI 描述）
     */
    private static final DateTimeFormatter BILL_TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    @Resource(name = "aiClassifyExecutor")
    private ThreadPoolTaskExecutor aiClassifyExecutor;

    @Resource
    private ChatModel chatModel;

    @Resource
    private BillMapper billMapper;

    @Resource
    private CategoryMapper categoryMapper;

    @Resource
    private CategoryKeywordService categoryKeywordService;

    @Resource
    private LedgerService ledgerService;

    @Value("${bitledger.ai.enabled:false}")
    private boolean aiEnabled;

    @Value("${spring.ai.openai.api-key:}")
    private String deepseekApiKey;

    @Value("${bitledger.ai.timeout-ms:15000}")
    private long timeoutMs;

    @Value("${bitledger.ai.batch-size:20}")
    private int batchSize;

    @Override
    // 外部网络调用（DeepSeek）不能处于 REQUIRED 长事务中：NOT_SUPPORTED 挂起可能存在的上游事务，
    // 保证 AI 调用全程不持有写事务；每个账单的落库是单语句原子 UPDATE（updateCategoryByAi 带兜底守卫），
    // 天然原子提交，无需大事务编排。
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public AiClassifyResultVO classify(Long ledgerId, List<Long> billIds) {
        // 校验账本存在且归属当前用户
        ledgerService.validateLedgerOwner(ledgerId);
        // 校验功能启用
        validateAiEnabled();
        // 查出本账本可用于分类的兜底分类 id（按支出/收入）
        Category fallbackExpense = findFallbackCategory(TYPE_EXPENSE, ledgerId);
        Category fallbackIncome = findFallbackCategory(TYPE_INCOME, ledgerId);
        if (fallbackExpense == null || fallbackIncome == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.AI_FALLBACK_CATEGORY_MISSING);
        }
        // 查询待分类账单：仍停留在兜底分类的账单
        List<Bill> bills = billMapper.selectList(new LambdaQueryWrapper<Bill>()
                .eq(Bill::getLedgerId, ledgerId)
                .in(Bill::getCategoryId, fallbackExpense.getId(), fallbackIncome.getId())
                .in(billIds != null && !billIds.isEmpty(), Bill::getId, billIds)
                .orderByAsc(Bill::getBillTime));
        if (bills.isEmpty()) {
            // 无可分类账单，返回全 0
            AiClassifyResultVO empty = new AiClassifyResultVO();
            empty.setSuccessCount(0);
            empty.setFallbackCount(0);
            empty.setFailCount(0);
            empty.setKeywordCount(0);
            return empty;
        }
        // 先按关键词规则分类：命中即落库并剔除出 AI 批次，命中不调 AI
        int keyword = 0;
        List<Long> hitBillIds = new ArrayList<>();
        for (Bill bill : bills) {
            Category hit = categoryKeywordService.matchByKeyword(ledgerId, bill.getRemark(), bill.getType());
            if (hit == null) {
                continue;
            }
            // 命中即剔除（标注命中类型，用于 AI 批过滤）；keywordCount 仅计落库成功数
            hitBillIds.add(bill.getId());
            Category fallbackCid = bill.getType() == TYPE_EXPENSE ? fallbackExpense : fallbackIncome;
            try {
                int rows = billMapper.updateCategoryByAi(bill.getId(), ledgerId, hit.getId(), fallbackCid.getId());
                if (rows > 0) {
                    keyword++;
                }
            } catch (Exception e) {
                log.warn("[classify] 关键词分类落库失败 billId={} ledgerId={}", bill.getId(), ledgerId, e);
            }
        }
        // 过滤出未命中的账单进入 AI 批次
        bills = bills.stream()
                .filter(b -> !hitBillIds.contains(b.getId()))
                .collect(Collectors.toList());
        if (bills.isEmpty()) {
            // 全部被关键词命中，无需调 AI
            return buildResult(0, 0, 0, keyword);
        }
        // 组装可见分类清单（全局预置 ledgerId=0 + 本账本私有）
        Map<Long, Category> visibleCategories = buildVisibleCategories(ledgerId);
        // 按 batchSize 切批，逐批调用 AI 分类，各批独立 try-catch（单批失败只累计 failCount，不中断）
        int success = 0;
        int fallback = 0;
        int fail = 0;
        for (int start = 0; start < bills.size(); start += batchSize) {
            int end = Math.min(start + batchSize, bills.size());
            List<Bill> batch = bills.subList(start, end);
            try {
                String aiResponse = callAi(ledgerId, batch, visibleCategories);
                AiClassifyResultVO batchResult = applyResult(ledgerId, batch, aiResponse, visibleCategories,
                        fallbackExpense, fallbackIncome);
                success += batchResult.getSuccessCount();
                fallback += batchResult.getFallbackCount();
                fail += batchResult.getFailCount();
            } catch (ServiceException e) {
                // 线程池拒绝/超时/中断等已转换为业务异常：原样抛出，不吞掉，避免前端收到 500 而非精确业务错误
                throw e;
            } catch (Exception e) {
                // 其它非业务异常：整批计失败，继续后续批次
                log.warn("[classify] 第 {} 批 AI 调用失败 ledgerId={}", start / batchSize + 1, ledgerId, e);
                fail += batch.size();
            }
        }
        return buildResult(success, fail, fallback, keyword);
    }

    /**
     * 校验 AI 分类功能已启用且已配置密钥
     */
    private void validateAiEnabled() {
        if (!aiEnabled) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.AI_NOT_ENABLED);
        }
        if (StrUtil.isBlank(deepseekApiKey)) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.AI_NOT_CONFIGURED);
        }
    }

    /**
     * 查找某类型的兜底分类（"其他支出"/"其他收入"，预置或本账本私有）
     * 用 selectList 避免同名分类（全局预置 + 本账本私有）同时存在时抛 TooManyResultsException，
     * 取第一条时按「本账本私有(ledgerId=本账本)优先于全局预置(ledgerId=0)」排序
     */
    private Category findFallbackCategory(Integer type, Long ledgerId) {
        String name = type == TYPE_EXPENSE ? "其他支出" : "其他收入";
        List<Category> list = categoryMapper.selectList(new LambdaQueryWrapper<Category>()
                .in(Category::getLedgerId, 0L, ledgerId)
                .eq(Category::getParentId, 0L)
                .eq(Category::getName, name)
                .eq(Category::getType, type)
                .orderByDesc(Category::getLedgerId));
        return list.isEmpty() ? null : list.get(0);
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
    private String callAi(Long ledgerId, List<Bill> bills, Map<Long, Category> visibleCategories) {
        SystemMessage system = new SystemMessage(buildSystemPrompt(visibleCategories));
        UserMessage user = new UserMessage(buildUserPrompt(ledgerId, bills));
        Future<String> future;
        try {
            future = aiClassifyExecutor.submit(() -> {
                ChatResponse response = chatModel.call(new Prompt(system, user));
                return response.getResult().getOutput().getText();
            });
        } catch (java.util.concurrent.RejectedExecutionException e) {
            // 线程池队列已满被快速拒绝：转换为业务异常返回给前端
            log.warn("[classify] AI 线程池已满被拒绝 ledgerId={}", ledgerId);
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.AI_CALL_FAIL);
        }
        try {
            return future.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (java.util.concurrent.TimeoutException e) {
            // 超时：取消仍在执行的任务（interrupt 工作线程）
            future.cancel(true);
            log.warn("[classify] AI 调用超时 ledgerId={} timeout={}ms", ledgerId, timeoutMs);
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.AI_CALL_FAIL);
        } catch (InterruptedException e) {
            // 中断：取消任务并恢复中断标志，交给上层处理
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.AI_CALL_FAIL);
        } catch (java.util.concurrent.ExecutionException e) {
            future.cancel(true);
            log.warn("[classify] AI 调用失败 ledgerId={}", ledgerId, e);
            // 业务错误（ServiceException）不吞掉，直接向上传递
            if (e.getCause() instanceof ServiceException) {
                throw (ServiceException) e.getCause();
            }
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.AI_CALL_FAIL);
        }
    }

    /**
     * 组装 system Prompt：包含当前账本可见分类清单
     */
    private String buildSystemPrompt(Map<Long, Category> visibleCategories) {
        String categories = visibleCategories.values().stream()
                .sorted((a, b) -> {
                    if (!a.getType().equals(b.getType())) {
                        return Integer.compare(a.getType(), b.getType());
                    }
                    return Long.compare(a.getId(), b.getId());
                })
                .map(c -> c.getId() + ":" + (c.getType() == TYPE_EXPENSE ? "支出" : "收入") + ":" + c.getName())
                .collect(Collectors.joining("\n"));
        return "你是个人记账分类助手。根据账单信息将其归类到给定分类中。\n"
                + "可用分类清单（格式：分类id:类型:名称）：\n" + categories
                + "\n请为每笔账单返回 JSON 数组 [{\"billId\":账单id,\"categoryId\":分类id}]。"
                + "categoryId 只能取上面清单中存在的 id，且必须与账单类型一致（支出账单只能选支出分类、收入账单只能选收入分类）。"
                + "禁止编造清单外 id、禁止使用类型不匹配的 id；无法判断时返回账单原有 categoryId 或清单中同类型的任意 id。只输出 JSON，不要额外文字。";
    }

    /**
     * 组装 user Prompt：批量账单 JSON
     */
    private String buildUserPrompt(Long ledgerId, List<Bill> bills) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Bill b : bills) {
            Map<String, Object> row = new HashMap<>();
            row.put("billId", b.getId());
            row.put("type", b.getType() == TYPE_EXPENSE ? "支出" : "收入");
            row.put("amount", b.getAmount());
            row.put("remark", b.getRemark());
            row.put("billTime", b.getBillTime() == null ? "" : b.getBillTime().format(BILL_TIME_FORMAT));
            rows.add(row);
        }
        return "账本 " + ledgerId + " 待分类账单：" + JSONUtil.toJsonStr(rows);
    }

    /**
     * 解析 AI 返回并按兜底守卫原子更新落库，统计成功/兜底/失败
     */
    private AiClassifyResultVO applyResult(Long ledgerId, List<Bill> bills, String aiResponse,
                                           Map<Long, Category> visibleCategories,
                                           Category fallbackExpense, Category fallbackIncome) {
        JSONArray parsed;
        try {
            // 统一剥离 ```json ``` 等 Markdown code fence
            parsed = JSONUtil.parseArray(AiJsonUtils.stripMarkdownFence(aiResponse));
        } catch (Exception e) {
            log.warn("[classify] AI 返回解析失败 ledgerId={} resp={}", ledgerId, AiJsonUtils.safeRespMetadata(aiResponse), e);
            // 整体解析失败：全部记为兜底（成功 0，失败 0，兜底 = 全部）
            return buildResult(0, 0, bills.size(), 0);
        }
        // 解析 billId -> categoryId 映射
        Map<Long, Long> billIdToCategory = new HashMap<>();
        for (int i = 0; i < parsed.size(); i++) {
            try {
                JSONObject obj = parsed.getJSONObject(i);
                Long billId = obj.getLong("billId");
                Long categoryId = obj.getLong("categoryId");
                if (billId == null || categoryId == null) {
                    continue;
                }
                billIdToCategory.put(billId, categoryId);
            } catch (Exception e) {
                // 单条非法则跳过（归兜底）
                log.debug("[classify] AI 返回单条非法 index={}", i);
            }
        }
        int success = 0;
        int fallback = 0;
        int fail = 0;
        for (Bill bill : bills) {
            Long newCid = billIdToCategory.get(bill.getId());
            // 校验 newCid 是否为可见分类且与账单类型一致
            Category target = newCid == null ? null : visibleCategories.get(newCid);
            if (target == null || !target.getType().equals(bill.getType())) {
                // AI 未返回或非法分类：该条归兜底
                fallback++;
                continue;
            }
            Category fallbackCid = bill.getType() == TYPE_EXPENSE ? fallbackExpense : fallbackIncome;
            try {
                int rows = billMapper.updateCategoryByAi(bill.getId(), ledgerId, newCid, fallbackCid.getId());
                if (rows == 0) {
                    // 已被手动改过（守卫拦截），不再覆盖
                    fallback++;
                } else {
                    success++;
                }
            } catch (Exception e) {
                log.warn("[classify] 落库失败 billId={} ledgerId={}", bill.getId(), ledgerId, e);
                fail++;
            }
        }
        return buildResult(success, fail, fallback, 0);
    }

    /**
     * 构建结果对象（成功/兜底/失败/keyword 统计）
     */
    private AiClassifyResultVO buildResult(int success, int fail, int fallback, int keyword) {
        AiClassifyResultVO vo = new AiClassifyResultVO();
        vo.setSuccessCount(success);
        vo.setFallbackCount(fallback);
        vo.setFailCount(fail);
        vo.setKeywordCount(keyword);
        return vo;
    }

}