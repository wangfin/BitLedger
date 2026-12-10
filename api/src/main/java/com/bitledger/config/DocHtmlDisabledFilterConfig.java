package com.bitledger.config;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.Ordered;

import java.io.IOException;
import java.util.Set;

/**
 * 生产环境禁用 Knife4j 文档 UI：仅精确映射 {@code /doc.html}，在静态资源处理前返回真实 HTTP 404。
 * <p>只关闭该页面；不改变认证、全局异常响应、其他静态资源或 knife4j 的其他路径。
 * 仅 {@code prod} profile 且 {@code knife4j.enable=false}（或缺省，与关闭语义一致）时注册；
 * 非生产或显式开启时保持原行为。不新增环境变量、开关或外部配置。
 */
@Configuration
@Profile("prod")
@ConditionalOnProperty(prefix = "knife4j", name = "enable", havingValue = "false", matchIfMissing = true)
public class DocHtmlDisabledFilterConfig {

    @Bean
    public FilterRegistrationBean<Filter> docHtmlDisabledFilter() {
        Filter filter = new Filter() {
            @Override
            public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
                    throws IOException, ServletException {
                if (response instanceof HttpServletResponse httpResponse) {
                    // 容器已按精确 /doc.html 选中本 Filter；直接返回真实 404，不再二次比对原始 URI。
                    httpResponse.setStatus(HttpServletResponse.SC_NOT_FOUND);
                    httpResponse.setContentLength(0);
                    return;
                }
                chain.doFilter(request, response);
            }
        };
        FilterRegistrationBean<Filter> registration = new FilterRegistrationBean<>(filter);
        registration.setName("docHtmlDisabledFilter");
        // 精确路径映射（Servlet 规范：不以 /* 或 *.ext 结尾、不含 * 的模式为精确匹配）。
        registration.setUrlPatterns(Set.of("/doc.html"));
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return registration;
    }
}
