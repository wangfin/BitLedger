package com.bitledger.service;

import com.bitledger.pojo.vo.DeviceTrustResultVO;
import com.bitledger.pojo.vo.WebAuthnOptionsVO;
import com.bitledger.pojo.vo.WebAuthnStatusVO;
import com.bitledger.pojo.vo.WebAuthnUnlockResultVO;

/**
 * WebAuthn 平台认证器 + 可信设备 Service
 */
public interface WebAuthnService {

    /**
     * 设备验证安全状态（当前登录用户 + 当前浏览器可信设备 Cookie）
     * <p>deviceSessionActive 只反映「本浏览器」是否仍处于可信状态：按当前 Cookie 哈希定位会话，
     * 仅当会话属于当前登录用户、未撤销、未过期且关联凭据仍启用时为 true。
     * Cookie 缺失/无效/属于其他用户时一律 false，不泄露任何会话细节，不统计其他设备。
     *
     * @param deviceCookieValue 当前浏览器携带的可信设备 Cookie 明文 secret（可为 null）
     * @return 状态 VO
     */
    WebAuthnStatusVO getStatus(String deviceCookieValue);

    /**
     * 注册 开始（已登录 JWT，首次密码登录后）：生成 registration options 并绑定 challenge
     *
     * @return options 出参
     */
    WebAuthnOptionsVO startRegister();

    /**
     * 注册 验证（已登录 JWT）：完成 attestation 校验、保存凭据并建立可信设备会话
     *
     * @param credentialJson 浏览器 WebAuthn PublicKeyCredential JSON
     * @return 可信设备会话结果（含 Cookie 明文 secret）
     */
    DeviceTrustResultVO finishRegister(String credentialJson);

    /**
     * 重新信任 开始（已登录 JWT + 密码登录后，已有凭据）：生成 assertion options
     *
     * @return options 出参
     */
    WebAuthnOptionsVO startTrust();

    /**
     * 重新信任 验证（已登录 JWT + 新 assertion）：校验通过后用现有凭据建立新会话，不重复 create
     *
     * @param credentialJson 浏览器 WebAuthn assertion JSON
     * @return 可信设备会话结果（含 Cookie 明文 secret）
     */
    DeviceTrustResultVO finishTrust(String credentialJson);

    /**
     * 解锁开始（公开 + 可信设备 Cookie）：生成 assertion options
     *
     * @param deviceCookieValue 可信设备 Cookie 明文 secret（可为 null，缺失返回明确业务错误）
     * @return options 出参
     */
    WebAuthnOptionsVO startUnlock(String deviceCookieValue);

    /**
     * 解锁验证（公开 + 可信设备 Cookie + 新 assertion）：Cookie 与断言均通过才签发 JWT
     *
     * @param deviceCookieValue 可信设备 Cookie 明文 secret（可为 null）
     * @param credentialJson    浏览器 WebAuthn assertion JSON
     * @return 新 JWT + 轮换后的 Cookie secret
     */
    WebAuthnUnlockResultVO finishUnlock(String deviceCookieValue, String credentialJson);

    /** 解锁并按浏览器 capability 决定是否新建普通会话。 */
    WebAuthnUnlockResultVO finishUnlock(String deviceCookieValue, String credentialJson, boolean recoverySupported);

    /**
     * 关闭设备验证（已登录 JWT + 新 assertion）：撤销当前凭据及其全部会话
     *
     * @param credentialJson 浏览器 WebAuthn assertion JSON
     */
    void disable(String credentialJson);

    /**
     * 关闭设备验证 开始（已登录 JWT + 已有凭据）：生成绑定 OP_DISABLE 的 assertion options
     *
     * @return options 出参
     */
    WebAuthnOptionsVO startDisable();

    /**
     * 登出（公开 + 可信设备 Cookie）：按高熵 cookie secret 定位 active session 并撤销该 session，
     * 不接受客户端 userId，不可能撤销他人会话；重复登出幂等成功，不泄露 session 是否存在。
     *
     * @param deviceCookieValue 可信设备 Cookie 明文 secret（可为 null）
     */
    void logout(String deviceCookieValue);

    /** 按当前可信设备 Cookie 签发 logout proof，不建立信任。 */
    String issueLogoutProof(String deviceCookieValue);

    /** 使用 Cookie 与用途绑定 proof 定向撤销原设备会话。 */
    void logout(String deviceCookieValue, String revokeProof);

    /** 只验证设备撤销 proof，不产生副作用。 */
    void validateLogoutProof(String deviceCookieValue, String revokeProof);
    void validateLogoutProof(String revokeProof);
    boolean hasLogoutTarget(String deviceCookieValue);

    /** 密码重新认证时 CAS 轮换当前用户携带的有效设备 Cookie；无有效设备返回 null。 */
    DeviceTrustResultVO rotateForPassword(Long userId, String deviceCookieValue);

}
