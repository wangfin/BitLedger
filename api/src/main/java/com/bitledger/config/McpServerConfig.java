package com.bitledger.config;

import com.bitledger.mcp.BillBatchUploadServlet;
import com.bitledger.mcp.BillRemarkRepairServlet;
import com.bitledger.mcp.McpTools;
import com.bitledger.service.BillBatchService;
import com.bitledger.service.BillRemarkRepairService;
import com.bitledger.service.LedgerService;
import com.bitledger.service.McpTokenService;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpStatelessSyncServer;
import io.modelcontextprotocol.server.transport.HttpServletStatelessServerTransport;
import io.modelcontextprotocol.spec.McpSchema;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServlet;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.boot.web.servlet.ServletRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

import java.util.Map;

/**
 * MCP 只读 Server 配置（独立安全边界，默认关闭；官方 stateless Streamable HTTP，无会话）
 * <p>{@code bitledger.mcp.enabled=false}（默认）时不注册任何 MCP 端点/Filter，端点直接 404，
 * 与 REST 完全隔离：MCP 走独立 Servlet（绕过 DispatcherServlet，不受 AuthInterceptor /
 * GlobalResponseAdvice / GlobalExceptionHandler 污染），由 {@link McpAuthFilter} 专用授权。
 * <p><b>stateless 传输</b>：不维护服务端会话（消除会话复用/会话 map），GET 直接 405（读取无法经 SSE 绕过计量），
 * 每个请求独立鉴权；官方 Java SDK 客户端已验证兼容。端点路径为后端原始路径 {@code /mcp}，
 * 经 Nginx {@code /api} 反代后公网为 {@code https://实际域名/api/mcp}。
 */
@Configuration
@ConditionalOnProperty(prefix = "bitledger.mcp", name = "enabled", havingValue = "true")
public class McpServerConfig {

    @Resource
    private McpProperties mcpProperties;

    @Resource
    private McpTools mcpTools;

    @Resource
    private BillBatchProperties billBatchProperties;

    @Resource
    private BillRemarkRepairProperties billRemarkRepairProperties;

    @Resource
    private McpWriteProperties mcpWriteProperties;

    @Resource
    private BillBatchService billBatchService;

    @Resource
    private BillRemarkRepairService billRemarkRepairService;

    @Resource
    private LedgerService ledgerService;

    @Resource
    private McpTokenService mcpTokenService;

    @Resource
    private ObjectMapper objectMapper;

    /**
     * MCP stateless Streamable HTTP 传输（HttpServlet 实现）：独立 Servlet，不走 Spring MVC DispatcherServlet。
     * 生命周期由 Servlet 容器在停机时调用其 {@code destroy()} 处理，无需 Spring destroyMethod。
     * <p>使用独立 ObjectMapper（含 JSR-310），避免应用全局 Long/时间序列化定制干扰 MCP 协议消息。
     * <p>{@code contextExtractor}：把 {@link McpAuthFilter} 已校验的授权结果写入传输层
     * {@code McpTransportContext}（随请求传递），stateless 工具处理器直接接收该上下文（线程安全）。
     */
    @Bean
    public HttpServletStatelessServerTransport mcpTransportProvider() {
        return HttpServletStatelessServerTransport.builder()
                .objectMapper(createMcpObjectMapper())
                .messageEndpoint(mcpProperties.getEndpointPath())
                .contextExtractor(request -> McpTransportContext.create(
                        McpRequestContext.get() == null
                                ? Map.of()
                                : Map.of(McpTools.AUTH_CONTEXT_KEY, McpRequestContext.get())))
                .build();
    }

    /**
     * 创建 MCP 专用 ObjectMapper（仅用于 MCP 协议 codec，非全局业务 Mapper；测试复用同工厂避免漂移）。
     * <p>除 JSR-310 支持外，关闭 {@code FAIL_ON_UNKNOWN_PROPERTIES}：MCP 协议要求忽略未知字段
     * （协议前向兼容）。0.12.1 的 {@code ClientCapabilities$Elicitation} 为空 Record，而新版 OpenCode
     * 客户端 initialize 会声明 {@code elicitation: { form: {}, url: {} }}（MCP 2025-11-25 elicitation 规范），
     * 严格模式会因未知嵌套字段拒绝握手（实测 -32603：{@code InitializeRequest["capabilities"]->
     * ClientCapabilities["elicitation"]->ClientCapabilities$Elicitation["form"]}）。
     * <p>同一 Mapper 同时用于两处解码：① 传输层把原始 JSON 解析为 {@code JSONRPCMessage}
     * （{@code HttpServletStatelessServerTransport.objectMapper}）；② 服务端把 {@code params} 转成
     * 类型化请求（{@code McpServer.sync(...).objectMapper(...)}，未设置时 SDK 会新建严格 Mapper）。
     * 仅放宽 MCP codec，不影响业务 DTO 全局 ObjectMapper 的严格校验。
     */
    public static ObjectMapper createMcpObjectMapper() {
        ObjectMapper objectMapper = new ObjectMapper();
        objectMapper.registerModule(new JavaTimeModule());
        objectMapper.configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
        return objectMapper;
    }

    /**
     * MCP stateless 同步服务器：无会话、每请求独立鉴权；工具处理器直接接收 {@link McpTransportContext}（线程安全），
     * 不依赖 ThreadLocal 跨线程传播；关闭时优雅释放。
     */
    @Bean(destroyMethod = "close")
    public McpStatelessSyncServer mcpSyncServer(HttpServletStatelessServerTransport transport) {
        return McpServer.sync(transport)
                .objectMapper(createMcpObjectMapper())
                .serverInfo("bitledger-mcp", "1.0.0")
                .capabilities(McpSchema.ServerCapabilities.builder().tools(true).build())
                .instructions("BitLedger 财务数据查询、批量账单草稿与入账服务（stateless）。"
                        + "只读工具查询授权账本；账单工具按 Token 作用域：bill_draft 只预览草稿/保存分类钱包建议，不入账；"
                        + "bill_apply 对显式选集的普通收支行入账；bill_apply_exception 另允许服务端证据一致的现金奖励/软件订阅例外；"
                        + "bill_import 为旧版整批入账，提交批次内所有已就绪普通行，不能挑行或补录未知类型；"
                        + "该 scope 仅保留既有 Token 执行兼容，已停止新签发。"
                        + "2026-11-26 起新签只接受 read（只读，含批次列表/预览/来源核对）与 write（读写：草稿建议、上传建草稿、"
                        + "精确选集、本地整理结构化提交、备注修复）两档，备注出站由签发时的 includeRemark 决定；"
                        + "新 write 不含旧整批提交与 UNKNOWN_TYPE 例外，且受 MCP_WRITE_ENABLED 总闸约束。"
                        + "bill_structured 可读/建草稿/精确选集，并直接提交本地整理的普通人民币收支；不含例外、旧整批或完整备注。"
                        + "bill_structured_exception 为合并型日常账单授权：在 bill_structured 之上另允许服务端证据一致的"
                        + "现金奖励/软件订阅例外；旧 bill_structured Token 不会自动获得例外。"
                        + "写入会更新钱包余额。"
                        + "本地受限 ingress 开启时可上传建草稿，并由 list_bill_batches 发现批次。"
                        + "列出批次用 ledgerId；预览/建议/入账/回执用 batchId；"
                        + "核对来源同时用 ledgerId、batchId 和 rowNos，具体参数以工具定义为准；"
                        + "服务端按批次所属账本核对授权。"
                        + "不返回账号、交易号或原文件；完整备注仅含备注出站的授权（旧 read_with_remark 或新 read/write + includeRemark）返回，钱包余额仅由资产汇总工具返回。"
                        + "apply 重试请用同一 requestKey，先查 get_bill_import_receipt，不要因失败重复写入。")
                .tools(mcpTools.toolSpecifications())
                .build();
    }

    /**
     * 注册 MCP Servlet 到端点路径（绕过 DispatcherServlet，避免 REST 拦截器/响应包装污染协议）
     */
    @Bean
    public ServletRegistrationBean<HttpServlet> mcpServletRegistration(
            HttpServletStatelessServerTransport transport) {
        ServletRegistrationBean<HttpServlet> registration =
                new ServletRegistrationBean<>(transport, mcpProperties.getEndpointPath());
        registration.setName("bitledgerMcpStreamableHttp");
        registration.setAsyncSupported(true);
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return registration;
    }

    /**
     * 注册 MCP 专用鉴权 Filter（仅绑定端点路径；MCP Token 高熵、服务端只存摘要，普通 REST 不接受 MCP Token；
     * 含窗口请求限流与 stateless 声明头）
     */
    @Bean
    public FilterRegistrationBean<McpAuthFilter> mcpAuthFilterRegistration(McpAuthFilter authFilter) {
        FilterRegistrationBean<McpAuthFilter> registration = new FilterRegistrationBean<>(authFilter);
        registration.addUrlPatterns(mcpProperties.getEndpointPath());
        registration.setName("bitledgerMcpAuthFilter");
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return registration;
    }

    /**
     * MCP 专用鉴权 Filter 实例（构造注入，非 @Component，避免被 Spring Boot 自动注册为全局 Filter；
     * 内置端点路径守卫，即使被误注册为全局也只会拦截 MCP 端点路径）
     */
    @Bean
    public McpAuthFilter mcpAuthFilter(com.bitledger.service.McpTokenService mcpTokenService,
                                       com.bitledger.service.impl.McpQuotaService mcpQuotaService) {
        return new McpAuthFilter(mcpTokenService, mcpQuotaService, mcpProperties.getEndpointPath());
    }

    /**
     * 本地受限接入的独立二进制上传 Servlet（精确路径；默认关闭）。
     * <p>不改原 {@code /mcp} 与 JWT 上传入口；仅当批量开关 + ingress 开关同时开启时启用注册。
     */
    @Bean
    public ServletRegistrationBean<HttpServlet> billBatchUploadServletRegistration() {
        BillBatchUploadServlet servlet = new BillBatchUploadServlet(billBatchService, ledgerService,
                mcpTokenService, billBatchProperties, mcpWriteProperties, objectMapper);
        ServletRegistrationBean<HttpServlet> registration =
                new ServletRegistrationBean<>(servlet, BillBatchUploadServlet.UPLOAD_PATH);
        registration.setName("bitledgerBillBatchUpload");
        registration.setAsyncSupported(false);
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        registration.setEnabled(billBatchProperties.isEnabled() && billBatchProperties.isIngressEnabled());
        return registration;
    }

    /**
     * 上传 Servlet 的专用 MCP 鉴权 Filter 实例（精确路径；复用 Token/限流/撤销复核，不将原 Filter 变全局）。
     */
    @Bean
    public FilterRegistrationBean<McpAuthFilter> billBatchUploadAuthFilterRegistration(
            com.bitledger.service.impl.McpQuotaService mcpQuotaService) {
        McpAuthFilter filter = new McpAuthFilter(mcpTokenService, mcpQuotaService,
                BillBatchUploadServlet.UPLOAD_PATH);
        FilterRegistrationBean<McpAuthFilter> registration = new FilterRegistrationBean<>(filter);
        registration.addUrlPatterns(BillBatchUploadServlet.UPLOAD_PATH);
        registration.setName("bitledgerBillBatchUploadAuthFilter");
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        registration.setEnabled(billBatchProperties.isEnabled() && billBatchProperties.isIngressEnabled());
        return registration;
    }

    /**
     * 历史备注专用修复入口（精确路径；默认关闭）。
     * <p>与批量上传/入账完全独立：仅当备注修复开关开启时注册，且自身再校验 scope/账本/清单摘要。
     */
    @Bean
    public ServletRegistrationBean<HttpServlet> billRemarkRepairServletRegistration() {
        BillRemarkRepairServlet servlet = new BillRemarkRepairServlet(billRemarkRepairService, ledgerService,
                mcpTokenService, billRemarkRepairProperties, mcpWriteProperties, objectMapper);
        ServletRegistrationBean<HttpServlet> registration =
                new ServletRegistrationBean<>(servlet, BillRemarkRepairServlet.APPLY_PATH);
        registration.setName("bitledgerBillRemarkRepair");
        registration.setAsyncSupported(false);
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        registration.setEnabled(billRemarkRepairProperties.isEnabled());
        return registration;
    }

    /**
     * 备注修复入口的专用 MCP 鉴权 Filter（精确路径；复用 Token/限流/撤销复核，不改原 Filter 作用域）。
     */
    @Bean
    public FilterRegistrationBean<McpAuthFilter> billRemarkRepairAuthFilterRegistration(
            com.bitledger.service.impl.McpQuotaService mcpQuotaService) {
        McpAuthFilter filter = new McpAuthFilter(mcpTokenService, mcpQuotaService,
                BillRemarkRepairServlet.APPLY_PATH);
        FilterRegistrationBean<McpAuthFilter> registration = new FilterRegistrationBean<>(filter);
        registration.addUrlPatterns(BillRemarkRepairServlet.APPLY_PATH);
        registration.setName("bitledgerBillRemarkRepairAuthFilter");
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        registration.setEnabled(billRemarkRepairProperties.isEnabled());
        return registration;
    }

}
