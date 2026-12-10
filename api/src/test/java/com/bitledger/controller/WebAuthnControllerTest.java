package com.bitledger.controller;

import com.bitledger.config.LoginSessionCookieBuilder;
import com.bitledger.config.LoginSessionProperties;
import com.bitledger.config.WebAuthnCookieBuilder;
import com.bitledger.config.WebAuthnProperties;
import com.bitledger.pojo.bo.UserChangePasswordBO;
import com.bitledger.pojo.bo.AuthRevokeBO;
import com.bitledger.pojo.bo.WebAuthnAssertionBO;
import com.bitledger.pojo.vo.WebAuthnOptionsVO;
import com.bitledger.pojo.vo.WebAuthnStatusVO;
import com.bitledger.service.LoginUserContext;
import com.bitledger.service.UserService;
import com.bitledger.service.WebAuthnService;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * WebAuthn / Auth Controller 契约测试
 * <p>验证：
 * <ul>
 *   <li>disable/options 走独立 startDisable（绑定 OP_DISABLE），不再错用 trust；</li>
 *   <li>disable/verify 不接收 cookie 参数（DTO/API 一致），成功不发送删除 Cookie 头；</li>
 *   <li>logout 不发送删除 Cookie 头，且公开路径不读取脏 ThreadLocal。</li>
 * </ul>
 */
class WebAuthnControllerTest {

    private WebAuthnController controller;
    private AuthController authController;
    private WebAuthnService webAuthnService;
    private UserService userService;
    private WebAuthnCookieBuilder cookieBuilder;
    private LoginSessionCookieBuilder sessionCookieBuilder;
    private WebAuthnProperties properties;

    @BeforeEach
    void setUp() {
        webAuthnService = mock(WebAuthnService.class);
        userService = mock(UserService.class);
        properties = new WebAuthnProperties();
        properties.setCookieName("bitledger_device");
        properties.setCookiePath("/api/auth");
        properties.setCookieSecure(true);
        cookieBuilder = new WebAuthnCookieBuilder(properties);

        LoginSessionProperties sessionProperties = new LoginSessionProperties();
        sessionProperties.setCookieName("bitledger_session");
        sessionProperties.setCookiePath("/api/auth");
        sessionProperties.setCookieSecure(true);
        sessionProperties.setAbsoluteHours(12);
        sessionCookieBuilder = new LoginSessionCookieBuilder(sessionProperties);

        controller = new WebAuthnController();
        authController = new AuthController();
        inject(controller, "webAuthnService", webAuthnService);
        inject(controller, "cookieBuilder", cookieBuilder);
        inject(controller, "loginSessionCookieBuilder", sessionCookieBuilder);
        inject(controller, "properties", properties);
        inject(authController, "webAuthnService", webAuthnService);
        inject(authController, "sessionCookieBuilder", sessionCookieBuilder);
        inject(authController, "userService", userService);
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

    // ==================== status：读取可信设备 Cookie 并转交 Service ====================

    @Test
    void status_returnsServiceResult() {
        WebAuthnStatusVO vo = new WebAuthnStatusVO();
        vo.setEnabled(true);
        vo.setCredentialEnabled(true);
        vo.setDeviceSessionActive(true);
        when(webAuthnService.getStatus("cookie-secret")).thenReturn(vo);

        WebAuthnStatusVO result = controller.status(cookie("bitledger_device", "cookie-secret"));
        assertEquals(vo, result);
    }

    @Test
    void status_missingCookie_passesNull() {
        when(webAuthnService.getStatus(null)).thenReturn(new WebAuthnStatusVO());
        controller.status(null);
        verify(webAuthnService).getStatus(null);
    }

    @Test
    void status_cookieValue_forwardedToService() {
        WebAuthnStatusVO vo = new WebAuthnStatusVO();
        when(webAuthnService.getStatus("abc")).thenReturn(vo);
        controller.status(cookie("bitledger_device", "abc"));
        verify(webAuthnService).getStatus("abc");
    }

    private static Cookie cookie(String name, String value) {
        return new Cookie(name, value);
    }

    // ==================== disable 独立 startDisable ====================

    @Test
    void disableOptions_callsStartDisable_notTrust() {
        WebAuthnOptionsVO vo = new WebAuthnOptionsVO();
        vo.setOptionsJson("{\"publicKey\":{\"challenge\":\"abc\"}}");
        when(webAuthnService.startDisable()).thenReturn(vo);
        when(webAuthnService.startTrust()).thenThrow(new AssertionError("disable options 不得调用 startTrust"));

        WebAuthnOptionsVO result = controller.disableOptions();
        assertEquals(vo.getOptionsJson(), result.getOptionsJson());
        verify(webAuthnService).startDisable();
    }

    @Test
    void disableVerify_passesOnlyCredentialJson_withoutCookieDeletion() {
        MockHttpServletResponse response = new MockHttpServletResponse();
        WebAuthnAssertionBO bo = new WebAuthnAssertionBO();
        bo.setCredentialJson("{}");

        controller.disableVerify(bo, response);

        verify(webAuthnService).disable("{}");
        assertEquals(null, response.getHeader("Set-Cookie"));
    }

    // ==================== logout：不发送可能迟到的删除 Cookie 头 ====================

    @Test
    void logout_success_doesNotSendCookieDeletion() {
        LoginUserContext.clear();
        MockHttpServletResponse response = new MockHttpServletResponse();
        authController.logout(cookie("bitledger_device", "device"), revokeBo(), cookie("bitledger_session", "session"), response);
        assertEquals(null, response.getHeader("Set-Cookie"));
    }

    @Test
    void logout_deviceOnlyProof_skipsAbsentOrdinarySessionProof() {
        LoginUserContext.clear();
        MockHttpServletResponse response = new MockHttpServletResponse();
        AuthRevokeBO deviceOnly = new AuthRevokeBO();
        deviceOnly.setDeviceRevokeProof("test-device-proof");
        authController.logout(cookie("bitledger_device", "device"), deviceOnly,
                cookie("bitledger_session", "stale-without-issued-proof"), response);
        verify(webAuthnService).validateLogoutProof("test-device-proof");
        verify(webAuthnService).logout("device", "test-device-proof");
        verify(userService, org.mockito.Mockito.never()).validateSessionRevokeProof(
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
        verify(userService, org.mockito.Mockito.never()).revokeSession(
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void logout_staleOrdinaryCookieWithoutIssuedProof_isNoopNotBadRequest() {
        LoginUserContext.clear();
        AuthRevokeBO bo = new AuthRevokeBO();
        when(userService.hasSessionRevokeTarget("stale-cookie")).thenReturn(false);
        authController.logout(null, bo, cookie("bitledger_session", "stale-cookie"), new MockHttpServletResponse());
        verify(userService, org.mockito.Mockito.never()).revokeSession(
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void logout_emptyBodyWithoutCookies_isBadRequest() {
        org.junit.jupiter.api.Assertions.assertThrows(com.bitledger.utils.ServiceException.class,
                () -> authController.logout(null, new AuthRevokeBO(), null, new MockHttpServletResponse()));
    }

    @Test
    void logout_emptyProofWithActiveCookie_isBadRequest() {
        when(userService.hasSessionRevokeTarget("active-session")).thenReturn(true);
        AuthRevokeBO empty = new AuthRevokeBO();
        org.junit.jupiter.api.Assertions.assertThrows(com.bitledger.utils.ServiceException.class,
                () -> authController.logout(null, empty, cookie("bitledger_session", "active-session"), new MockHttpServletResponse()));
        verify(userService, org.mockito.Mockito.never()).revokeSession(
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void logout_validOldSessionProofWithoutCookie_isNoop() {
        AuthRevokeBO old = new AuthRevokeBO();
        old.setRevokeProof("valid-old-proof");
        authController.logout(null, old, null, new MockHttpServletResponse());
        verify(userService).validateSessionRevokeProof("valid-old-proof", "logout");
        verify(userService).revokeSession(null, "valid-old-proof", "logout");
    }

    @Test
    void logout_invalidResidualDeviceDoesNotBlockValidSessionProof() {
        AuthRevokeBO sessionOnly = new AuthRevokeBO();
        sessionOnly.setRevokeProof("valid-session-proof");
        authController.logout(cookie("bitledger_device", "invalid-residual"), sessionOnly,
                cookie("bitledger_session", "session"), new MockHttpServletResponse());
        verify(userService).validateSessionRevokeProof("valid-session-proof", "logout");
        verify(userService).revokeSession("session", "valid-session-proof", "logout");
        verify(webAuthnService, org.mockito.Mockito.never()).logout(
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void logout_deviceProofStillWorksWithResidualInvalidSessionCookie() {
        AuthRevokeBO deviceOnly = new AuthRevokeBO();
        deviceOnly.setDeviceRevokeProof("valid-device-proof");
        authController.logout(cookie("bitledger_device", "active-device"), deviceOnly,
                cookie("bitledger_session", "invalid-residual"), new MockHttpServletResponse());
        verify(webAuthnService).validateLogoutProof("valid-device-proof");
        verify(webAuthnService).logout("active-device", "valid-device-proof");
        verify(userService, org.mockito.Mockito.never()).revokeSession(
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void logout_submittedInvalidProofIsValidatedEvenWithoutMatchingCookie() {
        AuthRevokeBO invalid = new AuthRevokeBO();
        invalid.setRevokeProof("forged-proof");
        doThrow(new com.bitledger.utils.ServiceException(com.bitledger.utils.GlobalErrorCodeConstants.FORBIDDEN))
                .when(userService).validateSessionRevokeProof("forged-proof", "logout");
        org.junit.jupiter.api.Assertions.assertThrows(com.bitledger.utils.ServiceException.class,
                () -> authController.logout(null, invalid, cookie("bitledger_session", "other-session"), new MockHttpServletResponse()));
        verify(userService, org.mockito.Mockito.never()).revokeSession(
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
        verify(webAuthnService, org.mockito.Mockito.never()).logout(
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void logout_deviceSuccessThenSessionFailureCanRetrySameTargets() {
        AuthRevokeBO bo = revokeBo();
        org.mockito.Mockito.doThrow(new IllegalStateException("temporary session store failure"))
                .doNothing().when(userService).revokeSession("session", "test-proof", "logout");
        org.junit.jupiter.api.Assertions.assertThrows(com.bitledger.utils.ServiceException.class,
                () -> authController.logout(cookie("bitledger_device", "device"), bo,
                        cookie("bitledger_session", "session"), new MockHttpServletResponse()));
        authController.logout(cookie("bitledger_device", "device"), bo,
                cookie("bitledger_session", "session"), new MockHttpServletResponse());
        verify(webAuthnService, org.mockito.Mockito.times(2)).logout("device", "test-device-proof");
        verify(userService, org.mockito.Mockito.times(2)).revokeSession("session", "test-proof", "logout");
    }

    @Test
    void cookieSecretsAreNotJsonFields() throws Exception {
        com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        com.bitledger.pojo.vo.LoginRespVO login = new com.bitledger.pojo.vo.LoginRespVO();
        login.setSessionCookieSecret("session-secret");
        com.bitledger.pojo.vo.DeviceTrustResultVO trust = new com.bitledger.pojo.vo.DeviceTrustResultVO();
        trust.setCookieValue("device-secret");
        com.bitledger.pojo.vo.WebAuthnUnlockResultVO unlock = new com.bitledger.pojo.vo.WebAuthnUnlockResultVO();
        unlock.setCookieValue("device-secret");
        unlock.setSessionCookieSecret("session-secret");
        assertTrue(!mapper.writeValueAsString(login).contains("session-secret"));
        assertTrue(!mapper.writeValueAsString(trust).contains("device-secret"));
        assertTrue(!mapper.writeValueAsString(unlock).contains("secret"));
    }

    @Test
    void logout_serviceThrows_doesNotDeleteCookie() {
        LoginUserContext.clear();
        doThrow(new IllegalStateException("模拟服务异常")).when(webAuthnService)
                .logout(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
        MockHttpServletResponse response = new MockHttpServletResponse();
        try {
            authController.logout(cookie("bitledger_device", "device"), revokeBo(), cookie("bitledger_session", "session"), response);
        } catch (IllegalStateException expected) {
            // 预期：服务异常向上抛，但 finally 已清 Cookie
        }
        assertEquals(null, response.getHeader("Set-Cookie"));
    }

    @Test
    void logout_publicPath_doesNotReadDirtyThreadLocal() {
        // 公开登出路径：即使上一请求残留脏上下文，也不得读取（入口即 clear）
        LoginUserContext.set(new LoginUserContext.LoginUser(999L, "stale"));
        MockHttpServletResponse response = new MockHttpServletResponse();
        authController.logout(cookie("bitledger_device", "device"), revokeBo(), cookie("bitledger_session", "session"), response);
        assertEquals(null, response.getHeader("Set-Cookie"));
        // 且方法结束后上下文被清理，不残留
        assertEquals(null, LoginUserContext.get());
    }

    // ==================== 修改密码不回写删除 Cookie 头 ====================

    @Test
    void changePassword_callsServiceWithoutCookieDeletion() {
        LoginUserContext.set(new LoginUserContext.LoginUser(1L, "test"));
        MockHttpServletResponse response = new MockHttpServletResponse();
        UserChangePasswordBO bo = new UserChangePasswordBO();
        bo.setOldPassword("old-pass");
        bo.setNewPassword("new-pass");
        bo.setConfirmPassword("new-pass");

        authController.changePassword(bo, response);

        // 调用 Service 修改密码
        verify(userService).changePassword(bo);
        assertEquals(null, response.getHeader("Set-Cookie"));
    }

    @Test
    void changePassword_serviceThrows_cookieNotCleared() {
        // Service 抛业务异常时不得清 Cookie（幂等：仅成功路径清）
        LoginUserContext.set(new LoginUserContext.LoginUser(1L, "test"));
        MockHttpServletResponse response = new MockHttpServletResponse();
        UserChangePasswordBO bo = new UserChangePasswordBO();
        bo.setOldPassword("old-pass");
        bo.setNewPassword("new-pass");
        bo.setConfirmPassword("new-pass");
        doThrow(new IllegalStateException("模拟校验失败")).when(userService).changePassword(bo);

        try {
            authController.changePassword(bo, response);
        } catch (IllegalStateException expected) {
            // 预期：Service 异常向上抛
        }
        // 失败路径不得清 Cookie
        assertEquals(null, response.getHeader("Set-Cookie"));
    }

    private AuthRevokeBO revokeBo() {
        AuthRevokeBO bo = new AuthRevokeBO();
        bo.setRevokeProof("test-proof");
        bo.setDeviceRevokeProof("test-device-proof");
        return bo;
    }
}
