package com.bitledger.mcp;

import com.bitledger.config.McpProperties;
import com.bitledger.config.BillBatchProperties;
import com.bitledger.config.McpRestrictedCommitProperties;
import com.bitledger.config.McpWriteProperties;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.pojo.Bill;
import com.bitledger.pojo.Category;
import com.bitledger.pojo.Ledger;
import com.bitledger.pojo.Tag;
import com.bitledger.pojo.bo.BillPageBO;
import com.bitledger.pojo.bo.StatsQueryBO;
import com.bitledger.pojo.bo.BillBatchApplyBO;
import com.bitledger.pojo.bo.BillBatchConfirmBO;
import com.bitledger.pojo.bo.BillBatchPrepareBO;
import com.bitledger.pojo.bo.StructuredBillSubmitBO;
import com.bitledger.pojo.vo.BillBatchApplyVO;
import com.bitledger.pojo.vo.BillBatchRowVO;
import com.bitledger.pojo.vo.BillBatchSummaryVO;
import com.bitledger.pojo.vo.BillBatchVO;
import com.bitledger.pojo.vo.BillSourceReconcileVO;
import com.bitledger.pojo.vo.BudgetMonthVO;
import com.bitledger.pojo.vo.BudgetProgressVO;
import com.bitledger.pojo.vo.StatsCategorySummaryVO;
import com.bitledger.pojo.vo.StatsSummaryVO;
import com.bitledger.pojo.vo.StatsTrendVO;
import com.bitledger.pojo.vo.WalletAssetSummaryVO;
import com.bitledger.pojo.vo.WishlistVO;
import com.bitledger.service.BillBatchService;
import com.bitledger.service.BillService;
import com.bitledger.service.BudgetService;
import com.bitledger.service.CategoryService;
import com.bitledger.service.LedgerService;
import com.bitledger.service.LoginUserContext;
import com.bitledger.service.McpAuthResult;
import com.bitledger.service.McpTokenService;
import com.bitledger.service.StatsService;
import com.bitledger.service.TagService;
import com.bitledger.service.WalletService;
import com.bitledger.service.WishlistService;
import com.bitledger.service.impl.McpBillApplyService;
import com.bitledger.service.impl.McpBillCommitService;
import com.bitledger.service.impl.McpBillStructuredService;
import com.bitledger.service.impl.McpQuotaService;
import com.bitledger.service.impl.McpRestrictedCommitService;
import com.bitledger.utils.ErrorCode;
import com.bitledger.utils.PageParam;
import com.bitledger.utils.PageResult;
import com.bitledger.utils.ServiceException;
import com.bitledger.utils.ServiceExceptionUtil;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.server.McpStatelessServerFeatures;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;

/**
 * MCP 只读工具定义：全部复用既有 Service 能力按授权开放，只读不写（官方 stateless 传输，无会话）
 * <p>安全铁律：
 * <ul>
 *   <li>身份来自 MCP 授权校验（经 {@code contextExtractor} 写入 {@code McpTransportContext} 线程安全传递，
 *       ThreadLocal 仅作同线程回退），工具绝不信任模型参数携带的 userId/Session 身份。</li>
 *   <li><b>每次工具调用入口 + 结果出站前两次复核</b> Token 有效/未撤销/未过期/账号 enabled（按 tokenId 重新查库），
 *       撤销后新调用立即拒绝、已算结果不再出站；不在数据库/网络执行期间锁大事务。</li>
 *   <li>账本归属由既有 {@code LedgerService.validateLedgerOwner}（基于 LoginUserContext 现查当前 owner）校验，
 *       另加「账本 ∈ 授权账本集合」校验（MCP_LEDGER_FORBIDDEN）。</li>
 *   <li>账单/账本/愿望备注默认不出站（未含备注的授权置空），仅备注出站授权输出。</li>
 *   <li>禁止 pageSize=-1/0 不分页、分页页数上限；所有列表硬上限 + 截断元数据；累计返回行数配额 + 请求窗口限流。</li>
 * </ul>
 */
@Component
@Slf4j
public class McpTools {

    /**
     * 传输层授权上下文 Key（McpServerConfig 的 contextExtractor 写入，工具经 {@code McpTransportContext} 读取）
     */
    public static final String AUTH_CONTEXT_KEY = "mcpAuth";

    /**
     * 统计时间跨度上限（天）
     */
    private static final int MAX_STAT_SPAN_DAYS = 366;

    /**
     * 时间格式（空格分隔，与后端统一）
     */
    private static final DateTimeFormatter DATE_TIME_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    /**
     * 时间格式（T 分隔，兼容）
     */
    private static final DateTimeFormatter DATE_TIME_T_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");

    @Resource
    private LedgerService ledgerService;

    @Resource
    private BillService billService;

    @Resource
    private BillBatchService billBatchService;

    @Resource
    private McpBillCommitService mcpBillCommitService;

    @Resource
    private McpBillApplyService mcpBillApplyService;

    @Resource
    private McpBillStructuredService mcpBillStructuredService;

    @Resource
    private McpRestrictedCommitService mcpRestrictedCommitService;

    @Resource
    private StatsService statsService;

    @Resource
    private WalletService walletService;

    @Resource
    private BudgetService budgetService;

    @Resource
    private WishlistService wishlistService;

    @Resource
    private CategoryService categoryService;

    @Resource
    private TagService tagService;

    @Resource
    private McpTokenService mcpTokenService;

    @Resource
    private McpQuotaService mcpQuotaService;

    @Resource
    private McpProperties mcpProperties;

    @Resource
    private BillBatchProperties billBatchProperties;

    @Resource
    private McpWriteProperties mcpWriteProperties;

    @Resource
    private McpRestrictedCommitProperties mcpRestrictedCommitProperties;

    @Resource
    private ObjectMapper objectMapper;

    /**
     * 工具执行体函数：返回数据与拟返回行数（供累计配额计费）
     */
    @FunctionalInterface
    private interface ToolFn {
        ToolOutcome apply(McpAuthResult auth, Map<String, Object> args);
    }

    /**
     * 工具执行结果（data 为出站 JSON 对象；rowCount 为本次返回的数据行数，用于累计配额）
     */
    private static final class ToolOutcome {
        private final Object data;
        private final long rowCount;

        ToolOutcome(Object data, long rowCount) {
            this.data = data;
            this.rowCount = rowCount;
        }
    }

    /**
     * 构建全部只读工具规格（stateless，仅工具能力，无资源/提示词）
     *
     * @return 工具规格列表
     */
    public List<McpStatelessServerFeatures.SyncToolSpecification> toolSpecifications() {
        List<McpStatelessServerFeatures.SyncToolSpecification> specs = new ArrayList<>();
        // 1. 授权账本列表
        specs.add(tool("list_authorized_ledgers",
                "列出当前 MCP 授权 Token 绑定的账本列表（只读；仅返回已授权账本，字段含 id/name/status/sort/remark，"
                        + "remark 默认不出站；返回带 returnedCount/total/truncated 截断元数据）。无需参数。",
                schema(Map.of(), List.of()),
                (ctx, args) -> run(ctx, args, this::handleListAuthorizedLedgers)));
        // 2. 账单分页
        specs.add(tool("get_bill_page",
                "分页查询授权账本的账单（只读）。参数：ledgerId(必填,须在授权范围内), pageNo(默认1,最小1,上限"
                        + mcpProperties.getMaxPageNo() + "页), pageSize(默认20,1~" + mcpProperties.getPageSizeMax()
                        + ",禁止-1不分页), type(可选,1支出/2收入), billTimeStart/billTimeEnd(可选,格式 yyyy-MM-dd HH:mm:ss,"
                        + "左闭右开,须开始早于结束), keyword(可选,备注模糊检索,仅备注出站授权（read_with_remark 或两档含备注）可用)。"
                        + "账单备注默认不出站；返回带 returnedCount/total/truncated。",
                schema(Map.of(
                        "ledgerId", longIdProp("账本编号（必须在授权范围内，必填）"),
                        "pageNo", intProp("页码，从 1 开始，默认 1，上限 " + mcpProperties.getMaxPageNo() + " 页"),
                        "pageSize", intProp("每页条数，1~" + mcpProperties.getPageSizeMax() + "，默认 20，禁止 -1/0"),
                        "type", intProp("账单类型（1支出 2收入），可选"),
                        "billTimeStart", strProp("账单时间起始（含），格式 yyyy-MM-dd HH:mm:ss，可选"),
                        "billTimeEnd", strProp("账单时间截止（不含），格式 yyyy-MM-dd HH:mm:ss，可选"),
                        "keyword", strProp("备注关键词（仅备注出站授权（read_with_remark 或两档含备注）可用），可选")),
                        List.of("ledgerId")),
                (ctx, args) -> run(ctx, args, this::handleGetBillPage)));
        // 3. 账单详情
        specs.add(tool("get_bill_detail",
                "查询授权账本内单笔账单详情（只读）。参数：ledgerId(必填,须在授权范围内), billId(必填)。账单须属于被授权账本，否则拒绝。",
                schema(Map.of(
                        "ledgerId", longIdProp("账本编号（必须在授权范围内，必填）"),
                        "billId", longIdProp("账单编号（必填）")),
                        List.of("ledgerId", "billId")),
                (ctx, args) -> run(ctx, args, this::handleGetBillDetail)));
        // 4. 收支汇总
        specs.add(tool("get_income_expense_summary",
                "统计授权账本在指定时间区间的收支汇总（只读，左闭右开，跨度≤366天）。返回后端计算的收入/支出/结余。参数：ledgerId(必填), "
                        + "start/end(必填,格式 yyyy-MM-dd HH:mm:ss,开始须早于结束), type(可选,1支出/2收入)。",
                schema(Map.of(
                        "ledgerId", longIdProp("账本编号（必须在授权范围内，必填）"),
                        "start", strProp("统计开始时间（含），格式 yyyy-MM-dd HH:mm:ss，必填"),
                        "end", strProp("统计结束时间（不含），格式 yyyy-MM-dd HH:mm:ss，必填"),
                        "type", intProp("类型（1支出 2收入），可选，缺省同时统计")),
                        List.of("ledgerId", "start", "end")),
                (ctx, args) -> run(ctx, args, this::handleGetSummary)));
        // 5. 收支趋势
        specs.add(tool("get_trend",
                "统计授权账本在指定时间区间的收支趋势（只读，左闭右开，跨度≤366天，条目硬上限 "
                        + mcpProperties.getMaxListItems() + "）。参数：ledgerId(必填), granularity(必填,day按日/month按月), "
                        + "start/end(必填,格式 yyyy-MM-dd HH:mm:ss,开始须早于结束)。",
                schema(Map.of(
                        "ledgerId", longIdProp("账本编号（必须在授权范围内，必填）"),
                        "granularity", strProp("统计粒度（day 按日 / month 按月），必填"),
                        "start", strProp("统计开始时间（含），格式 yyyy-MM-dd HH:mm:ss，必填"),
                        "end", strProp("统计结束时间（不含），格式 yyyy-MM-dd HH:mm:ss，必填")),
                        List.of("ledgerId", "granularity", "start", "end")),
                (ctx, args) -> run(ctx, args, this::handleGetTrend)));
        // 6. 分类占比
        specs.add(tool("get_category_summary",
                "统计授权账本在指定时间区间的分类收支占比（只读，左闭右开，跨度≤366天，条目硬上限 "
                        + mcpProperties.getMaxListItems() + "）。返回分类金额/笔数/占比（占比由后端计算）。"
                        + "参数：ledgerId(必填), start/end(必填), type(可选,1支出/2收入,缺省统计支出)。",
                schema(Map.of(
                        "ledgerId", longIdProp("账本编号（必须在授权范围内，必填）"),
                        "start", strProp("统计开始时间（含），格式 yyyy-MM-dd HH:mm:ss，必填"),
                        "end", strProp("统计结束时间（不含），格式 yyyy-MM-dd HH:mm:ss，必填"),
                        "type", intProp("类型（1支出 2收入），可选，缺省支出")),
                        List.of("ledgerId", "start", "end")),
                (ctx, args) -> run(ctx, args, this::handleGetCategorySummary)));
        // 7. 钱包资产
        specs.add(tool("get_wallet_assets",
                "查询授权账本的资产汇总与钱包列表（只读，返回净资产/总资产/总负债与按分组聚合的钱包余额，不含任何敏感凭据；"
                        + "分组/钱包硬上限 " + mcpProperties.getMaxListItems() + "）。参数：ledgerId(必填)。",
                schema(Map.of("ledgerId", longIdProp("账本编号（必须在授权范围内，必填）")),
                        List.of("ledgerId")),
                (ctx, args) -> run(ctx, args, this::handleGetWalletAssets)));
        // 8. 预算进度
        specs.add(tool("get_budget_progress",
                "查询授权账本某月的预算与执行进度（只读，返回整账本与各分类预算、已用、剩余；分类预算硬上限 "
                        + mcpProperties.getMaxListItems() + "）。参数：ledgerId(必填), month(必填,格式 yyyy-MM)。",
                schema(Map.of(
                        "ledgerId", longIdProp("账本编号（必须在授权范围内，必填）"),
                        "month", strProp("预算月份（格式 yyyy-MM），必填")),
                        List.of("ledgerId", "month")),
                (ctx, args) -> run(ctx, args, this::handleGetBudgetProgress)));
        // 9. 愿望目标
        specs.add(tool("get_wishlist_goals",
                "查询授权账本的愿望清单/存钱目标（只读，返回目标/已存/完成比例等；愿望备注默认不出站；条目硬上限 "
                        + mcpProperties.getMaxListItems() + "）。参数：ledgerId(必填)。",
                schema(Map.of("ledgerId", longIdProp("账本编号（必须在授权范围内，必填）")),
                        List.of("ledgerId")),
                (ctx, args) -> run(ctx, args, this::handleGetWishlist)));
        // 10. 分类列表
        specs.add(tool("list_categories",
                "查询授权账本可用分类列表（只读，含全局预置分类与账本私有分类；条目硬上限 "
                        + mcpProperties.getMaxListItems() + "）。参数：ledgerId(必填), type(可选,1支出/2收入)。",
                schema(Map.of(
                        "ledgerId", longIdProp("账本编号（必须在授权范围内，必填）"),
                        "type", intProp("类型（1支出 2收入），可选")),
                        List.of("ledgerId")),
                (ctx, args) -> run(ctx, args, this::handleListCategories)));
        // 11. 标签列表
        specs.add(tool("list_tags",
                "查询授权账本的标签列表（只读；条目硬上限 " + mcpProperties.getMaxListItems() + "）。参数：ledgerId(必填)。",
                schema(Map.of("ledgerId", longIdProp("账本编号（必须在授权范围内，必填）")),
                        List.of("ledgerId")),
                (ctx, args) -> run(ctx, args, this::handleListTags)));
        if (billBatchProperties.isEnabled()) {
            // 12. 受限只读来源核对（bill_import、bill_apply、bill_apply_exception、bill_structured、
            // bill_structured_exception 可用；本地整理结构化批次不参与）
            specs.add(tool("reconcile_bill_batch_sources",
                    "核对批次行来源：只读核对授权批次内指定行的来源关联"
                            + "（新 read/write 两档与旧 bill_import、bill_apply、bill_apply_exception、bill_structured、"
                            + "bill_structured_exception 可用；本地整理结构化批次不参与来源核对）。"
                            + "参数：ledgerId(必填,须在授权范围内), "
                            + "batchId(必填,当前 owner 的批次), rowNos(必填,1~2000 个批次行号)。"
                            + "只返回 rowNo/结论/原因/唯一有效 billId（字符串）；不返回来源交易号、完整备注、账号或原文件。"
                            + "无证据/身份不全/多命中/截断均不会输出确定缺失。",
                    schema(Map.of(
                            "ledgerId", longIdProp("账本编号（必须在授权范围内，必填；推荐字符串）"),
                            "batchId", longIdProp("批量草稿批次编号（必填，当前 owner 的批次）"),
                            "rowNos", arrayProp("批次行号数组（1~2000 个，去重）", intProp("批次行号（必填）"))),
                            List.of("ledgerId", "batchId", "rowNos")),
                    (ctx, args) -> run(ctx, args, this::handleReconcileBillBatchSources)));
        // 12. 批量草稿预览（bill_draft 及可访问草稿的写入作用域；本地整理结构化批次不适用）
        specs.add(tool("preview_bill_batch",
                "预览草稿：脱敏读取当前 owner 的批量账单草稿（只读；"
                        + "新 read/write 两档与旧 bill_draft、bill_import、bill_apply、bill_apply_exception、"
                        + "bill_structured、bill_structured_exception 可用；"
                        + "本地整理结构化批次请用 get_structured_bill_receipt，不走本工具；"
                        + "不返回来源交易号、姓名账号、完整备注、原文件或历史明细）。"
                        + "参数：batchId(必填), pageNo(默认1), pageSize(默认20,1~100), status(可选,0待处理/1可提交/2不导入)。"
                        + "返回程序核算的数量/金额、脱敏摘要、原因和已授权分类/钱包元数据。",
                schema(Map.of(
                        "batchId", longIdProp("批量草稿批次编号（必填）"),
                        "pageNo", intProp("页码，从 1 开始，默认 1"),
                        "pageSize", intProp("每页条数，1~100，默认 20"),
                        "status", intProp("行状态（0待处理 1可提交 2不导入），可选")),
                        List.of("batchId")),
                (ctx, args) -> run(ctx, args, this::handlePreviewBillBatch)));
        // 13. 批量草稿建议（仅分类/钱包；不提供金融提交）
        specs.add(tool("prepare_bill_batch",
                "保存建议：保存批量账单分类/钱包建议（不入账；"
                        + "新 write 档与旧 bill_draft、bill_import、bill_apply、bill_apply_exception、"
                        + "bill_structured、bill_structured_exception 可用（新 read 档不可保存建议）；"
                        + "本地整理结构化批次不适用，请用 submit_structured_bills / get_structured_bill_receipt；"
                        + "不修改来源金额/时间/身份，不覆盖 owner 手工字段，"
                        + "不把退款/转账/借还/理财/充值提现/红包/不计收支等 pending 改成 ready）。"
                        + "参数：batchId(必填), expectedVersion(必填), requestKey(可选幂等键), "
                        + "mappings(必填数组，每项 rowNo/categoryId/walletId)。返回新版本预览。",
                schema(Map.of(
                        "batchId", longIdProp("批量草稿批次编号（必填）"),
                        "expectedVersion", intProp("读取到的草稿版本（必填，过期拒绝）"),
                        "requestKey", strProp("幂等请求键（可选，最长64）"),
                        "mappings", arrayProp("分类/钱包建议数组（最多2000项；每项 rowNo 必填，categoryId/walletId 可选）",
                                schema(Map.of(
                                        "rowNo", intProp("草稿行号（必填）"),
                                        "categoryId", longIdProp("分类编号（可选，须属于该账本/类型匹配）"),
                                        "walletId", longIdProp("钱包编号（可选，须属于该账本）")),
                                        List.of("rowNo")))),
                        List.of("batchId", "expectedVersion", "mappings")),
                (ctx, args) -> run(ctx, args, this::handlePrepareBillBatch)));
        }
        // 14. 批次发现（仅本地受限接入开关开启时注册；bill_import、bill_apply、bill_apply_exception、
        // bill_structured、bill_structured_exception 可执行；不列出本地整理结构化批次）
        if (billBatchProperties.isEnabled() && billBatchProperties.isIngressEnabled()) {
            specs.add(tool("list_bill_batches",
                    "发现批次：按授权账本分页列出当前 owner 的旧上传批量账单批次头（只读；"
                            + "新 read/write 两档与旧 bill_import、bill_apply、bill_apply_exception、"
                            + "bill_structured、bill_structured_exception 可用；"
                            + "不列出本地整理结构化批次，请用 get_structured_bill_receipt）。"
                            + "只返回批次头元数据/状态/版本/时间/去向计数，不返回来源行、交易号、账号、完整备注或金额。"
                            + "参数：ledgerId(必填,字符串推荐), pageNo(默认1), pageSize(默认20,1~100), status(可选,0草稿/1已提交)。",
                    schema(Map.of(
                            "ledgerId", longIdProp("账本编号（必须在授权范围内，必填；推荐字符串）"),
                            "pageNo", intProp("页码，从 1 开始，默认 1"),
                            "pageSize", intProp("每页条数，1~100，默认 20"),
                            "status", intProp("批次状态（0草稿 1已提交），可选")),
                            List.of("ledgerId")),
                    (ctx, args) -> run(ctx, args, this::handleListBillBatches)));
        }
        // 15. 旧版整批入账（仅独立金融开关开启时注册；执行处仍服务端复核开关/scope）
        if (billBatchProperties.isEnabled() && billBatchProperties.isAutonomousEnabled()) {
            specs.add(tool("commit_bill_batch",
                    "整批入账：提交授权账本内未过期、版本/内容摘要匹配的所有已就绪普通收支草稿"
                            + "（旧版整批语义，不能挑行或补录未知类型；仅 bill_import scope；会更新钱包余额且无需逐批站内确认）。"
                            + "退款/划转/借还/理财/充值提现/红包/外币/不计收支等 pending "
                            + "不会被提升；来源金额/时间/身份不可修改。参数：batchId(必填), expectedVersion(必填), "
                            + "contentHash(必填,读取预览得到的内容摘要)。返回最小稳定回执（不返回来源行）。",
                    schema(Map.of(
                            "batchId", longIdProp("批量草稿批次编号（必填，须在授权账本内）"),
                            "expectedVersion", intProp("读取到的草稿版本（必填，失配拒绝）"),
                            "contentHash", strProp("读取到的内容摘要（必填，失配拒绝）")),
                            List.of("batchId", "expectedVersion", "contentHash")),
                    (ctx, args) -> runWrite(ctx, args, this::handleCommitBillBatch)));
        }
        // 16. 精确选集快速入账（仅独立 fast 开关开启时注册；执行处仍复核 scope/开关/Token）
        if (billBatchProperties.isEnabled() && billBatchProperties.isFastApplyEnabled()) {
            specs.add(tool("apply_bill_import",
                    "入账指定行：对授权账本内一个未过期草稿批次，按显式 rowNo 选集一次性入账"
                            + "（新 write 档或旧 bill_apply / bill_apply_exception / bill_structured / "
                            + "bill_structured_exception scope；"
                            + "bill_structured、bill_structured_exception 仅可操作旧上传批次，"
                            + "本地整理批次请用 submit_structured_bills；会更新钱包余额）。"
                            + "普通行须已就绪或补齐分类/钱包映射并被明确列出；存在未列出的可入账 ready 行时整次拒绝；"
                            + "只接受 batchId/expectedVersion/contentHash/requestKey 与每行 rowNo/categoryId/walletId/exception；"
                            + "金额/时间/方向/来源/币种/合计一律由服务端批次决定，AI 不能修改。"
                            + "微信转账仅在行由服务端新解析器标记为可确认、且 externalExpenseRows 显式列出该行/分类/钱包时，"
                            + "才可按本人确认的对外支出写入；未传该参数保持原严格规则。"
                            + "部分行不合格时返回其待核/排除/已存在原因，其余合格行在同一事务原子写入；零合格不写、不关批。"
                            + "UNKNOWN_TYPE 例外仅旧 bill_apply_exception / bill_structured_exception 可用（新 write 档不含例外），"
                            + "且只在行内固化证据与显式 CASH_REWARD/SUBSCRIPTION 一致时写入；"
                            + "另有服务端一次性许可派生的短期草稿：仅新 write/write_remark 档、且与有效许可绑定的批次/选集/Token 一致时，"
                            + "可对许可行显式选择 CASH_REWARD（许可由本机受控入口签发，MCP 无法自授）。"
                            + "其他未知类型仍拒绝。同 requestKey 重试前先查 get_bill_import_receipt，不要重复写入。",
                    schema(Map.of(
                            "batchId", longIdProp("批量草稿批次编号（必填，须在授权账本内）"),
                            "expectedVersion", intProp("读取到的草稿版本（必填，失配拒绝）"),
                            "contentHash", strProp("读取到的内容摘要（必填，失配拒绝）"),
                            "requestKey", strProp("幂等请求键（必填，1~64；同键同内容返回同一回执）"),
                            "rows", arrayProp("显式选集（1~2000 项；每项 rowNo 必填）",
                                    schema(Map.of(
                                            "rowNo", intProp("草稿行号（必填）"),
                                            "categoryId", longIdProp("分类编号（必填或沿用批次已有映射；不得覆盖已有值）"),
                                            "walletId", longIdProp("钱包编号（必填或沿用批次已有映射；不得覆盖已有值）"),
                                            "exception", strProp("例外明确选择：CASH_REWARD 或 SUBSCRIPTION；普通行留空")),
                                            List.of("rowNo"))),
                            "externalExpenseRows", arrayProp("本人明确确认记为对外支出的微信转账行（可选；仅限新解析器标记的可确认行，须显式给 rowNo/categoryId/walletId）",
                                    schema(Map.of(
                                            "rowNo", intProp("草稿行号（必填）"),
                                            "categoryId", longIdProp("分类编号（必填）"),
                                            "walletId", longIdProp("钱包编号（必填）")),
                                            List.of("rowNo", "categoryId", "walletId"))),
                            "confirmedWalletRows", arrayProp("本人明确选择具体钱包的行（可选；用于同轨多钱包歧义，须显式给 rowNo/categoryId/walletId）",
                                    schema(Map.of(
                                            "rowNo", intProp("草稿行号（必填）"),
                                            "categoryId", longIdProp("分类编号（必填）"),
                                            "walletId", longIdProp("钱包编号（必填）")),
                                            List.of("rowNo", "categoryId", "walletId")))),
                            List.of("batchId", "expectedVersion", "contentHash", "requestKey", "rows")),
                    (ctx, args) -> runApply(ctx, args, this::handleApplyBillImport)));
            specs.add(tool("get_bill_import_receipt",
                    "查询回执：按批次（可选 requestKey）读取精确选集入账的稳定回执（只读，不补写入账；"
                            + "新 write 档或旧 bill_apply / bill_apply_exception / bill_structured / "
                            + "bill_structured_exception scope；"
                            + "bill_structured、bill_structured_exception 仅可读旧上传批次，"
                            + "本地整理批次请用 get_structured_bill_receipt）。"
                            + "不返回来源交易号、账号、完整备注或原文件；撤销授权后不再返回内容。"
                            + "参数：batchId(必填), requestKey(可选，需与回执一致)。",
                    schema(Map.of(
                            "batchId", longIdProp("批量草稿批次编号（必填，须在授权账本内）"),
                            "requestKey", strProp("apply 时使用的请求键（可选；提供时必须匹配）")),
                            List.of("batchId")),
                    (ctx, args) -> run(ctx, args, this::handleGetBillImportReceipt)));
        }
        // 17. 本地整理结构化普通人民币收支直接入账（独立开关；bill_structured / bill_structured_exception scope）
        if (billBatchProperties.isEnabled() && billBatchProperties.isStructuredEnabled()) {
            specs.add(tool("submit_structured_bills",
                    "直接入账本地整理的普通人民币收支（新 write 档或旧 bill_structured / "
                            + "bill_structured_exception scope；"
                            + "会更新钱包余额；不接收 PDF/文件，"
                            + "不要求先建草稿）。一次 1~200 行，每行必须提供稳定来源身份 sourceRef（脱敏摘要/稳定标识，"
                            + "不是行次或金额哈希）、交易时间、正数金额（最多 2 位小数，<=decimal(15,2)）、"
                            + "direction（income/expense）、currency（仅 CNY）、分类/钱包长 ID；可选私有备注 <=255。"
                            + "缺来源、未知方向、非 CNY、退款/划转/借贷/理财/充值提现/红包等非普通行整次拒绝；"
                            + "历史重复可疑行只返待核不写，其余合格行同一事务原子写入。"
                            + "同 requestKey 同载荷返回原回执，异载荷拒绝；同一稳定来源跨请求/跨批只写一次。"
                            + "不同平台/账户命名空间不证明不重复，仍按同额窗口保守筛查；无法关联的历史格式按未知处理。"
                            + "结果只返回逐行状态/billId 字符串与程序金额/计数，不返回来源标识或备注。"
                            + "响应丢失时用 get_structured_bill_receipt 凭原 requestKey 找回，不要换键。",
                    schema(Map.of(
                            "ledgerId", longIdProp("账本编号（必须在授权范围内，必填；推荐字符串）"),
                            "requestKey", strProp("幂等请求键（必填，1~64；同键同载荷返回原回执）"),
                            "sourcePlatform", strProp("稳定来源平台命名空间（必填，1~24 位大写字母/数字/下划线；"
                                    + "如 ALIPAY/WECHAT/BANK/CASH，仅本地整理标识，不代表银行认证）"),
                            "sourceAccountRef", strProp("稳定来源账户命名空间（必填，1~32 位脱敏标识/摘要，"
                                    + "字母/数字/_.:-；不要填写真实账号原号）"),
                            "rows", arrayProp("结构化记录（1~200 项；每项字段见 items）",
                                    schema(Map.of(
                                            "occurredAt", strProp("交易时间（必填，yyyy-MM-dd HH:mm:ss）"),
                                            "amount", strProp("正数金额字符串（必填，最多 2 位小数，<=decimal(15,2)）"),
                                            "direction", strProp("方向（必填，income 收入 / expense 支出；"
                                                    + "退款/划转/借贷等非普通行不要提交）"),
                                            "currency", strProp("币种（必填，仅 CNY）"),
                                            "categoryId", longIdProp("分类编号（必填，长 ID 用十进制字符串）"),
                                            "walletId", longIdProp("钱包编号（必填，长 ID 用十进制字符串）"),
                                            "sourceRef", strProp("稳定来源交易身份（必填，1~128 位可打印 ASCII；"
                                                    + "只存哈希，不回传）"),
                                            "remark", strProp("私有备注（可选，<=255；随账单写入，不回传/不日志）")),
                                            List.of("occurredAt", "amount", "direction", "currency",
                                                    "categoryId", "walletId", "sourceRef")), 200)),
                            List.of("ledgerId", "requestKey", "sourcePlatform", "sourceAccountRef", "rows")),
                    (ctx, args) -> runStructured(ctx, args, this::handleSubmitStructuredBills)));
            specs.add(tool("get_structured_bill_receipt",
                    "查询回执：按账本与原 requestKey 读取本地整理结构化直接入账的稳定回执（只读，不补写；"
                            + "新 write 档或旧 bill_structured / bill_structured_exception scope）。"
                            + "不返回来源标识、账号、完整备注或原文件；撤销后不返回内容。",
                    schema(Map.of(
                            "ledgerId", longIdProp("账本编号（必须在授权范围内，必填）"),
                            "requestKey", strProp("提交时使用的 requestKey（必填，1~64）")),
                            List.of("ledgerId", "requestKey")),
                    (ctx, args) -> run(ctx, args, this::handleGetStructuredBillReceipt)));
        }
        // 18. 受限补录（默认关闭；只执行服务端已批准的固定逐行清单；新 write 档）
        if (billBatchProperties.isEnabled() && mcpWriteProperties != null && mcpWriteProperties.isEnabled()
                && mcpRestrictedCommitProperties != null && mcpRestrictedCommitProperties.isEnabled()) {
            specs.add(tool("commit_approved_bill_entries",
                    "受限补录：仅执行服务端已批准的固定逐行清单（默认关闭；需新 write 档与专用开关；"
                            + "客户端不能提供/覆盖金额、方向、时间、来源指纹、分类/钱包或跳过项；"
                            + "参数只有 operation=submit/receipt 与已批准清单摘要 manifestSha256；"
                            + "清单绑定单账本、指定有效 Token、短期有效期；会更新钱包余额。"
                            + "清单/摘要/Token/账本/有效期/归属绑定错误整次拒绝；单行证据不足、同源既有、删除记录、多命中/候选超限、证据变化或覆盖不明时该行返回 NOT_ELIGIBLE/REJECTED/ALREADY_COMMITTED/DELETED_SOURCE，"
                            + "其余合格行仍可写入；零合格只保留逐行回执，不写账单/钱包。"
                            + "submit 重放返回原回执；响应丢失用同 operation=receipt 查询，不要换清单摘要。"
                            + "响应只含批次/逐行状态/billId 与程序金额/计数，不返回清单摘要、来源标识或完整备注。",
                    schema(Map.of(
                            "operation", strProp("操作：submit 提交 / receipt 查询回执（必填）"),
                            "manifestSha256", strProp("已批准清单的规范化 SHA-256（必填，64 位十六进制；小写推荐）")),
                            List.of("operation", "manifestSha256")),
                    (ctx, args) -> runRestrictedCommit(ctx, args, this::handleCommitApprovedBillEntries)));
        }
        return specs;
    }

    /**
     * 构建单个 stateless 同步工具规格（处理器入参为传输层 {@link McpTransportContext}，线程安全）
     */
    private McpStatelessServerFeatures.SyncToolSpecification tool(String name, String description, Map<String, Object> inputSchema,
                                                                  BiFunction<McpTransportContext, Map<String, Object>, CallToolResult> handler) {
        McpSchema.Tool toolSpec = new McpSchema.Tool(name, description, writeJson(inputSchema));
        return McpStatelessServerFeatures.SyncToolSpecification.builder()
                .tool(toolSpec)
                .callHandler((ctx, request) -> handler.apply(ctx, request.arguments()))
                .build();
    }

    /**
     * 授权执行包装：取授权上下文 → <b>入口复核</b> Token 仍有效 → 建立执行线程 LoginUserContext →
     * 执行业务 → <b>出站前复核</b> + 累计行数配额 → finally 清理。
     * <p>线性边界为「新调用入口复核 + 结果出站前复核」，不在数据库/网络执行期间锁大事务。
     */
    private CallToolResult run(McpTransportContext ctx, Map<String, Object> args, ToolFn fn) {
        McpAuthResult stale = resolveAuth(ctx);
        if (stale == null) {
            return error("未授权：缺少有效的 MCP 授权 Token");
        }
        // 入口复核：每次工具调用按 tokenId 重新校验有效/未撤销/未过期/账号 enabled（不用 Filter 时的旧授权）
        McpAuthResult auth = mcpTokenService.revalidateToken(stale.getTokenId());
        if (auth == null) {
            return error("授权 Token 已失效");
        }
        LoginUserContext.set(new LoginUserContext.LoginUser(auth.getUserId(), auth.getUsername()));
        try {
            ToolOutcome outcome = fn.apply(auth, args);
            // 出站前复核：撤销后已算结果不再出站（最小化泄露）
            if (mcpTokenService.revalidateToken(auth.getTokenId()) == null) {
                return error("授权 Token 已失效");
            }
            // 累计返回行数配额（出站前计费，超限则本次结果不出站）
            if (!mcpQuotaService.tryAddRows(auth.getTokenId(), outcome.rowCount)) {
                return error("今日读取配额已用尽，请明日再试");
            }
            return ok(outcome.data);
        } catch (IllegalArgumentException e) {
            return error("参数不正确：" + e.getMessage());
        } catch (ServiceException e) {
            return error("业务错误[" + e.getCode() + "] " + e.getMessage());
        } catch (Exception e) {
            log.error("[mcpTool] execute fail", e);
            return error("工具执行失败，请稍后重试");
        } finally {
            LoginUserContext.clear();
        }
    }

    /**
     * 金融写执行包装（不得复用只读 {@link #run} 的“先执行业务再限额/撤销校验”失败语义）。
     * <p><b>执行前</b>完成鉴权、scope、独立开关与配额准入；<b>执行后</b>若 Token 撤销/复核失败或出现任何非业务异常，
     * 一律返回“结果可能已执行”提示且不回显回执内容，绝不声称未入账。
     */
    private CallToolResult runWrite(McpTransportContext ctx, Map<String, Object> args, ToolFn fn) {
        McpAuthResult stale = resolveAuth(ctx);
        if (stale == null) {
            return error("未授权：缺少有效的 MCP 授权 Token");
        }
        McpAuthResult auth = mcpTokenService.revalidateToken(stale.getTokenId());
        if (auth == null) {
            return error("授权 Token 已失效");
        }
        if (!auth.isBillCommitAllowed()) {
            return error(serviceError(ErrorCodeConstants.MCP_SCOPE_FORBIDDEN));
        }
        // 读写总闸：显式关闭时阻断新旧所有 MCP 金融写/草稿写执行准入（不追溯取消已准入事务）
        if (!mcpWriteProperties.isEnabled()) {
            return error(serviceError(ErrorCodeConstants.MCP_WRITE_DISABLED));
        }
        if (!billBatchProperties.isEnabled() || !billBatchProperties.isAutonomousEnabled()) {
            return error(serviceError(ErrorCodeConstants.MCP_AUTONOMOUS_DISABLED));
        }
        // 执行前配额准入（与只读配额共用同一 Token 维度计量）
        if (!mcpQuotaService.tryAddRows(auth.getTokenId(), 1)) {
            return error("今日读取配额已用尽，请明日再试");
        }
        LoginUserContext.set(new LoginUserContext.LoginUser(auth.getUserId(), auth.getUsername()));
        try {
            ToolOutcome outcome = fn.apply(auth, args);
            // 出站前复核：撤销后不回显任何回执内容，只返回“可能已执行”的保守提示
            if (mcpTokenService.revalidateToken(auth.getTokenId()) == null) {
                return error(commitUncertainText());
            }
            return ok(outcome.data);
        } catch (IllegalArgumentException e) {
            return error("参数不正确：" + e.getMessage());
        } catch (ServiceException e) {
            return error("业务错误[" + e.getCode() + "] " + e.getMessage());
        } catch (Exception e) {
            // 准入后未知异常（含事务提交失败）：结果可能已执行
            log.error("[mcpTool] commit execute fail", e);
            return error(commitUncertainText());
        } finally {
            LoginUserContext.clear();
        }
    }

    /**
     * 精确选集入账执行包装（不复用只读 {@link #run} 的失败语义，也不复用旧全量 commit 的开关）。
     * <p>执行前：Token 有效、新写 scope、fast 开关、（含例外选择时）例外 scope + 例外开关、配额。
     * 执行后：Token 撤销/复核失败或非业务异常一律返回“结果不确定”，不回显回执，也不声称未入账。
     */
    private CallToolResult runApply(McpTransportContext ctx, Map<String, Object> args, ToolFn fn) {
        McpAuthResult stale = resolveAuth(ctx);
        if (stale == null) {
            return error("未授权：缺少有效的 MCP 授权 Token");
        }
        McpAuthResult auth = mcpTokenService.revalidateToken(stale.getTokenId());
        if (auth == null) {
            return error("授权 Token 已失效");
        }
        if (!auth.isBillApplyExecAllowed()) {
            return error(serviceError(ErrorCodeConstants.MCP_SCOPE_FORBIDDEN));
        }
        // 读写总闸（新旧路径一并执行准入；旧 7 开关仍各自独立生效）
        if (!mcpWriteProperties.isEnabled()) {
            return error(serviceError(ErrorCodeConstants.MCP_WRITE_DISABLED));
        }
        if (!billBatchProperties.isEnabled() || !billBatchProperties.isFastApplyEnabled()) {
            return error(serviceError(ErrorCodeConstants.MCP_FAST_APPLY_DISABLED));
        }
        // 合并型 scope 的显式例外依赖 structured 开关；旧 bill_apply_exception 不受此联动影响。
        if (hasExceptionSelection(args) && auth.isMergedStructuredScope()
                && !billBatchProperties.isStructuredEnabled()) {
            return error(serviceError(ErrorCodeConstants.MCP_STRUCTURED_DISABLED));
        }
        if (hasExceptionSelection(args) && (!auth.isUnknownTypeExceptionAllowed()
                || !billBatchProperties.isUnknownTypeExceptionEnabled())
                && !(auth.isTwoTierWriteScope() && isPermitDerivedBatchArg(args))) {
            return error(serviceError(ErrorCodeConstants.MCP_UNKNOWN_TYPE_EXCEPTION_DISABLED));
        }
        if (!mcpQuotaService.tryAddRows(auth.getTokenId(), 1)) {
            return error("今日读取配额已用尽，请明日再试");
        }
        LoginUserContext.set(new LoginUserContext.LoginUser(auth.getUserId(), auth.getUsername()));
        try {
            ToolOutcome outcome = fn.apply(auth, args);
            if (mcpTokenService.revalidateToken(auth.getTokenId()) == null) {
                return error(serviceError(ErrorCodeConstants.MCP_APPLY_RESULT_UNKNOWN));
            }
            return ok(outcome.data);
        } catch (IllegalArgumentException e) {
            return error("参数不正确：" + e.getMessage());
        } catch (ServiceException e) {
            return error("业务错误[" + e.getCode() + "] " + e.getMessage());
        } catch (Exception e) {
            log.error("[mcpTool] apply execute fail", e);
            return error(serviceError(ErrorCodeConstants.MCP_APPLY_RESULT_UNKNOWN));
        } finally {
            LoginUserContext.clear();
        }
    }

    /**
     * 本地整理结构化直接入账执行包装：入口复核 scope/独立开关/配额；执行后 Token 撤销或非业务异常
     * 一律返回“结果可能已执行”，不回显回执内容，也不声称未入账。
     */
    private CallToolResult runStructured(McpTransportContext ctx, Map<String, Object> args, ToolFn fn) {
        McpAuthResult stale = resolveAuth(ctx);
        if (stale == null) {
            return error("未授权：缺少有效的 MCP 授权 Token");
        }
        McpAuthResult auth = mcpTokenService.revalidateToken(stale.getTokenId());
        if (auth == null) {
            return error("授权 Token 已失效");
        }
        if (!auth.isStructuredSubmitExecAllowed()) {
            return error(serviceError(ErrorCodeConstants.MCP_SCOPE_FORBIDDEN));
        }
        // 读写总闸（新旧路径一并执行准入；旧结构化开关仍独立生效）
        if (!mcpWriteProperties.isEnabled()) {
            return error(serviceError(ErrorCodeConstants.MCP_WRITE_DISABLED));
        }
        if (!billBatchProperties.isEnabled() || !billBatchProperties.isStructuredEnabled()) {
            return error(serviceError(ErrorCodeConstants.MCP_STRUCTURED_DISABLED));
        }
        if (!mcpQuotaService.tryAddRows(auth.getTokenId(), 1)) {
            return error("今日读取配额已用尽，请明日再试");
        }
        LoginUserContext.set(new LoginUserContext.LoginUser(auth.getUserId(), auth.getUsername()));
        try {
            ToolOutcome outcome = fn.apply(auth, args);
            if (mcpTokenService.revalidateToken(auth.getTokenId()) == null) {
                return error(serviceError(ErrorCodeConstants.MCP_APPLY_RESULT_UNKNOWN));
            }
            return ok(outcome.data);
        } catch (IllegalArgumentException e) {
            return error("参数不正确：" + e.getMessage());
        } catch (ServiceException e) {
            return error("业务错误[" + e.getCode() + "] " + e.getMessage());
        } catch (Exception e) {
            log.error("[mcpTool] structured submit execute fail", e);
            return error(serviceError(ErrorCodeConstants.MCP_APPLY_RESULT_UNKNOWN));
        } finally {
            LoginUserContext.clear();
        }
    }

    /**
     * 受限补录执行包装：入口复核 write scope / 专用开关 / 读写总闸 / 配额；执行后 Token 撤销或非业务异常
     * 一律返回“结果可能已执行”，不回显回执内容，也不声称未入账。
     */
    private CallToolResult runRestrictedCommit(McpTransportContext ctx, Map<String, Object> args, ToolFn fn) {
        McpAuthResult stale = resolveAuth(ctx);
        if (stale == null) {
            return error("未授权：缺少有效的 MCP 授权 Token");
        }
        McpAuthResult auth = mcpTokenService.revalidateToken(stale.getTokenId());
        if (auth == null) {
            return error("授权 Token 已失效");
        }
        if (!auth.isTwoTierWriteScope()) {
            return error(serviceError(ErrorCodeConstants.MCP_SCOPE_FORBIDDEN));
        }
        if (!mcpWriteProperties.isEnabled()) {
            return error(serviceError(ErrorCodeConstants.MCP_WRITE_DISABLED));
        }
        if (!billBatchProperties.isEnabled() || !mcpRestrictedCommitProperties.isEnabled()) {
            return error(serviceError(ErrorCodeConstants.MCP_RESTRICTED_COMMIT_DISABLED));
        }
        if (!mcpQuotaService.tryAddRows(auth.getTokenId(), 1)) {
            return error("今日读取配额已用尽，请明日再试");
        }
        LoginUserContext.set(new LoginUserContext.LoginUser(auth.getUserId(), auth.getUsername()));
        try {
            ToolOutcome outcome = fn.apply(auth, args);
            if (mcpTokenService.revalidateToken(auth.getTokenId()) == null) {
                return error(serviceError(ErrorCodeConstants.MCP_APPLY_RESULT_UNKNOWN));
            }
            return ok(outcome.data);
        } catch (IllegalArgumentException e) {
            return error("参数不正确：" + e.getMessage());
        } catch (ServiceException e) {
            return error("业务错误[" + e.getCode() + "] " + e.getMessage());
        } catch (Exception e) {
            log.error("[mcpTool] restricted commit execute fail", e);
            return error(serviceError(ErrorCodeConstants.MCP_APPLY_RESULT_UNKNOWN));
        } finally {
            LoginUserContext.clear();
        }
    }

    private boolean hasExceptionSelection(Map<String, Object> args) {
        Object raw = args == null ? null : args.get("rows");
        if (!(raw instanceof List<?> list)) {
            return false;
        }
        for (Object item : list) {
            if (item instanceof Map<?, ?> map) {
                Object exception = map.get("exception");
                if (exception != null && !String.valueOf(exception).trim().isEmpty()) {
                    return true;
                }
            }
        }
        return false;
    }

    private String serviceError(ErrorCode errorCode) {        return "业务错误[" + errorCode.getCode() + "] " + errorCode.getMsg();
    }

    private String commitUncertainText() {
        return serviceError(ErrorCodeConstants.MCP_COMMIT_RESULT_UNKNOWN);
    }

    /**
     * 解析当前工具调用的授权上下文：仅取传输层 {@link McpTransportContext}（由 {@code contextExtractor} 从
     * {@link McpRequestContext} 写入，线程安全且不依赖 ThreadLocal 跨线程传播）。
     * <p>stateless 处理器每次调用都直接接收传输上下文，不提供 ThreadLocal 回退，避免绕过可信传输通道
     * （缺授权一律判未授权，fail-closed）。
     */
    private McpAuthResult resolveAuth(McpTransportContext ctx) {
        if (ctx != null) {
            Object auth = ctx.get(AUTH_CONTEXT_KEY);
            if (auth instanceof McpAuthResult result) {
                return result;
            }
        }
        return null;
    }

    // ==================== 工具处理器 ====================

    private ToolOutcome handleListAuthorizedLedgers(McpAuthResult auth, Map<String, Object> args) {
        requireReadScope(auth);
        List<Ledger> all = ledgerService.getLedgerList();
        List<Map<String, Object>> views = new ArrayList<>();
        for (Ledger ledger : all) {
            if (auth.isLedgerAuthorized(ledger.getId())) {
                views.add(toLedgerView(ledger, auth));
            }
        }
        int fullTotal = views.size();
        List<Map<String, Object>> capped = cap(views, mcpProperties.getMaxListItems());
        return new ToolOutcome(listResult("ledgers", capped, fullTotal), capped.size());
    }

    private ToolOutcome handleGetBillPage(McpAuthResult auth, Map<String, Object> args) {
        requireReadScope(auth);
        Long ledgerId = reqLong(args, "ledgerId");
        requireLedgerAuthorized(auth, ledgerId);
        int pageNo = reqInt(args, "pageNo", 1);
        int pageSize = reqInt(args, "pageSize", 20);
        if (pageNo < 1) {
            throw new IllegalArgumentException("pageNo 最小值为 1");
        }
        if (pageNo > mcpProperties.getMaxPageNo()) {
            throw new IllegalArgumentException("pageNo 超出上限（最多 " + mcpProperties.getMaxPageNo() + " 页）");
        }
        if (pageSize < 1 || pageSize > mcpProperties.getPageSizeMax()) {
            throw new IllegalArgumentException("pageSize 必须在 1~" + mcpProperties.getPageSizeMax() + " 之间（禁止 -1/0 不分页）");
        }
        Integer type = optInt(args, "type");
        if (type != null && type != 1 && type != 2) {
            throw new IllegalArgumentException("type 仅支持 1(支出)/2(收入)");
        }
        LocalDateTime start = optTime(args, "billTimeStart");
        LocalDateTime end = optTime(args, "billTimeEnd");
        if (start != null && end != null && !end.isAfter(start)) {
            throw new IllegalArgumentException("billTimeEnd 必须晚于 billTimeStart");
        }
        String keyword = optStr(args, "keyword");
        if (keyword != null && !keyword.isEmpty() && !auth.isRemarkAllowed()) {
            throw new IllegalArgumentException("keyword（备注检索）仅备注出站授权（read_with_remark 或两档含备注）可用");
        }
        BillPageBO pageBO = new BillPageBO();
        pageBO.setLedgerId(ledgerId);
        pageBO.setPageNo(pageNo);
        pageBO.setPageSize(pageSize);
        pageBO.setType(type);
        pageBO.setBillTimeStart(start);
        pageBO.setBillTimeEnd(end);
        pageBO.setKeyword(keyword);
        PageResult<Bill> pageResult = billService.getBillPage(pageBO);
        List<Map<String, Object>> list = new ArrayList<>();
        if (pageResult.getList() != null) {
            for (Bill bill : pageResult.getList()) {
                list.add(toBillView(bill, auth));
            }
        }
        long total = pageResult.getTotal() == null ? 0 : pageResult.getTotal();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("pageNo", pageNo);
        result.put("pageSize", pageSize);
        result.put("total", total);
        result.put("list", list);
        result.put("returnedCount", list.size());
        result.put("truncated", (long) pageNo * pageSize < total); // 后续还有页
        return new ToolOutcome(result, list.size());
    }

    private ToolOutcome handleGetBillDetail(McpAuthResult auth, Map<String, Object> args) {
        requireReadScope(auth);
        Long ledgerId = reqLong(args, "ledgerId");
        Long billId = reqLong(args, "billId");
        requireLedgerAuthorized(auth, ledgerId);
        Bill bill = billService.getBill(billId);
        if (!auth.isLedgerAuthorized(bill.getLedgerId())) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_LEDGER_FORBIDDEN);
        }
        return new ToolOutcome(toBillView(bill, auth), 1);
    }

    private ToolOutcome handleGetSummary(McpAuthResult auth, Map<String, Object> args) {
        requireReadScope(auth);
        Long ledgerId = reqLong(args, "ledgerId");
        requireLedgerAuthorized(auth, ledgerId);
        LocalDateTime start = reqTime(args, "start");
        LocalDateTime end = reqTime(args, "end");
        validateRange(start, end);
        Integer type = optInt(args, "type");
        if (type != null && type != 1 && type != 2) {
            throw new IllegalArgumentException("type 仅支持 1(支出)/2(收入)");
        }
        StatsQueryBO queryBO = new StatsQueryBO();
        queryBO.setLedgerId(ledgerId);
        queryBO.setBillTimeStart(start);
        queryBO.setBillTimeEnd(end);
        queryBO.setType(type);
        StatsSummaryVO vo = statsService.getSummary(queryBO);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("ledgerId", ledgerId);
        result.put("start", start);
        result.put("end", end);
        result.put("totalIncome", vo.getTotalIncome());
        result.put("totalExpense", vo.getTotalExpense());
        result.put("balance", vo.getBalance());
        return new ToolOutcome(result, 1);
    }

    private ToolOutcome handleGetTrend(McpAuthResult auth, Map<String, Object> args) {
        requireReadScope(auth);
        Long ledgerId = reqLong(args, "ledgerId");
        requireLedgerAuthorized(auth, ledgerId);
        String granularity = reqStr(args, "granularity");
        if (!"day".equals(granularity) && !"month".equals(granularity)) {
            throw new IllegalArgumentException("granularity 仅支持 day(按日)/month(按月)");
        }
        LocalDateTime start = reqTime(args, "start");
        LocalDateTime end = reqTime(args, "end");
        validateRange(start, end);
        StatsQueryBO queryBO = new StatsQueryBO();
        queryBO.setLedgerId(ledgerId);
        queryBO.setBillTimeStart(start);
        queryBO.setBillTimeEnd(end);
        List<StatsTrendVO> list = statsService.getTrend(queryBO, granularity);
        List<StatsTrendVO> capped = cap(list, mcpProperties.getMaxListItems());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("ledgerId", ledgerId);
        result.put("granularity", granularity);
        result.put("start", start);
        result.put("end", end);
        putListMeta(result, "items", capped, list.size());
        return new ToolOutcome(result, capped.size());
    }

    private ToolOutcome handleGetCategorySummary(McpAuthResult auth, Map<String, Object> args) {
        requireReadScope(auth);
        Long ledgerId = reqLong(args, "ledgerId");
        requireLedgerAuthorized(auth, ledgerId);
        LocalDateTime start = reqTime(args, "start");
        LocalDateTime end = reqTime(args, "end");
        validateRange(start, end);
        Integer type = optInt(args, "type");
        if (type != null && type != 1 && type != 2) {
            throw new IllegalArgumentException("type 仅支持 1(支出)/2(收入)");
        }
        StatsQueryBO queryBO = new StatsQueryBO();
        queryBO.setLedgerId(ledgerId);
        queryBO.setBillTimeStart(start);
        queryBO.setBillTimeEnd(end);
        queryBO.setType(type);
        List<StatsCategorySummaryVO> list = statsService.getCategorySummary(queryBO);
        List<StatsCategorySummaryVO> capped = cap(list, mcpProperties.getMaxListItems());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("ledgerId", ledgerId);
        result.put("type", type == null ? 1 : type);
        putListMeta(result, "items", capped, list.size());
        return new ToolOutcome(result, capped.size());
    }

    private ToolOutcome handleGetWalletAssets(McpAuthResult auth, Map<String, Object> args) {
        requireReadScope(auth);
        Long ledgerId = reqLong(args, "ledgerId");
        requireLedgerAuthorized(auth, ledgerId);
        WalletAssetSummaryVO vo = walletService.getAssetSummary(ledgerId);
        // 重建出参并硬上限分组/钱包，附截断元数据
        List<Map<String, Object>> groups = new ArrayList<>();
        int walletCount = 0;
        if (vo.getGroups() != null) {
            for (WalletAssetSummaryVO.GroupItem g : vo.getGroups()) {
                if (groups.size() >= mcpProperties.getMaxListItems()) {
                    break;
                }
                Map<String, Object> gm = new LinkedHashMap<>();
                gm.put("group", g.getGroup());
                gm.put("groupName", g.getGroupName());
                gm.put("subtotal", g.getSubtotal());
                List<Map<String, Object>> wallets = new ArrayList<>();
                if (g.getWallets() != null) {
                    for (WalletAssetSummaryVO.WalletItem w : g.getWallets()) {
                        if (wallets.size() >= mcpProperties.getMaxListItems()) {
                            break;
                        }
                        Map<String, Object> wm = new LinkedHashMap<>();
                        wm.put("id", w.getId());
                        wm.put("name", w.getName());
                        wm.put("type", w.getType());
                        wm.put("typeName", w.getTypeName());
                        wm.put("icon", w.getIcon());
                        wm.put("balance", w.getBalance());
                        wallets.add(wm);
                        walletCount++;
                    }
                    gm.put("wallets", wallets);
                    gm.put("walletReturnedCount", wallets.size());
                    gm.put("walletTruncated", wallets.size() < (g.getWallets() == null ? 0 : g.getWallets().size()));
                }
                groups.add(gm);
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("ledgerId", ledgerId);
        result.put("totalAsset", vo.getTotalAsset());
        result.put("totalDebt", vo.getTotalDebt());
        result.put("netAsset", vo.getNetAsset());
        putListMeta(result, "groups", groups, vo.getGroups() == null ? 0 : vo.getGroups().size());
        return new ToolOutcome(result, walletCount);
    }

    private ToolOutcome handleGetBudgetProgress(McpAuthResult auth, Map<String, Object> args) {
        requireReadScope(auth);
        Long ledgerId = reqLong(args, "ledgerId");
        requireLedgerAuthorized(auth, ledgerId);
        String month = reqStr(args, "month");
        try {
            YearMonth.parse(month);
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("month 格式必须为 yyyy-MM");
        }
        BudgetMonthVO vo = budgetService.getMonthProgress(ledgerId, month);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("ledgerId", ledgerId);
        result.put("month", vo.getMonth());
        result.put("hasBudget", vo.getHasBudget());
        result.put("totalSpentAmount", vo.getTotalSpentAmount());
        if (vo.getTotalVO() != null) {
            Map<String, Object> total = new LinkedHashMap<>();
            total.put("budgetId", vo.getTotalVO().getBudgetId());
            total.put("categoryId", vo.getTotalVO().getCategoryId());
            total.put("categoryName", vo.getTotalVO().getCategoryName());
            total.put("budgetAmount", vo.getTotalVO().getBudgetAmount());
            total.put("spentAmount", vo.getTotalVO().getSpentAmount());
            total.put("remainAmount", vo.getTotalVO().getRemainAmount());
            total.put("ratio", vo.getTotalVO().getRatio());
            total.put("overBudget", vo.getTotalVO().getOverBudget());
            result.put("totalVO", total);
        } else {
            result.put("totalVO", null);
        }
        List<BudgetProgressVO> categoryList = vo.getCategoryList() == null ? new ArrayList<>() : vo.getCategoryList();
        List<BudgetProgressVO> capped = cap(categoryList, mcpProperties.getMaxListItems());
        putListMeta(result, "categoryList", capped, categoryList.size());
        return new ToolOutcome(result, capped.size());
    }

    private ToolOutcome handleGetWishlist(McpAuthResult auth, Map<String, Object> args) {
        requireReadScope(auth);
        Long ledgerId = reqLong(args, "ledgerId");
        requireLedgerAuthorized(auth, ledgerId);
        List<WishlistVO> list = wishlistService.getWishlistList(ledgerId);
        List<Map<String, Object>> views = new ArrayList<>();
        for (WishlistVO vo : list) {
            views.add(toWishlistView(vo, auth));
        }
        List<Map<String, Object>> capped = cap(views, mcpProperties.getMaxListItems());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("ledgerId", ledgerId);
        putListMeta(result, "items", capped, views.size());
        return new ToolOutcome(result, capped.size());
    }

    private ToolOutcome handleListCategories(McpAuthResult auth, Map<String, Object> args) {
        requireReadScope(auth);
        Long ledgerId = reqLong(args, "ledgerId");
        requireLedgerAuthorized(auth, ledgerId);
        Integer type = optInt(args, "type");
        if (type != null && type != 1 && type != 2) {
            throw new IllegalArgumentException("type 仅支持 1(支出)/2(收入)");
        }
        List<Category> list = categoryService.getCategoryList(ledgerId);
        List<Map<String, Object>> views = new ArrayList<>();
        for (Category c : list) {
            if (type != null && !type.equals(c.getType())) {
                continue;
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", c.getId());
            m.put("ledgerId", c.getLedgerId());
            m.put("parentId", c.getParentId());
            m.put("name", c.getName());
            m.put("type", c.getType());
            m.put("icon", c.getIcon());
            m.put("sort", c.getSort());
            m.put("status", c.getStatus());
            views.add(m);
        }
        List<Map<String, Object>> capped = cap(views, mcpProperties.getMaxListItems());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("ledgerId", ledgerId);
        putListMeta(result, "items", capped, views.size());
        return new ToolOutcome(result, capped.size());
    }

    private ToolOutcome handleListTags(McpAuthResult auth, Map<String, Object> args) {
        requireReadScope(auth);
        Long ledgerId = reqLong(args, "ledgerId");
        requireLedgerAuthorized(auth, ledgerId);
        List<Tag> list = tagService.getTagList(ledgerId);
        List<Map<String, Object>> views = new ArrayList<>();
        for (Tag tag : list) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", tag.getId());
            m.put("ledgerId", tag.getLedgerId());
            m.put("name", tag.getName());
            views.add(m);
        }
        List<Map<String, Object>> capped = cap(views, mcpProperties.getMaxListItems());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("ledgerId", ledgerId);
        putListMeta(result, "items", capped, views.size());
        return new ToolOutcome(result, capped.size());
    }

    // ==================== 出参组装 ====================

    /**
     * 列表硬上限 + 截断元数据（returnedCount/total/truncated）
     *
     * @param target     目标 map
     * @param key        列表字段名
     * @param cappedList 已截断列表
     * @param fullTotal  截断前完整条数
     */
    private void putListMeta(Map<String, Object> target, String key, List<?> cappedList, int fullTotal) {
        target.put(key, cappedList);
        target.put("returnedCount", cappedList.size());
        target.put("total", fullTotal);
        target.put("truncated", cappedList.size() < fullTotal);
    }

    /**
     * 单列表截断结果（独立包装时用）
     */
    private Map<String, Object> listResult(String key, List<?> cappedList, int fullTotal) {
        Map<String, Object> m = new LinkedHashMap<>();
        putListMeta(m, key, cappedList, fullTotal);
        return m;
    }

    /**
     * 截断列表（超出硬上限时取前 limit 项）
     */
    private <T> List<T> cap(List<T> list, int limit) {
        if (list == null || list.isEmpty()) {
            return new ArrayList<>();
        }
        return list.size() <= limit ? list : new ArrayList<>(list.subList(0, limit));
    }

    /**
     * 账单出参视图：备注默认不出站（read 作用域置空），仅输出必要业务字段
     */
    private Map<String, Object> toBillView(Bill bill, McpAuthResult auth) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", bill.getId());
        m.put("ledgerId", bill.getLedgerId());
        m.put("walletId", bill.getWalletId());
        m.put("fromWalletId", bill.getFromWalletId());
        m.put("categoryId", bill.getCategoryId());
        m.put("type", bill.getType());
        m.put("amount", bill.getAmount());
        m.put("billTime", bill.getBillTime());
        m.put("excludeFromStat", bill.getExcludeFromStat());
        m.put("excludeFromBudget", bill.getExcludeFromBudget());
        m.put("sourceType", bill.getSourceType());
        m.put("remark", auth.isRemarkAllowed() ? bill.getRemark() : null);
        return m;
    }

    /**
     * 账本出参视图：remark 同样默认不出站（read 作用域置空）
     */
    private ToolOutcome handlePreviewBillBatch(McpAuthResult auth, Map<String, Object> args) {
        requireBillPreviewScope(auth);
        Long batchId = reqLong(args, "batchId");
        int pageNo = reqInt(args, "pageNo", 1);
        int pageSize = reqInt(args, "pageSize", 20);
        if (pageSize < 1 || pageSize > 100) {
            throw new IllegalArgumentException("pageSize 必须在 1~100 之间");
        }
        Integer status = optInt(args, "status");
        if (status != null && (status < 0 || status > 2)) {
            throw new IllegalArgumentException("status 仅支持 0/1/2");
        }
        BillBatchVO vo = billBatchService.getBatch(batchId, pageNo, pageSize, status);
        requireLedgerAuthorized(auth, vo.getLedgerId());
        return new ToolOutcome(batchView(vo), vo.getRows() == null ? 0 : vo.getRows().size());
    }

    private ToolOutcome handlePrepareBillBatch(McpAuthResult auth, Map<String, Object> args) {
        requireBillPrepareScope(auth);
        // 保存建议属于草稿写：受读写总闸约束（新只读档根本进不到这里）
        if (!mcpWriteProperties.isEnabled()) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_WRITE_DISABLED);
        }
        Long batchId = reqLong(args, "batchId");
        Integer expectedVersion = reqInt(args, "expectedVersion", null);
        if (expectedVersion == null) {
            throw new IllegalArgumentException("缺少参数: expectedVersion");
        }
        BillBatchVO before = billBatchService.getBatch(batchId, 1, 1, null);
        requireLedgerAuthorized(auth, before.getLedgerId());
        Object raw = args == null ? null : args.get("mappings");
        if (!(raw instanceof List<?> list) || list.isEmpty()) {
            throw new IllegalArgumentException("mappings 必须是非空数组");
        }
        if (list.size() > 2000) {
            throw new IllegalArgumentException("mappings 不能超过 2000 行");
        }
        List<BillBatchPrepareBO.Mapping> mappings = new ArrayList<>();
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> map)) {
                throw new IllegalArgumentException("mappings 每项必须是对象");
            }
            BillBatchPrepareBO.Mapping mapping = new BillBatchPrepareBO.Mapping();
            mapping.setRowNo(toInt(map.get("rowNo"), "rowNo"));
            if (map.get("categoryId") != null) {
                mapping.setCategoryId(toLong(map.get("categoryId"), "categoryId"));
            }
            if (map.get("walletId") != null) {
                mapping.setWalletId(toLong(map.get("walletId"), "walletId"));
            }
            mappings.add(mapping);
        }
        BillBatchPrepareBO bo = new BillBatchPrepareBO();
        bo.setBatchId(batchId);
        bo.setExpectedVersion(expectedVersion);
        bo.setRequestKey(optStr(args, "requestKey"));
        bo.setMappings(mappings);
        BillBatchVO vo = billBatchService.prepare(bo);
        requireLedgerAuthorized(auth, vo.getLedgerId());
        return new ToolOutcome(batchView(vo), vo.getRows() == null ? 0 : vo.getRows().size());
    }

    private ToolOutcome handleReconcileBillBatchSources(McpAuthResult auth, Map<String, Object> args) {
        requireBillIngressReadScope(auth);
        Long ledgerId = reqLong(args, "ledgerId");
        Long batchId = reqLong(args, "batchId");
        requireLedgerAuthorized(auth, ledgerId);
        Object raw = args == null ? null : args.get("rowNos");
        if (!(raw instanceof List<?> list) || list.isEmpty()) {
            throw new IllegalArgumentException("rowNos 必须是非空数组");
        }
        if (list.size() > 2000) {
            throw new IllegalArgumentException("rowNos 不能超过 2000 行");
        }
        List<Integer> rowNos = new ArrayList<>();
        for (Object item : list) {
            rowNos.add(toInt(item, "rowNos"));
        }
        List<BillSourceReconcileVO> results = billBatchService.reconcileSources(ledgerId, batchId, rowNos);
        List<Map<String, Object>> items = new ArrayList<>();
        for (BillSourceReconcileVO row : results) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("rowNo", row.getRowNo());
            item.put("conclusion", row.getConclusion());
            item.put("reason", row.getReason());
            item.put("billId", row.getBillId() == null ? null : String.valueOf(row.getBillId()));
            items.add(item);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("ledgerId", String.valueOf(ledgerId));
        result.put("batchId", String.valueOf(batchId));
        result.put("items", items);
        result.put("returnedCount", items.size());
        return new ToolOutcome(result, items.size());
    }

    private ToolOutcome handleListBillBatches(McpAuthResult auth, Map<String, Object> args) {
        requireBillIngressReadScope(auth);
        Long ledgerId = reqLong(args, "ledgerId");
        requireLedgerAuthorized(auth, ledgerId);
        int pageNo = reqInt(args, "pageNo", 1);
        int pageSize = reqInt(args, "pageSize", 20);
        if (pageNo < 1) {
            throw new IllegalArgumentException("pageNo 最小值为 1");
        }
        if (pageSize < 1 || pageSize > 100) {
            throw new IllegalArgumentException("pageSize 必须在 1~100 之间");
        }
        Integer status = optInt(args, "status");
        if (status != null && status != 0 && status != 1) {
            throw new IllegalArgumentException("status 仅支持 0(草稿)/1(已提交)");
        }
        PageParam pageParam = new PageParam();
        pageParam.setPageNo(pageNo);
        pageParam.setPageSize(pageSize);
        PageResult<BillBatchSummaryVO> page = billBatchService.listBatches(ledgerId, pageParam, status);
        List<Map<String, Object>> items = new ArrayList<>();
        if (page.getList() != null) {
            for (BillBatchSummaryVO batch : page.getList()) {
                Map<String, Object> m = new LinkedHashMap<>();
                // 所有 Long ID 保持字符串，避免超过 2^53 的批次/账本编号在客户端丢精度
                m.put("batchId", String.valueOf(batch.getId()));
                m.put("ledgerId", String.valueOf(batch.getLedgerId()));
                m.put("sourceType", batch.getSourceType());
                m.put("sourceAccountAlias", batch.getSourceAccountAlias());
                m.put("status", batch.getStatus());
                m.put("version", batch.getVersion());
                m.put("contentHash", batch.getContentHash());
                m.put("totalRows", batch.getTotalRows());
                m.put("readyRows", batch.getReadyRows());
                m.put("pendingRows", batch.getPendingRows());
                m.put("excludedRows", batch.getExcludedRows());
                m.put("expiresTime", batch.getExpiresTime());
                m.put("submittedTime", batch.getSubmittedTime());
                m.put("createTime", batch.getCreateTime());
                items.add(m);
            }
        }
        long total = page.getTotal() == null ? 0 : page.getTotal();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("ledgerId", String.valueOf(ledgerId));
        result.put("pageNo", pageNo);
        result.put("pageSize", pageSize);
        result.put("total", total);
        result.put("items", items);
        result.put("returnedCount", items.size());
        result.put("truncated", (long) pageNo * pageSize < total);
        return new ToolOutcome(result, items.size());
    }

    private ToolOutcome handleCommitBillBatch(McpAuthResult auth, Map<String, Object> args) {
        // 执行时再次服务端校验（不只依赖 tools/list 注册隐藏）
        requireBillCommitScope(auth);
        Long batchId = reqLong(args, "batchId");
        Integer expectedVersion = reqInt(args, "expectedVersion", null);
        if (expectedVersion == null) {
            throw new IllegalArgumentException("缺少参数: expectedVersion");
        }
        String contentHash = reqStr(args, "contentHash");
        if (contentHash == null || contentHash.trim().isEmpty()) {
            throw new IllegalArgumentException("缺少参数: contentHash");
        }
        BillBatchConfirmBO bo = new BillBatchConfirmBO();
        bo.setBatchId(batchId);
        bo.setExpectedVersion(expectedVersion);
        bo.setContentHash(contentHash.trim());
        BillBatchVO vo = mcpBillCommitService.commit(auth.getTokenId(), bo);
        // 最小稳定回执：不返回来源行/历史明细，仅批次状态与既有回执
        Map<String, Object> receipt = new LinkedHashMap<>();
        receipt.put("batchId", vo.getId());
        receipt.put("status", vo.getStatus());
        receipt.put("version", vo.getVersion());
        receipt.put("submittedTime", vo.getSubmittedTime());
        receipt.put("receipt", vo.getReceipt());
        return new ToolOutcome(receipt, 1);
    }

    private ToolOutcome handleApplyBillImport(McpAuthResult auth, Map<String, Object> args) {
        requireBillApplyScope(auth);
        Long batchId = reqLong(args, "batchId");
        Integer expectedVersion = reqInt(args, "expectedVersion", null);
        if (expectedVersion == null) {
            throw new IllegalArgumentException("缺少参数: expectedVersion");
        }
        String contentHash = reqStr(args, "contentHash");
        if (contentHash.trim().isEmpty()) {
            throw new IllegalArgumentException("缺少参数: contentHash");
        }
        String requestKey = reqStr(args, "requestKey");
        if (requestKey.trim().isEmpty()) {
            throw new IllegalArgumentException("缺少参数: requestKey");
        }
        Object raw = args == null ? null : args.get("rows");
        if (!(raw instanceof List<?> list) || list.isEmpty()) {
            throw new IllegalArgumentException("rows 必须是非空数组");
        }
        if (list.size() > 2000) {
            throw new IllegalArgumentException("rows 不能超过 2000 行");
        }
        List<BillBatchApplyBO.Item> items = new ArrayList<>();
        for (Object value : list) {
            if (!(value instanceof Map<?, ?> map)) {
                throw new IllegalArgumentException("rows 每项必须是对象");
            }
            BillBatchApplyBO.Item item = new BillBatchApplyBO.Item();
            item.setRowNo(toInt(map.get("rowNo"), "rowNo"));
            if (map.get("categoryId") != null) {
                item.setCategoryId(toLong(map.get("categoryId"), "categoryId"));
            }
            if (map.get("walletId") != null) {
                item.setWalletId(toLong(map.get("walletId"), "walletId"));
            }
            if (map.get("exception") != null) {
                String exception = String.valueOf(map.get("exception")).trim().toUpperCase(java.util.Locale.ROOT);
                if (!"CASH_REWARD".equals(exception) && !"SUBSCRIPTION".equals(exception)) {
                    throw new IllegalArgumentException("exception 仅支持 CASH_REWARD / SUBSCRIPTION");
                }
                item.setException(exception);
            }
            items.add(item);
        }
        BillBatchApplyBO bo = new BillBatchApplyBO();
        bo.setBatchId(batchId);
        bo.setExpectedVersion(expectedVersion);
        bo.setContentHash(contentHash.trim());
        bo.setRequestKey(requestKey.trim());
        bo.setRows(items);
        Object rawExternal = args == null ? null : args.get("externalExpenseRows");
        if (rawExternal != null) {
            if (!(rawExternal instanceof List<?> extList) || extList.isEmpty() || extList.size() > 2000) {
                throw new IllegalArgumentException("externalExpenseRows 必须是非空数组且不超过 2000 行");
            }
            List<BillBatchApplyBO.Item> extItems = new ArrayList<>();
            for (Object value : extList) {
                if (!(value instanceof Map<?, ?> map)) {
                    throw new IllegalArgumentException("externalExpenseRows 每项必须是对象");
                }
                if (map.get("categoryId") == null || map.get("walletId") == null) {
                    throw new IllegalArgumentException("externalExpenseRows 每项必须显式提供 categoryId/walletId");
                }
                BillBatchApplyBO.Item item = new BillBatchApplyBO.Item();
                item.setRowNo(toInt(map.get("rowNo"), "rowNo"));
                item.setCategoryId(toLong(map.get("categoryId"), "categoryId"));
                item.setWalletId(toLong(map.get("walletId"), "walletId"));
                extItems.add(item);
            }
            bo.setExternalExpenseRows(extItems);
        }
        Object rawWallets = args == null ? null : args.get("confirmedWalletRows");
        if (rawWallets != null) {
            if (!(rawWallets instanceof List<?> walletList) || walletList.isEmpty() || walletList.size() > 2000) {
                throw new IllegalArgumentException("confirmedWalletRows 必须是非空数组且不超过 2000 行");
            }
            List<BillBatchApplyBO.Item> walletItems = new ArrayList<>();
            for (Object value : walletList) {
                if (!(value instanceof Map<?, ?> map)) {
                    throw new IllegalArgumentException("confirmedWalletRows 每项必须是对象");
                }
                if (map.get("categoryId") == null || map.get("walletId") == null) {
                    throw new IllegalArgumentException("confirmedWalletRows 每项必须显式提供 categoryId/walletId");
                }
                BillBatchApplyBO.Item item = new BillBatchApplyBO.Item();
                item.setRowNo(toInt(map.get("rowNo"), "rowNo"));
                item.setCategoryId(toLong(map.get("categoryId"), "categoryId"));
                item.setWalletId(toLong(map.get("walletId"), "walletId"));
                walletItems.add(item);
            }
            bo.setConfirmedWalletRows(walletItems);
        }
        BillBatchApplyVO vo = mcpBillApplyService.apply(auth.getTokenId(), bo);
        return new ToolOutcome(applyView(vo), vo.getRows() == null ? 0 : vo.getRows().size());
    }

    private ToolOutcome handleGetBillImportReceipt(McpAuthResult auth, Map<String, Object> args) {
        requireBillApplyReceiptScope(auth);
        if (!billBatchProperties.isEnabled() || !billBatchProperties.isFastApplyEnabled()) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_FAST_APPLY_DISABLED);
        }
        Long batchId = reqLong(args, "batchId");
        String requestKey = optStr(args, "requestKey");
        BillBatchApplyVO vo = mcpBillApplyService.receipt(auth.getTokenId(), batchId, requestKey);
        return new ToolOutcome(applyView(vo), 1);
    }

    private ToolOutcome handleSubmitStructuredBills(McpAuthResult auth, Map<String, Object> args) {
        requireStructuredScope(auth);
        Long ledgerId = reqLong(args, "ledgerId");
        requireLedgerAuthorized(auth, ledgerId);
        String requestKey = reqStr(args, "requestKey").trim();
        if (requestKey.isEmpty() || requestKey.length() > 64) {
            throw new IllegalArgumentException("requestKey 必须为 1~64 个字符");
        }
        String sourcePlatform = reqStr(args, "sourcePlatform");
        String sourceAccountRef = reqStr(args, "sourceAccountRef");
        Object raw = args == null ? null : args.get("rows");
        if (!(raw instanceof List<?> list) || list.isEmpty()) {
            throw new IllegalArgumentException("rows 必须是非空数组");
        }
        if (list.size() > 200) {
            throw new IllegalArgumentException("rows 不能超过 200 行（本地整理小批上限）");
        }
        List<StructuredBillSubmitBO.Item> items = new ArrayList<>();
        for (Object value : list) {
            if (!(value instanceof Map<?, ?> map)) {
                throw new IllegalArgumentException("rows 每项必须是对象");
            }
            StructuredBillSubmitBO.Item item = new StructuredBillSubmitBO.Item();
            item.setOccurredAt(parseTime(itemString(map, "occurredAt"), "rows.occurredAt"));
            item.setAmount(itemAmount(map.get("amount")));
            item.setDirection(itemDirection(itemString(map, "direction")));
            item.setCurrency(itemString(map, "currency"));
            item.setCategoryId(itemLong(map, "categoryId"));
            item.setWalletId(itemLong(map, "walletId"));
            item.setSourceRef(itemString(map, "sourceRef"));
            Object remark = map.get("remark");
            item.setRemark(remark == null ? null : String.valueOf(remark));
            items.add(item);
        }
        StructuredBillSubmitBO bo = new StructuredBillSubmitBO();
        bo.setLedgerId(ledgerId);
        bo.setRequestKey(requestKey);
        bo.setSourcePlatform(sourcePlatform);
        bo.setSourceAccountRef(sourceAccountRef);
        bo.setRows(items);
        BillBatchApplyVO vo = mcpBillStructuredService.submit(auth.getTokenId(), bo);
        return new ToolOutcome(applyView(vo), vo.getRows() == null ? 1 : vo.getRows().size());
    }

    private ToolOutcome handleGetStructuredBillReceipt(McpAuthResult auth, Map<String, Object> args) {
        requireStructuredReceiptScope(auth);
        Long ledgerId = reqLong(args, "ledgerId");
        requireLedgerAuthorized(auth, ledgerId);
        String requestKey = reqStr(args, "requestKey");
        BillBatchApplyVO vo = mcpBillStructuredService.receipt(auth.getTokenId(), ledgerId, requestKey);
        return new ToolOutcome(applyView(vo), vo.getRows() == null ? 1 : vo.getRows().size());
    }

    private ToolOutcome handleCommitApprovedBillEntries(McpAuthResult auth, Map<String, Object> args) {
        if (!auth.isTwoTierWriteScope()) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_SCOPE_FORBIDDEN);
        }
        String operation = reqStr(args, "operation").trim().toLowerCase(java.util.Locale.ROOT);
        String manifestSha256 = reqStr(args, "manifestSha256").trim();
        if (!"submit".equals(operation) && !"receipt".equals(operation)) {
            throw new IllegalArgumentException("operation 仅支持 submit / receipt");
        }
        if (manifestSha256.isEmpty()) {
            throw new IllegalArgumentException("缺少参数: manifestSha256");
        }
        BillBatchApplyVO vo = "submit".equals(operation)
                ? mcpRestrictedCommitService.submit(auth.getTokenId(), manifestSha256)
                : mcpRestrictedCommitService.receipt(auth.getTokenId(), manifestSha256);
        return new ToolOutcome(restrictedCommitView(vo), vo.getRows() == null ? 1 : vo.getRows().size());
    }

    /**
     * 受限补录出站视图：不返回清单摘要、requestKey、contentHash、来源标识或完整备注。
     */
    private Map<String, Object> restrictedCommitView(BillBatchApplyVO vo) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("batchId", vo.getBatchId() == null ? null : String.valueOf(vo.getBatchId()));
        m.put("ledgerId", vo.getLedgerId() == null ? null : String.valueOf(vo.getLedgerId()));
        m.put("status", vo.getStatus());
        m.put("version", vo.getVersion());
        m.put("closed", vo.getClosed());
        m.put("submittedCount", vo.getSubmittedCount());
        m.put("incomeAmount", vo.getIncomeAmount() == null ? "0.00" : vo.getIncomeAmount().toPlainString());
        m.put("expenseAmount", vo.getExpenseAmount() == null ? "0.00" : vo.getExpenseAmount().toPlainString());
        m.put("currency", "CNY");
        m.put("submittedTime", vo.getSubmittedTime());
        List<Map<String, Object>> rows = new ArrayList<>();
        int written = 0;
        int alreadyCommitted = 0;
        int excluded = 0;
        int notEligible = 0;
        int rejected = 0;
        if (vo.getRows() != null) {
            for (BillBatchApplyVO.RowResult row : vo.getRows()) {
                Map<String, Object> rm = new LinkedHashMap<>();
                rm.put("rowNo", row.getRowNo());
                rm.put("result", row.getResult());
                rm.put("reasonCode", row.getReasonCode());
                rm.put("reasonText", row.getReasonText());
                rm.put("billId", row.getBillId() == null ? null : String.valueOf(row.getBillId()));
                rows.add(rm);
                switch (row.getResult() == null ? "" : row.getResult()) {
                    case "WRITTEN" -> written++;
                    case "ALREADY_COMMITTED" -> alreadyCommitted++;
                    case "EXCLUDED" -> excluded++;
                    case "NOT_ELIGIBLE" -> notEligible++;
                    default -> rejected++;
                }
            }
        }
        Map<String, Object> counts = new LinkedHashMap<>();
        counts.put("written", written);
        counts.put("alreadyCommitted", alreadyCommitted);
        counts.put("excluded", excluded);
        counts.put("notEligible", notEligible);
        counts.put("rejected", rejected);
        m.put("counts", counts);
        m.put("rows", rows);
        m.put("returnedCount", rows.size());
        return m;
    }

    private String itemString(Map<?, ?> map, String key) {
        Object value = map.get(key);
        if (value == null || String.valueOf(value).trim().isEmpty()) {
            throw new IllegalArgumentException("缺少参数: rows." + key);
        }
        return String.valueOf(value);
    }

    private Long itemLong(Map<?, ?> map, String key) {
        Object value = map.get(key);
        if (value == null) {
            throw new IllegalArgumentException("缺少参数: rows." + key);
        }
        return toLong(value, "rows." + key);
    }

    private BigDecimal itemAmount(Object value) {
        if (value == null) {
            throw new IllegalArgumentException("缺少参数: rows.amount");
        }
        String text = String.valueOf(value).trim();
        if (!text.matches("(0|[1-9]\\d{0,12})(\\.\\d{1,2})?")) {
            throw new IllegalArgumentException("rows.amount 必须为正数且最多 2 位小数（不接受符号/科学计数法）");
        }
        BigDecimal amount = new BigDecimal(text);
        if (amount.signum() <= 0) {
            throw new IllegalArgumentException("rows.amount 必须为正数");
        }
        return amount;
    }

    private Integer itemDirection(String value) {
        String text = value == null ? "" : value.trim().toLowerCase(java.util.Locale.ROOT);
        if ("income".equals(text)) {
            return 2;
        }
        if ("expense".equals(text)) {
            return 1;
        }
        throw new IllegalArgumentException("rows.direction 仅支持 income(收入)/expense(支出)；"
                + "退款/划转/借贷/理财等非普通行请勿提交");
    }

    /**
     * 精确选集结果视图：金额以 BigDecimal 字符串出站，按去向程序统计，不返回来源行/完整备注。
     */
    private Map<String, Object> applyView(BillBatchApplyVO vo) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("batchId", String.valueOf(vo.getBatchId()));
        m.put("ledgerId", String.valueOf(vo.getLedgerId()));
        m.put("status", vo.getStatus());
        m.put("version", vo.getVersion());
        m.put("contentHash", vo.getContentHash());
        m.put("requestKey", vo.getRequestKey());
        m.put("closed", vo.getClosed());
        m.put("submittedCount", vo.getSubmittedCount());
        m.put("incomeAmount", vo.getIncomeAmount() == null ? "0.00" : vo.getIncomeAmount().toPlainString());
        m.put("expenseAmount", vo.getExpenseAmount() == null ? "0.00" : vo.getExpenseAmount().toPlainString());
        m.put("currency", "CNY");
        m.put("submittedTime", vo.getSubmittedTime());
        List<Map<String, Object>> rows = new ArrayList<>();
        int written = 0;
        int alreadyCommitted = 0;
        int excluded = 0;
        int notEligible = 0;
        int rejected = 0;
        if (vo.getRows() != null) {
            for (BillBatchApplyVO.RowResult row : vo.getRows()) {
                Map<String, Object> rm = new LinkedHashMap<>();
                rm.put("rowNo", row.getRowNo());
                rm.put("result", row.getResult());
                rm.put("reasonCode", row.getReasonCode());
                rm.put("reasonText", row.getReasonText());
                rm.put("billId", row.getBillId() == null ? null : String.valueOf(row.getBillId()));
                rows.add(rm);
                switch (row.getResult() == null ? "" : row.getResult()) {
                    case "WRITTEN" -> written++;
                    case "ALREADY_COMMITTED" -> alreadyCommitted++;
                    case "EXCLUDED" -> excluded++;
                    case "NOT_ELIGIBLE" -> notEligible++;
                    default -> rejected++;
                }
            }
        }
        Map<String, Object> counts = new LinkedHashMap<>();
        counts.put("written", written);
        counts.put("alreadyCommitted", alreadyCommitted);
        counts.put("excluded", excluded);
        counts.put("notEligible", notEligible);
        counts.put("rejected", rejected);
        m.put("counts", counts);
        m.put("rows", rows);
        m.put("returnedCount", rows.size());
        return m;
    }

    private void requireBillPreviewScope(McpAuthResult auth) {
        if (!auth.isBillPreviewAllowed()) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_SCOPE_FORBIDDEN);
        }
    }

    private void requireBillPrepareScope(McpAuthResult auth) {
        if (!auth.isBillPrepareAllowed()) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_SCOPE_FORBIDDEN);
        }
    }

    private void requireBillCommitScope(McpAuthResult auth) {
        if (!auth.isBillCommitAllowed()) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_SCOPE_FORBIDDEN);
        }
    }

    private void requireBillApplyScope(McpAuthResult auth) {
        if (!auth.isBillApplyExecAllowed()) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_SCOPE_FORBIDDEN);
        }
    }

    private void requireBillApplyReceiptScope(McpAuthResult auth) {
        if (!auth.isBillApplyExecAllowed()) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_SCOPE_FORBIDDEN);
        }
    }

    private void requireBillIngressReadScope(McpAuthResult auth) {
        if (!auth.isBillIngressReadAllowed()) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_SCOPE_FORBIDDEN);
        }
    }

    private void requireStructuredScope(McpAuthResult auth) {
        if (!auth.isStructuredSubmitExecAllowed()) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_SCOPE_FORBIDDEN);
        }
    }

    private void requireStructuredReceiptScope(McpAuthResult auth) {
        if (!auth.isStructuredSubmitExecAllowed()) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_SCOPE_FORBIDDEN);
        }
    }

    private void requireReadScope(McpAuthResult auth) {
        if (!auth.isReadAllowed()) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_SCOPE_FORBIDDEN);
        }
    }

    private Map<String, Object> batchView(BillBatchVO vo) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("batchId", vo.getId());
        m.put("ledgerId", vo.getLedgerId());
        m.put("sourceType", vo.getSourceType());
        m.put("sourceAccountAlias", vo.getSourceAccountAlias());
        m.put("status", vo.getStatus());
        m.put("version", vo.getVersion());
        m.put("contentHash", vo.getContentHash());
        m.put("totalRows", vo.getTotalRows());
        m.put("readyRows", vo.getReadyRows());
        m.put("pendingRows", vo.getPendingRows());
        m.put("excludedRows", vo.getExcludedRows());
        m.put("incomeAmount", vo.getIncomeAmount());
        m.put("expenseAmount", vo.getExpenseAmount());
        m.put("unknownAmount", vo.getUnknownAmount());
        m.put("expiresTime", vo.getExpiresTime());
        m.put("submittedTime", vo.getSubmittedTime());
        m.put("receipt", vo.getReceipt());
        List<Map<String, Object>> rows = new ArrayList<>();
        if (vo.getRows() != null) {
            for (BillBatchRowVO row : vo.getRows()) {
                Map<String, Object> rm = new LinkedHashMap<>();
                rm.put("rowId", row.getId());
                rm.put("rowNo", row.getRowNo());
                rm.put("occurredAt", row.getOccurredAt());
                rm.put("direction", row.getDirection());
                rm.put("amount", row.getAmount());
                rm.put("summary", row.getSummary());
                rm.put("status", row.getStatus());
                rm.put("reasonCode", row.getReasonCode());
                rm.put("reasonText", row.getReasonText());
                rm.put("categoryId", row.getCategoryId());
                rm.put("walletId", row.getWalletId());
                rm.put("manualEdited", row.getManualEdited());
                rm.put("billId", row.getBillId());
                rm.put("warningText", row.getWarningText());
                rows.add(rm);
            }
        }
        m.put("rows", rows);
        m.put("returnedCount", rows.size());
        return m;
    }

    private Map<String, Object> toLedgerView(Ledger ledger, McpAuthResult auth) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", ledger.getId());
        m.put("name", ledger.getName());
        m.put("status", ledger.getStatus());
        m.put("sort", ledger.getSort());
        m.put("remark", auth.isRemarkAllowed() ? ledger.getRemark() : null);
        return m;
    }

    /**
     * 愿望出参视图：remark 默认不出站（read 作用域置空）
     */
    private Map<String, Object> toWishlistView(WishlistVO vo, McpAuthResult auth) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", vo.getId());
        m.put("ledgerId", vo.getLedgerId());
        m.put("name", vo.getName());
        m.put("targetAmount", vo.getTargetAmount());
        m.put("savedAmount", vo.getSavedAmount());
        m.put("deadline", vo.getDeadline());
        m.put("status", vo.getStatus());
        m.put("ratio", vo.getRatio());
        m.put("remainAmount", vo.getRemainAmount());
        m.put("completed", vo.getCompleted());
        m.put("createTime", vo.getCreateTime());
        m.put("remark", auth.isRemarkAllowed() ? vo.getRemark() : null);
        return m;
    }

    // ==================== 参数解析与校验 ====================

    private void requireLedgerAuthorized(McpAuthResult auth, Long ledgerId) {
        if (!auth.isLedgerAuthorized(ledgerId)) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_LEDGER_FORBIDDEN);
        }
    }

    /**
     * 校验统计时间范围：非空、开始早于结束、跨度≤366 天（左闭右开，end 不计入）
     */
    private void validateRange(LocalDateTime start, LocalDateTime end) {
        if (start == null || end == null) {
            throw new IllegalArgumentException("统计开始/结束时间不能为空");
        }
        if (!end.isAfter(start)) {
            throw new IllegalArgumentException("统计结束时间必须晚于开始时间");
        }
        long days = ChronoUnit.DAYS.between(start.toLocalDate(), end.toLocalDate());
        if (days > MAX_STAT_SPAN_DAYS) {
            throw new IllegalArgumentException("统计时间跨度不能超过 " + MAX_STAT_SPAN_DAYS + " 天");
        }
    }

    /**
     * 严格整数解析：拒绝小数（Double/Float/BigDecimal 含小数部分）与溢出（超出 long 范围）
     */
    private long toLong(Object v, String key) {
        if (v instanceof Number n) {
            if (n instanceof Double || n instanceof Float || n instanceof BigDecimal) {
                BigDecimal bd = new BigDecimal(n.toString());
                if (bd.stripTrailingZeros().scale() > 0) {
                    throw new IllegalArgumentException("参数 " + key + " 必须为整数（不能是小数）");
                }
                try {
                    return bd.longValueExact();
                } catch (ArithmeticException e) {
                    throw new IllegalArgumentException("参数 " + key + " 超出整数范围");
                }
            }
            if (n instanceof java.math.BigInteger bi) {
                try {
                    return bi.longValueExact();
                } catch (ArithmeticException e) {
                    throw new IllegalArgumentException("参数 " + key + " 超出整数范围");
                }
            }
            // Integer/Long/Short/Byte 均为整型，longValue 精确
            return n.longValue();
        }
        if (v instanceof String s) {
            try {
                return Long.parseLong(s.trim());
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("参数 " + key + " 必须为整数");
            }
        }
        throw new IllegalArgumentException("参数 " + key + " 必须为整数");
    }

    private int toInt(Object v, String key) {
        long l = toLong(v, key);
        if (l < Integer.MIN_VALUE || l > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("参数 " + key + " 超出整数范围");
        }
        return (int) l;
    }

    /**
     * 仅当目标批次是一次性许可派生草稿时，才把例外选择交给服务层复核；其余非例外 scope 保持原拒绝。
     */
    private boolean isPermitDerivedBatchArg(Map<String, Object> args) {
        try {
            Long batchId = reqLong(args, "batchId");
            return batchId != null && billBatchService.isPermitDerivedBatch(batchId);
        } catch (RuntimeException e) {
            return false;
        }
    }

    private Long reqLong(Map<String, Object> args, String key) {        Object v = args == null ? null : args.get(key);
        if (v == null) {
            throw new IllegalArgumentException("缺少参数: " + key);
        }
        return toLong(v, key);
    }

    private String reqStr(Map<String, Object> args, String key) {
        Object v = args == null ? null : args.get(key);
        if (v == null) {
            throw new IllegalArgumentException("缺少参数: " + key);
        }
        return String.valueOf(v);
    }

    private Integer reqInt(Map<String, Object> args, String key, Integer defaultValue) {
        Object v = args == null ? null : args.get(key);
        if (v == null) {
            return defaultValue;
        }
        return toInt(v, key);
    }

    private Integer optInt(Map<String, Object> args, String key) {
        Object v = args == null ? null : args.get(key);
        if (v == null) {
            return null;
        }
        return toInt(v, key);
    }

    private String optStr(Map<String, Object> args, String key) {
        Object v = args == null ? null : args.get(key);
        if (v == null) {
            return null;
        }
        return String.valueOf(v);
    }

    private LocalDateTime optTime(Map<String, Object> args, String key) {
        String s = optStr(args, key);
        if (s == null || s.isEmpty()) {
            return null;
        }
        return parseTime(s, key);
    }

    private LocalDateTime reqTime(Map<String, Object> args, String key) {
        String s = optStr(args, key);
        if (s == null || s.isEmpty()) {
            throw new IllegalArgumentException("缺少参数: " + key);
        }
        return parseTime(s, key);
    }

    private LocalDateTime parseTime(String s, String key) {
        try {
            return LocalDateTime.parse(s.trim(), DATE_TIME_FORMATTER);
        } catch (DateTimeParseException e1) {
            try {
                return LocalDateTime.parse(s.trim(), DATE_TIME_T_FORMATTER);
            } catch (DateTimeParseException e2) {
                throw new IllegalArgumentException("参数 " + key + " 时间格式不合法（期望 yyyy-MM-dd HH:mm:ss）");
            }
        }
    }

    // ==================== JSON Schema / 结果 ====================

    /**
     * 组装 JSON Schema 对象（additionalProperties=false 声明不接受额外参数；是否被 SDK 强制校验见集成测试，
     * 文档不夸大：若 SDK 不校验，则未知参数由处理器读取白名单字段时自然忽略）
     */
    private Map<String, Object> schema(Map<String, Object> properties, List<String> required) {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", properties);
        schema.put("additionalProperties", false);
        if (required != null && !required.isEmpty()) {
            schema.put("required", required);
        }
        return schema;
    }

    private Map<String, Object> intProp(String desc) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", "integer");
        m.put("description", desc);
        return m;
    }

    /**
     * 长整型 ID 参数声明：JSON Schema 同时允许十进制字符串与整数（字符串优先），
     * 避免客户端把超过 2^53-1 的 ID 当 JS Number 传递时丢失精度；
     * 服务端统一走 {@link #toLong(Object, String)} 严格解析，旧整数入参保持兼容
     */
    private Map<String, Object> longIdProp(String desc) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", List.of("string", "integer"));
        m.put("description", desc + "；推荐用十进制字符串传递，超过 9007199254740991（2^53-1）"
                + " 的 ID 用 JSON number 会丢失精度，必须传字符串");
        return m;
    }

    private Map<String, Object> strProp(String desc) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", "string");
        m.put("description", desc);
        return m;
    }

    private Map<String, Object> arrayProp(String desc, Map<String, Object> itemSchema) {
        return arrayProp(desc, itemSchema, 2000);
    }

    private Map<String, Object> arrayProp(String desc, Map<String, Object> itemSchema, int maxItems) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", "array");
        m.put("description", desc);
        m.put("items", itemSchema);
        m.put("maxItems", maxItems);
        return m;
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException("JSON 序列化失败", e);
        }
    }

    private CallToolResult ok(Object data) {
        return new CallToolResult(List.of(new McpSchema.TextContent(writeJson(data))), false);
    }

    private CallToolResult error(String message) {
        return new CallToolResult(List.of(new McpSchema.TextContent(message)), true);
    }

}
