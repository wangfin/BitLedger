package com.bitledger.service.impl;

import cn.hutool.core.util.StrUtil;
import cn.hutool.crypto.digest.BCrypt;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.mapper.BillMapper;
import com.bitledger.mapper.DeviceSessionMapper;
import com.bitledger.mapper.UserMapper;
import com.bitledger.pojo.User;
import com.bitledger.pojo.bo.UserChangePasswordBO;
import com.bitledger.pojo.bo.UserLoginBO;
import com.bitledger.pojo.bo.UserRegisterBO;
import com.bitledger.pojo.vo.LoginRespVO;
import com.bitledger.pojo.vo.RecordOverviewVO;
import com.bitledger.pojo.vo.UserVO;
import com.bitledger.service.JwtUtils;
import com.bitledger.service.LoginRateLimitService;
import com.bitledger.service.LoginSessionService;
import com.bitledger.service.LoginUserContext;
import com.bitledger.service.UserService;
import com.bitledger.utils.BeanUtils;
import com.bitledger.utils.ServiceException;
import com.bitledger.utils.ServiceExceptionUtil;
import com.bitledger.utils.GlobalErrorCodeConstants;
import jakarta.annotation.Resource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 系统用户 Service 实现
 */
@Service
public class UserServiceImpl implements UserService {

    /**
     * 状态：启用
     */
    private static final Integer STATUS_ENABLE = 0;

    /**
     * 验证码 Redis key 前缀
     */
    private static final String CAPTCHA_KEY_PREFIX = "captcha:";

    @Resource
    private UserMapper userMapper;

    @Resource
    private BillMapper billMapper;

    @Resource
    private DeviceSessionMapper deviceSessionMapper;

    @Resource
    private JwtUtils jwtUtils;

    @Resource
    private LoginSessionService loginSessionService;

    @Resource
    private LoginRateLimitService loginRateLimitService;

    @Resource
    private AuthAuditLogger authAuditLogger;

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    @Value("${bitledger.security.captcha-enabled:true}")
    private boolean captchaEnabled;

    @Value("${bitledger.security.register-enabled:${REGISTER_ENABLED:true}}")
    private boolean registerEnabled;

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public Long registerUser(UserRegisterBO bo) {
        // 注册开关关闭时直接拒绝，避免用户名查询 / BCrypt / 写库
        if (!registerEnabled) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.REGISTER_DISABLED);
        }
        // 校验用户名唯一
        validateUsernameUnique(bo.getUsername());
        // 构建用户实体：密码 BCrypt 加密；状态默认启用
        User user = new User();
        user.setUsername(bo.getUsername());
        user.setPassword(BCrypt.hashpw(bo.getPassword()));
        user.setNickname(bo.getNickname());
        user.setStatus(STATUS_ENABLE);
        userMapper.insert(user);
        return user.getId();
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public LoginRespVO login(UserLoginBO bo) {
        return authenticate(bo, false, null, null);
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public LoginRespVO login(UserLoginBO bo, boolean trustedBrowserSource) {
        return authenticate(bo, trustedBrowserSource, null, null);
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public LoginRespVO login(UserLoginBO bo, boolean trustedBrowserSource, String previousSessionCookie) {
        return authenticate(bo, trustedBrowserSource, previousSessionCookie, null);
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public LoginRespVO login(UserLoginBO bo, boolean trustedBrowserSource, String previousSessionCookie, String clientIp) {
        return authenticate(bo, trustedBrowserSource, previousSessionCookie, clientIp);
    }

    /**
     * 登录认证核心：仅当来源可信且普通会话启用时创建服务端会话（否则旧无状态分支，不产生孤立 sid）
     *
     * @param bo                   登录入参
     * @param trustedBrowserSource 是否可信浏览器来源
     * @param previousSessionCookie 本请求携带的旧普通会话 Cookie 明文
     * @param clientIp             客户端 IP（限流与审计使用，可为 null）
     * @return 登录结果
     */
    private LoginRespVO authenticate(UserLoginBO bo, boolean trustedBrowserSource, String previousSessionCookie,
                                     String clientIp) {
        String retiredLockProof = null;
        String retiredLogoutProof = null;
        // 登录失败限流：在验证码/凭据校验与任何事务之外先做只读判断（Redis 不可用时 fail-open 放行）
        loginRateLimitService.checkAllowed(bo.getUsername(), clientIp);
        // 图形验证码校验（开关开启时；先于用户名密码校验，避免暴露用户是否存在）
        if (captchaEnabled) {
            try {
                validateCaptcha(bo.getCaptchaUuid(), bo.getCaptchaCode());
            } catch (ServiceException ex) {
                // 验证码失败属于认证失败：只审计，不计入密码失败次数（未触及凭据，不能据此锁账号）
                authAuditLogger.loginFailure(bo.getUsername(), clientIp, ex.getCode());
                throw ex;
            }
        }
        // 按用户名查询用户
        User user = userMapper.selectOne(User::getUsername, bo.getUsername());
        if (user == null || !BCrypt.checkpw(bo.getPassword(), user.getPassword())) {
            loginRateLimitService.recordFailure(bo.getUsername(), clientIp);
            authAuditLogger.loginFailure(bo.getUsername(), clientIp, ErrorCodeConstants.USER_PASSWORD_ERROR.getCode());
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.USER_PASSWORD_ERROR);
        }
        // 账号被禁用（状态 0=启用，非 0 视为禁用）
        if (!STATUS_ENABLE.equals(user.getStatus())) {
            loginRateLimitService.recordFailure(bo.getUsername(), clientIp);
            authAuditLogger.loginFailure(bo.getUsername(), clientIp, ErrorCodeConstants.USER_DISABLED.getCode());
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.USER_DISABLED);
        }
        if (previousSessionCookie != null && !previousSessionCookie.isBlank()) {
            retiredLockProof = loginSessionService.issueRevokeProof(previousSessionCookie, "lock");
            retiredLogoutProof = loginSessionService.issueRevokeProof(previousSessionCookie, "logout");
            loginSessionService.lockByCookie(previousSessionCookie);
        }
        // 仅可信浏览器来源创建普通登录会话：密码版本指纹绑定「本次通过校验的 BCrypt 哈希」，
        // 不可信来源不创建 Redis 记录、不签发 sid（避免不可信客户端产生孤立会话）
        LoginSessionService.IssuedSession issued = (trustedBrowserSource && Boolean.TRUE.equals(bo.getRecoverySupported()) && loginSessionService.isEnabled())
                ? loginSessionService.create(user.getId(), user.getUsername(), user.getPassword())
                : null;
        // 签发 token：带会话 sid 时由认证拦截器做服务端会话校验；无会话时保持旧无状态行为
        String token = issued == null
                ? jwtUtils.createToken(user.getId(), user.getUsername())
                : jwtUtils.createToken(user.getId(), user.getUsername(), issued.getSid());
        LoginRespVO respVO = new LoginRespVO();
        respVO.setToken(token);
        respVO.setUser(BeanUtils.toBean(user, UserVO.class));
        if (issued != null) {
            respVO.setRecoveryEnabled(true);
            respVO.setSessionCookieSecret(issued.getCookieSecret());
            respVO.setSessionExpiresAtEpochMillis(issued.getExpiresAtEpochMillis());
            respVO.setLockRevokeProof(loginSessionService.issueRevokeProof(issued.getCookieSecret(), "lock"));
            respVO.setLogoutRevokeProof(loginSessionService.issueRevokeProof(issued.getCookieSecret(), "logout"));
        } else {
            // A password login without recovery may leave the HttpOnly Cookie in the browser; preserve only
            // a signed no-op target for that exact retired Cookie so lock/logout never select a new SID.
            respVO.setLockRevokeProof(retiredLockProof);
            respVO.setLogoutRevokeProof(retiredLogoutProof);
        }
        // 密码认证完全成功后才清零账号维度失败计数并记录审计（会话存储失败不算登录成功）
        loginRateLimitService.clearAccountFailures(bo.getUsername());
        authAuditLogger.loginSuccess(user.getId(), user.getUsername(), clientIp);
        return respVO;
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public LoginRespVO restoreSession(String cookieSecret) {
        LoginSessionService.SessionPrincipal principal = loginSessionService.restoreByCookie(cookieSecret);
        if (principal == null) {
            return null;
        }
        LoginRespVO respVO = new LoginRespVO();
        respVO.setToken(jwtUtils.createToken(principal.getUserId(), principal.getUsername(), principal.getSid()));
        respVO.setUser(principal.getUser());
        respVO.setRecoveryEnabled(true);
        respVO.setLockRevokeProof(loginSessionService.issueRevokeProof(cookieSecret, "lock"));
        respVO.setLogoutRevokeProof(loginSessionService.issueRevokeProof(cookieSecret, "logout"));
        return respVO;
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public void lockSession(String cookieSecret) {
        loginSessionService.lockByCookie(cookieSecret);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public void lockSession(String cookieSecret, String revokeProof) {
        loginSessionService.revokeByProof(cookieSecret, revokeProof, "lock");
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public void revokeSession(String cookieSecret, String revokeProof, String purpose) {
        loginSessionService.revokeByProof(cookieSecret, revokeProof, purpose);
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public void validateSessionRevokeProof(String cookieSecret, String revokeProof, String purpose) {
        loginSessionService.validateRevokeProof(cookieSecret, revokeProof, purpose);
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public void validateSessionRevokeProof(String revokeProof, String purpose) {
        loginSessionService.validateRevokeProof(revokeProof, purpose);
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public boolean hasSessionRevokeTarget(String cookieSecret) {
        return loginSessionService.hasRevokeTarget(cookieSecret);
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public UserVO getUserById(Long id) {
        User user = userMapper.selectById(id);
        return user == null ? null : BeanUtils.toBean(user, UserVO.class);
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public boolean isUserEnabled(Long id) {
        if (id == null) {
            return false;
        }
        User user = userMapper.selectById(id);
        // 不存在（含已逻辑删除，MP selectById 自动带 deleted=0）或状态非启用（status=0）均视为无效
        return user != null && STATUS_ENABLE.equals(user.getStatus());
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public RecordOverviewVO getRecordOverview() {
        // 从登录上下文取当前用户编号
        Long userId = LoginUserContext.getUserId();
        // 查询当前用户所有账本的账单概览
        Map<String, Object> row = billMapper.selectRecordOverview(userId);
        int totalBillCount = 0;
        LocalDateTime firstBillTime = null;
        if (row != null) {
            if (row.get("totalBillCount") != null) {
                totalBillCount = ((Number) row.get("totalBillCount")).intValue();
            }
            Object first = row.get("firstBillTime");
            if (first instanceof LocalDateTime) {
                firstBillTime = (LocalDateTime) first;
            }
        }
        // 首笔账单日期到今天的天数（含首笔当天，+1）
        int recordDays = 0;
        if (firstBillTime != null) {
            long days = ChronoUnit.DAYS.between(firstBillTime.toLocalDate(), LocalDate.now());
            recordDays = (int) days + 1;
        }
        RecordOverviewVO vo = new RecordOverviewVO();
        vo.setTotalBillCount(totalBillCount);
        vo.setRecordDays(recordDays);
        return vo;
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public void updateCurrentUserTheme(String theme) {
        // 校验值合法（A/B/C/D/E）
        if (theme == null || !theme.matches("[ABCDE]")) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.USER_THEME_INVALID);
        }
        // 从登录上下文取当前用户编号
        Long userId = LoginUserContext.getUserId();
        // 原子更新主题
        int rows = userMapper.updateTheme(userId, theme);
        if (rows == 0) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.USER_NOT_EXISTS);
        }
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public void updateCurrentUserNickname(String nickname) {
        String normalized = nickname == null ? null : nickname.trim();
        if (normalized == null || normalized.isEmpty() || normalized.length() > 32) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.USER_NICKNAME_INVALID);
        }
        Long userId = LoginUserContext.getUserId();
        if (userId == null) {
            throw ServiceExceptionUtil.exception(GlobalErrorCodeConstants.UNAUTHORIZED);
        }
        int rows = userMapper.updateNickname(userId, normalized);
        if (rows == 0) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.USER_NOT_EXISTS);
        }
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public void changePassword(UserChangePasswordBO bo) {
        // 从登录上下文取当前用户编号
        Long userId = LoginUserContext.getUserId();
        // 读取当前用户：需存在且启用，供旧密码 BCrypt 比对
        User user = userMapper.selectById(userId);
        if (user == null || !STATUS_ENABLE.equals(user.getStatus())) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.USER_NOT_EXISTS);
        }
        // 校验旧密码
        if (!BCrypt.checkpw(bo.getOldPassword(), user.getPassword())) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.USER_OLD_PASSWORD_ERROR);
        }
        // 校验两次新密码一致
        if (!bo.getNewPassword().equals(bo.getConfirmPassword())) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.USER_PASSWORD_CONFIRM_MISMATCH);
        }
        // 校验新旧密码不同
        if (bo.getNewPassword().equals(bo.getOldPassword())) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.USER_PASSWORD_SAME_AS_OLD);
        }
        // 并发安全更新密码（CAS：原密码 hash 仍一致 + status=0 + deleted=0）
        int rows = userMapper.updatePasswordIfUnchanged(userId, user.getPassword(), BCrypt.hashpw(bo.getNewPassword()));
        if (rows == 0) {
            // 密码已被他人修改 / 账号被禁用 / 已删除：同一事务回滚，不得撤销会话
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.USER_PASSWORD_CONFLICT);
        }
        // 密码变更成功后撤销该用户全部可信设备会话（数据库异常随事务回滚，密码更新一并回滚）
        deviceSessionMapper.revokeAllByUserId(userId);
    }

    /**
     * 校验用户名唯一，重复时抛出异常
     *
     * @param username 用户名
     */
    private void validateUsernameUnique(String username) {
        User user = userMapper.selectOne(User::getUsername, username);
        if (user != null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.USER_USERNAME_EXISTS);
        }
    }

    /**
     * 校验登录图形验证码（一次性消费）
     * <p>先用 Redis GETDEL（{@code getAndDelete}）原子取出并删除，再校验输入 code 是否为空/匹配：
     * 因此空码、错误码均同样消费该验证码（一次有效，不可重放），避免先判 code 为空导致验证码被"浪费前泄漏"；
     * uuid 为空/无效时无法定位 key，直接按"缺失"失败，不触碰 Redis。
     * 语义与错误码保持不变（与 WebAuthn challenge 消费同款原子操作）。
     */
    private void validateCaptcha(String uuid, String code) {
        if (StrUtil.isBlank(uuid)) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.CAPTCHA_REQUIRED);
        }
        String key = CAPTCHA_KEY_PREFIX + uuid;
        String cached = consumeAndDelete(key);
        if (cached == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.CAPTCHA_EXPIRED);
        }
        if (StrUtil.isBlank(code) || !cached.equalsIgnoreCase(code.trim())) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.CAPTCHA_NOT_MATCH);
        }
    }

    /**
     * 原子取出并删除 Redis 字符串值（一次性消费，优先 GETDEL）。
     * <p>GETDEL 为 Redis 6.2 新增命令，生产 Redis 6.0 会返回 {@code ERR unknown command GETDEL}。
     * 仅当异常链明确为该根因时，回退到等价的原子 Lua 脚本（GET+DEL 同一脚本内执行），
     * 其余异常（断连、认证失败、超时等）一律原样抛出，不吞掉。
     * <p>与 WebAuthn challenge 消费共用同款兼容策略。
     *
     * @param key 要消费的 key
     * @return 原值；key 不存在返回 null
     */
    private String consumeAndDelete(String key) {
        try {
            return stringRedisTemplate.opsForValue().getAndDelete(key);
        } catch (DataAccessException ex) {
            if (!isUnknownGetDel(ex)) {
                throw ex;
            }
            RedisScript<String> lua = new DefaultRedisScript<>(GET_DELETE_LUA, String.class);
            List<String> keys = Collections.singletonList(key);
            return stringRedisTemplate.execute(lua, keys);
        }
    }

    /**
     * 判断异常链是否明确为「未知命令 GETDEL」。
     * <p>按 Redis 未知命令标准错误格式解析，兼容两种 Token 包裹风格：
     * <ul>
     *   <li>Redis 6.0.x：{@code unknown command `GETDEL`, with args beginning with: ...}（反引号，生产 6.0.20 实际格式）</li>
     *   <li>Redis 6.2+：{@code unknown command 'GETDEL', with args beginning with: ...}（单引号）</li>
     * </ul>
     * 两种风格均要求被解析出的命令 Token 恰为 GETDEL（大小写不敏感），
     * 避免把「GETDEL 之外的未知命令」「参数带 GETDEL 字样的其他错误」误判为 GETDEL 缺失；
     * 仅此根因才回退 Lua，其他异常原样抛出。
     */
    private static boolean isUnknownGetDel(Throwable ex) {
        for (Throwable t = ex; t != null; t = t.getCause()) {
            Matcher m = UNKNOWN_COMMAND_PATTERN.matcher(t.getMessage() == null ? "" : t.getMessage());
            if (m.find() && "GETDEL".equalsIgnoreCase(m.group(2))) {
                return true;
            }
        }
        return false;
    }

    /**
     * Redis 未知命令标准错误格式：{@code unknown command '<TOKEN>', with args beginning with: ...}。
     * <p>Token 由匹配的成对引号包裹（group(1)=定界符，group(2)=Token）：反引号 {@code `TOKEN`}（Redis 6.0）
     * 或单引号 {@code 'TOKEN'}（Redis 6.2+），须紧邻 {@code unknown command } 出现。
     */
    private static final Pattern UNKNOWN_COMMAND_PATTERN =
            Pattern.compile("unknown command ([`'])([^`']*)\\1,?");

    /**
     * 原子 GET+DEL 等价 Lua 脚本（Redis 6.0 兼容，GETDEL 不可用时回退；同脚本内取出并删除，保持一次性消费）
     */
    private static final String GET_DELETE_LUA = "local v = redis.call('GET', KEYS[1]); "
            + "if v then redis.call('DEL', KEYS[1]); end; return v";

}
