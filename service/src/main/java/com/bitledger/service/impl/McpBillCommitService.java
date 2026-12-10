package com.bitledger.service.impl;

import com.bitledger.config.BillBatchProperties;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.mapper.BillBatchMapper;
import com.bitledger.pojo.BillBatch;
import com.bitledger.pojo.bo.BillBatchConfirmBO;
import com.bitledger.pojo.vo.BillBatchVO;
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
 * MCP 自主导入金融写准入服务（2026-11-17 批准增量）。
 * <p><b>只做 MCP 金融写的外层安全边界</b>，金融规则全部复用 {@link BillBatchService#confirm}：
 * 来源金额/时间/身份不可由模型改写、ready 集合/版本/hash/过期校验、来源唯一约束、账单+钱包原子更新、稳定回执、
 * 已提交重试同回执。本类不裸 INSERT、不改既有金额/来源语义。
 * <p><b>准入顺序（固定）</b>：独立开关 → Token 行锁 + 全量复核 → 批次行锁 + owner/账本 → 再复核 Token →
 * 建立 owner 执行身份 → confirm。先撤销的 Token 在此处无法准入；已准入事务持 Token 行锁，撤销 UPDATE 只能等待，
 * 不追溯取消已提交结果。
 * <p><b>失败语义</b>：准入前/业务校验失败抛 {@link ServiceException}（事务回滚，未入账）；
 * 准入后非业务异常统一抛「结果不确定」错误，禁止声称未入账。
 */
@Service
@Slf4j
public class McpBillCommitService {

    @Resource
    private McpTokenService mcpTokenService;

    @Resource
    private BillBatchMapper billBatchMapper;

    @Resource
    private BillBatchService billBatchService;

    @Resource
    private BillBatchProperties billBatchProperties;

    /**
     * 以 MCP 授权身份提交所选账本内未过期、version/hash 匹配的 ready 草稿批次。
     *
     * @param tokenId 授权记录编号（来自已验证传输上下文，不接受模型自称身份）
     * @param bo      批次编号/期望版本/内容摘要（ledger 从真实批次核验，不接受模型传入）
     * @return 已提交批次（含既有稳定回执；已提交重试返回同一回执）
     */
    @Transactional(propagation = Propagation.REQUIRED)
    public BillBatchVO commit(Long tokenId, BillBatchConfirmBO bo) {
        if (!billBatchProperties.isEnabled() || !billBatchProperties.isAutonomousEnabled()) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_AUTONOMOUS_DISABLED);
        }
        if (bo == null || bo.getBatchId() == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_NOT_EXISTS);
        }
        // 1) Token 行锁 + 全量复核（未撤销/未过期/账号启用/账本可解析）
        McpAuthResult auth = mcpTokenService.lockAndValidateToken(tokenId);
        if (auth == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_TOKEN_INVALID);
        }
        if (!auth.isBillCommitAllowed()) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_SCOPE_FORBIDDEN);
        }
        // 2) 批次行锁 + 真实 owner/账本核验（不信任模型自称 owner/ledger）
        BillBatch batch = billBatchMapper.selectByIdForUpdate(bo.getBatchId());
        if (batch == null || !Objects.equals(batch.getUserId(), auth.getUserId())) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_NOT_EXISTS);
        }
        if (!auth.isLedgerAuthorized(batch.getLedgerId())) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_LEDGER_FORBIDDEN);
        }
        // 3) 批次锁之后再次复核 Token（固定 Token→batch 顺序；持锁期间撤销只能等待）
        McpAuthResult fresh = mcpTokenService.lockAndValidateToken(tokenId);
        if (fresh == null || !fresh.isBillCommitAllowed()
                || !Objects.equals(fresh.getUserId(), batch.getUserId())
                || !fresh.isLedgerAuthorized(batch.getLedgerId())) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_TOKEN_INVALID);
        }
        // 4) 建立 owner 执行身份后复用既有确认事务（同事务参与，失败整批回滚）
        LoginUserContext.LoginUser previous = LoginUserContext.get();
        LoginUserContext.set(new LoginUserContext.LoginUser(fresh.getUserId(), fresh.getUsername()));
        try {
            return billBatchService.confirm(bo);
        } catch (ServiceException e) {
            // 业务校验失败：事务回滚，未入账（消息不得改写为“可能已执行”，但也不得声称已入账）
            throw e;
        } catch (RuntimeException e) {
            // 准入后非业务异常：可能已提交（例如提交后响应/连接失败），必须按“结果不确定”返回
            log.error("[mcpCommit] admitted commit failed, tokenId={} batchId={}", tokenId, bo.getBatchId(), e);
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_COMMIT_RESULT_UNKNOWN);
        } finally {
            if (previous == null) {
                LoginUserContext.clear();
            } else {
                LoginUserContext.set(previous);
            }
        }
    }
}
