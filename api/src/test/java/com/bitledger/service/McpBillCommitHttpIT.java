package com.bitledger.service;

import com.bitledger.pojo.bo.BillBatchPrepareBO;
import com.bitledger.pojo.vo.BillBatchUploadVO;
import com.bitledger.pojo.vo.BillBatchVO;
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
 * 本人 JWT 创建 bill_import Token → MCP 客户端读取/提交 → 真实批次与钱包余额、稳定回执；
 * 以及 read Token 不能提交、缺少风险同意不能创建、不能授权他人账本。
 */
@SpringBootTest(classes = com.bitledger.Application.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "spring.autoconfigure.exclude=com.github.xiaoymin.knife4j.spring.configuration.Knife4jAutoConfiguration",
                "bitledger.mcp.enabled=true",
                "bitledger.mcp-write.enabled=true"
        })
@AutoConfigureMockMvc
@ActiveProfiles("test")
class McpBillCommitHttpIT {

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

    private McpSyncClient client;
    private Long userId;
    private Long ledgerId;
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
                "it_http_user", "x", "it", 0, "A");
        userId = jdbcTemplate.queryForObject("SELECT id FROM system_user WHERE username='it_http_user'", Long.class);
        jdbcTemplate.update("INSERT INTO ledger(user_id,name,remark,sort,status) VALUES(?,?,?,?,?)",
                userId, "it_http_ledger", "secret-ledger-remark", 0, 0);
        ledgerId = jdbcTemplate.queryForObject("SELECT id FROM ledger WHERE user_id=? AND name='it_http_ledger'",
                Long.class, userId);
        jdbcTemplate.update("INSERT INTO wallet(ledger_id,name,balance,currency,type,`group`,status) VALUES(?,?,?,?,?,?,?)",
                ledgerId, "it_http_wallet", new BigDecimal("500.00"), "CNY", 12, 1, 0);
        walletId = jdbcTemplate.queryForObject("SELECT id FROM wallet WHERE ledger_id=? AND name='it_http_wallet'",
                Long.class, ledgerId);
        jdbcTemplate.update("INSERT INTO category(ledger_id,parent_id,name,type,status) VALUES(?,?,?,?,?)",
                0L, 0L, "it_http_expense", 1, 0);
        categoryId = jdbcTemplate.queryForObject("SELECT id FROM category WHERE name='it_http_expense'", Long.class);
        LoginUserContext.set(new LoginUserContext.LoginUser(userId, "it_http_user"));
        jwt = jwtUtils.createToken(userId, "it_http_user");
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
    void legacyImportTokenStillCommitsAndRetriesSameReceipt() throws Exception {
        BillBatchVO prepared = prepareBatch("12.34", "TXN-HTTP-E2E-1");
        String token = insertLegacyToken("bill_import");

        client = clientFor(token);
        client.initialize();

        McpSchema.CallToolResult ledgers = client.callTool(
                new McpSchema.CallToolRequest("list_authorized_ledgers", Map.of()));
        assertFalse(ledgers.isError(), text(ledgers));
        // bill_import 不隐含完整备注：账本备注不得出站
        assertFalse(text(ledgers).contains("secret-ledger-remark"), text(ledgers));

        Map<String, Object> commitArgs = new LinkedHashMap<>();
        commitArgs.put("batchId", prepared.getId());
        commitArgs.put("expectedVersion", prepared.getVersion());
        commitArgs.put("contentHash", prepared.getContentHash());
        McpSchema.CallToolResult commit = client.callTool(new McpSchema.CallToolRequest("commit_bill_batch", commitArgs));
        assertFalse(commit.isError(), text(commit));
        // 全局 Jackson 会对超出 JS 安全整数的 Long 输出字符串，这里只校验批次号存在且为稳定回执结构
        assertTrue(text(commit).contains("\"batchId\":"));
        assertTrue(text(commit).contains(String.valueOf(prepared.getId())));
        assertTrue(text(commit).contains("\"status\":1"));

        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));
        assertEquals(new BigDecimal("487.66"), balance());

        McpSchema.CallToolResult retry = client.callTool(new McpSchema.CallToolRequest("commit_bill_batch", commitArgs));
        assertFalse(retry.isError(), text(retry));
        assertEquals(receipt(commit), receipt(retry));
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));
        assertEquals(new BigDecimal("487.66"), balance());
    }

    @Test
    void readTokenCannotCommitOverHttp() throws Exception {
        BillBatchVO prepared = prepareBatch("5.00", "TXN-HTTP-READ-1");
        String readToken = createTokenViaJwt("只读", "read", false);

        client = clientFor(readToken);
        client.initialize();
        Map<String, Object> commitArgs = new LinkedHashMap<>();
        commitArgs.put("batchId", prepared.getId());
        commitArgs.put("expectedVersion", prepared.getVersion());
        commitArgs.put("contentHash", prepared.getContentHash());
        McpSchema.CallToolResult denied = client.callTool(
                new McpSchema.CallToolRequest("commit_bill_batch", commitArgs));
        assertTrue(denied.isError());
        assertTrue(text(denied).contains("作用域"));

        // 新只读档多 3 个草稿只读工具权限：预览可用，但旧整批提交仍拒绝
        McpSchema.CallToolResult preview = client.callTool(
                new McpSchema.CallToolRequest("preview_bill_batch", Map.of("batchId", prepared.getId())));
        assertFalse(preview.isError(), text(preview));

        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));
        assertEquals(new BigDecimal("500.00"), balance());
    }

    @Test
    void writeTierTokenCannotCommitLegacyBatch() throws Exception {
        BillBatchVO prepared = prepareBatch("5.00", "TXN-HTTP-WRITE-1");
        String writeToken = createTokenViaJwt("读写档", "write", true);

        client = clientFor(writeToken);
        client.initialize();
        Map<String, Object> commitArgs = new LinkedHashMap<>();
        commitArgs.put("batchId", prepared.getId());
        commitArgs.put("expectedVersion", prepared.getVersion());
        commitArgs.put("contentHash", prepared.getContentHash());
        McpSchema.CallToolResult denied = client.callTool(
                new McpSchema.CallToolRequest("commit_bill_batch", commitArgs));
        assertTrue(denied.isError(), text(denied));
        assertTrue(text(denied).contains("作用域"), text(denied));
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));
        assertEquals(new BigDecimal("500.00"), balance());
    }

    @Test
    void billImportNewSigningRejectedWhileMergedScopeRejectsForeignLedger() throws Exception {
        // 旧整批 scope 已停止新签（即使开关和风险同意均满足）
        mockMvc.perform(post("/user/mcp-token/create")
                        .header("Authorization", "Bearer " + jwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "旧整批",
                                "ledgerIds", List.of(ledgerId),
                                "scope", "bill_import",
                                "riskConsent", true,
                                "expiresDays", 30))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(1021000003));
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM system_mcp_token WHERE scope='bill_import'", Integer.class));

        // 他人账本不能授权（先造一个其他用户账本），以两档 write scope 验证归属校验
        jdbcTemplate.update("INSERT INTO system_user(username,password,nickname,status,theme) VALUES(?,?,?,?,?)",
                "it_http_other", "x", "other", 0, "A");
        Long otherUserId = jdbcTemplate.queryForObject(
                "SELECT id FROM system_user WHERE username='it_http_other'", Long.class);
        jdbcTemplate.update("INSERT INTO ledger(user_id,name,remark,sort,status) VALUES(?,?,?,?,?)",
                otherUserId, "other_ledger", "", 0, 0);
        Long otherLedgerId = jdbcTemplate.queryForObject(
                "SELECT id FROM ledger WHERE user_id=? AND name='other_ledger'", Long.class, otherUserId);
        mockMvc.perform(post("/user/mcp-token/create")
                        .header("Authorization", "Bearer " + jwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "越权账本",
                                "ledgerIds", List.of(otherLedgerId),
                                "scope", "write",
                                "includeRemark", false,
                                "riskConsent", true,
                                "expiresDays", 30))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(403));

        // 能力探测返回独立金融开关与读写总闸（只读标志，供前端隐藏选项）
        mockMvc.perform(get("/bill/batch/capability").header("Authorization", "Bearer " + jwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.enabled").value(true))
                .andExpect(jsonPath("$.data.autonomousEnabled").value(true))
                .andExpect(jsonPath("$.data.mcpWriteEnabled").value(true));
    }

    private String createTokenViaJwt(String name, String scope, boolean consent) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        // 与 H5 一致：字符串编号快照（不 Number 转换），后端 Long 反序列化须精确接收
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

    private String receipt(McpSchema.CallToolResult result) {
        try {
            return objectMapper.readTree(text(result)).path("receipt").asText();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private BigDecimal balance() {
        return jdbcTemplate.queryForObject("SELECT balance FROM wallet WHERE id=?", BigDecimal.class, walletId);
    }

    private BillBatchVO prepareBatch(String amount, String txn) {
        LoginUserContext.set(new LoginUserContext.LoginUser(userId, "it_http_user"));
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 23; i++) {
            sb.append("说明\n");
        }
        sb.append("交易时间,交易分类,交易对方,对方账号,商品说明,收/支,金额,收/付款方式,交易状态,交易订单号,商家订单号,备注,\n");
        sb.append("2026-10-01 10:00:00,餐饮美食,甲,acc,说明,支出,").append(amount)
                .append(",余额,交易成功,").append(txn).append(",M1,备注,\n");
        BillBatchUploadVO up = billBatchService.upload(sb.toString().getBytes(GB18030), "it.csv", ledgerId,
                "支付宝-HTTP-测试", null);
        BillBatchPrepareBO prepare = new BillBatchPrepareBO();
        prepare.setBatchId(up.getBatchId());
        prepare.setExpectedVersion(up.getVersion());
        prepare.setRequestKey("prep-" + txn);
        BillBatchPrepareBO.Mapping mapping = new BillBatchPrepareBO.Mapping();
        mapping.setRowNo(1);
        mapping.setCategoryId(categoryId);
        mapping.setWalletId(walletId);
        prepare.setMappings(List.of(mapping));
        return billBatchService.prepare(prepare);
    }
}
