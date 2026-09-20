import { get, post, put, del } from '@/utils/request'

/**
 * 预算相关接口
 * 后端：POST /budget/create、PUT /budget/update、DELETE /budget/delete、
 *       GET /budget/get、GET /budget/month
 */

/**
 * 获取某账本某月份预算进度
 * @param {Object} params { ledgerId, month("yyyy-MM") }
 * @returns {Promise<Object>} BudgetMonthVO:
 *   { month, totalVO(BudgetProgressVO|null), categoryList(BudgetProgressVO[]), totalSpentAmount, hasBudget }
 *   BudgetProgressVO: { budgetId, month, categoryId, categoryName, budgetAmount, spentAmount, remainAmount, ratio, overBudget }
 */
export function getBudgetMonth({ ledgerId, month } = {}) {
  return get('/budget/month', { ledgerId, month })
}

/**
 * 获取单个预算详情
 * @param {Number} id 预算 id
 * @returns {Promise<Object>} BudgetVO
 */
export function getBudget(id) {
  return get('/budget/get', { id })
}

/**
 * 创建预算
 * @param {Object} data { ledgerId, month("yyyy-MM"), amount, categoryId(0=整账本预算，默认0) }
 * @returns {Promise<Number>} 新预算 id
 */
export function createBudget(data) {
  return post('/budget/create', data)
}

/**
 * 更新预算
 * @param {Object} data { id, ledgerId, month, amount, categoryId }
 * @returns {Promise<Boolean>}
 */
export function updateBudget(data) {
  return put('/budget/update', data)
}

/**
 * 删除预算
 * @param {Number} id
 * @returns {Promise<Boolean>}
 */
export function deleteBudget(id) {
  return del('/budget/delete', { id })
}