package com.bitledger.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.crypto.digest.DigestUtil;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.mapper.BillAttachmentMapper;
import com.bitledger.mapper.BillMapper;
import com.bitledger.mapper.BillTagMapper;
import com.bitledger.mapper.BackupMapper;
import com.bitledger.mapper.BudgetMapper;
import com.bitledger.mapper.CategoryKeywordMapper;
import com.bitledger.mapper.CategoryMapper;
import com.bitledger.mapper.DashboardCardMapper;
import com.bitledger.mapper.LambdaQueryWrapperX;
import com.bitledger.mapper.RecurringRuleMapper;
import com.bitledger.mapper.TagMapper;
import com.bitledger.mapper.WalletMapper;
import com.bitledger.mapper.WishlistMapper;
import com.bitledger.pojo.Bill;
import com.bitledger.pojo.BillAttachment;
import com.bitledger.pojo.BillTag;
import com.bitledger.pojo.Budget;
import com.bitledger.pojo.Category;
import com.bitledger.pojo.CategoryKeyword;
import com.bitledger.pojo.DashboardCard;
import com.bitledger.pojo.Ledger;
import com.bitledger.pojo.RecurringRule;
import com.bitledger.pojo.Tag;
import com.bitledger.pojo.Wallet;
import com.bitledger.pojo.Wishlist;
import com.bitledger.pojo.vo.BackupFileVO;
import com.bitledger.pojo.vo.BackupImportPreviewVO;
import com.bitledger.pojo.vo.BackupImportResultVO;
import com.bitledger.service.BackupService;
import com.bitledger.service.DashboardService;
import com.bitledger.service.LedgerService;
import com.bitledger.service.LoginUserContext;
import com.bitledger.utils.ServiceException;
import com.bitledger.utils.ServiceExceptionUtil;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * 数据备份/恢复 Service 实现
 * <p>备份格式：
 * <ul>
 *   <li>v1：单 JSON 文件（version=1），保留既有 9 类数据。</li>
 *   <li>v2：ZIP 压缩包（version=2），兼容 v1 JSON 导入。压缩包根为 manifest.json（结构与 v1 顶层一致，
 *       新增 attachments 元数据 + dashboardCards 用户级配置）；附件二进制放安全固定条目
 *       {@code attachments/{序号}-{安全文件名}}，绝不含磁盘路径/绝对路径/反斜杠绕过。</li>
 * </ul>
 * 仅导入到新账本（不做原账本覆盖恢复）。钱包/分类/标签按 ledger+name 自然键去重，
 * 账单按重算 uniqueKey 去重，其余子表按各自唯一键去重或接受重复。
 * <p>v2 附件导入：billIdMap 建立后重建附件，文件路径由服务端重新生成到当前 attachmentRoot，
 * 绝不信任源 filePath；任一异常整事务回滚并清理本轮已写文件；DB 事务提交后文件应存在。
 * Dashboard 卡片为用户级配置（不带 userId 导出），导入时按 cardCode 合并到当前登录用户。
 */
@Service
@Slf4j
public class BackupServiceImpl implements BackupService {

    /**
     * 备份文件格式版本（v1=1 JSON，v2=2 ZIP）
     */
    private static final int BACKUP_VERSION = 1;

    /**
     * v2 ZIP 备份格式版本
     */
    private static final int BACKUP_VERSION_V2 = 2;

    /**
     * 账单类型：退款（type=7，remark 存"退款-原账单[源账单id]"）
     */
    private static final int TYPE_REFUND = 7;

    /**
     * 退款记录 remark 前缀（与 BillServiceImpl 生成格式一致）。
     * <p>二次关联重写仅遍历备份源 Bill，解析 {@code "退款-原账单[旧id]"} 的旧 id，
     * 严禁解析数据库当前 remark（防重写后再导入时读到已被重写为目标 id 的 remark 而误判）。
     */
    private static final String REFUND_REMARK_PREFIX = "退款-原账单[";

    /**
     * 时间格式（指纹生成统一使用）
     */
    private static final DateTimeFormatter BILL_TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    /**
     * v2 manifest 文件名（压缩包根，固定）
     */
    private static final String V2_MANIFEST_NAME = "manifest.json";

    /**
     * v2 附件二进制固定根目录
     */
    private static final String V2_ATTACHMENT_DIR = "attachments/";

    /**
     * v2 附件条目数上限（防 zip bomb 条目爆炸；单账单 9 张的极端放大保护）
     */
    private static final int V2_MAX_ATTACHMENT_ENTRIES = 2000;

    /**
     * v2 单附件大小上限：与上传单附件限制一致，作 v2 导入二次上限（防压缩炸弹）
     */
    private static final long V2_MAX_ATTACHMENT_BYTES = 20L * 1024 * 1024;

    /**
     * v2 总解压大小上限（防 zip bomb）
     */
    private static final long V2_MAX_TOTAL_BYTES = 200L * 1024 * 1024;

    /**
     * v2 压缩包原始大小上限（完整备份必须可恢复的二次防线）。
     * <p>与 Spring multipart {@code max-file-size/max-request-size} 对齐：
     * 建议压缩包上限 220MB、request 略高（230MB）；BackupService 预览/导入对原始压缩包再做 220MB 二次限制，
     * 防绕过。可用环境变量 {@code BITLEDGER_BACKUP_MAX_ARCHIVE_BYTES} 覆盖（默认 220MB）。
     */
    private static final long V2_MAX_ARCHIVE_BYTES_DEFAULT = 220L * 1024 * 1024;

    /**
     * 附件 URL 前缀，与附件存储根目录 storagePath 对应；落盘时去掉该前缀。
     */
    private static final String ATTACHMENT_URL_PREFIX = "/attachment/";

    /**
     * 附件存储路径日期目录格式（yyyyMM，与 {@link BillAttachmentServiceImpl} 一致）
     */
    private static final DateTimeFormatter ATTACHMENT_DATE_FORMAT = DateTimeFormatter.ofPattern("yyyyMM");

    @Resource
    private LedgerService ledgerService;

    @Resource
    private BackupMapper backupMapper;

    @Resource
    private WalletMapper walletMapper;

    @Resource
    private CategoryMapper categoryMapper;

    @Resource
    private BillMapper billMapper;

    @Resource
    private BudgetMapper budgetMapper;

    @Resource
    private TagMapper tagMapper;

    @Resource
    private BillTagMapper billTagMapper;

    @Resource
    private CategoryKeywordMapper categoryKeywordMapper;

    @Resource
    private RecurringRuleMapper recurringRuleMapper;

    @Resource
    private WishlistMapper wishlistMapper;

    @Resource
    private BillAttachmentMapper billAttachmentMapper;

    @Resource
    private DashboardCardMapper dashboardCardMapper;

    @Resource
    private DashboardService dashboardService;

    /**
     * 附件存储根目录（与 {@link BillAttachmentServiceImpl} 同一配置项）
     */
    @Value("${bitledger.file.storage-path}")
    private String storagePath;

    /**
     * v2 压缩包原始大小上限（字节），默认 220MB；可被环境变量 BITLEDGER_BACKUP_MAX_ARCHIVE_BYTES 覆盖
     */
    @Value("${BITLEDGER_BACKUP_MAX_ARCHIVE_BYTES:230686720}")
    private long maxArchiveBytes = V2_MAX_ARCHIVE_BYTES_DEFAULT;

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public byte[] exportBackup(Long ledgerId) {
        // 校验账本归属，取源账本名
        Ledger ledger = ledgerService.validateLedgerOwner(ledgerId);
        Long userId = LoginUserContext.getUserId();

        BackupFileVO vo = new BackupFileVO();
        vo.setVersion(BACKUP_VERSION_V2);
        vo.setExportedAt(LocalDateTime.now().format(BILL_TIME_FORMAT));
        vo.setSourceLedgerName(ledger.getName());

        BackupFileVO.BackupData data = new BackupFileVO.BackupData();
        data.setWallets(prepareList(walletMapper.selectList(new LambdaQueryWrapperX<Wallet>()
                .eq(Wallet::getLedgerId, ledgerId))));
        // 分类仅导出账本私有（ledgerId=源账本），预置分类 ledgerId=0 不导出
        data.setCategories(prepareList(categoryMapper.selectList(new LambdaQueryWrapperX<Category>()
                .eq(Category::getLedgerId, ledgerId))));
        data.setBills(prepareList(billMapper.selectList(new LambdaQueryWrapperX<Bill>()
                .eq(Bill::getLedgerId, ledgerId))));
        data.setBudgets(prepareList(budgetMapper.selectList(new LambdaQueryWrapperX<Budget>()
                .eq(Budget::getLedgerId, ledgerId))));
        data.setTags(prepareList(tagMapper.selectList(new LambdaQueryWrapperX<Tag>()
                .eq(Tag::getLedgerId, ledgerId))));
        data.setBillTags(prepareList(billTagMapper.selectList(new LambdaQueryWrapperX<BillTag>()
                .eq(BillTag::getLedgerId, ledgerId))));
        data.setCategoryKeywords(prepareList(categoryKeywordMapper.selectList(new LambdaQueryWrapperX<CategoryKeyword>()
                .eq(CategoryKeyword::getLedgerId, ledgerId))));
        data.setRecurringRules(prepareList(recurringRuleMapper.selectList(new LambdaQueryWrapperX<RecurringRule>()
                .eq(RecurringRule::getLedgerId, ledgerId))));
        data.setWishlists(prepareList(wishlistMapper.selectList(new LambdaQueryWrapperX<Wishlist>()
                .eq(Wishlist::getLedgerId, ledgerId))));
        vo.setData(data);

        // v2 附加数据：附件（只导当前账本已授权记录 + 账单 deleted=0，文件缺失明确失败）+ 当前用户 Dashboard
        List<BillAttachment> attachments = billAttachmentMapper.selectList(new LambdaQueryWrapperX<BillAttachment>()
                .eq(BillAttachment::getLedgerId, ledgerId));
        List<AttachmentData> attachmentDatas = buildAttachmentDatas(ledgerId, attachments, data.getBills());
        vo.setAttachments(toMetas(attachmentDatas));
        vo.setDashboardCards(buildDashboardMetas(userId));

        log.info("[exportBackup] ledgerId={} 导出 v2 备份完成（附件 {} 个）", ledgerId, attachmentDatas.size());

        // 手动构建 manifest JSON（与 v1 同裁剪逻辑）
        JSONObject manifest = buildManifest(vo);
        return buildV2Zip(manifest, attachmentDatas);
    }

    /**
     * 构建 v2 manifest JSON（顶层结构与 v1 一致，附加 attachments/dashboardCards）
     */
    private JSONObject buildManifest(BackupFileVO vo) {
        JSONObject root = new JSONObject(true);
        root.set("version", vo.getVersion());
        root.set("exportedAt", vo.getExportedAt());
        root.set("sourceLedgerName", vo.getSourceLedgerName());
        JSONObject dataJson = new JSONObject(true);
        dataJson.set("wallets", cleanList(vo.getData().getWallets()));
        dataJson.set("categories", cleanList(vo.getData().getCategories()));
        dataJson.set("bills", cleanList(vo.getData().getBills()));
        dataJson.set("budgets", cleanList(vo.getData().getBudgets()));
        dataJson.set("tags", cleanList(vo.getData().getTags()));
        dataJson.set("billTags", cleanList(vo.getData().getBillTags()));
        dataJson.set("categoryKeywords", cleanList(vo.getData().getCategoryKeywords()));
        dataJson.set("recurringRules", cleanList(vo.getData().getRecurringRules()));
        dataJson.set("wishlists", cleanList(vo.getData().getWishlists()));
        root.set("data", dataJson);
        root.set("attachments", vo.getAttachments() == null ? new ArrayList<>() : vo.getAttachments());
        root.set("dashboardCards", vo.getDashboardCards() == null ? new ArrayList<>() : vo.getDashboardCards());
        return root;
    }

    /**
     * 构建附件数据（元数据 + 二进制）：只导当前账本已授权附件，账单只导 deleted=0；
     * 附件磁盘文件缺失直接抛业务错误（不生成不完整包）。磁盘路径绝不出现在元数据中。
     */
    private List<AttachmentData> buildAttachmentDatas(Long ledgerId, List<BillAttachment> attachments, List<Bill> bills) {
        List<AttachmentData> datas = new ArrayList<>();
        if (attachments == null || attachments.isEmpty()) {
            return datas;
        }
        // 已授权账单 id 集合（selectList 已过滤 deleted=0）
        Set<Long> billIds = new HashSet<>();
        for (Bill b : nullSafe(bills)) {
            billIds.add(b.getId());
        }
        int seq = 0;
        for (BillAttachment a : attachments) {
            if (a.getBillId() == null || !billIds.contains(a.getBillId())) {
                log.warn("[exportBackup] 附件所属账单不在当前账本备份集内，中止导出：attachmentId={} billId={} ledgerId={}",
                        a.getId(), a.getBillId(), ledgerId);
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.BACKUP_ATTACHMENT_FILE_MISSING);
            }
            // 读取实际文件并计算哈希；文件缺失明确失败（不生成不完整包）
            Path absolute = resolveAbsolutePath(a.getFilePath());
            byte[] bytes;
            try {
                bytes = Files.readAllBytes(absolute);
            } catch (IOException e) {
                log.warn("[exportBackup] 附件磁盘文件读取失败，中止导出：attachmentId={} path={}", a.getId(), a.getFilePath(), e);
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.BACKUP_ATTACHMENT_FILE_MISSING);
            }
            BackupFileVO.AttachmentMeta meta = new BackupFileVO.AttachmentMeta();
            meta.setSourceAttachmentId(a.getId());
            meta.setSourceBillId(a.getBillId());
            meta.setFileName(a.getFileName());
            meta.setFileSize((long) bytes.length);
            meta.setSha256(sha256Hex(bytes));
            // 安全固定条目：attachments/{序号}-{安全文件名}，序号保证唯一，文件名清洗
            meta.setArchiveEntry(V2_ATTACHMENT_DIR + (++seq) + "-" + sanitizeEntryFileName(a.getFileName()));
            datas.add(new AttachmentData(meta, bytes));
        }
        return datas;
    }

    /**
     * 附件数据列表 → 元数据列表（用于写入 manifest）
     */
    private List<BackupFileVO.AttachmentMeta> toMetas(List<AttachmentData> datas) {
        List<BackupFileVO.AttachmentMeta> metas = new ArrayList<>(datas.size());
        for (AttachmentData ad : datas) {
            metas.add(ad.getMeta());
        }
        return metas;
    }

    /**
     * 构建 Dashboard 卡片配置元数据（按当前登录用户导出，用户级配置；不带 userId）
     */
    private List<BackupFileVO.DashboardCardMeta> buildDashboardMetas(Long userId) {
        List<BackupFileVO.DashboardCardMeta> metas = new ArrayList<>();
        if (userId == null) {
            return metas;
        }
        List<DashboardCard> cards = dashboardCardMapper.selectList(new LambdaQueryWrapperX<DashboardCard>()
                .eq(DashboardCard::getUserId, userId)
                .eq(DashboardCard::getDeleted, false));
        for (DashboardCard c : nullSafe(cards)) {
            BackupFileVO.DashboardCardMeta meta = new BackupFileVO.DashboardCardMeta();
            meta.setCardCode(c.getCardCode());
            meta.setEnabled(c.getEnabled());
            meta.setSort(c.getSort());
            metas.add(meta);
        }
        return metas;
    }

    /**
     * 组装 v2 ZIP：manifest.json（根）+ 各附件二进制条目。
     * <p>导出的最终 ZIP 若超过压缩包原始大小上限（220MB，可配置），必须明确失败，
     * 不产生不可恢复/不可导入的包。
     */
    private byte[] buildV2Zip(JSONObject manifest, List<AttachmentData> attachmentDatas) {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(bos, StandardCharsets.UTF_8)) {
            // manifest 固定放根
            zos.putNextEntry(new ZipEntry(V2_MANIFEST_NAME));
            zos.write(JSONUtil.toJsonPrettyStr(manifest).getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            for (AttachmentData ad : nullSafe(attachmentDatas)) {
                // 导出的固定条目必然安全（由 sanitizeEntryFileName + 序号构造）；防御性二次校验
                validateArchiveEntry(ad.getMeta().getArchiveEntry(), new HashSet<>());
                zos.putNextEntry(new ZipEntry(ad.getMeta().getArchiveEntry()));
                zos.write(ad.getBytes());
                zos.closeEntry();
            }
        } catch (IOException e) {
            log.error("[exportBackup] v2 ZIP 组装失败", e);
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BACKUP_ARCHIVE_INVALID);
        }
        byte[] zip = bos.toByteArray();
        // 导出上限校验：超限明确失败，避免产生不可导入的包
        if (zip.length > maxArchiveBytes()) {
            log.warn("[exportBackup] 导出 ZIP 超过压缩包大小上限，明确失败：size={} max={}", zip.length, maxArchiveBytes());
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BACKUP_ATTACHMENT_TOO_LARGE);
        }
        return zip;
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public BackupImportPreviewVO previewImport(byte[] fileBytes, String filename, Long targetLedgerId) {
        // 校验账本归属（预览只读匹配）
        ledgerService.validateLedgerOwner(targetLedgerId);
        // 校验文件并解析
        ParsedBackup parsed = validateAndParse(fileBytes, filename);

        BackupImportPreviewVO vo = new BackupImportPreviewVO();
        vo.setVersion(parsed.getBackup().getVersion());
        vo.setSourceLedgerName(parsed.getBackup().getSourceLedgerName());
        BackupFileVO.BackupData data = parsed.getBackup().getData();
        vo.setWallets(size(data == null ? null : data.getWallets()));
        vo.setCategories(size(data == null ? null : data.getCategories()));
        vo.setBills(size(data == null ? null : data.getBills()));
        vo.setBudgets(size(data == null ? null : data.getBudgets()));
        vo.setTags(size(data == null ? null : data.getTags()));
        vo.setBillTags(size(data == null ? null : data.getBillTags()));
        vo.setCategoryKeywords(size(data == null ? null : data.getCategoryKeywords()));
        vo.setRecurringRules(size(data == null ? null : data.getRecurringRules()));
        vo.setWishlists(size(data == null ? null : data.getWishlists()));
        vo.setAttachments(size(parsed.getBackup().getAttachments()));
        vo.setDashboardCards(size(parsed.getBackup().getDashboardCards()));
        return vo;
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public BackupImportResultVO importBackup(byte[] fileBytes, String filename, Long targetLedgerId) {
        // 校验账本归属
        ledgerService.validateLedgerOwner(targetLedgerId);
        // 后端强制"仅导入到新建空账本"：真正写入前校验目标账本私有业务数据为空
        // （全局预置分类 ledgerId=0 与用户级 dashboard 不计入）；任一存在即抛 BACKUP_TARGET_NOT_EMPTY，不得开始落盘/写库
        validateTargetLedgerEmpty(targetLedgerId);
        // 校验文件并解析（v1 原逻辑；v2 校验附件条目存在/大小/hash 与引用，不落盘）
        ParsedBackup parsed = validateAndParse(fileBytes, filename);
        BackupFileVO backup = parsed.getBackup();
        BackupFileVO.BackupData data = backup.getData();
        if (data == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BACKUP_FORMAT_INVALID);
        }

        Long userId = LoginUserContext.getUserId();
        BackupImportResultVO result = new BackupImportResultVO();
        int wallets = 0, walletsSkipped = 0;
        int categories = 0, categoriesSkipped = 0;
        int tags = 0, tagsSkipped = 0;
        int bills = 0, billsSkipped = 0;
        int budgets = 0;
        int billTags = 0;
        int categoryKeywords = 0, categoryKeywordsSkipped = 0;
        int recurringRules = 0;
        int wishlists = 0, wishlistsSkipped = 0;
        int attachments = 0, attachmentsSkipped = 0;
        int dashboardCards = 0;

        // ===== 1. 钱包：按 ledger+name 自然键去重，已有的复用、无则插入（余额直接落备份值） =====
        Map<Long, Long> walletIdMap = new HashMap<>();
        for (Wallet src : nullSafe(data.getWallets())) {
            Wallet existing = walletMapper.selectOne(new LambdaQueryWrapperX<Wallet>()
                    .eq(Wallet::getLedgerId, targetLedgerId)
                    .eq(Wallet::getName, src.getName()));
            if (existing != null) {
                walletIdMap.put(src.getId(), existing.getId());
                walletsSkipped++;
                continue;
            }
            Wallet dest = new Wallet();
            dest.setLedgerId(targetLedgerId);
            dest.setName(src.getName());
            dest.setBalance(src.getBalance());
            dest.setCurrency(src.getCurrency());
            dest.setType(src.getType());
            dest.setGroupType(src.getGroupType());
            dest.setIcon(src.getIcon());
            dest.setStatus(src.getStatus() == null ? 0 : src.getStatus());
            walletMapper.insert(dest);
            walletIdMap.put(src.getId(), dest.getId());
            wallets++;
        }

        // ===== 2. 分类：按 ledger+name 自然键去重；parentId 走重映射；预置分类（ledgerId=0）不与映射 =====
        Map<Long, Long> categoryIdMap = new HashMap<>();
        Map<Long, Category> categoryDestBySrc = new HashMap<>();
        for (Category src : nullSafe(data.getCategories())) {
            if (src.getLedgerId() != null && src.getLedgerId() == 0L) {
                continue;
            }
            Category existing = categoryMapper.selectOne(new LambdaQueryWrapperX<Category>()
                    .eq(Category::getLedgerId, targetLedgerId)
                    .eq(Category::getName, src.getName())
                    .eq(Category::getType, src.getType()));
            if (existing != null) {
                categoryIdMap.put(src.getId(), existing.getId());
                categoriesSkipped++;
                continue;
            }
            Category dest = new Category();
            dest.setLedgerId(targetLedgerId);
            dest.setParentId(0L);
            dest.setName(src.getName());
            dest.setType(src.getType());
            dest.setIcon(src.getIcon());
            dest.setSort(src.getSort() == null ? 0 : src.getSort());
            dest.setStatus(src.getStatus() == null ? 0 : src.getStatus());
            categoryMapper.insert(dest);
            categoryIdMap.put(src.getId(), dest.getId());
            categoryDestBySrc.put(src.getId(), dest);
            categories++;
        }
        for (Category src : nullSafe(data.getCategories())) {
            if (src.getLedgerId() != null && src.getLedgerId() == 0L) {
                continue;
            }
            Category dest = categoryDestBySrc.get(src.getId());
            if (dest == null) {
                continue;
            }
            dest.setParentId(remapParent(src.getParentId(), categoryIdMap));
            categoryMapper.updateById(dest);
        }

        // ===== 3. 标签：按 ledger+name 自然键去重；存在同自然键已逻辑删除历史行时恢复复用 =====
        Map<Long, Long> tagIdMap = new HashMap<>();
        for (Tag src : nullSafe(data.getTags())) {
            Tag existing = tagMapper.selectOne(new LambdaQueryWrapperX<Tag>()
                    .eq(Tag::getLedgerId, targetLedgerId)
                    .eq(Tag::getName, src.getName()));
            if (existing != null) {
                tagIdMap.put(src.getId(), existing.getId());
                tagsSkipped++;
                continue;
            }
            Tag deleted = tagMapper.selectDeletedByLedgerName(targetLedgerId, src.getName());
            if (deleted != null) {
                tagMapper.restoreById(deleted.getId());
                tagIdMap.put(src.getId(), deleted.getId());
                tagsSkipped++;
                continue;
            }
            Tag dest = new Tag();
            dest.setLedgerId(targetLedgerId);
            dest.setName(src.getName());
            tagMapper.insert(dest);
            tagIdMap.put(src.getId(), dest.getId());
            tags++;
        }

        // ===== 4. 账单：钱包/分类/关联钱包必须映射命中（预置分类 ledgerId=0 现存原 id 例外），重算 uniqueKey 去重 =====
        // uniqueKey 必须纳入 targetLedgerId（备份导入私有生成方法），回查走 selectIdByLedgerIdAndUniqueKey（SQL 带 ledger_id guard），
        // 新建/重复/并发 DuplicateKey 分支都不能映射到其他账本。普通 Excel 导入的指纹语义保持不变。
        Map<Long, Long> billIdMap = new HashMap<>();
        for (Bill src : nullSafe(data.getBills())) {
            Long walletId = requireMapped(src.getWalletId(), walletIdMap, "钱包");
            Long fromWalletId = null;
            if (src.getFromWalletId() != null && src.getFromWalletId() != 0L) {
                fromWalletId = requireMapped(src.getFromWalletId(), walletIdMap, "关联钱包");
            }
            Long categoryId = resolveCategoryIdForImport(src.getCategoryId(), categoryIdMap, targetLedgerId);
            String uniqueKey = buildBackupUniqueKey(targetLedgerId, userId, src.getType(), walletId, src.getAmount(), src.getBillTime(), src.getRemark());
            Long existingId = billMapper.selectIdByLedgerIdAndUniqueKey(targetLedgerId, uniqueKey);
            if (existingId != null) {
                billIdMap.put(src.getId(), existingId);
                billsSkipped++;
                continue;
            }
            Bill dest = new Bill();
            dest.setLedgerId(targetLedgerId);
            dest.setWalletId(walletId);
            dest.setFromWalletId(fromWalletId);
            dest.setCategoryId(categoryId);
            dest.setType(src.getType());
            dest.setAmount(src.getAmount());
            dest.setBillTime(src.getBillTime());
            dest.setRemark(src.getRemark());
            dest.setUniqueKey(uniqueKey);
            dest.setRecurringRuleId(null);
            dest.setRecurringPeriod(null);
            try {
                billMapper.insert(dest);
            } catch (DuplicateKeyException e) {
                Long concurrentExistingId = billMapper.selectIdByLedgerIdAndUniqueKey(targetLedgerId, uniqueKey);
                if (concurrentExistingId != null) {
                    billIdMap.put(src.getId(), concurrentExistingId);
                }
                billsSkipped++;
                continue;
            }
            billIdMap.put(src.getId(), dest.getId());
            bills++;
        }

        // ===== 5. 退款记录二次关联重写（type=7） =====
        for (Bill src : nullSafe(data.getBills())) {
            if (src.getType() == null || src.getType() != TYPE_REFUND) {
                continue;
            }
            Long refundBillId = billIdMap.get(src.getId());
            if (refundBillId == null) {
                log.warn("[importBackup] 退款记录自身未建立映射，整个事务回滚：srcRefundBillId={}", src.getId());
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.BACKUP_REFERENCE_MISSING);
            }
            Long sourceId = parseRefundSourceId(src.getRemark());
            if (sourceId == null) {
                log.warn("[importBackup] 退款记录源备注格式非法，整个事务回滚：srcRefundBillId={} remark={}",
                        src.getId(), src.getRemark());
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.BACKUP_FORMAT_INVALID);
            }
            Long newSourceId = billIdMap.get(sourceId);
            if (newSourceId == null) {
                log.warn("[importBackup] 退款记录源账单映射缺失，整个事务回滚：refundBillId={} sourceBillId={}",
                        refundBillId, sourceId);
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.BACKUP_REFERENCE_MISSING);
            }
            String newRemark = REFUND_REMARK_PREFIX + newSourceId + "]";
            billMapper.updateRemarkById(refundBillId, newRemark);
        }

        // ===== 6. 账单标签关联：billId/tagId 双重重映射；同备份内重复关系或映射到已存在关系时去重不因唯一键回滚 =====
        // 命中既有活动关联 → active 跳过；命中已逻辑删除历史关联 → restore 恢复复用（不 insert，避免 uk_bill_tag 冲突）；
        // 均按 targetLedgerId/newBillId/tagId 三重限定查，不跨账本；同备份内重复关系只处理一次。
        Set<String> processedBillTag = new HashSet<>();
        for (BillTag src : nullSafe(data.getBillTags())) {
            Long newBillId = billIdMap.get(src.getBillId());
            if (newBillId == null) {
                continue;
            }
            Long tagId = requireMapped(src.getTagId(), tagIdMap, "标签");
            // 同备份内重复关系去重（即便空账本也防恶意 archive 内部重复：不重复插/恢复）
            if (!processedBillTag.add(targetLedgerId + "|" + newBillId + "|" + tagId)) {
                continue;
            }
            BillTag active = billTagMapper.selectOne(new LambdaQueryWrapperX<BillTag>()
                    .eq(BillTag::getLedgerId, targetLedgerId)
                    .eq(BillTag::getBillId, newBillId)
                    .eq(BillTag::getTagId, tagId));
            if (active != null) {
                // 已存在活动关联（重复导入/历史已建）：跳过不重复插，也不回滚
                continue;
            }
            BillTag deleted = billTagMapper.selectDeletedByLedgerBillTag(targetLedgerId, newBillId, tagId);
            if (deleted != null) {
                billTagMapper.restoreById(deleted.getId());
                billTags++;
                continue;
            }
            BillTag dest = new BillTag();
            dest.setLedgerId(targetLedgerId);
            dest.setBillId(newBillId);
            dest.setTagId(tagId);
            billTagMapper.insert(dest);
            billTags++;
        }

        // ===== 7. 预算：categoryId 重映射 =====
        for (Budget src : nullSafe(data.getBudgets())) {
            Long categoryId;
            if (src.getCategoryId() == null || src.getCategoryId() == 0L) {
                categoryId = 0L;
            } else {
                categoryId = resolveCategoryIdForImport(src.getCategoryId(), categoryIdMap, targetLedgerId);
            }
            Budget deleted = budgetMapper.selectDeletedByLedgerMonthCategory(targetLedgerId, src.getMonth(), categoryId);
            if (deleted != null) {
                Budget restore = new Budget();
                restore.setId(deleted.getId());
                restore.setMonth(src.getMonth());
                restore.setAmount(src.getAmount());
                restore.setCategoryId(categoryId);
                budgetMapper.restoreById(restore);
                budgets++;
                continue;
            }
            Budget dest = new Budget();
            dest.setLedgerId(targetLedgerId);
            dest.setMonth(src.getMonth());
            dest.setAmount(src.getAmount());
            dest.setCategoryId(categoryId);
            budgetMapper.insert(dest);
            budgets++;
        }

        // ===== 8. 分类关键词映射：categoryId 重映射 =====
        for (CategoryKeyword src : nullSafe(data.getCategoryKeywords())) {
            Long categoryId = resolveCategoryIdForImport(src.getCategoryId(), categoryIdMap, targetLedgerId);
            CategoryKeyword deleted = categoryKeywordMapper.selectDeletedByLedgerKeyword(targetLedgerId, src.getKeyword());
            if (deleted != null) {
                categoryKeywordMapper.restoreById(deleted.getId(), categoryId, src.getSort() == null ? 0 : src.getSort());
                categoryKeywordsSkipped++;
                continue;
            }
            CategoryKeyword dest = new CategoryKeyword();
            dest.setLedgerId(targetLedgerId);
            dest.setKeyword(src.getKeyword());
            dest.setCategoryId(categoryId);
            dest.setSort(src.getSort() == null ? 0 : src.getSort());
            try {
                categoryKeywordMapper.insert(dest);
                categoryKeywords++;
            } catch (DuplicateKeyException e) {
                categoryKeywordsSkipped++;
            }
        }

        // ===== 9. 周期记账规则：钱包/分类必须映射命中 =====
        for (RecurringRule src : nullSafe(data.getRecurringRules())) {
            Long walletId = requireMapped(src.getWalletId(), walletIdMap, "钱包");
            Long categoryId = resolveCategoryIdForImport(src.getCategoryId(), categoryIdMap, targetLedgerId);
            RecurringRule dest = new RecurringRule();
            dest.setLedgerId(targetLedgerId);
            dest.setWalletId(walletId);
            dest.setCategoryId(categoryId);
            dest.setType(src.getType());
            dest.setAmount(src.getAmount());
            dest.setPeriodType(src.getPeriodType());
            dest.setDayOfMonth(src.getDayOfMonth());
            dest.setDayOfWeek(src.getDayOfWeek());
            dest.setRemark(src.getRemark());
            dest.setLastGenerateTime(null);
            recurringRuleMapper.insert(dest);
            recurringRules++;
        }

        // ===== 10. 愿望清单 =====
        for (Wishlist src : nullSafe(data.getWishlists())) {
            Wishlist deleted = wishlistMapper.selectDeletedByLedgerName(targetLedgerId, src.getName());
            if (deleted != null) {
                Wishlist restore = new Wishlist();
                restore.setId(deleted.getId());
                restore.setTargetAmount(src.getTargetAmount());
                restore.setSavedAmount(src.getSavedAmount());
                restore.setDeadline(src.getDeadline());
                restore.setStatus(src.getStatus() == null ? 0 : src.getStatus());
                restore.setRemark(src.getRemark());
                wishlistMapper.restoreById(restore);
                wishlistsSkipped++;
                continue;
            }
            Wishlist dest = new Wishlist();
            dest.setLedgerId(targetLedgerId);
            dest.setName(src.getName());
            dest.setTargetAmount(src.getTargetAmount());
            dest.setSavedAmount(src.getSavedAmount());
            dest.setDeadline(src.getDeadline());
            dest.setStatus(src.getStatus() == null ? 0 : src.getStatus());
            dest.setRemark(src.getRemark());
            try {
                wishlistMapper.insert(dest);
                wishlists++;
            } catch (DuplicateKeyException e) {
                wishlistsSkipped++;
            }
        }

        // ===== 11+12. 附件 + Dashboard（仅 v2 ZIP 携带）：billIdMap 建立后重建 =====
        // 附件：目标 bill id 必须映射命中；文件路径由服务端重新生成到当前 attachmentRoot，绝不信任源 filePath；
        // DB 事务提交后文件应存在；提交阶段回滚（afterCompletion 非 COMMITTED）清理本轮已写文件，杜绝孤儿文件。
        // Dashboard：用户级配置按 cardCode 合并到当前登录用户；未知 code 忽略（fail-safe，与现有接口一致），不变成账本级。
        if (parsed.isV2()) {
            // 本轮写入的磁盘文件（绝对路径），用于失败清理（覆盖附件导入 + dashboard 合并两段）
            List<Path> writtenFiles = new ArrayList<>();
            // 写入前注册事务同步：提交阶段若回滚（afterCompletion 非 COMMITTED）清理本轮已写文件，杜绝孤儿文件
            registerAfterCompletionFileCleanup(writtenFiles);
            try {
                if (backup.getAttachments() != null && !backup.getAttachments().isEmpty()) {
                    for (BackupFileVO.AttachmentMeta meta : backup.getAttachments()) {
                        // 目标账单必须已映射（v2 导入后附件挂到重映射后的目标账单）
                        Long newBillId = billIdMap.get(meta.getSourceBillId());
                        if (newBillId == null) {
                            log.warn("[importBackup] 附件源账单未建立映射，整个事务回滚：attachmentId={} sourceBillId={}",
                                    meta.getSourceAttachmentId(), meta.getSourceBillId());
                            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BACKUP_REFERENCE_MISSING);
                        }
                        // 幂等去重：目标账单 + 文件名 + 文件大小 命中既有附件则跳过（重复导入不得重复插）
                        BillAttachment existing = billAttachmentMapper.selectOne(new LambdaQueryWrapperX<BillAttachment>()
                                .eq(BillAttachment::getLedgerId, targetLedgerId)
                                .eq(BillAttachment::getBillId, newBillId)
                                .eq(BillAttachment::getFileName, meta.getFileName())
                                .eq(BillAttachment::getFileSize, meta.getFileSize()));
                        if (existing != null) {
                            attachmentsSkipped++;
                            continue;
                        }
                        // 从压缩包读取附件二进制并校验大小/哈希与清单一致（不落盘读内存）
                        byte[] content = readV2Attachment(parsed, meta);
                        // 服务端重新生成存储路径（/attachment/yyyyMM/{目标ledger}/{uuid}.{ext}），绝不信源路径
                        String relativePath = buildAttachmentRelativePath(targetLedgerId, meta.getFileName());
                        Path absolute = resolveAbsolutePath(relativePath);
                        try {
                            Files.createDirectories(absolute.getParent());
                            Files.write(absolute, content);
                        } catch (IOException e) {
                            log.error("[importBackup] 附件落盘失败，整个事务回滚：billId={}", newBillId, e);
                            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BACKUP_ATTACHMENT_WRITE_FAIL);
                        }
                        writtenFiles.add(absolute);
                        // 落库（DB 事务提交后文件应存在；失败由外层异常清理本轮文件并回滚）
                        BillAttachment dest = new BillAttachment();
                        dest.setLedgerId(targetLedgerId);
                        dest.setBillId(newBillId);
                        dest.setFileName(meta.getFileName());
                        dest.setFilePath(relativePath);
                        dest.setFileSize(meta.getFileSize());
                        billAttachmentMapper.insert(dest);
                        attachments++;
                    }
                }
                if (backup.getDashboardCards() != null && !backup.getDashboardCards().isEmpty()) {
                    List<String> knownCodes = dashboardService.listKnownCardCodes();
                    for (BackupFileVO.DashboardCardMeta meta : backup.getDashboardCards()) {
                        if (meta.getCardCode() == null || meta.getCardCode().isEmpty()) {
                            continue;
                        }
                        if (!knownCodes.contains(meta.getCardCode())) {
                            log.warn("[importBackup] 忽略未知 dashboard 卡片 code={}", meta.getCardCode());
                            continue;
                        }
                        dashboardService.mergeCardConfig(userId, meta.getCardCode(),
                                meta.getEnabled() == null ? 0 : meta.getEnabled(),
                                meta.getSort() == null ? 0 : meta.getSort());
                        dashboardCards++;
                    }
                }
            } catch (RuntimeException e) {
                // 方法体异常即时清理（与事务回滚解耦：文件先删，DB 由事务回滚）
                for (Path p : writtenFiles) {
                    deleteFileQuietly(p);
                }
                throw e;
            }
        }

        result.setWallets(wallets);
        result.setWalletsSkipped(walletsSkipped);
        result.setCategories(categories);
        result.setCategoriesSkipped(categoriesSkipped);
        result.setTags(tags);
        result.setTagsSkipped(tagsSkipped);
        result.setBills(bills);
        result.setBillsSkipped(billsSkipped);
        result.setBudgets(budgets);
        result.setBillTags(billTags);
        result.setCategoryKeywords(categoryKeywords);
        result.setCategoryKeywordsSkipped(categoryKeywordsSkipped);
        result.setRecurringRules(recurringRules);
        result.setWishlists(wishlists);
        result.setWishlistsSkipped(wishlistsSkipped);
        result.setAttachments(attachments);
        result.setAttachmentsSkipped(attachmentsSkipped);
        result.setDashboardCards(dashboardCards);

        log.info("[importBackup] targetLedgerId={} 导入完成：钱包新增{}复用{} 分类新增{}复用{} 标签新增{}复用{} 账单新增{}跳过{} 预算{} 关联{} 关键词{}跳过{} 周期{} 愿望{}跳过{} 附件新增{}跳过{} 卡片{}",
                targetLedgerId, wallets, walletsSkipped, categories, categoriesSkipped, tags, tagsSkipped,
                bills, billsSkipped, budgets, billTags, categoryKeywords, categoryKeywordsSkipped,
                recurringRules, wishlists, wishlistsSkipped, attachments, attachmentsSkipped, dashboardCards);
        return result;
    }

    /**
     * 从 v2 压缩包读取附件二进制并校验：条目必须存在、大小/哈希与清单一致（fail-closed）
     */
    private byte[] readV2Attachment(ParsedBackup parsed, BackupFileVO.AttachmentMeta meta) {
        byte[] content = parsed.readEntry(meta.getArchiveEntry());
        if (content == null) {
            log.warn("[importBackup] 附件条目不存在，整个事务回滚：entry={}", meta.getArchiveEntry());
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BACKUP_ATTACHMENT_CHECK_FAIL);
        }
        // 防压缩炸弹：单附件大小上限（manifest 声明 vs 实际读取双重校验）
        if (meta.getFileSize() == null || meta.getFileSize() < 0
                || meta.getFileSize() > V2_MAX_ATTACHMENT_BYTES || content.length > V2_MAX_ATTACHMENT_BYTES) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BACKUP_ATTACHMENT_TOO_LARGE);
        }
        if (content.length != meta.getFileSize()) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BACKUP_ATTACHMENT_CHECK_FAIL);
        }
        if (!sha256Hex(content).equalsIgnoreCase(meta.getSha256())) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BACKUP_ATTACHMENT_CHECK_FAIL);
        }
        return content;
    }

    /**
     * 校验文件非空、后缀/魔数、解析，返回解析结果（v1 原逻辑；v2 自动识别 ZIP 魔数）
     */
    private ParsedBackup validateAndParse(byte[] fileBytes, String filename) {
        if (fileBytes == null || fileBytes.length == 0) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BACKUP_FORMAT_INVALID);
        }
        String lower = filename == null ? "" : filename.toLowerCase();
        boolean v1Json = lower.endsWith(".json");
        // 自动识别 ZIP 魔数（PK\x03\x04）优先；文件名仅做辅助提示，魔数才是硬判据
        if (isZipMagic(fileBytes)) {
            return parseV2(fileBytes, lower);
        }
        if (!v1Json) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BACKUP_FORMAT_INVALID);
        }
        return parseV1(fileBytes);
    }

    /**
     * 解析 v1 JSON 备份（沿用原逻辑）
     */
    private ParsedBackup parseV1(byte[] fileBytes) {
        BackupFileVO backup;
        try {
            backup = JSONUtil.toBean(new String(fileBytes, StandardCharsets.UTF_8), BackupFileVO.class);
        } catch (Exception e) {
            log.warn("[backup] v1 备份文件解析失败", e);
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BACKUP_FORMAT_INVALID);
        }
        if (backup == null || backup.getVersion() == null || backup.getVersion() != BACKUP_VERSION) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BACKUP_VERSION_UNSUPPORTED);
        }
        return new ParsedBackup(backup, false, null);
    }

    /**
     * 解析 v2 ZIP 备份：解出 manifest.json，校验全部条目安全（防 Zip Slip/绝对路径/反斜杠绕过/重复）
     * 并做解压上限保护（条目数、单附件大小、总解压大小、压缩包原始大小）；附件只读到内存供预览/导入校验，不落盘。
     */
    private ParsedBackup parseV2(byte[] fileBytes, String lower) {
        if (!lower.endsWith(".zip")) {
            // 魔数是 ZIP 但文件名不是 .zip：拒绝，避免误导入
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BACKUP_FORMAT_INVALID);
        }
        // 压缩包原始大小二次上限（防绕过 multipart 限制；与导出上限一致，完整备份必须可恢复）
        if (fileBytes.length > maxArchiveBytes()) {
            log.warn("[backup] v2 压缩包原始大小超限，拒绝：size={} max={}", fileBytes.length, maxArchiveBytes());
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BACKUP_ATTACHMENT_TOO_LARGE);
        }
        Map<String, byte[]> entries = new HashMap<>();
        Set<String> entryNames = new HashSet<>();
        long totalBytes = 0;
        BackupFileVO backup = null;
        int count = 0;
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(fileBytes), StandardCharsets.UTF_8)) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if (entry.isDirectory()) {
                    continue;
                }
                count++;
                if (count > V2_MAX_ATTACHMENT_ENTRIES + 1) {
                    throw ServiceExceptionUtil.exception(ErrorCodeConstants.BACKUP_ARCHIVE_INVALID);
                }
                String name = entry.getName();
                // 安全校验：禁止反斜杠/..、绝对路径、重复条目（规范化名称判重）
                validateArchiveEntry(name, entryNames);
                byte[] content = readEntryFully(zis, entry);
                if (content.length > V2_MAX_ATTACHMENT_BYTES) {
                    throw ServiceExceptionUtil.exception(ErrorCodeConstants.BACKUP_ATTACHMENT_TOO_LARGE);
                }
                totalBytes += content.length;
                if (totalBytes > V2_MAX_TOTAL_BYTES) {
                    throw ServiceExceptionUtil.exception(ErrorCodeConstants.BACKUP_ARCHIVE_INVALID);
                }
                entries.put(name, content);
                if (V2_MANIFEST_NAME.equals(name)) {
                    try {
                        backup = JSONUtil.toBean(new String(content, StandardCharsets.UTF_8), BackupFileVO.class);
                    } catch (Exception e) {
                        log.warn("[backup] v2 manifest 解析失败", e);
                        throw ServiceExceptionUtil.exception(ErrorCodeConstants.BACKUP_FORMAT_INVALID);
                    }
                }
            }
        } catch (ServiceException e) {
            throw e;
        } catch (IOException e) {
            log.warn("[backup] v2 ZIP 解析失败", e);
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BACKUP_FORMAT_INVALID);
        }
        if (backup == null || backup.getVersion() == null || backup.getVersion() != BACKUP_VERSION_V2) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BACKUP_VERSION_UNSUPPORTED);
        }
        // 附件条目必须与 manifest 引用一一对应且无多余/缺失
        validateV2Attachments(backup, entries, entryNames);
        return new ParsedBackup(backup, true, entries);
    }

    /**
     * v2 附件清单校验：manifest 引用的每条 archiveEntry 必须存在且条目数一致（多余条目拒绝），
     * 并校验大小/哈希与清单一致（预览与导入共用，fail-closed；不落盘）
     */
    private void validateV2Attachments(BackupFileVO backup, Map<String, byte[]> entries, Set<String> entryNames) {
        List<BackupFileVO.AttachmentMeta> metas = nullSafe(backup.getAttachments());
        if (metas.size() > V2_MAX_ATTACHMENT_ENTRIES) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BACKUP_ARCHIVE_INVALID);
        }
        // 引用必须存在于压缩包且唯一（重复 archiveEntry 在条目层面已被拦截）
        Set<String> referenced = new HashSet<>();
        for (BackupFileVO.AttachmentMeta meta : metas) {
            if (meta.getArchiveEntry() == null || meta.getArchiveEntry().isEmpty()
                    || !entries.containsKey(meta.getArchiveEntry())) {
                log.warn("[backup] v2 附件条目缺失：entry={}", meta.getArchiveEntry());
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.BACKUP_ATTACHMENT_CHECK_FAIL);
            }
            if (!referenced.add(meta.getArchiveEntry())) {
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.BACKUP_FORMAT_INVALID);
            }
            // 大小与哈希校验（防篡改/防压缩炸弹，预览阶段即 fail-closed）
            byte[] content = entries.get(meta.getArchiveEntry());
            if (meta.getFileSize() == null || meta.getFileSize() < 0
                    || meta.getFileSize() > V2_MAX_ATTACHMENT_BYTES
                    || content.length != meta.getFileSize()) {
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.BACKUP_ATTACHMENT_CHECK_FAIL);
            }
            if (StrUtil.isBlank(meta.getSha256()) || !sha256Hex(content).equalsIgnoreCase(meta.getSha256())) {
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.BACKUP_ATTACHMENT_CHECK_FAIL);
            }
        }
        // 压缩包内的 attachments/** 条目必须全部被 manifest 引用（防多余文件混入）
        for (String name : entryNames) {
            if (name.startsWith(V2_ATTACHMENT_DIR) && !referenced.contains(name)) {
                log.warn("[backup] v2 存在未引用附件条目，拒绝：entry={}", name);
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.BACKUP_FORMAT_INVALID);
            }
        }
    }

    /**
     * 校验压缩包条目名安全（防 Zip Slip/绝对路径/反斜杠绕过），并拦截重复条目（按规范化名称判重）。
     * <p>反斜杠（\）直接拒绝：即使 Windows 解压器把它当分隔符，也不允许作为条目名出现（杜绝 \\ 绕过）。
     */
    private void validateArchiveEntry(String name, Set<String> seen) {
        if (StrUtil.isBlank(name)) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BACKUP_ARCHIVE_INVALID);
        }
        // 反斜杠直接拒绝（防 Windows 路径语义/\\ 绕过）
        if (name.indexOf('\\') >= 0) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BACKUP_ARCHIVE_INVALID);
        }
        // 正斜杠规范化后：禁止绝对路径、.. 段、空段
        String normalized = name;
        if (normalized.startsWith("/") || normalized.startsWith("//")) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BACKUP_ARCHIVE_INVALID);
        }
        String[] parts = normalized.split("/");
        for (String part : parts) {
            if (part.isEmpty() || ".".equals(part) || "..".equals(part)) {
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.BACKUP_ARCHIVE_INVALID);
            }
        }
        // Windows 盘符/UNC 绕过
        if (name.contains(":") || name.startsWith("\\\\")) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BACKUP_ARCHIVE_INVALID);
        }
        // 重复条目（按规范化名称判重，防同一文件大小写/分隔变体双写）
        if (!seen.add(normalized)) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BACKUP_ARCHIVE_INVALID);
        }
    }

    /**
     * 安全读取当前 ZIP 条目全部字节（防御 zip bomb：流式计数）
     */
    private byte[] readEntryFully(InputStream in, ZipEntry entry) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        long total = 0;
        int n;
        while ((n = in.read(buf)) != -1) {
            total += n;
            if (total > V2_MAX_ATTACHMENT_BYTES) {
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.BACKUP_ATTACHMENT_TOO_LARGE);
            }
            bos.write(buf, 0, n);
        }
        return bos.toByteArray();
    }

    /**
     * ZIP 魔数识别（PK\x03\x04；含空 zip 等变体统一按非 ZIP 处理）
     */
    private boolean isZipMagic(byte[] bytes) {
        return bytes.length >= 4
                && bytes[0] == 0x50 && bytes[1] == 0x4B && bytes[2] == 0x03 && bytes[3] == 0x04;
    }

    /**
     * v2 压缩包原始大小上限（字节）。
     * <p>默认 220MB，可被环境变量 BITLEDGER_BACKUP_MAX_ARCHIVE_BYTES 覆盖（注入值非正时回退默认）。
     */
    private long maxArchiveBytes() {
        return maxArchiveBytes > 0 ? maxArchiveBytes : V2_MAX_ARCHIVE_BYTES_DEFAULT;
    }

    /**
     * 导出前清理审计字段，保留 id（文件内引用）与 createTime
     */
    private <T extends com.bitledger.pojo.BaseDO> List<T> prepareList(List<T> list) {
        if (list == null) {
            return list;
        }
        for (T item : list) {
            item.setCreator(null);
            item.setUpdater(null);
            item.setDeleted(false);
        }
        return list;
    }

    /**
     * 导出字段裁剪：BeanUtil.beanToMap 后移除 ledgerId/deleted/creator/updater，保留 id 与 createTime
     */
    private List<Map<String, Object>> cleanList(List<?> list) {
        if (list == null) {
            return null;
        }
        List<Map<String, Object>> result = new ArrayList<>(list.size());
        for (Object item : list) {
            Map<String, Object> map = BeanUtil.beanToMap(item);
            map.remove("ledgerId");
            map.remove("deleted");
            map.remove("creator");
            map.remove("updater");
            result.add(map);
        }
        return result;
    }

    /**
     * 将相对路径（/attachment/xxx）解析为存储根目录内的绝对路径，并校验最终落在根目录内
     */
    private Path resolveAbsolutePath(String relativePath) {
        if (StrUtil.isBlank(relativePath) || !relativePath.startsWith(ATTACHMENT_URL_PREFIX)) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.ATTACHMENT_PATH_INVALID);
        }
        Path root = Path.of(storagePath).toAbsolutePath().normalize();
        Path target = root.resolve(relativePath.substring(ATTACHMENT_URL_PREFIX.length())).normalize();
        if (!target.startsWith(root)) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.ATTACHMENT_PATH_INVALID);
        }
        return target;
    }

    /**
     * 服务端重新生成附件相对存储路径：/attachment/yyyyMM/{目标ledger}/{uuid}.{ext}（与上传一致）
     */
    private String buildAttachmentRelativePath(Long targetLedgerId, String fileName) {
        String ext = extractExt(fileName);
        String datePath = LocalDateTime.now().format(ATTACHMENT_DATE_FORMAT);
        String uuid = UUID.randomUUID().toString().replace("-", "");
        return ATTACHMENT_URL_PREFIX + datePath + "/" + targetLedgerId + "/" + uuid + "." + ext;
    }

    /**
     * 提取安全扩展名（与上传一致），非法一律按 bin 处理（防伪装/注入）
     */
    private String extractExt(String filename) {
        if (StrUtil.isBlank(filename)) {
            return "bin";
        }
        int idx = filename.lastIndexOf('.');
        if (idx < 0 || idx == filename.length() - 1) {
            return "bin";
        }
        String ext = filename.substring(idx + 1).toLowerCase();
        for (String s : Arrays.asList("jpg", "jpeg", "png", "webp")) {
            if (s.equals(ext)) {
                return ext;
            }
        }
        return "bin";
    }

    /**
     * 清洗 zip 条目文件名：仅保留字母数字点横下划线，去掉路径分隔/控制字符，空则回退 bin
     */
    private String sanitizeEntryFileName(String fileName) {
        if (StrUtil.isBlank(fileName)) {
            return "bin";
        }
        // 只取末段（不含任何路径分隔符）
        String base = fileName.replace('\\', '/');
        int slash = base.lastIndexOf('/');
        if (slash >= 0) {
            base = base.substring(slash + 1);
        }
        StringBuilder sb = new StringBuilder();
        for (char c : base.toCharArray()) {
            if (Character.isLetterOrDigit(c) || c == '.' || c == '-' || c == '_') {
                sb.append(c);
            }
        }
        if (sb.length() == 0) {
            return "bin";
        }
        return sb.toString();
    }

    /**
     * 引用必须映射命中
     */
    private Long requireMapped(Long srcId, Map<Long, Long> idMap, String refType) {
        Long mapped = idMap.get(srcId);
        if (mapped == null) {
            log.warn("[importBackup] 引用缺失，整个事务回滚：{} id={}", refType, srcId);
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BACKUP_REFERENCE_MISSING);
        }
        return mapped;
    }

    /**
     * 后端强制"仅导入到新建空账本"（v1/v2 一致）：真正开始落盘/写库前校验目标账本的
     * 私有业务数据是否为空。检查范围：wallet、私有 category、bill、budget、tag、
     * category_keyword、recurring_rule、wishlist、bill_attachment；
     * 全局预置分类（ledgerId=0）与用户级 dashboard 不计入。
     * <p>必须统计<b>物理行</b>（含 deleted=0/1）：走专用 {@link BackupMapper#countLedgerPhysicalData}
     * 原生 SQL 计数，不经过 MP 逻辑删除拦截——目标账本只要存在任何物理数据
     * （哪怕只剩 deleted=1 的历史行）即判非空。
     * 任一存在即抛 {@code BACKUP_TARGET_NOT_EMPTY}，整个导入不开始。
     */
    private void validateTargetLedgerEmpty(Long targetLedgerId) {
        Long physicalCount = backupMapper.countLedgerPhysicalData(targetLedgerId);
        if (physicalCount != null && physicalCount > 0) {
            throw backupTargetNotEmpty();
        }
    }

    private ServiceException backupTargetNotEmpty() {
        return ServiceExceptionUtil.exception(ErrorCodeConstants.BACKUP_TARGET_NOT_EMPTY);
    }

    /**
     * 分类引用解析：私有分类必须映射命中；仅数据库确认 ledger_id=0 且现存的预置分类允许保留原 id
     */
    private Long resolveCategoryIdForImport(Long categoryId, Map<Long, Long> categoryIdMap, Long targetLedgerId) {
        if (categoryId == null || categoryId == 0L) {
            return 0L;
        }
        Long mapped = categoryIdMap.get(categoryId);
        if (mapped != null) {
            return mapped;
        }
        Category preset = categoryMapper.selectById(categoryId);
        if (preset != null && preset.getLedgerId() != null && preset.getLedgerId() == 0L) {
            return categoryId;
        }
        log.warn("[importBackup] 分类引用缺失，整个事务回滚：categoryId={} targetLedgerId={}", categoryId, targetLedgerId);
        throw ServiceExceptionUtil.exception(ErrorCodeConstants.BACKUP_REFERENCE_MISSING);
    }

    /**
     * 父分类重映射：0（一级）保留 0；私有分类查映射；预置分类按现存校验后保留原 id
     */
    private Long remapParent(Long parentId, Map<Long, Long> categoryIdMap) {
        if (parentId == null || parentId == 0L) {
            return 0L;
        }
        Long mapped = categoryIdMap.get(parentId);
        if (mapped != null) {
            return mapped;
        }
        Category preset = categoryMapper.selectById(parentId);
        if (preset != null && preset.getLedgerId() != null && preset.getLedgerId() == 0L) {
            return parentId;
        }
        log.warn("[importBackup] 父分类引用缺失，整个事务回滚：parentId={}", parentId);
        throw ServiceExceptionUtil.exception(ErrorCodeConstants.BACKUP_REFERENCE_MISSING);
    }

    /**
     * 构建备份导入去重指纹：MD5(targetLedgerId | userId | type | 新walletId | amount | billTime | remark)。
     * <p><b>备份导入私有方法</b>：指纹必须纳入 targetLedgerId，与普通 Excel 导入的既有指纹语义解耦，
     * 避免同指纹跨账本映射。回查必须走 {@code selectIdByLedgerIdAndUniqueKey}（SQL 带 ledger_id guard）。
     */
    private String buildBackupUniqueKey(Long targetLedgerId, Long userId, Integer type, Long walletId,
                                        BigDecimal amount, LocalDateTime billTime, String remark) {
        String raw = targetLedgerId
                + "|" + (userId == null ? "0" : userId)
                + "|" + type
                + "|" + walletId
                + "|" + (amount == null ? "0" : amount.toPlainString())
                + "|" + (billTime == null ? "" : billTime.format(BILL_TIME_FORMAT))
                + "|" + (remark == null ? "" : remark.trim());
        return DigestUtil.md5Hex(raw);
    }

    /**
     * 解析退款记录 remark 中的源账单 id：格式必须为"退款-原账单[数字]"，非法返回 null
     */
    private Long parseRefundSourceId(String remark) {
        if (remark == null || !remark.startsWith(REFUND_REMARK_PREFIX)) {
            return null;
        }
        String body = remark.substring(REFUND_REMARK_PREFIX.length());
        int close = body.indexOf(']');
        if (close <= 0 || close != body.length() - 1) {
            return null;
        }
        try {
            return Long.parseLong(body.substring(0, close));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * 注册事务提交后清理：仅当事务非 COMMITTED（回滚/未知）时删除本轮已写文件，确保提交阶段回滚无孤儿文件。
     * <p>必须在写入文件<b>之前</b>调用：回调持有同一 {@code writtenFiles} 列表引用，
     * 后续写入的文件追加进列表后同样受回滚清理覆盖（列表初始为空也必须注册）。
     * <p>无活动事务（防御，REQUIRED 下正常必有）：不注册也不立即删除——
     * 此时无 DB 事务承载"提交后文件应存在"语义，异常由方法体 catch 即时清理；成功则文件保留。
     */
    private void registerAfterCompletionFileCleanup(List<Path> writtenFiles) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    // 提交阶段若回滚（非 COMMITTED）则删除本轮已写文件；COMMITTED 时 DB 已提交，文件必须保留
                    if (status != STATUS_COMMITTED) {
                        for (Path p : writtenFiles) {
                            deleteFileQuietly(p);
                        }
                    }
                }
            });
        }
        // 无活动事务：不注册也不立即删除（成功保留；异常由调用方 catch 清理）
    }

    /**
     * 物理删除磁盘文件，失败仅告警不阻断
     */
    private void deleteFileQuietly(Path absolute) {
        try {
            Files.deleteIfExists(absolute);
        } catch (Exception e) {
            log.warn("[importBackup] 附件磁盘清理失败 path={}", absolute, e);
        }
    }

    /**
     * SHA-256（十六进制小写）
     */
    private String sha256Hex(byte[] bytes) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(bytes);
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

    /**
     * 列表判空取大小；null 返回 0
     */
    private int size(List<?> list) {
        return list == null ? 0 : list.size();
    }

    /**
     * 判空兜底：null 返回空列表
     */
    private <T> List<T> nullSafe(List<T> list) {
        return list == null ? new ArrayList<>() : list;
    }

    /**
     * 附件元数据 + 二进制（导出内部承载；二进制只在本类内存中转，不写临时文件）
     */
    private static class AttachmentData {
        private final BackupFileVO.AttachmentMeta meta;
        private final byte[] bytes;

        AttachmentData(BackupFileVO.AttachmentMeta meta, byte[] bytes) {
            this.meta = meta;
            this.bytes = bytes;
        }

        BackupFileVO.AttachmentMeta getMeta() {
            return meta;
        }

        byte[] getBytes() {
            return bytes;
        }
    }

    /**
     * 已解析备份（v1 JSON / v2 ZIP）的内部承载。
     * <p>v2 的附件二进制只读入内存供校验/导入，不落盘到临时目录。
     */
    private static class ParsedBackup {
        private final BackupFileVO backup;
        private final boolean v2;
        private final Map<String, byte[]> entries;

        ParsedBackup(BackupFileVO backup, boolean v2, Map<String, byte[]> entries) {
            this.backup = backup;
            this.v2 = v2;
            this.entries = entries;
        }

        BackupFileVO getBackup() {
            return backup;
        }

        boolean isV2() {
            return v2;
        }

        byte[] readEntry(String name) {
            return entries == null ? null : entries.get(name);
        }
    }

}
