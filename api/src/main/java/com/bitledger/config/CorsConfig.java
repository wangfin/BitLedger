package com.bitledger.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.StringUtils;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.CorsFilter;

import java.util.Arrays;
import java.util.List;

/**
 * 跨域配置（配置化白名单）
 * <p>不再使用 {@code allowCredentials(true) + *}：改为从配置读取允许的源白名单
 * {@code bitledger.cors.allowed-origins}（逗号分隔，默认本地 H5 开发地址
 * {@code http://localhost:5173}，可用环境变量覆盖多个 origin）；
 * 仅允许实际所需的请求方法与请求头（Authorization/Content-Type），不放开所有头。
 * <p>注意：uni-app 的 App / 小程序端为非浏览器环境，不受浏览器同源策略限制，无需 CORS。
 */
@Configuration
public class CorsConfig {

    /**
     * 允许的请求源白名单（逗号分隔）
     */
    @Value("${bitledger.cors.allowed-origins:http://localhost:5173}")
    private String allowedOrigins;

    /**
     * 允许的请求方法（实际使用：GET/POST/PUT/DELETE/OPTIONS）
     */
    private static final List<String> ALLOWED_METHODS = Arrays.asList("GET", "POST", "PUT", "DELETE", "OPTIONS");

    /**
     * 允许的请求头（实际使用：Authorization + Content-Type + Accept）
     */
    private static final List<String> ALLOWED_HEADERS = Arrays.asList("Authorization", "Content-Type", "Accept");

    /**
     * 预检缓存时长（秒）
     */
    private static final long MAX_AGE = 1800L;

    @Bean
    public CorsFilter corsFilter() {
        CorsConfiguration config = new CorsConfiguration();
        // 带凭据（Authorization）时不能使用 "*"，必须显式列出白名单源
        config.setAllowCredentials(true);
        for (String origin : allowedOrigins.split(",")) {
            String trim = origin.trim();
            if (StringUtils.hasText(trim)) {
                config.addAllowedOrigin(trim);
            }
        }
        config.setAllowedMethods(ALLOWED_METHODS);
        config.setAllowedHeaders(ALLOWED_HEADERS);
        config.setMaxAge(MAX_AGE);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return new CorsFilter(source);
    }

}
