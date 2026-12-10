package com.bitledger.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * MCP 读写档总闸（默认关闭；ENV {@code MCP_WRITE_ENABLED}）。
 * <p>显式关闭时：拒绝新 {@code write} 档签发，并阻断新旧所有 MCP 金融写/草稿写/备注修复的执行准入
 * （commit_bill_batch、apply_bill_import、submit_structured_bills、prepare_bill_batch、
 * {@code /mcp/bill-batch/upload}、{@code /mcp/bill-remark-repair/apply}）。
 * <p>不追溯取消已准入事务；不影响只读工具与既有有效授权的回执查询
 * （get_bill_import_receipt / get_structured_bill_receipt 仍可查）。
 * <p>该开关只做「与」收紧：不会打开任何原本关闭的旧路径（旧 7 个开关继续管各自旧路径）。
 */
@Component
@ConfigurationProperties(prefix = "bitledger.mcp-write")
public class McpWriteProperties {

    /**
     * 读写档总闸（默认 false；ENV MCP_WRITE_ENABLED，非 secret）
     */
    private boolean enabled = false;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }
}
