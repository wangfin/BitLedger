package com.bitledger.service.impl;

import cn.hutool.core.util.StrUtil;
import cn.hutool.crypto.digest.DigestUtil;
import com.bitledger.config.WechatWalletMergeProperties;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.mapper.BillBatchRowMapper;
import com.bitledger.mapper.BillMapper;
import com.bitledger.mapper.LambdaQueryWrapperX;
import com.bitledger.mapper.RecurringRuleMapper;
import com.bitledger.mapper.WalletMapper;
import com.bitledger.pojo.Wallet;
import com.bitledger.pojo.vo.WechatWalletMergePreviewVO;
import com.bitledger.service.WechatWalletMergeMapping;
import com.bitledger.service.WechatWalletMergeService;
import com.bitledger.utils.ServiceExceptionUtil;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.TreeSet;

/**
 * 微信钱包一次性合并迁移实现（固定四个指定账本，服务端硬编码批准清单）。
 * <p>安全要点：
 * <ul>
 *   <li>只处理日常/旅行/房车/投资四个固定账本与固定钱包编号，不接受外部任意输入；</li>
 *   <li>只读预览与执行使用同一规范化摘要绑定，执行前必须在已加锁事务内重新计算并完全一致；</li>
 *   <li>日常/旅行只迁移普通收支、退款、对第三方钱包的转账关联端和债务主钱包端；</li>
 *   <li>旧/目标钱包之间的真实历史转账（type=3 自划转）原样保留，不编辑不删除；</li>
 *   <li>跨账本、自循环、错误债务端口、未知类型、币种/分组不符、影响行数不一致一律整次中止；</li>
 *   <li>余额只归并（目标 += 旧余额，旧归零停用），不创建调账账单、不校准历史金额。</li>
 * </ul>
 */
@Service
@Slf4j
public class WechatWalletMergeServiceImpl implements WechatWalletMergeService {

    private static final String VERSION = "v1";

    private static final String KIND = "wechat-wallet-merge-20261203";

    private static final long LEDGER_DAILY = WechatWalletMergeMapping.DAILY_LEDGER_ID;
    private static final long WALLET_DAILY_OLD = WechatWalletMergeMapping.DAILY_SOURCE_WALLET_ID;
    private static final long WALLET_DAILY_TARGET = WechatWalletMergeMapping.DAILY_TARGET_WALLET_ID;

    private static final long LEDGER_TRAVEL = WechatWalletMergeMapping.TRAVEL_LEDGER_ID;
    private static final long WALLET_TRAVEL_OLD = WechatWalletMergeMapping.TRAVEL_SOURCE_WALLET_ID;
    private static final long WALLET_TRAVEL_TARGET = WechatWalletMergeMapping.TRAVEL_TARGET_WALLET_ID;

    private static final long LEDGER_CARAVAN = 2092527586858618883L;
    private static final long WALLET_CARAVAN = 2092527587194163207L;

    private static final long LEDGER_INVEST = 2092527586858618884L;
    private static final long WALLET_INVEST = 2092527587194163217L;

    private static final String NAME_WECHAT = "微信";
    private static final String NAME_WECHAT_WALLET = "微信钱包";

    private static final int WALLET_TYPE_WECHAT = 13;
    private static final int WALLET_GROUP_ASSET = 1;
    private static final int WALLET_STATUS_ACTIVE = 0;
    private static final int WALLET_STATUS_DISABLED = 1;

    @Resource
    private WalletMapper walletMapper;

    @Resource
    private BillMapper billMapper;

    @Resource
    private RecurringRuleMapper recurringRuleMapper;

    @Resource
    private BillBatchRowMapper billBatchRowMapper;

    @Resource
    private WechatWalletMergeProperties properties;

    @Override
    @Transactional(propagation = Propagation.REQUIRED, readOnly = true)
    public WechatWalletMergePreviewVO preview() {
        return computePreview();
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED, rollbackFor = Exception.class)
    public WechatWalletMergePreviewVO apply(String expectedPreviewSha256) {
        if (!properties.isEnabled()) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WALLET_MERGE_DISABLED);
        }
        String configured = normalizeSha(properties.getExpectedPreviewSha256());
        if (configured.isEmpty()) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WALLET_MERGE_DISABLED);
        }
        String claimed = normalizeSha(expectedPreviewSha256);
        if (!claimed.isEmpty() && !claimed.equals(configured)) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WALLET_MERGE_PREVIEW_MISMATCH);
        }
        // 先按固定钱包编号升序加锁，避免与账单两钱包原子更新交叉加锁；锁内重新计算预览，阻止执行前状态漂移。
        lockPlanWallets();
        WechatWalletMergePreviewVO preview = computePreview();
        if (!configured.equals(preview.getPlanSha256())) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WALLET_MERGE_PREVIEW_MISMATCH);
        }
        if (!preview.isReady()) {
            throw ServiceExceptionUtil.exception(hasJournalBlocker(preview)
                    ? ErrorCodeConstants.WALLET_MERGE_JOURNAL_INVALID
                    : ErrorCodeConstants.WALLET_MERGE_STATE_INVALID);
        }

        WechatWalletMergePreviewVO.LedgerPreview daily = preview.getLedgers().get(0);
        WechatWalletMergePreviewVO.LedgerPreview travel = preview.getLedgers().get(1);
        WechatWalletMergePreviewVO.LedgerPreview caravan = preview.getLedgers().get(2);
        WechatWalletMergePreviewVO.LedgerPreview invest = preview.getLedgers().get(3);

        executeMerge(daily);
        executeMerge(travel);
        executeRename(caravan);
        verifyUnchanged(invest);
        // 四个账本最终都必须恰好保留一个启用的微信钱包，且必须是批准清单内的钱包。
        verifySingleActiveWechat(LEDGER_DAILY, WALLET_DAILY_TARGET);
        verifySingleActiveWechat(LEDGER_TRAVEL, WALLET_TRAVEL_TARGET);
        verifySingleActiveWechat(LEDGER_CARAVAN, WALLET_CARAVAN);
        verifySingleActiveWechat(LEDGER_INVEST, WALLET_INVEST);

        log.info("[wechatWalletMerge] applied sha={} daily ordinary={} refund={} transferMain={} transferRelated={} "
                        + "selfPairKept={} debt={} recurring={} draftsListed={}; travel ordinary={} refund={} "
                        + "transferMain={} transferRelated={} selfPairKept={} debt={} recurring={} draftsListed={}; "
                        + "caravan renamed; invest verified",
                preview.getPlanSha256(),
                daily.getOrdinaryCount(), daily.getRefundCount(), daily.getTransferMainLinkCount(),
                daily.getTransferRelatedLinkCount(), daily.getTransferSelfPairCount(), daily.getDebtMainCount(),
                daily.getRecurringRuleCount(), daily.getLiveDraftCount(),
                travel.getOrdinaryCount(), travel.getRefundCount(), travel.getTransferMainLinkCount(),
                travel.getTransferRelatedLinkCount(), travel.getTransferSelfPairCount(), travel.getDebtMainCount(),
                travel.getRecurringRuleCount(), travel.getLiveDraftCount());
        return preview;
    }

    private void lockPlanWallets() {
        TreeSet<Long> ids = new TreeSet<>();
        ids.add(WALLET_DAILY_OLD);
        ids.add(WALLET_DAILY_TARGET);
        ids.add(WALLET_TRAVEL_OLD);
        ids.add(WALLET_TRAVEL_TARGET);
        ids.add(WALLET_CARAVAN);
        ids.add(WALLET_INVEST);
        for (Long id : ids) {
            if (walletMapper.selectByIdForUpdate(id) == null) {
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.WALLET_MERGE_STATE_INVALID);
            }
        }
    }

    private void executeMerge(WechatWalletMergePreviewVO.LedgerPreview p) {
        Long ledgerId = p.getLedgerId();
        Long oldId = p.getSourceWalletId();
        Long targetId = p.getTargetWalletId();
        Wallet old = walletMapper.selectByIdForUpdate(oldId);
        Wallet target = walletMapper.selectByIdForUpdate(targetId);
        if (old == null || target == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WALLET_MERGE_STATE_INVALID);
        }
        BigDecimal oldBalance = old.getBalance() == null ? BigDecimal.ZERO : old.getBalance();

        // 账单只改钱包引用，保留 deleted/分类/时间/金额/备注/标签/附件/来源指纹。
        expectAffected(billMapper.moveOrdinaryAndRefundMain(ledgerId, oldId, targetId),
                p.getOrdinaryCount() + p.getRefundCount());
        expectAffected(billMapper.moveTransferMain(ledgerId, oldId, targetId), p.getTransferMainLinkCount());
        expectAffected(billMapper.moveTransferRelated(ledgerId, oldId, targetId), p.getTransferRelatedLinkCount());
        expectAffected(billMapper.moveDebtMain(ledgerId, oldId, targetId), p.getDebtMainCount());
        // 有效周期规则只换目标钱包，保留日志/进度/期次字段；软删规则保持原样。
        expectAffected(recurringRuleMapper.moveActiveWallet(ledgerId, oldId, targetId), p.getRecurringRuleCount());

        // 余额只归并：目标 += 旧余额（仅同账本仍启用），旧余额归零并停用；不创建调账账单。
        expectAffected(walletMapper.addBalanceToActive(targetId, ledgerId, oldBalance), 1);
        expectAffected(walletMapper.retireIfBalanceUnchanged(oldId, ledgerId, oldBalance), 1);

        Wallet oldAfter = walletMapper.selectById(oldId);
        Wallet targetAfter = walletMapper.selectById(targetId);
        if (oldAfter == null || targetAfter == null
                || oldAfter.getBalance() == null || oldAfter.getBalance().signum() != 0
                || !Integer.valueOf(WALLET_STATUS_DISABLED).equals(oldAfter.getStatus())
                || targetAfter.getBalance() == null
                || targetAfter.getBalance().compareTo(p.getMergedBalance()) != 0) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WALLET_MERGE_AFFECTED_MISMATCH);
        }
        // 迁移后仍引用旧钱包的只能是「旧/目标之间的真实历史转账」；数量必须与预览一致。
        if (billMapper.countReferences(ledgerId, oldId) != p.getKeptReferenceCount()) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WALLET_MERGE_AFFECTED_MISMATCH);
        }
    }

    private void executeRename(WechatWalletMergePreviewVO.LedgerPreview p) {
        expectAffected(walletMapper.renameIfExpected(p.getSourceWalletId(), p.getLedgerId(),
                NAME_WECHAT, NAME_WECHAT_WALLET), 1);
        Wallet after = walletMapper.selectById(p.getSourceWalletId());
        if (after == null || !NAME_WECHAT_WALLET.equals(after.getName())
                || !Integer.valueOf(WALLET_STATUS_ACTIVE).equals(after.getStatus())
                || after.getBalance() == null
                || after.getBalance().compareTo(p.getMergedBalance()) != 0) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WALLET_MERGE_AFFECTED_MISMATCH);
        }
    }

    private void verifyUnchanged(WechatWalletMergePreviewVO.LedgerPreview p) {
        Wallet wallet = walletMapper.selectById(p.getSourceWalletId());
        if (wallet == null || !NAME_WECHAT_WALLET.equals(wallet.getName())
                || !Integer.valueOf(WALLET_STATUS_ACTIVE).equals(wallet.getStatus())
                || wallet.getBalance() == null
                || wallet.getBalance().compareTo(p.getMergedBalance()) != 0) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WALLET_MERGE_PREVIEW_MISMATCH);
        }
    }

    private void verifySingleActiveWechat(Long ledgerId, Long expectedWalletId) {
        List<Wallet> active = activeWechatWallets(ledgerId);
        if (!isExactlySingle(active, expectedWalletId)) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WALLET_MERGE_AFFECTED_MISMATCH);
        }
    }

    private void expectAffected(int actual, int expected) {
        if (actual != expected) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WALLET_MERGE_AFFECTED_MISMATCH);
        }
    }

    private WechatWalletMergePreviewVO computePreview() {
        WechatWalletMergePreviewVO out = new WechatWalletMergePreviewVO();
        List<String> blockers = out.getBlockers();
        out.getLedgers().add(previewMerge("DAILY", LEDGER_DAILY, WALLET_DAILY_OLD, WALLET_DAILY_TARGET, blockers));
        out.getLedgers().add(previewMerge("TRAVEL", LEDGER_TRAVEL, WALLET_TRAVEL_OLD, WALLET_TRAVEL_TARGET, blockers));
        out.getLedgers().add(previewRename("CARAVAN", LEDGER_CARAVAN, WALLET_CARAVAN, blockers));
        out.getLedgers().add(previewVerify("INVEST", LEDGER_INVEST, WALLET_INVEST, blockers));
        out.setReady(blockers.isEmpty());
        out.setPlanSha256(sha256(canonicalText(out)));
        return out;
    }

    private WechatWalletMergePreviewVO.LedgerPreview previewMerge(String label, Long ledgerId, Long oldId,
                                                                  Long targetId, List<String> blockers) {
        WechatWalletMergePreviewVO.LedgerPreview p = basePreview(ledgerId, "MERGE", oldId, targetId);
        List<String> stateReasons = new ArrayList<>();
        List<String> journalReasons = new ArrayList<>();

        Wallet old = walletMapper.selectById(oldId);
        Wallet target = walletMapper.selectById(targetId);
        if (old == null) {
            stateReasons.add("SOURCE_MISSING");
        }
        if (target == null) {
            stateReasons.add("TARGET_MISSING");
        }
        if (old != null && target != null) {
            if (Objects.equals(oldId, targetId)) {
                stateReasons.add("SOURCE_TARGET_SAME");
            }
            if (!Objects.equals(old.getLedgerId(), ledgerId) || !Objects.equals(target.getLedgerId(), ledgerId)) {
                stateReasons.add("LEDGER_MISMATCH");
            }
            if (!Integer.valueOf(WALLET_TYPE_WECHAT).equals(old.getType())
                    || !Integer.valueOf(WALLET_TYPE_WECHAT).equals(target.getType())) {
                stateReasons.add("TYPE_NOT_WECHAT");
            }
            if (!Integer.valueOf(WALLET_GROUP_ASSET).equals(old.getGroupType())
                    || !Integer.valueOf(WALLET_GROUP_ASSET).equals(target.getGroupType())) {
                stateReasons.add("GROUP_NOT_ASSET");
            }
            if (StrUtil.isBlank(old.getCurrency()) || !Objects.equals(old.getCurrency(), target.getCurrency())) {
                stateReasons.add("CURRENCY_MISMATCH");
            }
            if (!Integer.valueOf(WALLET_STATUS_ACTIVE).equals(old.getStatus())
                    || !Integer.valueOf(WALLET_STATUS_ACTIVE).equals(target.getStatus())) {
                stateReasons.add("STATUS_NOT_ACTIVE");
            }
            p.setSourceName(old.getName());
            p.setTargetName(target.getName());
            p.setSourceBalance(old.getBalance());
            p.setTargetBalance(target.getBalance());
            p.setSourceStatus(old.getStatus());
            p.setTargetStatus(target.getStatus());
            p.setWalletType(old.getType());
            p.setGroupType(old.getGroupType());
            p.setCurrency(old.getCurrency());
            if (old.getBalance() != null && target.getBalance() != null) {
                p.setMergedBalance(target.getBalance().add(old.getBalance()));
            }
        }

        List<Wallet> active = activeWechatWallets(ledgerId);
        p.setActiveWechatWalletIds(joinIds(active));
        if (!isExactlyPair(active, oldId, targetId)) {
            stateReasons.add("ACTIVE_WECHAT_NOT_EXACTLY_PAIR");
        }

        p.setOrdinaryCount(billMapper.countOrdinaryMain(ledgerId, oldId));
        p.setRefundCount(billMapper.countRefundMain(ledgerId, oldId));
        p.setTransferMainLinkCount(billMapper.countTransferMainLink(ledgerId, oldId, targetId));
        p.setTransferRelatedLinkCount(billMapper.countTransferRelatedLink(ledgerId, oldId, targetId));
        p.setTransferSelfPairCount(billMapper.countTransferSelfPair(ledgerId, oldId, targetId));
        p.setDebtMainCount(billMapper.countDebtMainLink(ledgerId, oldId, targetId));
        p.setRecurringRuleCount(recurringRuleMapper.countActiveByWallet(ledgerId, oldId));
        p.setLiveDraftCount(billBatchRowMapper.countLiveDraftRowsByWallet(ledgerId, oldId));
        p.setTotalReferenceCount(billMapper.countReferences(ledgerId, oldId));
        p.setKeptReferenceCount(p.getTransferSelfPairCount());

        int classified = p.getOrdinaryCount() + p.getRefundCount() + p.getTransferMainLinkCount()
                + p.getTransferRelatedLinkCount() + p.getTransferSelfPairCount() + p.getDebtMainCount();
        if (classified != p.getTotalReferenceCount()) {
            journalReasons.add("UNCLASSIFIED_REFERENCES");
        }
        checkJournal(ledgerId, oldId, targetId, journalReasons);

        p.setStateSafe(stateReasons.isEmpty());
        p.setJournalSafe(journalReasons.isEmpty());
        addReasons(blockers, label, stateReasons);
        addReasons(blockers, label, journalReasons);
        return p;
    }

    private WechatWalletMergePreviewVO.LedgerPreview previewRename(String label, Long ledgerId, Long walletId,
                                                                   List<String> blockers) {
        WechatWalletMergePreviewVO.LedgerPreview p = basePreview(ledgerId, "RENAME", walletId, null);
        p.setTargetName(NAME_WECHAT_WALLET);
        List<String> stateReasons = new ArrayList<>();
        List<String> journalReasons = new ArrayList<>();

        Wallet wallet = walletMapper.selectById(walletId);
        if (wallet == null) {
            stateReasons.add("WALLET_MISSING");
        } else {
            if (!Objects.equals(wallet.getLedgerId(), ledgerId)) {
                stateReasons.add("LEDGER_MISMATCH");
            }
            if (!Integer.valueOf(WALLET_TYPE_WECHAT).equals(wallet.getType())
                    || !Integer.valueOf(WALLET_GROUP_ASSET).equals(wallet.getGroupType())) {
                stateReasons.add("TYPE_OR_GROUP_NOT_WECHAT_ASSET");
            }
            if (!Integer.valueOf(WALLET_STATUS_ACTIVE).equals(wallet.getStatus())) {
                stateReasons.add("STATUS_NOT_ACTIVE");
            }
            if (!NAME_WECHAT.equals(wallet.getName())) {
                stateReasons.add("NAME_NOT_EXPECTED");
            }
            p.setSourceName(wallet.getName());
            p.setSourceBalance(wallet.getBalance());
            p.setMergedBalance(wallet.getBalance());
            p.setSourceStatus(wallet.getStatus());
            p.setWalletType(wallet.getType());
            p.setGroupType(wallet.getGroupType());
            p.setCurrency(wallet.getCurrency());
        }
        List<Wallet> active = activeWechatWallets(ledgerId);
        p.setActiveWechatWalletIds(joinIds(active));
        if (!isExactlySingle(active, walletId)) {
            stateReasons.add("ACTIVE_WECHAT_NOT_EXACTLY_ONE");
        }
        checkForeignReferences(ledgerId, walletId, journalReasons);

        p.setStateSafe(stateReasons.isEmpty());
        p.setJournalSafe(journalReasons.isEmpty());
        addReasons(blockers, label, stateReasons);
        addReasons(blockers, label, journalReasons);
        return p;
    }

    private WechatWalletMergePreviewVO.LedgerPreview previewVerify(String label, Long ledgerId, Long walletId,
                                                                   List<String> blockers) {
        WechatWalletMergePreviewVO.LedgerPreview p = basePreview(ledgerId, "VERIFY", walletId, null);
        p.setTargetName(NAME_WECHAT_WALLET);
        List<String> stateReasons = new ArrayList<>();
        List<String> journalReasons = new ArrayList<>();

        Wallet wallet = walletMapper.selectById(walletId);
        if (wallet == null) {
            stateReasons.add("WALLET_MISSING");
        } else {
            if (!Objects.equals(wallet.getLedgerId(), ledgerId)) {
                stateReasons.add("LEDGER_MISMATCH");
            }
            if (!Integer.valueOf(WALLET_TYPE_WECHAT).equals(wallet.getType())
                    || !Integer.valueOf(WALLET_GROUP_ASSET).equals(wallet.getGroupType())) {
                stateReasons.add("TYPE_OR_GROUP_NOT_WECHAT_ASSET");
            }
            if (!Integer.valueOf(WALLET_STATUS_ACTIVE).equals(wallet.getStatus())) {
                stateReasons.add("STATUS_NOT_ACTIVE");
            }
            if (!NAME_WECHAT_WALLET.equals(wallet.getName())) {
                stateReasons.add("NAME_NOT_EXPECTED");
            }
            p.setSourceName(wallet.getName());
            p.setSourceBalance(wallet.getBalance());
            p.setMergedBalance(wallet.getBalance());
            p.setSourceStatus(wallet.getStatus());
            p.setWalletType(wallet.getType());
            p.setGroupType(wallet.getGroupType());
            p.setCurrency(wallet.getCurrency());
        }
        List<Wallet> active = activeWechatWallets(ledgerId);
        p.setActiveWechatWalletIds(joinIds(active));
        if (!isExactlySingle(active, walletId)) {
            stateReasons.add("ACTIVE_WECHAT_NOT_EXACTLY_ONE");
        }
        checkForeignReferences(ledgerId, walletId, journalReasons);

        p.setStateSafe(stateReasons.isEmpty());
        p.setJournalSafe(journalReasons.isEmpty());
        addReasons(blockers, label, stateReasons);
        addReasons(blockers, label, journalReasons);
        return p;
    }

    private void checkJournal(Long ledgerId, Long oldId, Long targetId, List<String> journalReasons) {
        if (billMapper.countUnknownTypeReferences(ledgerId, oldId) > 0) {
            journalReasons.add("UNKNOWN_TYPE_REFERENCES");
        }
        if (billMapper.countOrdinaryWithRelatedPort(ledgerId, oldId) > 0) {
            journalReasons.add("ORDINARY_WITH_RELATED_PORT");
        }
        if (billMapper.countSelfLoop(ledgerId, oldId) > 0) {
            journalReasons.add("SELF_LOOP");
        }
        if (billMapper.countTransferMissingRelated(ledgerId, oldId) > 0) {
            journalReasons.add("TRANSFER_MISSING_RELATED");
        }
        if (billMapper.countTransferMissingMain(ledgerId, oldId) > 0) {
            journalReasons.add("TRANSFER_MISSING_MAIN");
        }
        if (billMapper.countDebtWrongPort(ledgerId, oldId) > 0) {
            journalReasons.add("DEBT_WRONG_PORT");
        }
        if (billMapper.countDebtTargetOrMissingPort(ledgerId, oldId, targetId) > 0) {
            journalReasons.add("DEBT_TARGET_OR_MISSING_PORT");
        }
        checkForeignReferences(ledgerId, oldId, targetId, journalReasons);
    }

    private void checkForeignReferences(Long ledgerId, Long walletId, List<String> journalReasons) {
        checkForeignReferences(ledgerId, walletId, walletId, journalReasons);
    }

    private void checkForeignReferences(Long ledgerId, Long walletId, Long targetId, List<String> journalReasons) {
        if (billMapper.countForeignLedgerReferences(ledgerId, walletId, targetId) > 0) {
            journalReasons.add("FOREIGN_LEDGER_REFERENCES");
        }
        if (billMapper.countInvalidCounterpartyWallets(ledgerId, walletId, targetId) > 0) {
            journalReasons.add("INVALID_COUNTERPARTY_WALLETS");
        }
    }

    private List<Wallet> activeWechatWallets(Long ledgerId) {
        return walletMapper.selectList(new LambdaQueryWrapperX<Wallet>()
                .eq(Wallet::getLedgerId, ledgerId)
                .eq(Wallet::getType, WALLET_TYPE_WECHAT)
                .eq(Wallet::getStatus, WALLET_STATUS_ACTIVE)
                .orderByAsc(Wallet::getId));
    }

    private boolean isExactlyPair(List<Wallet> active, Long oldId, Long targetId) {
        if (active.size() != 2) {
            return false;
        }
        Long first = active.get(0).getId();
        Long second = active.get(1).getId();
        return (Objects.equals(first, oldId) && Objects.equals(second, targetId))
                || (Objects.equals(first, targetId) && Objects.equals(second, oldId));
    }

    private boolean isExactlySingle(List<Wallet> active, Long walletId) {
        return active.size() == 1 && Objects.equals(active.get(0).getId(), walletId);
    }

    private String joinIds(List<Wallet> wallets) {
        StringBuilder sb = new StringBuilder();
        for (Wallet wallet : wallets) {
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(wallet.getId());
        }
        return sb.toString();
    }

    private void addReasons(List<String> blockers, String label, List<String> reasons) {
        for (String reason : reasons) {
            blockers.add(label + ":" + reason);
        }
    }

    private boolean hasJournalBlocker(WechatWalletMergePreviewVO preview) {
        for (String blocker : preview.getBlockers()) {
            if (blocker.contains("UNKNOWN_TYPE") || blocker.contains("RELATED_PORT")
                    || blocker.contains("SELF_LOOP") || blocker.contains("MISSING_RELATED")
                    || blocker.contains("MISSING_MAIN") || blocker.contains("DEBT_WRONG_PORT")
                    || blocker.contains("DEBT_TARGET_OR_MISSING") || blocker.contains("FOREIGN_LEDGER")
                    || blocker.contains("INVALID_COUNTERPARTY") || blocker.contains("UNCLASSIFIED")) {
                return true;
            }
        }
        return false;
    }

    private WechatWalletMergePreviewVO.LedgerPreview basePreview(Long ledgerId, String action,
                                                                 Long sourceWalletId, Long targetWalletId) {
        WechatWalletMergePreviewVO.LedgerPreview p = new WechatWalletMergePreviewVO.LedgerPreview();
        p.setLedgerId(ledgerId);
        p.setAction(action);
        p.setSourceWalletId(sourceWalletId);
        p.setTargetWalletId(targetWalletId);
        return p;
    }

    private String canonicalText(WechatWalletMergePreviewVO preview) {
        StringBuilder sb = new StringBuilder(2048);
        sb.append(VERSION).append('|').append(KIND).append('\n');
        for (WechatWalletMergePreviewVO.LedgerPreview p : preview.getLedgers()) {
            sb.append(p.getAction()).append('|').append(p.getLedgerId()).append('|')
                    .append(value(p.getSourceWalletId())).append('|').append(value(p.getTargetWalletId())).append('|')
                    .append(value(p.getSourceName())).append('|').append(value(p.getTargetName())).append('|')
                    .append(decimal(p.getSourceBalance())).append('|').append(decimal(p.getTargetBalance()))
                    .append('|').append(decimal(p.getMergedBalance())).append('|')
                    .append(value(p.getSourceStatus())).append('|').append(value(p.getTargetStatus())).append('|')
                    .append(value(p.getWalletType())).append('|').append(value(p.getGroupType())).append('|')
                    .append(value(p.getCurrency())).append('|')
                    .append(p.getOrdinaryCount()).append('|').append(p.getRefundCount()).append('|')
                    .append(p.getTransferMainLinkCount()).append('|').append(p.getTransferRelatedLinkCount())
                    .append('|').append(p.getTransferSelfPairCount()).append('|').append(p.getDebtMainCount())
                    .append('|').append(p.getRecurringRuleCount()).append('|').append(p.getLiveDraftCount())
                    .append('|').append(p.getKeptReferenceCount()).append('|').append(p.getTotalReferenceCount())
                    .append('|').append(value(p.getActiveWechatWalletIds())).append('|')
                    .append(p.isStateSafe() ? 1 : 0).append(p.isJournalSafe() ? 1 : 0).append('\n');
        }
        List<String> sorted = new ArrayList<>(preview.getBlockers());
        Collections.sort(sorted);
        for (String blocker : sorted) {
            sb.append("B|").append(blocker).append('\n');
        }
        return sb.toString();
    }

    private String value(Object raw) {
        return raw == null ? "" : String.valueOf(raw);
    }

    private String decimal(BigDecimal raw) {
        return raw == null ? "" : raw.toPlainString();
    }

    private String sha256(String canonical) {
        return DigestUtil.sha256Hex(canonical);
    }

    private String normalizeSha(String raw) {
        String s = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        if (s.isEmpty()) {
            return "";
        }
        if (!s.matches("[0-9a-f]{64}")) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WALLET_MERGE_DISABLED);
        }
        return s;
    }
}
