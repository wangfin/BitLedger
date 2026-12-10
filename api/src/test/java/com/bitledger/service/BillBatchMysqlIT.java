package com.bitledger.service;

import com.bitledger.pojo.bo.BillBatchConfirmBO;
import com.bitledger.pojo.bo.BillBatchPrepareBO;
import com.bitledger.pojo.bo.BillBatchRowUpdateBO;
import com.bitledger.pojo.vo.BillBatchRowVO;
import com.bitledger.pojo.vo.BillBatchUploadVO;
import com.bitledger.pojo.vo.BillBatchVO;
import com.bitledger.pojo.vo.BillSourceReconcileVO;
import com.bitledger.service.impl.BillBatchParser;
import com.bitledger.utils.ServiceException;
import cn.hutool.crypto.digest.DigestUtil;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 真实 MySQL（3317 独立 datadir/bitledger_batch_it）集成测试：两表、事务、余额、幂等与来源唯一约束。
 */
@SpringBootTest(classes = com.bitledger.Application.class, webEnvironment = SpringBootTest.WebEnvironment.MOCK,
        properties = "spring.autoconfigure.exclude=com.github.xiaoymin.knife4j.spring.configuration.Knife4jAutoConfiguration")
@AutoConfigureMockMvc
@ActiveProfiles("test")
class BillBatchMysqlIT {

    private static final Charset GB18030 = Charset.forName("GB18030");

    @Autowired
    private BillBatchService billBatchService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private com.bitledger.service.JwtUtils jwtUtils;

    private Long userId;
    private Long ledgerId;
    private Long walletId;
    private Long expenseCategoryId;
    private Long incomeCategoryId;

    @BeforeEach
    void setUp() {
        jdbcTemplate.update("DELETE FROM bill_batch_row");
        jdbcTemplate.update("DELETE FROM bill_batch");
        jdbcTemplate.update("DELETE FROM bill");
        jdbcTemplate.update("DELETE FROM wallet");
        jdbcTemplate.update("DELETE FROM category");
        jdbcTemplate.update("DELETE FROM ledger");
        jdbcTemplate.update("DELETE FROM system_user");
        jdbcTemplate.update("INSERT INTO system_user(username,password,nickname,status,theme) VALUES(?,?,?,?,?)",
                "it_user", "x", "it", 0, "A");
        userId = jdbcTemplate.queryForObject("SELECT id FROM system_user WHERE username='it_user'", Long.class);
        jdbcTemplate.update("INSERT INTO ledger(user_id,name,remark,sort,status) VALUES(?,?,?,?,?)",
                userId, "it_ledger", "", 0, 0);
        ledgerId = jdbcTemplate.queryForObject("SELECT id FROM ledger WHERE user_id=? AND name='it_ledger'", Long.class, userId);
        jdbcTemplate.update("INSERT INTO wallet(ledger_id,name,balance,currency,type,`group`,status) VALUES(?,?,?,?,?,?,?)",
                ledgerId, "it_wallet", new BigDecimal("1000.00"), "CNY", 12, 1, 0);
        walletId = jdbcTemplate.queryForObject("SELECT id FROM wallet WHERE ledger_id=? AND name='it_wallet'", Long.class, ledgerId);
        jdbcTemplate.update("INSERT INTO category(ledger_id,parent_id,name,type,status) VALUES(?,?,?,?,?)",
                0L, 0L, "it_expense", 1, 0);
        expenseCategoryId = jdbcTemplate.queryForObject("SELECT id FROM category WHERE name='it_expense'", Long.class);
        jdbcTemplate.update("INSERT INTO category(ledger_id,parent_id,name,type,status) VALUES(?,?,?,?,?)",
                0L, 0L, "it_income", 2, 0);
        incomeCategoryId = jdbcTemplate.queryForObject("SELECT id FROM category WHERE name='it_income'", Long.class);
        LoginUserContext.set(new LoginUserContext.LoginUser(userId, "it_user"));
    }

    @AfterEach
    void tearDown() {
        LoginUserContext.clear();
    }

    @Test
    void sameSourceDifferentOwnerIsIndependent() {
        byte[] csv = alipayDetail(
                "2026-08-01 10:00:00,餐饮美食,甲,acc,说明,支出,10.00,余额,交易成功,TXN-TENANT-1,M1,备注,");
        BillBatchUploadVO up1 = billBatchService.upload(csv, "a.csv", ledgerId, "支付宝-账户", null);
        prepareAndSubmit(up1, 1, "prep-tenant-1");

        jdbcTemplate.update("INSERT INTO system_user(username,password,nickname,status,theme) VALUES(?,?,?,?,?)",
                "it_user2", "x", "it2", 0, "A");
        Long userId2 = jdbcTemplate.queryForObject("SELECT id FROM system_user WHERE username='it_user2'", Long.class);
        jdbcTemplate.update("INSERT INTO ledger(user_id,name,remark,sort,status) VALUES(?,?,?,?,?)",
                userId2, "it_ledger2", "", 0, 0);
        Long ledgerId2 = jdbcTemplate.queryForObject("SELECT id FROM ledger WHERE user_id=? AND name='it_ledger2'", Long.class, userId2);
        jdbcTemplate.update("INSERT INTO wallet(ledger_id,name,balance,currency,type,`group`,status) VALUES(?,?,?,?,?,?,?)",
                ledgerId2, "it_wallet2", new BigDecimal("1000.00"), "CNY", 12, 1, 0);
        Long walletId2 = jdbcTemplate.queryForObject("SELECT id FROM wallet WHERE ledger_id=? AND name='it_wallet2'", Long.class, ledgerId2);

        LoginUserContext.set(new LoginUserContext.LoginUser(userId2, "it_user2"));
        BillBatchUploadVO up2 = billBatchService.upload(csv, "b.csv", ledgerId2, "支付宝-账户", null);
        prepareAndSubmit(up2, 1, "prep-tenant-2", walletId2);
        assertEquals(2, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));
        assertEquals(new BigDecimal("990.00"), jdbcTemplate.queryForObject(
                "SELECT balance FROM wallet WHERE id=?", BigDecimal.class, walletId2));
    }

    @Test
    void otherOwnerCannotSeeBatch() {
        byte[] csv = alipayDetail(
                "2026-06-01 10:00:00,餐饮美食,甲,acc,说明,支出,1.00,余额,交易成功,TXN-OWN-1,M1,备注,");
        BillBatchUploadVO up = billBatchService.upload(csv, "a.csv", ledgerId, "支付宝-测试账户", null);
        LoginUserContext.set(new LoginUserContext.LoginUser(userId + 1, "other"));
        ServiceException ex = assertThrows(ServiceException.class,
                () -> billBatchService.getBatch(up.getBatchId(), 1, 20, null));
        assertEquals(com.bitledger.enums.ErrorCodeConstants.BILL_BATCH_NOT_EXISTS.getCode(), ex.getCode());
    }

    @Test
    void httpUploadAndGetWithJwt() throws Exception {
        byte[] csv = alipayDetail(
                "2026-05-01 10:00:00,餐饮美食,甲,acc,说明,支出,8.88,余额,交易成功,TXN-HTTP-1,M1,备注,");
        String token = jwtUtils.createToken(userId, "it_user");
        String body = mockMvc.perform(multipart("/bill/batch/upload")
                        .file(new MockMultipartFile("file", "a.csv", "text/csv", csv))
                        .param("ledgerId", String.valueOf(ledgerId))
                        .param("sourceAccountAlias", "支付宝-HTTP")
                        .param("requestKey", "http-key-1")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.sourceType").value("ALIPAY_DETAIL"))
                .andReturn().getResponse().getContentAsString();
        Long batchId = new com.fasterxml.jackson.databind.ObjectMapper().readTree(body).path("data").path("batchId").asLong();
        mockMvc.perform(get("/bill/batch/get")
                        .param("batchId", String.valueOf(batchId))
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.totalRows").value(1))
                .andExpect(jsonPath("$.data.rows[0].summary").value("餐饮美食"));
    }

    @Test
    void concurrentSameSourceOnlyOneCommits() throws Exception {
        byte[] csv1 = alipayDetail(
                "2026-07-01 10:00:00,餐饮美食,甲,acc,说明,支出,30.00,余额,交易成功,TXN-CONC-1,M1,备注,");
        byte[] csv2 = alipayDetail(
                "2026-07-01 10:00:00,餐饮美食,甲,acc,说明,支出,30.00,余额,交易成功,TXN-CONC-1,M1,备注,");
        BillBatchUploadVO up1 = billBatchService.upload(csv1, "a.csv", ledgerId, "支付宝-测试账户", null);
        BillBatchUploadVO up2 = billBatchService.upload(csv2, "b.csv", ledgerId, "支付宝-测试账户", null);
        BillBatchConfirmBO c1 = prepareForConfirm(up1, "prep-conc-1");
        BillBatchConfirmBO c2 = prepareForConfirm(up2, "prep-conc-2");

        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
        try {
            java.util.concurrent.Future<Boolean> f1 = pool.submit(() -> {
                LoginUserContext.set(new LoginUserContext.LoginUser(userId, "it_user"));
                try {
                    start.await();
                    billBatchService.confirm(c1);
                    return true;
                } catch (ServiceException e) {
                    return false;
                } finally {
                    LoginUserContext.clear();
                }
            });
            java.util.concurrent.Future<Boolean> f2 = pool.submit(() -> {
                LoginUserContext.set(new LoginUserContext.LoginUser(userId, "it_user"));
                try {
                    start.await();
                    billBatchService.confirm(c2);
                    return true;
                } catch (ServiceException e) {
                    return false;
                } finally {
                    LoginUserContext.clear();
                }
            });
            start.countDown();
            int success = (f1.get() ? 1 : 0) + (f2.get() ? 1 : 0);
            assertEquals(1, success);
        } finally {
            pool.shutdownNow();
        }
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));
        assertEquals(new BigDecimal("970.00"), jdbcTemplate.queryForObject(
                "SELECT balance FROM wallet WHERE id=?", BigDecimal.class, walletId));
    }

    @Test
    void pufaTextPdfUploadsMapsAndConfirmsAsOneBatch() throws Exception {
        jdbcTemplate.update("INSERT INTO wallet(ledger_id,name,balance,currency,type,`group`,status) VALUES(?,?,?,?,?,?,?)",
                ledgerId, "it_bank_wallet", new BigDecimal("1000.00"), "CNY", 14, 1, 0);
        Long bankWalletId = jdbcTemplate.queryForObject(
                "SELECT id FROM wallet WHERE ledger_id=? AND name='it_bank_wallet'", Long.class, ledgerId);
        BillBatchUploadVO up = billBatchService.upload(pufaTextPdf(), "pufa.pdf", ledgerId, "浦发-工资卡", null);
        assertEquals("BANK_PDF", up.getSourceType());
        assertEquals(3, up.getTotalRows());

        BillBatchPrepareBO prepare = new BillBatchPrepareBO();
        prepare.setBatchId(up.getBatchId());
        prepare.setExpectedVersion(up.getVersion());
        prepare.setRequestKey("pdf-prep-1");
        List<BillBatchPrepareBO.Mapping> mappings = new java.util.ArrayList<>();
        for (int rowNo = 1; rowNo <= 3; rowNo++) {
            BillBatchPrepareBO.Mapping mapping = new BillBatchPrepareBO.Mapping();
            mapping.setRowNo(rowNo);
            mapping.setCategoryId(expenseCategoryId);
            mapping.setWalletId(bankWalletId);
            mappings.add(mapping);
        }
        prepare.setMappings(mappings);
        BillBatchVO prepared = billBatchService.prepare(prepare);
        assertEquals(3, prepared.getReadyRows());

        BillBatchConfirmBO confirm = new BillBatchConfirmBO();
        confirm.setBatchId(up.getBatchId());
        confirm.setExpectedVersion(prepared.getVersion());
        confirm.setContentHash(prepared.getContentHash());
        BillBatchVO submitted = billBatchService.confirm(confirm);
        assertEquals(1, submitted.getStatus());
        assertTrue(submitted.getReceipt().contains("\"submittedCount\":3"));
        assertEquals(3, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));
        assertEquals(new BigDecimal("694.40"), jdbcTemplate.queryForObject(
                "SELECT balance FROM wallet WHERE id=?", BigDecimal.class, bankWalletId));
    }

    @Test
    void canonicalCommittedKeyBlocksCrossAliasDraftAtWrite() throws Exception {
        jdbcTemplate.update("INSERT INTO wallet(ledger_id,name,balance,currency,type,`group`,status) VALUES(?,?,?,?,?,?,?)",
                ledgerId, "it_bank_wallet", new BigDecimal("1000.00"), "CNY", 14, 1, 0);
        Long bankWalletId = jdbcTemplate.queryForObject(
                "SELECT id FROM wallet WHERE ledger_id=? AND name='it_bank_wallet'", Long.class, ledgerId);
        BillBatchUploadVO a = billBatchService.upload(pufaTextPdf(), "a.pdf", ledgerId, "浦发-CANON-A", null);
        BillBatchUploadVO b = billBatchService.upload(pufaTextPdf(), "b.pdf", ledgerId, "浦发-CANON-B", null);
        BillBatchVO pa = preparePdfBatch(a, bankWalletId);
        BillBatchVO pb = preparePdfBatch(b, bankWalletId);
        billBatchService.confirm(confirmBO(a, pa));
        assertEquals(3, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));

        ServiceException ex = assertThrows(ServiceException.class, () -> billBatchService.confirm(confirmBO(b, pb)));
        assertEquals(com.bitledger.enums.ErrorCodeConstants.BILL_BATCH_SOURCE_DUPLICATE.getCode(), ex.getCode());
        assertEquals(3, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));
        assertEquals(new BigDecimal("694.40"), jdbcTemplate.queryForObject(
                "SELECT balance FROM wallet WHERE id=?", BigDecimal.class, bankWalletId));
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bill_batch_row WHERE batch_id=? AND canonical_committed_key IS NOT NULL",
                Integer.class, b.getBatchId()));
    }

    @Test
    void canonicalCommittedKeyAllowsDifferentBankAccounts() throws Exception {
        jdbcTemplate.update("INSERT INTO wallet(ledger_id,name,balance,currency,type,`group`,status) VALUES(?,?,?,?,?,?,?)",
                ledgerId, "it_bank_wallet", new BigDecimal("1000.00"), "CNY", 14, 1, 0);
        Long bankWalletId = jdbcTemplate.queryForObject(
                "SELECT id FROM wallet WHERE ledger_id=? AND name='it_bank_wallet'", Long.class, ledgerId);
        String serial = "PFCANON202612020010";
        BillBatchUploadVO a = billBatchService.upload(pufaOneRowPdf("6217000012348022", serial),
                "a.pdf", ledgerId, "浦发-账户A", null);
        BillBatchUploadVO b = billBatchService.upload(pufaOneRowPdf("6217000099998888", serial),
                "b.pdf", ledgerId, "浦发-账户B", null);
        billBatchService.confirm(confirmBO(a, preparePdfBatch(a, bankWalletId)));
        billBatchService.confirm(confirmBO(b, preparePdfBatch(b, bankWalletId)));
        assertEquals(2, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));
        assertEquals(new BigDecimal("965.80"), jdbcTemplate.queryForObject(
                "SELECT balance FROM wallet WHERE id=?", BigDecimal.class, bankWalletId));
        assertEquals(2, jdbcTemplate.queryForObject(
                "SELECT COUNT(DISTINCT canonical_committed_key) FROM bill_batch_row "
                        + "WHERE batch_id IN (?,?) AND canonical_committed_key IS NOT NULL",
                Integer.class, a.getBatchId(), b.getBatchId()));
    }

    @Test
    void concurrentCrossAliasDraftsOnlyOneCanonicalWrite() throws Exception {
        jdbcTemplate.update("INSERT INTO wallet(ledger_id,name,balance,currency,type,`group`,status) VALUES(?,?,?,?,?,?,?)",
                ledgerId, "it_bank_wallet", new BigDecimal("1000.00"), "CNY", 14, 1, 0);
        Long bankWalletId = jdbcTemplate.queryForObject(
                "SELECT id FROM wallet WHERE ledger_id=? AND name='it_bank_wallet'", Long.class, ledgerId);
        String serial = "PFCANON202612020011";
        BillBatchUploadVO a = billBatchService.upload(pufaOneRowPdf("6217000012348022", serial),
                "a.pdf", ledgerId, "浦发-并发A", null);
        BillBatchUploadVO b = billBatchService.upload(pufaOneRowPdf("6217000012348022", serial),
                "b.pdf", ledgerId, "浦发-并发B", null);
        BillBatchVO pa = preparePdfBatch(a, bankWalletId);
        BillBatchVO pb = preparePdfBatch(b, bankWalletId);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<BillBatchVO> first = pool.submit(() -> {
                LoginUserContext.set(new LoginUserContext.LoginUser(userId, "it_user"));
                try {
                    start.await(5, TimeUnit.SECONDS);
                    return billBatchService.confirm(confirmBO(a, pa));
                } finally {
                    LoginUserContext.clear();
                }
            });
            Future<BillBatchVO> second = pool.submit(() -> {
                LoginUserContext.set(new LoginUserContext.LoginUser(userId, "it_user"));
                try {
                    start.await(5, TimeUnit.SECONDS);
                    return billBatchService.confirm(confirmBO(b, pb));
                } finally {
                    LoginUserContext.clear();
                }
            });
            start.countDown();
            int success = 0;
            int duplicate = 0;
            for (Future<BillBatchVO> future : List.of(first, second)) {
                try {
                    future.get(30, TimeUnit.SECONDS);
                    success++;
                } catch (ExecutionException e) {
                    if (e.getCause() instanceof ServiceException se
                            && com.bitledger.enums.ErrorCodeConstants.BILL_BATCH_SOURCE_DUPLICATE.getCode()
                            .equals(se.getCode())) {
                        duplicate++;
                    } else {
                        throw e;
                    }
                }
            }
            assertEquals(1, success);
            assertEquals(1, duplicate);
        } finally {
            pool.shutdownNow();
        }
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));
        assertEquals(new BigDecimal("982.90"), jdbcTemplate.queryForObject(
                "SELECT balance FROM wallet WHERE id=?", BigDecimal.class, bankWalletId));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bill_batch_row WHERE canonical_committed_key IS NOT NULL", Integer.class));
    }

    private BillBatchVO preparePdfBatch(BillBatchUploadVO up, Long walletId) {
        List<BillBatchPrepareBO.Mapping> mappings = new ArrayList<>();
        BillBatchVO current = billBatchService.getBatch(up.getBatchId(), 1, 50, null);
        for (BillBatchRowVO row : current.getRows()) {
            BillBatchPrepareBO.Mapping mapping = new BillBatchPrepareBO.Mapping();
            mapping.setRowNo(row.getRowNo());
            mapping.setCategoryId(expenseCategoryId);
            mapping.setWalletId(walletId);
            mappings.add(mapping);
        }
        BillBatchPrepareBO prepare = new BillBatchPrepareBO();
        prepare.setBatchId(up.getBatchId());
        prepare.setExpectedVersion(current.getVersion());
        prepare.setRequestKey("pdf-prep-" + up.getBatchId());
        prepare.setMappings(mappings);
        return billBatchService.prepare(prepare);
    }

    private BillBatchConfirmBO confirmBO(BillBatchUploadVO up, BillBatchVO prepared) {
        BillBatchConfirmBO confirm = new BillBatchConfirmBO();
        confirm.setBatchId(up.getBatchId());
        confirm.setExpectedVersion(prepared.getVersion());
        confirm.setContentHash(prepared.getContentHash());
        return confirm;
    }

    @Test
    void sourceIdentityAndChannelMigrationColumnsExist() {
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()"
                        + " AND TABLE_NAME='bill_batch_row' AND COLUMN_NAME='source_identity_hash'", Integer.class));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()"
                        + " AND TABLE_NAME='bill_batch_row' AND COLUMN_NAME='canonical_committed_key'", Integer.class));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()"
                        + " AND TABLE_NAME='bill_batch_row' AND COLUMN_NAME='source_channel'", Integer.class));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM information_schema.STATISTICS WHERE TABLE_SCHEMA=DATABASE()"
                        + " AND TABLE_NAME='bill_batch_row' AND INDEX_NAME='uk_bill_batch_canonical_committed'",
                Integer.class));
    }

    @Test
    void scannedPdfUploadsOnlyPendingAndCannotConfirm() throws Exception {
        BillBatchUploadVO up = billBatchService.upload(scannedPdf(), "scan.pdf", ledgerId, "浦发-扫描件", null);
        assertEquals("BANK_PDF", up.getSourceType());
        assertEquals(1, up.getTotalRows());
        assertEquals(0, up.getReadyRows());
        BillBatchVO batch = billBatchService.getBatch(up.getBatchId(), 1, 50, null);
        assertEquals("SCANNED_PDF", batch.getRows().get(0).getReasonCode());
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));
    }

    private byte[] pufaOneRowPdf(String account, String serial) throws Exception {
        try (PDDocument doc = new PDDocument(); java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            PDType0Font font = PDType0Font.load(doc, new java.io.File("C:/Windows/Fonts/simhei.ttf"));
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(font, 9);
                cs.setLeading(16);
                cs.newLineAtOffset(36, 760);
                cs.showText("交易日期 交易时间 交易账号 摘要 对方户名 支出金额 余额 交易状态 交易流水号");
                cs.newLine();
                cs.showText("2026-12-02 10:00:00 " + account
                        + " 水费 上海市自来水有限公司 17.10 982.90 交易成功 " + serial);
                cs.endText();
            }
            doc.save(out);
            return out.toByteArray();
        }
    }

    @Test
    void splitSerialPdfStaysPendingAndWritesNothing() throws Exception {
        BillBatchUploadVO up = billBatchService.upload(pufaSplitSerialPdf(), "split.pdf", ledgerId, "浦发-拆分", null);
        assertEquals(2, up.getTotalRows());
        assertEquals(0, up.getReadyRows());
        BillBatchVO batch = billBatchService.getBatch(up.getBatchId(), 1, 50, null);
        assertEquals("MISSING_TXN", batch.getRows().get(0).getReasonCode());
        assertEquals("MISSING_TXN", batch.getRows().get(1).getReasonCode());
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));
        assertEquals(new BigDecimal("1000.00"), jdbcTemplate.queryForObject(
                "SELECT balance FROM wallet WHERE id=?", BigDecimal.class, walletId));
    }

    private byte[] pufaSplitSerialPdf() throws Exception {
        try (PDDocument doc = new PDDocument(); java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            PDType0Font font = PDType0Font.load(doc, new java.io.File("C:/Windows/Fonts/simhei.ttf"));
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(font, 9);
                cs.setLeading(16);
                cs.newLineAtOffset(36, 760);
                cs.showText("交易日期 交易时间 交易账号 摘要 对方户名 支出金额 余额 交易状态 交易流水号");
                cs.newLine();
                cs.showText("2026-12-02 09:10:00 6217000012348022 水费 上海市自来水有限公司 17.10 982.90 交易成功 PF20261202 0001");
                cs.newLine();
                cs.showText("2026-12-02 10:10:00 6217000012348022 水费 上海市自来水有限公司 18.10 964.80 交易成功 PF20261202 0002");
                cs.endText();
            }
            doc.save(out);
            return out.toByteArray();
        }
    }

    private byte[] pufaTextPdf() throws Exception {
        try (PDDocument doc = new PDDocument(); java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            PDType0Font font = PDType0Font.load(doc, new java.io.File("C:/Windows/Fonts/simhei.ttf"));
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(font, 9);
                cs.setLeading(16);
                cs.newLineAtOffset(36, 760);
                String[] lines = {
                        "浦发银行交易明细",
                        "交易日期 交易时间 交易账号 摘要 对方户名 支出金额 余额 交易状态 交易流水号",
                        "2026-11-18 09:10:00 6217000012348022 水费 上海市自来水有限公司 17.10 982.90 交易成功 PF202611180001",
                        "2026-11-20 14:00:00 6217000012348022 维修 某某家电维修部 188.50 794.40 交易成功 PF202611200002",
                        "2026-11-21 12:00:00 6217000012348022 餐饮 某餐厅 100.00 694.40 交易成功 PF202611210003"
                };
                for (String line : lines) {
                    cs.showText(line);
                    cs.newLine();
                }
                cs.endText();
            }
            doc.save(out);
            return out.toByteArray();
        }
    }

    private byte[] scannedPdf() throws Exception {
        try (PDDocument doc = new PDDocument(); java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
            doc.addPage(new PDPage());
            doc.save(out);
            return out.toByteArray();
        }
    }

    private BillBatchConfirmBO prepareForConfirm(BillBatchUploadVO up, String key) {
        BillBatchPrepareBO prepare = new BillBatchPrepareBO();
        prepare.setBatchId(up.getBatchId());
        prepare.setExpectedVersion(up.getVersion());
        prepare.setRequestKey(key);
        BillBatchPrepareBO.Mapping mapping = new BillBatchPrepareBO.Mapping();
        mapping.setRowNo(1);
        mapping.setCategoryId(expenseCategoryId);
        mapping.setWalletId(walletId);
        prepare.setMappings(List.of(mapping));
        BillBatchVO prepared = billBatchService.prepare(prepare);
        BillBatchConfirmBO confirm = new BillBatchConfirmBO();
        confirm.setBatchId(up.getBatchId());
        confirm.setExpectedVersion(prepared.getVersion());
        confirm.setContentHash(prepared.getContentHash());
        return confirm;
    }

    @Test
    void uploadPreviewPrepareConfirmAndIdempotentRetry() {
        byte[] csv = alipayDetail(
                "2026-01-01 10:00:00,餐饮美食,甲,acc,说明,支出,12.34,余额,交易成功,TXN-OK-1,M1,备注,",
                "2026-01-02 11:00:00,退款,乙,acc,说明,支出,5.00,余额,交易成功,TXN-REFUND-1,M2,备注,");
        BillBatchUploadVO up = billBatchService.upload(csv, "a.csv", ledgerId, "支付宝-测试账户", "key-1");
        assertEquals("ALIPAY_DETAIL", up.getSourceType());
        assertEquals(2, up.getTotalRows());
        assertEquals(0, up.getReadyRows());
        assertEquals(2, up.getPendingRows());
        assertEquals(new BigDecimal("17.34"), up.getExpenseAmount());

        BillBatchVO batch = billBatchService.getBatch(up.getBatchId(), 1, 50, null);
        Long okRow = batch.getRows().stream().filter(r -> "餐饮美食".equals(r.getSummary())).findFirst().orElseThrow().getId();

        BillBatchPrepareBO prepare = new BillBatchPrepareBO();
        prepare.setBatchId(up.getBatchId());
        prepare.setExpectedVersion(up.getVersion());
        prepare.setRequestKey("prep-1");
        BillBatchPrepareBO.Mapping mapping = new BillBatchPrepareBO.Mapping();
        mapping.setRowNo(1);
        mapping.setCategoryId(expenseCategoryId);
        mapping.setWalletId(walletId);
        prepare.setMappings(List.of(mapping));
        BillBatchVO prepared = billBatchService.prepare(prepare);
        assertEquals(1, prepared.getReadyRows());
        assertEquals(1, prepared.getPendingRows());

        BillBatchConfirmBO confirm = new BillBatchConfirmBO();
        confirm.setBatchId(up.getBatchId());
        confirm.setExpectedVersion(prepared.getVersion());
        confirm.setContentHash(prepared.getContentHash());
        BillBatchVO submitted = billBatchService.confirm(confirm);
        assertEquals(1, submitted.getStatus());
        assertNotNull(submitted.getReceipt());
        assertTrue(submitted.getReceipt().contains("APPLY_SELECTED"), submitted.getReceipt());
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));
        assertEquals(new BigDecimal("987.66"), jdbcTemplate.queryForObject(
                "SELECT balance FROM wallet WHERE id=?", BigDecimal.class, walletId));

        // 同提交重试返回同一回执，不重复改余额
        BillBatchVO retry = billBatchService.confirm(confirm);
        assertEquals(submitted.getReceipt(), retry.getReceipt());
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));
        assertEquals(new BigDecimal("987.66"), jdbcTemplate.queryForObject(
                "SELECT balance FROM wallet WHERE id=?", BigDecimal.class, walletId));
    }

    @Test
    void channelWalletMismatchRejectsWithoutBalanceChange() {
        jdbcTemplate.update("INSERT INTO wallet(ledger_id,name,balance,currency,type,`group`,status) VALUES(?,?,?,?,?,?,?)",
                ledgerId, "Huabei-wallet", new BigDecimal("1000.00"), "CNY", 22, 1, 0);
        jdbcTemplate.update("INSERT INTO wallet(ledger_id,name,balance,currency,type,`group`,status) VALUES(?,?,?,?,?,?,?)",
                ledgerId, "Wechat-wallet", new BigDecimal("1000.00"), "CNY", 13, 1, 0);
        Long huabeiWalletId = jdbcTemplate.queryForObject(
                "SELECT id FROM wallet WHERE ledger_id=? AND name='Huabei-wallet'", Long.class, ledgerId);
        Long wechatWalletId = jdbcTemplate.queryForObject(
                "SELECT id FROM wallet WHERE ledger_id=? AND name='Wechat-wallet'", Long.class, ledgerId);

        byte[] allowed = alipayDetail(
                "2026-12-02 09:00:00,充值缴费,上海市自来水有限公司,acc,水费,支出,10.00,花呗,交易成功,TXN-CHANNEL-1,M1,,");
        BillBatchUploadVO allowedUp = billBatchService.upload(allowed, "a.csv", ledgerId, "支付宝-渠道测试", null);
        BillBatchVO allowedPrepared = prepareWithWallet(allowedUp, huabeiWalletId, "channel-allow-1");
        billBatchService.confirm(confirmBO(allowedUp, allowedPrepared));
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));

        byte[] mismatch = alipayDetail(
                "2026-12-02 10:00:00,充值缴费,上海市自来水有限公司,acc,水费,支出,11.00,花呗,交易成功,TXN-CHANNEL-2,M2,,");
        BillBatchUploadVO mismatchUp = billBatchService.upload(mismatch, "b.csv", ledgerId, "支付宝-渠道测试", null);
        BillBatchVO mismatchPrepared = prepareWithWallet(mismatchUp, wechatWalletId, "channel-deny-1");
        BillBatchVO preview = billBatchService.getBatch(mismatchUp.getBatchId(), 1, 50, null);
        assertTrue(preview.getRows().get(0).getWarningText().contains("支付渠道"));
        com.bitledger.pojo.bo.BillBatchApplyBO apply = new com.bitledger.pojo.bo.BillBatchApplyBO();
        apply.setBatchId(mismatchUp.getBatchId());
        apply.setExpectedVersion(mismatchPrepared.getVersion());
        apply.setContentHash(mismatchPrepared.getContentHash());
        apply.setRequestKey("channel-apply-deny-1");
        com.bitledger.pojo.bo.BillBatchApplyBO.Item applyItem = new com.bitledger.pojo.bo.BillBatchApplyBO.Item();
        applyItem.setRowNo(1);
        applyItem.setCategoryId(expenseCategoryId);
        applyItem.setWalletId(wechatWalletId);
        apply.setRows(List.of(applyItem));
        com.bitledger.pojo.vo.BillBatchApplyVO applyResult = billBatchService.applySelected(apply);
        assertEquals(0, applyResult.getSubmittedCount());
        assertEquals("WALLET_CHANNEL_MISMATCH", applyResult.getRows().get(0).getReasonCode());
        ServiceException ex = assertThrows(ServiceException.class,
                () -> billBatchService.confirm(confirmBO(mismatchUp, mismatchPrepared)));
        assertEquals(com.bitledger.enums.ErrorCodeConstants.BILL_BATCH_NOTHING_READY.getCode(), ex.getCode());
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));
        assertEquals(new BigDecimal("990.00"), jdbcTemplate.queryForObject(
                "SELECT balance FROM wallet WHERE id=?", BigDecimal.class, huabeiWalletId));
        assertEquals(new BigDecimal("1000.00"), jdbcTemplate.queryForObject(
                "SELECT balance FROM wallet WHERE id=?", BigDecimal.class, wechatWalletId));
    }

    @Test
    void wechatTransferOwnerConfirmUsesExplicitWalletDespiteSameTrackAmbiguity() {
        jdbcTemplate.update("INSERT INTO wallet(ledger_id,name,balance,currency,type,`group`,status) VALUES(?,?,?,?,?,?,?)",
                ledgerId, "Transfer-wallet-A", new BigDecimal("1000.00"), "CNY", 13, 1, 0);
        jdbcTemplate.update("INSERT INTO wallet(ledger_id,name,balance,currency,type,`group`,status) VALUES(?,?,?,?,?,?,?)",
                ledgerId, "Transfer-wallet-B", new BigDecimal("1000.00"), "CNY", 13, 1, 0);
        Long walletA = jdbcTemplate.queryForObject(
                "SELECT id FROM wallet WHERE ledger_id=? AND name='Transfer-wallet-A'", Long.class, ledgerId);
        Long walletB = jdbcTemplate.queryForObject(
                "SELECT id FROM wallet WHERE ledger_id=? AND name='Transfer-wallet-B'", Long.class, ledgerId);

        BillBatchUploadVO up = billBatchService.upload(
                xlsxWechatTransfer("已转账", "188.50", "售后收款方", "WX-TRANSFER-188"),
                "transfer.xlsx", ledgerId, "微信-转账测试", null);
        assertEquals("WECHAT_XLSX", up.getSourceType());
        BillBatchVO detail = billBatchService.getBatch(up.getBatchId(), 1, 50, null);
        assertEquals("EXTERNAL_PAYMENT_CONFIRM", detail.getRows().get(0).getReasonCode());
        assertEquals(0, detail.getRows().get(0).getStatus());
        assertEquals("转账", detail.getRows().get(0).getSummary());
        assertEquals(0, detail.getRows().get(0).getAmount().compareTo(new BigDecimal("188.50")));

        BillBatchVO prepared = prepareWithWallet(up, walletA, "transfer-prep-1");
        assertEquals(0, prepared.getReadyRows());
        assertEquals("EXTERNAL_PAYMENT_CONFIRM",
                billBatchService.getBatch(up.getBatchId(), 1, 50, null).getRows().get(0).getReasonCode());

        BillBatchConfirmBO confirm = new BillBatchConfirmBO();
        confirm.setBatchId(up.getBatchId());
        confirm.setExpectedVersion(prepared.getVersion());
        confirm.setContentHash(prepared.getContentHash());
        com.bitledger.pojo.bo.BillBatchApplyBO.Item external = new com.bitledger.pojo.bo.BillBatchApplyBO.Item();
        external.setRowNo(1);
        external.setCategoryId(expenseCategoryId);
        external.setWalletId(walletA);
        confirm.setExternalExpenseRows(List.of(external));
        BillBatchVO submitted = billBatchService.confirm(confirm);
        assertTrue(submitted.getReceipt().contains("\"submittedCount\":1"));
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));
        assertEquals(new BigDecimal("811.50"), jdbcTemplate.queryForObject(
                "SELECT balance FROM wallet WHERE id=?", BigDecimal.class, walletA));
        assertEquals(new BigDecimal("1000.00"), jdbcTemplate.queryForObject(
                "SELECT balance FROM wallet WHERE id=?", BigDecimal.class, walletB));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bill_batch_row WHERE batch_id=? AND canonical_committed_key IS NOT NULL",
                Integer.class, up.getBatchId()));
        assertEquals("COMMITTED", jdbcTemplate.queryForObject(
                "SELECT reason_code FROM bill_batch_row WHERE batch_id=? AND row_no=1",
                String.class, up.getBatchId()));
        assertEquals("转账", jdbcTemplate.queryForObject(
                "SELECT summary FROM bill_batch_row WHERE batch_id=? AND row_no=1",
                String.class, up.getBatchId()));
        assertEquals(new BigDecimal("188.50"), jdbcTemplate.queryForObject(
                "SELECT amount FROM bill", BigDecimal.class));
        assertEquals(java.time.LocalDateTime.of(2026, 12, 2, 9, 0), jdbcTemplate.queryForObject(
                "SELECT bill_time FROM bill", java.time.LocalDateTime.class));

        BillBatchVO replay = billBatchService.confirm(confirm);
        assertNotNull(replay.getReceipt());
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));
    }

    @Test
    void wechatTransferWithoutExplicitConfirmDoesNotWrite() {
        jdbcTemplate.update("INSERT INTO wallet(ledger_id,name,balance,currency,type,`group`,status) VALUES(?,?,?,?,?,?,?)",
                ledgerId, "Transfer-wallet-A", new BigDecimal("1000.00"), "CNY", 13, 1, 0);
        Long walletA = jdbcTemplate.queryForObject(
                "SELECT id FROM wallet WHERE ledger_id=? AND name='Transfer-wallet-A'", Long.class, ledgerId);
        BillBatchUploadVO up = billBatchService.upload(
                xlsxWechatTransfer("已转账", "100.00", "售后收款方", "WX-TRANSFER-NOCONFIRM"),
                "transfer.xlsx", ledgerId, "微信-转账测试", null);
        BillBatchVO prepared = prepareWithWallet(up, walletA, "transfer-prep-2");
        ServiceException ex = assertThrows(ServiceException.class,
                () -> billBatchService.confirm(confirmBO(up, prepared)));
        assertEquals(com.bitledger.enums.ErrorCodeConstants.BILL_BATCH_NOTHING_READY.getCode(), ex.getCode());
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));
        assertEquals(new BigDecimal("1000.00"), jdbcTemplate.queryForObject(
                "SELECT balance FROM wallet WHERE id=?", BigDecimal.class, walletA));
    }

    @Test
    void wechatTransferRejectsWrongTrackAndWrongLedger() {
        jdbcTemplate.update("INSERT INTO wallet(ledger_id,name,balance,currency,type,`group`,status) VALUES(?,?,?,?,?,?,?)",
                ledgerId, "Transfer-wallet-A", new BigDecimal("1000.00"), "CNY", 13, 1, 0);
        jdbcTemplate.update("INSERT INTO wallet(ledger_id,name,balance,currency,type,`group`,status) VALUES(?,?,?,?,?,?,?)",
                ledgerId, "Alipay-wallet", new BigDecimal("1000.00"), "CNY", 12, 1, 0);
        Long walletA = jdbcTemplate.queryForObject(
                "SELECT id FROM wallet WHERE ledger_id=? AND name='Transfer-wallet-A'", Long.class, ledgerId);
        Long alipayWallet = jdbcTemplate.queryForObject(
                "SELECT id FROM wallet WHERE ledger_id=? AND name='Alipay-wallet'", Long.class, ledgerId);
        BillBatchUploadVO up = billBatchService.upload(
                xlsxWechatTransfer("已转账", "100.00", "售后收款方", "WX-TRANSFER-TRACK"),
                "transfer.xlsx", ledgerId, "微信-转账测试", null);
        BillBatchVO prepared = prepareWithWallet(up, alipayWallet, "transfer-prep-3");

        com.bitledger.pojo.bo.BillBatchApplyBO apply = new com.bitledger.pojo.bo.BillBatchApplyBO();
        apply.setBatchId(up.getBatchId());
        apply.setExpectedVersion(prepared.getVersion());
        apply.setContentHash(prepared.getContentHash());
        apply.setRequestKey("transfer-apply-wrong-track");
        com.bitledger.pojo.bo.BillBatchApplyBO.Item item = new com.bitledger.pojo.bo.BillBatchApplyBO.Item();
        item.setRowNo(1);
        item.setCategoryId(expenseCategoryId);
        item.setWalletId(alipayWallet);
        apply.setRows(List.of(item));
        com.bitledger.pojo.bo.BillBatchApplyBO.Item external = new com.bitledger.pojo.bo.BillBatchApplyBO.Item();
        external.setRowNo(1);
        external.setCategoryId(expenseCategoryId);
        external.setWalletId(alipayWallet);
        apply.setExternalExpenseRows(List.of(external));
        com.bitledger.pojo.vo.BillBatchApplyVO result = billBatchService.applySelected(apply);
        assertEquals(0, result.getSubmittedCount());
        assertEquals("WALLET_CHANNEL_MISMATCH", result.getRows().get(0).getReasonCode());
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));

        jdbcTemplate.update("INSERT INTO ledger(user_id,name,remark,sort,status) VALUES(?,?,?,?,?)",
                userId, "it_ledger_cross", "", 0, 0);
        Long ledger2 = jdbcTemplate.queryForObject(
                "SELECT id FROM ledger WHERE user_id=? AND name='it_ledger_cross'", Long.class, userId);
        jdbcTemplate.update("INSERT INTO wallet(ledger_id,name,balance,currency,type,`group`,status) VALUES(?,?,?,?,?,?,?)",
                ledger2, "Cross-wallet", new BigDecimal("1000.00"), "CNY", 13, 1, 0);
        Long crossWallet = jdbcTemplate.queryForObject(
                "SELECT id FROM wallet WHERE ledger_id=? AND name='Cross-wallet'", Long.class, ledger2);
        BillBatchUploadVO cross = billBatchService.upload(
                xlsxWechatTransfer("已转账", "100.00", "售后收款方", "WX-TRANSFER-CROSS"),
                "cross.xlsx", ledgerId, "微信-转账测试", null);
        BillBatchVO crossPrepared = prepareWithCategory(cross, "transfer-prep-4");
        com.bitledger.pojo.bo.BillBatchApplyBO crossApply = new com.bitledger.pojo.bo.BillBatchApplyBO();
        crossApply.setBatchId(cross.getBatchId());
        crossApply.setExpectedVersion(crossPrepared.getVersion());
        crossApply.setContentHash(crossPrepared.getContentHash());
        crossApply.setRequestKey("transfer-apply-cross-ledger");
        com.bitledger.pojo.bo.BillBatchApplyBO.Item crossItem = new com.bitledger.pojo.bo.BillBatchApplyBO.Item();
        crossItem.setRowNo(1);
        crossItem.setCategoryId(expenseCategoryId);
        crossItem.setWalletId(crossWallet);
        crossApply.setRows(List.of(crossItem));
        com.bitledger.pojo.bo.BillBatchApplyBO.Item crossExternal = new com.bitledger.pojo.bo.BillBatchApplyBO.Item();
        crossExternal.setRowNo(1);
        crossExternal.setCategoryId(expenseCategoryId);
        crossExternal.setWalletId(crossWallet);
        crossApply.setExternalExpenseRows(List.of(crossExternal));
        com.bitledger.pojo.vo.BillBatchApplyVO crossResult = billBatchService.applySelected(crossApply);
        assertEquals(0, crossResult.getSubmittedCount());
        assertEquals("WALLET_INVALID", crossResult.getRows().get(0).getReasonCode());
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));
    }

    private BillBatchVO prepareWithCategory(BillBatchUploadVO up, String key) {
        BillBatchPrepareBO prepare = new BillBatchPrepareBO();
        prepare.setBatchId(up.getBatchId());
        prepare.setExpectedVersion(up.getVersion());
        prepare.setRequestKey(key);
        BillBatchPrepareBO.Mapping mapping = new BillBatchPrepareBO.Mapping();
        mapping.setRowNo(1);
        mapping.setCategoryId(expenseCategoryId);
        prepare.setMappings(List.of(mapping));
        return billBatchService.prepare(prepare);
    }

    @Test
    void wechatTransferInternalRefundFailedStayIneligible() {
        BillBatchUploadVO self = billBatchService.upload(
                xlsxWechatTransfer("已转账", "100.00", "自己", "WX-TRANSFER-SELF"),
                "self.xlsx", ledgerId, "微信-转账测试", null);
        assertEquals("SPECIAL_TYPE", billBatchService.getBatch(self.getBatchId(), 1, 50, null)
                .getRows().get(0).getReasonCode());
        BillBatchUploadVO refund = billBatchService.upload(
                xlsxWechatTransfer("已退款", "100.00", "售后收款方", "WX-TRANSFER-REFUND"),
                "refund.xlsx", ledgerId, "微信-转账测试", null);
        assertEquals("REFUND", billBatchService.getBatch(refund.getBatchId(), 1, 50, null)
                .getRows().get(0).getReasonCode());
        BillBatchUploadVO closed = billBatchService.upload(
                xlsxWechatTransfer("已关闭", "100.00", "售后收款方", "WX-TRANSFER-CLOSED"),
                "closed.xlsx", ledgerId, "微信-转账测试", null);
        assertEquals("STATUS_CLOSED", billBatchService.getBatch(closed.getBatchId(), 1, 50, null)
                .getRows().get(0).getReasonCode());
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));
    }

    @Test
    void wechatMerchantWithTwoSameTrackWalletsWritesOnlyOwnerSelectedWallet() {
        jdbcTemplate.update("INSERT INTO wallet(ledger_id,name,balance,currency,type,`group`,status) VALUES(?,?,?,?,?,?,?)",
                ledgerId, "Merchant-wallet-A", new BigDecimal("1000.00"), "CNY", 13, 1, 0);
        jdbcTemplate.update("INSERT INTO wallet(ledger_id,name,balance,currency,type,`group`,status) VALUES(?,?,?,?,?,?,?)",
                ledgerId, "Merchant-wallet-B", new BigDecimal("1000.00"), "CNY", 13, 1, 0);
        Long walletA = jdbcTemplate.queryForObject(
                "SELECT id FROM wallet WHERE ledger_id=? AND name='Merchant-wallet-A'", Long.class, ledgerId);
        Long walletB = jdbcTemplate.queryForObject(
                "SELECT id FROM wallet WHERE ledger_id=? AND name='Merchant-wallet-B'", Long.class, ledgerId);
        BillBatchUploadVO up = billBatchService.upload(
                xlsxWechatMerchant("100.00", "保险", "WX-MERCHANT-100"),
                "merchant.xlsx", ledgerId, "微信-商户测试", null);
        BillBatchVO prepared = prepareWithWallet(up, walletA, "merchant-prep-1");
        assertEquals(1, prepared.getReadyRows());
        BillBatchConfirmBO confirm = new BillBatchConfirmBO();
        confirm.setBatchId(up.getBatchId());
        confirm.setExpectedVersion(prepared.getVersion());
        confirm.setContentHash(prepared.getContentHash());
        com.bitledger.pojo.bo.BillBatchApplyBO.Item wallet = new com.bitledger.pojo.bo.BillBatchApplyBO.Item();
        wallet.setRowNo(1);
        wallet.setCategoryId(expenseCategoryId);
        wallet.setWalletId(walletA);
        confirm.setConfirmedWalletRows(List.of(wallet));
        BillBatchVO submitted = billBatchService.confirm(confirm);
        assertTrue(submitted.getReceipt().contains("\"submittedCount\":1"));
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));
        assertEquals(new BigDecimal("900.00"), jdbcTemplate.queryForObject(
                "SELECT balance FROM wallet WHERE id=?", BigDecimal.class, walletA));
        assertEquals(new BigDecimal("1000.00"), jdbcTemplate.queryForObject(
                "SELECT balance FROM wallet WHERE id=?", BigDecimal.class, walletB));

        BillBatchUploadVO noConfirm = billBatchService.upload(
                xlsxWechatMerchant("50.00", "保险", "WX-MERCHANT-NOCONFIRM"),
                "merchant2.xlsx", ledgerId, "微信-商户测试", null);
        BillBatchVO noConfirmPrepared = prepareWithWallet(noConfirm, walletA, "merchant-prep-2");
        ServiceException ex = assertThrows(ServiceException.class,
                () -> billBatchService.confirm(confirmBO(noConfirm, noConfirmPrepared)));
        assertEquals(com.bitledger.enums.ErrorCodeConstants.BILL_BATCH_NOTHING_READY.getCode(), ex.getCode());
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));
    }

    private BillBatchVO prepareWithWallet(BillBatchUploadVO up, Long walletId, String key) {
        BillBatchPrepareBO prepare = new BillBatchPrepareBO();
        prepare.setBatchId(up.getBatchId());
        prepare.setExpectedVersion(up.getVersion());
        prepare.setRequestKey(key);
        BillBatchPrepareBO.Mapping mapping = new BillBatchPrepareBO.Mapping();
        mapping.setRowNo(1);
        mapping.setCategoryId(expenseCategoryId);
        mapping.setWalletId(walletId);
        prepare.setMappings(List.of(mapping));
        return billBatchService.prepare(prepare);
    }

    @Test
    void legacyNullIdentityDraftIsBlockedButNewAliasDraftWritesOnce() {
        String oldAlias = "支付宝-旧草稿";
        String txn = "TXN-OLD-NULL-1";
        String oldHash = DigestUtil.sha256Hex("ALIPAY_DETAIL|" + oldAlias + "|" + txn);
        jdbcTemplate.update("INSERT INTO bill_batch(user_id,ledger_id,source_type,source_account_alias,request_key,"
                        + "input_hash,content_hash,status,version,total_rows,ready_rows,pending_rows,excluded_rows,expires_time) "
                        + "VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,DATE_ADD(NOW(), INTERVAL 1 DAY))",
                userId, ledgerId, "ALIPAY_DETAIL", oldAlias, "old-null-key",
                "a".repeat(64), "old-null-hash", 0, 1, 1, 1, 0, 0);
        Long oldBatchId = jdbcTemplate.queryForObject(
                "SELECT id FROM bill_batch WHERE request_key='old-null-key'", Long.class);
        jdbcTemplate.update("INSERT INTO bill_batch_row(batch_id,user_id,ledger_id,row_no,source_type,source_ref_hash,"
                        + "source_account_alias,occurred_at,direction,amount,summary,status,reason_code,reason_text,"
                        + "category_id,wallet_id,source_channel) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                oldBatchId, userId, ledgerId, 1, "ALIPAY_DETAIL", oldHash, oldAlias,
                LocalDateTime.of(2026, 12, 2, 8, 0), 1, new BigDecimal("20.00"), "餐饮美食", 1,
                "READY", "旧草稿可提交", expenseCategoryId, walletId, "ALIPAY");

        com.bitledger.pojo.bo.BillBatchApplyBO oldApply = new com.bitledger.pojo.bo.BillBatchApplyBO();
        oldApply.setBatchId(oldBatchId);
        oldApply.setExpectedVersion(1);
        oldApply.setContentHash("old-null-hash");
        oldApply.setRequestKey("old-null-apply");
        com.bitledger.pojo.bo.BillBatchApplyBO.Item oldItem = new com.bitledger.pojo.bo.BillBatchApplyBO.Item();
        oldItem.setRowNo(1);
        oldItem.setCategoryId(expenseCategoryId);
        oldItem.setWalletId(walletId);
        oldApply.setRows(List.of(oldItem));
        com.bitledger.pojo.vo.BillBatchApplyVO oldResult = billBatchService.applySelected(oldApply);
        assertEquals(0, oldResult.getSubmittedCount());
        assertEquals("SOURCE_IDENTITY_INSUFFICIENT", oldResult.getRows().get(0).getReasonCode());
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));

        byte[] csv = alipayDetail(
                "2026-12-02 08:00:00,餐饮美食,甲,acc,说明,支出,20.00,余额,交易成功,TXN-OLD-NULL-1,M1,,");
        BillBatchUploadVO fresh = billBatchService.upload(csv, "fresh.csv", ledgerId, "支付宝-新草稿", null);
        billBatchService.confirm(confirmBO(fresh, prepareWithWallet(fresh, walletId, "old-null-new-prep")));
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));
        assertEquals(new BigDecimal("980.00"), jdbcTemplate.queryForObject(
                "SELECT balance FROM wallet WHERE id=?", BigDecimal.class, walletId));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT status FROM bill_batch_row WHERE batch_id=?", Integer.class, oldBatchId));
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bill_batch_row WHERE batch_id=? AND canonical_committed_key IS NOT NULL",
                Integer.class, oldBatchId));
    }

    @Test
    void sameTrackMultipleWalletsAreAmbiguousUntilSingle() throws Exception {
        jdbcTemplate.update("INSERT INTO wallet(ledger_id,name,balance,currency,type,`group`,status) VALUES(?,?,?,?,?,?,?)",
                ledgerId, "bank-a", new BigDecimal("1000.00"), "CNY", 14, 1, 0);
        jdbcTemplate.update("INSERT INTO wallet(ledger_id,name,balance,currency,type,`group`,status) VALUES(?,?,?,?,?,?,?)",
                ledgerId, "bank-b", new BigDecimal("1000.00"), "CNY", 14, 1, 0);
        Long bankA = jdbcTemplate.queryForObject(
                "SELECT id FROM wallet WHERE ledger_id=? AND name='bank-a'", Long.class, ledgerId);
        Long bankB = jdbcTemplate.queryForObject(
                "SELECT id FROM wallet WHERE ledger_id=? AND name='bank-b'", Long.class, ledgerId);
        BillBatchUploadVO up = billBatchService.upload(
                pufaOneRowPdf("6217000012348022", "PFCANON202612020099"),
                "a.pdf", ledgerId, "浦发-同轨A", null);
        BillBatchVO prepared = prepareWithWallet(up, bankA, "same-track-a");
        BillBatchVO preview = billBatchService.getBatch(up.getBatchId(), 1, 50, null);
        assertTrue(preview.getRows().get(0).getWarningText().contains("同一资金轨道存在多个钱包"));
        com.bitledger.pojo.bo.BillBatchApplyBO apply = new com.bitledger.pojo.bo.BillBatchApplyBO();
        apply.setBatchId(up.getBatchId());
        apply.setExpectedVersion(prepared.getVersion());
        apply.setContentHash(prepared.getContentHash());
        apply.setRequestKey("same-track-apply");
        com.bitledger.pojo.bo.BillBatchApplyBO.Item item = new com.bitledger.pojo.bo.BillBatchApplyBO.Item();
        item.setRowNo(1);
        item.setCategoryId(expenseCategoryId);
        item.setWalletId(bankA);
        apply.setRows(List.of(item));
        com.bitledger.pojo.vo.BillBatchApplyVO result = billBatchService.applySelected(apply);
        assertEquals(0, result.getSubmittedCount());
        assertEquals("WALLET_ACCOUNT_AMBIGUOUS", result.getRows().get(0).getReasonCode());
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));
        assertEquals(new BigDecimal("1000.00"), jdbcTemplate.queryForObject(
                "SELECT balance FROM wallet WHERE id=?", BigDecimal.class, bankA));
        assertEquals(new BigDecimal("1000.00"), jdbcTemplate.queryForObject(
                "SELECT balance FROM wallet WHERE id=?", BigDecimal.class, bankB));
    }

    @Test
    void sameAmountNearbyExistingBillIsOnlyWeakWarningAndStillWrites() {
        jdbcTemplate.update("INSERT INTO bill(ledger_id,wallet_id,from_wallet_id,category_id,type,amount,bill_time,"
                        + "remark,unique_key,exclude_from_budget,exclude_from_stat,source_type,deleted) "
                        + "VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)",
                ledgerId, walletId, 0L, expenseCategoryId, 1, new BigDecimal("100.00"),
                LocalDateTime.of(2026, 3, 1, 12, 0), "", "weak-" + UUID.randomUUID(), 0, 0, 2, false);
        byte[] csv = alipayDetail(
                "2026-03-02 12:00:00,餐饮美食,另一家,acc,说明,支出,100.00,余额,交易成功,TXN-WEAK-1,M1,备注,");
        BillBatchUploadVO up = billBatchService.upload(csv, "weak.csv", ledgerId, "支付宝-测试账户", null);
        BillBatchVO prepared = billBatchService.prepare(prepareBO(up, "weak-prep-1", 1));
        BillBatchVO preview = billBatchService.getBatch(up.getBatchId(), 1, 50, null);
        assertNotNull(preview.getRows().get(0).getWarningText());
        assertTrue(preview.getRows().get(0).getWarningText().contains("仅弱告警"));
        BillBatchConfirmBO confirm = new BillBatchConfirmBO();
        confirm.setBatchId(up.getBatchId());
        confirm.setExpectedVersion(prepared.getVersion());
        confirm.setContentHash(prepared.getContentHash());
        billBatchService.confirm(confirm);
        assertEquals(2, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));
    }

    @Test
    void sameTransactionWithDifferentDisplayAliasDoesNotRewrite() {
        byte[] csv = alipayDetail(
                "2026-03-05 10:00:00,餐饮美食,甲,acc,说明,支出,9.90,余额,交易成功,TXN-ALIAS-1,M1,,");
        BillBatchUploadVO first = billBatchService.upload(csv, "a.csv", ledgerId, "支付宝-旧显示名", null);
        BillBatchConfirmBO c1 = prepareForConfirm(first, "alias-prep-1");
        billBatchService.confirm(c1);

        BillBatchUploadVO second = billBatchService.upload(csv, "b.csv", ledgerId, "支付宝-新显示名", null);
        assertEquals(0, second.getReadyRows());
        BillBatchVO secondBatch = billBatchService.getBatch(second.getBatchId(), 1, 50, null);
        assertEquals("ALREADY_COMMITTED", secondBatch.getRows().get(0).getReasonCode());
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));
        assertEquals(new BigDecimal("990.10"), jdbcTemplate.queryForObject(
                "SELECT balance FROM wallet WHERE id=?", BigDecimal.class, walletId));
    }

    @Test
    void softDeletedSameSourceWithSameAliasStaysPendingAtUpload() {
        byte[] csv = alipayDetail(
                "2026-03-06 10:00:00,餐饮美食,甲,acc,说明,支出,9.90,余额,交易成功,TXN-SOFT-1,M1,,");
        BillBatchUploadVO first = billBatchService.upload(csv, "a.csv", ledgerId, "支付宝-测试账户", null);
        billBatchService.confirm(prepareForConfirm(first, "soft-prep-1"));
        jdbcTemplate.update("UPDATE bill SET deleted=1 WHERE ledger_id=?", ledgerId);

        BillBatchUploadVO second = billBatchService.upload(csv, "b.csv", ledgerId, "支付宝-测试账户", null);
        assertEquals(0, second.getReadyRows());
        BillBatchVO secondBatch = billBatchService.getBatch(second.getBatchId(), 1, 50, null);
        assertEquals("DELETED_SOURCE", secondBatch.getRows().get(0).getReasonCode());
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bill WHERE ledger_id=? AND deleted=0", Integer.class, ledgerId));
    }

    @Test
    void structuredBankMirrorStableKeyBlocksPdfUpload() throws Exception {
        jdbcTemplate.update("INSERT INTO wallet(ledger_id,name,balance,currency,type,`group`,status) VALUES(?,?,?,?,?,?,?)",
                ledgerId, "BANK-wallet", new BigDecimal("1000.00"), "CNY", 11, 1, 0);
        Long bankWalletId = jdbcTemplate.queryForObject(
                "SELECT id FROM wallet WHERE ledger_id=? AND name='BANK-wallet'", Long.class, ledgerId);
        com.bitledger.pojo.bo.StructuredBillSubmitBO structured = new com.bitledger.pojo.bo.StructuredBillSubmitBO();
        structured.setLedgerId(ledgerId);
        structured.setRequestKey("mirror-structured-1");
        structured.setSourcePlatform("BANK");
        structured.setSourceAccountRef("pufa-cny-main");
        com.bitledger.pojo.bo.StructuredBillSubmitBO.Item item = new com.bitledger.pojo.bo.StructuredBillSubmitBO.Item();
        item.setOccurredAt(LocalDateTime.of(2026, 11, 18, 9, 10));
        item.setAmount(new BigDecimal("17.10"));
        item.setDirection(1);
        item.setCurrency("CNY");
        item.setCategoryId(expenseCategoryId);
        item.setWalletId(bankWalletId);
        item.setSourceRef("PF202611180001");
        structured.setRows(List.of(item));
        billBatchService.submitStructured(structured);

        BillBatchUploadVO pdf = billBatchService.upload(pufaTextPdf(), "pufa.pdf", ledgerId, "浦发-工资卡", null);
        BillBatchVO batch = billBatchService.getBatch(pdf.getBatchId(), 1, 50, null);
        assertEquals("MIRROR_CONFLICT", batch.getRows().get(0).getReasonCode());
        assertEquals("NEEDS_MAPPING", batch.getRows().get(1).getReasonCode());
        assertEquals(0, pdf.getReadyRows());
    }

    private BillBatchPrepareBO prepareBO(BillBatchUploadVO up, String key, int rowNo) {
        BillBatchPrepareBO prepare = new BillBatchPrepareBO();
        prepare.setBatchId(up.getBatchId());
        prepare.setExpectedVersion(up.getVersion());
        prepare.setRequestKey(key);
        BillBatchPrepareBO.Mapping mapping = new BillBatchPrepareBO.Mapping();
        mapping.setRowNo(rowNo);
        mapping.setCategoryId(expenseCategoryId);
        mapping.setWalletId(walletId);
        prepare.setMappings(List.of(mapping));
        return prepare;
    }

    @Test
    void privateRemarkMigrationIsIdempotentAndReachesBill() throws Exception {
        runSqlScript("migration_bill_batch_private_remark_20261120.sql");
        runSqlScript("migration_bill_batch_private_remark_20261120.sql");
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()"
                        + " AND TABLE_NAME='bill_batch_row' AND COLUMN_NAME='source_remark'", Integer.class));

        byte[] csv = alipayDetail(
                "2026-03-01 10:00:00,充值缴费,南京供电公司,acc,电费自动缴费-首开南岸潮鸣,支出,100.00,余额,交易成功,TXN-ELEC-1,M9,",
                "2026-03-02 11:00:00,餐饮美食,某面馆,acc,某面馆,支出,12.00,余额,交易成功,TXN-MEAL-1,M10,");
        BillBatchUploadVO up = billBatchService.upload(csv, "remark.csv", ledgerId, "支付宝-测试账户", "remark-key-1");
        assertEquals("ALIPAY_DETAIL", up.getSourceType());
        BillBatchVO batch = billBatchService.getBatch(up.getBatchId(), 1, 50, null);
        // 电费自动缴费定点放行到普通映射；邻行仍按普通消费
        assertEquals("NEEDS_MAPPING", rowOf(batch, 1).getReasonCode());
        assertEquals("NEEDS_MAPPING", rowOf(batch, 2).getReasonCode());
        // 私有备注：支出方向占位备注 → 可证收款方；收入不取对方
        assertEquals("南京供电公司", jdbcTemplate.queryForObject(
                "SELECT source_remark FROM bill_batch_row WHERE batch_id=? AND row_no=1", String.class, up.getBatchId()));
        assertEquals("某面馆", jdbcTemplate.queryForObject(
                "SELECT source_remark FROM bill_batch_row WHERE batch_id=? AND row_no=2", String.class, up.getBatchId()));

        prepareAndSubmit(up, 1, "remark-prep-1");
        assertEquals("南京供电公司", jdbcTemplate.queryForObject(
                "SELECT remark FROM bill WHERE ledger_id=? ORDER BY id DESC LIMIT 1", String.class, ledgerId));
        assertEquals(new BigDecimal("900.00"), jdbcTemplate.queryForObject(
                "SELECT balance FROM wallet WHERE id=?", BigDecimal.class, walletId));
    }

    @Test
    void legacyNullRemarkStaysEmptyAndDoesNotChangeContentHash() throws Exception {
        runSqlScript("migration_bill_batch_private_remark_20261120.sql");
        byte[] csv = alipayDetail(
                "2026-03-04 09:00:00,餐饮美食,某店,acc,午餐-牛肉面,支出,20.00,余额,交易成功,TXN-LEGACY-1,M11,");
        // 备注不参与 contentHash：在尚未提交同源前比较两个草稿的 prepare hash（旧草稿 hash 保持可用）。
        BillBatchUploadVO a = billBatchService.upload(csv, "a.csv", ledgerId, "支付宝-测试账户", "hash-key-a");
        BillBatchUploadVO b = billBatchService.upload(csv, "b.csv", ledgerId, "支付宝-测试账户", "hash-key-b");
        jdbcTemplate.update("UPDATE bill_batch_row SET source_remark = '不同备注' WHERE batch_id = ?", b.getBatchId());
        assertEquals(prepareRow(a, 1, "hash-prep-a").getContentHash(),
                prepareRow(b, 1, "hash-prep-b").getContentHash());

        BillBatchUploadVO up = billBatchService.upload(csv, "legacy.csv", ledgerId, "支付宝-测试账户", "legacy-key-1");
        assertEquals("某店", jdbcTemplate.queryForObject(
                "SELECT source_remark FROM bill_batch_row WHERE batch_id=?", String.class, up.getBatchId()));

        // 历史草稿兼容：该列为 NULL 时确认写入空备注，不倒造成类别文案
        jdbcTemplate.update("UPDATE bill_batch_row SET source_remark = NULL WHERE batch_id = ?", up.getBatchId());
        BillBatchVO prepared = prepareRow(up, 1, "legacy-prep-1");
        confirmRow(up, prepared);
        assertEquals("", jdbcTemplate.queryForObject(
                "SELECT remark FROM bill WHERE ledger_id=? ORDER BY id DESC LIMIT 1", String.class, ledgerId));
    }

    @Test
    void manualEditIsNotOverwrittenByLatePrepare() {
        byte[] csv = alipayDetail(
                "2026-02-01 10:00:00,餐饮美食,甲,acc,说明,支出,10.00,余额,交易成功,TXN-EDIT-1,M1,备注,");
        BillBatchUploadVO up = billBatchService.upload(csv, "a.csv", ledgerId, "支付宝-测试账户", null);
        BillBatchVO batch = billBatchService.getBatch(up.getBatchId(), 1, 50, null);
        Long rowId = batch.getRows().get(0).getId();

        BillBatchRowUpdateBO edit = new BillBatchRowUpdateBO();
        edit.setBatchId(up.getBatchId());
        edit.setRowId(rowId);
        edit.setExpectedVersion(up.getVersion());
        edit.setCategoryId(expenseCategoryId);
        edit.setWalletId(walletId);
        BillBatchVO edited = billBatchService.updateRow(edit);
        assertEquals(1, edited.getReadyRows());

        BillBatchPrepareBO prepare = new BillBatchPrepareBO();
        prepare.setBatchId(up.getBatchId());
        prepare.setExpectedVersion(edited.getVersion());
        prepare.setRequestKey("late-prepare");
        BillBatchPrepareBO.Mapping mapping = new BillBatchPrepareBO.Mapping();
        mapping.setRowNo(1);
        mapping.setCategoryId(incomeCategoryId);
        mapping.setWalletId(walletId);
        prepare.setMappings(List.of(mapping));
        BillBatchVO late = billBatchService.prepare(prepare);
        assertEquals(expenseCategoryId, late.getRows().get(0).getCategoryId());
    }

    @Test
    void duplicateSourceRowIsReportedAndOtherEligibleRowStillWrites() {
        byte[] csv1 = alipayDetail(
                "2026-03-01 10:00:00,餐饮美食,甲,acc,说明,支出,10.00,余额,交易成功,TXN-DUP-1,M1,备注,");
        BillBatchUploadVO up1 = billBatchService.upload(csv1, "a.csv", ledgerId, "支付宝-测试账户", null);
        prepareAndSubmit(up1, 1, "prep-dup-1");

        byte[] csv2 = alipayDetail(
                "2026-03-02 10:00:00,餐饮美食,甲,acc,说明,支出,20.00,余额,交易成功,TXN-NEW-2,M2,备注,",
                "2026-03-01 10:00:00,餐饮美食,甲,acc,说明,支出,10.00,余额,交易成功,TXN-DUP-1,M1,备注,");
        BillBatchUploadVO up2 = billBatchService.upload(csv2, "b.csv", ledgerId, "支付宝-测试账户", null);
        prepareAndSubmitAll(up2, "prep-dup-2");
        // 已入账同源行明确回执、不重写；同批另一条合格行仍写入，不被单笔待核吞掉。
        assertEquals(2, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill", Integer.class));
        assertEquals(new BigDecimal("970.00"), jdbcTemplate.queryForObject(
                "SELECT balance FROM wallet WHERE id=?", BigDecimal.class, walletId));
        BillBatchVO duplicateBatch = billBatchService.getBatch(up2.getBatchId(), 1, 50, null);
        assertEquals("ALREADY_COMMITTED", duplicateBatch.getRows().stream()
                .filter(r -> r.getAmount().compareTo(new BigDecimal("10.00")) == 0)
                .findFirst().orElseThrow().getReasonCode());
    }

    @Test
    void refundAndSpecialRowsCannotBeMapped() {
        byte[] csv = alipayDetail(
                "2026-04-01 10:00:00,退款,甲,acc,说明,支出,10.00,余额,交易成功,TXN-R-1,M1,备注,");
        BillBatchUploadVO up = billBatchService.upload(csv, "a.csv", ledgerId, "支付宝-测试账户", null);
        BillBatchPrepareBO prepare = new BillBatchPrepareBO();
        prepare.setBatchId(up.getBatchId());
        prepare.setExpectedVersion(up.getVersion());
        BillBatchPrepareBO.Mapping mapping = new BillBatchPrepareBO.Mapping();
        mapping.setRowNo(1);
        mapping.setCategoryId(expenseCategoryId);
        mapping.setWalletId(walletId);
        prepare.setMappings(List.of(mapping));
        ServiceException ex = assertThrows(ServiceException.class, () -> billBatchService.prepare(prepare));
        assertEquals(com.bitledger.enums.ErrorCodeConstants.BILL_BATCH_ROW_INVALID.getCode(), ex.getCode());
    }

    @Test
    void xlsxContainerAndRowLimit() {
        // 真实微信格式由离线样本测试覆盖；这里验证按魔数识别 XLSX 与 2000 行拒绝。
        byte[] xlsx = xlsxWechatOneRow();
        BillBatchUploadVO up = billBatchService.upload(xlsx, "wechat.csv", ledgerId, "微信-测试账户", null);
        assertEquals("WECHAT_XLSX", up.getSourceType());
        assertEquals(1, up.getTotalRows());

        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 23; i++) {
            sb.append("说明\n");
        }
        sb.append("交易时间,交易分类,交易对方,对方账号,商品说明,收/支,金额,收/付款方式,交易状态,交易订单号,商家订单号,备注,\n");
        for (int i = 0; i < 2001; i++) {
            sb.append("2026-01-01 10:00:00,餐饮美食,甲,acc,说明,支出,1.00,余额,交易成功,TX-")
                    .append(i).append(",M,").append('\n');
        }
        byte[] tooMany = sb.toString().getBytes(GB18030);
        ServiceException ex = assertThrows(ServiceException.class,
                () -> billBatchService.upload(tooMany, "big.csv", ledgerId, "支付宝-测试账户", null));
        assertEquals(com.bitledger.enums.ErrorCodeConstants.BILL_BATCH_ROW_LIMIT.getCode(), ex.getCode());
    }

    @Test
    void reconcileSourceCandidateHashActiveAndDeletedRealSql() {
        String sourceHash = DigestUtil.sha256Hex("ALIPAY_DETAIL|支付宝-本人主账号|TXN-RECON-3");
        LocalDateTime occurred = LocalDateTime.of(2026, 2, 1, 10, 0);
        Long batchId = insertReconcileBatch("it-recon-cand-" + UUID.randomUUID());
        insertReconcileRow(batchId, 1, sourceHash, occurred, null, null);
        String remark = "支付宝:测试|支付宝交易号:TXN-RECON-3|商家单号:M3|source-sha256:" + sourceHash;
        Long billId = insertReconcileBill(occurred, remark, false);

        List<BillSourceReconcileVO> matched = billBatchService.reconcileSources(ledgerId, batchId, List.of(1));
        assertEquals("MATCHED", matched.get(0).getConclusion());
        assertEquals(billId, matched.get(0).getBillId());

        jdbcTemplate.update("UPDATE bill SET deleted = b'1' WHERE id = ?", billId);
        List<BillSourceReconcileVO> deleted = billBatchService.reconcileSources(ledgerId, batchId, List.of(1));
        assertEquals("DELETED_SOURCE", deleted.get(0).getConclusion());
        assertEquals(null, deleted.get(0).getBillId());
    }

    @Test
    void reconcileSourceCrossBatchAndDeletedRealSql() {
        String sourceHash = DigestUtil.sha256Hex("ALIPAY_DETAIL|支付宝-本人主账号|TXN-RECON-1");
        Long currentBatch = insertReconcileBatch("it-recon-cur-" + UUID.randomUUID());
        insertReconcileRow(currentBatch, 1, sourceHash, LocalDateTime.of(2026, 1, 1, 10, 0), null, null);

        Long linkedBatch = insertReconcileBatch("it-recon-old-" + UUID.randomUUID());
        Long billId = insertReconcileBill(LocalDateTime.of(2026, 6, 1, 10, 0), "批量导入 历史测试", false);
        String committedKey = DigestUtil.sha256Hex(userId + "|" + ledgerId + "|" + sourceHash);
        insertReconcileRow(linkedBatch, 1, sourceHash, LocalDateTime.of(2026, 6, 1, 10, 0), committedKey, billId);

        List<BillSourceReconcileVO> matched = billBatchService.reconcileSources(ledgerId, currentBatch, List.of(1));
        assertEquals("MATCHED", matched.get(0).getConclusion());
        assertEquals(billId, matched.get(0).getBillId());

        jdbcTemplate.update("UPDATE bill SET deleted = b'1' WHERE id = ?", billId);
        List<BillSourceReconcileVO> deleted = billBatchService.reconcileSources(ledgerId, currentBatch, List.of(1));
        assertEquals("DELETED_SOURCE", deleted.get(0).getConclusion());
        assertEquals(null, deleted.get(0).getBillId());
    }

    @Test
    void reconcileSourceWindowAndCandidateLimitRealSql() {
        String sourceHash = DigestUtil.sha256Hex("ALIPAY_DETAIL|支付宝-本人主账号|TXN-RECON-2");
        LocalDateTime occurred = LocalDateTime.of(2026, 1, 1, 10, 0);
        Long batchId = insertReconcileBatch("it-recon-win-" + UUID.randomUUID());
        insertReconcileRow(batchId, 1, sourceHash, occurred, null, null);
        LocalDateTime start = occurred.minusDays(2);
        LocalDateTime end = occurred.plusDays(2).plusSeconds(1);
        for (int i = 0; i < 200; i++) {
            insertReconcileBill(start, "无来源格式", false);
        }
        insertReconcileBill(end, "窗口右界排除", false);

        List<BillSourceReconcileVO> atLimit = billBatchService.reconcileSources(ledgerId, batchId, List.of(1));
        assertEquals("NO_EVIDENCE", atLimit.get(0).getConclusion());

        insertReconcileBill(start.plusSeconds(1), "无来源格式", false);
        List<BillSourceReconcileVO> truncated = billBatchService.reconcileSources(ledgerId, batchId, List.of(1));
        assertEquals("TRUNCATED", truncated.get(0).getConclusion());
        assertEquals(null, truncated.get(0).getBillId());
    }

    private Long insertReconcileBatch(String requestKey) {
        jdbcTemplate.update("INSERT INTO bill_batch(user_id,ledger_id,source_type,source_account_alias,request_key,"
                        + "input_hash,content_hash,status,version,total_rows,pending_rows,expires_time) "
                        + "VALUES(?,?,?,?,?,?,?,?,?,?,?,DATE_ADD(NOW(), INTERVAL 1 DAY))",
                userId, ledgerId, "ALIPAY_DETAIL", "支付宝-本人主账号", requestKey,
                "a".repeat(64), "b".repeat(64), 0, 1, 1, 1);
        return jdbcTemplate.queryForObject("SELECT id FROM bill_batch WHERE request_key = ?", Long.class, requestKey);
    }

    private void insertReconcileRow(Long batchId, int rowNo, String sourceHash, LocalDateTime occurredAt,
                                    String committedKey, Long billId) {
        jdbcTemplate.update("INSERT INTO bill_batch_row(batch_id,user_id,ledger_id,row_no,source_type,source_ref_hash,"
                        + "source_account_alias,occurred_at,direction,amount,summary,status,committed_source_key,bill_id) "
                        + "VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                batchId, userId, ledgerId, rowNo, "ALIPAY_DETAIL", sourceHash,
                "支付宝-本人主账号", occurredAt, 1, new BigDecimal("1.00"), "测试来源", 0,
                committedKey, billId);
    }

    private Long insertReconcileBill(LocalDateTime billTime, String remark, boolean deleted) {
        String uniqueKey = "it-recon-bill-" + UUID.randomUUID();
        jdbcTemplate.update("INSERT INTO bill(ledger_id,wallet_id,from_wallet_id,category_id,type,amount,bill_time,"
                        + "remark,unique_key,exclude_from_budget,exclude_from_stat,source_type,deleted) "
                        + "VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)",
                ledgerId, walletId, 0L, expenseCategoryId, 1, new BigDecimal("1.00"), billTime,
                remark, uniqueKey, 0, 0, 2, deleted);
        return jdbcTemplate.queryForObject("SELECT id FROM bill WHERE unique_key = ?", Long.class, uniqueKey);
    }

    private void prepareAndSubmitAll(BillBatchUploadVO up, String key) {
        BillBatchVO batch = billBatchService.getBatch(up.getBatchId(), 1, 200, null);
        List<BillBatchPrepareBO.Mapping> mappings = new java.util.ArrayList<>();
        for (com.bitledger.pojo.vo.BillBatchRowVO row : batch.getRows()) {
            if ("NEEDS_MAPPING".equals(row.getReasonCode())) {
                BillBatchPrepareBO.Mapping mapping = new BillBatchPrepareBO.Mapping();
                mapping.setRowNo(row.getRowNo());
                mapping.setCategoryId(expenseCategoryId);
                mapping.setWalletId(walletId);
                mappings.add(mapping);
            }
        }
        BillBatchPrepareBO prepare = new BillBatchPrepareBO();
        prepare.setBatchId(up.getBatchId());
        prepare.setExpectedVersion(up.getVersion());
        prepare.setRequestKey(key);
        prepare.setMappings(mappings);
        BillBatchVO prepared = billBatchService.prepare(prepare);
        BillBatchConfirmBO confirm = new BillBatchConfirmBO();
        confirm.setBatchId(up.getBatchId());
        confirm.setExpectedVersion(prepared.getVersion());
        confirm.setContentHash(prepared.getContentHash());
        billBatchService.confirm(confirm);
    }

    private void prepareAndSubmit(BillBatchUploadVO up, int rowNo, String key) {
        prepareAndSubmit(up, rowNo, key, walletId);
    }

    private void prepareAndSubmit(BillBatchUploadVO up, int rowNo, String key, Long targetWalletId) {
        BillBatchPrepareBO prepare = new BillBatchPrepareBO();
        prepare.setBatchId(up.getBatchId());
        prepare.setExpectedVersion(up.getVersion());
        prepare.setRequestKey(key);
        BillBatchPrepareBO.Mapping mapping = new BillBatchPrepareBO.Mapping();
        mapping.setRowNo(rowNo);
        mapping.setCategoryId(expenseCategoryId);
        mapping.setWalletId(targetWalletId);
        prepare.setMappings(List.of(mapping));
        BillBatchVO prepared = billBatchService.prepare(prepare);
        BillBatchConfirmBO confirm = new BillBatchConfirmBO();
        confirm.setBatchId(up.getBatchId());
        confirm.setExpectedVersion(prepared.getVersion());
        confirm.setContentHash(prepared.getContentHash());
        billBatchService.confirm(confirm);
    }

    private BillBatchRowVO rowOf(BillBatchVO batch, int rowNo) {
        return batch.getRows().stream().filter(r -> r.getRowNo() == rowNo).findFirst().orElseThrow();
    }

    private BillBatchVO prepareRow(BillBatchUploadVO up, int rowNo, String key) {
        BillBatchPrepareBO prepare = new BillBatchPrepareBO();
        prepare.setBatchId(up.getBatchId());
        prepare.setExpectedVersion(up.getVersion());
        prepare.setRequestKey(key);
        BillBatchPrepareBO.Mapping mapping = new BillBatchPrepareBO.Mapping();
        mapping.setRowNo(rowNo);
        mapping.setCategoryId(expenseCategoryId);
        mapping.setWalletId(walletId);
        prepare.setMappings(List.of(mapping));
        return billBatchService.prepare(prepare);
    }

    private void confirmRow(BillBatchUploadVO up, BillBatchVO prepared) {
        BillBatchConfirmBO confirm = new BillBatchConfirmBO();
        confirm.setBatchId(up.getBatchId());
        confirm.setExpectedVersion(prepared.getVersion());
        confirm.setContentHash(prepared.getContentHash());
        billBatchService.confirm(confirm);
    }

    /**
     * 执行 sql/mysql 下的增量迁移脚本（按行尾分号切分，跳过注释行）。
     */
    private void runSqlScript(String fileName) throws Exception {
        java.nio.file.Path path = java.nio.file.Paths.get("..", "sql", "mysql", fileName);
        if (!java.nio.file.Files.exists(path)) {
            path = java.nio.file.Paths.get("sql", "mysql", fileName);
        }
        String sql = java.nio.file.Files.readString(path, java.nio.charset.StandardCharsets.UTF_8);
        StringBuilder sb = new StringBuilder();
        for (String line : sql.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("--")) {
                continue;
            }
            sb.append(line).append('\n');
            if (trimmed.endsWith(";")) {
                jdbcTemplate.execute(sb.toString());
                sb.setLength(0);
            }
        }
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

    private byte[] xlsxWechatMerchant(String amount, String payee, String txn) {
        try (org.apache.poi.xssf.usermodel.XSSFWorkbook wb = new org.apache.poi.xssf.usermodel.XSSFWorkbook();
             java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
            org.apache.poi.ss.usermodel.Sheet sheet = wb.createSheet("账单");
            for (int i = 0; i < 15; i++) {
                sheet.createRow(i).createCell(0).setCellValue("说明");
            }
            String[] header = {"交易时间", "交易类型", "交易对方", "商品", "收/支", "金额(元)",
                    "支付方式", "当前状态", "交易单号", "商户单号", "备注"};
            org.apache.poi.ss.usermodel.Row headerRow = sheet.createRow(15);
            for (int i = 0; i < header.length; i++) {
                headerRow.createCell(i).setCellValue(header[i]);
            }
            org.apache.poi.ss.usermodel.Row data = sheet.createRow(16);
            String[] values = {"2026-12-02 13:00:00", "商户消费", payee, "保险", "支出", amount,
                    "零钱", "支付成功", txn, "M-" + txn, ""};
            for (int i = 0; i < values.length; i++) {
                data.createCell(i).setCellValue(values[i]);
            }
            wb.write(out);
            return out.toByteArray();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private byte[] xlsxWechatTransfer(String status, String amount, String payee, String txn) {
        try (org.apache.poi.xssf.usermodel.XSSFWorkbook wb = new org.apache.poi.xssf.usermodel.XSSFWorkbook();
             java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
            org.apache.poi.ss.usermodel.Sheet sheet = wb.createSheet("账单");
            for (int i = 0; i < 15; i++) {
                sheet.createRow(i).createCell(0).setCellValue("说明");
            }
            String[] header = {"交易时间", "交易类型", "交易对方", "商品", "收/支", "金额(元)",
                    "支付方式", "当前状态", "交易单号", "商户单号", "备注"};
            org.apache.poi.ss.usermodel.Row headerRow = sheet.createRow(15);
            for (int i = 0; i < header.length; i++) {
                headerRow.createCell(i).setCellValue(header[i]);
            }
            org.apache.poi.ss.usermodel.Row data = sheet.createRow(16);
            String[] values = {"2026-12-02 09:00:00", "转账", payee, "售后", "支出", amount,
                    "零钱", status, txn, "M-" + txn, ""};
            for (int i = 0; i < values.length; i++) {
                data.createCell(i).setCellValue(values[i]);
            }
            wb.write(out);
            return out.toByteArray();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private byte[] xlsxWechatOneRow() {
        try (org.apache.poi.xssf.usermodel.XSSFWorkbook wb = new org.apache.poi.xssf.usermodel.XSSFWorkbook();
             java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
            org.apache.poi.ss.usermodel.Sheet sheet = wb.createSheet("账单");
            for (int i = 0; i < 15; i++) {
                sheet.createRow(i).createCell(0).setCellValue("说明");
            }
            String[] header = {"交易时间", "交易类型", "交易对方", "商品", "收/支", "金额(元)",
                    "支付方式", "当前状态", "交易单号", "商户单号", "备注"};
            org.apache.poi.ss.usermodel.Row headerRow = sheet.createRow(15);
            for (int i = 0; i < header.length; i++) {
                headerRow.createCell(i).setCellValue(header[i]);
            }
            org.apache.poi.ss.usermodel.Row data = sheet.createRow(16);
            String[] values = {"2026-01-01 10:00:00", "商户消费", "甲", "商品", "支出", "1.00",
                    "零钱", "支付成功", "WX-TXN-1", "M1", "备注"};
            for (int i = 0; i < values.length; i++) {
                data.createCell(i).setCellValue(values[i]);
            }
            wb.write(out);
            return out.toByteArray();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
