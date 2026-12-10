package com.bitledger.service;

import cn.hutool.crypto.digest.DigestUtil;
import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;
import com.bitledger.config.BillBatchProperties;
import com.bitledger.config.McpRestrictedCommitProperties;
import com.bitledger.config.McpWriteProperties;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.pojo.bo.BillBO;
import com.bitledger.pojo.bo.StructuredBillSubmitBO;
import com.bitledger.pojo.vo.BillBatchApplyVO;
import com.bitledger.pojo.vo.BillBatchSummaryVO;
import com.bitledger.pojo.vo.BillBatchUploadVO;
import com.bitledger.service.impl.McpRestrictedCommitService;
import com.bitledger.utils.PageParam;
import com.bitledger.utils.PageResult;
import com.bitledger.utils.ServiceException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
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
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

/**
 * Real MySQL 3317 (independent datadir / bitledger_batch_it) integration test for restricted commit:
 * default-off, token/ledger/expiry binding, A1 unique different-source disambiguation,
 * reward per-transaction identity and daily-summary coverage, all-or-nothing rollback and replay.
 * Synthetic users/wallets/transactions only; no real bills or private remarks are read.
 */
@SpringBootTest(classes = com.bitledger.Application.class, webEnvironment = SpringBootTest.WebEnvironment.MOCK,
        properties = {
                "spring.autoconfigure.exclude=com.github.xiaoymin.knife4j.spring.configuration.Knife4jAutoConfiguration",
                "bitledger.mcp-write.enabled=true",
                "bitledger.mcp-restricted-commit.enabled=true"
        })
@ActiveProfiles("test")
class McpRestrictedCommitMysqlIT {

    private static final Charset GB18030 = Charset.forName("GB18030");

    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    @Autowired
    private McpRestrictedCommitService restrictedCommitService;

    @Autowired
    private BillBatchService billBatchService;

    @Autowired
    private BillService billService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private McpRestrictedCommitProperties restrictedCommitProperties;

    @Autowired
    private McpWriteProperties mcpWriteProperties;

    @Autowired
    private BillBatchProperties billBatchProperties;

    @Autowired
    private org.springframework.transaction.PlatformTransactionManager transactionManager;

    @SpyBean
    private BillService billServiceSpy;

    @TempDir
    Path tempDir;

    private Long userId;
    private Long ledgerId;
    private Long otherLedgerId;
    private Long walletId;
    private Long creditWalletId;
    private Long expenseCategoryId;
    private Long incomeCategoryId;
    private Long tokenId;

    @BeforeEach
    void setUp() {
        Mockito.reset(billServiceSpy);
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
                "it_restricted_user", "x", "it", 0, "A");
        userId = jdbcTemplate.queryForObject(
                "SELECT id FROM system_user WHERE username='it_restricted_user'", Long.class);
        jdbcTemplate.update("INSERT INTO ledger(user_id,name,remark,sort,status) VALUES(?,?,?,?,?)",
                userId, "it_restricted_ledger", "", 0, 0);
        ledgerId = jdbcTemplate.queryForObject(
                "SELECT id FROM ledger WHERE user_id=? AND name='it_restricted_ledger'", Long.class, userId);
        jdbcTemplate.update("INSERT INTO ledger(user_id,name,remark,sort,status) VALUES(?,?,?,?,?)",
                userId, "it_restricted_other_ledger", "", 0, 0);
        otherLedgerId = jdbcTemplate.queryForObject(
                "SELECT id FROM ledger WHERE user_id=? AND name='it_restricted_other_ledger'", Long.class, userId);
        jdbcTemplate.update("INSERT INTO wallet(ledger_id,name,balance,currency,type,`group`,status) VALUES(?,?,?,?,?,?,?)",
                ledgerId, "it_restricted_alipay", new BigDecimal("1000.00"), "CNY", 12, 1, 0);
        walletId = jdbcTemplate.queryForObject(
                "SELECT id FROM wallet WHERE ledger_id=? AND name='it_restricted_alipay'", Long.class, ledgerId);
        jdbcTemplate.update("INSERT INTO wallet(ledger_id,name,balance,currency,type,`group`,status) VALUES(?,?,?,?,?,?,?)",
                ledgerId, "it_restricted_credit", new BigDecimal("0.00"), "CNY", 21, 2, 0);
        creditWalletId = jdbcTemplate.queryForObject(
                "SELECT id FROM wallet WHERE ledger_id=? AND name='it_restricted_credit'", Long.class, ledgerId);
        jdbcTemplate.update("INSERT INTO category(ledger_id,parent_id,name,type,status) VALUES(?,?,?,?,?)",
                0L, 0L, "it_restricted_expense", 1, 0);
        expenseCategoryId = jdbcTemplate.queryForObject(
                "SELECT id FROM category WHERE name='it_restricted_expense'", Long.class);
        jdbcTemplate.update("INSERT INTO category(ledger_id,parent_id,name,type,status) VALUES(?,?,?,?,?)",
                0L, 0L, "it_restricted_income", 2, 0);
        incomeCategoryId = jdbcTemplate.queryForObject(
                "SELECT id FROM category WHERE name='it_restricted_income'", Long.class);
        LoginUserContext.set(new LoginUserContext.LoginUser(userId, "it_restricted_user"));
        tokenId = insertToken(McpAuthResult.SCOPE_WRITE, "[" + ledgerId + "]");
        mcpWriteProperties.setEnabled(true);
        billBatchProperties.setEnabled(true);
        restrictedCommitProperties.setEnabled(true);
        restrictedCommitProperties.setManifestFile("");
        restrictedCommitProperties.setManifestSha256("");
    }

    @AfterEach
    void tearDown() {
        LoginUserContext.clear();
    }

    @Test
    void a1WritesOnlyApprovedDifferentSourcePairAndReplaysWithoutChangingOldDraft() {
        A1Fixture fixture = createA1Fixture("a1-success");
        Map<String, Object> batchBefore = batchSnapshot(fixture.oldBatchId);
        Map<String, Object> rowBefore = rowSnapshot(fixture.oldBatchId, 1);
        Map<String, Object> existingBatchBefore = batchSnapshot(fixture.existingBatchId);
        Map<String, Object> existingRowBefore = rowSnapshot(fixture.existingBatchId, 1);
        String sha = writeManifest(new JSONArray(List.of(a1Entry(fixture))));

        BillBatchApplyVO result = restrictedCommitService.submit(tokenId, sha);
        assertEquals(1, result.getSubmittedCount());
        assertEquals("10.00", result.getExpenseAmount().toPlainString());
        assertEquals(2, countBills());
        assertEquals(new BigDecimal("980.00"), balance());
        assertEquals("WRITTEN", result.getRows().get(0).getResult());
        assertNotNull(result.getRows().get(0).getBillId());
        assertEquals(batchBefore, batchSnapshot(fixture.oldBatchId));
        assertEquals(rowBefore, rowSnapshot(fixture.oldBatchId, 1));
        assertEquals(existingBatchBefore, batchSnapshot(fixture.existingBatchId));
        assertEquals(existingRowBefore, rowSnapshot(fixture.existingBatchId, 1));

        BillBatchApplyVO replay = restrictedCommitService.submit(tokenId, sha);
        assertEquals(1, replay.getSubmittedCount());
        assertEquals(2, countBills());
        assertEquals(new BigDecimal("980.00"), balance());

        BillBatchApplyVO receipt = restrictedCommitService.receipt(tokenId, sha);
        assertEquals(1, receipt.getSubmittedCount());
        assertEquals(result.getBatchId(), receipt.getBatchId());

        assertError(ErrorCodeConstants.BILL_BATCH_STATUS_INVALID,
                () -> billBatchService.getBatch(result.getBatchId(), 1, 20, null));
        assertError(ErrorCodeConstants.BILL_BATCH_APPLY_RECEIPT_NOT_FOUND,
                () -> billBatchService.getApplyReceipt(result.getBatchId(), null));
        PageResult<BillBatchSummaryVO> listed = billBatchService.listBatches(ledgerId, new PageParam(), null);
        assertFalse(listed.getList().stream().anyMatch(b -> b.getId().equals(result.getBatchId())));
    }

    @Test
    void a1RejectsSameSourceDeletedRecordAndMultipleCandidatesAsPerRowStatus() {
        A1Fixture sameSource = createA1Fixture("a1-same-source");
        String sameSourceKey = DigestUtil.sha256Hex(
                userId + "|" + ledgerId + "|" + sameSource.newSourceRefHash);
        jdbcTemplate.update("UPDATE bill_batch_row SET source_ref_hash=?, committed_source_key=? "
                        + "WHERE bill_id=? AND deleted=0",
                sameSource.newSourceRefHash, sameSourceKey, sameSource.existingBillId);
        String sha = writeManifest(new JSONArray(List.of(a1Entry(sameSource))));
        BillBatchApplyVO same = restrictedCommitService.submit(tokenId, sha);
        assertEquals(0, same.getSubmittedCount());
        assertEquals("ALREADY_COMMITTED", same.getRows().get(0).getResult());
        assertEquals(1, countBills());
        assertEquals(new BigDecimal("990.00"), balance());

        resetData();
        A1Fixture deleted = createA1Fixture("a1-deleted");
        billService.deleteBill(deleted.existingBillId);
        sha = writeManifest(new JSONArray(List.of(a1Entry(deleted))));
        BillBatchApplyVO deletedResult = restrictedCommitService.submit(tokenId, sha);
        assertEquals(0, deletedResult.getSubmittedCount());
        assertEquals("DELETED_SOURCE", deletedResult.getRows().get(0).getResult());
        assertEquals(0, countBills());
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bill WHERE deleted=1 AND amount=10.00", Integer.class));

        resetData();
        A1Fixture multi = createA1Fixture("a1-multi");
        insertBill(1, "10.00", "2026-11-20 11:00:00", "source-sha256:"
                + DigestUtil.sha256Hex("other-source") + " Alipay source: SYNTH-OTHER-1234567890");
        sha = writeManifest(new JSONArray(List.of(a1Entry(multi))));
        BillBatchApplyVO multiResult = restrictedCommitService.submit(tokenId, sha);
        assertEquals(0, multiResult.getSubmittedCount());
        assertEquals("NOT_ELIGIBLE", multiResult.getRows().get(0).getResult());
        assertEquals(2, countBills());

        resetData();
        A1Fixture noProof = createA1Fixture("a1-no-proof");
        jdbcTemplate.update("UPDATE bill_batch_row SET bill_id=NULL, committed_source_key=NULL "
                + "WHERE bill_id=?", noProof.existingBillId);
        sha = writeManifest(new JSONArray(List.of(a1Entry(noProof))));
        BillBatchApplyVO noProofResult = restrictedCommitService.submit(tokenId, sha);
        assertEquals(0, noProofResult.getSubmittedCount());
        assertEquals("NOT_ELIGIBLE", noProofResult.getRows().get(0).getResult());
        assertEquals("EXISTING_SOURCE_UNPROVEN", noProofResult.getRows().get(0).getReasonCode());
        assertEquals(1, countBills());
        assertEquals(new BigDecimal("990.00"), balance());
    }

    @Test
    void mixedA1AndRewardsWritesOnlyEligibleA1AndReturnsAllRowStatuses() {
        A1Fixture fixture = createA1Fixture("mixed");
        List<RewardFixture> rewards = uploadRewards(12);
        JSONArray entries = new JSONArray();
        entries.add(a1Entry(fixture));
        for (Object entry : rewardEntries(rewards)) {
            entries.add(entry);
        }
        String sha = writeManifest(entries);
        BillBatchApplyVO result = restrictedCommitService.submit(tokenId, sha);
        assertEquals(1, result.getSubmittedCount());
        assertEquals(13, result.getRows().size());
        long written = result.getRows().stream().filter(r -> "WRITTEN".equals(r.getResult())).count();
        long pending = result.getRows().stream().filter(r -> "NOT_ELIGIBLE".equals(r.getResult())).count();
        assertEquals(1, written);
        assertEquals(12, pending);
        assertEquals(2, countBills());
        assertEquals(new BigDecimal("980.00"), balance());

        BillBatchApplyVO receipt = restrictedCommitService.receipt(tokenId, sha);
        assertEquals(13, receipt.getRows().size());
        BillBatchApplyVO replay = restrictedCommitService.submit(tokenId, sha);
        assertEquals(1, replay.getSubmittedCount());
        assertEquals(13, replay.getRows().size());
        assertEquals(2, countBills());
        assertEquals(new BigDecimal("980.00"), balance());
    }

    @Test
    void rewardRowsStayPendingUntilAuthoritativeCoverageEvidenceExists() {
        List<RewardFixture> rewards = uploadRewards(12);
        String sha = writeManifest(rewardEntries(rewards));
        BillBatchApplyVO result = restrictedCommitService.submit(tokenId, sha);
        assertEquals(0, result.getSubmittedCount());
        assertEquals("0.00", result.getIncomeAmount().toPlainString());
        assertEquals(0, countBills());
        assertEquals(new BigDecimal("1000.00"), balance());
        assertEquals(12, result.getRows().size());
        for (BillBatchApplyVO.RowResult row : result.getRows()) {
            assertEquals("NOT_ELIGIBLE", row.getResult());
            assertEquals("COVERAGE_UNPROVEN", row.getReasonCode());
        }
        BillBatchApplyVO receipt = restrictedCommitService.receipt(tokenId, sha);
        assertEquals(12, receipt.getRows().size());
        assertEquals(0, receipt.getSubmittedCount());
        BillBatchApplyVO replay = restrictedCommitService.submit(tokenId, sha);
        assertEquals(0, replay.getSubmittedCount());
        assertEquals(12, replay.getRows().size());

        resetData();
        insertBill(2, "449.64", "2026-11-21 12:00:00", "daily-summary");
        List<RewardFixture> covered = uploadRewards(12);
        sha = writeManifest(rewardEntries(covered));
        BillBatchApplyVO coveredResult = restrictedCommitService.submit(tokenId, sha);
        assertEquals(0, coveredResult.getSubmittedCount());
        assertEquals(1, countBills());
        assertEquals(new BigDecimal("1449.64"), balance());
        for (BillBatchApplyVO.RowResult row : coveredResult.getRows()) {
            assertEquals("NOT_ELIGIBLE", row.getResult());
        }

        resetData();
        List<RewardFixture> wrongWallet = uploadRewards(12);
        sha = writeManifest(rewardEntries(wrongWallet, creditWalletId));
        BillBatchApplyVO wrongWalletResult = restrictedCommitService.submit(tokenId, sha);
        assertEquals(0, wrongWalletResult.getSubmittedCount());
        assertEquals(0, countBills());
        assertEquals(new BigDecimal("1000.00"), balance());
        assertEquals("WALLET_NOT_ELIGIBLE", wrongWalletResult.getRows().get(0).getReasonCode());
    }

    @Test
    void rewardTransactionIdentityMustMatchServerFingerprint() {
        List<RewardFixture> rewards = uploadRewards(2);
        JSONArray entries = rewardEntries(rewards);
        ((JSONObject) entries.get(0)).set("sourceTxn", "SYNTH-WRONG-TXN");
        String sha = writeManifest(entries);
        BillBatchApplyVO result = restrictedCommitService.submit(tokenId, sha);
        assertEquals(0, result.getSubmittedCount());
        assertEquals("SOURCE_IDENTITY_UNPROVEN", result.getRows().get(0).getReasonCode());
        assertEquals(0, countBills());
        assertEquals(new BigDecimal("1000.00"), balance());
    }

    @Test
    void tokenLedgerScopeAndDisabledSwitchAreEnforced() {
        List<RewardFixture> rewards = uploadRewards(1);
        JSONArray entries = rewardEntries(rewards);
        String sha = writeManifest(entries);

        Long readToken = insertToken(McpAuthResult.SCOPE_READ_V2, "[" + ledgerId + "]");
        assertSubmitErrorFor(ErrorCodeConstants.MCP_SCOPE_FORBIDDEN, readToken, sha);

        Long otherToken = insertToken(McpAuthResult.SCOPE_WRITE, "[" + otherLedgerId + "]");
        JSONObject root = manifestRoot(entries);
        root.set("tokenId", String.valueOf(otherToken));
        sha = writeManifest(root);
        assertSubmitErrorFor(ErrorCodeConstants.MCP_LEDGER_FORBIDDEN, otherToken, sha);
        // 同一清单换用另一有效 write Token：Token ID 绑定不一致，整批拒绝
        assertSubmitErrorFor(ErrorCodeConstants.MCP_RESTRICTED_COMMIT_REJECTED, tokenId, sha);

        restrictedCommitProperties.setEnabled(false);
        assertSubmitErrorFor(ErrorCodeConstants.MCP_RESTRICTED_COMMIT_DISABLED, otherToken, sha);
        assertEquals(0, countBills());

        restrictedCommitProperties.setEnabled(true);
        mcpWriteProperties.setEnabled(false);
        assertSubmitErrorFor(ErrorCodeConstants.MCP_RESTRICTED_COMMIT_DISABLED, otherToken, sha);
        mcpWriteProperties.setEnabled(true);
        billBatchProperties.setEnabled(false);
        assertSubmitErrorFor(ErrorCodeConstants.MCP_RESTRICTED_COMMIT_DISABLED, otherToken, sha);
        billBatchProperties.setEnabled(true);
    }

    @Test
    void expiredManifestCannotBeBuiltAndWrongClaimedDigestIsRejected() {
        List<RewardFixture> rewards = uploadRewards(1);
        JSONObject expired = manifestRoot(rewardEntries(rewards));
        expired.set("expiresAt", LocalDateTime.now().minusMinutes(1).format(FMT));
        assertThrows(ServiceException.class,
                () -> RestrictedBillCommitManifest.parse(expired.toString(), LocalDateTime.now()));

        String sha = writeManifest(rewardEntries(rewards));
        String otherSha = DigestUtil.sha256Hex("not-the-approved-manifest");
        assertError(ErrorCodeConstants.MCP_RESTRICTED_COMMIT_REJECTED,
                () -> restrictedCommitService.submit(tokenId, otherSha));
        assertError(ErrorCodeConstants.MCP_RESTRICTED_COMMIT_REJECTED,
                () -> restrictedCommitService.receipt(tokenId, otherSha));
        assertEquals(0, countBills());
    }

    @Test
    void midWriteFailureRollsBackBillsWalletBatchRowsAndReceipt() {
        A1Fixture fixture = createA1Fixture("rollback");
        String sha = writeManifest(new JSONArray(List.of(a1Entry(fixture))));
        java.util.concurrent.atomic.AtomicInteger calls = new java.util.concurrent.atomic.AtomicInteger();
        doAnswer(invocation -> {
            if (calls.incrementAndGet() == 1) {
                throw new IllegalStateException("synthetic restricted mid-write failure");
            }
            return invocation.callRealMethod();
        }).when(billServiceSpy).createImportedBill(any());

        assertError(ErrorCodeConstants.MCP_APPLY_RESULT_UNKNOWN,
                () -> restrictedCommitService.submit(tokenId, sha));
        assertEquals(1, countBills());
        assertEquals(new BigDecimal("990.00"), balance());
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bill_batch WHERE source_type='RESTRICTED_COMMIT'", Integer.class));
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bill_batch_row WHERE batch_id IN "
                        + "(SELECT id FROM bill_batch WHERE source_type='RESTRICTED_COMMIT')", Integer.class));
    }

    @Test
    void inFlightNormalBillInsertIsSerializedWithA1CandidateCheck() throws Exception {
        A1Fixture fixture = createA1Fixture("inflight");
        String sha = writeManifest(new JSONArray(List.of(a1Entry(fixture))));
        CountDownLatch inserted = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> writer = pool.submit(() -> {
                org.springframework.transaction.support.TransactionTemplate tx =
                        new org.springframework.transaction.support.TransactionTemplate(transactionManager);
                tx.setPropagationBehavior(
                        org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
                tx.executeWithoutResult(status -> {
                    LoginUserContext.set(new LoginUserContext.LoginUser(userId, "it_restricted_user"));
                    insertBill(1, "10.00", "2026-11-20 11:00:00", "SYNTH-OTHER-MERCHANT");
                    inserted.countDown();
                    try {
                        release.await(10, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                });
                return null;
            });
            assertTrue(inserted.await(10, TimeUnit.SECONDS));
            Future<BillBatchApplyVO> restricted = pool.submit(() -> restrictedCommitService.submit(tokenId, sha));
            Thread.sleep(300);
            release.countDown();
            BillBatchApplyVO result = restricted.get(20, TimeUnit.SECONDS);
            assertEquals(0, result.getSubmittedCount());
            assertEquals("NOT_ELIGIBLE", result.getRows().get(0).getResult());
            writer.get(10, TimeUnit.SECONDS);
            assertEquals(2, countBills());
            assertEquals(new BigDecimal("980.00"), balance());
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void twoConcurrentSubmissionsOfSameManifestWriteOnce() throws Exception {
        A1Fixture fixture = createA1Fixture("concurrent");
        String sha = writeManifest(new JSONArray(List.of(a1Entry(fixture))));
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<BillBatchApplyVO> first = pool.submit(() -> {
                start.await();
                return restrictedCommitService.submit(tokenId, sha);
            });
            Future<BillBatchApplyVO> second = pool.submit(() -> {
                start.await();
                return restrictedCommitService.submit(tokenId, sha);
            });
            start.countDown();
            int submitted = 0;
            for (Future<BillBatchApplyVO> future : List.of(first, second)) {
                submitted += future.get(20, TimeUnit.SECONDS).getSubmittedCount();
            }
            assertTrue(submitted >= 1, "submitted=" + submitted);
            assertEquals(2, countBills());
            assertEquals(new BigDecimal("980.00"), balance());
        } finally {
            pool.shutdownNow();
        }
    }

    private A1Fixture createA1Fixture(String requestKey) {
        // 既有不同源账单必须由权威批次行/committed_source_key/旧回执建立；备注随后改成纯商户名。
        StructuredBillSubmitBO existingBo = new StructuredBillSubmitBO();
        existingBo.setLedgerId(ledgerId);
        existingBo.setRequestKey("existing-" + requestKey);
        existingBo.setSourcePlatform("SYNTH");
        existingBo.setSourceAccountRef("existing-acct");
        StructuredBillSubmitBO.Item existingItem = new StructuredBillSubmitBO.Item();
        existingItem.setOccurredAt(LocalDateTime.parse("2026-11-20T09:00:00"));
        existingItem.setAmount(new BigDecimal("10.00"));
        existingItem.setDirection(1);
        existingItem.setCurrency("CNY");
        existingItem.setCategoryId(expenseCategoryId);
        existingItem.setWalletId(walletId);
        existingItem.setSourceRef("EXISTING-OLD-" + requestKey);
        existingBo.setRows(List.of(existingItem));
        BillBatchApplyVO existingResult = billBatchService.submitStructured(existingBo);
        assertEquals(1, existingResult.getSubmittedCount());
        Long existingBillId = existingResult.getRows().get(0).getBillId();
        Long existingBatchId = jdbcTemplate.queryForObject(
                "SELECT id FROM bill_batch WHERE user_id=? AND ledger_id=? AND request_key=?",
                Long.class, userId, ledgerId, "existing-" + requestKey);
        Map<String, Object> existingRow = jdbcTemplate.queryForMap(
                "SELECT source_ref_hash FROM bill_batch_row WHERE batch_id=? AND row_no=1", existingBatchId);
        String existingSourceHash = String.valueOf(existingRow.get("source_ref_hash"));
        jdbcTemplate.update("UPDATE bill SET remark=? WHERE id=?", "SYNTH-MERCHANT-ONLY", existingBillId);

        StructuredBillSubmitBO bo = new StructuredBillSubmitBO();
        bo.setLedgerId(ledgerId);
        bo.setRequestKey("old-" + requestKey);
        bo.setSourcePlatform("SYNTH");
        bo.setSourceAccountRef("a1-acct");
        StructuredBillSubmitBO.Item item = new StructuredBillSubmitBO.Item();
        item.setOccurredAt(LocalDateTime.parse("2026-11-20T10:00:00"));
        item.setAmount(new BigDecimal("10.00"));
        item.setDirection(1);
        item.setCurrency("CNY");
        item.setCategoryId(expenseCategoryId);
        item.setWalletId(walletId);
        item.setSourceRef("A1-NEW-" + requestKey);
        bo.setRows(List.of(item));
        BillBatchApplyVO old = billBatchService.submitStructured(bo);
        assertEquals(0, old.getSubmittedCount());
        assertEquals("HISTORY_SUSPECTED_OVERLAP", old.getRows().get(0).getReasonCode());
        Long oldBatchId = jdbcTemplate.queryForObject(
                "SELECT id FROM bill_batch WHERE user_id=? AND ledger_id=? AND request_key=?",
                Long.class, userId, ledgerId, "old-" + requestKey);
        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT source_ref_hash, summary FROM bill_batch_row WHERE batch_id=? AND row_no=1", oldBatchId);
        return new A1Fixture(oldBatchId, "old-" + requestKey, String.valueOf(row.get("source_ref_hash")),
                String.valueOf(row.get("summary")), existingBillId, existingSourceHash, existingBatchId);
    }

    private List<RewardFixture> uploadRewards(int count) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 23; i++) {
            sb.append("x\n");
        }
        sb.append("交易时间,交易分类,交易对方,对方账号,商品说明,收/支,金额,收/付款方式,交易状态,交易订单号,商家订单号,备注,\n");
        List<String> txns = new ArrayList<>();
        for (int i = 1; i <= count; i++) {
            String txn = String.format("SYNTH-REWARD-%02d", i);
            txns.add(txn);
            sb.append("2026-11-21 12:").append(String.format("%02d", i)).append(":00,其他,activity,acct,")
                    .append("reward,收入,37.47,balance,交易成功,").append(txn).append(",M1,,\n");
        }
        LoginUserContext.set(new LoginUserContext.LoginUser(userId, "it_restricted_user"));
        BillBatchUploadVO upload = billBatchService.upload(sb.toString().getBytes(GB18030),
                "restricted-rewards.csv", ledgerId, "SYNTH-ALIPAY", null);
        List<RewardFixture> rewards = new ArrayList<>();
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT row_no, source_ref_hash, summary, occurred_at, amount, reason_code "
                        + "FROM bill_batch_row WHERE batch_id=? ORDER BY row_no", upload.getBatchId());
        assertEquals(count, rows.size());
        for (int i = 0; i < rows.size(); i++) {
            Map<String, Object> row = rows.get(i);
            assertEquals("其他", row.get("summary"));
            assertEquals("UNKNOWN_TYPE", row.get("reason_code"));
            assertEquals(0, new BigDecimal("37.47").compareTo((BigDecimal) row.get("amount")));
            rewards.add(new RewardFixture(upload.getBatchId(), (Integer) row.get("row_no"),
                    String.valueOf(row.get("source_ref_hash")), txns.get(i),
                    ((LocalDateTime) row.get("occurred_at"))));
        }
        return rewards;
    }

    private JSONArray rewardEntries(List<RewardFixture> rewards) {
        return rewardEntries(rewards, walletId);
    }

    private JSONArray rewardEntries(List<RewardFixture> rewards, Long targetWalletId) {
        JSONArray entries = new JSONArray();
        for (RewardFixture reward : rewards) {
            JSONObject entry = new JSONObject();
            entry.set("kind", "REWARD");
            entry.set("sourceBatchId", String.valueOf(reward.batchId));
            entry.set("sourceRowNo", reward.rowNo);
            entry.set("sourceRefHash", reward.sourceRefHash);
            entry.set("expectedSourceType", "ALIPAY_DETAIL");
            entry.set("expectedSummary", "其他");
            entry.set("expectedOccurredAt", reward.occurredAt.format(FMT));
            entry.set("expectedDirection", 2);
            entry.set("expectedAmount", "37.47");
            entry.set("categoryId", String.valueOf(incomeCategoryId));
            entry.set("walletId", String.valueOf(targetWalletId));
            entry.set("sourceTxn", reward.txn);
            entries.add(entry);
        }
        return entries;
    }

    private JSONObject a1Entry(A1Fixture fixture) {
        JSONObject entry = new JSONObject();
        entry.set("kind", "A1");
        entry.set("sourceBatchId", String.valueOf(fixture.oldBatchId));
        entry.set("sourceRequestKey", fixture.oldRequestKey);
        entry.set("sourceRowNo", 1);
        entry.set("sourceRefHash", fixture.newSourceRefHash);
        entry.set("expectedSourceType", "LOCAL_STRUCTURED");
        entry.set("expectedSummary", fixture.oldSummary);
        entry.set("expectedOccurredAt", "2026-11-20 10:00:00");
        entry.set("expectedDirection", 1);
        entry.set("expectedAmount", "10.00");
        entry.set("categoryId", String.valueOf(expenseCategoryId));
        entry.set("walletId", String.valueOf(walletId));
        entry.set("existingBillId", String.valueOf(fixture.existingBillId));
        entry.set("existingSourceRefHash", fixture.existingSourceHash);
        return entry;
    }

    private JSONObject manifestRoot(JSONArray entries) {
        JSONObject root = new JSONObject();
        root.set("ledgerId", String.valueOf(ledgerId));
        root.set("tokenId", String.valueOf(tokenId));
        root.set("expiresAt", LocalDateTime.now().plusHours(1).format(FMT));
        root.set("requestKey", "restricted-it-" + System.nanoTime());
        root.set("purpose", "restricted-it");
        root.set("entries", entries);
        return root;
    }

    private String writeManifest(JSONArray entries) {
        return writeManifest(manifestRoot(entries));
    }

    private String writeManifest(JSONObject root) {
        try {
            String json = root.toString();
            RestrictedBillCommitManifest.Manifest manifest =
                    RestrictedBillCommitManifest.parse(json, LocalDateTime.now());
            Path file = tempDir.resolve("manifest-" + System.nanoTime() + ".json");
            Files.writeString(file, json, StandardCharsets.UTF_8);
            restrictedCommitProperties.setManifestFile(file.toUri().toString());
            restrictedCommitProperties.setManifestSha256(manifest.sha256);
            return manifest.sha256;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private Long insertBill(int type, String amount, String time, String remark) {
        BillBO bo = new BillBO();
        bo.setLedgerId(ledgerId);
        bo.setWalletId(walletId);
        bo.setCategoryId(type == 2 ? incomeCategoryId : expenseCategoryId);
        bo.setType(type);
        bo.setAmount(new BigDecimal(amount));
        bo.setBillTime(LocalDateTime.parse(time.replace(' ', 'T')));
        bo.setRemark(remark);
        bo.setExcludeFromBudget(0);
        bo.setExcludeFromStat(0);
        return billService.createImportedBill(bo);
    }

    private Long insertToken(String scope, String ledgerIds) {
        String hash = DigestUtil.sha256Hex("mcp-restricted-it-" + System.nanoTime() + "-" + scope);
        jdbcTemplate.update("INSERT INTO system_mcp_token(user_id,name,token_hash,token_prefix,ledger_ids,scope,"
                        + "expires_time,status) VALUES(?,?,?,?,?,?,DATE_ADD(NOW(), INTERVAL 30 DAY),0)",
                userId, "it_restricted_token", hash, "bmcp_test", ledgerIds, scope);
        return jdbcTemplate.queryForObject(
                "SELECT id FROM system_mcp_token WHERE token_hash=?", Long.class, hash);
    }

    private void resetData() {
        jdbcTemplate.update("DELETE FROM bill_batch_row");
        jdbcTemplate.update("DELETE FROM bill_batch");
        jdbcTemplate.update("DELETE FROM bill");
        jdbcTemplate.update("UPDATE wallet SET balance=1000.00 WHERE id=?", walletId);
        LoginUserContext.set(new LoginUserContext.LoginUser(userId, "it_restricted_user"));
    }

    private Map<String, Object> batchSnapshot(Long batchId) {
        return new LinkedHashMap<>(jdbcTemplate.queryForMap(
                "SELECT status, version, content_hash, request_key, input_hash, COALESCE(receipt,'') receipt "
                        + "FROM bill_batch WHERE id=?", batchId));
    }

    private Map<String, Object> rowSnapshot(Long batchId, int rowNo) {
        return new LinkedHashMap<>(jdbcTemplate.queryForMap(
                "SELECT status, bill_id, committed_source_key, source_ref_hash, amount, occurred_at "
                        + "FROM bill_batch_row WHERE batch_id=? AND row_no=?", batchId, rowNo));
    }

    private List<Long> listBatchIds() {
        return jdbcTemplate.queryForList("SELECT id FROM bill_batch", Long.class);
    }

    private int countBills() {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill WHERE deleted=0", Integer.class);
    }

    private BigDecimal balance() {
        return jdbcTemplate.queryForObject("SELECT balance FROM wallet WHERE id=?", BigDecimal.class, walletId);
    }

    private void assertError(com.bitledger.utils.ErrorCode code, Runnable action) {
        assertEquals(code.getCode(), assertThrows(ServiceException.class, action::run).getCode());
    }

    private void assertSubmitErrorFor(com.bitledger.utils.ErrorCode code, Long targetToken, String manifestSha) {
        assertEquals(code.getCode(),
                assertThrows(ServiceException.class,
                        () -> restrictedCommitService.submit(targetToken, manifestSha)).getCode());
    }

    private record A1Fixture(Long oldBatchId, String oldRequestKey, String newSourceRefHash,
                             String oldSummary, Long existingBillId, String existingSourceHash,
                             Long existingBatchId) {
    }

    private record RewardFixture(Long batchId, Integer rowNo, String sourceRefHash, String txn,
                                 LocalDateTime occurredAt) {
    }
}
