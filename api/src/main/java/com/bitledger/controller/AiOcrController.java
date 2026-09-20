package com.bitledger.controller;

import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.pojo.vo.AiOcrResultVO;
import com.bitledger.service.AiOcrService;
import com.bitledger.utils.ServiceExceptionUtil;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;

/**
 * AI 截图识别 Controller
 */
@Tag(name = "AI 识图记账")
@RestController
@RequestMapping("/ai")
public class AiOcrController {

    /**
     * 图片大小上限（5MB；与 {@link com.bitledger.service.impl.AiOcrServiceImpl} 的 Service 二次校验一致）
     */
    private static final long MAX_IMAGE_SIZE = 5L * 1024 * 1024;

    @Resource
    private AiOcrService aiOcrService;

    @PostMapping("/ocr-bill")
    @Operation(summary = "AI 识别支付截图")
    public AiOcrResultVO ocrBill(@RequestParam("file") MultipartFile file,
                                 @RequestParam("ledgerId") Long ledgerId) throws IOException {
        // 读取流前先按 MultipartFile.getSize() 拦截超限图片（避免无谓读入内存与 AI 调用）
        if (file != null && file.getSize() > MAX_IMAGE_SIZE) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.AI_OCR_IMAGE_TOO_LARGE);
        }
        return aiOcrService.recognize(ledgerId, file.getBytes(), file.getOriginalFilename());
    }

}
