package com.bitledger.pojo.vo;

import lombok.Data;

import java.math.BigDecimal;
import java.util.List;

/**
 * Token Monitor 快照 出参对象（兼容 Token Monitor 0.54 `/api/stats`）
 * <p>仅承载页面需要字段：保留根字段 updatedAt/periods/limits/devices 兼容现页，
 * 新增 history（趋势预览）；过滤 accountKey/accountEmail/webAccountKey/balance/会话/项目等
 * 身份与自由字段，不直接返回 Map/JsonNode。
 */
@Data
public class TokenMonitorSnapshotVO {

    /**
     * 上游统计聚合更新时间（ISO-8601 字符串，解析失败为 null）
     */
    private String updatedAt;

    /**
     * 三个时间周期（今日/本月/全部时间）的用量汇总
     */
    private Periods periods;

    /**
     * 额度限制（provider 白名单，多账户按 provider 分组）
     */
    private Limits limits;

    /**
     * 设备用量列表（仅裁剪后字段）
     */
    private List<Device> devices;

    /**
     * 趋势预览（daily 30 / monthly 12），新增于 0.54 兼容
     */
    private History history;

    /**
     * 时间周期分组（今日/本月/全部时间）
     */
    @Data
    public static class Periods {

        /**
         * 今日周期
         */
        private Period today;

        /**
         * 本月周期
         */
        private Period month;

        /**
         * 全部时间周期
         */
        private Period allTime;
    }

    /**
     * 单周期用量汇总
     */
    @Data
    public static class Period {

        /**
         * 该周期 Token 总量（整数，缺失为 null）
         */
        private Long totalTokens;

        /**
         * 该周期费用（USD，最多 8 位小数）
         */
        private BigDecimal costUsd;

        /**
         * 该周期 opencode 客户端 Token 数（缺失为 null）
         */
        private Long openCodeTokens;

        /**
         * 工具维度用量（按 clientId 聚合，tokens 降序，0..64）
         */
        private List<ToolUsage> tools;

        /**
         * 模型维度用量（按 clientId+modelName 聚合，tokens 降序，0..200）
         */
        private List<ModelUsage> models;
    }

    /**
     * 工具维度用量行
     */
    @Data
    public static class ToolUsage {

        /**
         * 工具（client）标识（白名单内）
         */
        private String clientId;

        /**
         * 工具显示名（品牌字典，缺失为原始 id）
         */
        private String clientName;

        /**
         * 该工具 Token 数（整数）
         */
        private Long tokens;

        /**
         * 该工具费用（USD）
         */
        private BigDecimal costUsd;
    }

    /**
     * 模型维度用量行
     */
    @Data
    public static class ModelUsage {

        /**
         * 模型所属工具（client）标识（白名单内）
         */
        private String clientId;

        /**
         * 模型所属工具显示名（品牌字典，缺失为原始 id）
         */
        private String clientName;

        /**
         * 模型名（NFC+trim<=128，允许合法 provider/model 单斜杠形式）
         */
        private String modelName;

        /**
         * 该模型 Token 数（整数）
         */
        private Long tokens;

        /**
         * 该模型费用（USD）
         */
        private BigDecimal costUsd;
    }

    /**
     * 额度限制聚合
     */
    @Data
    public static class Limits {

        /**
         * provider 列表（固定白名单顺序；同 provider 多账户按输入顺序赋 accountNo 1..N）
         */
        private List<Provider> providers;
    }

    /**
     * provider 额度行
     */
    @Data
    public static class Provider {

        /**
         * provider 标识（固定白名单）
         */
        private String provider;

        /**
         * provider 显示名（品牌字典，缺失为原始 id）
         */
        private String providerName;

        /**
         * 同 provider 内的账户序号（1..N，response-local，不返回身份字段）
         */
        private Integer accountNo;

        /**
         * 计划标签（planLabel 优先，兼容 0.54 老 accountLabel；trim<=32 且拒绝 @/URL/控制符）
         */
        private String planLabel;

        /**
         * 状态（白名单内，未知输出 unknown）
         */
        private String status;

        /**
         * 是否过期（true 表示上次刷新数据已过时）
         */
        private Boolean stale;

        /**
         * 该 provider 状态更新时间（ISO-8601 字符串）
         */
        private String updatedAt;

        /**
         * 额度窗口列表（最多 32/账号，按 kind 固定顺序排序）
         */
        private List<Window> windows;
    }

    /**
     * 额度窗口
     */
    @Data
    public static class Window {

        /**
         * 窗口类型（session / daily / weekly / billing）
         */
        private String kind;

        /**
         * 窗口计量（credits / spend / null）
         */
        private String metric;

        /**
         * 窗口展示标签（缺失为 null）
         */
        private String label;

        /**
         * 已用量（绝对值，可为小数如 credits 金额；缺失为 null）
         */
        private BigDecimal used;

        /**
         * 配额总量（绝对值，可为小数；缺失为 null）
         */
        private BigDecimal limit;

        /**
         * 剩余量（绝对值，可为小数；缺失为 null）
         */
        private BigDecimal remaining;

        /**
         * 已用百分比（0-100，缺失/超界为 null，不钳制）
         */
        private BigDecimal usedPercent;

        /**
         * 剩余百分比（0-100，缺失/超界为 null，不钳制）
         */
        private BigDecimal remainingPercent;

        /**
         * 重置时间（ISO-8601 字符串，缺失为 null）
         */
        private String resetsAt;

        /**
         * 币种代码（[A-Z][A-Z0-9]{0,7}，缺失为 null）
         */
        private String currency;

        /**
         * 是否计量桶（真实 boolean，缺失为 false）
         */
        private Boolean additional;

        /**
         * 是否显示仪表（按 0.54 语义：缺失代表 true，仅显式 false 才为 false）
         */
        private Boolean showMeter;
    }

    /**
     * 设备用量行（不映射 device limits/clientHealth/history/sessions/projects/metadata）
     */
    @Data
    public static class Device {

        /**
         * 设备编号
         */
        private String deviceId;

        /**
         * 设备主机名
         */
        private String hostname;

        /**
         * 设备平台（如 darwin-arm64）
         */
        private String platform;

        /**
         * 设备系统名
         */
        private String osName;

        /**
         * 设备系统版本
         */
        private String osVersion;

        /**
         * 是否过期（true 表示上次上报已过时）
         */
        private Boolean stale;

        /**
         * 设备最后更新时间（ISO-8601 字符串）
         */
        private String updatedAt;

        /**
         * 今日周期用量（仅 totalTokens；tools/models 应为 null）
         */
        private Period today;

        /**
         * 本月周期用量
         */
        private Period month;

        /**
         * 全部时间周期用量
         */
        private Period allTime;
    }

    /**
     * 趋势预览
     */
    @Data
    public static class History {

        /**
         * 按日趋势（最近 30 有效点，升序）
         */
        private List<TrendPoint> daily;

        /**
         * 按月趋势（最近 12 有效点，升序）
         */
        private List<TrendPoint> monthly;
    }

    /**
     * 趋势点
     */
    @Data
    public static class TrendPoint {

        /**
         * 日 key（yyyy-MM-dd）或月 key（yyyy-MM）
         */
        private String key;

        /**
         * 该点 Token 数（整数）
         */
        private Long tokens;

        /**
         * 该点费用（USD）
         */
        private BigDecimal costUsd;

        /**
         * 该点活跃时长（毫秒，整数）
         */
        private Long activeTimeMs;
    }

}
