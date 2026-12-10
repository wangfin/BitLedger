package com.bitledger.service;

import com.bitledger.pojo.bo.McpTokenBO;
import com.bitledger.pojo.vo.McpTokenCreateVO;
import com.bitledger.pojo.vo.McpTokenVO;

import java.util.List;

/**
 * MCP 只读授权 Token Service
 * <p>管理授权元数据（创建/列表/撤销）走登录态 REST，不属于 Agent 财务写工具；
 * 普通 REST（JWT）不接受 MCP Token，MCP Token 也无法通过 JWT 拦截器校验。
 */
public interface McpTokenService {

    /**
     * 创建 MCP 只读授权：生成高熵 Token（明文仅本次返回一次，服务端只存 SHA-256 摘要），
     * 绑定明确账本（逐一校验归属当前用户），指定作用域与过期时间，不自动授权未来账本。
     *
     * @param bo 创建入参（名称/账本/作用域/过期天数）
     * @return 创建结果（含一次性 Token 明文）
     */
    McpTokenCreateVO createToken(McpTokenBO bo);

    /**
     * 获得当前登录用户全部 MCP 授权列表（不含 Token 明文，仅摘要前缀）
     *
     * @return 授权列表，按创建时间倒序
     */
    List<McpTokenVO> listTokens();

    /**
     * 撤销当前登录用户的 MCP 授权（CAS：仅启用且属于本人的授权可撤销）
     *
     * @param id 授权编号
     */
    void revokeToken(Long id);

    /**
     * 校验 MCP Token 是否有效：Token 存在、未撤销、未过期、账号存在且启用。
     * <p>返回已验证身份 + 授权边界（账本集合/作用域）+ 授权记录编号，供执行线程建立 LoginUserContext 与工具授权检查。
     *
     * @param token MCP Token 明文
     * @return 校验结果；Token 无效/已撤销/过期/账号禁用时返回 null
     */
    McpAuthResult validateToken(String token);

    /**
     * 按授权记录编号复核 Token 是否仍有效（未撤销、未过期、账号存在且启用）。
     * <p>供工具每次执行入口与结果出站前复核：撤销/过期/账号禁用后，新调用立即被拒，已算结果不再出站。
     *
     * @param tokenId 授权记录编号（system_mcp_token.id）
     * @return 复核结果；已撤销/过期/账号禁用时返回 null
     */
    McpAuthResult revalidateToken(Long tokenId);

    /**
     * 在调用方现有事务内锁定授权行并复核（未撤销/未过期/账号启用/作用域与账本可解析）。
     * <p>仅供金融写准入使用：撤销 UPDATE 会等待该行锁，从而形成「撤销先完成→不得准入 / 已准入→撤销等待」的线性边界。
     * <p>必须已存在外层事务（{@code MANDATORY}），否则直接失败，避免读快照后信任旧 {@link McpAuthResult}。
     *
     * @param tokenId 授权记录编号
     * @return 复核结果；无效/已撤销/已过期/账号禁用时返回 null
     */
    McpAuthResult lockAndValidateToken(Long tokenId);

}
