package com.bitledger.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 历史备注专用修复开关（默认关闭；独立于批量账单与自主导入开关，不随它们自动升级）。
 * <p>{@link #manifestSha256} 是唯一允许执行的「规范化清单」SHA-256：为空表示未批准任何清单（fail-closed）；
 * 只有与该摘要完全一致的清单才允许执行，不能增删行或替换条目。
 * <p>该能力不授予业务读、普通/例外入账、批次回执或历史备注读取；仅做备注列的条件更新。
 */
@Component
@ConfigurationProperties(prefix = "bitledger.bill-remark-repair")
public class BillRemarkRepairProperties {

    /**
     * 历史备注修复开关（默认 false；关闭时入口不注册、已注册路径也安全拒绝）
     */
    private boolean enabled = false;

    /**
     * 唯一允许的规范化清单 SHA-256（小写十六进制；默认空表示未批准任何清单）
     */
    private String manifestSha256 = "";

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getManifestSha256() {
        return manifestSha256;
    }

    public void setManifestSha256(String manifestSha256) {
        this.manifestSha256 = manifestSha256;
    }
}
