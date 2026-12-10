package com.bitledger.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 微信钱包一次性合并迁移开关（默认关闭，独立于批量账单/MCP/备注修复等其它开关）。
 * <p>{@link #expectedPreviewSha256} 是唯一允许执行的「只读预览」SHA-256：为空表示未批准任何执行（fail-closed）；
 * 只有与当前库状态重新计算的摘要完全一致才允许写入。
 * <p>该能力只处理服务端硬编码的四个指定账本/钱包，不接受任意账本或任意钱包输入，不是通用钱包合并功能。
 */
@Component
@ConfigurationProperties(prefix = "bitledger.wechat-wallet-merge")
public class WechatWalletMergeProperties {

    /**
     * 一次性合并迁移开关（默认 false；关闭时离线入口拒绝执行任何预览或写入）
     */
    private boolean enabled = false;

    /**
     * 唯一允许执行的只读预览 SHA-256（小写十六进制；默认空表示未批准任何执行）
     */
    private String expectedPreviewSha256 = "";

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getExpectedPreviewSha256() {
        return expectedPreviewSha256;
    }

    public void setExpectedPreviewSha256(String expectedPreviewSha256) {
        this.expectedPreviewSha256 = expectedPreviewSha256;
    }
}
