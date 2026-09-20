package com.bitledger.pojo.vo;

import lombok.Data;

import java.math.BigDecimal;
import java.util.List;

/**
 * AI 周期发现 出参对象
 * <p>候选由后端按 type+wallet+category+规范化remark/amount 聚合推断（至少 3 次出现），
 * AI 仅对候选排序/生成理由，不能凭空新增候选或 ID；
 * 前端点"采用"只把值填入现有创建表单，由用户保存走现有 `/recurring/create`，不自动写入。
 */
@Data
public class AiRecurringSuggestVO {

    /**
     * 建议候选列表（按 AI 排序，最多 limit 条）
     */
    private List<Candidate> candidates;

    /**
     * 周期发现候选
     */
    @Data
    public static class Candidate {
        /** 类型（1支出 2收入） */
        private Integer type;
        /** 钱包编号（取自候选原始账单，须属于该账本） */
        private Long walletId;
        /** 分类编号（取自候选原始账单，须属于该账本） */
        private Long categoryId;
        /** 稳定金额（取出现次数最多的原金额） */
        private BigDecimal amount;
        /** 周期类型（1每月 2每周） */
        private Integer periodType;
        /** 每月触发日（period_type=1） */
        private Integer dayOfMonth;
        /** 每周触发星期（period_type=2，1-7，1=周一） */
        private Integer dayOfWeek;
        /** 备注（规范化后的原始备注） */
        private String remark;
        /** 置信度（0~1，越小越稳定） */
        private BigDecimal confidence;
        /** 出现次数（序列账单数，后端按日期序列统计，供用户核对） */
        private Integer occurrenceCount;
        /** 日期序列（yyyy-MM-dd，时间升序，后端按真实账单统计，供用户/AI 核对） */
        private List<String> dateList;
        /** AI 生成的理由 */
        private String reason;
    }

}
