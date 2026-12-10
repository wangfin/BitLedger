package com.bitledger.service;

import com.bitledger.config.BillBatchProperties;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.pojo.bo.BillBatchApplyBO;
import com.bitledger.pojo.bo.BillBatchPrepareBO;
import com.bitledger.pojo.vo.BillBatchApplyVO;
import com.bitledger.pojo.vo.BillBatchUploadVO;
import com.bitledger.pojo.vo.BillBatchVO;
import com.bitledger.service.impl.McpBillApplyService;
import com.bitledger.utils.ServiceException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.util.ArrayList;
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
 * 真实 MySQL（3317 独立 datadir / bitledger_batch_it）验证精确选集入账：
 * 显式选集一次性写账、未指定 ready 整次拒绝、部分不合格原子写入、零合格不写不关批、
 * 已提交/已删除来源不重写、保守历史重叠拒绝、两类有据例外、撤销/跨账本/版本失配、
 * 同键同内容稳定回执、同键异内容拒绝、换键拒绝、并发同键仅写一次、失败整组回滚。
 */
@SpringBootTest(classes = com.bitledger.Application.class, webEnvironment = SpringBootTest.WebEnvironment.MOCK,
        properties = "spring.autoconfigure.exclude=com.github.xiaoymin.knife4j.spring.configuration.Knife4jAutoConfiguration")
@ActiveProfiles("test")
class McpBillApplyMysqlIT {

    private static final Charset GB18030 = Charset.forName("GB18030");

    @Autowired
    private BillBatchService billBatchService;

    @Autowired
    private McpBillApplyService mcpBillApplyService;

    @Autowired
    private McpTokenService mcpTokenService;

    @Autowired
    private BillBatchProperties billBatchProperties;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private Long userId;
    private Long ledgerId;
    private Long walletId;
    private Long expenseCategoryId;
    private Long incomeCategoryId;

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
                "it_apply_user", "x", "it", 0, "A");
        userId = jdbcTemplate.queryForObject("SELECT id FROM system_user WHERE username='it_apply_user'", Long.class);
        jdbcTemplate.update("INSERT INTO ledger(user_id,name,remark,sort,status) VALUES(?,?,?,?,?)",
                userId, "it_apply_ledger", "", 0, 0);
        ledgerId = jdbcTemplate.queryForObject("SELECT id FROM ledger WHERE user_id=? AND name='it_apply_ledger'",
                Long.class, userId);
        jdbcTemplate.update("INSERT INTO wallet(ledger_id,name,balance,currency,type,`group`,status) VALUES(?,?,?,?,?,?,?)",
                ledgerId, "it_apply_wallet", new BigDecimal("1000.00"), "CNY", 12, 1, 0);
        walletId = jdbcTemplate.queryForObject("SELECT id FROM wallet WHERE ledger_id=? AND name='it_apply_wallet'",
                Long.class, ledgerId);
        jdbcTemplate.update("INSERT INTO category(ledger_id,parent_id,name,type,status) VALUES(?,?,?,?,?)",
                0L, 0L, "it_apply_expense", 1, 0);
        expenseCategoryId = jdbcTemplate.queryForObject(
                "SELECT id FROM category WHERE name='it_apply_expense'", Long.class);
        jdbcTemplate.update("INSERT INTO category(ledger_id,parent_id,name,type,status) VALUES(?,?,?,?,?)",
                0L, 0L, "it_apply_income", 2, 0);
        incomeCategoryId = jdbcTemplate.queryForObject(
                "SELECT id FROM category WHERE name='it_apply_income'", Long.class);
        LoginUserContext.set(new LoginUserContext.LoginUser(userId, "it_apply_user"));
    }

    @AfterEach
    void tearDown() {
        LoginUserContext.clear();
        billBatchProperties.setFastApplyEnabled(true);
        billBatchProperties.setUnknownTypeExceptionEnabled(true);
    }

    @Test
    void writeScopeCanApplyWhileReadTierIsDenied() {
        BillBatchUploadVO up = uploadDetail(
                detailRow("餐饮美食", "支出", "10.00", "交易成功", "TXN-TWO-TIER-1", "备注"));
        Long readToken = insertToken(userId, "[" + ledgerId + "]", McpAuthResult.SCOPE_READ_V2);
        BillBatchApplyBO bo = applyBO(up, "two-tier-key-1", item(1, expenseCategoryId, walletId, null));
        // 新只读档不得入账（旧 read 语义不变）
        assertEquals(ErrorCodeConstants.MCP_SCOPE_FORBIDDEN.getCode(),
                assertThrows(ServiceException.class, () -> mcpBillApplyService.apply(readToken, bo)).getCode());
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));

        Long writeToken = insertToken(userId, "[" + ledgerId + "]", McpAuthResult.SCOPE_WRITE);
        BillBatchApplyVO vo = mcpBillApplyService.apply(writeToken, bo);
        assertEquals(1, vo.getSubmittedCount());
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));

        // 回执：write 档可查，read 档不可
        assertEquals(1, mcpBillApplyService.receipt(writeToken, up.getBatchId(), "two-tier-key-1")
                .getSubmittedCount());
        assertEquals(ErrorCodeConstants.MCP_SCOPE_FORBIDDEN.getCode(),
                assertThrows(ServiceException.class,
                        () -> mcpBillApplyService.receipt(readToken, up.getBatchId(), "two-tier-key-1")).getCode());
    }

    @Test
    void appliesExplicitSelectedRowsOnceAndReplaysStableReceipt() {
        BillBatchUploadVO up = uploadDetail(
                detailRow("餐饮美食", "支出", "10.00", "交易成功", "TXN-APPLY-1", "备注"),
                detailRow("餐饮美食", "支出", "20.00", "交易成功", "TXN-APPLY-2", "备注"));
        Long tokenId = insertToken(userId, "[" + ledgerId + "]", McpAuthResult.SCOPE_BILL_APPLY);

        BillBatchApplyBO bo = applyBO(up, "apply-key-1",
                item(1, expenseCategoryId, walletId, null),
                item(2, expenseCategoryId, walletId, null));
        BillBatchApplyVO first = mcpBillApplyService.apply(tokenId, bo);

        assertEquals(2, first.getSubmittedCount());
        assertEquals("30.00", first.getExpenseAmount().toPlainString());
        assertTrue(first.getClosed());
        assertEquals(1, first.getStatus());
        assertEquals(2, countBills());
        assertEquals(new BigDecimal("970.00"), balance());

        // 同键同内容：同一稳定回执，不再改余额/新增账单
        BillBatchApplyVO retry = mcpBillApplyService.apply(tokenId, applyBO(up, "apply-key-1",
                item(1, expenseCategoryId, walletId, null),
                item(2, expenseCategoryId, walletId, null)));
        assertEquals(first.getSubmittedCount(), retry.getSubmittedCount());
        assertEquals(first.getVersion(), retry.getVersion());
        assertEquals(2, countBills());
        assertEquals(new BigDecimal("970.00"), balance());

        // 同键异内容：拒绝，不写
        assertError(ErrorCodeConstants.BILL_BATCH_APPLY_REQUEST_CONFLICT,
                () -> mcpBillApplyService.apply(tokenId, applyBO(up, "apply-key-1",
                        item(1, incomeCategoryId, walletId, null))));
        // 换键：不得再次写入
        assertError(ErrorCodeConstants.BILL_BATCH_APPLY_ALREADY_DONE,
                () -> mcpBillApplyService.apply(tokenId, applyBO(up, "apply-key-2",
                        item(1, expenseCategoryId, walletId, null))));
        assertEquals(2, countBills());
        assertEquals(new BigDecimal("970.00"), balance());

        // 回执查询绑定请求键；错误键按不存在处理
        BillBatchApplyVO receipt = mcpBillApplyService.receipt(tokenId, up.getBatchId(), "apply-key-1");
        assertEquals(first.getSubmittedCount(), receipt.getSubmittedCount());
        assertError(ErrorCodeConstants.BILL_BATCH_APPLY_RECEIPT_NOT_FOUND,
                () -> mcpBillApplyService.receipt(tokenId, up.getBatchId(), "other-key"));
    }

    @Test
    void unspecifiedReadyRowRejectsWholeCallWithoutWrites() {
        BillBatchUploadVO up = uploadDetail(
                detailRow("餐饮美食", "支出", "10.00", "交易成功", "TXN-READY-1", "备注"),
                detailRow("餐饮美食", "支出", "20.00", "交易成功", "TXN-READY-2", "备注"));
        BillBatchVO prepared = prepare(up, item(1, expenseCategoryId, walletId, null),
                item(2, expenseCategoryId, walletId, null));
        Long tokenId = insertToken(userId, "[" + ledgerId + "]", McpAuthResult.SCOPE_BILL_APPLY);

        ServiceException ex = assertThrows(ServiceException.class,
                () -> mcpBillApplyService.apply(tokenId, applyBO(prepared, "apply-key-ready",
                        item(1, expenseCategoryId, walletId, null))));
        assertEquals(ErrorCodeConstants.BILL_BATCH_APPLY_SELECTION_INCOMPLETE.getCode(), ex.getCode());
        assertTrue(ex.getMessage().contains("2"), ex.getMessage());
        assertEquals(0, countBills());
        assertEquals(new BigDecimal("1000.00"), balance());
        Map<String, Object> batch = jdbcTemplate.queryForMap(
                "SELECT version, receipt, status FROM bill_batch WHERE id=?", prepared.getId());
        assertEquals(prepared.getVersion(), ((Number) batch.get("version")).intValue());
        assertNull(batch.get("receipt"));
        assertEquals(0, ((Number) batch.get("status")).intValue());
    }

    @Test
    void writesEligibleSubsetAndReportsIneligibleRowsInOneCall() {
        BillBatchUploadVO up = uploadDetail(
                detailRow("餐饮美食", "支出", "10.00", "交易成功", "TXN-PART-1", "备注"),
                detailRow("餐饮美食", "支出", "20.00", "处理中", "TXN-PART-2", "备注"),
                detailRow("餐饮美食", "支出", "30.00", "交易成功", "TXN-PART-3", "备注"));
        Long tokenId = insertToken(userId, "[" + ledgerId + "]", McpAuthResult.SCOPE_BILL_APPLY);

        BillBatchApplyVO result = mcpBillApplyService.apply(tokenId, applyBO(up, "apply-partial",
                item(1, expenseCategoryId, walletId, null),
                item(2, expenseCategoryId, walletId, null),
                item(3, incomeCategoryId, walletId, null)));

        assertEquals(1, result.getSubmittedCount());
        assertFalse(result.getClosed());
        assertEquals("10.00", result.getExpenseAmount().toPlainString());
        assertResult(result, 1, "WRITTEN");
        assertResult(result, 2, "NOT_ELIGIBLE");
        assertResult(result, 3, "REJECTED");
        assertEquals("CATEGORY_INVALID", byRow(result, 3).getReasonCode());
        assertEquals(1, countBills());
        assertEquals(new BigDecimal("990.00"), balance());
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT status FROM bill_batch WHERE id=?", Integer.class, up.getBatchId()));
    }

    @Test
    void zeroEligibleDoesNotWriteOrCloseOrAdvanceVersion() {
        BillBatchUploadVO up = uploadDetail(
                detailRow("餐饮美食", "支出", "20.00", "处理中", "TXN-ZERO-1", "备注"));
        Long tokenId = insertToken(userId, "[" + ledgerId + "]", McpAuthResult.SCOPE_BILL_APPLY);
        int versionBefore = up.getVersion();

        BillBatchApplyVO result = mcpBillApplyService.apply(tokenId, applyBO(up, "apply-zero",
                item(1, expenseCategoryId, walletId, null)));

        assertEquals(0, result.getSubmittedCount());
        assertFalse(result.getClosed());
        assertEquals(versionBefore, result.getVersion());
        assertEquals(0, countBills());
        assertEquals(new BigDecimal("1000.00"), balance());
        Map<String, Object> batch = jdbcTemplate.queryForMap(
                "SELECT version, receipt, status FROM bill_batch WHERE id=?", up.getBatchId());
        assertEquals(versionBefore, ((Number) batch.get("version")).intValue());
        assertNull(batch.get("receipt"));
        assertEquals(0, ((Number) batch.get("status")).intValue());
    }

    @Test
    void existingCommittedAndDeletedSourcesAreNeverRewritten() {
        BillBatchUploadVO firstBatch = uploadDetail(
                detailRow("餐饮美食", "支出", "10.00", "交易成功", "TXN-DEDUP-1", "备注"));
        Long tokenId = insertToken(userId, "[" + ledgerId + "]", McpAuthResult.SCOPE_BILL_APPLY);
        mcpBillApplyService.apply(tokenId, applyBO(firstBatch, "apply-dedup-1",
                item(1, expenseCategoryId, walletId, null)));
        assertEquals(1, countBills());

        BillBatchUploadVO secondBatch = uploadDetail(
                detailRow("餐饮美食", "支出", "10.00", "交易成功", "TXN-DEDUP-1", "备注"));
        BillBatchApplyVO second = mcpBillApplyService.apply(tokenId, applyBO(secondBatch, "apply-dedup-2",
                item(1, expenseCategoryId, walletId, null)));
        assertEquals(0, second.getSubmittedCount());
        assertResult(second, 1, "ALREADY_COMMITTED");
        assertEquals(1, countBills());
        assertEquals(new BigDecimal("990.00"), balance());

        // 已删账单不复活：同一来源仍不得重写
        Long billId = jdbcTemplate.queryForObject("SELECT bill_id FROM bill_batch_row WHERE batch_id=? AND row_no=1",
                Long.class, firstBatch.getBatchId());
        assertNotNull(billId);
        jdbcTemplate.update("UPDATE bill SET deleted=1 WHERE id=?", billId);
        BillBatchUploadVO thirdBatch = uploadDetail(
                detailRow("餐饮美食", "支出", "10.00", "交易成功", "TXN-DEDUP-1", "备注"));
        BillBatchApplyVO third = mcpBillApplyService.apply(tokenId, applyBO(thirdBatch, "apply-dedup-3",
                item(1, expenseCategoryId, walletId, null)));
        assertEquals(0, third.getSubmittedCount());
        assertResult(third, 1, "DELETED_SOURCE");
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill WHERE deleted=0", Integer.class));
        assertEquals(new BigDecimal("990.00"), balance());
    }

    @Test
    void sameAmountHistoryWithoutSourceEvidenceIsOnlyWeakWarning() {
        jdbcTemplate.update("INSERT INTO bill(ledger_id,wallet_id,category_id,type,amount,bill_time,remark,"
                        + "exclude_from_stat,exclude_from_budget,source_type) VALUES(?,?,?,?,?,?,?,?,?,?)",
                ledgerId, walletId, expenseCategoryId, 1, new BigDecimal("10.00"),
                java.sql.Timestamp.valueOf("2026-09-01 10:00:00"), "", 0, 0, 1);
        BillBatchUploadVO up = uploadDetail(
                detailRow("餐饮美食", "支出", "10.00", "交易成功", "TXN-LEGACY-OVERLAP", "备注"));
        Long tokenId = insertToken(userId, "[" + ledgerId + "]", McpAuthResult.SCOPE_BILL_APPLY);

        BillBatchApplyVO result = mcpBillApplyService.apply(tokenId, applyBO(up, "apply-legacy",
                item(1, expenseCategoryId, walletId, null)));

        // 仅同方向同金额 + 接近时间是弱告警，不是拒绝；明确选集后走同一提交。
        assertEquals(1, result.getSubmittedCount());
        assertEquals("COMMITTED", byRow(result, 1).getReasonCode());
        assertEquals(2, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));
        assertEquals(new BigDecimal("990.00"), balance());
    }

    @Test
    void exceptionRowsRequireEvidenceExplicitSelectionAndPermission() {
        BillBatchUploadVO up = uploadFlow(
                flowRow("现金奖励", "收入", "1.00", "交易成功", "", "", "TXN-EV-APPLY-1"),
                flowRow("软件订阅", "支出", "12.00", "交易成功", "", "", "TXN-EV-APPLY-2"),
                flowRow("现金奖励", "收入", "5.00", "交易成功", "", "优惠券奖励", "TXN-EV-APPLY-3"));
        Long applyToken = insertToken(userId, "[" + ledgerId + "]", McpAuthResult.SCOPE_BILL_APPLY);

        // 无例外权限：整次请求在准入处拒绝（fail closed），不写任何行
        assertError(ErrorCodeConstants.MCP_UNKNOWN_TYPE_EXCEPTION_DISABLED,
                () -> mcpBillApplyService.apply(applyToken, applyBO(up, "apply-ev-deny",
                        item(1, incomeCategoryId, walletId, "CASH_REWARD"),
                        item(2, expenseCategoryId, walletId, "SUBSCRIPTION"),
                        item(3, incomeCategoryId, walletId, null))));
        assertEquals(0, countBills());

        // 有例外权限但例外开关关闭：同样拒绝
        billBatchProperties.setUnknownTypeExceptionEnabled(false);
        Long exceptionToken = insertToken(userId, "[" + ledgerId + "]", McpAuthResult.SCOPE_BILL_APPLY_EXCEPTION);
        ServiceException ex = assertThrows(ServiceException.class,
                () -> mcpBillApplyService.apply(exceptionToken, applyBO(up, "apply-ev-off",
                        item(1, incomeCategoryId, walletId, "CASH_REWARD"))));
        assertEquals(ErrorCodeConstants.MCP_UNKNOWN_TYPE_EXCEPTION_DISABLED.getCode(), ex.getCode());
        assertEquals(0, countBills());

        billBatchProperties.setUnknownTypeExceptionEnabled(true);
        // 例外选择必须与固化证据一致；普通 UNKNOWN_TYPE（券）仍不可写入
        BillBatchApplyVO result = mcpBillApplyService.apply(exceptionToken, applyBO(up, "apply-ev-ok",
                item(1, incomeCategoryId, walletId, "CASH_REWARD"),
                item(2, expenseCategoryId, walletId, "SUBSCRIPTION"),
                item(3, incomeCategoryId, walletId, null)));
        assertEquals(2, result.getSubmittedCount());
        assertEquals("1.00", result.getIncomeAmount().toPlainString());
        assertEquals("12.00", result.getExpenseAmount().toPlainString());
        assertResult(result, 1, "WRITTEN");
        assertResult(result, 2, "WRITTEN");
        assertResult(result, 3, "NOT_ELIGIBLE");
        assertEquals("UNKNOWN_TYPE", byRow(result, 3).getReasonCode());
        assertEquals(2, countBills());
        assertEquals(new BigDecimal("989.00"), balance());
        assertFalse(result.getClosed());

        // 例外行不能被 prepare 变成普通 ready 绕过门禁
        BillBatchVO current = billBatchService.getBatch(up.getBatchId(), 1, 50, null);
        assertEquals(ErrorCodeConstants.BILL_BATCH_ROW_INVALID.getCode(),
                assertThrows(ServiceException.class, () -> prepare(current,
                        item(3, incomeCategoryId, walletId, null))).getCode());
    }

    @Test
    void revokedCrossLedgerAndStaleVersionAreRejectedBeforeWrite() {
        BillBatchUploadVO up = uploadDetail(
                detailRow("餐饮美食", "支出", "10.00", "交易成功", "TXN-GUARD-1", "备注"));

        Long revoked = insertToken(userId, "[" + ledgerId + "]", McpAuthResult.SCOPE_BILL_APPLY);
        mcpTokenService.revokeToken(revoked);
        assertError(ErrorCodeConstants.MCP_TOKEN_INVALID,
                () -> mcpBillApplyService.apply(revoked, applyBO(up, "apply-guard-1",
                        item(1, expenseCategoryId, walletId, null))));

        Long wrongLedger = insertToken(userId, "[999999]", McpAuthResult.SCOPE_BILL_APPLY);
        assertError(ErrorCodeConstants.MCP_LEDGER_FORBIDDEN,
                () -> mcpBillApplyService.apply(wrongLedger, applyBO(up, "apply-guard-2",
                        item(1, expenseCategoryId, walletId, null))));

        Long token = insertToken(userId, "[" + ledgerId + "]", McpAuthResult.SCOPE_BILL_APPLY);
        BillBatchApplyBO stale = applyBO(up, "apply-guard-3", item(1, expenseCategoryId, walletId, null));
        stale.setExpectedVersion(up.getVersion() + 3);
        assertError(ErrorCodeConstants.BILL_BATCH_VERSION_STALE, () -> mcpBillApplyService.apply(token, stale));

        BillBatchApplyBO wrongHash = applyBO(up, "apply-guard-4", item(1, expenseCategoryId, walletId, null));
        wrongHash.setContentHash("0".repeat(64));
        assertError(ErrorCodeConstants.BILL_BATCH_CONFIRM_HASH_STALE,
                () -> mcpBillApplyService.apply(token, wrongHash));

        assertEquals(0, countBills());
        assertEquals(new BigDecimal("1000.00"), balance());
    }

    @Test
    void concurrentSameKeyWritesExactlyOnce() throws Exception {
        BillBatchUploadVO up = uploadDetail(
                detailRow("餐饮美食", "支出", "10.00", "交易成功", "TXN-CONC-1", "备注"));
        Long tokenId = insertToken(userId, "[" + ledgerId + "]", McpAuthResult.SCOPE_BILL_APPLY);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<BillBatchApplyVO>> futures = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                futures.add(pool.submit(() -> {
                    LoginUserContext.set(new LoginUserContext.LoginUser(userId, "it_apply_user"));
                    try {
                        start.await();
                        return mcpBillApplyService.apply(tokenId, applyBO(up, "apply-concurrent-1",
                                item(1, expenseCategoryId, walletId, null)));
                    } finally {
                        LoginUserContext.clear();
                    }
                }));
            }
            start.countDown();
            BillBatchApplyVO first = futures.get(0).get();
            BillBatchApplyVO second = futures.get(1).get();
            assertEquals(first.getSubmittedCount(), second.getSubmittedCount());
            assertEquals(first.getVersion(), second.getVersion());
            assertEquals(1, countBills());
            assertEquals(new BigDecimal("990.00"), balance());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void oldFullConfirmCannotOverwriteApplyReceipt() {
        BillBatchUploadVO up = uploadDetail(
                detailRow("餐饮美食", "支出", "10.00", "交易成功", "TXN-KEEP-1", "备注"),
                detailRow("餐饮美食", "支出", "20.00", "交易成功", "TXN-KEEP-2", "备注"));
        Long tokenId = insertToken(userId, "[" + ledgerId + "]", McpAuthResult.SCOPE_BILL_APPLY);
        BillBatchApplyVO applied = mcpBillApplyService.apply(tokenId, applyBO(up, "apply-keep",
                item(1, expenseCategoryId, walletId, null)));
        assertEquals(1, applied.getSubmittedCount());
        assertFalse(applied.getClosed());

        // 站内/旧 prepare 仍可映射剩余行，但旧全量 confirm 不得覆盖 apply 回执或揽入后续 ready
        BillBatchVO prepared = prepare(billBatchService.getBatch(up.getBatchId(), 1, 50, null),
                item(2, expenseCategoryId, walletId, null));
        com.bitledger.pojo.bo.BillBatchConfirmBO confirm = new com.bitledger.pojo.bo.BillBatchConfirmBO();
        confirm.setBatchId(prepared.getId());
        confirm.setExpectedVersion(prepared.getVersion());
        confirm.setContentHash(prepared.getContentHash());
        assertError(ErrorCodeConstants.BILL_BATCH_STATUS_INVALID, () -> billBatchService.confirm(confirm));
        assertEquals(1, countBills());
        assertEquals(new BigDecimal("990.00"), balance());

        BillBatchApplyVO receipt = mcpBillApplyService.receipt(tokenId, up.getBatchId(), "apply-keep");
        assertEquals(1, receipt.getSubmittedCount());
    }

    @Test
    void webConfirmThenMcpApplyOnlyReadsSameReceipt() {
        BillBatchUploadVO up = uploadDetail(
                detailRow("餐饮美食", "支出", "10.00", "交易成功", "TXN-WEB-FIRST-1", "备注"));
        BillBatchVO prepared = prepare(billBatchService.getBatch(up.getBatchId(), 1, 50, null),
                item(1, expenseCategoryId, walletId, null));
        com.bitledger.pojo.bo.BillBatchConfirmBO confirm = new com.bitledger.pojo.bo.BillBatchConfirmBO();
        confirm.setBatchId(prepared.getId());
        confirm.setExpectedVersion(prepared.getVersion());
        confirm.setContentHash(prepared.getContentHash());
        BillBatchVO submitted = billBatchService.confirm(confirm);
        assertTrue(submitted.getReceipt().contains("APPLY_SELECTED"), submitted.getReceipt());
        assertEquals(1, countBills());
        assertEquals(new BigDecimal("990.00"), balance());

        Long tokenId = insertToken(userId, "[" + ledgerId + "]", McpAuthResult.SCOPE_BILL_APPLY);
        assertError(ErrorCodeConstants.BILL_BATCH_APPLY_ALREADY_DONE,
                () -> mcpBillApplyService.apply(tokenId, applyBO(up, "mcp-after-web",
                        item(1, expenseCategoryId, walletId, null))));
        BillBatchApplyVO receipt = mcpBillApplyService.receipt(tokenId, up.getBatchId(), null);
        assertEquals(1, receipt.getSubmittedCount());
        assertEquals(1, countBills());
        assertEquals(new BigDecimal("990.00"), balance());
    }

    @Test
    void ownerManualMappingIsNeverOverwritten() {
        BillBatchUploadVO up = uploadDetail(
                detailRow("餐饮美食", "支出", "10.00", "交易成功", "TXN-MANUAL-1", "备注"));
        BillBatchVO current = billBatchService.getBatch(up.getBatchId(), 1, 50, null);
        com.bitledger.pojo.bo.BillBatchRowUpdateBO manual = new com.bitledger.pojo.bo.BillBatchRowUpdateBO();
        manual.setBatchId(up.getBatchId());
        manual.setRowId(current.getRows().get(0).getId());
        manual.setExpectedVersion(current.getVersion());
        manual.setCategoryId(expenseCategoryId);
        manual.setWalletId(walletId);
        BillBatchVO edited = billBatchService.updateRow(manual);
        Long tokenId = insertToken(userId, "[" + ledgerId + "]", McpAuthResult.SCOPE_BILL_APPLY);

        BillBatchApplyVO conflict = mcpBillApplyService.apply(tokenId, applyBO(edited, "apply-manual-1",
                item(1, incomeCategoryId, walletId, null)));
        assertEquals(0, conflict.getSubmittedCount());
        assertEquals("MAPPING_CONFLICT", byRow(conflict, 1).getReasonCode());
        assertEquals(0, countBills());

        // 沿用 owner 已有映射（不再传入）可以写入，且不覆盖原值
        BillBatchApplyVO applied = mcpBillApplyService.apply(tokenId, applyBO(edited, "apply-manual-2",
                item(1, null, null, null)));
        assertEquals(1, applied.getSubmittedCount());
        assertEquals(expenseCategoryId, jdbcTemplate.queryForObject(
                "SELECT category_id FROM bill_batch_row WHERE batch_id=? AND row_no=1", Long.class, up.getBatchId()));
        assertEquals(1, countBills());
    }

    @Test
    void duplicateCommittedSourceKeyRollsBackWholeWrittenGroupAndBalance() {
        BillBatchUploadVO up = uploadDetail(
                detailRow("餐饮美食", "支出", "10.00", "交易成功", "TXN-RB-1", "备注"),
                detailRow("餐饮美食", "支出", "20.00", "交易成功", "TXN-RB-2", "备注"));
        // 测试夹具故意把第二行来源指纹改成与第一行相同，触发提交来源唯一约束；真实数据不会出现
        jdbcTemplate.update("UPDATE bill_batch_row SET source_ref_hash=(SELECT h FROM ("
                + "SELECT source_ref_hash h FROM bill_batch_row WHERE batch_id=? AND row_no=1) t) "
                + "WHERE batch_id=? AND row_no=2", up.getBatchId(), up.getBatchId());
        Long tokenId = insertToken(userId, "[" + ledgerId + "]", McpAuthResult.SCOPE_BILL_APPLY);

        assertError(ErrorCodeConstants.BILL_BATCH_SOURCE_DUPLICATE,
                () -> mcpBillApplyService.apply(tokenId, applyBO(up, "apply-rollback",
                        item(1, expenseCategoryId, walletId, null),
                        item(2, expenseCategoryId, walletId, null))));

        assertEquals(0, countBills());
        assertEquals(new BigDecimal("1000.00"), balance());
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bill_batch_row WHERE bill_id IS NOT NULL", Integer.class));
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bill_batch WHERE receipt IS NOT NULL", Integer.class));
    }

    @Test
    void twoThousandWrittenRowsReceiptFitsTextColumnAndReplays() {
        String[] rows = new String[2000];
        for (int i = 0; i < rows.length; i++) {
            rows[i] = detailRow("餐饮美食", "支出", "0.10", "交易成功",
                    "TXN-CAP-2000-" + (i + 1), "备注");
        }
        BillBatchUploadVO up = uploadDetail(rows);
        // RED 证据：旧逐行回执格式在同样 2000 行下必然超过 TEXT 65535 B（旧候选实跑已失败）
        StringBuilder legacy = new StringBuilder("{\"type\":\"APPLY_SELECTED\",\"requestKey\":\"")
                .append("k".repeat(64)).append("\",\"payloadHash\":\"").append("a".repeat(64))
                .append("\",\"rows\":[");
        for (int i = 1; i <= 2000; i++) {
            if (i > 1) {
                legacy.append(',');
            }
            legacy.append("{\"rowNo\":").append(i)
                    .append(",\"result\":\"WRITTEN\",\"reasonCode\":\"COMMITTED\",")
                    .append("\"reasonText\":\"已通过精确选集入账\",\"billId\":")
                    .append(9_000_000_000_000_000_000L + i).append('}');
        }
        legacy.append("]}");
        assertTrue(legacy.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 65535,
                "legacy verbose receipt must exceed TEXT limit");
        Long tokenId = insertToken(userId, "[" + ledgerId + "]", McpAuthResult.SCOPE_BILL_APPLY);
        BillBatchApplyBO.Item[] items = new BillBatchApplyBO.Item[2000];
        for (int i = 0; i < items.length; i++) {
            items[i] = item(i + 1, expenseCategoryId, walletId, null);
        }
        BillBatchApplyVO first = mcpBillApplyService.apply(tokenId, applyBO(up, "apply-cap-2000", items));

        assertEquals(2000, first.getSubmittedCount());
        assertTrue(first.getClosed());
        assertEquals(2000, first.getRows().size());
        assertEquals(2000, countBills());
        assertEquals(new BigDecimal("800.00"), balance());
        int octets = jdbcTemplate.queryForObject(
                "SELECT OCTET_LENGTH(receipt) FROM bill_batch WHERE id=?", Integer.class, up.getBatchId());
        assertTrue(octets < 65536, "receipt octets=" + octets);
        assertTrue(octets < 60000, "receipt should keep safety margin, octets=" + octets);
        assertEquals(2000L, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bill_batch_row WHERE batch_id=? AND bill_id IS NOT NULL",
                Long.class, up.getBatchId()));

        // 同键原样重放：同一回执、不重复写账/改余额
        BillBatchApplyVO retry = mcpBillApplyService.apply(tokenId, applyBO(up, "apply-cap-2000", items));
        assertEquals(first.getVersion(), retry.getVersion());
        assertEquals(2000, retry.getSubmittedCount());
        assertEquals(2000, retry.getRows().size());
        assertEquals(2000, countBills());
        assertEquals(new BigDecimal("800.00"), balance());

        // 回执查询重建完整逐行去向
        BillBatchApplyVO receipt = mcpBillApplyService.receipt(tokenId, up.getBatchId(), "apply-cap-2000");
        assertEquals(2000, receipt.getRows().size());
        assertEquals(2000, receipt.getSubmittedCount());
    }

    @Test
    void twoThousandMixedOutcomesReceiptFitsTextColumn() {
        String[] rows = new String[2000];
        for (int i = 0; i < rows.length; i++) {
            rows[i] = detailRow("餐饮美食", "支出", "0.10",
                    i < 1500 ? "交易成功" : "处理中", "TXN-CAP-MIX-" + (i + 1), "备注");
        }
        BillBatchUploadVO up = uploadDetail(rows);
        Long tokenId = insertToken(userId, "[" + ledgerId + "]", McpAuthResult.SCOPE_BILL_APPLY);
        BillBatchApplyBO.Item[] items = new BillBatchApplyBO.Item[2000];
        for (int i = 0; i < items.length; i++) {
            items[i] = item(i + 1, expenseCategoryId, walletId, null);
        }
        BillBatchApplyVO result = mcpBillApplyService.apply(tokenId, applyBO(up, "apply-cap-mixed", items));

        assertEquals(1500, result.getSubmittedCount());
        assertFalse(result.getClosed());
        assertEquals(2000, result.getRows().size());
        assertEquals(1500, countBills());
        assertEquals(new BigDecimal("850.00"), balance());
        assertEquals(500, result.getRows().stream()
                .filter(r -> "NOT_ELIGIBLE".equals(r.getResult())).count());
        int octets = jdbcTemplate.queryForObject(
                "SELECT OCTET_LENGTH(receipt) FROM bill_batch WHERE id=?", Integer.class, up.getBatchId());
        assertTrue(octets < 65536, "receipt octets=" + octets);
    }

    private void assertError(com.bitledger.utils.ErrorCode expected, Runnable action) {
        assertEquals(expected.getCode(), assertThrows(ServiceException.class, action::run).getCode());
    }

    private void assertResult(BillBatchApplyVO vo, int rowNo, String expected) {
        assertEquals(expected, byRow(vo, rowNo).getResult());
    }

    private BillBatchApplyVO.RowResult byRow(BillBatchApplyVO vo, int rowNo) {
        return vo.getRows().stream().filter(r -> r.getRowNo() == rowNo).findFirst()
                .orElseThrow(() -> new AssertionError("missing row " + rowNo));
    }

    private int countBills() {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class);
    }

    private BigDecimal balance() {
        return jdbcTemplate.queryForObject("SELECT balance FROM wallet WHERE id=?", BigDecimal.class, walletId);
    }

    private Long insertToken(Long tokenUserId, String ledgerIdsJson, String scope) {
        String hash = cn.hutool.crypto.digest.DigestUtil.sha256Hex(
                "mcp-apply-it-" + System.nanoTime() + "-" + scope);
        jdbcTemplate.update("INSERT INTO system_mcp_token(user_id,name,token_hash,token_prefix,ledger_ids,scope,"
                        + "expires_time,status) VALUES(?,?,?,?,?,?,DATE_ADD(NOW(), INTERVAL 30 DAY),0)",
                tokenUserId, "it_apply_token", hash, "bmcp_test", ledgerIdsJson, scope);
        return jdbcTemplate.queryForObject(
                "SELECT id FROM system_mcp_token WHERE token_hash=?", Long.class, hash);
    }

    private BillBatchApplyBO.Item item(int rowNo, Long categoryId, Long walletId, String exception) {
        BillBatchApplyBO.Item item = new BillBatchApplyBO.Item();
        item.setRowNo(rowNo);
        item.setCategoryId(categoryId);
        item.setWalletId(walletId);
        item.setException(exception);
        return item;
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

    private BillBatchApplyBO applyBO(BillBatchVO batch, String requestKey, BillBatchApplyBO.Item... rows) {
        BillBatchApplyBO bo = new BillBatchApplyBO();
        bo.setBatchId(batch.getId());
        bo.setExpectedVersion(batch.getVersion());
        bo.setContentHash(batch.getContentHash());
        bo.setRequestKey(requestKey);
        bo.setRows(List.of(rows));
        return bo;
    }

    private BillBatchVO prepare(BillBatchUploadVO batch, BillBatchApplyBO.Item... rows) {
        return prepare(batch.getBatchId(), batch.getVersion(), rows);
    }

    private BillBatchVO prepare(BillBatchVO batch, BillBatchApplyBO.Item... rows) {
        return prepare(batch.getId(), batch.getVersion(), rows);
    }

    private BillBatchVO prepare(Long batchId, Integer expectedVersion, BillBatchApplyBO.Item... rows) {
        BillBatchPrepareBO bo = new BillBatchPrepareBO();
        bo.setBatchId(batchId);
        bo.setExpectedVersion(expectedVersion);
        List<BillBatchPrepareBO.Mapping> mappings = new ArrayList<>();
        for (BillBatchApplyBO.Item row : rows) {
            BillBatchPrepareBO.Mapping mapping = new BillBatchPrepareBO.Mapping();
            mapping.setRowNo(row.getRowNo());
            mapping.setCategoryId(row.getCategoryId());
            mapping.setWalletId(row.getWalletId());
            mappings.add(mapping);
        }
        bo.setMappings(mappings);
        return billBatchService.prepare(bo);
    }

    private String detailRow(String type, String direction, String amount, String status, String txn, String remark) {
        return "2026-09-01 10:00:00," + type + ",甲,acc,说明," + direction + "," + amount
                + ",余额," + status + "," + txn + ",M1," + remark + ",";
    }

    private BillBatchUploadVO uploadDetail(String... rows) {
        LoginUserContext.set(new LoginUserContext.LoginUser(userId, "it_apply_user"));
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 23; i++) {
            sb.append("说明\n");
        }
        sb.append("交易时间,交易分类,交易对方,对方账号,商品说明,收/支,金额,收/付款方式,交易状态,交易订单号,商家订单号,备注,\n");
        for (String row : rows) {
            sb.append(row).append('\n');
        }
        return billBatchService.upload(sb.toString().getBytes(GB18030), "apply-it.csv", ledgerId,
                "支付宝-精确选集测试", null);
    }

    private String flowRow(String type, String direction, String amount, String status, String fund,
                           String remark, String txn) {
        return txn + ",M1,2026-09-02 10:00:00,,,支付宝网站," + type + ",平台,商品," + amount + ","
                + direction + "," + status + ",0.00,0.00," + remark + "," + fund;
    }

    private BillBatchUploadVO uploadFlow(String... rows) {
        LoginUserContext.set(new LoginUserContext.LoginUser(userId, "it_apply_user"));
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 23; i++) {
            sb.append("说明\n");
        }
        sb.append("交易号,商家订单号,交易创建时间,付款时间,最近修改时间,交易来源地,类型,交易对方,商品名称,")
                .append("金额（元）,收/支,交易状态,服务费（元）,成功退款（元）,备注,资金状态\n");
        for (String row : rows) {
            sb.append(row).append('\n');
        }
        return billBatchService.upload(sb.toString().getBytes(GB18030), "apply-it-flow.csv", ledgerId,
                "支付宝-流水测试", null);
    }
}
