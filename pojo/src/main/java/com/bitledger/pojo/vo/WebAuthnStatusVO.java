package com.bitledger.pojo.vo;

import lombok.Data;

/**
 * 设备验证安全状态 出参对象（仅当前用户自己的能力与启用状态，不泄露其他用户/设备信息）
 */
@Data
public class WebAuthnStatusVO {

    /**
     * 服务端是否启用 WebAuthn（回滚开关）
     */
    private Boolean enabled;

    /**
     * 当前用户是否已启用设备验证（存在启用中的凭据）
     */
    private Boolean credentialEnabled;

    /**
     * 是否已有可信设备会话（未过期、未撤销）
     */
    private Boolean deviceSessionActive;

}
