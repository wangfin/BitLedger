package com.bitledger.controller;

import com.bitledger.pojo.bo.StatsCalendarScopeBO;
import com.bitledger.pojo.bo.StatsQueryBO;
import com.bitledger.pojo.bo.StatsScopeBO;
import com.bitledger.pojo.vo.CalendarMonthScopeVO;
import com.bitledger.pojo.vo.CalendarMonthVO;
import com.bitledger.pojo.vo.DailyAverageVO;
import com.bitledger.pojo.vo.HomeSummaryVO;
import com.bitledger.pojo.vo.StatsCategorySummaryVO;
import com.bitledger.pojo.vo.StatsScopeVO;
import com.bitledger.pojo.vo.StatsSummaryVO;
import com.bitledger.pojo.vo.StatsTagSummaryVO;
import com.bitledger.pojo.vo.StatsTopExpenseVO;
import com.bitledger.pojo.vo.StatsTrendVO;
import com.bitledger.service.StatsService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 统计报表 Controller
 */
@Tag(name = "统计报表管理")
@RestController
@RequestMapping("/stats")
public class StatsController {

    @Resource
    private StatsService statsService;

    @GetMapping("/category-summary")
    @Operation(summary = "统计分类收支占比")
    public List<StatsCategorySummaryVO> getCategorySummary(@Valid StatsQueryBO queryBO) {
        return statsService.getCategorySummary(queryBO);
    }

    @GetMapping("/tag-summary")
    @Operation(summary = "统计标签收支占比（一账单多标签金额分别计入各标签，占比之和可大于 100%）")
    public List<StatsTagSummaryVO> getTagSummary(@Valid StatsQueryBO queryBO) {
        return statsService.getTagSummary(queryBO);
    }

    @GetMapping("/trend")
    @Operation(summary = "统计收支趋势")
    public List<StatsTrendVO> getTrend(@Valid StatsQueryBO queryBO, @RequestParam("granularity") String granularity) {
        return statsService.getTrend(queryBO, granularity);
    }

    @GetMapping("/summary")
    @Operation(summary = "统计区间收支汇总")
    public StatsSummaryVO getSummary(@Valid StatsQueryBO queryBO) {
        return statsService.getSummary(queryBO);
    }

    @GetMapping("/calendar-month")
    @Operation(summary = "获得日历月视图")
    public CalendarMonthVO getCalendarMonth(@RequestParam("ledgerId") Long ledgerId,
                                            @RequestParam("month") String month) {
        return statsService.getCalendarMonth(ledgerId, month);
    }

    /**
     * 多账本日历月视图（POST 纯只读：范围 + 字符串 ID 列表可精确绑定）
     */
    @PostMapping("/calendar-month/scope")
    @Operation(summary = "获得多账本日历月视图（只读范围）")
    public CalendarMonthScopeVO getCalendarMonthScope(@Valid @RequestBody StatsCalendarScopeBO scopeBO) {
        return statsService.getCalendarMonthScope(scopeBO);
    }

    /**
     * 多账本统计整页快照（POST 纯只读：范围 + 周期 + 粒度一次返回）
     */
    @PostMapping("/scope")
    @Operation(summary = "获得多账本统计整页快照（汇总/趋势/日均/分类/标签）")
    public StatsScopeVO getStatsScope(@Valid @RequestBody StatsScopeBO scopeBO) {
        return statsService.getStatsScope(scopeBO);
    }

    @GetMapping("/home-summary")
    @Operation(summary = "获得首页头部月汇总")
    public HomeSummaryVO getHomeSummary(@RequestParam("ledgerId") Long ledgerId,
                                        @RequestParam(value = "month", required = false) String month) {
        return statsService.getHomeSummary(ledgerId, month);
    }

    @GetMapping("/daily-average")
    @Operation(summary = "获得日均收支")
    public DailyAverageVO getDailyAverage(@RequestParam("ledgerId") Long ledgerId,
                                          @RequestParam("start") @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss") LocalDateTime start,
                                          @RequestParam("end") @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss") LocalDateTime end) {
        return statsService.getDailyAverage(ledgerId, start, end);
    }

    @GetMapping("/top-expenses")
    @Operation(summary = "获得区间大额支出 Top N（仅支出账单，金额降序）")
    public List<StatsTopExpenseVO> getTopExpenses(@RequestParam("ledgerId") Long ledgerId,
                                                  @RequestParam("billTimeStart") @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss") LocalDateTime billTimeStart,
                                                  @RequestParam("billTimeEnd") @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss") LocalDateTime billTimeEnd,
                                                  @RequestParam(value = "limit", required = false) Integer limit) {
        return statsService.getTopExpenses(ledgerId, billTimeStart, billTimeEnd, limit);
    }

}