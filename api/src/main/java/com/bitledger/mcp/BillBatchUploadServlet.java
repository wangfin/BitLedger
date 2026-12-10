package com.bitledger.mcp;

import com.bitledger.config.BillBatchProperties;
import com.bitledger.config.McpRequestContext;
import com.bitledger.config.McpWriteProperties;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.pojo.vo.BillBatchUploadVO;
import com.bitledger.service.BillBatchService;
import com.bitledger.service.LedgerService;
import com.bitledger.service.LoginUserContext;
import com.bitledger.service.McpAuthResult;
import com.bitledger.service.McpTokenService;
import com.bitledger.utils.GlobalErrorCodeConstants;
import com.bitledger.utils.ServiceException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 本地受限接入：MCP 授权 Token 的独立二进制上传入口（不新增 JWT 上传语义）。
 * <p>旧 {@code bill_import}/精确选集 scope 或新 {@code write} 档、独立 ingress 开关、读写总闸、授权账本可用；只创建草稿，不入账。
 * <p>请求：`POST /mcp/bill-batch/upload?ledgerId=...&sourceAccountAlias=...&requestKey=...`
 * + `Authorization: Bearer <MCP Token>` + 原始字节 body（非 multipart，不落临时盘）。
 * <p>响应：最小批次头（batchId 字符串/版本/摘要/计数/过期时间）；不返回来源行、交易号、账号、完整备注、金额或文件路径。
 */
public class BillBatchUploadServlet extends HttpServlet {

    public static final String UPLOAD_PATH = "/mcp/bill-batch/upload";

    private static final Logger log = LoggerFactory.getLogger(BillBatchUploadServlet.class);

    private static final int MAX_UPLOAD_BYTES = 1024 * 1024;
    private static final int MAX_PDF_UPLOAD_BYTES = 5 * 1024 * 1024;
    private static final int READ_BUFFER = 8192;
    private static final int MAX_FILENAME_LENGTH = 255;
    private static final int MAX_REQUEST_KEY_LENGTH = 64;
    private static final int MAX_ALIAS_LENGTH = 64;

    private final BillBatchService billBatchService;
    private final LedgerService ledgerService;
    private final McpTokenService mcpTokenService;
    private final BillBatchProperties billBatchProperties;
    private final McpWriteProperties mcpWriteProperties;
    private final ObjectMapper objectMapper;

    public BillBatchUploadServlet(BillBatchService billBatchService,
                                  LedgerService ledgerService,
                                  McpTokenService mcpTokenService,
                                  BillBatchProperties billBatchProperties,
                                  McpWriteProperties mcpWriteProperties,
                                  ObjectMapper objectMapper) {
        this.billBatchService = billBatchService;
        this.ledgerService = ledgerService;
        this.mcpTokenService = mcpTokenService;
        this.billBatchProperties = billBatchProperties;
        this.mcpWriteProperties = mcpWriteProperties;
        this.objectMapper = objectMapper;
    }

    @Override
    protected void doPost(HttpServletRequest request, HttpServletResponse response) throws IOException {
        if (!billBatchProperties.isEnabled() || !billBatchProperties.isIngressEnabled()) {
            writeError(response, HttpServletResponse.SC_NOT_FOUND, "not_found", null, null);
            return;
        }
        McpAuthResult auth = McpRequestContext.get();
        if (auth == null) {
            writeError(response, HttpServletResponse.SC_UNAUTHORIZED, "unauthorized", null, null);
            return;
        }
        McpAuthResult fresh = mcpTokenService.revalidateToken(auth.getTokenId());
        if (fresh == null) {
            writeError(response, HttpServletResponse.SC_UNAUTHORIZED, "token_invalid", null, null);
            return;
        }
        if (!fresh.isBillIngressWriteAllowed()) {
            writeError(response, HttpServletResponse.SC_FORBIDDEN, "scope_forbidden", null, null);
            return;
        }
        // 读写总闸：显式关闭时阻断上传建草稿准入（fail-closed，且不打开任何原本关闭的旧路径）
        if (!mcpWriteProperties.isEnabled()) {
            writeError(response, HttpServletResponse.SC_FORBIDDEN, "write_disabled", null, null);
            return;
        }
        Long ledgerId = parseLong(request.getParameter("ledgerId"));
        if (ledgerId == null) {
            writeError(response, HttpServletResponse.SC_BAD_REQUEST, "invalid_ledger_id", null, null);
            return;
        }
        String alias = trimToNull(request.getParameter("sourceAccountAlias"));
        if (alias == null || alias.length() > MAX_ALIAS_LENGTH) {
            writeError(response, HttpServletResponse.SC_BAD_REQUEST, "invalid_source_alias", null, null);
            return;
        }
        String requestKey = trimToNull(request.getParameter("requestKey"));
        if (requestKey == null || requestKey.length() > MAX_REQUEST_KEY_LENGTH) {
            writeError(response, HttpServletResponse.SC_BAD_REQUEST, "invalid_request_key", null, null);
            return;
        }
        String filename = sanitizeFilename(request.getHeader("X-Bill-Filename"));

        long contentLength = request.getContentLengthLong();
        if (contentLength > MAX_PDF_UPLOAD_BYTES) {
            writeError(response, HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE, "file_too_large", null, requestKey);
            return;
        }

        LoginUserContext.LoginUser previous = LoginUserContext.get();
        LoginUserContext.set(new LoginUserContext.LoginUser(fresh.getUserId(), fresh.getUsername()));
        try {
            // 归属/授权在读 body 前拒绝，避免无效请求读取用户文件
            if (!fresh.isLedgerAuthorized(ledgerId)) {
                writeError(response, HttpServletResponse.SC_FORBIDDEN, "ledger_forbidden", null, requestKey);
                return;
            }
            ledgerService.validateLedgerOwner(ledgerId);

            byte[] bytes = readBounded(request.getInputStream(), MAX_PDF_UPLOAD_BYTES);
            if (bytes == null) {
                writeError(response, HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE, "file_too_large", null, requestKey);
                return;
            }
            if (bytes.length == 0) {
                writeError(response, HttpServletResponse.SC_BAD_REQUEST, "file_empty", null, requestKey);
                return;
            }
            boolean pdf = isPdfMagic(bytes);
            if (!pdf && bytes.length > MAX_UPLOAD_BYTES) {
                writeError(response, HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE, "file_too_large", null, requestKey);
                return;
            }

            BillBatchUploadVO vo = billBatchService.upload(bytes, filename, ledgerId, alias, requestKey);
            // 上传成功后再复核 Token：撤销/过期后不回显批次内容；批次可能已经创建，按未知结果返回请求键
            if (mcpTokenService.revalidateToken(fresh.getTokenId()) == null) {
                writeUnknown(response, requestKey);
                return;
            }
            writeSuccess(response, vo, requestKey);
            log.info("[billBatchIngress] upload ok tokenId={} userId={} ledgerId={} batchId={} version={}",
                    fresh.getTokenId(), fresh.getUserId(), ledgerId, vo.getBatchId(), vo.getVersion());
        } catch (ServiceException e) {
            writeError(response, statusFor(e), e.getMessage(), e.getCode(), requestKey);
        } catch (IOException e) {
            // body 读取失败：未进入业务上传，不声称已建批
            writeError(response, HttpServletResponse.SC_BAD_REQUEST, "request_read_failed", null, requestKey);
        } catch (Exception e) {
            // 上传后响应/未知异常：可能已建草稿，必须让客户端用同一 requestKey 恢复，不冒称未建批
            log.error("[billBatchIngress] upload uncertain tokenId={} ledgerId={}", fresh.getTokenId(), ledgerId, e);
            writeUnknown(response, requestKey);
        } finally {
            if (previous == null) {
                LoginUserContext.clear();
            } else {
                LoginUserContext.set(previous);
            }
        }
    }

    private byte[] readBounded(InputStream input, int maxBytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[READ_BUFFER];
        int total = 0;
        int read;
        while ((read = input.read(buffer)) != -1) {
            total += read;
            if (total > maxBytes) {
                return null;
            }
            out.write(buffer, 0, read);
        }
        return out.toByteArray();
    }

    private static boolean isPdfMagic(byte[] bytes) {
        return bytes != null && bytes.length >= 5
                && bytes[0] == '%' && bytes[1] == 'P' && bytes[2] == 'D' && bytes[3] == 'F' && bytes[4] == '-';
    }

    private void writeSuccess(HttpServletResponse response, BillBatchUploadVO vo, String requestKey) throws IOException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", "ok");
        body.put("requestKey", requestKey);
        body.put("batchId", String.valueOf(vo.getBatchId()));
        body.put("ledgerId", String.valueOf(vo.getLedgerId()));
        body.put("sourceType", vo.getSourceType());
        body.put("sourceAccountAlias", vo.getSourceAccountAlias());
        body.put("version", vo.getVersion());
        body.put("contentHash", vo.getContentHash());
        body.put("totalRows", vo.getTotalRows());
        body.put("readyRows", vo.getReadyRows());
        body.put("pendingRows", vo.getPendingRows());
        body.put("excludedRows", vo.getExcludedRows());
        body.put("expiresTime", vo.getExpiresTime() == null ? null : vo.getExpiresTime().toString());
        writeJson(response, HttpServletResponse.SC_OK, body);
    }

    private void writeUnknown(HttpServletResponse response, String requestKey) throws IOException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", "unknown");
        body.put("error", "result_unknown");
        body.put("requestKey", requestKey);
        body.put("message", "上传结果不确定：草稿可能已创建，请勿换键重建，使用同一 requestKey 或站内批次列表核对");
        writeJson(response, HttpServletResponse.SC_CONFLICT, body);
    }

    private void writeError(HttpServletResponse response, int status, String error, Integer code, String requestKey)
            throws IOException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", "error");
        body.put("error", error);
        if (code != null) {
            body.put("code", code);
        }
        if (requestKey != null) {
            body.put("requestKey", requestKey);
        }
        writeJson(response, status, body);
    }

    private void writeJson(HttpServletResponse response, int status, Map<String, Object> body) throws IOException {
        response.setStatus(status);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write(objectMapper.writeValueAsString(body));
    }

    private int statusFor(ServiceException e) {
        Integer code = e.getCode();
        if (code == null) {
            return HttpServletResponse.SC_BAD_REQUEST;
        }
        if (code.equals(ErrorCodeConstants.BILL_BATCH_REQUEST_CONFLICT.getCode())) {
            return HttpServletResponse.SC_CONFLICT;
        }
        if (code.equals(ErrorCodeConstants.BILL_BATCH_NOT_EXISTS.getCode())
                || code.equals(ErrorCodeConstants.LEDGER_NOT_EXISTS.getCode())) {
            return HttpServletResponse.SC_NOT_FOUND;
        }
        if (code.equals(ErrorCodeConstants.MCP_LEDGER_FORBIDDEN.getCode())
                || code.equals(GlobalErrorCodeConstants.FORBIDDEN.getCode())) {
            return HttpServletResponse.SC_FORBIDDEN;
        }
        return HttpServletResponse.SC_BAD_REQUEST;
    }

    private Long parseLong(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Long.parseLong(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private String sanitizeFilename(String value) {
        if (value == null) {
            return "upload";
        }
        String name = value;
        try {
            name = URLDecoder.decode(value, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException ignored) {
            // 非法百分号编码按原值处理，不因文件名头 500
        }
        name = name.replace('\\', '/');
        int slash = name.lastIndexOf('/');
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        name = name.replace("\r", "").replace("\n", "").trim();
        if (name.isEmpty()) {
            return "upload";
        }
        return name.length() > MAX_FILENAME_LENGTH ? name.substring(0, MAX_FILENAME_LENGTH) : name;
    }
}
