package com.bitledger.pojo.vo;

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

}