package com.bitledger.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 批量账单能力独立开关（默认关闭；同时控制 JWT 批次接口与两个 MCP 草稿工具注册）。
 * <p>{@link #autonomousEnabled} 是 2026-11-17 批准的独立金融写开关：默认关闭，与 {@link #enabled} 相互独立；
 * 只有两者同时开启才注册/执行 {@code commit_bill_batch}；旧 {@code bill_import} Token 仍可执行，
 * 但服务端已停止新签。既有人工站内确认路径不受该开关影响。
 */
@Component
@ConfigurationProperties(prefix = "bitledger.bill-batch")
public class BillBatchProperties {

    /**
     * 批量账单能力开关（默认 false；关闭时批次 Controller 不注册，MCP 新工具不注册）
     */
    private boolean enabled = false;

    /**
     * 自主导入（MCP 金融提交）开关（默认 false；ENV BILL_BATCH_AUTONOMOUS_ENABLED）
     */
    private boolean autonomousEnabled = false;

    /**
     * 本地受限接入开关（默认 false；ENV BILL_BATCH_INGRESS_ENABLED）
     * <p>2026-11-18 批准的本地插件例外：仅控制 MCP 独立二进制上传 Servlet 与
     * {@code list_bill_batches} 发现工具；不改变 JWT 上传、旧 MCP scope 或既有 14 工具行为。
     */
    private boolean ingressEnabled = false;

    /**
     * 精确选集快速入账开关（默认 false；ENV BILL_BATCH_FAST_APPLY_ENABLED）
     * <p>控制 {@code bill_apply}/{@code bill_apply_exception} 授权创建、{@code apply_bill_import}
     * 与 {@code get_bill_import_receipt} 的注册和执行；不影响旧 {@code bill_import} 全量提交。
     */
    private boolean fastApplyEnabled = false;

    /**
     * UNKNOWN_TYPE 普通收支例外开关（默认 false；ENV BILL_BATCH_UNKNOWN_TYPE_EXCEPTION_ENABLED）
     * <p>仅在 {@link #fastApplyEnabled} 同时开启时，允许 {@code bill_apply_exception} 授权
     * 提交有服务端来源证据的现金奖励/软件订阅行；关闭时例外行一律拒绝。
     */
    private boolean unknownTypeExceptionEnabled = false;

    /**
     * 本地整理结构化直接入账开关（默认 false；ENV BILL_BATCH_STRUCTURED_ENABLED）
     * <p>独立控制 {@code bill_structured} 授权创建、{@code submit_structured_bills} 注册/执行与
     * {@code get_structured_bill_receipt} 查询；不改变旧上传、旧整批、精确选集或备注修复语义。
     */
    private boolean structuredEnabled = false;

    /**
     * 一次性奖励许可签发入口开关（默认 false；本地运维入口专用）。
     * <p>只控制运维签发/撤销入口是否可执行；入账侧不读该开关，只认已持久化的有效许可，
     * 因此关闭签发不会放宽或收紧任何既有入账路径。
     */
    private boolean permitIssueEnabled = false;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public boolean isAutonomousEnabled() {
        return autonomousEnabled;
    }

    public void setAutonomousEnabled(boolean autonomousEnabled) {
        this.autonomousEnabled = autonomousEnabled;
    }

    public boolean isIngressEnabled() {
        return ingressEnabled;
    }

    public void setIngressEnabled(boolean ingressEnabled) {
        this.ingressEnabled = ingressEnabled;
    }

    public boolean isFastApplyEnabled() {
        return fastApplyEnabled;
    }

    public void setFastApplyEnabled(boolean fastApplyEnabled) {
        this.fastApplyEnabled = fastApplyEnabled;
    }

    public boolean isUnknownTypeExceptionEnabled() {
        return unknownTypeExceptionEnabled;
    }

    public void setUnknownTypeExceptionEnabled(boolean unknownTypeExceptionEnabled) {
        this.unknownTypeExceptionEnabled = unknownTypeExceptionEnabled;
    }

    public boolean isStructuredEnabled() {
        return structuredEnabled;
    }

    public void setStructuredEnabled(boolean structuredEnabled) {
        this.structuredEnabled = structuredEnabled;
    }

    public boolean isPermitIssueEnabled() {
        return permitIssueEnabled;
    }

    public void setPermitIssueEnabled(boolean permitIssueEnabled) {
        this.permitIssueEnabled = permitIssueEnabled;
    }
}
