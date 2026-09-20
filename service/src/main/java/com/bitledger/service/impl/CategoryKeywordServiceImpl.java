package com.bitledger.service.impl;

import cn.hutool.core.util.StrUtil;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.mapper.CategoryMapper;
import com.bitledger.mapper.CategoryKeywordMapper;
import com.bitledger.mapper.LambdaQueryWrapperX;
import com.bitledger.pojo.Category;
import com.bitledger.pojo.CategoryKeyword;
import com.bitledger.pojo.bo.CategoryKeywordBO;
import com.bitledger.pojo.vo.CategoryKeywordVO;
import com.bitledger.service.CategoryKeywordService;
import com.bitledger.service.LedgerService;
import com.bitledger.utils.ServiceExceptionUtil;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 分类关键词映射 Service 实现
 */
@Service
public class CategoryKeywordServiceImpl implements CategoryKeywordService {

    @Resource
    private CategoryKeywordMapper categoryKeywordMapper;

    @Resource
    private CategoryMapper categoryMapper;

    @Resource
    private LedgerService ledgerService;

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public Long createCategoryKeyword(CategoryKeywordBO categoryKeywordBO) {
        // 校验账本归属
        ledgerService.validateLedgerOwner(categoryKeywordBO.getLedgerId());
        // 校验映射分类存在且属于该账本
        validateCategoryMatch(categoryKeywordBO.getLedgerId(), categoryKeywordBO.getCategoryId());
        // 校验同账本关键词唯一
        validateKeywordUnique(categoryKeywordBO.getLedgerId(), categoryKeywordBO.getKeyword(), null);
        // 优先复用/恢复已逻辑删除的历史同名行（避免删除后无法重建），无则新插入
        CategoryKeyword deleted = categoryKeywordMapper.selectDeletedByLedgerKeyword(
                categoryKeywordBO.getLedgerId(), categoryKeywordBO.getKeyword());
        if (deleted != null) {
            categoryKeywordMapper.restoreById(deleted.getId(), categoryKeywordBO.getCategoryId(),
                    categoryKeywordBO.getSort() == null ? 0 : categoryKeywordBO.getSort());
            return deleted.getId();
        }
        // 插入
        CategoryKeyword entity = new CategoryKeyword();
        entity.setLedgerId(categoryKeywordBO.getLedgerId());
        entity.setKeyword(categoryKeywordBO.getKeyword());
        entity.setCategoryId(categoryKeywordBO.getCategoryId());
        entity.setSort(categoryKeywordBO.getSort() == null ? 0 : categoryKeywordBO.getSort());
        categoryKeywordMapper.insert(entity);
        return entity.getId();
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public void updateCategoryKeyword(CategoryKeywordBO categoryKeywordBO) {
        // 校验规则存在
        CategoryKeyword entity = validateExists(categoryKeywordBO.getId());
        // 校验账本归属（取规则原 ledgerId）
        ledgerService.validateLedgerOwner(entity.getLedgerId());
        // 校验映射分类存在且属于该账本
        validateCategoryMatch(entity.getLedgerId(), categoryKeywordBO.getCategoryId());
        // 校验同账本关键词唯一（排除自身）
        validateKeywordUnique(entity.getLedgerId(), categoryKeywordBO.getKeyword(), categoryKeywordBO.getId());
        // 更新
        CategoryKeyword update = new CategoryKeyword();
        update.setId(categoryKeywordBO.getId());
        update.setKeyword(categoryKeywordBO.getKeyword());
        update.setCategoryId(categoryKeywordBO.getCategoryId());
        update.setSort(categoryKeywordBO.getSort() == null ? 0 : categoryKeywordBO.getSort());
        categoryKeywordMapper.updateById(update);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public void deleteCategoryKeyword(Long id) {
        // 先查出规则以校验归属（需要 ledgerId）
        CategoryKeyword entity = categoryKeywordMapper.selectById(id);
        if (entity == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.CATEGORY_KEYWORD_NOT_EXISTS);
        }
        // 校验账本归属
        ledgerService.validateLedgerOwner(entity.getLedgerId());
        // 删除
        categoryKeywordMapper.deleteById(id);
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public List<CategoryKeywordVO> getCategoryKeywordList(Long ledgerId) {
        // 校验账本归属
        ledgerService.validateLedgerOwner(ledgerId);
        List<CategoryKeyword> list = categoryKeywordMapper.selectList(
                new LambdaQueryWrapperX<CategoryKeyword>()
                        .eq(CategoryKeyword::getLedgerId, ledgerId)
                        .orderByAsc(CategoryKeyword::getSort)
                        .orderByAsc(CategoryKeyword::getId));
        // 批量取分类（一次 IN 查询，替代逐条 selectById 的 N+1）
        Map<Long, Category> categoryMap = queryCategoriesByIds(list);
        List<CategoryKeywordVO> result = new ArrayList<>();
        for (CategoryKeyword k : list) {
            CategoryKeywordVO vo = new CategoryKeywordVO();
            vo.setId(k.getId());
            vo.setLedgerId(k.getLedgerId());
            vo.setKeyword(k.getKeyword());
            vo.setCategoryId(k.getCategoryId());
            vo.setSort(k.getSort());
            // 填充分类名/类型（预置或本账本私有，可能已删则置空）
            Category category = k.getCategoryId() == null ? null : categoryMap.get(k.getCategoryId());
            if (category != null) {
                vo.setCategoryName(category.getName());
                vo.setCategoryType(category.getType());
            }
            result.add(vo);
        }
        return result;
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public Category matchByKeyword(Long ledgerId, String remark, Integer billType) {
        // 备注为空直接返回
        if (StrUtil.isBlank(remark)) {
            return null;
        }
        // 查当前账本全部规则，按 sort asc、id asc 排序
        List<CategoryKeyword> list = categoryKeywordMapper.selectList(
                new LambdaQueryWrapperX<CategoryKeyword>()
                        .eq(CategoryKeyword::getLedgerId, ledgerId)
                        .orderByAsc(CategoryKeyword::getSort)
                        .orderByAsc(CategoryKeyword::getId));
        if (list.isEmpty()) {
            return null;
        }
        // 批量取分类（一次 IN 查询，替代命中规则的逐条 selectById 的 N+1）
        Map<Long, Category> categoryMap = queryCategoriesByIds(list);
        // 大小写不敏感、子串匹配；命中规则但分类类型与账单类型不一致则跳过继续
        String remarkLower = remark.toLowerCase();
        for (CategoryKeyword k : list) {
            if (StrUtil.isBlank(k.getKeyword())) {
                continue;
            }
            if (!remarkLower.contains(k.getKeyword().toLowerCase())) {
                continue;
            }
            Category category = k.getCategoryId() == null ? null : categoryMap.get(k.getCategoryId());
            if (category == null) {
                continue;
            }
            // 校验分类类型与账单类型一致；不一致跳过该规则
            if (billType != null && !billType.equals(category.getType())) {
                continue;
            }
            return category;
        }
        return null;
    }

    /**
     * 收集规则引用的分类 id 并批量查询（去重；无引用时跳过查询），供规则列表/关键词命中复用
     */
    private Map<Long, Category> queryCategoriesByIds(List<CategoryKeyword> list) {
        java.util.Set<Long> ids = new java.util.HashSet<>();
        for (CategoryKeyword k : list) {
            if (k.getCategoryId() != null) {
                ids.add(k.getCategoryId());
            }
        }
        if (ids.isEmpty()) {
            return java.util.Collections.emptyMap();
        }
        // MP 内置 selectByIds 批量查询（自动带逻辑删除过滤），替代逐条 selectById 的 N+1
        List<Category> categories = categoryMapper.selectByIds(ids);
        Map<Long, Category> map = new java.util.HashMap<>();
        for (Category c : categories) {
            map.put(c.getId(), c);
        }
        return map;
    }

    /**
     * 校验规则存在并返回
     */
    private CategoryKeyword validateExists(Long id) {
        CategoryKeyword entity = categoryKeywordMapper.selectById(id);
        if (entity == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.CATEGORY_KEYWORD_NOT_EXISTS);
        }
        return entity;
    }

    /**
     * 校验同账本关键词唯一
     */
    private void validateKeywordUnique(Long ledgerId, String keyword, Long excludeId) {
        if (StrUtil.isBlank(keyword)) {
            return;
        }
        LambdaQueryWrapperX<CategoryKeyword> wrapper = new LambdaQueryWrapperX<>();
        wrapper.eq(CategoryKeyword::getLedgerId, ledgerId);
        wrapper.eq(CategoryKeyword::getKeyword, keyword);
        // 仅更新时排除自身；新增（excludeId 为空）不加排他条件，避免生成 id <> null 恒不命中
        if (excludeId != null) {
            wrapper.ne(CategoryKeyword::getId, excludeId);
        }
        CategoryKeyword exist = categoryKeywordMapper.selectOne(wrapper);
        if (exist != null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.CATEGORY_KEYWORD_NAME_EXISTS);
        }
    }

    /**
     * 校验映射分类存在且属于该账本（预置分类 ledgerId=0 任意账本可用）
     */
    private void validateCategoryMatch(Long ledgerId, Long categoryId) {
        Category category = categoryMapper.selectById(categoryId);
        if (category == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.CATEGORY_KEYWORD_CATEGORY_NOT_MATCH);
        }
        // 预置分类（ledgerId=0）全局可用；否则分类必须属于本账本
        if (category.getLedgerId() != null && category.getLedgerId() != 0
                && !ledgerId.equals(category.getLedgerId())) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.CATEGORY_KEYWORD_CATEGORY_NOT_MATCH);
        }
    }
}