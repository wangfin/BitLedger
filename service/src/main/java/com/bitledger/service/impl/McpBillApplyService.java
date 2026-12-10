package com.bitledger.service.impl;

import com.bitledger.config.BillBatchProperties;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.mapper.BillBatchMapper;
import com.bitledger.pojo.BillBatch;
import com.bitledger.pojo.bo.BillBatchApplyBO;
import com.bitledger.pojo.vo.BillBatchApplyVO;
import com.bitledger.service.BillBatchService;
import com.bitledger.service.BillBatchSourceType;
import com.bitledger.service.LoginUserContext;
import com.bitledger.service.McpAuthResult;
import com.bitledger.service.McpTokenService;
import com.bitledger.utils.ServiceException;
import com.bitledger.utils.ServiceExceptionUtil;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;

/**
 * MCP 精确选集快速入账准入服务。
 * <p>只做外层安全边界；逐行来源/映射/例外证据复核与原子写账全部在
 * {@link BillBatchService#applySelected} 的同一事务内完成。
 * <p>准入顺序与既有自主导入一致：开关 → Token 行锁 + 全量复核 → 批次行锁 + owner/账本 → 再复核 Token →
 * 以 owner 身份执行。先撤销的 Token 无法准入；已准入事务持 Token 行锁，撤销只能等待。
 */
@Service
@Slf4j
public class McpBillApplyService {

    @Resource
    private McpTokenService mcpTokenService;

    @Resource
    private BillBatchMapper billBatchMapper;

    @Resource
    private BillBatchService billBatchService;

    @Resource
    private BillBatchProperties billBatchProperties;

    /**
     * 精确选集入账（仅 bill_apply / bill_apply_exception；旧 bill_import 不获得该能力）。
     */
    @Transactional(propagation = Propagation.REQUIRED)
    public BillBatchApplyVO apply(Long tokenId, BillBatchApplyBO bo) {
        ensureFastApplyEnabled();
        if (bo == null || bo.getBatchId() == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_NOT_EXISTS);
        }
        McpAuthResult auth = mcpTokenService.lockAndValidateToken(tokenId);
        if (auth == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_TOKEN_INVALID);
        }
        if (!auth.isBillApplyExecAllowed()) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_SCOPE_FORBIDDEN);
        }
        boolean exceptionRequested = requestsException(bo);
        if (exceptionRequested && auth.isMergedStructuredScope()
                && !billBatchProperties.isStructuredEnabled()) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_STRUCTURED_DISABLED);
        }
        boolean legacyExceptionAllowed = auth.isUnknownTypeExceptionAllowed()
                && billBatchProperties.isUnknownTypeExceptionEnabled();
        if (exceptionRequested && !legacyExceptionAllowed && !auth.isTwoTierWriteScope()) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_UNKNOWN_TYPE_EXCEPTION_DISABLED);
        }
        BillBatch batch = billBatchMapper.selectByIdForUpdate(bo.getBatchId());
        if (batch == null || !Objects.equals(batch.getUserId(), auth.getUserId())) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_NOT_EXISTS);
        }
        if (!auth.isLedgerAuthorized(batch.getLedgerId())) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_LEDGER_FORBIDDEN);
        }
        // 批次锁后再次复核 Token（固定 Token→batch 顺序）
        McpAuthResult fresh = mcpTokenService.lockAndValidateToken(tokenId);
        if (fresh == null || !fresh.isBillApplyExecAllowed()
                || !Objects.equals(fresh.getUserId(), batch.getUserId())
                || !fresh.isLedgerAuthorized(batch.getLedgerId())) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_TOKEN_INVALID);
        }
        if (exceptionRequested && fresh.isMergedStructuredScope()
                && !billBatchProperties.isStructuredEnabled()) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_STRUCTURED_DISABLED);
        }
        boolean exceptionAllowed = fresh.isUnknownTypeExceptionAllowed()
                && billBatchProperties.isUnknownTypeExceptionEnabled();
        boolean permitCandidate = false;
        if (exceptionRequested && !exceptionAllowed) {
            if (BillBatchSourceType.PERMIT_DERIVED.equals(batch.getSourceType())
                    && fresh.isTwoTierWriteScope()) {
                // 仅为“许可派生草稿”放行到服务层；无许可/许可无效在 applySelected 内复核并拒绝。
                permitCandidate = true;
            } else {
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_UNKNOWN_TYPE_EXCEPTION_DISABLED);
            }
        }
        bo.setAllowUnknownTypeException(exceptionAllowed);
        bo.setPermitTokenId(permitCandidate ? fresh.getTokenId() : null);
        LoginUserContext.LoginUser previous = LoginUserContext.get();
        LoginUserContext.set(new LoginUserContext.LoginUser(fresh.getUserId(), fresh.getUsername()));
        try {
            return billBatchService.applySelected(bo);
        } catch (ServiceException e) {
            throw e;
        } catch (RuntimeException e) {
            // 准入后非业务异常：可能已写账，必须按“结果不确定”返回，禁止声称未入账
            log.error("[mcpApply] admitted apply failed, tokenId={} batchId={}", tokenId, bo.getBatchId(), e);
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_APPLY_RESULT_UNKNOWN);
        } finally {
            if (previous == null) {
                LoginUserContext.clear();
            } else {
                LoginUserContext.set(previous);
            }
        }
    }

    /**
     * 读取精确选集回执：绑定当前有效授权、真实批次与请求键；撤销后不返回内容。
     */
    @Transactional(propagation = Propagation.SUPPORTS)
    public BillBatchApplyVO receipt(Long tokenId, Long batchId, String requestKey) {
        ensureFastApplyEnabled();
        if (batchId == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_APPLY_RECEIPT_NOT_FOUND);
        }
        McpAuthResult auth = mcpTokenService.revalidateToken(tokenId);
        if (auth == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_TOKEN_INVALID);
        }
        if (!auth.isBillApplyExecAllowed()) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_SCOPE_FORBIDDEN);
        }
        BillBatch batch = billBatchMapper.selectById(batchId);
        if (batch == null || !Objects.equals(batch.getUserId(), auth.getUserId())) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_APPLY_RECEIPT_NOT_FOUND);
        }
        if (!auth.isLedgerAuthorized(batch.getLedgerId())) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_LEDGER_FORBIDDEN);
        }
        LoginUserContext.LoginUser previous = LoginUserContext.get();
        LoginUserContext.set(new LoginUserContext.LoginUser(auth.getUserId(), auth.getUsername()));
        try {
            return billBatchService.getApplyReceipt(batchId, requestKey);
        } finally {
            if (previous == null) {
                LoginUserContext.clear();
            } else {
                LoginUserContext.set(previous);
            }
        }
    }

    private void ensureFastApplyEnabled() {
        if (!billBatchProperties.isEnabled() || !billBatchProperties.isFastApplyEnabled()) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_FAST_APPLY_DISABLED);
        }
    }

    private boolean requestsException(BillBatchApplyBO bo) {
        if (bo.getRows() == null) {
            return false;
        }
        for (BillBatchApplyBO.Item item : bo.getRows()) {
            if (item != null && item.getException() != null && !item.getException().trim().isEmpty()) {
                return true;
            }
        }
        return false;
    }
}
