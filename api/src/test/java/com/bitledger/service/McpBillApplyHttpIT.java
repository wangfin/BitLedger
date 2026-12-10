package com.bitledger.service;

import com.bitledger.config.BillBatchProperties;
import com.bitledger.pojo.vo.BillBatchUploadVO;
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
import java.nio.charset.Charset;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 端到端（真实 Spring/嵌入式 Tomcat + 真实 MySQL 3317 + 真实 MCP Java SDK HTTP）：
 * 本人 JWT 创建两档授权（write 用于写路径，read 用于只读路径）→ MCP 精确选集写账 → 稳定回执；
 * 旧 read/bill_import Token 不能调用新写/回执；有据例外只在旧例外授权下写入（新 write 档不含例外）。
 */
@SpringBootTest(classes = com.bitledger.Application.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "spring.autoconfigure.exclude=com.github.xiaoymin.knife4j.spring.configuration.Knife4jAutoConfiguration",
                "bitledger.mcp.enabled=true",
                "bitledger.mcp-write.enabled=true"
        })
@AutoConfigureMockMvc
@ActiveProfiles("test")
class McpBillApplyHttpIT {

    private static final Charset GB18030 = Charset.forName("GB18030");

    @LocalServerPort
    private int port;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private BillBatchService billBatchService;

    @Autowired
    private JwtUtils jwtUtils;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private BillBatchProperties billBatchProperties;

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
                "it_apply_http", "x", "it", 0, "A");
        userId = jdbcTemplate.queryForObject("SELECT id FROM system_user WHERE username='it_apply_http'", Long.class);
        jdbcTemplate.update("INSERT INTO ledger(user_id,name,remark,sort,status) VALUES(?,?,?,?,?)",
                userId, "it_apply_http_ledger", "secret-ledger-remark", 0, 0);
        ledgerId = jdbcTemplate.queryForObject("SELECT id FROM ledger WHERE user_id=? AND name='it_apply_http_ledger'",
                Long.class, userId);
        jdbcTemplate.update("INSERT INTO wallet(ledger_id,name,balance,currency,type,`group`,status) VALUES(?,?,?,?,?,?,?)",
                ledgerId, "it_apply_http_wallet", new BigDecimal("500.00"), "CNY", 12, 1, 0);
        walletId = jdbcTemplate.queryForObject("SELECT id FROM wallet WHERE ledger_id=? AND name='it_apply_http_wallet'",
                Long.class, ledgerId);
        jdbcTemplate.update("INSERT INTO category(ledger_id,parent_id,name,type,status) VALUES(?,?,?,?,?)",
                0L, 0L, "it_apply_http_expense", 1, 0);
        expenseCategoryId = jdbcTemplate.queryForObject(
                "SELECT id FROM category WHERE name='it_apply_http_expense'", Long.class);
        jdbcTemplate.update("INSERT INTO category(ledger_id,parent_id,name,type,status) VALUES(?,?,?,?,?)",
                0L, 0L, "it_apply_http_income", 2, 0);
        incomeCategoryId = jdbcTemplate.queryForObject(
                "SELECT id FROM category WHERE name='it_apply_http_income'", Long.class);
        LoginUserContext.set(new LoginUserContext.LoginUser(userId, "it_apply_http"));
        jwt = jwtUtils.createToken(userId, "it_apply_http");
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
        LoginUserContext.clear();
    }

    @Test
    void jwtCreatesApplyTokenThenMcpSdkWritesSelectedRowsAndReplaysReceipt() throws Exception {
        BillBatchUploadVO batch = uploadDetail(detailRow("10.00", "TXN-APPLY-HTTP-1"));
        String token = createTokenViaJwt("精确选集", "write", true);
        client = clientFor(token);
        client.initialize();

        McpSchema.CallToolResult result = client.callTool(new McpSchema.CallToolRequest(
                "apply_bill_import", applyArgs(batch, "apply-http-1",
                        item(1, expenseCategoryId, walletId, null))));
        assertFalse(result.isError(), text(result));
        String text = text(result);
        assertTrue(text.contains("\"submittedCount\":1"), text);
        assertTrue(text.contains("\"expenseAmount\":\"10.00\""), text);
        assertTrue(text.contains("\"billId\":\""), text);
        assertFalse(text.contains("summary"), text);
        assertFalse(text.contains("secret-ledger-remark"), text);

        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));
        assertEquals(new BigDecimal("490.00"), balance());

        McpSchema.CallToolResult retry = client.callTool(new McpSchema.CallToolRequest(
                "apply_bill_import", applyArgs(batch, "apply-http-1",
                        item(1, expenseCategoryId, walletId, null))));
        assertFalse(retry.isError(), text(retry));
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));
        assertEquals(new BigDecimal("490.00"), balance());

        McpSchema.CallToolResult receipt = client.callTool(new McpSchema.CallToolRequest(
                "get_bill_import_receipt", Map.of("batchId", String.valueOf(batch.getBatchId()),
                        "requestKey", "apply-http-1")));
        assertFalse(receipt.isError(), text(receipt));
        assertTrue(text(receipt).contains("\"submittedCount\":1"), text(receipt));
    }

    @Test
    void mcpExternalExpenseRowsWriteOnlyExplicitWechatTransferWithChosenWallet() throws Exception {
        jdbcTemplate.update("INSERT INTO wallet(ledger_id,name,balance,currency,type,`group`,status) VALUES(?,?,?,?,?,?,?)",
                ledgerId, "mcp-transfer-A", new BigDecimal("1000.00"), "CNY", 13, 1, 0);
        jdbcTemplate.update("INSERT INTO wallet(ledger_id,name,balance,currency,type,`group`,status) VALUES(?,?,?,?,?,?,?)",
                ledgerId, "mcp-transfer-B", new BigDecimal("1000.00"), "CNY", 13, 1, 0);
        Long walletA = jdbcTemplate.queryForObject(
                "SELECT id FROM wallet WHERE ledger_id=? AND name='mcp-transfer-A'", Long.class, ledgerId);
        Long walletB = jdbcTemplate.queryForObject(
                "SELECT id FROM wallet WHERE ledger_id=? AND name='mcp-transfer-B'", Long.class, ledgerId);
        BillBatchUploadVO batch = billBatchService.upload(
                xlsxWechatTransfer("已转账", "188.50", "售后收款方", "WX-MCP-TRANSFER-1"),
                "mcp-transfer.xlsx", ledgerId, "微信-MCP转账", null);
        com.bitledger.pojo.bo.BillBatchPrepareBO prepare = new com.bitledger.pojo.bo.BillBatchPrepareBO();
        prepare.setBatchId(batch.getBatchId());
        prepare.setExpectedVersion(batch.getVersion());
        prepare.setRequestKey("mcp-transfer-prep-1");
        com.bitledger.pojo.bo.BillBatchPrepareBO.Mapping mapping = new com.bitledger.pojo.bo.BillBatchPrepareBO.Mapping();
        mapping.setRowNo(1);
        mapping.setCategoryId(expenseCategoryId);
        mapping.setWalletId(walletA);
        prepare.setMappings(List.of(mapping));
        com.bitledger.pojo.vo.BillBatchVO prepared = billBatchService.prepare(prepare);

        String token = createTokenViaJwt("微信转账确认", "write", true);
        client = clientFor(token);
        client.initialize();
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("batchId", String.valueOf(batch.getBatchId()));
        args.put("expectedVersion", prepared.getVersion());
        args.put("contentHash", prepared.getContentHash());
        args.put("requestKey", "mcp-transfer-apply-1");
        Map<String, Object> item = item(1, expenseCategoryId, walletA, null);
        args.put("rows", List.of(item));
        args.put("externalExpenseRows", List.of(item));
        McpSchema.CallToolResult result = client.callTool(new McpSchema.CallToolRequest("apply_bill_import", args));
        assertFalse(result.isError(), text(result));
        assertTrue(text(result).contains("\"submittedCount\":1"), text(result));
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));
        assertEquals(new BigDecimal("811.50"), jdbcTemplate.queryForObject(
                "SELECT balance FROM wallet WHERE id=?", BigDecimal.class, walletA));
        assertEquals(new BigDecimal("1000.00"), jdbcTemplate.queryForObject(
                "SELECT balance FROM wallet WHERE id=?", BigDecimal.class, walletB));
        assertEquals(new BigDecimal("500.00"), balance());
    }

    @Test
    void oldReadAndImportTokensCannotApplyOrReadApplyReceipt() throws Exception {
        BillBatchUploadVO batch = uploadDetail(detailRow("10.00", "TXN-APPLY-HTTP-2"));

        // read 经新签接口得到两档只读编码；read_with_remark / bill_import 已停止新签，用直接写入的兼容记录模拟
        for (String scope : new String[]{"read", "read_with_remark", "bill_import"}) {
            String token = "read".equals(scope)
                    ? createTokenViaJwt("新只读", "read", false) : insertLegacyToken(scope);
            client = clientFor(token);
            client.initialize();
            McpSchema.CallToolResult denied = client.callTool(new McpSchema.CallToolRequest(
                    "apply_bill_import", applyArgs(batch, "apply-http-2",
                            item(1, expenseCategoryId, walletId, null))));
            assertTrue(denied.isError(), scope);
            assertTrue(text(denied).contains("作用域"), text(denied));
            if (client != null) {
                client.close();
                client = null;
            }
        }
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));
        assertEquals(new BigDecimal("500.00"), balance());
    }

    @Test
    void writeTierTokenCannotSelectUnknownTypeExceptionRows() throws Exception {
        BillBatchUploadVO batch = uploadFlow(
                flowRow("现金奖励", "收入", "1.00", "交易成功", "", "", "TXN-WRITE-EV-1"));
        String token = createTokenViaJwt("读写档", "write", true);
        client = clientFor(token);
        client.initialize();

        McpSchema.CallToolResult denied = client.callTool(new McpSchema.CallToolRequest(
                "apply_bill_import", applyArgs(batch, "write-exception-1",
                        item(1, incomeCategoryId, walletId, "CASH_REWARD"))));
        assertTrue(denied.isError(), text(denied));
        assertTrue(text(denied).contains("例外"), text(denied));
        // 新 write 档不给 UNKNOWN_TYPE 例外：整次拒绝、不写账、不动余额
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));
        assertEquals(new BigDecimal("500.00"), balance());
    }

    @Test
    void exceptionScopeCanWriteOnlyEvidenceRowsExplicitlySelected() throws Exception {
        BillBatchUploadVO batch = uploadFlow(
                flowRow("现金奖励", "收入", "1.00", "交易成功", "", "", "TXN-APPLY-EV-HTTP-1"),
                flowRow("现金奖励", "收入", "5.00", "交易成功", "", "优惠券奖励", "TXN-APPLY-EV-HTTP-2"));
        String token = insertLegacyToken("bill_apply_exception");
        client = clientFor(token);
        client.initialize();

        McpSchema.CallToolResult result = client.callTool(new McpSchema.CallToolRequest(
                "apply_bill_import", applyArgs(batch, "apply-http-ev",
                        item(1, incomeCategoryId, walletId, "CASH_REWARD"),
                        item(2, incomeCategoryId, walletId, "CASH_REWARD"))));
        assertFalse(result.isError(), text(result));
        String text = text(result);
        assertTrue(text.contains("\"submittedCount\":1"), text);
        assertTrue(text.contains("\"incomeAmount\":\"1.00\""), text);
        assertTrue(text.contains("EXCEPTION_NOT_APPLICABLE") || text.contains("UNKNOWN_TYPE"), text);
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));
        assertEquals(new BigDecimal("501.00"), balance());
    }

    @Test
    void mergedDailyTokenAppliesNormalRowsAndEvidenceException() throws Exception {
        BillBatchUploadVO normal = uploadDetail(detailRow("10.00", "TXN-UNIFIED-APPLY-1"));
        BillBatchUploadVO evidence = uploadFlow(
                flowRow("现金奖励", "收入", "1.00", "交易成功", "", "", "TXN-UNIFIED-EV-1"));
        String token = insertLegacyToken("bill_structured_exception");
        client = clientFor(token);
        client.initialize();

        McpSchema.CallToolResult ledgers = client.callTool(
                new McpSchema.CallToolRequest("list_authorized_ledgers", Map.of()));
        assertFalse(ledgers.isError(), text(ledgers));
        assertTrue(text(ledgers).contains(String.valueOf(ledgerId)), text(ledgers));
        assertFalse(text(ledgers).contains("secret-ledger-remark"), text(ledgers));

        McpSchema.CallToolResult normalResult = client.callTool(new McpSchema.CallToolRequest(
                "apply_bill_import", applyArgs(normal, "unified-apply-normal",
                        item(1, expenseCategoryId, walletId, null))));
        assertFalse(normalResult.isError(), text(normalResult));
        assertTrue(text(normalResult).contains("\"submittedCount\":1"), text(normalResult));

        McpSchema.CallToolResult exceptionResult = client.callTool(new McpSchema.CallToolRequest(
                "apply_bill_import", applyArgs(evidence, "unified-apply-exception",
                        item(1, incomeCategoryId, walletId, "CASH_REWARD"))));
        assertFalse(exceptionResult.isError(), text(exceptionResult));
        assertTrue(text(exceptionResult).contains("\"submittedCount\":1"), text(exceptionResult));
        assertTrue(text(exceptionResult).contains("\"incomeAmount\":\"1.00\""), text(exceptionResult));

        McpSchema.CallToolResult structured = client.callTool(new McpSchema.CallToolRequest(
                "submit_structured_bills", structuredArgs("unified-structured-1", "3.00")));
        assertFalse(structured.isError(), text(structured));
        assertTrue(text(structured).contains("\"submittedCount\":1"), text(structured));
        McpSchema.CallToolResult structuredReceipt = client.callTool(new McpSchema.CallToolRequest(
                "get_structured_bill_receipt", Map.of("ledgerId", String.valueOf(ledgerId),
                        "requestKey", "unified-structured-1")));
        assertFalse(structuredReceipt.isError(), text(structuredReceipt));
        assertTrue(text(structuredReceipt).contains("\"submittedCount\":1"), text(structuredReceipt));

        assertEquals(3, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));
        assertEquals(new BigDecimal("488.00"), balance());
    }

    @Test
    void mergedTokenWriteBoundariesFollowPerCapabilitySwitches() throws Exception {
        String token = insertLegacyToken("bill_structured_exception");
        String legacyExceptionToken = insertLegacyToken("bill_apply_exception");
        client = clientFor(token);
        client.initialize();

        // 关闭 structured：结构化提交与合并 scope 的显式例外都拒绝；合并 Token 的普通选集仍可用；
        // 旧 bill_apply_exception 的例外不受 structured 开关联动。
        billBatchProperties.setStructuredEnabled(false);
        try {
            McpSchema.CallToolResult structuredDenied = client.callTool(new McpSchema.CallToolRequest(
                    "submit_structured_bills", structuredArgs("boundary-structured-off", "1.00")));
            assertTrue(structuredDenied.isError(), text(structuredDenied));
            assertTrue(text(structuredDenied).contains("未启用"), text(structuredDenied));

            BillBatchUploadVO mergedEvidence = uploadFlow(
                    flowRow("现金奖励", "收入", "4.00", "交易成功", "", "", "TXN-BOUNDARY-E1"));
            McpSchema.CallToolResult mergedExceptionDenied = client.callTool(new McpSchema.CallToolRequest(
                    "apply_bill_import", applyArgs(mergedEvidence, "boundary-exception-structured-off",
                            item(1, incomeCategoryId, walletId, "CASH_REWARD"))));
            assertTrue(mergedExceptionDenied.isError(), text(mergedExceptionDenied));
            assertTrue(text(mergedExceptionDenied).contains("结构化"), text(mergedExceptionDenied));
            assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));

            BillBatchUploadVO normalAfterStructuredOff = uploadDetail(detailRow("2.00", "TXN-BOUNDARY-N1"));
            McpSchema.CallToolResult normal1 = client.callTool(new McpSchema.CallToolRequest(
                    "apply_bill_import", applyArgs(normalAfterStructuredOff, "boundary-normal-1",
                            item(1, expenseCategoryId, walletId, null))));
            assertFalse(normal1.isError(), text(normal1));

            McpSyncClient legacyClient = clientFor(legacyExceptionToken);
            try {
                legacyClient.initialize();
                BillBatchUploadVO legacyEvidence = uploadFlow(
                        flowRow("现金奖励", "收入", "5.00", "交易成功", "", "", "TXN-BOUNDARY-E2"));
                McpSchema.CallToolResult legacyException = legacyClient.callTool(new McpSchema.CallToolRequest(
                        "apply_bill_import", applyArgs(legacyEvidence, "boundary-legacy-exception",
                                item(1, incomeCategoryId, walletId, "CASH_REWARD"))));
                assertFalse(legacyException.isError(), text(legacyException));
                assertTrue(text(legacyException).contains("\"submittedCount\":1"), text(legacyException));
            } finally {
                legacyClient.close();
            }
        } finally {
            billBatchProperties.setStructuredEnabled(true);
        }

        // 恢复 structured 后，合并 scope 的有据例外可写
        BillBatchUploadVO evidenceAfterRestore = uploadFlow(
                flowRow("现金奖励", "收入", "6.00", "交易成功", "", "", "TXN-BOUNDARY-E3"));
        McpSchema.CallToolResult mergedExceptionAfterRestore = client.callTool(new McpSchema.CallToolRequest(
                "apply_bill_import", applyArgs(evidenceAfterRestore, "boundary-exception-restored",
                        item(1, incomeCategoryId, walletId, "CASH_REWARD"))));
        assertFalse(mergedExceptionAfterRestore.isError(), text(mergedExceptionAfterRestore));

        // 关闭 exception：例外选择被拒，普通精确选集不受影响
        billBatchProperties.setUnknownTypeExceptionEnabled(false);
        try {
            BillBatchUploadVO evidence = uploadFlow(
                    flowRow("现金奖励", "收入", "7.00", "交易成功", "", "", "TXN-BOUNDARY-E4"));
            McpSchema.CallToolResult denied = client.callTool(new McpSchema.CallToolRequest(
                    "apply_bill_import", applyArgs(evidence, "boundary-exception-off",
                            item(1, incomeCategoryId, walletId, "CASH_REWARD"))));
            assertTrue(denied.isError(), text(denied));
            assertTrue(text(denied).contains("例外"), text(denied));
        } finally {
            billBatchProperties.setUnknownTypeExceptionEnabled(true);
        }
        BillBatchUploadVO normalAfterExceptionOff = uploadDetail(detailRow("3.00", "TXN-BOUNDARY-N2"));
        McpSchema.CallToolResult normal2 = client.callTool(new McpSchema.CallToolRequest(
                "apply_bill_import", applyArgs(normalAfterExceptionOff, "boundary-normal-2",
                        item(1, expenseCategoryId, walletId, null))));
        assertFalse(normal2.isError(), text(normal2));

        // 关闭 fast：精确选集与例外的执行入口一并拒绝；structured 仍按其独立开关可用
        billBatchProperties.setFastApplyEnabled(false);
        try {
            BillBatchUploadVO normal = uploadDetail(detailRow("4.00", "TXN-BOUNDARY-N3"));
            McpSchema.CallToolResult denied = client.callTool(new McpSchema.CallToolRequest(
                    "apply_bill_import", applyArgs(normal, "boundary-fast-off",
                            item(1, expenseCategoryId, walletId, null))));
            assertTrue(denied.isError(), text(denied));
            assertTrue(text(denied).contains("快速入账"), text(denied));
        } finally {
            billBatchProperties.setFastApplyEnabled(true);
        }
        McpSchema.CallToolResult structuredAfterFastOff = client.callTool(new McpSchema.CallToolRequest(
                "submit_structured_bills", structuredArgs("boundary-structured-after-fast-off", "8.00")));
        assertFalse(structuredAfterFastOff.isError(), text(structuredAfterFastOff));

        // 500 - 2 + 5 + 6 - 3 - 8 = 498；实际写入 5 笔
        assertEquals(5, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));
        assertEquals(new BigDecimal("498.00"), balance());
    }

    @Test
    void oldStructuredTokenStillHasNoExceptionCapability() throws Exception {
        BillBatchUploadVO evidence = uploadFlow(
                flowRow("现金奖励", "收入", "1.00", "交易成功", "", "", "TXN-UNIFIED-EV-OLD"));
        String token = insertLegacyToken("bill_structured");
        client = clientFor(token);
        client.initialize();

        McpSchema.CallToolResult denied = client.callTool(new McpSchema.CallToolRequest(
                "apply_bill_import", applyArgs(evidence, "unified-old-no-exception",
                        item(1, incomeCategoryId, walletId, "CASH_REWARD"))));
        assertTrue(denied.isError(), text(denied));
        assertTrue(text(denied).contains("例外"), text(denied));
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));
        assertEquals(new BigDecimal("500.00"), balance());
    }

    @Test
    void capabilityReportsFastApplyAndExceptionSwitches() throws Exception {
        mockMvc.perform(get("/bill/batch/capability").header("Authorization", "Bearer " + jwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.enabled").value(true))
                .andExpect(jsonPath("$.data.fastApplyEnabled").value(true))
                .andExpect(jsonPath("$.data.unknownTypeExceptionEnabled").value(true));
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

    private byte[] xlsxWechatTransfer(String status, String amount, String payee, String txn) {
        try (org.apache.poi.xssf.usermodel.XSSFWorkbook wb = new org.apache.poi.xssf.usermodel.XSSFWorkbook();
             java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
            org.apache.poi.ss.usermodel.Sheet sheet = wb.createSheet("账单");
            for (int i = 0; i < 15; i++) {
                sheet.createRow(i).createCell(0).setCellValue("说明");
            }
            String[] header = {"交易时间", "交易类型", "交易对方", "商品", "收/支", "金额(元)",
                    "支付方式", "当前状态", "交易单号", "商户单号", "备注"};
            org.apache.poi.ss.usermodel.Row headerRow = sheet.createRow(15);
            for (int i = 0; i < header.length; i++) {
                headerRow.createCell(i).setCellValue(header[i]);
            }
            org.apache.poi.ss.usermodel.Row data = sheet.createRow(16);
            String[] values = {"2026-12-02 09:00:00", "转账", payee, "售后", "支出", amount,
                    "零钱", status, txn, "M-" + txn, ""};
            for (int i = 0; i < values.length; i++) {
                data.createCell(i).setCellValue(values[i]);
            }
            wb.write(out);
            return out.toByteArray();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private Map<String, Object> item(int rowNo, Long categoryId, Long walletId, String exception) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("rowNo", rowNo);
        item.put("categoryId", String.valueOf(categoryId));
        item.put("walletId", String.valueOf(walletId));
        if (exception != null) {
            item.put("exception", exception);
        }
        return item;
    }

    private Map<String, Object> applyArgs(BillBatchUploadVO batch, String requestKey, Map<String, Object>... rows) {
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("batchId", String.valueOf(batch.getBatchId()));
        args.put("expectedVersion", batch.getVersion());
        args.put("contentHash", batch.getContentHash());
        args.put("requestKey", requestKey);
        args.put("rows", List.of(rows));
        return args;
    }

    private Map<String, Object> structuredArgs(String requestKey, String amount) {
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("ledgerId", String.valueOf(ledgerId));
        args.put("requestKey", requestKey);
        args.put("sourcePlatform", "SYNTH");
        args.put("sourceAccountRef", "unified-http");
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("occurredAt", "2026-10-03 09:00:00");
        row.put("amount", amount);
        row.put("direction", "expense");
        row.put("currency", "CNY");
        row.put("categoryId", String.valueOf(expenseCategoryId));
        row.put("walletId", String.valueOf(walletId));
        row.put("sourceRef", requestKey + "-source");
        args.put("rows", List.of(row));
        return args;
    }

    private String detailRow(String amount, String txn) {
        return "2026-10-01 10:00:00,餐饮美食,甲,acc,说明,支出," + amount
                + ",余额,交易成功," + txn + ",M1,备注,";
    }

    private BillBatchUploadVO uploadDetail(String... rows) {
        LoginUserContext.set(new LoginUserContext.LoginUser(userId, "it_apply_http"));
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 23; i++) {
            sb.append("说明\n");
        }
        sb.append("交易时间,交易分类,交易对方,对方账号,商品说明,收/支,金额,收/付款方式,交易状态,交易订单号,商家订单号,备注,\n");
        for (String row : rows) {
            sb.append(row).append('\n');
        }
        return billBatchService.upload(sb.toString().getBytes(GB18030), "apply-http.csv", ledgerId,
                "支付宝-HTTP-精确选集", null);
    }

    private String flowRow(String type, String direction, String amount, String status, String fund,
                           String remark, String txn) {
        return txn + ",M1,2026-10-02 10:00:00,,,支付宝网站," + type + ",平台,商品," + amount + ","
                + direction + "," + status + ",0.00,0.00," + remark + "," + fund;
    }

    private BillBatchUploadVO uploadFlow(String... rows) {
        LoginUserContext.set(new LoginUserContext.LoginUser(userId, "it_apply_http"));
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 23; i++) {
            sb.append("说明\n");
        }
        sb.append("交易号,商家订单号,交易创建时间,付款时间,最近修改时间,交易来源地,类型,交易对方,商品名称,")
                .append("金额（元）,收/支,交易状态,服务费（元）,成功退款（元）,备注,资金状态\n");
        for (String row : rows) {
            sb.append(row).append('\n');
        }
        return billBatchService.upload(sb.toString().getBytes(GB18030), "apply-http-flow.csv", ledgerId,
                "支付宝-HTTP-流水", null);
    }
}
