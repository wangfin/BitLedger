package com.bitledger.service.impl;

import com.bitledger.mapper.BillBatchMapper;
import com.bitledger.mapper.BillBatchRowMapper;
import com.bitledger.mapper.BillMapper;
import com.bitledger.pojo.Bill;
import com.bitledger.pojo.BillBatch;
import com.bitledger.pojo.BillBatchRow;
import com.bitledger.pojo.vo.BillSourceReconcileVO;
import com.bitledger.service.LedgerService;
import com.bitledger.service.LoginUserContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BillBatchSourceReconcileServiceTest {

    private BillBatchServiceImpl service;
    private BillBatchMapper batchMapper;
    private BillBatchRowMapper rowMapper;
    private BillMapper billMapper;

    private static final Long LEDGER = 1L;
    private static final Long BATCH = 77L;

    @BeforeEach
    void setUp() {
        service = new BillBatchServiceImpl();
        batchMapper = mock(BillBatchMapper.class);
        rowMapper = mock(BillBatchRowMapper.class);
        billMapper = mock(BillMapper.class);
        LedgerService ledgerService = mock(LedgerService.class);
        inject(service, "billBatchMapper", batchMapper);
        inject(service, "billBatchRowMapper", rowMapper);
        inject(service, "billMapper", billMapper);
        inject(service, "ledgerService", ledgerService);
        BillBatch batch = new BillBatch();
        batch.setId(BATCH);
        batch.setUserId(1L);
        batch.setLedgerId(LEDGER);
        when(batchMapper.selectById(BATCH)).thenReturn(batch);
        when(rowMapper.selectByCommittedSourceKey(any(), any(), any(), any(), anyInt()))
                .thenReturn(List.of());
        LoginUserContext.set(new LoginUserContext.LoginUser(1L, "tester"));
    }

    @AfterEach
    void tearDown() {
        LoginUserContext.clear();
    }

    @Test
    void alreadyCommittedReturnsBillId() {
        BillBatchRow row = row(1, null);
        row.setBillId(555L);
        row.setCommittedSourceKey("committed");
        when(rowMapper.selectList(any())).thenReturn(List.of(row));
        Bill bill = bill(555L, false, null);
        when(billMapper.selectByIdIncludingDeleted(555L, LEDGER)).thenReturn(bill);

        List<BillSourceReconcileVO> result = service.reconcileSources(LEDGER, BATCH, List.of(1));

        assertEquals("ALREADY_COMMITTED", result.get(0).getConclusion());
        assertEquals(555L, result.get(0).getBillId());
    }

    @Test
    void currentRowLinkedDeletedBillIsReportedDeleted() {
        BillBatchRow row = row(1, null);
        row.setBillId(555L);
        when(rowMapper.selectList(any())).thenReturn(List.of(row));
        when(billMapper.selectByIdIncludingDeleted(555L, LEDGER)).thenReturn(bill(555L, true, null));

        List<BillSourceReconcileVO> result = service.reconcileSources(LEDGER, BATCH, List.of(1));

        assertEquals("DELETED_SOURCE", result.get(0).getConclusion());
        assertEquals(null, result.get(0).getBillId());
    }

    @Test
    void uniqueCompatibleSourceHashMatches() {
        String txn = "TXN1234567890";
        String hash = BillBatchParser.sourceRefHashForTxn("ALIPAY_DETAIL", "支付宝-本人主账号", txn);
        BillBatchRow row = row(1, hash);
        when(rowMapper.selectList(any())).thenReturn(List.of(row));
        Bill bill = bill(501L, false, "支付宝:测试|支付宝交易号:" + txn + "|商家单号:M1|source-sha256:" + hash);
        when(billMapper.selectSourceReconcileCandidates(eq(LEDGER), any(), any(), eq(201)))
                .thenReturn(List.of(bill));

        List<BillSourceReconcileVO> result = service.reconcileSources(LEDGER, BATCH, List.of(1));

        assertEquals("MATCHED", result.get(0).getConclusion());
        assertEquals(501L, result.get(0).getBillId());
    }

    @Test
    void fullTxnWithoutCompatibleIdentityIsInsufficient() {
        BillBatchRow row = row(1, "a".repeat(64));
        when(rowMapper.selectList(any())).thenReturn(List.of(row));
        Bill bill = bill(502L, false, "用途 | Alipay source:TXN1234567890");
        when(billMapper.selectSourceReconcileCandidates(eq(LEDGER), any(), any(), eq(201)))
                .thenReturn(List.of(bill));

        List<BillSourceReconcileVO> result = service.reconcileSources(LEDGER, BATCH, List.of(1));

        assertEquals("INSUFFICIENT_IDENTITY", result.get(0).getConclusion());
        assertEquals(null, result.get(0).getBillId());
    }

    @Test
    void refundChildHashMatchesChildNotParent() {
        String hash = "f".repeat(64);
        BillBatchRow row = row(1, hash);
        when(rowMapper.selectList(any())).thenReturn(List.of(row));
        String remark = "退款-原账单[999] | 来源退款交易号=REFUNDTXN123456 | 来源SHA256:" + hash;
        when(billMapper.selectSourceReconcileCandidates(eq(LEDGER), any(), any(), eq(201)))
                .thenReturn(List.of(bill(506L, false, remark)));

        List<BillSourceReconcileVO> result = service.reconcileSources(LEDGER, BATCH, List.of(1));

        assertEquals("MATCHED", result.get(0).getConclusion());
        assertEquals(506L, result.get(0).getBillId());
    }

    @Test
    void crossBatchCommittedSourceKeyMatchesOutsideTimeWindow() {
        String hash = "a".repeat(64);
        BillBatchRow current = row(1, hash);
        current.setId(80L);
        when(rowMapper.selectList(any())).thenReturn(List.of(current));
        String key = cn.hutool.crypto.digest.DigestUtil.sha256Hex("1|1|" + hash);
        BillBatchRow linked = new BillBatchRow();
        linked.setId(81L);
        linked.setBatchId(88L);
        linked.setUserId(1L);
        linked.setLedgerId(LEDGER);
        linked.setRowNo(2);
        linked.setCommittedSourceKey(key);
        linked.setBillId(701L);
        when(rowMapper.selectByCommittedSourceKey(eq(1L), eq(1L), eq(key), eq(80L), eq(2)))
                .thenReturn(List.of(linked));
        when(billMapper.selectByIdIncludingDeleted(701L, LEDGER)).thenReturn(bill(701L, false, null));

        List<BillSourceReconcileVO> result = service.reconcileSources(LEDGER, BATCH, List.of(1));

        assertEquals("MATCHED", result.get(0).getConclusion());
        assertEquals(701L, result.get(0).getBillId());
        verify(billMapper, never()).selectSourceReconcileCandidates(any(), any(), any(), anyInt());
    }

    @Test
    void crossBatchDeletedBillIsNotReinsertable() {
        String hash = "b".repeat(64);
        BillBatchRow current = row(1, hash);
        current.setId(80L);
        when(rowMapper.selectList(any())).thenReturn(List.of(current));
        String key = cn.hutool.crypto.digest.DigestUtil.sha256Hex("1|1|" + hash);
        BillBatchRow linked = new BillBatchRow();
        linked.setId(81L);
        linked.setCommittedSourceKey(key);
        linked.setBillId(702L);
        when(rowMapper.selectByCommittedSourceKey(eq(1L), eq(1L), eq(key), eq(80L), eq(2)))
                .thenReturn(List.of(linked));
        when(billMapper.selectByIdIncludingDeleted(702L, LEDGER)).thenReturn(bill(702L, true, null));

        List<BillSourceReconcileVO> result = service.reconcileSources(LEDGER, BATCH, List.of(1));

        assertEquals("DELETED_SOURCE", result.get(0).getConclusion());
        assertEquals(null, result.get(0).getBillId());
    }

    @Test
    void multipleActiveMatchesIsAmbiguous() {
        String hash = "b".repeat(64);
        BillBatchRow row = row(1, hash);
        when(rowMapper.selectList(any())).thenReturn(List.of(row));
        String remark = "支付宝:测试|支付宝交易号:TXN1234567890|商家单号:M1|source-sha256:" + hash;
        when(billMapper.selectSourceReconcileCandidates(eq(LEDGER), any(), any(), eq(201)))
                .thenReturn(List.of(bill(503L, false, remark), bill(504L, false, remark)));

        List<BillSourceReconcileVO> result = service.reconcileSources(LEDGER, BATCH, List.of(1));

        assertEquals("AMBIGUOUS", result.get(0).getConclusion());
        assertEquals(null, result.get(0).getBillId());
    }

    @Test
    void deletedOnlyIsReportedWithoutBillId() {
        String hash = "c".repeat(64);
        BillBatchRow row = row(1, hash);
        when(rowMapper.selectList(any())).thenReturn(List.of(row));
        String remark = "支付宝:测试|支付宝交易号:TXN1234567890|商家单号:M1|source-sha256:" + hash;
        when(billMapper.selectSourceReconcileCandidates(eq(LEDGER), any(), any(), eq(201)))
                .thenReturn(List.of(bill(505L, true, remark)));

        List<BillSourceReconcileVO> result = service.reconcileSources(LEDGER, BATCH, List.of(1));

        assertEquals("DELETED_SOURCE", result.get(0).getConclusion());
        assertEquals(null, result.get(0).getBillId());
    }

    @Test
    void truncatedCandidatesDoNotAssertMatch() {
        BillBatchRow row = row(1, "d".repeat(64));
        when(rowMapper.selectList(any())).thenReturn(List.of(row));
        List<Bill> candidates = new java.util.ArrayList<>();
        for (int i = 0; i < 201; i++) {
            candidates.add(bill(600L + i, false, "no source format"));
        }
        when(billMapper.selectSourceReconcileCandidates(eq(LEDGER), any(), any(), eq(201)))
                .thenReturn(candidates);

        List<BillSourceReconcileVO> result = service.reconcileSources(LEDGER, BATCH, List.of(1));

        assertEquals("TRUNCATED", result.get(0).getConclusion());
        assertEquals(null, result.get(0).getBillId());
    }

    @Test
    void missingRowAndWrongLedgerAreConservative() {
        when(rowMapper.selectList(any())).thenReturn(List.of(row(1, "e".repeat(64))));
        List<BillSourceReconcileVO> missing = service.reconcileSources(LEDGER, BATCH, List.of(99));
        assertEquals("ROW_NOT_FOUND", missing.get(0).getConclusion());

        assertThrows(IllegalArgumentException.class,
                () -> service.reconcileSources(2L, BATCH, List.of(1)));
    }

    private BillBatchRow row(int rowNo, String hash) {
        BillBatchRow row = new BillBatchRow();
        row.setRowNo(rowNo);
        row.setBatchId(BATCH);
        row.setLedgerId(LEDGER);
        row.setSourceType("ALIPAY_DETAIL");
        row.setSourceAccountAlias("支付宝-本人主账号");
        row.setSourceRefHash(hash);
        row.setOccurredAt(LocalDateTime.of(2026, 10, 26, 18, 33, 19));
        return row;
    }

    private Bill bill(Long id, boolean deleted, String remark) {
        Bill bill = new Bill();
        bill.setId(id);
        bill.setLedgerId(LEDGER);
        bill.setDeleted(deleted);
        bill.setRemark(remark);
        return bill;
    }

    private static void inject(Object target, String field, Object value) {
        try {
            java.lang.reflect.Field f = target.getClass().getDeclaredField(field);
            f.setAccessible(true);
            f.set(target, value);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
