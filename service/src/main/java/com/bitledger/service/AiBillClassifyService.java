package com.bitledger.service;

import com.bitledger.pojo.vo.AiClassifyResultVO;

import java.util.List;

/**
 * AI 账单批量分类 Service
 */
public interface AiBillClassifyService {

    /**
     * 对指定账本的待分类账单执行 AI 批量分类
     *
     * @param ledgerId 账本 id
     * @param billIds  指定账单 id 列表；为 null 或空时取该账本全部待分类账单
     * @return 分类结果统计（成功/兜底/失败计数）
     */
    AiClassifyResultVO classify(Long ledgerId, List<Long> billIds);
}