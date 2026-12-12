package com.bitledger.mapper;

import com.bitledger.pojo.Bill;
import com.bitledger.pojo.vo.StatsCategorySummaryVO;
import com.bitledger.pojo.vo.StatsScopeCategoryVO;
import com.bitledger.pojo.vo.StatsScopeTagVO;
import com.bitledger.pojo.vo.StatsSummaryVO;
import com.bitledger.pojo.vo.StatsTagSummaryVO;
import com.bitledger.pojo.vo.StatsTopExpenseVO;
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

    /**
     * 按金额降序统计某账本在时间区间内的支出账单（大额支出 Top N）
     *
     * @param ledgerId      账本编号
     * @param billTimeStart 统计开始时间（含）
     * @param billTimeEnd   统计结束时间（不含）
     * @param limit         返回条数（调用方保证 1~10）
     * @return 支出账单列表，金额降序
     */
    List<StatsTopExpenseVO> selectTopExpenses(@Param("ledgerId") Long ledgerId,
                                              @Param("billTimeStart") LocalDateTime billTimeStart,
                                              @Param("billTimeEnd") LocalDateTime billTimeEnd,
                                              @Param("limit") Integer limit);

    /**
     * 汇总多个账本在时间区间内的收支总额（与单账本 selectSummary 同口径）
     *
     * @param ledgerIds     账本编号集合（调用方保证非空）
     * @param billTimeStart 统计开始时间（含）
     * @param billTimeEnd   统计结束时间（不含）
     * @return 区间收支汇总，无数据时各项为 0
     */
    StatsSummaryVO selectScopeSummary(@Param("ledgerIds") List<Long> ledgerIds, @Param("billTimeStart") LocalDateTime billTimeStart, @Param("billTimeEnd") LocalDateTime billTimeEnd);

    /**
     * 按周期统计多个账本在时间区间内的收支趋势（与单账本 selectTrend 同口径）
     *
     * @param ledgerIds     账本编号集合（调用方保证非空）
     * @param granularity   统计粒度（day 按日、month 按月）
     * @param billTimeStart 统计开始时间（含）
     * @param billTimeEnd   统计结束时间（不含）
     * @return 收支趋势列表
     */
    List<StatsTrendVO> selectScopeTrend(@Param("ledgerIds") List<Long> ledgerIds, @Param("granularity") String granularity, @Param("billTimeStart") LocalDateTime billTimeStart, @Param("billTimeEnd") LocalDateTime billTimeEnd);

    /**
     * 统计多个账本区间内参与收支合计、但主钱包非人民币或无法确认币种的账单数。
     * <p>账单无逐笔币种，只能按关联钱包谨慎推断；返回大于 0 时多账本金额合计不可用。
     *
     * @param ledgerIds     账本编号集合（调用方保证非空）
     * @param billTimeStart 统计开始时间（含）
     * @param billTimeEnd   统计结束时间（不含）
     * @return 非人民币/未知币种的参与合计账单数
     */
    Long selectScopeNonCnyCount(@Param("ledgerIds") List<Long> ledgerIds, @Param("billTimeStart") LocalDateTime billTimeStart, @Param("billTimeEnd") LocalDateTime billTimeEnd);

    /**
     * 多账本统计整页用：带 owner + 范围守卫的区间汇总。
     *
     * @param userId        当前登录用户编号（SQL 再校验一次归属）
     * @param ledgerIds     已通过 strict scope 校验的账本集合（非空）
     * @param billTimeStart 开始时间（含）
     * @param billTimeEnd   结束时间（不含）
     * @return 区间收支汇总
     */
    StatsSummaryVO selectScopedSummary(@Param("userId") Long userId, @Param("ledgerIds") List<Long> ledgerIds,
                                       @Param("billTimeStart") LocalDateTime billTimeStart,
                                       @Param("billTimeEnd") LocalDateTime billTimeEnd);

    /**
     * 多账本统计整页用：带 owner + 范围守卫的收支趋势。
     */
    List<StatsTrendVO> selectScopedTrend(@Param("userId") Long userId, @Param("ledgerIds") List<Long> ledgerIds,
                                         @Param("granularity") String granularity,
                                         @Param("billTimeStart") LocalDateTime billTimeStart,
                                         @Param("billTimeEnd") LocalDateTime billTimeEnd);

    /**
     * 多账本统计整页用：带 owner + 范围守卫的币种可用性计数。
     */
    Long selectScopedNonCnyCount(@Param("userId") Long userId, @Param("ledgerIds") List<Long> ledgerIds,
                                 @Param("billTimeStart") LocalDateTime billTimeStart,
                                 @Param("billTimeEnd") LocalDateTime billTimeEnd);

    /**
     * 多账本统计整页用：分类占比（按 category_id 分组，预置分类同 ID 合并）。
     */
    List<StatsScopeCategoryVO> selectScopedCategorySummary(@Param("userId") Long userId,
                                                           @Param("ledgerIds") List<Long> ledgerIds,
                                                           @Param("type") Integer type,
                                                           @Param("billTimeStart") LocalDateTime billTimeStart,
                                                           @Param("billTimeEnd") LocalDateTime billTimeEnd);

    /**
     * 多账本统计整页用：标签占比（按 tag_id 分组，不按同名拼）。
     */
    List<StatsScopeTagVO> selectScopedTagSummary(@Param("userId") Long userId,
                                                 @Param("ledgerIds") List<Long> ledgerIds,
                                                 @Param("type") Integer type,
                                                 @Param("billTimeStart") LocalDateTime billTimeStart,
                                                 @Param("billTimeEnd") LocalDateTime billTimeEnd);

}