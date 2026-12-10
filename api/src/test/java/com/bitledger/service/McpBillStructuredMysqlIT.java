package com.bitledger.service;

import cn.hutool.crypto.digest.DigestUtil;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.pojo.bo.BillBatchApplyBO;
import com.bitledger.pojo.bo.BillBatchConfirmBO;
import com.bitledger.pojo.bo.BillBatchPrepareBO;
import com.bitledger.pojo.bo.StructuredBillSubmitBO;
import com.bitledger.pojo.vo.BillBatchApplyVO;
import com.bitledger.pojo.vo.BillBatchSummaryVO;
import com.bitledger.service.impl.McpBillStructuredService;
import com.bitledger.utils.PageParam;
import com.bitledger.utils.PageResult;
import com.bitledger.utils.ServiceException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

/**
 * 真实 MySQL（3317 独立 datadir / bitledger_batch_it）验证本地整理结构化直接入账：
 * 六条工资/利息合成 + 普通支出一次提交、同键同/异载荷、跨请求同来源只写一次、历史疑似不写、
 * 旧工具不得接管、零合格不变余额、失败整组回滚、失响应按原键找回、200 行回执容量。
 */
@SpringBootTest(classes = com.bitledger.Application.class, webEnvironment = SpringBootTest.WebEnvironment.MOCK,
        properties = "spring.autoconfigure.exclude=com.github.xiaoymin.knife4j.spring.configuration.Knife4jAutoConfiguration")
@ActiveProfiles("test")
class McpBillStructuredMysqlIT {

    @Autowired
    private BillBatchService billBatchService;

    @Autowired
    private McpBillStructuredService mcpBillStructuredService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @SpyBean
    private BillService billService;

    private Long userId;
    private Long ledgerId;
    private Long walletId;
    private Long expenseCategoryId;
    private Long incomeCategoryId;

    @BeforeEach
    void setUp() {
        Mockito.reset(billService);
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
                "it_structured_user", "x", "it", 0, "A");
        userId = jdbcTemplate.queryForObject(
                "SELECT id FROM system_user WHERE username='it_structured_user'", Long.class);
        jdbcTemplate.update("INSERT INTO ledger(user_id,name,remark,sort,status) VALUES(?,?,?,?,?)",
                userId, "it_structured_ledger", "", 0, 0);
        ledgerId = jdbcTemplate.queryForObject(
                "SELECT id FROM ledger WHERE user_id=? AND name='it_structured_ledger'", Long.class, userId);
        jdbcTemplate.update("INSERT INTO wallet(ledger_id,name,balance,currency,type,`group`,status) VALUES(?,?,?,?,?,?,?)",
                ledgerId, "it_structured_wallet", new BigDecimal("1000.00"), "CNY", 11, 1, 0);
        walletId = jdbcTemplate.queryForObject(
                "SELECT id FROM wallet WHERE ledger_id=? AND name='it_structured_wallet'", Long.class, ledgerId);
        jdbcTemplate.update("INSERT INTO category(ledger_id,parent_id,name,type,status) VALUES(?,?,?,?,?)",
                0L, 0L, "it_structured_expense", 1, 0);
        expenseCategoryId = jdbcTemplate.queryForObject(
                "SELECT id FROM category WHERE name='it_structured_expense'", Long.class);
        jdbcTemplate.update("INSERT INTO category(ledger_id,parent_id,name,type,status) VALUES(?,?,?,?,?)",
                0L, 0L, "it_structured_income", 2, 0);
        incomeCategoryId = jdbcTemplate.queryForObject(
                "SELECT id FROM category WHERE name='it_structured_income'", Long.class);
        LoginUserContext.set(new LoginUserContext.LoginUser(userId, "it_structured_user"));
    }

    @AfterEach
    void tearDown() {
        LoginUserContext.clear();
    }

    @Test
    void writeScopeCanSubmitStructuredWhileReadTierIsDenied() {
        StructuredBillSubmitBO bo = sixRows("structured-two-tier-1");
        Long readToken = insertToken(userId, "[" + ledgerId + "]", McpAuthResult.SCOPE_READ_V2);
        assertEquals(ErrorCodeConstants.MCP_SCOPE_FORBIDDEN.getCode(),
                assertThrows(ServiceException.class, () -> mcpBillStructuredService.submit(readToken, bo)).getCode());
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));

        Long writeToken = insertToken(userId, "[" + ledgerId + "]", McpAuthResult.SCOPE_WRITE);
        BillBatchApplyVO vo = mcpBillStructuredService.submit(writeToken, bo);
        assertEquals(6, vo.getSubmittedCount());
        assertEquals(6, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));

        // 回执：write 档可查，read 档不可
        assertEquals(6, mcpBillStructuredService.receipt(writeToken, ledgerId, "structured-two-tier-1")
                .getSubmittedCount());
        assertEquals(ErrorCodeConstants.MCP_SCOPE_FORBIDDEN.getCode(),
                assertThrows(ServiceException.class,
                        () -> mcpBillStructuredService.receipt(readToken, ledgerId, "structured-two-tier-1"))
                        .getCode());
    }

    @Test
    void submitsSixStructuredRowsAndReplaysOnlySameKeySamePayload() {
        Long tokenId = insertToken(userId, "[" + ledgerId + "]", McpAuthResult.SCOPE_BILL_STRUCTURED);
        StructuredBillSubmitBO bo = sixRows("structured-six-1");

        BillBatchApplyVO first = mcpBillStructuredService.submit(tokenId, bo);
        assertEquals(6, first.getSubmittedCount());
        assertEquals("10005.35", first.getIncomeAmount().toPlainString());
        assertEquals("112.35", first.getExpenseAmount().toPlainString());
        assertTrue(first.getClosed());
        assertEquals(1, first.getStatus());
        assertEquals(6, countBills());
        assertEquals(new BigDecimal("10893.00"), balance());
        for (BillBatchApplyVO.RowResult row : first.getRows()) {
            assertEquals("WRITTEN", row.getResult());
            assertNotNull(row.getBillId());
        }
        String receiptText = first.toString();
        assertFalse(receiptText.contains("structured-six-1-txn"), receiptText);
        assertFalse(receiptText.contains("私有备注"), receiptText);

        // 同键同载荷：同一稳定回执，不再写账单/余额
        BillBatchApplyVO replay = mcpBillStructuredService.submit(tokenId, sixRows("structured-six-1"));
        assertEquals(first.getSubmittedCount(), replay.getSubmittedCount());
        assertEquals(first.getVersion(), replay.getVersion());
        assertEquals(6, countBills());
        assertEquals(new BigDecimal("10893.00"), balance());

        // 同键异载荷：拒绝，不写
        StructuredBillSubmitBO changed = sixRows("structured-six-1");
        changed.getRows().get(0).setAmount(new BigDecimal("10001.00"));
        assertEquals(ErrorCodeConstants.BILL_BATCH_STRUCTURED_REQUEST_CONFLICT.getCode(),
                assertThrows(ServiceException.class,
                        () -> mcpBillStructuredService.submit(tokenId, changed)).getCode());
        assertEquals(6, countBills());
        assertEquals(new BigDecimal("10893.00"), balance());

        // 失响应：凭 ledgerId + 原 requestKey 找回，不换键
        BillBatchApplyVO receipt = mcpBillStructuredService.receipt(tokenId, ledgerId, "structured-six-1");
        assertEquals(first.getSubmittedCount(), receipt.getSubmittedCount());
        assertEquals(first.getVersion(), receipt.getVersion());
        assertEquals(6, countBills());

        // 不同 requestKey 但同一稳定来源：只返已提交，不再写
        BillBatchApplyVO duplicate = mcpBillStructuredService.submit(tokenId, sixRows("structured-six-2"));
        assertEquals(0, duplicate.getSubmittedCount());
        assertTrue(duplicate.getRows().stream().allMatch(r -> "ALREADY_COMMITTED".equals(r.getResult())));
        assertEquals(6, countBills());
        assertEquals(new BigDecimal("10893.00"), balance());
        // 零合格也留下稳定回执，可凭新键找回
        assertEquals(0, mcpBillStructuredService.receipt(tokenId, ledgerId, "structured-six-2")
                .getSubmittedCount());
    }

    @Test
    void rejectsMissingIdentityUnsupportedRowsAndBadAmountsWithoutWrites() {
        Long tokenId = insertToken(userId, "[" + ledgerId + "]", McpAuthResult.SCOPE_BILL_STRUCTURED);

        StructuredBillSubmitBO missingSource = oneRow("missing-source", "ALIPAY", "acct-a", "10.00", 1);
        missingSource.getRows().get(0).setSourceRef(null);
        assertThrows(IllegalArgumentException.class, () -> mcpBillStructuredService.submit(tokenId, missingSource));

        StructuredBillSubmitBO unsupportedDirection = oneRow("bad-direction", "ALIPAY", "acct-a", "10.00", 3);
        assertThrows(IllegalArgumentException.class,
                () -> mcpBillStructuredService.submit(tokenId, unsupportedDirection));

        StructuredBillSubmitBO foreignCurrency = oneRow("bad-currency", "ALIPAY", "acct-a", "10.00", 1);
        foreignCurrency.getRows().get(0).setCurrency("USD");
        assertThrows(IllegalArgumentException.class,
                () -> mcpBillStructuredService.submit(tokenId, foreignCurrency));

        StructuredBillSubmitBO tooPrecise = oneRow("bad-amount", "ALIPAY", "acct-a", "1.234", 1);
        assertThrows(IllegalArgumentException.class,
                () -> mcpBillStructuredService.submit(tokenId, tooPrecise));

        StructuredBillSubmitBO tooLarge = oneRow("bad-max", "ALIPAY", "acct-a", "10000000000000.00", 1);
        assertThrows(IllegalArgumentException.class,
                () -> mcpBillStructuredService.submit(tokenId, tooLarge));

        assertEquals(0, countBills());
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill_batch", Integer.class));
        assertEquals(new BigDecimal("1000.00"), balance());
    }

    @Test
    void sameAmountHistoryWithoutSourceEvidenceIsNotWritten() {
        jdbcTemplate.update("INSERT INTO bill(ledger_id,wallet_id,category_id,type,amount,bill_time,remark,"
                        + "exclude_from_stat,exclude_from_budget,source_type) VALUES(?,?,?,?,?,?,?,?,?,?)",
                ledgerId, walletId, expenseCategoryId, 1, new BigDecimal("20.00"),
                java.sql.Timestamp.valueOf("2026-10-01 09:00:00"), "", 0, 0, 1);
        Long tokenId = insertToken(userId, "[" + ledgerId + "]", McpAuthResult.SCOPE_BILL_STRUCTURED);

        BillBatchApplyVO result = mcpBillStructuredService.submit(tokenId,
                oneRow("history-overlap", "ALIPAY", "acct-a", "20.00", 1));
        assertEquals(0, result.getSubmittedCount());
        assertEquals("HISTORY_SUSPECTED_OVERLAP", result.getRows().get(0).getReasonCode());
        assertEquals(1, countBills());
        assertEquals(new BigDecimal("1000.00"), balance());
        BillBatchApplyVO receipt = mcpBillStructuredService.receipt(tokenId, ledgerId, "history-overlap");
        assertEquals("HISTORY_SUSPECTED_OVERLAP", receipt.getRows().get(0).getReasonCode());
    }

    @Test
    void writesEligibleSubsetWhenOneSourceWasAlreadyCommitted() {
        Long tokenId = insertToken(userId, "[" + ledgerId + "]", McpAuthResult.SCOPE_BILL_STRUCTURED);
        StructuredBillSubmitBO first = new StructuredBillSubmitBO();
        first.setLedgerId(ledgerId);
        first.setRequestKey("partial-first");
        first.setSourcePlatform("ALIPAY");
        first.setSourceAccountRef("acct-a");
        first.setRows(List.of(row("partial-dup-txn", "10.00", 1, "2026-10-01 10:00:00")));
        assertEquals(1, mcpBillStructuredService.submit(tokenId, first).getSubmittedCount());

        StructuredBillSubmitBO mixed = new StructuredBillSubmitBO();
        mixed.setLedgerId(ledgerId);
        mixed.setRequestKey("partial-mixed");
        mixed.setSourcePlatform("ALIPAY");
        mixed.setSourceAccountRef("acct-a");
        mixed.setRows(List.of(
                row("partial-dup-txn", "10.00", 1, "2026-10-01 10:00:00"),
                row("partial-new-txn", "20.00", 1, "2026-10-01 10:01:00")));
        BillBatchApplyVO result = mcpBillStructuredService.submit(tokenId, mixed);
        assertEquals(1, result.getSubmittedCount());
        assertEquals("ALREADY_COMMITTED", result.getRows().get(0).getResult());
        assertEquals("WRITTEN", result.getRows().get(1).getResult());
        assertEquals(2, countBills());
        assertEquals(new BigDecimal("970.00"), balance());
    }

    @Test
    void oldDraftConfirmApplyAndReconcileCannotTakeOverStructuredBatch() {
        Long tokenId = insertToken(userId, "[" + ledgerId + "]", McpAuthResult.SCOPE_BILL_STRUCTURED);
        BillBatchApplyVO submitted = mcpBillStructuredService.submit(tokenId,
                oneRow("structured-old-path", "ALIPAY", "acct-a", "10.00", 1));
        Long batchId = submitted.getBatchId();
        Map<String, Object> batch = jdbcTemplate.queryForMap(
                "SELECT version, content_hash FROM bill_batch WHERE id=?", batchId);
        int version = ((Number) batch.get("version")).intValue();
        String contentHash = String.valueOf(batch.get("content_hash"));

        BillBatchPrepareBO prepare = new BillBatchPrepareBO();
        prepare.setBatchId(batchId);
        prepare.setExpectedVersion(version);
        BillBatchPrepareBO.Mapping mapping = new BillBatchPrepareBO.Mapping();
        mapping.setRowNo(1);
        mapping.setCategoryId(expenseCategoryId);
        mapping.setWalletId(walletId);
        prepare.setMappings(List.of(mapping));
        assertError(ErrorCodeConstants.BILL_BATCH_STATUS_INVALID, () -> billBatchService.prepare(prepare));

        BillBatchConfirmBO confirm = new BillBatchConfirmBO();
        confirm.setBatchId(batchId);
        confirm.setExpectedVersion(version);
        confirm.setContentHash(contentHash);
        assertError(ErrorCodeConstants.BILL_BATCH_STATUS_INVALID, () -> billBatchService.confirm(confirm));

        BillBatchApplyBO apply = new BillBatchApplyBO();
        apply.setBatchId(batchId);
        apply.setExpectedVersion(version);
        apply.setContentHash(contentHash);
        apply.setRequestKey("old-apply-key");
        BillBatchApplyBO.Item item = new BillBatchApplyBO.Item();
        item.setRowNo(1);
        item.setCategoryId(expenseCategoryId);
        item.setWalletId(walletId);
        apply.setRows(List.of(item));
        assertError(ErrorCodeConstants.BILL_BATCH_STATUS_INVALID, () -> billBatchService.applySelected(apply));
        assertError(ErrorCodeConstants.BILL_BATCH_APPLY_RECEIPT_NOT_FOUND,
                () -> billBatchService.getApplyReceipt(batchId, "structured-old-path"));
        assertError(ErrorCodeConstants.BILL_BATCH_STATUS_INVALID,
                () -> billBatchService.getBatch(batchId, 1, 20, null));
        assertError(ErrorCodeConstants.BILL_BATCH_STATUS_INVALID,
                () -> billBatchService.getReceipt(batchId));
        assertError(ErrorCodeConstants.BILL_BATCH_STATUS_INVALID,
                () -> billBatchService.reconcileSources(ledgerId, batchId, List.of(1)));

        assertEquals(1, countBills());
        assertEquals(new BigDecimal("990.00"), balance());
    }

    @Test
    void crossBatchConcurrentSameSourceWritesExactlyOnce() throws Exception {
        Long tokenA = insertToken(userId, "[" + ledgerId + "]", McpAuthResult.SCOPE_BILL_STRUCTURED);
        Long tokenB = insertToken(userId, "[" + ledgerId + "]", McpAuthResult.SCOPE_BILL_STRUCTURED);
        StructuredBillSubmitBO a = sameSourceBo("concurrent-a");
        StructuredBillSubmitBO b = sameSourceBo("concurrent-b");
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<BillBatchApplyVO> fa = pool.submit(() -> {
                start.await();
                return mcpBillStructuredService.submit(tokenA, a);
            });
            Future<BillBatchApplyVO> fb = pool.submit(() -> {
                start.await();
                return mcpBillStructuredService.submit(tokenB, b);
            });
            start.countDown();
            int written = 0;
            int errors = 0;
            for (Future<BillBatchApplyVO> future : List.of(fa, fb)) {
                try {
                    BillBatchApplyVO vo = future.get(20, TimeUnit.SECONDS);
                    written += vo.getSubmittedCount() == null ? 0 : vo.getSubmittedCount();
                } catch (java.util.concurrent.ExecutionException e) {
                    Throwable cause = e.getCause();
                    assertTrue(cause instanceof ServiceException, String.valueOf(cause));
                    assertEquals(ErrorCodeConstants.BILL_BATCH_SOURCE_DUPLICATE.getCode(),
                            ((ServiceException) cause).getCode());
                    errors++;
                }
            }
            assertTrue(written == 1 || errors == 1, "written=" + written + " errors=" + errors);
            assertEquals(1, countBills());
            assertEquals(new BigDecimal("990.00"), balance());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void midGroupFailureRollsBackBillsWalletBatchRowsAndReceipt() {
        Long tokenId = insertToken(userId, "[" + ledgerId + "]", McpAuthResult.SCOPE_BILL_STRUCTURED);
        AtomicInteger calls = new AtomicInteger();
        doAnswer(invocation -> {
            if (calls.incrementAndGet() == 3) {
                throw new IllegalStateException("synthetic mid-group failure");
            }
            return invocation.callRealMethod();
        }).when(billService).createImportedBill(any());

        StructuredBillSubmitBO bo = new StructuredBillSubmitBO();
        bo.setLedgerId(ledgerId);
        bo.setRequestKey("rollback-3");
        bo.setSourcePlatform("ALIPAY");
        bo.setSourceAccountRef("acct-a");
        bo.setRows(List.of(
                row("rollback-1", "10.00", 1, "2026-10-01 10:00:00"),
                row("rollback-2", "20.00", 1, "2026-10-01 10:01:00"),
                row("rollback-3", "30.00", 1, "2026-10-01 10:02:00")));

        ServiceException ex = assertThrows(ServiceException.class,
                () -> mcpBillStructuredService.submit(tokenId, bo));
        assertEquals(ErrorCodeConstants.MCP_APPLY_RESULT_UNKNOWN.getCode(), ex.getCode());
        assertEquals(0, countBills());
        assertEquals(new BigDecimal("1000.00"), balance());
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill_batch", Integer.class));
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill_batch_row", Integer.class));
    }

    @Test
    void twoHundredRowsFitCompactReceiptAndWriteAtomically() {
        Long tokenId = insertToken(userId, "[" + ledgerId + "]", McpAuthResult.SCOPE_BILL_STRUCTURED);
        StructuredBillSubmitBO bo = new StructuredBillSubmitBO();
        bo.setLedgerId(ledgerId);
        bo.setRequestKey("structured-200");
        bo.setSourcePlatform("ALIPAY");
        bo.setSourceAccountRef("acct-a");
        List<StructuredBillSubmitBO.Item> rows = new ArrayList<>();
        for (int i = 1; i <= 200; i++) {
            rows.add(row("bulk-" + i, "0.01", 1, "2026-10-01 10:00:00"));
        }
        bo.setRows(rows);

        BillBatchApplyVO result = mcpBillStructuredService.submit(tokenId, bo);
        assertEquals(200, result.getSubmittedCount());
        assertEquals("2.00", result.getExpenseAmount().toPlainString());
        assertEquals(200, countBills());
        assertEquals(new BigDecimal("998.00"), balance());
        Integer receiptBytes = jdbcTemplate.queryForObject(
                "SELECT LENGTH(receipt) FROM bill_batch WHERE id=?", Integer.class, result.getBatchId());
        assertNotNull(receiptBytes);
        assertTrue(receiptBytes < 60000, "receipt bytes=" + receiptBytes);
        assertEquals(200, mcpBillStructuredService.receipt(tokenId, ledgerId, "structured-200")
                .getSubmittedCount());
    }

    @Test
    void revokedTokenCannotSubmitOrReadReceipt() {
        Long tokenId = insertToken(userId, "[" + ledgerId + "]", McpAuthResult.SCOPE_BILL_STRUCTURED);
        mcpBillStructuredService.submit(tokenId, oneRow("revoke-key", "ALIPAY", "acct-a", "10.00", 1));
        jdbcTemplate.update("UPDATE system_mcp_token SET status=1 WHERE id=?", tokenId);
        assertError(ErrorCodeConstants.MCP_TOKEN_INVALID, () -> mcpBillStructuredService.submit(tokenId,
                oneRow("revoke-key-2", "ALIPAY", "acct-a", "11.00", 1)));
        assertError(ErrorCodeConstants.MCP_TOKEN_INVALID,
                () -> mcpBillStructuredService.receipt(tokenId, ledgerId, "revoke-key"));
        assertEquals(1, countBills());
        assertEquals(new BigDecimal("990.00"), balance());
    }

    @Test
    void oldListHidesStructuredBatchesBeforeDatabasePagination() {
        Long tokenId = insertToken(userId, "[" + ledgerId + "]", McpAuthResult.SCOPE_BILL_STRUCTURED);
        mcpBillStructuredService.submit(tokenId,
                oneRow("list-hidden-1", "ALIPAY", "acct-a", "1.00", 1));
        mcpBillStructuredService.submit(tokenId,
                oneRow("list-hidden-2", "ALIPAY", "acct-a", "2.00", 1));
        insertRawBatch(9007199254743001L, "raw-list-1", "ALIPAY_DETAIL");
        insertRawBatch(9007199254743002L, "raw-list-2", "");
        insertRawBatch(9007199254743003L, "raw-list-3", "WECHAT_XLSX");
        insertRawBatch(9007199254743004L, "raw-list-4", "ALIPAY_FLOW");

        PageParam page = new PageParam();
        page.setPageNo(1);
        page.setPageSize(2);
        PageResult<BillBatchSummaryVO> page1 = billBatchService.listBatches(ledgerId, page, null);
        assertEquals(4L, page1.getTotal());
        assertEquals(2, page1.getList().size());
        assertEquals(List.of(9007199254743004L, 9007199254743003L),
                page1.getList().stream().map(BillBatchSummaryVO::getId).toList());
        assertTrue(page1.getList().stream()
                .noneMatch(v -> "LOCAL_STRUCTURED".equals(v.getSourceType())));

        page.setPageNo(2);
        PageResult<BillBatchSummaryVO> page2 = billBatchService.listBatches(ledgerId, page, null);
        assertEquals(4L, page2.getTotal());
        assertEquals(2, page2.getList().size());
        assertEquals(List.of(9007199254743002L, 9007199254743001L),
                page2.getList().stream().map(BillBatchSummaryVO::getId).toList());
        assertTrue(page2.getList().stream()
                .noneMatch(v -> "LOCAL_STRUCTURED".equals(v.getSourceType())));
    }

    @Test
    void sameKeyDelimiterAmbiguityIsRejectedByLengthPrefixedPayloadHash() {
        Long tokenId = insertToken(userId, "[" + ledgerId + "]", McpAuthResult.SCOPE_BILL_STRUCTURED);
        BillBatchApplyVO first = mcpBillStructuredService.submit(tokenId,
                canonicalBo("canonical-ambiguity", "ref:a", "b"));
        assertEquals(1, first.getSubmittedCount());

        // 旧拼接格式下人可构造同一 canonical 字符串；新长度前缀格式必须判为异载荷。
        assertEquals(ErrorCodeConstants.BILL_BATCH_STRUCTURED_REQUEST_CONFLICT.getCode(),
                assertThrows(ServiceException.class, () -> mcpBillStructuredService.submit(tokenId,
                        canonicalBo("canonical-ambiguity", "ref", "a:b"))).getCode());
        assertEquals(1, countBills());
        assertEquals(new BigDecimal("990.00"), balance());
    }

    private StructuredBillSubmitBO canonicalBo(String requestKey, String sourceRef, String remark) {
        StructuredBillSubmitBO bo = new StructuredBillSubmitBO();
        bo.setLedgerId(ledgerId);
        bo.setRequestKey(requestKey);
        bo.setSourcePlatform("ALIPAY");
        bo.setSourceAccountRef("acct-a");
        StructuredBillSubmitBO.Item item = row("placeholder", "10.00", 1, "2026-10-01 10:00:00", remark);
        item.setSourceRef(sourceRef);
        bo.setRows(List.of(item));
        return bo;
    }

    private void insertRawBatch(Long id, String requestKey, String sourceType) {
        jdbcTemplate.update("INSERT INTO bill_batch(id,user_id,ledger_id,source_type,source_account_alias,"
                        + "request_key,input_hash,content_hash,status,version,total_rows,ready_rows,pending_rows,"
                        + "excluded_rows,income_amount,expense_amount,unknown_amount,expires_time) "
                        + "VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,DATE_ADD(NOW(), INTERVAL 7 DAY))",
                id, userId, ledgerId, sourceType, "raw-alias-" + id, requestKey,
                DigestUtil.sha256Hex("raw-input-" + id), DigestUtil.sha256Hex("raw-content-" + id),
                0, 1, 1, 1, 0, 0, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);
    }

    private StructuredBillSubmitBO sixRows(String requestKey) {
        StructuredBillSubmitBO bo = new StructuredBillSubmitBO();
        bo.setLedgerId(ledgerId);
        bo.setRequestKey(requestKey);
        bo.setSourcePlatform("ALIPAY");
        bo.setSourceAccountRef("acct-redacted-1");
        bo.setRows(List.of(
                row("structured-six-1-txn-1", "10000.00", 2, "2026-09-30 09:00:00", "工资"),
                row("structured-six-1-txn-2", "2.35", 2, "2026-09-30 12:00:00", "利息"),
                row("structured-six-1-txn-3", "12.34", 1, "2026-10-01 08:00:00", "早餐"),
                row("structured-six-1-txn-4", "0.01", 1, "2026-10-01 09:00:00", "私有备注"),
                row("structured-six-1-txn-5", "3.00", 2, "2026-10-01 10:00:00", "劳务收入"),
                row("structured-six-1-txn-6", "100.00", 1, "2026-10-01 11:00:00", "购物")));
        return bo;
    }

    private StructuredBillSubmitBO sameSourceBo(String requestKey) {
        StructuredBillSubmitBO bo = new StructuredBillSubmitBO();
        bo.setLedgerId(ledgerId);
        bo.setRequestKey(requestKey);
        bo.setSourcePlatform("ALIPAY");
        bo.setSourceAccountRef("acct-a");
        bo.setRows(List.of(row("concurrent-same-txn", "10.00", 1, "2026-10-01 10:00:00")));
        return bo;
    }

    private StructuredBillSubmitBO oneRow(String requestKey, String platform, String accountRef,
                                          String amount, int direction) {
        StructuredBillSubmitBO bo = new StructuredBillSubmitBO();
        bo.setLedgerId(ledgerId);
        bo.setRequestKey(requestKey);
        bo.setSourcePlatform(platform);
        bo.setSourceAccountRef(accountRef);
        bo.setRows(List.of(row(requestKey + "-txn", amount, direction, "2026-10-01 10:00:00")));
        return bo;
    }

    private StructuredBillSubmitBO.Item row(String sourceRef, String amount, int direction, String occurredAt) {
        return row(sourceRef, amount, direction, occurredAt, null);
    }

    private StructuredBillSubmitBO.Item row(String sourceRef, String amount, int direction, String occurredAt,
                                             String remark) {
        StructuredBillSubmitBO.Item item = new StructuredBillSubmitBO.Item();
        item.setOccurredAt(LocalDateTime.parse(occurredAt.replace(' ', 'T')));
        item.setAmount(new BigDecimal(amount));
        item.setDirection(direction);
        item.setCurrency("CNY");
        item.setCategoryId(direction == 2 ? incomeCategoryId : expenseCategoryId);
        item.setWalletId(walletId);
        item.setSourceRef(sourceRef);
        item.setRemark(remark);
        return item;
    }

    private Long insertToken(Long tokenUserId, String ledgerIdsJson, String scope) {
        String hash = cn.hutool.crypto.digest.DigestUtil.sha256Hex(
                "mcp-structured-it-" + System.nanoTime() + "-" + scope);
        jdbcTemplate.update("INSERT INTO system_mcp_token(user_id,name,token_hash,token_prefix,ledger_ids,scope,"
                        + "expires_time,status) VALUES(?,?,?,?,?,?,DATE_ADD(NOW(), INTERVAL 30 DAY),0)",
                tokenUserId, "it_structured_token", hash, "bmcp_test", ledgerIdsJson, scope);
        return jdbcTemplate.queryForObject(
                "SELECT id FROM system_mcp_token WHERE token_hash=?", Long.class, hash);
    }

    private int countBills() {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class);
    }

    private BigDecimal balance() {
        return jdbcTemplate.queryForObject("SELECT balance FROM wallet WHERE id=?", BigDecimal.class, walletId);
    }

    private void assertError(com.bitledger.utils.ErrorCode code, Runnable action) {
        assertEquals(code.getCode(), assertThrows(ServiceException.class, action::run).getCode());
    }
}
