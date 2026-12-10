package com.bitledger.service;

import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.pojo.bo.BillBatchConfirmBO;
import com.bitledger.pojo.bo.BillBatchPrepareBO;
import com.bitledger.pojo.vo.BillBatchUploadVO;
import com.bitledger.pojo.vo.BillBatchVO;
import com.bitledger.service.impl.McpBillCommitService;
import com.bitledger.utils.ServiceException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 真实 MySQL（3317 独立 datadir / bitledger_batch_it）验证 MCP 自主导入金融写准入：
 * 已有草稿可提交、撤销先完成不准入、撤销等待已准入事务、版本/hash 失配、跨 owner/未授权账本拒绝、
 * 同批重试同回执不重复入账、整批失败回滚（含钱包余额）。
 */
@SpringBootTest(classes = com.bitledger.Application.class, webEnvironment = SpringBootTest.WebEnvironment.MOCK,
        properties = "spring.autoconfigure.exclude=com.github.xiaoymin.knife4j.spring.configuration.Knife4jAutoConfiguration")
@ActiveProfiles("test")
class McpBillCommitMysqlIT {

    private static final Charset GB18030 = Charset.forName("GB18030");

    @Autowired
    private BillBatchService billBatchService;

    @Autowired
    private McpBillCommitService mcpBillCommitService;

    @Autowired
    private McpTokenService mcpTokenService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DataSource dataSource;

    private Long userId;
    private Long ledgerId;
    private Long walletId;
    private Long expenseCategoryId;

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
                "it_mcp_user", "x", "it", 0, "A");
        userId = jdbcTemplate.queryForObject("SELECT id FROM system_user WHERE username='it_mcp_user'", Long.class);
        jdbcTemplate.update("INSERT INTO ledger(user_id,name,remark,sort,status) VALUES(?,?,?,?,?)",
                userId, "it_mcp_ledger", "", 0, 0);
        ledgerId = jdbcTemplate.queryForObject("SELECT id FROM ledger WHERE user_id=? AND name='it_mcp_ledger'",
                Long.class, userId);
        jdbcTemplate.update("INSERT INTO wallet(ledger_id,name,balance,currency,type,`group`,status) VALUES(?,?,?,?,?,?,?)",
                ledgerId, "it_mcp_wallet", new BigDecimal("1000.00"), "CNY", 12, 1, 0);
        walletId = jdbcTemplate.queryForObject("SELECT id FROM wallet WHERE ledger_id=? AND name='it_mcp_wallet'",
                Long.class, ledgerId);
        jdbcTemplate.update("INSERT INTO category(ledger_id,parent_id,name,type,status) VALUES(?,?,?,?,?)",
                0L, 0L, "it_mcp_expense", 1, 0);
        expenseCategoryId = jdbcTemplate.queryForObject("SELECT id FROM category WHERE name='it_mcp_expense'", Long.class);
        LoginUserContext.set(new LoginUserContext.LoginUser(userId, "it_mcp_user"));
    }

    @AfterEach
    void tearDown() {
        LoginUserContext.clear();
    }

    @Test
    void writeScopeTokenCannotCommitLegacyBatch() {
        BillBatchVO prepared = createPreparedBatch("6.66", "TXN-MCP-WRITE-1");
        Long tokenId = insertToken(userId, "[" + ledgerId + "]", McpAuthResult.SCOPE_WRITE);
        // 新 write 档不授予旧整批提交
        assertEquals(ErrorCodeConstants.MCP_SCOPE_FORBIDDEN.getCode(),
                assertThrows(ServiceException.class,
                        () -> mcpBillCommitService.commit(tokenId, confirmBO(prepared))).getCode());
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));
        assertEquals(new BigDecimal("1000.00"), walletBalance());
    }

    @Test
    void commitsExistingDraftCreatedBeforeTokenAndRetryReusesReceipt() {
        BillBatchVO prepared = createPreparedBatch("12.34", "TXN-MCP-EXIST-1");
        // 草稿先于 Token 创建：新角色必须能提交授权前已有草稿（无 createdTime 截断）
        Long tokenId = insertToken(userId, "[" + ledgerId + "]", McpAuthResult.SCOPE_BILL_IMPORT);

        BillBatchVO submitted = mcpBillCommitService.commit(tokenId, confirmBO(prepared));
        assertEquals(1, submitted.getStatus());
        assertNotNull(submitted.getReceipt());
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));
        assertEquals(new BigDecimal("987.66"), walletBalance());

        // 断线重试同 batch：返回同一稳定回执，不重复入账
        BillBatchVO retry = mcpBillCommitService.commit(tokenId, confirmBO(prepared));
        assertEquals(submitted.getReceipt(), retry.getReceipt());
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));
        assertEquals(new BigDecimal("987.66"), walletBalance());
    }

    @Test
    void revokedFirstCannotBeAdmitted() {
        BillBatchVO prepared = createPreparedBatch("8.00", "TXN-MCP-REVOKE-1");
        Long tokenId = insertToken(userId, "[" + ledgerId + "]", McpAuthResult.SCOPE_BILL_IMPORT);
        mcpTokenService.revokeToken(tokenId);

        ServiceException ex = assertThrows(ServiceException.class,
                () -> mcpBillCommitService.commit(tokenId, confirmBO(prepared)));
        assertEquals(ErrorCodeConstants.MCP_TOKEN_INVALID.getCode(), ex.getCode());
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));
        assertEquals(new BigDecimal("1000.00"), walletBalance());
    }

    @Test
    void staleVersionOrHashIsRejected() {
        BillBatchVO prepared = createPreparedBatch("9.00", "TXN-MCP-STALE-1");
        Long tokenId = insertToken(userId, "[" + ledgerId + "]", McpAuthResult.SCOPE_BILL_IMPORT);

        BillBatchConfirmBO wrongVersion = confirmBO(prepared);
        wrongVersion.setExpectedVersion(prepared.getVersion() + 5);
        assertEquals(ErrorCodeConstants.BILL_BATCH_VERSION_STALE.getCode(), assertThrows(ServiceException.class,
                () -> mcpBillCommitService.commit(tokenId, wrongVersion)).getCode());

        BillBatchConfirmBO wrongHash = confirmBO(prepared);
        wrongHash.setContentHash("0".repeat(64));
        assertEquals(ErrorCodeConstants.BILL_BATCH_CONFIRM_HASH_STALE.getCode(), assertThrows(ServiceException.class,
                () -> mcpBillCommitService.commit(tokenId, wrongHash)).getCode());

        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));
        assertEquals(new BigDecimal("1000.00"), walletBalance());
    }

    @Test
    void crossOwnerAndUnauthorizedLedgerRejected() {
        BillBatchVO prepared = createPreparedBatch("7.00", "TXN-MCP-TENANT-1");
        jdbcTemplate.update("INSERT INTO system_user(username,password,nickname,status,theme) VALUES(?,?,?,?,?)",
                "it_mcp_other", "x", "other", 0, "A");
        Long otherUserId = jdbcTemplate.queryForObject(
                "SELECT id FROM system_user WHERE username='it_mcp_other'", Long.class);

        Long otherToken = insertToken(otherUserId, "[" + ledgerId + "]", McpAuthResult.SCOPE_BILL_IMPORT);
        assertEquals(ErrorCodeConstants.BILL_BATCH_NOT_EXISTS.getCode(), assertThrows(ServiceException.class,
                () -> mcpBillCommitService.commit(otherToken, confirmBO(prepared))).getCode());

        Long wrongLedgerToken = insertToken(userId, "[999999]", McpAuthResult.SCOPE_BILL_IMPORT);
        assertEquals(ErrorCodeConstants.MCP_LEDGER_FORBIDDEN.getCode(), assertThrows(ServiceException.class,
                () -> mcpBillCommitService.commit(wrongLedgerToken, confirmBO(prepared))).getCode());

        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));
        assertEquals(new BigDecimal("1000.00"), walletBalance());
    }

    @Test
    void admittedCommitHoldsTokenLockSoRevokeWaits() throws Exception {
        BillBatchVO prepared = createPreparedBatch("30.00", "TXN-MCP-RACE-1");
        Long tokenId = insertToken(userId, "[" + ledgerId + "]", McpAuthResult.SCOPE_BILL_IMPORT);

        // 用独立连接持有批次行锁：commit 会先拿 Token 行锁，再阻塞在批次行锁（即已准入）
        Connection hold = dataSource.getConnection();
        hold.setAutoCommit(false);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch started = new CountDownLatch(1);
        try {
            try (PreparedStatement ps = hold.prepareStatement("SELECT id FROM bill_batch WHERE id = ? FOR UPDATE")) {
                ps.setLong(1, prepared.getId());
                ps.executeQuery().close();
            }
            Future<BillBatchVO> commitFuture = pool.submit(() -> {
                LoginUserContext.set(new LoginUserContext.LoginUser(userId, "it_mcp_user"));
                try {
                    started.countDown();
                    return mcpBillCommitService.commit(tokenId, confirmBO(prepared));
                } finally {
                    LoginUserContext.clear();
                }
            });
            started.await();
            Thread.sleep(500);
            Future<Integer> revokeFuture = pool.submit(() -> {
                LoginUserContext.set(new LoginUserContext.LoginUser(userId, "it_mcp_user"));
                try {
                    mcpTokenService.revokeToken(tokenId);
                    return 1;
                } finally {
                    LoginUserContext.clear();
                }
            });
            Thread.sleep(500);
            // commit 已持有 Token 行锁（阻塞在批次锁）；撤销必须等待，而不是抢先让提交失败
            assertTrue(!commitFuture.isDone(), "commit 应阻塞在批次行锁（已准入）");
            assertTrue(!revokeFuture.isDone(), "撤销必须等待已准入事务释放 Token 行锁");

            hold.commit();

            BillBatchVO submitted = commitFuture.get();
            assertEquals(1, submitted.getStatus());
            assertEquals(1, revokeFuture.get());
            // 已提交结果不被随后撤销追溯取消：账单和余额保留，Token 最终为撤销
            assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));
            assertEquals(new BigDecimal("970.00"), walletBalance());
            assertEquals(1, jdbcTemplate.queryForObject(
                    "SELECT status FROM system_mcp_token WHERE id=?", Integer.class, tokenId));

            // 已撤销 Token 不得再次准入
            assertEquals(ErrorCodeConstants.MCP_TOKEN_INVALID.getCode(), assertThrows(ServiceException.class,
                    () -> mcpBillCommitService.commit(tokenId, confirmBO(prepared))).getCode());
            assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));
        } finally {
            try {
                hold.close();
            } catch (Exception ignored) {
                // ignore
            }
            pool.shutdownNow();
        }
    }

    @Test
    void duplicateSourceIsBlockedBeforeMcpCommit() {
        BillBatchVO first = createPreparedBatch("10.00", "TXN-MCP-DUP-1");
        Long tokenId = insertToken(userId, "[" + ledgerId + "]", McpAuthResult.SCOPE_BILL_IMPORT);
        mcpBillCommitService.commit(tokenId, confirmBO(first));
        assertEquals(new BigDecimal("990.00"), walletBalance());

        // 第二批含已提交来源：上传时已标待核，prepare 不再允许把它当 ready 行，整批未写。
        ServiceException ex = assertThrows(ServiceException.class, () -> createPreparedBatchMulti(
                new String[]{"20.00", "10.00"}, new String[]{"TXN-MCP-NEW-2", "TXN-MCP-DUP-1"}));
        assertEquals(ErrorCodeConstants.BILL_BATCH_ROW_INVALID.getCode(), ex.getCode());

        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));
        assertEquals(new BigDecimal("990.00"), walletBalance());
    }

    private BigDecimal walletBalance() {
        return jdbcTemplate.queryForObject("SELECT balance FROM wallet WHERE id=?", BigDecimal.class, walletId);
    }

    private BillBatchConfirmBO confirmBO(BillBatchVO prepared) {
        BillBatchConfirmBO bo = new BillBatchConfirmBO();
        bo.setBatchId(prepared.getId());
        bo.setExpectedVersion(prepared.getVersion());
        bo.setContentHash(prepared.getContentHash());
        return bo;
    }

    private Long insertToken(Long tokenUserId, String ledgerIdsJson, String scope) {
        String hash = cn.hutool.crypto.digest.DigestUtil.sha256Hex(
                "mcp-it-" + System.nanoTime() + "-" + tokenUserId + "-" + ledgerIdsJson + "-" + scope);
        jdbcTemplate.update("INSERT INTO system_mcp_token(user_id,name,token_hash,token_prefix,ledger_ids,scope,"
                        + "expires_time,status) VALUES(?,?,?,?,?,?,DATE_ADD(NOW(), INTERVAL 30 DAY),0)",
                tokenUserId, "it_mcp_token", hash, "bmcp_test", ledgerIdsJson, scope);
        return jdbcTemplate.queryForObject(
                "SELECT id FROM system_mcp_token WHERE token_hash=?", Long.class, hash);
    }

    private BillBatchVO createPreparedBatch(String amount, String txn) {
        return createPreparedBatchMulti(new String[]{amount}, new String[]{txn});
    }

    private BillBatchVO createPreparedBatchMulti(String[] amounts, String[] txns) {
        LoginUserContext.set(new LoginUserContext.LoginUser(userId, "it_mcp_user"));
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 23; i++) {
            sb.append("说明\n");
        }
        sb.append("交易时间,交易分类,交易对方,对方账号,商品说明,收/支,金额,收/付款方式,交易状态,交易订单号,商家订单号,备注,\n");
        for (int i = 0; i < txns.length; i++) {
            sb.append("2026-09-0").append(i + 1).append(" 10:00:00,餐饮美食,甲,acc,说明,支出,")
                    .append(amounts[i]).append(",余额,交易成功,").append(txns[i]).append(",M").append(i).append(",备注,\n");
        }
        BillBatchUploadVO up = billBatchService.upload(sb.toString().getBytes(GB18030), "it.csv", ledgerId,
                "支付宝-测试账户", null);
        BillBatchPrepareBO prepare = new BillBatchPrepareBO();
        prepare.setBatchId(up.getBatchId());
        prepare.setExpectedVersion(up.getVersion());
        prepare.setRequestKey("prep-" + txns[0]);
        List<BillBatchPrepareBO.Mapping> mappings = new java.util.ArrayList<>();
        for (int i = 0; i < txns.length; i++) {
            BillBatchPrepareBO.Mapping mapping = new BillBatchPrepareBO.Mapping();
            mapping.setRowNo(i + 1);
            mapping.setCategoryId(expenseCategoryId);
            mapping.setWalletId(walletId);
            mappings.add(mapping);
        }
        prepare.setMappings(mappings);
        return billBatchService.prepare(prepare);
    }
}
