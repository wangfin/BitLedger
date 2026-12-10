package com.bitledger.pojo.vo;

import lombok.Data;

import java.math.BigDecimal;
import java.util.List;

/**
 * 多账本全天账单明细 出参对象
 */
@Data
public class BillCalendarDayScopeVO {

    /**
     * 日期（yyyy-MM-dd）
     */
    private String date;

    /**
     * 请求范围（ALL/SELECTED）
     */
    private String scope;

    /**
     * 实际参与查询的账本编号集合（wire 字符串；前端用于核对月/日期一致）
     */
    private List<String> ledgerIds;

    /**
     * 实际参与查询的账本（编号 + 名称）
     */
    private List<ScopeLedgerVO> ledgers;

    /**
     * 金额合计是否可用（false 表示存在混合币种/非人民币/无法确认币种，日小计为 null）
     */
    private Boolean amountsAvailable;

    /**
     * 全天支出小计（amountsAvailable=false 时为 null；统计全天，不只本页）
     */
    private BigDecimal dayExpense;

    /**
     * 全天收入小计（amountsAvailable=false 时为 null；统计全天，不只本页）
     */
    private BigDecimal dayIncome;

    /**
     * 全天账单总数（不只本页）
     */
    private Long total;

    /**
     * 页码
     */
    private Integer pageNo;

    /**
     * 每页条数（-1 表示不分页）
     */
    private Integer pageSize;

    /**
     * 当前页账单明细（按 billTime 倒序、id 倒序全局稳定排序）
     */
    private List<BillScopeDailyItemVO> list;
}
