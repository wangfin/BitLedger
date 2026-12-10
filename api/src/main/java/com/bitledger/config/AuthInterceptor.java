package com.bitledger.config;

import com.bitledger.service.JwtUtils;
import com.bitledger.service.LoginSessionService;
import com.bitledger.service.LoginUserContext;
import com.bitledger.service.LoginUserContext.LoginUser;
import com.bitledger.service.UserService;
import com.bitledger.utils.CommonResult;
import com.bitledger.utils.GlobalErrorCodeConstants;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * 登录认证拦截器：校验请求头 Authorization 携带的 JWT token
 * <p>除验签/过期外，还会按 token 中的 userId 复核用户当前是否「存在且启用（status=0）」，
 * 账号被禁用后旧 token 立即失效，禁用/不存在统一返回 401 语义。
 */
@Component
public class AuthInterceptor implements HandlerInterceptor {

    /**
     * 请求头名称
     */
    private static final String HEADER_AUTHORIZATION = "Authorization";

    /**
     * token 前缀
     */
    private static final String TOKEN_PREFIX = "Bearer ";

    @Resource
    private JwtUtils jwtUtils;

    @Resource
    private UserService userService;

    @Resource
    private LoginSessionService loginSessionService;

    @Resource
    private ObjectMapper objectMapper;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        // 防御性清理：上一请求经 afterCompletion 正常清理，但异常路径（异步/重试/过滤器链中断等）
        // 可能残留本线程上下文，先清空避免脏数据带入本次请求
        LoginUserContext.clear();
        // 取请求头中的 token（格式 Bearer xxx）
        String authorization = request.getHeader(HEADER_AUTHORIZATION);
        String token = null;
        if (authorization != null && authorization.startsWith(TOKEN_PREFIX)) {
            token = authorization.substring(TOKEN_PREFIX.length());
        }
        // 解析校验 token
        LoginUser loginUser = token == null ? null : jwtUtils.parseToken(token);
        if (loginUser == null) {
            return unauthorized(response);
        }
        String sid = loginUser.getSid();
        if (sid != null) {
            // 带 sid 的令牌：必须经服务端会话校验（账号启用 + 会话有效 + 密码版本指纹），并更新活动时间。
            // sid claim 存在即走会话路径（即使空/异常也不降级为 legacy），避免非法 sid 绕过服务端撤销。
            if (!loginSessionService.isEnabled()) {
                // 功能关闭时带 sid 的令牌一律拒绝，绝不降级为旧无状态
                return unauthorized(response);
            }
            LoginSessionService.SessionPrincipal principal = loginSessionService.validateAndTouch(sid);
            if (principal == null || !loginUser.getUserId().equals(principal.getUserId())) {
                return unauthorized(response);
            }
            LoginUserContext.set(new LoginUser(principal.getUserId(), principal.getUsername(), sid));
            return true;
        }
        // 旧无状态令牌（无 sid）：保持既有行为（账号启用复核），但不可追溯撤销
        if (!userService.isUserEnabled(loginUser.getUserId())) {
            return unauthorized(response);
        }
        LoginUserContext.set(loginUser);
        return true;
    }

    /**
     * 统一 401 JSON 响应，不写入上下文
     */
    private boolean unauthorized(HttpServletResponse response) throws Exception {
        LoginUserContext.clear();
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType("application/json;charset=UTF-8");
        CommonResult<?> result = CommonResult.error(GlobalErrorCodeConstants.UNAUTHORIZED);
        objectMapper.writeValue(response.getWriter(), result);
        return false;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler, Exception ex) {
        // 清理线程上下文，防止线程复用导致的数据泄漏
        LoginUserContext.clear();
    }

}