import { get, post, put, del } from '@/utils/request'

/**
 * 周期记账相关接口
 * 后端：GET /recurring/list、GET /recurring/get、POST /recurring/create、PUT /recurring/update、DELETE /recurring/delete、POST /recurring/trigger
 */

/**
 * 获取周期规则列表（不分页，全量）
 * @param {Number} ledgerId 账本编号
 * @returns {Promise<Array>} RecurringRuleVO[]: { id, ledgerId, walletId, walletName, categoryId, categoryName, type, amount, periodType, dayOfMonth, dayOfWeek, remark, lastGenerateTime, createTime }
 */
export function getRecurringList(ledgerId) {
  return get('/recurring/list', { ledgerId })
}

/**
 * 获取周期规则详情
 * @param {Number} id 规则 id
 * @returns {Promise<Object>} RecurringRuleVO
 */
export function getRecurring(id) {
  return get('/recurring/get', { id })
}

/**
 * 创建周期规则
 * @param {Object} data { ledgerId, walletId, categoryId, type, amount, periodType, dayOfMonth, dayOfWeek, remark }
 * @returns {Promise<Number>} 新规则 id
 */
export function createRecurring(data) {
  return post('/recurring/create', data)
}

/**
 * 更新周期规则
 * @param {Object} data { id, ledgerId, walletId, categoryId, type, amount, periodType, dayOfMonth, dayOfWeek, remark }
 * @returns {Promise<Boolean>}
 */
export function updateRecurring(data) {
  return put('/recurring/update', data)
}

/**
 * 删除周期规则
 * @param {Number} id
 * @returns {Promise<Boolean>}
 */
export function deleteRecurring(id) {
  return del('/recurring/delete', { id })
}

/**
 * 立即为周期规则生成账单（补生成入口）
 * 后端为 POST + 查询参数（@RequestParam），故拼接到 URL 上
 * @param {Number} id 规则 id
 * @param {String} date 触发日期 yyyy-MM-dd，可空默认今天
 * @returns {Promise<Number|null>} 新账单 id；该期次已存在返回 null
 */
export function triggerRecurring(id, date) {
  const query = date ? `${id}&date=${date}` : `${id}`
  return post(`/recurring/trigger?id=${query}`, {})
}