package com.bitledger.mcp;

import com.bitledger.config.BillBatchProperties;
import com.bitledger.config.McpRequestContext;
import com.bitledger.config.McpWriteProperties;
import com.bitledger.pojo.vo.BillBatchUploadVO;
import com.bitledger.service.BillBatchService;
import com.bitledger.service.LedgerService;
import com.bitledger.service.McpAuthResult;
import com.bitledger.service.McpTokenService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * 上传 Servlet 的本地单元边界：开关/scope/前后复核/未知结果不回显批次。
 * 真实 HTTP/MySQL 链路见 {@code McpBillIngressHttpIT}。
 */
class BillBatchUploadServletTest {

    private BillBatchService billBatchService;
    private McpTokenService mcpTokenService;
    private BillBatchProperties properties;
    private McpWriteProperties writeProperties;
    private BillBatchUploadServlet servlet;
    private McpAuthResult auth;

    @BeforeEach
    void setUp() {
        billBatchService = Mockito.mock(BillBatchService.class);
        mcpTokenService = Mockito.mock(McpTokenService.class);
        LedgerService ledgerService = Mockito.mock(LedgerService.class);
        properties = new BillBatchProperties();
        properties.setEnabled(true);
        properties.setIngressEnabled(true);
        writeProperties = new McpWriteProperties();
        writeProperties.setEnabled(true);
        servlet = new BillBatchUploadServlet(billBatchService, ledgerService, mcpTokenService,
                properties, writeProperties, new ObjectMapper());
        auth = new McpAuthResult(9L, 1L, "tester", Set.of(5L), McpAuthResult.SCOPE_BILL_IMPORT);
        McpRequestContext.set(auth);
    }

    @AfterEach
    void tearDown() {
        McpRequestContext.clear();
    }

    @Test
    void disabledIngressReturns404() throws Exception {
        properties.setIngressEnabled(false);
        MockHttpServletResponse response = invoke(auth);
        assertEquals(404, response.getStatus());
    }

    @Test
    void missingAuthReturns401() throws Exception {
        McpRequestContext.clear();
        MockHttpServletResponse response = invoke(null);
        assertEquals(401, response.getStatus());
    }

    @Test
    void nonImportScopeReturns403() throws Exception {
        McpAuthResult draft = new McpAuthResult(9L, 1L, "tester", Set.of(5L), McpAuthResult.SCOPE_BILL_DRAFT);
        McpRequestContext.set(draft);
        when(mcpTokenService.revalidateToken(9L)).thenReturn(draft);
        MockHttpServletResponse response = invoke(draft);
        assertEquals(403, response.getStatus());
    }

    @Test
    void writeScopeCanUploadButReadTierAndGateFailClosed() throws Exception {
        // 新 write 档可上传建草稿（仍受 ingress 开关与总闸约束）
        McpAuthResult write = new McpAuthResult(9L, 1L, "tester", Set.of(5L), McpAuthResult.SCOPE_WRITE);
        McpRequestContext.set(write);
        when(mcpTokenService.revalidateToken(9L)).thenReturn(write);
        when(billBatchService.upload(any(), any(), eq(5L), any(), any())).thenReturn(uploaded());
        assertEquals(200, invoke(write).getStatus());

        // 新只读档不得上传
        McpAuthResult readV2 = new McpAuthResult(9L, 1L, "tester", Set.of(5L), McpAuthResult.SCOPE_READ_V2);
        McpRequestContext.set(readV2);
        when(mcpTokenService.revalidateToken(9L)).thenReturn(readV2);
        assertEquals(403, invoke(readV2).getStatus());

        // 总闸关闭：新旧任何可写 scope 都拒绝，且不读取 body
        writeProperties.setEnabled(false);
        McpRequestContext.set(auth);
        when(mcpTokenService.revalidateToken(9L)).thenReturn(auth);
        MockHttpServletResponse gateOff = invoke(auth);
        assertEquals(403, gateOff.getStatus());
        assertTrue(gateOff.getContentAsString(StandardCharsets.UTF_8).contains("write_disabled"));
    }

    @Test
    void revokedAfterUploadReturnsUnknownWithoutBatchContent() throws Exception {
        when(mcpTokenService.revalidateToken(9L)).thenReturn(auth).thenReturn(null);
        BillBatchUploadVO vo = uploaded();
        when(billBatchService.upload(any(), any(), eq(5L), any(), any())).thenReturn(vo);

        MockHttpServletResponse response = invoke(auth);
        assertEquals(409, response.getStatus());
        String body = response.getContentAsString(StandardCharsets.UTF_8);
        assertTrue(body.contains("result_unknown"));
        assertTrue(body.contains("\"requestKey\""));
        assertFalse(body.contains("\"batchId\""));
    }

    @Test
    void successReturnsStringBatchIdAndNoAmounts() throws Exception {
        when(mcpTokenService.revalidateToken(9L)).thenReturn(auth);
        BillBatchUploadVO vo = uploaded();
        when(billBatchService.upload(any(), any(), eq(5L), any(), any())).thenReturn(vo);

        MockHttpServletResponse response = invoke(auth);
        assertEquals(200, response.getStatus());
        String body = response.getContentAsString(StandardCharsets.UTF_8);
        assertTrue(body.contains("\"batchId\":\"9007199254740995\""));
        assertTrue(body.contains("\"ledgerId\":\"9007199254740993\""));
        assertFalse(body.contains("incomeAmount"));
        assertFalse(body.contains("expenseAmount"));
    }

    @Test
    void encodedChineseFilenameIsDecodedBeforeService() throws Exception {
        when(mcpTokenService.revalidateToken(9L)).thenReturn(auth);
        ArgumentCaptor<String> filename = ArgumentCaptor.forClass(String.class);
        when(billBatchService.upload(any(), filename.capture(), eq(5L), any(), any())).thenReturn(uploaded());

        String encoded = URLEncoder.encode("支付宝合成.csv", StandardCharsets.UTF_8);
        MockHttpServletResponse response = invoke(auth, encoded);
        assertEquals(200, response.getStatus());
        assertEquals("支付宝合成.csv", filename.getValue());
    }

    private MockHttpServletResponse invoke(McpAuthResult ignored) throws Exception {
        return invoke(ignored, "synthetic.csv");
    }

    private MockHttpServletResponse invoke(McpAuthResult ignored, String filename) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", BillBatchUploadServlet.UPLOAD_PATH);
        request.setParameter("ledgerId", "5");
        request.setParameter("sourceAccountAlias", "合成账户");
        request.setParameter("requestKey", "unit-key-1");
        request.addHeader("X-Bill-Filename", filename);
        request.setContentType("application/octet-stream");
        request.setContent("a,b,c\n".getBytes(StandardCharsets.UTF_8));
        MockHttpServletResponse response = new MockHttpServletResponse();
        servlet.doPost(request, response);
        return response;
    }

    private BillBatchUploadVO uploaded() {
        BillBatchUploadVO vo = new BillBatchUploadVO();
        vo.setBatchId(9007199254740995L);
        vo.setLedgerId(9007199254740993L);
        vo.setSourceType("ALIPAY_DETAIL");
        vo.setSourceAccountAlias("合成账户");
        vo.setVersion(1);
        vo.setContentHash("hash");
        vo.setTotalRows(1);
        vo.setReadyRows(0);
        vo.setPendingRows(1);
        vo.setExcludedRows(0);
        vo.setIncomeAmount(java.math.BigDecimal.ONE);
        vo.setExpenseAmount(java.math.BigDecimal.TEN);
        return vo;
    }
}
