package com.bitledger.controller;

import com.bitledger.config.ClientIpResolver;
import com.bitledger.config.LoginSessionCookieBuilder;
import com.bitledger.config.LoginSessionProperties;
import com.bitledger.config.SessionOriginInterceptor;
import com.bitledger.config.WebAuthnCookieBuilder;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.pojo.bo.UserChangePasswordBO;
import com.bitledger.pojo.bo.AuthRevokeBO;
import com.bitledger.pojo.bo.UserLoginBO;
import com.bitledger.pojo.bo.UserRegisterBO;
import com.bitledger.pojo.vo.LoginRespVO;
import com.bitledger.pojo.vo.UserVO;
import com.bitledger.service.LoginUserContext;
import com.bitledger.service.UserService;
import com.bitledger.service.WebAuthnService;
import com.bitledger.utils.GlobalErrorCodeConstants;
import com.bitledger.utils.ServiceExceptionUtil;
import com.bitledger.utils.ServiceException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 认证管理 Controller
 */
@Tag(name = "认证管理")
@RestController
@RequestMapping("/auth")
public class AuthController {

    @Resource
    private UserService userService;

    @Resource
    private WebAuthnService webAuthnService;

    @Resource
    private WebAuthnCookieBuilder cookieBuilder;

    @Resource
    private LoginSessionCookieBuilder sessionCookieBuilder;

    @Resource
    private LoginSessionProperties loginSessionProperties;

    @PostMapping("/register")
    @Operation(summary = "注册用户")
    public Long register(@Valid @RequestBody UserRegisterBO bo) {
        return userService.registerUser(bo);
    }

    @PostMapping("/login")
    @Operation(summary = "登录：密码正确则签发内存 JWT；仅可信来源额外创建普通会话并下发恢复 Cookie")
    public LoginRespVO login(@Valid @RequestBody UserLoginBO bo,
                             @CookieValue(value = "${bitledger.login-session.cookie-name:bitledger_session}", required = false) Cookie previousSessionCookie,
                             @CookieValue(value = "${bitledger.webauthn.cookie-name:bitledger_device}", required = false) Cookie deviceCookie,
                             HttpServletRequest request,
                             HttpServletResponse response) {
        Boolean trusted = (Boolean) request.getAttribute(SessionOriginInterceptor.ATTR_TRUSTED_ORIGIN);
        boolean trustedSource = Boolean.TRUE.equals(trusted);
        // 仅可信浏览器来源创建普通会话（服务端内部按布尔策略决定，不传 HttpServletRequest 进 service）；
        // 客户端 IP 仅用于登录失败限流与审计，由服务端按受信代理链解析，不信任客户端可伪造的最左段
        String clientIp = ClientIpResolver.resolve(request);
        LoginRespVO resp = userService.login(bo, trustedSource, previousSessionCookie == null ? null : previousSessionCookie.getValue(), clientIp);
        if (resp.getUser() != null) {
            var rotatedDevice = webAuthnService.rotateForPassword(resp.getUser().getId(), deviceCookie == null ? null : deviceCookie.getValue());
            if (rotatedDevice != null) {
                cookieBuilder.addCookie(response, rotatedDevice.getCookieValue(), rotatedDevice.getExpiresTime());
                resp.setDeviceRevokeProof(rotatedDevice.getDeviceRevokeProof());
            } else if (deviceCookie != null) {
                resp.setDeviceRevokeProof(webAuthnService.issueLogoutProof(deviceCookie.getValue()));
            }
        }
        if (trustedSource && resp.getSessionCookieSecret() != null) {
            sessionCookieBuilder.addCookie(response, resp.getSessionCookieSecret(),
                    resp.getSessionExpiresAtEpochMillis());
        }
        return resp;
    }

    @GetMapping("/me")
    @Operation(summary = "当前登录用户信息")
    public UserVO me() {
        Long userId = LoginUserContext.getUserId();
        return userService.getUserById(userId);
    }

    @PostMapping("/session/restore")
    @Operation(summary = "会话恢复：用恢复 Cookie 换取新内存 JWT（不轮换 Cookie）")
    public LoginRespVO restoreSession(
            @CookieValue(value = "${bitledger.login-session.cookie-name:bitledger_session}", required = false)
            Cookie cookie,
            @CookieValue(value = "${bitledger.webauthn.cookie-name:bitledger_device}", required = false) Cookie deviceCookie,
            HttpServletResponse response) {
        // 公开路径不读取脏 ThreadLocal：入口先清
        LoginUserContext.clear();
        // 功能未启用：接口明确不开放
        if (!loginSessionProperties.isEnabled()) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.LOGIN_SESSION_DISABLED);
        }
        String secret = cookie == null ? null : cookie.getValue();
        LoginRespVO resp = userService.restoreSession(secret);
        if (resp == null) {
            // 失效仅由服务端记录判定；不发送迟到后可能覆盖新认证的删除 Cookie 头。
            throw ServiceExceptionUtil.exception(GlobalErrorCodeConstants.UNAUTHORIZED);
        }
        resp.setDeviceRevokeProof(webAuthnService.issueLogoutProof(deviceCookie == null ? null : deviceCookie.getValue()));
        // Redis 不可用时 restoreByCookie 抛受控错误（不清 Cookie，保留可重试）
        return resp;
    }

    @PostMapping("/session/lock")
    @Operation(summary = "锁定：撤销当前浏览器普通登录会话（不撤销可信设备会话）；撤销失败保留恢复 Cookie 供重试")
    public void lockSession(
            @RequestBody AuthRevokeBO bo,
            @CookieValue(value = "${bitledger.login-session.cookie-name:bitledger_session}", required = false)
            Cookie cookie,
            HttpServletResponse response) {
        LoginUserContext.clear();
        if (bo == null || bo.getRevokeProof() == null || bo.getRevokeProof().isBlank()) {
            throw ServiceExceptionUtil.exception(GlobalErrorCodeConstants.BAD_REQUEST);
        }
        if (!loginSessionProperties.isEnabled()) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.LOGIN_SESSION_DISABLED);
        }
        String secret = cookie == null ? null : cookie.getValue();
        try {
            userService.lockSession(secret, bo.getRevokeProof());
        } finally {
            LoginUserContext.clear();
        }
    }

    @PutMapping("/password")
    @Operation(summary = "修改当前登录用户密码：CAS 更新密码并撤销该用户全部可信设备会话")
    public void changePassword(@Valid @RequestBody UserChangePasswordBO bo, HttpServletResponse response) {
        userService.changePassword(bo);
        // 密码变更后普通会话指纹自动失效（无需 SCAN Redis）；这里仅清浏览器侧 Cookie
    }

    @PostMapping("/logout")
    @Operation(summary = "登出：proof 定向撤销普通会话与可信设备会话（公开路径，不依赖登录态）")
    public void logout(@CookieValue(value = "${bitledger.webauthn.cookie-name:bitledger_device}", required = false)
                       Cookie deviceCookie,
                       @RequestBody AuthRevokeBO bo,
                       @CookieValue(value = "${bitledger.login-session.cookie-name:bitledger_session}", required = false)
                       Cookie sessionCookie,
                       HttpServletResponse response) {
        // 公开路径不读取脏 ThreadLocal：入口先清，finally 再清
        LoginUserContext.clear();
        if (bo == null) {
            throw ServiceExceptionUtil.exception(GlobalErrorCodeConstants.BAD_REQUEST);
        }
        boolean hasSessionProof = bo.getRevokeProof() != null && !bo.getRevokeProof().isBlank();
        boolean hasDeviceProof = bo.getDeviceRevokeProof() != null && !bo.getDeviceRevokeProof().isBlank();
        if (sessionCookie == null && deviceCookie == null && !hasSessionProof && !hasDeviceProof) {
            throw ServiceExceptionUtil.exception(GlobalErrorCodeConstants.BAD_REQUEST);
        }
        // Validate every submitted proof independently from today's Cookie target. A stale Cookie may
        // be from a lost rotation response; its mismatch is a no-op, not a reason to skip proof checks.
        if (hasDeviceProof) webAuthnService.validateLogoutProof(bo.getDeviceRevokeProof());
        if (hasSessionProof) userService.validateSessionRevokeProof(bo.getRevokeProof(), "logout");
        if (!hasSessionProof && sessionCookie != null && userService.hasSessionRevokeTarget(sessionCookie.getValue())) {
            throw ServiceExceptionUtil.exception(GlobalErrorCodeConstants.BAD_REQUEST);
        }
        if (!hasDeviceProof && deviceCookie != null && webAuthnService.hasLogoutTarget(deviceCookie.getValue())) {
            throw ServiceExceptionUtil.exception(GlobalErrorCodeConstants.BAD_REQUEST);
        }
        Exception sessionError = null;
        try {
            // 可信设备先按原 Cookie 与设备版本 proof 条件撤销。
            if (hasDeviceProof) {
                webAuthnService.logout(deviceCookie == null ? null : deviceCookie.getValue(), bo.getDeviceRevokeProof());
            }
            // 普通会话：按恢复 Cookie 撤销（缺失/无效幂等）；失败时保留恢复 Cookie 以便重试
            try {
                if (hasSessionProof) {
                    userService.revokeSession(sessionCookie == null ? null : sessionCookie.getValue(), bo.getRevokeProof(), "logout");
                }
            } catch (Exception e) {
                sessionError = e;
            }
        } finally {
            // 服务端撤销状态为权威；不发送可能迟到覆盖新认证的删除 Cookie 头。
            LoginUserContext.clear();
        }
        // 普通会话撤销失败：明确反馈（不静默当成功），恢复 Cookie 已保留供重试
        if (sessionError instanceof ServiceException) {
            throw (ServiceException) sessionError;
        }
        if (sessionError != null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.LOGIN_SESSION_STORE_UNAVAILABLE);
        }
    }

}
