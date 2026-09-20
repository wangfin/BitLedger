package com.bitledger.controller;

import com.bitledger.config.NoWrap;
import com.bitledger.pojo.Ledger;
import com.bitledger.pojo.vo.BackupImportPreviewVO;
import com.bitledger.pojo.vo.BackupImportResultVO;
import com.bitledger.service.BackupService;
import com.bitledger.service.LedgerService;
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
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * 数据备份恢复 Controller
 * <p>导出走裸 ZIP 下载（version=2，含附件与 Dashboard 配置；不走 CommonResult 包装）；
 * 导入支持预览与正式导入（自动识别 v1 JSON / v2 ZIP），均需目标账本 ledgerId。
 */
@Tag(name = "数据备份恢复")
@RestController
@RequestMapping("/backup")
public class BackupController {

    @Resource
    private BackupService backupService;

    @Resource
    private LedgerService ledgerService;

    @GetMapping("/export")
    @Operation(summary = "导出指定账本数据为备份 ZIP 下载")
    @NoWrap
    public void export(@RequestParam("ledgerId") Long ledgerId, HttpServletResponse response) throws IOException {
        byte[] bytes = backupService.exportBackup(ledgerId);
        // application/zip（下载场景浏览器均按附件处理；Content-Disposition 已是 attachment）
        response.setContentType("application/zip; charset=UTF-8");
        Ledger ledger = ledgerService.getLedger(ledgerId);
        String timestamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss"));
        String filename = URLEncoder.encode(
                "bitledger备份_" + ledger.getName() + "_" + timestamp + ".zip",
                StandardCharsets.UTF_8).replace("+", "%20");
        response.setHeader("Content-Disposition", "attachment; filename*=UTF-8''" + filename);
        response.setHeader("Content-Length", String.valueOf(bytes.length));
        response.getOutputStream().write(bytes);
        response.getOutputStream().flush();
    }

    @PostMapping("/import/preview")
    @Operation(summary = "数据备份导入预览（自动识别 v1 JSON / v2 ZIP，返回各表条数，不落库）")
    public BackupImportPreviewVO preview(@RequestParam("file") MultipartFile file,
                                         @RequestParam("ledgerId") Long ledgerId) throws IOException {
        return backupService.previewImport(file.getBytes(), file.getOriginalFilename(), ledgerId);
    }

    @PostMapping("/import")
    @Operation(summary = "数据备份正式导入到新账本（自动识别 v1 JSON / v2 ZIP）")
    public BackupImportResultVO importBackup(@RequestParam("file") MultipartFile file,
                                             @RequestParam("ledgerId") Long ledgerId) throws IOException {
        return backupService.importBackup(file.getBytes(), file.getOriginalFilename(), ledgerId);
    }

}
