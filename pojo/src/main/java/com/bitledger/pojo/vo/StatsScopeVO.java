package com.bitledger.pojo.vo;

import lombok.Data;

import java.util.List;

/**
 * 多账本统计整页快照 出参对象
 *
 * <p>同一范围一次返回汇总、趋势、日均、分类（支出/收入独立）与标签（支出/收入独立）。
 * 含非 CNY 或无法确认币种的参与收支时 amountsAvailable=false，所有金额/排名字段为 null，
 * 不返回可相加的汇总、趋势或排名，也不伪 0。
 */
@Data
public class StatsScopeVO {

    /**
     * 请求范围（ALL/SELECTED）
     */
    private String scope;

    /**
     * 实际参与统计的账本编号集合（wire 字符串）
     */
    private List<String> ledgerIds;

    /**
     * 实际参与统计的账本（编号 + 名称）
     */
    private List<ScopeLedgerVO> ledgers;

    /**
     * 统计开始时间（含，yyyy-MM-dd HH:mm:ss）
     */
    private String billTimeStart;

    /**
     * 统计结束时间（不含，yyyy-MM-dd HH:mm:ss）
     */
    private String billTimeEnd;

    /**
     * 趋势粒度（day/month）
     */
    private String granularity;

    /**
     * 周期日历天数（日均分母；不乘账本数）
     */
    private Integer days;

    /**
     * 金额/排名是否可用（false 时以下金额字段均为 null）
     */
    private Boolean amountsAvailable;

    /**
     * 区间收支汇总（不可用时 null）
     */
    private StatsSummaryVO summary;

    /**
     * 区间收支趋势（不可用时 null；可用但无数据时为空列表）
     */
    private List<StatsTrendVO> trend;

    /**
     * 区间日均（不可用时 null；日均分母为 days）
     */
    private DailyAverageVO dailyAverage;

    /**
     * 支出分类占比（不可用时 null；可用但无数据时为空列表）
     */
    private List<StatsScopeCategoryVO> categoryExpense;

    /**
     * 收入分类占比（不可用时 null；可用但无数据时为空列表）
     */
    private List<StatsScopeCategoryVO> categoryIncome;

    /**
     * 支出标签占比（不可用时 null；可用但无数据时为空列表）
     */
    private List<StatsScopeTagVO> tagExpense;

    /**
     * 收入标签占比（不可用时 null；可用但无数据时为空列表）
     */
    private List<StatsScopeTagVO> tagIncome;
}
