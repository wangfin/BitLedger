import { get, post } from '@/utils/request.js'

/**
 * 数据卡片相关接口
 * 后端：GET /dashboard/bundle、POST /dashboard/cards/update、GET /dashboard/cards/list
 */

/**
 * 获取 dashboard bundle（首页 7 张职责卡 + 统计页分类环比用；后端仍可能返回旧 leaderboard 块）
 * @param {Number} ledgerId 账本 id
 * @returns {Promise<Object>} DashboardBundleVO:
 *   { monthBudget, budgetWarning, monthExpense, monthIncome, today, last7, categoryPie,
 *     categoryCompare, enabledCodes, leaderboard? }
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
 * 列出卡片定义（管理页用；页面按当前首页职责过滤已迁出的排行/分类对比）
 * @param {Number} ledgerId 账本 id
 * @returns {Promise<Array>} [{ cardCode, cardName, cardCategory, enabled, sort, comingSoon, data }]
 */
export function listDashboardCards(ledgerId) {
  return get('/dashboard/cards/list', { ledgerId })
}
