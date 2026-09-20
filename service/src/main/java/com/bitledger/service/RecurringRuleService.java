package com.bitledger.service;

import com.bitledger.pojo.bo.RecurringRuleBO;
import com.bitledger.pojo.vo.RecurringRuleVO;

import java.time.LocalDate;
import java.util.List;

/**
 * 周期记账规则 Service
 */
public interface RecurringRuleService {

    /**
     * 创建周期规则
     *
     * @param recurringRuleBO 入参
     * @return 新建规则编号
     */
    Long createRecurringRule(RecurringRuleBO recurringRuleBO);

    /**
     * 更新周期规则
     *
     * @param recurringRuleBO 入参（id 必填）
     */
    void updateRecurringRule(RecurringRuleBO recurringRuleBO);

    /**
     * 删除周期规则
     *
     * @param id 规则编号
     */
    void deleteRecurringRule(Long id);

    /**
     * 获得周期规则
     *
     * @param id 规则编号
     * @return 规则 VO，不存在时抛出异常
     */
    RecurringRuleVO getRecurringRule(Long id);

    /**
     * 获得某账本下的周期规则列表（不分页，全量）
     *
     * @param ledgerId 账本编号
     * @return 规则列表（含钱包名、分类名）
     */
    List<RecurringRuleVO> getRecurringRuleList(Long ledgerId);

    /**
     * 为某规则在指定触发日期生成账单（内部受控路径：定时任务与 HTTP trigger 共用）。
     * <p>HTTP 入口（RecurringRuleController.trigger）在调用前必须先做规则归属校验；
     * 定时任务直接调用（无登录态），由本方法按规则 ledgerId 注入对应账本 owner 上下文。
     *
     * @param ruleId  规则编号
     * @param dueDate 触发日期
     * @return 新账单编号；该期次已存在返回 null
     */
    Long generateBill(Long ruleId, LocalDate dueDate);

    /**
     * 扫描全部规则，为指定日期命中触发条件的规则生成账单（定时任务用，单条失败不影响其它）
     *
     * @param date 触发日期
     */
    void scanAndGenerate(LocalDate date);

    /**
     * 校验规则存在且归属当前登录用户（HTTP 触发入口用，防止越权生成他人规则账单）
     *
     * @param id 规则编号
     */
    void validateRuleOwner(Long id);

}