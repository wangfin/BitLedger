package com.bitledger.service.impl;

import cn.hutool.core.util.HexUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.crypto.digest.DigestUtil;
import cn.hutool.json.JSONUtil;
import com.bitledger.config.McpProperties;
import com.bitledger.config.McpWriteProperties;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.mapper.McpTokenMapper;
import com.bitledger.mapper.LambdaQueryWrapperX;
import com.bitledger.pojo.McpToken;
import com.bitledger.pojo.bo.McpTokenBO;
import com.bitledger.pojo.vo.McpTokenCreateVO;
import com.bitledger.pojo.vo.McpTokenVO;
import com.bitledger.pojo.vo.UserVO;
import com.bitledger.service.LedgerService;
import com.bitledger.service.LoginUserContext;
import com.bitledger.service.McpAuthResult;
import com.bitledger.service.McpTokenService;
import com.bitledger.service.UserService;
import com.bitledger.utils.ServiceExceptionUtil;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * MCP 授权 Token Service 实现（两档签发：只读 / 读写 + 备注出站勾选；旧 9 种 scope 仅保留既有 Token 执行兼容）
 */
@Service
@Slf4j
public class McpTokenServiceImpl implements McpTokenService {

    /**
     * Token 明文前缀（便于识别，如 bmcp_）
     */
    private static final String TOKEN_PREFIX = "bmcp_";

    /**
     * Token 随机部分字符数（40 个十六进制字符 = 160 位熵，高熵不可枚举）
     */
    private static final int TOKEN_RANDOM_CHARS = 40;

    /**
     * 列表展示用的明文前缀长度（含 bmcp_ 前缀，共 12 个字符，不泄露完整 Token）
     */
    private static final int PREFIX_LENGTH = 12;

    @Resource
    private McpTokenMapper mcpTokenMapper;

    @Resource
    private LedgerService ledgerService;

    @Resource
    private UserService userService;

    @Resource
    private McpProperties mcpProperties;

    @Resource
    private McpWriteProperties mcpWriteProperties;

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public McpTokenCreateVO createToken(McpTokenBO bo) {
        // 功能开关：未启用时拒绝创建（避免生成无法使用的授权）
        if (!mcpProperties.isEnabled()) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_NOT_ENABLED);
        }
        // 两档签发（2026-11-26 精简）：只接受 scope=read|write + 显式布尔 includeRemark。
        // 旧 9 种 scope 停止新签（既有 Token 仍按各自执行谓词可用）；缺 includeRemark 一律拒绝，
        // 让缓存旧前端（只传 read）失败关闭，而不是静默签发。
        String scope = bo.getScope() == null ? "" : bo.getScope().trim();
        boolean readTier = McpAuthResult.SCOPE_READ.equals(scope);
        boolean writeTier = McpAuthResult.SCOPE_WRITE.equals(scope);
        if (!readTier && !writeTier) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_SCOPE_INVALID);
        }
        if (bo.getIncludeRemark() == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_INCLUDE_REMARK_REQUIRED);
        }
        boolean includeRemark = Boolean.TRUE.equals(bo.getIncludeRemark());
        if (writeTier) {
            // 读写档签发门禁：总闸 + 显式风险同意（有效期沿用既有 expiresDays 机制）
            if (!mcpWriteProperties.isEnabled()) {
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_WRITE_DISABLED);
            }
            if (!Boolean.TRUE.equals(bo.getRiskConsent())) {
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_SCOPE_CONSENT_REQUIRED);
            }
        }
        // 持久化内部编码（旧 read 与新 read 必须可区分：新 read 多 3 个草稿只读工具权限）
        String storedScope;
        if (readTier) {
            storedScope = includeRemark ? McpAuthResult.SCOPE_READ_V2_REMARK : McpAuthResult.SCOPE_READ_V2;
        } else {
            storedScope = includeRemark ? McpAuthResult.SCOPE_WRITE_REMARK : McpAuthResult.SCOPE_WRITE;
        }
        Long userId = LoginUserContext.getUserId();
        String username = LoginUserContext.getUsername();
        // 账本去重后逐一校验归属当前用户（授权不自动扩展未来账本）
        Set<Long> ledgerIds = new LinkedHashSet<>();
        for (Long ledgerId : bo.getLedgerIds()) {
            if (ledgerId == null) {
                continue;
            }
            ledgerService.validateLedgerOwner(ledgerId);
            ledgerIds.add(ledgerId);
        }
        if (ledgerIds.isEmpty()) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_LEDGER_FORBIDDEN);
        }
        // 生成高熵 Token：bmcp_ + 40 位十六进制（160 位熵），明文仅本次返回
        SecureRandom secureRandom = new SecureRandom();
        byte[] randomBytes = new byte[TOKEN_RANDOM_CHARS / 2];
        secureRandom.nextBytes(randomBytes);
        String token = TOKEN_PREFIX + HexUtil.encodeHexStr(randomBytes);
        // 服务端只存 SHA-256 摘要与展示前缀，明文不落库、不打日志
        String tokenHash = DigestUtil.sha256Hex(token);
        String tokenPrefix = token.substring(0, Math.min(PREFIX_LENGTH, token.length()));
        // 过期时间（expiresDays 必填 1~3650）
        LocalDateTime expiresTime = LocalDateTime.now().plusDays(bo.getExpiresDays());
        // 落库
        McpToken mcpToken = new McpToken();
        mcpToken.setUserId(userId);
        mcpToken.setName(bo.getName() == null ? "" : bo.getName().trim());
        mcpToken.setTokenHash(tokenHash);
        mcpToken.setTokenPrefix(tokenPrefix);
        mcpToken.setLedgerIds(JSONUtil.toJsonStr(new ArrayList<>(ledgerIds)));
        mcpToken.setScope(storedScope);
        mcpToken.setExpiresTime(expiresTime);
        mcpToken.setStatus(0);
        mcpTokenMapper.insert(mcpToken);
        // 组装创建结果（Token 明文仅此处返回一次）
        McpTokenCreateVO vo = new McpTokenCreateVO();
        vo.setId(mcpToken.getId());
        vo.setName(mcpToken.getName());
        vo.setToken(token);
        vo.setTokenPrefix(tokenPrefix);
        vo.setLedgerIds(new ArrayList<>(ledgerIds));
        vo.setScope(scope);
        vo.setIncludeRemark(includeRemark);
        vo.setExpiresTime(expiresTime);
        log.info("[mcpToken] create userId={} nameLen={} ledgerCount={} scope={} includeRemark={}", userId,
                StrUtil.utf8Str(mcpToken.getName()).length(), ledgerIds.size(), scope, includeRemark);
        return vo;
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public List<McpTokenVO> listTokens() {
        Long userId = LoginUserContext.getUserId();
        List<McpToken> tokens = mcpTokenMapper.selectList(new LambdaQueryWrapperX<McpToken>()
                .eq(McpToken::getUserId, userId)
                .orderByDesc(McpToken::getId));
        List<McpTokenVO> result = new ArrayList<>(tokens.size());
        for (McpToken t : tokens) {
            result.add(toVO(t));
        }
        return result;
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public void revokeToken(Long id) {
        Long userId = LoginUserContext.getUserId();
        int rows = mcpTokenMapper.revokeById(id, userId);
        if (rows == 0) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_TOKEN_NOT_EXISTS);
        }
        log.info("[mcpToken] revoke userId={} tokenId={}", userId, id);
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public McpAuthResult validateToken(String token) {
        if (StrUtil.isBlank(token)) {
            return null;
        }
        String tokenHash = DigestUtil.sha256Hex(token);
        McpToken mcpToken = mcpTokenMapper.selectOne(new LambdaQueryWrapperX<McpToken>()
                .eq(McpToken::getTokenHash, tokenHash));
        // 最近使用时间：尽力更新（不因统计失败影响鉴权）
        if (mcpToken != null) {
            try {
                mcpTokenMapper.updateLastUsedTime(mcpToken.getId());
            } catch (Exception e) {
                log.warn("[mcpToken] update lastUsedTime fail, tokenId={}", mcpToken.getId());
            }
        }
        return toAuthResult(mcpToken);
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public McpAuthResult revalidateToken(Long tokenId) {
        if (tokenId == null) {
            return null;
        }
        McpToken mcpToken = mcpTokenMapper.selectById(tokenId);
        return toAuthResult(mcpToken);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public McpAuthResult lockAndValidateToken(Long tokenId) {
        if (tokenId == null) {
            return null;
        }
        // 行锁 + 全量复核（状态/过期/账号/账本解析）；必须在调用方事务内，禁止仅信任旧 AuthResult 快照
        McpToken mcpToken = mcpTokenMapper.selectByIdForUpdate(tokenId);
        return toAuthResult(mcpToken);
    }

    /**
     * 校验 Token 记录有效性并组装授权结果：不存在 / 已撤销(status!=0) / 已过期 / 账号禁用 均返回 null。
     * <p>账号禁用统一走 {@code UserService.isUserEnabled} 复核（存在且未删除、status=0）。
     */
    private McpAuthResult toAuthResult(McpToken mcpToken) {
        if (mcpToken == null || mcpToken.getStatus() == null || mcpToken.getStatus() != 0) {
            return null;
        }
        if (mcpToken.getExpiresTime() != null && !mcpToken.getExpiresTime().isAfter(LocalDateTime.now())) {
            return null;
        }
        // 每次校验账号存在且启用（禁用/不存在统一拒绝）
        Long userId = mcpToken.getUserId();
        if (userId == null || !userService.isUserEnabled(userId)) {
            return null;
        }
        // 用户名用于建立执行线程 LoginUserContext
        String username = null;
        UserVO userVO = userService.getUserById(userId);
        if (userVO != null) {
            username = userVO.getUsername();
        }
        // 解析授权账本
        Set<Long> ledgerIds = new LinkedHashSet<>();
        try {
            if (StrUtil.isNotBlank(mcpToken.getLedgerIds())) {
                List<Long> ids = JSONUtil.toList(mcpToken.getLedgerIds(), Long.class);
                if (ids != null) {
                    ledgerIds.addAll(ids);
                }
            }
        } catch (Exception e) {
            // 授权账本数据损坏按无效处理（fail-closed）
            log.warn("[mcpToken] validate ledgerIds parse fail, tokenId={}", mcpToken.getId());
            return null;
        }
        return new McpAuthResult(mcpToken.getId(), userId, username, ledgerIds, mcpToken.getScope());
    }

    /**
     * 实体转列表 VO（不含 Token 明文；账本 JSON 数组解析为 List）
     */
    private McpTokenVO toVO(McpToken t) {
        McpTokenVO vo = new McpTokenVO();
        vo.setId(t.getId());
        vo.setName(t.getName());
        vo.setTokenPrefix(t.getTokenPrefix());
        List<Long> ledgerIds = new ArrayList<>();
        try {
            if (StrUtil.isNotBlank(t.getLedgerIds())) {
                List<Long> ids = JSONUtil.toList(t.getLedgerIds(), Long.class);
                if (ids != null) {
                    ledgerIds.addAll(ids);
                }
            }
        } catch (Exception ignored) {
            // 解析失败按空列表处理，不阻断列表展示
        }
        vo.setLedgerIds(ledgerIds);
        // 两档内部编码映射回 read/write + 备注勾选；旧 Token 原值回显（便于前端区分能力）
        String storedScope = t.getScope();
        if (McpAuthResult.SCOPE_READ_V2.equals(storedScope) || McpAuthResult.SCOPE_READ_V2_REMARK.equals(storedScope)) {
            vo.setScope(McpAuthResult.SCOPE_READ);
            vo.setIncludeRemark(McpAuthResult.SCOPE_READ_V2_REMARK.equals(storedScope));
        } else if (McpAuthResult.SCOPE_WRITE.equals(storedScope)
                || McpAuthResult.SCOPE_WRITE_REMARK.equals(storedScope)) {
            vo.setScope(McpAuthResult.SCOPE_WRITE);
            vo.setIncludeRemark(McpAuthResult.SCOPE_WRITE_REMARK.equals(storedScope));
        } else {
            vo.setScope(storedScope);
            vo.setIncludeRemark(null);
        }
        vo.setExpiresTime(t.getExpiresTime());
        vo.setStatus(t.getStatus());
        vo.setRevokedTime(t.getRevokedTime());
        vo.setLastUsedTime(t.getLastUsedTime());
        vo.setCreateTime(t.getCreateTime());
        return vo;
    }

}
