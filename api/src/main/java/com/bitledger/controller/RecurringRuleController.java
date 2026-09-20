package com.bitledger.controller;

import com.bitledger.pojo.bo.RecurringRuleBO;
import com.bitledger.pojo.vo.RecurringRuleVO;
import com.bitledger.service.RecurringRuleService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;

/**
 * 周期记账规则 Controller
 */
@Tag(name = "周期记账管理")
@RestController
@RequestMapping("/recurring")
public class RecurringRuleController {

    @Resource
    private RecurringRuleService recurringRuleService;

    @PostMapping("/create")
    @Operation(summary = "创建周期规则")
    public Long createRecurringRule(@Valid @RequestBody RecurringRuleBO recurringRuleBO) {
        return recurringRuleService.createRecurringRule(recurringRuleBO);
    }

    @PutMapping("/update")
    @Operation(summary = "更新周期规则")
    public void updateRecurringRule(@Valid @RequestBody RecurringRuleBO recurringRuleBO) {
        recurringRuleService.updateRecurringRule(recurringRuleBO);
    }

    @DeleteMapping("/delete")
    @Operation(summary = "删除周期规则")
    public void deleteRecurringRule(@RequestParam("id") Long id) {
        recurringRuleService.deleteRecurringRule(id);
    }

    @GetMapping("/get")
    @Operation(summary = "获得周期规则")
    public RecurringRuleVO getRecurringRule(@RequestParam("id") Long id) {
        return recurringRuleService.getRecurringRule(id);
    }

    @GetMapping("/list")
    @Operation(summary = "获得周期规则列表")
    public List<RecurringRuleVO> getRecurringRuleList(@RequestParam("ledgerId") Long ledgerId) {
        return recurringRuleService.getRecurringRuleList(ledgerId);
    }

    @PostMapping("/trigger")
    @Operation(summary = "立即为周期规则生成账单")
    public Long trigger(@RequestParam("id") Long id,
                        @RequestParam(value = "date", required = false) String date) {
        // HTTP 触发必须先校验当前用户拥有该规则（防止把 HTTP 用户上下文切换到他人规则/他人账本）
        recurringRuleService.validateRuleOwner(id);
        // date 可空默认今天（yyyy-MM-dd）
        LocalDate dueDate = date == null || date.isBlank() ? LocalDate.now() : LocalDate.parse(date);
        return recurringRuleService.generateBill(id, dueDate);
    }

}