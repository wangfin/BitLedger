package com.bitledger.service;

import com.bitledger.pojo.bo.BillPurifyBatchBO;
import com.bitledger.pojo.vo.AiPurifySuggestVO;

import java.util.List;

/**
 * AI 净化打标 Service
 */
public interface AiPurifyService {

    /**
     * 生成"不计入收支"批量建议（不落库，返回给前端预览）
     *
     * @param ledgerId 账本编号
     * @param billIds  指定账单 id 集合（可空，空则处理全部 type=1/2 账单）
     * @return 建议清单
     */
    AiPurifySuggestVO suggest(Long ledgerId, List<Long> billIds);

    /**
     * 批量确认写入"不计入收支"标记
     *
     * @param batchBO 确认条目
     * @return 实际写入条数
     */
    Integer applyBatch(BillPurifyBatchBO batchBO);
}
