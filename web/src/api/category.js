import { get, post, put, del } from '@/utils/request'

/**
 * 收支分类相关接口
 * 后端：GET /category/page、POST /category/create、PUT /category/update、DELETE /category/delete
 */

/**
 * 获取分类分页
 * @param {Object} params { pageNo, pageSize, ledgerId, type, parentId }
 *     注：pageSize = -1 表示不分页取全量
 * @returns {Promise<PageResult>} { list: CategoryVO[], total }
 */
export function getCategoryPage(params = {}) {
  return get('/category/page', params)
}

/**
 * 创建分类
 * @param {Object} data { ledgerId, parentId, name, type, icon, sort, status }
 * @returns {Promise<Number>} 新分类 id
 */
export function createCategory(data) {
  return post('/category/create', data)
}

/**
 * 更新分类
 * @param {Object} data { id, ledgerId, parentId, name, type, icon, sort, status }
 * @returns {Promise<Boolean>}
 */
export function updateCategory(data) {
  return put('/category/update', data)
}

/**
 * 删除分类
 * @param {Number} id
 * @returns {Promise<Boolean>}
 */
export function deleteCategory(id) {
  return del('/category/delete', { id })
}