import { get, post, put, del } from '@/utils/request'

/**
 * 钱包相关接口
 * 后端：GET /wallet/list、GET /wallet/asset-summary、POST /wallet/create、PUT /wallet/update、DELETE /wallet/delete
 */

/**
 * 获取钱包列表
 * @param {Number} ledgerId 账本 id
 * @returns {Promise<Array>} WalletVO: { id, ledgerId, name, balance, currency, type, groupType, icon, status }
 */
export function getWalletList(ledgerId) {
  return get('/wallet/list', { ledgerId })
}

/**
 * 获取资产汇总
 * @param {Number} ledgerId 账本 id
 * @returns {Promise<WalletAssetSummaryVO>} { totalAsset, totalDebt, netAsset, groups:[{ group, groupName, subtotal, wallets:[{id,name,type,typeName,icon,balance}] }] }
 */
export function getAssetSummary(ledgerId) {
  return get('/wallet/asset-summary', { ledgerId })
}

/**
 * 获取钱包详情
 * @param {Number} id 钱包 id
 * @returns {Promise<WalletVO>} WalletVO: { id, ledgerId, name, balance, currency, type, groupType, icon, status }
 */
export function getWallet(id) {
  return get('/wallet/get', { id })
}

/**
 * 创建钱包
 * @param {Object} data { ledgerId, name, balance, currency, type, icon, status }
 * @returns {Promise<Number>} 新钱包 id
 */
export function createWallet(data) {
  return post('/wallet/create', data)
}

/**
 * 更新钱包
 * @param {Object} data { id, ledgerId, name, balance, currency, type, icon, status }
 * @returns {Promise<Boolean>}
 */
export function updateWallet(data) {
  return put('/wallet/update', data)
}

/**
 * 删除钱包
 * @param {Number} id
 * @returns {Promise<Boolean>}
 */
export function deleteWallet(id) {
  return del('/wallet/delete', { id })
}