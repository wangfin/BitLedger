package com.bitledger.pojo.bo;

import lombok.Data;

/** 认证会话撤销入参。 */
@Data
public class AuthRevokeBO {

    /** 与原 Cookie、原会话及撤销用途绑定的 proof。 */
    private String revokeProof;

    /** logout 用途的可信设备撤销 proof。 */
    private String deviceRevokeProof;
}
