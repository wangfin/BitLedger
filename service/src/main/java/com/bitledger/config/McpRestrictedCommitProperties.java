package com.bitledger.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 受限补录开关（默认关闭；独立于普通 write、批量草稿与历史备注修复开关，不随它们自动升级）。
 * <p>{@link #manifestFile} 指向服务端固定的已批准逐行清单；{@link #manifestSha256} 是该清单规范化文本的
 * SHA-256。两者任一为空都视为未批准任何清单（fail-closed）。清单内容不通过 MCP 入参传递，
 * 客户端只能提交操作类型和清单摘要，不能提供/覆盖金额、类型、来源指纹或跳过项。
 */
@Component
@ConfigurationProperties(prefix = "bitledger.mcp-restricted-commit")
public class McpRestrictedCommitProperties {

    /**
     * 受限补录开关（默认 false；关闭时工具不注册、已注册路径也安全拒绝）
     */
    private boolean enabled = false;

    /**
     * 已批准清单位置（支持 {@code file:} / {@code classpath:}；空表示未配置）
     */
    private String manifestFile = "";

    /**
     * 唯一允许执行的清单规范化文本 SHA-256（小写十六进制；空表示未批准任何清单）
     */
    private String manifestSha256 = "";

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getManifestFile() {
        return manifestFile;
    }

    public void setManifestFile(String manifestFile) {
        this.manifestFile = manifestFile;
    }

    public String getManifestSha256() {
        return manifestSha256;
    }

    public void setManifestSha256(String manifestSha256) {
        this.manifestSha256 = manifestSha256;
    }
}
