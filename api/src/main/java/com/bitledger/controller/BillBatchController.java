package com.bitledger.controller;

import com.bitledger.config.BillBatchProperties;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.pojo.bo.BillBatchConfirmBO;
import com.bitledger.pojo.bo.BillBatchPrepareBO;
import com.bitledger.pojo.bo.BillBatchRowUpdateBO;
import com.bitledger.pojo.vo.BillBatchUploadVO;
import com.bitledger.pojo.vo.BillBatchVO;
import com.bitledger.service.BillBatchService;
import com.bitledger.utils.ServiceExceptionUtil;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;

/**
 * 批量账单草稿 Controller（JWT 受认证；MCP 不调用这些写接口）。
 */
@Tag(name = "批量账单草稿")
@RestController
@RequestMapping("/bill/batch")
public class BillBatchController {

    private static final long MAX_FILE_SIZE = 1024L * 1024L;
    private static final long MAX_PDF_FILE_SIZE = 5L * 1024L * 1024L;

    @Resource
    private BillBatchService billBatchService;

    @Resource
    private BillBatchProperties billBatchProperties;

    @Resource
    private com.bitledger.config.BillRemarkRepairProperties billRemarkRepairProperties;

    @Resource
    private com.bitledger.config.McpWriteProperties mcpWriteProperties;

    @GetMapping("/capability")
    @Operation(summary = "批量账单能力探测（返回 enabled 与独立写开关；仅供前端隐藏高权限选项，不是安全边界）")
    public java.util.Map<String, Object> capability() {
        java.util.Map<String, Object> result = new java.util.LinkedHashMap<>();
        boolean enabled = billBatchProperties.isEnabled();
        result.put("enabled", enabled);
        result.put("autonomousEnabled", enabled && billBatchProperties.isAutonomousEnabled());
        result.put("fastApplyEnabled", enabled && billBatchProperties.isFastApplyEnabled());
        result.put("unknownTypeExceptionEnabled", enabled && billBatchProperties.isFastApplyEnabled()
                && billBatchProperties.isUnknownTypeExceptionEnabled());
        result.put("structuredEnabled", enabled && billBatchProperties.isStructuredEnabled());
        // 历史备注修复：独立开关 + 已配置批准清单摘要才算可用（仅用于前端隐藏选项，不是安全边界）
        result.put("remarkRepairEnabled", billRemarkRepairProperties.isEnabled()
                && !billRemarkRepairProperties.getManifestSha256().isBlank());
        // MCP 读写档总闸（只读探测；关闭时前端禁止签发/展示新读写档，不是安全边界）
        result.put("mcpWriteEnabled", mcpWriteProperties.isEnabled());
        return result;
    }

    @PostMapping("/upload")
    @Operation(summary = "上传账单文件并解析为草稿（不保存原文件；支持支付宝 CSV 与微信 XLSX）")
    public BillBatchUploadVO upload(@RequestParam("file") MultipartFile file,
                                    @RequestParam("ledgerId") Long ledgerId,
                                    @RequestParam("sourceAccountAlias") String sourceAccountAlias,
                                    @RequestParam(value = "requestKey", required = false) String requestKey)
            throws IOException {
        ensureEnabled();
        if (file == null || file.isEmpty()) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_FILE_EMPTY);
        }
        if (file.getSize() > MAX_PDF_FILE_SIZE) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_PDF_FILE_TOO_LARGE);
        }
        byte[] bytes = file.getBytes();
        boolean pdf = isPdfMagic(bytes);
        if (bytes.length > (pdf ? MAX_PDF_FILE_SIZE : MAX_FILE_SIZE)) {
            throw ServiceExceptionUtil.exception(pdf
                    ? ErrorCodeConstants.BILL_BATCH_PDF_FILE_TOO_LARGE
                    : ErrorCodeConstants.BILL_BATCH_FILE_TOO_LARGE);
        }
        return billBatchService.upload(bytes, file.getOriginalFilename(), ledgerId,
                sourceAccountAlias, requestKey);
    }

    private static boolean isPdfMagic(byte[] bytes) {
        return bytes != null && bytes.length >= 5
                && bytes[0] == '%' && bytes[1] == 'P' && bytes[2] == 'D' && bytes[3] == 'F' && bytes[4] == '-';
    }

    @GetMapping("/get")
    @Operation(summary = "查看当前 owner 的批次与草稿行")
    public BillBatchVO get(@RequestParam("batchId") Long batchId,
                           @RequestParam(value = "pageNo", defaultValue = "1") Integer pageNo,
                           @RequestParam(value = "pageSize", defaultValue = "50") Integer pageSize,
                           @RequestParam(value = "status", required = false) Integer status) {
        ensureEnabled();
        return billBatchService.getBatch(batchId, pageNo == null ? 1 : pageNo,
                pageSize == null ? 50 : pageSize, status);
    }

    @PutMapping("/row")
    @Operation(summary = "owner 修订单行分类/钱包（版本不匹配拒绝）")
    public BillBatchVO updateRow(@Valid @RequestBody BillBatchRowUpdateBO bo) {
        ensureEnabled();
        return billBatchService.updateRow(bo);
    }

    @PostMapping("/prepare")
    @Operation(summary = "提交分类/钱包建议（站内或受限草稿 MCP；不修改来源字段）")
    public BillBatchVO prepare(@Valid @RequestBody BillBatchPrepareBO bo) {
        ensureEnabled();
        return billBatchService.prepare(bo);
    }

    @PostMapping("/confirm")
    @Operation(summary = "owner 确认当前版本/hash 的 ready 集合并入账")
    public BillBatchVO confirm(@Valid @RequestBody BillBatchConfirmBO bo) {
        ensureEnabled();
        return billBatchService.confirm(bo);
    }

    @GetMapping("/receipt")
    @Operation(summary = "读取批量账单稳定回执")
    public BillBatchVO receipt(@RequestParam("batchId") Long batchId) {
        ensureEnabled();
        return billBatchService.getReceipt(batchId);
    }

    private void ensureEnabled() {
        if (!billBatchProperties.isEnabled()) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_DISABLED);
        }
    }
}
