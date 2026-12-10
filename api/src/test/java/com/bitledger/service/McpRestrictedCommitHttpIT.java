package com.bitledger.service;

import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;
import com.bitledger.config.McpRestrictedCommitProperties;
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
import org.junit.jupiter.api.io.TempDir;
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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * End-to-end restricted commit over real Spring/embedded Tomcat + real MySQL 3317 + real MCP Java SDK HTTP:
 * tool registration requires the dedicated switch, only write tier can execute, client only sends
 * operation + manifestSha256, and the response does not echo the manifest/source/private remark.
 */
@SpringBootTest(classes = com.bitledger.Application.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "spring.autoconfigure.exclude=com.github.xiaoymin.knife4j.spring.configuration.Knife4jAutoConfiguration",
                "bitledger.mcp.enabled=true",
                "bitledger.mcp-write.enabled=true",
                "bitledger.mcp-restricted-commit.enabled=true"
        })
@AutoConfigureMockMvc
@ActiveProfiles("test")
class McpRestrictedCommitHttpIT {

    private static final Charset GB18030 = Charset.forName("GB18030");

    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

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
    private McpRestrictedCommitProperties restrictedCommitProperties;

    @TempDir
    Path tempDir;

    private McpSyncClient client;
    private Long userId;
    private Long ledgerId;
    private Long walletId;
    private Long incomeCategoryId;
    private String jwt;
    private Long currentWriteTokenId;

    @BeforeEach
    void setUp() {
        jdbcTemplate.update("DELETE FROM bill_attachment");
        jdbcTemplate.update("DELETE FROM bill_batch_row");
        jdbcTemplate.update("DELETE FROM bill_batch");
        jdbcTemplate.update("DELETE FROM bill");
        jdbcTemplate.update("DELETE FROM wallet");
        jdbcTemplate.update("DELETE FROM category");
        jdbcTemplate.update("DELETE FROM ledger");
        jdbcTemplate.update("DELETE FROM system_mcp_token");
        jdbcTemplate.update("DELETE FROM system_user");
        jdbcTemplate.update("INSERT INTO system_user(username,password,nickname,status,theme) VALUES(?,?,?,?,?)",
                "it_restricted_http", "x", "it", 0, "A");
        userId = jdbcTemplate.queryForObject(
                "SELECT id FROM system_user WHERE username='it_restricted_http'", Long.class);
        jdbcTemplate.update("INSERT INTO ledger(user_id,name,remark,sort,status) VALUES(?,?,?,?,?)",
                userId, "it_restricted_http_ledger", "", 0, 0);
        ledgerId = jdbcTemplate.queryForObject(
                "SELECT id FROM ledger WHERE user_id=? AND name='it_restricted_http_ledger'", Long.class, userId);
        jdbcTemplate.update("INSERT INTO wallet(ledger_id,name,balance,currency,type,`group`,status) VALUES(?,?,?,?,?,?,?)",
                ledgerId, "it_restricted_http_wallet", new BigDecimal("100.00"), "CNY", 12, 1, 0);
        walletId = jdbcTemplate.queryForObject(
                "SELECT id FROM wallet WHERE ledger_id=? AND name='it_restricted_http_wallet'", Long.class, ledgerId);
        jdbcTemplate.update("INSERT INTO category(ledger_id,parent_id,name,type,status) VALUES(?,?,?,?,?)",
                0L, 0L, "it_restricted_http_income", 2, 0);
        incomeCategoryId = jdbcTemplate.queryForObject(
                "SELECT id FROM category WHERE name='it_restricted_http_income'", Long.class);
        LoginUserContext.set(new LoginUserContext.LoginUser(userId, "it_restricted_http"));
        jwt = jwtUtils.createToken(userId, "it_restricted_http");
        restrictedCommitProperties.setManifestFile("");
        restrictedCommitProperties.setManifestSha256("");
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
    void writeTierExecutesOnlyMinimalApprovedManifestAndReturnsNoPrivateEvidence() throws Exception {
        RewardFixture reward = uploadOneReward();
        String token = createTokenViaJwt("受限补录", "write");
        String sha = writeManifest(reward);
        client = clientFor(token);
        client.initialize();

        assertTrue(toolNames().contains("commit_approved_bill_entries"));
        McpSchema.CallToolResult result = client.callTool(new McpSchema.CallToolRequest(
                "commit_approved_bill_entries", Map.of("operation", "submit", "manifestSha256", sha)));
        assertFalse(result.isError(), text(result));
        String body = text(result);
        assertTrue(body.contains("\"submittedCount\":0"), body);
        assertTrue(body.contains("\"written\":0"), body);
        assertTrue(body.contains("\"NOT_ELIGIBLE\""), body);
        assertTrue(body.contains("\"COVERAGE_UNPROVEN\""), body);
        assertFalse(body.contains(sha), body);
        assertFalse(body.contains(reward.sourceRefHash), body);
        assertFalse(body.contains("SYNTH-HTTP-REWARD-01"), body);
        assertFalse(body.contains("private-http-remark"), body);
        assertFalse(body.contains("manifestSha256"), body);
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill WHERE deleted=0", Integer.class));

        McpSchema.CallToolResult receipt = client.callTool(new McpSchema.CallToolRequest(
                "commit_approved_bill_entries", Map.of("operation", "receipt", "manifestSha256", sha)));
        assertFalse(receipt.isError(), text(receipt));
        assertTrue(text(receipt).contains("\"submittedCount\":0"), text(receipt));
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill WHERE deleted=0", Integer.class));
    }

    @Test
    void readTierCannotExecuteRestrictedCommit() throws Exception {
        RewardFixture reward = uploadOneReward();
        String readToken = createTokenViaJwt("只读补录", "read");
        String sha = writeManifest(reward);
        client = clientFor(readToken);
        client.initialize();

        McpSchema.CallToolResult denied = client.callTool(new McpSchema.CallToolRequest(
                "commit_approved_bill_entries", Map.of("operation", "submit", "manifestSha256", sha)));
        assertTrue(denied.isError());
        assertTrue(text(denied).contains("作用域"), text(denied));
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill WHERE deleted=0", Integer.class));
    }

    private RewardFixture uploadOneReward() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 23; i++) {
            sb.append("x\n");
        }
        sb.append("交易时间,交易分类,交易对方,对方账号,商品说明,收/支,金额,收/付款方式,交易状态,交易订单号,商家订单号,备注,\n");
        sb.append("2026-11-21 12:00:00,其他,activity,acct,reward,收入,37.47,balance,交易成功,SYNTH-HTTP-REWARD-01,M1,private-http-remark,\n");
        LoginUserContext.set(new LoginUserContext.LoginUser(userId, "it_restricted_http"));
        BillBatchUploadVO upload = billBatchService.upload(sb.toString().getBytes(GB18030),
                "restricted-http.csv", ledgerId, "SYNTH-ALIPAY", null);
        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT source_ref_hash, occurred_at FROM bill_batch_row WHERE batch_id=? AND row_no=1",
                upload.getBatchId());
        return new RewardFixture(upload.getBatchId(), String.valueOf(row.get("source_ref_hash")),
                (LocalDateTime) row.get("occurred_at"));
    }

    private String writeManifest(RewardFixture reward) throws Exception {
        String txn = "SYNTH-HTTP-REWARD-01";
        JSONObject entry = new JSONObject();
        entry.set("kind", "REWARD");
        entry.set("sourceBatchId", String.valueOf(reward.batchId));
        entry.set("sourceRowNo", 1);
        entry.set("sourceRefHash", reward.sourceRefHash);
        entry.set("expectedSourceType", "ALIPAY_DETAIL");
        entry.set("expectedSummary", "其他");
        entry.set("expectedOccurredAt", reward.occurredAt.format(FMT));
        entry.set("expectedDirection", 2);
        entry.set("expectedAmount", "37.47");
        entry.set("categoryId", String.valueOf(incomeCategoryId));
        entry.set("walletId", String.valueOf(walletId));
        entry.set("sourceTxn", txn);
        JSONArray entries = new JSONArray();
        entries.add(entry);
        JSONObject root = new JSONObject();
        root.set("ledgerId", String.valueOf(ledgerId));
        root.set("tokenId", String.valueOf(currentWriteTokenId));
        root.set("expiresAt", LocalDateTime.now().plusHours(1).format(FMT));
        root.set("requestKey", "restricted-http-" + System.nanoTime());
        root.set("purpose", "restricted-http");
        root.set("entries", entries);
        String json = root.toString();
        RestrictedBillCommitManifest.Manifest manifest =
                RestrictedBillCommitManifest.parse(json, LocalDateTime.now());
        Path file = tempDir.resolve("manifest-" + System.nanoTime() + ".json");
        Files.writeString(file, json, StandardCharsets.UTF_8);
        restrictedCommitProperties.setManifestFile(file.toUri().toString());
        restrictedCommitProperties.setManifestSha256(manifest.sha256);
        return manifest.sha256;
    }

    private String createTokenViaJwt(String name, String scope) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("ledgerIds", List.of(String.valueOf(ledgerId)));
        body.put("scope", scope);
        body.put("includeRemark", false);
        body.put("expiresDays", 30);
        body.put("riskConsent", true);
        String response = mockMvc.perform(post("/user/mcp-token/create")
                        .header("Authorization", "Bearer " + jwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.scope").value(scope))
                .andReturn().getResponse().getContentAsString();
        JsonNode data = objectMapper.readTree(response).path("data");
        String token = data.path("token").asText();
        assertNotNull(token);
        currentWriteTokenId = data.path("id").asLong();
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

    private List<String> toolNames() {
        return client.listTools().tools().stream().map(McpSchema.Tool::name).toList();
    }

    private String text(McpSchema.CallToolResult result) {
        return ((McpSchema.TextContent) result.content().get(0)).text();
    }

    private record RewardFixture(Long batchId, String sourceRefHash, LocalDateTime occurredAt) {
    }
}
