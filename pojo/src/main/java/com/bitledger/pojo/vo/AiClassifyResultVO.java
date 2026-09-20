package com.bitledger.pojo.vo;

import lombok.Data;

/**
 * AI 账单批量分类结果 出参对象
 */
@Data
public class AiClassifyResultVO {

    /**
     * 成功分类数（AI 返回合法分类并落库）
     */
    private Integer successCount;

    /**
     * 兜底分类数（无法解析或非法分类，落到原兜底分类）
     */
    private Integer fallbackCount;

    /**
     * 失败数（AI 调用或落库异常）
     */
    private Integer failCount;

    /**
     * 关键词命中数（未走 AI，直接按关键词分类规则落库）
     */
    private Integer keywordCount;

}