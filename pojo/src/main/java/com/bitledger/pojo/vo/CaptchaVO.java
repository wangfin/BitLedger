package com.bitledger.pojo.vo;

import lombok.Data;

/**
 * 登录图形验证码 出参对象
 */
@Data
public class CaptchaVO {

    /**
     * 验证码唯一标识（登录时回传）
     */
    private String uuid;

    /**
     * 验证码图片（Base64 data URI，前端直接绑定 image src）
     */
    private String imgBase64;

}
