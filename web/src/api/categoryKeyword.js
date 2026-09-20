import { get, post, put, del } from '@/utils/request'

/**
 * 分类关键词映射相关接口
 * 后端：GET /category-keyword/list、POST /category-keyword/create、PUT /category-keyword/update、DELETE /category-keyword/delete
 */

/**
 * 获取分类关键词规则列表（不分页，全量）
 * @param {Number} ledgerId 账本编号
 * @returns {Promise<Array>} CategoryKeywordVO[]: { id, ledgerId, keyword, categoryId, categoryName, categoryType, sort }
 */
export function getCategoryKeywordList(ledgerId) {
  return get('/category-keyword/list', { ledgerId })
}

/**
 * 创建分类关键词规则
 * @param {Object} data { ledgerId, keyword, categoryId, sort }
 * @returns {Promise<Number>} 新规则 id
 */
export function createCategoryKeyword(data) {
  return post('/category-keyword/create', data)
}

/**
 * 更新分类关键词规则
 * @param {Object} data { id, ledgerId, keyword, categoryId, sort }
 * @returns {Promise<Boolean>}
 */
export function updateCategoryKeyword(data) {
  return put('/category-keyword/update', data)
}

/**
 * 删除分类关键词规则
 * @param {Number} id
 * @returns {Promise<Boolean>}
 */
export function deleteCategoryKeyword(id) {
  return del('/category-keyword/delete', { id })
}