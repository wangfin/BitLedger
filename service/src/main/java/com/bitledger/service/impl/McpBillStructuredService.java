package com.bitledger.service.impl;

import com.bitledger.config.BillBatchProperties;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.pojo.bo.StructuredBillSubmitBO;
import com.bitledger.pojo.vo.BillBatchApplyVO;
import com.bitledger.service.BillBatchService;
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
 * 本地整理结构化普通人民币收支直接入账的 MCP 准入服务。
 * <p>外层只做独立开关、Token 行锁 + scope/账本复核与执行身份建立；创建内部批次、逐行校验、
 * 历史疑似筛查、账单+钱包原子写入与稳定回执全部复用 {@link BillBatchService#submitStructured}。
 * <p>准入顺序：开关 → Token 行锁 → 账本授权 → 创建/锁定批次并写账 → 再复核 Token。持锁期间撤销只能等待；
 * 准入后非业务异常统一按“结果不确定”返回，禁止声称未入账。
 */
@Service
@Slf4j
public class McpBillStructuredService {

    @Resource
    private McpTokenService mcpTokenService;

    @Resource
    private BillBatchService billBatchService;

    @Resource
    private BillBatchProperties billBatchProperties;

    /**
     * 提交一批本地整理普通人民币收支。
     */
    @Transactional(propagation = Propagation.REQUIRED)
    public BillBatchApplyVO submit(Long tokenId, StructuredBillSubmitBO bo) {
        ensureStructuredEnabled();
        if (bo == null || bo.getLedgerId() == null) {
            throw new IllegalArgumentException("缺少 ledgerId");
        }
        McpAuthResult auth = mcpTokenService.lockAndValidateToken(tokenId);
        if (auth == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_TOKEN_INVALID);
        }
        if (!auth.isStructuredSubmitExecAllowed()) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_SCOPE_FORBIDDEN);
        }
        if (!auth.isLedgerAuthorized(bo.getLedgerId())) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_LEDGER_FORBIDDEN);
        }
        LoginUserContext.LoginUser previous = LoginUserContext.get();
        LoginUserContext.set(new LoginUserContext.LoginUser(auth.getUserId(), auth.getUsername()));
        try {
            BillBatchApplyVO result = billBatchService.submitStructured(bo);
            // 批次锁/写账后再次复核（同一 Token 行锁仍由本事务持有）
            McpAuthResult fresh = mcpTokenService.lockAndValidateToken(tokenId);
            if (fresh == null || !fresh.isStructuredSubmitExecAllowed()
                    || !Objects.equals(fresh.getUserId(), auth.getUserId())
                    || !fresh.isLedgerAuthorized(bo.getLedgerId())) {
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_TOKEN_INVALID);
            }
            return result;
        } catch (IllegalArgumentException e) {
            // 输入契约错误在创建批次前抛出，未写账；按参数错误返回，不伪装“结果不确定”
            throw e;
        } catch (ServiceException e) {
            throw e;
        } catch (RuntimeException e) {
            log.error("[mcpStructured] admitted submit failed, tokenId={} ledgerId={}", tokenId, bo.getLedgerId(), e);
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
     * 按账本 + 原 requestKey 读取本地整理结构化入账回执；撤销后不返回内容。
     */
    @Transactional(propagation = Propagation.SUPPORTS)
    public BillBatchApplyVO receipt(Long tokenId, Long ledgerId, String requestKey) {
        ensureStructuredEnabled();
        if (ledgerId == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_APPLY_RECEIPT_NOT_FOUND);
        }
        McpAuthResult auth = mcpTokenService.revalidateToken(tokenId);
        if (auth == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_TOKEN_INVALID);
        }
        if (!auth.isStructuredSubmitExecAllowed()) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_SCOPE_FORBIDDEN);
        }
        if (!auth.isLedgerAuthorized(ledgerId)) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_LEDGER_FORBIDDEN);
        }
        LoginUserContext.LoginUser previous = LoginUserContext.get();
        LoginUserContext.set(new LoginUserContext.LoginUser(auth.getUserId(), auth.getUsername()));
        try {
            return billBatchService.getStructuredReceipt(ledgerId, requestKey);
        } finally {
            if (previous == null) {
                LoginUserContext.clear();
            } else {
                LoginUserContext.set(previous);
            }
        }
    }

    private void ensureStructuredEnabled() {
        if (!billBatchProperties.isEnabled() || !billBatchProperties.isStructuredEnabled()) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_STRUCTURED_DISABLED);
        }
    }
}
