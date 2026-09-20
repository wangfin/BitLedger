package com.bitledger.controller;

import com.bitledger.pojo.bo.BillPurifyBatchBO;
import com.bitledger.pojo.vo.AiPurifySuggestVO;
import com.bitledger.service.AiPurifyService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * AI 净化打标 Controller
 */
@Tag(name = "AI 账单净化")
@RestController
@RequestMapping("/ai")
public class AiPurifyController {

    @Resource
    private AiPurifyService aiPurifyService;

    @PostMapping("/purify-suggest")
    @Operation(summary = "AI 生成不计入收支批量建议")
    public AiPurifySuggestVO purifySuggest(@RequestParam("ledgerId") Long ledgerId,
                                           @RequestParam(value = "billIds", required = false) List<Long> billIds) {
        return aiPurifyService.suggest(ledgerId, billIds);
    }

    @PostMapping("/purify-batch")
    @Operation(summary = "批量确认写入不计入收支标记")
    public Integer purifyBatch(@Valid @RequestBody BillPurifyBatchBO batchBO) {
        return aiPurifyService.applyBatch(batchBO);
    }

}
