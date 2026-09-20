package com.bitledger.service;

import com.bitledger.pojo.bo.AiMonthlyReportBO;
import com.bitledger.pojo.bo.AiParseBillBO;
import com.bitledger.pojo.bo.AiQueryBillBO;
import com.bitledger.pojo.bo.AiRecurringSuggestBO;
import com.bitledger.pojo.bo.AiSceneReportBO;
import com.bitledger.pojo.vo.AiMonthlyReportVO;
import com.bitledger.pojo.vo.AiParseBillVO;
import com.bitledger.pojo.vo.AiQueryResultVO;
import com.bitledger.pojo.vo.AiRecurringSuggestVO;
import com.bitledger.pojo.vo.AiSceneReportVO;

/**
 * AI 自然语言查账 / 智能洞察 Service
 */
public interface AiQueryService {

    /**
     * 自然语言查账：AI 将用户问题解析为结构化查询条件（type/timeRange/categoryName/keyword），
     * 后端映射后查库返回账单与汇总，AI 不接触账单明细。
     *
     * @param queryBillBO 查账入参（ledgerId + question）
     * @return 查询结果（description 为后端模板生成，确定性零 token）
     */
    AiQueryResultVO queryBills(AiQueryBillBO queryBillBO);

    /**
     * AI 月度报告：本月/上月收支汇总 + 本月分类占比快照聚合喂给 AI，生成中文洞察报告。
     * 仅月度报告走 AI 生成文本，统计快照由后端计算返回。
     *
     * @param monthlyReportBO 月度报告入参（ledgerId + 可空 month）
     * @return 月度报告（report 为 AI 文本，含统计快照）
     */
    AiMonthlyReportVO monthlyReport(AiMonthlyReportBO monthlyReportBO);

    /**
     * 一句话记账（只预填）：AI 将一句话文本解析为结构化记账字段
     * （type/amount/billTime/walletId/categoryId/remark），后端按白名单再次校验归属，
     * 返回 VO 供前端表单预填；不创建账单、不更新余额。
     *
     * @param parseBillBO 一句话记账入参（ledgerId + text）
     * @return 解析结果（各字段缺省或不合法时返回空值，不伪造 ID）
     */
    AiParseBillVO parseBill(AiParseBillBO parseBillBO);

    /**
     * 多账本场景组合（后端算数、AI 解释）：金额/笔数/账本小计全部由后端统计层计算
     * （过滤 deleted、exclude_from_stat，只统计 type1/2），AI 仅对已聚合数字生成 3~5 句解释，
     * 不把账单明细发送给 AI；场景不持久化、不自动打标签。
     *
     * @param sceneReportBO 场景入参（ledgerIds 1~10 + start/end 左闭右开 + 可选场景名/问题）
     * @return 场景报告（含后端聚合数字 + AI summary）
     */
    AiSceneReportVO sceneReport(AiSceneReportBO sceneReportBO);

    /**
     * AI 周期发现（只建议）：后端按 type+wallet+category+规范化 remark/amount 聚合出至少 3 次候选
     * 及日期序列，推断 monthly/weekly、dayOfMonth/dayOfWeek、稳定金额等真实数字；
     * AI 仅对候选排序/生成理由，不能凭空新增候选或 ID；不自动创建规则。
     *
     * @param suggestBO 周期发现入参（ledgerId + lookbackDays + limit）
     * @return 候选列表（VO 字段可直接映射现有 RecurringRuleBO）
     */
    AiRecurringSuggestVO recurringSuggest(AiRecurringSuggestBO suggestBO);
}