package com.bitledger.pojo.vo;

import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 自然语言查账 出参对象
 */
@Data
public class AiQueryResultVO {

    /**
     * 类型（1支出 2收入）
     */
    private Integer type;

    /**
     * 相对时间范围（this_month/last_month/this_year/last_7_days/all）
     */
    private String timeRange;

    /**
     * 账单时间 - 起始（后端据相对时间计算，左闭右开）
     */
    private LocalDateTime billTimeStart;

    /**
     * 账单时间 - 截止
     */
    private LocalDateTime billTimeEnd;

    /**
     * 分类名称（命中则填充，未命中为 null）
     */
    private String categoryName;

    /**
     * 备注关键词
     */
    private String keyword;

    /**
     * 后端模板生成的查询结果描述
     */
    private String description;

    /**
     * 区间收支汇总
     */
    private StatsSummaryVO summary;

    /**
     * 账单列表（前 20 条）
     */
    private List<BillVO> bills;

    /**
     * 命中账单总数
     */
    private Long total;

}