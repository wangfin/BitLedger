package com.bitledger.service.impl;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.mapper.BudgetMapper;
import com.bitledger.mapper.CategoryMapper;
import com.bitledger.pojo.Budget;
import com.bitledger.pojo.Category;
import com.bitledger.pojo.bo.BudgetBO;
import com.bitledger.service.LedgerService;
import com.bitledger.utils.ServiceException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 预算 Service 安全语义回归测试（第 1/2 批收尾：重复校验 + 分类归属）
 */
class BudgetServiceImplTest {

    private BudgetServiceImpl budgetService;
    private BudgetMapper budgetMapper;
    private CategoryMapper categoryMapper;
    private LedgerService ledgerService;

    @BeforeEach
    void setUp() {
        budgetService = new BudgetServiceImpl();
        budgetMapper = Mockito.mock(BudgetMapper.class);
        categoryMapper = Mockito.mock(CategoryMapper.class);
        ledgerService = Mockito.mock(LedgerService.class);
        inject(budgetService, "budgetMapper", budgetMapper);
        inject(budgetService, "categoryMapper", categoryMapper);
        inject(budgetService, "ledgerService", ledgerService);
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

    private BudgetBO bo(Long categoryId) {
        BudgetBO bo = new BudgetBO();
        bo.setLedgerId(10L);
        bo.setMonth("2026-09");
        bo.setAmount(new BigDecimal("1000.00"));
        bo.setCategoryId(categoryId);
        return bo;
    }

    @Test
    void createBudget_duplicateRejected() {
        // 新增重复预算：仅 excludeId 非空才加 ne（新增不加），重复记录应被拦截
        when(categoryMapper.selectById(1L)).thenReturn(new Category() {{
            setId(1L);
            setLedgerId(0L);
            setName("食品餐饮");
            setType(1);
        }});
        when(budgetMapper.selectOne(any(Wrapper.class))).thenReturn(new Budget());
        ServiceException e = assertThrows(ServiceException.class, () -> budgetService.createBudget(bo(1L)));
        assertEquals(ErrorCodeConstants.BUDGET_MONTH_EXISTS.getCode(), e.getCode());
        verify(budgetMapper, never()).insert(any(Budget.class));
    }

    @Test
    void createBudget_categoryFromOtherLedgerRejected() {
        // 预算关联分类必须是预置（ledgerId=0）或当前账本私有；他人账本分类拒绝
        when(categoryMapper.selectById(1L)).thenReturn(new Category() {{
            setId(1L);
            setLedgerId(99L); // 他人账本
            setName("他人分类");
            setType(1);
        }});
        ServiceException e = assertThrows(ServiceException.class, () -> budgetService.createBudget(bo(1L)));
        assertEquals(ErrorCodeConstants.RECORD_LEDGER_MISMATCH.getCode(), e.getCode());
    }

    @Test
    void createBudget_presetCategoryAllowed() {
        // 预置分类（ledgerId=0）允许
        when(categoryMapper.selectById(1L)).thenReturn(new Category() {{
            setId(1L);
            setLedgerId(0L);
            setName("食品餐饮");
            setType(1);
        }});
        when(budgetMapper.selectOne(any(Wrapper.class))).thenReturn(null);
        budgetService.createBudget(bo(1L));
        verify(budgetMapper).insert(any(Budget.class));
    }

    @Test
    void createBudget_ledgerCategoryAllowed() {
        // 当前账本私有分类允许
        when(categoryMapper.selectById(1L)).thenReturn(new Category() {{
            setId(1L);
            setLedgerId(10L);
            setName("自有");
            setType(1);
        }});
        when(budgetMapper.selectOne(any(Wrapper.class))).thenReturn(null);
        budgetService.createBudget(bo(1L));
        verify(budgetMapper).insert(any(Budget.class));
    }

    @Test
    void createBudget_zeroCategoryWholeLedgerAllowed() {
        // categoryId=0 整账本预算：跳过分类校验
        when(budgetMapper.selectOne(any(Wrapper.class))).thenReturn(null);
        budgetService.createBudget(bo(null));
        verify(budgetMapper).insert(any(Budget.class));
    }

    @Test
    void createBudget_restoreDeletedRowInsteadOfInsert() {
        // 存在同自然键已逻辑删除历史行时：复用恢复该行，不再 insert（保证每自然键至多一条物理记录）
        when(categoryMapper.selectById(1L)).thenReturn(new Category() {{
            setId(1L);
            setLedgerId(0L);
            setName("食品餐饮");
            setType(1);
        }});
        when(budgetMapper.selectOne(any(Wrapper.class))).thenReturn(null);
        Budget deleted = new Budget();
        deleted.setId(50L);
        when(budgetMapper.selectDeletedByLedgerMonthCategory(10L, "2026-09", 1L)).thenReturn(deleted);
        Long id = budgetService.createBudget(bo(1L));
        assertEquals(50L, id.longValue());
        verify(budgetMapper).restoreById(any(Budget.class));
        verify(budgetMapper, never()).insert(any(Budget.class));
    }

    @Test
    void createDeleteRecreateDelete_keepsSingleRowPerNaturalKey() {
        // 模拟"创建-删-恢复-再删"服务行为：restore-or-insert 保证同自然键至多一条物理记录，
        // 第二次逻辑删不会因含 deleted 唯一键产生"两条删除行"冲突。
        when(categoryMapper.selectById(1L)).thenReturn(new Category() {{
            setId(1L);
            setLedgerId(0L);
            setName("食品餐饮");
            setType(1);
        }});
        when(budgetMapper.selectOne(any(Wrapper.class))).thenReturn(null);
        // 第一次创建：无删除行 → insert，回填 id
        Mockito.doAnswer(inv -> {
            Budget b = inv.getArgument(0);
            b.setId(50L);
            return 1;
        }).when(budgetMapper).insert(any(Budget.class));
        Long id1 = budgetService.createBudget(bo(1L));
        assertEquals(50L, id1.longValue());
        // 删除：逻辑删
        Budget active = new Budget();
        active.setId(50L);
        active.setLedgerId(10L);
        when(budgetMapper.selectById(50L)).thenReturn(active);
        budgetService.deleteBudget(50L);
        verify(budgetMapper).deleteById(50L);
        // 再次创建：存在删除行 → 恢复（复用同一物理行，不新增）
        when(budgetMapper.selectDeletedByLedgerMonthCategory(10L, "2026-09", 1L)).thenReturn(
                new Budget() {{ setId(50L); }});
        Long id2 = budgetService.createBudget(bo(1L));
        assertEquals(50L, id2.longValue(), "恢复复用同一物理行，id 不变");
        verify(budgetMapper, Mockito.times(1)).insert(any(Budget.class));
        // 再次删除：逻辑删（单行，不会因含 deleted 唯一键冲突）
        when(budgetMapper.selectById(50L)).thenReturn(active);
        budgetService.deleteBudget(50L);
        verify(budgetMapper, Mockito.times(2)).deleteById(50L);
    }

    @Test
    void updateBudget_targetKeyHasDeletedRow_restoresItAndDeletesCurrent() {
        // 更新到"已存在删除行"的目标自然键时：恢复历史行并逻辑删当前行，避免同键多行
        Budget current = new Budget();
        current.setId(50L);
        current.setLedgerId(10L);
        current.setMonth("2026-09");
        current.setCategoryId(1L);
        when(budgetMapper.selectById(50L)).thenReturn(current);
        when(categoryMapper.selectById(2L)).thenReturn(new Category() {{
            setId(2L);
            setLedgerId(0L);
            setName("购物消费");
            setType(1);
        }});
        when(budgetMapper.selectOne(any(Wrapper.class))).thenReturn(null);
        // 目标自然键（2026-10, category=2）存在删除行
        Budget deletedTarget = new Budget();
        deletedTarget.setId(60L);
        when(budgetMapper.selectDeletedByLedgerMonthCategory(10L, "2026-10", 2L)).thenReturn(deletedTarget);

        BudgetBO updateBo = new BudgetBO();
        updateBo.setId(50L);
        updateBo.setLedgerId(10L);
        updateBo.setMonth("2026-10");
        updateBo.setAmount(new BigDecimal("500.00"));
        updateBo.setCategoryId(2L);
        budgetService.updateBudget(updateBo);

        verify(budgetMapper).restoreById(any(Budget.class));
        verify(budgetMapper).deleteById(50L);
        verify(budgetMapper, never()).updateById(any(Budget.class));
    }
}
