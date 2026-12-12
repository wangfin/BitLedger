import { get, post } from '@/utils/request'

/**
 * 统计报表相关接口
 * 后端：GET /stats/category-summary、GET /stats/trend、GET /stats/summary
 */

/**
 * 统计分类收支占比
 * @param {Object} params { ledgerId, type, billTimeStart, billTimeEnd }
 *     注：type 1支出 2收入，为空默认 1（支出）
 * @returns {Promise<Array>} StatsCategorySummaryVO[]: { categoryId, categoryName, categoryIcon, totalAmount, billCount, ratio }
 */
export function getCategorySummary(params = {}) {
  return get('/stats/category-summary', params)
}

/**
 * 统计标签收支占比
 * @param {Object} params { ledgerId, type, billTimeStart, billTimeEnd }
 *     注：type 1支出 2收入，为空默认 1（支出）；一账单多标签金额分别计入各标签，占比之和可大于 100%
 * @returns {Promise<Array>} StatsTagSummaryVO[]: { tagId, tagName, totalAmount, billCount, ratio }
 */
export function getTagSummary(params = {}) {
  return get('/stats/tag-summary', params)
}

/**
 * 统计收支趋势
 * @param {Object} params { ledgerId, billTimeStart, billTimeEnd }
 * @param {String} granularity 统计粒度（day 按日、month 按月）
 * @returns {Promise<Array>} StatsTrendVO[]: { period, expenseAmount, incomeAmount }
 */
export function getStatsTrend(params = {}, granularity) {
  return get('/stats/trend', { ...params, granularity })
}

/**
 * 统计区间收支汇总
 * @param {Object} params { ledgerId, billTimeStart, billTimeEnd }
 * @returns {Promise<Object>} StatsSummaryVO: { totalExpense, totalIncome, balance }
 */
export function getStatsSummary(params = {}) {
  return get('/stats/summary', params)
}

/**
 * 日均收支
 * @param {Object} params { ledgerId, start, end } start/end = yyyy-MM-dd HH:mm:ss
 * @returns {Promise<Object>} DailyAverageVO: { avgExpense, avgIncome, days }
 */
export function getDailyAverage(params = {}) {
  return get('/stats/daily-average', params)
}

/**
 * 日历月视图
 * @param {Object} params { ledgerId, month } month=yyyy-MM
 * @returns {Promise<Object>} CalendarMonthVO: { month, totalExpense, totalIncome, balance, days:[{date, expenseAmount, incomeAmount}] }
 */
export function getCalendarMonth(params = {}) {
  return get('/stats/calendar-month', params)
}

/**
 * 多账本查看范围日历月视图（只读）
 * @param {Object} data { scope:'ALL'|'SELECTED', ledgerIds?:String[], month:'yyyy-MM' }
 *   ALL 不得携带 ledgerIds；SELECTED 必须非空且为当前用户启用账本。
 * @returns {Promise<Object>} { month, scope, ledgerIds, ledgers, amountsAvailable, totalExpense, totalIncome, balance, days }
 */
export function getCalendarMonthScope(data = {}) {
  return post('/stats/calendar-month/scope', data)
}

/**
 * 多账本查看范围整页统计（只读）
 * @param {Object} data { scope:'ALL'|'SELECTED', ledgerIds?:String[], billTimeStart, billTimeEnd, granularity:'day'|'month' }
 * @returns {Promise<Object>} 一次返回 summary/trend/dailyAverage/categoryExpense/categoryIncome/tagExpense/tagIncome
 */
export function getStatsScope(data = {}) {
  return post('/stats/scope', data)
}

/**
 * 区间大额支出 Top N（仅支出账单）
 * @param {Object} params { ledgerId, billTimeStart, billTimeEnd, limit }
 * @returns {Promise<Array>} StatsTopExpenseVO[]: { billId, billTime, amount, categoryName, walletName }
 */
export function getTopExpenses(params = {}) {
  return get('/stats/top-expenses', params)
}

/**
 * 首页头部月汇总
 * @param {Object} params { ledgerId, month? } month 缺省为当前月（yyyy-MM）
 * @returns {Promise<Object>} HomeSummaryVO: { totalExpense, totalIncome, balance, budgetRemain, hasBudget }
 *   口径与统计报表一致：仅 type 1/2，过滤 excludeFromStat=1，月起止左闭右开
 */
export function getHomeSummary(params = {}) {
  return get('/stats/home-summary', params)
}