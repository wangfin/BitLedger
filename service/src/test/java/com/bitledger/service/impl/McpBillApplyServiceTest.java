package com.bitledger.service.impl;

import com.bitledger.config.BillBatchProperties;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.mapper.BillBatchMapper;
import com.bitledger.pojo.BillBatch;
import com.bitledger.pojo.bo.BillBatchApplyBO;
import com.bitledger.pojo.vo.BillBatchApplyVO;
import com.bitledger.service.BillBatchService;
import com.bitledger.service.LoginUserContext;
import com.bitledger.service.McpAuthResult;
import com.bitledger.service.McpTokenService;
import com.bitledger.utils.ServiceException;
import cn.hutool.json.JSONUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * MCP 精确选集入账准入单测（不连库）：开关/scope/Token 复核/跨 owner/账本/例外开关/失败语义。
 */
class McpBillApplyServiceTest {

    private McpBillApplyService service;
    private McpTokenService mcpTokenService;
    private BillBatchMapper billBatchMapper;
    private BillBatchService billBatchService;
    private BillBatchProperties billBatchProperties;

    @BeforeEach
    void setUp() {
        service = new McpBillApplyService();
        mcpTokenService = Mockito.mock(McpTokenService.class);
        billBatchMapper = Mockito.mock(BillBatchMapper.class);
        billBatchService = Mockito.mock(BillBatchService.class);
        billBatchProperties = new BillBatchProperties();
        billBatchProperties.setEnabled(true);
        billBatchProperties.setFastApplyEnabled(true);
        billBatchProperties.setUnknownTypeExceptionEnabled(true);
        inject(service, "mcpTokenService", mcpTokenService);
        inject(service, "billBatchMapper", billBatchMapper);
        inject(service, "billBatchService", billBatchService);
        inject(service, "billBatchProperties", billBatchProperties);
    }

    @AfterEach
    void tearDown() {
        LoginUserContext.clear();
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

    private BillBatchApplyBO applyBO(String exception) {
        BillBatchApplyBO bo = new BillBatchApplyBO();
        bo.setBatchId(77L);
        bo.setExpectedVersion(2);
        bo.setContentHash("hash");
        bo.setRequestKey("apply-1");
        BillBatchApplyBO.Item item = new BillBatchApplyBO.Item();
        item.setRowNo(1);
        item.setCategoryId(3L);
        item.setWalletId(4L);
        item.setException(exception);
        bo.setRows(List.of(item));
        return bo;
    }

    private BillBatch batch() {
        BillBatch batch = new BillBatch();
        batch.setId(77L);
        batch.setUserId(1L);
        batch.setLedgerId(5L);
        return batch;
    }

    private McpAuthResult auth(String scope) {
        return new McpAuthResult(9L, 1L, "tester", Set.of(5L), scope);
    }

    private ServiceException expect(Runnable action) {
        return assertThrows(ServiceException.class, action::run);
    }

    @Test
    void rejectsWhenFastApplyDisabledBeforeAnyLock() {
        billBatchProperties.setFastApplyEnabled(false);
        assertEquals(ErrorCodeConstants.MCP_FAST_APPLY_DISABLED.getCode(),
                expect(() -> service.apply(9L, applyBO(null))).getCode());
        verify(mcpTokenService, never()).lockAndValidateToken(any());
    }

    @Test
    void oldImportAndDraftScopesCannotCallNewApply() {
        when(mcpTokenService.lockAndValidateToken(9L)).thenReturn(null);
        assertEquals(ErrorCodeConstants.MCP_TOKEN_INVALID.getCode(),
                expect(() -> service.apply(9L, applyBO(null))).getCode());

        when(mcpTokenService.lockAndValidateToken(9L)).thenReturn(auth(McpAuthResult.SCOPE_BILL_IMPORT));
        assertEquals(ErrorCodeConstants.MCP_SCOPE_FORBIDDEN.getCode(),
                expect(() -> service.apply(9L, applyBO(null))).getCode());
        when(mcpTokenService.lockAndValidateToken(9L)).thenReturn(auth(McpAuthResult.SCOPE_BILL_DRAFT));
        assertEquals(ErrorCodeConstants.MCP_SCOPE_FORBIDDEN.getCode(),
                expect(() -> service.apply(9L, applyBO(null))).getCode());
        verify(billBatchService, never()).applySelected(any());
    }

    @Test
    void exceptionSelectionRequiresExceptionScopeAndSwitch() {
        when(mcpTokenService.lockAndValidateToken(9L)).thenReturn(auth(McpAuthResult.SCOPE_BILL_APPLY));
        assertEquals(ErrorCodeConstants.MCP_UNKNOWN_TYPE_EXCEPTION_DISABLED.getCode(),
                expect(() -> service.apply(9L, applyBO("CASH_REWARD"))).getCode());

        when(mcpTokenService.lockAndValidateToken(9L)).thenReturn(auth(McpAuthResult.SCOPE_BILL_APPLY_EXCEPTION));
        billBatchProperties.setUnknownTypeExceptionEnabled(false);
        assertEquals(ErrorCodeConstants.MCP_UNKNOWN_TYPE_EXCEPTION_DISABLED.getCode(),
                expect(() -> service.apply(9L, applyBO("CASH_REWARD"))).getCode());
        billBatchProperties.setUnknownTypeExceptionEnabled(true);
        verify(billBatchService, never()).applySelected(any());
    }

    @Test
    void rejectsCrossOwnerAndUnauthorizedLedger() {
        when(mcpTokenService.lockAndValidateToken(9L)).thenReturn(auth(McpAuthResult.SCOPE_BILL_APPLY));
        BillBatch otherOwner = batch();
        otherOwner.setUserId(2L);
        when(billBatchMapper.selectByIdForUpdate(77L)).thenReturn(otherOwner);
        assertEquals(ErrorCodeConstants.BILL_BATCH_NOT_EXISTS.getCode(),
                expect(() -> service.apply(9L, applyBO(null))).getCode());

        BillBatch otherLedger = batch();
        otherLedger.setLedgerId(6L);
        when(billBatchMapper.selectByIdForUpdate(77L)).thenReturn(otherLedger);
        assertEquals(ErrorCodeConstants.MCP_LEDGER_FORBIDDEN.getCode(),
                expect(() -> service.apply(9L, applyBO(null))).getCode());
        verify(billBatchService, never()).applySelected(any());
    }

    @Test
    void rejectsWhenTokenRevokedAfterBatchLock() {
        when(mcpTokenService.lockAndValidateToken(9L))
                .thenReturn(auth(McpAuthResult.SCOPE_BILL_APPLY_EXCEPTION))
                .thenReturn(null);
        when(billBatchMapper.selectByIdForUpdate(77L)).thenReturn(batch());
        assertEquals(ErrorCodeConstants.MCP_TOKEN_INVALID.getCode(),
                expect(() -> service.apply(9L, applyBO("SUBSCRIPTION"))).getCode());
        verify(billBatchService, never()).applySelected(any());
    }

    @Test
    void admittedApplyCarriesServerComputedExceptionPermission() {
        when(mcpTokenService.lockAndValidateToken(9L)).thenReturn(auth(McpAuthResult.SCOPE_BILL_APPLY_EXCEPTION));
        when(billBatchMapper.selectByIdForUpdate(77L)).thenReturn(batch());
        BillBatchApplyVO vo = new BillBatchApplyVO();
        vo.setBatchId(77L);
        when(billBatchService.applySelected(any())).thenReturn(vo);
        LoginUserContext.set(new LoginUserContext.LoginUser(3L, "outer"));

        BillBatchApplyVO result = service.apply(9L, applyBO("CASH_REWARD"));

        assertSame(vo, result);
        ArgumentCaptor<BillBatchApplyBO> captor = ArgumentCaptor.forClass(BillBatchApplyBO.class);
        verify(billBatchService).applySelected(captor.capture());
        assertTrue(captor.getValue().getAllowUnknownTypeException());
        assertEquals(3L, LoginUserContext.getUserId());

        // bill_apply（无例外）即使请求未标 exception，也不得获得例外能力
        when(mcpTokenService.lockAndValidateToken(9L)).thenReturn(auth(McpAuthResult.SCOPE_BILL_APPLY));
        service.apply(9L, applyBO(null));
        verify(billBatchService, Mockito.times(2)).applySelected(captor.capture());
        List<BillBatchApplyBO> captured = captor.getAllValues();
        assertFalse(captured.get(captured.size() - 1).getAllowUnknownTypeException());
    }

    @Test
    void compactReceiptKeepsTwoThousandWorstCaseRowsUnderTextLimit() {
        List<BillBatchApplyVO.RowResult> mixed = new ArrayList<>();
        long baseBillId = 9_000_000_000_000_000_000L;
        for (int i = 1; i <= 2000; i++) {
            BillBatchApplyVO.RowResult row = new BillBatchApplyVO.RowResult();
            row.setRowNo(i);
            switch (i % 3) {
                case 0 -> {
                    row.setResult("WRITTEN");
                    row.setReasonCode("COMMITTED");
                    row.setReasonText("已通过精确选集入账");
                    row.setBillId(baseBillId + i);
                }
                case 1 -> {
                    row.setResult("NOT_ELIGIBLE");
                    row.setReasonCode("UNKNOWN_TYPE");
                    row.setReasonText("交易类型不明确或无普通收支白名单");
                }
                default -> {
                    row.setResult("REJECTED");
                    row.setReasonCode("HISTORY_SUSPECTED_OVERLAP");
                    row.setReasonText("限定窗口内存在同方向同金额既有账单，历史去重覆盖不明，拒绝自动写入");
                }
            }
            mixed.add(row);
        }
        Map<String, Object> receipt = worstCaseReceipt();
        BillBatchServiceImpl.putCompactApplyRows(receipt, mixed);
        String json = JSONUtil.toJsonStr(receipt);
        int bytes = json.getBytes(StandardCharsets.UTF_8).length;
        assertTrue(bytes < 60_000, "compact mixed receipt bytes=" + bytes);
        List<BillBatchApplyVO.RowResult> decoded = BillBatchServiceImpl.decodeApplyRows(JSONUtil.parseObj(json));
        assertEquals(2000, decoded.size());
        assertEquals(1, decoded.get(0).getRowNo());
        assertEquals("NOT_ELIGIBLE", decoded.get(0).getResult());
        assertEquals("UNKNOWN_TYPE", decoded.get(0).getReasonCode());
        assertEquals(baseBillId + 3, decoded.get(2).getBillId());
        assertEquals("HISTORY_SUSPECTED_OVERLAP", decoded.get(1).getReasonCode());

        // 全成功 2000 行 + 最长 19 位 billId（真实最坏写入分布）
        List<BillBatchApplyVO.RowResult> written = new ArrayList<>();
        for (int i = 1; i <= 2000; i++) {
            BillBatchApplyVO.RowResult row = new BillBatchApplyVO.RowResult();
            row.setRowNo(i);
            row.setResult("WRITTEN");
            row.setReasonCode("COMMITTED");
            row.setReasonText("已通过精确选集入账");
            row.setBillId(baseBillId + i);
            written.add(row);
        }
        Map<String, Object> writtenReceipt = worstCaseReceipt();
        BillBatchServiceImpl.putCompactApplyRows(writtenReceipt, written);
        String writtenJson = JSONUtil.toJsonStr(writtenReceipt);
        int writtenBytes = writtenJson.getBytes(StandardCharsets.UTF_8).length;
        assertTrue(writtenBytes < 60_000, "compact all-written receipt bytes=" + writtenBytes);
        List<BillBatchApplyVO.RowResult> writtenDecoded = BillBatchServiceImpl.decodeApplyRows(
                JSONUtil.parseObj(writtenJson));
        assertEquals(2000, writtenDecoded.size());
        assertEquals(baseBillId + 2000, writtenDecoded.get(1999).getBillId());
    }

    @Test
    void compactDecoderStillReadsLegacyVerboseApplyRows() {
        String legacy = "{\"type\":\"APPLY_SELECTED\",\"rows\":["
                + "{\"rowNo\":2,\"result\":\"ALREADY_COMMITTED\",\"reasonCode\":\"ALREADY_COMMITTED\","
                + "\"reasonText\":\"该行已有提交账单，不再重写\",\"billId\":\"9007199254740995\"},"
                + "{\"rowNo\":1,\"result\":\"WRITTEN\",\"reasonCode\":\"COMMITTED\","
                + "\"reasonText\":\"已通过精确选集入账\",\"billId\":9007199254740993}]}";
        List<BillBatchApplyVO.RowResult> rows = BillBatchServiceImpl.decodeApplyRows(JSONUtil.parseObj(legacy));
        assertEquals(2, rows.size());
        assertEquals(1, rows.get(0).getRowNo());
        assertEquals(9007199254740993L, rows.get(0).getBillId());
        assertEquals("ALREADY_COMMITTED", rows.get(1).getResult());
    }

    private Map<String, Object> worstCaseReceipt() {
        Map<String, Object> receipt = new LinkedHashMap<>();
        receipt.put("type", "APPLY_SELECTED");
        receipt.put("requestKey", "k".repeat(64));
        receipt.put("payloadHash", "a".repeat(64));
        receipt.put("batchId", 9007199254740993L);
        receipt.put("ledgerId", 9007199254740991L);
        receipt.put("version", 2000);
        receipt.put("submittedCount", 2000);
        receipt.put("incomeAmount", "199999.90");
        receipt.put("expenseAmount", "0.00");
        receipt.put("currency", "CNY");
        receipt.put("submittedTime", "2026-11-22T12:00:00");
        receipt.put("closed", true);
        receipt.put("fmt", 2);
        return receipt;
    }

    @Test
    void admittedBusinessRejectionPropagatesAndUnknownFailureIsUncertain() {
        when(mcpTokenService.lockAndValidateToken(9L)).thenReturn(auth(McpAuthResult.SCOPE_BILL_APPLY));
        when(billBatchMapper.selectByIdForUpdate(77L)).thenReturn(batch());
        when(billBatchService.applySelected(any()))
                .thenThrow(new ServiceException(ErrorCodeConstants.BILL_BATCH_VERSION_STALE));
        assertEquals(ErrorCodeConstants.BILL_BATCH_VERSION_STALE.getCode(),
                expect(() -> service.apply(9L, applyBO(null))).getCode());

        Mockito.doThrow(new IllegalStateException("connection lost"))
                .when(billBatchService).applySelected(any());
        assertEquals(ErrorCodeConstants.MCP_APPLY_RESULT_UNKNOWN.getCode(),
                expect(() -> service.apply(9L, applyBO(null))).getCode());
    }

    @Test
    void receiptRequiresApplyScopeAndRealOwner() {
        when(mcpTokenService.revalidateToken(9L)).thenReturn(auth(McpAuthResult.SCOPE_BILL_IMPORT));
        assertEquals(ErrorCodeConstants.MCP_SCOPE_FORBIDDEN.getCode(),
                expect(() -> service.receipt(9L, 77L, "apply-1")).getCode());

        when(mcpTokenService.revalidateToken(9L)).thenReturn(auth(McpAuthResult.SCOPE_BILL_APPLY));
        when(billBatchMapper.selectById(77L)).thenReturn(null);
        assertEquals(ErrorCodeConstants.BILL_BATCH_APPLY_RECEIPT_NOT_FOUND.getCode(),
                expect(() -> service.receipt(9L, 77L, "apply-1")).getCode());

        BillBatch other = batch();
        other.setUserId(2L);
        when(billBatchMapper.selectById(77L)).thenReturn(other);
        assertEquals(ErrorCodeConstants.BILL_BATCH_APPLY_RECEIPT_NOT_FOUND.getCode(),
                expect(() -> service.receipt(9L, 77L, "apply-1")).getCode());

        BillBatch own = batch();
        when(billBatchMapper.selectById(77L)).thenReturn(own);
        BillBatchApplyVO receipt = new BillBatchApplyVO();
        receipt.setBatchId(77L);
        when(billBatchService.getApplyReceipt(77L, "apply-1")).thenReturn(receipt);
        assertSame(receipt, service.receipt(9L, 77L, "apply-1"));
    }
}
