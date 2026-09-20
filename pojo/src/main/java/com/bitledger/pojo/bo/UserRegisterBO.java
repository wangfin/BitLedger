package com.bitledger.pojo.bo;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 用户注册 入参对象
 */
@Data
public class UserRegisterBO {

    /**
     * 登录用户名
     */
    @NotBlank(message = "用户名不能为空")
    @Size(min = 4, max = 32, message = "用户名长度须在 4 到 32 个字符之间")
    private String username;

    /**
     * 密码（注册后 BCrypt 加密存储）
     */
    @NotBlank(message = "密码不能为空")
    @Size(min = 6, max = 64, message = "密码长度须在 6 到 64 个字符之间")
    private String password;

    /**
     * 昵称（可选）
     */
    @Size(max = 32, message = "昵称长度不能超过 32 个字符")
    private String nickname;

}