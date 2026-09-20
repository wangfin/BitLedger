package com.bitledger.pojo;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 系统用户
 */
@TableName("system_user")
@Data
@EqualsAndHashCode(callSuper = true)
public class User extends BaseDO {

    /**
     * 用户编号
     */
    private Long id;

    /**
     * 登录用户名
     */
    private String username;

    /**
     * 密码（BCrypt 加密）
     */
    private String password;

    /**
     * 昵称
     */
    private String nickname;

    /**
     * 状态（0开启 1关闭）
     */
    private Integer status;

    /**
     * 主题（A/B/C/D/E）
     */
    private String theme;

}