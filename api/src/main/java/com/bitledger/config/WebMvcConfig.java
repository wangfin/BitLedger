package com.bitledger.config;

import jakarta.annotation.Resource;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Web MVC 配置：注册登录认证拦截器，并放行无需鉴权的路径
 * <p>附件不再通过 /attachment/** 匿名静态放行：附件读取走受认证的
 * {@code /bill/attachment/download} 接口（见 BillAttachmentController），
 * 避免附件被未登录/越权直接访问。
 */
@Configuration
public class WebMvcConfig implements WebMvcConfigurer {

    @Resource
    private AuthInterceptor authInterceptor;

    @Resource
    private SessionOriginInterceptor sessionOriginInterceptor;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        // 会话链来源校验（精确 Origin / Fetch Metadata），并对匹配路径设置 Cache-Control: no-store
        registry.addInterceptor(sessionOriginInterceptor)
                .addPathPatterns(
                        "/auth/login",
                        "/auth/session/restore",
                        "/auth/session/lock",
                        "/auth/logout",
                        "/auth/me"
                );
        registry.addInterceptor(authInterceptor)
                .addPathPatterns("/**")
                .excludePathPatterns(
                        "/auth/register",
                        "/auth/login",
                        "/auth/captcha", // 未登录态获取图形验证码
                        "/auth/session/restore", // 公开：用恢复 Cookie 换新内存 JWT（来源由 SessionOriginInterceptor 校验）
                        "/auth/session/lock", // 公开：按恢复 Cookie 撤销普通会话（来源校验同上）
                        "/auth/webauthn/unlock/options", // 公开：设备解锁开始（需可信设备 Cookie）
                        "/auth/webauthn/unlock/verify", // 公开：设备解锁验证（Cookie + 断言）
                        "/auth/logout", // 登出（公开）：按可信设备/恢复 Cookie 撤销会话并清 Cookie，不依赖登录态
                        "/doc.html",
                        "/v3/api-docs/**",
                        "/webjars/**",
                        "/favicon.ico",
                        "/swagger-resources/**",
                        "/error"
                );
    }

}