package com.bitledger.controller;

import com.bitledger.pojo.Budget;
import com.bitledger.pojo.bo.BudgetBO;
import com.bitledger.pojo.vo.BudgetMonthVO;
import com.bitledger.pojo.vo.BudgetVO;
import com.bitledger.service.BudgetService;
import com.bitledger.utils.BeanUtils;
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

/**
 * 预算管理 Controller
 */
@Tag(name = "预算管理")
@RestController
@RequestMapping("/budget")
public class BudgetController {

    @Resource
    private BudgetService budgetService;

    @PostMapping("/create")
    @Operation(summary = "创建预算")
    public Long createBudget(@Valid @RequestBody BudgetBO bo) {
        return budgetService.createBudget(bo);
    }

    @PutMapping("/update")
    @Operation(summary = "更新预算")
    public void updateBudget(@Valid @RequestBody BudgetBO bo) {
        budgetService.updateBudget(bo);
    }

    @DeleteMapping("/delete")
    @Operation(summary = "删除预算")
    public void deleteBudget(@RequestParam("id") Long id) {
        budgetService.deleteBudget(id);
    }

    @GetMapping("/get")
    @Operation(summary = "获得预算")
    public BudgetVO getBudget(@RequestParam("id") Long id) {
        Budget budget = budgetService.getBudget(id);
        return BeanUtils.toBean(budget, BudgetVO.class);
    }

    @GetMapping("/month")
    @Operation(summary = "获得某账本某月预算进度")
    public BudgetMonthVO getMonthProgress(@RequestParam("ledgerId") Long ledgerId, @RequestParam("month") String month) {
        return budgetService.getMonthProgress(ledgerId, month);
    }

}