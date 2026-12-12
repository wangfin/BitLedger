package com.bitledger.service;

/**
 * 密码登录失败限流 Service
 * <p>按「账号 + 客户端 IP」双维度在 Redis 记录失败次数；窗口内任维度达到阈值即拒绝登录。
 * <p>Redis 不可用时 fail-open：登录是核心链路，缓存故障不应锁死全站登录；仅记录 warn，
 * 不改变本次登录的业务结果，也不吞掉登录本身的业务异常。
 */
public interface LoginRateLimitService {

    /**
     * 登录前检查是否已被限流
     *
     * @param username 登录用户名（用于账号维度计数）
     * @param clientIp 客户端 IP（用于 IP 维度计数；为空时跳过 IP 维度）
     * @throws com.bitledger.utils.ServiceException 窗口内失败次数达到阈值时抛出限流业务异常
     */
    void checkAllowed(String username, String clientIp);

    /**
     * 记录一次密码登录失败（账号维度与 IP 维度各累加一次）
     *
     * @param username 登录用户名
     * @param clientIp 客户端 IP（为空时只累加账号维度）
     */
    void recordFailure(String username, String clientIp);

    /**
     * 登录成功后清除账号维度失败计数（IP 维度保留，避免同一 IP 的其它账号失败被成功登录掩盖）
     *
     * @param username 登录用户名
     */
    void clearAccountFailures(String username);

}
