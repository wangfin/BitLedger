/**
 * 受认证附件获取工具
 * - 附件下载接口需携带 Authorization（后端已移除 /attachment/** 匿名静态放行）。
 * - 后端附件 VO 的 url 为受认证下载端点 `/bill/attachment/download?id=`（不含 token），
 *   不能直接作为 `<image>` 的 src（image 无法携带 Authorization 会 401）。
 * - H5：uni.request arraybuffer → Blob → URL.createObjectURL 生成可渲染/预览的 Object URL；
 * - 非 H5（App/小程序）：uni.downloadFile 带 header 下载到临时路径。
 * - 页面销毁时应调用 revokeAttachmentUrl 释放 H5 Object URL，避免内存泄漏。
 */

import { BASE_URL } from '@/utils/request'
import { getAuthToken } from '@/utils/authToken'

/**
 * 受认证获取附件可显示地址（H5 返回 Object URL / 非 H5 返回临时文件路径）
 * @param {Number} id 附件 id
 * @returns {Promise<String>} 可渲染地址
 */
export function loadAttachmentUrl(id) {
  const token = getAuthToken()
  const url = `${BASE_URL}/bill/attachment/download?id=${encodeURIComponent(id)}`
  const header = token ? { Authorization: `Bearer ${token}` } : {}

  // #ifdef H5
  return new Promise((resolve, reject) => {
    uni.request({
      url,
      method: 'GET',
      responseType: 'arraybuffer',
      header,
      success: (res) => {
        if (res.statusCode === 200 && res.data instanceof ArrayBuffer && res.data.byteLength > 0) {
          // 附件为图片字节 → Blob → Object URL，避免把 token 放 URL 上
          const blob = new Blob([res.data])
          const objectUrl = URL.createObjectURL(blob)
          resolve(objectUrl)
        } else {
          reject({ code: res.statusCode || -1, msg: '附件加载失败' })
        }
      },
      fail: (err) => reject({ code: -1, msg: err.errMsg || '附件加载失败' }),
    })
  })
  // #endif

  // #ifndef H5
  return new Promise((resolve, reject) => {
    uni.downloadFile({
      url,
      header,
      success: (res) => {
        if (res.statusCode === 200 && res.tempFilePath) {
          resolve(res.tempFilePath)
        } else {
          reject({ code: res.statusCode || -1, msg: '附件加载失败' })
        }
      },
      fail: (err) => reject({ code: -1, msg: err.errMsg || '附件加载失败' }),
    })
  })
  // #endif
}

/**
 * 释放 H5 附件 Object URL（非 H5 临时路径无需释放）
 * @param {String} src 之前 loadAttachmentUrl 返回的地址
 */
export function revokeAttachmentUrl(src) {
  if (src && typeof src === 'string' && src.startsWith('blob:')) {
    try {
      URL.revokeObjectURL(src)
    } catch (e) {
      // 忽略：非标准 URL 或已释放
    }
  }
}
