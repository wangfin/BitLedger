package com.bitledger.mcp;

import com.bitledger.config.BillRemarkRepairProperties;
import com.bitledger.config.McpRequestContext;
import com.bitledger.config.McpWriteProperties;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.pojo.bo.BillRemarkRepairItemBO;
import com.bitledger.pojo.vo.BillRemarkRepairReceiptVO;
import com.bitledger.service.BillRemarkRepairService;
import com.bitledger.service.LedgerService;
import com.bitledger.service.LoginUserContext;
import com.bitledger.service.McpAuthResult;
import com.bitledger.service.McpTokenService;
import com.bitledger.utils.GlobalErrorCodeConstants;
import com.bitledger.utils.ServiceException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 历史备注专用修复入口（固定同源、原备注修复 scope 或新 write 档、单账本、默认关闭、清单摘要绑定）。
 * <p>请求：{@code POST /mcp/bill-remark-repair/apply?ledgerId=...} + {@code Authorization: Bearer <MCP Token>}
 * + JSON 清单 {@code {"purpose":..,"manifestSha256":..,"rows":[{"batchId","rowNo","billId","sourceRefHash","remark"}]}}。
 * <p>只回 changed/skipped/conflicts 计数与行号/状态；不回备注内容、收款方、账号或交易标识。
 * <p>不读取原文件、不创建批次、不入账、不触发钱包/标签/回执。
 */
public class BillRemarkRepairServlet extends HttpServlet {

    public static final String APPLY_PATH = "/mcp/bill-remark-repair/apply";

    private static final Logger log = LoggerFactory.getLogger(BillRemarkRepairServlet.class);

    private static final int MAX_BODY_BYTES = 64 * 1024;
    private static final int READ_BUFFER = 8192;
    private static final int MAX_ROWS = 125;
    private static final Set<String> ROOT_FIELDS = Set.of("purpose", "manifestSha256", "rows");
    private static final Set<String> ROW_FIELDS =
            Set.of("batchId", "rowNo", "billId", "sourceRefHash", "remark");

    private final BillRemarkRepairService billRemarkRepairService;
    private final LedgerService ledgerService;
    private final McpTokenService mcpTokenService;
    private final BillRemarkRepairProperties billRemarkRepairProperties;
    private final McpWriteProperties mcpWriteProperties;
    private final ObjectMapper objectMapper;

    public BillRemarkRepairServlet(BillRemarkRepairService billRemarkRepairService,
                                   LedgerService ledgerService,
                                   McpTokenService mcpTokenService,
                                   BillRemarkRepairProperties billRemarkRepairProperties,
                                   McpWriteProperties mcpWriteProperties,
                                   ObjectMapper objectMapper) {
        this.billRemarkRepairService = billRemarkRepairService;
        this.ledgerService = ledgerService;
        this.mcpTokenService = mcpTokenService;
        this.billRemarkRepairProperties = billRemarkRepairProperties;
        this.mcpWriteProperties = mcpWriteProperties;
        this.objectMapper = objectMapper;
    }

    @Override
    protected void doPost(HttpServletRequest request, HttpServletResponse response) throws IOException {
        // 关闭时与不存在的端点一致，不暴露能力
        if (!billRemarkRepairProperties.isEnabled()) {
            writeError(response, HttpServletResponse.SC_NOT_FOUND, "not_found", null);
            return;
        }
        McpAuthResult auth = McpRequestContext.get();
        if (auth == null) {
            writeError(response, HttpServletResponse.SC_UNAUTHORIZED, "unauthorized", null);
            return;
        }
        McpAuthResult fresh = mcpTokenService.revalidateToken(auth.getTokenId());
        if (fresh == null) {
            writeError(response, HttpServletResponse.SC_UNAUTHORIZED, "token_invalid", null);
            return;
        }
        if (!fresh.isRemarkRepairExecAllowed()) {
            writeError(response, HttpServletResponse.SC_FORBIDDEN, "scope_forbidden", null);
            return;
        }
        // 读写总闸：显式关闭时阻断备注修复执行准入（清单摘要/单账本/行数限制仍由后续校验负责）
        if (!mcpWriteProperties.isEnabled()) {
            writeError(response, HttpServletResponse.SC_FORBIDDEN, "write_disabled", null);
            return;
        }
        Long ledgerId = parseLong(request.getParameter("ledgerId"));
        if (ledgerId == null) {
            writeError(response, HttpServletResponse.SC_BAD_REQUEST, "invalid_ledger_id", null);
            return;
        }

        LoginUserContext.LoginUser previous = LoginUserContext.get();
        LoginUserContext.set(new LoginUserContext.LoginUser(fresh.getUserId(), fresh.getUsername()));
        try {
            if (!fresh.isLedgerAuthorized(ledgerId)) {
                writeError(response, HttpServletResponse.SC_FORBIDDEN, "ledger_forbidden", null);
                return;
            }
            ledgerService.validateLedgerOwner(ledgerId);

            byte[] bytes = readBounded(request.getInputStream());
            if (bytes == null) {
                writeError(response, HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE, "body_too_large", null);
                return;
            }
            if (bytes.length == 0) {
                writeError(response, HttpServletResponse.SC_BAD_REQUEST, "body_empty", null);
                return;
            }
            JsonNode root;
            try {
                root = objectMapper.readTree(bytes);
            } catch (IOException e) {
                writeError(response, HttpServletResponse.SC_BAD_REQUEST, "invalid_json", null);
                return;
            }
            JsonNode purposeNode = root.get("purpose");
            JsonNode claimNode = root.get("manifestSha256");
            if (purposeNode == null || !purposeNode.isTextual()
                    || (claimNode != null && !claimNode.isNull() && !claimNode.isTextual())) {
                writeError(response, HttpServletResponse.SC_BAD_REQUEST, "invalid_manifest", null);
                return;
            }
            String purpose = purposeNode.asText();
            String claimSha = (claimNode == null || claimNode.isNull()) ? null : claimNode.asText();
            List<BillRemarkRepairItemBO> items = parseItems(root);
            if (items == null) {
                writeError(response, HttpServletResponse.SC_BAD_REQUEST, "invalid_manifest", null);
                return;
            }
            BillRemarkRepairReceiptVO receipt =
                    billRemarkRepairService.apply(ledgerId, purpose, claimSha, items);
            // 写入后再复核 Token：撤销/过期时不回显执行结果（重试幂等，只会 skipped）
            if (mcpTokenService.revalidateToken(fresh.getTokenId()) == null) {
                writeUnknown(response);
                return;
            }
            writeJson(response, HttpServletResponse.SC_OK, receipt);
            log.info("[billRemarkRepair] apply ok tokenId={} userId={} ledgerId={} purpose={} total={} changed={}"
                            + " skipped={} conflicts={}", fresh.getTokenId(), fresh.getUserId(), ledgerId, purpose,
                    receipt.getTotal(), receipt.getChanged(), receipt.getSkipped(), receipt.getConflicts());
        } catch (ServiceException e) {
            writeError(response, statusFor(e), e.getMessage(), e.getCode());
        } catch (IOException e) {
            writeError(response, HttpServletResponse.SC_BAD_REQUEST, "request_read_failed", null);
        } finally {
            if (previous == null) {
                LoginUserContext.clear();
            } else {
                LoginUserContext.set(previous);
            }
        }
    }

    private List<BillRemarkRepairItemBO> parseItems(JsonNode root) {
        if (root == null || !root.isObject()) {
            return null;
        }
        if (!hasOnlyFields(root, ROOT_FIELDS)) {
            return null;
        }
        JsonNode rows = root.get("rows");
        if (rows == null || !rows.isArray() || rows.isEmpty() || rows.size() > MAX_ROWS) {
            return null;
        }
        List<BillRemarkRepairItemBO> items = new ArrayList<>(rows.size());
        for (JsonNode row : rows) {
            if (row == null || !row.isObject() || !hasOnlyFields(row, ROW_FIELDS)) {
                return null;
            }
            JsonNode batchId = row.get("batchId");
            JsonNode rowNo = row.get("rowNo");
            JsonNode billId = row.get("billId");
            JsonNode hash = row.get("sourceRefHash");
            if (!isText(batchId) || !isText(billId) || !isText(hash)
                    || rowNo == null || !rowNo.isIntegralNumber() || !rowNo.canConvertToInt()) {
                return null;
            }
            BillRemarkRepairItemBO item = new BillRemarkRepairItemBO();
            item.setBatchId(batchId.asText());
            item.setRowNo(String.valueOf(rowNo.asInt()));
            item.setBillId(billId.asText());
            item.setSourceRefHash(hash.asText());
            // 缺失与显式空必须区分：缺失整批拒绝，空字符串表示明确清空
            if (!row.has("remark")) {
                item.setRemarkPresent(false);
            } else {
                JsonNode remark = row.get("remark");
                if (!isText(remark)) {
                    return null;
                }
                item.setRemarkPresent(true);
                item.setRemark(remark.asText());
            }
            items.add(item);
        }
        return items;
    }

    private boolean hasOnlyFields(JsonNode node, Set<String> allowed) {
        Iterator<String> names = node.fieldNames();
        while (names.hasNext()) {
            if (!allowed.contains(names.next())) {
                return false;
            }
        }
        return true;
    }

    private boolean isText(JsonNode node) {
        return node != null && node.isTextual();
    }

    private byte[] readBounded(InputStream input) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[READ_BUFFER];
        int total = 0;
        int read;
        while ((read = input.read(buffer)) != -1) {
            total += read;
            if (total > MAX_BODY_BYTES) {
                return null;
            }
            out.write(buffer, 0, read);
        }
        return out.toByteArray();
    }

    private void writeUnknown(HttpServletResponse response) throws IOException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", "unknown");
        body.put("error", "result_unknown");
        body.put("message", "执行结果不确定：授权已失效，可能已写入部分行；重新授权后用同一清单重试只会跳过已生效行");
        writeJson(response, HttpServletResponse.SC_CONFLICT, body);
    }

    private void writeError(HttpServletResponse response, int status, String error, Integer code)
            throws IOException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", "error");
        body.put("error", error);
        if (code != null) {
            body.put("code", code);
        }
        writeJson(response, status, body);
    }

    private void writeJson(HttpServletResponse response, int status, Object body) throws IOException {
        response.setStatus(status);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType("application/json;charset=UTF-8");
        response.setHeader("Cache-Control", "no-store");
        response.getWriter().write(objectMapper.writeValueAsString(body));
    }

    private int statusFor(ServiceException e) {
        Integer code = e.getCode();
        if (code == null) {
            return HttpServletResponse.SC_BAD_REQUEST;
        }
        if (code.equals(ErrorCodeConstants.MCP_REMARK_REPAIR_DISABLED.getCode())) {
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
}
