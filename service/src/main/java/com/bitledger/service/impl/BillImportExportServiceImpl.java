package com.bitledger.service.impl;

import cn.hutool.core.util.StrUtil;
import cn.hutool.crypto.digest.DigestUtil;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.mapper.BillMapper;
import com.bitledger.mapper.CategoryMapper;
import com.bitledger.mapper.LambdaQueryWrapperX;
import com.bitledger.mapper.WalletMapper;
import com.bitledger.pojo.Bill;
import com.bitledger.pojo.Category;
import com.bitledger.pojo.Wallet;
import com.bitledger.pojo.bo.BillExportQueryBO;
import com.bitledger.pojo.enums.WalletTypeEnum;
import com.bitledger.pojo.vo.BillExportVO;
import com.bitledger.pojo.vo.BillImportPreviewVO;
import com.bitledger.pojo.vo.BillImportResultVO;
import com.bitledger.service.BillImportExportService;
import com.bitledger.service.CategoryKeywordService;
import com.bitledger.service.LedgerService;
import com.bitledger.service.LoginUserContext;
import com.bitledger.service.WechatWalletMergeMapping;
import com.bitledger.utils.MoneyUtils;
import com.bitledger.utils.ServiceExceptionUtil;
import cn.idev.excel.EasyExcel;
import cn.idev.excel.ExcelReader;
import cn.idev.excel.context.AnalysisContext;
import cn.idev.excel.enums.CellDataTypeEnum;
import cn.idev.excel.enums.ReadDefaultReturnEnum;
import cn.idev.excel.metadata.data.ReadCellData;
import cn.idev.excel.read.listener.ReadListener;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.Objects;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;

/**
 * 账单 Excel 导入导出 Service 实现
 */
@Service
@Slf4j
public class BillImportExportServiceImpl implements BillImportExportService {

    /**
     * 类型：支出
     */
    private static final int TYPE_EXPENSE = 1;

    /**
     * 类型：收入
     */
    private static final int TYPE_INCOME = 2;

    /**
     * 类型：转账
     */
    private static final int TYPE_TRANSFER = 3;

    /**
     * 类型：借出
     */
    private static final int TYPE_LEND = 4;

    /**
     * 类型：借入
     */
    private static final int TYPE_BORROW = 5;

    /**
     * 类型：还款
     */
    private static final int TYPE_REPAY = 6;

    /**
     * 钱包类型：现金
     */
    private static final int WALLET_TYPE_CASH = 11;

    /**
     * 钱包类型：银行卡
     */
    private static final int WALLET_TYPE_BANK = 14;

    /**
     * 钱包类型：支付宝
     */
    private static final int WALLET_TYPE_ALIPAY = 12;

    /**
     * 钱包类型：微信
     */
    private static final int WALLET_TYPE_WECHAT = 13;

    /**
     * 钱包类型：信用卡
     */
    private static final int WALLET_TYPE_CREDIT_CARD = 21;

    /**
     * 钱包类型：花呗
     */
    private static final int WALLET_TYPE_HUABEI = 22;

    /**
     * Excel 导入文件大小上限（20MB；Controller 先按 MultipartFile.getSize() 拦截，Service validateFile 最前再做二次校验）
     */
    private static final long MAX_IMPORT_FILE_SIZE = 20L * 1024 * 1024;

    /**
     * 钱包类型：白条
     */
    private static final int WALLET_TYPE_BAITIAO = 23;

    /**
     * 时间格式（指纹生成与统一存储使用）
     */
    private static final DateTimeFormatter BILL_TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    @Resource
    private BillMapper billMapper;

    @Resource
    private WalletMapper walletMapper;

    @Resource
    private CategoryMapper categoryMapper;

    @Resource
    private CategoryKeywordService categoryKeywordService;

    @Resource
    private LedgerService ledgerService;

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public BillImportPreviewVO previewImport(byte[] fileBytes, String filename, Long ledgerId) {
        // 校验账本归属（预览也是对该账本的只读匹配）
        ledgerService.validateLedgerOwner(ledgerId);
        // 校验文件非空与格式
        validateFile(fileBytes, filename);
        // 解析文件
        ParseResult parseResult = parseFile(fileBytes, filename);
        if (parseResult.rows.isEmpty()) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.IMPORT_DATA_EMPTY);
        }
        // 只读模式构建预览（不写库、不生成真实 id）
        ImportContext ctx = new ImportContext(true, ledgerId);
        Long userId = LoginUserContext.getUserId();
        Set<String> plannedKeys = new HashSet<>();
        int duplicateRows = 0;
        for (ParsedRow row : parseResult.rows) {
            Wallet wallet = resolveWallet(row, ctx);
            resolveCategory(row, ctx);
            // 仅两个合并对在旧源确实已归档后使用旧 ID + 目标 ID 双指纹；迁移前保持每钱包独立指纹
            List<String> keys = candidateUniqueKeys(userId, row, wallet, ctx);
            if (keys.size() > 1) {
                if (findDuplicateKey(keys, plannedKeys) != null) {
                    duplicateRows++;
                } else {
                    plannedKeys.add(keys.get(0));
                }
            }
        }
        BillImportPreviewVO vo = new BillImportPreviewVO();
        vo.setTotalRows(parseResult.rows.size() + parseResult.errors.size());
        vo.setValidRows(parseResult.rows.size() - duplicateRows);
        vo.setSkipRows(parseResult.errors.size() + duplicateRows);
        vo.setPrivateCategories(ctx.newCategories);
        vo.setPrivateWallets(ctx.newWallets);
        vo.setErrors(parseResult.errors);
        return vo;
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public BillImportResultVO importBills(byte[] fileBytes, String filename, Long ledgerId) {
        // 校验账本归属
        ledgerService.validateLedgerOwner(ledgerId);
        // 校验文件非空与格式
        validateFile(fileBytes, filename);
        // 解析文件
        ParseResult parseResult = parseFile(fileBytes, filename);
        if (parseResult.rows.isEmpty()) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.IMPORT_DATA_EMPTY);
        }
        // 执行模式：可真实创建钱包/分类并插入账单
        ImportContext ctx = new ImportContext(false, ledgerId);
        Long userId = LoginUserContext.getUserId();
        int success = 0;
        int skipped = 0;
        for (ParsedRow row : parseResult.rows) {
            // 解析钱包/分类（可能自动新建）
            Wallet wallet = resolveWallet(row, ctx);
            Category category = resolveCategory(row, ctx);
            if (wallet == null || category == null) {
                continue;
            }
            // 生成去重指纹：仅两个合并对在旧源确实已归档后同时用旧 ID + 目标 ID；
            // 迁移前及迁移前两钱包各自启用时保持原公式/原行为。
            // 同批重复由本事务内已插入行 + 既有 uk_unique_key 约束兜底，不新增框架。
            List<String> keys = candidateUniqueKeys(userId, row, wallet, ctx);
            if (keys.isEmpty() || findDuplicateKey(keys, null) != null) {
                skipped++;
                continue;
            }
            String uniqueKey = keys.get(0);
            // 插入账单
            Bill bill = new Bill();
            bill.setLedgerId(ledgerId);
            bill.setWalletId(wallet.getId());
            bill.setCategoryId(category.getId());
            bill.setType(row.billType);
            bill.setAmount(row.amount);
            bill.setBillTime(row.billTime);
            bill.setRemark(row.remark);
            bill.setUniqueKey(uniqueKey);
            try {
                billMapper.insert(bill);
            } catch (DuplicateKeyException e) {
                // 并发导入同文件时唯一键冲突：按去重跳过，不插入账单、不联动余额
                skipped++;
                continue;
            }
            // 联动更新钱包余额：支出减、收入加
            updateWalletBalance(wallet.getId(), row.billType, row.amount);
            success++;
        }
        log.info("[importBills] ledgerId={} 成功导入 {} 条，跳过去重 {} 条，解析失败 {} 条", ledgerId, success, skipped, parseResult.errors.size());
        BillImportResultVO vo = new BillImportResultVO();
        vo.setSuccess(success);
        vo.setFailed(parseResult.errors.size());
        vo.setSkipped(skipped);
        vo.setNewCategories(ctx.newCategoryCount);
        vo.setNewWallets(ctx.newWalletCount);
        return vo;
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public byte[] exportBills(Long ledgerId, BillExportQueryBO queryBO) {
        // 校验账本归属
        ledgerService.validateLedgerOwner(ledgerId);
        // 查询当前账本全部账单（联表取钱包名、分类名；支持可选时间范围过滤，queryBO 可能为 null）
        LocalDateTime billTimeStart = queryBO == null ? null : queryBO.getBillTimeStart();
        LocalDateTime billTimeEnd = queryBO == null ? null : queryBO.getBillTimeEnd();
        List<BillExportVO> list = billMapper.selectExportList(ledgerId, billTimeStart, billTimeEnd);
        // 填充导出展示用的类型中文文本（type 本身仅用于内部分类，不直接导出）
        for (BillExportVO vo : list) {
            Integer type = vo.getType();
            String typeText;
            if (type != null && type == TYPE_EXPENSE) {
                typeText = "支出";
            } else if (type != null && type == TYPE_INCOME) {
                typeText = "收入";
            } else if (type != null && type == TYPE_TRANSFER) {
                typeText = "转账";
            } else if (type != null && type == TYPE_LEND) {
                typeText = "借出";
            } else if (type != null && type == TYPE_BORROW) {
                typeText = "借入";
            } else if (type != null && type == TYPE_REPAY) {
                typeText = "还款";
            } else {
                typeText = "";
            }
            vo.setTypeText(typeText);
        }
        // 用 fastexcel 生成 .xlsx（走 @ExcelProperty 模板行），字节流输出
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            EasyExcel.write(out, BillExportVO.class).sheet("账单").doWrite(list);
            return out.toByteArray();
        } catch (Exception e) {
            log.error("[exportBills] 导出失败 ledgerId={}", ledgerId, e);
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.IMPORT_PARSE_FAIL);
        }
    }

    /**
     * 校验上传文件大小（最前）、非空且格式为 xls/xlsx
     */
    private void validateFile(byte[] fileBytes, String filename) {
        // 大小校验放最前：超限在解析前拒绝（Controller 已按 getSize 拦截，此处为 byte[] 二次防线）
        if (fileBytes != null && fileBytes.length > MAX_IMPORT_FILE_SIZE) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.IMPORT_FILE_TOO_LARGE);
        }
        if (fileBytes == null || fileBytes.length == 0) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.IMPORT_FILE_EMPTY);
        }
        String lower = filename == null ? "" : filename.toLowerCase();
        if (!lower.endsWith(".xls") && !lower.endsWith(".xlsx")) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.IMPORT_FILE_FORMAT_UNSUPPORTED);
        }
    }

    /**
     * 解析 Excel 文件为账单行列表
     * <p>fastexcel 通用流式读取：按行为单位回调，读入内存后再复用下方手写的表头定位/逐行解析逻辑，
     * 最大限度保持与原 POI 实现的行为一致。
     */
    private ParseResult parseFile(byte[] fileBytes, String filename) {
        List<Map<Integer, ReadCellData<?>>> rows = new ArrayList<>();
        try (InputStream in = new ByteArrayInputStream(fileBytes)) {
            ExcelReader reader = EasyExcel.read(in)
                    // 表头不剥掉，全部按行回调，由下方 findHeaderRow 自行定位表头行
                    .headRowNumber(0)
                    // 取带类型信息的 ReadCellData，以支持数值/日期/文本单元格的原类型判断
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
                    .build();
            reader.readAll();
            reader.finish();
            return parseSheet(rows);
        } catch (Exception e) {
            log.warn("[parseFile] 文件解析失败 filename={}", filename, e);
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.IMPORT_PARSE_FAIL);
        }
    }

    /**
     * 解析工作表行列表：定位表头行，按其列名识别文件格式，逐行读取为内存账单模型
     */
    private ParseResult parseSheet(List<Map<Integer, ReadCellData<?>>> rows) {
        List<ParsedRow> parsedRows = new ArrayList<>();
        List<BillImportPreviewVO.RowErrorVO> errors = new ArrayList<>();
        // 定位表头行：含日期/收支类型/记账 等关键词的行
        int headerRowIndex = findHeaderRow(rows);
        if (headerRowIndex < 0) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.IMPORT_DATA_EMPTY);
        }
        String[] headerCells = toHeaderCells(rows.get(headerRowIndex));
        // 识别文件格式
        boolean isFileA = containsAny(headerCells, "账单日期", "记账日期", "记账时间", "记账类型");
        boolean isFileB = containsAny(headerCells, "收支类型", "二级分类", "类别");
        // 未识别则回退到第一种通用格式（记账日期/时间分离）
        boolean fileA = isFileA || !isFileB;

        // 逐行读取数据
        for (int r = headerRowIndex + 1; r < rows.size(); r++) {
            Map<Integer, ReadCellData<?>> row = rows.get(r);
            if (isEmptyRow(row)) {
                continue;
            }
            try {
                ParsedRow parsed = fileA ? parseFileARow(row, headerCells) : parseFileBRow(row, headerCells);
                if (parsed == null) {
                    continue;
                }
                parsedRows.add(parsed);
            } catch (IllegalArgumentException ex) {
                // 单行解析失败：记录行号+原因，不中断整体导入
                BillImportPreviewVO.RowErrorVO error = new BillImportPreviewVO.RowErrorVO();
                error.setRow(r + 1);
                error.setReason(ex.getMessage());
                errors.add(error);
            }
        }
        return new ParseResult(parsedRows, errors);
    }

    /**
     * 解析文件 A（记账鸭）：序号/记账日期/记账时间/分类/记账类型/金额/流出账户/流入账户/备注/图片
     */
    private ParsedRow parseFileARow(Map<Integer, ReadCellData<?>> row, String[] header) {
        int colDate = findCol(header, "记账日期");
        int colTime = findCol(header, "记账时间");
        int colType = findCol(header, "记账类型");
        int colAmount = findCol(header, "金额");
        int colCategory = findCol(header, "分类", true);
        int colOut = findCol(header, "流出账户");
        int colIn = findCol(header, "流入账户");
        int colRemark = findCol(header, "备注");

        String dateStr = getCellText(row, colDate);
        String timeStr = getCellText(row, colTime);
        LocalDateTime billTime = buildDateTime(dateStr, timeStr);
        String typeStr = getCellText(row, colType);
        Integer type = parseTypeWithTransfer(typeStr);
        BigDecimal amount = parseAmount(row, colAmount);
        if (billTime == null || type == null || amount == null) {
            throw new IllegalArgumentException("关键字段缺失或格式不正确");
        }
        ParsedRow parsed = new ParsedRow();
        parsed.billType = type;
        parsed.amount = amount;
        parsed.billTime = billTime;
        parsed.categoryName = getCellText(row, colCategory);
        parsed.walletName = type == TYPE_EXPENSE
                ? firstNonBlank(getCellText(row, colOut), getCellText(row, colIn))
                : firstNonBlank(getCellText(row, colIn), getCellText(row, colOut));
        parsed.remark = getCellText(row, colRemark);
        if (StrUtil.isBlank(parsed.walletName)) {
            throw new IllegalArgumentException("账户为空");
        }
        return parsed;
    }

    /**
     * 解析文件 B（一木）：日期/收支类型/金额/类别/二级分类/账户/账本/退款...
     */
    private ParsedRow parseFileBRow(Map<Integer, ReadCellData<?>> row, String[] header) {
        int colDate = findCol(header, "日期");
        int colType = findCol(header, "收支类型");
        int colAmount = findCol(header, "金额");
        int colCategory = findCol(header, "类别");
        int colSub = findCol(header, "二级分类");
        int colAccount = findCol(header, "账户");
        int colRemark = findCol(header, "备注");

        LocalDateTime billTime = getCellDateTimeByColumn(row, colDate);
        String typeStr = getCellText(row, colType);
        Integer type = parseTypeIncomeExpense(typeStr);
        BigDecimal amount = parseAmount(row, colAmount);
        if (billTime == null || type == null || amount == null) {
            throw new IllegalArgumentException("关键字段缺失或格式不正确");
        }
        ParsedRow parsed = new ParsedRow();
        parsed.billType = type;
        parsed.amount = amount;
        parsed.billTime = billTime;
        parsed.categoryName = getCellText(row, colCategory);
        parsed.subCategoryName = getCellText(row, colSub);
        parsed.walletName = getCellText(row, colAccount);
        parsed.remark = colRemark >= 0 ? getCellText(row, colRemark) : null;
        return parsed;
    }

    /**
     * 预算模式下仅解析，不落库；执行模式解析并可能新建钱包。返回解析到的钱包
     */
    private Wallet resolveWallet(ParsedRow row, ImportContext ctx) {
        if (StrUtil.isBlank(row.walletName)) {
            return null;
        }
        String name = row.walletName.trim();
        Wallet cached = ctx.walletByIdName.get(name);
        if (cached != null) {
            return cached;
        }
        // 查当前账本同名词包
        Wallet existing = walletMapper.selectOne(new LambdaQueryWrapperX<Wallet>()
                .eq(Wallet::getLedgerId, ctx.ledgerId)
                .eq(Wallet::getName, name));
        if (existing != null) {
            Wallet mapped = resolveMappedWallet(existing, ctx.ledgerId);
            ctx.walletByIdName.put(name, mapped);
            return mapped;
        }
        // 新建钱包
        Wallet wallet = new Wallet();
        wallet.setLedgerId(ctx.ledgerId);
        wallet.setName(name);
        wallet.setBalance(BigDecimal.ZERO);
        wallet.setCurrency("CNY");
        wallet.setType(inferWalletType(name));
        wallet.setGroupType(WalletTypeEnum.getGroupByCode(wallet.getType()));
        wallet.setIcon("");
        wallet.setStatus(0);
        if (!ctx.dryRun) {
            walletMapper.insert(wallet);
        } else {
            wallet.setId(--ctx.syntheticIdBase);
        }
        // 记录新建清单
        BillImportPreviewVO.WalletCreateVO createVO = new BillImportPreviewVO.WalletCreateVO();
        createVO.setName(name);
        ctx.newWallets.add(createVO);
        ctx.newWalletCount++;
        ctx.walletByIdName.put(name, wallet);
        return wallet;
    }

    /**
     * 仅两个合并对的已归档旧钱包归并到固定目标；迁移前旧钱包仍启用时保持原基线；
     * 其它停用钱包也保持原基线（继续按同名钱包写入）。
     */
    private Wallet resolveMappedWallet(Wallet existing, Long ledgerId) {
        if (!WechatWalletMergeMapping.isArchivedSource(ledgerId, existing.getId(), existing.getStatus())) {
            return existing;
        }
        Long targetId = WechatWalletMergeMapping.targetIdForSource(ledgerId, existing.getId());
        Wallet target = targetId == null ? null : walletMapper.selectById(targetId);
        if (target == null || !Objects.equals(target.getLedgerId(), ledgerId)
                || (target.getStatus() != null && target.getStatus() != 0)) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WALLET_ARCHIVED);
        }
        return target;
    }

    /**
     * 既有指纹公式不变；仅两个合并对在旧源确实已归档后额外返回旧/目标另一端指纹。
     * 迁移前两钱包都启用时保持每钱包独立指纹，避免把本已不同的账单误去重。
     * 返回顺序固定：当前解析钱包的指纹在前，对端指纹在后。
     */
    private List<String> candidateUniqueKeys(Long userId, ParsedRow row, Wallet wallet, ImportContext ctx) {
        if (wallet == null) {
            return new ArrayList<>(0);
        }
        List<String> keys = new ArrayList<>(2);
        keys.add(buildUniqueKey(userId, row.billType, wallet.getId(), row.amount, row.billTime, row.remark));
        Long counterpart = WechatWalletMergeMapping.counterpartId(wallet.getLedgerId(), wallet.getId());
        if (counterpart != null && isMergeArchived(wallet.getLedgerId(), ctx)) {
            keys.add(buildUniqueKey(userId, row.billType, counterpart, row.amount, row.billTime, row.remark));
        }
        return keys;
    }

    /**
     * 归档事实：旧源已停用、余额已归零、目标仍启用，且旧钱包只剩迁移保留的自划转引用。
     * 仅凭“停用”不足以证明迁移完成；停用但未合并的旧钱包仍按原每钱包独立指纹。
     * 每个导入/预览上下文按账本缓存，避免逐行查账单。
     */
    private boolean isMergeArchived(Long ledgerId, ImportContext ctx) {
        return ctx.mergeArchivedByLedger.computeIfAbsent(ledgerId, this::isMergeArchivedNow);
    }

    private boolean isMergeArchivedNow(Long ledgerId) {
        Long sourceId = WechatWalletMergeMapping.sourceIdForLedger(ledgerId);
        if (sourceId == null) {
            return false;
        }
        Long targetId = WechatWalletMergeMapping.targetIdForSource(ledgerId, sourceId);
        if (targetId == null) {
            return false;
        }
        Wallet source = walletMapper.selectById(sourceId);
        Wallet target = walletMapper.selectById(targetId);
        if (source == null || target == null
                || !Objects.equals(source.getLedgerId(), ledgerId)
                || !Objects.equals(target.getLedgerId(), ledgerId)) {
            return false;
        }
        if (source.getStatus() == null || source.getStatus() == 0
                || source.getBalance() == null || source.getBalance().signum() != 0
                || target.getStatus() == null || target.getStatus() != 0) {
            return false;
        }
        return billMapper.countReferences(ledgerId, sourceId)
                == billMapper.countTransferSelfPair(ledgerId, sourceId, targetId);
    }

    /**
     * 任一候选指纹已存在（或本预览批次已规划）即视为重复。
     */
    private String findDuplicateKey(List<String> keys, Set<String> plannedKeys) {
        for (String key : keys) {
            if (plannedKeys != null && plannedKeys.contains(key)) {
                return key;
            }
            if (billMapper.selectCountByUniqueKey(key) > 0) {
                return key;
            }
        }
        return null;
    }

    /**
     * 解析并匹配分类；匹配不到时按行类型自动新建（当前账本私有），budget 模式仅记录不落库
     */
    private Category resolveCategory(ParsedRow row, ImportContext ctx) {
        String typeKey = row.billType == TYPE_INCOME ? "收入" : "支出";
        String primaryName = StrUtil.blankToDefault(row.categoryName, "");
        String subName = StrUtil.blankToDefault(row.subCategoryName, "");
        // 正式导入：先按关键词规则匹配（大小写不敏感子串匹配）；命中直接返回，优先级高于文件自带分类、不新建分类
        if (!ctx.dryRun) {
            Category keywordHit = categoryKeywordService.matchByKeyword(ctx.ledgerId, row.remark, row.billType);
            if (keywordHit != null) {
                return keywordHit;
            }
        }
        String cacheKey = typeKey + "|" + primaryName + "|" + subName;
        if (ctx.categoryByKey.containsKey(cacheKey)) {
            return ctx.categoryByKey.get(cacheKey);
        }
        Category result;
        if (StrUtil.isBlank(primaryName)) {
            // 分类为空：归到预设兜底一级分类
            result = findPresetFallback(row.billType, ctx.ledgerId);
        } else {
            result = matchOrCreateCategory(row.billType, primaryName, subName, ctx);
        }
        if (result != null) {
            ctx.categoryByKey.put(cacheKey, result);
        }
        return result;
    }

    /**
     * 匹配已有的预置/私有分类；匹配不到时创建当前账本私有分类
     */
    private Category matchOrCreateCategory(Integer type, String primaryName, String subName, ImportContext ctx) {
        Long ledgerId = ctx.ledgerId;
        // 1. 尝试匹配一级分类名称（预置 + 当前账本私有）
        List<Category> topMatches = listLevelCategories(type, primaryName, 0L, ledgerId);
        if (!topMatches.isEmpty()) {
            Category top = topMatches.get(0);
            // 2. 有二级分类时，尝试在其下匹配二级分类
            if (StrUtil.isNotBlank(subName)) {
                List<Category> sub = listSubCategories(type, subName, top.getId(), ledgerId);
                if (!sub.isEmpty()) {
                    return sub.get(0);
                }
                // 二级无匹配：直接挂到匹配到的一级分类（不额外新建，简化）
                return top;
            }
            return top;
        }
        // 3. 一级未匹配：尝试把二级分类名作为独立分类名匹配
        if (StrUtil.isNotBlank(subName)) {
            List<Category> subAnywhere = listCategoriesByName(type, subName, ledgerId);
            if (!subAnywhere.isEmpty()) {
                return subAnywhere.get(0);
            }
        }
        // 4. 都未匹配：自动创建为当前账本私有分类
        return createPrivateCategory(type, primaryName, subName, ctx);
    }

    /**
     * 创建当前账本私有分类（一级 + 可选二级），并记录到新建清单
     * <p>图标安全继承：只设置 icon，绝不改动 type/父子关系/账单数据。
     */
    private Category createPrivateCategory(Integer type, String primaryName, String subName, ImportContext ctx) {
        // 一级分类 icon 从预置分类精确继承（同 type/name/parent=0，非空候选唯一值，歧义则为空）
        String primaryIcon = findPresetIcon(type, primaryName, 0L);
        Category top = new Category();
        top.setLedgerId(ctx.ledgerId);
        top.setParentId(0L);
        top.setName(primaryName);
        top.setType(type);
        top.setIcon(primaryIcon);
        top.setSort(0);
        top.setStatus(0);
        if (!ctx.dryRun) {
            categoryMapper.insert(top);
        } else {
            top.setId(--ctx.syntheticIdBase);
        }
        recordNewCategory(top, null, ctx);

        if (StrUtil.isBlank(subName)) {
            return top;
        }
        // 二级分类
        Category child = new Category();
        child.setLedgerId(ctx.ledgerId);
        child.setParentId(top.getId());
        child.setName(subName);
        child.setType(type);
        child.setIcon(findPresetSubIcon(type, primaryName, subName));
        child.setSort(0);
        child.setStatus(0);
        if (!ctx.dryRun) {
            categoryMapper.insert(child);
        } else {
            child.setId(--ctx.syntheticIdBase);
        }
        recordNewCategory(child, top.getName(), ctx);
        return child;
    }

    /**
     * 记录新建分类到清单
     */
    private void recordNewCategory(Category category, String parentName, ImportContext ctx) {
        BillImportPreviewVO.CategoryCreateVO vo = new BillImportPreviewVO.CategoryCreateVO();
        vo.setName(category.getName());
        vo.setType(category.getType());
        vo.setParentName(parentName);
        ctx.newCategories.add(vo);
        ctx.newCategoryCount++;
    }

    /**
     * 查找预设兜底一级分类（支出其他支出/收入其他收入）
     */
    private Category findPresetFallback(Integer type, Long ledgerId) {
        String fallbackName = type == TYPE_EXPENSE ? "其他支出" : "其他收入";
        List<Category> list = listLevelCategories(type, fallbackName, 0L, ledgerId);
        return list.isEmpty() ? null : list.get(0);
    }

    /**
     * 查询某类型的一级分类（预置 ledgerId=0 + 当前账本私有）
     */
    private List<Category> listLevelCategories(Integer type, String name, Long parentId, Long ledgerId) {
        return categoryMapper.selectList(new LambdaQueryWrapperX<Category>()
                .in(Category::getLedgerId, Arrays.asList(0L, ledgerId))
                .eq(Category::getParentId, parentId)
                .eq(Category::getName, name)
                .eq(Category::getType, type));
    }

    /**
     * 查询某类型下按名称匹配的全部分类（父分类不限）
     */
    private List<Category> listCategoriesByName(Integer type, String name, Long ledgerId) {
        return categoryMapper.selectList(new LambdaQueryWrapperX<Category>()
                .in(Category::getLedgerId, Arrays.asList(0L, ledgerId))
                .eq(Category::getName, name)
                .eq(Category::getType, type));
    }

    /**
     * 查询某一级分类下的二级分类
     */
    private List<Category> listSubCategories(Integer type, String name, Long parentId, Long ledgerId) {
        return categoryMapper.selectList(new LambdaQueryWrapperX<Category>()
                .in(Category::getLedgerId, Arrays.asList(0L, ledgerId))
                .eq(Category::getParentId, parentId)
                .eq(Category::getName, name)
                .eq(Category::getType, type));
    }

    /**
     * 从预置分类（ledgerId=0）取 icon，用于新建分类安全继承图标。
     * <p>精确层级匹配：同 type/name/parentId；仅当所有非空 icon 候选最终只有一个不同值时返回该值，
     * 候选为 0 个或多个不同 icon 时返回空串（严禁 select first 掩盖歧义）。
     */
    private String findPresetIcon(Integer type, String name, Long parentId) {
        List<Category> presets = categoryMapper.selectList(new LambdaQueryWrapperX<Category>()
                .eq(Category::getLedgerId, 0L)
                .eq(Category::getParentId, parentId)
                .eq(Category::getName, name)
                .eq(Category::getType, type));
        return uniqueNonNullIcon(presets);
    }

    /**
     * 二级分类创建时继承 icon：
     * <ol>
     *   <li>精确层级：汇总所有同 type 预置一级父分类（parentId=0 且名称=primaryName）下、同 type/name 的全部二级候选，
     *       对所有非空 icon 统一去重（多个父分类不得遇首个非空即返回）；</li>
     *   <li>只要存在精确子候选（subCandidates 非空），一律以精确候选为准：
     *       非空 icon 唯一 → 继承；非空 icon 歧义或多个不同值 → 返回空；精确候选存在但全部为空 → 返回空
     *       （绝不跨 type，避免已有精确分类被跨 type 覆盖）；</li>
     *   <li>仅当完全无精确子候选（subCandidates 为空）时，才允许按同名预置记录跨 type 复用，
     *       且仅当所有非空候选最终只有一个不同 icon 值。</li>
     * </ol>
     * 候选为 0 个或多个不同 icon 时返回空串。
     */
    private String findPresetSubIcon(Integer type, String primaryName, String subName) {
        // 1. 精确层级：同 type 的预置一级父分类（可能多个同名）
        List<Category> topPresets = categoryMapper.selectList(new LambdaQueryWrapperX<Category>()
                .eq(Category::getLedgerId, 0L)
                .eq(Category::getParentId, 0L)
                .eq(Category::getName, primaryName)
                .eq(Category::getType, type));
        List<Category> subCandidates = new ArrayList<>();
        for (Category top : topPresets) {
            subCandidates.addAll(categoryMapper.selectList(new LambdaQueryWrapperX<Category>()
                    .eq(Category::getLedgerId, 0L)
                    .eq(Category::getParentId, top.getId())
                    .eq(Category::getName, subName)
                    .eq(Category::getType, type)));
        }
        // 只要存在精确子候选，就以精确层级为准：唯一非空 icon 才继承，歧义/全空均返回空，绝不跨 type
        if (!subCandidates.isEmpty()) {
            return uniqueNonNullIcon(subCandidates);
        }
        // 2. 完全无精确子候选：按同名预置记录跨 type 复用（仅当非空候选唯一）
        List<Category> namePresets = categoryMapper.selectList(new LambdaQueryWrapperX<Category>()
                .eq(Category::getLedgerId, 0L)
                .eq(Category::getName, subName));
        return uniqueNonNullIcon(namePresets);
    }

    /**
     * 候选分类列表中去重非空 icon：仅当恰有 1 个不同 icon 值时返回该值，否则返回空串。
     */
    private String uniqueNonNullIcon(List<Category> candidates) {
        Set<String> icons = new HashSet<>();
        for (Category c : candidates) {
            if (c.getIcon() != null && !c.getIcon().isEmpty()) {
                icons.add(c.getIcon());
            }
        }
        return icons.size() == 1 ? icons.iterator().next() : "";
    }

    /**
     * 联动更新钱包余额：支出减、收入加，使用数据库原子更新（保持原基线；其它停用钱包不受影响）。
     */
    private void updateWalletBalance(Long walletId, Integer type, BigDecimal amount) {
        BigDecimal delta = type == TYPE_EXPENSE ? amount.negate() : amount;
        walletMapper.addBalance(walletId, delta);
    }

    /**
     * 构建去重指纹：MD5(用户id | 类型 | 钱包id | 金额 | 账单时间(秒) | 备注trim)
     */
    private String buildUniqueKey(Long userId, Integer type, Long walletId, BigDecimal amount, LocalDateTime billTime, String remark) {
        String raw = (userId == null ? "0" : userId)
                + "|" + type
                + "|" + walletId
                + "|" + (amount == null ? "0" : amount.toPlainString())
                + "|" + (billTime == null ? "" : billTime.format(BILL_TIME_FORMAT))
                + "|" + (remark == null ? "" : remark.trim());
        return DigestUtil.md5Hex(raw);
    }

    /**
     * 解析类型（含转账/退款，文件 A）
     */
    private Integer parseTypeWithTransfer(String typeStr) {
        if (StrUtil.isBlank(typeStr)) {
            return null;
        }
        if (typeStr.contains("支出") || typeStr.contains("转账")) {
            return TYPE_EXPENSE;
        }
        if (typeStr.contains("收入") || typeStr.contains("退款")) {
            return TYPE_INCOME;
        }
        return null;
    }

    /**
     * 解析类型（仅收入/支出，文件 B）
     */
    private Integer parseTypeIncomeExpense(String typeStr) {
        if (StrUtil.isBlank(typeStr)) {
            return null;
        }
        if (typeStr.contains("支出")) {
            return TYPE_EXPENSE;
        }
        if (typeStr.contains("收入")) {
            return TYPE_INCOME;
        }
        return null;
    }

    /**
     * 解析金额：取绝对值，金额恒正；不足 2 位小数用 MoneyUtils 统一
     */
    private BigDecimal parseAmount(Map<Integer, ReadCellData<?>> row, int col) {
        String s = getCellText(row, col);
        if (StrUtil.isBlank(s)) {
            return null;
        }
        try {
            return MoneyUtils.priceScale(new BigDecimal(s.replace(",", "").trim()).abs());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * 从日期 + 时间两个文本拼成 LocalDateTime（文件 A）
     */
    private LocalDateTime buildDateTime(String dateStr, String timeStr) {
        if (StrUtil.isBlank(dateStr)) {
            return null;
        }
        try {
            LocalDate date = parseLocalDate(dateStr.replace("/", "-").trim());
            LocalTime time = StrUtil.isBlank(timeStr) ? LocalTime.MIN : parseLocalTime(timeStr.trim());
            return LocalDateTime.of(date, time);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 解析日期字符串（兼容多种分隔符）
     */
    private LocalDate parseLocalDate(String s) {
        LocalDate date = tryParseDate(s);
        if (date == null) {
            throw new IllegalArgumentException("日期格式不正确");
        }
        return date;
    }

    /**
     * 解析时间字符串
     */
    private LocalTime parseLocalTime(String s) {
        LocalTime time = tryParseTime(s);
        if (time == null) {
            throw new IllegalArgumentException("时间格式不正确");
        }
        return time;
    }

    private LocalDate tryParseDate(String s) {
        List<DateTimeFormatter> fms = Arrays.asList(
                DateTimeFormatter.ofPattern("yyyy-MM-dd"),
                DateTimeFormatter.ofPattern("yyyy/MM/dd"),
                DateTimeFormatter.ofPattern("yyyyMMdd"));
        for (DateTimeFormatter fm : fms) {
            try {
                return LocalDate.parse(s, fm);
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    private LocalTime tryParseTime(String s) {
        List<DateTimeFormatter> fms = Arrays.asList(
                DateTimeFormatter.ofPattern("HH:mm:ss"),
                DateTimeFormatter.ofPattern("HH:mm"));
        for (DateTimeFormatter fm : fms) {
            try {
                return LocalTime.parse(s, fm);
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    /**
     * 读取某单元格为 LocalDateTime（日期单元格或文本，文件 B）
     */
    private LocalDateTime getCellDateTimeByColumn(Map<Integer, ReadCellData<?>> row, int col) {
        ReadCellData<?> cell = col >= 0 && row != null ? row.get(col) : null;
        if (cell == null) {
            return null;
        }
        // 真实日期数值单元格（DATE）按系统时区转 LocalDateTime，与旧逻辑 TimeZone.getDefault() 一致
        if (cell.getType() == CellDataTypeEnum.DATE) {
            Object data = cell.getData();
            if (data instanceof java.util.Date) {
                return LocalDateTime.ofInstant(((java.util.Date) data).toInstant(), TimeZone.getDefault().toZoneId());
            }
        }
        String s = getCellText(cell);
        if (StrUtil.isBlank(s)) {
            return null;
        }
        try {
            return LocalDateTime.parse(s.replace("/", "-").trim(), DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
        } catch (Exception e) {
            try {
                return LocalDateTime.parse(s.replace("/", "-").trim(), DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
            } catch (Exception ex) {
                return null;
            }
        }
    }

    /**
     * 单元格统一转文本
     */
    private String getCellText(ReadCellData<?> cell) {
        if (cell == null) {
            return "";
        }
        if (cell.getType() == CellDataTypeEnum.NUMBER) {
            // 数值单元格按原始数值文本返回（去掉多余小数 0，等价 DataFormatter 默认）
            BigDecimal num = cell.getNumberValue();
            if (num == null) {
                return "";
            }
            return num.stripTrailingZeros().toPlainString();
        }
        if (cell.getType() == CellDataTypeEnum.DATE) {
            // 日期数值单元格按原始时间字符串返回
            Object data = cell.getData();
            if (data instanceof java.util.Date) {
                LocalDateTime ldt = LocalDateTime.ofInstant(((java.util.Date) data).toInstant(), TimeZone.getDefault().toZoneId());
                return ldt.format(BILL_TIME_FORMAT);
            }
            String sv = cell.getStringValue();
            return sv == null ? "" : sv.trim();
        }
        String s = cell.getStringValue();
        return s == null ? "" : s.trim();
    }

    private String getCellText(Map<Integer, ReadCellData<?>> row, int col) {
        if (col < 0 || row == null) {
            return "";
        }
        return getCellText(row.get(col));
    }

    /**
     * 判断某行是否为空行（所有单元格为空）
     */
    private boolean isEmptyRow(Map<Integer, ReadCellData<?>> row) {
        if (row == null) {
            return true;
        }
        for (Integer c : row.keySet()) {
            if (StrUtil.isNotBlank(getCellText(row.get(c)))) {
                return false;
            }
        }
        return true;
    }

    /**
     * 定位表头行
     */
    private int findHeaderRow(List<Map<Integer, ReadCellData<?>>> rows) {
        int last = Math.min(rows.size() - 1, 20);
        for (int r = 0; r <= last; r++) {
            Map<Integer, ReadCellData<?>> row = rows.get(r);
            if (row == null) {
                continue;
            }
            String[] cells = toHeaderCells(row);
            for (String s : cells) {
                if (StrUtil.containsAny(s, "日期", "收支类型", "记账日期", "记账时间", "类别")) {
                    return r;
                }
            }
        }
        return -1;
    }

    /**
     * 表头行转文本数组
     */
    private String[] toHeaderCells(Map<Integer, ReadCellData<?>> row) {
        if (row == null || row.isEmpty()) {
            return new String[0];
        }
        int last = row.keySet().stream().mapToInt(Integer::intValue).max().orElse(-1) + 1;
        String[] cells = new String[last];
        for (int c = 0; c < last; c++) {
            cells[c] = getCellText(row.get(c));
        }
        return cells;
    }

    /**
     * 判断表头是否包含任一关键词
     */
    private boolean containsAny(String[] cells, String... keys) {
        for (String s : cells) {
            for (String key : keys) {
                if (StrUtil.equals(s, key)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * 在表头中定位列索引（精确或排除包含关系）
     */
    private int findCol(String[] header, String name, boolean excludeLonger) {
        for (int i = 0; i < header.length; i++) {
            if (StrUtil.equals(header[i], name)) {
                // 精确匹配直接命中
                return i;
            }
            if (excludeLonger && header[i] != null && header[i].contains(name)
                    && (header[i].equals("分类") || header[i].equals("类别"))) {
                return i;
            }
        }
        return -1;
    }

    /**
     * 在表头中定位列索引（精确匹配）
     */
    private int findCol(String[] header, String name) {
        return findCol(header, name, false);
    }

    /**
     * 取首个非空字符串，否则返回第二个
     */
    private String firstNonBlank(String a, String b) {
        return StrUtil.isBlank(a) ? b : a;
    }

    /**
     * 从名称关键词推断钱包类型
     */
    private int inferWalletType(String name) {
        if (name.contains("微信")) {
            return WALLET_TYPE_WECHAT;
        }
        if (name.contains("支付宝")) {
            return WALLET_TYPE_ALIPAY;
        }
        if (name.contains("花呗")) {
            return WALLET_TYPE_HUABEI;
        }
        if (name.contains("白条")) {
            return WALLET_TYPE_BAITIAO;
        }
        if (name.contains("信用卡")) {
            return WALLET_TYPE_CREDIT_CARD;
        }
        if (name.contains("银行") || name.contains("卡")) {
            return WALLET_TYPE_BANK;
        }
        if (name.contains("现金")) {
            return WALLET_TYPE_CASH;
        }
        return WALLET_TYPE_CASH;
    }

    /**
     * 解析结果：有效行 + 错误行
     */
    private static class ParseResult {
        private final List<ParsedRow> rows;
        private final List<BillImportPreviewVO.RowErrorVO> errors;

        private ParseResult(List<ParsedRow> rows, List<BillImportPreviewVO.RowErrorVO> errors) {
            this.rows = rows;
            this.errors = errors;
        }
    }

    /**
     * 内存中的账单行模型
     */
    private static class ParsedRow {
        private Integer billType;
        private BigDecimal amount;
        private LocalDateTime billTime;
        private String categoryName;
        private String subCategoryName;
        private String walletName;
        private String remark;
    }

    /**
     * 导入上下文：dryRun 表示预览模式（只解析记录新建清单，不落库）
     */
    private static class ImportContext {
        private final boolean dryRun;
        private final Long ledgerId;
        private long syntheticIdBase = -1000L;
        private final Map<String, Wallet> walletByIdName = new HashMap<>();
        private final Map<Long, Boolean> mergeArchivedByLedger = new HashMap<>();
        private final Map<String, Category> categoryByKey = new HashMap<>();
        private final List<BillImportPreviewVO.WalletCreateVO> newWallets = new ArrayList<>();
        private final List<BillImportPreviewVO.CategoryCreateVO> newCategories = new ArrayList<>();
        private int newWalletCount;
        private int newCategoryCount;

        private ImportContext(boolean dryRun, Long ledgerId) {
            this.dryRun = dryRun;
            this.ledgerId = ledgerId;
        }
    }

}