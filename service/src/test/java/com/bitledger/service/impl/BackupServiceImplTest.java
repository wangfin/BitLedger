package com.bitledger.service.impl;

import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.mapper.BackupMapper;
import com.bitledger.mapper.BillMapper;
import com.bitledger.mapper.BillTagMapper;
import com.bitledger.mapper.BudgetMapper;
import com.bitledger.mapper.CategoryKeywordMapper;
import com.bitledger.mapper.CategoryMapper;
import com.bitledger.mapper.RecurringRuleMapper;
import com.bitledger.mapper.TagMapper;
import com.bitledger.mapper.WalletMapper;
import com.bitledger.mapper.WishlistMapper;
import com.bitledger.pojo.Bill;
import com.bitledger.pojo.Category;
import com.bitledger.pojo.Ledger;
import com.bitledger.pojo.Wallet;
import com.bitledger.pojo.vo.BackupFileVO;
import com.bitledger.service.LedgerService;
import com.bitledger.service.LoginUserContext;
import com.bitledger.service.LoginUserContext.LoginUser;
import com.bitledger.utils.ServiceException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 备份导入引用安全回归测试（第 1/2 批收尾：移除 getOrDefault(srcId,srcId) 跨租户回退）
 * <p>第 6 批补：退款二次关联仅从备份源 Bill 解析旧源 id（严禁解析数据库当前 remark）；
 * 二次导入同源单+退款单都去重命中时成功且不重复插入。
 * <p>里程碑 2 返修：备份导入 uniqueKey 纳入 targetLedgerId，回查走 selectIdByLedgerIdAndUniqueKey
 * （SQL 带 ledger_id guard），新建/重复/并发分支都不能映射到其他账本。
 */
class BackupServiceImplTest {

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
    private com.bitledger.mapper.BillAttachmentMapper billAttachmentMapper;

    /**
     * 去重映射测试用计数器：区分同一测试内多次 selectIdByLedgerIdAndUniqueKey 的调用
     */
    private java.util.concurrent.atomic.AtomicInteger firstIdCall = new java.util.concurrent.atomic.AtomicInteger();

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
        billAttachmentMapper = Mockito.mock(com.bitledger.mapper.BillAttachmentMapper.class);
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
        // 模拟登录用户
        LoginUserContext.set(new LoginUser(1L, "tester"));
        // 默认：目标账本为空（各业务表 count=0），放行导入；个别测试按需覆写以验证 BACKUP_TARGET_NOT_EMPTY
        mockTargetLedgerEmpty(true);
    }

    @AfterEach
    void tearDown() {
        LoginUserContext.clear();
    }

    /**
     * 让"仅导入到新建空账本"的校验按预期返回：empty=true 时专用原始物理行计数返回 0（放行），
     * empty=false 时返回 1（触发 BACKUP_TARGET_NOT_EMPTY）。
     */
    private void mockTargetLedgerEmpty(boolean empty) {
        when(backupMapper.countLedgerPhysicalData(anyLong())).thenReturn(empty ? 0L : 1L);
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

    @Test
    void importBackup_billWithUnmappedWallet_rejectedAndRollback() {
        // 账单引用了备份中不存在的钱包（不在 walletIdMap）：必须报错，不得保留原 id 跨租户引用
        String payload = json("{\"wallets\":[],\"bills\":[{" +
                "\"ledgerId\":100,\"walletId\":999,\"categoryId\":1,\"type\":1," +
                "\"amount\":88.00,\"billTime\":\"2026-09-01 10:00:00\"}]}");
        ServiceException e = assertThrows(ServiceException.class,
                () -> backupService.importBackup(payload.getBytes(), "backup.json", 10L));
        assertEquals(ErrorCodeConstants.BACKUP_REFERENCE_MISSING.getCode(), e.getCode());
        // 任何账单不得写入（整个事务回滚）
        verify(billMapper, never()).insert(any(Bill.class));
    }

    @Test
    void importBackup_billWithMappedWalletAndPresetCategory_ok() {
        // 钱包映射命中 + 预置分类（数据库确认 ledger_id=0 且现存）允许原 id
        Wallet srcWallet = new Wallet();
        srcWallet.setId(1L);
        srcWallet.setName("现金");
        srcWallet.setBalance(BigDecimal.ZERO);
        srcWallet.setType(11);
        srcWallet.setGroupType(1);
        String payload = json("{\"wallets\":[{\"id\":1,\"name\":\"现金\",\"balance\":0.00,\"type\":11,\"groupType\":1}]," +
                "\"bills\":[{\"ledgerId\":100,\"walletId\":1,\"categoryId\":5,\"type\":1," +
                "\"amount\":88.00,\"billTime\":\"2026-09-01 10:00:00\"}]}");
        // 目标账本无同名钱包 → 插入新钱包
        when(walletMapper.selectOne(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(null);
        // insert 回填 id，使 walletIdMap 映射成立
        Mockito.doAnswer(inv -> {
            Wallet w = inv.getArgument(0);
            w.setId(200L);
            return 1;
        }).when(walletMapper).insert(any(Wallet.class));
        when(categoryMapper.selectById(5L)).thenReturn(new Category() {{
            setId(5L);
            setLedgerId(0L); // 现存预置分类
            setName("居家生活");
            setType(1);
        }});
        when(billMapper.selectIdByLedgerIdAndUniqueKey(anyLong(), any())).thenReturn(null);
        Mockito.doAnswer(inv -> {
            Bill b = inv.getArgument(0);
            b.setId(300L);
            return 1;
        }).when(billMapper).insert(any(Bill.class));
        com.bitledger.pojo.vo.BackupImportResultVO result =
                backupService.importBackup(payload.getBytes(), "backup.json", 10L);
        assertEquals(1, result.getWallets());
        assertEquals(1, result.getBills());
    }

    @Test
    void importBackup_billWithUnknownCategoryId_rejected() {
        // 私有分类不在映射且非预置（数据库查不到 ledger_id=0）：必须报错回滚
        String payload = json("{\"wallets\":[],\"bills\":[{" +
                "\"ledgerId\":100,\"walletId\":999,\"categoryId\":555,\"type\":1," +
                "\"amount\":88.00,\"billTime\":\"2026-09-01 10:00:00\"}]}");
        when(categoryMapper.selectById(555L)).thenReturn(null);
        ServiceException e = assertThrows(ServiceException.class,
                () -> backupService.importBackup(payload.getBytes(), "backup.json", 10L));
        assertEquals(ErrorCodeConstants.BACKUP_REFERENCE_MISSING.getCode(), e.getCode());
    }

    @Test
    void importBackup_billTagWithUnmappedTag_rejected() {
        // 账单标签关联引用了备份中不存在的标签：必须报错回滚
        String payload = json("{\"wallets\":[{\"id\":1,\"name\":\"现金\",\"balance\":0.00,\"type\":11,\"groupType\":1}]," +
                "\"bills\":[{\"id\":10,\"ledgerId\":100,\"walletId\":1,\"categoryId\":1,\"type\":1," +
                "\"amount\":88.00,\"billTime\":\"2026-09-01 10:00:00\"}]," +
                "\"billTags\":[{\"billId\":10,\"tagId\":999}]}");
        when(walletMapper.selectOne(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(null);
        Mockito.doAnswer(inv -> {
            Wallet w = inv.getArgument(0);
            w.setId(200L);
            return 1;
        }).when(walletMapper).insert(any(Wallet.class));
        when(categoryMapper.selectById(1L)).thenReturn(new Category() {{
            setId(1L);
            setLedgerId(0L);
            setName("食品餐饮");
            setType(1);
        }});
        when(billMapper.selectIdByLedgerIdAndUniqueKey(anyLong(), any())).thenReturn(null);
        Mockito.doAnswer(inv -> {
            Bill b = inv.getArgument(0);
            b.setId(300L);
            return 1;
        }).when(billMapper).insert(any(Bill.class));
        ServiceException e = assertThrows(ServiceException.class,
                () -> backupService.importBackup(payload.getBytes(), "backup.json", 10L));
        assertEquals(ErrorCodeConstants.BACKUP_REFERENCE_MISSING.getCode(), e.getCode());
    }

    @Test
    void importBackup_childCategoryBeforeParent_twoPassMappingOk() {
        // 备份中二级分类先于一级分类出现：两遍映射应正确建立父子关系，不回退原 id
        String payload = json("{\"wallets\":[],\"categories\":[" +
                "{\"id\":20,\"ledgerId\":100,\"parentId\":10,\"name\":\"三餐\",\"type\":1}," +
                "{\"id\":10,\"ledgerId\":100,\"parentId\":0,\"name\":\"食品餐饮\",\"type\":1}" +
                "]}");
        when(walletMapper.selectOne(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(null);
        when(categoryMapper.selectOne(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(null);
        // 分类 insert 回填 id（源 id → 目标 id：10→1000, 20→2000）
        Mockito.doAnswer(inv -> {
            Category c = inv.getArgument(0);
            c.setId("三餐".equals(c.getName()) ? 2000L : 1000L);
            return 1;
        }).when(categoryMapper).insert(any(Category.class));
        // updateById 回填父分类
        when(categoryMapper.updateById(any(Category.class))).thenReturn(1);
        when(billMapper.selectIdByLedgerIdAndUniqueKey(anyLong(), any())).thenReturn(null);

        com.bitledger.pojo.vo.BackupImportResultVO result =
                backupService.importBackup(payload.getBytes(), "backup.json", 10L);
        assertEquals(2, result.getCategories());
        // 第二遍 updateById 时，二级分类的目标 parentId 应映射为一级分类的目标 id（1000）
        ArgumentCaptor<Category> captor = ArgumentCaptor.forClass(Category.class);
        verify(categoryMapper, Mockito.times(2)).updateById(captor.capture());
        boolean childUpdatedWithMappedParent = captor.getAllValues().stream()
                .anyMatch(c -> c.getId() == 2000L && c.getParentId() == 1000L);
        assertTrue(childUpdatedWithMappedParent, "二级分类父分类应映射到一级分类的目标 id，而非保留原 id");
    }

    @Test
    void importBackup_childCategoryParentMissing_rejected() {
        // 二级分类的父分类既不在映射、也不是现存预置分类：必须报错回滚
        String payload = json("{\"wallets\":[],\"categories\":[" +
                "{\"id\":20,\"ledgerId\":100,\"parentId\":999,\"name\":\"三餐\",\"type\":1}" +
                "]}");
        when(walletMapper.selectOne(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(null);
        when(categoryMapper.selectOne(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(null);
        Mockito.doAnswer(inv -> {
            Category c = inv.getArgument(0);
            c.setId(2000L);
            return 1;
        }).when(categoryMapper).insert(any(Category.class));
        // 父分类 999 不存在且非预置
        when(categoryMapper.selectById(999L)).thenReturn(null);
        ServiceException e = assertThrows(ServiceException.class,
                () -> backupService.importBackup(payload.getBytes(), "backup.json", 10L));
        assertEquals(ErrorCodeConstants.BACKUP_REFERENCE_MISSING.getCode(), e.getCode());
    }

    @Test
    void importBackup_tagWithDeletedHistoryRow_restoredAndIdMapPointsToRestoredId() {
        // 备份标签的目标账本已存在同名已逻辑删除历史行：应恢复复用（不 insert），
        // 且账单引用该标签时 idMap 指向恢复后的历史 id（而非原备份 id）
        String payload = json("{\"wallets\":[{\"id\":1,\"name\":\"现金\",\"balance\":0.00,\"type\":11,\"groupType\":1}]," +
                "\"tags\":[{\"id\":7,\"ledgerId\":100,\"name\":\"餐饮\"}]," +
                "\"bills\":[{\"id\":10,\"ledgerId\":100,\"walletId\":1,\"categoryId\":1,\"type\":1," +
                "\"amount\":88.00,\"billTime\":\"2026-09-01 10:00:00\"}]," +
                "\"billTags\":[{\"billId\":10,\"tagId\":7}]}");
        // 钱包：目标账本无同名 → 插入，回填 id
        when(walletMapper.selectOne(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(null);
        Mockito.doAnswer(inv -> {
            Wallet w = inv.getArgument(0);
            w.setId(200L);
            return 1;
        }).when(walletMapper).insert(any(Wallet.class));
        // 标签：目标账本无活动同名，但存在已逻辑删除历史行 id=77 → 应恢复复用
        when(tagMapper.selectOne(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(null);
        when(tagMapper.selectDeletedByLedgerName(10L, "餐饮")).thenReturn(
                new com.bitledger.pojo.Tag() {{ setId(77L); }});
        when(tagMapper.restoreById(77L)).thenReturn(1);
        // 分类：预置分类（现存 ledger_id=0）允许原 id
        when(categoryMapper.selectById(1L)).thenReturn(new Category() {{
            setId(1L);
            setLedgerId(0L);
            setName("食品餐饮");
            setType(1);
        }});
        when(billMapper.selectIdByLedgerIdAndUniqueKey(anyLong(), any())).thenReturn(null);
        Mockito.doAnswer(inv -> {
            Bill b = inv.getArgument(0);
            b.setId(300L);
            return 1;
        }).when(billMapper).insert(any(Bill.class));
        // bill_tag insert 捕获：tag_id 必须是恢复后的 77，而非备份原 id 7
        Mockito.doAnswer(inv -> {
            com.bitledger.pojo.BillTag bt = inv.getArgument(0);
            bt.setId(400L);
            return 1;
        }).when(billTagMapper).insert(any(com.bitledger.pojo.BillTag.class));

        com.bitledger.pojo.vo.BackupImportResultVO result =
                backupService.importBackup(payload.getBytes(), "backup.json", 10L);
        assertEquals(1, result.getTagsSkipped(), "标签复用恢复历史行，不计新增");
        assertEquals(0, result.getTags(), "不应新增标签");
        verify(tagMapper, never()).insert(any(com.bitledger.pojo.Tag.class));
        verify(tagMapper).restoreById(77L);
        // 验证 bill_tag 引用恢复后的 id（77）
        ArgumentCaptor<com.bitledger.pojo.BillTag> btCaptor = ArgumentCaptor.forClass(com.bitledger.pojo.BillTag.class);
        verify(billTagMapper).insert(btCaptor.capture());
        assertEquals(77L, btCaptor.getValue().getTagId(), "账单标签应指向恢复后的历史标签 id");
    }

    @Test
    void importBackup_keywordWithDeletedHistoryRow_restoredNotInserted() {
        // 备份分类关键词的目标账本存在同关键词已逻辑删除历史行：应恢复复用（不 insert）
        String payload = json("{\"categoryKeywords\":[{\"ledgerId\":100,\"keyword\":\"奶茶\",\"categoryId\":5,\"sort\":1}]}");
        when(categoryMapper.selectById(5L)).thenReturn(new Category() {{
            setId(5L);
            setLedgerId(0L);
            setName("居家生活");
            setType(1);
        }});
        when(categoryKeywordMapper.selectDeletedByLedgerKeyword(10L, "奶茶")).thenReturn(
                new com.bitledger.pojo.CategoryKeyword() {{ setId(88L); }});
        when(categoryKeywordMapper.restoreById(88L, 5L, 1)).thenReturn(1);

        com.bitledger.pojo.vo.BackupImportResultVO result =
                backupService.importBackup(payload.getBytes(), "backup.json", 10L);
        assertEquals(1, result.getCategoryKeywordsSkipped(), "关键词复用恢复历史行");
        assertEquals(0, result.getCategoryKeywords());
        verify(categoryKeywordMapper, never()).insert(any(com.bitledger.pojo.CategoryKeyword.class));
        verify(categoryKeywordMapper).restoreById(88L, 5L, 1);
    }

    @Test
    void importBackup_budgetWithDeletedHistoryRow_restoredNotInserted() {
        // 备份预算的目标账本已存在同自然键（账本+月份+已映射分类）已逻辑删除历史行：应恢复复用（不 insert）
        String payload = json("{\"budgets\":[{\"ledgerId\":100,\"month\":\"2026-09\"," +
                "\"amount\":1000.00,\"categoryId\":5}]}");
        when(categoryMapper.selectById(5L)).thenReturn(new Category() {{
            setId(5L);
            setLedgerId(0L);
            setName("居家生活");
            setType(1);
        }});
        when(budgetMapper.selectDeletedByLedgerMonthCategory(10L, "2026-09", 5L)).thenReturn(
                new com.bitledger.pojo.Budget() {{ setId(66L); }});
        when(budgetMapper.restoreById(any(com.bitledger.pojo.Budget.class))).thenReturn(1);

        com.bitledger.pojo.vo.BackupImportResultVO result =
                backupService.importBackup(payload.getBytes(), "backup.json", 10L);
        assertEquals(1, result.getBudgets());
        verify(budgetMapper, never()).insert(any(com.bitledger.pojo.Budget.class));
        ArgumentCaptor<com.bitledger.pojo.Budget> captor = ArgumentCaptor.forClass(com.bitledger.pojo.Budget.class);
        verify(budgetMapper).restoreById(captor.capture());
        com.bitledger.pojo.Budget restored = captor.getValue();
        assertEquals(66L, restored.getId(), "应恢复历史行的 id");
        assertEquals("2026-09", restored.getMonth());
        assertEquals(5L, restored.getCategoryId());
        assertEquals(0, new java.math.BigDecimal("1000.00").compareTo(restored.getAmount()), "金额应覆盖备份值");
    }

    @Test
    void importBackup_budgetRestoredThenDelete_doesNotCollideWithHistory() {
        // 恢复复用同一物理行后，再次逻辑删除不会撞含 deleted 唯一键历史行：
        // 备份导入恢复该历史行（id 不变、仅 deleted 置 0）；此时同自然键仍只有一条物理记录，
        // 后续 BudgetService.deleteBudget 逻辑删该行不会产生"两条 deleted=1"冲突。
        String payload = json("{\"budgets\":[{\"ledgerId\":100,\"month\":\"2026-09\"," +
                "\"amount\":500.00,\"categoryId\":0}]}");
        // 整账本总预算（categoryId=0）：目标账本存在同自然键（0）已逻辑删除历史行
        when(budgetMapper.selectDeletedByLedgerMonthCategory(10L, "2026-09", 0L)).thenReturn(
                new com.bitledger.pojo.Budget() {{ setId(66L); }});
        when(budgetMapper.restoreById(any(com.bitledger.pojo.Budget.class))).thenReturn(1);

        com.bitledger.pojo.vo.BackupImportResultVO result =
                backupService.importBackup(payload.getBytes(), "backup.json", 10L);
        assertEquals(1, result.getBudgets());
        verify(budgetMapper, never()).insert(any(com.bitledger.pojo.Budget.class));
        // 恢复后同自然键仍只有一条物理记录（id=66 唯一），后续删除只会翻转该行 deleted，不会撞历史
        verify(budgetMapper).restoreById(any(com.bitledger.pojo.Budget.class));
    }

    @Test
    void importBackup_wishlistWithDeletedHistoryRow_restoredNotInserted() {
        // 备份愿望清单的目标账本已存在同名已逻辑删除历史行：应恢复复用（不 insert）
        String payload = json("{\"wishlists\":[{\"ledgerId\":100,\"name\":\"iPhone\"," +
                "\"targetAmount\":8000.00,\"savedAmount\":1000.00,\"status\":0}]}");
        when(wishlistMapper.selectDeletedByLedgerName(10L, "iPhone")).thenReturn(
                new com.bitledger.pojo.Wishlist() {{ setId(99L); }});
        when(wishlistMapper.restoreById(any(com.bitledger.pojo.Wishlist.class))).thenReturn(1);

        com.bitledger.pojo.vo.BackupImportResultVO result =
                backupService.importBackup(payload.getBytes(), "backup.json", 10L);
        assertEquals(1, result.getWishlistsSkipped(), "愿望清单复用恢复历史行");
        assertEquals(0, result.getWishlists());
        verify(wishlistMapper, never()).insert(any(com.bitledger.pojo.Wishlist.class));
        ArgumentCaptor<com.bitledger.pojo.Wishlist> captor = ArgumentCaptor.forClass(com.bitledger.pojo.Wishlist.class);
        verify(wishlistMapper).restoreById(captor.capture());
        assertEquals(99L, captor.getValue().getId(), "应恢复历史行的 id");
        assertEquals(0, new java.math.BigDecimal("8000.00").compareTo(captor.getValue().getTargetAmount()),
                "目标金额应覆盖备份值");
        assertEquals(0, new java.math.BigDecimal("1000.00").compareTo(captor.getValue().getSavedAmount()),
                "已存金额应覆盖备份值");
    }

    @Test
    void importBackup_refundBill_remappedToNewSourceId() {
        // 退款记录（type=7）remark 中的源账单 id 必须重映射到目标账本的新 id，不能保留旧 id
        String payload = json("{\"wallets\":[{\"id\":1,\"name\":\"现金\",\"balance\":0.00,\"type\":11,\"groupType\":1}]," +
                "\"bills\":[" +
                "{\"id\":10,\"ledgerId\":100,\"walletId\":1,\"categoryId\":1,\"type\":1," +
                "\"amount\":88.00,\"billTime\":\"2026-09-01 10:00:00\",\"remark\":\"买书\"}," +
                "{\"id\":11,\"ledgerId\":100,\"walletId\":1,\"categoryId\":0,\"type\":7," +
                "\"amount\":88.00,\"billTime\":\"2026-09-02 10:00:00\",\"remark\":\"退款-原账单[10]\"}" +
                "]}");
        // 钱包：目标账本无同名 → 插入，回填 id
        when(walletMapper.selectOne(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(null);
        Mockito.doAnswer(inv -> {
            Wallet w = inv.getArgument(0);
            w.setId(200L);
            return 1;
        }).when(walletMapper).insert(any(Wallet.class));
        // 分类：预置分类现存允许原 id
        when(categoryMapper.selectById(1L)).thenReturn(new Category() {{
            setId(1L);
            setLedgerId(0L);
            setName("食品餐饮");
            setType(1);
        }});
        when(billMapper.selectIdByLedgerIdAndUniqueKey(anyLong(), any())).thenReturn(null);
        // 账单 insert 回填 id：源 10→目标 300，源 11→目标 301
        Mockito.doAnswer(inv -> {
            Bill b = inv.getArgument(0);
            b.setId("退款-原账单[10]".equals(b.getRemark()) ? 301L : 300L);
            return 1;
        }).when(billMapper).insert(any(Bill.class));
        // 二次关联重写时按 id 读回目标行
        when(billMapper.selectById(300L)).thenReturn(new Bill() {{
            setId(300L);
            setRemark("买书");
        }});
        when(billMapper.selectById(301L)).thenReturn(new Bill() {{
            setId(301L);
            setRemark("退款-原账单[10]");
        }});
        when(billMapper.updateRemarkById(anyLong(), any())).thenReturn(1);

        com.bitledger.pojo.vo.BackupImportResultVO result =
                backupService.importBackup(payload.getBytes(), "backup.json", 10L);
        assertEquals(2, result.getBills());
        // 退款记录 remark 必须指向重映射后的目标源账单 id（300），而非旧 id 10
        ArgumentCaptor<String> remarkCaptor = ArgumentCaptor.forClass(String.class);
        verify(billMapper).updateRemarkById(eq(301L), remarkCaptor.capture());
        assertEquals("退款-原账单[300]", remarkCaptor.getValue());
    }

    @Test
    void importBackup_refundBillSourceMissing_rolledBack() {
        // 退款记录的源账单 id 在目标账本映射缺失（新 id 未建立）：必须抛 BACKUP_REFERENCE_MISSING 回滚，不留断链退款
        String payload = json("{\"wallets\":[{\"id\":1,\"name\":\"现金\",\"balance\":0.00,\"type\":11,\"groupType\":1}]," +
                "\"bills\":[" +
                "{\"id\":11,\"ledgerId\":100,\"walletId\":1,\"categoryId\":0,\"type\":7," +
                "\"amount\":88.00,\"billTime\":\"2026-09-02 10:00:00\",\"remark\":\"退款-原账单[999]\"}" +
                "]}");
        when(walletMapper.selectOne(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(null);
        Mockito.doAnswer(inv -> {
            Wallet w = inv.getArgument(0);
            w.setId(200L);
            return 1;
        }).when(walletMapper).insert(any(Wallet.class));
        when(billMapper.selectIdByLedgerIdAndUniqueKey(anyLong(), any())).thenReturn(null);
        Mockito.doAnswer(inv -> {
            Bill b = inv.getArgument(0);
            b.setId(301L);
            return 1;
        }).when(billMapper).insert(any(Bill.class));
        // 二次关联重写读回目标行 remark 仍指向旧 id 999（未在 billIdMap 中建立映射）
        when(billMapper.selectById(301L)).thenReturn(new Bill() {{
            setId(301L);
            setRemark("退款-原账单[999]");
        }});

        ServiceException e = assertThrows(ServiceException.class,
                () -> backupService.importBackup(payload.getBytes(), "backup.json", 10L));
        assertEquals(ErrorCodeConstants.BACKUP_REFERENCE_MISSING.getCode(), e.getCode());
        // 不得写入重写后的 remark（回滚后没有 updateRemarkById 生效）
        verify(billMapper, never()).updateRemarkById(anyLong(), any());
    }

    @Test
    void importBackup_refundBillMalformedRemark_rolledBack() {
        // 退款记录 remark 格式非法（不以 "退款-原账单[" 开头）：抛 BACKUP_FORMAT_INVALID 回滚
        String payload = json("{\"wallets\":[{\"id\":1,\"name\":\"现金\",\"balance\":0.00,\"type\":11,\"groupType\":1}]," +
                "\"bills\":[" +
                "{\"id\":11,\"ledgerId\":100,\"walletId\":1,\"categoryId\":0,\"type\":7," +
                "\"amount\":88.00,\"billTime\":\"2026-09-02 10:00:00\",\"remark\":\"hack-原账单[1]\"}" +
                "]}");
        when(walletMapper.selectOne(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(null);
        Mockito.doAnswer(inv -> {
            Wallet w = inv.getArgument(0);
            w.setId(200L);
            return 1;
        }).when(walletMapper).insert(any(Wallet.class));
        when(billMapper.selectIdByLedgerIdAndUniqueKey(anyLong(), any())).thenReturn(null);
        Mockito.doAnswer(inv -> {
            Bill b = inv.getArgument(0);
            b.setId(301L);
            return 1;
        }).when(billMapper).insert(any(Bill.class));
        when(billMapper.selectById(301L)).thenReturn(new Bill() {{
            setId(301L);
            setRemark("hack-原账单[1]");
        }});

        ServiceException e = assertThrows(ServiceException.class,
                () -> backupService.importBackup(payload.getBytes(), "backup.json", 10L));
        assertEquals(ErrorCodeConstants.BACKUP_FORMAT_INVALID.getCode(), e.getCode());
        verify(billMapper, never()).updateRemarkById(anyLong(), any());
    }

    @Test
    void importBackup_refundBillSourceDeduped_mapsToExistingId() {
        // 去重跳过场景：退款对应的源账单已在目标账本存在（uniqueKey 命中）→ 映射必须指向既有账单 id，不能保留旧 id
        String payload = json("{\"wallets\":[{\"id\":1,\"name\":\"现金\",\"balance\":0.00,\"type\":11,\"groupType\":1}]," +
                "\"bills\":[" +
                "{\"id\":10,\"ledgerId\":100,\"walletId\":1,\"categoryId\":1,\"type\":1," +
                "\"amount\":88.00,\"billTime\":\"2026-09-01 10:00:00\",\"remark\":\"买书\"}," +
                "{\"id\":11,\"ledgerId\":100,\"walletId\":1,\"categoryId\":0,\"type\":7," +
                "\"amount\":88.00,\"billTime\":\"2026-09-02 10:00:00\",\"remark\":\"退款-原账单[10]\"}" +
                "]}");
        when(walletMapper.selectOne(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(null);
        Mockito.doAnswer(inv -> {
            Wallet w = inv.getArgument(0);
            w.setId(200L);
            return 1;
        }).when(walletMapper).insert(any(Wallet.class));
        when(categoryMapper.selectById(1L)).thenReturn(new Category() {{
            setId(1L);
            setLedgerId(0L);
            setName("食品餐饮");
            setType(1);
        }});
        // 源账单 10 的 uniqueKey 在目标账本已存在（id=500）→ 去重跳过并建立映射；退款 11 新建 → id=301
        when(billMapper.selectIdByLedgerIdAndUniqueKey(anyLong(), any())).thenAnswer(inv -> {
            // 无法从 uniqueKey 反推，直接按调用先后模拟：第一次（源10）命中 500，第二次（退款11）为 null
            return firstIdCall.getAndIncrement() == 0 ? 500L : null;
        });
        Mockito.doAnswer(inv -> {
            Bill b = inv.getArgument(0);
            b.setId(301L);
            return 1;
        }).when(billMapper).insert(any(Bill.class));
        when(billMapper.updateRemarkById(anyLong(), any())).thenReturn(1);

        com.bitledger.pojo.vo.BackupImportResultVO result =
                backupService.importBackup(payload.getBytes(), "backup.json", 10L);
        assertEquals(1, result.getBills());
        assertEquals(1, result.getBillsSkipped());
        // 退款 remark 应指向去重命中的既有账单 id（500）
        ArgumentCaptor<String> remarkCaptor = ArgumentCaptor.forClass(String.class);
        verify(billMapper).updateRemarkById(eq(301L), remarkCaptor.capture());
        assertEquals("退款-原账单[500]", remarkCaptor.getValue());
    }

    @Test
    void importBackup_refundReimport_sameNonEmptyLedger_rejected() {
        // 同一非空账本不允许二次导入（不再宣称幂等合并）：目标账本已存在首次导入的账单
        // （账单 uniqueKey 命中既有记录 → 账本非空）→ 抛 BACKUP_TARGET_NOT_EMPTY，不得再次写入。
        // 首次失败回滚后可对新建空账本重试。
        String payload = json("{\"wallets\":[{\"id\":1,\"name\":\"现金\",\"balance\":0.00,\"type\":11,\"groupType\":1}]," +
                "\"bills\":[" +
                "{\"id\":10,\"ledgerId\":100,\"walletId\":1,\"categoryId\":1,\"type\":1," +
                "\"amount\":88.00,\"billTime\":\"2026-09-01 10:00:00\",\"remark\":\"买书\"}," +
                "{\"id\":11,\"ledgerId\":100,\"walletId\":1,\"categoryId\":0,\"type\":7," +
                "\"amount\":88.00,\"billTime\":\"2026-09-02 10:00:00\",\"remark\":\"退款-原账单[10]\"}" +
                "]}");
        // 目标账本已有数据（bill 物理行 count=1，首次导入产物）→ 二次导入必须被拒
        when(backupMapper.countLedgerPhysicalData(anyLong())).thenReturn(1L);
        ServiceException e = assertThrows(ServiceException.class,
                () -> backupService.importBackup(payload.getBytes(), "backup.json", 10L));
        assertEquals(ErrorCodeConstants.BACKUP_TARGET_NOT_EMPTY.getCode(), e.getCode(),
                "同一非空账本二次导入应被拒绝，不再幂等合并");
        // 不得开始任何写库
        verify(walletMapper, never()).insert(any(Wallet.class));
        verify(billMapper, never()).insert(any(Bill.class));
    }

    // ============ 仅导入到新建空账本（最终 review 阻断） ============

    @Test
    void importBackup_targetLedgerNotEmpty_rejectedBeforeAnyWrite() {
        // 目标账本已有私有业务数据（原始物理行 count=1）：必须抛 BACKUP_TARGET_NOT_EMPTY，且不进入任何落盘/写库
        mockTargetLedgerEmpty(false);
        String payload = json("{\"wallets\":[{\"id\":1,\"name\":\"现金\",\"balance\":0.00,\"type\":11,\"groupType\":1}]," +
                "\"bills\":[{\"id\":10,\"ledgerId\":100,\"walletId\":1,\"categoryId\":1,\"type\":1," +
                "\"amount\":88.00,\"billTime\":\"2026-09-01 10:00:00\"}]}");
        ServiceException e = assertThrows(ServiceException.class,
                () -> backupService.importBackup(payload.getBytes(), "backup.json", 10L));
        assertEquals(ErrorCodeConstants.BACKUP_TARGET_NOT_EMPTY.getCode(), e.getCode());
        // 不得开始任何写库
        verify(walletMapper, never()).insert(any(Wallet.class));
        verify(billMapper, never()).insert(any(Bill.class));
    }

    @Test
    void importBackup_usesDedicatedRawPhysicalCount_notSelectCount() {
        // "仅导入到新建空账本"校验必须走专用 BackupMapper.countLedgerPhysicalData（原生 SQL 物理行计数，
        // 含 deleted=0/1），而非逐个 Mapper 的 MP selectCount（后者带逻辑删除拦截会漏掉 deleted=1 历史行）。
        // 空账本放行：专用计数返回 0，且不触发任何 selectCount
        when(backupMapper.countLedgerPhysicalData(anyLong())).thenReturn(0L);
        String payload = json("{\"wallets\":[]}");
        backupService.importBackup(payload.getBytes(), "backup.json", 10L);
        verify(backupMapper).countLedgerPhysicalData(10L);
        verify(walletMapper, never()).selectCount(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class));
        verify(billMapper, never()).selectCount(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class));
    }

    @Test
    void importBackup_onlyDeletedHistoryRow_stillRejected() {
        // 目标账本只剩 deleted=1 历史行（物理行存在，活动行 0）：专用物理行计数返回 1 → 仍拒绝。
        // （deleted=1 历史行的存在性在 mapper 层 SQL 结构测试中断言"无 deleted 过滤"）
        when(backupMapper.countLedgerPhysicalData(anyLong())).thenReturn(1L);
        String payload = json("{\"wallets\":[]}");
        ServiceException e = assertThrows(ServiceException.class,
                () -> backupService.importBackup(payload.getBytes(), "backup.json", 10L));
        assertEquals(ErrorCodeConstants.BACKUP_TARGET_NOT_EMPTY.getCode(), e.getCode());
    }

    @Test
    void importBackup_otherTablesNotEmpty_stillRejected() {
        // 目标账本钱包为空，但 bill 表已有物理数据（原始物理行 count=1）：同样抛 BACKUP_TARGET_NOT_EMPTY
        when(backupMapper.countLedgerPhysicalData(anyLong())).thenReturn(1L);
        String payload = json("{\"wallets\":[]}");
        ServiceException e = assertThrows(ServiceException.class,
                () -> backupService.importBackup(payload.getBytes(), "backup.json", 10L));
        assertEquals(ErrorCodeConstants.BACKUP_TARGET_NOT_EMPTY.getCode(), e.getCode());
    }

    @Test
    void importBackup_emptyTarget_sameLedgerReimportRejected() {
        // 同一非空账本不允许二次导入：首次导入已产生数据后，再次对同一账本导入必须被拒绝（不再幂等合并）
        // 这里模拟"已导入过数据"的账本（原始物理行 count=1），同一备份再次导入即被拒
        when(backupMapper.countLedgerPhysicalData(anyLong())).thenReturn(1L);
        String payload = json("{\"wallets\":[{\"id\":1,\"name\":\"现金\",\"balance\":0.00,\"type\":11,\"groupType\":1}]," +
                "\"bills\":[{\"id\":10,\"ledgerId\":100,\"walletId\":1,\"categoryId\":1,\"type\":1," +
                "\"amount\":88.00,\"billTime\":\"2026-09-01 10:00:00\"}]}");
        ServiceException e = assertThrows(ServiceException.class,
                () -> backupService.importBackup(payload.getBytes(), "backup.json", 10L));
        assertEquals(ErrorCodeConstants.BACKUP_TARGET_NOT_EMPTY.getCode(), e.getCode());
    }

    // ============ bill_tag 导入防重复（最终 review 阻断） ============

    @Test
    void importBackup_billTagDuplicateInArchive_dedupNotRollback() {
        // 同一备份内两条相同 billId+tagId 关联（恶意 archive 内部重复）：只处理一次，不因唯一键回滚
        String payload = json("{\"wallets\":[{\"id\":1,\"name\":\"现金\",\"balance\":0.00,\"type\":11,\"groupType\":1}]," +
                "\"bills\":[{\"id\":10,\"ledgerId\":100,\"walletId\":1,\"categoryId\":1,\"type\":1," +
                "\"amount\":88.00,\"billTime\":\"2026-09-01 10:00:00\"}]," +
                "\"tags\":[{\"id\":7,\"ledgerId\":100,\"name\":\"餐饮\"}]," +
                "\"billTags\":[{\"billId\":10,\"tagId\":7},{\"billId\":10,\"tagId\":7}]}");
        when(walletMapper.selectOne(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(null);
        Mockito.doAnswer(inv -> {
            Wallet w = inv.getArgument(0);
            w.setId(200L);
            return 1;
        }).when(walletMapper).insert(any(Wallet.class));
        when(categoryMapper.selectById(1L)).thenReturn(new Category() {{
            setId(1L);
            setLedgerId(0L);
            setName("食品餐饮");
            setType(1);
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
        // 目标账本无活动/历史 bill_tag：selectOne 返回 null，selectDeletedByLedgerBillTag 返回 null
        when(billTagMapper.selectOne(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(null);
        when(billTagMapper.selectDeletedByLedgerBillTag(10L, 300L, 500L)).thenReturn(null);
        Mockito.doAnswer(inv -> {
            com.bitledger.pojo.BillTag bt = inv.getArgument(0);
            bt.setId(400L);
            return 1;
        }).when(billTagMapper).insert(any(com.bitledger.pojo.BillTag.class));

        com.bitledger.pojo.vo.BackupImportResultVO result =
                backupService.importBackup(payload.getBytes(), "backup.json", 10L);
        // 重复关系只插入一次
        verify(billTagMapper, Mockito.times(1)).insert(any(com.bitledger.pojo.BillTag.class));
        assertEquals(1, result.getBillTags());
    }

    @Test
    void importBackup_billTagMapsToExistingActiveRelation_skipped() {
        // 备份关联映射到目标账本已存在的活动关联（重复导入/历史已建）：跳过不重复插，不因唯一键回滚
        String payload = json("{\"wallets\":[{\"id\":1,\"name\":\"现金\",\"balance\":0.00,\"type\":11,\"groupType\":1}]," +
                "\"bills\":[{\"id\":10,\"ledgerId\":100,\"walletId\":1,\"categoryId\":1,\"type\":1," +
                "\"amount\":88.00,\"billTime\":\"2026-09-01 10:00:00\"}]," +
                "\"tags\":[{\"id\":7,\"ledgerId\":100,\"name\":\"餐饮\"}]," +
                "\"billTags\":[{\"billId\":10,\"tagId\":7}]}");
        when(walletMapper.selectOne(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(null);
        Mockito.doAnswer(inv -> {
            Wallet w = inv.getArgument(0);
            w.setId(200L);
            return 1;
        }).when(walletMapper).insert(any(Wallet.class));
        when(categoryMapper.selectById(1L)).thenReturn(new Category() {{
            setId(1L);
            setLedgerId(0L);
            setName("食品餐饮");
            setType(1);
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
        // 目标账本已存在活动关联（selectOne 命中 id=400）
        when(billTagMapper.selectOne(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class)))
                .thenReturn(new com.bitledger.pojo.BillTag() {{ setId(400L); setTagId(500L); }});

        com.bitledger.pojo.vo.BackupImportResultVO result =
                backupService.importBackup(payload.getBytes(), "backup.json", 10L);
        verify(billTagMapper, never()).insert(any(com.bitledger.pojo.BillTag.class));
        verify(billTagMapper, never()).restoreById(anyLong());
        assertEquals(0, result.getBillTags(), "活动关联已存在应跳过，不计新增");
    }

    @Test
    void importBackup_billTagMapsToExistingDeletedRelation_restoredNotInserted() {
        // 备份关联映射到目标账本已逻辑删除的历史关联行：恢复复用（deleted 置 0），不 insert，避免 uk_bill_tag 冲突
        String payload = json("{\"wallets\":[{\"id\":1,\"name\":\"现金\",\"balance\":0.00,\"type\":11,\"groupType\":1}]," +
                "\"bills\":[{\"id\":10,\"ledgerId\":100,\"walletId\":1,\"categoryId\":1,\"type\":1," +
                "\"amount\":88.00,\"billTime\":\"2026-09-01 10:00:00\"}]," +
                "\"tags\":[{\"id\":7,\"ledgerId\":100,\"name\":\"餐饮\"}]," +
                "\"billTags\":[{\"billId\":10,\"tagId\":7}]}");
        when(walletMapper.selectOne(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(null);
        Mockito.doAnswer(inv -> {
            Wallet w = inv.getArgument(0);
            w.setId(200L);
            return 1;
        }).when(walletMapper).insert(any(Wallet.class));
        when(categoryMapper.selectById(1L)).thenReturn(new Category() {{
            setId(1L);
            setLedgerId(0L);
            setName("食品餐饮");
            setType(1);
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
        // 目标账本无活动关联，但存在已逻辑删除的历史关联 id=900 → 恢复复用
        when(billTagMapper.selectOne(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(null);
        when(billTagMapper.selectDeletedByLedgerBillTag(10L, 300L, 500L)).thenReturn(
                new com.bitledger.pojo.BillTag() {{ setId(900L); }});
        when(billTagMapper.restoreById(900L)).thenReturn(1);

        com.bitledger.pojo.vo.BackupImportResultVO result =
                backupService.importBackup(payload.getBytes(), "backup.json", 10L);
        verify(billTagMapper, never()).insert(any(com.bitledger.pojo.BillTag.class));
        verify(billTagMapper).restoreById(900L);
        assertEquals(1, result.getBillTags(), "历史关联恢复复用计 1 条");
    }
}
