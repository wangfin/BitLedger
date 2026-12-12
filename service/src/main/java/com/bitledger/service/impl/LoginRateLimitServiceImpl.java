package com.bitledger.service.impl;

import com.bitledger.config.LoginRateLimitProperties;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.service.LoginRateLimitService;
import com.bitledger.utils.ServiceExceptionUtil;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.concurrent.TimeUnit;

/**
 * 密码登录失败限流 Service 实现
 * <p>Redis key：
 * <ul>
 *   <li>账号维度 {@code auth:fail:acct:{username}}</li>
 *   <li>IP 维度 {@code auth:fail:ip:{clientIp}}</li>
 * </ul>
 * 每次失败 INCR，并把 TTL 刷新为配置窗口（窗口从最近一次失败重新计时）。
 * <p>Redis 不可用时 fail-open：限流检查/计数失败只记录 warn 并放行，登录本身仍按原逻辑认证；
 * 不因缓存故障锁死全站登录。限流业务异常不在降级捕获范围内，避免吞掉拒绝结果。
 */
@Slf4j
@Service
public class LoginRateLimitServiceImpl implements LoginRateLimitService {

    private static final String ACCOUNT_KEY_PREFIX = "auth:fail:acct:";

    private static final String IP_KEY_PREFIX = "auth:fail:ip:";

    /**
     * 账号维度 key 中用户名的最大长度，避免异常超长输入产生超大 Redis key
     */
    private static final int MAX_USERNAME_KEY_LENGTH = 128;

    @Resource
    private LoginRateLimitProperties properties;

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    @Resource
    private AuthAuditLogger authAuditLogger;

    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void checkAllowed(String username, String clientIp) {
        if (!properties.isEnabled()) {
            return;
        }
        try {
            long accountFailures = readCount(accountKey(username));
            long ipFailures = clientIp == null || clientIp.isBlank() ? 0 : readCount(ipKey(clientIp));
            if (accountFailures >= properties.getMaxFailures() || ipFailures >= properties.getMaxFailures()) {
                authAuditLogger.rateLimited(username, clientIp);
                // 不区分账号是否存在：限流拒绝文案只说明失败次数过多
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.LOGIN_RATE_LIMITED,
                        properties.getWindowMinutes());
            }
        } catch (DataAccessException ex) {
            // 登录是核心链路：Redis 故障时放行，避免缓存不可用导致全站无法登录
            log.warn("[login-rate-limit] Redis 不可用，跳过本次限流检查（fail-open）");
        }
    }

    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void recordFailure(String username, String clientIp) {
        if (!properties.isEnabled()) {
            return;
        }
        try {
            incrementWithWindow(accountKey(username));
            if (clientIp != null && !clientIp.isBlank()) {
                incrementWithWindow(ipKey(clientIp));
            }
        } catch (DataAccessException ex) {
            log.warn("[login-rate-limit] Redis 不可用，本次登录失败计数未记录（fail-open）");
        }
    }

    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void clearAccountFailures(String username) {
        if (!properties.isEnabled()) {
            return;
        }
        try {
            stringRedisTemplate.delete(accountKey(username));
        } catch (DataAccessException ex) {
            log.warn("[login-rate-limit] Redis 不可用，账号失败计数未能清零（fail-open）");
        }
    }

    /**
     * INCR 后刷新窗口 TTL：窗口从最近一次失败重新计时，避免半途 EXPIRE 失败留下无 TTL 的永久计数。
     */
    private void incrementWithWindow(String key) {
        Long count = stringRedisTemplate.opsForValue().increment(key);
        if (count != null) {
            stringRedisTemplate.expire(key, properties.getWindowMinutes(), TimeUnit.MINUTES);
        }
    }

    private long readCount(String key) {
        String value = stringRedisTemplate.opsForValue().get(key);
        if (value == null || value.isBlank()) {
            return 0;
        }
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException ex) {
            // 计数键被外部写坏时按 0 处理（fail-open），不阻塞正常登录
            return 0;
        }
    }

    private String accountKey(String username) {
        return ACCOUNT_KEY_PREFIX + normalizeUsername(username);
    }

    private String ipKey(String clientIp) {
        return IP_KEY_PREFIX + clientIp;
    }

    private String normalizeUsername(String username) {
        if (username == null) {
            return "-";
        }
        String value = username.strip();
        if (value.length() > MAX_USERNAME_KEY_LENGTH) {
            value = value.substring(0, MAX_USERNAME_KEY_LENGTH);
        }
        return value.replace('\r', '_').replace('\n', '_').replace('\t', '_');
    }

}
