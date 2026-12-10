package com.bitledger.service;

import com.bitledger.pojo.vo.BillBatchUploadVO;
import com.bitledger.service.impl.BillBatchParser;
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
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 本地受限接入真实 HTTP 端到端：无网站 JWT 上传（MCP Token 原始字节）→ 草稿 → list/preview/prepare/commit。
 * <p>真实隔离 MySQL 3317；>2^53 账本 ID 全程字符串；上传只建草稿，commit 复用既有金融事务。
 */
@SpringBootTest(classes = com.bitledger.Application.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "spring.autoconfigure.exclude=com.github.xiaoymin.knife4j.spring.configuration.Knife4jAutoConfiguration",
                "bitledger.mcp.enabled=true",
                "bitledger.mcp-write.enabled=true",
                "bitledger.bill-batch.enabled=true",
                "bitledger.bill-batch.autonomous-enabled=true",
                "bitledger.bill-batch.ingress-enabled=true"
        })
@AutoConfigureMockMvc
@ActiveProfiles("test")
class McpBillIngressHttpIT {

    private static final long BIG_LEDGER_ID = 9007199254740993L;
    private static final String BIG_LEDGER = String.valueOf(BIG_LEDGER_ID);
    private static final Charset GB18030 = Charset.forName("GB18030");
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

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
    private com.bitledger.config.McpWriteProperties mcpWriteProperties;

    private McpSyncClient client;
    private Long userId;
    private Long walletId;
    private Long categoryId;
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
                "it_ingress_user", "x", "it", 0, "A");
        userId = jdbcTemplate.queryForObject("SELECT id FROM system_user WHERE username='it_ingress_user'", Long.class);
        jdbcTemplate.update("INSERT INTO ledger(id,user_id,name,remark,sort,status) VALUES(?,?,?,?,?,?)",
                BIG_LEDGER_ID, userId, "it_ingress_ledger", "", 0, 0);
        jdbcTemplate.update("INSERT INTO wallet(ledger_id,name,balance,currency,type,`group`,status) VALUES(?,?,?,?,?,?,?)",
                BIG_LEDGER_ID, "it_ingress_wallet", new BigDecimal("1000.00"), "CNY", 12, 1, 0);
        walletId = jdbcTemplate.queryForObject("SELECT id FROM wallet WHERE ledger_id=? AND name='it_ingress_wallet'",
                Long.class, BIG_LEDGER_ID);
        jdbcTemplate.update("INSERT INTO category(ledger_id,parent_id,name,type,status) VALUES(?,?,?,?,?)",
                0L, 0L, "it_ingress_expense", 1, 0);
        categoryId = jdbcTemplate.queryForObject("SELECT id FROM category WHERE name='it_ingress_expense'", Long.class);
        LoginUserContext.set(new LoginUserContext.LoginUser(userId, "it_ingress_user"));
        jwt = jwtUtils.createToken(userId, "it_ingress_user");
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
    void mergedDailyTokenCanUploadAndDiscoverBatches() throws Exception {
        // 合并型 scope 已停止新签：用直接写入的兼容记录回归其既有上传/发现能力
        String token = insertLegacyToken("bill_structured_exception");
        byte[] csv = alipayDetail(
                "2026-09-01 10:00:00,餐饮美食,甲,acc,说明,支出,8.88,余额,交易成功,TXN-UNIFIED-ING-1,M1,备注,");
        HttpResponse<String> up = upload(token, BIG_LEDGER, "合成账户", "unified-ingress-key", csv);
        assertEquals(200, up.statusCode(), up.body());
        String batchId = objectMapper.readTree(up.body()).path("batchId").asText();
        assertTrue(batchId.matches("[0-9]+"));

        client = clientFor(token);
        client.initialize();
        McpSchema.CallToolResult listed = client.callTool(new McpSchema.CallToolRequest(
                "list_bill_batches", Map.of("ledgerId", BIG_LEDGER, "pageSize", 20)));
        assertFalse(listed.isError(), text(listed));
        assertTrue(text(listed).contains("\"batchId\":\"" + batchId + "\""), text(listed));
    }

    @Test
    void uploadWithoutWebsiteJwtListPreviewPrepareCommitAndRetry() throws Exception {
        String token = createImportToken();
        byte[] csv = alipayDetail(
                "2026-09-01 10:00:00,餐饮美食,甲,acc,说明,支出,12.34,余额,交易成功,TXN-ING-1,M1,备注,",
                "2026-09-02 10:00:00,退款,乙,acc,说明,支出,5.00,余额,交易成功,TXN-ING-2,M2,备注,");
        HttpResponse<String> up = upload(token, BIG_LEDGER, "合成账户", "ingress-key-1", csv);
        assertEquals(200, up.statusCode(), up.body());
        JsonNode batch = objectMapper.readTree(up.body());
        assertEquals("ok", batch.path("status").asText());
        String batchId = batch.path("batchId").asText();
        assertTrue(batchId.matches("[0-9]+"));
        assertEquals(1, batch.path("version").asInt());
        assertEquals(2, batch.path("totalRows").asInt());
        assertEquals(2, batch.path("pendingRows").asInt());
        assertFalse(up.body().contains("incomeAmount"));
        assertFalse(up.body().contains("rows"));

        // 同 key 重试返回同一草稿，不重复建批
        HttpResponse<String> retry = upload(token, BIG_LEDGER, "合成账户", "ingress-key-1", csv);
        assertEquals(200, retry.statusCode());
        assertEquals(batchId, objectMapper.readTree(retry.body()).path("batchId").asText());
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill_batch WHERE ledger_id=?",
                Integer.class, BIG_LEDGER_ID));

        client = clientFor(token);
        client.initialize();
        McpSchema.CallToolResult listed = client.callTool(new McpSchema.CallToolRequest(
                "list_bill_batches", Map.of("ledgerId", BIG_LEDGER, "pageSize", 20)));
        assertFalse(listed.isError(), text(listed));
        String listText = text(listed);
        assertTrue(listText.contains("\"batchId\":\"" + batchId + "\""), listText);
        assertTrue(listText.contains("\"ledgerId\":\"" + BIG_LEDGER + "\""), listText);
        assertFalse(listText.contains("\"rows\""));
        assertFalse(listText.contains("incomeAmount"));

        McpSchema.CallToolResult preview = client.callTool(new McpSchema.CallToolRequest(
                "preview_bill_batch", Map.of("batchId", batchId, "pageSize", 20)));
        assertFalse(preview.isError(), text(preview));
        JsonNode previewJson = objectMapper.readTree(text(preview));
        int version = previewJson.path("version").asInt();
        String contentHash = previewJson.path("contentHash").asText();

        Map<String, Object> mapping = new LinkedHashMap<>();
        mapping.put("rowNo", 1);
        mapping.put("categoryId", categoryId);
        mapping.put("walletId", walletId);
        McpSchema.CallToolResult prepared = client.callTool(new McpSchema.CallToolRequest(
                "prepare_bill_batch", Map.of("batchId", batchId, "expectedVersion", version,
                        "mappings", List.of(mapping))));
        assertFalse(prepared.isError(), text(prepared));
        JsonNode preparedJson = objectMapper.readTree(text(prepared));
        int preparedVersion = preparedJson.path("version").asInt();
        String preparedHash = preparedJson.path("contentHash").asText();

        McpSchema.CallToolResult committed = client.callTool(new McpSchema.CallToolRequest(
                "commit_bill_batch", Map.of("batchId", batchId, "expectedVersion", preparedVersion,
                        "contentHash", preparedHash)));
        assertFalse(committed.isError(), text(committed));
        JsonNode receipt = objectMapper.readTree(text(committed));
        assertEquals(1, receipt.path("status").asInt());
        assertNotNull(receipt.path("receipt").asText());
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));
        assertEquals(new BigDecimal("987.66"), jdbcTemplate.queryForObject(
                "SELECT balance FROM wallet WHERE id=?", BigDecimal.class, walletId));

        // commit 重试同回执、不重复入账
        McpSchema.CallToolResult committedAgain = client.callTool(new McpSchema.CallToolRequest(
                "commit_bill_batch", Map.of("batchId", batchId, "expectedVersion", preparedVersion,
                        "contentHash", preparedHash)));
        assertFalse(committedAgain.isError(), text(committedAgain));
        assertEquals(receipt.path("receipt").asText(), objectMapper.readTree(text(committedAgain)).path("receipt").asText());
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));
    }

    @Test
    void listBatchesPaginatesAndTruncates() throws Exception {
        String token = createImportToken();
        for (int i = 1; i <= 3; i++) {
            byte[] csv = alipayDetail(
                    "2026-09-1" + i + " 10:00:00,餐饮美食,甲,acc,说明,支出,1.00,余额,交易成功,TXN-PAGE-" + i + ",M" + i + ",备注,");
            assertEquals(200, upload(token, BIG_LEDGER, "合成账户", "page-key-" + i, csv).statusCode());
        }
        client = clientFor(token);
        client.initialize();
        McpSchema.CallToolResult page1 = client.callTool(new McpSchema.CallToolRequest(
                "list_bill_batches", Map.of("ledgerId", BIG_LEDGER, "pageNo", 1, "pageSize", 2)));
        assertFalse(page1.isError(), text(page1));
        JsonNode p1 = objectMapper.readTree(text(page1));
        assertEquals(3, p1.path("total").asInt());
        assertEquals(2, p1.path("returnedCount").asInt());
        assertTrue(p1.path("truncated").asBoolean());
        assertEquals(2, p1.path("items").size());
        assertFalse(text(page1).contains("\"rows\""));

        McpSchema.CallToolResult page2 = client.callTool(new McpSchema.CallToolRequest(
                "list_bill_batches", Map.of("ledgerId", BIG_LEDGER, "pageNo", 2, "pageSize", 2)));
        assertFalse(page2.isError(), text(page2));
        JsonNode p2 = objectMapper.readTree(text(page2));
        assertEquals(3, p2.path("total").asInt());
        assertEquals(1, p2.path("returnedCount").asInt());
        assertFalse(p2.path("truncated").asBoolean());

        McpSchema.CallToolResult tooBig = client.callTool(new McpSchema.CallToolRequest(
                "list_bill_batches", Map.of("ledgerId", BIG_LEDGER, "pageSize", 101)));
        assertTrue(tooBig.isError());
    }

    @Test
    void uploadRejectsOldScopesUnauthorizedLedgerAndMissingFields() throws Exception {
        String readToken = createToken("read", false);
        byte[] csv = alipayDetail(
                "2026-09-03 10:00:00,餐饮美食,甲,acc,说明,支出,1.00,余额,交易成功,TXN-SCOPE-1,M1,备注,");
        // 新只读档不得上传（含旧只读语义不变）
        assertEquals(403, upload(readToken, BIG_LEDGER, "合成账户", "scope-key-1", csv).statusCode());
        String draftToken = insertLegacyToken("bill_draft");
        assertEquals(403, upload(draftToken, BIG_LEDGER, "合成账户", "scope-key-2", csv).statusCode());

        String importToken = createImportToken();
        assertEquals(403, upload(importToken, "1", "合成账户", "scope-key-3", csv).statusCode());
        assertEquals(400, upload(importToken, BIG_LEDGER, "", "scope-key-4", csv).statusCode());
        assertEquals(400, upload(importToken, BIG_LEDGER, "合成账户", "", csv).statusCode());

        client = clientFor(readToken);
        client.initialize();
        // 新只读档可做批次只读发现，但不可上传建草稿
        McpSchema.CallToolResult allowed = client.callTool(new McpSchema.CallToolRequest(
                "list_bill_batches", Map.of("ledgerId", BIG_LEDGER)));
        assertFalse(allowed.isError(), text(allowed));
    }

    @Test
    void writeTierTokenUploadsDraftButGateOffRejects() throws Exception {
        String writeToken = createToken("write", true);
        byte[] csv = alipayDetail(
                "2026-09-06 10:00:00,餐饮美食,甲,acc,说明,支出,4.00,余额,交易成功,TXN-WRITE-UP-1,M1,备注,");
        HttpResponse<String> created = upload(writeToken, BIG_LEDGER, "合成账户", "write-upload-key-1", csv);
        assertEquals(200, created.statusCode(), created.body());
        // 只建草稿：不写账单、不动余额
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));

        mcpWriteProperties.setEnabled(false);
        try {
            byte[] other = alipayDetail(
                    "2026-09-07 10:00:00,餐饮美食,甲,acc,说明,支出,5.00,余额,交易成功,TXN-WRITE-UP-2,M1,备注,");
            HttpResponse<String> denied = upload(writeToken, BIG_LEDGER, "合成账户", "write-upload-key-2", other);
            assertEquals(403, denied.statusCode(), denied.body());
            assertTrue(denied.body().contains("write_disabled"), denied.body());
        } finally {
            mcpWriteProperties.setEnabled(true);
        }
    }

    @Test
    void byteAndRequestKeyLimitsAndConflict() throws Exception {
        String token = createImportToken();
        byte[] csv = alipayDetail(
                "2026-09-04 10:00:00,餐饮美食,甲,acc,说明,支出,2.00,余额,交易成功,TXN-LIMIT-1,M1,备注,");
        HttpResponse<String> tooLarge = upload(token, BIG_LEDGER, "合成账户", "limit-key-1",
                new byte[1024 * 1024 + 1]);
        assertEquals(413, tooLarge.statusCode());

        HttpResponse<String> first = upload(token, BIG_LEDGER, "合成账户", "conflict-key", csv);
        assertEquals(200, first.statusCode());
        byte[] other = alipayDetail(
                "2026-09-05 10:00:00,餐饮美食,甲,acc,说明,支出,3.00,余额,交易成功,TXN-LIMIT-2,M1,备注,");
        HttpResponse<String> conflict = upload(token, BIG_LEDGER, "合成账户", "conflict-key", other);
        assertEquals(409, conflict.statusCode());

        StringBuilder tooManyRows = new StringBuilder();
        for (int i = 0; i < 23; i++) {
            tooManyRows.append("说明\n");
        }
        tooManyRows.append("交易时间,交易分类,交易对方,对方账号,商品说明,收/支,金额,收/付款方式,交易状态,交易订单号,商家订单号,备注,\n");
        for (int i = 0; i < 2001; i++) {
            tooManyRows.append("2026-01-01 10:00:00,餐饮美食,甲,acc,说明,支出,1.00,余额,交易成功,TX-")
                    .append(i).append(",M,").append('\n');
        }
        assertEquals(400, upload(token, BIG_LEDGER, "合成账户", "row-limit-key",
                tooManyRows.toString().getBytes(GB18030)).statusCode());
    }

    @Test
    void revokedAndExpiredTokensAreRejected() throws Exception {
        TokenInfo token = createImportTokenInfo();
        jdbcTemplate.update("UPDATE system_mcp_token SET status=1 WHERE id=?", token.id);
        byte[] csv = alipayDetail(
                "2026-09-06 10:00:00,餐饮美食,甲,acc,说明,支出,1.00,余额,交易成功,TXN-REVOKE-1,M1,备注,");
        assertEquals(401, upload(token.token, BIG_LEDGER, "合成账户", "revoke-key", csv).statusCode());

        TokenInfo expired = createImportTokenInfo();
        jdbcTemplate.update("UPDATE system_mcp_token SET expires_time=DATE_SUB(NOW(), INTERVAL 1 DAY) WHERE id=?",
                expired.id);
        assertEquals(401, upload(expired.token, BIG_LEDGER, "合成账户", "expired-key", csv).statusCode());
    }

    @Test
    void concurrentSameKeyCreatesOneBatch() throws Exception {
        String token = createImportToken();
        byte[] csv = alipayDetail(
                "2026-09-07 10:00:00,餐饮美食,甲,acc,说明,支出,4.00,余额,交易成功,TXN-CONC-1,M1,备注,");
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<HttpResponse<String>> f1 = pool.submit(() -> {
                start.await();
                return upload(token, BIG_LEDGER, "合成账户", "concurrent-key", csv);
            });
            Future<HttpResponse<String>> f2 = pool.submit(() -> {
                start.await();
                return upload(token, BIG_LEDGER, "合成账户", "concurrent-key", csv);
            });
            start.countDown();
            HttpResponse<String> r1 = f1.get();
            HttpResponse<String> r2 = f2.get();
            assertEquals(200, r1.statusCode());
            assertEquals(200, r2.statusCode());
            assertEquals(objectMapper.readTree(r1.body()).path("batchId").asText(),
                    objectMapper.readTree(r2.body()).path("batchId").asText());
        } finally {
            pool.shutdownNow();
        }
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill_batch WHERE ledger_id=?",
                Integer.class, BIG_LEDGER_ID));
    }

    private String createImportToken() throws Exception {
        return createImportTokenInfo().token;
    }

    private TokenInfo createImportTokenInfo() {
        // bill_import 已停止新签；旧 Token 用直接写入的兼容记录模拟
        String token = "bmcp_legacy_" + System.nanoTime();
        String hash = cn.hutool.crypto.digest.DigestUtil.sha256Hex(token);
        jdbcTemplate.update("INSERT INTO system_mcp_token(user_id,name,token_hash,token_prefix,ledger_ids,scope,"
                        + "expires_time,status) VALUES(?,?,?,?,?,?,DATE_ADD(NOW(), INTERVAL 30 DAY),0)",
                userId, "legacy-bill_import", hash, token.substring(0, 12), "[" + BIG_LEDGER + "]", "bill_import");
        Long id = jdbcTemplate.queryForObject(
                "SELECT id FROM system_mcp_token WHERE token_hash=?", Long.class, hash);
        return new TokenInfo(id, token);
    }

    private String createToken(String scope, boolean consent) throws Exception {
        return createTokenInfo(scope, consent).token;
    }

    private String insertLegacyToken(String scope) throws Exception {
        String token = "bmcp_legacy_" + System.nanoTime();
        String hash = cn.hutool.crypto.digest.DigestUtil.sha256Hex(token);
        jdbcTemplate.update("INSERT INTO system_mcp_token(user_id,name,token_hash,token_prefix,ledger_ids,scope,"
                        + "expires_time,status) VALUES(?,?,?,?,?,?,DATE_ADD(NOW(), INTERVAL 30 DAY),0)",
                userId, "legacy-" + scope, hash, token.substring(0, 12), "[" + BIG_LEDGER + "]", scope);
        return token;
    }

    private TokenInfo createTokenInfo(String scope, boolean consent) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "it-" + scope);
        body.put("ledgerIds", List.of(BIG_LEDGER));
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
                .andReturn().getResponse().getContentAsString();
        JsonNode data = objectMapper.readTree(response).path("data");
        return new TokenInfo(data.path("id").asLong(), data.path("token").asText());
    }

    private HttpResponse<String> upload(String token, String ledgerId, String alias, String requestKey, byte[] bytes)
            throws Exception {
        String url = "http://localhost:" + port + "/mcp/bill-batch/upload?ledgerId="
                + encode(ledgerId) + "&sourceAccountAlias=" + encode(alias) + "&requestKey=" + encode(requestKey);
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/octet-stream")
                .header("X-Bill-Filename", "synthetic.csv")
                .timeout(Duration.ofSeconds(20))
                .POST(HttpRequest.BodyPublishers.ofByteArray(bytes))
                .build();
        return HTTP.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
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

    private byte[] alipayDetail(String... rows) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 23; i++) {
            sb.append("说明\n");
        }
        sb.append("交易时间,交易分类,交易对方,对方账号,商品说明,收/支,金额,收/付款方式,交易状态,交易订单号,商家订单号,备注,\n");
        for (String row : rows) {
            sb.append(row).append('\n');
        }
        return sb.toString().getBytes(GB18030);
    }

    private static final class TokenInfo {
        private final long id;
        private final String token;

        private TokenInfo(long id, String token) {
            this.id = id;
            this.token = token;
        }
    }
}
