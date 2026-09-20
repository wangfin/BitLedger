package com.bitledger.service.impl;

import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.mapper.CategoryMapper;
import com.bitledger.pojo.Category;
import com.bitledger.service.LedgerService;
import com.bitledger.utils.ServiceException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 账单 Excel 导入上传大小限制回归测试（非备份上传限额补丁）
 * <p>超限文件必须在解析前拒绝（20MB）：preview/import 两个入口的 validateFile 最前做 byte[] 二次校验，
 * 不触发文件解析（解析失败会走 IMPORT_PARSE_FAIL，此处应为 IMPORT_FILE_TOO_LARGE）。
 * <p>icon 安全继承回归：新建私有分类只继承「唯一非空候选」的 icon，歧义/无匹配保持空，绝不改 type/父子。
 */
class BillImportExportServiceImplTest {

    private BillImportExportServiceImpl service;
    private CategoryMapper categoryMapper;

    @BeforeEach
    void setUp() {
        service = new BillImportExportServiceImpl();
        // 纯单测无 Spring/DB：预初始化 MP lambda 列名缓存，使 LambdaQueryWrapperX 构造不抛异常
        initLambdaCache(Category.class);
        categoryMapper = Mockito.mock(CategoryMapper.class);
        // validateFile 在 ledger 归属校验之后；注入 mock ledgerService（默认返回成功，不干扰大小校验）
        inject(service, "ledgerService", Mockito.mock(LedgerService.class));
        inject(service, "categoryMapper", categoryMapper);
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

    /**
     * 纯单测无 Spring 容器：预初始化 MyBatis-Plus 的 lambda 列名缓存
     */
    private static void initLambdaCache(Class<?>... entities) {
        try {
            com.baomidou.mybatisplus.core.MybatisConfiguration configuration =
                    new com.baomidou.mybatisplus.core.MybatisConfiguration();
            org.apache.ibatis.builder.MapperBuilderAssistant assistant =
                    new org.apache.ibatis.builder.MapperBuilderAssistant(configuration, "");
            for (Class<?> clazz : entities) {
                com.baomidou.mybatisplus.core.metadata.TableInfoHelper.initTableInfo(assistant, clazz);
            }
        } catch (Exception e) {
            throw new IllegalStateException("MP lambda cache init failed", e);
        }
    }

    @SuppressWarnings("unchecked")
    private <T> T invokePrivate(String name, Class<?>[] paramTypes, Object... args) {
        try {
            Method m = BillImportExportServiceImpl.class.getDeclaredMethod(name, paramTypes);
            m.setAccessible(true);
            return (T) m.invoke(service, args);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private Category preset(Long id, Long parentId, String name, Integer type, String icon) {
        Category c = new Category();
        c.setId(id);
        c.setLedgerId(0L);
        c.setParentId(parentId);
        c.setName(name);
        c.setType(type);
        c.setIcon(icon);
        return c;
    }

    @Test
    void previewImport_fileOver20MB_rejectedBeforeParse() {
        // 超过 20MB：抛 IMPORT_FILE_TOO_LARGE（而非 IMPORT_PARSE_FAIL，证明在解析前拒绝）
        byte[] tooLarge = new byte[20 * 1024 * 1024 + 1];
        ServiceException e = assertThrows(ServiceException.class,
                () -> service.previewImport(tooLarge, "test.xlsx", 10L));
        assertEquals(ErrorCodeConstants.IMPORT_FILE_TOO_LARGE.getCode(), e.getCode());
    }

    @Test
    void importBills_fileOver20MB_rejectedBeforeParse() {
        // 正式导入同样在解析前拒绝
        byte[] tooLarge = new byte[20 * 1024 * 1024 + 1];
        ServiceException e = assertThrows(ServiceException.class,
                () -> service.importBills(tooLarge, "test.xls", 10L));
        assertEquals(ErrorCodeConstants.IMPORT_FILE_TOO_LARGE.getCode(), e.getCode());
    }

    @Test
    void previewImport_emptyFile_stillRejected() {
        // 保持既有空校验：空文件仍抛 IMPORT_FILE_EMPTY
        ServiceException e = assertThrows(ServiceException.class,
                () -> service.previewImport(new byte[0], "test.xlsx", 10L));
        assertEquals(ErrorCodeConstants.IMPORT_FILE_EMPTY.getCode(), e.getCode());
    }

    @Test
    void findPresetIcon_level1Exact_uniqueIconInherited() {
        // 一级精确：同 type/name/parent=0 预置唯一非空 icon → 继承
        when(categoryMapper.selectList(any())).thenReturn(
                Collections.singletonList(preset(1L, 0L, "购物", 1, "gouwu")));
        String icon = invokePrivate("findPresetIcon",
                new Class[]{Integer.class, String.class, Long.class}, 1, "购物", 0L);
        assertEquals("gouwu", icon);
    }

    @Test
    void findPresetSubIcon_parentScoped_onlyUnderSameTypeTop() {
        // 二级父约束：先按同 type 预置一级父，再在该父下匹配同 type/name
        when(categoryMapper.selectList(any()))
                .thenReturn(Collections.singletonList(preset(1L, 0L, "购物", 1, "gouwu"))) // 一级父
                .thenReturn(Collections.singletonList(preset(2L, 1L, "拼多多", 1, "gouwu"))); // 父下二级
        String icon = invokePrivate("findPresetSubIcon",
                new Class[]{Integer.class, String.class, String.class}, 1, "购物", "拼多多");
        assertEquals("gouwu", icon);
    }

    @Test
    void findPresetSubIcon_crossType_uniqueIconInherited() {
        // 精确层级无结果 → 跨 type 同名预置复用，仅当非空候选唯一（拼多多→gouwu）
        when(categoryMapper.selectList(any()))
                .thenReturn(Collections.singletonList(preset(1L, 0L, "购物", 1, "gouwu"))) // 一级父
                .thenReturn(Collections.emptyList()) // 父下无该二级
                .thenReturn(Collections.singletonList(preset(3L, 0L, "拼多多", 2, "gouwu"))); // 跨 type 同名
        String icon = invokePrivate("findPresetSubIcon",
                new Class[]{Integer.class, String.class, String.class}, 1, "购物", "拼多多");
        assertEquals("gouwu", icon);
    }

    @Test
    void findPresetSubIcon_crossType_multipleIcons_staysEmpty() {
        // 跨 type 同名预置多个不同 icon → 歧义，保持空，严禁 select first 掩盖
        when(categoryMapper.selectList(any()))
                .thenReturn(Collections.singletonList(preset(1L, 0L, "购物", 1, "gouwu")))
                .thenReturn(Collections.emptyList())
                .thenReturn(Arrays.asList(preset(3L, 0L, "拼多多", 2, "gouwu"), preset(4L, 0L, "拼多多", 2, "cha")));
        String icon = invokePrivate("findPresetSubIcon",
                new Class[]{Integer.class, String.class, String.class}, 1, "购物", "拼多多");
        assertEquals("", icon);
    }

    @Test
    void findPresetIcon_noMatch_staysEmpty() {
        // 无匹配候选 → 保持空
        when(categoryMapper.selectList(any())).thenReturn(Collections.emptyList());
        String icon = invokePrivate("findPresetIcon",
                new Class[]{Integer.class, String.class, Long.class}, 1, "不存在的分类", 0L);
        assertEquals("", icon);
    }

    @Test
    void findPresetSubIcon_noExactAndNoCrossType_staysEmpty() {
        // 精确层级与跨 type 均无候选 → 保持空
        when(categoryMapper.selectList(any()))
                .thenReturn(Collections.emptyList()) // 无同 type 一级父
                .thenReturn(Collections.emptyList()); // 无同名跨 type 预置
        String icon = invokePrivate("findPresetSubIcon",
                new Class[]{Integer.class, String.class, String.class}, 1, "购物", "拼多多");
        assertEquals("", icon);
    }

    @Test
    void findPresetSubIcon_multipleParentChildren_mixedIcons_staysEmpty() {
        // 多个同名一级父分类下的子候选 icon 不同 → 歧义保持空
        // 阻断「遇首个父下非空 icon 即 return」的回归（不得 select first 掩盖）
        // 同时固化：有精确候选歧义时绝不跨 type——即使跨 type 同名候选唯一 icon，也保持空
        when(categoryMapper.selectList(any()))
                .thenReturn(Arrays.asList(preset(1L, 0L, "购物", 1, "gouwu"), preset(5L, 0L, "购物", 1, "gouwu"))) // 两个一级父
                .thenReturn(Collections.singletonList(preset(2L, 1L, "拼多多", 1, "gouwu")))  // 父1 下
                .thenReturn(Collections.singletonList(preset(6L, 5L, "拼多多", 1, "cha")));   // 父2 下（不同 icon）
        // 注意：不再 stub 跨 type selectList；若实现错误地跨 type，会命中默认空而非唯一 icon，仍应保持空断言
        String icon = invokePrivate("findPresetSubIcon",
                new Class[]{Integer.class, String.class, String.class}, 1, "购物", "拼多多");
        assertEquals("", icon);
    }

    @Test
    void findPresetSubIcon_exactMultipleIcons_uniqueCrossTypeIcon_staysEmpty() {
        // 有精确候选但非空 icon 歧义（多个不同值）→ 直接返回空，绝不进入跨 type fallback
        // 跨 type 同名预置唯一 icon（gouwu）也不得覆盖精确歧义
        when(categoryMapper.selectList(any()))
                .thenReturn(Collections.singletonList(preset(1L, 0L, "购物", 1, "gouwu")))  // 一级父
                .thenReturn(Arrays.asList(preset(2L, 1L, "拼多多", 1, "gouwu"), preset(3L, 1L, "拼多多", 1, "cha"))) // 父下歧义
                .thenReturn(Collections.singletonList(preset(4L, 0L, "拼多多", 2, "gouwu"))); // 跨 type 唯一（不应被使用）
        String icon = invokePrivate("findPresetSubIcon",
                new Class[]{Integer.class, String.class, String.class}, 1, "购物", "拼多多");
        assertEquals("", icon);
    }

    @Test
    void findPresetSubIcon_exactAllEmpty_noCrossType() {
        // 精确候选存在但全部为空 → 返回空，不跨 type（避免已有精确分类被跨 type 覆盖）
        when(categoryMapper.selectList(any()))
                .thenReturn(Collections.singletonList(preset(1L, 0L, "购物", 1, "gouwu")))  // 一级父
                .thenReturn(Collections.singletonList(preset(2L, 1L, "拼多多", 1, "")))      // 父下精确候选（icon 为空）
                .thenReturn(Collections.singletonList(preset(4L, 0L, "拼多多", 2, "gouwu"))); // 跨 type 唯一（不应被使用）
        String icon = invokePrivate("findPresetSubIcon",
                new Class[]{Integer.class, String.class, String.class}, 1, "购物", "拼多多");
        assertEquals("", icon);
    }

    @Test
    void createPrivateCategory_insertsTopAndChild_withSafeInheritedIcon() throws Exception {
        // 真实创建路径（非 dryRun）：经反射调用 createPrivateCategory，捕获 insert 的一级/二级 Category，
        // 断言 icon/type/ledgerId/parentId 均正确、且只设置 icon 不改父子语义
        // findPresetIcon(一级) → findPresetSubIcon(topPresets) → findPresetSubIcon(父下二级)
        when(categoryMapper.selectList(any()))
                .thenReturn(Collections.singletonList(preset(1L, 0L, "购物", 1, "gouwu"))) // 一级 icon
                .thenReturn(Collections.singletonList(preset(1L, 0L, "购物", 1, "gouwu"))) // 二级：一级父
                .thenReturn(Collections.singletonList(preset(2L, 1L, "拼多多", 1, "gouwu"))); // 二级：父下
        // insert 按名称回填自增 id（模拟 MyBatis-Plus 自增回填），使 child.parentId 可断言
        Mockito.doAnswer(inv -> {
            Category c = inv.getArgument(0);
            c.setId("购物".equals(c.getName()) ? 100L : 200L);
            return 1;
        }).when(categoryMapper).insert(Mockito.<Category>any());

        Object ctx = newImportContext(false, 77L);
        // createPrivateCategory 返回二级分类（child）
        Category child = invokePrivate("createPrivateCategory",
                new Class[]{Integer.class, String.class, String.class, importContextClass()},
                1, "购物", "拼多多", ctx);
        // 二级断言
        assertEquals(200L, child.getId());
        assertEquals(77L, child.getLedgerId());
        assertEquals(100L, child.getParentId()); // = 一级分类 id（insert 回填）
        assertEquals(1, child.getType());
        assertEquals("gouwu", child.getIcon());
        assertEquals("拼多多", child.getName());
        // 一级/二级 insert 均被捕获并断言（顺序：先一级后二级）
        ArgumentCaptor<Category> captor = ArgumentCaptor.forClass(Category.class);
        verify(categoryMapper, Mockito.times(2)).insert(captor.capture());
        List<Category> inserted = captor.getAllValues();
        Category top = inserted.get(0);
        assertEquals(100L, top.getId());
        assertEquals(77L, top.getLedgerId());
        assertEquals(0L, top.getParentId());
        assertEquals(1, top.getType());
        assertEquals("gouwu", top.getIcon());
        assertEquals("购物", top.getName());
    }

    private Class<?> importContextClass() throws Exception {
        return Class.forName("com.bitledger.service.impl.BillImportExportServiceImpl$ImportContext");
    }

    private Object newImportContext(boolean dryRun, Long ledgerId) throws Exception {
        Constructor<?> ctor = importContextClass().getDeclaredConstructor(boolean.class, Long.class);
        ctor.setAccessible(true);
        return ctor.newInstance(dryRun, ledgerId);
    }
}
