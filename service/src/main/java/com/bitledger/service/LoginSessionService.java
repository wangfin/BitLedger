package com.bitledger.service;

import com.bitledger.pojo.vo.UserVO;
import lombok.Data;

/**
 * 普通登录会话（网页恢复 Cookie）Service
 * <p>设计要点：
 * <ul>
 *   <li>Redis 仅存储会话记录的 SHA-256 索引与记录本体；Cookie 明文 secret 仅在下发/创建时短暂存在于内存，绝不落库/落日志。</li>
 *   <li>记录内绑定 userId、绝对到期时间、最近有效活动时间、密码版本指纹（域分离 HMAC，不存 BCrypt 原文/用户密码）。</li>
 *   <li>有效期固定不滑动（绝对 TTL 不续期）；每次有效认证请求仅更新「最近有效活动时间」并做绝对+空闲校验（Redis Lua 原子完成）。</li>
 *   <li>锁定/过期/改密/禁用后不重建记录，校验一律 fail-closed；Redis 不可用返回受控错误，不泄漏底层异常。</li>
 * </ul>
 */
public interface LoginSessionService {

    /**
     * 普通登录会话功能是否启用（关闭时不创建、不恢复）
     *
     * @return true 表示启用
     */
    boolean isEnabled();

    /**
     * 创建普通登录会话（在密码/设备认证通过后调用）
     * <p>密码版本指纹绑定「认证当时通过校验的 BCrypt 哈希」，不重新从 DB 取值。
     *
     * @param userId       用户编号
     * @param username     用户名
     * @param passwordHash 认证通过时的 BCrypt 密码哈希（仅用于派生指纹，不外存）
     * @return 会话签发结果（含 sid 与明文 Cookie secret）；功能关闭时返回 null
     */
    IssuedSession create(Long userId, String username, String passwordHash);

    /**
     * 校验带 sid 的访问令牌对应的会话是否仍有效，并在通过后原子更新「最近有效活动时间」
     * <p>校验：记录存在 + 未超绝对期限 + 未超空闲 + 账号仍启用 + 密码版本指纹一致；
     * 任一失败返回 null（不重建记录、不续 TTL）；Redis 不可用抛受控错误。
     *
     * @param sid 会话编号（JWT 载荷）
     * @return 会话主体；无效返回 null
     */
    SessionPrincipal validateAndTouch(String sid);

    /**
     * 按恢复 Cookie 明文 secret 恢复会话：索引 → sid → 校验 + 更新活动时间
     * <p>不轮换 Cookie（稳定 secret，避免多标签页竞争误杀）。
     *
     * @param cookieSecret 恢复 Cookie 明文 secret（可为 null）
     * @return 会话主体；缺失/无效返回 null；Redis 不可用抛受控错误
     */
    SessionPrincipal restoreByCookie(String cookieSecret);

    /**
     * 锁定（撤销）当前浏览器普通会话：删除记录与索引；不撤销可信设备会话
     *
     * @param cookieSecret 恢复 Cookie 明文 secret（可为 null，幂等）
     */
    void lockByCookie(String cookieSecret);

    /**
     * 对指定用途签发绑定当前 Cookie 所指普通会话的撤销 proof。
     * @param cookieSecret 当前 HttpOnly Cookie 明文
     * @param purpose lock 或 logout
     * @return 有界期签名 proof；不存在目标时返回 null
     */
    String issueRevokeProof(String cookieSecret, String purpose);

    /**
     * 验证 proof 并只撤销其绑定的原普通会话；目标已变化时幂等 no-op。
     * @param cookieSecret 当前 HttpOnly Cookie 明文
     * @param proof 撤销 proof
     * @param purpose lock 或 logout
     */
    void revokeByProof(String cookieSecret, String proof, String purpose);

    /**
     * 只验证指定普通会话 proof，不产生撤销副作用。
     * @param cookieSecret 当前 HttpOnly Cookie 明文
     * @param proof 撤销 proof
     * @param purpose lock 或 logout
     */
    void validateRevokeProof(String cookieSecret, String proof, String purpose);

    void validateRevokeProof(String proof, String purpose);

    boolean hasRevokeTarget(String cookieSecret);

    /**
     * 为指定设备快照签发用途绑定的撤销 proof。
     * @param userId 所属用户
     * @param deviceId 设备会话编号
     * @param secretHash 当前 Cookie 派生哈希（只用于 HMAC 派生，不写入 proof）
     * @param purpose 撤销用途
     * @return 有界期签名 proof
     */
    String issueDeviceRevokeProof(Long userId, Long deviceId, String secretHash, String purpose, long expiresAtEpochMillis);

    /**
     * 验证设备撤销 proof 是否仍绑定当前设备版本与 Cookie 派生哈希。
     * @param userId 当前设备所属用户
     * @param deviceId 设备会话编号
     * @param secretHash 当前 Cookie 派生哈希
     * @param proof 撤销 proof
     * @param purpose 撤销用途
     * @return true 表示目标版本匹配；合法旧 proof 指向不同版本时返回 false
     */
    boolean verifyDeviceRevokeProof(Long userId, Long deviceId, String secretHash, String proof, String purpose);
    void validateDeviceRevokeProof(String proof, String purpose);

    /**
     * 会话创建结果（内部，不生成公共 schema）
     */
    @Data
    class IssuedSession {
        /** 会话编号（非秘密，可置于 JWT 载荷） */
        private String sid;
        /** 恢复 Cookie 明文 secret（>=256bit，仅本次下发） */
        private String cookieSecret;
        /** 会话绝对到期时间（epoch 毫秒） */
        private long expiresAtEpochMillis;
    }

    /**
     * 会话主体（内部）
     */
    @Data
    class SessionPrincipal {
        /** 用户编号 */
        private Long userId;
        /** 用户名 */
        private String username;
        /** 会话编号 */
        private String sid;
        /** 用户信息（供恢复接口直接返回，免二次查询） */
        private UserVO user;
    }

}
