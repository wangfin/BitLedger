package com.bitledger.service;

import com.bitledger.pojo.bo.UserChangePasswordBO;
import com.bitledger.pojo.bo.UserLoginBO;
import com.bitledger.pojo.bo.UserRegisterBO;
import com.bitledger.pojo.vo.LoginRespVO;
import com.bitledger.pojo.vo.RecordOverviewVO;
import com.bitledger.pojo.vo.UserVO;

/**
 * 系统用户 Service
 */
public interface UserService {

    /**
     * 注册用户
     *
     * @param bo 注册入参（用户名、密码、昵称）
     * @return 新用户的编号
     */
    Long registerUser(UserRegisterBO bo);

    /**
     * 登录（成功签发 token）
     * <p>兼容旧调用：不创建普通登录会话、不下发恢复 Cookie（等价 trustedBrowserSource=false）。
     *
     * @param bo 登录入参（用户名、密码）
     * @return 登录结果（token + 用户信息；启用普通会话时内部携带恢复 Cookie 材料，不序列化给前端）
     */
    LoginRespVO login(UserLoginBO bo);

    /**
     * 登录（成功签发 token；按来源可信度决定是否创建普通登录会话）
     * <p>仅当 {@code trustedBrowserSource=true} 且普通会话功能启用时创建服务端会话并签发带 sid 的 JWT；
     * 否则走旧无状态分支（不创建 Redis 记录、不产生孤立 sid）。
     *
     * @param bo                    登录入参（用户名、密码）
     * @param trustedBrowserSource  是否为可信浏览器来源（精确 Origin / Fetch Metadata 校验通过）
     * @return 登录结果（token + 用户信息；启用普通会话时内部携带恢复 Cookie 材料，不序列化给前端）
     */
    LoginRespVO login(UserLoginBO bo, boolean trustedBrowserSource);

    /** 密码认证后定向退役本请求携带的旧普通会话 Cookie。 */
    LoginRespVO login(UserLoginBO bo, boolean trustedBrowserSource, String previousSessionCookie);

    /**
     * 密码登录（带客户端 IP，用于失败限流与认证审计）
     * <p>行为与三参数重载一致；额外按「账号 + IP」双维度检查失败次数，达到阈值时拒绝登录。
     *
     * @param bo                    登录入参（用户名、密码）
     * @param trustedBrowserSource  是否为可信浏览器来源（精确 Origin / Fetch Metadata 校验通过）
     * @param previousSessionCookie 本请求携带的旧普通会话 Cookie 明文（可为 null）
     * @param clientIp              客户端 IP（可为 null，限流跳过 IP 维度；不写入响应）
     * @return 登录结果（token + 用户信息）
     */
    LoginRespVO login(UserLoginBO bo, boolean trustedBrowserSource, String previousSessionCookie, String clientIp);

    /**
     * 使用恢复 Cookie 恢复普通登录会话（换新内存 JWT + 用户信息）
     * <p>会话无效/过期/锁定/改密/禁用时返回 null（调用方按 401 语义处理）；
     * 会话存储不可用时抛受控错误（可重试，不算 401）。
     *
     * @param cookieSecret 恢复 Cookie 明文 secret（可为 null）
     * @return 登录结果；无效返回 null
     */
    LoginRespVO restoreSession(String cookieSecret);

    /**
     * 锁定当前浏览器普通登录会话（不撤销可信设备会话；幂等）
     *
     * @param cookieSecret 恢复 Cookie 明文 secret（可为 null）
     */
    void lockSession(String cookieSecret);

    /** 使用 proof 撤销 proof 绑定的原普通会话。 */
    void lockSession(String cookieSecret, String revokeProof);

    /** 使用指定用途 proof 撤销原普通会话。 */
    void revokeSession(String cookieSecret, String revokeProof, String purpose);

    /** 只验证普通会话撤销 proof。 */
    void validateSessionRevokeProof(String cookieSecret, String revokeProof, String purpose);
    void validateSessionRevokeProof(String revokeProof, String purpose);
    boolean hasSessionRevokeTarget(String cookieSecret);

    /**
     * 按用户编号获得用户信息
     *
     * @param id 用户编号
     * @return 用户信息（不含密码），不存在时返回 null
     */
    UserVO getUserById(Long id);

    /**
     * 校验用户是否有效：存在且未删除、且状态为启用（status=0）
     * <p>供认证拦截器对已签发 token 做二次复核：禁用/不存在返回 false
     *
     * @param id 用户编号
     * @return true 表示存在且启用；不存在或已禁用返回 false
     */
    boolean isUserEnabled(Long id);

    /**
     * 获得当前登录用户的记账概览（账单总条数 + 坚持记账天数）
     *
     * @return 记账概览
     */
    RecordOverviewVO getRecordOverview();

    /**
     * 更新当前登录用户的主题（A/B/C/D/E）
     *
     * @param theme 主题值
     */
    void updateCurrentUserTheme(String theme);

    /**
     * 更新当前登录用户昵称；首尾空白会去除，昵称长度须为 1 至 32 个字符。
     *
     * @param nickname 新昵称
     */
    void updateCurrentUserNickname(String nickname);

    /**
     * 修改当前登录用户的密码（校验旧密码 → 校验确认/新旧 → BCrypt CAS 更新 → 撤销该用户全部可信设备会话）
     * <p>旧密码校验失败 / 确认不一致 / 新密码与旧密码相同 / 并发冲突（他人已改）时抛对应业务异常；
     * CAS 成功后在同一事务内撤销会话，密码变更后旧 token 保留（无状态 JWT，最长残余至过期），
     * 但已信任设备会话全部失效需重新登录。
     *
     * @param bo 修改密码入参（旧密码、新密码、确认密码）
     */
    void changePassword(UserChangePasswordBO bo);

}
