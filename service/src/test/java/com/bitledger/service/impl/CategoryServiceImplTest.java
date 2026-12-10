package com.bitledger.service.impl;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.mapper.BillMapper;
import com.bitledger.mapper.CategoryMapper;
import com.bitledger.pojo.Category;
import com.bitledger.pojo.bo.CategoryBO;
import com.bitledger.service.LedgerService;
import com.bitledger.utils.ServiceException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 分类 Service 安全语义回归测试（第 1/2 批收尾：预置分类只读 + 按旧记录判权）
 */
class CategoryServiceImplTest {

    private CategoryServiceImpl categoryService;
    private CategoryMapper categoryMapper;
    private BillMapper billMapper;
    private LedgerService ledgerService;

    @BeforeEach
    void setUp() {
        // 纯单测无 Spring/DB：预初始化 MP lambda 列名缓存（让 Wrapper.getTargetSql() 可渲染列名）
        initLambdaCache(Category.class);
        categoryService = new CategoryServiceImpl();
        categoryMapper = Mockito.mock(CategoryMapper.class);
        billMapper = Mockito.mock(BillMapper.class);
        ledgerService = Mockito.mock(LedgerService.class);
        inject(categoryService, "categoryMapper", categoryMapper);
        inject(categoryService, "billMapper", billMapper);
        inject(categoryService, "ledgerService", ledgerService);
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

    private static void inject(Object target, String field, Object value) {
        try {
            java.lang.reflect.Field f = target.getClass().getDeclaredField(field);
            f.setAccessible(true);
            f.set(target, value);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private Category preset(long id) {
        Category c = new Category();
        c.setId(id);
        c.setLedgerId(0L);
        c.setParentId(0L);
        c.setName("食品餐饮");
        c.setType(1);
        return c;
    }

    private Category privateCategory(long id, long ledgerId) {
        Category c = new Category();
        c.setId(id);
        c.setLedgerId(ledgerId);
        c.setParentId(0L);
        c.setName("自定义");
        c.setType(1);
        return c;
    }

    @Test
    void updatePresetCategory_rejected() {
        // 预置分类（ledgerId=0）只读：禁止 update
        when(categoryMapper.selectById(1L)).thenReturn(preset(1L));
        CategoryBO bo = new CategoryBO();
        bo.setId(1L);
        bo.setLedgerId(0L);
        bo.setName("改名");
        bo.setType(1);
        ServiceException e = assertThrows(ServiceException.class, () -> categoryService.updateCategory(bo));
        assertEquals(ErrorCodeConstants.CATEGORY_PRESET_READ_ONLY.getCode(), e.getCode());
        verify(categoryMapper, never()).updateById(Mockito.<Category>any());
    }

    @Test
    void deletePresetCategory_rejected() {
        when(categoryMapper.selectById(1L)).thenReturn(preset(1L));
        ServiceException e = assertThrows(ServiceException.class, () -> categoryService.deleteCategory(1L));
        assertEquals(ErrorCodeConstants.CATEGORY_PRESET_READ_ONLY.getCode(), e.getCode());
        verify(categoryMapper, never()).deleteById(Mockito.any());
    }

    @Test
    void updateCategory_checksOwnershipOnOldRecord() {
        // update 按数据库旧记录判权：他人私有分类不可改
        when(categoryMapper.selectById(1L)).thenReturn(privateCategory(1L, 99L));
        when(ledgerService.validateLedgerOwner(99L)).thenThrow(
                com.bitledger.utils.ServiceExceptionUtil.exception(com.bitledger.utils.GlobalErrorCodeConstants.FORBIDDEN));
        CategoryBO bo = new CategoryBO();
        bo.setId(1L);
        bo.setLedgerId(99L);
        bo.setName("改名");
        bo.setType(1);
        ServiceException e = assertThrows(ServiceException.class, () -> categoryService.updateCategory(bo));
        assertEquals(com.bitledger.utils.GlobalErrorCodeConstants.FORBIDDEN.getCode(), e.getCode());
    }

    @Test
    void updateCategory_ledgerIdInRequestMustEqualOldLedger() {
        // 请求 ledgerId 与旧分类不一致时拒绝，防止篡改归属
        when(categoryMapper.selectById(1L)).thenReturn(privateCategory(1L, 10L));
        CategoryBO bo = new CategoryBO();
        bo.setId(1L);
        bo.setLedgerId(99L);
        bo.setName("改名");
        bo.setType(1);
        ServiceException e = assertThrows(ServiceException.class, () -> categoryService.updateCategory(bo));
        assertEquals(ErrorCodeConstants.CATEGORY_PARENT_NOT_EXISTS.getCode(), e.getCode());
    }

    @Test
    void createCategory_presetLedgerRejected() {
        // 禁止创建预置分类（ledgerId=0）
        CategoryBO bo = new CategoryBO();
        bo.setLedgerId(0L);
        bo.setName("新预置");
        bo.setType(1);
        ServiceException e = assertThrows(ServiceException.class, () -> categoryService.createCategory(bo));
        assertEquals(ErrorCodeConstants.CATEGORY_PRESET_READ_ONLY.getCode(), e.getCode());
    }

    @Test
    void getCategoryList_requiresLedgerId() {
        // 列表不得全量跨用户：无 ledgerId 拒绝
        ServiceException e = assertThrows(ServiceException.class, () -> categoryService.getCategoryList(null));
        assertEquals(ErrorCodeConstants.CATEGORY_PARENT_NOT_EXISTS.getCode(), e.getCode());
    }

    @Test
    void deletePrivateCategoryWithBills_rejected() {
        when(categoryMapper.selectById(1L)).thenReturn(privateCategory(1L, 10L));
        when(billMapper.selectCount(Mockito.any(Wrapper.class))).thenReturn(1L);
        ServiceException e = assertThrows(ServiceException.class, () -> categoryService.deleteCategory(1L));
        assertEquals(ErrorCodeConstants.CATEGORY_HAS_BILLS.getCode(), e.getCode());
    }

    // ==================== 一级分类防预置重名 ====================

    /**
     * 构造预置一级分类（ledgerId=0, parentId=0, status=0, type 由参数决定）
     */
    private Category presetLevelOne(long id, int type, String name) {
        Category c = new Category();
        c.setId(id);
        c.setLedgerId(0L);
        c.setParentId(0L);
        c.setName(name);
        c.setType(type);
        c.setStatus(0);
        return c;
    }

    private Category privateParent(long id, long ledgerId) {
        Category c = new Category();
        c.setId(id);
        c.setLedgerId(ledgerId);
        c.setParentId(0L);
        c.setName("私有父级");
        c.setType(1);
        c.setStatus(0);
        return c;
    }

    /**
     * 预设分类防重名查询（含 status 条件）与同账本级名称唯一查询（不含 status）需区分返回。
     * 依据 SQL 片段是否含 status 判断：preset 冲突查询带 status=0，name-unique 不带。
     */
    private void stubSelectOne(Category presetResult, Category nameUniqueResult) {
        when(categoryMapper.selectOne(Mockito.any(Wrapper.class))).thenAnswer(inv -> {
            Wrapper<Category> w = inv.getArgument(0);
            return w.getTargetSql().contains("status") ? presetResult : nameUniqueResult;
        });
    }

    /**
     * insert 时回填自增 id（模拟 MP 主键回填）
     */
    private void stubInsertBackfill(long id) {
        Mockito.doAnswer(inv -> {
            Category c = inv.getArgument(0);
            c.setId(id);
            return 1;
        }).when(categoryMapper).insert(Mockito.any(Category.class));
    }

    private CategoryBO levelOneBO(long ledgerId, String name, int type) {
        CategoryBO bo = new CategoryBO();
        bo.setLedgerId(ledgerId);
        bo.setParentId(0L);
        bo.setName(name);
        bo.setType(type);
        return bo;
    }

    @Test
    void createPrivateLevelOne_sameTypeAsPresetName_rejected() {
        // 创建私有一级分类，与启用预置一级分类（同 type=1 支出）重名 → 拒绝
        stubSelectOne(presetLevelOne(1L, 1, "食品餐饮"), null);
        CategoryBO bo = levelOneBO(10L, "食品餐饮", 1);
        ServiceException e = assertThrows(ServiceException.class, () -> categoryService.createCategory(bo));
        assertEquals(ErrorCodeConstants.CATEGORY_PRESET_NAME_CONFLICT.getCode(), e.getCode());
        verify(categoryMapper, never()).insert(Mockito.<Category>any());
    }

    @Test
    void createPrivateLevelOne_differentTypeSameName_allowed() {
        // 不同 type（私有收入 2 vs 预置支出 1）同名一级：允许
        stubSelectOne(presetLevelOne(1L, 1, "食品餐饮"), null);
        stubInsertBackfill(9L);
        CategoryBO bo = levelOneBO(10L, "食品餐饮", 2);
        Long id = categoryService.createCategory(bo);
        assertNotNull(id);
        verify(categoryMapper).insert(Mockito.<Category>any());
    }

    @Test
    void createPrivateLevelOne_presetNotEnabled_allowed() {
        // 预置同名但已关闭（status=1）→ 防重名查询不命中（selectOne 返回 null）：允许创建
        stubSelectOne(null, null);
        stubInsertBackfill(9L);
        CategoryBO bo = levelOneBO(10L, "食品餐饮", 1);
        Long id = categoryService.createCategory(bo);
        assertNotNull(id);
        verify(categoryMapper).insert(Mockito.<Category>any());
    }

    @Test
    void updatePrivateCategory_toLevelOneSameNameAsPreset_rejected() {
        // 把私有分类更新为一级分类且与启用预置同名 → 拒绝
        when(categoryMapper.selectById(1L)).thenReturn(privateCategory(1L, 10L));
        stubSelectOne(presetLevelOne(1L, 1, "食品餐饮"), null);
        CategoryBO bo = new CategoryBO();
        bo.setId(1L);
        bo.setLedgerId(10L);
        bo.setParentId(0L);
        bo.setName("食品餐饮");
        bo.setType(1);
        ServiceException e = assertThrows(ServiceException.class, () -> categoryService.updateCategory(bo));
        assertEquals(ErrorCodeConstants.CATEGORY_PRESET_NAME_CONFLICT.getCode(), e.getCode());
        verify(categoryMapper, never()).updateById(Mockito.<Category>any());
    }

    @Test
    void updatePrivateLevelOne_renameToPresetName_rejected() {
        // 私有一级分类改名成启用预置同名 → 拒绝
        when(categoryMapper.selectById(1L)).thenReturn(privateCategory(1L, 10L));
        stubSelectOne(presetLevelOne(1L, 1, "食品餐饮"), null);
        CategoryBO bo = new CategoryBO();
        bo.setId(1L);
        bo.setLedgerId(10L);
        bo.setParentId(0L);
        bo.setName("食品餐饮");
        bo.setType(1);
        ServiceException e = assertThrows(ServiceException.class, () -> categoryService.updateCategory(bo));
        assertEquals(ErrorCodeConstants.CATEGORY_PRESET_NAME_CONFLICT.getCode(), e.getCode());
    }

    @Test
    void createPrivateLevelTwo_sameNameAsPreset_allowed() {
        // 二级分类不适用防预置重名（父分类非 0）：预置二级同名允许
        when(categoryMapper.selectById(50L)).thenReturn(privateParent(50L, 10L)); // 私有父分类
        stubSelectOne(null, null);
        stubInsertBackfill(9L);
        CategoryBO bo = new CategoryBO();
        bo.setLedgerId(10L);
        bo.setParentId(50L);
        bo.setName("三餐"); // 与预置二级 21「三餐」同名
        bo.setType(1);
        Long id = categoryService.createCategory(bo);
        assertNotNull(id);
        verify(categoryMapper).insert(Mockito.<Category>any());
    }
}
