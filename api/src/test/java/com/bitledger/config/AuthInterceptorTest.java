package com.bitledger.config;

import com.bitledger.service.JwtUtils;
import com.bitledger.service.LoginSessionService;
import com.bitledger.service.LoginUserContext;
import com.bitledger.service.LoginUserContext.LoginUser;
import com.bitledger.service.UserService;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 认证拦截器线程上下文清理回归测试（顺带项）
 * <p>验证：preHandle 开始即防御性清理 ThreadLocal；所有认证失败分支（无 token / token 无效 /
 * 用户被禁用/不存在）返回 401 且不写入上下文；放行后写入登录用户上下文。
 */
class AuthInterceptorTest {

    private AuthInterceptor interceptor;
    private JwtUtils jwtUtils;
    private UserService userService;
    private LoginSessionService loginSessionService;
    private HttpServletRequest request;
    private HttpServletResponse response;

    @BeforeEach
    void setUp() {
        interceptor = new AuthInterceptor();
        jwtUtils = Mockito.mock(JwtUtils.class);
        userService = Mockito.mock(UserService.class);
        loginSessionService = Mockito.mock(LoginSessionService.class);
        ObjectMapper objectMapper = new ObjectMapper();
        inject(interceptor, "jwtUtils", jwtUtils);
        inject(interceptor, "userService", userService);
        inject(interceptor, "loginSessionService", loginSessionService);
        inject(interceptor, "objectMapper", objectMapper);
        request = Mockito.mock(HttpServletRequest.class);
        response = Mockito.mock(HttpServletResponse.class);
        // 模拟响应输出流，避免 objectMapper 写 JSON 时空指针
        try {
            when(response.getWriter()).thenReturn(Mockito.mock(java.io.PrintWriter.class));
        } catch (Exception ignored) {
        }
    }

    @AfterEach
    void tearDown() {
        LoginUserContext.clear();
    }

    private static void inject(Object target, String field, Object value) {
        try {
            java.lang.reflect.Field f = target.getClass().getDeclaredField(field);
            f.setAccessible(true);
            f.set(target, value);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private void prefillContext() {
        // 模拟上一请求残留的脏上下文（异常路径未清理）
        LoginUserContext.set(new LoginUser(999L, "stale"));
    }

    @Test
    void preHandle_clearsStaleContextAtStart_evenOnUnauthorized() throws Exception {
        // preHandle 开始即防御性清理：即使本次未带 token（认证失败），残留上下文也必须被清空
        prefillContext();
        when(request.getHeader("Authorization")).thenReturn(null);

        boolean allowed = interceptor.preHandle(request, response, null);

        assertFalse(allowed, "无 token 应返回 401");
        assertNull(LoginUserContext.get(), "认证失败分支不得残留任何上下文");
    }

    @Test
    void preHandle_invalidToken_returns401_andNoContext() throws Exception {
        prefillContext();
        when(request.getHeader("Authorization")).thenReturn("Bearer bad-token");
        when(jwtUtils.parseToken("bad-token")).thenReturn(null);

        boolean allowed = interceptor.preHandle(request, response, null);

        assertFalse(allowed);
        assertEquals(HttpServletResponse.SC_UNAUTHORIZED, Mockito.mockingDetails(response).getInvocations().stream()
                .filter(i -> i.getMethod().getName().equals("setStatus")).map(i -> (Integer) i.getArgument(0))
                .findFirst().orElse(-1).intValue());
        assertNull(LoginUserContext.get(), "token 无效分支不得写入上下文");
    }

    @Test
    void preHandle_disabledUser_returns401_andNoContext() throws Exception {
        prefillContext();
        LoginUser loginUser = new LoginUser(7L, "disabled");
        when(request.getHeader("Authorization")).thenReturn("Bearer good-token");
        when(jwtUtils.parseToken("good-token")).thenReturn(loginUser);
        when(userService.isUserEnabled(7L)).thenReturn(false);

        boolean allowed = interceptor.preHandle(request, response, null);

        assertFalse(allowed);
        assertNull(LoginUserContext.get(), "用户被禁用分支不得写入上下文");
    }

    @Test
    void preHandle_authenticated_setsContext() throws Exception {
        LoginUser loginUser = new LoginUser(7L, "active");
        when(request.getHeader("Authorization")).thenReturn("Bearer good-token");
        when(jwtUtils.parseToken("good-token")).thenReturn(loginUser);
        when(userService.isUserEnabled(7L)).thenReturn(true);

        boolean allowed = interceptor.preHandle(request, response, null);

        assertTrue(allowed);
        assertEquals(Long.valueOf(7L), LoginUserContext.getUserId(), "放行后应写入当前登录用户");
    }

    // ==================== 带 sid 的 JWT：服务端会话校验（V2） ====================

    private LoginSessionService.SessionPrincipal principal(long userId, String username, String sid) {
        LoginSessionService.SessionPrincipal p = new LoginSessionService.SessionPrincipal();
        p.setUserId(userId);
        p.setUsername(username);
        p.setSid(sid);
        return p;
    }

    @Test
    void preHandle_sidValid_sessionServiceAllows_andSkipsLegacyCheck() throws Exception {
        LoginUser loginUser = new LoginUser(7L, "alice", "sid-1");
        when(request.getHeader("Authorization")).thenReturn("Bearer tok");
        when(jwtUtils.parseToken("tok")).thenReturn(loginUser);
        when(loginSessionService.isEnabled()).thenReturn(true);
        when(loginSessionService.validateAndTouch("sid-1")).thenReturn(principal(7L, "alice", "sid-1"));

        assertTrue(interceptor.preHandle(request, response, null));
        assertEquals(Long.valueOf(7L), LoginUserContext.getUserId());
        verify(userService, never()).isUserEnabled(Mockito.any());
    }

    @Test
    void preHandle_sidRevokedOrExpired_returns401() throws Exception {
        LoginUser loginUser = new LoginUser(7L, "alice", "sid-2");
        when(request.getHeader("Authorization")).thenReturn("Bearer tok");
        when(jwtUtils.parseToken("tok")).thenReturn(loginUser);
        when(loginSessionService.isEnabled()).thenReturn(true);
        when(loginSessionService.validateAndTouch("sid-2")).thenReturn(null);

        assertFalse(interceptor.preHandle(request, response, null));
        assertNull(LoginUserContext.get());
    }

    @Test
    void preHandle_sidFeatureDisabled_returns401_noDowngrade() throws Exception {
        LoginUser loginUser = new LoginUser(7L, "alice", "sid-3");
        when(request.getHeader("Authorization")).thenReturn("Bearer tok");
        when(jwtUtils.parseToken("tok")).thenReturn(loginUser);
        when(loginSessionService.isEnabled()).thenReturn(false);

        assertFalse(interceptor.preHandle(request, response, null));
        verify(userService, never()).isUserEnabled(Mockito.any());
    }

    @Test
    void preHandle_sidBlankClaim_notDowngradedToLegacy_returns401() throws Exception {
        LoginUser loginUser = new LoginUser(7L, "alice", "");
        when(request.getHeader("Authorization")).thenReturn("Bearer tok");
        when(jwtUtils.parseToken("tok")).thenReturn(loginUser);
        when(loginSessionService.isEnabled()).thenReturn(true);
        when(loginSessionService.validateAndTouch("")).thenReturn(null);

        assertFalse(interceptor.preHandle(request, response, null));
        verify(userService, never()).isUserEnabled(Mockito.any());
    }

    @Test
    void preHandle_sidSessionUserMismatch_returns401() throws Exception {
        LoginUser loginUser = new LoginUser(7L, "alice", "sid-4");
        when(request.getHeader("Authorization")).thenReturn("Bearer tok");
        when(jwtUtils.parseToken("tok")).thenReturn(loginUser);
        when(loginSessionService.isEnabled()).thenReturn(true);
        when(loginSessionService.validateAndTouch("sid-4")).thenReturn(principal(8L, "bob", "sid-4"));

        assertFalse(interceptor.preHandle(request, response, null));
    }

}
