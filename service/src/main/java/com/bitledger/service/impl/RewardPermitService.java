package com.bitledger.service.impl;

import cn.hutool.core.util.StrUtil;
import cn.hutool.crypto.digest.DigestUtil;
import cn.hutool.json.JSONUtil;
import com.bitledger.config.BillBatchProperties;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.mapper.BillBatchMapper;
import com.bitledger.mapper.BillBatchPermitMapper;
import com.bitledger.mapper.BillBatchPermitRowMapper;
import com.bitledger.mapper.BillBatchRowMapper;
import com.bitledger.pojo.BillBatch;
import com.bitledger.pojo.BillBatchPermit;
import com.bitledger.pojo.BillBatchPermitRow;
import com.bitledger.pojo.BillBatchRow;
import com.bitledger.pojo.bo.RewardPermitIssueSpec;
import com.bitledger.pojo.vo.RewardPermitResult;
import com.bitledger.service.McpAuthResult;
import com.bitledger.service.McpTokenService;
import com.bitledger.utils.ServiceExceptionUtil;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/**
 * 一次性奖励许可签发/撤销（仅本机受控运维入口调用；不开放给 MCP/HTTP 客户端）。
 * <p>签发时重新读取原件、核对来源批次与行不可变字段，只生成摘要与绑定记录；不保存交易号明文、
 * 完整备注、凭据或配置。原件来自运维在本机提供的路径，不验证平台签名。
 */
@Service
public class RewardPermitService {

    private static final int MAX_ROWS = 200;
    private static final int MAX_FILES = 8;
    private static final int MAX_BATCHES = 8;
    private static final int MIN_MINUTES = 1;
    private static final int MAX_MINUTES = 1440;
    /**
     * 微信交易号形态（本批为 45 位数字）；只做形态校验，不硬编码具体交易号。
     */
    private static final java.util.regex.Pattern WECHAT_TXN_PATTERN =
            java.util.regex.Pattern.compile("\\d{45}");

    @Resource
    private BillBatchProperties billBatchProperties;

    @Resource
    private McpTokenService mcpTokenService;

    @Resource
    private BillBatchMapper billBatchMapper;

    @Resource
    private BillBatchRowMapper billBatchRowMapper;

    @Resource
    private BillBatchPermitMapper billBatchPermitMapper;

    @Resource
    private BillBatchPermitRowMapper billBatchPermitRowMapper;

    @Resource
    private BillBatchServiceImpl billBatchService;

    /**
     * 签发一次性许可并创建只含选定行的派生草稿（同一事务）。
     */
    @Transactional(propagation = Propagation.REQUIRED)
    public RewardPermitResult issue(RewardPermitIssueSpec spec) {
        if (!billBatchProperties.isPermitIssueEnabled()) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_PERMIT_DISABLED);
        }
        validateSpec(spec);
        McpAuthResult auth = mcpTokenService.revalidateToken(spec.getTokenId());
        if (auth == null || !Objects.equals(auth.getUserId(), spec.getOwnerUserId())) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_TOKEN_INVALID);
        }
        if (!auth.isLedgerAuthorized(spec.getLedgerId())) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_LEDGER_FORBIDDEN);
        }
        if (!auth.isTwoTierWriteScope()) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_SCOPE_FORBIDDEN);
        }
        Long userId = spec.getOwnerUserId();
        Long ledgerId = spec.getLedgerId();
        String marker = spec.getActivityMarker().trim();
        String expectedType = spec.getExpectedType().trim();
        String specHash = specHash(spec);

        Map<String, byte[]> filesBySha = readFiles(spec.getSourceFiles());
        Set<Long> batchIds = new TreeSet<>();
        Set<String> fileShas = new TreeSet<>();
        Set<String> aliasWatermarkParts = new TreeSet<>();
        List<BillBatchRow> derivedRows = new ArrayList<>();
        List<BillBatchPermitRow> permitRows = new ArrayList<>();
        Set<String> seenCanonical = new LinkedHashSet<>();

        for (RewardPermitIssueSpec.SourceBatch sourceBatch : spec.getSourceBatches()) {
            BillBatch batch = billBatchMapper.selectByIdForUpdate(sourceBatch.getBatchId());
            if (batch == null || !Objects.equals(batch.getUserId(), userId)
                    || !Objects.equals(batch.getLedgerId(), ledgerId)
                    || batch.getStatus() == null || batch.getStatus() != 1
                    || !Objects.equals(batch.getVersion(), sourceBatch.getExpectedVersion())
                    || StrUtil.isBlank(batch.getContentHash())
                    || !batch.getContentHash().equalsIgnoreCase(sourceBatch.getExpectedContentHash())) {
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_PERMIT_SOURCE_MISMATCH);
            }
            // 许可入口只接受已审批的微信导出格式；其他平台一律拒绝。
            if (!BillBatchParser.TYPE_WECHAT.equals(batch.getSourceType())) {
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_PERMIT_SOURCE_MISMATCH);
            }
            billBatchService.validatePermitBinding(batch, spec.getCategoryId(), spec.getWalletId());
            byte[] original = null;
            String originalSha = null;
            for (Map.Entry<String, byte[]> candidate : filesBySha.entrySet()) {
                String expectedInputHash = DigestUtil.sha256Hex(
                        candidate.getKey() + "|" + batch.getSourceAccountAlias());
                if (expectedInputHash.equalsIgnoreCase(batch.getInputHash())) {
                    original = candidate.getValue();
                    originalSha = candidate.getKey();
                    break;
                }
            }
            if (original == null) {
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_PERMIT_SOURCE_MISMATCH);
            }
            BillBatchParser.Result parsed = BillBatchParser.parse(original, batch.getSourceAccountAlias());
            if (!batch.getSourceType().equals(parsed.getSourceType())) {
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_PERMIT_SOURCE_MISMATCH);
            }
            Map<Integer, BillBatchParser.Row> parsedByRowNo = new LinkedHashMap<>();
            for (BillBatchParser.Row parsedRow : parsed.getRows()) {
                parsedByRowNo.put(parsedRow.rowNo, parsedRow);
            }
            List<String> registered = billBatchMapper.selectRegisteredAliases(
                    userId, ledgerId, batch.getSourceType());
            if (registered.size() > 50) {
                // 已登记别名范围无法在受控上限内穷尽：fail closed，不能按别名猜身份。
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_PERMIT_SOURCE_MISMATCH);
            }
            Set<String> aliases = new LinkedHashSet<>();
            aliases.add(batch.getSourceAccountAlias());
            aliases.addAll(registered);
            for (String alias : aliases) {
                aliasWatermarkParts.add(batch.getSourceType() + "|" + alias);
            }
            batchIds.add(batch.getId());
            fileShas.add(originalSha);

            for (RewardPermitIssueSpec.Row rowSpec : sourceBatch.getRows()) {
                BillBatchRow sourceRow = billBatchRowMapper.selectByBatchIdAndRowNoForUpdate(
                        batch.getId(), rowSpec.getRowNo());
                BigDecimal amount = parseAmount(rowSpec.getAmount());
                LocalDateTime occurredAt = parseTime(rowSpec.getOccurredAt());
                if (sourceRow == null
                        || !Objects.equals(sourceRow.getUserId(), userId)
                        || !Objects.equals(sourceRow.getLedgerId(), ledgerId)
                        || StrUtil.isBlank(sourceRow.getSourceRefHash())
                        || !sourceRow.getSourceRefHash().equalsIgnoreCase(rowSpec.getSourceRefHash())
                        || sourceRow.getAmount() == null || sourceRow.getAmount().compareTo(amount) != 0
                        || !Objects.equals(sourceRow.getDirection(), rowSpec.getDirection())
                        || sourceRow.getOccurredAt() == null
                        || !sourceRow.getOccurredAt().withNano(0).equals(occurredAt.withNano(0))
                        || sourceRow.getBillId() != null
                        || StrUtil.isNotBlank(sourceRow.getCommittedSourceKey())) {
                    throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_PERMIT_SOURCE_MISMATCH);
                }
                BillBatchParser.Row parsedRow = parsedByRowNo.get(sourceRow.getRowNo());
                verifyParsedRow(parsedRow, sourceRow, expectedType, marker);
                String canonical = canonicalSourceKey(userId, ledgerId, sourceRow.getSourceType(),
                        parsedRow.rawTxn.trim());
                if (!seenCanonical.add(canonical)) {
                    // 同一平台+完整交易号经不同别名出现：签发阶段即拒绝，避免一许可内双写。
                    throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_PERMIT_SOURCE_MISMATCH);
                }

                BillBatchRow derived = new BillBatchRow();
                derived.setRowNo(derivedRows.size() + 1);
                derived.setSourceType(sourceRow.getSourceType());
                derived.setSourceRefHash(sourceRow.getSourceRefHash());
                derived.setSourceAccountAlias(sourceRow.getSourceAccountAlias());
                derived.setOccurredAt(sourceRow.getOccurredAt());
                derived.setDirection(sourceRow.getDirection());
                derived.setAmount(sourceRow.getAmount());
                derived.setSummary("现金奖励（一次性许可）");
                derived.setSourceRemark(null);
                derived.setStatus(0);
                derived.setReasonCode(BillBatchServiceImpl.PERMIT_ROW_REASON);
                derived.setReasonText("服务端一次性许可的现金奖励，仅可经许可入账");
                derived.setManualEdited(false);
                derived.setCategoryId(spec.getCategoryId());
                derived.setWalletId(spec.getWalletId());
                derivedRows.add(derived);

                BillBatchPermitRow permitRow = new BillBatchPermitRow();
                permitRow.setRowNo(derived.getRowNo());
                permitRow.setSourceBatchId(batch.getId());
                permitRow.setSourceRowNo(sourceRow.getRowNo());
                permitRow.setSourceType(sourceRow.getSourceType());
                permitRow.setSourceAccountAlias(sourceRow.getSourceAccountAlias());
                permitRow.setSourceRefHash(sourceRow.getSourceRefHash());
                permitRow.setAmount(sourceRow.getAmount());
                permitRow.setDirection(sourceRow.getDirection());
                permitRow.setOccurredAt(sourceRow.getOccurredAt());
                permitRow.setCategoryId(spec.getCategoryId());
                permitRow.setWalletId(spec.getWalletId());
                permitRow.setCanonicalSourceKey(canonical);
                permitRow.setAliasVariants(aliasVariantsJson(
                        sourceRow.getSourceType(), parsedRow.rawTxn, aliases));
                permitRows.add(permitRow);
            }
        }

        BillBatch derivedBatch = billBatchService.createPermitDerivedBatch(userId, ledgerId, specHash, derivedRows);

        BillBatchPermit permit = new BillBatchPermit();
        permit.setUserId(userId);
        permit.setLedgerId(ledgerId);
        permit.setTokenId(spec.getTokenId());
        permit.setDerivedBatchId(derivedBatch.getId());
        permit.setSourceBatchIds(joinIds(batchIds));
        permit.setSourceFileSha(String.join(",", fileShas));
        permit.setSpecHash(specHash);
        permit.setAliasWatermark(DigestUtil.sha256Hex(String.join("\n", aliasWatermarkParts)));
        permit.setStatus(BillBatchServiceImpl.PERMIT_STATUS_ACTIVE);
        permit.setExpiresTime(LocalDateTime.now().plusMinutes(spec.getExpiresMinutes()));
        permit.setOwnerAuthRef(spec.getOwnerAuthorizationRef().trim());
        billBatchPermitMapper.insert(permit);
        for (BillBatchPermitRow permitRow : permitRows) {
            permitRow.setPermitId(permit.getId());
            permitRow.setUserId(userId);
            permitRow.setLedgerId(ledgerId);
            billBatchPermitRowMapper.insert(permitRow);
        }

        RewardPermitResult result = new RewardPermitResult();
        result.setPermitId(permit.getId());
        result.setDerivedBatchId(derivedBatch.getId());
        result.setVersion(derivedBatch.getVersion());
        result.setContentHash(derivedBatch.getContentHash());
        result.setRowCount(derivedRows.size());
        result.setTotalAmount(derivedBatch.getIncomeAmount());
        result.setExpiresTime(permit.getExpiresTime());
        return result;
    }

    /**
     * 撤销未消费许可（幂等；已消费不可撤销）。
     */
    @Transactional(propagation = Propagation.REQUIRED)
    public void revoke(Long permitId, String ownerAuthorizationRef) {
        if (!billBatchProperties.isPermitIssueEnabled()) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_PERMIT_DISABLED);
        }
        if (permitId == null || StrUtil.isBlank(ownerAuthorizationRef)
                || ownerAuthorizationRef.trim().length() > 128) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_PERMIT_INVALID);
        }
        BillBatchPermit permit = billBatchPermitMapper.selectByIdForUpdate(permitId);
        if (permit == null || permit.getStatus() == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_PERMIT_INVALID);
        }
        if (permit.getStatus() == BillBatchServiceImpl.PERMIT_STATUS_CONSUMED) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_PERMIT_INVALID);
        }
        if (permit.getStatus() == BillBatchServiceImpl.PERMIT_STATUS_REVOKED) {
            return;
        }
        permit.setStatus(BillBatchServiceImpl.PERMIT_STATUS_REVOKED);
        billBatchPermitMapper.updateById(permit);
    }

    private void validateSpec(RewardPermitIssueSpec spec) {
        if (spec == null || spec.getOwnerUserId() == null || spec.getLedgerId() == null
                || spec.getTokenId() == null
                || StrUtil.isBlank(spec.getOwnerAuthorizationRef()) || spec.getOwnerAuthorizationRef().trim().length() > 128
                || spec.getExpiresMinutes() == null
                || spec.getExpiresMinutes() < MIN_MINUTES || spec.getExpiresMinutes() > MAX_MINUTES
                || StrUtil.isBlank(spec.getActivityMarker()) || spec.getActivityMarker().trim().length() > 64
                || StrUtil.isBlank(spec.getExpectedType()) || spec.getExpectedType().trim().length() > 32
                || spec.getCategoryId() == null || spec.getWalletId() == null
                || spec.getSourceFiles() == null || spec.getSourceFiles().isEmpty()
                || spec.getSourceFiles().size() > MAX_FILES
                || spec.getSourceBatches() == null || spec.getSourceBatches().isEmpty()
                || spec.getSourceBatches().size() > MAX_BATCHES) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_PERMIT_SOURCE_MISMATCH);
        }
        int rows = 0;
        for (RewardPermitIssueSpec.SourceFile file : spec.getSourceFiles()) {
            if (file == null || StrUtil.isBlank(file.getPath()) || StrUtil.isBlank(file.getSha256())
                    || file.getSha256().trim().length() != 64) {
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_PERMIT_SOURCE_MISMATCH);
            }
        }
        for (RewardPermitIssueSpec.SourceBatch batch : spec.getSourceBatches()) {
            if (batch == null || batch.getBatchId() == null || batch.getExpectedVersion() == null
                    || StrUtil.isBlank(batch.getExpectedContentHash()) || batch.getRows() == null
                    || batch.getRows().isEmpty()) {
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_PERMIT_SOURCE_MISMATCH);
            }
            rows += batch.getRows().size();
            for (RewardPermitIssueSpec.Row row : batch.getRows()) {
                if (row == null || row.getRowNo() == null || row.getRowNo() < 1
                        || StrUtil.isBlank(row.getSourceRefHash())
                        || row.getSourceRefHash().trim().length() != 64
                        || StrUtil.isBlank(row.getAmount()) || row.getDirection() == null
                        || StrUtil.isBlank(row.getOccurredAt())) {
                    throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_PERMIT_SOURCE_MISMATCH);
                }
            }
        }
        if (rows < 1 || rows > MAX_ROWS) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_PERMIT_SOURCE_MISMATCH);
        }
    }

    private Map<String, byte[]> readFiles(List<RewardPermitIssueSpec.SourceFile> files) {
        Map<String, byte[]> bySha = new LinkedHashMap<>();
        for (RewardPermitIssueSpec.SourceFile file : files) {
            try {
                byte[] bytes = Files.readAllBytes(Path.of(file.getPath().trim()));
                String sha = DigestUtil.sha256Hex(bytes);
                if (!sha.equalsIgnoreCase(file.getSha256().trim())) {
                    throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_PERMIT_SOURCE_MISMATCH);
                }
                bySha.put(sha, bytes);
            } catch (IOException e) {
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_PERMIT_SOURCE_MISMATCH);
            }
        }
        return bySha;
    }

    /**
     * 重读原件后的结构化核验：必须是“其他/已到账/收入/正额”的成功收入，且对方与备注都含签发活动标识；
     * 解析器已固化的现金奖励/订阅证据（或 MISSING_TXN/退款/失败）一律不允许走许可。
     */
    private void verifyParsedRow(BillBatchParser.Row parsed, BillBatchRow sourceRow,
                                 String expectedType, String marker) {
        if (parsed == null
                || parsed.direction != 2
                || parsed.amount == null || parsed.amount.signum() <= 0
                || !"UNKNOWN_TYPE".equals(parsed.reasonCode)
                || parsed.summary == null || !"其他".equals(parsed.summary.trim())
                || !"其他".equals(expectedType)
                || parsed.rawStatus == null || !"已到账".equals(parsed.rawStatus.trim())
                || parsed.rawTxn == null || !WECHAT_TXN_PATTERN.matcher(parsed.rawTxn.trim()).matches()
                || parsed.rawPayee == null || !marker.equals(parsed.rawPayee.trim())
                || parsed.sourceRemark == null || !marker.equals(parsed.sourceRemark.trim())
                || !parsed.sourceRefHash.equalsIgnoreCase(sourceRow.getSourceRefHash())
                || parsed.amount.compareTo(sourceRow.getAmount()) != 0
                || parsed.direction != sourceRow.getDirection()
                || !parsed.occurredAt.withNano(0).equals(sourceRow.getOccurredAt().withNano(0))) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_PERMIT_SOURCE_MISMATCH);
        }
    }

    /**
     * 平台+完整交易号（不含别名/账户）摘要：用于跨许可、跨别名的同源原子争抢。
     */
    private static String canonicalSourceKey(Long userId, Long ledgerId, String sourceType, String txn) {
        return DigestUtil.sha256Hex(userId + "|" + ledgerId + "|" + sourceType + "|" + txn.trim());
    }

    private static String aliasVariantsJson(String sourceType, String txn, Set<String> aliases) {
        Set<String> hashes = new LinkedHashSet<>();
        for (String alias : aliases) {
            hashes.add(BillBatchParser.sourceRefHashForTxn(sourceType, alias, txn));
        }
        return JSONUtil.toJsonStr(new ArrayList<>(hashes));
    }

    private String specHash(RewardPermitIssueSpec spec) {
        StringBuilder sb = new StringBuilder();
        sb.append(spec.getOwnerUserId()).append('|').append(spec.getLedgerId()).append('|')
                .append(spec.getTokenId()).append('|').append(spec.getExpiresMinutes()).append('|')
                .append(spec.getActivityMarker().trim()).append('|').append(spec.getExpectedType().trim()).append('|')
                .append(spec.getCategoryId()).append('|').append(spec.getWalletId()).append('|');
        List<String> fileShas = new ArrayList<>();
        for (RewardPermitIssueSpec.SourceFile file : spec.getSourceFiles()) {
            fileShas.add(file.getSha256().trim().toLowerCase());
        }
        fileShas.sort(String::compareTo);
        for (String sha : fileShas) {
            sb.append("F:").append(sha).append('|');
        }
        List<RewardPermitIssueSpec.SourceBatch> batches = new ArrayList<>(spec.getSourceBatches());
        batches.sort((a, b) -> Long.compare(a.getBatchId(), b.getBatchId()));
        for (RewardPermitIssueSpec.SourceBatch batch : batches) {
            sb.append("B:").append(batch.getBatchId()).append(':').append(batch.getExpectedVersion()).append(':')
                    .append(batch.getExpectedContentHash().trim().toLowerCase()).append('|');
            List<RewardPermitIssueSpec.Row> rows = new ArrayList<>(batch.getRows());
            rows.sort((a, b) -> Integer.compare(a.getRowNo(), b.getRowNo()));
            for (RewardPermitIssueSpec.Row row : rows) {
                sb.append("R:").append(row.getRowNo()).append(':')
                        .append(row.getSourceRefHash().trim().toLowerCase()).append(':')
                        .append(parseAmount(row.getAmount()).toPlainString()).append(':')
                        .append(row.getDirection()).append(':')
                        .append(parseTime(row.getOccurredAt())).append('|');
            }
        }
        return DigestUtil.sha256Hex(sb.toString());
    }

    private static BigDecimal parseAmount(String value) {
        try {
            BigDecimal amount = new BigDecimal(value.trim());
            if (amount.signum() <= 0 || amount.stripTrailingZeros().scale() > 2) {
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_PERMIT_SOURCE_MISMATCH);
            }
            return amount.setScale(2);
        } catch (NumberFormatException e) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_PERMIT_SOURCE_MISMATCH);
        }
    }

    private static LocalDateTime parseTime(String value) {
        try {
            return LocalDateTime.parse(value.trim(), java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
        } catch (DateTimeParseException e) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_PERMIT_SOURCE_MISMATCH);
        }
    }

    private static String joinIds(Set<Long> ids) {
        StringBuilder sb = new StringBuilder();
        for (Long id : ids) {
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(id);
        }
        return sb.toString();
    }
}
