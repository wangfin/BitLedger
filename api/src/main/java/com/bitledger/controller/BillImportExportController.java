package com.bitledger.controller;

import com.bitledger.config.NoWrap;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.pojo.bo.BillExportQueryBO;
import com.bitledger.pojo.vo.BillImportPreviewVO;
import com.bitledger.pojo.vo.BillImportResultVO;
import com.bitledger.service.BillImportExportService;
import com.bitledger.utils.ServiceExceptionUtil;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * 账单 Excel 导入导出 Controller
 */
@Tag(name = "账单 Excel 导入导出")
@RestController
@RequestMapping("/bill")
public class BillImportExportController {

    /**
     * Excel 导入文件大小上限（20MB；与 {@link com.bitledger.service.impl.BillImportExportServiceImpl} 的 Service 二次校验一致）
     */
    private static final long MAX_IMPORT_FILE_SIZE = 20L * 1024 * 1024;

    @Resource
    private BillImportExportService billImportExportService;

    @PostMapping("/import/preview")
    @Operation(summary = "账单 Excel 导入预览")
    public BillImportPreviewVO preview(@RequestParam("file") MultipartFile file,
                                       @RequestParam("ledgerId") Long ledgerId) throws IOException {
        checkImportFileSize(file);
        return billImportExportService.previewImport(file.getBytes(), file.getOriginalFilename(), ledgerId);
    }

    @PostMapping("/import")
    @Operation(summary = "账单 Excel 正式导入")
    public BillImportResultVO importBills(@RequestParam("file") MultipartFile file,
                                          @RequestParam("ledgerId") Long ledgerId) throws IOException {
        checkImportFileSize(file);
        return billImportExportService.importBills(file.getBytes(), file.getOriginalFilename(), ledgerId);
    }

    /**
     * 读取流前先按 MultipartFile.getSize() 拦截超限 Excel（预览与导入两个入口统一）
     */
    private void checkImportFileSize(MultipartFile file) {
        if (file != null && file.getSize() > MAX_IMPORT_FILE_SIZE) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.IMPORT_FILE_TOO_LARGE);
        }
    }

    @GetMapping("/export")
    @Operation(summary = "导出当前账本账单为 .xlsx 下载")
    @NoWrap
    public void export(@RequestParam("ledgerId") Long ledgerId, BillExportQueryBO queryBO, HttpServletResponse response) throws IOException {
        // 文件下载需裸响应，属于合理例外（不走 CommonResult 包装）
        byte[] bytes = billImportExportService.exportBills(ledgerId, queryBO);
        response.setContentType("application/vnd.ms-excel");
        String filename = URLEncoder.encode("账单导出.xlsx", StandardCharsets.UTF_8).replace("+", "%20");
        response.setHeader("Content-Disposition", "attachment; filename*=UTF-8''" + filename);
        response.getOutputStream().write(bytes);
    }

}
