package com.bitledger.controller;

import com.baomidou.mybatisplus.core.toolkit.support.SFunction;
import com.bitledger.config.GlobalExceptionHandler;
import com.bitledger.config.GlobalResponseAdvice;
import com.bitledger.config.LoginRateLimitProperties;
import com.bitledger.config.LoginSessionCookieBuilder;
import com.bitledger.config.LoginSessionProperties;
import com.bitledger.config.WebAuthnCookieBuilder;
import com.bitledger.config.WebAuthnProperties;
import com.bitledger.mapper.UserMapper;
import com.bitledger.pojo.User;
import com.bitledger.pojo.bo.AuthRevokeBO;
import com.bitledger.service.JwtUtils;
import com.bitledger.service.LoginSessionService;
import com.bitledger.service.LoginUserContext;
import com.bitledger.service.UserService;
import com.bitledger.service.WebAuthnService;
import com.bitledger.service.impl.AuthAuditLogger;
import com.bitledger.service.impl.LoginRateLimitServiceImpl;
import com.bitledger.service.impl.UserServiceImpl;
import com.bitledger.utils.GlobalErrorCodeConstants;
import com.bitledger.utils.ServiceException;
import com.bitledger.utils.ServiceExceptionUtil;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 认证撤销 MVC/JSON 绑定与旧页面请求形状兼容契约测试（Service 为 mock，不连接 Redis/DB）。
 * <p>旧版 H5 页面发送 Authorization: Bearer &lt;旧 JWT&gt; + 空 JSON body；新 Controller 只接受
 * body proof 或经 proof 校验的原 Cookie 目标，因此旧形状必须显式 400 且无撤销副作用。
 */
class AuthControllerTest {

    private MockMvc mvc;
    private AuthController authController;
    private UserService userService;
    private WebAuthnService webAuthnService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeEach
    void setUp() throws Exception {
        userService = mock(UserService.class);
        webAuthnService = mock(WebAuthnService.class);

        WebAuthnProperties webAuthnProperties = new WebAuthnProperties();
        webAuthnProperties.setCookieName("bitledger_device");
        webAuthnProperties.setCookiePath("/api/auth");
        webAuthnProperties.setCookieSecure(true);

        LoginSessionProperties sessionProperties = new LoginSessionProperties();
        sessionProperties.setEnabled(true);
        sessionProperties.setCookieName("bitledger_session");
        sessionProperties.setCookiePath("/api/auth");
        sessionProperties.setCookieSecure(true);

        authController = new AuthController();
        inject(authController, "userService", userService);
        inject(authController, "webAuthnService", webAuthnService);
        inject(authController, "cookieBuilder", new WebAuthnCookieBuilder(webAuthnProperties));
        inject(authController, "sessionCookieBuilder", new LoginSessionCookieBuilder(sessionProperties));
        inject(authController, "loginSessionProperties", sessionProperties);

        mvc = MockMvcBuilders.standaloneSetup(authController)
                .setControllerAdvice(new GlobalResponseAdvice(), new GlobalExceptionHandler())
                .build();
    }

    @AfterEach
    void tearDown() {
        LoginUserContext.clear();
    }

    private static void inject(Object target, String field, Object value) throws Exception {
        var f = target.getClass().getDeclaredField(field);
        f.setAccessible(true);
        f.set(target, value);
    }

    /**
     * 真实登录 Service + 真实限流 Service，只把 Redis 换成内存计数实现，用于验证连续失败后的线上契约。
     * 不连接 DB/Redis，也不启动 Spring 容器。
     */
    @SuppressWarnings("unchecked")
    private MockMvc realLoginMvc(UserMapper userMapper) throws Exception {
        Map<String, String> counters = new ConcurrentHashMap<>();
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.get(anyString())).thenAnswer(inv -> counters.get(inv.getArgument(0)));
        when(valueOps.increment(anyString())).thenAnswer(inv -> {
            String key = inv.getArgument(0);
            long next = Long.parseLong(counters.getOrDefault(key, "0")) + 1;
            counters.put(key, String.valueOf(next));
            return next;
        });
        when(redis.delete(anyString())).thenAnswer(inv -> counters.remove(inv.getArgument(0)) != null);

        LoginRateLimitProperties rateLimitProperties = new LoginRateLimitProperties();
        rateLimitProperties.setEnabled(true);
        rateLimitProperties.setWindowMinutes(15);
        rateLimitProperties.setMaxFailures(5);
        AuthAuditLogger auditLogger = new AuthAuditLogger();
        LoginRateLimitServiceImpl rateLimitService = new LoginRateLimitServiceImpl();
        inject(rateLimitService, "properties", rateLimitProperties);
        inject(rateLimitService, "stringRedisTemplate", redis);
        inject(rateLimitService, "authAuditLogger", auditLogger);

        JwtUtils jwtUtils = mock(JwtUtils.class);
        when(jwtUtils.createToken(any(), any())).thenReturn("token");
        UserServiceImpl realUserService = new UserServiceImpl();
        inject(realUserService, "userMapper", userMapper);
        inject(realUserService, "jwtUtils", jwtUtils);
        inject(realUserService, "loginSessionService", mock(LoginSessionService.class));
        inject(realUserService, "loginRateLimitService", rateLimitService);
        inject(realUserService, "authAuditLogger", auditLogger);
        inject(realUserService, "stringRedisTemplate", redis);
        inject(realUserService, "captchaEnabled", false);

        WebAuthnProperties webAuthnProperties = new WebAuthnProperties();
        webAuthnProperties.setCookieName("bitledger_device");
        webAuthnProperties.setCookiePath("/api/auth");
        webAuthnProperties.setCookieSecure(true);
        LoginSessionProperties sessionProperties = new LoginSessionProperties();
        sessionProperties.setEnabled(true);
        sessionProperties.setCookieName("bitledger_session");
        sessionProperties.setCookiePath("/api/auth");
        sessionProperties.setCookieSecure(true);

        AuthController controller = new AuthController();
        inject(controller, "userService", realUserService);
        inject(controller, "webAuthnService", mock(WebAuthnService.class));
        inject(controller, "cookieBuilder", new WebAuthnCookieBuilder(webAuthnProperties));
        inject(controller, "sessionCookieBuilder", new LoginSessionCookieBuilder(sessionProperties));
        inject(controller, "loginSessionProperties", sessionProperties);

        return MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalResponseAdvice(), new GlobalExceptionHandler())
                .build();
    }

    private AuthRevokeBO body(String json) throws Exception {
        return objectMapper.readValue(json, AuthRevokeBO.class);
    }

    private static ServiceException badRequest(Runnable call) {
        return assertThrows(ServiceException.class, call::run);
    }

    @Test
    void validSessionProof_jsonBindingRevokesOnlySubmittedProof() throws Exception {
        mvc.perform(post("/auth/logout")
                        .contentType("application/json")
                        .content("{\"revokeProof\":\"proof-logout\"}"))
                .andExpect(status().isOk())
                // 退出成功契约为 200 + 空体：前端 request 层只把空体视为成功，不能被包装成 CommonResult
                .andExpect(content().string(""));

        verify(userService).validateSessionRevokeProof("proof-logout", "logout");
        verify(userService).revokeSession(null, "proof-logout", "logout");
        verify(webAuthnService, never()).logout(any(), any());
    }

    @Test
    void oldLogoutEmptyBodyWithActiveCookie_rejectsWithoutRevocation() {
        // 旧页面同时发 Authorization: Bearer <旧 JWT> + body={}；新 Controller 不读取该头，
        // 因此以空 body + 仍活动的 Cookie 目标验证拒绝路径（不伪造未使用的请求头）。

        when(userService.hasSessionRevokeTarget("old-cookie")).thenReturn(true);
        Cookie oldCookie = new Cookie("bitledger_session", "old-cookie");
        MockHttpServletResponse response = new MockHttpServletResponse();

        ServiceException ex = badRequest(() -> authController.logout(null, new AuthRevokeBO(), oldCookie, response));
        assertEquals(GlobalErrorCodeConstants.BAD_REQUEST.getCode(), ex.getCode());

        verify(userService, never()).revokeSession(any(), any(), anyString());
        verify(userService, never()).validateSessionRevokeProof(anyString(), anyString());
        verify(webAuthnService, never()).logout(any(), any());
        assertEquals(0, response.getHeaderNames().size());
    }

    @Test
    void oldLockEmptyBodyWithHeaderShape_rejectsWithoutRevocation() {
        // 旧页面同样携带 Authorization + body={}；lock 只接受 body revokeProof。
        MockHttpServletResponse response = new MockHttpServletResponse();
        ServiceException ex = badRequest(() -> authController.lockSession(
                new AuthRevokeBO(), new Cookie("bitledger_session", "old-cookie"), response));
        assertEquals(GlobalErrorCodeConstants.BAD_REQUEST.getCode(), ex.getCode());
        verify(userService, never()).lockSession(any(), anyString());
    }

    @Test
    void validProofWithOriginalCookie_revokesThatCookieTarget() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        authController.logout(null, body("{\"revokeProof\":\"proof-logout\"}"),
                new Cookie("bitledger_session", "current-cookie"), response);

        verify(userService).validateSessionRevokeProof("proof-logout", "logout");
        verify(userService).revokeSession("current-cookie", "proof-logout", "logout");
        verify(webAuthnService, never()).logout(any(), any());
    }

    @Test
    void invalidProof_isRejectedBeforeAnyRevocation() throws Exception {
        doThrow(ServiceExceptionUtil.exception(GlobalErrorCodeConstants.FORBIDDEN))
                .when(userService).validateSessionRevokeProof("forged", "logout");

        AuthRevokeBO forged = body("{\"revokeProof\":\"forged\"}");
        ServiceException ex = badRequest(() -> authController.logout(null, forged,
                new Cookie("bitledger_session", "current-cookie"), new MockHttpServletResponse()));
        assertEquals(GlobalErrorCodeConstants.FORBIDDEN.getCode(), ex.getCode());

        verify(userService, never()).revokeSession(any(), any(), anyString());
        verify(webAuthnService, never()).logout(any(), any());
    }

    @Test
    void deviceProofOnly_validatesAndRevokesDeviceNotSession() throws Exception {
        authController.logout(new Cookie("bitledger_device", "device-cookie"),
                body("{\"deviceRevokeProof\":\"proof-device\"}"), null, new MockHttpServletResponse());

        verify(webAuthnService).validateLogoutProof("proof-device");
        verify(webAuthnService).logout("device-cookie", "proof-device");
        verify(userService, never()).revokeSession(any(), any(), anyString());
    }

    @Test
    void emptyRequestWithoutCookies_rejectsThroughJsonBinding() throws Exception {
        mvc.perform(post("/auth/logout")
                        .contentType("application/json")
                        .content("{}"))
                .andExpect(jsonPath("$.code").value(400));

        verify(userService, never()).revokeSession(any(), any(), anyString());
        verify(webAuthnService, never()).logout(any(), any());
    }

    private static MockHttpServletRequestBuilder loginRequest(String username, String password, String ip) {
        return post("/auth/login")
                .contentType("application/json")
                .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}")
                .with(request -> {
                    request.setRemoteAddr(ip);
                    return request;
                });
    }

    @Test
    void login_sixthAttemptAfterFiveFailures_returnsRateLimitedCode() throws Exception {
        MockMvc realMvc = realLoginMvc(mock(UserMapper.class));

        for (int i = 0; i < 5; i++) {
            realMvc.perform(loginRequest("ghost", "bad", "127.0.0.1"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(1006000002));
        }

        realMvc.perform(loginRequest("ghost", "bad", "127.0.0.1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(1006003001))
                .andExpect(jsonPath("$.msg").value("失败次数过多，请 15 分钟后再试"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void login_successClearsAccountFailures_soLaterAttemptsAreNotRateLimited() throws Exception {
        User alice = new User();
        alice.setId(7L);
        alice.setUsername("alice");
        alice.setPassword(cn.hutool.crypto.digest.BCrypt.hashpw("right"));
        alice.setStatus(0);
        UserMapper userMapper = mock(UserMapper.class);
        when(userMapper.selectOne(any(SFunction.class), any())).thenReturn(alice);

        MockMvc realMvc = realLoginMvc(userMapper);
        // 4 次失败（IP 1）后成功登录（IP 2）：账号维度计数应清零，IP 2 维度仍为 0
        for (int i = 0; i < 4; i++) {
            realMvc.perform(loginRequest("alice", "bad", "10.0.0.1"))
                    .andExpect(jsonPath("$.code").value(1006000002));
        }
        realMvc.perform(loginRequest("alice", "right", "10.0.0.2"))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.token").value("token"));
        // 成功后再失败 1 次：若未清零则账号计数为 5，下一次正确登录会被限流
        realMvc.perform(loginRequest("alice", "bad", "10.0.0.2"))
                .andExpect(jsonPath("$.code").value(1006000002));
        // 换一个干净 IP 做正确登录：账号计数已清零则应成功
        realMvc.perform(loginRequest("alice", "right", "10.0.0.3"))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.token").value("token"));
    }
}
