package com.bitledger.service.impl;

import cn.hutool.core.util.StrUtil;
import cn.hutool.crypto.digest.DigestUtil;
import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.mapper.BillBatchMapper;
import com.bitledger.mapper.BillBatchPermitMapper;
import com.bitledger.mapper.BillBatchPermitRowMapper;
import com.bitledger.mapper.BillBatchRowMapper;
import com.bitledger.mapper.BillMapper;
import com.bitledger.mapper.CategoryMapper;
import com.bitledger.mapper.LambdaQueryWrapperX;
import com.bitledger.mapper.WalletMapper;
import com.bitledger.pojo.Bill;
import com.bitledger.pojo.BillBatch;
import com.bitledger.pojo.BillBatchPermit;
import com.bitledger.pojo.BillBatchPermitRow;
import com.bitledger.pojo.BillBatchRow;
import com.bitledger.pojo.Category;
import com.bitledger.pojo.Wallet;
import com.bitledger.pojo.bo.BillBatchApplyBO;
import com.bitledger.pojo.bo.BillBatchConfirmBO;
import com.bitledger.pojo.bo.BillBatchPrepareBO;
import com.bitledger.pojo.bo.BillBatchRowUpdateBO;
import com.bitledger.pojo.bo.BillBO;
import com.bitledger.pojo.bo.BillBatchApplyBO;
import com.bitledger.pojo.vo.BillBatchApplyVO;
import com.bitledger.pojo.bo.StructuredBillSubmitBO;
import com.bitledger.pojo.vo.BillBatchApplyVO;
import com.bitledger.pojo.vo.BillBatchRowVO;
import com.bitledger.pojo.vo.BillBatchSummaryVO;
import com.bitledger.pojo.vo.BillBatchUploadVO;
import com.bitledger.pojo.vo.BillBatchVO;
import com.bitledger.pojo.vo.BillSourceReconcileVO;
import com.bitledger.service.BillBatchService;
import com.bitledger.service.BillService;
import com.bitledger.service.LedgerService;
import com.bitledger.service.LoginUserContext;
import com.bitledger.service.RestrictedBillCommitManifest;
import com.bitledger.utils.MoneyUtils;
import com.bitledger.utils.PageParam;
import com.bitledger.utils.PageResult;
import com.bitledger.utils.ServiceException;
import com.bitledger.utils.ServiceExceptionUtil;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import jakarta.annotation.Resource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 批量账单草稿 Service 实现。
 */
@Service
public class BillBatchServiceImpl implements BillBatchService {

    private static final int BATCH_DRAFT = 0;
    private static final int BATCH_SUBMITTED = 1;

    private static final int ROW_PENDING = 0;
    private static final int ROW_READY = 1;
    private static final int ROW_EXCLUDED = 2;

    private static final int DIR_EXPENSE = 1;
    private static final int DIR_INCOME = 2;

    private static final int EXPIRE_DAYS = 7;
    private static final int MAX_PAGE_SIZE = 200;
    private static final int RECONCILE_MAX_ROWS = 2000;
    private static final int RECONCILE_CANDIDATE_LIMIT = 200;
    private static final int RECONCILE_WINDOW_DAYS = 2;
    private static final int APPLY_MAX_ROWS = 2000;
    /** 上传同源核查的已登记别名上限；超过即身份不明 fail closed。 */
    private static final int MAX_SOURCE_ALIAS_VARIANTS = 20;
    private static final int COMMITTED_KEY_LOOKUP_CHUNK = 200;
    /**
     * 本地整理结构化直接入账的独立来源类型；旧 prepare/update/confirm/apply/来源核对不得接管。
     */
    private static final String SOURCE_LOCAL_STRUCTURED = "LOCAL_STRUCTURED";
    /**
     * 受限补录内部批次来源标记；旧 prepare/update/confirm/apply/来源核对/回执入口不得接管。
     */
    private static final String SOURCE_RESTRICTED_COMMIT = "RESTRICTED_COMMIT";
    /**
     * 一次性许可派生草稿来源标记（只可经有效许可入账）。
     */
    private static final String SOURCE_PERMIT_DERIVED = com.bitledger.service.BillBatchSourceType.PERMIT_DERIVED;
    /**
     * 许可派生行的原因码：不是解析器固化证据，只是“仅可经一次性许可入账”的标记。
     */
    static final String PERMIT_ROW_REASON = "PERMIT_CASH_REWARD";
    /**
     * 派生草稿的批次别名（不含原件账户信息）。
     */
    static final String PERMIT_BATCH_ALIAS = "PERMIT";
    static final int PERMIT_STATUS_ACTIVE = 0;
    static final int PERMIT_STATUS_CONSUMED = 1;
    static final int PERMIT_STATUS_REVOKED = 2;
    private static final String RESTRICTED_ALIAS = "APPROVED";
    private static final int STRUCTURED_MAX_ROWS = 200;
    private static final int STRUCTURED_MAX_PAYLOAD_BYTES = 64 * 1024;
    private static final BigDecimal STRUCTURED_MAX_AMOUNT = new BigDecimal("9999999999999.99");
    private static final Pattern STRUCTURED_PLATFORM_PATTERN = Pattern.compile("[A-Z][A-Z0-9_]{0,23}");
    private static final Pattern STRUCTURED_ACCOUNT_REF_PATTERN = Pattern.compile("[A-Za-z0-9_.:-]{1,32}");
    private static final Pattern STRUCTURED_SOURCE_REF_PATTERN = Pattern.compile("[\\x20-\\x7E]{1,128}");
    /**
     * 精确选集回执类型标记；批次 receipt 只由 confirm 或本 apply 写入，二者互斥。
     */
    private static final String APPLY_RECEIPT_TYPE = "APPLY_SELECTED";
    /**
     * 回执行编码版本：2 = 紧凑编码（成功行 rowNo:billId，非成功按状态/原因分组行号区间）。
     * <p>旧版逐行 JSON 在 2000 行时会超过 `bill_batch.receipt TEXT` 的 65535 B（utf8mb4）。
     */
    private static final int APPLY_RECEIPT_FORMAT = 2;
    /**
     * 回执编码硬上界：TEXT 65535 B 留出余量，超出即抛错并整组回滚，不降级、不截断。
     */
    private static final int APPLY_RECEIPT_MAX_BYTES = 60_000;
    private static final String APPLY_WRITTEN_REASON_TEXT = "已通过精确选集入账";
    private static final String APPLY_REASON_COMMITTED = "COMMITTED";
    private static final String APPLY_RESULT_WRITTEN = "WRITTEN";
    private static final String APPLY_RESULT_ALREADY_COMMITTED = "ALREADY_COMMITTED";
    private static final String APPLY_RESULT_DELETED_SOURCE = "DELETED_SOURCE";
    private static final String APPLY_RESULT_EXCLUDED = "EXCLUDED";
    private static final String APPLY_RESULT_NOT_ELIGIBLE = "NOT_ELIGIBLE";
    private static final String APPLY_RESULT_REJECTED = "REJECTED";
    private static final Pattern RECONCILE_SOURCE_SHA = Pattern.compile(
            "(?i)(?:source-sha256|来源SHA256)\\s*[:：=]\\s*([0-9a-f]{64})");
    private static final Pattern RECONCILE_FULL_TXN = Pattern.compile(
            "(?i)(?:支付宝交易号|支付宝交易流水号|交易号|Alipay\\s+source|来源退款交易号)\\s*[:：=]?\\s*([A-Za-z0-9_-]{10,})");

    @Resource
    private BillBatchMapper billBatchMapper;

    @Resource
    private BillBatchRowMapper billBatchRowMapper;

    @Resource
    private BillBatchPermitMapper billBatchPermitMapper;

    @Resource
    private BillBatchPermitRowMapper billBatchPermitRowMapper;

    @Resource
    private BillMapper billMapper;

    @Resource
    private CategoryMapper categoryMapper;

    @Resource
    private WalletMapper walletMapper;

    @Resource
    private LedgerService ledgerService;

    @Resource
    private BillService billService;

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public BillBatchUploadVO upload(byte[] fileBytes, String filename, Long ledgerId,
                                    String sourceAccountAlias, String requestKey) {
        ledgerService.validateLedgerOwner(ledgerId);
        Long userId = LoginUserContext.getUserId();
        String alias = normalizeAlias(sourceAccountAlias);
        String key = normalizeRequestKey(requestKey);
        String inputHash = DigestUtil.sha256Hex(
                DigestUtil.sha256Hex(fileBytes == null ? new byte[0] : fileBytes) + "|" + alias);
        if (key != null) {
            BillBatch existed = billBatchMapper.selectOne(new LambdaQueryWrapperX<BillBatch>()
                    .eq(BillBatch::getUserId, userId)
                    .eq(BillBatch::getLedgerId, ledgerId)
                    .eq(BillBatch::getRequestKey, key));
            if (existed != null) {
                if (!inputHash.equals(existed.getInputHash())) {
                    throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_REQUEST_CONFLICT);
                }
                return toUploadVO(existed);
            }
        }
        BillBatchParser.Result parsed = BillBatchParser.parse(fileBytes, alias);
        markUploadSourceConflicts(userId, ledgerId, alias, parsed);
        BillBatch batch = new BillBatch();
        batch.setUserId(userId);
        batch.setLedgerId(ledgerId);
        batch.setSourceType(parsed.getSourceType());
        batch.setSourceAccountAlias(alias);
        batch.setRequestKey(key);
        batch.setInputHash(inputHash);
        batch.setContentHash("");
        batch.setStatus(BATCH_DRAFT);
        batch.setVersion(1);
        batch.setTotalRows(parsed.getRows().size());
        batch.setReadyRows(0);
        batch.setPendingRows(parsed.getRows().size());
        batch.setExcludedRows(0);
        batch.setIncomeAmount(BigDecimal.ZERO);
        batch.setExpenseAmount(BigDecimal.ZERO);
        batch.setUnknownAmount(BigDecimal.ZERO);
        batch.setExpiresTime(LocalDateTime.now().plusDays(EXPIRE_DAYS));
        try {
            billBatchMapper.insert(batch);
        } catch (DuplicateKeyException e) {
            if (key != null) {
                // 并发同 key：唯一键等待到对方提交后抛重复键；用当前读（FOR UPDATE）绕过 REPEATABLE_READ 旧快照，
                // 若同内容则返回同一草稿，避免把正常幂等并发误报为 409。
                BillBatch existed = billBatchMapper.selectOne(new LambdaQueryWrapperX<BillBatch>()
                        .eq(BillBatch::getUserId, userId)
                        .eq(BillBatch::getLedgerId, ledgerId)
                        .eq(BillBatch::getRequestKey, key)
                        .last("FOR UPDATE"));
                if (existed != null && inputHash.equals(existed.getInputHash())) {
                    return toUploadVO(existed);
                }
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_REQUEST_CONFLICT);
            }
            throw e;
        }
        for (BillBatchParser.Row parsedRow : parsed.getRows()) {
            BillBatchRow row = new BillBatchRow();
            row.setBatchId(batch.getId());
            row.setUserId(userId);
            row.setLedgerId(ledgerId);
            row.setRowNo(parsedRow.rowNo);
            row.setSourceType(parsed.getSourceType());
            row.setSourceRefHash(parsedRow.sourceRefHash);
            row.setSourceIdentityHash(parsedRow.sourceIdentityHash);
            row.setSourceChannel(parsedRow.sourceChannel);
            row.setSourceAccountAlias(alias);
            row.setOccurredAt(parsedRow.occurredAt);
            row.setDirection(parsedRow.direction);
            row.setAmount(parsedRow.amount);
            row.setSummary(parsedRow.summary);
            row.setSourceRemark(parsedRow.sourceRemark);
            row.setStatus(parsedRow.status);
            row.setReasonCode(parsedRow.reasonCode);
            row.setReasonText(parsedRow.reasonText);
            row.setManualEdited(false);
            billBatchRowMapper.insert(row);
        }
        refresh(batch);
        return toUploadVO(batch);
    }

    /**
     * 上传时的有限同源核查：只用已登记来源账户别名变体和现有 committed_source_key 精确键，
     * 不保存原始交易号明文、不扫全库。新别名在已有登记别名时 fail closed；
     * 已提交/已删除同源在草稿阶段即标为待核，不等到写账才靠唯一键兜底。
     */
    private void markUploadSourceConflicts(Long userId, Long ledgerId, String alias,
                                           BillBatchParser.Result parsed) {
        String sourceType = parsed.getSourceType();
        List<String> aliases = billBatchMapper.selectRegisteredAliases(userId, ledgerId, sourceType);
        if (aliases.size() > MAX_SOURCE_ALIAS_VARIANTS) {
            markAllRows(parsed, "SOURCE_IDENTITY_AMBIGUOUS",
                    "来源账户别名过多，无法在有限范围内确认同源；保留待核，不自动写入");
            return;
        }
        List<String> structuredAliases = new ArrayList<>();
        if (BillBatchParser.TYPE_BANK_PDF.equals(sourceType)) {
            structuredAliases = billBatchMapper.selectRegisteredAliases(userId, ledgerId, SOURCE_LOCAL_STRUCTURED);
            if (structuredAliases.size() > MAX_SOURCE_ALIAS_VARIANTS) {
                markAllRows(parsed, "MIRROR_IDENTITY_AMBIGUOUS",
                        "历史本地整理账户别名过多，无法有限确认银行镜像关系；保留待核");
                return;
            }
        }
        Map<Integer, List<String>> keysByRow = new HashMap<>();
        Map<Integer, List<String>> mirrorKeysByRow = new HashMap<>();
        java.util.Set<String> allKeys = new java.util.LinkedHashSet<>();
        for (BillBatchParser.Row row : parsed.getRows()) {
            if (row.status == 2 || StrUtil.isBlank(row.rawTxn)) {
                continue;
            }
            List<String> variants = new ArrayList<>(aliases);
            if (!variants.contains(alias)) {
                variants.add(alias);
            }
            List<String> keys = new ArrayList<>();
            for (String variant : variants) {
                String legacyHash = BillBatchParser.sourceRefHashForTxn(sourceType, variant, row.rawTxn);
                keys.add(committedSourceKey(userId, ledgerId, legacyHash));
            }
            if (!structuredAliases.isEmpty()) {
                List<String> mirrorKeys = new ArrayList<>();
                for (String variant : structuredAliases) {
                    String platform = "BANK";
                    String accountRef = variant;
                    int split = variant == null ? -1 : variant.indexOf(':');
                    if (split > 0) {
                        platform = variant.substring(0, split);
                        accountRef = variant.substring(split + 1);
                    }
                    String structuredHash = structuredSourceRefHash(platform, accountRef, row.rawTxn);
                    mirrorKeys.add(committedSourceKey(userId, ledgerId, structuredHash));
                }
                mirrorKeysByRow.put(row.rowNo, mirrorKeys);
                keys.addAll(mirrorKeys);
            }
            keysByRow.put(row.rowNo, keys);
            allKeys.addAll(keys);
        }
        if (allKeys.isEmpty()) {
            return;
        }
        Map<String, BillBatchRow> hits = findCommittedRows(userId, ledgerId, allKeys);
        for (BillBatchParser.Row row : parsed.getRows()) {
            if (row.status == 2) {
                continue;
            }
            List<String> mirrorKeys = mirrorKeysByRow.getOrDefault(row.rowNo, List.of());
            boolean mirrorHit = false;
            BillBatchRow hit = null;
            for (String key : keysByRow.getOrDefault(row.rowNo, List.of())) {
                BillBatchRow linked = hits.get(key);
                if (linked == null) {
                    continue;
                }
                if (mirrorKeys.contains(key)) {
                    mirrorHit = true;
                }
                if (hit != null && !Objects.equals(hit.getId(), linked.getId())) {
                    row.status = 0;
                    row.reasonCode = "SOURCE_IDENTITY_AMBIGUOUS";
                    row.reasonText = "同源候选对应多条历史批次来源关联，保留待核，不自动写入";
                    hit = null;
                    break;
                }
                hit = linked;
            }
            if (hit == null && !mirrorHit) {
                continue;
            }
            if (mirrorHit) {
                row.status = 0;
                row.reasonCode = "MIRROR_CONFLICT";
                row.reasonText = "银行原件与已登记本地整理来源存在可匹配的稳定来源键，保留待核，不重复写入";
                continue;
            }
            Bill bill = hit.getBillId() == null ? null
                    : billMapper.selectByIdIncludingDeleted(hit.getBillId(), ledgerId);
            if (bill != null && Boolean.TRUE.equals(bill.getDeleted())) {
                row.status = 0;
                row.reasonCode = "DELETED_SOURCE";
                row.reasonText = "同一来源关联账单曾入账并已删除，不复活、不重写；保留待核";
            } else {
                row.status = 0;
                row.reasonCode = "ALREADY_COMMITTED";
                row.reasonText = "同一来源已由历史批次提交（含来源别名变体），不重写；保留待核";
            }
        }
    }

    private static void markAllRows(BillBatchParser.Result parsed, String code, String text) {
        for (BillBatchParser.Row row : parsed.getRows()) {
            if (row.status == 2) {
                continue;
            }
            row.status = 0;
            row.reasonCode = code;
            row.reasonText = text;
        }
    }

    private Map<String, BillBatchRow> findCommittedRows(Long userId, Long ledgerId, java.util.Set<String> keys) {
        List<String> all = new ArrayList<>(keys);
        Map<String, BillBatchRow> result = new HashMap<>();
        for (int from = 0; from < all.size(); from += COMMITTED_KEY_LOOKUP_CHUNK) {
            int to = Math.min(all.size(), from + COMMITTED_KEY_LOOKUP_CHUNK);
            List<BillBatchRow> rows = billBatchRowMapper.selectByCommittedSourceKeys(
                    userId, ledgerId, all.subList(from, to));
            if (rows.size() >= 5000) {
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_SOURCE_IDENTITY_AMBIGUOUS);
            }
            for (BillBatchRow row : rows) {
                if (row.getCommittedSourceKey() != null) {
                    result.put(row.getCommittedSourceKey(), row);
                }
            }
        }
        return result;
    }

    private static String committedSourceKey(Long userId, Long ledgerId, String sourceRefHash) {
        return DigestUtil.sha256Hex(userId + "|" + ledgerId + "|" + sourceRefHash);
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public BillBatchVO getBatch(Long batchId, int pageNo, int pageSize, Integer status) {
        BillBatch batch = loadOwned(batchId);
        ensureNotStructured(batch);
        int safePageNo = Math.max(1, pageNo);
        int safePageSize = Math.min(MAX_PAGE_SIZE, Math.max(1, pageSize));
        List<BillBatchRow> all = listRows(batch.getId(), status);
        List<BillBatchRow> page = new ArrayList<>();
        int from = (safePageNo - 1) * safePageSize;
        for (int i = from; i < all.size() && page.size() < safePageSize; i++) {
            page.add(all.get(i));
        }
        BillBatchVO vo = toVO(batch, page);
        attachWeakOverlapWarnings(batch, vo, page);
        attachChannelWarnings(vo, page);
        attachSourceIdentityWarnings(batch, vo, page);
        return vo;
    }

    private void attachSourceIdentityWarnings(BillBatch batch, BillBatchVO vo, List<BillBatchRow> rows) {
        if (vo == null || vo.getRows() == null || rows == null || batch == null) {
            return;
        }
        if (SOURCE_LOCAL_STRUCTURED.equals(batch.getSourceType())
                || SOURCE_RESTRICTED_COMMIT.equals(batch.getSourceType())
                || SOURCE_PERMIT_DERIVED.equals(batch.getSourceType())) {
            return;
        }
        Map<Integer, BillBatchRow> byRowNo = new HashMap<>();
        for (BillBatchRow row : rows) {
            if (row.getRowNo() != null) {
                byRowNo.put(row.getRowNo(), row);
            }
        }
        for (BillBatchRowVO rowVO : vo.getRows()) {
            BillBatchRow row = byRowNo.get(rowVO.getRowNo());
            if (row == null || row.getBillId() != null || StrUtil.isNotBlank(row.getSourceIdentityHash())
                    || !requiresSourceIdentity(row)) {
                continue;
            }
            String note = "旧草稿缺少规范来源身份，提交将待核；请按原件重新生成新草稿";
            rowVO.setWarningText(StrUtil.isBlank(rowVO.getWarningText())
                    ? note : rowVO.getWarningText() + "；" + note);
        }
    }

    private void attachChannelWarnings(BillBatchVO vo, List<BillBatchRow> rows) {
        if (vo == null || vo.getRows() == null || rows == null) {
            return;
        }
        Map<Integer, String> channelByRowNo = new HashMap<>();
        for (BillBatchRow row : rows) {
            if (row.getRowNo() != null) {
                channelByRowNo.put(row.getRowNo(), row.getSourceChannel());
            }
        }
        for (BillBatchRowVO rowVO : vo.getRows()) {
            if (rowVO.getWalletId() == null) {
                continue;
            }
            Integer required = requiredWalletType(channelByRowNo.get(rowVO.getRowNo()));
            if (required == null) {
                continue;
            }
            Wallet wallet = walletMapper.selectById(rowVO.getWalletId());
            if (wallet != null && !required.equals(wallet.getType())) {
                String note = "原件支付渠道与所选钱包类型不一致，提交将被拒绝；请选择同一资金轨道的钱包";
                rowVO.setWarningText(StrUtil.isBlank(rowVO.getWarningText())
                        ? note : rowVO.getWarningText() + "；" + note);
            } else if (wallet != null) {
                List<Wallet> sameTrack = walletMapper.selectList(new LambdaQueryWrapperX<Wallet>()
                        .eq(Wallet::getLedgerId, wallet.getLedgerId())
                        .eq(Wallet::getType, required)
                        .eq(Wallet::getStatus, 0));
                if (sameTrack.size() > 1) {
                    String note = "同一资金轨道存在多个钱包，缺少账户—钱包可信映射，提交将待核";
                    rowVO.setWarningText(StrUtil.isBlank(rowVO.getWarningText())
                            ? note : rowVO.getWarningText() + "；" + note);
                }
            }
        }
    }

    /**
     * 预览层展示限定窗口内的同方向同金额候选：最小脱敏信息（账单编号/时间/金额/删除标记），
     * 不含备注、账号或交易号。该告警不参与写入判定；已入账同源/删除同源仍在写前硬拦。
     */
    private void attachWeakOverlapWarnings(BillBatch batch, BillBatchVO vo, List<BillBatchRow> rows) {
        if (vo == null || vo.getRows() == null || vo.getRows().isEmpty() || rows == null) {
            return;
        }
        Map<Integer, String> sourceHashByRowNo = new HashMap<>();
        for (BillBatchRow row : rows) {
            if (row.getRowNo() != null) {
                sourceHashByRowNo.put(row.getRowNo(), row.getSourceRefHash());
            }
        }
        for (BillBatchRowVO rowVO : vo.getRows()) {
            if (rowVO.getAmount() == null || rowVO.getOccurredAt() == null
                    || rowVO.getDirection() == null || rowVO.getDirection() == 0) {
                continue;
            }
            LocalDateTime start = rowVO.getOccurredAt().minusDays(RECONCILE_WINDOW_DAYS);
            LocalDateTime end = rowVO.getOccurredAt().plusDays(RECONCILE_WINDOW_DAYS).plusSeconds(1);
            List<Bill> candidates;
            try {
                candidates = billMapper.selectSourceReconcileCandidates(
                        batch.getLedgerId(), start, end, 4);
            } catch (RuntimeException e) {
                continue;
            }
            String rowSourceHash = sourceHashByRowNo.get(rowVO.getRowNo());
            StringBuilder warning = new StringBuilder();
            int shown = 0;
            for (Bill bill : candidates) {
                if (!sameDirectionAndAmount(bill, rowVO.getDirection(), rowVO.getAmount())) {
                    continue;
                }
                String remarkText = bill.getRemark();
                String sourceSha = StrUtil.isBlank(remarkText) ? null : extractSourceSha(remarkText);
                if (sourceSha != null && sourceSha.equalsIgnoreCase(rowSourceHash)) {
                    continue;
                }
                if (shown > 0) {
                    warning.append('；');
                }
                warning.append("账单#").append(bill.getId()).append(' ')
                        .append(bill.getBillTime() == null ? "-" : bill.getBillTime())
                        .append(' ').append(bill.getAmount().toPlainString());
                if (Boolean.TRUE.equals(bill.getDeleted())) {
                    warning.append("（已删除）");
                }
                shown++;
                if (shown >= 3) {
                    break;
                }
            }
            if (shown > 0) {
                rowVO.setWarningText("限定窗口内同方向同金额候选（仅弱告警，请核对）："
                        + warning + "；确认不同后可继续提交");
            }
        }
    }

    private static boolean sameDirectionAndAmount(Bill bill, Integer direction, BigDecimal amount) {
        return bill.getType() != null && bill.getType().equals(direction)
                && bill.getAmount() != null && amount != null && bill.getAmount().compareTo(amount) == 0;
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public BillBatchVO prepare(BillBatchPrepareBO bo) {
        if (bo == null || bo.getBatchId() == null || bo.getExpectedVersion() == null || bo.getMappings() == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_ROW_INVALID);
        }
        BillBatch batch = lockOwned(bo.getBatchId());
        ensureNotStructured(batch);
        ensureNotPermitDerived(batch);
        ensureDraftUsable(batch);
        String requestKey = normalizeRequestKey(bo.getRequestKey());
        String requestHash = requestHash(bo.getExpectedVersion(), bo.getMappings());
        if (requestKey != null && requestKey.equals(batch.getLastRequestKey())) {
            if (!requestHash.equals(batch.getLastRequestHash())) {
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_PREPARE_CONFLICT);
            }
            return toVO(batch, firstPage(batch.getId()));
        }
        ensureVersion(batch, bo.getExpectedVersion());
        Map<Integer, BillBatchRow> rowMap = new HashMap<>();
        for (BillBatchRow row : listRows(batch.getId(), null)) {
            rowMap.put(row.getRowNo(), row);
        }
        boolean changed = false;
        for (BillBatchPrepareBO.Mapping mapping : bo.getMappings()) {
            if (mapping == null || mapping.getRowNo() == null) {
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_ROW_INVALID);
            }
            BillBatchRow row = rowMap.get(mapping.getRowNo());
            if (row == null) {
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_ROW_INVALID);
            }
            if (Boolean.TRUE.equals(row.getManualEdited())) {
                continue;
            }
            if (!isMappable(row)) {
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_ROW_INVALID);
            }
            if (mapping.getCategoryId() != null) {
                validateCategory(batch, row, mapping.getCategoryId());
            }
            if (mapping.getWalletId() != null) {
                validateWallet(batch, mapping.getWalletId());
            }
            if (!Objects.equals(row.getCategoryId(), mapping.getCategoryId())
                    || !Objects.equals(row.getWalletId(), mapping.getWalletId())) {
                row.setCategoryId(mapping.getCategoryId());
                row.setWalletId(mapping.getWalletId());
                updateReadyStatus(row);
                updateRowFields(row);
                changed = true;
            }
        }
        if (changed) {
            batch.setVersion(batch.getVersion() + 1);
        }
        batch.setLastRequestKey(requestKey);
        batch.setLastRequestHash(requestHash);
        refresh(batch);
        return toVO(batch, firstPage(batch.getId()));
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public BillBatchVO updateRow(BillBatchRowUpdateBO bo) {
        if (bo == null || bo.getBatchId() == null || bo.getRowId() == null || bo.getExpectedVersion() == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_ROW_INVALID);
        }
        BillBatch batch = lockOwned(bo.getBatchId());
        ensureNotStructured(batch);
        ensureNotPermitDerived(batch);
        ensureDraftUsable(batch);
        ensureVersion(batch, bo.getExpectedVersion());
        BillBatchRow row = billBatchRowMapper.selectById(bo.getRowId());
        if (row == null || !Objects.equals(row.getBatchId(), batch.getId())) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_ROW_INVALID);
        }
        if (!isMappable(row)) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_ROW_INVALID);
        }
        if (bo.getCategoryId() != null) {
            validateCategory(batch, row, bo.getCategoryId());
        }
        if (bo.getWalletId() != null) {
            validateWallet(batch, bo.getWalletId());
        }
        row.setCategoryId(bo.getCategoryId());
        row.setWalletId(bo.getWalletId());
        row.setManualEdited(true);
        updateReadyStatus(row);
        updateRowFields(row);
        batch.setVersion(batch.getVersion() + 1);
        refresh(batch);
        return toVO(batch, firstPage(batch.getId()));
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public BillBatchVO confirm(BillBatchConfirmBO bo) {
        if (bo == null || bo.getBatchId() == null || bo.getExpectedVersion() == null || StrUtil.isBlank(bo.getContentHash())) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_CONFIRM_HASH_STALE);
        }
        BillBatch batch = lockOwned(bo.getBatchId());
        ensureNotStructured(batch);
        ensureNotPermitDerived(batch);
        if (batch.getStatus() != null && batch.getStatus() == BATCH_SUBMITTED) {
            if (StrUtil.isNotBlank(batch.getReceipt())) {
                return toVO(batch, new ArrayList<>());
            }
        }
        if (parseApplyReceipt(batch) != null) {
            // 该批次已使用精确选集入账且未关批：网页全量确认不得覆盖 apply 回执或静默揽入后续 ready。
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_STATUS_INVALID);
        }
        ensureDraftUsable(batch);
        ensureVersion(batch, bo.getExpectedVersion());
        if (!bo.getContentHash().equals(batch.getContentHash())) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_CONFIRM_HASH_STALE);
        }
        List<BillBatchRow> rows = listRows(batch.getId(), null);
        List<BillBatchApplyBO.Item> items = new ArrayList<>();
        for (BillBatchRow row : rows) {
            // 已通过精确选集入账的行保留 billId；网页确认不得再次写入。
            if (row.getStatus() != null && row.getStatus() == ROW_READY && row.getBillId() == null) {
                BillBatchApplyBO.Item item = new BillBatchApplyBO.Item();
                item.setRowNo(row.getRowNo());
                item.setCategoryId(row.getCategoryId());
                item.setWalletId(row.getWalletId());
                items.add(item);
            }
        }
        List<BillBatchApplyBO.Item> external = new ArrayList<>();
        java.util.Set<Integer> selected = new java.util.HashSet<>();
        for (BillBatchApplyBO.Item item : items) {
            selected.add(item.getRowNo());
        }
        if (bo.getExternalExpenseRows() != null) {
            for (BillBatchApplyBO.Item item : bo.getExternalExpenseRows()) {
                if (item == null || item.getRowNo() == null || item.getCategoryId() == null
                        || item.getWalletId() == null || !selected.add(item.getRowNo())) {
                    throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_ROW_INVALID);
                }
                BillBatchRow row = rowByNo(rows, item.getRowNo());
                if (!isOwnerConfirmableExternalRow(row)) {
                    throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_ROW_INVALID);
                }
                external.add(item);
                items.add(item);
            }
        }
        List<BillBatchApplyBO.Item> wallets = new ArrayList<>();
        java.util.Set<Integer> walletSeen = new java.util.HashSet<>();
        if (bo.getConfirmedWalletRows() != null) {
            for (BillBatchApplyBO.Item item : bo.getConfirmedWalletRows()) {
                if (item == null || item.getRowNo() == null || item.getCategoryId() == null
                        || item.getWalletId() == null || !walletSeen.add(item.getRowNo())) {
                    throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_ROW_INVALID);
                }
                BillBatchRow row = rowByNo(rows, item.getRowNo());
                if (row == null || isOwnerConfirmableExternalRow(row)
                        || (!isUncommittedReady(row) && !isNeedsMapping(row))) {
                    throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_ROW_INVALID);
                }
                if (selected.add(item.getRowNo())) {
                    items.add(item);
                }
                wallets.add(item);
            }
        }
        if (items.isEmpty()) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_NOTHING_READY);
        }
        // 网页一次确认与 MCP 精确选集共用同一逐行资格/来源证据/事务写账/稳定回执路径。
        // requestKey 由批次+当前内容摘要稳定生成：同内容重试返回同一回执，不重复写账。
        BillBatchApplyBO applyBO = new BillBatchApplyBO();
        applyBO.setBatchId(batch.getId());
        applyBO.setExpectedVersion(bo.getExpectedVersion());
        applyBO.setContentHash(bo.getContentHash());
        applyBO.setRequestKey("web-" + DigestUtil.sha256Hex(
                batch.getId() + "|" + bo.getContentHash()).substring(0, 59));
        applyBO.setRows(items);
        applyBO.setExternalExpenseRows(external.isEmpty() ? null : external);
        applyBO.setConfirmedWalletRows(wallets.isEmpty() ? null : wallets);
        BillBatchApplyVO applied = applySelected(applyBO, false, Map.of(), false, true);
        if (applied.getSubmittedCount() == null || applied.getSubmittedCount() == 0) {
            // 零合格（例如全部已由其他批次提交/删除）：不写账、不关批，明确返回无可提交行。
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_NOTHING_READY);
        }
        BillBatch fresh = loadOwned(batch.getId());
        return toVO(fresh, firstPage(fresh.getId()));
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public BillBatchVO getReceipt(Long batchId) {
        BillBatch batch = loadOwned(batchId);
        ensureNotStructured(batch);
        return toVO(batch, new ArrayList<>());
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public PageResult<BillBatchSummaryVO> listBatches(Long ledgerId, PageParam pageParam, Integer status) {
        if (ledgerId == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_NOT_EXISTS);
        }
        ledgerService.validateLedgerOwner(ledgerId);
        int pageNo = pageParam == null || pageParam.getPageNo() == null ? 1 : Math.max(1, pageParam.getPageNo());
        int pageSize = pageParam == null || pageParam.getPageSize() == null ? 20
                : Math.min(100, Math.max(1, pageParam.getPageSize()));
        PageParam safe = new PageParam();
        safe.setPageNo(pageNo);
        safe.setPageSize(pageSize);
        LambdaQueryWrapperX<BillBatch> wrapper = new LambdaQueryWrapperX<>();
        wrapper.eq(BillBatch::getUserId, LoginUserContext.getUserId());
        wrapper.eq(BillBatch::getLedgerId, ledgerId);
        wrapper.eqIfPresent(BillBatch::getStatus, status);
        // 旧批次发现不投影 LOCAL_STRUCTURED / RESTRICTED_COMMIT；在数据库分页前过滤，避免隐藏批次占用 total/offset。
        // 兼容空 source_type（当前 schema NOT NULL，但保留判空以防历史/迁移数据）。
        wrapper.and(w -> w.isNull(BillBatch::getSourceType)
                .or().ne(BillBatch::getSourceType, SOURCE_LOCAL_STRUCTURED)
                .ne(BillBatch::getSourceType, SOURCE_RESTRICTED_COMMIT));
        wrapper.orderByDesc(BillBatch::getId);
        PageResult<BillBatch> page = billBatchMapper.selectPage(safe, wrapper);
        List<BillBatchSummaryVO> list = new ArrayList<>();
        for (BillBatch batch : page.getList()) {
            BillBatchSummaryVO vo = new BillBatchSummaryVO();
            vo.setId(batch.getId());
            vo.setLedgerId(batch.getLedgerId());
            vo.setSourceType(batch.getSourceType());
            vo.setSourceAccountAlias(batch.getSourceAccountAlias());
            vo.setStatus(batch.getStatus());
            vo.setVersion(batch.getVersion());
            vo.setContentHash(batch.getContentHash());
            vo.setTotalRows(batch.getTotalRows());
            vo.setReadyRows(batch.getReadyRows());
            vo.setPendingRows(batch.getPendingRows());
            vo.setExcludedRows(batch.getExcludedRows());
            vo.setExpiresTime(batch.getExpiresTime());
            vo.setSubmittedTime(batch.getSubmittedTime());
            vo.setCreateTime(batch.getCreateTime());
            list.add(vo);
        }
        return new PageResult<>(list, page.getTotal());
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS, readOnly = true)
    public List<BillSourceReconcileVO> reconcileSources(Long ledgerId, Long batchId, List<Integer> rowNos) {
        if (ledgerId == null || batchId == null) {
            throw new IllegalArgumentException("ledgerId/batchId 不能为空");
        }
        if (rowNos == null || rowNos.isEmpty()) {
            throw new IllegalArgumentException("rowNos 不能为空");
        }
        if (rowNos.size() > RECONCILE_MAX_ROWS) {
            throw new IllegalArgumentException("rowNos 不能超过 " + RECONCILE_MAX_ROWS + " 行");
        }
        Set<Integer> seen = new HashSet<>();
        for (Integer rowNo : rowNos) {
            if (rowNo == null || rowNo < 1) {
                throw new IllegalArgumentException("rowNo 必须为正整数");
            }
            if (!seen.add(rowNo)) {
                throw new IllegalArgumentException("rowNo 不能重复");
            }
        }
        BillBatch batch = loadOwned(batchId);
        ensureNotStructured(batch);
        if (!Objects.equals(batch.getLedgerId(), ledgerId)) {
            throw new IllegalArgumentException("batchId 不属于指定 ledgerId");
        }
        Map<Integer, BillBatchRow> rows = new HashMap<>();
        for (BillBatchRow row : listRows(batchId, null)) {
            if (row.getRowNo() != null) {
                rows.put(row.getRowNo(), row);
            }
        }
        List<BillSourceReconcileVO> result = new ArrayList<>();
        for (Integer rowNo : rowNos) {
            BillBatchRow row = rows.get(rowNo);
            if (row == null) {
                result.add(reconcileResult(rowNo, "ROW_NOT_FOUND", "行号不在当前批次", null));
            } else {
                result.add(reconcileRow(ledgerId, batch.getUserId(), row));
            }
        }
        return result;
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public BillBatchApplyVO applySelected(BillBatchApplyBO bo) {
        return applySelected(bo, false, Map.of(), false);
    }

    private BillBatchApplyVO applySelected(BillBatchApplyBO bo, boolean structured) {
        return applySelected(bo, structured, Map.of(), false);
    }

    /**
     * 精确选集核心：{@code structured=true} 仅供本类 {@link #submitStructured} 在内部批次上调用；
     * {@code restricted=true} 仅供本类 {@link #commitRestricted} 在受限补录内部批次上调用；
     * 旧 apply 入口一律两者皆 false，不得接管 LOCAL_STRUCTURED / RESTRICTED_COMMIT 批次。
     */
    private BillBatchApplyVO applySelected(BillBatchApplyBO bo, boolean structured,
                                           Map<String, ApprovedOverlap> allowedOverlaps, boolean restricted) {
        return applySelected(bo, structured, allowedOverlaps, restricted, false);
    }

    /**
     * 精确选集核心：{@code structured=true} 仅供本类 {@link #submitStructured} 在内部批次上调用；
     * {@code restricted=true} 仅供本类 {@link #commitRestricted} 在受限补录内部批次上调用；
     * 旧 apply 入口一律两者皆 false，不得接管 LOCAL_STRUCTURED / RESTRICTED_COMMIT 批次。
     * <p>{@code closeRegardless=true} 仅供网页确认：只写入合格 ready 行后即关批，未写入的待核行在逐行回执中明示，
     * 不静默吞掉其余合格行。MCP 精确选集保持原语义（未全部写清则批次仍为草稿）。
     */
    private BillBatchApplyVO applySelected(BillBatchApplyBO bo, boolean structured,
                                           Map<String, ApprovedOverlap> allowedOverlaps, boolean restricted,
                                           boolean closeRegardless) {
        if (bo == null || bo.getBatchId() == null || bo.getExpectedVersion() == null
                || StrUtil.isBlank(bo.getContentHash()) || bo.getRows() == null || bo.getRows().isEmpty()
                || bo.getRows().size() > APPLY_MAX_ROWS) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_ROW_INVALID);
        }
        String requestKey = normalizeApplyRequestKey(bo.getRequestKey());
        String payloadHash = applyPayloadHash(bo);
        BillBatch batch = lockOwned(bo.getBatchId());
        BillBatchPermit permit = null;
        if (structured) {
            if (!SOURCE_LOCAL_STRUCTURED.equals(batch.getSourceType())) {
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_STATUS_INVALID);
            }
        } else if (restricted) {
            if (!SOURCE_RESTRICTED_COMMIT.equals(batch.getSourceType())) {
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_STATUS_INVALID);
            }
        } else if (SOURCE_PERMIT_DERIVED.equals(batch.getSourceType())) {
            // 许可批次只能按许可语义入账：不得混用旧 UNKNOWN_TYPE 例外 scope。
            if (Boolean.TRUE.equals(bo.getAllowUnknownTypeException())) {
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_PERMIT_INVALID);
            }
            if (bo.getPermitTokenId() == null) {
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_PERMIT_INVALID);
            }
        } else if (SOURCE_LOCAL_STRUCTURED.equals(batch.getSourceType())
                || SOURCE_RESTRICTED_COMMIT.equals(batch.getSourceType())) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_STATUS_INVALID);
        }
        if (SOURCE_PERMIT_DERIVED.equals(batch.getSourceType())) {
            // 回执重放前先校验许可绑定（用户/账本/Token）：同 owner 的另一 Token 不得取得成功回执对象。
            permit = lockPermitForApply(batch, bo);
        }
        JSONObject existing = parseApplyReceipt(batch);
        if (existing != null) {
            if (requestKey.equals(existing.getStr("requestKey"))) {
                if (!payloadHash.equals(existing.getStr("payloadHash"))) {
                    throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_APPLY_REQUEST_CONFLICT);
                }
                // 同键同内容：返回同一稳定回执，不再写账单、不再改余额
                return applyVOFromReceipt(batch, existing);
            }
            // 一批只允许一次 apply；换键重试不得再写，必须复用原键或查询回执
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_APPLY_ALREADY_DONE);
        }
        if (StrUtil.isNotBlank(batch.getReceipt())) {
            // 非 apply 回执（例如站内 confirm）不得被覆盖
            ensureDraftUsable(batch);
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_STATUS_INVALID);
        }
        ensureDraftUsable(batch);
        ensureVersion(batch, bo.getExpectedVersion());
        if (!bo.getContentHash().equals(batch.getContentHash())) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_CONFIRM_HASH_STALE);
        }
        if (permit != null) {
            // 新写：许可必须仍有效、未过期，且签发后已登记别名范围未变化（防同源漏检）。
            ensurePermitActive(batch, permit);
        }
        Map<Integer, BillBatchApplyBO.Item> items = new HashMap<>();
        for (BillBatchApplyBO.Item item : bo.getRows()) {
            if (item == null || item.getRowNo() == null || item.getRowNo() < 1
                    || items.put(item.getRowNo(), item) != null) {
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_ROW_INVALID);
            }
        }
        java.util.Set<Integer> externalRowNos = new java.util.HashSet<>();
        if (bo.getExternalExpenseRows() != null) {
            for (BillBatchApplyBO.Item item : bo.getExternalExpenseRows()) {
                if (item == null || item.getRowNo() == null || item.getCategoryId() == null
                        || item.getWalletId() == null || !items.containsKey(item.getRowNo())
                        || !externalRowNos.add(item.getRowNo())) {
                    throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_ROW_INVALID);
                }
                BillBatchApplyBO.Item selected = items.get(item.getRowNo());
                if (!Objects.equals(selected.getCategoryId(), item.getCategoryId())
                        || !Objects.equals(selected.getWalletId(), item.getWalletId())) {
                    throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_ROW_INVALID);
                }
            }
        }
        java.util.Set<Integer> walletRowNos = new java.util.HashSet<>();
        if (bo.getConfirmedWalletRows() != null) {
            for (BillBatchApplyBO.Item item : bo.getConfirmedWalletRows()) {
                if (item == null || item.getRowNo() == null || item.getCategoryId() == null
                        || item.getWalletId() == null || !items.containsKey(item.getRowNo())
                        || externalRowNos.contains(item.getRowNo()) || !walletRowNos.add(item.getRowNo())) {
                    throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_ROW_INVALID);
                }
                BillBatchApplyBO.Item selected = items.get(item.getRowNo());
                if (!Objects.equals(selected.getCategoryId(), item.getCategoryId())
                        || !Objects.equals(selected.getWalletId(), item.getWalletId())) {
                    throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_ROW_INVALID);
                }
            }
        }
        List<BillBatchRow> rows = listRows(batch.getId(), null);
        List<Integer> unspecifiedReady = new ArrayList<>();
        for (BillBatchRow row : rows) {
            if (isUncommittedReady(row) && !items.containsKey(row.getRowNo())) {
                unspecifiedReady.add(row.getRowNo());
            }
        }
        if (!unspecifiedReady.isEmpty()) {
            // 不自动关批遗失：存在未指定的 ready 时整次拒绝，不做任何批次/账单写入
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_APPLY_SELECTION_INCOMPLETE,
                    rowNoText(unspecifiedReady));
        }
        boolean allowException = Boolean.TRUE.equals(bo.getAllowUnknownTypeException());
        Map<Integer, BillBatchPermitRow> permitRows = Map.of();
        if (permit != null) {
            permitRows = verifyPermitSelection(permit, items.keySet());
        }
        List<ApplyEligible> eligible = new ArrayList<>();
        List<BillBatchApplyVO.RowResult> results = new ArrayList<>();
        for (BillBatchApplyBO.Item item : bo.getRows()) {
            ApplyDecision decision = decideApplyRow(batch, rowByNo(rows, item.getRowNo()), item, allowException,
                    allowedOverlaps, permitRows.get(item.getRowNo()), false, structured || restricted,
                    externalRowNos.contains(item.getRowNo()), walletRowNos.contains(item.getRowNo()));
            results.add(decision.result);
            if (decision.eligible != null) {
                eligible.add(decision.eligible);
            }
        }
        results.sort(Comparator.comparing(BillBatchApplyVO.RowResult::getRowNo));
        if (permit != null && eligible.size() != results.size()) {
            // 一次性许可要求全部选集行同时合格；任一行不满足即整批不写（不消耗许可、不改余额）。
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_PERMIT_ROW_REJECTED);
        }
        if (eligible.isEmpty()) {
            // 零合格：不写账单、不改批次状态/版本/回执，草稿保持可继续处理
            BillBatchApplyVO vo = new BillBatchApplyVO();
            vo.setBatchId(batch.getId());
            vo.setLedgerId(batch.getLedgerId());
            vo.setStatus(batch.getStatus());
            vo.setVersion(batch.getVersion());
            vo.setContentHash(batch.getContentHash());
            vo.setRequestKey(requestKey);
            vo.setClosed(false);
            vo.setSubmittedCount(0);
            vo.setIncomeAmount(MoneyUtils.priceScale(BigDecimal.ZERO));
            vo.setExpenseAmount(MoneyUtils.priceScale(BigDecimal.ZERO));
            vo.setRows(results);
            return vo;
        }
        BigDecimal income = BigDecimal.ZERO;
        BigDecimal expense = BigDecimal.ZERO;
        try {
            for (ApplyEligible target : eligible) {
                BillBatchRow row = target.row;
                BillBO billBO = new BillBO();
                billBO.setLedgerId(batch.getLedgerId());
                billBO.setWalletId(target.walletId);
                billBO.setCategoryId(target.categoryId);
                billBO.setType(row.getDirection());
                billBO.setAmount(row.getAmount());
                billBO.setBillTime(row.getOccurredAt());
                billBO.setRemark(remark(row));
                billBO.setExcludeFromBudget(0);
                billBO.setExcludeFromStat(0);
                billBO.setSourceType(2);
                Long billId = billService.createImportedBill(billBO);
                target.billId = billId;
                target.result.setResult(APPLY_RESULT_WRITTEN);
                target.result.setReasonCode(APPLY_REASON_COMMITTED);
                target.result.setReasonText(APPLY_WRITTEN_REASON_TEXT);
                target.result.setBillId(billId);
                row.setCategoryId(target.categoryId);
                row.setWalletId(target.walletId);
                row.setBillId(billId);
                row.setCommittedSourceKey(target.committedSourceKey);
                row.setCanonicalCommittedKey(StrUtil.isBlank(row.getSourceIdentityHash()) ? null
                        : DigestUtil.sha256Hex(batch.getUserId() + "|" + batch.getLedgerId()
                        + "|" + row.getSourceIdentityHash()));
                row.setStatus(ROW_READY);
                row.setReasonCode(APPLY_REASON_COMMITTED);
                row.setReasonText("已通过精确选集入账");
                updateRowFields(row);
                if (row.getDirection() != null && row.getDirection() == DIR_INCOME) {
                    income = income.add(row.getAmount());
                } else if (row.getDirection() != null && row.getDirection() == DIR_EXPENSE) {
                    expense = expense.add(row.getAmount());
                }
            }
            if (permit != null) {
                // 跨许可同源原子争抢：消费时写入唯一 canonical 键；并发/重复在数据库侧拒绝并整笔回滚。
                for (BillBatchPermitRow permitRow : permitRows.values()) {
                    permitRow.setConsumedCanonicalKey(permitRow.getCanonicalSourceKey());
                    billBatchPermitRowMapper.updateById(permitRow);
                }
            }
        } catch (DuplicateKeyException e) {
            // 来源唯一约束兜底：整组回滚（含钱包余额与已写行）
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_SOURCE_DUPLICATE);
        }
        boolean fullyClosed = true;
        for (BillBatchRow row : rows) {
            if (row.getStatus() != null && row.getStatus() == ROW_EXCLUDED) {
                continue;
            }
            if (row.getBillId() == null) {
                fullyClosed = false;
                break;
            }
        }
        boolean closed = closeRegardless || fullyClosed;
        LocalDateTime submittedTime = LocalDateTime.now();
        if (permit != null) {
            // 许可消费与账单/钱包/来源唯一键/批次状态/回执同一事务：失败一起回滚。
            permit.setStatus(PERMIT_STATUS_CONSUMED);
            permit.setConsumedTime(submittedTime);
            billBatchPermitMapper.updateById(permit);
        }
        batch.setVersion(batch.getVersion() + 1);
        Map<String, Object> receipt = new LinkedHashMap<>();
        receipt.put("type", APPLY_RECEIPT_TYPE);
        receipt.put("requestKey", requestKey);
        receipt.put("payloadHash", payloadHash);
        receipt.put("batchId", batch.getId());
        receipt.put("ledgerId", batch.getLedgerId());
        receipt.put("version", batch.getVersion());
        receipt.put("submittedCount", eligible.size());
        receipt.put("incomeAmount", MoneyUtils.priceScale(income).toPlainString());
        receipt.put("expenseAmount", MoneyUtils.priceScale(expense).toPlainString());
        receipt.put("currency", "CNY");
        receipt.put("submittedTime", submittedTime.toString());
        receipt.put("closed", closed);
        receipt.put("fmt", APPLY_RECEIPT_FORMAT);
        putCompactApplyRows(receipt, results);
        String receiptJson = JSONUtil.toJsonStr(receipt);
        if (receiptJson.getBytes(StandardCharsets.UTF_8).length >= APPLY_RECEIPT_MAX_BYTES) {
            // 存前安全容量检查：超出硬上界时整组事务回滚，不截断、不只存计数、不降级
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_APPLY_RECEIPT_TOO_LARGE);
        }
        batch.setReceipt(receiptJson);
        if (closed) {
            batch.setStatus(BATCH_SUBMITTED);
            batch.setSubmittedTime(submittedTime);
        }
        refresh(batch);
        return applyVOFromReceipt(batch, parseApplyReceipt(batch));
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public BillBatchApplyVO getApplyReceipt(Long batchId, String requestKey) {        BillBatch batch = loadOwned(batchId);
        if (SOURCE_LOCAL_STRUCTURED.equals(batch.getSourceType())
                || SOURCE_RESTRICTED_COMMIT.equals(batch.getSourceType())) {
            // 旧精确选集回执入口不得读取本地整理/受限补录批次；按不存在处理，避免暴露该来源
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_APPLY_RECEIPT_NOT_FOUND);
        }
        JSONObject receipt = parseApplyReceipt(batch);
        if (receipt == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_APPLY_RECEIPT_NOT_FOUND);
        }
        String key = requestKey == null ? "" : requestKey.trim();
        if (!key.isEmpty() && !key.equals(receipt.getStr("requestKey"))) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_APPLY_RECEIPT_NOT_FOUND);
        }
        return applyVOFromReceipt(batch, receipt);
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public boolean isPermitDerivedBatch(Long batchId) {
        if (batchId == null) {
            return false;
        }
        BillBatch batch = billBatchMapper.selectById(batchId);
        return batch != null && SOURCE_PERMIT_DERIVED.equals(batch.getSourceType());
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public BillBatchApplyVO submitStructured(StructuredBillSubmitBO bo) {
        if (bo == null || bo.getLedgerId() == null || bo.getRows() == null || bo.getRows().isEmpty()
                || bo.getRows().size() > STRUCTURED_MAX_ROWS) {
            throw new IllegalArgumentException("结构化记录必须为 1~" + STRUCTURED_MAX_ROWS + " 行");
        }
        ledgerService.validateLedgerOwner(bo.getLedgerId());
        Long userId = LoginUserContext.getUserId();
        String requestKey = normalizeStructuredRequestKey(bo.getRequestKey());
        String platform = normalizeStructuredPlatform(bo.getSourcePlatform());
        String accountRef = normalizeStructuredAccountRef(bo.getSourceAccountRef());
        String alias = platform + ":" + accountRef;
        if (alias.length() > 64) {
            throw new IllegalArgumentException("来源平台与账户命名空间合计不能超过 64 个字符");
        }

        List<BillBatchRow> prepared = new ArrayList<>();
        Set<String> seenSourceRefs = new HashSet<>();
        StringBuilder canonical = new StringBuilder();
        canonical.append(SOURCE_LOCAL_STRUCTURED).append("|v2|");
        appendStructuredField(canonical, String.valueOf(bo.getLedgerId()));
        appendStructuredField(canonical, platform);
        appendStructuredField(canonical, accountRef);
        appendStructuredField(canonical, String.valueOf(bo.getRows().size()));
        for (StructuredBillSubmitBO.Item item : bo.getRows()) {
            if (item == null) {
                throw new IllegalArgumentException("records 每项必须是对象");
            }
            if (item.getOccurredAt() == null) {
                throw new IllegalArgumentException("每条记录必须提供交易时间");
            }
            Integer direction = item.getDirection();
            if (direction == null || (direction != DIR_EXPENSE && direction != DIR_INCOME)) {
                throw new IllegalArgumentException("仅支持普通收入或支出；退款/划转/借贷/理财等非普通行请勿提交");
            }
            if (item.getCurrency() == null || !"CNY".equalsIgnoreCase(item.getCurrency().trim())) {
                throw new IllegalArgumentException("仅支持人民币（currency 必须为 CNY）");
            }
            BigDecimal amount = normalizeStructuredAmount(item.getAmount());
            if (item.getCategoryId() == null || item.getWalletId() == null) {
                throw new IllegalArgumentException("每条记录必须提供分类和钱包");
            }
            String sourceRef = normalizeStructuredSourceRef(item.getSourceRef());
            if (!seenSourceRefs.add(sourceRef)) {
                throw new IllegalArgumentException("同一请求内来源交易身份不能重复");
            }
            String remark = normalizeStructuredRemark(item.getRemark());
            BillBatchRow row = new BillBatchRow();
            row.setUserId(userId);
            row.setLedgerId(bo.getLedgerId());
            row.setRowNo(prepared.size() + 1);
            row.setSourceType(SOURCE_LOCAL_STRUCTURED);
            row.setSourceRefHash(structuredSourceRefHash(platform, accountRef, sourceRef));
            row.setSourceAccountAlias(alias);
            row.setOccurredAt(item.getOccurredAt());
            row.setDirection(direction);
            row.setAmount(amount);
            row.setSummary("本地整理/" + platform + "/" + (direction == DIR_INCOME ? "收入" : "支出"));
            row.setSourceRemark(remark);
            row.setStatus(ROW_READY);
            row.setReasonCode("READY");
            row.setReasonText("本地整理普通收支，可直接入账");
            row.setCategoryId(item.getCategoryId());
            row.setWalletId(item.getWalletId());
            row.setManualEdited(false);
            int index = prepared.size();
            prepared.add(row);
            appendStructuredField(canonical, String.valueOf(index));
            appendStructuredField(canonical, row.getOccurredAt().toString());
            appendStructuredField(canonical, amount.toPlainString());
            appendStructuredField(canonical, String.valueOf(direction));
            appendStructuredField(canonical, "CNY");
            appendStructuredField(canonical, String.valueOf(row.getCategoryId()));
            appendStructuredField(canonical, String.valueOf(row.getWalletId()));
            appendStructuredField(canonical, sourceRef);
            appendStructuredField(canonical, remark == null ? "" : remark);
        }
        String canonicalText = canonical.toString();
        if (canonicalText.getBytes(StandardCharsets.UTF_8).length > STRUCTURED_MAX_PAYLOAD_BYTES) {
            throw new IllegalArgumentException("结构化载荷超过 64KiB 上限");
        }
        String inputHash = DigestUtil.sha256Hex(canonicalText);

        BillBatch existed = billBatchMapper.selectOne(new LambdaQueryWrapperX<BillBatch>()
                .eq(BillBatch::getUserId, userId)
                .eq(BillBatch::getLedgerId, bo.getLedgerId())
                .eq(BillBatch::getRequestKey, requestKey));
        if (existed != null) {
            return replayStructured(existed, inputHash);
        }

        BillBatch batch = new BillBatch();
        batch.setUserId(userId);
        batch.setLedgerId(bo.getLedgerId());
        batch.setSourceType(SOURCE_LOCAL_STRUCTURED);
        batch.setSourceAccountAlias(alias);
        batch.setRequestKey(requestKey);
        batch.setInputHash(inputHash);
        batch.setContentHash("");
        batch.setStatus(BATCH_DRAFT);
        batch.setVersion(1);
        batch.setTotalRows(prepared.size());
        batch.setReadyRows(0);
        batch.setPendingRows(prepared.size());
        batch.setExcludedRows(0);
        batch.setIncomeAmount(BigDecimal.ZERO);
        batch.setExpenseAmount(BigDecimal.ZERO);
        batch.setUnknownAmount(BigDecimal.ZERO);
        batch.setExpiresTime(LocalDateTime.now().plusDays(EXPIRE_DAYS));
        try {
            billBatchMapper.insert(batch);
        } catch (DuplicateKeyException e) {
            BillBatch raced = billBatchMapper.selectOne(new LambdaQueryWrapperX<BillBatch>()
                    .eq(BillBatch::getUserId, userId)
                    .eq(BillBatch::getLedgerId, bo.getLedgerId())
                    .eq(BillBatch::getRequestKey, requestKey)
                    .last("FOR UPDATE"));
            if (raced != null) {
                return replayStructured(raced, inputHash);
            }
            throw e;
        }
        for (BillBatchRow row : prepared) {
            row.setBatchId(batch.getId());
            billBatchRowMapper.insert(row);
        }
        refresh(batch);

        BillBatchApplyBO applyBO = new BillBatchApplyBO();
        applyBO.setBatchId(batch.getId());
        applyBO.setExpectedVersion(batch.getVersion());
        applyBO.setContentHash(batch.getContentHash());
        applyBO.setRequestKey(requestKey);
        List<BillBatchApplyBO.Item> items = new ArrayList<>();
        for (BillBatchRow row : prepared) {
            BillBatchApplyBO.Item item = new BillBatchApplyBO.Item();
            item.setRowNo(row.getRowNo());
            item.setCategoryId(row.getCategoryId());
            item.setWalletId(row.getWalletId());
            items.add(item);
        }
        applyBO.setRows(items);
        BillBatchApplyVO result = applySelected(applyBO, true);
        if (result.getSubmittedCount() == null || result.getSubmittedCount() == 0) {
            // 零合格（例如全部历史重复）：不写账单/余额，但仍持久化最小逐行回执，保证同键可找回。
            JSONObject zeroReceipt = persistStructuredZeroReceipt(batch, result, inputHash);
            return applyVOFromReceipt(batch, zeroReceipt);
        }
        return result;
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public BillBatchApplyVO getStructuredReceipt(Long ledgerId, String requestKey) {
        if (ledgerId == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_APPLY_RECEIPT_NOT_FOUND);
        }
        ledgerService.validateLedgerOwner(ledgerId);
        String key = requestKey == null ? "" : requestKey.trim();
        if (key.isEmpty() || key.length() > 64) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_APPLY_RECEIPT_NOT_FOUND);
        }
        BillBatch batch = billBatchMapper.selectOne(new LambdaQueryWrapperX<BillBatch>()
                .eq(BillBatch::getUserId, LoginUserContext.getUserId())
                .eq(BillBatch::getLedgerId, ledgerId)
                .eq(BillBatch::getRequestKey, key));
        if (batch == null || !SOURCE_LOCAL_STRUCTURED.equals(batch.getSourceType())) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_APPLY_RECEIPT_NOT_FOUND);
        }
        JSONObject receipt = parseApplyReceipt(batch);
        if (receipt == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_APPLY_RECEIPT_NOT_FOUND);
        }
        return applyVOFromReceipt(batch, receipt);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public BillBatchApplyVO commitRestricted(RestrictedBillCommitManifest.Manifest manifest) {
        if (manifest == null || manifest.entries == null || manifest.entries.isEmpty()
                || manifest.sha256 == null || manifest.sha256.isEmpty()
                || manifest.expiresAt == null || !manifest.expiresAt.isAfter(LocalDateTime.now())) {
            throw restrictedRejected();
        }
        Long userId = LoginUserContext.getUserId();
        if (userId == null) {
            throw restrictedRejected();
        }
        ledgerService.validateLedgerOwner(manifest.ledgerId);

        BillBatch existed = billBatchMapper.selectOne(new LambdaQueryWrapperX<BillBatch>()
                .eq(BillBatch::getUserId, userId)
                .eq(BillBatch::getLedgerId, manifest.ledgerId)
                .eq(BillBatch::getRequestKey, manifest.requestKey));
        if (existed != null) {
            return replayRestricted(billBatchMapper.selectByIdForUpdate(existed.getId()), manifest);
        }

        // 固定锁顺序：来源批次（升序）→ 来源行（批次内行号升序）→ 候选账单范围 → 钱包（升序）→ 内部批次。
        Map<Long, BillBatch> batches = new TreeMap<>();
        for (RestrictedBillCommitManifest.Entry entry : manifest.entries) {
            batches.putIfAbsent(entry.sourceBatchId, null);
        }
        for (Long batchId : batches.keySet()) {
            BillBatch sourceBatch = billBatchMapper.selectByIdForUpdate(batchId);
            if (sourceBatch != null && (!Objects.equals(sourceBatch.getUserId(), userId)
                    || !Objects.equals(sourceBatch.getLedgerId(), manifest.ledgerId))) {
                // 批次归属/账本绑定错误属于外部边界错误，整次拒绝
                throw restrictedRejected();
            }
            batches.put(batchId, sourceBatch);
        }

        Map<Integer, RowOutcome> outcomes = new HashMap<>();
        List<VerifiedRestrictedEntry> verified = new ArrayList<>();
        for (int i = 0; i < manifest.entries.size(); i++) {
            RestrictedBillCommitManifest.Entry entry = manifest.entries.get(i);
            int rowNo = i + 1;
            BillBatch sourceBatch = batches.get(entry.sourceBatchId);
            if (sourceBatch == null) {
                outcomes.put(rowNo, RowOutcome.notEligible("SOURCE_BATCH_MISSING",
                        "清单引用的来源批次不存在或已删除"));
                verified.add(new VerifiedRestrictedEntry(entry, null));
                continue;
            }
            BillBatchRow row = billBatchRowMapper.selectByBatchIdAndRowNoForUpdate(
                    entry.sourceBatchId, entry.sourceRowNo);
            if (row == null) {
                outcomes.put(rowNo, RowOutcome.notEligible("ROW_MISSING",
                        "清单引用的来源行不存在或已删除"));
                verified.add(new VerifiedRestrictedEntry(entry, null));
                continue;
            }
            if (!Objects.equals(row.getUserId(), userId)
                    || !Objects.equals(row.getLedgerId(), manifest.ledgerId)) {
                // 来源行归属/账本绑定错误属于外部边界错误，整次拒绝
                throw restrictedRejected();
            }
            if (!matchesRestrictedEntry(row, entry)) {
                outcomes.put(rowNo, RowOutcome.notEligible("EVIDENCE_CHANGED",
                        "来源行金额、时间、方向或来源指纹与已批准清单不一致"));
                verified.add(new VerifiedRestrictedEntry(entry, row));
                continue;
            }
            RowOutcome outcome = RestrictedBillCommitManifest.KIND_A1.equals(entry.kind)
                    ? verifyA1(sourceBatch, row, entry, userId, manifest.ledgerId)
                    : verifyReward(sourceBatch, row, entry);
            outcomes.put(rowNo, outcome);
            verified.add(new VerifiedRestrictedEntry(entry, row));
        }

        // 日汇总覆盖扫描：只锁定范围并给出组级业务阻断，不因可预期证据不足整批抛错。
        Map<String, RowOutcome> coverageBlocked = verifyNoDailyCoverage(manifest, userId);
        for (int i = 0; i < manifest.entries.size(); i++) {
            RestrictedBillCommitManifest.Entry entry = manifest.entries.get(i);
            if (!RestrictedBillCommitManifest.KIND_REWARD.equals(entry.kind)) {
                continue;
            }
            String key = entry.sourceBatchId + "|" + entry.sourceRowNo;
            RowOutcome blocked = coverageBlocked.get(key);
            if (blocked != null && outcomes.get(i + 1).eligible) {
                outcomes.put(i + 1, blocked);
            }
        }

        // 钱包校验：仅对仍合格的行加锁；钱包缺失/改型/非真钱按行待核，不整批抛错。
        Set<Long> walletIds = new TreeSet<>();
        for (int i = 0; i < manifest.entries.size(); i++) {
            if (outcomes.get(i + 1).eligible) {
                walletIds.add(manifest.entries.get(i).walletId);
            }
        }
        Map<Long, Wallet> wallets = new HashMap<>();
        for (Long walletId : walletIds) {
            Wallet wallet = walletMapper.selectByIdForUpdate(walletId);
            if (wallet != null && Objects.equals(wallet.getLedgerId(), manifest.ledgerId)
                    && (wallet.getStatus() == null || wallet.getStatus() == 0)) {
                wallets.put(walletId, wallet);
            }
        }
        for (int i = 0; i < manifest.entries.size(); i++) {
            RestrictedBillCommitManifest.Entry entry = manifest.entries.get(i);
            RowOutcome current = outcomes.get(i + 1);
            if (!current.eligible) {
                continue;
            }
            Wallet wallet = wallets.get(entry.walletId);
            if (wallet == null) {
                outcomes.put(i + 1, RowOutcome.notEligible("WALLET_NOT_ELIGIBLE",
                        "目标钱包不存在、不属于该账本或已关闭"));
                continue;
            }
            if (RestrictedBillCommitManifest.KIND_REWARD.equals(entry.kind)
                    && !isRealMoneyWallet(wallet, entry.expectedSourceType)) {
                outcomes.put(i + 1, RowOutcome.notEligible("WALLET_NOT_ELIGIBLE",
                        "目标钱包不满足真钱/来源平台要求"));
            }
        }

        // 活动奖励的生产前门槛：现有数据能力无法用服务端权威证据排除“不等额历史日汇总”覆盖，
        // 因此在有新的核准覆盖证据前，所有仍合格的奖励行一律按行待核（fail closed），不写账。
        for (int i = 0; i < manifest.entries.size(); i++) {
            if (RestrictedBillCommitManifest.KIND_REWARD.equals(manifest.entries.get(i).kind)
                    && outcomes.get(i + 1).eligible) {
                outcomes.put(i + 1, RowOutcome.notEligible("COVERAGE_UNPROVEN",
                        "历史日汇总覆盖缺少服务端权威证据，暂不入账"));
            }
        }

        BillBatch batch = new BillBatch();
        batch.setUserId(userId);
        batch.setLedgerId(manifest.ledgerId);
        batch.setSourceType(SOURCE_RESTRICTED_COMMIT);
        batch.setSourceAccountAlias(RESTRICTED_ALIAS);
        batch.setRequestKey(manifest.requestKey);
        batch.setInputHash(manifest.sha256);
        batch.setContentHash("");
        batch.setStatus(BATCH_DRAFT);
        batch.setVersion(1);
        batch.setTotalRows(verified.size());
        batch.setReadyRows(0);
        batch.setPendingRows(verified.size());
        batch.setExcludedRows(0);
        batch.setIncomeAmount(BigDecimal.ZERO);
        batch.setExpenseAmount(BigDecimal.ZERO);
        batch.setUnknownAmount(BigDecimal.ZERO);
        batch.setExpiresTime(LocalDateTime.now().plusDays(EXPIRE_DAYS));
        try {
            billBatchMapper.insert(batch);
        } catch (DuplicateKeyException e) {
            BillBatch raced = billBatchMapper.selectOne(new LambdaQueryWrapperX<BillBatch>()
                    .eq(BillBatch::getUserId, userId)
                    .eq(BillBatch::getLedgerId, manifest.ledgerId)
                    .eq(BillBatch::getRequestKey, manifest.requestKey)
                    .last("FOR UPDATE"));
            if (raced != null) {
                return replayRestricted(raced, manifest);
            }
            throw e;
        }

        List<BillBatchApplyBO.Item> items = new ArrayList<>();
        int rowNo = 1;
        for (VerifiedRestrictedEntry target : verified) {
            RestrictedBillCommitManifest.Entry entry = target.entry;
            BillBatchRow source = target.row;
            RowOutcome outcome = outcomes.get(rowNo);
            BillBatchRow row = new BillBatchRow();
            row.setBatchId(batch.getId());
            row.setUserId(userId);
            row.setLedgerId(manifest.ledgerId);
            row.setRowNo(rowNo);
            row.setSourceType(entry.expectedSourceType);
            row.setSourceRefHash(entry.sourceRefHash);
            row.setSourceAccountAlias(source == null || StrUtil.isBlank(source.getSourceAccountAlias())
                    ? RESTRICTED_ALIAS : source.getSourceAccountAlias());
            row.setOccurredAt(entry.expectedOccurredAt);
            row.setDirection(entry.expectedDirection);
            row.setAmount(entry.expectedAmount);
            row.setSummary(entry.expectedSummary);
            row.setSourceRemark(source == null ? null : source.getSourceRemark());
            row.setStatus(outcome.eligible ? ROW_READY : ROW_PENDING);
            row.setReasonCode(outcome.eligible ? "READY" : outcome.reasonCode);
            row.setReasonText(outcome.eligible ? "已批准受限补录，可提交" : outcome.reasonText);
            row.setCategoryId(outcome.eligible ? entry.categoryId : null);
            row.setWalletId(outcome.eligible ? entry.walletId : null);
            row.setManualEdited(false);
            row.setBillId(null);
            row.setCommittedSourceKey(null);
            billBatchRowMapper.insert(row);
            if (outcome.eligible) {
                BillBatchApplyBO.Item item = new BillBatchApplyBO.Item();
                item.setRowNo(row.getRowNo());
                item.setCategoryId(entry.categoryId);
                item.setWalletId(entry.walletId);
                items.add(item);
            }
            rowNo++;
        }
        refresh(batch);

        BillBatchApplyVO applied = null;
        if (!items.isEmpty()) {
            BillBatchApplyBO applyBO = new BillBatchApplyBO();
            applyBO.setBatchId(batch.getId());
            applyBO.setExpectedVersion(batch.getVersion());
            applyBO.setContentHash(batch.getContentHash());
            applyBO.setRequestKey(manifest.requestKey);
            applyBO.setRows(items);
            applied = applySelected(applyBO, false, buildAllowedOverlaps(manifest, outcomes), true);
        }

        BillBatch current = billBatchMapper.selectById(batch.getId());
        if (current == null) {
            throw restrictedRejected();
        }
        refresh(current);
        List<BillBatchRow> currentRows = listRows(current.getId(), null);
        boolean closed = !currentRows.isEmpty() && currentRows.stream().allMatch(r -> r.getBillId() != null);
        int submitted = applied == null || applied.getSubmittedCount() == null ? 0 : applied.getSubmittedCount();
        BigDecimal income = applied == null || applied.getIncomeAmount() == null
                ? BigDecimal.ZERO : applied.getIncomeAmount();
        BigDecimal expense = applied == null || applied.getExpenseAmount() == null
                ? BigDecimal.ZERO : applied.getExpenseAmount();
        List<BillBatchApplyVO.RowResult> complete = buildCompleteResults(currentRows, outcomes, applied);
        return persistRestrictedReceipt(current, complete, submitted, income, expense, closed, manifest);
    }

    private Map<String, ApprovedOverlap> buildAllowedOverlaps(RestrictedBillCommitManifest.Manifest manifest,
                                                              Map<Integer, RowOutcome> outcomes) {
        Map<String, ApprovedOverlap> allowed = new HashMap<>();
        for (int i = 0; i < manifest.entries.size(); i++) {
            RestrictedBillCommitManifest.Entry entry = manifest.entries.get(i);
            if (RestrictedBillCommitManifest.KIND_A1.equals(entry.kind) && outcomes.get(i + 1).eligible) {
                allowed.put(entry.sourceRefHash,
                        new ApprovedOverlap(entry.existingBillId, entry.existingSourceRefHash));
            }
        }
        return allowed;
    }

    private List<BillBatchApplyVO.RowResult> buildCompleteResults(List<BillBatchRow> rows,
                                                                  Map<Integer, RowOutcome> outcomes,
                                                                  BillBatchApplyVO applied) {
        Map<Integer, BillBatchApplyVO.RowResult> appliedByRow = new HashMap<>();
        if (applied != null && applied.getRows() != null) {
            for (BillBatchApplyVO.RowResult result : applied.getRows()) {
                appliedByRow.put(result.getRowNo(), result);
            }
        }
        List<BillBatchApplyVO.RowResult> complete = new ArrayList<>();
        for (BillBatchRow row : rows) {
            RowOutcome outcome = outcomes.get(row.getRowNo());
            if (outcome == null) {
                throw restrictedRejected();
            }
            if (outcome.eligible) {
                BillBatchApplyVO.RowResult result = appliedByRow.get(row.getRowNo());
                if (result == null) {
                    throw restrictedRejected();
                }
                complete.add(result);
            } else {
                complete.add(resultForOutcome(row.getRowNo(), outcome));
            }
        }
        complete.sort(Comparator.comparing(BillBatchApplyVO.RowResult::getRowNo));
        return complete;
    }

    private BillBatchApplyVO persistRestrictedReceipt(BillBatch batch, List<BillBatchApplyVO.RowResult> rows,
                                                      int submittedCount, BigDecimal income, BigDecimal expense,
                                                      boolean closed,
                                                      RestrictedBillCommitManifest.Manifest manifest) {
        Map<String, Object> receipt = new LinkedHashMap<>();
        receipt.put("type", APPLY_RECEIPT_TYPE);
        receipt.put("requestKey", manifest.requestKey);
        receipt.put("payloadHash", manifest.sha256);
        receipt.put("batchId", batch.getId());
        receipt.put("ledgerId", batch.getLedgerId());
        receipt.put("version", batch.getVersion());
        receipt.put("submittedCount", submittedCount);
        receipt.put("incomeAmount", MoneyUtils.priceScale(income).toPlainString());
        receipt.put("expenseAmount", MoneyUtils.priceScale(expense).toPlainString());
        receipt.put("currency", "CNY");
        receipt.put("submittedTime", LocalDateTime.now().toString());
        receipt.put("closed", closed);
        receipt.put("fmt", APPLY_RECEIPT_FORMAT);
        putCompactApplyRows(receipt, rows);
        String receiptJson = JSONUtil.toJsonStr(receipt);
        if (receiptJson.getBytes(StandardCharsets.UTF_8).length >= APPLY_RECEIPT_MAX_BYTES) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_APPLY_RECEIPT_TOO_LARGE);
        }
        batch.setReceipt(receiptJson);
        if (closed) {
            batch.setStatus(BATCH_SUBMITTED);
            batch.setSubmittedTime(LocalDateTime.now());
        } else {
            batch.setStatus(BATCH_DRAFT);
        }
        billBatchMapper.updateById(batch);
        return applyVOFromReceipt(batch, JSONUtil.parseObj(receiptJson));
    }

    private static BillBatchApplyVO.RowResult resultForOutcome(int rowNo, RowOutcome outcome) {
        BillBatchApplyVO.RowResult result = new BillBatchApplyVO.RowResult();
        result.setRowNo(rowNo);
        result.setResult(outcome.result);
        result.setReasonCode(outcome.reasonCode);
        result.setReasonText(outcome.reasonText);
        result.setBillId(null);
        return result;
    }

    private static boolean matchesRestrictedEntry(BillBatchRow row, RestrictedBillCommitManifest.Entry entry) {
        return Objects.equals(row.getRowNo(), entry.sourceRowNo)
                && Objects.equals(row.getSourceRefHash(), entry.sourceRefHash)
                && Objects.equals(row.getSourceType(), entry.expectedSourceType)
                && Objects.equals(row.getSummary(), entry.expectedSummary)
                && Objects.equals(row.getOccurredAt(), entry.expectedOccurredAt)
                && Objects.equals(row.getDirection(), entry.expectedDirection)
                && row.getAmount() != null && row.getAmount().compareTo(entry.expectedAmount) == 0;
    }


    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public BillBatchApplyVO getRestrictedReceipt(Long ledgerId, String requestKey, String inputHash) {
        if (ledgerId == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_APPLY_RECEIPT_NOT_FOUND);
        }
        ledgerService.validateLedgerOwner(ledgerId);
        String key = requestKey == null ? "" : requestKey.trim();
        if (key.isEmpty() || key.length() > 64) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_APPLY_RECEIPT_NOT_FOUND);
        }
        BillBatch batch = billBatchMapper.selectOne(new LambdaQueryWrapperX<BillBatch>()
                .eq(BillBatch::getUserId, LoginUserContext.getUserId())
                .eq(BillBatch::getLedgerId, ledgerId)
                .eq(BillBatch::getRequestKey, key));
        if (batch == null || !SOURCE_RESTRICTED_COMMIT.equals(batch.getSourceType())
                || !Objects.equals(batch.getInputHash(), inputHash)) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_APPLY_RECEIPT_NOT_FOUND);
        }
        JSONObject receipt = parseApplyReceipt(batch);
        if (receipt == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_APPLY_RESULT_UNKNOWN);
        }
        return applyVOFromReceipt(batch, receipt);
    }

    private BillBatchApplyVO replayRestricted(BillBatch batch, RestrictedBillCommitManifest.Manifest manifest) {
        if (batch == null || !SOURCE_RESTRICTED_COMMIT.equals(batch.getSourceType())
                || !Objects.equals(batch.getInputHash(), manifest.sha256)) {
            throw restrictedRejected();
        }
        JSONObject receipt = parseApplyReceipt(batch);
        if (receipt == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_APPLY_RESULT_UNKNOWN);
        }
        return applyVOFromReceipt(batch, receipt);
    }

    private RowOutcome verifyA1(BillBatch sourceBatch, BillBatchRow row, RestrictedBillCommitManifest.Entry entry,
                                Long userId, Long ledgerId) {
        if (sourceBatch == null || !SOURCE_LOCAL_STRUCTURED.equals(sourceBatch.getSourceType())
                || sourceBatch.getStatus() == null || sourceBatch.getStatus() != BATCH_DRAFT
                || !Objects.equals(sourceBatch.getRequestKey(), entry.sourceRequestKey)
                || !SOURCE_LOCAL_STRUCTURED.equals(row.getSourceType())
                || row.getStatus() == null || row.getStatus() != ROW_READY) {
            return RowOutcome.notEligible("PRIOR_RECEIPT_NOT_ELIGIBLE",
                    "旧结构化批次/行不满足已拒绝且无账单的绑定条件");
        }
        if (row.getBillId() != null || StrUtil.isNotBlank(row.getCommittedSourceKey())) {
            return RowOutcome.alreadyCommitted();
        }
        JSONObject receipt;
        BillBatchApplyVO.RowResult rejected = null;
        try {
            receipt = parseApplyReceipt(sourceBatch);
            if (receipt == null || !Objects.equals(receipt.getStr("requestKey"), entry.sourceRequestKey)) {
                return RowOutcome.notEligible("PRIOR_RECEIPT_NOT_ELIGIBLE",
                        "旧结构化回执缺失或请求键不匹配");
            }
            for (BillBatchApplyVO.RowResult result : decodeApplyRows(receipt)) {
                if (Objects.equals(result.getRowNo(), row.getRowNo())) {
                    rejected = result;
                    break;
                }
            }
        } catch (ServiceException e) {
            return RowOutcome.notEligible("PRIOR_RECEIPT_NOT_ELIGIBLE", "旧结构化回执不可解析");
        }
        if (rejected == null || !APPLY_RESULT_REJECTED.equals(rejected.getResult())
                || !"HISTORY_SUSPECTED_OVERLAP".equals(rejected.getReasonCode())
                || rejected.getBillId() != null) {
            return RowOutcome.notEligible("PRIOR_RECEIPT_NOT_ELIGIBLE",
                    "旧结构化回执不是已拒绝且无账单的历史重叠行");
        }

        // 既有账单的不同源身份以已入批次行/committed_source_key/旧回执为准，不依赖可变的账单备注。
        List<BillBatchRow> linked = billBatchRowMapper.selectByLinkedBillForUpdate(
                userId, ledgerId, entry.existingBillId);
        for (BillBatchRow linkedRow : linked) {
            if (row.getSourceRefHash().equalsIgnoreCase(linkedRow.getSourceRefHash())) {
                return RowOutcome.alreadyCommitted();
            }
        }
        if (linked.size() != 1
                || !isAuthoritativeLinkedRow(linked.get(0), entry.existingBillId,
                entry.existingSourceRefHash, userId, ledgerId)) {
            return RowOutcome.notEligible("EXISTING_SOURCE_UNPROVEN",
                    "既有账单缺少可核验的唯一完整不同源映射");
        }

        Bill existing = billMapper.selectByIdForUpdate(entry.existingBillId);
        if (existing == null) {
            Bill includingDeleted = billMapper.selectByIdIncludingDeleted(entry.existingBillId, ledgerId);
            if (includingDeleted != null && Boolean.TRUE.equals(includingDeleted.getDeleted())) {
                return RowOutcome.deletedSource();
            }
        }
        if (!isApprovedDifferentSourceBill(existing, row, entry.existingBillId,
                entry.existingSourceRefHash, userId, ledgerId)) {
            return RowOutcome.notEligible("EXISTING_SOURCE_UNPROVEN",
                    "既有账单不是清单钉住的完整不同源账单");
        }
        LocalDateTime start = row.getOccurredAt().minusDays(RECONCILE_WINDOW_DAYS);
        LocalDateTime end = row.getOccurredAt().plusDays(RECONCILE_WINDOW_DAYS).plusSeconds(1);
        List<Bill> candidates = billMapper.selectSourceReconcileCandidatesForUpdate(
                ledgerId, start, end, RECONCILE_CANDIDATE_LIMIT + 1);
        if (candidates.size() > RECONCILE_CANDIDATE_LIMIT) {
            return RowOutcome.notEligible("AMBIGUOUS", "限定窗口候选超过上限，未作确定结论");
        }
        int activeSameAmount = 0;
        Long activeSameAmountId = null;
        boolean deletedSameAmount = false;
        boolean sameSource = false;
        boolean approvedSeen = false;
        for (Bill bill : candidates) {
            String sourceSha = StrUtil.isBlank(bill.getRemark()) ? null : extractSourceSha(bill.getRemark());
            if (sourceSha != null && sourceSha.equalsIgnoreCase(row.getSourceRefHash())) {
                sameSource = true;
                continue;
            }
            if (sameDirectionAndAmount(bill, row)) {
                if (Boolean.TRUE.equals(bill.getDeleted())) {
                    deletedSameAmount = true;
                } else {
                    activeSameAmount++;
                    activeSameAmountId = bill.getId();
                }
            }
            if (entry.existingBillId.equals(bill.getId())
                    && isApprovedDifferentSourceBill(bill, row, entry.existingBillId,
                    entry.existingSourceRefHash, userId, ledgerId)) {
                approvedSeen = true;
            }
        }
        if (sameSource) {
            return RowOutcome.alreadyCommitted();
        }
        if (deletedSameAmount) {
            return RowOutcome.deletedSource();
        }
        if (activeSameAmount != 1 || !entry.existingBillId.equals(activeSameAmountId) || !approvedSeen) {
            return RowOutcome.notEligible("AMBIGUOUS", "既有同额候选不唯一或不是清单钉住的账单");
        }
        return RowOutcome.eligible();
    }

    private RowOutcome verifyReward(BillBatch sourceBatch, BillBatchRow row,
                                    RestrictedBillCommitManifest.Entry entry) {
        if (sourceBatch == null || !isUploadSourceType(sourceBatch.getSourceType())
                || sourceBatch.getStatus() == null
                || (sourceBatch.getStatus() != BATCH_DRAFT && sourceBatch.getStatus() != BATCH_SUBMITTED)
                || !Objects.equals(sourceBatch.getRequestKey(), entry.sourceRequestKey)
                || !isUploadSourceType(row.getSourceType())) {
            return RowOutcome.notEligible("PRIOR_RECEIPT_NOT_ELIGIBLE",
                    "来源批次/行不满足活动奖励的旧批次绑定条件");
        }
        if (row.getBillId() != null || StrUtil.isNotBlank(row.getCommittedSourceKey())) {
            return RowOutcome.alreadyCommitted();
        }
        if (row.getStatus() == null || row.getStatus() != ROW_PENDING
                || !"UNKNOWN_TYPE".equals(row.getReasonCode())
                || row.getCategoryId() != null || row.getWalletId() != null
                || StrUtil.isBlank(row.getSourceAccountAlias())) {
            return RowOutcome.notEligible("SOURCE_EVIDENCE_UNPROVEN",
                    "来源行不是服务端固化的成功活动收入待处理行");
        }
        String expectedHash = BillBatchParser.sourceRefHashForTxn(
                row.getSourceType(), row.getSourceAccountAlias(), entry.sourceTxn);
        if (!expectedHash.equalsIgnoreCase(row.getSourceRefHash())) {
            return RowOutcome.notEligible("SOURCE_IDENTITY_UNPROVEN",
                    "逐笔到账来源身份无法与服务端来源指纹匹配");
        }
        try {
            validateCategory(sourceBatch, row, entry.categoryId);
        } catch (ServiceException e) {
            return RowOutcome.notEligible("CATEGORY_INVALID", "分类不属于该账本或与收入方向不符");
        }
        return RowOutcome.eligible();
    }

    /**
     * 活动奖励的“日汇总覆盖”保守检查：锁定同账本相邻日候选；出现汇总标记、同额聚合、同源或超限时
     * 只阻断该日组，不整批抛错。真正的“无覆盖”证明仍由后续 fail-closed 门槛控制。
     */
    private Map<String, RowOutcome> verifyNoDailyCoverage(RestrictedBillCommitManifest.Manifest manifest,
                                                          Long userId) {
        Map<String, Set<String>> groupKeys = new HashMap<>();
        Map<String, Set<String>> groupHashes = new HashMap<>();
        Map<String, BigDecimal> groupSums = new HashMap<>();
        for (RestrictedBillCommitManifest.Entry entry : manifest.entries) {
            if (!RestrictedBillCommitManifest.KIND_REWARD.equals(entry.kind)) {
                continue;
            }
            BillBatchRow row = billBatchRowMapper.selectByBatchIdAndRowNoForUpdate(
                    entry.sourceBatchId, entry.sourceRowNo);
            if (row == null) {
                continue;
            }
            if (row.getOccurredAt() == null || row.getAmount() == null
                    || StrUtil.isBlank(row.getSourceAccountAlias())) {
                continue;
            }
            String key = row.getSourceAccountAlias() + "|" + row.getOccurredAt().toLocalDate();
            groupKeys.computeIfAbsent(key, k -> new HashSet<>())
                    .add(entry.sourceBatchId + "|" + entry.sourceRowNo);
            groupHashes.computeIfAbsent(key, k -> new HashSet<>()).add(row.getSourceRefHash());
            groupSums.merge(key, row.getAmount(), BigDecimal::add);
        }
        Map<String, RowOutcome> blocked = new HashMap<>();
        for (Map.Entry<String, BigDecimal> group : groupSums.entrySet()) {
            String key = group.getKey();
            int split = key.lastIndexOf('|');
            java.time.LocalDate day = java.time.LocalDate.parse(key.substring(split + 1));
            LocalDateTime start = day.minusDays(1).atStartOfDay();
            LocalDateTime end = day.plusDays(2).atStartOfDay();
            List<Bill> candidates = billMapper.selectSourceReconcileCandidatesForUpdate(
                    manifest.ledgerId, start, end, RECONCILE_CANDIDATE_LIMIT + 1);
            Set<String> keys = groupKeys.getOrDefault(key, Set.of());
            if (candidates.size() > RECONCILE_CANDIDATE_LIMIT) {
                blockGroup(blocked, keys, RowOutcome.notEligible("AMBIGUOUS",
                        "日组候选超过上限，未作确定结论"));
                continue;
            }
            Set<String> hashes = groupHashes.getOrDefault(key, Set.of());
            for (Bill bill : candidates) {
                String remark = bill.getRemark();
                if (StrUtil.isNotBlank(remark) && (remark.contains("汇总")
                        || remark.contains("每日汇总") || remark.contains("日汇总"))) {
                    blockGroup(blocked, keys, RowOutcome.notEligible("COVERAGE_UNPROVEN",
                            "已存在日汇总或覆盖不明"));
                    continue;
                }
                if (Boolean.TRUE.equals(bill.getDeleted())) {
                    if (bill.getType() != null && bill.getType() == 2
                            && bill.getAmount() != null && bill.getAmount().compareTo(group.getValue()) == 0) {
                        blockGroup(blocked, keys, RowOutcome.deletedSource());
                    }
                    continue;
                }
                if (bill.getType() != null && bill.getType() == 2
                        && bill.getAmount() != null && bill.getAmount().compareTo(group.getValue()) == 0) {
                    blockGroup(blocked, keys, RowOutcome.notEligible("COVERAGE_UNPROVEN",
                            "同额历史聚合可能已覆盖本组奖励"));
                }
                String sourceSha = StrUtil.isBlank(remark) ? null : extractSourceSha(remark);
                if (sourceSha != null && hashes.contains(sourceSha.toLowerCase(Locale.ROOT))) {
                    blockGroup(blocked, keys, RowOutcome.alreadyCommitted());
                }
            }
        }
        return blocked;
    }

    private static void blockGroup(Map<String, RowOutcome> blocked, Set<String> keys, RowOutcome outcome) {
        for (String key : keys) {
            RowOutcome current = blocked.get(key);
            if (current == null || outcome.severity > current.severity) {
                blocked.put(key, outcome);
            }
        }
    }

    /**
     * 既有账单的不同源身份以已入批次行 + committed_source_key + 旧回执关系核证；不读取可变备注。
     */
    private boolean isAuthoritativeLinkedRow(BillBatchRow linked, Long billId, String existingSourceRefHash,
                                             Long userId, Long ledgerId) {
        if (linked == null || !Objects.equals(linked.getBillId(), billId)
                || !Objects.equals(linked.getUserId(), userId)
                || !Objects.equals(linked.getLedgerId(), ledgerId)
                || StrUtil.isBlank(linked.getCommittedSourceKey())
                || !existingSourceRefHash.equalsIgnoreCase(linked.getSourceRefHash())) {
            return false;
        }
        String expectedKey = DigestUtil.sha256Hex(
                userId + "|" + ledgerId + "|" + linked.getSourceRefHash());
        if (!expectedKey.equals(linked.getCommittedSourceKey())) {
            return false;
        }
        BillBatch batch = billBatchMapper.selectById(linked.getBatchId());
        if (batch == null || !Objects.equals(batch.getUserId(), userId)
                || !Objects.equals(batch.getLedgerId(), ledgerId)) {
            return false;
        }
        return StrUtil.isBlank(batch.getReceipt())
                || batchReceiptLinksBill(batch, linked.getRowNo(), billId);
    }

    private boolean batchReceiptLinksBill(BillBatch batch, Integer rowNo, Long billId) {
        try {
            JSONObject applyReceipt = parseApplyReceipt(batch);
            if (applyReceipt != null) {
                for (BillBatchApplyVO.RowResult result : decodeApplyRows(applyReceipt)) {
                    if (Objects.equals(result.getRowNo(), rowNo)
                            && APPLY_RESULT_WRITTEN.equals(result.getResult())
                            && billId.equals(result.getBillId())) {
                        return true;
                    }
                }
                return false;
            }
            JSONObject raw = JSONUtil.parseObj(batch.getReceipt());
            JSONArray ids = raw.getJSONArray("billIds");
            if (ids == null) {
                return false;
            }
            for (Object id : ids) {
                if (String.valueOf(billId).equals(String.valueOf(id))) {
                    return true;
                }
            }
            return false;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static boolean isUploadSourceType(String sourceType) {
        return "ALIPAY_DETAIL".equals(sourceType) || "ALIPAY_FLOW".equals(sourceType)
                || "WECHAT_XLSX".equals(sourceType);
    }

    /**
     * 活动奖励只允许落到与来源平台一致的真钱钱包（资金分组 1；支付宝 12 / 微信 13），
     * 不接受信用卡、花呗、理财、会员卡等非真钱/非零钱钱包。
     */
    private static boolean isRealMoneyWallet(Wallet wallet, String sourceType) {
        if (wallet == null || wallet.getType() == null || wallet.getGroupType() == null
                || wallet.getGroupType() != 1
                || (wallet.getStatus() != null && wallet.getStatus() != 0)) {
            return false;
        }
        if ("ALIPAY_DETAIL".equals(sourceType) || "ALIPAY_FLOW".equals(sourceType)) {
            return wallet.getType() == 12;
        }
        if ("WECHAT_XLSX".equals(sourceType)) {
            return wallet.getType() == 13;
        }
        return false;
    }

    private static ServiceException restrictedRejected() {
        return ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_RESTRICTED_COMMIT_REJECTED);
    }

    private static final class RowOutcome {

        private final boolean eligible;
        private final String result;
        private final String reasonCode;
        private final String reasonText;
        private final int severity;

        private RowOutcome(boolean eligible, String result, String reasonCode, String reasonText, int severity) {
            this.eligible = eligible;
            this.result = result;
            this.reasonCode = reasonCode;
            this.reasonText = reasonText;
            this.severity = severity;
        }

        private static RowOutcome eligible() {
            return new RowOutcome(true, null, "READY", "已通过受限补录前置复核", 0);
        }

        private static RowOutcome notEligible(String reasonCode, String reasonText) {
            return new RowOutcome(false, APPLY_RESULT_NOT_ELIGIBLE, reasonCode, reasonText, 1);
        }

        private static RowOutcome alreadyCommitted() {
            return new RowOutcome(false, APPLY_RESULT_ALREADY_COMMITTED, "ALREADY_COMMITTED",
                    "同一来源已由既有账单提交", 4);
        }

        private static RowOutcome deletedSource() {
            return new RowOutcome(false, APPLY_RESULT_DELETED_SOURCE, "DELETED_SOURCE",
                    "同来源关联账单已删除，不复活", 3);
        }
    }

    private static final class VerifiedRestrictedEntry {

        private final RestrictedBillCommitManifest.Entry entry;
        private final BillBatchRow row;

        private VerifiedRestrictedEntry(RestrictedBillCommitManifest.Entry entry, BillBatchRow row) {
            this.entry = entry;
            this.row = row;
        }
    }

    private BillBatchApplyVO replayStructured(BillBatch batch, String inputHash) {
        if (!SOURCE_LOCAL_STRUCTURED.equals(batch.getSourceType())
                || !Objects.equals(batch.getInputHash(), inputHash)) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_STRUCTURED_REQUEST_CONFLICT);
        }
        JSONObject receipt = parseApplyReceipt(batch);
        if (receipt == null) {
            // 同键批次已存在但无回执：可能已执行，禁止声称未入账或另建批次
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_APPLY_RESULT_UNKNOWN);
        }
        return applyVOFromReceipt(batch, receipt);
    }

    private JSONObject persistStructuredZeroReceipt(BillBatch batch, BillBatchApplyVO result, String inputHash) {
        Map<String, Object> receipt = new LinkedHashMap<>();
        receipt.put("type", APPLY_RECEIPT_TYPE);
        receipt.put("requestKey", batch.getRequestKey());
        receipt.put("payloadHash", inputHash);
        receipt.put("batchId", batch.getId());
        receipt.put("ledgerId", batch.getLedgerId());
        receipt.put("version", batch.getVersion());
        receipt.put("submittedCount", 0);
        receipt.put("incomeAmount", "0.00");
        receipt.put("expenseAmount", "0.00");
        receipt.put("currency", "CNY");
        receipt.put("closed", false);
        receipt.put("fmt", APPLY_RECEIPT_FORMAT);
        putCompactApplyRows(receipt, result.getRows());
        String receiptJson = JSONUtil.toJsonStr(receipt);
        if (receiptJson.getBytes(StandardCharsets.UTF_8).length >= APPLY_RECEIPT_MAX_BYTES) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_APPLY_RECEIPT_TOO_LARGE);
        }
        batch.setReceipt(receiptJson);
        billBatchMapper.updateById(batch);
        return JSONUtil.parseObj(receiptJson);
    }

    private static String normalizeStructuredRequestKey(String requestKey) {
        String value = requestKey == null ? "" : requestKey.trim();
        if (value.isEmpty() || value.length() > 64) {
            throw new IllegalArgumentException("requestKey 必须为 1~64 个字符");
        }
        return value;
    }

    private static String normalizeStructuredPlatform(String sourcePlatform) {
        String value = sourcePlatform == null ? "" : sourcePlatform.trim().toUpperCase(Locale.ROOT);
        if (!STRUCTURED_PLATFORM_PATTERN.matcher(value).matches()) {
            throw new IllegalArgumentException("sourcePlatform 仅支持 1~24 位大写字母/数字/下划线");
        }
        return value;
    }

    private static String normalizeStructuredAccountRef(String sourceAccountRef) {
        String value = sourceAccountRef == null ? "" : sourceAccountRef.trim();
        if (!STRUCTURED_ACCOUNT_REF_PATTERN.matcher(value).matches()) {
            throw new IllegalArgumentException(
                    "sourceAccountRef 必须为 1~32 位脱敏稳定标识（字母/数字/_.:-），不要填写真实账号");
        }
        return value;
    }

    private static BigDecimal normalizeStructuredAmount(BigDecimal amount) {
        if (amount == null || amount.signum() <= 0) {
            throw new IllegalArgumentException("金额必须为正数");
        }
        BigDecimal normalized;
        try {
            normalized = amount.setScale(2, RoundingMode.UNNECESSARY);
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException("金额最多 2 位小数");
        }
        if (normalized.compareTo(STRUCTURED_MAX_AMOUNT) > 0) {
            throw new IllegalArgumentException("金额超过 decimal(15,2) 上限");
        }
        return normalized;
    }

    private static String normalizeStructuredSourceRef(String sourceRef) {
        String value = sourceRef == null ? "" : sourceRef.trim();
        if (!STRUCTURED_SOURCE_REF_PATTERN.matcher(value).matches()) {
            throw new IllegalArgumentException("sourceRef（稳定来源交易身份）必须为 1~128 位可打印 ASCII，不能缺失");
        }
        return value;
    }

    private static String normalizeStructuredRemark(String remark) {
        String value = remark == null ? null : remark.trim();
        if (value == null || value.isEmpty()) {
            return null;
        }
        if (value.length() > 255) {
            throw new IllegalArgumentException("备注不能超过 255 个字符");
        }
        if (value.indexOf('\n') >= 0 || value.indexOf('\r') >= 0) {
            throw new IllegalArgumentException("备注不能包含换行");
        }
        return value;
    }

    /**
     * 幂等载荷字段边界：固定顺序 + 逐字段长度前缀，避免 sourceRef/备注中的分隔符造成不同载荷同哈希。
     */
    private static void appendStructuredField(StringBuilder target, String value) {
        String text = value == null ? "" : value;
        target.append(text.length()).append('#').append(text).append('|');
    }

    private static String structuredSourceRefHash(String platform, String accountRef, String sourceRef) {
        return DigestUtil.sha256Hex(SOURCE_LOCAL_STRUCTURED + "|"
                + platform.length() + ":" + platform + "|"
                + accountRef.length() + ":" + accountRef + "|"
                + sourceRef.length() + ":" + sourceRef);
    }

    private ApplyDecision decideApplyRow(BillBatch batch, BillBatchRow row, BillBatchApplyBO.Item item,
                                         boolean allowException, Map<String, ApprovedOverlap> allowedOverlaps,
                                         BillBatchPermitRow permitRow, boolean sourceAliasUnverified,
                                         boolean strictSameAmount, boolean externalConfirmed, boolean walletConfirmed) {
        if (row == null) {
            return ApplyDecision.rejected(item.getRowNo(), "ROW_NOT_FOUND", "行号不在当前批次");
        }
        if (sourceAliasUnverified) {
            return ApplyDecision.rejected(row.getRowNo(), "SOURCE_ACCOUNT_UNVERIFIED",
                    "该来源类型已有其它登记账户别名，当前别名未证明与同一账户关系；保留待核，不自动写入");
        }
        if (row.getBillId() != null) {
            return ApplyDecision.outcome(row, APPLY_RESULT_ALREADY_COMMITTED, "ALREADY_COMMITTED",
                    "该行已有提交账单，不再重写", row.getBillId());
        }
        if ("ALREADY_COMMITTED".equals(row.getReasonCode())) {
            return ApplyDecision.outcome(row, APPLY_RESULT_ALREADY_COMMITTED, "ALREADY_COMMITTED",
                    "同一来源已由历史批次提交，不重写", null);
        }
        if ("DELETED_SOURCE".equals(row.getReasonCode())) {
            return ApplyDecision.outcome(row, APPLY_RESULT_DELETED_SOURCE, "DELETED_SOURCE",
                    "同一来源关联账单已删除，不复活", null);
        }
        if ("MIRROR_CONFLICT".equals(row.getReasonCode())
                || "MIRROR_IDENTITY_AMBIGUOUS".equals(row.getReasonCode())
                || "SOURCE_IDENTITY_AMBIGUOUS".equals(row.getReasonCode())
                || "SOURCE_ACCOUNT_UNVERIFIED".equals(row.getReasonCode())) {
            return ApplyDecision.rejected(row.getRowNo(), row.getReasonCode(),
                    StrUtil.isBlank(row.getReasonText()) ? "来源身份待核，不能自动写入" : row.getReasonText());
        }
        if (row.getStatus() != null && row.getStatus() == ROW_EXCLUDED) {
            return ApplyDecision.outcome(row, APPLY_RESULT_EXCLUDED, "EXCLUDED", "批次已明确不导入该行", null);
        }
        if (permitRow != null) {
            if (item.getException() == null || !"CASH_REWARD".equals(normalizeException(item.getException()))) {
                return ApplyDecision.rejected(row.getRowNo(), "EXCEPTION_SELECTION_REQUIRED",
                        "许可行必须显式选择 CASH_REWARD");
            }
            if (!PERMIT_ROW_REASON.equals(row.getReasonCode()) || !permitBindingMatches(permitRow, row)) {
                return ApplyDecision.rejected(row.getRowNo(), "PERMIT_BINDING_MISMATCH",
                        "许可绑定与派生草稿行不一致");
            }
        } else if (PERMIT_ROW_REASON.equals(row.getReasonCode())) {
            return ApplyDecision.rejected(row.getRowNo(), "PERMIT_REQUIRED",
                    "许可行只能通过一次性许可入账");
        } else if (isUnknownTypeEvidence(row)) {
            String expected = expectedException(row.getReasonCode());
            if (!allowException) {
                return ApplyDecision.rejected(row.getRowNo(), "EXCEPTION_NOT_ENABLED",
                        "当前授权或例外开关不允许 UNKNOWN_TYPE 例外入账");
            }
            if (StrUtil.isBlank(item.getException())) {
                return ApplyDecision.rejected(row.getRowNo(), "EXCEPTION_SELECTION_REQUIRED",
                        "该行需显式选择 CASH_REWARD 或 SUBSCRIPTION 例外");
            }
            if (!normalizeException(item.getException()).equals(expected)) {
                return ApplyDecision.rejected(row.getRowNo(), "EXCEPTION_MISMATCH",
                        "例外选择与批次固化证据不一致");
            }
            if (!evidenceStillValid(row, expected)) {
                return ApplyDecision.rejected(row.getRowNo(), "EXCEPTION_UNPROVEN",
                        "批次行结构化证据不足，不能按普通收支写入");
            }
        } else {
            if (StrUtil.isNotBlank(item.getException())) {
                return ApplyDecision.rejected(row.getRowNo(), "EXCEPTION_NOT_APPLICABLE",
                        "该行不是服务端已证成的 UNKNOWN_TYPE 例外");
            }
            if (externalConfirmed) {
                if (!isOwnerConfirmableExternalRow(row)) {
                    return ApplyDecision.rejected(row.getRowNo(), "EXTERNAL_PAYMENT_UNPROVEN",
                            "该行不是已证成的微信转账对外支出资格，不能按本人确认写入");
                }
            } else if (walletConfirmed) {
                if (!isUncommittedReady(row) && !isNeedsMapping(row)) {
                    return ApplyDecision.outcome(row, APPLY_RESULT_NOT_ELIGIBLE,
                            row.getReasonCode() == null ? "NOT_ELIGIBLE" : row.getReasonCode(),
                            StrUtil.isBlank(row.getReasonText()) ? "当前行不可直接入账" : row.getReasonText(), null);
                }
            } else if (!isUncommittedReady(row) && !isNeedsMapping(row)) {
                return ApplyDecision.outcome(row, APPLY_RESULT_NOT_ELIGIBLE,
                        row.getReasonCode() == null ? "NOT_ELIGIBLE" : row.getReasonCode(),
                        StrUtil.isBlank(row.getReasonText()) ? "当前行不可直接入账" : row.getReasonText(), null);
            }
        }
        if ((externalConfirmed || walletConfirmed)
                && (item.getCategoryId() == null || item.getWalletId() == null)) {
            return ApplyDecision.rejected(row.getRowNo(), "OWNER_WALLET_SELECTION_REQUIRED",
                    "本人确认钱包时必须明确选择分类和钱包");
        }
        Long categoryId = item.getCategoryId() != null ? item.getCategoryId() : row.getCategoryId();
        Long walletId = item.getWalletId() != null ? item.getWalletId() : row.getWalletId();
        if (categoryId == null || walletId == null) {
            return ApplyDecision.rejected(row.getRowNo(), "MAPPING_REQUIRED", "需要同时提供分类和钱包");
        }
        if (row.getCategoryId() != null && item.getCategoryId() != null
                && !row.getCategoryId().equals(item.getCategoryId())) {
            return ApplyDecision.rejected(row.getRowNo(), "MAPPING_CONFLICT", "不得覆盖已有分类映射");
        }
        if (row.getWalletId() != null && item.getWalletId() != null
                && !row.getWalletId().equals(item.getWalletId())) {
            return ApplyDecision.rejected(row.getRowNo(), "MAPPING_CONFLICT", "不得覆盖已有钱包映射");
        }
        if (row.getDirection() == null || row.getDirection() == 0 || row.getAmount() == null
                || row.getAmount().signum() <= 0 || row.getOccurredAt() == null
                || StrUtil.isBlank(row.getSourceRefHash())) {
            return ApplyDecision.rejected(row.getRowNo(), "SOURCE_INCOMPLETE",
                    "缺少完整来源方向/金额/时间或来源指纹");
        }
        try {
            validateCategory(batch, row, categoryId);
        } catch (ServiceException e) {
            return ApplyDecision.rejected(row.getRowNo(), "CATEGORY_INVALID",
                    "分类不存在、不属于该账本或与收支方向不符");
        }
        try {
            validateWallet(batch, walletId);
        } catch (ServiceException e) {
            return ApplyDecision.rejected(row.getRowNo(), "WALLET_INVALID", "钱包不存在或不属于该账本");
        }
        Integer requiredWalletType = requiredWalletType(row.getSourceChannel());
        if (requiredWalletType != null) {
            Wallet wallet = walletMapper.selectById(walletId);
            if (wallet == null || !requiredWalletType.equals(wallet.getType())) {
                return ApplyDecision.rejected(row.getRowNo(), "WALLET_CHANNEL_MISMATCH",
                        "原件支付渠道与所选钱包类型不一致，未写入；请选择同一资金轨道的钱包");
            }
            List<Wallet> sameTrack = walletMapper.selectList(new LambdaQueryWrapperX<Wallet>()
                    .eq(Wallet::getLedgerId, batch.getLedgerId())
                    .eq(Wallet::getType, requiredWalletType)
                    .eq(Wallet::getStatus, 0));
            if (sameTrack.size() > 1 && !externalConfirmed && !walletConfirmed) {
                return ApplyDecision.rejected(row.getRowNo(), "WALLET_ACCOUNT_AMBIGUOUS",
                        "同一资金轨道存在多个钱包，缺少账户—钱包可信映射，未写入；请人工核对账户归属");
            }
        }
        String reuse = permitRow != null
                ? permitReuseConclusion(batch, row, permitRow)
                : sourceReuseConclusion(batch, row, allowedOverlaps, strictSameAmount);
        if ("OK".equals(reuse) && permitRow == null && !strictSameAmount
                && requiresSourceIdentity(row) && StrUtil.isBlank(row.getSourceIdentityHash())) {
            return ApplyDecision.rejected(row.getRowNo(), "SOURCE_IDENTITY_INSUFFICIENT",
                    "旧草稿缺少规范来源身份，不能自动写入；请按原件重新生成新草稿后再提交");
        }
        if ("OK".equals(reuse)) {
            String committedSourceKey = DigestUtil.sha256Hex(
                    batch.getUserId() + "|" + batch.getLedgerId() + "|" + row.getSourceRefHash());
            BillBatchApplyVO.RowResult result = ApplyDecision.result(row.getRowNo(), APPLY_RESULT_REJECTED, "PENDING", "", null);
            return new ApplyDecision(result, new ApplyEligible(row, categoryId, walletId, committedSourceKey, result));
        }
        if ("ALREADY_COMMITTED".equals(reuse)) {
            return ApplyDecision.outcome(row, APPLY_RESULT_ALREADY_COMMITTED, "ALREADY_COMMITTED",
                    "同一来源已由既有账单提交", null);
        }
        if ("DELETED_SOURCE".equals(reuse)) {
            return ApplyDecision.outcome(row, APPLY_RESULT_DELETED_SOURCE, "DELETED_SOURCE",
                    "同一来源关联账单已删除，不复活", null);
        }
        return ApplyDecision.rejected(row.getRowNo(), reuse, sourceReuseText(reuse));
    }

    /**
     * 按派生草稿锁定许可并校验身份绑定（用户/账本/Token）。状态与有效期由新写路径另行校验，
     * 以便已成功批次按同键重放时仍可返回原回执（但换 Token 永远不行）。
     */
    private BillBatchPermit lockPermitForApply(BillBatch batch, BillBatchApplyBO bo) {
        if (bo.getPermitTokenId() == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_PERMIT_INVALID);
        }
        BillBatchPermit permit = billBatchPermitMapper.selectByDerivedBatchIdForUpdate(batch.getId());
        if (permit == null
                || !Objects.equals(permit.getUserId(), batch.getUserId())
                || !Objects.equals(permit.getLedgerId(), batch.getLedgerId())
                || !Objects.equals(permit.getTokenId(), bo.getPermitTokenId())) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_PERMIT_INVALID);
        }
        return permit;
    }

    /**
     * 新写路径：许可须 active 且未过期，签发后已登记别名集合未变化（有界 scoped 检查，不扫账单）。
     */
    private void ensurePermitActive(BillBatch batch, BillBatchPermit permit) {
        if (permit.getStatus() == null || permit.getStatus() != PERMIT_STATUS_ACTIVE
                || permit.getExpiresTime() == null || !permit.getExpiresTime().isAfter(LocalDateTime.now())) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_PERMIT_INVALID);
        }
        Set<String> parts = new TreeSet<>();
        for (BillBatchPermitRow permitRow : billBatchPermitRowMapper.selectByPermitId(permit.getId())) {
            List<String> aliases = billBatchMapper.selectRegisteredAliases(
                    batch.getUserId(), batch.getLedgerId(), permitRow.getSourceType());
            if (aliases.size() > 50) {
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_PERMIT_INVALID);
            }
            for (String alias : aliases) {
                parts.add(permitRow.getSourceType() + "|" + alias);
            }
        }
        String watermark = DigestUtil.sha256Hex(String.join("\n", parts));
        if (!watermark.equals(permit.getAliasWatermark())) {
            // 签发后新增/变更了已登记别名：许可陈旧，fail closed。
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_PERMIT_INVALID);
        }
    }

    /**
     * 签发期分类/钱包绑定校验（复用既有校验；不修改普通编辑路径）。
     */
    void validatePermitBinding(BillBatch batch, Long categoryId, Long walletId) {
        if (batch == null || categoryId == null || walletId == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_ROW_INVALID);
        }
        BillBatchRow probe = new BillBatchRow();
        probe.setUserId(batch.getUserId());
        probe.setLedgerId(batch.getLedgerId());
        probe.setDirection(DIR_INCOME);
        probe.setSourceType(batch.getSourceType());
        validateCategory(batch, probe, categoryId);
        validateWallet(batch, walletId);
    }

    /**
     * 许可选集必须与请求行号集合完全一致（一次性、不可拆分）。
     */
    private Map<Integer, BillBatchPermitRow> verifyPermitSelection(BillBatchPermit permit, Set<Integer> requestRowNos) {
        List<BillBatchPermitRow> rows = billBatchPermitRowMapper.selectByPermitId(permit.getId());
        Map<Integer, BillBatchPermitRow> byRow = new HashMap<>();
        for (BillBatchPermitRow row : rows) {
            if (row.getRowNo() == null || byRow.put(row.getRowNo(), row) != null) {
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_PERMIT_INVALID);
            }
        }
        if (byRow.isEmpty() || !byRow.keySet().equals(requestRowNos)) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_PERMIT_INVALID);
        }
        return byRow;
    }

    /**
     * 派生行必须与许可行的不可变字段逐项一致（金额 BigDecimal 数值、方向、时间秒精度、来源哈希、归属）。
     */
    private static boolean permitBindingMatches(BillBatchPermitRow permitRow, BillBatchRow row) {
        return Objects.equals(permitRow.getUserId(), row.getUserId())
                && Objects.equals(permitRow.getLedgerId(), row.getLedgerId())
                && Objects.equals(permitRow.getRowNo(), row.getRowNo())
                && StrUtil.isNotBlank(permitRow.getSourceRefHash())
                && permitRow.getSourceRefHash().equalsIgnoreCase(row.getSourceRefHash())
                && permitRow.getAmount() != null && row.getAmount() != null
                && permitRow.getAmount().compareTo(row.getAmount()) == 0
                && Objects.equals(permitRow.getDirection(), row.getDirection())
                && Objects.equals(permitRow.getCategoryId(), row.getCategoryId())
                && Objects.equals(permitRow.getWalletId(), row.getWalletId())
                && permitRow.getOccurredAt() != null && row.getOccurredAt() != null
                && permitRow.getOccurredAt().withNano(0).equals(row.getOccurredAt().withNano(0));
    }

    /**
     * 许可行的来源去重：只按已确证完整同源标识（含已登记别名变体）+ 已提交来源唯一键判断；
     * 不扫全账本、不用同额/时间窗；未知历史汇总按用户批准的范围不参与拦截。
     */
    private String permitReuseConclusion(BillBatch batch, BillBatchRow row, BillBatchPermitRow permitRow) {
        List<String> variants = new ArrayList<>();
        if (StrUtil.isNotBlank(permitRow.getAliasVariants())) {
            try {
                for (Object value : JSONUtil.parseArray(permitRow.getAliasVariants())) {
                    if (value != null) {
                        variants.add(String.valueOf(value));
                    }
                }
            } catch (RuntimeException e) {
                return "INSUFFICIENT_IDENTITY";
            }
        }
        if (variants.isEmpty()) {
            variants.add(row.getSourceRefHash());
        }
        for (String variant : variants) {
            if (StrUtil.isBlank(variant)) {
                continue;
            }
            String committedSourceKey = DigestUtil.sha256Hex(
                    batch.getUserId() + "|" + batch.getLedgerId() + "|" + variant);
            List<BillBatchRow> linked = billBatchRowMapper.selectByCommittedSourceKey(
                    batch.getUserId(), batch.getLedgerId(), committedSourceKey, row.getId(), 2);
            if (linked.size() > 1) {
                return "AMBIGUOUS";
            }
            if (linked.size() == 1) {
                BillBatchRow other = linked.get(0);
                if (other.getBillId() == null) {
                    return "AMBIGUOUS";
                }
                Bill bill = billMapper.selectByIdIncludingDeleted(other.getBillId(), batch.getLedgerId());
                return bill != null && Boolean.TRUE.equals(bill.getDeleted()) ? "DELETED_SOURCE" : "ALREADY_COMMITTED";
            }
        }
        return "OK";
    }

    /**
     * 服务端签发时创建许可派生草稿（只含选定行；不复制其它普通 ready 行）。
     */
    BillBatch createPermitDerivedBatch(Long userId, Long ledgerId, String inputHash, List<BillBatchRow> rows) {
        BillBatch batch = new BillBatch();
        batch.setUserId(userId);
        batch.setLedgerId(ledgerId);
        batch.setSourceType(SOURCE_PERMIT_DERIVED);
        batch.setSourceAccountAlias(PERMIT_BATCH_ALIAS);
        batch.setInputHash(inputHash);
        batch.setContentHash("");
        batch.setStatus(BATCH_DRAFT);
        batch.setVersion(1);
        batch.setTotalRows(rows.size());
        batch.setReadyRows(0);
        batch.setPendingRows(rows.size());
        batch.setExcludedRows(0);
        batch.setIncomeAmount(BigDecimal.ZERO);
        batch.setExpenseAmount(BigDecimal.ZERO);
        batch.setUnknownAmount(BigDecimal.ZERO);
        batch.setExpiresTime(LocalDateTime.now().plusDays(EXPIRE_DAYS));
        billBatchMapper.insert(batch);
        for (BillBatchRow row : rows) {
            row.setBatchId(batch.getId());
            row.setUserId(userId);
            row.setLedgerId(ledgerId);
            billBatchRowMapper.insert(row);
        }
        refresh(batch);
        return batch;
    }

    private void ensureNotPermitDerived(BillBatch batch) {
        if (batch != null && SOURCE_PERMIT_DERIVED.equals(batch.getSourceType())) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_STATUS_INVALID);
        }
    }

    /**
     * 来源复用检查：先查已提交来源键（新机制），再做限定窗口的保守历史核对。
     * <p>不把“窗口内无来源哈希证据”当作可写证明：同方向同金额的既有账单（含已删除）视为疑似重叠并拒绝。
     * <p>{@code allowedOverlaps} 仅由受限补录传入：键为来源指纹，值是该行经服务端逐行核实后允许排除的
     * 唯一既有“完整不同源”账单；复核时仍会重新扫描并拒绝任何新增/删除/同源/多命中候选。
     */
    private String sourceReuseConclusion(BillBatch batch, BillBatchRow row,
                                         Map<String, ApprovedOverlap> allowedOverlaps,
                                         boolean strictSameAmount) {
        if (StrUtil.isBlank(row.getSourceRefHash())) {
            return "INSUFFICIENT_IDENTITY";
        }
        String committedSourceKey = DigestUtil.sha256Hex(
                batch.getUserId() + "|" + batch.getLedgerId() + "|" + row.getSourceRefHash());
        List<BillBatchRow> linked = billBatchRowMapper.selectByCommittedSourceKey(
                batch.getUserId(), batch.getLedgerId(), committedSourceKey, row.getId(), 2);
        if (linked.size() > 1) {
            return "AMBIGUOUS";
        }
        if (linked.size() == 1) {
            BillBatchRow other = linked.get(0);
            if (other.getBillId() == null) {
                return "AMBIGUOUS";
            }
            Bill bill = billMapper.selectByIdIncludingDeleted(other.getBillId(), batch.getLedgerId());
            return bill != null && Boolean.TRUE.equals(bill.getDeleted()) ? "DELETED_SOURCE" : "ALREADY_COMMITTED";
        }
        if (row.getOccurredAt() == null) {
            return "INSUFFICIENT_IDENTITY";
        }
        LocalDateTime start = row.getOccurredAt().minusDays(RECONCILE_WINDOW_DAYS);
        LocalDateTime end = row.getOccurredAt().plusDays(RECONCILE_WINDOW_DAYS).plusSeconds(1);
        ApprovedOverlap allowed = allowedOverlaps == null ? null : allowedOverlaps.get(row.getSourceRefHash());
        List<Bill> candidates = allowed == null
                ? billMapper.selectSourceReconcileCandidates(
                        batch.getLedgerId(), start, end, RECONCILE_CANDIDATE_LIMIT + 1)
                : billMapper.selectSourceReconcileCandidatesForUpdate(
                        batch.getLedgerId(), start, end, RECONCILE_CANDIDATE_LIMIT + 1);
        if (candidates.size() > RECONCILE_CANDIDATE_LIMIT) {
            return "AMBIGUOUS";
        }
        if (allowed != null) {
            return allowedOverlapConclusion(row, allowed, candidates, batch.getUserId(), batch.getLedgerId());
        }
        boolean activeSha = false;
        boolean deletedSha = false;
        boolean activeSameAmount = false;
        boolean deletedSameAmount = false;
        for (Bill bill : candidates) {
            String remarkText = bill.getRemark();
            String sourceSha = StrUtil.isBlank(remarkText) ? null : extractSourceSha(remarkText);
            if (sourceSha != null && sourceSha.equalsIgnoreCase(row.getSourceRefHash())) {
                if (Boolean.TRUE.equals(bill.getDeleted())) {
                    deletedSha = true;
                } else {
                    activeSha = true;
                }
                continue;
            }
            if (sameDirectionAndAmount(bill, row)) {
                if (Boolean.TRUE.equals(bill.getDeleted())) {
                    deletedSameAmount = true;
                } else {
                    activeSameAmount = true;
                }
            }
        }
        if (activeSha) {
            return "ALREADY_COMMITTED";
        }
        if (deletedSha) {
            return "DELETED_SOURCE";
        }
        // 普通批次/网页/MCP：仅同方向同金额 + 接近时间只是弱告警，不是拒绝。
        // 结构化与受限补录保留原保守强度：无同源证据的同额候选仍待核，不自动写。
        if (activeSameAmount || deletedSameAmount) {
            return strictSameAmount ? "HISTORY_SUSPECTED_OVERLAP" : "OK";
        }
        return "OK";
    }

    /**
     * 受限补录 A1 的再次复核：只允许清单钉住的唯一既有不同源账单，其他任何候选都失败关闭。
     */
    private String allowedOverlapConclusion(BillBatchRow row, ApprovedOverlap allowed, List<Bill> candidates,
                                            Long userId, Long ledgerId) {
        int activeSameAmount = 0;
        Long activeSameAmountId = null;
        boolean deletedSameAmount = false;
        boolean sameSource = false;
        boolean approvedSeen = false;
        for (Bill bill : candidates) {
            String remarkText = bill.getRemark();
            String sourceSha = StrUtil.isBlank(remarkText) ? null : extractSourceSha(remarkText);
            if (sourceSha != null && sourceSha.equalsIgnoreCase(row.getSourceRefHash())) {
                sameSource = true;
                continue;
            }
            if (sameDirectionAndAmount(bill, row)) {
                if (Boolean.TRUE.equals(bill.getDeleted())) {
                    deletedSameAmount = true;
                } else {
                    activeSameAmount++;
                    activeSameAmountId = bill.getId();
                }
            }
            if (allowed.billId.equals(bill.getId())
                    && isApprovedDifferentSourceBill(bill, row, allowed.billId,
                    allowed.existingSourceRefHash, userId, ledgerId)) {
                approvedSeen = true;
            }
        }
        if (sameSource) {
            return "ALREADY_COMMITTED";
        }
        if (deletedSameAmount) {
            return "DELETED_SOURCE";
        }
        if (activeSameAmount != 1 || !allowed.billId.equals(activeSameAmountId) || !approvedSeen) {
            return "HISTORY_SUSPECTED_OVERLAP";
        }
        return "OK";
    }

    /**
     * 既有账单必须：未删除、方向/金额一致，且能通过已入批次行 + committed_source_key + 旧回执关系
     * 核证其来源指纹等于清单钉住的 different source；不依赖可变的账单备注。
     */
    private boolean isApprovedDifferentSourceBill(Bill bill, BillBatchRow row, Long allowedBillId,
                                                  String existingSourceRefHash, Long userId, Long ledgerId) {
        if (bill == null || bill.getId() == null || !bill.getId().equals(allowedBillId)
                || !Objects.equals(bill.getLedgerId(), ledgerId)
                || Boolean.TRUE.equals(bill.getDeleted()) || !sameDirectionAndAmount(bill, row)
                || StrUtil.isBlank(existingSourceRefHash)) {
            return false;
        }
        List<BillBatchRow> linked = billBatchRowMapper.selectByLinkedBillForUpdate(
                userId, ledgerId, allowedBillId);
        if (linked.size() != 1) {
            return false;
        }
        BillBatchRow linkedRow = linked.get(0);
        return existingSourceRefHash.equalsIgnoreCase(linkedRow.getSourceRefHash())
                && !row.getSourceRefHash().equalsIgnoreCase(linkedRow.getSourceRefHash())
                && isAuthoritativeLinkedRow(linkedRow, allowedBillId, existingSourceRefHash, userId, ledgerId);
    }

    private static boolean sameDirectionAndAmount(Bill bill, BillBatchRow row) {
        return bill.getType() != null && bill.getType().equals(row.getDirection())
                && bill.getAmount() != null && row.getAmount() != null
                && bill.getAmount().compareTo(row.getAmount()) == 0;
    }

    private static String sourceReuseText(String conclusion) {
        if ("HISTORY_SUSPECTED_OVERLAP".equals(conclusion)) {
            return "限定窗口内存在同方向同金额既有账单，历史去重覆盖不明，拒绝自动写入";
        }
        if ("AMBIGUOUS".equals(conclusion)) {
            return "来源关联不唯一或候选超限，未作确定结论";
        }
        if ("INSUFFICIENT_IDENTITY".equals(conclusion)) {
            return "缺少完整来源指纹或发生时间";
        }
        return "来源去重无法确认，拒绝自动写入";
    }

    private static boolean isUnknownTypeEvidence(BillBatchRow row) {
        return BillBatchParser.REASON_UNKNOWN_TYPE_CASH_REWARD.equals(row.getReasonCode())
                || BillBatchParser.REASON_UNKNOWN_TYPE_SUBSCRIPTION.equals(row.getReasonCode());
    }

    /**
     * 本人确认对外支出的写前复核：只认新解析器固化的客观微信转账资格，不回推旧草稿/备注。
     */
    private static boolean isOwnerConfirmableExternalRow(BillBatchRow row) {
        if (row == null
                || !BillBatchParser.REASON_EXTERNAL_PAYMENT_CONFIRM.equals(row.getReasonCode())
                || !"WECHAT_XLSX".equals(row.getSourceType())
                || !"WECHAT".equals(row.getSourceChannel())
                || row.getSummary() == null || !row.getSummary().contains("转账")
                || row.getDirection() == null || row.getDirection() != DIR_EXPENSE
                || row.getAmount() == null || row.getAmount().signum() <= 0
                || row.getOccurredAt() == null) {
            return false;
        }
        return StrUtil.isNotBlank(row.getSourceRefHash()) && StrUtil.isNotBlank(row.getSourceIdentityHash());
    }

    private static String expectedException(String reasonCode) {
        return BillBatchParser.REASON_UNKNOWN_TYPE_CASH_REWARD.equals(reasonCode)
                ? "CASH_REWARD" : "SUBSCRIPTION";
    }

    /**
     * 例外写前复核：只依赖批次固化的结构化字段，不重新读取备注/名称作为正向证据。
     */
    private static boolean evidenceStillValid(BillBatchRow row, String expected) {
        if (StrUtil.isBlank(row.getSourceType()) || StrUtil.isBlank(row.getSourceRefHash())
                || row.getAmount() == null || row.getAmount().signum() <= 0 || row.getOccurredAt() == null) {
            return false;
        }
        boolean sourceSupported = "ALIPAY_DETAIL".equals(row.getSourceType())
                || "ALIPAY_FLOW".equals(row.getSourceType())
                || "WECHAT_XLSX".equals(row.getSourceType());
        if (!sourceSupported) {
            return false;
        }
        if ("CASH_REWARD".equals(expected)) {
            return row.getDirection() != null && row.getDirection() == DIR_INCOME;
        }
        return row.getDirection() != null && row.getDirection() == DIR_EXPENSE;
    }

    private static boolean isUncommittedReady(BillBatchRow row) {
        return row != null && row.getStatus() != null && row.getStatus() == ROW_READY && row.getBillId() == null;
    }

    private static boolean requiresSourceIdentity(BillBatchRow row) {
        if (row == null || StrUtil.isBlank(row.getSourceType())) {
            return false;
        }
        String type = row.getSourceType();
        return "ALIPAY_DETAIL".equals(type) || "ALIPAY_FLOW".equals(type)
                || "WECHAT_XLSX".equals(type) || BillBatchParser.TYPE_BANK_PDF.equals(type);
    }

    private static boolean isNeedsMapping(BillBatchRow row) {
        return row != null && row.getStatus() != null && row.getStatus() == ROW_PENDING
                && "NEEDS_MAPPING".equals(row.getReasonCode());
    }

    private static BillBatchRow rowByNo(List<BillBatchRow> rows, Integer rowNo) {
        for (BillBatchRow row : rows) {
            if (row.getRowNo() != null && row.getRowNo().equals(rowNo)) {
                return row;
            }
        }
        return null;
    }

    private String normalizeApplyRequestKey(String requestKey) {
        String value = requestKey == null ? "" : requestKey.trim();
        if (value.isEmpty() || value.length() > 64) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_APPLY_REQUEST_KEY_REQUIRED);
        }
        return value;
    }

    private static String normalizeException(String exception) {
        return exception == null ? "" : exception.trim().toUpperCase(java.util.Locale.ROOT);
    }

    private String applyPayloadHash(BillBatchApplyBO bo) {
        List<BillBatchApplyBO.Item> sorted = new ArrayList<>(bo.getRows());
        sorted.sort(Comparator.comparing(BillBatchApplyBO.Item::getRowNo));
        StringBuilder sb = new StringBuilder().append(bo.getExpectedVersion()).append('|')
                .append(bo.getContentHash()).append('|');
        for (BillBatchApplyBO.Item item : sorted) {
            sb.append(item.getRowNo()).append(':').append(item.getCategoryId()).append(':')
                    .append(item.getWalletId()).append(':').append(normalizeException(item.getException())).append(';');
        }
        if (bo.getExternalExpenseRows() != null) {
            List<BillBatchApplyBO.Item> external = new ArrayList<>(bo.getExternalExpenseRows());
            external.sort(Comparator.comparing(BillBatchApplyBO.Item::getRowNo));
            sb.append("|external|");
            for (BillBatchApplyBO.Item item : external) {
                sb.append(item.getRowNo()).append(':').append(item.getCategoryId()).append(':')
                        .append(item.getWalletId()).append(';');
            }
        }
        if (bo.getConfirmedWalletRows() != null) {
            List<BillBatchApplyBO.Item> wallets = new ArrayList<>(bo.getConfirmedWalletRows());
            wallets.sort(Comparator.comparing(BillBatchApplyBO.Item::getRowNo));
            sb.append("|wallets|");
            for (BillBatchApplyBO.Item item : wallets) {
                sb.append(item.getRowNo()).append(':').append(item.getCategoryId()).append(':')
                        .append(item.getWalletId()).append(';');
            }
        }
        return DigestUtil.sha256Hex(sb.toString());
    }

    private String rowNoText(List<Integer> rowNos) {
        List<Integer> sorted = new ArrayList<>(rowNos);
        sorted.sort(Comparator.naturalOrder());
        int limit = Math.min(sorted.size(), 50);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < limit; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(sorted.get(i));
        }
        if (sorted.size() > limit) {
            sb.append(" 等 ").append(sorted.size()).append(" 行");
        }
        return sb.toString();
    }

    private JSONObject parseApplyReceipt(BillBatch batch) {
        if (batch == null || StrUtil.isBlank(batch.getReceipt())) {
            return null;
        }
        try {
            JSONObject receipt = JSONUtil.parseObj(batch.getReceipt());
            return APPLY_RECEIPT_TYPE.equals(receipt.getStr("type")) ? receipt : null;
        } catch (Exception e) {
            return null;
        }
    }

    private BillBatchApplyVO applyVOFromReceipt(BillBatch batch, JSONObject receipt) {
        if (receipt == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_APPLY_RECEIPT_NOT_FOUND);
        }
        BillBatchApplyVO vo = new BillBatchApplyVO();
        vo.setBatchId(batch.getId());
        vo.setLedgerId(batch.getLedgerId());
        vo.setStatus(batch.getStatus());
        vo.setVersion(receipt.getInt("version", batch.getVersion()));
        vo.setContentHash(batch.getContentHash());
        vo.setRequestKey(receipt.getStr("requestKey"));
        vo.setClosed(receipt.getBool("closed", Boolean.FALSE));
        vo.setSubmittedCount(receipt.getInt("submittedCount", 0));
        vo.setIncomeAmount(new BigDecimal(receipt.getStr("incomeAmount", "0.00")));
        vo.setExpenseAmount(new BigDecimal(receipt.getStr("expenseAmount", "0.00")));
        String submittedTime = receipt.getStr("submittedTime");
        vo.setSubmittedTime(StrUtil.isBlank(submittedTime) ? null : LocalDateTime.parse(submittedTime));
        vo.setRows(decodeApplyRows(receipt));
        return vo;
    }

    /**
     * 紧凑回执行编码（格式 2）：成功行仅存 rowNo:billId；非成功行按 result/reasonCode 分组存行号区间，
     * 组内 reasonText 只存一次。2000 行、4 位行号、19 位 Long 的真实最坏分布仍显著低于 TEXT 65535 B。
     * <p>公开回执的逐行去向、原因和 billId 均可完整重建；不存计数代替逐行结果。
     */
    static void putCompactApplyRows(Map<String, Object> receipt, List<BillBatchApplyVO.RowResult> results) {
        StringBuilder written = new StringBuilder();
        List<Map<String, Object>> groups = new ArrayList<>();
        List<List<Integer>> groupRows = new ArrayList<>();
        Map<String, Integer> groupIndex = new LinkedHashMap<>();
        for (BillBatchApplyVO.RowResult result : results) {
            if (APPLY_RESULT_WRITTEN.equals(result.getResult())) {
                if (written.length() > 0) {
                    written.append(',');
                }
                written.append(result.getRowNo()).append(':').append(result.getBillId());
                continue;
            }
            String key = result.getResult() + '\u0001' + result.getReasonCode();
            Integer index = groupIndex.get(key);
            if (index == null) {
                index = groups.size();
                groupIndex.put(key, index);
                Map<String, Object> group = new LinkedHashMap<>();
                group.put("r", result.getResult());
                group.put("c", result.getReasonCode());
                group.put("t", result.getReasonText());
                groups.add(group);
                groupRows.add(new ArrayList<>());
            }
            groupRows.get(index).add(result.getRowNo());
        }
        receipt.put("w", written.toString());
        if (!groups.isEmpty()) {
            List<Map<String, Object>> encoded = new ArrayList<>();
            for (int i = 0; i < groups.size(); i++) {
                Map<String, Object> group = groups.get(i);
                group.put("n", formatRowNos(groupRows.get(i)));
                encoded.add(group);
            }
            receipt.put("g", encoded);
        }
    }

    /**
     * 回执行解码：格式 2 紧凑重建；无 fmt 的旧逐行 rows 仅作只读兼容，旧非 apply 回执不走此分支。
     */
    static List<BillBatchApplyVO.RowResult> decodeApplyRows(JSONObject receipt) {
        List<BillBatchApplyVO.RowResult> results = new ArrayList<>();
        if (receipt.getInt("fmt", 1) >= 2) {
            String written = receipt.getStr("w", "");
            if (!written.isEmpty()) {
                for (String part : written.split(",")) {
                    int separator = part.indexOf(':');
                    if (separator <= 0) {
                        throw receiptCorrupt();
                    }
                    BillBatchApplyVO.RowResult result = new BillBatchApplyVO.RowResult();
                    result.setRowNo(Integer.parseInt(part.substring(0, separator)));
                    result.setBillId(Long.parseLong(part.substring(separator + 1)));
                    result.setResult(APPLY_RESULT_WRITTEN);
                    result.setReasonCode(APPLY_REASON_COMMITTED);
                    result.setReasonText(APPLY_WRITTEN_REASON_TEXT);
                    results.add(result);
                }
            }
            JSONArray groups = receipt.getJSONArray("g");
            if (groups != null) {
                for (int i = 0; i < groups.size(); i++) {
                    JSONObject group = groups.getJSONObject(i);
                    String resultText = group.getStr("r");
                    String reasonCode = group.getStr("c");
                    String reasonText = group.getStr("t");
                    for (Integer rowNo : parseRowNos(group.getStr("n", ""))) {
                        BillBatchApplyVO.RowResult result = new BillBatchApplyVO.RowResult();
                        result.setRowNo(rowNo);
                        result.setResult(resultText);
                        result.setReasonCode(reasonCode);
                        result.setReasonText(reasonText);
                        results.add(result);
                    }
                }
            }
        } else {
            JSONArray rows = receipt.getJSONArray("rows");
            if (rows != null) {
                for (int i = 0; i < rows.size(); i++) {
                    JSONObject item = rows.getJSONObject(i);
                    BillBatchApplyVO.RowResult result = new BillBatchApplyVO.RowResult();
                    result.setRowNo(item.getInt("rowNo"));
                    result.setResult(item.getStr("result"));
                    result.setReasonCode(item.getStr("reasonCode"));
                    result.setReasonText(item.getStr("reasonText"));
                    String billId = item.getStr("billId");
                    result.setBillId(StrUtil.isBlank(billId) ? null : Long.valueOf(billId));
                    results.add(result);
                }
            }
        }
        results.sort(Comparator.comparing(BillBatchApplyVO.RowResult::getRowNo));
        return results;
    }

    private static String formatRowNos(List<Integer> rowNos) {
        List<Integer> sorted = new ArrayList<>(rowNos);
        sorted.sort(Comparator.naturalOrder());
        StringBuilder sb = new StringBuilder();
        int i = 0;
        while (i < sorted.size()) {
            int start = sorted.get(i);
            int end = start;
            while (i + 1 < sorted.size() && sorted.get(i + 1) == end + 1) {
                i++;
                end = sorted.get(i);
            }
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(start);
            if (end > start) {
                sb.append('-').append(end);
            }
            i++;
        }
        return sb.toString();
    }

    private static List<Integer> parseRowNos(String text) {
        List<Integer> rowNos = new ArrayList<>();
        if (StrUtil.isBlank(text)) {
            return rowNos;
        }
        for (String part : text.split(",")) {
            int dash = part.indexOf('-');
            int start;
            int end;
            try {
                start = Integer.parseInt(dash > 0 ? part.substring(0, dash) : part);
                end = dash > 0 ? Integer.parseInt(part.substring(dash + 1)) : start;
            } catch (NumberFormatException e) {
                throw receiptCorrupt();
            }
            if (start < 1 || end < start || end - start >= APPLY_MAX_ROWS) {
                throw receiptCorrupt();
            }
            for (int rowNo = start; rowNo <= end; rowNo++) {
                rowNos.add(rowNo);
                if (rowNos.size() > APPLY_MAX_ROWS) {
                    throw receiptCorrupt();
                }
            }
        }
        return rowNos;
    }

    private static ServiceException receiptCorrupt() {
        return ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_APPLY_RECEIPT_NOT_FOUND);
    }


    /**
     * 受限补录允许排除的唯一既有账单（仅 A1），仍会在写入前逐项复核。
     */
    private static final class ApprovedOverlap {

        private final Long billId;
        private final String existingSourceRefHash;

        private ApprovedOverlap(Long billId, String existingSourceRefHash) {
            this.billId = billId;
            this.existingSourceRefHash = existingSourceRefHash;
        }
    }

    private static final class ApplyEligible {
        private final BillBatchRow row;
        private final Long categoryId;
        private final Long walletId;
        private final String committedSourceKey;
        private final BillBatchApplyVO.RowResult result;
        private Long billId;

        private ApplyEligible(BillBatchRow row, Long categoryId, Long walletId,
                              String committedSourceKey, BillBatchApplyVO.RowResult result) {
            this.row = row;
            this.categoryId = categoryId;
            this.walletId = walletId;
            this.committedSourceKey = committedSourceKey;
            this.result = result;
        }
    }

    private static final class ApplyDecision {
        private final BillBatchApplyVO.RowResult result;
        private final ApplyEligible eligible;

        private ApplyDecision(BillBatchApplyVO.RowResult result, ApplyEligible eligible) {
            this.result = result;
            this.eligible = eligible;
        }

        private static ApplyDecision rejected(Integer rowNo, String reasonCode, String reasonText) {
            return new ApplyDecision(result(rowNo, APPLY_RESULT_REJECTED, reasonCode, reasonText, null), null);
        }

        private static ApplyDecision outcome(BillBatchRow row, String result, String reasonCode,
                                             String reasonText, Long billId) {
            return new ApplyDecision(result(row.getRowNo(), result, reasonCode, reasonText, billId), null);
        }

        private static BillBatchApplyVO.RowResult result(Integer rowNo, String result, String reasonCode,
                                                         String reasonText, Long billId) {
            BillBatchApplyVO.RowResult rowResult = new BillBatchApplyVO.RowResult();
            rowResult.setRowNo(rowNo);
            rowResult.setResult(result);
            rowResult.setReasonCode(reasonCode);
            rowResult.setReasonText(reasonText);
            rowResult.setBillId(billId);
            return rowResult;
        }
    }

    private BillSourceReconcileVO reconcileRow(Long ledgerId, Long userId, BillBatchRow row) {        if (row.getBillId() != null) {
            Bill bill = billMapper.selectByIdIncludingDeleted(row.getBillId(), ledgerId);
            if (bill == null) {
                return reconcileResult(row.getRowNo(), "DELETED_OR_MISSING", "当前行关联账单不存在", null);
            }
            if (Boolean.TRUE.equals(bill.getDeleted())) {
                return reconcileResult(row.getRowNo(), "DELETED_SOURCE", "当前行关联账单已删除，不复活", null);
            }
            return reconcileResult(row.getRowNo(), "ALREADY_COMMITTED", "当前行已有有效提交账单", bill.getId());
        }
        if (StrUtil.isBlank(row.getSourceRefHash())) {
            return reconcileResult(row.getRowNo(), "INSUFFICIENT_IDENTITY", "缺少来源指纹", null);
        }
        String committedSourceKey = DigestUtil.sha256Hex(
                userId + "|" + ledgerId + "|" + row.getSourceRefHash());
        List<BillBatchRow> linkedRows = billBatchRowMapper.selectByCommittedSourceKey(
                userId, ledgerId, committedSourceKey, row.getId(), 2);
        if (linkedRows.size() > 1) {
            return reconcileResult(row.getRowNo(), "AMBIGUOUS", "提交来源键对应多条批次来源关联", null);
        }
        if (linkedRows.size() == 1) {
            BillBatchRow linked = linkedRows.get(0);
            if (linked.getBillId() == null) {
                return reconcileResult(row.getRowNo(), "DELETED_OR_MISSING", "已提交来源关联缺少账单", null);
            }
            Bill bill = billMapper.selectByIdIncludingDeleted(linked.getBillId(), ledgerId);
            if (bill == null) {
                return reconcileResult(row.getRowNo(), "DELETED_OR_MISSING", "已提交来源关联账单不存在", null);
            }
            if (Boolean.TRUE.equals(bill.getDeleted())) {
                return reconcileResult(row.getRowNo(), "DELETED_SOURCE", "已提交来源关联账单已删除，不复活", null);
            }
            return reconcileResult(row.getRowNo(), "MATCHED", "已由其他批次提交来源关联", bill.getId());
        }
        if (row.getOccurredAt() == null) {
            return reconcileResult(row.getRowNo(), "INSUFFICIENT_IDENTITY", "缺少发生时间", null);
        }
        if (!"ALIPAY_DETAIL".equals(row.getSourceType()) && !"ALIPAY_FLOW".equals(row.getSourceType())) {
            return reconcileResult(row.getRowNo(), "NO_EVIDENCE", "当前来源类型无已支持的历史备注格式", null);
        }
        LocalDateTime start = row.getOccurredAt().minusDays(RECONCILE_WINDOW_DAYS);
        LocalDateTime end = row.getOccurredAt().plusDays(RECONCILE_WINDOW_DAYS).plusSeconds(1);
        List<Bill> candidates = billMapper.selectSourceReconcileCandidates(
                ledgerId, start, end, RECONCILE_CANDIDATE_LIMIT + 1);
        if (candidates.size() > RECONCILE_CANDIDATE_LIMIT) {
            return reconcileResult(row.getRowNo(), "TRUNCATED", "限定窗口候选超过上限，未作确定结论", null);
        }
        int activeMatches = 0;
        int deletedMatches = 0;
        Long activeBillId = null;
        boolean sawFullTxn = false;
        for (Bill bill : candidates) {
            String remark = bill.getRemark();
            if (StrUtil.isBlank(remark)) {
                continue;
            }
            String sourceSha = extractSourceSha(remark);
            boolean fullTxn = extractFullTxn(remark);
            if (sourceSha != null && sourceSha.equalsIgnoreCase(row.getSourceRefHash())) {
                if (Boolean.TRUE.equals(bill.getDeleted())) {
                    deletedMatches++;
                } else {
                    activeMatches++;
                    activeBillId = bill.getId();
                }
            } else if (fullTxn) {
                sawFullTxn = true;
            }
        }
        if (activeMatches > 1) {
            return reconcileResult(row.getRowNo(), "AMBIGUOUS", "来源指纹命中多张有效账单", null);
        }
        if (activeMatches == 1) {
            return reconcileResult(row.getRowNo(), "MATCHED", "来源指纹唯一匹配有效账单", activeBillId);
        }
        if (deletedMatches > 0) {
            return reconcileResult(row.getRowNo(), "DELETED_SOURCE", "仅命中已删除账单，不复活", null);
        }
        if (sawFullTxn) {
            return reconcileResult(row.getRowNo(), "INSUFFICIENT_IDENTITY", "仅有完整交易号，缺少可证明账户身份的兼容来源哈希", null);
        }
        return reconcileResult(row.getRowNo(), "NO_EVIDENCE", "限定窗口内无兼容来源证据", null);
    }

    private BillSourceReconcileVO reconcileResult(Integer rowNo, String conclusion, String reason, Long billId) {
        BillSourceReconcileVO vo = new BillSourceReconcileVO();
        vo.setRowNo(rowNo);
        vo.setConclusion(conclusion);
        vo.setReason(reason);
        vo.setBillId(billId);
        return vo;
    }

    private static String extractSourceSha(String remark) {
        Matcher matcher = RECONCILE_SOURCE_SHA.matcher(remark);
        return matcher.find() ? matcher.group(1) : null;
    }

    private static boolean extractFullTxn(String remark) {
        return RECONCILE_FULL_TXN.matcher(remark).find();
    }

    private BillBatch loadOwned(Long batchId) {
        if (batchId == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_NOT_EXISTS);
        }
        BillBatch batch = billBatchMapper.selectById(batchId);
        if (batch == null || !Objects.equals(batch.getUserId(), LoginUserContext.getUserId())) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_NOT_EXISTS);
        }
        ledgerService.validateLedgerOwner(batch.getLedgerId());
        return batch;
    }

    private BillBatch lockOwned(Long batchId) {
        BillBatch batch = billBatchMapper.selectByIdForUpdate(batchId);
        if (batch == null || !Objects.equals(batch.getUserId(), LoginUserContext.getUserId())) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_NOT_EXISTS);
        }
        ledgerService.validateLedgerOwner(batch.getLedgerId());
        return batch;
    }

    private void ensureDraftUsable(BillBatch batch) {
        if (batch.getStatus() == null || batch.getStatus() != BATCH_DRAFT) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_STATUS_INVALID);
        }
        if (batch.getExpiresTime() != null && !batch.getExpiresTime().isAfter(LocalDateTime.now())) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_EXPIRED);
        }
    }

    /**
     * 本地整理结构化/受限补录批次只允许经各自内部路径写入；旧草稿/确认/apply/核对入口一律拒绝。
     */
    private void ensureNotStructured(BillBatch batch) {
        if (batch != null && (SOURCE_LOCAL_STRUCTURED.equals(batch.getSourceType())
                || SOURCE_RESTRICTED_COMMIT.equals(batch.getSourceType()))) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_STATUS_INVALID);
        }
    }

    private void ensureVersion(BillBatch batch, Integer expectedVersion) {
        if (expectedVersion == null || !Objects.equals(batch.getVersion(), expectedVersion)) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_VERSION_STALE);
        }
    }

    private List<BillBatchRow> listRows(Long batchId, Integer status) {
        LambdaQueryWrapperX<BillBatchRow> wrapper = new LambdaQueryWrapperX<>();
        wrapper.eq(BillBatchRow::getBatchId, batchId);
        if (status != null) {
            wrapper.eq(BillBatchRow::getStatus, status);
        }
        wrapper.orderByAsc(BillBatchRow::getRowNo);
        return billBatchRowMapper.selectList(wrapper);
    }

    private List<BillBatchRow> firstPage(Long batchId) {
        List<BillBatchRow> all = listRows(batchId, null);
        return all.size() <= 50 ? all : new ArrayList<>(all.subList(0, 50));
    }

    private void validateCategory(BillBatch batch, BillBatchRow row, Long categoryId) {
        Category category = categoryMapper.selectById(categoryId);
        if (category == null
                || (!Objects.equals(category.getLedgerId(), 0L) && !Objects.equals(category.getLedgerId(), batch.getLedgerId()))
                || (category.getStatus() != null && category.getStatus() != 0)
                || row.getDirection() == null
                || !Objects.equals(category.getType(), row.getDirection())) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_ROW_CATEGORY_INVALID);
        }
    }

    private void validateWallet(BillBatch batch, Long walletId) {
        Wallet wallet = walletMapper.selectById(walletId);
        if (wallet == null || !Objects.equals(wallet.getLedgerId(), batch.getLedgerId())
                || (wallet.getStatus() != null && wallet.getStatus() != 0)) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_ROW_WALLET_INVALID);
        }
    }

    private static Integer requiredWalletType(String channel) {
        if (channel == null) {
            return null;
        }
        switch (channel.trim().toUpperCase(Locale.ROOT)) {
            case "HUABEI":
                return 22;
            case "CREDIT_CARD":
                return 21;
            case "BANK":
                return 14;
            case "WECHAT":
                return 13;
            case "ALIPAY":
                return 12;
            case "CASH":
                return 11;
            default:
                return null;
        }
    }

    private boolean isMappable(BillBatchRow row) {
        // 有服务端证据的 UNKNOWN_TYPE 例外行只允许经精确选集 + 例外授权写入，
        // 不允许 prepare/站内 mapping 把它变成普通 READY 而绕过例外门禁。
        if (isUnknownTypeEvidence(row)) {
            return false;
        }
        if (row.getStatus() == null || row.getStatus() == ROW_EXCLUDED) {
            return false;
        }
        if (row.getStatus() == ROW_READY) {
            return true;
        }
        return "NEEDS_MAPPING".equals(row.getReasonCode())
                || BillBatchParser.REASON_EXTERNAL_PAYMENT_CONFIRM.equals(row.getReasonCode());
    }

    private void updateReadyStatus(BillBatchRow row) {
        if (row.getStatus() != null && row.getStatus() == ROW_EXCLUDED) {
            return;
        }
        if (BillBatchParser.REASON_EXTERNAL_PAYMENT_CONFIRM.equals(row.getReasonCode())) {
            row.setStatus(ROW_PENDING);
            row.setReasonText(row.getCategoryId() != null && row.getWalletId() != null
                    ? "已选择分类/钱包；需本人确认“记为对外支出”后才可提交"
                    : "微信转账：请选择分类/钱包，并在预览中确认具体行后记为对外支出");
            return;
        }
        if (row.getCategoryId() != null && row.getWalletId() != null
                && row.getDirection() != null && row.getDirection() != 0
                && row.getAmount() != null && row.getOccurredAt() != null) {
            row.setStatus(ROW_READY);
            row.setReasonCode("READY");
            row.setReasonText("已具备分类/钱包，可提交");
        } else {
            row.setStatus(ROW_PENDING);
            row.setReasonCode("NEEDS_MAPPING");
            row.setReasonText("需要选择分类和钱包");
        }
    }

    private void updateRowFields(BillBatchRow row) {
        LambdaUpdateWrapper<BillBatchRow> update = new LambdaUpdateWrapper<>();
        update.eq(BillBatchRow::getId, row.getId())
                .set(BillBatchRow::getCategoryId, row.getCategoryId())
                .set(BillBatchRow::getWalletId, row.getWalletId())
                .set(BillBatchRow::getStatus, row.getStatus())
                .set(BillBatchRow::getReasonCode, row.getReasonCode())
                .set(BillBatchRow::getReasonText, row.getReasonText())
                .set(BillBatchRow::getManualEdited, row.getManualEdited())
                .set(BillBatchRow::getCommittedSourceKey, row.getCommittedSourceKey())
                .set(BillBatchRow::getCanonicalCommittedKey, row.getCanonicalCommittedKey())
                .set(BillBatchRow::getBillId, row.getBillId());
        billBatchRowMapper.update(null, update);
    }

    /**
     * 账单备注：只取草稿持久化的原账单有意义备注；旧草稿为空则沿用空值，不用类别/店名倒造。
     */
    private String remark(BillBatchRow row) {
        String source = row.getSourceRemark();
        if (StrUtil.isBlank(source)) {
            return "";
        }
        return source.length() > 255 ? source.substring(0, 255) : source;
    }

    private void refresh(BillBatch batch) {
        List<BillBatchRow> rows = listRows(batch.getId(), null);
        int ready = 0;
        int pending = 0;
        int excluded = 0;
        BigDecimal income = BigDecimal.ZERO;
        BigDecimal expense = BigDecimal.ZERO;
        BigDecimal unknown = BigDecimal.ZERO;
        for (BillBatchRow row : rows) {
            if (row.getStatus() != null && row.getStatus() == ROW_READY) {
                ready++;
            } else if (row.getStatus() != null && row.getStatus() == ROW_EXCLUDED) {
                excluded++;
            } else {
                pending++;
            }
            BigDecimal amount = row.getAmount() == null ? BigDecimal.ZERO : row.getAmount();
            if (row.getDirection() != null && row.getDirection() == DIR_EXPENSE) {
                expense = expense.add(amount);
            } else if (row.getDirection() != null && row.getDirection() == DIR_INCOME) {
                income = income.add(amount);
            } else {
                unknown = unknown.add(amount);
            }
        }
        batch.setTotalRows(rows.size());
        batch.setReadyRows(ready);
        batch.setPendingRows(pending);
        batch.setExcludedRows(excluded);
        batch.setIncomeAmount(MoneyUtils.priceScale(income));
        batch.setExpenseAmount(MoneyUtils.priceScale(expense));
        batch.setUnknownAmount(MoneyUtils.priceScale(unknown));
        batch.setContentHash(contentHash(batch, rows));
        billBatchMapper.updateById(batch);
    }

    private String contentHash(BillBatch batch, List<BillBatchRow> rows) {
        List<BillBatchRow> sorted = new ArrayList<>(rows);
        sorted.sort(Comparator.comparing(BillBatchRow::getRowNo));
        StringBuilder sb = new StringBuilder();
        sb.append(batch.getVersion()).append('|').append(batch.getSourceType()).append('|')
                .append(batch.getSourceAccountAlias()).append('|');
        for (BillBatchRow row : sorted) {
            sb.append(row.getRowNo()).append(':')
                    .append(row.getStatus()).append(':')
                    .append(row.getDirection()).append(':')
                    .append(row.getAmount()).append(':')
                    .append(row.getOccurredAt()).append(':')
                    .append(row.getCategoryId()).append(':')
                    .append(row.getWalletId()).append(':')
                    .append(row.getSummary()).append(';');
        }
        return DigestUtil.sha256Hex(sb.toString());
    }

    private String requestHash(Integer expectedVersion, List<BillBatchPrepareBO.Mapping> mappings) {
        List<BillBatchPrepareBO.Mapping> sorted = new ArrayList<>(mappings);
        sorted.sort(Comparator.comparing(BillBatchPrepareBO.Mapping::getRowNo));
        StringBuilder sb = new StringBuilder().append(expectedVersion);
        for (BillBatchPrepareBO.Mapping m : sorted) {
            sb.append('|').append(m.getRowNo()).append(':').append(m.getCategoryId()).append(':').append(m.getWalletId());
        }
        return DigestUtil.sha256Hex(sb.toString());
    }

    private String normalizeAlias(String alias) {
        String value = alias == null ? "" : alias.trim();
        if (value.isEmpty() || value.length() > 64) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_SOURCE_ALIAS_INVALID);
        }
        return value;
    }

    private String normalizeRequestKey(String requestKey) {
        String value = requestKey == null ? "" : requestKey.trim();
        if (value.isEmpty()) {
            return null;
        }
        if (value.length() > 64) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_REQUEST_CONFLICT);
        }
        return value;
    }

    private BillBatchUploadVO toUploadVO(BillBatch batch) {
        BillBatchUploadVO vo = new BillBatchUploadVO();
        vo.setBatchId(batch.getId());
        vo.setLedgerId(batch.getLedgerId());
        vo.setSourceType(batch.getSourceType());
        vo.setSourceAccountAlias(batch.getSourceAccountAlias());
        vo.setStatus(batch.getStatus());
        vo.setVersion(batch.getVersion());
        vo.setContentHash(batch.getContentHash());
        vo.setTotalRows(batch.getTotalRows());
        vo.setReadyRows(batch.getReadyRows());
        vo.setPendingRows(batch.getPendingRows());
        vo.setExcludedRows(batch.getExcludedRows());
        vo.setIncomeAmount(batch.getIncomeAmount());
        vo.setExpenseAmount(batch.getExpenseAmount());
        vo.setUnknownAmount(batch.getUnknownAmount());
        vo.setExpiresTime(batch.getExpiresTime());
        return vo;
    }

    private BillBatchVO toVO(BillBatch batch, List<BillBatchRow> rows) {
        BillBatchVO vo = new BillBatchVO();
        vo.setId(batch.getId());
        vo.setLedgerId(batch.getLedgerId());
        vo.setSourceType(batch.getSourceType());
        vo.setSourceAccountAlias(batch.getSourceAccountAlias());
        vo.setStatus(batch.getStatus());
        vo.setVersion(batch.getVersion());
        vo.setContentHash(batch.getContentHash());
        vo.setTotalRows(batch.getTotalRows());
        vo.setReadyRows(batch.getReadyRows());
        vo.setPendingRows(batch.getPendingRows());
        vo.setExcludedRows(batch.getExcludedRows());
        vo.setIncomeAmount(batch.getIncomeAmount());
        vo.setExpenseAmount(batch.getExpenseAmount());
        vo.setUnknownAmount(batch.getUnknownAmount());
        vo.setExpiresTime(batch.getExpiresTime());
        vo.setSubmittedTime(batch.getSubmittedTime());
        vo.setReceipt(batch.getReceipt());
        List<BillBatchRowVO> rowVOs = new ArrayList<>();
        for (BillBatchRow row : rows) {
            BillBatchRowVO rv = new BillBatchRowVO();
            rv.setId(row.getId());
            rv.setRowNo(row.getRowNo());
            rv.setOccurredAt(row.getOccurredAt());
            rv.setDirection(row.getDirection());
            rv.setAmount(row.getAmount());
            rv.setSummary(row.getSummary());
            rv.setStatus(row.getStatus());
            rv.setReasonCode(row.getReasonCode());
            rv.setReasonText(row.getReasonText());
            rv.setCategoryId(row.getCategoryId());
            rv.setWalletId(row.getWalletId());
            rv.setManualEdited(row.getManualEdited());
            rv.setBillId(row.getBillId());
            rowVOs.add(rv);
        }
        vo.setRows(rowVOs);
        return vo;
    }
}
