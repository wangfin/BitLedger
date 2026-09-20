package com.bitledger.controller;

import com.bitledger.config.NoWrap;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.pojo.vo.BillAttachmentVO;
import com.bitledger.service.BillAttachmentService;
import com.bitledger.utils.ServiceExceptionUtil;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * 账单图片/小票附件 Controller
 */
@Tag(name = "账单附件管理")
@RestController
@RequestMapping("/bill/attachment")
public class BillAttachmentController {

    /**
     * 附件单文件大小上限（5MB，与 Service 层校验一致；仅用于读流前按 getSize() 拦截，防止大文件读入内存）
     */
    private static final long MAX_ATTACHMENT_FILE_SIZE = 5L * 1024 * 1024;

    @Resource
    private BillAttachmentService billAttachmentService;

    @PostMapping("/upload")
    @Operation(summary = "上传账单附件")
    public BillAttachmentVO upload(@RequestParam("file") MultipartFile file,
                                   @RequestParam("billId") Long billId) throws IOException {
        // 空文件（未上传/空 MultipartFile）在读流前直接返回既有"附件文件为空"错误，不触碰 getSize/getBytes/Service
        if (file == null || file.isEmpty()) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.ATTACHMENT_FILE_EMPTY);
        }
        // 读流前先按 getSize() 拦截超限附件（不把 5MB 以上文件读进内存；Service 对 byte[] 仍保留二次校验）。
        // 边界语义：恰好 5MB 允许，>5MB 拒绝。
        if (file.getSize() > MAX_ATTACHMENT_FILE_SIZE) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.ATTACHMENT_FILE_FORMAT_UNSUPPORTED);
        }
        return billAttachmentService.uploadAttachment(file.getBytes(), file.getOriginalFilename(), billId);
    }

    @GetMapping("/list")
    @Operation(summary = "获得账单附件列表")
    public List<BillAttachmentVO> list(@RequestParam("billId") Long billId) {
        return billAttachmentService.listAttachments(billId);
    }

    @GetMapping("/download")
    @Operation(summary = "受认证下载账单附件文件")
    @NoWrap
    public void download(@RequestParam("id") Long id, HttpServletResponse response) throws IOException {
        org.springframework.core.io.Resource resource = billAttachmentService.loadAttachment(id);
        // 附件资源不存在（数据库有记录但磁盘文件缺失）已在 Service 抛业务错误，此处正常输出文件
        String filename = resource.getFilename() == null ? "attachment" : resource.getFilename();
        String encoded = URLEncoder.encode(filename, StandardCharsets.UTF_8).replace("+", "%20");
        response.setContentType(MediaType.APPLICATION_OCTET_STREAM_VALUE);
        response.setHeader(HttpHeaders.CONTENT_DISPOSITION, "inline; filename*=UTF-8''" + encoded);
        try (InputStream in = resource.getInputStream()) {
            in.transferTo(response.getOutputStream());
        }
    }

    @DeleteMapping("/delete")
    @Operation(summary = "删除账单附件")
    public void delete(@RequestParam("id") Long id) {
        billAttachmentService.deleteAttachment(id);
    }

}
