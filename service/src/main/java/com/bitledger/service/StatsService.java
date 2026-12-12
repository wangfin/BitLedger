package com.bitledger.service;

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
     * 获得多账本日历月视图（ALL 或固定自选范围）。
     * <p>区间仍为月起止左闭右开；月汇总/每日格只统计普通收支且排除不计收支。
     * 实际参与账本集合随响应返回；当参与小计的账单关联钱包存在非人民币/未知币种时，
     * 月合计与每日金额明确不可用（返回 null），不把未知币种按人民币展示。
     *
     * @param scopeBO 多账本范围 + 月份
     * @return 多账本日历月视图
     */
    CalendarMonthScopeVO getCalendarMonthScope(StatsCalendarScopeBO scopeBO);

    /**
     * 获得多账本统计整页快照（汇总/趋势/日均/分类支出收入/标签支出收入）。
     * <p>同一范围一次读取；区间左闭右开，仅普通收支且排除不计收支。日均分母为周期
     * 日历天数，不乘账本数。分类/标签按真实 ID 分组（预置分类同 ID 合并，不按同名拼）。
     * 含非 CNY 或无法确认币种的参与收支时 amountsAvailable=false，所有金额/排名字段为 null。
     * 单次范围限制为 1~366 天（覆盖 H5 日/周/月/年周期）。
     *
     * @param scopeBO 账本范围 + 周期 + 粒度
     * @return 多账本统计整页快照
     */
    StatsScopeVO getStatsScope(StatsScopeBO scopeBO);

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

    /**
     * 获得区间大额支出 Top N（仅支出账单）
     *
     * @param ledgerId 账本编号
     * @param start    统计开始时间（含）
     * @param end      统计结束时间（不含）
     * @param limit    返回条数（为空默认 10，仅支持 1~10）
     * @return 支出账单列表，按金额降序
     */
    List<StatsTopExpenseVO> getTopExpenses(Long ledgerId, LocalDateTime start, LocalDateTime end, Integer limit);

}