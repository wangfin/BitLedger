package com.bitledger.pojo.vo;

import lombok.Data;

import java.math.BigDecimal;
import java.util.List;

/**
 * 多账本日历月视图 出参对象
 */
@Data
public class CalendarMonthScopeVO {

    /**
     * 月份（yyyy-MM）
     */
    private String month;

    /**
     * 请求范围（ALL/SELECTED）
     */
    private String scope;

    /**
     * 实际参与统计的账本编号集合（wire 字符串；前端用于核对月/日期一致）
     */
    private List<String> ledgerIds;

    /**
     * 实际参与统计的账本（编号 + 名称）
     */
    private List<ScopeLedgerVO> ledgers;

    /**
     * 金额合计是否可用（false 表示存在混合币种/非人民币/无法确认币种，合计与每日金额均为 null）
     */
    private Boolean amountsAvailable;

    /**
     * 月总支出（amountsAvailable=false 时为 null）
     */
    private BigDecimal totalExpense;

    /**
     * 月总收入（amountsAvailable=false 时为 null）
     */
    private BigDecimal totalIncome;

    /**
     * 月结余（amountsAvailable=false 时为 null）
     */
    private BigDecimal balance;

    /**
     * 当月每日收支列表（补全所有日期，按日期升序；amountsAvailable=false 时每日金额为 null）
     */
    private List<CalendarMonthVO.DayItem> days;
}
