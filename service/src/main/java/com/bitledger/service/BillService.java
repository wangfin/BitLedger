package com.bitledger.service;

import com.bitledger.pojo.Bill;
import com.bitledger.pojo.bo.BillBatchDeleteBO;
import com.bitledger.pojo.bo.BillBatchUpdateCategoryBO;
import com.bitledger.pojo.bo.BillBO;
import com.bitledger.pojo.bo.BillCalendarDayScopeBO;
import com.bitledger.pojo.bo.BillPageBO;
import com.bitledger.pojo.bo.BillPageScopeBO;
import com.bitledger.pojo.vo.BillCalendarDayScopeVO;
import com.bitledger.pojo.vo.BillPageScopeVO;
import com.bitledger.pojo.vo.BillDailyGroupVO;
import com.bitledger.pojo.vo.BillTemplateVO;
import com.bitledger.utils.PageResult;

import java.util.List;
import java.util.Set;

/**
 * 收支账单 Service
 */
public interface BillService {

    /**
     * 创建账单，并联动更新对应钱包余额（支出减、收入加）
     *
     * @param billBO 账单创建入参
     * @return 新建账单的编号
     */
    Long createBill(BillBO billBO);

    /**
     * 批量账单确认内部受控路径：保留 sourceType=2（导入），其余走普通账单创建校验/余额联动。
     *
     * @param billBO 账单创建入参
     * @return 新建账单的编号
     */
    Long createImportedBill(BillBO billBO);

    /**
     * 周期记账内部受控路径：按规则生成账单，服务端覆盖 sourceType=4（周期记账）、
     * recurringRuleId/recurringPeriod 由规则驱动填充，不信任调用方传入值。
     *
     * @param billBO 账单创建入参（recurringRuleId/recurringPeriod 会被强制覆盖）
     * @return 新建账单的编号
     */
    Long createRecurringBill(BillBO billBO);

    /**
     * 更新账单，并联动调整对应钱包余额（含新旧钱包不同的场景）
     *
     * @param billBO 账单更新入参（id 必填）
     */
    void updateBill(BillBO billBO);

    /**
     * 删除账单，并联动回滚对应钱包余额
     *
     * @param id 账单编号
     */
    void deleteBill(Long id);

    /**
     * 批量删除账单（单事务、先全量预校验再执行副作用；ID 稳定排序后逐行 FOR UPDATE 锁定）。
     * <p>整批成功或整批回滚：任一笔账单不满足删除条件（不存在/跨账本/特殊类型/退款链/已退款原支出）
     * 即整批拒绝，不产生任何余额/删除/附件副作用。退款记录（type=7）允许删除。
     *
     * @param batchBO 批量删除入参（ledgerId + billIds，billIds 非空、去重且最多 100）
     * @return 实际删除账单数量（等于 billIds.size()）
     */
    int deleteBillBatch(BillBatchDeleteBO batchBO);

    /**
     * 批量修改账单分类（单事务、先全量预校验再执行；ID 稳定排序后逐行 FOR UPDATE 锁定）。
     * <p>仅允许 type=1/2 收支账单且同批次必须同类型、同账本；目标分类必须可用于当前账本
     * （预置 ledgerId=0 或当前账本私有）、未删除启用、type 与账单一致；
     * 特殊类型账单（3-7）整批拒绝；只更新 categoryId，不动余额/金额/时间/钱包。
     *
     * @param batchBO 批量改分类入参（ledgerId + billIds + categoryId，billIds 非空、去重且最多 100）
     * @return 实际更新账单数量（等于 billIds.size()）
     */
    int updateBillCategoryBatch(BillBatchUpdateCategoryBO batchBO);

    /**
     * 获得账单
     *
     * @param id 账单编号
     * @return 账单实体，不存在时返回 null
     */
    Bill getBill(Long id);

    /**
     * 获得账单分页
     *
     * @param pageBO 账单分页查询入参
     * @return 账单分页结果
     */
    PageResult<Bill> getBillPage(BillPageBO pageBO);

    /**
     * 获得某账本某月的按日分组账单流（每日含收/支小计与账单列表）
     *
     * @param ledgerId 账本编号
     * @param month    月份（格式 yyyy-MM）
     * @return 按日分组账单列表，日期倒序、日内按 billTime 倒序
     */
    List<BillDailyGroupVO> getDailyGroup(Long ledgerId, String month);

    /**
     * 获得多账本某日全天账单明细（ALL 或固定自选范围）。
     * <p>区间为当日 00:00:00 至次日 00:00:00 左闭右开；明细保留特殊类型与不计收支账单，
     * 按 billTime 倒序 + id 倒序全局稳定分页；日小计与总数统计全天，不只当前页。
     * 仅普通收支且计入统计的账单参与小计；转账展示但不计入收支，不做跨账本配对或抵消。
     * 参与小计的账单关联钱包存在非人民币/未知币种时，日小计明确不可用（返回 null），明细仍保留。
     *
     * @param scopeBO 多账本范围 + 日期 + 分页
     * @return 多账本全天账单明细
     */
    BillCalendarDayScopeVO getCalendarDayScope(BillCalendarDayScopeBO scopeBO);

    /**
     * 获得跨账本只读账单流；范围由服务端解析，分页使用全局稳定游标。
     *
     * @param scopeBO 范围、筛选、排他时间上界及游标
     * @return 当前页账单及首屏筛选元数据
     */
    BillPageScopeVO getBillPageScope(BillPageScopeBO scopeBO);

    /**
     * 退款：复制原账单，type=7，amount 取反，钱包加回 delta=原 amount.abs()
     *
     * @param id 原账单编号
     * @return 新账单编号
     */
    Long refundBill(Long id);

    /**
     * 获取"模板记账"候选：取最近 50 条支出账单的去重组合（remark 为主键）
     *
     * @param ledgerId 账本编号
     * @return 模板候选列表（最多 20 条）
     */
    List<BillTemplateVO> listTemplates(Long ledgerId);

    /**
     * 查询一组原账单 id 中哪些已被退款（bill 表存在 type=7 且 remark 匹配"退款-原账单[id]"的记录）
     *
     * @param sourceIds 原账单编号集合
     * @return 已退款的原账单编号集合
     */
    Set<Long> listRefundedSourceIds(List<Long> sourceIds);

}
