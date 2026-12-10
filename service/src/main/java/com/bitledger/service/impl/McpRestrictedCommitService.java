package com.bitledger.service.impl;

import com.bitledger.config.BillBatchProperties;
import com.bitledger.config.McpRestrictedCommitProperties;
import com.bitledger.config.McpWriteProperties;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.pojo.vo.BillBatchApplyVO;
import com.bitledger.service.BillBatchService;
import com.bitledger.service.LoginUserContext;
import com.bitledger.service.McpAuthResult;
import com.bitledger.service.McpTokenService;
import com.bitledger.service.RestrictedBillCommitManifest;
import com.bitledger.utils.ServiceException;
import com.bitledger.utils.ServiceExceptionUtil;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StreamUtils;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Objects;

/**
 * 受限补录 MCP 准入服务（默认关闭、服务端固定清单、单账本、指定 Token、短期）。
 * <p>客户端只提交 operation 与清单摘要；金额、方向、发生时间、来源指纹、分类/钱包与逐行选集全部来自
 * 服务端清单和旧草稿行。准入顺序：专用开关 → Token 行锁 + write scope → 清单绑定 Token/账本/有效期
 * → {@link BillBatchService#commitRestricted} 的逐行证据与原子写账 → 再复核 Token。
 */
@Service
@Slf4j
public class McpRestrictedCommitService {

    @Resource
    private McpTokenService mcpTokenService;

    @Resource
    private BillBatchService billBatchService;

    @Resource
    private BillBatchProperties billBatchProperties;

    @Resource
    private McpWriteProperties mcpWriteProperties;

    @Resource
    private McpRestrictedCommitProperties restrictedCommitProperties;

    @Resource
    private ResourceLoader resourceLoader;

    /**
     * 执行一次已批准清单提交；同清单同 requestKey 重放返回原回执，不再写账。
     */
    @Transactional(propagation = Propagation.REQUIRED)
    public BillBatchApplyVO submit(Long tokenId, String manifestSha256) {
        ensureEnabled();
        RestrictedBillCommitManifest.Manifest manifest = loadManifest(manifestSha256);
        McpAuthResult auth = mcpTokenService.lockAndValidateToken(tokenId);
        if (auth == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_TOKEN_INVALID);
        }
        requireBinding(auth, manifest);
        LoginUserContext.LoginUser previous = LoginUserContext.get();
        LoginUserContext.set(new LoginUserContext.LoginUser(auth.getUserId(), auth.getUsername()));
        try {
            BillBatchApplyVO result = billBatchService.commitRestricted(manifest);
            McpAuthResult fresh = mcpTokenService.lockAndValidateToken(tokenId);
            if (fresh == null || !fresh.isTwoTierWriteScope()
                    || !Objects.equals(fresh.getTokenId(), manifest.tokenId)
                    || !Objects.equals(fresh.getUserId(), auth.getUserId())
                    || !fresh.isLedgerAuthorized(manifest.ledgerId)) {
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_APPLY_RESULT_UNKNOWN);
            }
            log.info("[restrictedCommit] ledgerId={} rows={} submitted={}",
                    manifest.ledgerId, manifest.entries.size(), result.getSubmittedCount());
            return result;
        } catch (ServiceException e) {
            throw e;
        } catch (RuntimeException e) {
            // 准入后非业务异常：可能已写账，必须按结果不确定返回，禁止声称未入账
            log.error("[restrictedCommit] admitted submit failed, ledgerId={}", manifest.ledgerId, e);
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_APPLY_RESULT_UNKNOWN);
        } finally {
            restore(previous);
        }
    }

    /**
     * 读取同一清单固定 requestKey 的稳定回执；撤销/过期/跨账本不再返回内容。
     */
    @Transactional(propagation = Propagation.SUPPORTS)
    public BillBatchApplyVO receipt(Long tokenId, String manifestSha256) {
        ensureEnabled();
        RestrictedBillCommitManifest.Manifest manifest = loadManifest(manifestSha256);
        McpAuthResult auth = mcpTokenService.revalidateToken(tokenId);
        if (auth == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_TOKEN_INVALID);
        }
        requireBinding(auth, manifest);
        LoginUserContext.LoginUser previous = LoginUserContext.get();
        LoginUserContext.set(new LoginUserContext.LoginUser(auth.getUserId(), auth.getUsername()));
        try {
            BillBatchApplyVO result = billBatchService.getRestrictedReceipt(
                    manifest.ledgerId, manifest.requestKey, manifest.sha256);
            if (mcpTokenService.revalidateToken(tokenId) == null) {
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_TOKEN_INVALID);
            }
            return result;
        } catch (ServiceException e) {
            throw e;
        } catch (RuntimeException e) {
            log.error("[restrictedCommit] receipt read failed, ledgerId={}", manifest.ledgerId, e);
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_RESTRICTED_COMMIT_REJECTED);
        } finally {
            restore(previous);
        }
    }

    private void ensureEnabled() {
        if (!restrictedCommitProperties.isEnabled() || !mcpWriteProperties.isEnabled()
                || !billBatchProperties.isEnabled()
                || restrictedCommitProperties.getManifestFile() == null
                || restrictedCommitProperties.getManifestFile().trim().isEmpty()
                || restrictedCommitProperties.getManifestSha256() == null
                || restrictedCommitProperties.getManifestSha256().trim().isEmpty()) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_RESTRICTED_COMMIT_DISABLED);
        }
    }

    private void requireBinding(McpAuthResult auth, RestrictedBillCommitManifest.Manifest manifest) {
        if (!auth.isTwoTierWriteScope()) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_SCOPE_FORBIDDEN);
        }
        if (!Objects.equals(auth.getTokenId(), manifest.tokenId)) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_RESTRICTED_COMMIT_REJECTED);
        }
        if (!auth.isLedgerAuthorized(manifest.ledgerId)) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_LEDGER_FORBIDDEN);
        }
    }

    private RestrictedBillCommitManifest.Manifest loadManifest(String clientSha256) {
        String location = restrictedCommitProperties.getManifestFile().trim();
        String configured = RestrictedBillCommitManifest.normalizeSha(restrictedCommitProperties.getManifestSha256());
        if (configured.isEmpty()) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_RESTRICTED_COMMIT_DISABLED);
        }
        String claimed = RestrictedBillCommitManifest.normalizeSha(clientSha256);
        if (claimed.isEmpty()) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_RESTRICTED_COMMIT_REJECTED);
        }
        try {
            String normalized = location.startsWith("classpath:") || location.startsWith("file:")
                    ? location : java.nio.file.Paths.get(location).toUri().toString();
            org.springframework.core.io.Resource resource = resourceLoader.getResource(normalized);
            String json;
            try (java.io.InputStream input = resource.getInputStream()) {
                json = StreamUtils.copyToString(input, StandardCharsets.UTF_8);
            }
            if (!json.isEmpty() && json.charAt(0) == '\uFEFF') {
                json = json.substring(1);
            }
            RestrictedBillCommitManifest.Manifest manifest =
                    RestrictedBillCommitManifest.parse(json, LocalDateTime.now());
            if (!configured.equals(manifest.sha256) || !claimed.equals(manifest.sha256)) {
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_RESTRICTED_COMMIT_REJECTED);
            }
            return manifest;
        } catch (ServiceException e) {
            throw e;
        } catch (Exception e) {
            // 不回显清单内容、路径、摘要或来源值
            log.warn("[restrictedCommit] manifest unavailable: {}", e.getClass().getSimpleName());
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_RESTRICTED_COMMIT_REJECTED);
        }
    }

    private static void restore(LoginUserContext.LoginUser previous) {
        if (previous == null) {
            LoginUserContext.clear();
        } else {
            LoginUserContext.set(previous);
        }
    }
}
