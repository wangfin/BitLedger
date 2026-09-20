package com.bitledger.controller;

import com.bitledger.pojo.vo.AiClassifyResultVO;
import com.bitledger.service.AiBillClassifyService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * AI 账单分类 Controller
 */
@Tag(name = "AI 账单分类")
@RestController
@RequestMapping("/bill")
public class AiBillClassifyController {

    @Resource
    private AiBillClassifyService aiBillClassifyService;

    @PostMapping("/ai-classify")
    @Operation(summary = "AI 批量分类")
    public AiClassifyResultVO aiClassify(@RequestParam("ledgerId") Long ledgerId,
                                         @RequestParam(value = "billIds", required = false) List<Long> billIds) {
        return aiBillClassifyService.classify(ledgerId, billIds);
    }

}