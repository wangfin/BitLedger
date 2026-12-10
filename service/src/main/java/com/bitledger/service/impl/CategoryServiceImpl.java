package com.bitledger.service.impl;

import cn.hutool.core.util.StrUtil;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.mapper.BillMapper;
import com.bitledger.mapper.CategoryMapper;
import com.bitledger.mapper.LambdaQueryWrapperX;
import com.bitledger.pojo.Bill;
import com.bitledger.pojo.Category;
import com.bitledger.pojo.bo.CategoryBO;
import com.bitledger.pojo.bo.CategoryPageBO;
import com.bitledger.service.CategoryService;
import com.bitledger.service.LedgerService;
import com.bitledger.utils.PageResult;
import com.bitledger.utils.ServiceExceptionUtil;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;

/**
 * 收支分类 Service 实现
 */
@Service
public class CategoryServiceImpl implements CategoryService {

    @Resource
    private CategoryMapper categoryMapper;

    @Resource
    private BillMapper billMapper;

    @Resource
    private LedgerService ledgerService;

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public Long createCategory(CategoryBO categoryBO) {
        // 预置分类（ledgerId=0）为全局只读，禁止创建；其余账本校验归属
        if (categoryBO.getLedgerId() != null && categoryBO.getLedgerId() == 0L) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.CATEGORY_PRESET_READ_ONLY);
        }
        validateLedgerOwner(categoryBO.getLedgerId());
        // 校验父分类存在
        validateParentCategoryExists(categoryBO.getLedgerId(), categoryBO.getParentId(), categoryBO.getType());
        // 一级分类（parentId 为 null/0）不得与同 type 的启用预置一级分类（ledgerId=0, parentId=0）重名
        validatePresetNameConflict(categoryBO.getLedgerId(), categoryBO.getParentId(), categoryBO.getType(), categoryBO.getName());
        // 校验同账本级分类名称唯一
        validateNameUnique(categoryBO.getLedgerId(), categoryBO.getParentId(), categoryBO.getName(), null);
        // 插入
        Category category = new Category();
        copyToEntity(categoryBO, category);
        categoryMapper.insert(category);
        return category.getId();
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public void updateCategory(CategoryBO categoryBO) {
        // 按数据库旧记录判权：取出旧分类，校验其归属，禁止编辑全局预置分类（ledgerId=0）
        Category oldCategory = categoryMapper.selectById(categoryBO.getId());
        if (oldCategory == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.CATEGORY_NOT_EXISTS);
        }
        validateLedgerOwner(oldCategory.getLedgerId());
        // 预置分类（ledgerId=0）全局只读，禁止修改
        if (oldCategory.getLedgerId() != null && oldCategory.getLedgerId() == 0L) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.CATEGORY_PRESET_READ_ONLY);
        }
        // 请求中的 ledgerId 必须等于旧分类所属账本，防止篡改归属
        if (categoryBO.getLedgerId() != null && !Objects.equals(categoryBO.getLedgerId(), oldCategory.getLedgerId())) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.CATEGORY_PARENT_NOT_EXISTS);
        }
        // 校验父分类存在（以旧分类所属账本为上下文）
        validateParentCategoryExists(oldCategory.getLedgerId(), categoryBO.getParentId(), categoryBO.getType());
        // 一级分类（parentId 为 null/0）或改名后成为一级分类：不得与同 type 的启用预置一级分类重名
        validatePresetNameConflict(oldCategory.getLedgerId(), categoryBO.getParentId(), categoryBO.getType(), categoryBO.getName());
        // 校验同账本级分类名称唯一（排除自身）
        validateNameUnique(oldCategory.getLedgerId(), categoryBO.getParentId(), categoryBO.getName(), categoryBO.getId());
        // 更新（保留旧分类所属账本）
        Category update = new Category();
        copyToEntity(categoryBO, update);
        update.setLedgerId(oldCategory.getLedgerId());
        categoryMapper.updateById(update);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public void deleteCategory(Long id) {
        // 先查出分类以校验归属（不复用只判存在的 validateCategoryExists，因为要用到 ledgerId）
        Category category = categoryMapper.selectById(id);
        if (category == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.CATEGORY_NOT_EXISTS);
        }
        // 预置分类（ledgerId=0）全局只读，禁止删除；自定义分类校验归属当前用户
        if (category.getLedgerId() != null && category.getLedgerId() == 0L) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.CATEGORY_PRESET_READ_ONLY);
        }
        validateLedgerOwner(category.getLedgerId());
        // 校验该分类下无关联账单（防止产生"未分类"脏数据）
        Long billCount = billMapper.selectCount(new LambdaQueryWrapperX<Bill>()
                .eq(Bill::getCategoryId, id));
        if (billCount != null && billCount > 0) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.CATEGORY_HAS_BILLS);
        }
        // 删除
        categoryMapper.deleteById(id);
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public Category getCategory(Long id) {
        Category category = categoryMapper.selectById(id);
        if (category == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.CATEGORY_NOT_EXISTS);
        }
        // 预置分类（ledgerId=0）全局可读，跳过归属校验
        validateLedgerOwner(category.getLedgerId());
        return category;
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public PageResult<Category> getCategoryPage(CategoryPageBO pageBO) {
        Long ledgerId = pageBO.getLedgerId();
        // ledgerId=0 时表示只查全局预置分类（无需归属校验）；其余账本维度必须校验归属
        if (ledgerId != null && ledgerId != 0) {
            ledgerService.validateLedgerOwner(ledgerId);
        }
        // 只返回"预置分类（ledgerId=0）+ 已校验归属的当前账本私有分类"，杜绝跨用户全量泄漏
        LambdaQueryWrapperX<Category> wrapper = new LambdaQueryWrapperX<>();
        wrapper.and(w -> {
            w.eq(Category::getLedgerId, 0L);
            if (ledgerId != null && ledgerId != 0) {
                w.or().eq(Category::getLedgerId, ledgerId);
            }
        });
        wrapper.eqIfPresent(Category::getType, pageBO.getType());
        wrapper.eqIfPresent(Category::getParentId, pageBO.getParentId());
        wrapper.orderByAsc(Category::getSort);
        wrapper.orderByDesc(Category::getId);
        return categoryMapper.selectPage(pageBO, wrapper);
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public List<Category> getCategoryList(Long ledgerId) {
        // 列表同样必须带账本维度：只返回"预置 + 已校验归属的当前账本"，无账本维度时抛出异常
        if (ledgerId == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.CATEGORY_PARENT_NOT_EXISTS);
        }
        ledgerService.validateLedgerOwner(ledgerId);
        LambdaQueryWrapperX<Category> wrapper = new LambdaQueryWrapperX<>();
        wrapper.and(w -> {
            w.eq(Category::getLedgerId, 0L);
            w.or().eq(Category::getLedgerId, ledgerId);
        });
        wrapper.orderByAsc(Category::getSort);
        wrapper.orderByDesc(Category::getId);
        return categoryMapper.selectList(wrapper);
    }

    private void validateLedgerOwner(Long ledgerId) {
        // 预置分类（ledgerId=0）全局只读/可用，跳过归属校验；其余账本校验归属当前用户
        if (ledgerId == null || ledgerId == 0) {
            return;
        }
        ledgerService.validateLedgerOwner(ledgerId);
    }

    private void validateParentCategoryExists(Long ledgerId, Long parentId, Integer type) {
        // parentId 为 null 或 0 时表示一级分类，无需校验
        if (parentId == null || parentId == 0) {
            return;
        }
        // 父分类不存在则抛出异常
        Category parent = categoryMapper.selectById(parentId);
        if (parent == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.CATEGORY_PARENT_NOT_EXISTS);
        }
        // 父分类需属于同一账本，否则视为非法父分类
        if (parent.getLedgerId() != null && !Objects.equals(parent.getLedgerId(), ledgerId)) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.CATEGORY_PARENT_NOT_EXISTS);
        }
        // 二级分类类型必须与父分类类型一致
        if (parent.getType() != null && !Objects.equals(parent.getType(), type)) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.CATEGORY_TYPE_PARENT_MISMATCH);
        }
    }

    /**
     * 一级分类防复发：当创建/更新的分类为一级分类（parentId 为 null/0）时，
     * 拒绝与「同 type、启用（status=0）、ledgerId=0、parentId=0 的预置一级分类」重名。
     * <p>仅精确名称匹配，不做近似/模糊名称匹配器；不同 type 允许同名；预置分类本身仍只读。
     * <p>二级分类（parentId&gt;0）不适用（预置同名二级属于不同父级，允许）。
     */
    private void validatePresetNameConflict(Long ledgerId, Long parentId, Integer type, String name) {
        if (StrUtil.isBlank(name)) {
            return;
        }
        Long parentIdValue = parentId == null ? 0L : parentId;
        // 仅一级分类需要防预置重名（创建一级 / 更新为一级 / 一级改名）
        if (parentIdValue != 0L) {
            return;
        }
        // 查启用（status=0）的预置一级分类（ledgerId=0, parentId=0）
        Category preset = categoryMapper.selectOne(new LambdaQueryWrapperX<Category>()
                .eq(Category::getLedgerId, 0L)
                .eq(Category::getParentId, 0L)
                .eq(Category::getName, name)
                .eq(Category::getStatus, 0));
        if (preset != null && Objects.equals(preset.getType(), type)) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.CATEGORY_PRESET_NAME_CONFLICT);
        }
    }

    private void validateNameUnique(Long ledgerId, Long parentId, String name, Long excludeId) {
        // 名称为空时无需校验
        if (StrUtil.isBlank(name)) {
            return;
        }
        // 父分类为 null 时按 0（一级分类）处理
        Long parentIdValue = parentId == null ? 0L : parentId;
        // 同账本、同父分类下名称不可重复；excludeId 用于修改时排除自身
        Category category = categoryMapper.selectOne(new LambdaQueryWrapperX<Category>()
                .eq(Category::getLedgerId, ledgerId)
                .eq(Category::getParentId, parentIdValue)
                .eq(Category::getName, name)
                .ne(excludeId != null, Category::getId, excludeId));
        if (category != null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.CATEGORY_NAME_EXISTS);
        }
    }

    private void copyToEntity(CategoryBO categoryBO, Category category) {
        // 将入参拷贝到实体，父分类为 null 时默认置为 0（一级分类）
        category.setId(categoryBO.getId());
        category.setLedgerId(categoryBO.getLedgerId());
        category.setParentId(categoryBO.getParentId() == null ? 0L : categoryBO.getParentId());
        category.setName(categoryBO.getName());
        category.setType(categoryBO.getType());
        category.setIcon(categoryBO.getIcon());
        category.setSort(categoryBO.getSort());
        category.setStatus(categoryBO.getStatus());
    }

}