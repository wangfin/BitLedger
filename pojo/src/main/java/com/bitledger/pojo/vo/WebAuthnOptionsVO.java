package com.bitledger.pojo.vo;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * WebAuthn 注册/信任 开始 出参对象
 * <p>直接透传 Yubico {@code PublicKeyCredentialCreationOptions} / {@code PublicKeyCredentialRequestOptions} 的 JSON，
 * 结构字段与浏览器 WebAuthn API 对齐（challenge/allowCredentials 等由后端生成）。
 */
@Data
@JsonInclude(JsonInclude.Include.NON_NULL)
public class WebAuthnOptionsVO {

    /**
     * 透传 WebAuthn options JSON（前端直接传给 navigator.credentials.create/get）
     */
    private String optionsJson;

    /**
     * 可用的传输方式列表（用于展示，不暴露 credentialId 之外的敏感细节）
     */
    private List<String> transports = new ArrayList<>();

}
