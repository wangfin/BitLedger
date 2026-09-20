package com.bitledger.service;

import com.bitledger.pojo.vo.TokenMonitorSnapshotVO;

/**
 * Token Monitor（上游额度/用量监控）Service
 * <p>仅服务端访问上游，浏览器只需携带 BitLedger JWT；授权采用 BitLedger 用户白名单
 * （allowlist）精确匹配，上游认证（Basic Auth）凭据只存在于服务端配置/环境变量。
 */
public interface TokenMonitorService {

    /**
     * 判断当前登录用户是否有权访问 Token Monitor
     * <p>功能未启用（enabled=false）时返回 false（fail-closed）；白名单为空/未匹配同样返回 false。
     * 上游配置是否完整由 {@link #getSnapshot()} 在读取时校验，本方法只做启用 + 白名单判断。
     *
     * @param username 当前登录用户名（来自 LoginUserContext，未登录传 null）
     * @return 有权返回 true，否则 false
     */
    boolean hasAccess(String username);

    /**
     * 读取上游 Token Monitor 统计快照（按页面需要裁剪字段后返回）
     * <p>功能未启用/未配置、当前用户不在白名单、上游不可用或响应非法时抛业务异常；
     * 授权校验在上游请求发出前执行。
     *
     * @return Token Monitor 快照出参
     */
    TokenMonitorSnapshotVO getSnapshot();

}
