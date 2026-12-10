package com.bitledger.config;

import jakarta.annotation.PostConstruct;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * MCP 只读 Server 配置属性
 * <p>独立安全边界：同进程内默认关闭（{@code bitledger.mcp.enabled=false}），关闭时不注册
 * Streamable HTTP 端点与鉴权 Filter，端点直接 404；启用后才对外暴露只读工具。
 */
@Component
@ConfigurationProperties(prefix = "bitledger.mcp")
public class McpProperties {

    /**
     * MCP Server 开关（默认 false，回滚开关；开启前必须确认授权 Token 管理链路已就绪）
     */
    private boolean enabled = false;

    /**
     * Streamable HTTP 端点路径（后端原始路径；Nginx 反代去 /api 前缀后公网为 /api{endpoint-path}）
     */
    private String endpointPath = "/mcp";

    /**
     * 工具单次分页/列表最大条数上限（默认 50；禁止 pageSize=-1 不分页）
     */
    private int pageSizeMax = 50;

    /**
     * 每 Token 每分钟最大请求数（窗口限流，默认 120）
     */
    private int requestRatePerMinute = 120;

    /**
     * 每 Token 每日累计返回行数上限（默认 50000；进程内配额，重启重置、多实例不共享）
     */
    private long maxDailyRows = 50_000L;

    /**
     * 单次列表/统计返回条目硬上限（默认 500，超出截断并带 truncated 元数据）
     */
    private int maxListItems = 500;

    /**
     * 分页最大页数（默认 100，防止逐页扫全量）
     */
    private int maxPageNo = 100;

    /**
     * 配额表容量上限（防无界 map，默认 512）
     */
    private int quotaMaxEntries = 512;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getEndpointPath() {
        return endpointPath;
    }

    public void setEndpointPath(String endpointPath) {
        this.endpointPath = endpointPath;
    }

    public int getPageSizeMax() {
        return pageSizeMax;
    }

    public void setPageSizeMax(int pageSizeMax) {
        this.pageSizeMax = pageSizeMax;
    }

    public int getRequestRatePerMinute() {
        return requestRatePerMinute;
    }

    public void setRequestRatePerMinute(int requestRatePerMinute) {
        this.requestRatePerMinute = requestRatePerMinute;
    }

    public long getMaxDailyRows() {
        return maxDailyRows;
    }

    public void setMaxDailyRows(long maxDailyRows) {
        this.maxDailyRows = maxDailyRows;
    }

    public int getMaxListItems() {
        return maxListItems;
    }

    public void setMaxListItems(int maxListItems) {
        this.maxListItems = maxListItems;
    }

    public int getMaxPageNo() {
        return maxPageNo;
    }

    public void setMaxPageNo(int maxPageNo) {
        this.maxPageNo = maxPageNo;
    }

    public int getQuotaMaxEntries() {
        return quotaMaxEntries;
    }

    public void setQuotaMaxEntries(int quotaMaxEntries) {
        this.quotaMaxEntries = quotaMaxEntries;
    }

    /**
     * 启用后校验关键配置：endpoint-path 必须非空且以 / 开头（fail-closed）
     */
    @PostConstruct
    public void validate() {
        if (enabled) {
            if (endpointPath == null || !endpointPath.startsWith("/")) {
                throw new IllegalStateException("bitledger.mcp.endpoint-path 必须以 / 开头，当前值: "
                        + (endpointPath == null ? "<null>" : endpointPath));
            }
            if (pageSizeMax < 1 || pageSizeMax > 200) {
                throw new IllegalStateException("bitledger.mcp.page-size-max 必须在 1~200 之间，当前值: " + pageSizeMax);
            }
            if (requestRatePerMinute < 1 || requestRatePerMinute > 10_000) {
                throw new IllegalStateException("bitledger.mcp.request-rate-per-minute 必须在 1~10000 之间，当前值: "
                        + requestRatePerMinute);
            }
            if (maxDailyRows < 1) {
                throw new IllegalStateException("bitledger.mcp.max-daily-rows 必须大于 0");
            }
            if (maxListItems < 1 || maxListItems > 10_000) {
                throw new IllegalStateException("bitledger.mcp.max-list-items 必须在 1~10000 之间，当前值: " + maxListItems);
            }
            if (maxPageNo < 1 || maxPageNo > 10_000) {
                throw new IllegalStateException("bitledger.mcp.max-page-no 必须在 1~10000 之间，当前值: " + maxPageNo);
            }
        }
    }

}
