package com.bitledger.service;

import com.baomidou.mybatisplus.core.toolkit.support.SFunction;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.mapper.UserMapper;
import com.bitledger.pojo.User;
import com.bitledger.pojo.bo.UserLoginBO;
import com.bitledger.pojo.vo.LoginRespVO;
import com.bitledger.service.impl.AuthAuditLogger;
import com.bitledger.service.impl.UserServiceImpl;
import com.bitledger.utils.ServiceException;
import com.bitledger.utils.ServiceExceptionUtil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 密码登录路径：限流检查先于凭据校验、失败计数与审计触发、成功清零，验证码失败只审计不计数。
 */
class UserServiceImplLoginTest {

    private UserServiceImpl service;
    private UserMapper userMapper;
    private JwtUtils jwtUtils;
    private LoginSessionService loginSessionService;
    private LoginRateLimitService loginRateLimitService;
    private AuthAuditLogger auditLogger;
    private StringRedisTemplate redis;
    private ValueOperations<String, String> valueOps;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        userMapper = mock(UserMapper.class);
        jwtUtils = mock(JwtUtils.class);
        loginSessionService = mock(LoginSessionService.class);
        loginRateLimitService = mock(LoginRateLimitService.class);
        auditLogger = mock(AuthAuditLogger.class);
        redis = mock(StringRedisTemplate.class);
        valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);

        service = new UserServiceImpl();
        inject(service, "userMapper", userMapper);
        inject(service, "jwtUtils", jwtUtils);
        inject(service, "loginSessionService", loginSessionService);
        inject(service, "loginRateLimitService", loginRateLimitService);
        inject(service, "authAuditLogger", auditLogger);
        inject(service, "stringRedisTemplate", redis);
        inject(service, "captchaEnabled", false);
    }

    private static void inject(Object target, String field, Object value) {
        try {
            var f = target.getClass().getDeclaredField(field);
            f.setAccessible(true);
            f.set(target, value);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private UserLoginBO bo(String username, String password) {
        UserLoginBO bo = new UserLoginBO();
        bo.setUsername(username);
        bo.setPassword(password);
        return bo;
    }

    private User user(String username, String rawPassword, int status) {
        User user = new User();
        user.setId(7L);
        user.setUsername(username);
        user.setPassword(cn.hutool.crypto.digest.BCrypt.hashpw(rawPassword));
        user.setStatus(status);
        return user;
    }

    @Test
    @SuppressWarnings("unchecked")
    void rateLimitRejected_beforeCredentialLookup() {
        doThrow(ServiceExceptionUtil.exception(ErrorCodeConstants.LOGIN_RATE_LIMITED, 15))
                .when(loginRateLimitService).checkAllowed("alice", "1.2.3.4");

        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.login(bo("alice", "wrong"), false, null, "1.2.3.4"));

        assertEquals(ErrorCodeConstants.LOGIN_RATE_LIMITED.getCode(), ex.getCode());
        verify(userMapper, never()).selectOne(any(SFunction.class), any());
        verify(loginRateLimitService, never()).recordFailure(anyString(), anyString());
        verify(auditLogger, never()).loginFailure(anyString(), anyString(), anyInt());
    }

    @Test
    @SuppressWarnings("unchecked")
    void wrongPassword_recordsFailureAndAuditsWithoutPassword() {
        when(userMapper.selectOne(any(SFunction.class), any())).thenReturn(null);

        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.login(bo("alice", "wrong"), false, null, "1.2.3.4"));

        assertEquals(ErrorCodeConstants.USER_PASSWORD_ERROR.getCode(), ex.getCode());
        verify(loginRateLimitService).recordFailure("alice", "1.2.3.4");
        verify(auditLogger).loginFailure("alice", "1.2.3.4", ErrorCodeConstants.USER_PASSWORD_ERROR.getCode());
        verify(loginRateLimitService, never()).clearAccountFailures(anyString());
    }

    @Test
    @SuppressWarnings("unchecked")
    void disabledAccount_recordsFailureAndAuditsDisabledReason() {
        when(userMapper.selectOne(any(SFunction.class), any())).thenReturn(user("alice", "right", 1));

        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.login(bo("alice", "right"), false, null, "1.2.3.4"));

        assertEquals(ErrorCodeConstants.USER_DISABLED.getCode(), ex.getCode());
        verify(loginRateLimitService).recordFailure("alice", "1.2.3.4");
        verify(auditLogger).loginFailure("alice", "1.2.3.4", ErrorCodeConstants.USER_DISABLED.getCode());
    }

    @Test
    @SuppressWarnings("unchecked")
    void successfulLogin_clearsAccountFailuresAndAuditsSuccess() {
        when(userMapper.selectOne(any(SFunction.class), any())).thenReturn(user("alice", "right", 0));
        when(loginSessionService.isEnabled()).thenReturn(false);
        when(jwtUtils.createToken(7L, "alice")).thenReturn("token");

        LoginRespVO resp = service.login(bo("alice", "right"), false, null, "1.2.3.4");

        assertEquals("token", resp.getToken());
        verify(loginRateLimitService).clearAccountFailures("alice");
        verify(auditLogger).loginSuccess(7L, "alice", "1.2.3.4");
        verify(loginRateLimitService, never()).recordFailure(anyString(), anyString());
    }

    @Test
    @SuppressWarnings("unchecked")
    void captchaFailure_isAuditedButNotCountedAsPasswordFailure() {
        inject(service, "captchaEnabled", true);
        when(valueOps.getAndDelete("captcha:u")).thenReturn(null);

        UserLoginBO bo = bo("alice", "right");
        bo.setCaptchaUuid("u");
        bo.setCaptchaCode("1234");

        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.login(bo, false, null, "1.2.3.4"));

        assertEquals(ErrorCodeConstants.CAPTCHA_EXPIRED.getCode(), ex.getCode());
        verify(auditLogger).loginFailure("alice", "1.2.3.4", ErrorCodeConstants.CAPTCHA_EXPIRED.getCode());
        verify(loginRateLimitService, never()).recordFailure(anyString(), anyString());
        verify(userMapper, never()).selectOne(any(SFunction.class), any());
    }

}
