package com.bitledger.pojo.bo;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * WebAuthn 断言（认证/解锁/关闭共用）入参对象
 */
@Data
public class WebAuthnAssertionBO {

    /**
     * WebAuthn PublicKeyCredential 的 JSON 字符串（浏览器 navigator.credentials.get 返回对象的 JSON 序列化）
     */
    @NotBlank(message = "设备验证结果不能为空")
    private String credentialJson;

}
