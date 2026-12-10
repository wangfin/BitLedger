package com.bitledger.mcp;

import com.bitledger.config.McpAuthFilter;
import com.bitledger.config.BillBatchProperties;
import com.bitledger.config.McpProperties;
import com.bitledger.config.McpRequestContext;
import com.bitledger.config.McpServerConfig;
import com.bitledger.config.McpWriteProperties;
import com.bitledger.pojo.Category;
import com.bitledger.pojo.Ledger;
import com.bitledger.pojo.bo.StatsQueryBO;
import com.bitledger.pojo.vo.BillBatchRowVO;
import com.bitledger.pojo.vo.BillBatchApplyVO;
import com.bitledger.pojo.vo.BillBatchSummaryVO;
import com.bitledger.pojo.vo.BillBatchVO;
import com.bitledger.pojo.vo.BillSourceReconcileVO;
import com.bitledger.pojo.vo.StatsCategorySummaryVO;
import com.bitledger.pojo.vo.StatsSummaryVO;
import com.bitledger.pojo.vo.StatsTrendVO;
import com.bitledger.service.BillBatchService;
import com.bitledger.service.LedgerService;
import com.bitledger.service.McpAuthResult;
import com.bitledger.service.McpTokenService;
import com.bitledger.service.StatsService;
import com.bitledger.service.impl.McpBillCommitService;
import com.bitledger.service.impl.McpBillApplyService;
import com.bitledger.service.impl.McpQuotaService;
import com.bitledger.utils.PageResult;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.transport.HttpServletStatelessServerTransport;
import io.modelcontextprotocol.spec.McpSchema;
import org.apache.catalina.Context;
import org.apache.catalina.Wrapper;
import org.apache.catalina.startup.Tomcat;
import org.apache.tomcat.util.descriptor.web.FilterDef;
import org.apache.tomcat.util.descriptor.web.FilterMap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * MCP stateless 只读 Server 集成测试（本地协议层联调，不连数据库）
 * <p>验证：官方 MCP Java SDK 0.12.1 stateless Streamable HTTP（无会话）在项目依赖集
 * （Java 17 + reactor 3.6.11 + jackson 2.17）下可真实运行；以及授权边界（未授权账本/缺 Token/撤销复核）、
 * 备注不出站、严格整数解析、窗口限流、累计行数配额、列表截断元数据、GET=405、跨 Token 独立。
 * <p>业务 Service 全部 Mockito mock（与项目既有单测一致，不启动 Spring 容器、不连库）。
 */
@Timeout(60)
class McpServerSdkCompatibilityTest {

    private static final String ENDPOINT = "/mcp";
    private static final String VALID_TOKEN = "valid-token";
    private static final String REMARK_TOKEN = "remark-token";
    private static final String DRAFT_TOKEN = "draft-token";
    private static final String IMPORT_TOKEN = "import-token";
    private static final String APPLY_TOKEN = "apply-token";
    private static final String APPLY_EXCEPTION_TOKEN = "apply-exception-token";
    /** 两档精简：新只读档与新读写档（权限矩阵与总闸回归） */
    private static final String READ_V2_TOKEN = "read-v2-token";
    private static final String WRITE_TOKEN = "write-token";
    private static final String BIG_LEDGER_TOKEN = "big-ledger-token";
    /** 2^53+1：超出 JS 安全整数，JSON number 会被客户端舍入为 2^53，必须用十进制字符串传递 */
    private static final long BIG_LEDGER_ID = 9007199254740993L;

    private Tomcat tomcat;
    private McpSyncClient client;
    private McpTokenService tokenService;
    private McpQuotaService quotaService;
    private McpTools tools;
    private BillBatchProperties billBatchPropertiesRef;
    private McpWriteProperties mcpWritePropertiesRef;
    private int port;

    @BeforeEach
    void setUp() throws Exception {
        // ---- 业务 Service Mock（不连库）----
        LedgerService ledgerService = mock(LedgerService.class);
        Ledger ledger = new Ledger();
        ledger.setId(1L);
        ledger.setUserId(1L);
        ledger.setName("测试账本");
        ledger.setStatus(0);
        ledger.setRemark("账本备注");
        when(ledgerService.getLedgerList()).thenReturn(List.of(ledger));

        com.bitledger.service.CategoryService categoryService = mock(com.bitledger.service.CategoryService.class);
        List<Category> manyCategories = new ArrayList<>();
        for (int i = 1; i <= 600; i++) {
            Category c = new Category();
            c.setId((long) i);
            c.setLedgerId(1L);
            c.setParentId(0L);
            c.setName("分类" + i);
            c.setType(1);
            c.setSort(i);
            c.setStatus(0);
            manyCategories.add(c);
        }
        when(categoryService.getCategoryList(1L)).thenReturn(manyCategories);

        // ---- 配置（默认高限值，单测内按需换低值）+ 真实 McpTools + 真实配额服务 ----
        McpProperties mcpProperties = new McpProperties();
        mcpProperties.setEnabled(true);
        mcpProperties.setEndpointPath(ENDPOINT);
        BillBatchProperties billBatchProperties = new BillBatchProperties();
        billBatchProperties.setEnabled(true);
        billBatchProperties.setAutonomousEnabled(true);
        billBatchProperties.setIngressEnabled(true);
        billBatchProperties.setFastApplyEnabled(true);
        billBatchProperties.setUnknownTypeExceptionEnabled(true);
        billBatchProperties.setStructuredEnabled(true);
        billBatchPropertiesRef = billBatchProperties;
        McpWriteProperties mcpWriteProperties = new McpWriteProperties();
        mcpWriteProperties.setEnabled(true);
        mcpWritePropertiesRef = mcpWriteProperties;
        mcpProperties.setPageSizeMax(50);
        mcpProperties.setRequestRatePerMinute(100);
        mcpProperties.setMaxDailyRows(10_000);
        mcpProperties.setMaxListItems(500);
        mcpProperties.setMaxPageNo(100);
        quotaService = new McpQuotaService(mcpProperties);

        tools = new McpTools();
        tokenService = mock(McpTokenService.class);
        when(tokenService.validateToken(VALID_TOKEN))
                .thenReturn(new McpAuthResult(9L, 1L, "tester", Set.of(1L), McpAuthResult.SCOPE_READ));
        when(tokenService.validateToken(REMARK_TOKEN))
                .thenReturn(new McpAuthResult(10L, 1L, "tester", Set.of(1L), McpAuthResult.SCOPE_READ_WITH_REMARK));
        when(tokenService.revalidateToken(9L))
                .thenReturn(new McpAuthResult(9L, 1L, "tester", Set.of(1L), McpAuthResult.SCOPE_READ));
        when(tokenService.revalidateToken(10L))
                .thenReturn(new McpAuthResult(10L, 1L, "tester", Set.of(1L), McpAuthResult.SCOPE_READ_WITH_REMARK));
        when(tokenService.validateToken(DRAFT_TOKEN))
                .thenReturn(new McpAuthResult(11L, 1L, "tester", Set.of(1L), McpAuthResult.SCOPE_BILL_DRAFT));
        when(tokenService.revalidateToken(11L))
                .thenReturn(new McpAuthResult(11L, 1L, "tester", Set.of(1L), McpAuthResult.SCOPE_BILL_DRAFT));
        when(tokenService.validateToken(IMPORT_TOKEN))
                .thenReturn(new McpAuthResult(12L, 1L, "tester", Set.of(1L), McpAuthResult.SCOPE_BILL_IMPORT));
        when(tokenService.revalidateToken(12L))
                .thenReturn(new McpAuthResult(12L, 1L, "tester", Set.of(1L), McpAuthResult.SCOPE_BILL_IMPORT));
        when(tokenService.validateToken(APPLY_TOKEN))
                .thenReturn(new McpAuthResult(13L, 1L, "tester", Set.of(1L), McpAuthResult.SCOPE_BILL_APPLY));
        when(tokenService.revalidateToken(13L))
                .thenReturn(new McpAuthResult(13L, 1L, "tester", Set.of(1L), McpAuthResult.SCOPE_BILL_APPLY));
        when(tokenService.validateToken(APPLY_EXCEPTION_TOKEN))
                .thenReturn(new McpAuthResult(14L, 1L, "tester", Set.of(1L), McpAuthResult.SCOPE_BILL_APPLY_EXCEPTION));
        when(tokenService.revalidateToken(14L))
                .thenReturn(new McpAuthResult(14L, 1L, "tester", Set.of(1L), McpAuthResult.SCOPE_BILL_APPLY_EXCEPTION));
        when(tokenService.validateToken(READ_V2_TOKEN))
                .thenReturn(new McpAuthResult(15L, 1L, "tester", Set.of(1L), McpAuthResult.SCOPE_READ_V2));
        when(tokenService.revalidateToken(15L))
                .thenReturn(new McpAuthResult(15L, 1L, "tester", Set.of(1L), McpAuthResult.SCOPE_READ_V2));
        when(tokenService.validateToken(WRITE_TOKEN))
                .thenReturn(new McpAuthResult(16L, 1L, "tester", Set.of(1L), McpAuthResult.SCOPE_WRITE));
        when(tokenService.revalidateToken(16L))
                .thenReturn(new McpAuthResult(16L, 1L, "tester", Set.of(1L), McpAuthResult.SCOPE_WRITE));
        BillBatchService billBatchService = mock(BillBatchService.class);
        BillBatchVO batch = new BillBatchVO();
        batch.setId(77L);
        batch.setLedgerId(1L);
        batch.setSourceType("ALIPAY_DETAIL");
        batch.setSourceAccountAlias("测试账户");
        batch.setVersion(2);
        batch.setContentHash("hash");
        batch.setTotalRows(1);
        batch.setReadyRows(0);
        batch.setPendingRows(1);
        BillBatchRowVO row = new BillBatchRowVO();
        row.setId(100L);
        row.setRowNo(1);
        row.setDirection(1);
        row.setSummary("餐饮美食");
        row.setStatus(0);
        batch.setRows(List.of(row));
        when(billBatchService.getBatch(77L, 1, 20, null)).thenReturn(batch);
        BillBatchSummaryVO summary = new BillBatchSummaryVO();
        summary.setId(9007199254740995L);
        summary.setLedgerId(9007199254740993L);
        summary.setSourceType("ALIPAY_DETAIL");
        summary.setSourceAccountAlias("测试账户");
        summary.setStatus(0);
        summary.setVersion(2);
        summary.setContentHash("hash");
        summary.setTotalRows(1);
        summary.setReadyRows(0);
        summary.setPendingRows(1);
        summary.setExcludedRows(0);
        when(billBatchService.listBatches(anyLong(), any(), any()))
                .thenReturn(new PageResult<>(List.of(summary), 1L));
        BillSourceReconcileVO reconcile = new BillSourceReconcileVO();
        reconcile.setRowNo(1);
        reconcile.setConclusion("MATCHED");
        reconcile.setReason("来源指纹唯一匹配有效账单");
        reconcile.setBillId(9007199254740995L);
        when(billBatchService.reconcileSources(eq(1L), eq(77L), any()))
                .thenReturn(List.of(reconcile));
        McpBillCommitService mcpBillCommitService = mock(McpBillCommitService.class);
        BillBatchVO committed = new BillBatchVO();
        committed.setId(77L);
        committed.setStatus(1);
        committed.setVersion(3);
        committed.setSubmittedTime(java.time.LocalDateTime.of(2026, 11, 17, 10, 0, 0));
        committed.setReceipt("{\"batchId\":77,\"submittedCount\":1}");
        when(mcpBillCommitService.commit(eq(12L), any())).thenReturn(committed);
        McpBillApplyService mcpBillApplyService = mock(McpBillApplyService.class);
        BillBatchApplyVO applied = new BillBatchApplyVO();
        applied.setBatchId(77L);
        applied.setLedgerId(1L);
        applied.setStatus(1);
        applied.setVersion(3);
        applied.setContentHash("hash2");
        applied.setRequestKey("apply-1");
        applied.setClosed(true);
        applied.setSubmittedCount(1);
        applied.setIncomeAmount(new BigDecimal("1.00"));
        applied.setExpenseAmount(new BigDecimal("12.00"));
        applied.setSubmittedTime(java.time.LocalDateTime.of(2026, 11, 22, 10, 0, 0));
        BillBatchApplyVO.RowResult appliedRow = new BillBatchApplyVO.RowResult();
        appliedRow.setRowNo(1);
        appliedRow.setResult("WRITTEN");
        appliedRow.setReasonCode("COMMITTED");
        appliedRow.setReasonText("已通过精确选集入账");
        appliedRow.setBillId(9007199254740995L);
        applied.setRows(List.of(appliedRow));
        when(mcpBillApplyService.apply(any(), any())).thenReturn(applied);
        when(mcpBillApplyService.receipt(any(), any(), any())).thenReturn(applied);
        com.bitledger.service.impl.McpBillStructuredService mcpBillStructuredService =
                mock(com.bitledger.service.impl.McpBillStructuredService.class);
        when(mcpBillStructuredService.submit(any(), any())).thenReturn(applied);
        when(mcpBillStructuredService.receipt(any(), any(), any())).thenReturn(applied);
        when(billBatchService.prepare(any())).thenReturn(batch);
        // prepare 处理器先取 1 行头部再保存建议
        when(billBatchService.getBatch(77L, 1, 1, null)).thenReturn(batch);
        ReflectionTestUtils.setField(tools, "mcpBillStructuredService", mcpBillStructuredService);
        ReflectionTestUtils.setField(tools, "mcpBillApplyService", mcpBillApplyService);
        ReflectionTestUtils.setField(tools, "mcpBillCommitService", mcpBillCommitService);
        ReflectionTestUtils.setField(tools, "billBatchService", billBatchService);
        ReflectionTestUtils.setField(tools, "mcpProperties", mcpProperties);
        ReflectionTestUtils.setField(tools, "billBatchProperties", billBatchProperties);
        ReflectionTestUtils.setField(tools, "mcpWriteProperties", mcpWriteProperties);
        ReflectionTestUtils.setField(tools, "ledgerService", ledgerService);
        ReflectionTestUtils.setField(tools, "categoryService", categoryService);
        ReflectionTestUtils.setField(tools, "mcpTokenService", tokenService);
        ReflectionTestUtils.setField(tools, "mcpQuotaService", quotaService);
        ObjectMapper objectMapper = new ObjectMapper();
        objectMapper.registerModule(new JavaTimeModule());
        ReflectionTestUtils.setField(tools, "objectMapper", objectMapper);

        // ---- stateless 传输 + 服务器 ----
        // MCP 专用 ObjectMapper 复用生产工厂（关闭 FAIL_ON_UNKNOWN_PROPERTIES 的协议前向兼容 codec）
        ObjectMapper mcpObjectMapper = McpServerConfig.createMcpObjectMapper();
        HttpServletStatelessServerTransport transport = HttpServletStatelessServerTransport.builder()
                .objectMapper(mcpObjectMapper)
                .messageEndpoint(ENDPOINT)
                .contextExtractor(request -> McpTransportContext.create(
                        McpRequestContext.get() == null ? Map.of()
                                : Map.of(McpTools.AUTH_CONTEXT_KEY, McpRequestContext.get())))
                .build();
        McpServer.StatelessSyncSpecification specification = McpServer.sync(transport)
                .objectMapper(mcpObjectMapper)
                .serverInfo("bitledger-mcp-test", "1.0.0")
                .capabilities(McpSchema.ServerCapabilities.builder().tools(true).build())
                .tools(tools.toolSpecifications());
        var server = specification.build();

        // ---- 嵌入式 Tomcat：注册 Servlet + 真实 McpAuthFilter ----
        tomcat = new Tomcat();
        tomcat.setPort(0);
        tomcat.getConnector();
        tomcat.getHost().setAppBase(Files.createTempDirectory("mcp-stateless").toFile().getAbsolutePath());
        Context context = tomcat.addContext("", Files.createTempDirectory("mcp-stateless").toFile().getAbsolutePath());
        Wrapper wrapper = Tomcat.addServlet(context, "mcpServlet", transport);
        wrapper.setAsyncSupported(true);
        context.addServletMappingDecoded(ENDPOINT, "mcpServlet");

        McpAuthFilter filter = new McpAuthFilter(tokenService, quotaService, ENDPOINT);
        FilterDef filterDef = new FilterDef();
        filterDef.setFilterName("mcpAuth");
        filterDef.setFilter(filter);
        context.addFilterDef(filterDef);
        FilterMap filterMap = new FilterMap();
        filterMap.setFilterName("mcpAuth");
        filterMap.addURLPattern(ENDPOINT);
        context.addFilterMap(filterMap);

        tomcat.start();
        port = tomcat.getConnector().getLocalPort();

        client = clientFor(VALID_TOKEN);
    }

    private McpSyncClient clientFor(String token) {
        return McpClient.sync(HttpClientStreamableHttpTransport.builder("http://localhost:" + port)
                .endpoint(ENDPOINT)
                .customizeRequest(b -> b.header("Authorization", "Bearer " + token))
                .build())
                .requestTimeout(Duration.ofSeconds(15))
                .build();
    }

    @AfterEach
    void tearDown() throws Exception {
        if (client != null) {
            try { client.close(); } catch (Exception ignored) { }
        }
        if (tomcat != null) {
            try { tomcat.stop(); tomcat.destroy(); } catch (Exception ignored) { }
        }
    }

    @Test
    void sdkStatelessFullRoundTrip_readScopeOmitsRemark() {
        McpSchema.InitializeResult initResult = client.initialize();
        assertThat(initResult.serverInfo().name()).isEqualTo("bitledger-mcp-test");

        McpSchema.ListToolsResult toolsResult = client.listTools();
        List<String> toolNames = toolsResult.tools().stream().map(McpSchema.Tool::name).toList();
        assertThat(toolNames).contains(
                "list_authorized_ledgers", "get_bill_page", "get_bill_detail",
                "get_income_expense_summary", "get_trend", "get_category_summary",
                "get_wallet_assets", "get_budget_progress", "get_wishlist_goals",
                "list_categories", "list_tags");

        // read 作用域：账本 remark 必须为 null（备注默认不出站）
        McpSchema.CallToolResult result = client.callTool(new McpSchema.CallToolRequest("list_authorized_ledgers", Map.of()));
        assertThat(result.isError()).isFalse();
        McpSchema.TextContent textContent = (McpSchema.TextContent) result.content().get(0);
        assertThat(textContent.text()).contains("\"name\":\"测试账本\"").contains("\"id\":1");
        assertThat(textContent.text()).contains("\"remark\":null");
        assertThat(textContent.text()).contains("\"returnedCount\":1").contains("\"truncated\":false");
    }

    @Test
    void billBatchToolsRegistrationFollowsIndependentSwitch() {
        McpTools disabled = new McpTools();
        McpProperties p = new McpProperties();
        p.setEndpointPath(ENDPOINT);
        p.setPageSizeMax(50);
        p.setMaxPageNo(100);
        p.setMaxListItems(500);
        BillBatchProperties b = new BillBatchProperties();
        b.setEnabled(false);
        ReflectionTestUtils.setField(disabled, "mcpProperties", p);
        ReflectionTestUtils.setField(disabled, "billBatchProperties", b);
        ReflectionTestUtils.setField(disabled, "objectMapper", new ObjectMapper());
        List<String> off = disabled.toolSpecifications().stream()
                .map(s -> s.tool().name()).toList();
        assertThat(off).contains("list_authorized_ledgers")
                .doesNotContain("preview_bill_batch", "prepare_bill_batch", "list_bill_batches", "commit_bill_batch");
        b.setEnabled(true);
        List<String> draftOnly = disabled.toolSpecifications().stream()
                .map(s -> s.tool().name()).toList();
        assertThat(draftOnly).contains("preview_bill_batch", "prepare_bill_batch", "reconcile_bill_batch_sources")
                .doesNotContain("list_bill_batches", "commit_bill_batch");
        // 本地接入是独立开关：bill-batch.enabled=true 但不开启 ingress 时不得注册上传/发现
        b.setIngressEnabled(true);
        List<String> ingress = disabled.toolSpecifications().stream()
                .map(s -> s.tool().name()).toList();
        assertThat(ingress).contains("preview_bill_batch", "prepare_bill_batch", "list_bill_batches")
                .doesNotContain("commit_bill_batch");
        // 已有 bill-batch.enabled=true 不等于开启金融 MCP：必须独立 autonomousEnabled
        b.setAutonomousEnabled(true);
        List<String> on = disabled.toolSpecifications().stream()
                .map(s -> s.tool().name()).toList();
        assertThat(on).contains("preview_bill_batch", "prepare_bill_batch", "list_bill_batches", "commit_bill_batch");
    }

    @Test
    void billDraftScopeRequiredAndResponseRedacted() {
        client.initialize();
        McpSchema.CallToolResult denied = client.callTool(new McpSchema.CallToolRequest(
                "preview_bill_batch", Map.of("batchId", 77)));
        assertThat(denied.isError()).isTrue();
        assertThat(((McpSchema.TextContent) denied.content().get(0)).text()).contains("作用域");

        client.close();
        client = clientFor(DRAFT_TOKEN);
        client.initialize();
        McpSchema.CallToolResult draftOld = client.callTool(new McpSchema.CallToolRequest(
                "list_authorized_ledgers", Map.of()));
        assertThat(draftOld.isError()).isTrue();
        assertThat(((McpSchema.TextContent) draftOld.content().get(0)).text()).contains("作用域");
        McpSchema.CallToolResult draftWallet = client.callTool(new McpSchema.CallToolRequest(
                "get_wallet_assets", Map.of("ledgerId", 1)));
        assertThat(draftWallet.isError()).isTrue();
        assertThat(((McpSchema.TextContent) draftWallet.content().get(0)).text()).contains("作用域");

        McpSchema.CallToolResult result = client.callTool(new McpSchema.CallToolRequest(
                "preview_bill_batch", Map.of("batchId", 77)));
        assertThat(result.isError()).isFalse();
        String text = ((McpSchema.TextContent) result.content().get(0)).text();
        assertThat(text).contains("\"batchId\":77").contains("\"summary\":\"餐饮美食\"");
        assertThat(text).doesNotContain("sourceRefHash", "sourceRef", "sourceTxn", "完整备注");
    }

    @Test
    void billImportScopeReadsDraftsAndCommitsWithoutRemark() {
        client.close();
        client = clientFor(IMPORT_TOKEN);
        client.initialize();

        // 普通只读可用，但完整备注仍不出站（import 不隐含 read_with_remark）
        McpSchema.CallToolResult ledgers = client.callTool(
                new McpSchema.CallToolRequest("list_authorized_ledgers", Map.of()));
        assertThat(ledgers.isError()).isFalse();
        assertThat(((McpSchema.TextContent) ledgers.content().get(0)).text()).contains("\"remark\":null");
        McpSchema.CallToolResult keyword = client.callTool(new McpSchema.CallToolRequest(
                "get_bill_page", Map.of("ledgerId", 1, "keyword", "餐")));
        assertThat(keyword.isError()).isTrue();
        assertThat(((McpSchema.TextContent) keyword.content().get(0)).text()).contains("read_with_remark");

        // 草稿读取
        McpSchema.CallToolResult preview = client.callTool(
                new McpSchema.CallToolRequest("preview_bill_batch", Map.of("batchId", 77)));
        assertThat(preview.isError()).isFalse();

        // 金融提交：返回最小稳定回执，不返回来源行
        McpSchema.CallToolResult commit = client.callTool(new McpSchema.CallToolRequest(
                "commit_bill_batch", Map.of("batchId", 77, "expectedVersion", 2, "contentHash", "hash")));
        assertThat(commit.isError()).isFalse();
        String text = ((McpSchema.TextContent) commit.content().get(0)).text();
        assertThat(text).contains("\"batchId\":77").contains("\"status\":1")
                .contains("submittedCount").contains("receipt")
                .doesNotContain("summary", "rowId", "sourceRef", "来源行");
    }

    @Test
    void listBillBatchesRequiresImportScopeAndReturnsHeaderOnly() {
        client.initialize();
        McpSchema.CallToolResult readDenied = client.callTool(new McpSchema.CallToolRequest(
                "list_bill_batches", Map.of("ledgerId", "1")));
        assertThat(readDenied.isError()).isTrue();
        assertThat(((McpSchema.TextContent) readDenied.content().get(0)).text()).contains("作用域");

        client.close();
        client = clientFor(DRAFT_TOKEN);
        client.initialize();
        McpSchema.CallToolResult draftDenied = client.callTool(new McpSchema.CallToolRequest(
                "list_bill_batches", Map.of("ledgerId", "1")));
        assertThat(draftDenied.isError()).isTrue();
        assertThat(((McpSchema.TextContent) draftDenied.content().get(0)).text()).contains("作用域");

        client.close();
        client = clientFor(IMPORT_TOKEN);
        client.initialize();
        McpSchema.CallToolResult result = client.callTool(new McpSchema.CallToolRequest(
                "list_bill_batches", Map.of("ledgerId", "1", "pageSize", 20)));
        assertThat(result.isError()).isFalse();
        String text = ((McpSchema.TextContent) result.content().get(0)).text();
        // Long ID 必须保持字符串，超过 2^53 的测试值不得丢精度
        assertThat(text).contains("\"batchId\":\"9007199254740995\"")
                .contains("\"ledgerId\":\"9007199254740993\"")
                .contains("\"returnedCount\":1");
        assertThat(text).doesNotContain("incomeAmount", "expenseAmount", "rows", "sourceRefHash", "remark");
    }

    @Test
    void reconcileBillBatchSourcesRequiresImportScopeAndRedacts() {
        client.initialize();
        McpSchema.CallToolResult readDenied = client.callTool(new McpSchema.CallToolRequest(
                "reconcile_bill_batch_sources", Map.of("ledgerId", "1", "batchId", "77", "rowNos", List.of(1))));
        assertThat(readDenied.isError()).isTrue();

        client.close();
        client = clientFor(DRAFT_TOKEN);
        client.initialize();
        McpSchema.CallToolResult draftDenied = client.callTool(new McpSchema.CallToolRequest(
                "reconcile_bill_batch_sources", Map.of("ledgerId", "1", "batchId", "77", "rowNos", List.of(1))));
        assertThat(draftDenied.isError()).isTrue();

        client.close();
        client = clientFor(IMPORT_TOKEN);
        client.initialize();
        McpSchema.CallToolResult result = client.callTool(new McpSchema.CallToolRequest(
                "reconcile_bill_batch_sources", Map.of("ledgerId", "1", "batchId", "77", "rowNos", List.of(1))));
        assertThat(result.isError()).isFalse();
        String text = ((McpSchema.TextContent) result.content().get(0)).text();
        assertThat(text).contains("\"rowNo\":1").contains("\"conclusion\":\"MATCHED\"")
                .contains("\"billId\":\"9007199254740995\"")
                .doesNotContain("sourceRefHash", "sourceTxn", "remark");
    }

    @Test
    void readAndDraftScopesCannotCommit() {
        client.initialize();
        McpSchema.CallToolResult readDenied = client.callTool(new McpSchema.CallToolRequest(
                "commit_bill_batch", Map.of("batchId", 77, "expectedVersion", 2, "contentHash", "hash")));
        assertThat(readDenied.isError()).isTrue();
        assertThat(((McpSchema.TextContent) readDenied.content().get(0)).text()).contains("作用域");

        client.close();
        client = clientFor(DRAFT_TOKEN);
        client.initialize();
        McpSchema.CallToolResult draftDenied = client.callTool(new McpSchema.CallToolRequest(
                "commit_bill_batch", Map.of("batchId", 77, "expectedVersion", 2, "contentHash", "hash")));
        assertThat(draftDenied.isError()).isTrue();
        assertThat(((McpSchema.TextContent) draftDenied.content().get(0)).text()).contains("作用域");
    }

    @Test
    void commitExecutionRejectedWhenAutonomousSwitchOff() {
        // tools/list 里可能已注册，但执行时必须服务端复核独立开关（不能只靠隐藏）
        billBatchPropertiesRef.setAutonomousEnabled(false);
        try {
            client.close();
            client = clientFor(IMPORT_TOKEN);
            client.initialize();
            McpSchema.CallToolResult result = client.callTool(new McpSchema.CallToolRequest(
                    "commit_bill_batch", Map.of("batchId", 77, "expectedVersion", 2, "contentHash", "hash")));
            assertThat(result.isError()).isTrue();
            assertThat(((McpSchema.TextContent) result.content().get(0)).text()).contains("自主导入能力未启用");
        } finally {
            billBatchPropertiesRef.setAutonomousEnabled(true);
        }
    }

    @Test
    void commitRevokedAfterExecutionWithholdsReceiptAndSaysMaybeExecuted() {
        when(tokenService.revalidateToken(12L))
                .thenReturn(new McpAuthResult(12L, 1L, "tester", Set.of(1L), McpAuthResult.SCOPE_BILL_IMPORT))
                .thenReturn(null);
        client.close();
        client = clientFor(IMPORT_TOKEN);
        client.initialize();
        McpSchema.CallToolResult result = client.callTool(new McpSchema.CallToolRequest(
                "commit_bill_batch", Map.of("batchId", 77, "expectedVersion", 2, "contentHash", "hash")));
        assertThat(result.isError()).isTrue();
        String text = ((McpSchema.TextContent) result.content().get(0)).text();
        assertThat(text).contains("可能已执行").contains("回执").contains("勿新建批次");
        assertThat(text).doesNotContain("submittedCount", "receipt", "batchId\":77");
    }

    @Test
    void applyToolRegistrationFollowsFastApplySwitch() {
        McpTools probe = new McpTools();
        McpProperties p = new McpProperties();
        p.setEndpointPath(ENDPOINT);
        p.setPageSizeMax(50);
        p.setMaxPageNo(100);
        p.setMaxListItems(500);
        BillBatchProperties b = new BillBatchProperties();
        b.setEnabled(true);
        b.setIngressEnabled(true);
        b.setAutonomousEnabled(true);
        ReflectionTestUtils.setField(probe, "mcpProperties", p);
        ReflectionTestUtils.setField(probe, "billBatchProperties", b);
        ReflectionTestUtils.setField(probe, "objectMapper", new ObjectMapper());

        assertThat(toolNames(probe)).doesNotContain("apply_bill_import", "get_bill_import_receipt");
        assertThat(toolNames(probe)).doesNotContain("submit_structured_bills", "get_structured_bill_receipt");
        b.setStructuredEnabled(true);
        assertThat(toolNames(probe)).contains("submit_structured_bills", "get_structured_bill_receipt");
        b.setStructuredEnabled(false);
        b.setFastApplyEnabled(true);
        assertThat(toolNames(probe)).contains("apply_bill_import", "get_bill_import_receipt", "commit_bill_batch");
        // 例外是独立开关：注册存在不等于可执行，执行处仍需 bill_apply_exception + 例外开关
        b.setFastApplyEnabled(false);
        assertThat(toolNames(probe)).doesNotContain("apply_bill_import", "get_bill_import_receipt");
    }

    @Test
    void oldScopesCannotCallApplyOrReceipt() {
        client.initialize();
        assertScopeDenied(client.callTool(new McpSchema.CallToolRequest("apply_bill_import", applyArgs(null))));
        assertScopeDenied(client.callTool(new McpSchema.CallToolRequest(
                "get_bill_import_receipt", Map.of("batchId", "77", "requestKey", "apply-1"))));

        client.close();
        client = clientFor(DRAFT_TOKEN);
        client.initialize();
        assertScopeDenied(client.callTool(new McpSchema.CallToolRequest("apply_bill_import", applyArgs(null))));

        client.close();
        client = clientFor(IMPORT_TOKEN);
        client.initialize();
        assertScopeDenied(client.callTool(new McpSchema.CallToolRequest("apply_bill_import", applyArgs(null))));
        assertScopeDenied(client.callTool(new McpSchema.CallToolRequest(
                "get_bill_import_receipt", Map.of("batchId", "77", "requestKey", "apply-1"))));
    }

    @Test
    void applyScopeReturnsStringAmountsAndRedactedRowResults() {
        client.close();
        client = clientFor(APPLY_TOKEN);
        client.initialize();
        McpSchema.CallToolResult result = client.callTool(
                new McpSchema.CallToolRequest("apply_bill_import", applyArgs(null)));
        assertThat(result.isError()).isFalse();
        String text = ((McpSchema.TextContent) result.content().get(0)).text();
        assertThat(text).contains("\"incomeAmount\":\"1.00\"")
                .contains("\"expenseAmount\":\"12.00\"")
                .contains("\"currency\":\"CNY\"")
                .contains("\"written\":1")
                .contains("\"billId\":\"9007199254740995\"");
        assertThat(text).doesNotContain("summary", "sourceRef", "remark", "完整备注");

        McpSchema.CallToolResult receipt = client.callTool(new McpSchema.CallToolRequest(
                "get_bill_import_receipt", Map.of("batchId", "77", "requestKey", "apply-1")));
        assertThat(receipt.isError()).isFalse();
        assertThat(((McpSchema.TextContent) receipt.content().get(0)).text()).contains("\"written\":1");
    }

    @Test
    void exceptionSelectionRequiresExceptionScopeAndSwitch() {
        client.close();
        client = clientFor(APPLY_TOKEN);
        client.initialize();
        McpSchema.CallToolResult noScope = client.callTool(
                new McpSchema.CallToolRequest("apply_bill_import", applyArgs("CASH_REWARD")));
        assertThat(noScope.isError()).isTrue();
        assertThat(((McpSchema.TextContent) noScope.content().get(0)).text()).contains("例外入账未启用");

        client.close();
        client = clientFor(APPLY_EXCEPTION_TOKEN);
        client.initialize();
        billBatchPropertiesRef.setUnknownTypeExceptionEnabled(false);
        try {
            McpSchema.CallToolResult off = client.callTool(
                    new McpSchema.CallToolRequest("apply_bill_import", applyArgs("CASH_REWARD")));
            assertThat(off.isError()).isTrue();
            assertThat(((McpSchema.TextContent) off.content().get(0)).text()).contains("例外入账未启用");
        } finally {
            billBatchPropertiesRef.setUnknownTypeExceptionEnabled(true);
        }
        McpSchema.CallToolResult on = client.callTool(
                new McpSchema.CallToolRequest("apply_bill_import", applyArgs("SUBSCRIPTION")));
        assertThat(on.isError()).isFalse();

        McpSchema.CallToolResult invalid = client.callTool(
                new McpSchema.CallToolRequest("apply_bill_import", applyArgs("NOT_A_TYPE")));
        assertThat(invalid.isError()).isTrue();
        assertThat(((McpSchema.TextContent) invalid.content().get(0)).text()).contains("CASH_REWARD");
    }

    @Test
    void applyRevokedAfterExecutionWithholdsReceiptAndSaysMaybeExecuted() {
        when(tokenService.revalidateToken(13L))
                .thenReturn(new McpAuthResult(13L, 1L, "tester", Set.of(1L), McpAuthResult.SCOPE_BILL_APPLY))
                .thenReturn(null);
        client.close();
        client = clientFor(APPLY_TOKEN);
        client.initialize();
        McpSchema.CallToolResult result = client.callTool(
                new McpSchema.CallToolRequest("apply_bill_import", applyArgs(null)));
        assertThat(result.isError()).isTrue();
        String text = ((McpSchema.TextContent) result.content().get(0)).text();
        assertThat(text).contains("入账结果不确定").contains("requestKey").contains("勿换键");
        assertThat(text).doesNotContain("submittedCount", "incomeAmount", "batchId\":\"77");
    }

    // ==================== 2026-11-26 两档精简 + 读写总闸 ====================

    @Test
    void twoTierReadScopeGetsDraftReadOnlyButNotPrepareOrWrite() {
        client.close();
        client = clientFor(READ_V2_TOKEN);
        client.initialize();
        // 11 个只读工具 + 批次列表/预览/来源核对
        assertThat(client.callTool(new McpSchema.CallToolRequest("list_authorized_ledgers", Map.of())).isError())
                .isFalse();
        assertThat(client.callTool(new McpSchema.CallToolRequest("preview_bill_batch", Map.of("batchId", 77)))
                .isError()).isFalse();
        assertThat(client.callTool(new McpSchema.CallToolRequest("list_bill_batches", Map.of("ledgerId", "1")))
                .isError()).isFalse();
        assertThat(client.callTool(new McpSchema.CallToolRequest("reconcile_bill_batch_sources",
                Map.of("ledgerId", "1", "batchId", "77", "rowNos", List.of(1)))).isError()).isFalse();
        // 新只读档：不可保存建议、不可上传/入账/结构化
        assertScopeDenied(client.callTool(new McpSchema.CallToolRequest("prepare_bill_batch",
                Map.of("batchId", 77, "expectedVersion", 2, "mappings", List.of(Map.of("rowNo", 1))))));
        assertScopeDenied(client.callTool(new McpSchema.CallToolRequest("apply_bill_import", applyArgs(null))));
        assertScopeDenied(client.callTool(new McpSchema.CallToolRequest("submit_structured_bills", structuredArgs())));
        // 备注默认不出站（read_v2 未勾备注）
        McpSchema.CallToolResult ledgers = client.callTool(new McpSchema.CallToolRequest(
                "list_authorized_ledgers", Map.of()));
        assertThat(((McpSchema.TextContent) ledgers.content().get(0)).text()).contains("\"remark\":null");
    }

    @Test
    void twoTierWriteScopeGetsWorkflowButNotCommitOrException() {
        client.close();
        client = clientFor(WRITE_TOKEN);
        client.initialize();
        assertThat(client.callTool(new McpSchema.CallToolRequest("prepare_bill_batch",
                Map.of("batchId", 77, "expectedVersion", 2, "mappings", List.of(Map.of("rowNo", 1))))).isError())
                .isFalse();
        assertThat(client.callTool(new McpSchema.CallToolRequest("apply_bill_import", applyArgs(null))).isError())
                .isFalse();
        assertThat(client.callTool(new McpSchema.CallToolRequest("get_bill_import_receipt",
                Map.of("batchId", "77", "requestKey", "apply-1"))).isError()).isFalse();
        assertThat(client.callTool(new McpSchema.CallToolRequest("submit_structured_bills", structuredArgs()))
                .isError()).isFalse();
        assertThat(client.callTool(new McpSchema.CallToolRequest("get_structured_bill_receipt",
                Map.of("ledgerId", "1", "requestKey", "structured-1"))).isError()).isFalse();
        // 不授予旧整批提交与 UNKNOWN_TYPE 例外
        assertScopeDenied(client.callTool(new McpSchema.CallToolRequest("commit_bill_batch",
                Map.of("batchId", 77, "expectedVersion", 2, "contentHash", "hash"))));
        McpSchema.CallToolResult exception = client.callTool(
                new McpSchema.CallToolRequest("apply_bill_import", applyArgs("CASH_REWARD")));
        assertThat(exception.isError()).isTrue();
        assertThat(((McpSchema.TextContent) exception.content().get(0)).text()).contains("例外入账未启用");
    }

    @Test
    void writeGateOffBlocksWritesButKeepsReadsAndReceipts() {
        mcpWritePropertiesRef.setEnabled(false);
        try {
            client.close();
            client = clientFor(WRITE_TOKEN);
            client.initialize();
            // 草稿写/金融写/结构化全部拒绝，并明确提示总闸
            for (McpSchema.CallToolResult denied : List.of(
                    client.callTool(new McpSchema.CallToolRequest("prepare_bill_batch",
                            Map.of("batchId", 77, "expectedVersion", 2, "mappings", List.of(Map.of("rowNo", 1))))),
                    client.callTool(new McpSchema.CallToolRequest("apply_bill_import", applyArgs(null))),
                    client.callTool(new McpSchema.CallToolRequest("submit_structured_bills", structuredArgs())))) {
                assertThat(denied.isError()).isTrue();
                assertThat(((McpSchema.TextContent) denied.content().get(0)).text()).contains("读写授权未启用");
            }
            // 回执查询与只读仍可用（不追溯取消、不影响有效授权回执）
            assertThat(client.callTool(new McpSchema.CallToolRequest("get_bill_import_receipt",
                    Map.of("batchId", "77", "requestKey", "apply-1"))).isError()).isFalse();
            assertThat(client.callTool(new McpSchema.CallToolRequest("get_structured_bill_receipt",
                    Map.of("ledgerId", "1", "requestKey", "structured-1"))).isError()).isFalse();
            assertThat(client.callTool(new McpSchema.CallToolRequest("list_authorized_ledgers", Map.of())).isError())
                    .isFalse();
        } finally {
            mcpWritePropertiesRef.setEnabled(true);
        }
    }

    @Test
    void toolsListKeepsTwentyToolsWithUnchangedSchemaShape() {
        client.initialize();
        McpSchema.ListToolsResult list = client.listTools();
        assertThat(list.tools()).hasSize(20);
        assertThat(list.tools().stream().map(McpSchema.Tool::name).collect(Collectors.toSet()))
                .containsExactlyInAnyOrder(
                        "list_authorized_ledgers", "get_bill_page", "get_bill_detail", "get_income_expense_summary",
                        "get_trend", "get_category_summary", "get_wallet_assets", "get_budget_progress",
                        "get_wishlist_goals", "list_categories", "list_tags", "reconcile_bill_batch_sources",
                        "preview_bill_batch", "prepare_bill_batch", "list_bill_batches", "commit_bill_batch",
                        "apply_bill_import", "get_bill_import_receipt", "submit_structured_bills",
                        "get_structured_bill_receipt");
        for (McpSchema.Tool tool : list.tools()) {
            assertThat(tool.inputSchema().type()).isEqualTo("object");
            assertThat(tool.inputSchema().additionalProperties()).isFalse();
            // 无参工具（list_authorized_ledgers）properties 为空对象，其余必须有参数
            assertThat(tool.inputSchema().properties()).isNotNull();
            if (!"list_authorized_ledgers".equals(tool.name())) {
                assertThat(tool.inputSchema().properties()).isNotEmpty();
            }
        }
        // 关键写工具的参数契约不变（两档只改签发与准入，不改 schema）
        // 12/03 转账确认另增 externalExpenseRows/confirmedWalletRows 两个可选行集；required 仍为原 5 项
        McpSchema.Tool apply = toolByName(list, "apply_bill_import");
        assertThat(apply.inputSchema().required())
                .containsExactly("batchId", "expectedVersion", "contentHash", "requestKey", "rows");
        assertThat(apply.inputSchema().properties().keySet())
                .containsExactlyInAnyOrder("batchId", "expectedVersion", "contentHash", "requestKey", "rows",
                        "externalExpenseRows", "confirmedWalletRows");
        assertThat(toolByName(list, "prepare_bill_batch").inputSchema().required())
                .containsExactly("batchId", "expectedVersion", "mappings");
        assertThat(toolByName(list, "submit_structured_bills").inputSchema().required())
                .containsExactly("ledgerId", "requestKey", "sourcePlatform", "sourceAccountRef", "rows");
        assertThat(toolByName(list, "commit_bill_batch").inputSchema().required())
                .containsExactly("batchId", "expectedVersion", "contentHash");
    }

    private McpSchema.Tool toolByName(McpSchema.ListToolsResult list, String name) {
        return list.tools().stream().filter(t -> name.equals(t.name())).findFirst()
                .orElseThrow(() -> new IllegalStateException("missing tool " + name));
    }

    private Map<String, Object> structuredArgs() {
        Map<String, Object> row = new java.util.LinkedHashMap<>();
        row.put("occurredAt", "2026-11-26 10:00:00");
        row.put("amount", "1.00");
        row.put("direction", "expense");
        row.put("currency", "CNY");
        row.put("categoryId", "3");
        row.put("walletId", "4");
        row.put("sourceRef", "src-1");
        Map<String, Object> args = new java.util.LinkedHashMap<>();
        args.put("ledgerId", "1");
        args.put("requestKey", "structured-1");
        args.put("sourcePlatform", "ALIPAY");
        args.put("sourceAccountRef", "REF1");
        args.put("rows", List.of(row));
        return args;
    }

    private List<String> toolNames(McpTools target) {
        return target.toolSpecifications().stream().map(s -> s.tool().name()).toList();
    }

    private Map<String, Object> applyArgs(String exception) {
        Map<String, Object> item = new java.util.LinkedHashMap<>();
        item.put("rowNo", 1);
        item.put("categoryId", "3");
        item.put("walletId", "4");
        if (exception != null) {
            item.put("exception", exception);
        }
        Map<String, Object> args = new java.util.LinkedHashMap<>();
        args.put("batchId", "77");
        args.put("expectedVersion", 2);
        args.put("contentHash", "hash");
        args.put("requestKey", "apply-1");
        args.put("rows", List.of(item));
        return args;
    }

    private void assertScopeDenied(McpSchema.CallToolResult result) {
        assertThat(result.isError()).isTrue();
        assertThat(((McpSchema.TextContent) result.content().get(0)).text()).contains("作用域");
    }

    @Test
    void readWithRemarkScope_keepsRemark() {
        client.close();
        client = clientFor(REMARK_TOKEN);
        client.initialize();
        McpSchema.CallToolResult result = client.callTool(new McpSchema.CallToolRequest("list_authorized_ledgers", Map.of()));
        assertThat(result.isError()).isFalse();
        McpSchema.TextContent textContent = (McpSchema.TextContent) result.content().get(0);
        assertThat(textContent.text()).contains("\"remark\":\"账本备注\"");
    }

    @Test
    void crossTokenIndependent_noSessionCoupling() {
        // stateless：两个 Token 各自独立调用，互不干扰（无会话可复用）
        client.initialize();
        McpSchema.CallToolResult r1 = client.callTool(new McpSchema.CallToolRequest("list_authorized_ledgers", Map.of()));
        assertThat(r1.isError()).isFalse();
        McpSyncClient remarkClient = clientFor(REMARK_TOKEN);
        try {
            remarkClient.initialize();
            McpSchema.CallToolResult r2 = remarkClient.callTool(new McpSchema.CallToolRequest("list_authorized_ledgers", Map.of()));
            assertThat(r2.isError()).isFalse();
            assertThat(((McpSchema.TextContent) r2.content().get(0)).text()).contains("\"remark\":\"账本备注\"");
        } finally {
            remarkClient.close();
        }
    }

    @Test
    void unboundLedgerRejected() {
        client.initialize();
        McpSchema.CallToolResult result = client.callTool(new McpSchema.CallToolRequest(
                "get_bill_page", Map.of("ledgerId", 999, "pageNo", 1, "pageSize", 20)));
        assertThat(result.isError()).isTrue();
        McpSchema.TextContent textContent = (McpSchema.TextContent) result.content().get(0);
        assertThat(textContent.text()).contains("账本不在授权范围内");
    }

    @Test
    void revokedTokenRejectedAtToolEntry() throws Exception {
        // 模拟 Token 在 Filter 校验后被撤销：入口复核返回 null → 工具调用立即拒绝（结果不出站）
        when(tokenService.revalidateToken(9L)).thenReturn(null);
        client.initialize();
        McpSchema.CallToolResult result = client.callTool(new McpSchema.CallToolRequest("list_authorized_ledgers", Map.of()));
        assertThat(result.isError()).isTrue();
        McpSchema.TextContent textContent = (McpSchema.TextContent) result.content().get(0);
        assertThat(textContent.text()).contains("授权 Token 已失效");
    }

    @Test
    void strictIntegerRejected() {
        client.initialize();
        // 小数 pageSize → 拒绝
        McpSchema.CallToolResult r1 = client.callTool(new McpSchema.CallToolRequest(
                "get_bill_page", Map.of("ledgerId", 1, "pageNo", 1, "pageSize", 1.5)));
        assertThat(r1.isError()).isTrue();
        assertThat(((McpSchema.TextContent) r1.content().get(0)).text()).contains("必须为整数");
        // int 溢出 pageNo（3e9 > Integer.MAX_VALUE）→ 拒绝
        McpSchema.CallToolResult r2 = client.callTool(new McpSchema.CallToolRequest(
                "get_bill_page", Map.of("ledgerId", 1, "pageNo", 3000000000L, "pageSize", 20)));
        assertThat(r2.isError()).isTrue();
        assertThat(((McpSchema.TextContent) r2.content().get(0)).text()).contains("超出整数范围");
        // 分页页数上限 → 拒绝
        McpSchema.CallToolResult r3 = client.callTool(new McpSchema.CallToolRequest(
                "get_bill_page", Map.of("ledgerId", 1, "pageNo", 101, "pageSize", 20)));
        assertThat(r3.isError()).isTrue();
        assertThat(((McpSchema.TextContent) r3.content().get(0)).text()).contains("pageNo 超出上限");
    }

    @Test
    void listTruncationMetadataPresent() {
        client.initialize();
        // categoryService mock 返回 600 条，硬上限 500 → truncated=true, returnedCount=500, total=600
        McpSchema.CallToolResult result = client.callTool(new McpSchema.CallToolRequest(
                "list_categories", Map.of("ledgerId", 1)));
        assertThat(result.isError()).isFalse();
        McpSchema.TextContent textContent = (McpSchema.TextContent) result.content().get(0);
        assertThat(textContent.text()).contains("\"returnedCount\":500").contains("\"total\":600").contains("\"truncated\":true");
    }

    @Test
    void missingTokenRejected401() throws Exception {
        java.net.http.HttpResponse<String> response = post("", 0);
        assertThat(response.statusCode()).isEqualTo(401);
    }

    @Test
    void unknownExtraArgsAreIgnored() {
        // 实测：SDK 不强制校验 additionalProperties=false（声明仅作提示，文档不夸大）；
        // 未知参数被处理器忽略（处理器只读白名单字段），不影响结果，也不存在利用空间
        client.initialize();
        McpSchema.CallToolResult result = client.callTool(
                new McpSchema.CallToolRequest("list_authorized_ledgers", Map.of("unexpectedArg", 1)));
        assertThat(result.isError()).isFalse();
        assertThat(((McpSchema.TextContent) result.content().get(0)).text()).contains("\"id\":1");
    }

    @Test
    void opencodeRealCapabilities_elicitationFormUrl_initializeSucceeds() throws Exception {
        // 回归：真实 OpenCode CLI v2.0.22 会声明新版 elicitation 能力
        // capabilities.elicitation = { form: {}, url: {} }（MCP 2025-11-25 elicitation 规范）。
        // 0.12.1 的 ClientCapabilities$Elicitation 为空 Record，若 MCP codec 是 Jackson 严格模式，
        // 初始化会被拒（生产实测 HTTP 200 + -32603：InitializeRequest["capabilities"]->
        // ClientCapabilities["elicitation"]->ClientCapabilities$Elicitation["form"]）。
        // McpServerConfig.createMcpObjectMapper() 已关闭 FAIL_ON_UNKNOWN_PROPERTIES，此测试须通过（修复前失败）。
        String body = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{"
                + "\"protocolVersion\":\"2025-06-18\","
                + "\"capabilities\":{\"elicitation\":{\"form\":{},\"url\":{}},\"roots\":{}},"
                + "\"clientInfo\":{\"name\":\"opencode\",\"version\":\"2.0.22\"}}}";
        java.net.http.HttpResponse<String> response = postRaw(VALID_TOKEN, body);
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("\"result\"").doesNotContain("\"error\"");
        assertThat(response.body()).contains("\"protocolVersion\"");
    }

    @Test
    void getMethodRejected405() throws Exception {
        // stateless 传输：GET 不允许（读取无法经 SSE 绕过计量）
        java.net.http.HttpClient httpClient = java.net.http.HttpClient.newHttpClient();
        java.net.http.HttpRequest request = java.net.http.HttpRequest.newBuilder()
                .uri(java.net.URI.create("http://localhost:" + port + ENDPOINT))
                .header("Authorization", "Bearer " + VALID_TOKEN)
                .GET()
                .build();
        java.net.http.HttpResponse<String> response = httpClient.send(request, java.net.http.HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(405);
    }

    @Test
    void rowQuotaExceeded() {
        // 换用 maxDailyRows=1 的配额：首调返回 1 行放行，第二次累计 2 > 1 拒绝
        McpQuotaService tinyQuota = new McpQuotaService(propsWith(100, 1));
        ReflectionTestUtils.setField(tools, "mcpQuotaService", tinyQuota);
        client.initialize();
        McpSchema.CallToolResult r1 = client.callTool(new McpSchema.CallToolRequest("list_authorized_ledgers", Map.of()));
        assertThat(r1.isError()).isFalse();
        McpSchema.CallToolResult r2 = client.callTool(new McpSchema.CallToolRequest("list_authorized_ledgers", Map.of()));
        assertThat(r2.isError()).isTrue();
        assertThat(((McpSchema.TextContent) r2.content().get(0)).text()).contains("读取配额已用尽");
    }

    @Test
    void rateLimitExceeded429() throws Exception {
        // 把共享配额实例（Filter 持同一引用）的窗口上限改为 2：第 3 个请求 → 429
        java.lang.reflect.Field f = McpQuotaService.class.getDeclaredField("maxRequestsPerWindow");
        f.setAccessible(true);
        f.setInt(quotaService, 2);
        java.net.http.HttpResponse<String> r1 = post(VALID_TOKEN, 0);
        java.net.http.HttpResponse<String> r2 = post(VALID_TOKEN, 0);
        java.net.http.HttpResponse<String> r3 = post(VALID_TOKEN, 0);
        assertThat(r1.statusCode()).isEqualTo(200);
        assertThat(r2.statusCode()).isEqualTo(200);
        assertThat(r3.statusCode()).isEqualTo(429);
    }

    @Test
    void preciseLongIdFieldsDeclaredStringOrIntegerInToolsList() {
        // tools/list 的真实序列化结果（客户端拿到的就是这份 inputSchema）
        client.initialize();
        Map<String, McpSchema.Tool> tools = toolsByName();
        for (String toolName : List.of("get_bill_page", "get_bill_detail", "get_income_expense_summary", "get_trend",
                "get_category_summary", "get_wallet_assets", "get_budget_progress", "get_wishlist_goals",
                "list_categories", "list_tags")) {
            Map<String, Object> ledgerId = prop(propsOf(tools.get(toolName)), "ledgerId");
            assertThat(ledgerId.get("type")).as(toolName + ".ledgerId").isEqualTo(List.of("string", "integer"));
            assertThat((String) ledgerId.get("description")).contains("9007199254740991");
        }
        // 分页/类型/状态/版本/行号仍是 integer：不因本次修复放开任意字符串
        Map<String, Object> pageProps = propsOf(tools.get("get_bill_page"));
        for (String name : List.of("pageNo", "pageSize", "type")) {
            assertThat(prop(pageProps, name).get("type")).as("get_bill_page." + name).isEqualTo("integer");
        }
        assertThat(prop(propsOf(tools.get("get_bill_detail")), "billId").get("type"))
                .isEqualTo(List.of("string", "integer"));
        Map<String, Object> previewProps = propsOf(tools.get("preview_bill_batch"));
        assertThat(prop(previewProps, "batchId").get("type")).isEqualTo(List.of("string", "integer"));
        for (String name : List.of("pageNo", "pageSize", "status")) {
            assertThat(prop(previewProps, name).get("type")).as("preview_bill_batch." + name).isEqualTo("integer");
        }
        Map<String, Object> prepareProps = propsOf(tools.get("prepare_bill_batch"));
        assertThat(prop(prepareProps, "batchId").get("type")).isEqualTo(List.of("string", "integer"));
        assertThat(prop(prepareProps, "expectedVersion").get("type")).isEqualTo("integer");
        Map<String, Object> mappings = prop(prepareProps, "mappings");
        Map<String, Object> itemProps = prop(prop(mappings, "items"), "properties");
        assertThat(prop(itemProps, "rowNo").get("type")).isEqualTo("integer");
        assertThat(prop(itemProps, "categoryId").get("type")).isEqualTo(List.of("string", "integer"));
        assertThat(prop(itemProps, "walletId").get("type")).isEqualTo(List.of("string", "integer"));
        Map<String, Object> commitProps = propsOf(tools.get("commit_bill_batch"));
        assertThat(prop(commitProps, "batchId").get("type")).isEqualTo(List.of("string", "integer"));
        assertThat(prop(commitProps, "expectedVersion").get("type")).isEqualTo("integer");
    }

    @Test
    void preciseStringLedgerIdReachesStatsHandlersWithoutNumberRounding() {
        StatsService statsService = installStatsServiceMock();
        when(tokenService.validateToken(BIG_LEDGER_TOKEN)).thenReturn(
                new McpAuthResult(13L, 1L, "tester", Set.of(BIG_LEDGER_ID), McpAuthResult.SCOPE_READ));
        when(tokenService.revalidateToken(13L)).thenReturn(
                new McpAuthResult(13L, 1L, "tester", Set.of(BIG_LEDGER_ID), McpAuthResult.SCOPE_READ));
        String start = "2026-10-01 00:00:00";
        String end = "2026-11-01 00:00:00";
        client.initialize();

        // 旧整数入参仍兼容（授权账本 1）
        McpSchema.CallToolResult numeric = client.callTool(new McpSchema.CallToolRequest(
                "get_income_expense_summary", Map.of("ledgerId", 1, "start", start, "end", end)));
        assertThat(numeric.isError()).isFalse();
        ArgumentCaptor<StatsQueryBO> numericCaptor = ArgumentCaptor.forClass(StatsQueryBO.class);
        verify(statsService).getSummary(numericCaptor.capture());
        assertThat(numericCaptor.getValue().getLedgerId()).isEqualTo(1L);

        // 超 2^53 的字符串 ID：未授权 Token 仍按账本范围拒绝（不因声明放宽而绕过 scope）
        McpSchema.CallToolResult forbidden = client.callTool(new McpSchema.CallToolRequest(
                "get_income_expense_summary",
                Map.of("ledgerId", "9007199254740993", "start", start, "end", end)));
        assertThat(forbidden.isError()).isTrue();
        assertThat(((McpSchema.TextContent) forbidden.content().get(0)).text()).contains("账本不在授权范围内");

        client.close();
        client = clientFor(BIG_LEDGER_TOKEN);
        client.initialize();

        // 收支汇总：字符串 ID 经真实 HTTP SDK 传到 handler，Service 收到精确 Long（非四舍五入）
        McpSchema.CallToolResult summary = client.callTool(new McpSchema.CallToolRequest(
                "get_income_expense_summary",
                Map.of("ledgerId", "9007199254740993", "start", start, "end", end)));
        assertThat(summary.isError()).isFalse();
        assertThat(text(summary)).contains("\"ledgerId\":9007199254740993");

        // 分类占比
        McpSchema.CallToolResult category = client.callTool(new McpSchema.CallToolRequest(
                "get_category_summary",
                Map.of("ledgerId", "9007199254740993", "start", start, "end", end)));
        assertThat(category.isError()).isFalse();
        assertThat(text(category)).contains("\"ledgerId\":9007199254740993");

        // 收支趋势
        McpSchema.CallToolResult trend = client.callTool(new McpSchema.CallToolRequest(
                "get_trend", Map.of("ledgerId", "9007199254740993", "granularity", "month",
                        "start", start, "end", end)));
        assertThat(trend.isError()).isFalse();
        assertThat(text(trend)).contains("\"ledgerId\":9007199254740993");

        ArgumentCaptor<StatsQueryBO> summaryCaptor = ArgumentCaptor.forClass(StatsQueryBO.class);
        verify(statsService, times(2)).getSummary(summaryCaptor.capture());
        Long summaryLedgerId = summaryCaptor.getAllValues().get(1).getLedgerId();
        assertThat(summaryLedgerId).isEqualTo(BIG_LEDGER_ID).isNotEqualTo(9007199254740992L);
        ArgumentCaptor<StatsQueryBO> categoryCaptor = ArgumentCaptor.forClass(StatsQueryBO.class);
        verify(statsService).getCategorySummary(categoryCaptor.capture());
        assertThat(categoryCaptor.getValue().getLedgerId()).isEqualTo(BIG_LEDGER_ID);
        ArgumentCaptor<StatsQueryBO> trendCaptor = ArgumentCaptor.forClass(StatsQueryBO.class);
        verify(statsService).getTrend(trendCaptor.capture(), eq("month"));
        assertThat(trendCaptor.getValue().getLedgerId()).isEqualTo(BIG_LEDGER_ID);

        // 非法 / 小数 / 超出 long 的字符串仍拒绝，且不会触达 Service
        for (String bad : List.of("9007199254740993.0", "1e3", "abc", "9223372036854775808")) {
            McpSchema.CallToolResult rejected = client.callTool(new McpSchema.CallToolRequest(
                    "get_income_expense_summary", Map.of("ledgerId", bad, "start", start, "end", end)));
            assertThat(rejected.isError()).as(bad).isTrue();
            assertThat(text(rejected)).as(bad).contains("必须为整数");
        }
        verify(statsService, times(2)).getSummary(any());
    }

    @Test
    void billBatchLongIdAcceptsDecimalStringThroughExistingParser() {
        // batchId 声明放开后仍走既有 toLong：字符串 "77" 与整数 77 等价，响应/查询不变
        client.close();
        client = clientFor(DRAFT_TOKEN);
        client.initialize();
        McpSchema.CallToolResult preview = client.callTool(new McpSchema.CallToolRequest(
                "preview_bill_batch", Map.of("batchId", "77")));
        assertThat(preview.isError()).isFalse();
        assertThat(text(preview)).contains("\"batchId\":77").contains("\"summary\":\"餐饮美食\"");
        McpSchema.CallToolResult bad = client.callTool(new McpSchema.CallToolRequest(
                "preview_bill_batch", Map.of("batchId", "77.5")));
        assertThat(bad.isError()).isTrue();
        assertThat(text(bad)).contains("必须为整数");
    }

    private StatsService installStatsServiceMock() {
        StatsService statsService = mock(StatsService.class);
        StatsSummaryVO summary = new StatsSummaryVO();
        summary.setTotalIncome(new BigDecimal("100.00"));
        summary.setTotalExpense(new BigDecimal("50.00"));
        summary.setBalance(new BigDecimal("50.00"));
        when(statsService.getSummary(any())).thenReturn(summary);
        StatsTrendVO trend = new StatsTrendVO();
        trend.setPeriod("2026-10");
        trend.setExpenseAmount(new BigDecimal("50.00"));
        trend.setIncomeAmount(new BigDecimal("100.00"));
        when(statsService.getTrend(any(), eq("month"))).thenReturn(List.of(trend));
        StatsCategorySummaryVO category = new StatsCategorySummaryVO();
        category.setCategoryId(1L);
        category.setCategoryName("餐饮");
        category.setTotalAmount(new BigDecimal("50.00"));
        category.setBillCount(1L);
        category.setRatio(new BigDecimal("1.0000"));
        when(statsService.getCategorySummary(any())).thenReturn(List.of(category));
        ReflectionTestUtils.setField(tools, "statsService", statsService);
        return statsService;
    }

    private Map<String, McpSchema.Tool> toolsByName() {
        return client.listTools().tools().stream()
                .collect(Collectors.toMap(McpSchema.Tool::name, tool -> tool));
    }

    private Map<String, Object> propsOf(McpSchema.Tool tool) {
        return tool.inputSchema().properties();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> prop(Map<String, Object> props, String name) {
        return (Map<String, Object>) props.get(name);
    }

    private String text(McpSchema.CallToolResult result) {
        return ((McpSchema.TextContent) result.content().get(0)).text();
    }

    private McpProperties propsWith(int rate, long dailyRows) {
        McpProperties p = new McpProperties();
        p.setEnabled(true);
        p.setEndpointPath(ENDPOINT);
        p.setRequestRatePerMinute(rate);
        p.setMaxDailyRows(dailyRows);
        p.setMaxListItems(500);
        p.setMaxPageNo(100);
        return p;
    }

    private java.net.http.HttpResponse<String> post(String token, int dummy) throws Exception {
        return postRaw(token, "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{}}");
    }

    private java.net.http.HttpResponse<String> postRaw(String token, String body) throws Exception {
        java.net.http.HttpClient httpClient = java.net.http.HttpClient.newHttpClient();
        java.net.http.HttpRequest.Builder builder = java.net.http.HttpRequest.newBuilder()
                .uri(java.net.URI.create("http://localhost:" + port + ENDPOINT))
                .header("Accept", "application/json, text/event-stream")
                .header("Content-Type", "application/json")
                .POST(java.net.http.HttpRequest.BodyPublishers.ofString(body));
        if (token != null && !token.isEmpty()) {
            builder.header("Authorization", "Bearer " + token);
        }
        return httpClient.send(builder.build(), java.net.http.HttpResponse.BodyHandlers.ofString());
    }

}
