package com.bitledger.service.impl;

import cn.hutool.crypto.digest.BCrypt;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.mapper.DeviceSessionMapper;
import com.bitledger.mapper.UserMapper;
import com.bitledger.pojo.User;
import com.bitledger.pojo.bo.UserChangePasswordBO;
import com.bitledger.pojo.bo.UserRegisterBO;
import com.bitledger.service.LoginUserContext;
import com.bitledger.utils.ServiceException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 用户 Service 认证最小回归测试
 * <p>覆盖：注册开关（关闭直接拒绝、不触发用户名查询/写库；开启正常放行）、
 * 修改密码（旧密码错误/确认不一致/新旧相同/CAS 冲突不撤销会话/成功 CAS + 撤销会话）。
 * Mockito mock Mapper，不启动 Spring 容器、不连库。
 */
class UserServiceImplTest {

    private UserServiceImpl userService;
    private UserMapper userMapper;
    private DeviceSessionMapper deviceSessionMapper;
    private org.springframework.data.redis.core.StringRedisTemplate stringRedisTemplate;
    private org.springframework.data.redis.core.ValueOperations<String, String> valueOps;
    private com.bitledger.service.JwtUtils jwtUtils;
    private com.bitledger.service.LoginSessionService loginSessionService;
    private com.bitledger.service.LoginRateLimitService loginRateLimitService;
    private AuthAuditLogger authAuditLogger;

    @BeforeEach
    void setUp() {
        userService = new UserServiceImpl();
        userMapper = Mockito.mock(UserMapper.class);
        deviceSessionMapper = Mockito.mock(DeviceSessionMapper.class);
        stringRedisTemplate = Mockito.mock(org.springframework.data.redis.core.StringRedisTemplate.class);
        valueOps = Mockito.mock(org.springframework.data.redis.core.ValueOperations.class);
        jwtUtils = Mockito.mock(com.bitledger.service.JwtUtils.class);
        loginSessionService = Mockito.mock(com.bitledger.service.LoginSessionService.class);
        loginRateLimitService = Mockito.mock(com.bitledger.service.LoginRateLimitService.class);
        authAuditLogger = Mockito.mock(AuthAuditLogger.class);
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOps);
        inject(userService, "userMapper", userMapper);
        inject(userService, "deviceSessionMapper", deviceSessionMapper);
        inject(userService, "stringRedisTemplate", stringRedisTemplate);
        inject(userService, "jwtUtils", jwtUtils);
        inject(userService, "loginSessionService", loginSessionService);
        inject(userService, "loginRateLimitService", loginRateLimitService);
        inject(userService, "authAuditLogger", authAuditLogger);
        // 默认注册开关开启、验证码开关开启
        setField(userService, "registerEnabled", true);
        setField(userService, "captchaEnabled", true);
    }

    @AfterEach
    void tearDown() {
        LoginUserContext.clear();
    }

    private static void inject(Object target, String field, Object value) {
        try {
            java.lang.reflect.Field f = target.getClass().getDeclaredField(field);
            f.setAccessible(true);
            f.set(target, value);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static void setField(Object target, String field, Object value) {
        try {
            java.lang.reflect.Field f = target.getClass().getDeclaredField(field);
            f.setAccessible(true);
            f.set(target, value);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private User user(long id, int status) {
        User u = new User();
        u.setId(id);
        u.setStatus(status);
        return u;
    }

    private com.bitledger.pojo.bo.UserLoginBO loginBO(String username, String password, String uuid, String code) {
        com.bitledger.pojo.bo.UserLoginBO bo = new com.bitledger.pojo.bo.UserLoginBO();
        bo.setUsername(username);
        bo.setPassword(password);
        bo.setCaptchaUuid(uuid);
        bo.setCaptchaCode(code);
        return bo;
    }

    private UserRegisterBO registerBO() {
        UserRegisterBO bo = new UserRegisterBO();
        bo.setUsername("test");
        bo.setPassword("123456");
        bo.setNickname("测试");
        return bo;
    }

    private UserChangePasswordBO passwordBO(String oldPwd, String newPwd, String confirm) {
        UserChangePasswordBO bo = new UserChangePasswordBO();
        bo.setOldPassword(oldPwd);
        bo.setNewPassword(newPwd);
        bo.setConfirmPassword(confirm);
        return bo;
    }

    // ==================== isUserEnabled（JWT 拦截器复核） ====================

    @Test
    void isUserEnabled_enabledUser_true() {
        // status=0 启用：token 有效
        when(userMapper.selectById(1L)).thenReturn(user(1L, 0));
        assertTrue(userService.isUserEnabled(1L));
    }

    @Test
    void isUserEnabled_disabledUser_false() {
        // status=1 禁用：旧 token 立即失效
        when(userMapper.selectById(1L)).thenReturn(user(1L, 1));
        assertFalse(userService.isUserEnabled(1L));
    }

    @Test
    void isUserEnabled_missingUser_false() {
        // 用户不存在（含已逻辑删除，MP selectById 自动带 deleted=0）：无效
        when(userMapper.selectById(999L)).thenReturn(null);
        assertFalse(userService.isUserEnabled(999L));
    }

    @Test
    void isUserEnabled_nullId_false() {
        assertFalse(userService.isUserEnabled(null));
    }

    @Test
    void updateNickname_trimsAndTargetsOnlyContextUser() {
        LoginUserContext.set(new LoginUserContext.LoginUser(42L, "test"));
        when(userMapper.updateNickname(42L, "昵称✨")).thenReturn(1);
        userService.updateCurrentUserNickname("  昵称✨  ");
        verify(userMapper).updateNickname(42L, "昵称✨");
        verify(userMapper, never()).updateById(Mockito.any(User.class));
    }

    @Test
    void updateNickname_accepts32AndRejectsInvalidOrMissingContext() {
        LoginUserContext.set(new LoginUserContext.LoginUser(42L, "test"));
        when(userMapper.updateNickname(42L, "一".repeat(32))).thenReturn(1);
        userService.updateCurrentUserNickname("一".repeat(32));
        for (String invalid : new String[]{null, "  ", "一".repeat(33)}) {
            ServiceException error = assertThrows(ServiceException.class, () -> userService.updateCurrentUserNickname(invalid));
            assertEquals(ErrorCodeConstants.USER_NICKNAME_INVALID.getCode(), error.getCode());
        }
        LoginUserContext.clear();
        ServiceException error = assertThrows(ServiceException.class, () -> userService.updateCurrentUserNickname("昵称"));
        assertEquals(401, error.getCode());
        verify(userMapper, Mockito.times(1)).updateNickname(Mockito.any(), Mockito.any());
    }

    @Test
    void updateNickname_zeroRowsRejected() {
        LoginUserContext.set(new LoginUserContext.LoginUser(42L, "test"));
        when(userMapper.updateNickname(42L, "昵称")).thenReturn(0);
        ServiceException error = assertThrows(ServiceException.class, () -> userService.updateCurrentUserNickname("昵称"));
        assertEquals(ErrorCodeConstants.USER_NOT_EXISTS.getCode(), error.getCode());
    }

    // ==================== 注册开关 ====================

    @Test
    void registerUser_enabled_succeeds() {
        // 开启：走用户名查询 + insert（模拟 MP 回填自增主键 id）
        when(userMapper.selectOne(Mockito.any(), Mockito.any())).thenReturn(null);
        when(userMapper.insert(Mockito.any(User.class))).thenAnswer(invocation -> {
            User u = invocation.getArgument(0);
            u.setId(100L);
            return 1;
        });

        Long id = userService.registerUser(registerBO());

        assertEquals(100L, id);
        // 确实执行了 insert（只有走完整注册流程才会）
        verify(userMapper).insert(Mockito.any(User.class));
    }

    @Test
    void registerUser_disabled_throwsAndNoQueryOrInsert() {
        // 关闭：首条业务校验直接拒绝，不查询用户名、不写库、不做 BCrypt
        setField(userService, "registerEnabled", false);

        ServiceException e = assertThrows(ServiceException.class, () -> userService.registerUser(registerBO()));

        assertEquals(ErrorCodeConstants.REGISTER_DISABLED.getCode(), e.getCode());
        verify(userMapper, never()).selectOne(Mockito.any(), Mockito.any());
        verify(userMapper, never()).insert(Mockito.any(User.class));
    }

    // ==================== 修改密码 ====================

    @Test
    void changePassword_oldPasswordWrong_throws() {
        LoginUserContext.set(new LoginUserContext.LoginUser(1L, "test"));
        String oldHash = BCrypt.hashpw("old-pass");
        when(userMapper.selectById(1L)).thenReturn(userWithPassword(1L, oldHash));

        ServiceException e = assertThrows(ServiceException.class,
                () -> userService.changePassword(passwordBO("wrong-old", "new-pass", "new-pass")));

        assertEquals(ErrorCodeConstants.USER_OLD_PASSWORD_ERROR.getCode(), e.getCode());
        verify(userMapper, never()).updatePasswordIfUnchanged(Mockito.any(), Mockito.any(), Mockito.any());
        verify(deviceSessionMapper, never()).revokeAllByUserId(Mockito.any());
    }

    @Test
    void changePassword_confirmMismatch_throws() {
        LoginUserContext.set(new LoginUserContext.LoginUser(1L, "test"));
        String oldHash = BCrypt.hashpw("old-pass");
        when(userMapper.selectById(1L)).thenReturn(userWithPassword(1L, oldHash));

        ServiceException e = assertThrows(ServiceException.class,
                () -> userService.changePassword(passwordBO("old-pass", "new-pass", "new-pass-2")));

        assertEquals(ErrorCodeConstants.USER_PASSWORD_CONFIRM_MISMATCH.getCode(), e.getCode());
        verify(userMapper, never()).updatePasswordIfUnchanged(Mockito.any(), Mockito.any(), Mockito.any());
        verify(deviceSessionMapper, never()).revokeAllByUserId(Mockito.any());
    }

    @Test
    void changePassword_newSameAsOld_throws() {
        LoginUserContext.set(new LoginUserContext.LoginUser(1L, "test"));
        String oldHash = BCrypt.hashpw("same-pass");
        when(userMapper.selectById(1L)).thenReturn(userWithPassword(1L, oldHash));

        ServiceException e = assertThrows(ServiceException.class,
                () -> userService.changePassword(passwordBO("same-pass", "same-pass", "same-pass")));

        assertEquals(ErrorCodeConstants.USER_PASSWORD_SAME_AS_OLD.getCode(), e.getCode());
        verify(userMapper, never()).updatePasswordIfUnchanged(Mockito.any(), Mockito.any(), Mockito.any());
        verify(deviceSessionMapper, never()).revokeAllByUserId(Mockito.any());
    }

    @Test
    void changePassword_casConflict_throwsAndDoesNotRevokeSessions() {
        LoginUserContext.set(new LoginUserContext.LoginUser(1L, "test"));
        String oldHash = BCrypt.hashpw("old-pass");
        when(userMapper.selectById(1L)).thenReturn(userWithPassword(1L, oldHash));
        // CAS 影响行数 0：密码已被他人修改 / 账号禁用 / 已删除 → 冲突
        when(userMapper.updatePasswordIfUnchanged(Mockito.eq(1L), Mockito.any(), Mockito.any())).thenReturn(0);

        ServiceException e = assertThrows(ServiceException.class,
                () -> userService.changePassword(passwordBO("old-pass", "new-pass", "new-pass")));

        assertEquals(ErrorCodeConstants.USER_PASSWORD_CONFLICT.getCode(), e.getCode());
        verify(deviceSessionMapper, never()).revokeAllByUserId(Mockito.any());
    }

    @Test
    void changePassword_success_updatesHashAndRevokesAllSessions() {
        LoginUserContext.set(new LoginUserContext.LoginUser(1L, "test"));
        String oldHash = BCrypt.hashpw("old-pass");
        when(userMapper.selectById(1L)).thenReturn(userWithPassword(1L, oldHash));
        when(userMapper.updatePasswordIfUnchanged(Mockito.eq(1L), Mockito.eq(oldHash), Mockito.any())).thenReturn(1);

        userService.changePassword(passwordBO("old-pass", "new-pass", "new-pass"));

        // 以原密码 hash 做 CAS 条件
        verify(userMapper).updatePasswordIfUnchanged(Mockito.eq(1L), Mockito.eq(oldHash), Mockito.any());
        // 成功后撤销该用户全部可信设备会话
        verify(deviceSessionMapper).revokeAllByUserId(1L);
    }

    @Test
    void changePassword_success_newPasswordIsBcryptHashed() {
        LoginUserContext.set(new LoginUserContext.LoginUser(1L, "test"));
        String oldHash = BCrypt.hashpw("old-pass");
        when(userMapper.selectById(1L)).thenReturn(userWithPassword(1L, oldHash));
        when(userMapper.updatePasswordIfUnchanged(Mockito.eq(1L), Mockito.eq(oldHash), Mockito.any())).thenReturn(1);

        userService.changePassword(passwordBO("old-pass", "new-pass", "new-pass"));

        ArgumentCaptor<String> newHashCaptor = ArgumentCaptor.forClass(String.class);
        verify(userMapper).updatePasswordIfUnchanged(Mockito.eq(1L), Mockito.eq(oldHash), newHashCaptor.capture());
        // 新密码必须 BCrypt 加密存储，明文不可比
        assertTrue(BCrypt.checkpw("new-pass", newHashCaptor.getValue()));
        assertFalse("new-pass".equals(newHashCaptor.getValue()));
    }

    // ==================== 登录图形验证码（原子消费 GETDEL） ====================

    @Test
    void login_captchaConsumedAtomically_viaGetAndDelete() {
        // 验证码消费必须走 getAndDelete（GETDEL 原子取出并删除），不允许 GET+DELETE 两步非原子
        when(valueOps.getAndDelete("captcha:u1")).thenReturn("abcd");
        when(userMapper.selectOne(Mockito.any(), Mockito.any())).thenReturn(userWithPassword(1L, BCrypt.hashpw("pass")));
        when(jwtUtils.createToken(Mockito.any(), Mockito.any())).thenReturn("token");

        userService.login(loginBO("test", "pass", "u1", "ABCD"));

        verify(valueOps).getAndDelete("captcha:u1");
        verify(valueOps, never()).get(Mockito.anyString());
        verify(stringRedisTemplate, never()).delete(Mockito.anyString());
    }

    @Test
    void login_sameCaptchaKey_consumedOnlyOnce() {
        // 同一 key 只消费一次：首次 getAndDelete 返回值；第二次返回 null → CAPTCHA_EXPIRED
        when(valueOps.getAndDelete("captcha:u1")).thenReturn("abcd").thenReturn(null);
        when(userMapper.selectOne(Mockito.any(), Mockito.any())).thenReturn(userWithPassword(1L, BCrypt.hashpw("pass")));
        when(jwtUtils.createToken(Mockito.any(), Mockito.any())).thenReturn("token");

        userService.login(loginBO("test", "pass", "u1", "abcd"));
        ServiceException e2 = assertThrows(ServiceException.class,
                () -> userService.login(loginBO("test", "pass", "u1", "abcd")));

        assertEquals(ErrorCodeConstants.CAPTCHA_EXPIRED.getCode(), e2.getCode());
        // 同一 uuid 恰好被 GETDEL 消费两次，但第二次拿到 null（语义=一次性）
        verify(valueOps, Mockito.times(2)).getAndDelete("captcha:u1");
    }

    @Test
    void login_captchaWrongCode_consumedAndRejected() {
        // 验证码错误：GETDEL 原子消费后抛 NOT_MATCH，不可重放
        when(valueOps.getAndDelete("captcha:u1")).thenReturn("abcd");

        ServiceException e = assertThrows(ServiceException.class,
                () -> userService.login(loginBO("test", "pass", "u1", "wrong")));

        assertEquals(ErrorCodeConstants.CAPTCHA_NOT_MATCH.getCode(), e.getCode());
        verify(valueOps).getAndDelete("captcha:u1");
        // 校验失败不查用户、不签发 token
        verify(userMapper, never()).selectOne(Mockito.any(), Mockito.any());
        verify(jwtUtils, never()).createToken(Mockito.any(), Mockito.any());
    }

    @Test
    void login_captchaMissing_requiredError() {
        // uuid/code 缺失：CAPTCHA_REQUIRED，不触碰 Redis
        ServiceException e = assertThrows(ServiceException.class,
                () -> userService.login(loginBO("test", "pass", "", "abcd")));

        assertEquals(ErrorCodeConstants.CAPTCHA_REQUIRED.getCode(), e.getCode());
        verify(valueOps, never()).getAndDelete(Mockito.anyString());
    }

    @Test
    void login_emptyCode_consumesCaptchaThenRejected_andCorrectCodeAlsoFails() {
        // 空码：先原子 GETDEL 消费验证码，再判 code 为空 → CAPTCHA_NOT_MATCH；
        // 消费后同一 uuid 再用正确码也失败（验证码不可重放）
        when(valueOps.getAndDelete("captcha:u1")).thenReturn("abcd").thenReturn(null);

        ServiceException e1 = assertThrows(ServiceException.class,
                () -> userService.login(loginBO("test", "pass", "u1", "  ")));
        assertEquals(ErrorCodeConstants.CAPTCHA_NOT_MATCH.getCode(), e1.getCode());
        verify(valueOps).getAndDelete("captcha:u1");

        // 空码已消费该验证码：后续携带正确码也无法登录（再次 GETDEL 拿到 null → 过期）
        ServiceException e2 = assertThrows(ServiceException.class,
                () -> userService.login(loginBO("test", "pass", "u1", "abcd")));
        assertEquals(ErrorCodeConstants.CAPTCHA_EXPIRED.getCode(), e2.getCode());
        verify(valueOps, Mockito.times(2)).getAndDelete("captcha:u1");
        // 全程不查询用户、不签发 token
        verify(userMapper, never()).selectOne(Mockito.any(), Mockito.any());
        verify(jwtUtils, never()).createToken(Mockito.any(), Mockito.any());
    }

    @Test
    void login_wrongCode_consumesCaptchaThenRejected_correctCodeAlsoFails() {
        // 错误码：先原子 GETDEL 消费验证码，再判不匹配 → CAPTCHA_NOT_MATCH；
        // 消费后同一 uuid 再用正确码也失败（错误码同样消耗一次性验证码）
        when(valueOps.getAndDelete("captcha:u1")).thenReturn("abcd").thenReturn(null);

        ServiceException e1 = assertThrows(ServiceException.class,
                () -> userService.login(loginBO("test", "pass", "u1", "wrong")));
        assertEquals(ErrorCodeConstants.CAPTCHA_NOT_MATCH.getCode(), e1.getCode());

        ServiceException e2 = assertThrows(ServiceException.class,
                () -> userService.login(loginBO("test", "pass", "u1", "abcd")));
        assertEquals(ErrorCodeConstants.CAPTCHA_EXPIRED.getCode(), e2.getCode());
        verify(valueOps, Mockito.times(2)).getAndDelete("captcha:u1");
        verify(userMapper, never()).selectOne(Mockito.any(), Mockito.any());
        verify(jwtUtils, never()).createToken(Mockito.any(), Mockito.any());
    }

    @Test
    void login_nullUuid_requiredError_withoutConsuming() {
        // uuid 空/无效：无法定位 key，直接 CAPTCHA_REQUIRED，不触碰 Redis（不消费任何验证码）
        ServiceException e = assertThrows(ServiceException.class,
                () -> userService.login(loginBO("test", "pass", null, "abcd")));
        assertEquals(ErrorCodeConstants.CAPTCHA_REQUIRED.getCode(), e.getCode());
        verify(valueOps, never()).getAndDelete(Mockito.anyString());
    }

    @Test
    void sessionRevokeDelegatesPreservePurposeAndProofOnlyValidation() {
        when(loginSessionService.hasRevokeTarget("cookie")).thenReturn(true);

        userService.lockSession("cookie", "lock-proof");
        userService.revokeSession("cookie", "logout-proof", "logout");
        userService.validateSessionRevokeProof("cookie", "p", "lock");
        userService.validateSessionRevokeProof("p", "logout");

        verify(loginSessionService).revokeByProof("cookie", "lock-proof", "lock");
        verify(loginSessionService).revokeByProof("cookie", "logout-proof", "logout");
        verify(loginSessionService).validateRevokeProof("cookie", "p", "lock");
        verify(loginSessionService).validateRevokeProof("p", "logout");
        assertTrue(userService.hasSessionRevokeTarget("cookie"));
    }

    @Test
    void login_withPreviousCookie_retiresOldSessionAndReturnsOnlyBoundProofs() {
        setField(userService, "captchaEnabled", false);
        when(userMapper.selectOne(Mockito.any(), Mockito.any())).thenReturn(userWithPassword(1L, BCrypt.hashpw("pass")));
        com.bitledger.service.LoginSessionService.IssuedSession issued =
                new com.bitledger.service.LoginSessionService.IssuedSession();
        issued.setSid("new-sid");
        issued.setCookieSecret("new-secret");
        issued.setExpiresAtEpochMillis(System.currentTimeMillis() + 3_600_000L);
        when(loginSessionService.isEnabled()).thenReturn(true);
        when(loginSessionService.create(Mockito.eq(1L), Mockito.any(), Mockito.any())).thenReturn(issued);
        when(loginSessionService.issueRevokeProof("old-cookie", "lock")).thenReturn("old-lock");
        when(loginSessionService.issueRevokeProof("old-cookie", "logout")).thenReturn("old-logout");
        when(loginSessionService.issueRevokeProof("new-secret", "lock")).thenReturn("new-lock");
        when(loginSessionService.issueRevokeProof("new-secret", "logout")).thenReturn("new-logout");
        when(jwtUtils.createToken(Mockito.any(), Mockito.any(), Mockito.any())).thenReturn("token");

        com.bitledger.pojo.bo.UserLoginBO bo = loginBO("test", "pass", null, null);
        bo.setRecoverySupported(true);
        com.bitledger.pojo.vo.LoginRespVO result = userService.login(bo, true, "old-cookie");

        verify(loginSessionService).lockByCookie("old-cookie");
        assertEquals("new-lock", result.getLockRevokeProof());
        assertEquals("new-logout", result.getLogoutRevokeProof());
        assertEquals("new-secret", result.getSessionCookieSecret());
        assertTrue(result.isRecoveryEnabled());
    }

    private User userWithPassword(long id, String password) {
        User u = new User();
        u.setId(id);
        u.setStatus(0);
        u.setPassword(password);
        return u;
    }
}
