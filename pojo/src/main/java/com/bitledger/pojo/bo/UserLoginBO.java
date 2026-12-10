package com.bitledger.pojo.bo;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * 用户登录 入参对象
 */
@Data
public class UserLoginBO {

    /**
     * 登录用户名
     */
    @NotBlank(message = "用户名不能为空")
    private String username;

    /**
     * 密码
     */
    @NotBlank(message = "密码不能为空")
    private String password;

    /**
     * 图形验证码 uuid（来自 GET /auth/captcha 返回）
     */
    private String captchaUuid;

    /**
     * 用户输入的图形验证码答案
     */
    private String captchaCode;

    /** 浏览器是否支持跨标签认证锁；缺省关闭普通会话恢复。 */
    private Boolean recoverySupported;

}
