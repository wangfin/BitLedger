package com.bitledger.controller;

import com.bitledger.pojo.bo.DashboardCardBO;
import com.bitledger.pojo.vo.DashboardCardVO;
import com.bitledger.pojo.vo.dashboard.DashboardBundleVO;
import com.bitledger.service.DashboardService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 首页数据小卡片 Controller
 */
@Tag(name = "首页数据小卡片")
@RestController
@RequestMapping("/dashboard")
public class DashboardController {

    @Resource
    private DashboardService dashboardService;

    @GetMapping("/bundle")
    @Operation(summary = "获取 dashboard 10 真实 + 5 占位数据聚合")
    public DashboardBundleVO getBundle(@RequestParam Long ledgerId) {
        return dashboardService.getBundle(ledgerId);
    }

    @PostMapping("/cards/update")
    @Operation(summary = "批量启用/禁用卡片")
    public void updateEnabled(@Valid @RequestBody DashboardCardBO bo) {
        dashboardService.updateEnabled(bo);
    }

    @GetMapping("/cards/list")
    @Operation(summary = "列出 15 张卡（管理页用）")
    public List<DashboardCardVO> listAllCards(@RequestParam Long ledgerId) {
        return dashboardService.listAllCards(ledgerId);
    }
}
