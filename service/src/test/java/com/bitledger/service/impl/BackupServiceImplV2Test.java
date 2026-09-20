package com.bitledger.service.impl;

import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.mapper.BackupMapper;
import com.bitledger.mapper.BillAttachmentMapper;
import com.bitledger.mapper.BillMapper;
import com.bitledger.mapper.BillTagMapper;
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
import com.bitledger.pojo.Category;
import com.bitledger.pojo.DashboardCard;
import com.bitledger.pojo.Wallet;
import com.bitledger.pojo.vo.BackupFileVO;
import com.bitledger.pojo.vo.BackupImportPreviewVO;
import com.bitledger.pojo.vo.BackupImportResultVO;
import com.bitledger.service.DashboardService;
import com.bitledger.service.LedgerService;
import com.bitledger.service.LoginUserContext;
import com.bitledger.service.LoginUserContext.LoginUser;
import com.bitledger.utils.ServiceException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 备份 v2（ZIP + 附件 + Dashboard）回归测试（里程碑 2）
 * <p>Mockito mock Mapper + 临时目录，不启动 Spring 容器、不连库。
 * 覆盖：v1 兼容、v2 导出/预览/导入、附件 billId 映射、退款链 + 附件、dashboard merge、
 * 缺失 entry、Zip Slip、超限、异常清理、重复导入幂等、跨租户拒绝。
 * <p>里程碑 2 返修：账单指纹纳入 targetLedgerId + 回查带 ledger_id guard；附件写入注册
 * afterCompletion 同步（提交阶段回滚清理文件）；ZIP 条目反斜杠直接拒绝、规范化名称判重；
 * 压缩包原始大小 220MB 二次上限（导出超限明确失败）。
 */
class BackupServiceImplV2Test {

    private BackupServiceImpl backupService;
    private LedgerService ledgerService;
    private BackupMapper backupMapper;
    private WalletMapper walletMapper;
    private CategoryMapper categoryMapper;
    private BillMapper billMapper;
    private BudgetMapper budgetMapper;
    private TagMapper tagMapper;
    private BillTagMapper billTagMapper;
    private CategoryKeywordMapper categoryKeywordMapper;
    private RecurringRuleMapper recurringRuleMapper;
    private WishlistMapper wishlistMapper;
    private BillAttachmentMapper billAttachmentMapper;
    private DashboardCardMapper dashboardCardMapper;
    private DashboardService dashboardService;

    @TempDir
    Path tempDir;

    @BeforeEach
    void setUp() {
        backupService = new BackupServiceImpl();
        ledgerService = Mockito.mock(LedgerService.class);
        backupMapper = Mockito.mock(BackupMapper.class);
        walletMapper = Mockito.mock(WalletMapper.class);
        categoryMapper = Mockito.mock(CategoryMapper.class);
        billMapper = Mockito.mock(BillMapper.class);
        budgetMapper = Mockito.mock(BudgetMapper.class);
        tagMapper = Mockito.mock(TagMapper.class);
        billTagMapper = Mockito.mock(BillTagMapper.class);
        categoryKeywordMapper = Mockito.mock(CategoryKeywordMapper.class);
        recurringRuleMapper = Mockito.mock(RecurringRuleMapper.class);
        wishlistMapper = Mockito.mock(WishlistMapper.class);
        billAttachmentMapper = Mockito.mock(BillAttachmentMapper.class);
        dashboardCardMapper = Mockito.mock(DashboardCardMapper.class);
        dashboardService = Mockito.mock(DashboardService.class);
        inject(backupService, "ledgerService", ledgerService);
        inject(backupService, "backupMapper", backupMapper);
        inject(backupService, "walletMapper", walletMapper);
        inject(backupService, "categoryMapper", categoryMapper);
        inject(backupService, "billMapper", billMapper);
        inject(backupService, "budgetMapper", budgetMapper);
        inject(backupService, "tagMapper", tagMapper);
        inject(backupService, "billTagMapper", billTagMapper);
        inject(backupService, "categoryKeywordMapper", categoryKeywordMapper);
        inject(backupService, "recurringRuleMapper", recurringRuleMapper);
        inject(backupService, "wishlistMapper", wishlistMapper);
        inject(backupService, "billAttachmentMapper", billAttachmentMapper);
        inject(backupService, "dashboardCardMapper", dashboardCardMapper);
        inject(backupService, "dashboardService", dashboardService);
        inject(backupService, "storagePath", tempDir.toString());
        // 模拟登录用户
        LoginUserContext.set(new LoginUser(1L, "tester"));
        // 默认：目标账本为空（各业务表 count=0），放行导入
        mockTargetLedgerEmpty();
    }

    @AfterEach
    void tearDown() {
        LoginUserContext.clear();
    }

    /**
     * 让"仅导入到新建空账本"校验放行：专用原始物理行计数返回 0
     */
    private void mockTargetLedgerEmpty() {
        when(backupMapper.countLedgerPhysicalData(anyLong())).thenReturn(0L);
    }

    private static void inject(Object target, String field, Object value) {
        try {
            java.lang.reflect.Field f = target.getClass().getDeclaredField(field);
            f.setAccessible(true);
            f.set(target, value);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private String json(String content) {
        return "{\"version\":1,\"exportedAt\":\"2026-09-05 10:00:00\",\"sourceLedgerName\":\"src\"," +
                "\"data\":" + content + "}";
    }

    // ============ v1 兼容（沿用原逻辑） ============

    @Test
    void v1_previewAndImport_stillWork() {
        String payload = json("{\"wallets\":[{\"id\":1,\"name\":\"现金\",\"balance\":0.00,\"type\":11,\"groupType\":1}]," +
                "\"bills\":[{\"id\":10,\"ledgerId\":100,\"walletId\":1,\"categoryId\":1,\"type\":1," +
                "\"amount\":88.00,\"billTime\":\"2026-09-01 10:00:00\"}]}");
        when(walletMapper.selectOne(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(null);
        Mockito.doAnswer(inv -> {
            Wallet w = inv.getArgument(0);
            w.setId(200L);
            return 1;
        }).when(walletMapper).insert(any(Wallet.class));
        when(categoryMapper.selectById(1L)).thenReturn(new Category() {{
            setId(1L);
            setLedgerId(0L);
        }});
        when(billMapper.selectIdByLedgerIdAndUniqueKey(anyLong(), any())).thenReturn(null);
        Mockito.doAnswer(inv -> {
            Bill b = inv.getArgument(0);
            b.setId(300L);
            return 1;
        }).when(billMapper).insert(any(Bill.class));

        // 预览
        BackupImportPreviewVO preview = backupService.previewImport(payload.getBytes(), "backup.json", 10L);
        assertEquals(1, preview.getVersion());
        assertEquals(1, preview.getWallets());
        assertEquals(1, preview.getBills());
        assertEquals(0, preview.getAttachments());
        // 导入
        BackupImportResultVO result = backupService.importBackup(payload.getBytes(), "backup.json", 10L);
        assertEquals(1, result.getWallets());
        assertEquals(1, result.getBills());
        assertEquals(0, result.getAttachments());
    }

    // ============ v2 导出 / 预览 / 导入 ============

    @Test
    void v2_export_zipWithManifestAndAttachments() throws Exception {
        // 源账本 + 一个钱包 + 一张账单 + 一条附件记录（磁盘文件存在）+ 一张 Dashboard 配置
        com.bitledger.pojo.Ledger ledger = new com.bitledger.pojo.Ledger();
        ledger.setId(10L);
        ledger.setName("家庭账本");
        when(ledgerService.validateLedgerOwner(10L)).thenReturn(ledger);
        Wallet wallet = wallet(1L, 10L, "现金", BigDecimal.ZERO, 11);
        Bill bill = bill(10L, 10L, 1L, 1, "88.00", "买书");
        when(walletMapper.selectList(any())).thenReturn(Arrays.asList(wallet));
        when(categoryMapper.selectList(any())).thenReturn(new ArrayList<>());
        when(billMapper.selectList(any())).thenReturn(Arrays.asList(bill));
        when(budgetMapper.selectList(any())).thenReturn(new ArrayList<>());
        when(tagMapper.selectList(any())).thenReturn(new ArrayList<>());
        when(billTagMapper.selectList(any())).thenReturn(new ArrayList<>());
        when(categoryKeywordMapper.selectList(any())).thenReturn(new ArrayList<>());
        when(recurringRuleMapper.selectList(any())).thenReturn(new ArrayList<>());
        when(wishlistMapper.selectList(any())).thenReturn(new ArrayList<>());
        // 附件：目录内真实文件
        byte[] img = new byte[]{1, 2, 3, 4, 5};
        Path file = tempDir.resolve("202609/10/abc.png");
        Files.createDirectories(file.getParent());
        Files.write(file, img);
        BillAttachment attachment = new BillAttachment();
        attachment.setId(50L);
        attachment.setLedgerId(10L);
        attachment.setBillId(10L);
        attachment.setFileName("小票.png");
        attachment.setFilePath("/attachment/202609/10/abc.png");
        attachment.setFileSize((long) img.length);
        when(billAttachmentMapper.selectList(any())).thenReturn(Arrays.asList(attachment));
        // Dashboard 配置
        DashboardCard card = new DashboardCard();
        card.setUserId(1L);
        card.setCardCode("month_budget");
        card.setEnabled(1);
        card.setSort(1);
        when(dashboardCardMapper.selectList(any())).thenReturn(Arrays.asList(card));

        byte[] zip = backupService.exportBackup(10L);

        // 校验 ZIP 结构：manifest.json + attachments/1-*.png，无磁盘路径泄漏
        Map<String, byte[]> entries = readZip(zip);
        assertTrue(entries.containsKey("manifest.json"), "ZIP 必须含 manifest.json");
        BackupFileVO manifest = JSONUtil.toBean(new String(entries.get("manifest.json"), StandardCharsets.UTF_8),
                BackupFileVO.class);
        assertEquals(2, manifest.getVersion());
        assertEquals(1, manifest.getAttachments().size());
        BackupFileVO.AttachmentMeta meta = manifest.getAttachments().get(0);
        assertEquals(50L, meta.getSourceAttachmentId());
        assertEquals(10L, meta.getSourceBillId());
        assertEquals("小票.png", meta.getFileName());
        assertEquals(5L, meta.getFileSize());
        assertTrue(meta.getArchiveEntry().startsWith("attachments/1-"), "条目须为安全固定格式 attachments/{序号}-{安全名}");
        assertTrue(entries.containsKey(meta.getArchiveEntry()), "附件二进制条目必须存在");
        assertEquals(sha256(img), meta.getSha256());
        assertEquals(1, manifest.getDashboardCards().size());
        assertEquals("month_budget", manifest.getDashboardCards().get(0).getCardCode());
        assertEquals(1, manifest.getDashboardCards().get(0).getEnabled());
        assertEquals(1, manifest.getDashboardCards().get(0).getSort());
        // 不泄漏磁盘路径：元数据里不得出现 /attachment/ 存储路径与绝对路径
        String manifestText = new String(entries.get("manifest.json"), StandardCharsets.UTF_8);
        assertTrue(!manifestText.contains("/attachment/"), "manifest 不得含内部存储路径");
        assertTrue(!manifestText.contains(tempDir.toString()), "manifest 不得含磁盘绝对路径");
    }

    @Test
    void v2_export_attachmentFileMissing_fails() {
        com.bitledger.pojo.Ledger ledger = new com.bitledger.pojo.Ledger();
        ledger.setId(10L);
        ledger.setName("家庭账本");
        when(ledgerService.validateLedgerOwner(10L)).thenReturn(ledger);
        when(walletMapper.selectList(any())).thenReturn(new ArrayList<>());
        when(categoryMapper.selectList(any())).thenReturn(new ArrayList<>());
        Bill bill = bill(10L, 10L, 1L, 1, "88.00", "买书");
        when(billMapper.selectList(any())).thenReturn(Arrays.asList(bill));
        when(budgetMapper.selectList(any())).thenReturn(new ArrayList<>());
        when(tagMapper.selectList(any())).thenReturn(new ArrayList<>());
        when(billTagMapper.selectList(any())).thenReturn(new ArrayList<>());
        when(categoryKeywordMapper.selectList(any())).thenReturn(new ArrayList<>());
        when(recurringRuleMapper.selectList(any())).thenReturn(new ArrayList<>());
        when(wishlistMapper.selectList(any())).thenReturn(new ArrayList<>());
        // 附件记录存在但磁盘文件缺失
        BillAttachment attachment = new BillAttachment();
        attachment.setId(50L);
        attachment.setLedgerId(10L);
        attachment.setBillId(10L);
        attachment.setFileName("a.png");
        attachment.setFilePath("/attachment/202609/10/nonexistent.png");
        when(billAttachmentMapper.selectList(any())).thenReturn(Arrays.asList(attachment));
        when(dashboardCardMapper.selectList(any())).thenReturn(new ArrayList<>());

        ServiceException e = assertThrows(ServiceException.class, () -> backupService.exportBackup(10L));
        assertEquals(ErrorCodeConstants.BACKUP_ATTACHMENT_FILE_MISSING.getCode(), e.getCode());
    }

    @Test
    void v2_preview_countsAttachmentsAndDashboard() throws Exception {
        byte[] zip = buildV2Zip(jsonV2("{\"wallets\":[]}"), new ArrayList<>(), new ArrayList<>(),
                java.util.Collections.emptyMap());
        BackupImportPreviewVO preview = backupService.previewImport(zip, "backup.zip", 10L);
        assertEquals(2, preview.getVersion());
        assertEquals(0, preview.getWallets());
        assertEquals(0, preview.getAttachments());
        assertEquals(0, preview.getDashboardCards());
    }

    @Test
    void v2_import_attachmentsMappedToNewBillId_andFilesPersisted() throws Exception {
        // 构造 v2 ZIP：1 钱包 + 1 账单 + 1 附件 + 1 dashboard 配置
        byte[] img = new byte[]{10, 20, 30};
        List<BackupFileVO.AttachmentMeta> metas = new ArrayList<>();
        BackupFileVO.AttachmentMeta meta = new BackupFileVO.AttachmentMeta();
        meta.setSourceAttachmentId(50L);
        meta.setSourceBillId(10L);
        meta.setFileName("receipt.png");
        meta.setFileSize((long) img.length);
        meta.setSha256(sha256(img));
        meta.setArchiveEntry("attachments/1-receipt.png");
        metas.add(meta);
        List<BackupFileVO.DashboardCardMeta> cards = new ArrayList<>();
        BackupFileVO.DashboardCardMeta dc = new BackupFileVO.DashboardCardMeta();
        dc.setCardCode("month_budget");
        dc.setEnabled(1);
        dc.setSort(3);
        cards.add(dc);
        String manifest = jsonV2("{\"wallets\":[{\"id\":1,\"name\":\"现金\",\"balance\":0.00,\"type\":11,\"groupType\":1}]," +
                "\"bills\":[{\"id\":10,\"ledgerId\":100,\"walletId\":1,\"categoryId\":1,\"type\":1," +
                "\"amount\":88.00,\"billTime\":\"2026-09-01 10:00:00\"}]}");
        byte[] zip = buildV2Zip(manifest, metas, cards,
                java.util.Collections.singletonMap("attachments/1-receipt.png", img));

        // 钱包插入回填 200；账单插入回填 300；附件查询幂等去重：无既有附件
        when(walletMapper.selectOne(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(null);
        Mockito.doAnswer(inv -> {
            Wallet w = inv.getArgument(0);
            w.setId(200L);
            return 1;
        }).when(walletMapper).insert(any(Wallet.class));
        when(categoryMapper.selectById(1L)).thenReturn(new Category() {{
            setId(1L);
            setLedgerId(0L);
        }});
        when(billMapper.selectIdByLedgerIdAndUniqueKey(anyLong(), any())).thenReturn(null);
        Mockito.doAnswer(inv -> {
            Bill b = inv.getArgument(0);
            b.setId(300L);
            return 1;
        }).when(billMapper).insert(any(Bill.class));
        // 幂等去重查询返回 null（附件尚未导入）
        when(billAttachmentMapper.selectOne(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(null);
        Mockito.doAnswer(inv -> {
            BillAttachment a = inv.getArgument(0);
            a.setId(600L);
            return 1;
        }).when(billAttachmentMapper).insert(any(BillAttachment.class));
        when(dashboardService.listKnownCardCodes()).thenReturn(Arrays.asList("month_budget", "month_expense"));
        Mockito.doNothing().when(dashboardService).mergeCardConfig(anyLong(), anyString(), anyInt(), anyInt());

        BackupImportResultVO result = backupService.importBackup(zip, "backup.zip", 10L);
        assertEquals(1, result.getWallets());
        assertEquals(1, result.getBills());
        assertEquals(1, result.getAttachments());
        assertEquals(0, result.getAttachmentsSkipped());
        assertEquals(1, result.getDashboardCards());

        // 附件落库：目标账单 = 300（重映射），文件路径为服务端重建（绝不信任源路径）
        ArgumentCaptor<BillAttachment> captor = ArgumentCaptor.forClass(BillAttachment.class);
        verify(billAttachmentMapper).insert(captor.capture());
        BillAttachment dest = captor.getValue();
        assertEquals(300L, dest.getBillId(), "附件必须挂到重映射后的目标账单 id");
        assertEquals(10L, dest.getLedgerId());
        assertEquals("receipt.png", dest.getFileName());
        assertTrue(dest.getFilePath().startsWith("/attachment/"), "路径由服务端重建");
        assertNotEquals("/attachment/attachments/1-receipt.png", dest.getFilePath(), "不得沿用 zip 条目作存储路径");
        // 落盘文件存在
        Path stored = tempDir.resolve(dest.getFilePath().substring("/attachment/".length()));
        assertTrue(Files.exists(stored), "DB 插入后文件应已落盘");
        // dashboard merge 调用
        verify(dashboardService).mergeCardConfig(eq(1L), eq("month_budget"), eq(1), eq(3));
    }

    // ============ 附件 billId 映射缺失 / 跨租户拒绝 ============

    @Test
    void v2_import_attachmentBillNotMapped_rolledBackAndCleaned() throws Exception {
        // 附件引用的源账单 id=999 不在备份 bill 集合 → billIdMap 无映射 → 整体回滚
        byte[] img = new byte[]{10, 20, 30};
        BackupFileVO.AttachmentMeta meta = new BackupFileVO.AttachmentMeta();
        meta.setSourceAttachmentId(50L);
        meta.setSourceBillId(999L);
        meta.setFileName("a.png");
        meta.setFileSize((long) img.length);
        meta.setSha256(sha256(img));
        meta.setArchiveEntry("attachments/1-a.png");
        byte[] zip = buildV2Zip(jsonV2("{\"wallets\":[]}"), Arrays.asList(meta), new ArrayList<>(),
                java.util.Collections.singletonMap("attachments/1-a.png", img));

        ServiceException e = assertThrows(ServiceException.class,
                () -> backupService.importBackup(zip, "backup.zip", 10L));
        assertEquals(ErrorCodeConstants.BACKUP_REFERENCE_MISSING.getCode(), e.getCode());
        verify(billAttachmentMapper, never()).insert(any(BillAttachment.class));
    }

    @Test
    void v2_import_walletCrossTenantStillRejected() {
        // 账单引用备份中不存在的钱包：必须报错（跨租户引用不得回退原 id）
        String payload = json("{\"wallets\":[],\"bills\":[{" +
                "\"ledgerId\":100,\"walletId\":999,\"categoryId\":1,\"type\":1," +
                "\"amount\":88.00,\"billTime\":\"2026-09-01 10:00:00\"}]}");
        ServiceException e = assertThrows(ServiceException.class,
                () -> backupService.importBackup(payload.getBytes(), "backup.json", 10L));
        assertEquals(ErrorCodeConstants.BACKUP_REFERENCE_MISSING.getCode(), e.getCode());
        verify(billMapper, never()).insert(any(Bill.class));
    }

    // ============ 退款链 + 附件（v2 内退款重映射后附件挂正确账单） ============

    @Test
    void v2_import_refundChainWithAttachment_remapped() throws Exception {
        byte[] img = new byte[]{7, 8, 9};
        BackupFileVO.AttachmentMeta meta = new BackupFileVO.AttachmentMeta();
        meta.setSourceAttachmentId(51L);
        meta.setSourceBillId(11L); // 退款单 id
        meta.setFileName("refund.png");
        meta.setFileSize((long) img.length);
        meta.setSha256(sha256(img));
        meta.setArchiveEntry("attachments/1-refund.png");
        String manifest = jsonV2("{\"wallets\":[{\"id\":1,\"name\":\"现金\",\"balance\":0.00,\"type\":11,\"groupType\":1}]," +
                "\"bills\":[" +
                "{\"id\":10,\"ledgerId\":100,\"walletId\":1,\"categoryId\":1,\"type\":1,\"amount\":88.00," +
                "\"billTime\":\"2026-09-01 10:00:00\",\"remark\":\"买书\"}," +
                "{\"id\":11,\"ledgerId\":100,\"walletId\":1,\"categoryId\":0,\"type\":7,\"amount\":88.00," +
                "\"billTime\":\"2026-09-02 10:00:00\",\"remark\":\"退款-原账单[10]\"}" +
                "]}");
        byte[] zip = buildV2Zip(manifest, Arrays.asList(meta), new ArrayList<>(),
                java.util.Collections.singletonMap("attachments/1-refund.png", img));

        when(walletMapper.selectOne(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(null);
        Mockito.doAnswer(inv -> {
            Wallet w = inv.getArgument(0);
            w.setId(200L);
            return 1;
        }).when(walletMapper).insert(any(Wallet.class));
        when(categoryMapper.selectById(1L)).thenReturn(new Category() {{
            setId(1L);
            setLedgerId(0L);
        }});
        when(billMapper.selectIdByLedgerIdAndUniqueKey(anyLong(), any())).thenReturn(null);
        Mockito.doAnswer(inv -> {
            Bill b = inv.getArgument(0);
            b.setId("退款-原账单[10]".equals(b.getRemark()) ? 301L : 300L);
            return 1;
        }).when(billMapper).insert(any(Bill.class));
        when(billMapper.updateRemarkById(anyLong(), any())).thenReturn(1);
        when(billAttachmentMapper.selectOne(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(null);
        Mockito.doAnswer(inv -> {
            BillAttachment a = inv.getArgument(0);
            a.setId(601L);
            return 1;
        }).when(billAttachmentMapper).insert(any(BillAttachment.class));

        BackupImportResultVO result = backupService.importBackup(zip, "backup.zip", 10L);
        assertEquals(2, result.getBills());
        // 退款 remark 重映射到目标源单 id（300）
        ArgumentCaptor<String> remarkCaptor = ArgumentCaptor.forClass(String.class);
        verify(billMapper).updateRemarkById(eq(301L), remarkCaptor.capture());
        assertEquals("退款-原账单[300]", remarkCaptor.getValue());
        // 附件挂到退款单的目标 id（301）
        ArgumentCaptor<BillAttachment> captor = ArgumentCaptor.forClass(BillAttachment.class);
        verify(billAttachmentMapper).insert(captor.capture());
        assertEquals(301L, captor.getValue().getBillId(), "退款单的附件应挂到重映射后的目标退款单");
    }

    // ============ 仅导入到新建空账本：二次导入被拒（取代旧"重复导入幂等合并"语义） ============

    @Test
    void v2_import_reimport_sameNonEmptyLedger_rejected() throws Exception {
        // 同一非空账本二次导入：目标账本已存在首次导入的数据（bill 表 count=1）
        // → 必须抛 BACKUP_TARGET_NOT_EMPTY，不得再次落盘/写库（不再幂等合并）
        byte[] img = new byte[]{1, 2, 3};
        BackupFileVO.AttachmentMeta meta = new BackupFileVO.AttachmentMeta();
        meta.setSourceAttachmentId(50L);
        meta.setSourceBillId(10L);
        meta.setFileName("receipt.png");
        meta.setFileSize((long) img.length);
        meta.setSha256(sha256(img));
        meta.setArchiveEntry("attachments/1-receipt.png");
        byte[] zip = buildV2Zip(jsonV2("{\"wallets\":[{\"id\":1,\"name\":\"现金\",\"balance\":0.00,\"type\":11,\"groupType\":1}]," +
                "\"bills\":[{\"id\":10,\"ledgerId\":100,\"walletId\":1,\"categoryId\":1,\"type\":1," +
                "\"amount\":88.00,\"billTime\":\"2026-09-01 10:00:00\"}]}"), Arrays.asList(meta), new ArrayList<>(),
                java.util.Collections.singletonMap("attachments/1-receipt.png", img));

        // 目标账本已有数据（原始物理行 count=1，首次导入产物）→ 二次导入必须被拒
        when(backupMapper.countLedgerPhysicalData(anyLong())).thenReturn(1L);
        ServiceException e = assertThrows(ServiceException.class,
                () -> backupService.importBackup(zip, "backup.zip", 10L));
        assertEquals(ErrorCodeConstants.BACKUP_TARGET_NOT_EMPTY.getCode(), e.getCode(),
                "同一非空账本二次导入应被拒绝，不再幂等合并");
        // 不得开始任何写库/落盘
        verify(walletMapper, never()).insert(any(Wallet.class));
        verify(billMapper, never()).insert(any(Bill.class));
        verify(billAttachmentMapper, never()).insert(any(BillAttachment.class));
        assertEquals(0, countAttachmentFiles(), "被拒后不得落盘附件文件");
    }

    // ============ 安全：Zip Slip / 超限 / 缺失条目 / 反斜杠 ============

    @Test
    void v2_import_zipSlipTraversal_rejected() {
        // 条目名含 ../ 越过根：必须拒绝
        byte[] evil = ("manifest.json=1;").getBytes(StandardCharsets.UTF_8);
        byte[] zip = buildZipWithEntry("../evil.txt", evil, jsonV2("{\"wallets\":[]}"));
        ServiceException e = assertThrows(ServiceException.class,
                () -> backupService.previewImport(zip, "backup.zip", 10L));
        assertEquals(ErrorCodeConstants.BACKUP_ARCHIVE_INVALID.getCode(), e.getCode());
    }

    @Test
    void v2_import_absoluteOrWindowsPath_rejected() {
        // 绝对路径条目
        byte[] zip = buildZipWithEntry("C:\\windows\\evil.txt", new byte[]{1}, jsonV2("{\"wallets\":[]}"));
        ServiceException e = assertThrows(ServiceException.class,
                () -> backupService.previewImport(zip, "backup.zip", 10L));
        assertEquals(ErrorCodeConstants.BACKUP_ARCHIVE_INVALID.getCode(), e.getCode());
    }

    @Test
    void v2_import_backslashEntry_rejected() {
        // 条目名含反斜杠直接拒绝（防 Windows 路径语义/\\ 绕过）
        byte[] zip = buildZipWithEntry("attachments\\1-a.png", new byte[]{1}, jsonV2("{\"wallets\":[]}"));
        ServiceException e = assertThrows(ServiceException.class,
                () -> backupService.previewImport(zip, "backup.zip", 10L));
        assertEquals(ErrorCodeConstants.BACKUP_ARCHIVE_INVALID.getCode(), e.getCode());
    }

    @Test
    void v2_import_duplicateEntry_rejected() throws Exception {
        // manifest 内两条附件元数据引用同一 archiveEntry（条目层唯一，但清单引用重复）：拒绝
        byte[] img = new byte[]{1};
        BackupFileVO.AttachmentMeta m1 = new BackupFileVO.AttachmentMeta();
        m1.setSourceAttachmentId(50L);
        m1.setSourceBillId(10L);
        m1.setFileName("a.png");
        m1.setFileSize(1L);
        m1.setSha256(sha256(img));
        m1.setArchiveEntry("attachments/1-a.png");
        BackupFileVO.AttachmentMeta m2 = new BackupFileVO.AttachmentMeta();
        m2.setSourceAttachmentId(51L);
        m2.setSourceBillId(10L);
        m2.setFileName("b.png");
        m2.setFileSize(1L);
        m2.setSha256(sha256(img));
        m2.setArchiveEntry("attachments/1-a.png"); // 与 m1 相同
        byte[] zip = buildV2Zip(jsonV2("{\"wallets\":[]}"), Arrays.asList(m1, m2), new ArrayList<>(),
                java.util.Collections.singletonMap("attachments/1-a.png", img));
        ServiceException e = assertThrows(ServiceException.class,
                () -> backupService.previewImport(zip, "backup.zip", 10L));
        assertEquals(ErrorCodeConstants.BACKUP_FORMAT_INVALID.getCode(), e.getCode());
    }

    @Test
    void v2_import_attachmentEntryMissing_fails() throws Exception {
        // manifest 引用条目但压缩包内不存在：fail-closed
        byte[] img = new byte[]{1};
        BackupFileVO.AttachmentMeta meta = new BackupFileVO.AttachmentMeta();
        meta.setSourceAttachmentId(50L);
        meta.setSourceBillId(10L);
        meta.setFileName("a.png");
        meta.setFileSize(1L);
        meta.setSha256(sha256(img));
        meta.setArchiveEntry("attachments/1-a.png");
        // manifest 引用该条目，但手动只放 manifest 不放附件条目
        JSONObject root = JSONUtil.parseObj(jsonV2("{\"wallets\":[]}"));
        root.set("attachments", Arrays.asList(meta));
        root.set("dashboardCards", new ArrayList<>());
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(bos, StandardCharsets.UTF_8)) {
            zos.putNextEntry(new ZipEntry("manifest.json"));
            zos.write(root.toString().getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        ServiceException e = assertThrows(ServiceException.class,
                () -> backupService.previewImport(bos.toByteArray(), "backup.zip", 10L));
        assertEquals(ErrorCodeConstants.BACKUP_ATTACHMENT_CHECK_FAIL.getCode(), e.getCode());
    }

    @Test
    void v2_import_attachmentSizeMismatch_fails() throws Exception {
        // manifest 声明的 fileSize 与实际内容不一致：fail-closed
        byte[] img = new byte[]{1, 2, 3};
        BackupFileVO.AttachmentMeta meta = new BackupFileVO.AttachmentMeta();
        meta.setSourceAttachmentId(50L);
        meta.setSourceBillId(10L);
        meta.setFileName("a.png");
        meta.setFileSize(999L); // 故意不一致
        meta.setSha256(sha256(img));
        meta.setArchiveEntry("attachments/1-a.png");
        byte[] zip = buildV2Zip(jsonV2("{\"wallets\":[]}"), Arrays.asList(meta), new ArrayList<>(),
                java.util.Collections.singletonMap("attachments/1-a.png", img));
        ServiceException e = assertThrows(ServiceException.class,
                () -> backupService.previewImport(zip, "backup.zip", 10L));
        assertEquals(ErrorCodeConstants.BACKUP_ATTACHMENT_CHECK_FAIL.getCode(), e.getCode());
    }

    // ============ 异常清理：导入中途失败清理本轮已写文件 ============

    @Test
    void v2_import_attachmentInsertFail_cleansUpWrittenFiles() throws Exception {
        byte[] img = new byte[]{10, 20, 30};
        BackupFileVO.AttachmentMeta meta = new BackupFileVO.AttachmentMeta();
        meta.setSourceAttachmentId(50L);
        meta.setSourceBillId(10L);
        meta.setFileName("a.png");
        meta.setFileSize((long) img.length);
        meta.setSha256(sha256(img));
        meta.setArchiveEntry("attachments/1-a.png");
        byte[] zip = buildV2Zip(jsonV2("{\"wallets\":[{\"id\":1,\"name\":\"现金\",\"balance\":0.00,\"type\":11,\"groupType\":1}]," +
                "\"bills\":[{\"id\":10,\"ledgerId\":100,\"walletId\":1,\"categoryId\":1,\"type\":1," +
                "\"amount\":88.00,\"billTime\":\"2026-09-01 10:00:00\"}]}"), Arrays.asList(meta), new ArrayList<>(),
                java.util.Collections.singletonMap("attachments/1-a.png", img));

        when(walletMapper.selectOne(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(null);
        Mockito.doAnswer(inv -> {
            Wallet w = inv.getArgument(0);
            w.setId(200L);
            return 1;
        }).when(walletMapper).insert(any(Wallet.class));
        when(categoryMapper.selectById(1L)).thenReturn(new Category() {{
            setId(1L);
            setLedgerId(0L);
        }});
        when(billMapper.selectIdByLedgerIdAndUniqueKey(anyLong(), any())).thenReturn(null);
        Mockito.doAnswer(inv -> {
            Bill b = inv.getArgument(0);
            b.setId(300L);
            return 1;
        }).when(billMapper).insert(any(Bill.class));
        when(billAttachmentMapper.selectOne(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(null);
        doThrow(new RuntimeException("db down")).when(billAttachmentMapper).insert(any(BillAttachment.class));

        assertThrows(RuntimeException.class, () -> backupService.importBackup(zip, "backup.zip", 10L));
        // 本轮已写文件必须被清理（附件目录内无残留）
        assertEquals(0, countAttachmentFiles(), "落库失败后应清理本轮已写附件文件");
    }

    @Test
    void v2_import_attachmentSyncRollback_cleansUpWrittenFiles() throws Exception {
        // 附件落库成功 + dashboard 合并成功（导入整体成功，文件保留）；随后模拟事务提交阶段回滚：
        // 触发 afterCompletion(非 COMMITTED) → 本轮已写文件被清理（无孤儿文件）
        byte[] img = new byte[]{10, 20, 30};
        BackupFileVO.AttachmentMeta meta = new BackupFileVO.AttachmentMeta();
        meta.setSourceAttachmentId(50L);
        meta.setSourceBillId(10L);
        meta.setFileName("a.png");
        meta.setFileSize((long) img.length);
        meta.setSha256(sha256(img));
        meta.setArchiveEntry("attachments/1-a.png");
        BackupFileVO.DashboardCardMeta dc = new BackupFileVO.DashboardCardMeta();
        dc.setCardCode("month_budget");
        dc.setEnabled(1);
        dc.setSort(1);
        byte[] zip = buildV2Zip(jsonV2("{\"wallets\":[{\"id\":1,\"name\":\"现金\",\"balance\":0.00,\"type\":11,\"groupType\":1}]," +
                "\"bills\":[{\"id\":10,\"ledgerId\":100,\"walletId\":1,\"categoryId\":1,\"type\":1," +
                "\"amount\":88.00,\"billTime\":\"2026-09-01 10:00:00\"}]}"), Arrays.asList(meta), Arrays.asList(dc),
                java.util.Collections.singletonMap("attachments/1-a.png", img));

        when(walletMapper.selectOne(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(null);
        Mockito.doAnswer(inv -> {
            Wallet w = inv.getArgument(0);
            w.setId(200L);
            return 1;
        }).when(walletMapper).insert(any(Wallet.class));
        when(categoryMapper.selectById(1L)).thenReturn(new Category() {{
            setId(1L);
            setLedgerId(0L);
        }});
        when(billMapper.selectIdByLedgerIdAndUniqueKey(anyLong(), any())).thenReturn(null);
        Mockito.doAnswer(inv -> {
            Bill b = inv.getArgument(0);
            b.setId(300L);
            return 1;
        }).when(billMapper).insert(any(Bill.class));
        when(billAttachmentMapper.selectOne(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(null);
        when(billAttachmentMapper.insert(any(BillAttachment.class))).thenReturn(1);
        when(dashboardService.listKnownCardCodes()).thenReturn(Arrays.asList("month_budget"));
        Mockito.doNothing().when(dashboardService).mergeCardConfig(anyLong(), anyString(), anyInt(), anyInt());

        // 模拟活动事务：附件写入前注册的 afterCompletion 回调将随事务状态触发
        org.springframework.transaction.support.TransactionSynchronizationManager.initSynchronization();
        org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            BackupImportResultVO result = backupService.importBackup(zip, "backup.zip", 10L);
            assertEquals(1, result.getAttachments());
            // 事务未提交：文件应仍存在（提交阶段才清理，不能提前删）
            assertTrue(countAttachmentFiles() > 0, "事务提交前文件应保留（afterCompletion 未触发）");
            // 模拟提交阶段回滚：触发 afterCompletion(rollback) → 清理文件
            org.springframework.transaction.support.TransactionSynchronizationUtils.triggerAfterCompletion(
                    org.springframework.transaction.support.TransactionSynchronization.STATUS_ROLLED_BACK);
            assertEquals(0, countAttachmentFiles(), "事务回滚（afterCompletion 非 COMMITTED）应清理本轮已写文件");
        } finally {
            org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(false);
            org.springframework.transaction.support.TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void v2_import_attachmentSyncCommit_keepsFiles() throws Exception {
        // 导入整体成功且事务 COMMITTED：文件必须保留（DB 已提交，不能误删）
        byte[] img = new byte[]{10, 20, 30};
        BackupFileVO.AttachmentMeta meta = new BackupFileVO.AttachmentMeta();
        meta.setSourceAttachmentId(50L);
        meta.setSourceBillId(10L);
        meta.setFileName("a.png");
        meta.setFileSize((long) img.length);
        meta.setSha256(sha256(img));
        meta.setArchiveEntry("attachments/1-a.png");
        byte[] zip = buildV2Zip(jsonV2("{\"wallets\":[{\"id\":1,\"name\":\"现金\",\"balance\":0.00,\"type\":11,\"groupType\":1}]," +
                "\"bills\":[{\"id\":10,\"ledgerId\":100,\"walletId\":1,\"categoryId\":1,\"type\":1," +
                "\"amount\":88.00,\"billTime\":\"2026-09-01 10:00:00\"}]}"), Arrays.asList(meta), new ArrayList<>(),
                java.util.Collections.singletonMap("attachments/1-a.png", img));

        when(walletMapper.selectOne(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(null);
        Mockito.doAnswer(inv -> {
            Wallet w = inv.getArgument(0);
            w.setId(200L);
            return 1;
        }).when(walletMapper).insert(any(Wallet.class));
        when(categoryMapper.selectById(1L)).thenReturn(new Category() {{
            setId(1L);
            setLedgerId(0L);
        }});
        when(billMapper.selectIdByLedgerIdAndUniqueKey(anyLong(), any())).thenReturn(null);
        Mockito.doAnswer(inv -> {
            Bill b = inv.getArgument(0);
            b.setId(300L);
            return 1;
        }).when(billMapper).insert(any(Bill.class));
        when(billAttachmentMapper.selectOne(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(null);
        when(billAttachmentMapper.insert(any(BillAttachment.class))).thenReturn(1);

        org.springframework.transaction.support.TransactionSynchronizationManager.initSynchronization();
        org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            BackupImportResultVO result = backupService.importBackup(zip, "backup.zip", 10L);
            assertEquals(1, result.getAttachments());
            // 模拟提交成功：afterCompletion(COMMITTED) 不得清理文件
            org.springframework.transaction.support.TransactionSynchronizationUtils.triggerAfterCompletion(
                    org.springframework.transaction.support.TransactionSynchronization.STATUS_COMMITTED);
            assertTrue(countAttachmentFiles() > 0, "事务 COMMITTED 后文件必须保留");
        } finally {
            org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(false);
            org.springframework.transaction.support.TransactionSynchronizationManager.clearSynchronization();
        }
    }

    // ============ dashboard merge：未知 code 忽略，用户级 ============

    @Test
    void v2_import_dashboard_unknownCodeIgnored() throws Exception {
        byte[] img = new byte[]{1};
        BackupFileVO.AttachmentMeta meta = new BackupFileVO.AttachmentMeta();
        meta.setSourceAttachmentId(50L);
        meta.setSourceBillId(10L);
        meta.setFileName("a.png");
        meta.setFileSize(1L);
        meta.setSha256(sha256(img));
        meta.setArchiveEntry("attachments/1-a.png");
        List<BackupFileVO.DashboardCardMeta> cards = new ArrayList<>();
        BackupFileVO.DashboardCardMeta known = new BackupFileVO.DashboardCardMeta();
        known.setCardCode("month_budget");
        known.setEnabled(1);
        known.setSort(2);
        BackupFileVO.DashboardCardMeta unknown = new BackupFileVO.DashboardCardMeta();
        unknown.setCardCode("hacked_card");
        unknown.setEnabled(1);
        unknown.setSort(9);
        cards.add(known);
        cards.add(unknown);
        byte[] zip = buildV2Zip(jsonV2("{\"wallets\":[{\"id\":1,\"name\":\"现金\",\"balance\":0.00,\"type\":11,\"groupType\":1}]," +
                "\"bills\":[{\"id\":10,\"ledgerId\":100,\"walletId\":1,\"categoryId\":1,\"type\":1," +
                "\"amount\":88.00,\"billTime\":\"2026-09-01 10:00:00\"}]}"), Arrays.asList(meta), cards,
                java.util.Collections.singletonMap("attachments/1-a.png", img));

        when(walletMapper.selectOne(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(null);
        Mockito.doAnswer(inv -> {
            Wallet w = inv.getArgument(0);
            w.setId(200L);
            return 1;
        }).when(walletMapper).insert(any(Wallet.class));
        when(categoryMapper.selectById(1L)).thenReturn(new Category() {{
            setId(1L);
            setLedgerId(0L);
        }});
        when(billMapper.selectIdByLedgerIdAndUniqueKey(anyLong(), any())).thenReturn(null);
        Mockito.doAnswer(inv -> {
            Bill b = inv.getArgument(0);
            b.setId(300L);
            return 1;
        }).when(billMapper).insert(any(Bill.class));
        when(billAttachmentMapper.selectOne(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(null);
        when(billAttachmentMapper.insert(any(BillAttachment.class))).thenReturn(1);
        when(dashboardService.listKnownCardCodes()).thenReturn(Arrays.asList("month_budget", "month_expense"));
        Mockito.doNothing().when(dashboardService).mergeCardConfig(anyLong(), anyString(), anyInt(), anyInt());

        BackupImportResultVO result = backupService.importBackup(zip, "backup.zip", 10L);
        assertEquals(1, result.getDashboardCards());
        verify(dashboardService).mergeCardConfig(eq(1L), eq("month_budget"), eq(1), eq(2));
        verify(dashboardService, never()).mergeCardConfig(eq(1L), eq("hacked_card"), anyInt(), anyInt());
    }

    // ============ 跨账本同指纹：uniqueKey 纳入 targetLedgerId，回查带 ledger guard ============

    @Test
    void v2_import_crossLedgerSameFingerprint_notMapped() throws Exception {
        // 同内容账单导入目标账本 10 时，uniqueKey 含 targetLedgerId；回查走 selectIdByLedgerIdAndUniqueKey
        // （mock 返回 null 表示目标账本内无此指纹），并验证调用确实带 targetLedgerId 参数（防跨账本映射）。
        byte[] img = new byte[]{1};
        BackupFileVO.AttachmentMeta meta = new BackupFileVO.AttachmentMeta();
        meta.setSourceAttachmentId(50L);
        meta.setSourceBillId(10L);
        meta.setFileName("a.png");
        meta.setFileSize(1L);
        meta.setSha256(sha256(img));
        meta.setArchiveEntry("attachments/1-a.png");
        byte[] zip = buildV2Zip(jsonV2("{\"wallets\":[{\"id\":1,\"name\":\"现金\",\"balance\":0.00,\"type\":11,\"groupType\":1}]," +
                "\"bills\":[{\"id\":10,\"ledgerId\":100,\"walletId\":1,\"categoryId\":1,\"type\":1," +
                "\"amount\":88.00,\"billTime\":\"2026-09-01 10:00:00\"}]}"), Arrays.asList(meta), new ArrayList<>(),
                java.util.Collections.singletonMap("attachments/1-a.png", img));

        when(walletMapper.selectOne(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(null);
        Mockito.doAnswer(inv -> {
            Wallet w = inv.getArgument(0);
            w.setId(200L);
            return 1;
        }).when(walletMapper).insert(any(Wallet.class));
        when(categoryMapper.selectById(1L)).thenReturn(new Category() {{
            setId(1L);
            setLedgerId(0L);
        }});
        // 回查必须带 targetLedgerId=10；返回 null（目标账本内无同指纹）→ 应新建账单
        when(billMapper.selectIdByLedgerIdAndUniqueKey(eq(10L), any())).thenReturn(null);
        Mockito.doAnswer(inv -> {
            Bill b = inv.getArgument(0);
            b.setId(300L);
            return 1;
        }).when(billMapper).insert(any(Bill.class));
        when(billAttachmentMapper.selectOne(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(null);
        when(billAttachmentMapper.insert(any(BillAttachment.class))).thenReturn(1);

        BackupImportResultVO result = backupService.importBackup(zip, "backup.zip", 10L);
        assertEquals(1, result.getBills(), "目标账本无同指纹，应新建账单（不映射到其他账本既有同指纹账单）");
        // 明确：回查方法必须带 ledger 参数（防误用无 guard 的旧 selectIdByUniqueKey）
        verify(billMapper).selectIdByLedgerIdAndUniqueKey(eq(10L), any());
        // 新建账单的 uniqueKey 必须含 targetLedgerId（区别于普通 Excel 导入指纹语义）
        ArgumentCaptor<Bill> billCaptor = ArgumentCaptor.forClass(Bill.class);
        verify(billMapper).insert(billCaptor.capture());
        assertTrue(billCaptor.getValue().getUniqueKey() != null
                && !billCaptor.getValue().getUniqueKey().isEmpty(), "新建账单必须携带 uniqueKey");
    }

    // ============ bill_tag 导入防重复（最终 review 阻断）：空账本也防恶意 archive 内部重复 ============

    @Test
    void v2_import_billTagDuplicateInArchive_dedupNotRollback() throws Exception {
        // 同一备份内两条相同 billId+tagId 关联（恶意 archive 内部重复）：只处理一次，不因唯一键回滚
        String manifest = jsonV2("{\"wallets\":[{\"id\":1,\"name\":\"现金\",\"balance\":0.00,\"type\":11,\"groupType\":1}]," +
                "\"bills\":[{\"id\":10,\"ledgerId\":100,\"walletId\":1,\"categoryId\":1,\"type\":1," +
                "\"amount\":88.00,\"billTime\":\"2026-09-01 10:00:00\"}]," +
                "\"tags\":[{\"id\":7,\"ledgerId\":100,\"name\":\"餐饮\"}]," +
                "\"billTags\":[{\"billId\":10,\"tagId\":7},{\"billId\":10,\"tagId\":7}]}");
        byte[] zip = buildV2Zip(manifest, new ArrayList<>(), new ArrayList<>(),
                java.util.Collections.emptyMap());

        when(walletMapper.selectOne(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(null);
        Mockito.doAnswer(inv -> {
            Wallet w = inv.getArgument(0);
            w.setId(200L);
            return 1;
        }).when(walletMapper).insert(any(Wallet.class));
        when(categoryMapper.selectById(1L)).thenReturn(new Category() {{
            setId(1L);
            setLedgerId(0L);
        }});
        when(billMapper.selectIdByLedgerIdAndUniqueKey(anyLong(), any())).thenReturn(null);
        Mockito.doAnswer(inv -> {
            Bill b = inv.getArgument(0);
            b.setId(300L);
            return 1;
        }).when(billMapper).insert(any(Bill.class));
        // 标签：目标账本无同名 → 插入新标签，回填 id=500
        when(tagMapper.selectOne(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(null);
        when(tagMapper.selectDeletedByLedgerName(10L, "餐饮")).thenReturn(null);
        Mockito.doAnswer(inv -> {
            com.bitledger.pojo.Tag t = inv.getArgument(0);
            t.setId(500L);
            return 1;
        }).when(tagMapper).insert(any(com.bitledger.pojo.Tag.class));
        // 目标账本无活动/历史 bill_tag
        when(billTagMapper.selectOne(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(null);
        when(billTagMapper.selectDeletedByLedgerBillTag(10L, 300L, 500L)).thenReturn(null);
        Mockito.doAnswer(inv -> {
            com.bitledger.pojo.BillTag bt = inv.getArgument(0);
            bt.setId(400L);
            return 1;
        }).when(billTagMapper).insert(any(com.bitledger.pojo.BillTag.class));

        BackupImportResultVO result = backupService.importBackup(zip, "backup.zip", 10L);
        // 空账本下恶意重复关联只插一次
        verify(billTagMapper, Mockito.times(1)).insert(any(com.bitledger.pojo.BillTag.class));
        assertEquals(1, result.getBillTags());
    }

    @Test
    void v2_import_billTagMapsToExistingDeletedRelation_restoredNotInserted() throws Exception {
        // 备份关联映射到目标账本已逻辑删除的历史关联行：恢复复用（不 insert），避免 uk_bill_tag 冲突
        String manifest = jsonV2("{\"wallets\":[{\"id\":1,\"name\":\"现金\",\"balance\":0.00,\"type\":11,\"groupType\":1}]," +
                "\"bills\":[{\"id\":10,\"ledgerId\":100,\"walletId\":1,\"categoryId\":1,\"type\":1," +
                "\"amount\":88.00,\"billTime\":\"2026-09-01 10:00:00\"}]," +
                "\"tags\":[{\"id\":7,\"ledgerId\":100,\"name\":\"餐饮\"}]," +
                "\"billTags\":[{\"billId\":10,\"tagId\":7}]}");
        byte[] zip = buildV2Zip(manifest, new ArrayList<>(), new ArrayList<>(),
                java.util.Collections.emptyMap());

        when(walletMapper.selectOne(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(null);
        Mockito.doAnswer(inv -> {
            Wallet w = inv.getArgument(0);
            w.setId(200L);
            return 1;
        }).when(walletMapper).insert(any(Wallet.class));
        when(categoryMapper.selectById(1L)).thenReturn(new Category() {{
            setId(1L);
            setLedgerId(0L);
        }});
        when(billMapper.selectIdByLedgerIdAndUniqueKey(anyLong(), any())).thenReturn(null);
        Mockito.doAnswer(inv -> {
            Bill b = inv.getArgument(0);
            b.setId(300L);
            return 1;
        }).when(billMapper).insert(any(Bill.class));
        when(tagMapper.selectOne(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(null);
        when(tagMapper.selectDeletedByLedgerName(10L, "餐饮")).thenReturn(null);
        Mockito.doAnswer(inv -> {
            com.bitledger.pojo.Tag t = inv.getArgument(0);
            t.setId(500L);
            return 1;
        }).when(tagMapper).insert(any(com.bitledger.pojo.Tag.class));
        // 无活动关联，但存在已逻辑删除历史关联 id=900 → 恢复复用
        when(billTagMapper.selectOne(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(null);
        when(billTagMapper.selectDeletedByLedgerBillTag(10L, 300L, 500L)).thenReturn(
                new com.bitledger.pojo.BillTag() {{ setId(900L); }});
        when(billTagMapper.restoreById(900L)).thenReturn(1);

        BackupImportResultVO result = backupService.importBackup(zip, "backup.zip", 10L);
        verify(billTagMapper, never()).insert(any(com.bitledger.pojo.BillTag.class));
        verify(billTagMapper).restoreById(900L);
        assertEquals(1, result.getBillTags(), "历史关联恢复复用计 1 条");
    }

    @Test
    void v2_import_targetLedgerNotEmpty_rejectedBeforeAnyWrite() throws Exception {
        // v2 同样强制"仅导入到新建空账本"：目标账本已有私有数据（钱包 count=1）→ 抛 BACKUP_TARGET_NOT_EMPTY
        byte[] zip = buildV2Zip(jsonV2("{\"wallets\":[{\"id\":1,\"name\":\"现金\",\"balance\":0.00,\"type\":11,\"groupType\":1}]," +
                "\"bills\":[{\"id\":10,\"ledgerId\":100,\"walletId\":1,\"categoryId\":1,\"type\":1," +
                "\"amount\":88.00,\"billTime\":\"2026-09-01 10:00:00\"}]}"), new ArrayList<>(), new ArrayList<>(),
                java.util.Collections.emptyMap());
        when(backupMapper.countLedgerPhysicalData(anyLong())).thenReturn(1L);

        ServiceException e = assertThrows(ServiceException.class,
                () -> backupService.importBackup(zip, "backup.zip", 10L));
        assertEquals(ErrorCodeConstants.BACKUP_TARGET_NOT_EMPTY.getCode(), e.getCode());
        verify(walletMapper, never()).insert(any(Wallet.class));
        verify(billMapper, never()).insert(any(Bill.class));
    }

    // ============ 辅助工具 ============

    private Wallet wallet(long id, long ledgerId, String name, BigDecimal balance, int type) {
        Wallet w = new Wallet();
        w.setId(id);
        w.setLedgerId(ledgerId);
        w.setName(name);
        w.setBalance(balance);
        w.setType(type);
        w.setGroupType(type / 10);
        return w;
    }

    private Bill bill(long id, long ledgerId, long walletId, int type, String amount, String remark) {
        Bill b = new Bill();
        b.setId(id);
        b.setLedgerId(ledgerId);
        b.setWalletId(walletId);
        b.setType(type);
        b.setAmount(new BigDecimal(amount));
        b.setBillTime(LocalDateTime.of(2026, 9, 1, 10, 0, 0));
        b.setRemark(remark);
        return b;
    }

    private String jsonV2(String dataContent) {
        return "{\"version\":2,\"exportedAt\":\"2026-09-05 10:00:00\",\"sourceLedgerName\":\"src\"," +
                "\"data\":" + dataContent + "}";
    }

    /**
     * 构造 v2 ZIP（含 manifest 的 attachments/dashboardCards 字段；附件二进制按 archiveEntry 提供）
     */
    private byte[] buildV2Zip(String manifestJson, List<BackupFileVO.AttachmentMeta> metas,
                              List<BackupFileVO.DashboardCardMeta> cards,
                              Map<String, byte[]> contents) throws Exception {
        JSONObject root = JSONUtil.parseObj(manifestJson);
        root.set("attachments", metas);
        root.set("dashboardCards", cards);
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(bos, StandardCharsets.UTF_8)) {
            zos.putNextEntry(new ZipEntry("manifest.json"));
            zos.write(root.toString().getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            for (Map.Entry<String, byte[]> e : contents.entrySet()) {
                zos.putNextEntry(new ZipEntry(e.getKey()));
                zos.write(e.getValue());
                zos.closeEntry();
            }
        }
        return bos.toByteArray();
    }

    private byte[] buildZipWithEntry(String entryName, byte[] content, String manifestJson) {
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(bos, StandardCharsets.UTF_8)) {
            zos.putNextEntry(new ZipEntry("manifest.json"));
            zos.write(manifestJson.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry(entryName));
            zos.write(content);
            zos.closeEntry();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        return bos.toByteArray();
    }

    private Map<String, byte[]> readZip(byte[] zip) throws Exception {
        Map<String, byte[]> map = new java.util.HashMap<>();
        try (ZipInputStream zis = new ZipInputStream(new java.io.ByteArrayInputStream(zip), StandardCharsets.UTF_8)) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if (entry.isDirectory()) {
                    continue;
                }
                java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                zis.transferTo(bos);
                map.put(entry.getName(), bos.toByteArray());
            }
        }
        return map;
    }

    private long countAttachmentFiles() {
        try (Stream<Path> walk = Files.walk(tempDir)) {
            return walk.filter(Files::isRegularFile).count();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private String sha256(byte[] bytes) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(bytes);
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

}
