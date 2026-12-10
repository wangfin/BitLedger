package com.bitledger.controller;

import com.bitledger.config.WebAuthnCookieBuilder;
import com.bitledger.config.WebAuthnProperties;
import com.bitledger.pojo.bo.WebAuthnAssertionBO;
import com.bitledger.pojo.vo.DeviceTrustResultVO;
import com.bitledger.pojo.vo.WebAuthnOptionsVO;
import com.bitledger.pojo.vo.WebAuthnStatusVO;
import com.bitledger.pojo.vo.WebAuthnUnlockResultVO;
import com.bitledger.service.WebAuthnService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * WebAuthn 平台认证器 + 可信设备 认证管理 Controller
 */
@Tag(name = "认证管理")
@RestController
@RequestMapping("/auth/webauthn")
public class WebAuthnController {

    @Resource
    private WebAuthnService webAuthnService;

    @Resource
    private WebAuthnCookieBuilder cookieBuilder;

    @Resource
    private com.bitledger.config.LoginSessionCookieBuilder loginSessionCookieBuilder;

    @Resource
    private WebAuthnProperties properties;

    @GetMapping("/status")
    @Operation(summary = "设备验证安全状态（当前用户 + 当前浏览器可信设备状态）")
    public WebAuthnStatusVO status(@org.springframework.web.bind.annotation.CookieValue(
            value = "${bitledger.webauthn.cookie-name:bitledger_device}", required = false) Cookie cookie) {
        return webAuthnService.getStatus(cookieValue(cookie));
    }

    @PostMapping("/register/options")
    @Operation(summary = "设备验证注册开始（已登录）")
    public WebAuthnOptionsVO registerOptions() {
        return webAuthnService.startRegister();
    }

    @PostMapping("/register/verify")
    @Operation(summary = "设备验证注册完成（已登录）")
    public DeviceTrustResultVO registerVerify(@Valid @RequestBody WebAuthnAssertionBO bo,
                                              HttpServletResponse response) {
        DeviceTrustResultVO result = webAuthnService.finishRegister(bo.getCredentialJson());
        cookieBuilder.addCookie(response, result.getCookieValue(), result.getExpiresTime());
        return result;
    }

    @PostMapping("/trust/options")
    @Operation(summary = "重新信任开始（已登录 + 已有凭据）")
    public WebAuthnOptionsVO trustOptions() {
        return webAuthnService.startTrust();
    }

    @PostMapping("/trust/verify")
    @Operation(summary = "重新信任完成（已登录 + 断言）")
    public DeviceTrustResultVO trustVerify(@Valid @RequestBody WebAuthnAssertionBO bo,
                                           HttpServletResponse response) {
        DeviceTrustResultVO result = webAuthnService.finishTrust(bo.getCredentialJson());
        cookieBuilder.addCookie(response, result.getCookieValue(), result.getExpiresTime());
        return result;
    }

    @PostMapping("/unlock/options")
    @Operation(summary = "设备解锁开始（公开 + 可信设备 Cookie）")
    public WebAuthnOptionsVO unlockOptions(@org.springframework.web.bind.annotation.CookieValue(
            value = "${bitledger.webauthn.cookie-name:bitledger_device}", required = false) Cookie cookie) {
        return webAuthnService.startUnlock(cookieValue(cookie));
    }

    @PostMapping("/unlock/verify")
    @Operation(summary = "设备解锁验证（公开 + Cookie + 断言），通过后签发内存 JWT")
    public WebAuthnUnlockResultVO unlockVerify(@Valid @RequestBody WebAuthnAssertionBO bo,
                                               @org.springframework.web.bind.annotation.CookieValue(
                                                       value = "${bitledger.webauthn.cookie-name:bitledger_device}", required = false) Cookie cookie,
                                               HttpServletResponse response) {
        WebAuthnUnlockResultVO result = webAuthnService.finishUnlock(cookieValue(cookie), bo.getCredentialJson(), Boolean.TRUE.equals(bo.getRecoverySupported()));
        // unlock 成功后 Cookie 已轮换为新 secret，回写
        cookieBuilder.addCookie(response, result.getCookieValue(), result.getExpiresTime());
        // 同策略建立普通登录会话：真 WebAuthn 断言通过后下发恢复 Cookie（WebAuthn 已校验 origin）
        if (result.getSessionCookieSecret() != null) {
            loginSessionCookieBuilder.addCookie(response, result.getSessionCookieSecret(),
                    result.getSessionExpiresAtEpochMillis());
        }
        return result;
    }

    @PostMapping("/disable/options")
    @Operation(summary = "关闭设备验证开始（已登录）：用当前用户凭据生成绑定 OP_DISABLE 的 assertion options")
    public WebAuthnOptionsVO disableOptions() {
        return webAuthnService.startDisable();
    }

    @PostMapping("/disable/verify")
    @Operation(summary = "关闭设备验证（已登录 + 断言），撤销凭据与会话")
    public void disableVerify(@Valid @RequestBody WebAuthnAssertionBO bo,
                              HttpServletResponse response) {
        webAuthnService.disable(bo.getCredentialJson());
    }

    private String cookieValue(Cookie cookie) {
        return cookie == null ? null : cookie.getValue();
    }

}

