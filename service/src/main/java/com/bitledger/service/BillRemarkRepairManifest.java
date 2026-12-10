package com.bitledger.service;

import cn.hutool.crypto.digest.DigestUtil;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.pojo.bo.BillRemarkRepairItemBO;
import com.bitledger.utils.ServiceExceptionUtil;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 历史备注修复清单的严格规范化与摘要计算（服务端唯一口径）。
 * <p>清单 = 单一账本 + 用途 + 精确选集（批次编号/来源行号/账单编号/完整来源指纹/新备注）。
 * 摘要按「规范化顺序」重排后计算：请求顺序、空白差异不能改变绑定关系，但增删行或替换任一字段都会改变摘要，
 * 因此配置中的单一摘要即可把执行范围钉死在这份清单上（fail-closed）。
 * <p>新备注区分「显式清空」与「缺失」：缺失直接拒绝，不把缺失当成空。
 */
public final class BillRemarkRepairManifest {

    /**
     * 单次清单最大行数（一期授权清单上限；隔离测试可用更小清单）
     */
    public static final int MAX_ROWS = 125;

    /**
     * 单条新备注最大字符数（与解析期备注上限一致）
     */
    public static final int MAX_REMARK_CHARS = 128;

    private static final String VERSION = "v1";

    private static final String KIND = "remark-repair";

    /**
     * 十进制标识：不允许前导零、符号、空白（整数/字符串语义严格）
     */
    private static final Pattern CANONICAL_ID = Pattern.compile("[1-9][0-9]{0,18}");

    private static final Pattern ROW_NO = Pattern.compile("[1-9][0-9]{0,8}");

    private static final Pattern SOURCE_HASH = Pattern.compile("[0-9a-f]{64}");

    private static final Pattern PURPOSE = Pattern.compile("[A-Za-z0-9._-]{1,64}");

    private BillRemarkRepairManifest() {
    }

    /**
     * 规范化清单行（校验后）
     */
    public static final class Entry {

        public final long batchId;
        public final int rowNo;
        public final long billId;
        public final String sourceRefHash;
        public final String remark;

        Entry(long batchId, int rowNo, long billId, String sourceRefHash, String remark) {
            this.batchId = batchId;
            this.rowNo = rowNo;
            this.billId = billId;
            this.sourceRefHash = sourceRefHash;
            this.remark = remark;
        }
    }

    /**
     * 严格校验并规范化请求清单；任何不满足约束的输入整批拒绝。
     */
    public static List<Entry> normalize(Long ledgerId, String purpose, List<BillRemarkRepairItemBO> items) {
        requireCanonicalId(ledgerId, "ledgerId");
        if (purpose == null || !PURPOSE.matcher(purpose).matches()) {
            throw invalid();
        }
        if (items == null || items.isEmpty() || items.size() > MAX_ROWS) {
            throw invalid();
        }
        List<Entry> entries = new ArrayList<>(items.size());
        Set<String> seenRows = new HashSet<>();
        Set<Long> seenBills = new HashSet<>();
        for (BillRemarkRepairItemBO item : items) {
            if (item == null) {
                throw invalid();
            }
            long batchId = parseCanonicalId(item.getBatchId());
            int rowNo = parseRowNo(item.getRowNo());
            long billId = parseCanonicalId(item.getBillId());
            String hash = item.getSourceRefHash();
            if (hash == null || !SOURCE_HASH.matcher(hash).matches()) {
                throw invalid();
            }
            if (!item.isRemarkPresent()) {
                throw invalid();
            }
            String remark = normalizeRemark(item.getRemark());
            if (!seenRows.add(batchId + "|" + rowNo) || !seenBills.add(billId)) {
                throw invalid();
            }
            entries.add(new Entry(batchId, rowNo, billId, hash, remark));
        }
        entries.sort(Comparator.comparingLong((Entry e) -> e.batchId).thenComparingInt(e -> e.rowNo));
        return entries;
    }

    /**
     * 规范化文本（用于计算摘要，不包含任何额外字段）。
     */
    public static String canonicalText(Long ledgerId, String purpose, List<Entry> entries) {
        StringBuilder sb = new StringBuilder(64 + entries.size() * 160);
        sb.append(VERSION).append('|').append(KIND).append('|').append(ledgerId).append('|').append(purpose).append('\n');
        for (Entry e : entries) {
            sb.append(e.batchId).append('|').append(e.rowNo).append('|').append(e.billId).append('|')
                    .append(e.sourceRefHash).append('|');
            if (e.remark.isEmpty()) {
                sb.append('E');
            } else {
                int bytes = e.remark.getBytes(StandardCharsets.UTF_8).length;
                sb.append('R').append(bytes).append(':').append(e.remark);
            }
            sb.append('\n');
        }
        return sb.toString();
    }

    /**
     * 规范化文本的 SHA-256（小写十六进制）。
     */
    public static String sha256(String canonicalText) {
        return DigestUtil.sha256Hex(canonicalText);
    }

    /**
     * 归一化配置摘要：仅接受空或 64 位小写十六进制。
     */
    public static String normalizeSha(String raw) {
        String s = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        if (s.isEmpty()) {
            return "";
        }
        if (!SOURCE_HASH.matcher(s).matches()) {
            throw invalid();
        }
        return s;
    }

    private static String normalizeRemark(String remark) {
        if (remark == null) {
            throw invalid();
        }
        if (remark.isEmpty()) {
            return "";
        }
        if (remark.indexOf('\r') >= 0 || remark.indexOf('\n') >= 0 || remark.indexOf('\0') >= 0) {
            throw invalid();
        }
        if (!remark.equals(remark.trim())) {
            throw invalid();
        }
        if (remark.codePointCount(0, remark.length()) > MAX_REMARK_CHARS) {
            throw invalid();
        }
        return remark;
    }

    private static void requireCanonicalId(Long value, String field) {
        if (value == null) {
            throw invalid();
        }
        parseCanonicalId(String.valueOf(value));
    }

    private static long parseCanonicalId(String raw) {
        if (raw == null || !CANONICAL_ID.matcher(raw).matches()) {
            throw invalid();
        }
        try {
            return Long.parseLong(raw);
        } catch (NumberFormatException e) {
            throw invalid();
        }
    }

    private static int parseRowNo(String raw) {
        if (raw == null || !ROW_NO.matcher(raw).matches()) {
            throw invalid();
        }
        try {
            return Integer.parseInt(raw);
        } catch (NumberFormatException e) {
            throw invalid();
        }
    }

    private static RuntimeException invalid() {
        return ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_REMARK_REPAIR_MANIFEST_INVALID);
    }
}
