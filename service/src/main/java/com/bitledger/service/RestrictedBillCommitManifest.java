package com.bitledger.service;

import cn.hutool.crypto.digest.DigestUtil;
import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.utils.ServiceExceptionUtil;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 受限补录的已批准逐行清单（服务端唯一口径）。
 * <p>清单固定绑定单账本、指定 Token、短期有效期、一个内部 requestKey 与逐行来源/金额/时间/映射；
 * 规范化文本摘要由配置和调用方共同确认，客户端不能增删行或替换任一字段。
 * <p>清单包含执行所需的来源身份与少量证据引用，但不在日志、响应或异常文本中回显。
 */
public final class RestrictedBillCommitManifest {

    /**
     * 单次清单最大行数（A1 + 12 笔的已批准小批；隔离测试可用更小清单）
     */
    public static final int MAX_ENTRIES = 125;

    /**
     * 短期授权上限：有效期不得超过当前时间后 7 天
     */
    public static final long MAX_VALID_DAYS = 7;

    public static final String KIND_A1 = "A1";

    public static final String KIND_REWARD = "REWARD";

    private static final String VERSION = "v1";

    private static final String MANIFEST_KIND = "restricted-bill-commit";

    private static final String SOURCE_LOCAL_STRUCTURED = "LOCAL_STRUCTURED";

    private static final Set<String> UPLOAD_SOURCE_TYPES = Set.of("ALIPAY_DETAIL", "ALIPAY_FLOW", "WECHAT_XLSX");

    private static final Pattern CANONICAL_ID = Pattern.compile("[1-9][0-9]{0,18}");

    private static final Pattern ROW_NO = Pattern.compile("[1-9][0-9]{0,8}");

    private static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");

    private static final Pattern REQUEST_KEY = Pattern.compile("[A-Za-z0-9._:-]{1,64}");

    private static final Pattern PURPOSE = Pattern.compile("[A-Za-z0-9._-]{1,64}");

    private static final Pattern SOURCE_TYPE = Pattern.compile("[A-Z][A-Z0-9_]{0,31}");

    private static final Pattern PRINTABLE_ASCII = Pattern.compile("[\\x20-\\x7E]{1,128}");

    private static final Pattern AMOUNT = Pattern.compile("(0|[1-9][0-9]{0,12})(\\.[0-9]{1,2})?");

    private static final BigDecimal MAX_AMOUNT = new BigDecimal("9999999999999.99");

    private static final DateTimeFormatter TIME_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private static final Set<String> ROOT_KEYS = Set.of(
            "ledgerId", "tokenId", "expiresAt", "requestKey", "purpose", "entries");

    private static final Set<String> ENTRY_KEYS = Set.of(
            "kind", "sourceBatchId", "sourceRequestKey", "sourceRowNo", "sourceRefHash",
            "expectedSourceType", "expectedSummary", "expectedOccurredAt", "expectedDirection",
            "expectedAmount", "categoryId", "walletId", "existingBillId", "existingSourceRefHash",
            "sourceTxn");

    private RestrictedBillCommitManifest() {
    }

    /**
     * 规范化清单行。
     */
    public static final class Entry {

        public final String kind;
        public final long sourceBatchId;
        public final String sourceRequestKey;
        public final int sourceRowNo;
        public final String sourceRefHash;
        public final String expectedSourceType;
        public final String expectedSummary;
        public final LocalDateTime expectedOccurredAt;
        public final int expectedDirection;
        public final BigDecimal expectedAmount;
        public final long categoryId;
        public final long walletId;
        public final Long existingBillId;
        public final String existingSourceRefHash;
        public final String sourceTxn;

        Entry(String kind, long sourceBatchId, String sourceRequestKey, int sourceRowNo, String sourceRefHash,
              String expectedSourceType, String expectedSummary, LocalDateTime expectedOccurredAt,
              int expectedDirection, BigDecimal expectedAmount, long categoryId, long walletId,
              Long existingBillId, String existingSourceRefHash, String sourceTxn) {
            this.kind = kind;
            this.sourceBatchId = sourceBatchId;
            this.sourceRequestKey = sourceRequestKey;
            this.sourceRowNo = sourceRowNo;
            this.sourceRefHash = sourceRefHash;
            this.expectedSourceType = expectedSourceType;
            this.expectedSummary = expectedSummary;
            this.expectedOccurredAt = expectedOccurredAt;
            this.expectedDirection = expectedDirection;
            this.expectedAmount = expectedAmount;
            this.categoryId = categoryId;
            this.walletId = walletId;
            this.existingBillId = existingBillId;
            this.existingSourceRefHash = existingSourceRefHash;
            this.sourceTxn = sourceTxn;
        }
    }

    /**
     * 已校验清单。
     */
    public static final class Manifest {

        public final long ledgerId;
        public final long tokenId;
        public final LocalDateTime expiresAt;
        public final String requestKey;
        public final String purpose;
        public final List<Entry> entries;
        public final String sha256;

        Manifest(long ledgerId, long tokenId, LocalDateTime expiresAt, String requestKey, String purpose,
                 List<Entry> entries, String sha256) {
            this.ledgerId = ledgerId;
            this.tokenId = tokenId;
            this.expiresAt = expiresAt;
            this.requestKey = requestKey;
            this.purpose = purpose;
            this.entries = entries;
            this.sha256 = sha256;
        }
    }

    /**
     * 严格解析并规范化清单；任何不满足约束的输入整批拒绝。
     */
    public static Manifest parse(String json, LocalDateTime now) {
        try {
            if (json == null || json.trim().isEmpty()) {
                throw invalid();
            }
            JSONObject root = JSONUtil.parseObj(json);
            requireOnlyKeys(root, ROOT_KEYS);
            long ledgerId = parseCanonicalId(root.get("ledgerId"));
            long tokenId = parseCanonicalId(root.get("tokenId"));
            LocalDateTime expiresAt = parseTime(root.get("expiresAt"));
            if (expiresAt == null || !expiresAt.isAfter(now)
                    || Duration.between(now, expiresAt).compareTo(Duration.ofDays(MAX_VALID_DAYS)) > 0) {
                throw invalid();
            }
            String requestKey = requireText(root.get("requestKey"));
            if (!REQUEST_KEY.matcher(requestKey).matches()) {
                throw invalid();
            }
            String purpose = requireText(root.get("purpose"));
            if (!PURPOSE.matcher(purpose).matches()) {
                throw invalid();
            }
            JSONArray array = root.getJSONArray("entries");
            if (array == null || array.isEmpty() || array.size() > MAX_ENTRIES) {
                throw invalid();
            }
            List<Entry> entries = new ArrayList<>(array.size());
            Set<String> seen = new HashSet<>();
            Set<String> seenSources = new HashSet<>();
            for (Object value : array) {
                if (!(value instanceof JSONObject item)) {
                    throw invalid();
                }
                requireOnlyKeys(item, ENTRY_KEYS);
                Entry entry = parseEntry(item);
                if (!seen.add(entry.sourceBatchId + "|" + entry.sourceRowNo)
                        || !seenSources.add(entry.sourceRefHash)) {
                    throw invalid();
                }
                entries.add(entry);
            }
            entries.sort(Comparator.comparingLong((Entry e) -> e.sourceBatchId).thenComparingInt(e -> e.sourceRowNo));
            Manifest manifest = new Manifest(ledgerId, tokenId, expiresAt, requestKey, purpose, entries, "");
            String canonical = canonicalText(manifest);
            return new Manifest(ledgerId, tokenId, expiresAt, requestKey, purpose, entries,
                    DigestUtil.sha256Hex(canonical));
        } catch (RuntimeException e) {
            if (e instanceof com.bitledger.utils.ServiceException) {
                throw e;
            }
            throw invalid();
        }
    }

    private static Entry parseEntry(JSONObject item) {
        String kind = requireText(item.get("kind")).toUpperCase(Locale.ROOT);
        if (!KIND_A1.equals(kind) && !KIND_REWARD.equals(kind)) {
            throw invalid();
        }
        long sourceBatchId = parseCanonicalId(item.get("sourceBatchId"));
        int sourceRowNo = parseRowNo(item.get("sourceRowNo"));
        String sourceRefHash = requireSha(item.get("sourceRefHash"));
        String expectedSourceType = requireText(item.get("expectedSourceType"));
        if (!SOURCE_TYPE.matcher(expectedSourceType).matches()) {
            throw invalid();
        }
        String expectedSummary = requireText(item.get("expectedSummary"));
        if (expectedSummary.codePointCount(0, expectedSummary.length()) > 128) {
            throw invalid();
        }
        LocalDateTime occurredAt = parseTime(item.get("expectedOccurredAt"));
        if (occurredAt == null) {
            throw invalid();
        }
        int direction = parseDirection(item.get("expectedDirection"));
        BigDecimal amount = parseAmount(item.get("expectedAmount"));
        long categoryId = parseCanonicalId(item.get("categoryId"));
        long walletId = parseCanonicalId(item.get("walletId"));
        String sourceRequestKey = optionalText(item.get("sourceRequestKey"));
        if (sourceRequestKey != null && !REQUEST_KEY.matcher(sourceRequestKey).matches()) {
            throw invalid();
        }
        Long existingBillId = null;
        String existingSourceRefHash = null;
        String sourceTxn = optionalText(item.get("sourceTxn"));
        if (KIND_A1.equals(kind)) {
            existingBillId = parseCanonicalId(item.get("existingBillId"));
            existingSourceRefHash = requireSha(item.get("existingSourceRefHash"));
            if (existingSourceRefHash.equals(sourceRefHash) || sourceRequestKey == null
                    || sourceTxn != null || !SOURCE_LOCAL_STRUCTURED.equals(expectedSourceType)
                    || direction != 1) {
                throw invalid();
            }
        } else {
            if (item.get("existingBillId") != null || item.get("existingSourceRefHash") != null
                    || sourceTxn == null || !PRINTABLE_ASCII.matcher(sourceTxn).matches()
                    || !UPLOAD_SOURCE_TYPES.contains(expectedSourceType)
                    || !"其他".equals(expectedSummary) || direction != 2) {
                throw invalid();
            }
        }
        return new Entry(kind, sourceBatchId, sourceRequestKey, sourceRowNo, sourceRefHash,
                expectedSourceType, expectedSummary, occurredAt, direction, amount, categoryId, walletId,
                existingBillId, existingSourceRefHash, sourceTxn);
    }

    /**
     * 规范化文本（仅用于计算摘要；字段固定顺序 + 长度前缀）。
     */
    public static String canonicalText(Manifest manifest) {
        StringBuilder sb = new StringBuilder(256 + manifest.entries.size() * 256);
        sb.append(VERSION).append('|').append(MANIFEST_KIND).append('\n');
        appendField(sb, String.valueOf(manifest.ledgerId));
        appendField(sb, String.valueOf(manifest.tokenId));
        appendField(sb, manifest.expiresAt.format(TIME_FORMATTER));
        appendField(sb, manifest.requestKey);
        appendField(sb, manifest.purpose);
        for (Entry e : manifest.entries) {
            appendField(sb, String.valueOf(e.sourceBatchId));
            appendField(sb, String.valueOf(e.sourceRowNo));
            appendField(sb, e.kind);
            appendField(sb, e.sourceRequestKey);
            appendField(sb, e.sourceRefHash);
            appendField(sb, e.expectedSourceType);
            appendField(sb, e.expectedSummary);
            appendField(sb, e.expectedOccurredAt.format(TIME_FORMATTER));
            appendField(sb, String.valueOf(e.expectedDirection));
            appendField(sb, e.expectedAmount.toPlainString());
            appendField(sb, String.valueOf(e.categoryId));
            appendField(sb, String.valueOf(e.walletId));
            appendField(sb, e.existingBillId == null ? "" : String.valueOf(e.existingBillId));
            appendField(sb, e.existingSourceRefHash);
            appendField(sb, e.sourceTxn);
        }
        return sb.toString();
    }

    /**
     * 归一化配置/请求摘要：仅接受空或 64 位十六进制（统一小写）。
     */
    public static String normalizeSha(String raw) {
        String value = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        if (value.isEmpty()) {
            return "";
        }
        if (!SHA256.matcher(value).matches()) {
            throw invalid();
        }
        return value;
    }

    private static void appendField(StringBuilder target, String value) {
        String text = value == null ? "" : value;
        int bytes = text.getBytes(StandardCharsets.UTF_8).length;
        target.append(bytes).append('#').append(text).append('\n');
    }

    private static void requireOnlyKeys(JSONObject object, Set<String> allowed) {
        for (String key : object.keySet()) {
            if (!allowed.contains(key)) {
                throw invalid();
            }
        }
    }

    private static String requireText(Object value) {
        String text = value == null ? "" : String.valueOf(value).trim();
        if (text.isEmpty() || text.indexOf('\n') >= 0 || text.indexOf('\r') >= 0 || text.indexOf('\0') >= 0) {
            throw invalid();
        }
        return text;
    }

    private static String optionalText(Object value) {
        if (value == null) {
            return null;
        }
        String text = String.valueOf(value).trim();
        if (text.isEmpty()) {
            return null;
        }
        if (text.indexOf('\n') >= 0 || text.indexOf('\r') >= 0 || text.indexOf('\0') >= 0) {
            throw invalid();
        }
        return text;
    }

    private static String requireSha(Object value) {
        String text = requireText(value).toLowerCase(Locale.ROOT);
        if (!SHA256.matcher(text).matches()) {
            throw invalid();
        }
        return text;
    }

    private static long parseCanonicalId(Object value) {
        String text = value == null ? "" : String.valueOf(value).trim();
        if (!CANONICAL_ID.matcher(text).matches()) {
            throw invalid();
        }
        try {
            return Long.parseLong(text);
        } catch (NumberFormatException e) {
            throw invalid();
        }
    }

    private static int parseRowNo(Object value) {
        String text = value == null ? "" : String.valueOf(value).trim();
        if (!ROW_NO.matcher(text).matches()) {
            throw invalid();
        }
        try {
            return Integer.parseInt(text);
        } catch (NumberFormatException e) {
            throw invalid();
        }
    }

    private static int parseDirection(Object value) {
        String text = value == null ? "" : String.valueOf(value).trim();
        if (!"1".equals(text) && !"2".equals(text)) {
            throw invalid();
        }
        return Integer.parseInt(text);
    }

    private static BigDecimal parseAmount(Object value) {
        String text = value == null ? "" : String.valueOf(value).trim();
        if (!AMOUNT.matcher(text).matches()) {
            throw invalid();
        }
        BigDecimal amount;
        try {
            amount = new BigDecimal(text).setScale(2, RoundingMode.UNNECESSARY);
        } catch (ArithmeticException e) {
            throw invalid();
        }
        if (amount.signum() <= 0 || amount.compareTo(MAX_AMOUNT) > 0) {
            throw invalid();
        }
        return amount;
    }

    private static LocalDateTime parseTime(Object value) {
        String text = value == null ? "" : String.valueOf(value).trim();
        if (text.isEmpty()) {
            return null;
        }
        try {
            return LocalDateTime.parse(text, TIME_FORMATTER);
        } catch (DateTimeParseException ignored) {
            // 兼容 ISO-8601 本地时间（例如 2026-11-28T00:00:00）
        }
        try {
            return LocalDateTime.parse(text);
        } catch (DateTimeParseException e) {
            throw invalid();
        }
    }

    private static RuntimeException invalid() {
        return ServiceExceptionUtil.exception(ErrorCodeConstants.MCP_RESTRICTED_COMMIT_REJECTED);
    }
}
