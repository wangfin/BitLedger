package com.bitledger.controller;

import com.bitledger.config.WebAuthnCookieBuilder;
import com.bitledger.config.WebAuthnProperties;
import com.bitledger.pojo.bo.UserChangePasswordBO;
import com.bitledger.pojo.bo.WebAuthnAssertionBO;
import com.bitledger.pojo.vo.WebAuthnOptionsVO;
import com.bitledger.service.LoginUserContext;
import com.bitledger.service.UserService;
import com.bitledger.service.WebAuthnService;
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
 *   <li>disable/verify 不接收 cookie 参数（DTO/API 一致），成功后清 Cookie；</li>
 *   <li>logout 在 finally 无条件清浏览器 Cookie（即使服务异常也清），且公开路径不读取脏 ThreadLocal。</li>
 * </ul>
 */
class WebAuthnControllerTest {

    private WebAuthnController controller;
    private AuthController authController;
    private WebAuthnService webAuthnService;
    private UserService userService;
    private WebAuthnCookieBuilder cookieBuilder;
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

        controller = new WebAuthnController();
        authController = new AuthController();
        inject(controller, "webAuthnService", webAuthnService);
        inject(controller, "cookieBuilder", cookieBuilder);
        inject(controller, "properties", properties);
        inject(authController, "webAuthnService", webAuthnService);
        inject(authController, "cookieBuilder", cookieBuilder);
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
    void disableVerify_passesOnlyCredentialJson_andClearsCookie() {
        MockHttpServletResponse response = new MockHttpServletResponse();
        WebAuthnAssertionBO bo = new WebAuthnAssertionBO();
        bo.setCredentialJson("{}");

        controller.disableVerify(bo, response);

        verify(webAuthnService).disable("{}");
        String header = response.getHeader("Set-Cookie");
        assertNotNull(header);
        assertTrue(header.contains("Max-Age=0"), "disable 成功后必须清浏览器 Cookie");
    }

    // ==================== logout：finally 无条件清 Cookie + 不读脏 ThreadLocal ====================

    @Test
    void logout_success_clearsCookie() {
        LoginUserContext.clear();
        MockHttpServletResponse response = new MockHttpServletResponse();
        authController.logout(null, response);
        String header = response.getHeader("Set-Cookie");
        assertNotNull(header);
        assertTrue(header.contains("Max-Age=0"), "logout 必须清浏览器 Cookie");
    }

    @Test
    void logout_serviceThrows_stillClearsCookieInFinally() {
        // 服务异常也必须无条件清 Cookie（finally 保证）
        LoginUserContext.clear();
        doThrow(new IllegalStateException("模拟服务异常")).when(webAuthnService).logout(org.mockito.ArgumentMatchers.any());
        MockHttpServletResponse response = new MockHttpServletResponse();
        try {
            authController.logout(null, response);
        } catch (IllegalStateException expected) {
            // 预期：服务异常向上抛，但 finally 已清 Cookie
        }
        String header = response.getHeader("Set-Cookie");
        assertNotNull(header);
        assertTrue(header.contains("Max-Age=0"), "服务异常时 finally 仍必须清浏览器 Cookie");
    }

    @Test
    void logout_publicPath_doesNotReadDirtyThreadLocal() {
        // 公开登出路径：即使上一请求残留脏上下文，也不得读取（入口即 clear）
        LoginUserContext.set(new LoginUserContext.LoginUser(999L, "stale"));
        MockHttpServletResponse response = new MockHttpServletResponse();
        authController.logout(null, response);
        assertTrue(response.getHeader("Set-Cookie").contains("Max-Age=0"));
        // 且方法结束后上下文被清理，不残留
        assertEquals(null, LoginUserContext.get());
    }

    // ==================== 修改密码：调用 Service + 成功后清 Cookie ====================

    @Test
    void changePassword_callsServiceAndClearsCookie() {
        LoginUserContext.set(new LoginUserContext.LoginUser(1L, "test"));
        MockHttpServletResponse response = new MockHttpServletResponse();
        UserChangePasswordBO bo = new UserChangePasswordBO();
        bo.setOldPassword("old-pass");
        bo.setNewPassword("new-pass");
        bo.setConfirmPassword("new-pass");

        authController.changePassword(bo, response);

        // 调用 Service 修改密码
        verify(userService).changePassword(bo);
        // 成功后必须清可信设备 Cookie
        String header = response.getHeader("Set-Cookie");
        assertNotNull(header);
        assertTrue(header.contains("Max-Age=0"), "修改密码成功后必须清浏览器 Cookie");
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
}
