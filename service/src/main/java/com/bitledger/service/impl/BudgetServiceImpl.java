package com.bitledger.service.impl;

import cn.hutool.core.util.StrUtil;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.mapper.BudgetMapper;
import com.bitledger.mapper.CategoryMapper;
import com.bitledger.mapper.LambdaQueryWrapperX;
import com.bitledger.pojo.Budget;
import com.bitledger.pojo.Category;
import com.bitledger.pojo.bo.BudgetBO;
import com.bitledger.pojo.vo.BudgetMonthVO;
import com.bitledger.pojo.vo.BudgetProgressVO;
import com.bitledger.service.BudgetService;
import com.bitledger.service.LedgerService;
import com.bitledger.utils.LocalDateTimeUtils;
import com.bitledger.utils.ServiceExceptionUtil;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * 预算 Service 实现
 */
@Service
public class BudgetServiceImpl implements BudgetService {

    @Resource
    private BudgetMapper budgetMapper;

    @Resource
    private LedgerService ledgerService;

    @Resource
    private CategoryMapper categoryMapper;

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public Long createBudget(BudgetBO bo) {
        // 校验账本归属
        ledgerService.validateLedgerOwner(bo.getLedgerId());
        // 分类编号为空默认置 0（整账本预算）
        Long categoryId = bo.getCategoryId() == null ? 0L : bo.getCategoryId();
        // 校验关联分类为预置分类（ledgerId=0）或当前账本私有分类
        validateCategoryMatch(bo.getLedgerId(), categoryId);
        // 校验同账本同月同分类预算唯一（仅 excludeId 非空才加 ne）
        validateMonthUnique(bo.getLedgerId(), bo.getMonth(), categoryId, null);
        // 复用/恢复同自然键历史逻辑删除行（保证每个自然键至多一条物理记录，避免含 deleted 唯一键二次逻辑删冲突）
        Budget deleted = budgetMapper.selectDeletedByLedgerMonthCategory(bo.getLedgerId(), bo.getMonth(), categoryId);
        if (deleted != null) {
            Budget restore = new Budget();
            restore.setId(deleted.getId());
            restore.setMonth(bo.getMonth());
            restore.setAmount(bo.getAmount());
            restore.setCategoryId(categoryId);
            budgetMapper.restoreById(restore);
            return restore.getId();
        }
        // 插入
        Budget budget = new Budget();
        budget.setLedgerId(bo.getLedgerId());
        budget.setMonth(bo.getMonth());
        budget.setAmount(bo.getAmount());
        budget.setCategoryId(categoryId);
        budgetMapper.insert(budget);
        return budget.getId();
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public void updateBudget(BudgetBO bo) {
        // 校验存在
        Budget budget = budgetMapper.selectById(bo.getId());
        if (budget == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BUDGET_NOT_EXISTS);
        }
        // 校验所属账本归属（用实体的 ledgerId，防止篡改归属）
        ledgerService.validateLedgerOwner(budget.getLedgerId());
        // 分类编号为空默认置 0
        Long categoryId = bo.getCategoryId() == null ? 0L : bo.getCategoryId();
        // 校验关联分类为预置分类或当前账本私有分类
        validateCategoryMatch(budget.getLedgerId(), categoryId);
        // 校验同账本同月同分类预算唯一（排除自身）
        validateMonthUnique(budget.getLedgerId(), bo.getMonth(), categoryId, bo.getId());
        // 目标自然键存在历史删除行（非自身）时：恢复该历史行并逻辑删当前行，
        // 保证同自然键至多一条物理记录（避免二次逻辑删时含 deleted 唯一键冲突）
        Budget deleted = budgetMapper.selectDeletedByLedgerMonthCategory(budget.getLedgerId(), bo.getMonth(), categoryId);
        if (deleted != null) {
            Budget restore = new Budget();
            restore.setId(deleted.getId());
            restore.setMonth(bo.getMonth());
            restore.setAmount(bo.getAmount());
            restore.setCategoryId(categoryId);
            budgetMapper.restoreById(restore);
            budgetMapper.deleteById(budget.getId());
            return;
        }
        // 更新
        Budget update = new Budget();
        update.setId(bo.getId());
        update.setMonth(bo.getMonth());
        update.setAmount(bo.getAmount());
        update.setCategoryId(categoryId);
        budgetMapper.updateById(update);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public void deleteBudget(Long id) {
        // 查出预算以校验归属（不复用只判存在的 get，因为要用到 ledgerId）
        Budget budget = budgetMapper.selectById(id);
        if (budget == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BUDGET_NOT_EXISTS);
        }
        ledgerService.validateLedgerOwner(budget.getLedgerId());
        budgetMapper.deleteById(id);
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public Budget getBudget(Long id) {
        Budget budget = budgetMapper.selectById(id);
        if (budget == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BUDGET_NOT_EXISTS);
        }
        ledgerService.validateLedgerOwner(budget.getLedgerId());
        return budget;
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public BudgetMonthVO getMonthProgress(Long ledgerId, String month) {
        // 校验账本归属
        ledgerService.validateLedgerOwner(ledgerId);
        // 解析月份为 LocalDate，并转换为左闭右开区间 [月初, 下月1号 00:00:00)
        LocalDate monthDate = parseMonth(month);
        LocalDateTime monthStart = monthDate.withDayOfMonth(1).atStartOfDay();
        LocalDateTime nextMonthStart = monthDate.plusMonths(1).atStartOfDay();

        // 查该账本该月全部预算（整账本 category_id=0 一条 + 各分类若干条）
        List<Budget> budgets = budgetMapper.selectList(new LambdaQueryWrapperX<Budget>()
                .eq(Budget::getLedgerId, ledgerId)
                .eq(Budget::getMonth, month));

        // 组装月汇总
        BudgetMonthVO result = new BudgetMonthVO();
        result.setMonth(month);
        List<BudgetProgressVO> categoryList = new ArrayList<>();
        BudgetProgressVO totalVO = null;
        boolean hasBudget = !budgets.isEmpty();
        for (Budget budget : budgets) {
            BudgetProgressVO progress = buildProgressVO(budget, monthStart, nextMonthStart);
            if (budget.getCategoryId() != null && budget.getCategoryId() > 0) {
                categoryList.add(progress);
            } else {
                totalVO = progress;
            }
        }
        result.setTotalVO(totalVO);
        result.setCategoryList(categoryList);
        result.setHasBudget(hasBudget);
        // 当月该账本全部支出总额（整账本无预算时用于展示）
        result.setTotalSpentAmount(getOrZero(budgetMapper.selectSpentTotal(ledgerId, monthStart, nextMonthStart)));
        return result;
    }

    /**
     * 组装单条预算进度 VO
     */
    private BudgetProgressVO buildProgressVO(Budget budget, LocalDateTime monthStart, LocalDateTime nextMonthStart) {
        BigDecimal budgetAmount = budget.getAmount();
        Long categoryId = budget.getCategoryId() == null ? 0L : budget.getCategoryId();
        // 统计该分类 / 整账本当月已支出
        BigDecimal spentAmount;
        if (categoryId > 0) {
            spentAmount = getOrZero(budgetMapper.selectSpentByCategory(budget.getLedgerId(), categoryId, monthStart, nextMonthStart));
        } else {
            spentAmount = getOrZero(budgetMapper.selectSpentTotal(budget.getLedgerId(), monthStart, nextMonthStart));
        }
        // 剩余 = 预算 - 支出
        BigDecimal remainAmount = budgetAmount.subtract(spentAmount);
        // 比例 = spent / budget，scale 4 HALF_UP；预算 0 时比例取 0
        BigDecimal ratio = budgetAmount.compareTo(BigDecimal.ZERO) > 0
                ? spentAmount.divide(budgetAmount, 4, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;
        boolean overBudget = spentAmount.compareTo(budgetAmount) > 0;

        BudgetProgressVO vo = new BudgetProgressVO();
        vo.setBudgetId(budget.getId());
        vo.setMonth(budget.getMonth());
        vo.setCategoryId(categoryId);
        // 整账本预算分类名为空串，分类预算查分类名（无则空串）
        vo.setCategoryName(categoryId > 0 ? getCategoryName(categoryId) : "");
        vo.setBudgetAmount(budgetAmount);
        vo.setSpentAmount(spentAmount);
        vo.setRemainAmount(remainAmount);
        vo.setRatio(ratio);
        vo.setOverBudget(overBudget);
        return vo;
    }

    /**
     * 校验同账本同月同分类预算唯一；excludeId 仅修改时非空才加 ne，避免生成 id <> null 恒假
     */
    private void validateMonthUnique(Long ledgerId, String month, Long categoryId, Long excludeId) {
        LambdaQueryWrapperX<Budget> wrapper = new LambdaQueryWrapperX<>();
        wrapper.eq(Budget::getLedgerId, ledgerId);
        wrapper.eq(Budget::getMonth, month);
        wrapper.eq(Budget::getCategoryId, categoryId);
        // 新增（excludeId 为空）不加排他条件
        if (excludeId != null) {
            wrapper.ne(Budget::getId, excludeId);
        }
        Budget budget = budgetMapper.selectOne(wrapper);
        if (budget != null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BUDGET_MONTH_EXISTS);
        }
    }

    /**
     * 校验关联分类为预置分类（ledgerId=0）或当前账本私有分类；整账本预算（categoryId=0）跳过
     */
    private void validateCategoryMatch(Long ledgerId, Long categoryId) {
        if (categoryId == null || categoryId == 0L) {
            return;
        }
        Category category = categoryMapper.selectById(categoryId);
        if (category == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.CATEGORY_NOT_EXISTS);
        }
        // 预置分类全局可用；否则必须属于当前账本
        if (category.getLedgerId() != null && category.getLedgerId() != 0L
                && !Objects.equals(category.getLedgerId(), ledgerId)) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.RECORD_LEDGER_MISMATCH);
        }
    }

    /**
     * 解析 yyyy-MM 月份为 LocalDate；格式非法时抛出统计时间错误
     */
    private LocalDate parseMonth(String month) {
        try {
            return LocalDate.parse(month + "-01", DateTimeFormatter.ofPattern("yyyy-MM-dd"));
        } catch (DateTimeParseException e) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.STATS_TIME_RANGE_INVALID);
        }
    }

    /**
     * 按分类编号查询分类名，无则返回空串
     */
    private String getCategoryName(Long categoryId) {
        if (categoryId == null || categoryId <= 0) {
            return "";
        }
        Category category = categoryMapper.selectById(categoryId);
        return category == null || StrUtil.isBlank(category.getName()) ? "" : category.getName();
    }

    private BigDecimal getOrZero(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

}