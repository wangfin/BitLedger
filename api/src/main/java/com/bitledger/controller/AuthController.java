package com.bitledger.controller;

import com.bitledger.config.WebAuthnCookieBuilder;
import com.bitledger.pojo.bo.UserChangePasswordBO;
import com.bitledger.pojo.bo.UserLoginBO;
import com.bitledger.pojo.bo.UserRegisterBO;
import com.bitledger.pojo.vo.LoginRespVO;
import com.bitledger.pojo.vo.UserVO;
import com.bitledger.service.LoginUserContext;
import com.bitledger.service.UserService;
import com.bitledger.service.WebAuthnService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.servlet.http.Cookie;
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

    @PostMapping("/register")
    @Operation(summary = "注册用户")
    public Long register(@Valid @RequestBody UserRegisterBO bo) {
        return userService.registerUser(bo);
    }

    @PostMapping("/login")
    @Operation(summary = "登录")
    public LoginRespVO login(@Valid @RequestBody UserLoginBO bo) {
        return userService.login(bo);
    }

    @GetMapping("/me")
    @Operation(summary = "当前登录用户信息")
    public UserVO me() {
        Long userId = LoginUserContext.getUserId();
        return userService.getUserById(userId);
    }

    @PutMapping("/password")
    @Operation(summary = "修改当前登录用户密码：CAS 更新密码并撤销该用户全部可信设备会话、清可信设备 Cookie")
    public void changePassword(@Valid @RequestBody UserChangePasswordBO bo, HttpServletResponse response) {
        userService.changePassword(bo);
        cookieBuilder.clearCookie(response);
    }

    @PostMapping("/logout")
    @Operation(summary = "登出：按可信设备 Cookie 撤销当前设备会话并清 Cookie（公开路径，只按高熵 cookie 定位，不依赖登录态）")
    public void logout(@CookieValue(value = "${bitledger.webauthn.cookie-name:bitledger_device}", required = false)
                       Cookie cookie, HttpServletResponse response) {
        // 公开路径不读取脏 ThreadLocal：入口先清，finally 再清
        LoginUserContext.clear();
        try {
            // 重复登出/无效 Cookie 均幂等成功，不泄露 session 是否存在
            webAuthnService.logout(cookie == null ? null : cookie.getValue());
        } finally {
            // 无条件清浏览器 Cookie：即使 cookie 无效/服务异常也清，保证浏览器侧退出
            cookieBuilder.clearCookie(response);
            LoginUserContext.clear();
        }
    }

}