package com.bitledger.mapper;

import com.bitledger.pojo.Bill;
import com.bitledger.pojo.vo.StatsCategorySummaryVO;
import com.bitledger.pojo.vo.StatsSummaryVO;
import com.bitledger.pojo.vo.StatsTagSummaryVO;
import com.bitledger.pojo.vo.StatsTrendVO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 统计 Mapper
 *
 * 统计无对应表，为复用 MyBatis 扫描，继承 {@link MyMapper}<{@link Bill}>。
 * 内置统计方法均走原生 SQL（mapper.xml），因此需显式控制逻辑删除条件 {@code b.deleted = 0}。
 */
@Mapper
public interface StatsMapper extends MyMapper<Bill> {

    /**
     * 按分类统计某账本在时间区间内的收支金额与账单笔数
     *
     * @param ledgerId     账本编号
     * @param type         类型（1支出 2收入）
     * @param billTimeStart 统计开始时间（含）
     * @param billTimeEnd 统计结束时间（不含）
     * @return 分类收支统计列表
     */
    List<StatsCategorySummaryVO> selectCategorySummary(@Param("ledgerId") Long ledgerId, @Param("type") Integer type, @Param("billTimeStart") LocalDateTime billTimeStart, @Param("billTimeEnd") LocalDateTime billTimeEnd);

    /**
     * 按周期统计某账本在时间区间内的收支趋势
     *
     * @param ledgerId     账本编号
     * @param granularity  统计粒度（day 按日、month 按月）
     * @param billTimeStart 统计开始时间（含）
     * @param billTimeEnd 统计结束时间（不含）
     * @return 收支趋势列表
     */
    List<StatsTrendVO> selectTrend(@Param("ledgerId") Long ledgerId, @Param("granularity") String granularity, @Param("billTimeStart") LocalDateTime billTimeStart, @Param("billTimeEnd") LocalDateTime billTimeEnd);

    /**
     * 汇总某账本在时间区间内的收支总额
     *
     * @param ledgerId     账本编号
     * @param billTimeStart 统计开始时间（含）
     * @param billTimeEnd 统计结束时间（不含）
     * @return 区间收支汇总，无数据时各项为 0
     */
    StatsSummaryVO selectSummary(@Param("ledgerId") Long ledgerId, @Param("billTimeStart") LocalDateTime billTimeStart, @Param("billTimeEnd") LocalDateTime billTimeEnd);

    /**
     * 按标签统计某账本在时间区间内的收支金额与账单笔数
     *
     * 统计口径：一账单多标签时金额分别计入各标签（bill_tag 与 bill 1:1 join 关联），占比之和可大于 100%。
     *
     * @param ledgerId     账本编号
     * @param type         类型（1支出 2收入）
     * @param billTimeStart 统计开始时间（含）
     * @param billTimeEnd 统计结束时间（不含）
     * @return 标签收支统计列表
     */
    List<StatsTagSummaryVO> selectTagSummary(@Param("ledgerId") Long ledgerId, @Param("type") Integer type, @Param("billTimeStart") LocalDateTime billTimeStart, @Param("billTimeEnd") LocalDateTime billTimeEnd);

}