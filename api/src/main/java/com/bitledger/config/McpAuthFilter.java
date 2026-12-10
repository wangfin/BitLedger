package com.bitledger.config;

import cn.hutool.core.util.StrUtil;
import com.bitledger.service.McpAuthResult;
import com.bitledger.service.McpTokenService;
import com.bitledger.service.impl.McpQuotaService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * MCP 端点专用鉴权 Filter（仅由 {@link McpServerConfig} 注册到 MCP Streamable HTTP 端点路径，不影响 REST）
 * <p>独立安全边界：普通 REST 的 AuthInterceptor/JWT 不适用于 MCP（MCP Token 非 JWT），
 * 这里对 MCP 端点每个请求（初始化/工具调用/通知，stateless 下 GET/DELETE 会被传输层拒绝但同样计费）独立校验
 * 「账号 enabled + 授权有效/未撤销 + 未过期 + 作用域 + 窗口限流」，通过后写入 {@link McpRequestContext}，
 * 请求结束 finally 清理；不通过统一 401 / 429。
 * <p>MCP Token 高熵且服务端只存摘要，本 Filter 不落日志明文。
 * <p>注意：不作为 {@code @Component} 注册（避免 Spring Boot 将其自动注册为全局 {@code /*} Filter），
 * 仅通过 FilterRegistrationBean 绑定到端点路径；并内置端点路径守卫（相对 context-path 匹配）。
 */
public class McpAuthFilter extends OncePerRequestFilter {

    /**
     * 请求头名称
     */
    private static final String HEADER_AUTHORIZATION = "Authorization";

    /**
     * token 前缀
     */
    private static final String TOKEN_PREFIX = "Bearer ";

    /**
     * MCP Token 校验服务
     */
    private final McpTokenService mcpTokenService;

    /**
     * MCP 请求限流
     */
    private final McpQuotaService mcpQuotaService;

    /**
     * MCP 端点路径（仅处理该路径请求；防御性隔离，防止误注册为全局 Filter 时影响 REST）
     */
    private final String endpointPath;

    public McpAuthFilter(McpTokenService mcpTokenService, McpQuotaService mcpQuotaService, String endpointPath) {
        this.mcpTokenService = mcpTokenService;
        this.mcpQuotaService = mcpQuotaService;
        this.endpointPath = endpointPath;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        // 防御：仅处理 MCP 端点路径的请求，其余路径一律放行，避免本 Filter 被误注册为全局 /* 时污染 REST；
        // 路径比较去掉 context-path，兼容部署在子路径的情况
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return endpointPath == null || !endpointPath.equals(path);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        // 防御性清理：上一请求若经异常路径残留，先清空
        McpRequestContext.clear();
        // 解析 Authorization: Bearer <token>
        String authorization = request.getHeader(HEADER_AUTHORIZATION);
        String token = null;
        if (authorization != null && authorization.startsWith(TOKEN_PREFIX)) {
            token = authorization.substring(TOKEN_PREFIX.length()).trim();
        }
        McpAuthResult authResult = StrUtil.isBlank(token) ? null : mcpTokenService.validateToken(token);
        if (authResult == null) {
            // 未携带 / 无效 / 已撤销 / 已过期 / 账号禁用：统一 401，不写入上下文
            McpRequestContext.clear();
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setContentType("application/json;charset=UTF-8");
            response.getWriter().write("{\"error\":\"unauthorized\"}");
            return;
        }
        // 窗口请求限流（对每个 HTTP 请求计费，含初始化/通知/工具调用；GET/DELETE 虽被 stateless 传输拒绝同样计费）
        if (!mcpQuotaService.tryAcquireRequest(authResult.getTokenId())) {
            McpRequestContext.clear();
            response.setStatus(429); // SC_TOO_MANY_REQUESTS（jakarta.servlet-api 6.0 无该常量，用 429 字面量）
            response.setContentType("application/json;charset=UTF-8");
            response.getWriter().write("{\"error\":\"rate_limit_exceeded\"}");
            return;
        }
        // 标准 Streamable HTTP stateless 声明头（帮助客户端识别无会话服务；官方 Java SDK 客户端亦已验证兼容）
        response.setHeader("Mcp-Stateless-Connection", "true");
        McpRequestContext.set(authResult);
        try {
            filterChain.doFilter(request, response);
        } finally {
            // 清理线程上下文，防止线程复用导致数据泄漏
            McpRequestContext.clear();
        }
    }

}
