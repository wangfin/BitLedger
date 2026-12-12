package com.bitledger.service.impl;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.regex.Pattern;

/**
 * 认证审计日志
 * <p>专用 logger {@code AUTH_AUDIT}，由 logback 独立滚动到项目内 {@code logs/auth-audit/}。
 * <p>只记录认证事件的安全元数据：事件、用户名、IP、结果、失败原因码；时间由日志 pattern 输出。
 * <p><b>禁止</b>输出密码、JWT、Cookie、验证码、challenge 等凭据或用户输入原文。
 */
@Component
public class AuthAuditLogger {

    /**
     * 专用审计 logger 名称（logback 精确匹配该名称）
     */
    public static final String LOGGER_NAME = "AUTH_AUDIT";

    private static final Logger AUDIT = LoggerFactory.getLogger(LOGGER_NAME);

    /**
     * 仅保留可安全落日志的字符：控制字符与空白替换为下划线，防止换行伪造日志行
     */
    private static final Pattern UNSAFE_LOG_CHARS = Pattern.compile("[\\p{Cntrl}\\s]");

    /**
     * 用户名写入日志的最大长度
     */
    private static final int MAX_USERNAME_LOG_LENGTH = 64;

    /**
     * 记录密码登录成功
     *
     * @param userId   用户编号
     * @param username 用户名
     * @param clientIp 客户端 IP
     */
    public void loginSuccess(Long userId, String username, String clientIp) {
        AUDIT.info("event=LOGIN_SUCCESS result=SUCCESS userId={} username={} ip={}",
                userId, safe(username, MAX_USERNAME_LOG_LENGTH), safe(clientIp, 45));
    }

    /**
     * 记录密码登录失败（不含密码原文）
     *
     * @param username   用户名
     * @param clientIp   客户端 IP
     * @param reasonCode 失败原因码（复用业务错误码，仅用于服务端审计）
     */
    public void loginFailure(String username, String clientIp, int reasonCode) {
        AUDIT.info("event=LOGIN_FAIL result=FAIL username={} ip={} reason={}",
                safe(username, MAX_USERNAME_LOG_LENGTH), safe(clientIp, 45), reasonCode);
    }

    /**
     * 记录因失败次数过多被限流拒绝
     *
     * @param username 用户名
     * @param clientIp 客户端 IP
     */
    public void rateLimited(String username, String clientIp) {
        AUDIT.info("event=LOGIN_RATE_LIMITED result=REJECT username={} ip={}",
                safe(username, MAX_USERNAME_LOG_LENGTH), safe(clientIp, 45));
    }

    private static String safe(String value, int maxLength) {
        if (value == null || value.isBlank()) {
            return "-";
        }
        String cleaned = UNSAFE_LOG_CHARS.matcher(value.strip()).replaceAll("_");
        if (cleaned.length() > maxLength) {
            cleaned = cleaned.substring(0, maxLength);
        }
        return cleaned.isEmpty() ? "-" : cleaned;
    }

}
