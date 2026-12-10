package com.bitledger.service.impl;

import com.bitledger.config.BillBatchProperties;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.mapper.BillBatchMapper;
import com.bitledger.pojo.BillBatch;
import com.bitledger.pojo.bo.BillBatchConfirmBO;
import com.bitledger.pojo.vo.BillBatchVO;
import com.bitledger.service.BillBatchService;
import com.bitledger.service.LoginUserContext;
import com.bitledger.service.McpAuthResult;
import com.bitledger.service.McpTokenService;
import com.bitledger.utils.ServiceException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * MCP 自主导入金融写准入单测（不连库）。
 * <p>覆盖：独立开关、scope、Token 复核、跨 owner、未授权账本、二次复核、业务异常原样抛出、
 * 准入后未知异常必须返回“结果不确定”而非声称未入账。
 */
class McpBillCommitServiceTest {

    private McpBillCommitService service;
    private McpTokenService mcpTokenService;
    private BillBatchMapper billBatchMapper;
    private BillBatchService billBatchService;
    private BillBatchProperties billBatchProperties;

    @BeforeEach
    void setUp() {
        service = new McpBillCommitService();
        mcpTokenService = Mockito.mock(McpTokenService.class);
        billBatchMapper = Mockito.mock(BillBatchMapper.class);
        billBatchService = Mockito.mock(BillBatchService.class);
        billBatchProperties = new BillBatchProperties();
        billBatchProperties.setEnabled(true);
        billBatchProperties.setAutonomousEnabled(true);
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

    private BillBatchConfirmBO confirmBO() {
        BillBatchConfirmBO bo = new BillBatchConfirmBO();
        bo.setBatchId(77L);
        bo.setExpectedVersion(2);
        bo.setContentHash("hash");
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

    private ServiceException expectCommitError(Runnable action) {
        return assertThrows(ServiceException.class, action::run);
    }

    @Test
    void rejectsWhenAutonomousDisabledBeforeAnyLock() {
        billBatchProperties.setAutonomousEnabled(false);
        ServiceException ex = expectCommitError(() -> service.commit(9L, confirmBO()));
        assertEquals(ErrorCodeConstants.MCP_AUTONOMOUS_DISABLED.getCode(), ex.getCode());
        verify(mcpTokenService, never()).lockAndValidateToken(any());
    }

    @Test
    void rejectsInvalidOrNonImportToken() {
        when(mcpTokenService.lockAndValidateToken(9L)).thenReturn(null);
        assertEquals(ErrorCodeConstants.MCP_TOKEN_INVALID.getCode(),
                expectCommitError(() -> service.commit(9L, confirmBO())).getCode());

        when(mcpTokenService.lockAndValidateToken(9L)).thenReturn(auth(McpAuthResult.SCOPE_BILL_DRAFT));
        assertEquals(ErrorCodeConstants.MCP_SCOPE_FORBIDDEN.getCode(),
                expectCommitError(() -> service.commit(9L, confirmBO())).getCode());
        verify(billBatchService, never()).confirm(any());
    }

    @Test
    void rejectsCrossOwnerAndUnauthorizedLedger() {
        when(mcpTokenService.lockAndValidateToken(9L)).thenReturn(auth(McpAuthResult.SCOPE_BILL_IMPORT));
        BillBatch otherOwner = batch();
        otherOwner.setUserId(2L);
        when(billBatchMapper.selectByIdForUpdate(77L)).thenReturn(otherOwner);
        assertEquals(ErrorCodeConstants.BILL_BATCH_NOT_EXISTS.getCode(),
                expectCommitError(() -> service.commit(9L, confirmBO())).getCode());

        BillBatch otherLedger = batch();
        otherLedger.setLedgerId(6L);
        when(billBatchMapper.selectByIdForUpdate(77L)).thenReturn(otherLedger);
        assertEquals(ErrorCodeConstants.MCP_LEDGER_FORBIDDEN.getCode(),
                expectCommitError(() -> service.commit(9L, confirmBO())).getCode());
        verify(billBatchService, never()).confirm(any());
    }

    @Test
    void rejectsWhenTokenRevokedAfterBatchLock() {
        when(mcpTokenService.lockAndValidateToken(9L))
                .thenReturn(auth(McpAuthResult.SCOPE_BILL_IMPORT))
                .thenReturn(null);
        when(billBatchMapper.selectByIdForUpdate(77L)).thenReturn(batch());
        assertEquals(ErrorCodeConstants.MCP_TOKEN_INVALID.getCode(),
                expectCommitError(() -> service.commit(9L, confirmBO())).getCode());
        verify(billBatchService, never()).confirm(any());
    }

    @Test
    void admittedCommitReusesConfirmAndRestoresLoginContext() {
        when(mcpTokenService.lockAndValidateToken(9L)).thenReturn(auth(McpAuthResult.SCOPE_BILL_IMPORT));
        when(billBatchMapper.selectByIdForUpdate(77L)).thenReturn(batch());
        BillBatchVO submitted = new BillBatchVO();
        submitted.setId(77L);
        submitted.setStatus(1);
        submitted.setReceipt("receipt");
        when(billBatchService.confirm(any())).thenReturn(submitted);
        LoginUserContext.set(new LoginUserContext.LoginUser(3L, "outer"));

        BillBatchVO result = service.commit(9L, confirmBO());

        assertSame(submitted, result);
        verify(billBatchService).confirm(eq(confirmBO()));
        // 外层执行身份恢复，不串到后续工具调用
        assertEquals(3L, LoginUserContext.getUserId());
    }

    @Test
    void admittedBusinessRejectionPropagatesUnchanged() {
        when(mcpTokenService.lockAndValidateToken(9L)).thenReturn(auth(McpAuthResult.SCOPE_BILL_IMPORT));
        when(billBatchMapper.selectByIdForUpdate(77L)).thenReturn(batch());
        when(billBatchService.confirm(any())).thenThrow(new ServiceException(ErrorCodeConstants.BILL_BATCH_VERSION_STALE));
        assertEquals(ErrorCodeConstants.BILL_BATCH_VERSION_STALE.getCode(),
                expectCommitError(() -> service.commit(9L, confirmBO())).getCode());
    }

    @Test
    void admittedUnknownFailureReportsUncertainResult() {
        when(mcpTokenService.lockAndValidateToken(9L)).thenReturn(auth(McpAuthResult.SCOPE_BILL_IMPORT));
        when(billBatchMapper.selectByIdForUpdate(77L)).thenReturn(batch());
        when(billBatchService.confirm(any())).thenThrow(new IllegalStateException("connection lost after commit"));
        assertEquals(ErrorCodeConstants.MCP_COMMIT_RESULT_UNKNOWN.getCode(),
                expectCommitError(() -> service.commit(9L, confirmBO())).getCode());
    }
}
