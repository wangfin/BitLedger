/**
 * 受认证附件获取工具
 * - 附件下载接口需携带 Authorization（后端已移除 /attachment/** 匿名静态放行）。
 * - 后端附件 VO 的 url 为受认证下载端点 `/bill/attachment/download?id=`（不含 token），
 *   不能直接作为 `<image>` 的 src（image 无法携带 Authorization 会 401）。
 * - H5：uni.request arraybuffer → Blob → URL.createObjectURL 生成可渲染/预览的 Object URL；
 * - 非 H5（App/小程序）：uni.downloadFile 带 header 下载到临时路径。
 * - 页面销毁时应调用 revokeAttachmentUrl 释放 H5 Object URL，避免内存泄漏。
 */

import { BASE_URL, awaitBinaryGate, captureBinaryQualification, isBinaryQualificationCurrent, isBinaryIdentityReady, binaryStaleError, binaryIdentityRequiredError } from '@/utils/request'
import { useUserStore } from '@/store/user'

/**
 * 当前 store token（内存 token 的镜像）；Pinia 不可用返回 undefined（跳过镜像校验）
 * @returns {String|undefined}
 */
function storeTokenNow() {
  try {
    return useUserStore().token || ''
  } catch (e) {
    return undefined
  }
}

/**
 * 二进制结果交付前资格（内存 token + store token + 代际一致）
 * @param {Object} q
 * @returns {Boolean}
 */
function binaryDeliveryOk(q) {
  return isBinaryQualificationCurrent(q, storeTokenNow())
}

/**
 * 受认证获取附件可显示地址（H5 返回 Object URL / 非 H5 返回临时文件路径）
 * - 发送前等待启动恢复门闸并在会话暂不可用时 fail-closed 不发网络；
 * - 私有附件接口：发送前必须携带当前有效身份（匿名/失效 → 受控拒绝，不发网络）；
 * - 交付前后校验身份资格：过代际（跨标签新认证/退出意图）→ 不交付旧账号文件、不据旧响应清掉新会话。
 * @param {Number} id 附件 id
 * @returns {Promise<String>} 可渲染地址
 */
export async function loadAttachmentUrl(id) {
  await awaitBinaryGate(false)
  const q = captureBinaryQualification()
  // 私有附件下载：必须携带当前有效身份
  if (!isBinaryIdentityReady(q, storeTokenNow())) throw binaryIdentityRequiredError()
  const token = q.token
  const url = `${BASE_URL}/bill/attachment/download?id=${encodeURIComponent(id)}`
  const header = token ? { Authorization: `Bearer ${token}` } : {}

  // #ifdef H5
  return new Promise((resolve, reject) => {
    // 发送前一刻再次核验身份资格
    if (!binaryDeliveryOk(q)) {
      reject(binaryStaleError())
      return
    }
    uni.request({
      url,
      method: 'GET',
      responseType: 'arraybuffer',
      header,
      success: (res) => {
        // 过代际：不交付旧账号文件（也不据旧响应清掉新会话）
        if (!binaryDeliveryOk(q)) {
          reject(binaryStaleError())
          return
        }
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
  if (!binaryDeliveryOk(q)) throw binaryStaleError()
  return new Promise((resolve, reject) => {
    uni.downloadFile({
      url,
      header,
      success: (res) => {
        if (!binaryDeliveryOk(q)) {
          reject(binaryStaleError())
          return
        }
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
