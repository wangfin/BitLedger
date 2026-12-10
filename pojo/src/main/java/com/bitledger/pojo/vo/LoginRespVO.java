package com.bitledger.pojo.vo;

import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;

/**
 * 登录成功 出参对象
 */
@Data
public class LoginRespVO {

    /**
     * JWT 访问令牌
     */
    private String token;

    /**
     * 用户信息
     */
    private UserVO user;

    /** 是否已建立普通会话并可恢复。 */
    private boolean recoveryEnabled;

    /** 撤销操作 proof（lock/logout 分用途）。 */
    private String lockRevokeProof;

    /** 撤销操作 proof（logout 用途）。 */
    private String logoutRevokeProof;

    /** logout 用途的可信设备撤销 proof。 */
    private String deviceRevokeProof;

    /**
     * 普通登录会话恢复 Cookie 明文 secret（仅服务端回写下发，绝不序列化给浏览器 JS）
     */
    @JsonIgnore
    private String sessionCookieSecret;

    /**
     * 普通登录会话绝对到期时间（epoch 毫秒；不序列化给浏览器 JS）
     */
    @JsonIgnore
    private Long sessionExpiresAtEpochMillis;

}
