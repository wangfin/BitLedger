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
     * 当前浏览器（本设备）是否处于可信状态：由 status 接口读取当前可信设备 Cookie，
     * 仅当该 Cookie 会话属于当前登录用户、未撤销、未过期且关联凭据仍启用时为 true。
     * Cookie 缺失/无效/过期/已撤销/属他人会话时一律 false（只反映本浏览器，不统计其他设备）。
     */
    private Boolean deviceSessionActive;

}
