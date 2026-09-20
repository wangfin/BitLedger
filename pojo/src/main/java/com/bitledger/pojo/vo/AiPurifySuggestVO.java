package com.bitledger.pojo.vo;

import lombok.Data;

import java.util.List;

/**
 * AI 净化打标 建议结果 出参对象
 */
@Data
public class AiPurifySuggestVO {

    /**
     * 建议条目列表
     */
    private List<Item> items;

    /**
     * 建议标记"不计入收支"的条数
     */
    private Integer suggestCount;

    /**
     * 总处理条数（含规则未命中但 AI 未建议的）
     */
    private Integer totalCount;

    /**
     * 建议条目
     */
    @Data
    public static class Item {
        /**
         * 账单编号
         */
        private Long billId;
        /**
         * 账单备注
         */
        private String remark;
        /**
         * 账单金额
         */
        private java.math.BigDecimal amount;
        /**
         * 账单时间（yyyy-MM-dd）
         */
        private String billTime;
        /**
         * 建议值（1=建议不计入收支，0=建议正常计入）
         */
        private Integer suggestExclude;
        /**
         * 来源（RULE=关键词规则 / AI=大模型判断）
         */
        private String source;
        /**
         * 理由
         */
        private String reason;
    }
}
