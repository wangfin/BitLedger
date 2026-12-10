package com.bitledger.service.impl;

import cn.hutool.core.text.csv.CsvData;
import cn.hutool.core.text.csv.CsvReadConfig;
import cn.hutool.core.text.csv.CsvReader;
import cn.hutool.core.text.csv.CsvRow;
import cn.hutool.core.util.StrUtil;
import cn.hutool.crypto.digest.DigestUtil;
import cn.idev.excel.EasyExcel;
import cn.idev.excel.ExcelReader;
import cn.idev.excel.context.AnalysisContext;
import cn.idev.excel.enums.CellDataTypeEnum;
import cn.idev.excel.enums.ReadDefaultReturnEnum;
import cn.idev.excel.metadata.data.ReadCellData;
import cn.idev.excel.read.listener.ReadListener;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.utils.MoneyUtils;
import com.bitledger.utils.ServiceException;
import com.bitledger.utils.ServiceExceptionUtil;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.text.PDFTextStripper;

import java.io.ByteArrayInputStream;
import java.io.StringReader;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 批量账单文件确定性解析器。
 * <p>不持久化原文件；只把规范化业务行交给 Service。支持真实样本的三种表头：
 * 支付宝交易明细、支付宝账单流水、微信 XLSX（扩展名可能是 .csv，按魔数识别）。
 */
public final class BillBatchParser {

    private static final int MAX_ROWS = 2000;
    private static final int MAX_TEXT = 512;
    private static final int MAX_REMARK = 255;
    private static final int MAX_TEXT_UPLOAD_BYTES = 1024 * 1024;
    private static final int MAX_PDF_UPLOAD_BYTES = 5 * 1024 * 1024;
    private static final Set<String> REMARK_PLACEHOLDERS = Set.of("/", "-", "—", "无", "无备注", "备注", "说明");
    /**
     * 带明确标签的单号：标签 + 值整体剔除。
     */
    private static final Pattern LABELED_ID = Pattern.compile(
            "(交易单号|商户单号|商家订单号|订单号|交易流水号|账号|卡号)[:：]?\\s*[A-Za-z0-9_\\-]{6,}");
    /**
     * 微信「为&lt;账号&gt;购买」中的账号，仅保留「购买」语义。
     */
    private static final Pattern ACCOUNT_IN_TEXT = Pattern.compile("[（(]?为\\s*\\d{5,}\\s*购买[)）]?");
    /**
     * 无标签的流水号：仅命中「连续 10 位以上数字」的长 ID 形态（允许前后少量英数），
     * 不因英数段较长就删除，避免误伤 iPhone15ProMax、20260101-20261231 等有意义内容。
     */
    private static final Pattern REFERENCE_RUN = Pattern.compile("[A-Za-z0-9_\\-]{0,11}\\d{10,}[A-Za-z0-9_\\-]*");
    /**
     * 补贴/抵扣类支付渠道标识：出现即视为非单一渠道普通消费。
     */
    private static final String[] SUBSIDY_MARKERS = {"红包", "券", "营销", "立减", "补贴", "集分宝"};
    private static final int MAX_ZIP_ENTRIES = 64;
    private static final long MAX_ZIP_UNCOMPRESSED = 5L * 1024 * 1024;
    private static final DateTimeFormatter[] DATE_TIME_FORMATS = {
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"),
            DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss"),
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"),
            DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm")
    };

    private static final String TYPE_ALIPAY_DETAIL = "ALIPAY_DETAIL";
    private static final String TYPE_ALIPAY_FLOW = "ALIPAY_FLOW";
    static final String TYPE_WECHAT = "WECHAT_XLSX";
    /**
     * 浦发等银行文本型 PDF 对账单。仅用于批量草稿来源展示；扫描件不进入可写集合。
     */
    static final String TYPE_BANK_PDF = "BANK_PDF";
    /** 文本型 PDF 的页数/文本量上限，防止异常文件或压缩炸弹式排版拖垮解析。 */
    private static final int MAX_PDF_PAGES = 40;
    private static final int MAX_PDF_TEXT = 500_000;
    private static final int MAX_PDF_PAGE_TEXT = 30_000;
    private static final int MAX_PDF_TXN_ROWS = 2000;
    private static final int MAX_PDF_ROWS_PER_PAGE = 600;
    private static final Pattern PDF_DATE = Pattern.compile(
            "^(\\d{4}[-/年]\\d{1,2}[-/月]\\d{1,2}日?)\\s*(\\d{1,2}:\\d{2}(?::\\d{2})?)?");
    /** 真实浦发布局：日期 yyyyMMdd、时间 HHmmss 紧凑排列。 */
    private static final Pattern PDF_DATE_COMPACT = Pattern.compile(
            "^(\\d{8})\\s*(\\d{6})?\\b");
    private static final Pattern PDF_TXN_LABELED = Pattern.compile(
            "(?:交易流水号|流水号|凭证号|交易号)\\s*[:：]?\\s*([A-Za-z0-9_-]{8,})");
    /** 仅接受带字母前缀的稳定流水号；纯数字列可能是交易账号/对方账号，不能当交易身份。 */
    private static final Pattern PDF_TXN_TOKEN = Pattern.compile("\\b[A-Za-z]{1,8}\\d{8,}\\b");
    private static final Pattern PDF_AMOUNT_TOKEN = Pattern.compile("[-+]?\\d{1,3}(?:,\\d{3})*\\.\\d{2}");
    private static final Pattern PDF_BANK_ACCOUNT = Pattern.compile("\\b\\d{16}\\b");
    private static final Pattern PDF_DIRECTION = Pattern.compile("(支出|收入|借方|贷方|借|贷|付款|收款|转出|转入)");
    private static final Pattern PDF_SUCCESS = Pattern.compile("(成功|已入账|已完成|已扣款|交易成功|已到账)");
    private static final Pattern PDF_CLOSED = Pattern.compile("(失败|关闭|退票|撤销|未成功|待付款|未付款|取消)");
    /**
     * 对外付款的排除语义：本人/自有账户划转、提现、还款、退款、红包、理财等一律不按普通支出放行。
     * 只在原件结构化用途/交易对方/支付渠道上匹配，不读取用户自填备注。
     */
    private static final String[] EXTERNAL_PAYMENT_DENY = {
            "本人", "自己", "同名", "自有", "账户互转", "转账到银行卡", "提现", "充值", "还款", "退款",
            "红包", "理财", "基金", "证券", "投资", "借", "贷款", "信用卡", "零钱通", "余额宝", "花呗",
            "混合", "组合支付", "优惠", "券", "立减", "补贴", "营销", "集分宝", "代金"
    };
    private static final String[] EXTERNAL_PAYMENT_PURPOSE = {
            "水费", "自来水", "供水", "水务", "维修", "修理", "修缮", "家电维修", "管道维修"
    };
    /**
     * 零钱通渠道例外下仍视为内部划转的结构化标记：类型/状态出现即不可确认。
     * 只在该窄例外内使用，不参与通用成功判定。
     */
    private static final String[] INTERNAL_WALLET_MARKERS = {
            "零钱", "余额宝", "理财", "基金", "证券", "转入", "转出"
    };

    private static final int DIR_UNKNOWN = 0;
    private static final int DIR_EXPENSE = 1;
    private static final int DIR_INCOME = 2;

    private static final int ROW_PENDING = 0;
    private static final int ROW_READY = 1;
    private static final int ROW_EXCLUDED = 2;

    /**
     * 有服务端结构化来源证据的 UNKNOWN_TYPE 普通收入（现金奖励）。
     * <p>只在平台「交易分类/交易类型」字段精确等于受控值、成功入账、方向为收入、
     * 资金状态正常且无券/红包/转账/退款等否定标记时给出；reasonCode 本身即批次内最小证据，
     * 由 apply 在写账前再次按同一结构化约束复核。
     */
    static final String REASON_UNKNOWN_TYPE_CASH_REWARD = "UNKNOWN_TYPE_CASH_REWARD";

    /**
     * 有服务端结构化来源证据的 UNKNOWN_TYPE 普通支出（软件订阅）。
     */
    static final String REASON_UNKNOWN_TYPE_SUBSCRIPTION = "UNKNOWN_TYPE_SUBSCRIPTION";

    /**
     * 微信转账的本人确认待核：客观满足成功的正额对外支出、完整交易号、单渠道且无内部划转/退款等矛盾；
     * 不能自动 ready，必须由本人在批次预览中明确选择具体行并确认“记为对外支出”。
     */
    static final String REASON_EXTERNAL_PAYMENT_CONFIRM = "EXTERNAL_PAYMENT_CONFIRM";

    private static final Set<String> CASH_REWARD_TYPES = Set.of("现金奖励");
    private static final Set<String> SUBSCRIPTION_TYPES = Set.of("软件订阅", "订阅服务");
    /**
     * 不能作为备注来源的「非收款方主体」：支付平台自身，以及明显支付渠道（花呗/余额宝/零钱通/微信零钱）。
     */
    private static final String[] PAYEE_PLATFORM_MARKERS = {
            "支付宝", "财付通", "银联", "网联", "微信支付", "支付宝支付",
            "花呗", "余额宝", "零钱通", "微信零钱"
    };
    /**
     * 例外证据的否定标记：命中即不给出证据（券/红包/划转/退款/借贷/理财等非普通收支）。
     * 备注只用于否定，不作为“自称是奖励/订阅”的正向证据。
     */
    private static final String[] EXCEPTION_DENY_MARKERS = {
            "券", "红包", "转账", "划转", "退款", "提现", "理财", "借", "还款", "充值", "投资",
            "集分宝", "立减", "抵扣", "营销", "补贴", "返券", "代金"
    };

    private BillBatchParser() {
    }

    /**
     * 解析结果（不含原文件/原始交易号）。
     */
    public static final class Result {
        private final String sourceType;
        private final List<Row> rows;

        public Result(String sourceType, List<Row> rows) {
            this.sourceType = sourceType;
            this.rows = rows;
        }

        public String getSourceType() {
            return sourceType;
        }

        public List<Row> getRows() {
            return rows;
        }
    }

    /**
     * 规范化草稿行。
     */
    public static final class Row {
        public int rowNo;
        public String sourceRefHash;
        public LocalDateTime occurredAt;
        public int direction;
        public BigDecimal amount;
        public String summary;
        public int status;
        public String reasonCode;
        public String reasonText;
        /**
         * 原账单有意义备注（私有，仅随草稿落库并在确认时写入账单备注；缺失则为空）
         */
        public String sourceRemark;
        /**
         * 仅签发核验期间使用的结构化原始值（不持久化、不出站）：交易对方、完整交易号与原始状态。
         */
        public String rawPayee;
        public String rawTxn;
        public String rawStatus;
        /**
         * 私有规范来源身份摘要（写入 source_identity_hash；不存交易号/账户明文，不进 VO/MCP/日志）。
         */
        public String sourceIdentityHash;
        /**
         * 规范化支付渠道/资金轨道（HUABEI/WECHAT/ALIPAY/BANK/CREDIT_CARD/CASH 或 null）。
         */
        public String sourceChannel;
    }

    /**
     * 解析上传字节。文件大小由 Service 先做 1MiB 拦截。
     */
    public static Result parse(byte[] bytes, String sourceAccountAlias) {
        if (bytes == null || bytes.length == 0) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_FILE_EMPTY);
        }
        if (isPdfMagic(bytes)) {
            if (bytes.length > MAX_PDF_UPLOAD_BYTES) {
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_PDF_FILE_TOO_LARGE);
            }
            return parsePdf(bytes, sourceAccountAlias);
        }
        if (bytes.length > MAX_TEXT_UPLOAD_BYTES) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_FILE_TOO_LARGE);
        }
        if (bytes.length >= 4 && bytes[0] == 'P' && bytes[1] == 'K') {
            validateXlsxContainer(bytes);
            return parseXlsx(bytes, sourceAccountAlias);
        }
        return parseText(bytes, sourceAccountAlias);
    }

    static boolean isPdfMagic(byte[] bytes) {
        return bytes != null && bytes.length >= 5
                && bytes[0] == '%' && bytes[1] == 'P' && bytes[2] == 'D' && bytes[3] == 'F' && bytes[4] == '-';
    }

    private static Result parseText(byte[] bytes, String alias) {
        String text = decodeText(bytes);
        CsvReadConfig config = CsvReadConfig.defaultConfig()
                .setContainsHeader(false)
                .setSkipEmptyRows(false)
                .setTrimField(true)
                .setFieldSeparator(',')
                .setTextDelimiter('"');
        CsvData csvData;
        try (CsvReader reader = new CsvReader(new StringReader(text), config)) {
            csvData = reader.read();
        } catch (Exception e) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_PARSE_FAIL);
        }
        List<List<String>> rows = new ArrayList<>();
        for (CsvRow row : csvData.getRows()) {
            rows.add(new ArrayList<>(row.getRawList()));
        }
        int headerIndex = findHeaderText(rows);
        if (headerIndex < 0) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_FORMAT_UNSUPPORTED);
        }
        List<String> header = rows.get(headerIndex);
        String sourceType = detectSourceType(header);
        List<Row> parsed = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (int i = headerIndex + 1; i < rows.size(); i++) {
            List<String> r = rows.get(i);
            if (isBlankRow(r)) {
                continue;
            }
            checkRowText(r);
            if (!looksLikeTransaction(r, header, sourceType)) {
                continue;
            }
            if (parsed.size() >= MAX_ROWS) {
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_ROW_LIMIT);
            }
            parsed.add(parseTextRow(r, header, sourceType, alias, parsed.size() + 1, seen));
        }
        if (parsed.isEmpty()) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_NO_TRANSACTION);
        }
        return new Result(sourceType, parsed);
    }

    private static Result parseXlsx(byte[] bytes, String alias) {
        List<Map<Integer, ReadCellData<?>>> rows = new ArrayList<>();
        try (ExcelReader reader = EasyExcel.read(new ByteArrayInputStream(bytes))
                .headRowNumber(0)
                .readDefaultReturn(ReadDefaultReturnEnum.READ_CELL_DATA)
                .registerReadListener(new ReadListener<Map<Integer, ReadCellData<?>>>() {
                    @Override
                    public void invoke(Map<Integer, ReadCellData<?>> row, AnalysisContext ctx) {
                        rows.add(row);
                    }

                    @Override
                    public void doAfterAllAnalysed(AnalysisContext ctx) {
                    }
                })
                .build()) {
            reader.readAll();
        } catch (Exception e) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_PARSE_FAIL);
        }
        int headerIndex = findHeaderXlsx(rows);
        if (headerIndex < 0) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_FORMAT_UNSUPPORTED);
        }
        Map<Integer, ReadCellData<?>> headerRow = rows.get(headerIndex);
        List<String> header = new ArrayList<>();
        int maxCol = maxCol(headerRow);
        for (int i = 0; i <= maxCol; i++) {
            header.add(cellText(headerRow.get(i)).trim());
        }
        String sourceType = detectSourceType(header);
        if (!TYPE_WECHAT.equals(sourceType)) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_FORMAT_UNSUPPORTED);
        }
        List<Row> parsed = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (int i = headerIndex + 1; i < rows.size(); i++) {
            Map<Integer, ReadCellData<?>> r = rows.get(i);
            if (r == null || r.isEmpty()) {
                continue;
            }
            checkRowTextXlsx(r);
            if (!looksLikeTransactionXlsx(r, header)) {
                continue;
            }
            if (parsed.size() >= MAX_ROWS) {
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_ROW_LIMIT);
            }
            parsed.add(parseXlsxRow(r, header, alias, parsed.size() + 1, seen));
        }
        if (parsed.isEmpty()) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_NO_TRANSACTION);
        }
        return new Result(sourceType, parsed);
    }

    private static Result parsePdf(byte[] bytes, String alias) {
        PDDocument document = null;
        try {
            document = PDDocument.load(bytes);
            if (document.isEncrypted()) {
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_PDF_ENCRYPTED);
            }
            if (document.getNumberOfPages() > MAX_PDF_PAGES) {
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_PDF_TOO_MANY_PAGES);
            }
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            String text = stripper.getText(document);
            if (text != null && text.length() > MAX_PDF_TEXT) {
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_PDF_TOO_LARGE_TEXT);
            }
            if (StrUtil.isBlank(text)) {
                // 扫描件/纯图片 PDF：不假装抽取出交易，只生成可人工核对的待核占位行。
                return scannedPdfResult(document.getNumberOfPages(), alias);
            }
            String[] pages = text.split("\\f", -1);
            for (String pageText : pages) {
                if (pageText != null && pageText.length() > MAX_PDF_PAGE_TEXT) {
                    throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_PDF_PAGE_TEXT_TOO_LONG);
                }
                int pageRows = 0;
                for (String line : pageText.split("\\R")) {
                    String trimmed = line == null ? "" : line.trim();
                    if (PDF_DATE_COMPACT.matcher(trimmed).find() || PDF_DATE.matcher(trimmed).find()) {
                        pageRows++;
                    }
                }
                if (pageRows > MAX_PDF_ROWS_PER_PAGE) {
                    throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_PDF_PAGE_ROW_LIMIT);
                }
            }
            Result parsed = parseBankText(text, alias);
            if (parsed != null) {
                return parsed;
            }
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_PDF_TEMPLATE_UNSUPPORTED);
        } catch (ServiceException e) {
            throw e;
        } catch (Exception e) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_PDF_PARSE_FAIL);
        } finally {
            if (document != null) {
                try {
                    document.close();
                } catch (Exception ignored) {
                    // 关闭失败不影响已解析结果
                }
            }
        }
    }

    private static Result scannedPdfResult(int pages, String alias) {
        List<Row> rows = new ArrayList<>();
        int safePages = Math.max(1, Math.min(pages, MAX_PDF_PAGES));
        for (int page = 1; page <= safePages; page++) {
            Row row = new Row();
            row.rowNo = page;
            row.direction = DIR_UNKNOWN;
            row.summary = "扫描件无文本";
            row.status = ROW_PENDING;
            row.reasonCode = "SCANNED_PDF";
            row.reasonText = "第" + page + "页为图像/无文本层，未抽取交易；请提供文本版 PDF 或人工核对原页第"
                    + page + "页，扫描件不能直接入账";
            row.sourceRefHash = DigestUtil.sha256Hex(TYPE_BANK_PDF + "|SCANNED_PAGE|" + alias + "|" + page);
            rows.add(row);
        }
        return new Result(TYPE_BANK_PDF, rows);
    }

    /**
     * 解析浦发等银行文本型对账单。仅识别有限种中文表头；无表头、加密或纯图片均明确失败/待核。
     * 交易流水号缺失时保留 pending，不用同额、文件哈希、页码或 OCR 行号冒充跨导出身份。
     */
    private static Result parseBankText(String text, String alias) {
        String[] lines = text.replace('\u00A0', ' ').split("\\R");
        int headerIndex = -1;
        boolean hasTxnColumn = false;
        boolean hasStatusColumn = false;
        boolean hasBalance = false;
        boolean expenseAmountColumn = false;
        boolean incomeAmountColumn = false;
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i] == null ? "" : lines[i].trim();
            if (line.isEmpty()) {
                continue;
            }
            boolean hasDate = line.contains("交易日期") || line.contains("记账日期")
                    || line.contains("交易时间") || line.contains("日期");
            boolean hasAmount = line.contains("金额");
            boolean hasDesc = line.contains("摘要") || line.contains("用途") || line.contains("对方");
            if (hasDate && hasAmount && hasDesc) {
                headerIndex = i;
                hasTxnColumn = line.contains("流水号") || line.contains("凭证号")
                        || line.contains("交易号") || line.contains("交易流水");
                hasStatusColumn = line.contains("状态");
                hasBalance = line.contains("余额");
                expenseAmountColumn = line.contains("支出金额") || line.contains("借方金额");
                incomeAmountColumn = line.contains("收入金额") || line.contains("贷方金额");
                break;
            }
        }
        if (headerIndex < 0) {
            return null;
        }
        List<Row> parsed = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (int i = headerIndex + 1; i < lines.length; i++) {
            String raw = lines[i] == null ? "" : lines[i].trim();
            if (raw.isEmpty() || raw.contains("交易日期") || raw.contains("记账日期")
                    || (raw.contains("日期") && raw.contains("金额") && raw.contains("摘要"))
                    || raw.startsWith("合计") || raw.startsWith("小计") || raw.startsWith("总计")
                    || raw.startsWith("打印") || raw.startsWith("账户") || raw.startsWith("第")) {
                continue;
            }
            String dateText;
            String timeText;
            int dateEnd;
            java.util.regex.Matcher compactDate = PDF_DATE_COMPACT.matcher(raw);
            if (compactDate.find()) {
                dateText = compactDate.group(1);
                timeText = compactDate.group(2);
                dateEnd = compactDate.end();
            } else {
                java.util.regex.Matcher dateMatcher = PDF_DATE.matcher(raw);
                if (!dateMatcher.find()) {
                    continue;
                }
                dateText = dateMatcher.group(1);
                timeText = dateMatcher.group(2);
                dateEnd = dateMatcher.end();
            }
            if (parsed.size() >= MAX_PDF_TXN_ROWS) {
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_ROW_LIMIT);
            }
            LocalDateTime occurredAt = parsePdfDate(dateText, timeText);
            String rest = raw.substring(dateEnd).trim();
            String txn = null;
            boolean serialTruncated = false;
            java.util.regex.Matcher labeled = PDF_TXN_LABELED.matcher(rest);
            if (labeled.find()) {
                if (hasSerialContinuation(rest, labeled.end())) {
                    serialTruncated = true;
                } else {
                    txn = labeled.group(1).trim();
                }
            } else if (hasTxnColumn) {
                java.util.regex.Matcher token = PDF_TXN_TOKEN.matcher(rest);
                while (token.find()) {
                    String candidate = token.group().trim();
                    if (hasSerialContinuation(rest, token.end())) {
                        serialTruncated = true;
                        break;
                    }
                    txn = candidate;
                    break;
                }
            }
            List<String> amounts = new ArrayList<>();
            java.util.regex.Matcher amountMatcher = PDF_AMOUNT_TOKEN.matcher(rest);
            while (amountMatcher.find()) {
                amounts.add(amountMatcher.group());
            }
            BigDecimal amount = null;
            boolean negative = false;
            boolean explicitSign = false;
            if (!amounts.isEmpty()) {
                String amountText = amounts.get(0);
                negative = amountText.startsWith("-");
                explicitSign = negative || amountText.startsWith("+");
                amount = parseAmount(amountText);
            }
            String directionText = null;
            java.util.regex.Matcher directionMatcher = PDF_DIRECTION.matcher(rest);
            if (directionMatcher.find()) {
                directionText = directionMatcher.group(1);
            }
            int direction = pdfDirection(directionText, negative, explicitSign,
                    expenseAmountColumn && !incomeAmountColumn, incomeAmountColumn && !expenseAmountColumn);
            String status = pdfStatus(rest);
            String purpose = pdfPurpose(rest, amounts, txn);
            Row row = new Row();
            row.rowNo = parsed.size() + 1;
            row.occurredAt = occurredAt;
            row.direction = direction;
            row.amount = amount;
            row.summary = "银行流水";
            row.sourceRemark = direction == DIR_EXPENSE ? purpose : "";
            row.rawPayee = purpose;
            row.rawTxn = txn == null ? "" : txn;
            row.rawStatus = status == null ? "" : status;
            String bankAccount = extractBankAccount(rest);
            row.sourceChannel = "BANK";
            if (StrUtil.isNotBlank(txn)) {
                row.sourceRefHash = sourceRefHashForTxn(TYPE_BANK_PDF, alias, txn);
                row.sourceIdentityHash = sourceIdentityHash(TYPE_BANK_PDF, txn, bankAccount);
            } else {
                row.sourceRefHash = DigestUtil.sha256Hex(
                        TYPE_BANK_PDF + "|MISSING|" + alias + "|" + row.rowNo + "|" + occurredAt + "|" + amount);
            }
            classifyBank(row, txn, status, hasStatusColumn, purpose, serialTruncated);
            duplicateGuard(row, seen);
            parsed.add(row);
        }
        if (parsed.isEmpty()) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_NO_TRANSACTION);
        }
        return new Result(TYPE_BANK_PDF, parsed);
    }

    private static LocalDateTime parsePdfDate(String date, String time) {
        if (date != null && date.matches("\\d{8}")) {
            try {
                LocalDate day = LocalDate.parse(date, DateTimeFormatter.BASIC_ISO_DATE);
                if (time != null && time.matches("\\d{6}")) {
                    return LocalDateTime.of(day, LocalTime.parse(time, DateTimeFormatter.ofPattern("HHmmss")));
                }
                return LocalDateTime.of(day, LocalTime.MIN);
            } catch (Exception ignored) {
                return null;
            }
        }
        String normalized = date.replace("年", "-").replace("月", "-").replace("日", "");
        LocalDateTime occurredAt = parseDateTime(normalized);
        if (occurredAt == null) {
            return null;
        }
        if (StrUtil.isNotBlank(time)) {
            LocalDateTime withTime = parseDateTime(normalized + " " + time);
            if (withTime != null) {
                return withTime;
            }
        }
        return occurredAt;
    }

    private static int pdfDirection(String directionText, boolean negative, boolean explicitSign,
                                    boolean onlyExpenseColumn, boolean onlyIncomeColumn) {
        if (directionText != null) {
            if (directionText.contains("支出") || directionText.contains("借")
                    || directionText.contains("付") || directionText.contains("转出")) {
                return DIR_EXPENSE;
            }
            if (directionText.contains("收入") || directionText.contains("贷")
                    || directionText.contains("收") || directionText.contains("转入")) {
                return DIR_INCOME;
            }
        }
        if (onlyExpenseColumn) {
            return DIR_EXPENSE;
        }
        if (onlyIncomeColumn) {
            return DIR_INCOME;
        }
        if (explicitSign) {
            return negative ? DIR_EXPENSE : DIR_INCOME;
        }
        return DIR_UNKNOWN;
    }

    private static String pdfStatus(String text) {
        java.util.regex.Matcher success = PDF_SUCCESS.matcher(text);
        if (success.find()) {
            return success.group(1);
        }
        java.util.regex.Matcher closed = PDF_CLOSED.matcher(text);
        if (closed.find()) {
            return closed.group(1);
        }
        return null;
    }

    private static String pdfPurpose(String text, List<String> amounts, String txn) {
        String value = text;
        for (String amount : amounts) {
            value = value.replace(amount, " ");
        }
        if (txn != null) {
            value = value.replace(txn, " ");
        }
        value = value.replaceAll("(支出|收入|借方|贷方|借|贷|付款|收款|转出|转入)", " ");
        value = value.replaceAll("(成功|已入账|已完成|已扣款|交易成功|已到账|失败|关闭|退票|撤销|未成功|待付款|未付款|取消)", " ");
        value = value.replaceAll("\\b\\d{12,}\\b", " ");
        value = value.replaceAll("[|,，;；:：]", " ").replaceAll("\\s+", " ").trim();
        if (value.length() > MAX_TEXT) {
            value = value.substring(0, MAX_TEXT);
        }
        return value;
    }

    private static void classifyBank(Row row, String txn, String status, boolean hasStatusColumn, String purpose,
                                     boolean serialTruncated) {
        if (StrUtil.isBlank(txn)) {
            pending(row, "MISSING_TXN", serialTruncated
                    ? "原件流水号被空白截断或不完整，未作为可提交来源；保留待核"
                    : "银行原件缺少可核验交易流水号，未作为可提交来源（不以同额/页码/行号代替）");
            return;
        }
        if (StrUtil.isBlank(row.sourceIdentityHash)) {
            pending(row, "SOURCE_IDENTITY_INSUFFICIENT",
                    "银行原件缺少可核验交易账号/稳定账户身份，不能作为规范来源写入；保留待核");
            return;
        }
        if (row.occurredAt == null) {
            pending(row, "INVALID_TIME", "交易日期无法识别");
            return;
        }
        if (row.amount == null || row.amount.signum() <= 0) {
            pending(row, "INVALID_AMOUNT", "金额无法识别或不是正数");
            return;
        }
        if (status != null && PDF_CLOSED.matcher(status).find()) {
            row.status = ROW_EXCLUDED;
            row.reasonCode = "STATUS_CLOSED";
            row.reasonText = "关闭/失败/未付款状态，明确不导入";
            return;
        }
        if (status == null) {
            pending(row, "STATUS_UNKNOWN", hasStatusColumn
                    ? "交易状态不是明确的成功状态" : "银行原件缺少明确成功状态，保留待核");
            return;
        }
        if (row.direction == DIR_UNKNOWN) {
            pending(row, "DIRECTION_UNKNOWN", "收/支方向未知或为不计收支");
            return;
        }
        if (containsAnyDenyMarker(purpose, null, null)) {
            pending(row, "SPECIAL_TYPE", "原件用途/交易对方显示为划转、退款、借还、理财等特殊语义，保留待核");
            return;
        }
        pending(row, "NEEDS_MAPPING", "需要选择分类和钱包");
    }

    private static String decodeText(byte[] bytes) {
        if (bytes.length >= 3 && (bytes[0] & 0xFF) == 0xEF && (bytes[1] & 0xFF) == 0xBB && (bytes[2] & 0xFF) == 0xBF) {
            return new String(bytes, StandardCharsets.UTF_8);
        }
        try {
            return StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString();
        } catch (Exception ignored) {
            try {
                return Charset.forName("GB18030").newDecoder()
                        .decode(java.nio.ByteBuffer.wrap(bytes)).toString();
            } catch (Exception e) {
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_FORMAT_UNSUPPORTED);
            }
        }
    }

    private static int findHeaderText(List<List<String>> rows) {
        int last = Math.min(rows.size() - 1, 40);
        for (int i = 0; i <= last; i++) {
            List<String> row = rows.get(i);
            String joined = String.join(" ", row);
            if ((joined.contains("交易时间") || joined.contains("交易创建时间"))
                    && joined.contains("金额")
                    && (joined.contains("交易订单号") || joined.contains("交易单号") || joined.contains("交易号"))) {
                return i;
            }
        }
        return -1;
    }

    private static int findHeaderXlsx(List<Map<Integer, ReadCellData<?>>> rows) {
        int last = Math.min(rows.size() - 1, 40);
        for (int i = 0; i <= last; i++) {
            Map<Integer, ReadCellData<?>> row = rows.get(i);
            if (row == null) {
                continue;
            }
            StringBuilder sb = new StringBuilder();
            for (ReadCellData<?> c : row.values()) {
                sb.append(cellText(c)).append(' ');
            }
            String joined = sb.toString();
            if (joined.contains("交易时间") && joined.contains("金额") && joined.contains("交易单号")) {
                return i;
            }
        }
        return -1;
    }

    private static String detectSourceType(List<String> header) {
        String joined = String.join("|", header);
        if (joined.contains("交易订单号")) {
            return TYPE_ALIPAY_DETAIL;
        }
        if (joined.contains("交易号") && joined.contains("资金状态")) {
            return TYPE_ALIPAY_FLOW;
        }
        if (joined.contains("交易类型") && joined.contains("当前状态")) {
            return TYPE_WECHAT;
        }
        throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_FORMAT_UNSUPPORTED);
    }

    private static boolean looksLikeTransaction(List<String> r, List<String> header, String sourceType) {
        Integer dateIdx = findIdx(header, "交易创建时间", "交易时间");
        Integer amountIdx = amountIndex(header);
        if (dateIdx == null || amountIdx == null || dateIdx >= r.size() || amountIdx >= r.size()) {
            return false;
        }
        return parseDateTime(r.get(dateIdx)) != null && parseAmount(r.get(amountIdx)) != null;
    }

    private static boolean looksLikeTransactionXlsx(Map<Integer, ReadCellData<?>> r, List<String> header) {
        Integer dateIdx = findIdx(header, "交易时间");
        Integer amountIdx = amountIndex(header);
        if (dateIdx == null || amountIdx == null) {
            return false;
        }
        return cellDateTime(r.get(dateIdx)) != null && cellAmount(r.get(amountIdx)) != null;
    }

    private static Row parseTextRow(List<String> r, List<String> header, String sourceType, String alias,
                                    int rowNo, Set<String> seen) {
        Row row = new Row();
        row.rowNo = rowNo;
        row.occurredAt = parseDateTime(value(r, findIdx(header, "交易创建时间", "交易时间")));
        row.amount = parseAmount(value(r, amountIndex(header)));
        row.direction = direction(value(r, findIdx(header, "收/支")));
        String type = value(r, findIdx(header, "交易分类", "交易类型", "类型"));
        String status = value(r, findIdx(header, "交易状态", "当前状态"));
        String fund = value(r, findIdx(header, "资金状态"));
        String txn = value(r, findIdx(header, "交易订单号", "交易单号", "交易号"));
        row.summary = safeSummary(type);
        String note = value(r, findIdx(header, "备注"));
        String payee = value(r, findIdx(header, "交易对方", "商户名称"));
        String product = value(r, findIdx(header, "商品说明", "商品"));
        // 取证文本（电费/例外证据）沿用旧口径：备注 → 商品说明
        String evidenceText = meaningfulRemark(note, product, payee);
        // 持久备注按 2026-11-22 口径：真实备注 → 可证收款方（仅支出方向）→ 空；收入不得把付款方当收款方。
        row.sourceRemark = remarkFromSource(note, payee, row.direction == DIR_EXPENSE);
        row.rawPayee = payee;
        row.rawTxn = txn;
        row.rawStatus = status;
        row.sourceRefHash = sourceRefHash(sourceType, alias, txn, rowNo, row.occurredAt, row.amount, row.summary);
        String paymentChannel = value(r, findIdx(header, "收/付款方式", "支付方式"));
        row.sourceIdentityHash = sourceIdentityHash(sourceType, txn, null);
        row.sourceChannel = normalizeChannel(paymentChannel, sourceType);
        classify(row, sourceType, type, status, fund, txn, evidenceText,
                paymentChannel, payee, product);
        duplicateGuard(row, seen);
        return row;
    }

    private static Row parseXlsxRow(Map<Integer, ReadCellData<?>> r, List<String> header, String alias,
                                    int rowNo, Set<String> seen) {
        Row row = new Row();
        row.rowNo = rowNo;
        row.occurredAt = cellDateTime(r.get(findIdx(header, "交易时间")));
        row.amount = cellAmount(r.get(amountIndex(header)));
        row.direction = direction(cellText(r.get(findIdx(header, "收/支"))));
        String type = cellText(r.get(findIdx(header, "交易类型")));
        String status = cellText(r.get(findIdx(header, "当前状态")));
        String txn = cellText(r.get(findIdx(header, "交易单号")));
        row.summary = safeSummary(type);
        String note = cellText(r.get(findIdx(header, "备注")));
        String payee = cellText(r.get(findIdx(header, "交易对方")));
        String product = cellText(r.get(findIdx(header, "商品")));
        String evidenceText = meaningfulRemark(note, product, payee);
        row.sourceRemark = remarkFromSource(note, payee, row.direction == DIR_EXPENSE);
        row.rawPayee = payee;
        row.rawTxn = txn;
        row.rawStatus = status;
        row.sourceRefHash = sourceRefHash(TYPE_WECHAT, alias, txn, rowNo, row.occurredAt, row.amount, row.summary);
        String paymentChannel = cellText(r.get(findIdx(header, "支付方式")));
        row.sourceIdentityHash = sourceIdentityHash(TYPE_WECHAT, txn, null);
        row.sourceChannel = normalizeChannel(paymentChannel, TYPE_WECHAT);
        classify(row, TYPE_WECHAT, type, status, "", txn, evidenceText,
                paymentChannel, payee, product);
        duplicateGuard(row, seen);
        return row;
    }

    private static void classify(Row row, String sourceType, String type, String status, String fund, String txn,
                                 String remarkText, String paymentChannel, String payee, String purpose) {
        String t = type == null ? "" : type.trim();
        String s = status == null ? "" : status.trim();
        String f = fund == null ? "" : fund.trim();
        if (StrUtil.isBlank(txn)) {
            pending(row, "MISSING_TXN", "缺少完整交易标识，不能作为可提交来源");
            return;
        }
        if (row.occurredAt == null) {
            pending(row, "INVALID_TIME", "交易时间无法识别");
            return;
        }
        if (row.amount == null || row.amount.signum() <= 0) {
            pending(row, "INVALID_AMOUNT", "金额无法识别或不是正数");
            return;
        }
        if (isClosed(s)) {
            row.status = ROW_EXCLUDED;
            row.reasonCode = "STATUS_CLOSED";
            row.reasonText = "关闭/失败/未付款状态，明确不导入";
            return;
        }
        if (t.contains("退款") || s.contains("退款")) {
            pending(row, "REFUND", "退款为特殊类型，本期不支持在批次内提升为普通收支，保留 pending");
            return;
        }
        if (isSpecialFund(f)) {
            pending(row, "SPECIAL_TYPE", "资金转移/冻结/解冻等资金状态需人工确认");
            return;
        }
        boolean externalPayment = isVerifiedExternalPayment(sourceType, t, s, f, row, purpose, payee, paymentChannel);
        if (!externalPayment && isOwnerConfirmableExternalTransfer(sourceType, t, s, f, row, purpose, payee, paymentChannel)) {
            pending(row, REASON_EXTERNAL_PAYMENT_CONFIRM,
                    "微信转账：可经本人确认记为对外支出；请选择分类/钱包并在预览中确认具体行");
            return;
        }
        if (isSpecialType(t) && !isElectricAutoPay(sourceType, t, s, row, remarkText, paymentChannel)
                && !externalPayment) {
            pending(row, "SPECIAL_TYPE", "转账/红包/理财/借还/充值提现等特殊语义需人工确认");
            return;
        }
        if (row.direction == DIR_UNKNOWN) {
            pending(row, "DIRECTION_UNKNOWN", "收/支方向未知或为不计收支");
            return;
        }
        if (!isSuccess(s)) {
            pending(row, "STATUS_UNKNOWN", "交易状态不是明确的成功状态");
            return;
        }
        if (!isOrdinaryType(sourceType, t) && !externalPayment) {
            String evidence = exceptionEvidenceCode(t, row, s, f, remarkText, paymentChannel);
            if (evidence != null) {
                pending(row, evidence,
                        REASON_UNKNOWN_TYPE_CASH_REWARD.equals(evidence)
                                ? "来源结构化类型为普通现金奖励且已成功入账；需显式选择 CASH_REWARD 例外并提交"
                                : "来源结构化类型为普通软件订阅且已成功扣款；需显式选择 SUBSCRIPTION 例外并提交");
                return;
            }
            pending(row, "UNKNOWN_TYPE", "交易类型不明确或无普通收支白名单");
            return;
        }
        pending(row, "NEEDS_MAPPING", "需要选择分类和钱包");
    }

    /**
     * 只为受限的两类 UNKNOWN_TYPE 形态给出服务端结构化证据；其它未知类型一律保持 UNKNOWN_TYPE。
     * <p>证据只来自平台结构化字段（交易分类/交易类型、收/支、交易状态、资金状态、支付渠道），
     * 不采用备注/商品名/交易对方文本作为正向证明；备注只参与否定（券/红包/转账等）。
     */
    private static String exceptionEvidenceCode(String type, Row row, String status, String fund,
                                                String remarkText, String paymentChannel) {
        if (row.direction == DIR_UNKNOWN || !isSuccess(status) || isSpecialFund(fund)
                || isMixedOrSubsidizedChannel(paymentChannel)) {
            return null;
        }
        if (containsAnyDenyMarker(type, paymentChannel, remarkText)) {
            return null;
        }
        if (row.direction == DIR_INCOME && CASH_REWARD_TYPES.contains(type)) {
            return REASON_UNKNOWN_TYPE_CASH_REWARD;
        }
        if (row.direction == DIR_EXPENSE && SUBSCRIPTION_TYPES.contains(type)) {
            return REASON_UNKNOWN_TYPE_SUBSCRIPTION;
        }
        return null;
    }

    private static boolean containsAnyDenyMarker(String type, String paymentChannel, String remarkText) {
        String text = (type == null ? "" : type) + '|' + (paymentChannel == null ? "" : paymentChannel)
                + '|' + (remarkText == null ? "" : remarkText);
        for (String marker : EXCEPTION_DENY_MARKERS) {
            if (text.contains(marker)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 定点放行：支付宝交易明细中「充值缴费」类目下的电费自动缴费成功支出。
     * 仅该组合进入普通收支流程；资金状态特殊、退款/失败、混合支付与补贴抵扣一律保持特殊。
     */
    private static boolean isElectricAutoPay(String sourceType, String type, String status,
                                             Row row, String remarkText, String paymentChannel) {
        if (!TYPE_ALIPAY_DETAIL.equals(sourceType) || !"充值缴费".equals(type)) {
            return false;
        }
        if (row.direction != DIR_EXPENSE || !isSuccess(status)) {
            return false;
        }
        if (isMixedOrSubsidizedChannel(paymentChannel)) {
            return false;
        }
        String text = remarkText == null ? "" : remarkText;
        return text.contains("电费") && text.contains("自动缴费");
    }

    /**
     * 一条可核实的单钱包对外付款规则：仅放行水费/对外维修等有原件用途或交易对方证据的
     * 成功、正额、单渠道支出。原件平台类型保留为摘要；备注不参与正向证明。
     * 自有账户划转、混合/补贴、退款、未付款/关闭、借还/理财等仍保持 pending/excluded。
     */
    private static boolean isVerifiedExternalPayment(String sourceType, String type, String status, String fund,
                                                     Row row, String purpose, String payee, String paymentChannel) {
        if (!TYPE_ALIPAY_DETAIL.equals(sourceType) && !TYPE_ALIPAY_FLOW.equals(sourceType)
                && !TYPE_WECHAT.equals(sourceType)) {
            return false;
        }
        if (row.direction != DIR_EXPENSE || !isSuccess(status) || isSpecialFund(fund)) {
            return false;
        }
        if (row.amount == null || row.amount.signum() <= 0) {
            return false;
        }
        // 明确单钱包：支付渠道必须存在且不是 & / 券 / 红包 / 立减等混合或补贴渠道。
        if (StrUtil.isBlank(paymentChannel) || isMixedOrSubsidizedChannel(paymentChannel)) {
            return false;
        }
        String evidence = (purpose == null ? "" : purpose) + '|' + (payee == null ? "" : payee);
        if (containsAnyDenyMarker(evidence, null, null)) {
            return false;
        }
        for (String marker : EXTERNAL_PAYMENT_PURPOSE) {
            if (evidence.contains(marker)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 微信转账的客观资格：仅判断“可经本人确认记为对外支出”，不判断维修/业务用途，也不要求关键词。
     * 必须是微信原件、成功且正额的支出方向、完整交易号、单渠道，且没有内部划转/退款/借还/充值等矛盾。
     */
    private static boolean isOwnerConfirmableExternalTransfer(String sourceType, String type, String status, String fund,
                                                              Row row, String purpose, String payee, String paymentChannel) {
        if (!TYPE_WECHAT.equals(sourceType) || row.direction != DIR_EXPENSE) {
            return false;
        }
        if (StrUtil.isBlank(type) || !type.contains("转账")) {
            return false;
        }
        if (!isTransferSuccess(status) || isSpecialFund(fund)) {
            return false;
        }
        if (row.amount == null || row.amount.signum() <= 0 || row.occurredAt == null
                || StrUtil.isBlank(row.rawTxn) || StrUtil.isBlank(row.sourceIdentityHash)) {
            return false;
        }
        if (StrUtil.isBlank(paymentChannel) || isMixedOrSubsidizedChannel(paymentChannel)
                || !"WECHAT".equals(row.sourceChannel)) {
            return false;
        }
        // 零钱通是微信内部的零钱理财轨道，但真实「转账」也可用它对外付款。
        // 仅当支付方式完整值就是「零钱通」时，才不把渠道值本身当作内部划转证据；
        // 混合/附加文本仍按原黑名单拒绝，用途或收款方出现该词也仍拒绝。
        boolean soleLqtChannel = isSoleWechatLqtChannel(paymentChannel);
        String evidence = (purpose == null ? "" : purpose) + '|' + (payee == null ? "" : payee)
                + (soleLqtChannel ? "" : '|' + paymentChannel);
        for (String marker : EXTERNAL_PAYMENT_DENY) {
            if (evidence.contains(marker)) {
                return false;
            }
        }
        if (payee != null) {
            for (String marker : PAYEE_PLATFORM_MARKERS) {
                if (payee.contains(marker)) {
                    return false;
                }
            }
        }
        if (soleLqtChannel && mentionsInternalWalletTransfer(type, status)) {
            return false;
        }
        return true;
    }

    /**
     * 渠道例外的唯一匹配形态：完整值恰为「零钱通」；不做包含匹配，避免放宽“零钱通+优惠”等混合渠道。
     */
    private static boolean isSoleWechatLqtChannel(String channel) {
        return channel != null && "零钱通".equals(channel.trim());
    }

    /**
     * 渠道例外下，结构化类型/状态仍明示内部零钱/理财转入转出时不可确认；
     * 通用 isSuccess 会把「已转入零钱通」当成功，此处单独兜住。
     */
    private static boolean mentionsInternalWalletTransfer(String type, String status) {
        String text = (type == null ? "" : type) + '|' + (status == null ? "" : status);
        for (String marker : INTERNAL_WALLET_MARKERS) {
            if (text.contains(marker)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isTransferSuccess(String status) {
        return isSuccess(status) || (status != null && (status.contains("已转账") || status.contains("转账成功")));
    }

    /**
     * 混合支付或补贴抵扣（花呗&余额宝、账户余额&优惠券、红包/立减/营销/集分宝等）不适用定点放行。
     */
    private static boolean isMixedOrSubsidizedChannel(String channel) {
        if (channel == null || channel.isEmpty()) {
            return false;
        }
        String c = channel;
        if (c.contains("&") || c.contains("＆")) {
            return true;
        }
        for (String marker : SUBSIDY_MARKERS) {
            if (c.contains(marker)) {
                return true;
            }
        }
        return false;
    }

    private static void duplicateGuard(Row row, Set<String> seen) {
        if (!seen.add(row.sourceRefHash)) {
            row.status = ROW_PENDING;
            row.reasonCode = "DUPLICATE_IN_BATCH";
            row.reasonText = "本批存在相同来源交易，未计入 ready";
        }
    }

    private static void pending(Row row, String code, String text) {
        row.status = ROW_PENDING;
        row.reasonCode = code;
        row.reasonText = text;
    }

    private static boolean isClosed(String s) {
        return s.contains("关闭") || s.contains("失败") || s.contains("取消") || s.contains("等待付款") || s.contains("未付款");
    }

    private static boolean isSuccess(String s) {
        return s.contains("成功") || s.equals("已到账") || s.equals("已存入零钱")
                || s.equals("对方已收钱") || s.equals("已转入零钱通") || s.equals("已收钱")
                || s.equals("已收款") || s.equals("已完成") || s.equals("即时到账");
    }

    private static boolean isSpecialFund(String f) {
        return f.contains("资金转移") || f.contains("冻结") || f.contains("解冻");
    }

    private static boolean isSpecialType(String t) {
        return t.contains("转账") || t.contains("红包") || t.contains("还款") || t.contains("借")
                || t.contains("信用") || t.contains("提现") || t.contains("充值") || t.contains("理财")
                || t.contains("零钱通") || t.contains("余额宝") || t.contains("投资");
    }

    private static boolean isOrdinaryType(String sourceType, String t) {
        if (TYPE_WECHAT.equals(sourceType)) {
            return "商户消费".equals(t) || "二维码收款".equals(t) || "群收款".equals(t)
                    || "扫二维码付款".equals(t) || "收款".equals(t) || "付款".equals(t);
        }
        if (TYPE_ALIPAY_FLOW.equals(sourceType)) {
            return "即时到账交易".equals(t) || "支付宝担保交易".equals(t) || "预订交易".equals(t);
        }
        // 支付宝交易明细：特殊分类已在上方拦截；其余明确分类视为普通，未知/其他保持 pending
        return StrUtil.isNotBlank(t) && !"其他".equals(t) && !"收入".equals(t)
                && !"账户存取".equals(t);
    }

    private static String sourceRefHash(String sourceType, String alias, String txn, int rowNo,
                                        LocalDateTime time, BigDecimal amount, String summary) {
        if (StrUtil.isNotBlank(txn)) {
            return sourceRefHashForTxn(sourceType, alias, txn);
        }
        String identity = sourceType + "|" + alias + "|MISSING|" + rowNo + "|" + time + "|" + amount + "|" + summary;
        return DigestUtil.sha256Hex(identity);
    }

    /**
     * 旧版来源指纹：平台 + 来源账户别名 + 完整交易号。保持既有已入账来源键/许可/受限批次协议兼容；
     * 别名变体的同源识别由上传时的已登记别名有限查完成，不把别名换成新键。
     */
    static String sourceRefHashForTxn(String sourceType, String alias, String txn) {
        return DigestUtil.sha256Hex(sourceType + "|" + alias + "|" + txn.trim());
    }

    /**
     * 私有规范来源身份：仅当原件能给出全局交易身份时生成；银行 PDF 必须同时有 16 位交易账号，
     * 否则返回 null（调用方保留待核）。不保存交易号/账户明文，只存派生摘要。
     */
    static String sourceIdentityHash(String sourceType, String txn, String bankAccount) {
        if (StrUtil.isBlank(txn)) {
            return null;
        }
        if (TYPE_BANK_PDF.equals(sourceType)) {
            if (StrUtil.isBlank(bankAccount)) {
                return null;
            }
            return DigestUtil.sha256Hex(TYPE_BANK_PDF + "|acct:"
                    + DigestUtil.sha256Hex(bankAccount.trim()) + "|txn:" + txn.trim());
        }
        // 支付宝/微信的完整交易号由平台签发并按平台命名空间使用；不把自由显示别名并入身份。
        return DigestUtil.sha256Hex(sourceType + "|txn:" + txn.trim());
    }

    /**
     * 规范化原件支付渠道/资金轨道；无法明确识别时返回 null，不猜。
     * 只作为写入前“所选钱包类型是否同一轨道”的校验输入，不参与金额/来源事实改写。
     */
    static String normalizeChannel(String raw, String sourceType) {
        if (TYPE_BANK_PDF.equals(sourceType)) {
            return "BANK";
        }
        if (StrUtil.isBlank(raw)) {
            return null;
        }
        String value = raw.trim();
        if (value.contains("&") || value.contains("＆")) {
            return null;
        }
        if (value.contains("花呗")) {
            return "HUABEI";
        }
        if (value.contains("信用卡")) {
            return "CREDIT_CARD";
        }
        if (value.contains("银行卡") || value.contains("储蓄卡") || value.contains("借记卡")
                || value.contains("银行")) {
            return "BANK";
        }
        if (value.contains("微信") || value.contains("零钱")) {
            return "WECHAT";
        }
        if (value.contains("支付宝") || value.contains("余额宝") || value.contains("余额")) {
            return "ALIPAY";
        }
        if (value.contains("现金")) {
            return "CASH";
        }
        return null;
    }

    private static String extractBankAccount(String text) {
        if (StrUtil.isBlank(text)) {
            return null;
        }
        java.util.regex.Matcher matcher = PDF_BANK_ACCOUNT.matcher(text);
        return matcher.find() ? matcher.group() : null;
    }

    /**
     * 同一行中流水号匹配后若仅隔空白又紧跟字母/数字，视为被空白截断或字段边界不明；
     * 不拼接、不使用前段猜号，交给 MISSING_TXN 逐行待核。
     */
    private static boolean hasSerialContinuation(String text, int end) {
        int i = end;
        while (i < text.length() && (text.charAt(i) == ' ' || text.charAt(i) == '\t')) {
            i++;
        }
        if (i >= text.length()) {
            return false;
        }
        char next = text.charAt(i);
        return Character.isLetterOrDigit(next);
    }

    private static String safeSummary(String type) {
        String s = type == null ? "" : type.trim();
        if (StrUtil.isBlank(s)) {
            return "未分类";
        }
        return s.length() > 128 ? s.substring(0, 128) : s;
    }

    /**
     * 原账单有意义备注：优先备注列，缺失时取商品说明；占位符、与商户同名文本、单号/账号类内容不入备注。
     * <p>该结果只用于解析期取证（电费定点放行、UNKNOWN_TYPE 例外证据），不作为持久备注。
     */
    static String meaningfulRemark(String note, String product, String merchant) {
        String picked = cleanRemark(note, merchant);
        if (picked.isEmpty()) {
            picked = cleanRemark(product, merchant);
        }
        return picked;
    }

    /**
     * 持久备注口径（2026-11-22 起）：真实原备注 → 可证的实际收款方显示名 → 空。
     * <p>商品说明不作为备注来源；支付平台自身/明显支付渠道、掩码（含全角）、纯编号或无意义值视为无。
     * <p><b>方向约束</b>：真实原备注与方向无关；但「交易对方」只有在支出方向才是收款方，
     * 收入/未知方向下它可能是付款方或身份不明，不得冒充收款方，此时无原备注即留空。
     */
    static String remarkFromSource(String note, String payee, boolean expense) {
        String n = cleanRemark(note, null);
        if (!n.isEmpty()) {
            return n;
        }
        if (!expense) {
            return "";
        }
        String p = cleanRemark(payee, null);
        if (p.isEmpty() || p.indexOf('*') >= 0 || p.indexOf('＊') >= 0) {
            return "";
        }
        for (String platform : PAYEE_PLATFORM_MARKERS) {
            if (p.contains(platform)) {
                return "";
            }
        }
        return p;
    }

    private static String cleanRemark(String text, String merchant) {
        String s = text == null ? "" : text.trim();
        if (s.isEmpty() || REMARK_PLACEHOLDERS.contains(s)) {
            return "";
        }
        String m = merchant == null ? "" : merchant.trim();
        if (!m.isEmpty() && s.equals(m)) {
            return "";
        }
        s = LABELED_ID.matcher(s).replaceAll(" ");
        s = ACCOUNT_IN_TEXT.matcher(s).replaceAll("购买");
        s = REFERENCE_RUN.matcher(s).replaceAll(" ");
        String cleaned = s.replaceAll("\\s+", " ").trim();
        cleaned = cleaned.replaceAll("^[-—:：\\s]+|[-—:：\\s]+$", "");
        if (cleaned.isEmpty() || REMARK_PLACEHOLDERS.contains(cleaned)) {
            return "";
        }
        return cleaned.length() > MAX_REMARK ? cleaned.substring(0, MAX_REMARK) : cleaned;
    }

    private static int direction(String s) {
        String v = s == null ? "" : s.trim();
        if ("支出".equals(v)) {
            return DIR_EXPENSE;
        }
        if ("收入".equals(v)) {
            return DIR_INCOME;
        }
        return DIR_UNKNOWN;
    }

    private static Integer findIdx(List<String> header, String... names) {
        for (String name : names) {
            for (int i = 0; i < header.size(); i++) {
                if (header.get(i) != null && header.get(i).trim().equals(name)) {
                    return i;
                }
            }
        }
        return null;
    }

    private static Integer amountIndex(List<String> header) {
        for (int i = 0; i < header.size(); i++) {
            String h = header.get(i) == null ? "" : header.get(i).trim();
            if (("金额".equals(h) || "金额(元)".equals(h) || "金额（元）".equals(h))) {
                return i;
            }
        }
        return null;
    }

    private static String value(List<String> row, Integer idx) {
        if (idx == null || idx < 0 || idx >= row.size()) {
            return "";
        }
        String v = row.get(idx);
        return v == null ? "" : v.trim();
    }

    private static boolean isBlankRow(List<String> row) {
        if (row == null) {
            return true;
        }
        for (String s : row) {
            if (StrUtil.isNotBlank(s)) {
                return false;
            }
        }
        return true;
    }

    private static void checkRowText(List<String> row) {
        for (String s : row) {
            if (s != null && s.length() > MAX_TEXT) {
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_TEXT_TOO_LONG);
            }
        }
    }

    private static void checkRowTextXlsx(Map<Integer, ReadCellData<?>> row) {
        for (ReadCellData<?> c : row.values()) {
            if (cellText(c).length() > MAX_TEXT) {
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_TEXT_TOO_LONG);
            }
        }
    }

    private static int maxCol(Map<Integer, ReadCellData<?>> row) {
        int max = -1;
        for (Integer i : row.keySet()) {
            if (i != null && i > max) {
                max = i;
            }
        }
        return max;
    }

    private static String cellText(ReadCellData<?> cell) {
        if (cell == null) {
            return "";
        }
        if (cell.getType() == CellDataTypeEnum.NUMBER) {
            BigDecimal num = cell.getNumberValue();
            return num == null ? "" : num.stripTrailingZeros().toPlainString();
        }
        if (cell.getType() == CellDataTypeEnum.DATE) {
            Object data = cell.getData();
            if (data instanceof LocalDateTime dateTime) {
                return DATE_TIME_FORMATS[0].format(dateTime);
            }
            BigDecimal serial = cell.getNumberValue();
            if (serial != null) {
                return DATE_TIME_FORMATS[0].format(excelSerialToLocalDateTime(serial));
            }
            if (data instanceof java.util.Date date) {
                return DATE_TIME_FORMATS[0].format(LocalDateTime.ofInstant(date.toInstant(), ZoneOffset.UTC));
            }
            String sv = cell.getStringValue();
            return sv == null ? "" : sv.trim();
        }
        String s = cell.getStringValue();
        return s == null ? "" : s.trim();
    }

    private static BigDecimal parseAmount(String s) {
        if (StrUtil.isBlank(s)) {
            return null;
        }
        String v = s.replace(",", "").replace("¥", "").replace("￥", "").replace("元", "").trim();
        try {
            BigDecimal amount = new BigDecimal(v);
            if (amount.signum() < 0) {
                amount = amount.abs();
            }
            return MoneyUtils.priceScale(amount);
        } catch (Exception e) {
            return null;
        }
    }

    private static LocalDateTime parseDateTime(String s) {
        if (StrUtil.isBlank(s)) {
            return null;
        }
        String v = s.trim();
        for (DateTimeFormatter f : DATE_TIME_FORMATS) {
            try {
                return LocalDateTime.parse(v, f);
            } catch (Exception ignored) {
                // try next
            }
        }
        try {
            LocalDate d = LocalDate.parse(v, DateTimeFormatter.ofPattern("yyyy-MM-dd"));
            return LocalDateTime.of(d, LocalTime.MIN);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static BigDecimal cellAmount(ReadCellData<?> cell) {
        if (cell == null) {
            return null;
        }
        if (cell.getType() == CellDataTypeEnum.NUMBER) {
            BigDecimal num = cell.getNumberValue();
            return num == null ? null : MoneyUtils.priceScale(num.abs());
        }
        return parseAmount(cellText(cell));
    }

    private static LocalDateTime cellDateTime(ReadCellData<?> cell) {
        if (cell == null) {
            return null;
        }
        Object data = cell.getData();
        if (data instanceof LocalDateTime dateTime) {
            return dateTime;
        }
        if (data instanceof LocalDate date) {
            return date.atStartOfDay();
        }
        if (cell.getType() == CellDataTypeEnum.DATE) {
            BigDecimal serial = cell.getNumberValue();
            if (serial != null) {
                return excelSerialToLocalDateTime(serial);
            }
            if (data instanceof java.util.Date date) {
                return LocalDateTime.ofInstant(date.toInstant(), ZoneOffset.UTC);
            }
        }
        if (cell.getType() == CellDataTypeEnum.NUMBER) {
            BigDecimal n = cell.getNumberValue();
            if (n != null && n.compareTo(BigDecimal.valueOf(1000)) > 0) {
                return excelSerialToLocalDateTime(n);
            }
        }
        return parseDateTime(cellText(cell));
    }

    /**
     * Excel 1900 日期系统序列值按“本地 naive 时间”还原，不经过 JVM 默认时区。
     */
    private static LocalDateTime excelSerialToLocalDateTime(BigDecimal serial) {
        long seconds = serial.multiply(BigDecimal.valueOf(86400))
                .setScale(0, RoundingMode.HALF_UP)
                .longValueExact();
        return LocalDateTime.of(1899, 12, 30, 0, 0).plusSeconds(seconds);
    }

    private static void validateXlsxContainer(byte[] bytes) {
        int entries = 0;
        long total = 0;
        boolean workbook = false;
        boolean sheet = false;
        boolean contentTypes = false;
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            ZipEntry entry;
            byte[] buf = new byte[8192];
            while ((entry = zis.getNextEntry()) != null) {
                entries++;
                if (entries > MAX_ZIP_ENTRIES) {
                    throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_FORMAT_UNSUPPORTED);
                }
                String name = entry.getName();
                if (name == null || name.startsWith("/") || name.contains("..") || name.contains("\\")
                        || name.toLowerCase().contains("vbaproject")) {
                    throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_FORMAT_UNSUPPORTED);
                }
                if (name.endsWith("workbook.xml")) {
                    workbook = true;
                }
                if (name.contains("worksheets/sheet")) {
                    sheet = true;
                }
                if ("[Content_Types].xml".equals(name)) {
                    contentTypes = true;
                }
                int n;
                while ((n = zis.read(buf)) > 0) {
                    total += n;
                    if (total > MAX_ZIP_UNCOMPRESSED) {
                        throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_FILE_TOO_LARGE);
                    }
                }
            }
        } catch (ServiceException e) {
            throw e;
        } catch (Exception e) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_FORMAT_UNSUPPORTED);
        }
        if (!contentTypes || !workbook || !sheet) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_FORMAT_UNSUPPORTED);
        }
    }
}
