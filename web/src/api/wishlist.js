import { get, post, put, del } from '@/utils/request'

/**
 * 愿望清单相关接口
 * 后端：GET /wishlist/list、GET /wishlist/get、POST /wishlist/create、PUT /wishlist/update、DELETE /wishlist/delete、POST /wishlist/save
 */

/**
 * 获取愿望清单列表（不分页，全量）
 * @param {Number} ledgerId 账本编号
 * @returns {Promise<Array>} WishlistVO[]: { id, ledgerId, name, targetAmount, savedAmount, deadline, status, remark, createTime, ratio, remainAmount, completed }
 */
export function getWishlistList(ledgerId) {
  return get('/wishlist/list', { ledgerId })
}

/**
 * 获取单个愿望详情
 * @param {Number} id 愿望 id
 * @returns {Promise<Object>} WishlistVO
 */
export function getWishlist(id) {
  return get('/wishlist/get', { id })
}

/**
 * 创建愿望
 * @param {Object} data { ledgerId, name, targetAmount, savedAmount(选填默认0), deadline(选填), remark(选填) }
 * @returns {Promise<Number>} 新愿望 id
 */
export function createWishlist(data) {
  return post('/wishlist/create', data)
}

/**
 * 更新愿望
 * @param {Object} data { id, ledgerId, name, targetAmount, deadline, remark }
 * @returns {Promise<Boolean>}
 */
export function updateWishlist(data) {
  return put('/wishlist/update', data)
}

/**
 * 删除愿望
 * @param {Number} id
 * @returns {Promise<Boolean>}
 */
export function deleteWishlist(id) {
  return del('/wishlist/delete', { id })
}

/**
 * 存一笔/取一笔（正存负取）
 * @param {Object} data { id, amount } amount 正数存入、负数取出
 * @returns {Promise<Boolean>}
 */
export function saveWishlist(data) {
  return post('/wishlist/save', data)
}