import { get, post, put, del } from '@/utils/request'

/**
 * 标签相关接口
 * 后端：GET /tag/list、POST /tag/create、PUT /tag/update、DELETE /tag/delete、GET /tag/get
 */

/**
 * 获取标签列表（不分页，全量）
 * @param {Number} ledgerId 账本编号
 * @returns {Promise<Array>} TagVO[]: { id, ledgerId, name, createTime }
 */
export function getTagList(ledgerId) {
  return get('/tag/list', { ledgerId })
}

/**
 * 创建标签
 * @param {Object} data { ledgerId, name }
 * @returns {Promise<Number>} 新标签 id
 */
export function createTag(data) {
  return post('/tag/create', data)
}

/**
 * 更新标签
 * @param {Object} data { id, ledgerId, name }
 * @returns {Promise<Boolean>}
 */
export function updateTag(data) {
  return put('/tag/update', data)
}

/**
 * 删除标签（级联删除账单标签关联）
 * @param {Number} id
 * @returns {Promise<Boolean>}
 */
export function deleteTag(id) {
  return del('/tag/delete', { id })
}

/**
 * 获取标签详情
 * @param {Number} id
 * @returns {Promise<Object>} TagVO
 */
export function getTag(id) {
  return get('/tag/get', { id })
}