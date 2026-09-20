package com.bitledger.service;

import com.bitledger.pojo.vo.AiOcrResultVO;

/**
 * AI 截图识别 Service
 */
public interface AiOcrService {

    /**
     * 识别支付截图/小票，返回结构化记账预填数据（不落库）
     *
     * @param ledgerId   账本编号
     * @param imageBytes 图片字节
     * @param filename   原始文件名（用于推断格式）
     * @return 识别结果
     */
    AiOcrResultVO recognize(Long ledgerId, byte[] imageBytes, String filename);
}
