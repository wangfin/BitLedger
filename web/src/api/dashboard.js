import { get, post } from '@/utils/request.js'

/**
 * 数据卡片相关接口
 * 后端：GET /dashboard/bundle、POST /dashboard/cards/update、GET /dashboard/cards/list
 */

/**
 * 获取 dashboard 10 真实 + 5 占位的 bundle（首页嵌入 + 管理页用）
 * @param {Number} ledgerId 账本 id
 * @returns {Promise<Object>} DashboardBundleVO:
 *   { monthBudget, budgetWarning, monthExpense, monthIncome, today, last7, categoryPie,
 *     calendarHeatmap, leaderboard, categoryCompare, enabledCodes }
 */
export function getDashboardBundle(ledgerId) {
  return get('/dashboard/bundle', { ledgerId })
}

/**
 * 启用/禁用卡片
 * @param {Object} bo { ledgerId, items: [{ cardCode, enabled }] }
 * @returns {Promise<Boolean>}
 */
export function updateDashboardCards(bo) {
  return post('/dashboard/cards/update', bo)
}

/**
 * 列出 15 张卡（管理页用）
 * @param {Number} ledgerId 账本 id
 * @returns {Promise<Array>} [{ cardCode, cardName, cardCategory, enabled, sort, comingSoon, data }]
 */
export function listDashboardCards(ledgerId) {
  return get('/dashboard/cards/list', { ledgerId })
}
