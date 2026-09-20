package com.bitledger.pojo.vo;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 用户 出参对象
 */
@Data
public class UserVO {

    /**
     * 用户编号
     */
    private Long id;

    /**
     * 登录用户名
     */
    private String username;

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

    /**
     * 创建时间
     */
    private LocalDateTime createTime;

}