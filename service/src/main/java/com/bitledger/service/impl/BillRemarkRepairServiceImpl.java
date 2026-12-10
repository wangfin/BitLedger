package com.bitledger.service.impl;

import cn.hutool.core.util.StrUtil;
import com.bitledger.config.BillRemarkRepairProperties;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.mapper.BillBatchMapper;
import com.bitledger.mapper.BillBatchRowMapper;
import com.bitledger.mapper.BillMapper;
import com.bitledger.mapper.LambdaQueryWrapperX;
import com.bitledger.pojo.Bill;
import com.bitledger.pojo.BillBatch;
import com.bitledger.pojo.BillBatchRow;
import com.bitledger.pojo.bo.BillRemarkRepairItemBO;
import com.bitledger.pojo.vo.BillRemarkRepairReceiptVO;
import com.bitledger.service.BillRemarkRepairManifest;
import com.bitledger.service.BillRemarkRepairService;
import com.bitledger.service.LoginUserContext;
import com.bitledger.utils.ServiceExceptionUtil;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 历史备注专用修复实现（默认关闭、单账本、清单摘要绑定、仅备注列条件更新）。
 * <p>安全要点：
 * <ul>
 *   <li>只接受与配置摘要完全一致的规范化清单；增删行或替换任一字段都会导致整批拒绝；</li>
 *   <li>预期旧占位由服务端按已提交来源行的 {@code summary} 生成，不接受请求传入的 expected；</li>
 *   <li>逐行复核批次已提交、来源行归属/指纹/账单编号一致、账单未删除；</li>
 *   <li>更新语句同时带账本、未删除、原值「字节精确」条件，影响行数必须为 1；</li>
 *   <li>人工改写/已删除/缺失/来源不符一律保留原值，只回计数与原因码，不回备注内容。</li>
 * </ul>
 */
@Service
@Slf4j
public class BillRemarkRepairServiceImpl implements BillRemarkRepairService {

    /**
     * 旧占位前缀（历史导入时由旧机制生成）
     */
    private static final String OLD_REMARK_PREFIX = "批量导入 ";

    /**
     * 备注列长度上限（与历史写入的 255 兼容）
     */
    private static final int REMARK_COLUMN_MAX = 255;

    private static final int BATCH_SUBMITTED = 1;

    private static final int ROW_READY = 1;

    private static final String CHANGED = "changed";

    private static final String SKIPPED = "skipped";

    private static final String CONFLICT = "conflict";

    @Resource
    private BillMapper billMapper;

    @Resource
    private BillBatchMapper billBatchMapper;

    @Resource
    private BillBatchRowMapper billBatchRowMapper;

    @Resource
    private BillRemarkRepairProperties billRemarkRepairProperties;

    @Override
    @Transactional(propagation = Propagation.REQUIRED, rollbackFor = Exception.class)
    public BillRemarkRepairReceiptVO apply(Long ledgerId, String purpose, String claimSha256,
                                           List<BillRemarkRepairItemBO> items) {
        if (!billRemarkRepairProperties.isEnabled()) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_REMARK_REPAIR_DISABLED);
        }
        // 未配置批准清单 = 关闭（fail-closed），不允许任意清单执行
        String allowed = BillRemarkRepairManifest.normalizeSha(billRemarkRepairProperties.getManifestSha256());
        if (allowed.isEmpty()) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_REMARK_REPAIR_DISABLED);
        }
        List<BillRemarkRepairManifest.Entry> entries = BillRemarkRepairManifest.normalize(ledgerId, purpose, items);
        String canonical = BillRemarkRepairManifest.canonicalText(ledgerId, purpose, entries);
        String actual = BillRemarkRepairManifest.sha256(canonical);
        if (StrUtil.isNotBlank(claimSha256)
                && !actual.equals(BillRemarkRepairManifest.normalizeSha(claimSha256))) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_REMARK_REPAIR_MANIFEST_MISMATCH);
        }
        if (!allowed.equals(actual)) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_REMARK_REPAIR_MANIFEST_MISMATCH);
        }

        Long userId = LoginUserContext.getUserId();
        BillRemarkRepairReceiptVO receipt = new BillRemarkRepairReceiptVO();
        receipt.setLedgerId(String.valueOf(ledgerId));
        receipt.setPurpose(purpose);
        receipt.setManifestSha256(actual);
        receipt.setTotal(entries.size());

        Map<Long, BillBatch> batchCache = new HashMap<>();
        List<BillRemarkRepairManifest.Entry> writable = new ArrayList<>();
        List<String> writableExpected = new ArrayList<>();
        List<BillRemarkRepairReceiptVO.Row> results = new ArrayList<>(entries.size());

        // 第一遍：只读校验，全部通过后才进入写阶段（避免"先写后校验"）
        for (BillRemarkRepairManifest.Entry entry : entries) {
            BillRemarkRepairReceiptVO.Row row = row(entry);
            results.add(row);
            BillBatch batch = batchCache.computeIfAbsent(entry.batchId, id -> loadBatch(id, userId, ledgerId));
            if (batch == null || batch.getStatus() == null || batch.getStatus() != BATCH_SUBMITTED) {
                conflict(row, "batch_not_committed");
                continue;
            }
            BillBatchRow source = billBatchRowMapper.selectOne(new LambdaQueryWrapperX<BillBatchRow>()
                    .eq(BillBatchRow::getBatchId, entry.batchId)
                    .eq(BillBatchRow::getRowNo, entry.rowNo)
                    .eq(BillBatchRow::getLedgerId, ledgerId)
                    .eq(BillBatchRow::getUserId, userId));
            if (source == null) {
                conflict(row, "missing_source");
                continue;
            }
            if (source.getStatus() == null || source.getStatus() != ROW_READY
                    || source.getBillId() == null || source.getBillId() != entry.billId
                    || StrUtil.isBlank(source.getCommittedSourceKey())
                    || !entry.sourceRefHash.equals(source.getSourceRefHash())) {
                conflict(row, "source_mismatch");
                continue;
            }
            String summary = source.getSummary();
            if (StrUtil.isBlank(summary)) {
                conflict(row, "expected_unavailable");
                continue;
            }
            String expected = OLD_REMARK_PREFIX + summary;
            if (expected.length() > REMARK_COLUMN_MAX) {
                expected = expected.substring(0, REMARK_COLUMN_MAX);
            }
            Bill bill = billMapper.selectByIdIncludingDeleted(entry.billId, ledgerId);
            if (bill == null) {
                conflict(row, "missing_bill");
                continue;
            }
            if (Boolean.TRUE.equals(bill.getDeleted())) {
                conflict(row, "deleted");
                continue;
            }
            String current = bill.getRemark();
            if (Objects.equals(current, entry.remark)) {
                row.setStatus(SKIPPED);
                row.setReason("already_target");
                continue;
            }
            if (current == null) {
                conflict(row, "missing_value");
                continue;
            }
            if (!expected.equals(current)) {
                conflict(row, "manual_value");
                continue;
            }
            writable.add(entry);
            writableExpected.add(expected);
        }

        // 第二遍：条件更新（账本 + 未删除 + 原值字节精确），影响行数必须为 1
        Map<String, BillRemarkRepairReceiptVO.Row> byKey = new HashMap<>();
        for (BillRemarkRepairReceiptVO.Row row : results) {
            byKey.put(row.getBatchId() + "|" + row.getRowNo(), row);
        }
        for (int i = 0; i < writable.size(); i++) {
            BillRemarkRepairManifest.Entry entry = writable.get(i);
            BillRemarkRepairReceiptVO.Row row = byKey.get(entry.batchId + "|" + entry.rowNo);
            int affected = billMapper.updateRemarkIfExpected(entry.billId, ledgerId, writableExpected.get(i),
                    entry.remark);
            if (affected == 1) {
                row.setStatus(CHANGED);
                row.setReason(null);
            } else {
                conflict(row, "concurrent_change");
            }
        }

        int changed = 0;
        int skipped = 0;
        int conflicts = 0;
        for (BillRemarkRepairReceiptVO.Row row : results) {
            if (CHANGED.equals(row.getStatus())) {
                changed++;
            } else if (SKIPPED.equals(row.getStatus())) {
                skipped++;
            } else {
                conflicts++;
            }
        }
        receipt.setChanged(changed);
        receipt.setSkipped(skipped);
        receipt.setConflicts(conflicts);
        receipt.setRows(results);
        // 只记录计数与用途；不记录备注内容、收款方、账号或交易标识
        log.info("[billRemarkRepair] ledgerId={} purpose={} total={} changed={} skipped={} conflicts={}",
                ledgerId, purpose, results.size(), changed, skipped, conflicts);
        return receipt;
    }

    private BillBatch loadBatch(Long batchId, Long userId, Long ledgerId) {
        return billBatchMapper.selectOne(new LambdaQueryWrapperX<BillBatch>()
                .eq(BillBatch::getId, batchId)
                .eq(BillBatch::getUserId, userId)
                .eq(BillBatch::getLedgerId, ledgerId));
    }

    private BillRemarkRepairReceiptVO.Row row(BillRemarkRepairManifest.Entry entry) {
        BillRemarkRepairReceiptVO.Row row = new BillRemarkRepairReceiptVO.Row();
        row.setBatchId(String.valueOf(entry.batchId));
        row.setRowNo(entry.rowNo);
        row.setStatus(CONFLICT);
        return row;
    }

    private void conflict(BillRemarkRepairReceiptVO.Row row, String reason) {
        row.setStatus(CONFLICT);
        row.setReason(reason);
    }
}
