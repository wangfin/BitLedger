package com.bitledger.service;

import com.bitledger.pojo.vo.WechatWalletMergePreviewVO;

/**
 * 微信钱包一次性合并迁移（固定四个指定账本，不接受任意账本/钱包输入）。
 */
public interface WechatWalletMergeService {

    /**
     * 只读预览：读取固定批准清单内四个账本的钱包/账单/周期规则/活草稿状态，计算绑定摘要。
     * <p>不写入任何数据，不修改余额、账单、草稿、周期规则或钱包。
     *
     * @return 预览快照（含 planSha256 与阻断原因码）
     */
    WechatWalletMergePreviewVO preview();

    /**
     * 执行已批准的合并迁移：同一事务内完成日常/旅行合并、房车改名并核对投资账本；
     * 任一钱包/账本/账单引用异常或影响行数与预览不一致时整次回滚。
     *
     * @param expectedPreviewSha256 已审阅的只读预览摘要（必须与当前库状态重新计算值一致）
     * @return 执行前的预览快照（用于计数核对）
     */
    WechatWalletMergePreviewVO apply(String expectedPreviewSha256);
}
