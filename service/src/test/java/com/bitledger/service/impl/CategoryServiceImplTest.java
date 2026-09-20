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
        categoryService = new CategoryServiceImpl();
        categoryMapper = Mockito.mock(CategoryMapper.class);
        billMapper = Mockito.mock(BillMapper.class);
        ledgerService = Mockito.mock(LedgerService.class);
        inject(categoryService, "categoryMapper", categoryMapper);
        inject(categoryService, "billMapper", billMapper);
        inject(categoryService, "ledgerService", ledgerService);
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
}
