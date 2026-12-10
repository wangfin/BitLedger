package com.bitledger.service;

import com.bitledger.config.BillBatchProperties;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.pojo.bo.BillBatchApplyBO;
import com.bitledger.pojo.bo.BillBatchConfirmBO;
import com.bitledger.pojo.bo.BillBatchPrepareBO;
import com.bitledger.pojo.bo.RewardPermitIssueSpec;
import com.bitledger.pojo.vo.BillBatchApplyVO;
import com.bitledger.pojo.vo.BillBatchUploadVO;
import com.bitledger.pojo.vo.BillBatchVO;
import com.bitledger.pojo.vo.RewardPermitResult;
import com.bitledger.service.impl.McpBillApplyService;
import com.bitledger.service.impl.RewardPermitService;
import com.bitledger.utils.ServiceException;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 真实 MySQL 隔离验证：微信活动奖励一次性许可（签发 → 派生草稿 → 现有 MCP 精确选集入账 → 回执）。
 * <p>全部数据为合成微信 XLSX 原件；不读取真实账单、交易号、Token 或凭据。
 */
@SpringBootTest(classes = com.bitledger.Application.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "spring.autoconfigure.exclude=com.github.xiaoymin.knife4j.spring.configuration.Knife4jAutoConfiguration",
                "bitledger.mcp.enabled=true",
                "bitledger.mcp-write.enabled=true"
        })
@ActiveProfiles("test")
class McpRewardPermitMysqlIT {

    private static final Charset GB18030 = Charset.forName("GB18030");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final String MARKER = "SYNTHMARK";
    private static final List<String> WECHAT_HEADER = List.of(
            "交易时间", "交易类型", "交易对方", "商品", "收/支", "金额(元)", "支付方式", "当前状态", "交易单号", "商户单号", "备注");

    @Autowired
    private BillBatchService billBatchService;

    @Autowired
    private McpBillApplyService mcpBillApplyService;

    @Autowired
    private RewardPermitService rewardPermitService;

    @Autowired
    private BillBatchProperties billBatchProperties;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ApplicationContext applicationContext;

    @LocalServerPort
    private int port;

    @TempDir
    Path tempDir;

    private Long userId;
    private Long ledgerId;
    private Long walletId;
    private Long expenseCategoryId;
    private Long incomeCategoryId;
    private Long otherIncomeCategoryId;
    private Long writeTokenId;
    private String writeTokenRaw;
    private McpSyncClient client;

    @BeforeEach
    void setUp() {
        jdbcTemplate.execute("DROP TRIGGER IF EXISTS permit_it_fail");
        jdbcTemplate.update("DELETE FROM bill_attachment");
        jdbcTemplate.update("DELETE FROM bill_batch_permit_row");
        jdbcTemplate.update("DELETE FROM bill_batch_permit");
        jdbcTemplate.update("DELETE FROM bill_batch_row");
        jdbcTemplate.update("DELETE FROM bill_batch");
        jdbcTemplate.update("DELETE FROM bill");
        jdbcTemplate.update("DELETE FROM wallet");
        jdbcTemplate.update("DELETE FROM category");
        jdbcTemplate.update("DELETE FROM ledger");
        jdbcTemplate.update("DELETE FROM system_mcp_token");
        jdbcTemplate.update("DELETE FROM system_user");
        jdbcTemplate.update("INSERT INTO system_user(username,password,nickname,status,theme) VALUES(?,?,?,?,?)",
                "it_permit_user", "x", "it", 0, "A");
        userId = jdbcTemplate.queryForObject("SELECT id FROM system_user WHERE username='it_permit_user'", Long.class);
        jdbcTemplate.update("INSERT INTO ledger(user_id,name,remark,sort,status) VALUES(?,?,?,?,?)",
                userId, "it_permit_ledger", "", 0, 0);
        ledgerId = jdbcTemplate.queryForObject("SELECT id FROM ledger WHERE user_id=? AND name='it_permit_ledger'",
                Long.class, userId);
        jdbcTemplate.update("INSERT INTO wallet(ledger_id,name,balance,currency,type,`group`,status) VALUES(?,?,?,?,?,?,?)",
                ledgerId, "it_permit_wallet", new BigDecimal("1000.00"), "CNY", 13, 1, 0);
        walletId = jdbcTemplate.queryForObject("SELECT id FROM wallet WHERE ledger_id=? AND name='it_permit_wallet'",
                Long.class, ledgerId);
        jdbcTemplate.update("INSERT INTO category(ledger_id,parent_id,name,type,status) VALUES(?,?,?,?,?)",
                0L, 0L, "it_permit_expense", 1, 0);
        expenseCategoryId = jdbcTemplate.queryForObject(
                "SELECT id FROM category WHERE name='it_permit_expense'", Long.class);
        jdbcTemplate.update("INSERT INTO category(ledger_id,parent_id,name,type,status) VALUES(?,?,?,?,?)",
                0L, 0L, "it_permit_income", 2, 0);
        incomeCategoryId = jdbcTemplate.queryForObject(
                "SELECT id FROM category WHERE name='it_permit_income'", Long.class);
        jdbcTemplate.update("INSERT INTO category(ledger_id,parent_id,name,type,status) VALUES(?,?,?,?,?)",
                0L, 0L, "it_permit_income_other", 2, 0);
        otherIncomeCategoryId = jdbcTemplate.queryForObject(
                "SELECT id FROM category WHERE name='it_permit_income_other'", Long.class);
        LoginUserContext.set(new LoginUserContext.LoginUser(userId, "it_permit_user"));
        billBatchProperties.setPermitIssueEnabled(true);
        TokenPair pair = insertTokenPair(McpAuthResult.SCOPE_WRITE);
        writeTokenId = pair.id;
        writeTokenRaw = pair.raw;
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
        billBatchProperties.setPermitIssueEnabled(false);
        billBatchProperties.setFastApplyEnabled(true);
        billBatchProperties.setAutonomousEnabled(true);
    }

    @Test
    void issuesWechatPermitAppliesSyntheticTwelveAndReplaysStableReceipt() throws Exception {
        Fixture fixture = prepareCommittedBatches();
        assertEquals(1, batchStatus(fixture.batchA));
        assertEquals(1, batchStatus(fixture.batchB));
        assertEquals(5, countBills());
        assertEquals(new BigDecimal("980.00"), balance());
        String receiptABefore = batchReceipt(fixture.batchA);
        String receiptBBefore = batchReceipt(fixture.batchB);

        RewardPermitResult permit = rewardPermitService.issue(fixture.spec(writeTokenId, 60));
        assertEquals(12, permit.getRowCount());
        assertEquals("37.47", permit.getTotalAmount().toPlainString());
        assertEquals("PERMIT_DERIVED", jdbcTemplate.queryForObject(
                "SELECT source_type FROM bill_batch WHERE id=?", String.class, permit.getDerivedBatchId()));
        assertEquals(12, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bill_batch_permit_row WHERE permit_id=?", Integer.class, permit.getPermitId()));
        assertEquals(12, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bill_batch_row WHERE batch_id=? AND category_id=? AND wallet_id=?",
                Integer.class, permit.getDerivedBatchId(), incomeCategoryId, walletId));

        client = clientFor(writeTokenRaw);
        client.initialize();
        McpSchema.CallToolResult applied = client.callTool(new McpSchema.CallToolRequest(
                "apply_bill_import", sdkApplyArgs(permit, "permit-apply-1", incomeCategoryId)));
        assertFalse(applied.isError(), text(applied));
        assertTrue(text(applied).contains("\"submittedCount\":12"), text(applied));
        assertTrue(text(applied).contains("\"incomeAmount\":\"37.47\""), text(applied));
        assertEquals(17, countBills());
        assertEquals(new BigDecimal("1017.47"), balance());
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT status FROM bill_batch_permit WHERE id=?", Integer.class, permit.getPermitId()));
        assertNotNull(jdbcTemplate.queryForObject(
                "SELECT consumed_time FROM bill_batch_permit WHERE id=?", java.sql.Timestamp.class,
                permit.getPermitId()));
        assertNotNull(batchReceipt(permit.getDerivedBatchId()));
        assertEquals(receiptABefore, batchReceipt(fixture.batchA));
        assertEquals(receiptBBefore, batchReceipt(fixture.batchB));
        assertEquals(12, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bill_batch_row WHERE reason_code='UNKNOWN_TYPE' AND bill_id IS NULL",
                Integer.class));

        McpSchema.CallToolResult replay = client.callTool(new McpSchema.CallToolRequest(
                "apply_bill_import", sdkApplyArgs(permit, "permit-apply-1", incomeCategoryId)));
        assertFalse(replay.isError(), text(replay));
        assertTrue(text(replay).contains("\"submittedCount\":12"), text(replay));
        assertEquals(17, countBills());
        assertEquals(new BigDecimal("1017.47"), balance());
        McpSchema.CallToolResult receipt = client.callTool(new McpSchema.CallToolRequest(
                "get_bill_import_receipt", Map.of("batchId", String.valueOf(permit.getDerivedBatchId()),
                        "requestKey", "permit-apply-1")));
        assertFalse(receipt.isError(), text(receipt));
        assertTrue(text(receipt).contains("\"submittedCount\":12"), text(receipt));

        McpSchema.CallToolResult conflict = client.callTool(new McpSchema.CallToolRequest(
                "apply_bill_import", sdkApplyArgs(permit, "permit-apply-2", incomeCategoryId)));
        assertTrue(conflict.isError(), text(conflict));

        Long otherWrite = insertToken(McpAuthResult.SCOPE_WRITE);
        assertError(ErrorCodeConstants.BILL_BATCH_PERMIT_INVALID,
                () -> mcpBillApplyService.apply(otherWrite, applyBO(permit, "permit-apply-1", incomeCategoryId)));
    }

    @Test
    void rejectsCategoryWalletRebindingAndNonPermitEntryPoints() throws Exception {
        Fixture fixture = prepareCommittedBatches();
        RewardPermitResult permit = rewardPermitService.issue(fixture.spec(writeTokenId, 60));
        assertError(ErrorCodeConstants.BILL_BATCH_PERMIT_ROW_REJECTED,
                () -> mcpBillApplyService.apply(writeTokenId,
                        applyBO(permit, "permit-other-category", otherIncomeCategoryId)));
        assertEquals(12, mcpBillApplyService.apply(writeTokenId,
                applyBO(permit, "permit-correct", incomeCategoryId)).getSubmittedCount());

        RewardPermitResult p2 = rewardPermitService.issue(fixture.spec(writeTokenId, 60));
        Long readToken = insertToken(McpAuthResult.SCOPE_READ_V2);
        assertError(ErrorCodeConstants.MCP_SCOPE_FORBIDDEN,
                () -> mcpBillApplyService.apply(readToken, applyBO(p2, "permit-read", incomeCategoryId)));
        Long legacy = insertToken(McpAuthResult.SCOPE_BILL_APPLY_EXCEPTION);
        assertError(ErrorCodeConstants.BILL_BATCH_PERMIT_INVALID,
                () -> mcpBillApplyService.apply(legacy, applyBO(p2, "permit-legacy", incomeCategoryId)));
        Long wrongLedger = insertTokenWithLedger(McpAuthResult.SCOPE_WRITE, "[999999]");
        assertError(ErrorCodeConstants.MCP_LEDGER_FORBIDDEN,
                () -> mcpBillApplyService.apply(wrongLedger, applyBO(p2, "permit-wrong-ledger", incomeCategoryId)));
        Long otherWrite = insertToken(McpAuthResult.SCOPE_WRITE);
        assertError(ErrorCodeConstants.BILL_BATCH_PERMIT_INVALID,
                () -> mcpBillApplyService.apply(otherWrite, applyBO(p2, "permit-other-token", incomeCategoryId)));
        BillBatchApplyBO partial = applyBO(p2, "permit-partial", incomeCategoryId);
        partial.setRows(partial.getRows().subList(0, 11));
        assertError(ErrorCodeConstants.BILL_BATCH_PERMIT_INVALID,
                () -> mcpBillApplyService.apply(writeTokenId, partial));
        rewardPermitService.revoke(p2.getPermitId(), "OWNER-AUTH-REVOKE");
        assertError(ErrorCodeConstants.BILL_BATCH_PERMIT_INVALID,
                () -> mcpBillApplyService.apply(writeTokenId, applyBO(p2, "permit-revoked", incomeCategoryId)));

        RewardPermitResult p3 = rewardPermitService.issue(fixture.spec(writeTokenId, 60));
        jdbcTemplate.update("UPDATE bill_batch_permit SET expires_time=DATE_SUB(NOW(), INTERVAL 1 MINUTE) WHERE id=?",
                p3.getPermitId());
        assertError(ErrorCodeConstants.BILL_BATCH_PERMIT_INVALID,
                () -> mcpBillApplyService.apply(writeTokenId, applyBO(p3, "permit-expired", incomeCategoryId)));

        BillBatchUploadVO reward = uploadWechat("微信-账户P", "plain-reward", new String[]{}, new String[]{"1.00"}, "P");
        assertError(ErrorCodeConstants.MCP_UNKNOWN_TYPE_EXCEPTION_DISABLED,
                () -> mcpBillApplyService.apply(writeTokenId, applyBO(reward, "plain-reward-apply",
                        item(1, incomeCategoryId, walletId, "CASH_REWARD"))));

        assertEquals(17, countBills());
        assertEquals(new BigDecimal("1017.47"), balance());
    }

    @Test
    void issuanceRejectsNonWechatNonArrivedPseudoMarkerAndDuplicateCanonical() throws Exception {
        // 支付宝 CSV 原件：平台不符，拒绝
        byte[] aliCsv = alipayCsv(rewardAlipayRow("TXN-ALI-1", "3.00"));
        BillBatchUploadVO alipay = uploadBytes("支付宝-账户A", "alipay-reward", "alipay.csv", aliCsv);
        jdbcTemplate.update("UPDATE bill_batch SET status=1 WHERE id=?", alipay.getBatchId());
        Path aliPath = tempDir.resolve("alipay-reward.csv");
        Files.write(aliPath, aliCsv);
        RewardPermitIssueSpec aliSpec = specForBatch(alipay, aliPath, 1);
        assertError(ErrorCodeConstants.BILL_BATCH_PERMIT_SOURCE_MISMATCH,
                () -> rewardPermitService.issue(aliSpec));

        // 非“已到账”：其他/收入/成功但状态=已完成，不可走许可
        BillBatchUploadVO notArrived = uploadWechatCustom("微信-账户Y", "not-arrived-2", new String[]{"1.00"},
                new String[]{"其他", "收入", "2.00", "已完成", MARKER, MARKER}, "U");
        commitNormal(notArrived, 1);
        RewardPermitIssueSpec notArrivedSpec = specForBatch(notArrived, fileOf("not-arrived-2"), 2);
        assertError(ErrorCodeConstants.BILL_BATCH_PERMIT_SOURCE_MISMATCH,
                () -> rewardPermitService.issue(notArrivedSpec));

        // 伪相似活动标识（含标记但非完全一致）拒绝
        BillBatchUploadVO pseudo = uploadWechatCustom("微信-账户Z", "pseudo-marker", new String[]{"1.00"},
                new String[]{"其他", "收入", "2.00", "已到账", MARKER + "-副本", MARKER + "-副本"}, "V");
        commitNormal(pseudo, 1);
        RewardPermitIssueSpec pseudoSpec = specForBatch(pseudo, fileOf("pseudo-marker"), 2);
        assertError(ErrorCodeConstants.BILL_BATCH_PERMIT_SOURCE_MISMATCH,
                () -> rewardPermitService.issue(pseudoSpec));

        // 一许可内双别名同 txn：签发阶段 canonical 去重拒绝
        String sharedTxn = txn("S", 1);
        BillBatchUploadVO dupA = uploadBytes("微信-别名A", "dup-a", "dup-a.csv",
                wechatXlsxWithRewardTxn(new String[]{"1.00"}, "2.00", "DA", sharedTxn));
        BillBatchUploadVO dupB = uploadBytes("微信-别名B", "dup-b", "dup-b.csv",
                wechatXlsxWithRewardTxn(new String[]{"1.00"}, "2.00", "DB", sharedTxn));
        commitNormal(dupA, 1);
        commitNormal(dupB, 1);
        RewardPermitIssueSpec dupSpec = baseSpec(writeTokenId);
        dupSpec.setSourceFiles(List.of(sourceFile(fileOf("dup-a")), sourceFile(fileOf("dup-b"))));
        dupSpec.setSourceBatches(List.of(sourceBatch(dupA, 2), sourceBatch(dupB, 2)));
        assertError(ErrorCodeConstants.BILL_BATCH_PERMIT_SOURCE_MISMATCH,
                () -> rewardPermitService.issue(dupSpec));

        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill_batch_permit", Integer.class));
    }

    @Test
    void sameSourceIsSingleConsumptionAcrossPermitsAndAliases() throws Exception {
        Fixture fixture = prepareCommittedBatches();
        RewardPermitResult first = rewardPermitService.issue(fixture.spec(writeTokenId, 60));
        assertEquals(12, mcpBillApplyService.apply(writeTokenId,
                applyBO(first, "permit-first", incomeCategoryId)).getSubmittedCount());

        RewardPermitResult second = rewardPermitService.issue(fixture.spec(writeTokenId, 60));
        assertError(ErrorCodeConstants.BILL_BATCH_PERMIT_ROW_REJECTED,
                () -> mcpBillApplyService.apply(writeTokenId, applyBO(second, "permit-second", incomeCategoryId)));
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT status FROM bill_batch_permit WHERE id=?", Integer.class, second.getPermitId()));

        jdbcTemplate.update("UPDATE bill SET deleted=1 WHERE ledger_id=?", ledgerId);
        RewardPermitResult third = rewardPermitService.issue(fixture.spec(writeTokenId, 60));
        assertError(ErrorCodeConstants.BILL_BATCH_PERMIT_ROW_REJECTED,
                () -> mcpBillApplyService.apply(writeTokenId, applyBO(third, "permit-deleted", incomeCategoryId)));
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill WHERE deleted=0", Integer.class));
    }

    @Test
    void concurrentSamePermitAndCrossPermitSameSourceWriteOnce() throws Exception {
        Fixture fixture = prepareCommittedBatches();
        RewardPermitResult permit = rewardPermitService.issue(fixture.spec(writeTokenId, 60));
        int billsBefore = countBills();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Object>> futures = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                futures.add(pool.submit(() -> {
                    LoginUserContext.set(new LoginUserContext.LoginUser(userId, "it_permit_user"));
                    try {
                        start.await();
                        try {
                            return mcpBillApplyService.apply(writeTokenId,
                                    applyBO(permit, "permit-conc", incomeCategoryId));
                        } catch (ServiceException e) {
                            return e.getCode();
                        }
                    } finally {
                        LoginUserContext.clear();
                    }
                }));
            }
            start.countDown();
            futures.get(0).get();
            futures.get(1).get();
        } finally {
            pool.shutdownNow();
        }
        assertEquals(billsBefore + 12, countBills());
        assertEquals(new BigDecimal("1017.47"), balance());
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT status FROM bill_batch_permit WHERE id=?", Integer.class, permit.getPermitId()));

        String shared = txn("X", 3);
        BillBatchUploadVO a = uploadBytes("微信-并发A", "conc-a", "conc-a.csv",
                wechatXlsxWithRewardTxn(new String[]{"1.00"}, "2.00", "CA", shared));
        BillBatchUploadVO b = uploadBytes("微信-并发B", "conc-b", "conc-b.csv",
                wechatXlsxWithRewardTxn(new String[]{"1.00"}, "2.00", "CB", shared));
        commitNormal(a, 1);
        commitNormal(b, 1);
        Long token2 = insertToken(McpAuthResult.SCOPE_WRITE);
        final RewardPermitResult pa = rewardPermitService.issue(specForBatch(a, fileOf("conc-a"), 2));
        final RewardPermitResult pb = rewardPermitService.issue(specForBatch(b, fileOf("conc-b"), 2));
        int before = countBills();
        CountDownLatch start2 = new CountDownLatch(1);
        ExecutorService pool2 = Executors.newFixedThreadPool(2);
        try {
            List<Future<Object>> fs = new ArrayList<>();
            fs.add(pool2.submit(() -> {
                LoginUserContext.set(new LoginUserContext.LoginUser(userId, "it_permit_user"));
                try {
                    start2.await();
                    try {
                        return mcpBillApplyService.apply(writeTokenId, applyBO(pa, "conc-pa", incomeCategoryId));
                    } catch (ServiceException e) {
                        return e.getCode();
                    }
                } finally {
                    LoginUserContext.clear();
                }
            }));
            fs.add(pool2.submit(() -> {
                LoginUserContext.set(new LoginUserContext.LoginUser(userId, "it_permit_user"));
                try {
                    start2.await();
                    try {
                        return mcpBillApplyService.apply(token2, applyBO(pb, "conc-pb", incomeCategoryId));
                    } catch (ServiceException e) {
                        return e.getCode();
                    }
                } finally {
                    LoginUserContext.clear();
                }
            }));
            start2.countDown();
            fs.get(0).get();
            fs.get(1).get();
        } finally {
            pool2.shutdownNow();
        }
        assertEquals(before + 1, countBills());
    }

    @Test
    void endpointFaultRollsBackEverythingThenSameKeyRetrySucceeds() throws Exception {
        Fixture fixture = prepareCommittedBatches();
        RewardPermitResult permit = rewardPermitService.issue(fixture.spec(writeTokenId, 60));
        int billsBefore = countBills();
        BigDecimal balanceBefore = balance();
        long derived = permit.getDerivedBatchId();
        jdbcTemplate.execute("CREATE TRIGGER permit_it_fail BEFORE UPDATE ON bill_batch FOR EACH ROW "
                + "BEGIN IF NEW.id = " + derived + " AND NEW.receipt IS NOT NULL THEN "
                + "SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'permit-it-fail'; END IF; END");
        try {
            assertError(ErrorCodeConstants.MCP_APPLY_RESULT_UNKNOWN,
                    () -> mcpBillApplyService.apply(writeTokenId,
                            applyBO(permit, "permit-fault", incomeCategoryId)));
            assertEquals(billsBefore, countBills());
            assertEquals(balanceBefore, balance());
            assertEquals(0, jdbcTemplate.queryForObject(
                    "SELECT status FROM bill_batch_permit WHERE id=?", Integer.class, permit.getPermitId()));
            assertNull(jdbcTemplate.queryForObject(
                    "SELECT consumed_time FROM bill_batch_permit WHERE id=?", java.sql.Timestamp.class,
                    permit.getPermitId()));
            assertEquals(0, jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM bill_batch_permit_row WHERE permit_id=? AND consumed_canonical_key IS NOT NULL",
                    Integer.class, permit.getPermitId()));
            assertEquals(1, jdbcTemplate.queryForObject(
                    "SELECT version FROM bill_batch WHERE id=?", Integer.class, derived));
            assertNull(jdbcTemplate.queryForObject(
                    "SELECT receipt FROM bill_batch WHERE id=?", String.class, derived));
            assertEquals(0, jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM bill_batch_row WHERE batch_id=? AND committed_source_key IS NOT NULL",
                    Integer.class, derived));
        } finally {
            jdbcTemplate.execute("DROP TRIGGER IF EXISTS permit_it_fail");
        }
        assertEquals(12, mcpBillApplyService.apply(writeTokenId,
                applyBO(permit, "permit-fault", incomeCategoryId)).getSubmittedCount());
        assertEquals(billsBefore + 12, countBills());
        assertEquals(new BigDecimal("1017.47"), balance());
        assertNotNull(batchReceipt(derived));
        assertEquals(12, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bill_batch_permit_row WHERE permit_id=? AND consumed_canonical_key IS NOT NULL",
                Integer.class, permit.getPermitId()));
    }

    @Test
    void offlineRunnerIssuesPermitAndMcpToolAppliesThroughRealEntry() throws Exception {
        Fixture fixture = prepareCommittedBatches();
        RewardPermitIssueSpec spec = fixture.spec(writeTokenId, 60);
        Path specFile = tempDir.resolve("permit-spec.json");
        new com.fasterxml.jackson.databind.ObjectMapper().writeValue(specFile.toFile(), spec);

        try (org.springframework.context.ConfigurableApplicationContext context =
                     new org.springframework.boot.builder.SpringApplicationBuilder(
                             com.bitledgerops.RewardPermitIssueMain.class)
                             .web(org.springframework.boot.WebApplicationType.NONE)
                             .profiles("test")
                             .properties(
                                     "spring.autoconfigure.exclude=com.github.xiaoymin.knife4j.spring.configuration.Knife4jAutoConfiguration",
                                     "bitledger.bill-batch.permit-issue-enabled=true")
                             .run("--op=issue", "--spec=" + specFile)) {
            assertFalse(context instanceof org.springframework.boot.web.context.WebServerApplicationContext);
            assertFalse(context.containsBean(
                    "org.springframework.context.annotation.internalScheduledAnnotationProcessor"));
        }

        Long permitId = jdbcTemplate.queryForObject(
                "SELECT id FROM bill_batch_permit ORDER BY id DESC LIMIT 1", Long.class);
        Long derivedId = jdbcTemplate.queryForObject(
                "SELECT derived_batch_id FROM bill_batch_permit WHERE id=?", Long.class, permitId);
        Map<String, Object> batch = jdbcTemplate.queryForMap(
                "SELECT version, content_hash FROM bill_batch WHERE id=?", derivedId);
        RewardPermitResult permit = new RewardPermitResult();
        permit.setPermitId(permitId);
        permit.setDerivedBatchId(derivedId);
        permit.setVersion(((Number) batch.get("version")).intValue());
        permit.setContentHash(String.valueOf(batch.get("content_hash")));
        permit.setRowCount(12);

        client = clientFor(writeTokenRaw);
        client.initialize();
        McpSchema.CallToolResult result = client.callTool(new McpSchema.CallToolRequest(
                "apply_bill_import", sdkApplyArgs(permit, "runner-apply-1", incomeCategoryId)));
        assertFalse(result.isError(), text(result));
        assertTrue(text(result).contains("\"submittedCount\":12"), text(result));
        assertEquals(17, countBills());
        assertEquals(new BigDecimal("1017.47"), balance());
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT status FROM bill_batch_permit WHERE id=?", Integer.class, permitId));
    }

    @Test
    void prepareStateForPackagedRunnerSmoke() throws Exception {
        // 为 fat-jar runner 冒烟准备可复用的已提交批次与规格文件（仅本地验证用）
        Path dir = Path.of("target", "ops-smoke").toAbsolutePath();
        Files.createDirectories(dir);
        BillBatchUploadVO a = uploadWechatTo(dir, "微信-账户A", "pack-a",
                new String[]{"2.00"}, new String[]{"3.00"}, "PA");
        BillBatchUploadVO b = uploadWechatTo(dir, "微信-账户B", "pack-b",
                new String[]{"3.00"}, new String[]{"4.00"}, "PB");
        commitNormal(a, 1);
        commitNormal(b, 1);
        assertEquals(2, countBills());
        RewardPermitIssueSpec spec = baseSpec(writeTokenId);
        spec.setSourceFiles(List.of(sourceFile(dir.resolve("pack-a.csv")), sourceFile(dir.resolve("pack-b.csv"))));
        spec.setSourceBatches(List.of(sourceBatch(a, 2), sourceBatch(b, 2)));
        new com.fasterxml.jackson.databind.ObjectMapper().writeValue(dir.resolve("spec.json").toFile(), spec);
    }

    @Test
    void applicationContextDoesNotRegisterOpsRunner() {
        assertTrue(applicationContext.getBeansOfType(com.bitledgerops.RewardPermitIssueMain.class).isEmpty());
    }

    // ---------------------------------------------------------------------
    // fixtures
    // ---------------------------------------------------------------------

    private Fixture prepareCommittedBatches() throws Exception {
        BillBatchUploadVO a = uploadWechat("微信-账户A", "wechat-a",
                new String[]{"2.00", "3.00", "4.00"},
                new String[]{"3.00", "3.00", "3.00", "3.00", "3.00", "3.00", "3.00", "3.00", "2.89"}, "A");
        BillBatchUploadVO b = uploadWechat("微信-账户B", "wechat-b",
                new String[]{"5.00", "6.00"},
                new String[]{"3.52", "3.52", "3.54"}, "B");
        commitNormal(a, 3);
        commitNormal(b, 2);
        return new Fixture(a, tempDir.resolve("wechat-a.csv"), b, tempDir.resolve("wechat-b.csv"));
    }

    private BillBatchUploadVO uploadWechat(String alias, String key, String[] normalAmounts,
                                           String[] rewardAmounts, String tag) throws Exception {
        return uploadBytes(alias, key, key + ".csv", wechatXlsx(normalAmounts, rewardAmounts, tag));
    }

    private BillBatchUploadVO uploadWechatCustom(String alias, String key, String[] normalAmounts,
                                                 String[] reward, String tag) throws Exception {
        return uploadBytes(alias, key, key + ".csv", wechatXlsxCustom(normalAmounts, reward, tag));
    }

    private BillBatchUploadVO uploadBytes(String alias, String key, String filename, byte[] content) throws Exception {
        LoginUserContext.set(new LoginUserContext.LoginUser(userId, "it_permit_user"));
        BillBatchUploadVO vo = billBatchService.upload(content, filename, ledgerId, alias, key);
        Files.write(tempDir.resolve(filename), content);
        return vo;
    }

    private BillBatchUploadVO uploadWechatTo(Path dir, String alias, String key, String[] normalAmounts,
                                             String[] rewardAmounts, String tag) throws Exception {
        byte[] content = wechatXlsx(normalAmounts, rewardAmounts, tag);
        LoginUserContext.set(new LoginUserContext.LoginUser(userId, "it_permit_user"));
        BillBatchUploadVO vo = billBatchService.upload(content, key + ".csv", ledgerId, alias, key);
        Files.write(dir.resolve(key + ".csv"), content);
        return vo;
    }

    private byte[] wechatXlsx(String[] normalAmounts, String[] rewardAmounts, String tag) {
        List<List<String>> data = new ArrayList<>();
        int n = 1;
        for (String amount : normalAmounts) {
            data.add(wechatRow("商户消费", "支出", amount, "已完成", "合成商户", "商品", "午餐",
                    txn(tag + "N", n++)));
        }
        int r = 1;
        for (String amount : rewardAmounts) {
            data.add(wechatRow("其他", "收入", amount, "已到账", MARKER, "商品", MARKER,
                    txn(tag + "R", r++)));
        }
        return writeXlsx(data);
    }

    private byte[] wechatXlsxCustom(String[] normalAmounts, String[] reward, String tag) {
        List<List<String>> data = new ArrayList<>();
        int n = 1;
        for (String amount : normalAmounts) {
            data.add(wechatRow("商户消费", "支出", amount, "已完成", "合成商户", "商品", "午餐",
                    txn(tag + "N", n++)));
        }
        data.add(wechatRow(reward[0], reward[1], reward[2], reward[3], reward[4], "商品", reward[5],
                txn(tag + "R", 1)));
        return writeXlsx(data);
    }

    private byte[] wechatXlsxWithRewardTxn(String[] normalAmounts, String rewardAmount, String tag, String rewardTxn) {
        List<List<String>> data = new ArrayList<>();
        int n = 1;
        for (String amount : normalAmounts) {
            data.add(wechatRow("商户消费", "支出", amount, "已完成", "合成商户", "商品", "午餐",
                    txn(tag + "N", n++)));
        }
        data.add(wechatRow("其他", "收入", rewardAmount, "已到账", MARKER, "商品", MARKER, rewardTxn));
        return writeXlsx(data);
    }

    private List<String> wechatRow(String type, String direction, String amount, String status,
                                   String payee, String product, String note, String txn) {
        return List.of("2026-10-02 10:00:00", type, payee, product, direction, amount, "零钱", status,
                txn, "M" + txn.substring(0, 10), note);
    }

    private byte[] writeXlsx(List<List<String>> data) {
        List<List<String>> all = new ArrayList<>();
        all.add(WECHAT_HEADER);
        all.addAll(data);
        try (org.apache.poi.xssf.usermodel.XSSFWorkbook workbook =
                     new org.apache.poi.xssf.usermodel.XSSFWorkbook();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            org.apache.poi.ss.usermodel.Sheet sheet = workbook.createSheet("Sheet1");
            for (int r = 0; r < all.size(); r++) {
                org.apache.poi.ss.usermodel.Row row = sheet.createRow(r);
                List<String> cells = all.get(r);
                for (int c = 0; c < cells.size(); c++) {
                    row.createCell(c).setCellValue(cells.get(c));
                }
            }
            workbook.write(out);
            return out.toByteArray();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private String txn(String tag, int n) {
        String seed = Integer.toString(Math.abs((tag + "#" + n).hashCode()));
        String value = "9" + seed + "0".repeat(45);
        return value.substring(0, 45);
    }

    private byte[] alipayCsv(String... rewardRows) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 23; i++) {
            sb.append("说明\n");
        }
        sb.append("交易号,商家订单号,交易创建时间,付款时间,最近修改时间,交易来源地,类型,交易对方,商品名称,")
                .append("金额（元）,收/支,交易状态,服务费（元）,成功退款（元）,备注,资金状态\n");
        for (String row : rewardRows) {
            sb.append(row).append('\n');
        }
        return sb.toString().getBytes(GB18030);
    }

    private String rewardAlipayRow(String txn, String amount) {
        return txn + ",M1,2026-10-02 10:00:00,,,支付宝网站,其他," + MARKER + "商户," + MARKER + "商品," + amount
                + ",收入,交易成功,0.00,0.00," + MARKER + "活动,";
    }

    private Path fileOf(String key) {
        return tempDir.resolve(key + ".csv");
    }

    private void commitNormal(BillBatchUploadVO up, int normalRowCount) {
        if (normalRowCount == 0) {
            return;
        }
        BillBatchVO current = billBatchService.getBatch(up.getBatchId(), 1, 200, null);
        BillBatchPrepareBO prepare = new BillBatchPrepareBO();
        prepare.setBatchId(up.getBatchId());
        prepare.setExpectedVersion(current.getVersion());
        List<BillBatchPrepareBO.Mapping> mappings = new ArrayList<>();
        for (int i = 1; i <= normalRowCount; i++) {
            BillBatchPrepareBO.Mapping mapping = new BillBatchPrepareBO.Mapping();
            mapping.setRowNo(i);
            mapping.setCategoryId(expenseCategoryId);
            mapping.setWalletId(walletId);
            mappings.add(mapping);
        }
        prepare.setMappings(mappings);
        BillBatchVO prepared = billBatchService.prepare(prepare);
        BillBatchConfirmBO confirm = new BillBatchConfirmBO();
        confirm.setBatchId(up.getBatchId());
        confirm.setExpectedVersion(prepared.getVersion());
        confirm.setContentHash(prepared.getContentHash());
        billBatchService.confirm(confirm);
    }

    private BillBatchApplyBO applyBO(RewardPermitResult permit, String requestKey, Long categoryId) {
        BillBatchApplyBO bo = new BillBatchApplyBO();
        bo.setBatchId(permit.getDerivedBatchId());
        bo.setExpectedVersion(permit.getVersion());
        bo.setContentHash(permit.getContentHash());
        bo.setRequestKey(requestKey);
        List<BillBatchApplyBO.Item> items = new ArrayList<>();
        for (int i = 1; i <= permit.getRowCount(); i++) {
            items.add(item(i, categoryId, walletId, "CASH_REWARD"));
        }
        bo.setRows(items);
        return bo;
    }

    private BillBatchApplyBO applyBO(BillBatchUploadVO batch, String requestKey, BillBatchApplyBO.Item... rows) {
        BillBatchApplyBO bo = new BillBatchApplyBO();
        bo.setBatchId(batch.getBatchId());
        bo.setExpectedVersion(batch.getVersion());
        bo.setContentHash(batch.getContentHash());
        bo.setRequestKey(requestKey);
        bo.setRows(List.of(rows));
        return bo;
    }

    private BillBatchApplyBO.Item item(int rowNo, Long categoryId, Long walletId, String exception) {
        BillBatchApplyBO.Item item = new BillBatchApplyBO.Item();
        item.setRowNo(rowNo);
        item.setCategoryId(categoryId);
        item.setWalletId(walletId);
        item.setException(exception);
        return item;
    }

    private RewardPermitIssueSpec specForBatch(BillBatchUploadVO upload, Path file, int rowNo) throws Exception {
        RewardPermitIssueSpec spec = baseSpec(writeTokenId);
        spec.setSourceFiles(List.of(sourceFile(file)));
        spec.setSourceBatches(List.of(sourceBatch(upload, rowNo)));
        return spec;
    }

    private RewardPermitIssueSpec baseSpec(Long tokenId) {
        RewardPermitIssueSpec spec = new RewardPermitIssueSpec();
        spec.setOwnerUserId(userId);
        spec.setLedgerId(ledgerId);
        spec.setTokenId(tokenId);
        spec.setOwnerAuthorizationRef("OWNER-AUTH-TEST");
        spec.setExpiresMinutes(60);
        spec.setActivityMarker(MARKER);
        spec.setExpectedType("其他");
        spec.setCategoryId(incomeCategoryId);
        spec.setWalletId(walletId);
        return spec;
    }

    private RewardPermitIssueSpec.SourceFile sourceFile(Path path) throws Exception {
        RewardPermitIssueSpec.SourceFile file = new RewardPermitIssueSpec.SourceFile();
        file.setPath(path.toString());
        file.setSha256(cn.hutool.crypto.digest.DigestUtil.sha256Hex(Files.readAllBytes(path)));
        return file;
    }

    private RewardPermitIssueSpec.SourceBatch sourceBatch(BillBatchUploadVO upload, int rowNo) {
        RewardPermitIssueSpec.SourceBatch batch = new RewardPermitIssueSpec.SourceBatch();
        batch.setBatchId(upload.getBatchId());
        batch.setExpectedVersion(batchVersion(upload));
        batch.setExpectedContentHash(batchContentHash(upload));
        batch.setRows(List.of(sourceSpecRow(upload.getBatchId(), rowNo)));
        return batch;
    }

    private RewardPermitIssueSpec.Row sourceSpecRow(Long batchId, int rowNo) {
        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT source_ref_hash, amount, direction, occurred_at FROM bill_batch_row "
                        + "WHERE batch_id=? AND row_no=?", batchId, rowNo);
        RewardPermitIssueSpec.Row specRow = new RewardPermitIssueSpec.Row();
        specRow.setRowNo(rowNo);
        specRow.setSourceRefHash(String.valueOf(row.get("source_ref_hash")));
        specRow.setAmount(((BigDecimal) row.get("amount")).toPlainString());
        specRow.setDirection(((Number) row.get("direction")).intValue());
        Object occurred = row.get("occurred_at");
        LocalDateTime occurredAt = occurred instanceof java.sql.Timestamp timestamp
                ? timestamp.toLocalDateTime() : (LocalDateTime) occurred;
        specRow.setOccurredAt(occurredAt.format(TIME));
        return specRow;
    }

    private Integer batchVersion(BillBatchUploadVO batch) {
        return jdbcTemplate.queryForObject("SELECT version FROM bill_batch WHERE id=?", Integer.class, batch.getBatchId());
    }

    private String batchContentHash(BillBatchUploadVO batch) {
        return jdbcTemplate.queryForObject("SELECT content_hash FROM bill_batch WHERE id=?", String.class,
                batch.getBatchId());
    }

    private int batchStatus(BillBatchUploadVO batch) {
        return jdbcTemplate.queryForObject("SELECT status FROM bill_batch WHERE id=?", Integer.class, batch.getBatchId());
    }

    private String batchReceipt(BillBatchUploadVO batch) {
        return jdbcTemplate.queryForObject("SELECT receipt FROM bill_batch WHERE id=?", String.class, batch.getBatchId());
    }

    private String batchReceipt(Long batchId) {
        return jdbcTemplate.queryForObject("SELECT receipt FROM bill_batch WHERE id=?", String.class, batchId);
    }

    private int countBills() {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class);
    }

    private BigDecimal balance() {
        return jdbcTemplate.queryForObject("SELECT balance FROM wallet WHERE id=?", BigDecimal.class, walletId);
    }

    private Long insertToken(String scope) {
        return insertTokenPair(scope).id;
    }

    private Long insertTokenWithLedger(String scope, String ledgerIdsJson) {
        return insertTokenPairWithLedger(scope, ledgerIdsJson).id;
    }

    private TokenPair insertTokenPair(String scope) {
        return insertTokenPairWithLedger(scope, "[" + ledgerId + "]");
    }

    private TokenPair insertTokenPairWithLedger(String scope, String ledgerIdsJson) {
        String raw = "bmcp_permit_it_" + System.nanoTime() + "_" + scope;
        String hash = cn.hutool.crypto.digest.DigestUtil.sha256Hex(raw);
        jdbcTemplate.update("INSERT INTO system_mcp_token(user_id,name,token_hash,token_prefix,ledger_ids,scope,"
                        + "expires_time,status) VALUES(?,?,?,?,?,?,DATE_ADD(NOW(), INTERVAL 30 DAY),0)",
                userId, "it_permit_token", hash, raw.substring(0, 12), ledgerIdsJson, scope);
        Long id = jdbcTemplate.queryForObject("SELECT id FROM system_mcp_token WHERE token_hash=?", Long.class, hash);
        return new TokenPair(id, raw);
    }

    private Map<String, Object> sdkApplyArgs(RewardPermitResult permit, String requestKey, Long categoryId) {
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("batchId", String.valueOf(permit.getDerivedBatchId()));
        args.put("expectedVersion", permit.getVersion());
        args.put("contentHash", permit.getContentHash());
        args.put("requestKey", requestKey);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 1; i <= permit.getRowCount(); i++) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("rowNo", i);
            row.put("categoryId", String.valueOf(categoryId));
            row.put("walletId", String.valueOf(walletId));
            row.put("exception", "CASH_REWARD");
            rows.add(row);
        }
        args.put("rows", rows);
        return args;
    }

    private McpSyncClient clientFor(String token) {
        return McpClient.sync(HttpClientStreamableHttpTransport.builder("http://localhost:" + port)
                        .endpoint("/mcp")
                        .customizeRequest(b -> b.header("Authorization", "Bearer " + token))
                        .build())
                .requestTimeout(java.time.Duration.ofSeconds(20))
                .build();
    }

    private String text(McpSchema.CallToolResult result) {
        return ((McpSchema.TextContent) result.content().get(0)).text();
    }

    private void assertError(com.bitledger.utils.ErrorCode expected, Runnable action) {
        assertEquals(expected.getCode(), assertThrows(ServiceException.class, action::run).getCode());
    }

    private static final class TokenPair {
        final Long id;
        final String raw;

        TokenPair(Long id, String raw) {
            this.id = id;
            this.raw = raw;
        }
    }

    private final class Fixture {
        final BillBatchUploadVO batchA;
        final Path fileA;
        final BillBatchUploadVO batchB;
        final Path fileB;

        Fixture(BillBatchUploadVO batchA, Path fileA, BillBatchUploadVO batchB, Path fileB) {
            this.batchA = batchA;
            this.fileA = fileA;
            this.batchB = batchB;
            this.fileB = fileB;
        }

        RewardPermitIssueSpec spec(Long tokenId, int minutes) throws Exception {
            RewardPermitIssueSpec spec = baseSpec(tokenId);
            spec.setExpiresMinutes(minutes);
            spec.setSourceFiles(List.of(sourceFile(fileA), sourceFile(fileB)));
            spec.setSourceBatches(List.of(batchSpec(batchA, 4, 12), batchSpec(batchB, 3, 5)));
            return spec;
        }

        private RewardPermitIssueSpec.SourceBatch batchSpec(BillBatchUploadVO upload, int fromRow, int toRow) {
            RewardPermitIssueSpec.SourceBatch batch = new RewardPermitIssueSpec.SourceBatch();
            batch.setBatchId(upload.getBatchId());
            batch.setExpectedVersion(batchVersion(upload));
            batch.setExpectedContentHash(batchContentHash(upload));
            List<RewardPermitIssueSpec.Row> rows = new ArrayList<>();
            for (int rowNo = fromRow; rowNo <= toRow; rowNo++) {
                rows.add(sourceSpecRow(upload.getBatchId(), rowNo));
            }
            batch.setRows(rows);
            return batch;
        }
    }
}
