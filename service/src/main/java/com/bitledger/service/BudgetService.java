package com.bitledger.service;

import com.bitledger.pojo.Budget;
import com.bitledger.pojo.bo.BudgetBO;
import com.bitledger.pojo.vo.BudgetMonthVO;

/**
 * 预算 Service
 */
public interface BudgetService {

    /**
     * 创建预算
     *
     * @param bo 预算创建入参
     * @return 新建预算的编号
     */
    Long createBudget(BudgetBO bo);

    /**
     * 更新预算
     *
     * @param bo 预算更新入参（id 必填）
     */
    void updateBudget(BudgetBO bo);

    /**
     * 删除预算
     *
     * @param id 预算编号
     */
    void deleteBudget(Long id);

    /**
     * 获得预算
     *
     * @param id 预算编号
     * @return 预算实体，不存在时返回 null
     */
    Budget getBudget(Long id);

    /**
     * 获得某账本某月预算进度
     *
     * @param ledgerId 账本编号
     * @param month    预算月份（格式 yyyy-MM）
     * @return 预算月汇总
     */
    BudgetMonthVO getMonthProgress(Long ledgerId, String month);

}