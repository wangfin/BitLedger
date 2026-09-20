package com.bitledger.controller;

import cn.hutool.captcha.CaptchaUtil;
import cn.hutool.captcha.LineCaptcha;
import cn.hutool.core.img.ImgUtil;
import com.bitledger.pojo.vo.CaptchaVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * 认证管理 Controller（图形验证码）
 */
@Tag(name = "认证管理")
@RestController
@RequestMapping("/auth")
public class CaptchaController {

    /**
     * 验证码 Redis key 前缀
     */
    private static final String CAPTCHA_KEY_PREFIX = "captcha:";

    /**
     * 验证码字符数
     */
    private static final int CAPTCHA_LENGTH = 4;

    /**
     * 验证码图片宽度
     */
    private static final int CAPTCHA_WIDTH = 120;

    /**
     * 验证码图片高度
     */
    private static final int CAPTCHA_HEIGHT = 40;

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    @Value("${bitledger.security.captcha-ttl-seconds:180}")
    private long captchaTtlSeconds;

    @GetMapping(value = "/captcha")
    @Operation(summary = "获取登录图形验证码")
    public CaptchaVO captcha() {
        LineCaptcha captcha = CaptchaUtil.createLineCaptcha(CAPTCHA_WIDTH, CAPTCHA_HEIGHT, CAPTCHA_LENGTH, 30);
        String code = captcha.getCode();
        String uuid = UUID.randomUUID().toString().replace("-", "");
        stringRedisTemplate.opsForValue().set(CAPTCHA_KEY_PREFIX + uuid, code.toLowerCase(),
                captchaTtlSeconds, TimeUnit.SECONDS);
        CaptchaVO vo = new CaptchaVO();
        vo.setUuid(uuid);
        vo.setImgBase64("data:image/png;base64," + ImgUtil.toBase64(captcha.getImage(), "png"));
        return vo;
    }

}
