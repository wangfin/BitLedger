package com.bitledger.config;

import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.utils.CommonResult;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 会话链（login / session restore / session lock / logout）来源校验拦截器
 * <p>规则（fail-closed）：
 * <ul>
 *   <li>显式 Origin：必须精确命中 {@code bitledger.login-session.origins} 白名单。</li>
 *   <li>无 Origin：仅当 Fetch Metadata {@code Sec-Fetch-Site: same-origin} 且
 *       <b>请求实际 authority（scheme/host/port）精确匹配某个已配置 origin</b> 才允许；
 *       仅「白名单非空」不足以放行。不信任任何 Forwarded/X-Forwarded-* 头。</li>
 *   <li>{@code Sec-Fetch-Site: cross-site} 一律拒绝；两者均缺失一律拒绝。</li>
 *   <li>功能关闭时不做来源硬校验（保留旧 logout 行为，不误 403）；新 restore/lock 由 Controller 按开关明确拒绝。</li>
 * </ul>
 * <p>硬校验路径（restore/lock/logout）来源不可信时直接 403；login 软路径仅记录可信标记供 Controller 决定是否下发恢复 Cookie。
 * <p>匹配路径的响应统一加 {@code Cache-Control: no-store}。
 */
@Component
public class SessionOriginInterceptor implements HandlerInterceptor {

    /**
     * 请求属性：本次请求来源是否可信（供 Controller 读取）
     */
    public static final String ATTR_TRUSTED_ORIGIN = "bitledger.loginSession.trustedOrigin";

    private static final String HEADER_ORIGIN = "Origin";

    private static final String HEADER_SEC_FETCH_SITE = "Sec-Fetch-Site";

    @Resource
    private LoginSessionProperties properties;

    @Resource
    private ObjectMapper objectMapper;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        // 会话链响应禁止缓存
        response.setHeader("Cache-Control", "no-store");
        boolean trusted = isTrustedBrowserOrigin(request);
        request.setAttribute(ATTR_TRUSTED_ORIGIN, trusted);
        // 功能关闭：不硬校验来源（避免开关关闭时把旧 logout 直接 403）；restore/lock 由 Controller 按开关拒绝
        if (properties.isEnabled() && isHardPath(request) && !trusted) {
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            response.setContentType("application/json;charset=UTF-8");
            CommonResult<?> result = CommonResult.error(ErrorCodeConstants.LOGIN_SESSION_ORIGIN_NOT_ALLOWED);
            objectMapper.writeValue(response.getWriter(), result);
            return false;
        }
        return true;
    }

    /**
     * 是否为需要硬校验来源的路径（匿名且携带 Cookie）
     */
    private boolean isHardPath(HttpServletRequest request) {
        String uri = request.getRequestURI();
        if (uri == null) {
            return false;
        }
        return uri.endsWith("/auth/session/restore")
                || uri.endsWith("/auth/session/lock")
                || uri.endsWith("/auth/logout");
    }

    /**
     * 判断请求来源是否可信：精确 Origin 命中，或（无 Origin 时）Fetch Metadata 明确 same-origin 且请求 authority 匹配已配置 origin。
     */
    private boolean isTrustedBrowserOrigin(HttpServletRequest request) {
        String fetchSite = trimToNull(request.getHeader(HEADER_SEC_FETCH_SITE));
        // 有 Fetch Metadata：必须显式 same-origin；cross-site / same-site / none 等一律拒绝
        // （same-site 仅同 registrable domain，不等于同源；none 属用户直接导航，非应用内请求）
        if (fetchSite != null && !"same-origin".equalsIgnoreCase(fetchSite)) {
            return false;
        }
        String origin = trimToNull(request.getHeader(HEADER_ORIGIN));
        if (origin != null) {
            // 显式 Origin：必须精确命中配置白名单（scheme/host/port 全等）
            return normalizedOrigins().contains(origin);
        }
        // 无 Origin：仅当浏览器明确声明 same-origin，且请求 authority（scheme/host/port）精确匹配某个已配置 origin
        if (fetchSite != null) {
            return matchesRequestAuthority(request);
        }
        return false;
    }

    /**
     * 请求实际 scheme/host/port 是否精确匹配某个已配置 origin（不信任任何 Forwarded 头）。
     */
    private boolean matchesRequestAuthority(HttpServletRequest request) {
        String scheme = request.getScheme();
        String host = request.getServerName();
        int port = request.getServerPort();
        if (scheme == null || host == null) {
            return false;
        }
        for (String origin : normalizedOrigins()) {
            URI uri = parseOrigin(origin);
            if (uri == null || uri.getHost() == null || uri.getScheme() == null) {
                continue;
            }
            int originPort = uri.getPort() == -1 ? defaultPort(uri.getScheme()) : uri.getPort();
            if (scheme.equalsIgnoreCase(uri.getScheme())
                    && host.equalsIgnoreCase(uri.getHost())
                    && port == originPort) {
                return true;
            }
        }
        return false;
    }

    private URI parseOrigin(String origin) {
        try {
            return URI.create(origin);
        } catch (Exception e) {
            return null;
        }
    }

    private int defaultPort(String scheme) {
        return "https".equals(scheme.toLowerCase(Locale.ROOT)) ? 443 : 80;
    }

    private List<String> normalizedOrigins() {
        List<String> result = new ArrayList<>();
        if (properties.getOrigins() != null) {
            for (String origin : properties.getOrigins()) {
                String trim = origin == null ? "" : origin.trim();
                if (!trim.isEmpty()) {
                    result.add(trim);
                }
            }
        }
        return result;
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trim = value.trim();
        return trim.isEmpty() ? null : trim;
    }

}
