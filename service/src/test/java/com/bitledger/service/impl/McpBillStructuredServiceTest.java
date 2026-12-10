package com.bitledger.service.impl;

import com.bitledger.config.BillBatchProperties;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.pojo.bo.StructuredBillSubmitBO;
import com.bitledger.pojo.vo.BillBatchApplyVO;
import com.bitledger.service.BillBatchService;
import com.bitledger.service.LoginUserContext;
import com.bitledger.service.McpAuthResult;
import com.bitledger.service.McpTokenService;
import com.bitledger.utils.ServiceException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 本地整理结构化直接入账准入单测（不连库）：开关、Token 行锁、scope、账本、执行身份与回执查询。
 */
class McpBillStructuredServiceTest {

    private McpBillStructuredService service;
    private McpTokenService mcpTokenService;
    private BillBatchService billBatchService;
    private BillBatchProperties billBatchProperties;

    @BeforeEach
    void setUp() {
        service = new McpBillStructuredService();
        mcpTokenService = Mockito.mock(McpTokenService.class);
        billBatchService = Mockito.mock(BillBatchService.class);
        billBatchProperties = new BillBatchProperties();
        billBatchProperties.setEnabled(true);
        billBatchProperties.setStructuredEnabled(true);
        inject(service, "mcpTokenService", mcpTokenService);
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

    private StructuredBillSubmitBO bo() {
        StructuredBillSubmitBO bo = new StructuredBillSubmitBO();
        bo.setLedgerId(5L);
        bo.setRequestKey("structured-key-1");
        bo.setSourcePlatform("ALIPAY");
        bo.setSourceAccountRef("acct-redacted-1");
        StructuredBillSubmitBO.Item item = new StructuredBillSubmitBO.Item();
        item.setOccurredAt(LocalDateTime.of(2026, 10, 1, 10, 0, 0));
        item.setAmount(new BigDecimal("10.00"));
        item.setDirection(1);
        item.setCurrency("CNY");
        item.setCategoryId(3L);
        item.setWalletId(4L);
        item.setSourceRef("txn-1");
        bo.setRows(List.of(item));
        return bo;
    }

    private McpAuthResult auth(String scope) {
        return new McpAuthResult(9L, 1L, "tester", Set.of(5L), scope);
    }

    private ServiceException expect(Runnable action) {
        return assertThrows(ServiceException.class, action::run);
    }

    @Test
    void rejectsWhenStructuredSwitchDisabledBeforeTokenLock() {
        billBatchProperties.setStructuredEnabled(false);
        assertEquals(ErrorCodeConstants.MCP_STRUCTURED_DISABLED.getCode(),
                expect(() -> service.submit(9L, bo())).getCode());
        verify(mcpTokenService, never()).lockAndValidateToken(any());
    }

    @Test
    void rejectsInvalidMissingAndWrongScopeTokens() {
        when(mcpTokenService.lockAndValidateToken(9L)).thenReturn(null);
        assertEquals(ErrorCodeConstants.MCP_TOKEN_INVALID.getCode(),
                expect(() -> service.submit(9L, bo())).getCode());

        when(mcpTokenService.lockAndValidateToken(9L)).thenReturn(auth(McpAuthResult.SCOPE_BILL_APPLY));
        assertEquals(ErrorCodeConstants.MCP_SCOPE_FORBIDDEN.getCode(),
                expect(() -> service.submit(9L, bo())).getCode());

        when(mcpTokenService.lockAndValidateToken(9L)).thenReturn(auth(McpAuthResult.SCOPE_BILL_IMPORT));
        assertEquals(ErrorCodeConstants.MCP_SCOPE_FORBIDDEN.getCode(),
                expect(() -> service.submit(9L, bo())).getCode());
        verify(billBatchService, never()).submitStructured(any());
    }

    @Test
    void rejectsLedgerOutsideTokenBinding() {
        McpAuthResult auth = new McpAuthResult(9L, 1L, "tester", Set.of(6L), McpAuthResult.SCOPE_BILL_STRUCTURED);
        when(mcpTokenService.lockAndValidateToken(9L)).thenReturn(auth);
        assertEquals(ErrorCodeConstants.MCP_LEDGER_FORBIDDEN.getCode(),
                expect(() -> service.submit(9L, bo())).getCode());
        verify(billBatchService, never()).submitStructured(any());
    }

    @Test
    void submitsAndRevalidatesTokenAfterBatchWrite() {
        when(mcpTokenService.lockAndValidateToken(9L)).thenReturn(auth(McpAuthResult.SCOPE_BILL_STRUCTURED));
        BillBatchApplyVO vo = new BillBatchApplyVO();
        vo.setBatchId(77L);
        when(billBatchService.submitStructured(any())).thenReturn(vo);
        assertEquals(77L, service.submit(9L, bo()).getBatchId());
        verify(mcpTokenService, Mockito.times(2)).lockAndValidateToken(9L);
        verify(billBatchService).submitStructured(any());
    }

    @Test
    void receiptChecksScopeAndLedger() {
        when(mcpTokenService.revalidateToken(9L)).thenReturn(auth(McpAuthResult.SCOPE_BILL_APPLY));
        assertEquals(ErrorCodeConstants.MCP_SCOPE_FORBIDDEN.getCode(),
                expect(() -> service.receipt(9L, 5L, "structured-key-1")).getCode());

        McpAuthResult wrongLedger = new McpAuthResult(9L, 1L, "tester", Set.of(6L),
                McpAuthResult.SCOPE_BILL_STRUCTURED);
        when(mcpTokenService.revalidateToken(9L)).thenReturn(wrongLedger);
        assertEquals(ErrorCodeConstants.MCP_LEDGER_FORBIDDEN.getCode(),
                expect(() -> service.receipt(9L, 5L, "structured-key-1")).getCode());

        when(mcpTokenService.revalidateToken(9L)).thenReturn(auth(McpAuthResult.SCOPE_BILL_STRUCTURED));
        BillBatchApplyVO vo = new BillBatchApplyVO();
        vo.setRequestKey("structured-key-1");
        when(billBatchService.getStructuredReceipt(5L, "structured-key-1")).thenReturn(vo);
        assertEquals("structured-key-1", service.receipt(9L, 5L, "structured-key-1").getRequestKey());
    }
}
