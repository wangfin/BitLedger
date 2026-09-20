package com.bitledger.pojo.bo;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 用户修改密码 入参对象
 */
@Data
public class UserChangePasswordBO {

    /**
     * 旧密码（校验原密码；仅长度上限，不 trim）
     */
    @NotBlank(message = "旧密码不能为空")
    @Size(max = 64, message = "旧密码长度不能超过 64 个字符")
    private String oldPassword;

    /**
     * 新密码（不 trim，长度与注册一致 6~64）
     */
    @NotBlank(message = "新密码不能为空")
    @Size(min = 6, max = 64, message = "新密码长度须在 6 到 64 个字符之间")
    private String newPassword;

    /**
     * 确认密码（与新密码一致，不 trim）
     */
    @NotBlank(message = "确认密码不能为空")
    @Size(min = 6, max = 64, message = "确认密码长度须在 6 到 64 个字符之间")
    private String confirmPassword;

}
