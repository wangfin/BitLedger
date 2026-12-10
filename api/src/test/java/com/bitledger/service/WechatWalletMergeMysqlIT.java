package com.bitledger.service;

import com.bitledger.config.WechatWalletMergeProperties;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.pojo.bo.BillBO;
import com.bitledger.pojo.bo.RecurringRuleBO;
import com.bitledger.pojo.bo.WalletBO;
import com.bitledger.pojo.vo.BillImportPreviewVO;
import com.bitledger.pojo.vo.WechatWalletMergePreviewVO;
import com.bitledger.utils.ServiceException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.io.ByteArrayOutputStream;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 真实 MySQL（127.0.0.1:3317 / bitledger_batch_it 独立 datadir）验证微信钱包一次性合并迁移：
 * 预览摘要绑定、四账本同事务、历史自划转保留、余额只归并、影响行数核对、重复/并发执行、
 * 预览漂移回滚、跨账本/自循环中止，以及 Excel 旧/新名双指纹去重、归档钱包管理与其它停用钱包回归。
 */
@SpringBootTest(classes = com.bitledger.Application.class, webEnvironment = SpringBootTest.WebEnvironment.MOCK,
        properties = "spring.autoconfigure.exclude=com.github.xiaoymin.knife4j.spring.configuration.Knife4jAutoConfiguration")
@ActiveProfiles("test")
class WechatWalletMergeMysqlIT {

    private static final long USER_ID = 1L;

    private static final long LEDGER_DAILY = 2092527586858618882L;
    private static final long WALLET_DAILY_OLD = 2092527587194163240L;
    private static final long WALLET_DAILY_TARGET = 2092527587194163241L;
    private static final long WALLET_DAILY_BANK = 2092527587194163242L;
    private static final long WALLET_DAILY_DEBT = 2092527587194163243L;
    private static final long WALLET_DAILY_UNRELATED = 2092527587194163244L;

    private static final long LEDGER_TRAVEL = 2092527586858618885L;
    private static final long WALLET_TRAVEL_OLD = 2092527587194163225L;
    private static final long WALLET_TRAVEL_TARGET = 2092527587194163226L;

    private static final long LEDGER_CARAVAN = 2092527586858618883L;
    private static final long WALLET_CARAVAN = 2092527587194163207L;

    private static final long LEDGER_INVEST = 2092527586858618884L;
    private static final long WALLET_INVEST = 2092527587194163217L;

    @Autowired
    private WechatWalletMergeService wechatWalletMergeService;

    @Autowired
    private WechatWalletMergeProperties properties;

    @Autowired
    private BillImportExportService billImportExportService;

    @Autowired
    private BillService billService;

    @Autowired
    private RecurringRuleService recurringRuleService;

    @Autowired
    private WalletService walletService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void setUp() {
        jdbcTemplate.update("DELETE FROM bill_batch_row");
        jdbcTemplate.update("DELETE FROM bill_batch");
        jdbcTemplate.update("DELETE FROM bill_tag");
        jdbcTemplate.update("DELETE FROM bill_attachment");
        jdbcTemplate.update("DELETE FROM bill");
        jdbcTemplate.update("DELETE FROM recurring_rule");
        jdbcTemplate.update("DELETE FROM wallet");
        jdbcTemplate.update("DELETE FROM category");
        jdbcTemplate.update("DELETE FROM ledger");
        jdbcTemplate.update("DELETE FROM system_user");

        jdbcTemplate.update("INSERT INTO system_user(id, username, password, nickname, status, theme) VALUES(?,?,?,?,?,?)",
                USER_ID, "it_wallet_merge", "x", "it", 0, "A");
        insertLedger(LEDGER_DAILY, "it_daily");
        insertLedger(LEDGER_TRAVEL, "it_travel");
        insertLedger(LEDGER_CARAVAN, "it_caravan");
        insertLedger(LEDGER_INVEST, "it_invest");

        insertWallet(WALLET_DAILY_OLD, LEDGER_DAILY, "微信", "100.01", 13, 1, 0);
        insertWallet(WALLET_DAILY_TARGET, LEDGER_DAILY, "微信钱包", "900.02", 13, 1, 0);
        insertWallet(WALLET_DAILY_BANK, LEDGER_DAILY, "银行卡", "0.00", 14, 1, 0);
        insertWallet(WALLET_DAILY_DEBT, LEDGER_DAILY, "应收款", "0.00", 62, 6, 0);
        insertWallet(WALLET_DAILY_UNRELATED, LEDGER_DAILY, "其它微信", "0.00", 14, 1, 0);

        insertWallet(WALLET_TRAVEL_OLD, LEDGER_TRAVEL, "微信", "50.01", 13, 1, 0);
        insertWallet(WALLET_TRAVEL_TARGET, LEDGER_TRAVEL, "微信钱包", "10.02", 13, 1, 0);

        insertWallet(WALLET_CARAVAN, LEDGER_CARAVAN, "微信", "70.01", 13, 1, 0);
        insertWallet(WALLET_INVEST, LEDGER_INVEST, "微信钱包", "30.02", 13, 1, 0);

        // 日常：普通有效/软删、退款、两类转账第三方关联端、旧/目标自划转、债务主钱包
        insertBill(1L, LEDGER_DAILY, WALLET_DAILY_OLD, 0L, 1, "10.00", "legacy-daily-ordinary-1", false);
        insertBill(2L, LEDGER_DAILY, WALLET_DAILY_OLD, 0L, 2, "5.00", "legacy-daily-ordinary-2", true);
        insertBill(3L, LEDGER_DAILY, WALLET_DAILY_OLD, 0L, 7, "3.00", null, false);
        insertBill(4L, LEDGER_DAILY, WALLET_DAILY_OLD, WALLET_DAILY_BANK, 3, "20.00", null, false);
        insertBill(5L, LEDGER_DAILY, WALLET_DAILY_BANK, WALLET_DAILY_OLD, 3, "7.00", null, false);
        insertBill(6L, LEDGER_DAILY, WALLET_DAILY_OLD, WALLET_DAILY_TARGET, 3, "15.00", null, false);
        insertBill(7L, LEDGER_DAILY, WALLET_DAILY_TARGET, WALLET_DAILY_OLD, 3, "15.00", null, false);
        insertBill(8L, LEDGER_DAILY, WALLET_DAILY_OLD, WALLET_DAILY_DEBT, 4, "12.00", null, false);
        insertBill(9L, LEDGER_DAILY, WALLET_DAILY_TARGET, 0L, 1, "1.00", null, false);

        // 旅行：普通有效 + 软删历史
        insertBill(10L, LEDGER_TRAVEL, WALLET_TRAVEL_OLD, 0L, 1, "8.00", "legacy-travel-ordinary-1", false);
        insertBill(11L, LEDGER_TRAVEL, WALLET_TRAVEL_OLD, 0L, 1, "2.00", null, true);

        // 周期规则：日常有效 + 软删，旅行有效；软删规则保持原样
        insertRecurringRule(1L, LEDGER_DAILY, WALLET_DAILY_OLD, 1, false);
        insertRecurringRule(2L, LEDGER_DAILY, WALLET_DAILY_OLD, 1, true);
        insertRecurringRule(3L, LEDGER_TRAVEL, WALLET_TRAVEL_OLD, 1, false);

        // 活草稿（未提交）与已提交草稿：只列出，不静默改写
        insertBatch(500L, LEDGER_DAILY, 0);
        insertBatchRow(1L, 500L, LEDGER_DAILY, WALLET_DAILY_OLD, 0, false);
        insertBatch(501L, LEDGER_DAILY, 1);
        insertBatchRow(2L, 501L, LEDGER_DAILY, WALLET_DAILY_OLD, 1, false);

        properties.setEnabled(true);
        properties.setExpectedPreviewSha256("");
        LoginUserContext.set(new LoginUserContext.LoginUser(USER_ID, "it_wallet_merge"));
    }

    @AfterEach
    void tearDown() {
        LoginUserContext.clear();
        properties.setEnabled(false);
        properties.setExpectedPreviewSha256("");
    }

    @Test
    void previewBindsScopeAndApplyMergesBalancesAndBillsWithoutTouchingSelfTransfers() {
        WechatWalletMergePreviewVO preview = wechatWalletMergeService.preview();
        assertTrue(preview.isReady(), String.valueOf(preview.getBlockers()));
        assertTrue(preview.getPlanSha256().matches("[0-9a-f]{64}"));

        WechatWalletMergePreviewVO.LedgerPreview daily = preview.getLedgers().get(0);
        assertEquals("MERGE", daily.getAction());
        assertEquals(2, daily.getOrdinaryCount());
        assertEquals(1, daily.getRefundCount());
        assertEquals(1, daily.getTransferMainLinkCount());
        assertEquals(1, daily.getTransferRelatedLinkCount());
        assertEquals(2, daily.getTransferSelfPairCount());
        assertEquals(1, daily.getDebtMainCount());
        assertEquals(1, daily.getRecurringRuleCount());
        assertEquals(1, daily.getLiveDraftCount());
        assertEquals(2, daily.getKeptReferenceCount());
        assertEquals(new BigDecimal("1000.03"), daily.getMergedBalance());
        assertEquals(8, daily.getTotalReferenceCount());

        WechatWalletMergePreviewVO.LedgerPreview travel = preview.getLedgers().get(1);
        assertEquals(2, travel.getOrdinaryCount());
        assertEquals(0, travel.getTransferSelfPairCount());
        assertEquals(1, travel.getRecurringRuleCount());

        assertEquals("RENAME", preview.getLedgers().get(2).getAction());
        assertEquals("VERIFY", preview.getLedgers().get(3).getAction());

        properties.setExpectedPreviewSha256(preview.getPlanSha256());
        wechatWalletMergeService.apply(preview.getPlanSha256());

        // 日常：旧钱包归零停用，目标余额 = 900 + 100；引用旧钱包只剩两笔历史自划转
        assertWallet(WALLET_DAILY_OLD, "0.00", 1, "微信");
        assertWallet(WALLET_DAILY_TARGET, "1000.03", 0, "微信钱包");
        assertEquals(2, countReferences(WALLET_DAILY_OLD));

        assertEquals(WALLET_DAILY_TARGET, billWallet(1L));
        assertEquals("legacy-daily-ordinary-1", billUniqueKey(1L));
        assertEquals(WALLET_DAILY_TARGET, billWallet(2L));
        assertTrue(billDeleted(2L));
        assertEquals(WALLET_DAILY_TARGET, billWallet(3L));
        assertEquals(WALLET_DAILY_TARGET, billWallet(4L));
        assertEquals(WALLET_DAILY_BANK, billFromWallet(4L));
        assertEquals(WALLET_DAILY_BANK, billWallet(5L));
        assertEquals(WALLET_DAILY_TARGET, billFromWallet(5L));
        assertEquals(WALLET_DAILY_OLD, billWallet(6L));
        assertEquals(WALLET_DAILY_TARGET, billFromWallet(6L));
        assertEquals(WALLET_DAILY_TARGET, billWallet(7L));
        assertEquals(WALLET_DAILY_OLD, billFromWallet(7L));
        assertEquals(WALLET_DAILY_TARGET, billWallet(8L));
        assertEquals(WALLET_DAILY_DEBT, billFromWallet(8L));
        assertEquals(WALLET_DAILY_TARGET, billWallet(9L));

        assertEquals(WALLET_DAILY_TARGET, jdbcTemplate.queryForObject(
                "SELECT wallet_id FROM recurring_rule WHERE id=1", Long.class));
        assertEquals(WALLET_DAILY_OLD, jdbcTemplate.queryForObject(
                "SELECT wallet_id FROM recurring_rule WHERE id=2", Long.class));
        assertEquals(WALLET_TRAVEL_TARGET, jdbcTemplate.queryForObject(
                "SELECT wallet_id FROM recurring_rule WHERE id=3", Long.class));

        // 活草稿仍保留旧映射（只列出，提交时按既有入口重新选择）
        assertEquals(WALLET_DAILY_OLD, jdbcTemplate.queryForObject(
                "SELECT wallet_id FROM bill_batch_row WHERE id=1", Long.class));

        // 旅行：余额归并，软删账单也迁移且保持软删
        assertWallet(WALLET_TRAVEL_OLD, "0.00", 1, "微信");
        assertWallet(WALLET_TRAVEL_TARGET, "60.03", 0, "微信钱包");
        assertEquals(0, countReferences(WALLET_TRAVEL_OLD));
        assertEquals(WALLET_TRAVEL_TARGET, billWallet(10L));
        assertEquals(WALLET_TRAVEL_TARGET, billWallet(11L));
        assertTrue(billDeleted(11L));

        // 房车：只改名，ID/余额/状态不变；投资：不动
        assertWallet(WALLET_CARAVAN, "70.01", 0, "微信钱包");
        assertWallet(WALLET_INVEST, "30.02", 0, "微信钱包");
    }

    @Test
    void applyRequiresMatchingPreviewAndDoesNotWriteWhenStateDrifts() {
        WechatWalletMergePreviewVO preview = wechatWalletMergeService.preview();
        properties.setExpectedPreviewSha256(preview.getPlanSha256());

        // 预览后新增一笔旧钱包支出，库状态漂移，执行必须整次中止且不写
        insertBill(99L, LEDGER_DAILY, WALLET_DAILY_OLD, 0L, 1, "1.00", null, false);

        ServiceException ex = assertThrows(ServiceException.class,
                () -> wechatWalletMergeService.apply(preview.getPlanSha256()));
        assertEquals(ErrorCodeConstants.WALLET_MERGE_PREVIEW_MISMATCH.getCode(), ex.getCode());

        assertWallet(WALLET_DAILY_OLD, "100.01", 0, "微信");
        assertWallet(WALLET_DAILY_TARGET, "900.02", 0, "微信钱包");
        assertEquals(WALLET_DAILY_OLD, billWallet(1L));
        assertEquals((Integer) 0, jdbcTemplate.queryForObject(
                "SELECT status FROM wallet WHERE id=?", Integer.class, WALLET_DAILY_OLD));
        assertEquals(WALLET_CARAVAN, jdbcTemplate.queryForObject(
                "SELECT id FROM wallet WHERE id=? AND name='微信'", Long.class, WALLET_CARAVAN));
    }

    @Test
    void duplicateApplyAfterSuccessIsRejectedWithoutDoubleMovingBalance() {
        WechatWalletMergePreviewVO preview = wechatWalletMergeService.preview();
        properties.setExpectedPreviewSha256(preview.getPlanSha256());
        wechatWalletMergeService.apply(preview.getPlanSha256());

        ServiceException ex = assertThrows(ServiceException.class,
                () -> wechatWalletMergeService.apply(preview.getPlanSha256()));
        assertEquals(ErrorCodeConstants.WALLET_MERGE_PREVIEW_MISMATCH.getCode(), ex.getCode());
        assertWallet(WALLET_DAILY_TARGET, "1000.03", 0, "微信钱包");
        assertWallet(WALLET_DAILY_OLD, "0.00", 1, "微信");
    }

    @Test
    void concurrentApplyMovesBalanceExactlyOnce() throws Exception {
        WechatWalletMergePreviewVO preview = wechatWalletMergeService.preview();
        properties.setExpectedPreviewSha256(preview.getPlanSha256());

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Boolean>> futures = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                futures.add(pool.submit(() -> {
                    LoginUserContext.set(new LoginUserContext.LoginUser(USER_ID, "it_wallet_merge"));
                    try {
                        start.await(5, TimeUnit.SECONDS);
                        wechatWalletMergeService.apply(preview.getPlanSha256());
                        return true;
                    } catch (ServiceException e) {
                        return false;
                    } finally {
                        LoginUserContext.clear();
                    }
                }));
            }
            start.countDown();
            int success = 0;
            for (Future<Boolean> future : futures) {
                if (future.get(30, TimeUnit.SECONDS)) {
                    success++;
                }
            }
            assertEquals(1, success, "exactly one concurrent apply may commit");
        } finally {
            pool.shutdownNow();
        }
        assertWallet(WALLET_DAILY_TARGET, "1000.03", 0, "微信钱包");
        assertWallet(WALLET_DAILY_OLD, "0.00", 1, "微信");
        assertEquals(2, countReferences(WALLET_DAILY_OLD));
    }

    @Test
    void selfLoopAndCrossLedgerReferencesAbortWithoutWrites() {
        // 借还/转账自循环
        insertBill(90L, LEDGER_DAILY, WALLET_DAILY_OLD, WALLET_DAILY_OLD, 3, "1.00", null, false);
        // 跨账本引用（旅行账本的账单引用日常旧钱包）
        insertBill(91L, LEDGER_TRAVEL, WALLET_DAILY_OLD, 0L, 1, "1.00", null, false);

        WechatWalletMergePreviewVO preview = wechatWalletMergeService.preview();
        assertFalse(preview.isReady());
        assertFalse(preview.getLedgers().get(0).isJournalSafe());
        assertEquals("MERGE", preview.getLedgers().get(0).getAction());

        properties.setExpectedPreviewSha256(preview.getPlanSha256());
        ServiceException ex = assertThrows(ServiceException.class,
                () -> wechatWalletMergeService.apply(preview.getPlanSha256()));
        assertEquals(ErrorCodeConstants.WALLET_MERGE_JOURNAL_INVALID.getCode(), ex.getCode());

        assertWallet(WALLET_DAILY_OLD, "100.01", 0, "微信");
        assertWallet(WALLET_DAILY_TARGET, "900.02", 0, "微信钱包");
        assertEquals(WALLET_DAILY_OLD, billWallet(1L));
        assertEquals(WALLET_CARAVAN, jdbcTemplate.queryForObject(
                "SELECT id FROM wallet WHERE id=? AND name='微信'", Long.class, WALLET_CARAVAN));
    }

    @Test
    void excelPreMergeSameContentInOldAndTargetAreDistinct() throws Exception {
        // 迁移前两个钱包都启用：同时间/金额/备注但钱包不同，应各记一笔，不能误去重
        byte[] split = importXlsx("it-premerge-same", "10.00", "微信", "微信钱包");
        BillImportPreviewVO preview = billImportExportService.previewImport(split, "it.xlsx", LEDGER_DAILY);
        assertEquals(2, preview.getValidRows());
        assertEquals(0, preview.getSkipRows());

        var result = billImportExportService.importBills(split, "it.xlsx", LEDGER_DAILY);
        assertEquals(2, result.getSuccess());
        assertEquals(0, result.getSkipped());

        List<Long> wallets = jdbcTemplate.queryForList(
                "SELECT wallet_id FROM bill WHERE remark='it-premerge-same' ORDER BY id", Long.class);
        assertEquals(2, wallets.size());
        assertTrue(wallets.contains(WALLET_DAILY_OLD));
        assertTrue(wallets.contains(WALLET_DAILY_TARGET));
        assertWallet(WALLET_DAILY_OLD, "90.01", 0, "微信");
        assertWallet(WALLET_DAILY_TARGET, "890.02", 0, "微信钱包");
    }

    @Test
    void preMigrationOldWalletKeepsBaselineBehavior() {
        // 迁移未执行时旧钱包仍启用：不得被归档守卫锁住，所有入口按原基线
        Long categoryId = insertExpenseCategory();

        WalletBO duplicateAlias = walletBO(null, LEDGER_DAILY, "微信", "0.00", 13, 0);
        assertEquals(ErrorCodeConstants.WALLET_NAME_EXISTS.getCode(),
                assertThrows(ServiceException.class, () -> walletService.createWallet(duplicateAlias)).getCode());

        BillBO manual = new BillBO();
        manual.setLedgerId(LEDGER_DAILY);
        manual.setWalletId(WALLET_DAILY_OLD);
        manual.setCategoryId(categoryId);
        manual.setType(1);
        manual.setAmount(new BigDecimal("1.00"));
        manual.setBillTime(LocalDateTime.of(2026, 9, 3, 10, 0));
        assertTrue(billService.createBill(manual) > 0);

        RecurringRuleBO recurring = new RecurringRuleBO();
        recurring.setLedgerId(LEDGER_DAILY);
        recurring.setWalletId(WALLET_DAILY_OLD);
        recurring.setCategoryId(categoryId);
        recurring.setType(1);
        recurring.setAmount(new BigDecimal("1.00"));
        recurring.setPeriodType(1);
        recurring.setDayOfMonth(1);
        assertTrue(recurringRuleService.createRecurringRule(recurring) > 0);

        walletService.updateWallet(walletBO(WALLET_DAILY_OLD, LEDGER_DAILY, "微信-迁移前", "100.01", 13, 0));
        assertEquals("微信-迁移前", walletService.getWallet(WALLET_DAILY_OLD).getName());
    }

    @Test
    void archivedWalletBlocksWritesAndManagementButRemainsReadable() {
        WechatWalletMergePreviewVO preview = wechatWalletMergeService.preview();
        properties.setExpectedPreviewSha256(preview.getPlanSha256());
        wechatWalletMergeService.apply(preview.getPlanSha256());
        Long categoryId = insertExpenseCategory();

        BillBO manual = new BillBO();
        manual.setLedgerId(LEDGER_DAILY);
        manual.setWalletId(WALLET_DAILY_OLD);
        manual.setCategoryId(categoryId);
        manual.setType(1);
        manual.setAmount(new BigDecimal("1.00"));
        manual.setBillTime(LocalDateTime.of(2026, 9, 3, 10, 0));
        assertArchived(() -> billService.createBill(manual));

        RecurringRuleBO recurring = new RecurringRuleBO();
        recurring.setLedgerId(LEDGER_DAILY);
        recurring.setWalletId(WALLET_DAILY_OLD);
        recurring.setCategoryId(categoryId);
        recurring.setType(1);
        recurring.setAmount(new BigDecimal("1.00"));
        recurring.setPeriodType(1);
        recurring.setDayOfMonth(1);
        assertArchived(() -> recurringRuleService.createRecurringRule(recurring));

        // 历史自划转只读保留：删除会回滚余额到已归档钱包，必须拒绝
        assertArchived(() -> billService.deleteBill(6L));
        assertEquals(WALLET_DAILY_OLD, billWallet(6L));

        // 归档钱包管理：禁止改名/改状态/改余额，禁止删除；只读仍可查
        WalletBO oldUpdate = walletBO(WALLET_DAILY_OLD, LEDGER_DAILY, "微信", "0.00", 13, 0);
        assertArchived(() -> walletService.updateWallet(oldUpdate));
        assertArchived(() -> walletService.deleteWallet(WALLET_DAILY_OLD));
        assertArchived(() -> walletService.createWallet(
                walletBO(null, LEDGER_DAILY, "微信", "0.00", 13, 0)));
        assertWallet(WALLET_DAILY_OLD, "0.00", 1, "微信");

        // 只读与其它钱包正常更新保持原基线
        assertEquals("微信", walletService.getWallet(WALLET_DAILY_OLD).getName());
        assertEquals(WALLET_DAILY_TARGET, billService.getBill(1L).getWalletId());
        WalletBO bankUpdate = walletBO(WALLET_DAILY_BANK, LEDGER_DAILY, "银行卡-改名", "0.00", 14, 0);
        walletService.updateWallet(bankUpdate);
        assertEquals("银行卡-改名", walletService.getWallet(WALLET_DAILY_BANK).getName());
        assertEquals(2, countReferences(WALLET_DAILY_OLD));
    }

    @Test
    void archivedSelfTransferCannotBeUpdatedDeletedOrBalanceReturn() {
        WechatWalletMergePreviewVO preview = wechatWalletMergeService.preview();
        properties.setExpectedPreviewSha256(preview.getPlanSha256());
        wechatWalletMergeService.apply(preview.getPlanSha256());
        Long categoryId = insertExpenseCategory();

        // 换端点：原 old→target 自划转改为 target→bank
        BillBO endpointChange = new BillBO();
        endpointChange.setId(6L);
        endpointChange.setLedgerId(LEDGER_DAILY);
        endpointChange.setWalletId(WALLET_DAILY_TARGET);
        endpointChange.setFromWalletId(WALLET_DAILY_BANK);
        endpointChange.setType(3);
        endpointChange.setAmount(new BigDecimal("15.00"));
        endpointChange.setBillTime(LocalDateTime.of(2026, 9, 1, 10, 0));
        assertArchived(() -> billService.updateBill(endpointChange));

        // 保留端点、仅改类别/备注也不得修改
        BillBO categoryChange = new BillBO();
        categoryChange.setId(6L);
        categoryChange.setLedgerId(LEDGER_DAILY);
        categoryChange.setWalletId(WALLET_DAILY_OLD);
        categoryChange.setFromWalletId(WALLET_DAILY_TARGET);
        categoryChange.setCategoryId(categoryId);
        categoryChange.setType(3);
        categoryChange.setAmount(new BigDecimal("15.00"));
        categoryChange.setBillTime(LocalDateTime.of(2026, 9, 1, 10, 0));
        categoryChange.setRemark("changed");
        assertArchived(() -> billService.updateBill(categoryChange));

        // 另一端为归档旧钱包的 target→old 自划转同样不可改
        BillBO reverseChange = new BillBO();
        reverseChange.setId(7L);
        reverseChange.setLedgerId(LEDGER_DAILY);
        reverseChange.setWalletId(WALLET_DAILY_BANK);
        reverseChange.setFromWalletId(WALLET_DAILY_TARGET);
        reverseChange.setType(3);
        reverseChange.setAmount(new BigDecimal("15.00"));
        reverseChange.setBillTime(LocalDateTime.of(2026, 9, 1, 10, 0));
        assertArchived(() -> billService.updateBill(reverseChange));

        // 软删前拒绝，余额不回流
        assertArchived(() -> billService.deleteBill(6L));
        assertEquals(WALLET_DAILY_OLD, billWallet(6L));
        assertEquals(WALLET_DAILY_TARGET, billFromWallet(6L));
        assertEquals("", billRemark(6L));
        assertWallet(WALLET_DAILY_OLD, "0.00", 1, "微信");
        assertWallet(WALLET_DAILY_TARGET, "1000.03", 0, "微信钱包");
    }

    @Test
    void otherDisabledWalletKeepsBaselineBehavior() throws Exception {
        WechatWalletMergePreviewVO preview = wechatWalletMergeService.preview();
        properties.setExpectedPreviewSha256(preview.getPlanSha256());
        wechatWalletMergeService.apply(preview.getPlanSha256());
        Long categoryId = insertExpenseCategory();

        long otherDisabled = 2092527587194163245L;
        long otherDisabledNoBills = 2092527587194163246L;
        insertWallet(otherDisabled, LEDGER_DAILY, "其他停用", "0.00", 14, 1, 1);
        insertWallet(otherDisabledNoBills, LEDGER_DAILY, "其他停用-无账单", "0.00", 14, 1, 1);

        // 其它停用钱包保持原基线：手工账单、周期规则、Excel 仍可按原行为写入
        BillBO manual = new BillBO();
        manual.setLedgerId(LEDGER_DAILY);
        manual.setWalletId(otherDisabled);
        manual.setCategoryId(categoryId);
        manual.setType(1);
        manual.setAmount(new BigDecimal("1.00"));
        manual.setBillTime(LocalDateTime.of(2026, 9, 3, 10, 0));
        assertTrue(billService.createBill(manual) > 0);

        RecurringRuleBO recurring = new RecurringRuleBO();
        recurring.setLedgerId(LEDGER_DAILY);
        recurring.setWalletId(otherDisabled);
        recurring.setCategoryId(categoryId);
        recurring.setType(1);
        recurring.setAmount(new BigDecimal("1.00"));
        recurring.setPeriodType(1);
        recurring.setDayOfMonth(1);
        assertTrue(recurringRuleService.createRecurringRule(recurring) > 0);

        var imported = billImportExportService.importBills(
                importXlsx("it-other-disabled", "10.00", "其他停用"), "it.xlsx", LEDGER_DAILY);
        assertEquals(1, imported.getSuccess());
        assertEquals(otherDisabled, jdbcTemplate.queryForObject(
                "SELECT wallet_id FROM bill WHERE remark='it-other-disabled'", Long.class));

        // 其它停用钱包的改名/删除仍按原基线
        walletService.updateWallet(walletBO(otherDisabled, LEDGER_DAILY, "其他停用-改名", "-11.00", 14, 1));
        assertEquals("其他停用-改名", walletService.getWallet(otherDisabled).getName());
        walletService.deleteWallet(otherDisabledNoBills);
        assertThrows(ServiceException.class, () -> walletService.getWallet(otherDisabledNoBills));
    }

    @Test
    void excelReimportDedupesLegacyAndNewNamesAfterMerge() throws Exception {
        // 迁移前先按旧名导入一笔，形成含旧 wallet id 的历史 key
        byte[] legacyFile = importXlsx("it-import", "10.00", "微信");
        var first = billImportExportService.importBills(legacyFile, "it.xlsx", LEDGER_DAILY);
        assertEquals(1, first.getSuccess());
        Long legacyBillId = jdbcTemplate.queryForObject(
                "SELECT id FROM bill WHERE remark='it-import'", Long.class);
        String legacyKey = billUniqueKey(legacyBillId);
        assertEquals(WALLET_DAILY_OLD, billWallet(legacyBillId));
        assertWallet(WALLET_DAILY_OLD, "90.01", 0, "微信");
        assertWallet(WALLET_DAILY_TARGET, "900.02", 0, "微信钱包");

        WechatWalletMergePreviewVO preview = wechatWalletMergeService.preview();
        properties.setExpectedPreviewSha256(preview.getPlanSha256());
        wechatWalletMergeService.apply(preview.getPlanSha256());
        assertWallet(WALLET_DAILY_OLD, "0.00", 1, "微信");
        assertWallet(WALLET_DAILY_TARGET, "990.03", 0, "微信钱包");

        // 预览与落账一致：旧名、新名都命中旧 key，不产生第二笔
        BillImportPreviewVO previewOld = billImportExportService.previewImport(
                importXlsx("it-import", "10.00", "微信"), "it.xlsx", LEDGER_DAILY);
        assertEquals(0, previewOld.getValidRows());
        assertEquals(1, previewOld.getSkipRows());
        BillImportPreviewVO previewNew = billImportExportService.previewImport(
                importXlsx("it-import", "10.00", "微信钱包"), "it.xlsx", LEDGER_DAILY);
        assertEquals(0, previewNew.getValidRows());
        assertEquals(1, previewNew.getSkipRows());

        var oldReimport = billImportExportService.importBills(
                importXlsx("it-import", "10.00", "微信"), "it.xlsx", LEDGER_DAILY);
        assertEquals(0, oldReimport.getSuccess());
        assertEquals(1, oldReimport.getSkipped());
        var newReimport = billImportExportService.importBills(
                importXlsx("it-import", "10.00", "微信钱包"), "it.xlsx", LEDGER_DAILY);
        assertEquals(0, newReimport.getSuccess());
        assertEquals(1, newReimport.getSkipped());
        assertEquals(1, countBillsByRemark("it-import"));
        assertEquals(legacyKey, billUniqueKey(legacyBillId));
        assertWallet(WALLET_DAILY_TARGET, "990.03", 0, "微信钱包");

        // 新账进入正确目标钱包，并可再次去重
        var newRow = billImportExportService.importBills(
                importXlsx("it-import-new", "11.00", "微信"), "it.xlsx", LEDGER_DAILY);
        assertEquals(1, newRow.getSuccess());
        Long newBillId = jdbcTemplate.queryForObject(
                "SELECT id FROM bill WHERE remark='it-import-new'", Long.class);
        assertEquals(WALLET_DAILY_TARGET, billWallet(newBillId));
        assertWallet(WALLET_DAILY_TARGET, "979.03", 0, "微信钱包");
        var newRowAgain = billImportExportService.importBills(
                importXlsx("it-import-new", "11.00", "微信钱包"), "it.xlsx", LEDGER_DAILY);
        assertEquals(0, newRowAgain.getSuccess());
        assertEquals(1, newRowAgain.getSkipped());
        assertWallet(WALLET_DAILY_TARGET, "979.03", 0, "微信钱包");

        // 同一导入内旧名/新名分流：只写一笔，另一笔按旧 key 去重
        byte[] split = importXlsx("it-split", "12.00", "微信", "微信钱包");
        BillImportPreviewVO previewSplit = billImportExportService.previewImport(split, "it.xlsx", LEDGER_DAILY);
        assertEquals(1, previewSplit.getValidRows());
        assertEquals(1, previewSplit.getSkipRows());
        var splitResult = billImportExportService.importBills(split, "it.xlsx", LEDGER_DAILY);
        assertEquals(1, splitResult.getSuccess());
        assertEquals(1, splitResult.getSkipped());
        assertEquals(1, countBillsByRemark("it-split"));
        assertWallet(WALLET_DAILY_TARGET, "967.03", 0, "微信钱包");
    }

    private byte[] importXlsx(String remark, String amount, String... walletNames) throws Exception {
        try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("账单");
            Row header = sheet.createRow(0);
            String[] headers = {"记账日期", "记账时间", "分类", "记账类型", "金额", "流出账户", "流入账户", "备注"};
            for (int i = 0; i < headers.length; i++) {
                header.createCell(i).setCellValue(headers[i]);
            }
            for (int r = 0; r < walletNames.length; r++) {
                Row row = sheet.createRow(r + 1);
                row.createCell(0).setCellValue("2026-09-02");
                row.createCell(1).setCellValue("10:00:00");
                row.createCell(2).setCellValue("餐饮");
                row.createCell(3).setCellValue("支出");
                row.createCell(4).setCellValue(Double.parseDouble(amount));
                row.createCell(5).setCellValue(walletNames[r]);
                row.createCell(6).setCellValue("");
                row.createCell(7).setCellValue(remark);
            }
            workbook.write(out);
            return out.toByteArray();
        }
    }

    private Long insertExpenseCategory() {
        jdbcTemplate.update("INSERT INTO category(ledger_id, parent_id, name, type, status) VALUES(?,?,?,?,?)",
                0L, 0L, "it_category", 1, 0);
        return jdbcTemplate.queryForObject("SELECT id FROM category WHERE name='it_category'", Long.class);
    }

    private WalletBO walletBO(Long id, Long ledgerId, String name, String balance, int type, int status) {
        WalletBO bo = new WalletBO();
        bo.setId(id);
        bo.setLedgerId(ledgerId);
        bo.setName(name);
        bo.setBalance(new BigDecimal(balance));
        bo.setCurrency("CNY");
        bo.setType(type);
        bo.setStatus(status);
        bo.setIcon("");
        return bo;
    }

    private void assertArchived(org.junit.jupiter.api.function.Executable executable) {
        assertEquals(ErrorCodeConstants.WALLET_ARCHIVED.getCode(),
                assertThrows(ServiceException.class, executable).getCode());
    }

    private String billRemark(long id) {
        return jdbcTemplate.queryForObject("SELECT remark FROM bill WHERE id=?", String.class, id);
    }

    private int countBillsByRemark(String remark) {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill WHERE remark=?", Integer.class, remark);
    }

    private void insertLedger(long id, String name) {
        jdbcTemplate.update("INSERT INTO ledger(id, user_id, name, remark, sort, status) VALUES(?,?,?,?,?,?)",
                id, USER_ID, name, "", 0, 0);
    }

    private void insertWallet(long id, long ledgerId, String name, String balance, int type, int group, int status) {
        jdbcTemplate.update("INSERT INTO wallet(id, ledger_id, name, balance, currency, type, `group`, status) "
                        + "VALUES(?,?,?,?,?,?,?,?)",
                id, ledgerId, name, new BigDecimal(balance), "CNY", type, group, status);
    }

    private void insertBill(long id, long ledgerId, long walletId, long fromWalletId, int type, String amount,
                            String uniqueKey, boolean deleted) {
        jdbcTemplate.update("INSERT INTO bill(id, ledger_id, wallet_id, from_wallet_id, category_id, type, amount, "
                        + "bill_time, remark, exclude_from_budget, source_type, exclude_from_stat, unique_key, deleted) "
                        + "VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                id, ledgerId, walletId, fromWalletId, 0L, type, new BigDecimal(amount),
                java.sql.Timestamp.valueOf("2026-09-01 10:00:00"), "", 0, 1, 0, uniqueKey, deleted);
    }

    private void insertRecurringRule(long id, long ledgerId, long walletId, int type, boolean deleted) {
        jdbcTemplate.update("INSERT INTO recurring_rule(id, ledger_id, wallet_id, category_id, type, amount, "
                        + "period_type, day_of_month, remark, last_generate_time, deleted) VALUES(?,?,?,?,?,?,?,?,?,?,?)",
                id, ledgerId, walletId, 0L, type, new BigDecimal("10.00"), 1, 1, "",
                java.sql.Timestamp.valueOf("2026-09-01 00:00:00"), deleted);
    }

    private void insertBatch(long id, long ledgerId, int status) {
        jdbcTemplate.update("INSERT INTO bill_batch(id, user_id, ledger_id, source_type, source_account_alias, "
                        + "input_hash, content_hash, status, version, total_rows, ready_rows, pending_rows, "
                        + "excluded_rows, income_amount, expense_amount, unknown_amount, expires_time) "
                        + "VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,DATE_ADD(NOW(), INTERVAL 1 DAY))",
                id, USER_ID, ledgerId, "WECHAT_XLSX", "it", "a".repeat(64), "b".repeat(64), status, 0,
                1, 1, 0, 0, new BigDecimal("0.00"), new BigDecimal("0.00"), new BigDecimal("0.00"));
    }

    private void insertBatchRow(long id, long batchId, long ledgerId, long walletId, int status, boolean deleted) {
        jdbcTemplate.update("INSERT INTO bill_batch_row(id, batch_id, user_id, ledger_id, row_no, source_type, "
                        + "source_ref_hash, source_account_alias, direction, amount, summary, status, wallet_id, deleted) "
                        + "VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                id, batchId, USER_ID, ledgerId, 1, "WECHAT_XLSX", "c".repeat(64), "it", 1,
                new BigDecimal("10.00"), "", status, walletId, deleted);
    }

    private void assertWallet(long id, String balance, int status, String name) {
        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT balance, status, name FROM wallet WHERE id=?", id);
        assertEquals(new BigDecimal(balance), row.get("balance"));
        assertEquals(status, ((Number) row.get("status")).intValue());
        assertEquals(name, row.get("name"));
    }

    private int countReferences(long walletId) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bill WHERE wallet_id=? OR from_wallet_id=?", Integer.class, walletId, walletId);
    }

    private long billWallet(long id) {
        return jdbcTemplate.queryForObject("SELECT wallet_id FROM bill WHERE id=?", Long.class, id);
    }

    private long billFromWallet(long id) {
        return jdbcTemplate.queryForObject("SELECT from_wallet_id FROM bill WHERE id=?", Long.class, id);
    }

    private String billUniqueKey(long id) {
        return jdbcTemplate.queryForObject("SELECT unique_key FROM bill WHERE id=?", String.class, id);
    }

    private boolean billDeleted(long id) {
        Boolean deleted = jdbcTemplate.queryForObject("SELECT deleted FROM bill WHERE id=?", Boolean.class, id);
        return Boolean.TRUE.equals(deleted);
    }
}
