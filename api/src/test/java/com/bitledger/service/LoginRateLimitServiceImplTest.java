package com.bitledger.service;

import com.bitledger.config.LoginRateLimitProperties;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.service.impl.AuthAuditLogger;
import com.bitledger.service.impl.LoginRateLimitServiceImpl;
import com.bitledger.utils.ServiceException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 登录失败限流：阈值、双维度、计数 TTL、成功清零与 Redis 故障 fail-open。
 */
class LoginRateLimitServiceImplTest {

    private LoginRateLimitProperties properties;
    private StringRedisTemplate redis;
    private ValueOperations<String, String> valueOps;
    private AuthAuditLogger auditLogger;
    private LoginRateLimitServiceImpl service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        properties = new LoginRateLimitProperties();
        properties.setEnabled(true);
        properties.setWindowMinutes(15);
        properties.setMaxFailures(5);

        redis = mock(StringRedisTemplate.class);
        valueOps = mock(ValueOperations.class);
        auditLogger = mock(AuthAuditLogger.class);

        service = new LoginRateLimitServiceImpl();
        inject(service, "properties", properties);
        inject(service, "stringRedisTemplate", redis);
        inject(service, "authAuditLogger", auditLogger);
        when(redis.opsForValue()).thenReturn(valueOps);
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

    private void counts(String account, String ip) {
        when(valueOps.get("auth:fail:acct:alice")).thenReturn(account);
        when(valueOps.get("auth:fail:ip:1.2.3.4")).thenReturn(ip);
    }

    @Test
    void belowThreshold_allowsLogin() {
        counts("4", "4");

        assertDoesNotThrow(() -> service.checkAllowed("alice", "1.2.3.4"));
        verify(auditLogger, never()).rateLimited(anyString(), anyString());
    }

    @Test
    void accountThreshold_rejectsWithRateLimitCodeAndMessage() {
        counts("5", "0");

        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.checkAllowed("alice", "1.2.3.4"));

        assertEquals(ErrorCodeConstants.LOGIN_RATE_LIMITED.getCode(), ex.getCode());
        assertEquals("失败次数过多，请 15 分钟后再试", ex.getMessage());
        verify(auditLogger).rateLimited("alice", "1.2.3.4");
    }

    @Test
    void ipThreshold_rejectsEvenWhenAccountCountIsLow() {
        counts("0", "5");

        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.checkAllowed("alice", "1.2.3.4"));

        assertEquals(ErrorCodeConstants.LOGIN_RATE_LIMITED.getCode(), ex.getCode());
    }

    @Test
    void recordFailure_incrementsAccountAndIpWithWindowTtl() {
        when(valueOps.increment("auth:fail:acct:alice")).thenReturn(1L);
        when(valueOps.increment("auth:fail:ip:1.2.3.4")).thenReturn(1L);

        service.recordFailure("alice", "1.2.3.4");

        verify(redis).expire("auth:fail:acct:alice", 15, TimeUnit.MINUTES);
        verify(redis).expire("auth:fail:ip:1.2.3.4", 15, TimeUnit.MINUTES);
    }

    @Test
    void recordFailure_withoutIp_onlyIncrementsAccount() {
        when(valueOps.increment("auth:fail:acct:alice")).thenReturn(1L);

        service.recordFailure("alice", null);

        verify(valueOps, times(1)).increment(anyString());
        verify(valueOps).increment("auth:fail:acct:alice");
    }

    @Test
    void success_clearsOnlyAccountCounter() {
        service.clearAccountFailures("alice");

        verify(redis).delete("auth:fail:acct:alice");
        verify(redis, never()).delete("auth:fail:ip:1.2.3.4");
    }

    @Test
    void redisUnavailable_checksAndWritesFailOpen() {
        counts(null, null);
        when(valueOps.get(anyString())).thenThrow(new RedisConnectionFailureException("redis down"));
        when(valueOps.increment(anyString())).thenThrow(new RedisConnectionFailureException("redis down"));
        when(redis.delete(anyString())).thenThrow(new RedisConnectionFailureException("redis down"));

        assertDoesNotThrow(() -> service.checkAllowed("alice", "1.2.3.4"));
        assertDoesNotThrow(() -> service.recordFailure("alice", "1.2.3.4"));
        assertDoesNotThrow(() -> service.clearAccountFailures("alice"));
    }

    @Test
    void disabled_skipsAllRedisOperations() {
        properties.setEnabled(false);
        counts("99", "99");

        assertDoesNotThrow(() -> service.checkAllowed("alice", "1.2.3.4"));
        service.recordFailure("alice", "1.2.3.4");
        service.clearAccountFailures("alice");

        verify(valueOps, never()).get(anyString());
        verify(valueOps, never()).increment(anyString());
        verify(redis, never()).delete(anyString());
    }

    @Test
    void corruptedCounter_isTreatedAsZero() {
        counts("not-a-number", null);

        assertDoesNotThrow(() -> service.checkAllowed("alice", "1.2.3.4"));
    }

}
