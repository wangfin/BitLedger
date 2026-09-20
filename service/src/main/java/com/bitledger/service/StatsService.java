package com.bitledger.service;

import com.bitledger.pojo.bo.StatsQueryBO;
import com.bitledger.pojo.vo.CalendarMonthVO;
import com.bitledger.pojo.vo.DailyAverageVO;
import com.bitledger.pojo.vo.HomeSummaryVO;
import com.bitledger.pojo.vo.StatsCategorySummaryVO;
import com.bitledger.pojo.vo.StatsSummaryVO;
import com.bitledger.pojo.vo.StatsTagSummaryVO;
import com.bitledger.pojo.vo.StatsTrendVO;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 统计报表 Service
 */
public interface StatsService {

    /**
     * 统计分类收支占比（type 为空默认统计支出）
     *
     * @param queryBO 统计查询入参
     * @return 分类收支占比列表，按金额降序
     */
    List<StatsCategorySummaryVO> getCategorySummary(StatsQueryBO queryBO);

    /**
     * 统计标签收支占比（type 为空默认统计支出）
     *
     * 统计口径：一账单多标签时金额分别计入各标签，各标签占比之和可大于 100%。
     *
     * @param queryBO 统计查询入参
     * @return 标签收支占比列表，按金额降序
     */
    List<StatsTagSummaryVO> getTagSummary(StatsQueryBO queryBO);

    /**
     * 统计收支趋势
     *
     * @param queryBO    统计查询入参
     * @param granularity 统计粒度（day 按日、month 按月）
     * @return 收支趋势列表
     */
    List<StatsTrendVO> getTrend(StatsQueryBO queryBO, String granularity);

    /**
     * 统计区间收支汇总
     *
     * @param queryBO 统计查询入参
     * @return 区间收支汇总
     */
    StatsSummaryVO getSummary(StatsQueryBO queryBO);

    /**
     * 获得日历月视图（月汇总 + 当月每日收支）
     *
     * @param ledgerId 账本编号
     * @param month    月份（格式 yyyy-MM）
     * @return 日历月视图
     */
    CalendarMonthVO getCalendarMonth(Long ledgerId, String month);

    /**
     * 获得首页头部月汇总（收/支/余 + 剩余预算）
     *
     * @param ledgerId 账本编号
     * @param month    月份（格式 yyyy-MM，可空，空取当前月）
     * @return 首页月汇总
     */
    HomeSummaryVO getHomeSummary(Long ledgerId, String month);

    /**
     * 获得区间日均收支
     *
     * @param ledgerId 账本编号
     * @param start    统计开始时间（含）
     * @param end      统计结束时间（不含）
     * @return 区间日均收支
     */
    DailyAverageVO getDailyAverage(Long ledgerId, LocalDateTime start, LocalDateTime end);

}