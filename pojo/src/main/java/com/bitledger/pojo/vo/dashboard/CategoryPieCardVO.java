package com.bitledger.pojo.vo.dashboard;

import lombok.Data;

import java.math.BigDecimal;
import java.util.List;

/**
 * 分类占比卡片 出参对象
 */
@Data
public class CategoryPieCardVO {

    /**
     * 分类占比分片（top 5，其余合并为"其他"）
     */
    private List<Slice> slices;

    /**
     * 当月总支出
     */
    private BigDecimal totalExpense;

    /**
     * 分类占比分片
     */
    @Data
    public static class Slice {
        private String name;
        private String icon;
        private BigDecimal amount;
        private Double percent;
    }
}
