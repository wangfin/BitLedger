package com.bitledger.service;

import cn.hutool.crypto.digest.DigestUtil;
import com.bitledger.config.BillRemarkRepairProperties;
import com.bitledger.mapper.BillMapper;
import com.bitledger.pojo.bo.BillRemarkRepairItemBO;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 历史备注专用入口端到端（真实 Spring/嵌入式 Tomcat + 真实隔离 MySQL 3317 + 真实 MCP Token）：
 * 单账本短期 scope、清单摘要绑定、来源关联、原值字节精确条件更新、人工值保留、重试幂等、撤销/关闭拒绝。
 * <p>历史数据为合成 fixture（直接构造「批量导入 + summary」占位），不使用真实账单内容。
 */
@SpringBootTest(classes = com.bitledger.Application.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "spring.autoconfigure.exclude=com.github.xiaoymin.knife4j.spring.configuration.Knife4jAutoConfiguration",
                "bitledger.mcp.enabled=true",
                "bitledger.mcp-write.enabled=true"
        })
@AutoConfigureMockMvc
@ActiveProfiles("test")
class McpBillRemarkRepairHttpIT {

    private static final String PURPOSE = "it-remark-repair";

    private static final String ALIAS = "支付宝-IT-备注修复";

    private static final long BATCH_BASE = 910000000000000000L;

    private static final long BILL_BASE = 920000000000000000L;

    @DynamicPropertySource
    static void enableRemarkRepair(DynamicPropertyRegistry registry) {
        registry.add("bitledger.bill-remark-repair.enabled", () -> "true");
    }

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
    private BillRemarkRepairProperties properties;

    @Autowired
    private com.bitledger.config.McpWriteProperties mcpWriteProperties;

    @Autowired
    private BillMapper billMapper;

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
                "it_remark_repair", "x", "it", 0, "A");
        userId = jdbcTemplate.queryForObject("SELECT id FROM system_user WHERE username='it_remark_repair'", Long.class);
        jdbcTemplate.update("INSERT INTO ledger(user_id,name,remark,sort,status) VALUES(?,?,?,?,?)",
                userId, "it_remark_repair_ledger", "ledger-secret", 0, 0);
        ledgerId = jdbcTemplate.queryForObject("SELECT id FROM ledger WHERE user_id=? AND name='it_remark_repair_ledger'",
                Long.class, userId);
        jdbcTemplate.update("INSERT INTO wallet(ledger_id,name,balance,currency,type,`group`,status) VALUES(?,?,?,?,?,?,?)",
                ledgerId, "it_remark_repair_wallet", new BigDecimal("500.00"), "CNY", 11, 1, 0);
        walletId = jdbcTemplate.queryForObject("SELECT id FROM wallet WHERE ledger_id=? AND name='it_remark_repair_wallet'",
                Long.class, ledgerId);
        jdbcTemplate.update("INSERT INTO category(ledger_id,parent_id,name,type,status) VALUES(?,?,?,?,?)",
                0L, 0L, "it_remark_repair_expense", 1, 0);
        categoryId = jdbcTemplate.queryForObject("SELECT id FROM category WHERE name='it_remark_repair_expense'",
                Long.class);
        LoginUserContext.set(new LoginUserContext.LoginUser(userId, "it_remark_repair"));
        jwt = jwtUtils.createToken(userId, "it_remark_repair");
        properties.setEnabled(true);
        properties.setManifestSha256("");
    }

    @AfterEach
    void tearDown() {
        LoginUserContext.clear();
    }

    @Test
    void appliesOnlyPlaceholderRowsAndKeepsManualValues() throws Exception {
        Fixture changedRow = insertHistorical(1, "餐饮美食", "批量导入 餐饮美食");
        Fixture clearedRow = insertHistorical(2, "商业服务", "批量导入 商业服务");
        Fixture manualRow = insertHistorical(3, "日用百货", "人工改过的备注");

        List<BillRemarkRepairItemBO> items = List.of(
                item(changedRow, "示例备注一"),
                item(clearedRow, ""),
                item(manualRow, "示例备注三"));
        String sha = approve(items);

        HttpResponse<String> response = post(createToken("备注修复", ledgerId, "write", 3, true),
                ledgerId, body(PURPOSE, sha, items));

        assertEquals(200, response.statusCode(), response.body());
        JsonNode receipt = objectMapper.readTree(response.body());
        assertEquals(3, receipt.path("total").asInt());
        assertEquals(2, receipt.path("changed").asInt());
        assertEquals(0, receipt.path("skipped").asInt());
        assertEquals(1, receipt.path("conflicts").asInt());
        assertEquals(sha, receipt.path("manifestSha256").asText());
        // 短回执不回备注内容
        assertFalse(response.body().contains("示例备注一"));
        assertFalse(response.body().contains("人工改过"));

        assertEquals("示例备注一", remarkOf(changedRow));
        assertEquals("", remarkOf(clearedRow));
        assertEquals("人工改过的备注", remarkOf(manualRow));
        assertEquals("manual_value", statusReason(receipt, manualRow));

        // 不触发钱包/分类/金额/来源键/回执
        assertEquals(new BigDecimal("500.00"), jdbcTemplate.queryForObject(
                "SELECT balance FROM wallet WHERE id=?", BigDecimal.class, walletId));
        assertEquals(categoryId, jdbcTemplate.queryForObject(
                "SELECT category_id FROM bill WHERE id=?", Long.class, changedRow.billId));
        assertEquals(walletId, jdbcTemplate.queryForObject(
                "SELECT wallet_id FROM bill WHERE id=?", Long.class, changedRow.billId));
        assertEquals(new BigDecimal("10.00"), jdbcTemplate.queryForObject(
                "SELECT amount FROM bill WHERE id=?", BigDecimal.class, changedRow.billId));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT source_type FROM bill WHERE id=?", Integer.class, changedRow.billId));
        assertEquals("{\"submittedCount\":1}", jdbcTemplate.queryForObject(
                "SELECT receipt FROM bill_batch WHERE id=?", String.class, changedRow.batchId));
    }

    @Test
    void retrySkipsAlreadyAppliedRows() throws Exception {
        Fixture row = insertHistorical(1, "餐饮美食", "批量导入 餐饮美食");
        List<BillRemarkRepairItemBO> items = List.of(item(row, "示例备注一"));
        String sha = approve(items);
        String token = createToken("备注修复重试", ledgerId, "write", 3, true);

        assertEquals(1, objectMapper.readTree(post(token, ledgerId, body(PURPOSE, sha, items)).body())
                .path("changed").asInt());
        JsonNode second = objectMapper.readTree(post(token, ledgerId, body(PURPOSE, sha, items)).body());
        assertEquals(0, second.path("changed").asInt());
        assertEquals(1, second.path("skipped").asInt());
        assertEquals(0, second.path("conflicts").asInt());
        assertEquals("示例备注一", remarkOf(row));
    }

    @Test
    void digestMismatchRejectsWholeManifest() throws Exception {
        Fixture row = insertHistorical(1, "餐饮美食", "批量导入 餐饮美食");
        List<BillRemarkRepairItemBO> items = List.of(item(row, "示例备注一"));
        String approved = approve(items);
        String token = createToken("备注修复摘要", ledgerId, "write", 3, true);

        // 配置摘要被替换：同一清单也不得执行
        properties.setManifestSha256(DigestUtil.sha256Hex("other-manifest"));
        HttpResponse<String> response = post(token, ledgerId, body(PURPOSE, approved, items));
        assertEquals(400, response.statusCode(), response.body());
        assertTrue(response.body().contains("manifest_mismatch") || response.body().contains("1022000030"),
                response.body());
        assertEquals("批量导入 餐饮美食", remarkOf(row));

        // 请求声明摘要与清单不符：即使配置已批准也整批拒绝
        properties.setManifestSha256(approved);
        HttpResponse<String> claimMismatch = post(token, ledgerId, body(PURPOSE, DigestUtil.sha256Hex("x"), items));
        assertEquals(400, claimMismatch.statusCode(), claimMismatch.body());
        assertEquals("批量导入 餐饮美食", remarkOf(row));
    }

    @Test
    void manifestWithoutRemarkFieldIsRejected() throws Exception {
        Fixture row = insertHistorical(1, "餐饮美食", "批量导入 餐饮美食");
        List<BillRemarkRepairItemBO> items = List.of(item(row, "示例备注一"));
        String sha = approve(items);
        String token = createToken("备注修复缺字段", ledgerId, "write", 3, true);

        Map<String, Object> rowWithoutRemark = new LinkedHashMap<>();
        rowWithoutRemark.put("batchId", String.valueOf(row.batchId));
        rowWithoutRemark.put("rowNo", row.rowNo);
        rowWithoutRemark.put("billId", String.valueOf(row.billId));
        rowWithoutRemark.put("sourceRefHash", row.sourceRefHash);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("purpose", PURPOSE);
        body.put("manifestSha256", sha);
        body.put("rows", List.of(rowWithoutRemark));

        HttpResponse<String> response = post(token, ledgerId, objectMapper.writeValueAsString(body));
        assertEquals(400, response.statusCode(), response.body());
        assertEquals("批量导入 餐饮美食", remarkOf(row));
    }

    @Test
    void sourceAssociationMismatchKeepsRow() throws Exception {
        Fixture row = insertHistorical(1, "餐饮美食", "批量导入 餐饮美食");
        List<BillRemarkRepairItemBO> items = List.of(item(row, "示例备注一"));
        String sha = approve(items);
        String token = createToken("备注修复来源", ledgerId, "write", 3, true);

        // 来源行指向别的账单：不得按清单里的 billId 直接写
        jdbcTemplate.update("UPDATE bill_batch_row SET bill_id=? WHERE batch_id=? AND row_no=?",
                row.billId + 1, row.batchId, row.rowNo);
        JsonNode receipt = objectMapper.readTree(post(token, ledgerId, body(PURPOSE, sha, items)).body());
        assertEquals(0, receipt.path("changed").asInt());
        assertEquals(1, receipt.path("conflicts").asInt());
        assertEquals("source_mismatch", statusReason(receipt, row));
        assertEquals("批量导入 餐饮美食", remarkOf(row));

        // 批次未提交：整行保留
        jdbcTemplate.update("UPDATE bill_batch_row SET bill_id=? WHERE batch_id=? AND row_no=?",
                row.billId, row.batchId, row.rowNo);
        jdbcTemplate.update("UPDATE bill_batch SET status=0 WHERE id=?", row.batchId);
        JsonNode notCommitted = objectMapper.readTree(post(token, ledgerId, body(PURPOSE, sha, items)).body());
        assertEquals("batch_not_committed", statusReason(notCommitted, row));
        assertEquals("批量导入 餐饮美食", remarkOf(row));
    }

    @Test
    void deletedBillIsKept() throws Exception {
        Fixture row = insertHistorical(1, "餐饮美食", "批量导入 餐饮美食");
        List<BillRemarkRepairItemBO> items = List.of(item(row, "示例备注一"));
        String sha = approve(items);
        String token = createToken("备注修复删除", ledgerId, "write", 3, true);

        jdbcTemplate.update("UPDATE bill SET deleted=1 WHERE id=?", row.billId);
        JsonNode receipt = objectMapper.readTree(post(token, ledgerId, body(PURPOSE, sha, items)).body());
        assertEquals("deleted", statusReason(receipt, row));
        assertEquals(0, receipt.path("changed").asInt());
    }

    @Test
    void conditionalUpdateIsByteExact() {
        Fixture row = insertHistorical(1, "OpenCode", "批量导入 OpenCode");
        String expected = "批量导入 OpenCode";

        // 大小写不同（collation 不敏感）不得被当成同一旧值
        jdbcTemplate.update("UPDATE bill SET remark=? WHERE id=?", "批量导入 opencode", row.billId);
        assertEquals(0, billMapper.updateRemarkIfExpected(row.billId, ledgerId, expected, "示例备注"));
        assertEquals("批量导入 opencode", remarkOf(row));

        // 尾随空格差异不得被忽略
        jdbcTemplate.update("UPDATE bill SET remark=? WHERE id=?", expected + " ", row.billId);
        assertEquals(0, billMapper.updateRemarkIfExpected(row.billId, ledgerId, expected, "示例备注"));

        // 原值精确一致才写入，且只影响 1 行
        jdbcTemplate.update("UPDATE bill SET remark=? WHERE id=?", expected, row.billId);
        assertEquals(1, billMapper.updateRemarkIfExpected(row.billId, ledgerId, expected, "示例备注"));
        assertEquals("示例备注", remarkOf(row));
        // 重复执行影响 0 行
        assertEquals(0, billMapper.updateRemarkIfExpected(row.billId, ledgerId, expected, "示例备注"));
    }

    @Test
    void scopeLedgerAndDisabledGuards() throws Exception {
        Fixture row = insertHistorical(1, "餐饮美食", "批量导入 餐饮美食");
        List<BillRemarkRepairItemBO> items = List.of(item(row, "示例备注一"));
        String sha = approve(items);

        String applyToken = createToken("非读写档", ledgerId, "read", 3, false);
        HttpResponse<String> forbidden = post(applyToken, ledgerId, body(PURPOSE, sha, items));
        assertEquals(403, forbidden.statusCode(), forbidden.body());
        assertEquals("批量导入 餐饮美食", remarkOf(row));

        jdbcTemplate.update("INSERT INTO ledger(user_id,name,remark,sort,status) VALUES(?,?,?,?,?)",
                userId, "it_remark_repair_other", "", 0, 0);
        Long otherLedger = jdbcTemplate.queryForObject(
                "SELECT id FROM ledger WHERE name='it_remark_repair_other'", Long.class);
        String otherToken = createToken("别的账本", otherLedger, "write", 3, true);
        HttpResponse<String> ledgerForbidden = post(otherToken, ledgerId, body(PURPOSE, sha, items));
        assertEquals(403, ledgerForbidden.statusCode(), ledgerForbidden.body());
        assertEquals("批量导入 餐饮美食", remarkOf(row));

        String token = createToken("关闭", ledgerId, "write", 3, true);
        properties.setEnabled(false);
        HttpResponse<String> disabled = post(token, ledgerId, body(PURPOSE, sha, items));
        assertEquals(404, disabled.statusCode(), disabled.body());
        assertEquals("批量导入 餐饮美食", remarkOf(row));
        properties.setEnabled(true);

        // 读写总闸关闭：备注修复开关即使开启也拒绝执行，且不回备注内容
        mcpWriteProperties.setEnabled(false);
        try {
            HttpResponse<String> gateOff = post(token, ledgerId, body(PURPOSE, sha, items));
            assertEquals(403, gateOff.statusCode(), gateOff.body());
            assertTrue(gateOff.body().contains("write_disabled"), gateOff.body());
        } finally {
            mcpWriteProperties.setEnabled(true);
        }
        assertEquals("批量导入 餐饮美食", remarkOf(row));
    }

    @Test
    void revokedTokenCannotWrite() throws Exception {
        Fixture row = insertHistorical(1, "餐饮美食", "批量导入 餐饮美食");
        List<BillRemarkRepairItemBO> items = List.of(item(row, "示例备注一"));
        String sha = approve(items);
        TokenCreated created = createTokenWithId("撤销", ledgerId, "write", 3, true);

        mockMvc.perform(delete("/user/mcp-token/revoke").param("id", String.valueOf(created.id))
                        .header("Authorization", "Bearer " + jwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        HttpResponse<String> response = post(created.token, ledgerId, body(PURPOSE, sha, items));
        assertEquals(401, response.statusCode(), response.body());
        assertEquals("批量导入 餐饮美食", remarkOf(row));
    }

    @Test
    void twoTierIssuanceGuardsForRemarkRepairCapability() throws Exception {
        // 旧 bill_remark_repair 已停止新签：备注修复改由两档 write 授予（清单摘要/单账本/行数限制仍在入口校验）
        Map<String, Object> legacy = new LinkedHashMap<>();
        legacy.put("name", "旧备注修复");
        legacy.put("ledgerIds", List.of(String.valueOf(ledgerId)));
        legacy.put("scope", "bill_remark_repair");
        legacy.put("includeRemark", false);
        legacy.put("expiresDays", 3);
        legacy.put("riskConsent", true);
        mockMvc.perform(MockMvcRequestBuilders.post("/user/mcp-token/create").header("Authorization", "Bearer " + jwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(legacy)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(1021000003));

        Map<String, Object> noConsent = new LinkedHashMap<>();
        noConsent.put("name", "无同意");
        noConsent.put("ledgerIds", List.of(String.valueOf(ledgerId)));
        noConsent.put("scope", "write");
        noConsent.put("includeRemark", false);
        noConsent.put("expiresDays", 3);
        mockMvc.perform(MockMvcRequestBuilders.post("/user/mcp-token/create").header("Authorization", "Bearer " + jwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(noConsent)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(1021000007));

        // 读写总闸关闭时拒绝签发 write（备注修复能力随 write 一并关闭）
        mcpWriteProperties.setEnabled(false);
        try {
            Map<String, Object> gateOff = new LinkedHashMap<>();
            gateOff.put("name", "总闸关闭");
            gateOff.put("ledgerIds", List.of(String.valueOf(ledgerId)));
            gateOff.put("scope", "write");
            gateOff.put("includeRemark", false);
            gateOff.put("expiresDays", 3);
            gateOff.put("riskConsent", true);
            mockMvc.perform(MockMvcRequestBuilders.post("/user/mcp-token/create")
                            .header("Authorization", "Bearer " + jwt)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(gateOff)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(1021000017));
        } finally {
            mcpWriteProperties.setEnabled(true);
        }

        // 未配置批准清单时能力探测为 false（fail-closed）
        mockMvc.perform(get("/bill/batch/capability").header("Authorization", "Bearer " + jwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.remarkRepairEnabled").value(false));

        // 合法：两档 write + 显式同意，落库为内部编码
        createToken("合法短期", ledgerId, "write", 3, true);
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM system_mcp_token WHERE scope='write'", Integer.class));
        properties.setManifestSha256(DigestUtil.sha256Hex("approved-manifest"));
        mockMvc.perform(get("/bill/batch/capability").header("Authorization", "Bearer " + jwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.remarkRepairEnabled").value(true));
    }

    private String approve(List<BillRemarkRepairItemBO> items) {
        List<BillRemarkRepairManifest.Entry> entries = BillRemarkRepairManifest.normalize(ledgerId, PURPOSE, items);
        String sha = BillRemarkRepairManifest.sha256(
                BillRemarkRepairManifest.canonicalText(ledgerId, PURPOSE, entries));
        properties.setManifestSha256(sha);
        return sha;
    }

    private String body(String purpose, String sha, List<BillRemarkRepairItemBO> items) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("purpose", purpose);
        if (sha != null) {
            body.put("manifestSha256", sha);
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (BillRemarkRepairItemBO item : items) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("batchId", item.getBatchId());
            row.put("rowNo", Integer.parseInt(item.getRowNo()));
            row.put("billId", item.getBillId());
            row.put("sourceRefHash", item.getSourceRefHash());
            row.put("remark", item.getRemark());
            rows.add(row);
        }
        body.put("rows", rows);
        return objectMapper.writeValueAsString(body);
    }

    private HttpResponse<String> post(String token, Long ledgerId, String body) throws Exception {
        HttpClient client = HttpClient.newHttpClient();
        HttpRequest request = HttpRequest.newBuilder(URI.create(
                        "http://127.0.0.1:" + port + "/mcp/bill-remark-repair/apply?ledgerId=" + ledgerId))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private String createToken(String name, Long tokenLedger, String scope, int days, boolean consent)
            throws Exception {
        return createTokenWithId(name, tokenLedger, scope, days, consent).token;
    }

    private TokenCreated createTokenWithId(String name, Long tokenLedger, String scope, int days, boolean consent)
            throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("ledgerIds", List.of(String.valueOf(tokenLedger)));
        body.put("scope", scope);
        // 两档签发必须显式声明备注出站（此处统一不勾备注）
        body.put("includeRemark", false);
        body.put("expiresDays", days);
        if (consent) {
            body.put("riskConsent", true);
        }
        String response = mockMvc.perform(MockMvcRequestBuilders.post("/user/mcp-token/create")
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
        assertTrue(token.startsWith("bmcp_"));
        return new TokenCreated(data.path("id").asLong(), token);
    }

    private Fixture insertHistorical(int index, String summary, String remark) {
        long batchId = BATCH_BASE + index;
        long billId = BILL_BASE + index;
        String hash = DigestUtil.sha256Hex("ALIPAY_DETAIL|" + ALIAS + "|TXN-" + index);
        Timestamp time = Timestamp.valueOf("2026-10-01 10:00:00");
        jdbcTemplate.update("INSERT INTO bill(id,ledger_id,wallet_id,category_id,type,amount,bill_time,remark,deleted) "
                        + "VALUES(?,?,?,?,?,?,?,?,0)",
                billId, ledgerId, walletId, categoryId, 1, new BigDecimal("10.00"), time, remark);
        jdbcTemplate.update("INSERT INTO bill_batch(id,user_id,ledger_id,source_type,source_account_alias,"
                        + "input_hash,content_hash,status,version,total_rows,ready_rows,expires_time,submitted_time,"
                        + "receipt,deleted) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,0)",
                batchId, userId, ledgerId, "ALIPAY_DETAIL", ALIAS, hash, hash, 1, 1, 1, 1,
                Timestamp.valueOf("2026-12-31 00:00:00"), time, "{\"submittedCount\":1}");
        jdbcTemplate.update("INSERT INTO bill_batch_row(batch_id,user_id,ledger_id,row_no,source_type,"
                        + "source_ref_hash,source_account_alias,occurred_at,direction,amount,summary,status,bill_id,"
                        + "committed_source_key,deleted) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,0)",
                batchId, userId, ledgerId, index, "ALIPAY_DETAIL", hash, ALIAS, time, 1, new BigDecimal("10.00"),
                summary, 1, billId, DigestUtil.sha256Hex(userId + "|" + ledgerId + "|" + hash));
        return new Fixture(batchId, index, billId, hash);
    }

    private BillRemarkRepairItemBO item(Fixture fixture, String remark) {
        BillRemarkRepairItemBO item = new BillRemarkRepairItemBO();
        item.setBatchId(String.valueOf(fixture.batchId));
        item.setRowNo(String.valueOf(fixture.rowNo));
        item.setBillId(String.valueOf(fixture.billId));
        item.setSourceRefHash(fixture.sourceRefHash);
        item.setRemark(remark);
        item.setRemarkPresent(true);
        return item;
    }

    private String remarkOf(Fixture fixture) {
        return jdbcTemplate.queryForObject("SELECT remark FROM bill WHERE id=?", String.class, fixture.billId);
    }

    private String statusReason(JsonNode receipt, Fixture fixture) {
        for (JsonNode row : receipt.path("rows")) {
            if (row.path("batchId").asText().equals(String.valueOf(fixture.batchId))
                    && row.path("rowNo").asInt() == fixture.rowNo) {
                return row.path("reason").asText();
            }
        }
        return null;
    }

    private static final class Fixture {
        private final long batchId;
        private final int rowNo;
        private final long billId;
        private final String sourceRefHash;

        private Fixture(long batchId, int rowNo, long billId, String sourceRefHash) {
            this.batchId = batchId;
            this.rowNo = rowNo;
            this.billId = billId;
            this.sourceRefHash = sourceRefHash;
        }
    }

    private static final class TokenCreated {
        private final long id;
        private final String token;

        private TokenCreated(long id, String token) {
            this.id = id;
            this.token = token;
        }
    }
}
