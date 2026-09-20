package com.bitledger.controller;

import com.bitledger.pojo.bo.AiMonthlyReportBO;
import com.bitledger.pojo.bo.AiParseBillBO;
import com.bitledger.pojo.bo.AiQueryBillBO;
import com.bitledger.pojo.bo.AiRecurringSuggestBO;
import com.bitledger.pojo.bo.AiSceneReportBO;
import com.bitledger.pojo.vo.AiMonthlyReportVO;
import com.bitledger.pojo.vo.AiParseBillVO;
import com.bitledger.pojo.vo.AiQueryResultVO;
import com.bitledger.pojo.vo.AiRecurringSuggestVO;
import com.bitledger.pojo.vo.AiSceneReportVO;
import com.bitledger.service.AiQueryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * AI 智能查询 Controller
 */
@Tag(name = "AI 智能查询")
@RestController
@RequestMapping("/ai")
public class AiQueryController {

    @Resource
    private AiQueryService aiQueryService;

    @PostMapping("/query-bills")
    @Operation(summary = "自然语言查账")
    public AiQueryResultVO queryBills(@Valid @RequestBody AiQueryBillBO queryBillBO) {
        return aiQueryService.queryBills(queryBillBO);
    }

    @PostMapping("/monthly-report")
    @Operation(summary = "AI 月度报告")
    public AiMonthlyReportVO monthlyReport(@Valid @RequestBody AiMonthlyReportBO monthlyReportBO) {
        return aiQueryService.monthlyReport(monthlyReportBO);
    }

    @PostMapping("/parse-bill")
    @Operation(summary = "AI 一句话记账（只预填，不落库）")
    public AiParseBillVO parseBill(@Valid @RequestBody AiParseBillBO parseBillBO) {
        return aiQueryService.parseBill(parseBillBO);
    }

    @PostMapping("/scene-report")
    @Operation(summary = "多账本场景组合（后端算数、AI 解释）")
    public AiSceneReportVO sceneReport(@Valid @RequestBody AiSceneReportBO sceneReportBO) {
        return aiQueryService.sceneReport(sceneReportBO);
    }

    @PostMapping("/recurring-suggest")
    @Operation(summary = "AI 周期发现（只建议，不自动创建）")
    public AiRecurringSuggestVO recurringSuggest(@Valid @RequestBody AiRecurringSuggestBO recurringSuggestBO) {
        return aiQueryService.recurringSuggest(recurringSuggestBO);
    }

}
