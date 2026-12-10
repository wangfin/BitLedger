package com.bitledger.service;

import com.bitledger.config.BillBatchProperties;
import com.bitledger.enums.ErrorCodeConstants;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 端到端（真实 Spring/嵌入式 Tomcat + 真实 MySQL 3317 + 真实 MCP Java SDK HTTP）：
 * 本人 JWT 创建 bill_structured Token → MCP 直接提交本地整理普通收支 → 稳定回执/找回；
 * 旧 scope 不能调用，独立开关关闭时执行拒绝，缺来源/非 CNY 不写，授权页能力位可见。
 */
@SpringBootTest(classes = com.bitledger.Application.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "spring.autoconfigure.exclude=com.github.xiaoymin.knife4j.spring.configuration.Knife4jAutoConfiguration",
                "bitledger.mcp.enabled=true",
                "bitledger.mcp-write.enabled=true",
                "bitledger.bill-batch.ingress-enabled=true"
        })
@AutoConfigureMockMvc
@ActiveProfiles("test")
class McpBillStructuredHttpIT {

    @LocalServerPort
    private int port;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private JwtUtils jwtUtils;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private BillBatchProperties billBatchProperties;

    @Autowired
    private com.bitledger.config.McpWriteProperties mcpWriteProperties;

    private McpSyncClient client;
    private Long userId;
    private Long ledgerId;
    private Long walletId;
    private Long expenseCategoryId;
    private Long incomeCategoryId;
    private String jwt;

    @BeforeEach
    void setUp() {
        jdbcTemplate.update("DELETE FROM bill_batch_row");
        jdbcTemplate.update("DELETE FROM bill_batch");
        jdbcTemplate.update("DELETE FROM bill");
        jdbcTemplate.update("DELETE FROM wallet");
        jdbcTemplate.update("DELETE FROM category");
        jdbcTemplate.update("DELETE FROM ledger");
        jdbcTemplate.update("DELETE FROM system_mcp_token");
        jdbcTemplate.update("DELETE FROM system_user");
        jdbcTemplate.update("INSERT INTO system_user(username,password,nickname,status,theme) VALUES(?,?,?,?,?)",
                "it_structured_http", "x", "it", 0, "A");
        userId = jdbcTemplate.queryForObject(
                "SELECT id FROM system_user WHERE username='it_structured_http'", Long.class);
        jdbcTemplate.update("INSERT INTO ledger(user_id,name,remark,sort,status) VALUES(?,?,?,?,?)",
                userId, "it_structured_http_ledger", "secret-ledger-remark", 0, 0);
        ledgerId = jdbcTemplate.queryForObject(
                "SELECT id FROM ledger WHERE user_id=? AND name='it_structured_http_ledger'", Long.class, userId);
        jdbcTemplate.update("INSERT INTO wallet(ledger_id,name,balance,currency,type,`group`,status) VALUES(?,?,?,?,?,?,?)",
                ledgerId, "it_structured_http_wallet", new BigDecimal("1000.00"), "CNY", 11, 1, 0);
        walletId = jdbcTemplate.queryForObject(
                "SELECT id FROM wallet WHERE ledger_id=? AND name='it_structured_http_wallet'", Long.class, ledgerId);
        jdbcTemplate.update("INSERT INTO category(ledger_id,parent_id,name,type,status) VALUES(?,?,?,?,?)",
                0L, 0L, "it_structured_http_expense", 1, 0);
        expenseCategoryId = jdbcTemplate.queryForObject(
                "SELECT id FROM category WHERE name='it_structured_http_expense'", Long.class);
        jdbcTemplate.update("INSERT INTO category(ledger_id,parent_id,name,type,status) VALUES(?,?,?,?,?)",
                0L, 0L, "it_structured_http_income", 2, 0);
        incomeCategoryId = jdbcTemplate.queryForObject(
                "SELECT id FROM category WHERE name='it_structured_http_income'", Long.class);
        LoginUserContext.set(new LoginUserContext.LoginUser(userId, "it_structured_http"));
        jwt = jwtUtils.createToken(userId, "it_structured_http");
    }

    @AfterEach
    void tearDown() {
        if (client != null) {
            try {
                client.close();
            } catch (Exception ignored) {
                // ignore
            }
            client = null;
        }
        billBatchProperties.setStructuredEnabled(true);
        LoginUserContext.clear();
    }

    @Test
    void structuredTokenSubmitsSixRowsAndReceiptCanBeFoundByRequestKey() throws Exception {
        String token = createTokenViaJwt("本地整理", "write", true);
        client = clientFor(token);
        client.initialize();

        McpSchema.CallToolResult result = client.callTool(new McpSchema.CallToolRequest(
                "submit_structured_bills", sixRows("http-structured-1")));
        assertFalse(result.isError(), text(result));
        String body = text(result);
        assertTrue(body.contains("\"submittedCount\":6"), body);
        assertTrue(body.contains("\"incomeAmount\":\"10005.35\""), body);
        assertTrue(body.contains("\"expenseAmount\":\"112.35\""), body);
        assertTrue(body.contains("\"currency\":\"CNY\""), body);
        assertTrue(body.contains("\"billId\":\""), body);
        assertFalse(body.contains("sourceRef"), body);
        assertFalse(body.contains("remark"), body);
        assertFalse(body.contains("私有备注"), body);
        assertEquals(6, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));
        assertEquals(new BigDecimal("10893.00"), balance());

        McpSchema.CallToolResult receipt = client.callTool(new McpSchema.CallToolRequest(
                "get_structured_bill_receipt", Map.of("ledgerId", String.valueOf(ledgerId),
                        "requestKey", "http-structured-1")));
        assertFalse(receipt.isError(), text(receipt));
        assertTrue(text(receipt).contains("\"submittedCount\":6"), text(receipt));
        assertTrue(text(receipt).contains("\"billId\":\""), text(receipt));
        assertFalse(text(receipt).contains("sourceRef"), text(receipt));
        assertFalse(text(receipt).contains("remark"), text(receipt));
    }

    @Test
    void oldReadAndApplyScopesCannotSubmitOrReadStructuredReceipt() throws Exception {
        for (String scope : new String[]{"read", "bill_apply"}) {
            // read 经新签接口得到两档只读编码；bill_apply 已停止新签，用直接写入的兼容记录模拟
            String token = "read".equals(scope)
                    ? createTokenViaJwt("新只读", "read", false) : insertLegacyToken(scope);
            client = clientFor(token);
            client.initialize();
            McpSchema.CallToolResult denied = client.callTool(new McpSchema.CallToolRequest(
                    "submit_structured_bills", sixRows("http-denied-" + scope)));
            assertTrue(denied.isError(), scope);
            assertTrue(text(denied).contains("作用域"), text(denied));
            if (client != null) {
                client.close();
                client = null;
            }
        }
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));
        assertEquals(new BigDecimal("1000.00"), balance());
    }

    @Test
    void structuredSwitchOffDeniesExecutionEvenIfToolIsRegistered() throws Exception {
        String token = createTokenViaJwt("本地整理开关", "write", true);
        client = clientFor(token);
        client.initialize();
        billBatchProperties.setStructuredEnabled(false);
        try {
            McpSchema.CallToolResult denied = client.callTool(new McpSchema.CallToolRequest(
                    "submit_structured_bills", sixRows("http-switch-off")));
            assertTrue(denied.isError(), text(denied));
            assertTrue(text(denied).contains("未启用"), text(denied));
        } finally {
            billBatchProperties.setStructuredEnabled(true);
        }
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));
        assertEquals(new BigDecimal("1000.00"), balance());
    }

    @Test
    void missingSourceAndForeignCurrencyAreRejectedWithoutWrites() throws Exception {
        String token = createTokenViaJwt("本地整理参数", "write", true);
        client = clientFor(token);
        client.initialize();

        Map<String, Object> missingSource = sixRows("http-missing-source");
        firstRow(missingSource).remove("sourceRef");
        McpSchema.CallToolResult noSource = client.callTool(
                new McpSchema.CallToolRequest("submit_structured_bills", missingSource));
        assertTrue(noSource.isError(), text(noSource));
        assertTrue(text(noSource).contains("sourceRef"), text(noSource));

        Map<String, Object> foreign = sixRows("http-foreign");
        firstRow(foreign).put("currency", "USD");
        McpSchema.CallToolResult noCny = client.callTool(
                new McpSchema.CallToolRequest("submit_structured_bills", foreign));
        assertTrue(noCny.isError(), text(noCny));
        assertTrue(text(noCny).contains("人民币"), text(noCny));

        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill_batch", Integer.class));
        assertEquals(new BigDecimal("1000.00"), balance());
    }

    @Test
    void oldListBillBatchesHidesStructuredHeader() throws Exception {
        String structuredToken = insertLegacyToken("bill_structured");
        client = clientFor(structuredToken);
        client.initialize();
        McpSchema.CallToolResult submitted = client.callTool(new McpSchema.CallToolRequest(
                "submit_structured_bills", sixRows("http-old-list-structured")));
        assertFalse(submitted.isError(), text(submitted));
        client.close();
        client = null;

        jdbcTemplate.update("INSERT INTO bill_batch(id,user_id,ledger_id,source_type,source_account_alias,"
                        + "request_key,input_hash,content_hash,status,version,total_rows,ready_rows,pending_rows,"
                        + "excluded_rows,income_amount,expense_amount,unknown_amount,expires_time) "
                        + "VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,DATE_ADD(NOW(), INTERVAL 7 DAY))",
                9007199254744001L, userId, ledgerId, "ALIPAY_DETAIL", "raw-old-list-alias",
                "raw-old-list-key", "a".repeat(64), "b".repeat(64),
                0, 1, 1, 1, 0, 0, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);

        String oldToken = insertLegacyToken("bill_apply");
        client = clientFor(oldToken);
        client.initialize();
        McpSchema.CallToolResult listed = client.callTool(new McpSchema.CallToolRequest(
                "list_bill_batches", Map.of("ledgerId", String.valueOf(ledgerId), "pageSize", 100)));
        assertFalse(listed.isError(), text(listed));
        String body = text(listed);
        assertTrue(body.contains("\"total\":1"), body);
        assertTrue(body.contains("\"sourceType\":\"ALIPAY_DETAIL\""), body);
        assertFalse(body.contains("LOCAL_STRUCTURED"), body);
    }

    @Test
    void oldJwtReceiptEndpointDoesNotExposeStructuredRawReceipt() throws Exception {
        String token = createTokenViaJwt("本地整理回执边界", "write", true);
        client = clientFor(token);
        client.initialize();
        McpSchema.CallToolResult submitted = client.callTool(new McpSchema.CallToolRequest(
                "submit_structured_bills", sixRows("http-jwt-receipt-boundary")));
        assertFalse(submitted.isError(), text(submitted));
        String batchId = objectMapper.readTree(text(submitted)).path("batchId").asText();
        assertFalse(batchId.isEmpty(), text(submitted));

        String body = mockMvc.perform(get("/bill/batch/receipt")
                        .param("batchId", batchId)
                        .header("Authorization", "Bearer " + jwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ErrorCodeConstants.BILL_BATCH_STATUS_INVALID.getCode()))
                .andReturn().getResponse().getContentAsString();
        assertFalse(body.contains("\"receipt\""), body);
        assertFalse(body.contains("\"rows\""), body);
    }

    @Test
    void mergedTokenSubmitsStructuredRowsAndStillEnforcesLedgerSourceAndRevocation() throws Exception {
        String token = insertLegacyToken("bill_structured_exception");
        client = clientFor(token);
        client.initialize();

        McpSchema.CallToolResult result = client.callTool(new McpSchema.CallToolRequest(
                "submit_structured_bills", sixRows("merged-http-structured-1")));
        assertFalse(result.isError(), text(result));
        assertTrue(text(result).contains("\"submittedCount\":6"), text(result));
        assertEquals(6, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));

        // 跨账本（未包含在 Token 快照中）拒绝
        jdbcTemplate.update("INSERT INTO ledger(user_id,name,remark,sort,status) VALUES(?,?,?,?,?)",
                userId, "merged_other_ledger", "", 0, 0);
        Long otherLedgerId = jdbcTemplate.queryForObject(
                "SELECT id FROM ledger WHERE user_id=? AND name='merged_other_ledger'", Long.class, userId);
        Map<String, Object> foreign = sixRows("merged-http-foreign");
        foreign.put("ledgerId", String.valueOf(otherLedgerId));
        McpSchema.CallToolResult foreignDenied = client.callTool(
                new McpSchema.CallToolRequest("submit_structured_bills", foreign));
        assertTrue(foreignDenied.isError(), text(foreignDenied));
        assertTrue(text(foreignDenied).contains("账本"), text(foreignDenied));

        // 缺稳定来源身份拒绝，且不新增写入
        Map<String, Object> missingSource = sixRows("merged-http-missing-source");
        firstRow(missingSource).remove("sourceRef");
        McpSchema.CallToolResult sourceDenied = client.callTool(
                new McpSchema.CallToolRequest("submit_structured_bills", missingSource));
        assertTrue(sourceDenied.isError(), text(sourceDenied));
        assertTrue(text(sourceDenied).contains("sourceRef"), text(sourceDenied));
        assertEquals(6, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));

        // 撤销后下一次请求在传输层即被拒绝（401），不再执行工具
        String hash = cn.hutool.crypto.digest.DigestUtil.sha256Hex(token);
        jdbcTemplate.update("UPDATE system_mcp_token SET status=1 WHERE token_hash=?", hash);
        assertThrows(RuntimeException.class, () -> client.callTool(new McpSchema.CallToolRequest(
                "submit_structured_bills", sixRows("merged-http-revoked"))));
        assertEquals(6, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));
    }

    @Test
    void twoTierIssuanceEnforcesScopeIncludeRemarkAndWriteGate() throws Exception {
        // 旧 9 种 scope 停止新签（即使能力开关与风险同意均满足）
        Map<String, Object> legacy = new LinkedHashMap<>();
        legacy.put("name", "旧结构化");
        legacy.put("ledgerIds", List.of(String.valueOf(ledgerId)));
        legacy.put("scope", "bill_structured_exception");
        legacy.put("includeRemark", false);
        legacy.put("expiresDays", 30);
        legacy.put("riskConsent", true);
        postToken(legacy, ErrorCodeConstants.MCP_SCOPE_INVALID.getCode());

        // 两档必须显式声明备注出站（缓存旧前端只传 scope 时失败关闭）
        Map<String, Object> noRemarkFlag = new LinkedHashMap<>();
        noRemarkFlag.put("name", "缺备注开关");
        noRemarkFlag.put("ledgerIds", List.of(String.valueOf(ledgerId)));
        noRemarkFlag.put("scope", "read");
        noRemarkFlag.put("expiresDays", 30);
        postToken(noRemarkFlag, ErrorCodeConstants.MCP_INCLUDE_REMARK_REQUIRED.getCode());

        // 读写档总闸关闭时拒绝签发
        Map<String, Object> write = new LinkedHashMap<>();
        write.put("name", "读写签发");
        write.put("ledgerIds", List.of(String.valueOf(ledgerId)));
        write.put("scope", "write");
        write.put("includeRemark", false);
        write.put("expiresDays", 30);
        write.put("riskConsent", true);
        mcpWriteProperties.setEnabled(false);
        try {
            postToken(write, ErrorCodeConstants.MCP_WRITE_DISABLED.getCode());
        } finally {
            mcpWriteProperties.setEnabled(true);
        }
        // 总闸开启且显式同意后可签发，落库为内部两档编码
        assertEquals(1, createStoredScope(write));
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM system_mcp_token WHERE scope='bill_structured_exception'", Integer.class));
    }

    private int createStoredScope(Map<String, Object> body) throws Exception {
        mockMvc.perform(post("/user/mcp-token/create")
                        .header("Authorization", "Bearer " + jwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.scope").value("write"))
                .andExpect(jsonPath("$.data.includeRemark").value(false));
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM system_mcp_token WHERE scope='write'", Integer.class);
    }

    @Test
    void capabilityReportsStructuredSwitch() throws Exception {
        mockMvc.perform(get("/bill/batch/capability").header("Authorization", "Bearer " + jwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.enabled").value(true))
                .andExpect(jsonPath("$.data.mcpWriteEnabled").value(true))
                .andExpect(jsonPath("$.data.fastApplyEnabled").value(true))
                .andExpect(jsonPath("$.data.structuredEnabled").value(true));
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> firstRow(Map<String, Object> args) {
        return (Map<String, Object>) ((List<?>) args.get("rows")).get(0);
    }

    private void postToken(Map<String, Object> body, int expectedCode) throws Exception {
        mockMvc.perform(post("/user/mcp-token/create")
                        .header("Authorization", "Bearer " + jwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(expectedCode));
    }

    private String createTokenViaJwt(String name, String scope, boolean consent) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("ledgerIds", List.of(String.valueOf(ledgerId)));
        body.put("scope", scope);
        // 两档签发必须显式声明备注出站（此处统一不勾备注）
        body.put("includeRemark", false);
        body.put("expiresDays", 30);
        if (consent) {
            body.put("riskConsent", true);
        }
        String response = mockMvc.perform(post("/user/mcp-token/create")
                        .header("Authorization", "Bearer " + jwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.scope").value(scope))
                .andExpect(jsonPath("$.data.includeRemark").value(false))
                .andReturn().getResponse().getContentAsString();
        JsonNode data = objectMapper.readTree(response).path("data");
        String token = data.path("token").asText();
        assertNotNull(token);
        assertTrue(token.startsWith("bmcp_"));
        return token;
    }

    private String insertLegacyToken(String scope) {
        String token = "bmcp_legacy_" + System.nanoTime();
        String hash = cn.hutool.crypto.digest.DigestUtil.sha256Hex(token);
        jdbcTemplate.update("INSERT INTO system_mcp_token(user_id,name,token_hash,token_prefix,ledger_ids,scope,"
                        + "expires_time,status) VALUES(?,?,?,?,?,?,DATE_ADD(NOW(), INTERVAL 30 DAY),0)",
                userId, "legacy-" + scope, hash, token.substring(0, 12), "[" + ledgerId + "]", scope);
        return token;
    }

    private McpSyncClient clientFor(String token) {
        return McpClient.sync(HttpClientStreamableHttpTransport.builder("http://localhost:" + port)
                        .endpoint("/mcp")
                        .customizeRequest(b -> b.header("Authorization", "Bearer " + token))
                        .build())
                .requestTimeout(Duration.ofSeconds(20))
                .build();
    }

    private String text(McpSchema.CallToolResult result) {
        return ((McpSchema.TextContent) result.content().get(0)).text();
    }

    private BigDecimal balance() {
        return jdbcTemplate.queryForObject("SELECT balance FROM wallet WHERE id=?", BigDecimal.class, walletId);
    }

    private Map<String, Object> sixRows(String requestKey) {
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("ledgerId", String.valueOf(ledgerId));
        args.put("requestKey", requestKey);
        args.put("sourcePlatform", "ALIPAY");
        args.put("sourceAccountRef", "acct-redacted-http");
        List<Map<String, Object>> rows = new ArrayList<>();
        rows.add(row("http-txn-1", "10000.00", "income", "2026-09-30 09:00:00", "工资"));
        rows.add(row("http-txn-2", "2.35", "income", "2026-09-30 12:00:00", "利息"));
        rows.add(row("http-txn-3", "12.34", "expense", "2026-10-01 08:00:00", "早餐"));
        rows.add(row("http-txn-4", "0.01", "expense", "2026-10-01 09:00:00", "私有备注"));
        rows.add(row("http-txn-5", "3.00", "income", "2026-10-01 10:00:00", "劳务收入"));
        rows.add(row("http-txn-6", "100.00", "expense", "2026-10-01 11:00:00", "购物"));
        args.put("rows", rows);
        return args;
    }

    private Map<String, Object> row(String sourceRef, String amount, String direction, String occurredAt,
                                    String remark) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("occurredAt", occurredAt);
        row.put("amount", amount);
        row.put("direction", direction);
        row.put("currency", "CNY");
        row.put("categoryId", String.valueOf("income".equals(direction) ? incomeCategoryId : expenseCategoryId));
        row.put("walletId", String.valueOf(walletId));
        row.put("sourceRef", sourceRef);
        row.put("remark", remark);
        return row;
    }
}
