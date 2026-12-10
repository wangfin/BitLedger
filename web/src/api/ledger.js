import { get, post, put, del } from '@/utils/request'

/**
 * 账本相关接口
 * 后端：GET /ledger/list、POST /ledger/create、PUT /ledger/update、DELETE /ledger/delete
 */

/**
 * 获取账本列表
 * @param {Object} [options] 透传请求选项（恢复链内部传 { bypassGate: true } 避免自等待）
 * @returns {Promise<Array>} LedgerVO: { id, name, remark, sort, status }
 */
export function getLedgerList(options = {}) {
  return get('/ledger/list', {}, options)
}

/**
 * 创建账本
 * @param {Object} data { name, remark, sort, status }
 * @returns {Promise<Number>} 新账本 id
 */
export function createLedger(data) {
  return post('/ledger/create', data)
}

/**
 * 更新账本
 * @param {Object} data { id, name, remark, sort?, expectedSort?, status }
 * @returns {Promise<Boolean>}
 */
export function updateLedger(data) {
  return put('/ledger/update', data)
}

/**
 * 整组保存启用账本顺序
 * @param {Object} data { expected: [{ id: String, sort: Number }], order: [String] }
 * @returns {Promise<null>} 成功 data 为 null
 */
export function reorderLedgers(data) {
  return put('/ledger/reorder', data)
}

/**
 * 删除账本
 * @param {Number} id
 * @returns {Promise<Boolean>}
 */
export function deleteLedger(id) {
  return del('/ledger/delete', { id })
}