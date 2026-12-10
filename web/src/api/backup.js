import { BASE_URL, awaitBinaryGate, captureBinaryQualification, isBinaryQualificationCurrent, isBinaryIdentityReady, binaryStaleError, binaryIdentityRequiredError } from '@/utils/request'
import { clearAuthToken } from '@/utils/authToken'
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
 * 二进制结果交付/清理前资格（内存 token + store token + 代际一致）
 * @param {Object} q
 * @returns {Boolean}
 */
function binaryDeliveryOk(q) {
  return isBinaryQualificationCurrent(q, storeTokenNow())
}

/**
 * 数据备份/恢复相关接口
 * 后端：GET /backup/export、POST /backup/import/preview、POST /backup/import
 * 说明：备份导出为 ZIP（version=2，含附件与 Dashboard 配置）；导入自动识别 v1 JSON / v2 ZIP；
 * 仅导入到新账本（不做原账本覆盖恢复），前端先新建账本再传入其 ledgerId
 */

/**
 * 通用文件上传（multipart/form-data），自动带 Authorization 头
 * 解包后端 CommonResult（与 request.js 同样规则）
 *
 * 平台差异（备份文件来自原生 input，得到的是 File 而非 tempFilePath）：
 * - H5：原生 input 的 File 不能传 uni.uploadFile.filePath，改走 FormData + XMLHttpRequest
 *       （带 Authorization header；不改 uni.chooseFile——其 H5 tempFilePath 可靠性无 API 证据）。
 * - 非 H5（App/小程序）：沿用 uni.uploadFile + tempFilePath。
 *
 * @param {String} url 接口路径（相对 /api）
 * @param {File|String} file 上传文件（H5 为 File；非 H5 为 tempFilePath）
 * @param {Object} formData 额外表单字段
 * @returns {Promise<any>} resolve 为 CommonResult.data
 */
async function uploadFile(url, file, formData = {}) {
  // 发送前门闸 + 捕获身份资格（过代际不交付旧账号结果、不据旧 401 清新会话）
  await awaitBinaryGate(false)
  const q = captureBinaryQualification()
  // 私有上传接口：必须携带当前有效身份（匿名/失效 → 受控拒绝，不发网络）
  if (!isBinaryIdentityReady(q, storeTokenNow())) throw binaryIdentityRequiredError()
  const token = q.token
  const header = {}
  if (token) {
    header['Authorization'] = `Bearer ${token}`
  }

  // H5：原生 input File → FormData + XHR（token 只在 header，不放 URL）
  if (typeof File !== 'undefined' && file instanceof File) {
    return new Promise((resolve, reject) => {
      const fd = new FormData()
      fd.append('file', file, file.name || 'backup')
      Object.keys(formData || {}).forEach((k) => {
        fd.append(k, formData[k])
      })
      const xhr = new XMLHttpRequest()
      xhr.open('POST', `${BASE_URL}${url}`)
      Object.keys(header).forEach((k) => xhr.setRequestHeader(k, header[k]))
      xhr.onload = () => {
        // 先判断 HTTP 状态：413 明确"文件超过上传上限"，其他非 2xx 优先解析 CommonResult
        if (xhr.status >= 200 && xhr.status < 300) {
          let body
          try {
            body = JSON.parse(xhr.responseText)
          } catch (e) {
            reject({ code: -1, msg: '响应格式异常' })
            return
          }
          if (body && typeof body === 'object' && 'code' in body) {
            if (body.code === 0) {
              if (!binaryDeliveryOk(q)) {
                reject(binaryStaleError())
                return
              }
              resolve(body.data)
            } else if (body.code === 401) {
              // 登录失效：仅当资格仍当前才清内存 token 并跳转解锁页（不据旧 401 清掉新会话）
              if (binaryDeliveryOk(q)) {
                clearAuthToken()
                uni.removeStorageSync('bitledger_current_ledger')
                uni.reLaunch({ url: '/pages/unlock/index' })
              }
              reject({ code: 401, msg: '登录已失效' })
            } else {
              reject({ code: body.code, msg: body.msg || '请求失败' })
            }
          } else {
            reject({ code: -1, msg: '响应格式异常' })
          }
          return
        }
        // 非 2xx：优先解析 CommonResult（如 401/403/500），否则按 413 或通用提示
        let parsed = null
        try {
          parsed = JSON.parse(xhr.responseText)
        } catch (e) {
          /* 非 JSON，走下方兜底 */
        }
        if (parsed && typeof parsed === 'object' && 'code' in parsed) {
          if (parsed.code === 401) {
            if (binaryDeliveryOk(q)) {
              clearAuthToken()
              uni.removeStorageSync('bitledger_current_ledger')
              uni.reLaunch({ url: '/pages/unlock/index' })
            }
            reject({ code: 401, msg: '登录已失效' })
          } else {
            reject({ code: parsed.code, msg: parsed.msg || '上传失败' })
          }
          return
        }
        if (xhr.status === 413) {
          reject({ code: 413, msg: '文件超过上传上限' })
        } else {
          reject({ code: xhr.status || -1, msg: '上传失败' })
        }
      }
      xhr.onerror = () => {
        reject({ code: -1, msg: '网络异常' })
      }
      // 发送前一刻再次核验身份资格（不得在捕获后被新会话取代仍发送）
      if (!binaryDeliveryOk(q)) {
        reject(binaryStaleError())
        return
      }
      xhr.send(fd)
    })
  }

  // 非 H5：uni.uploadFile + tempFilePath
  if (!binaryDeliveryOk(q)) throw binaryStaleError()
  return new Promise((resolve, reject) => {
    uni.uploadFile({
      url: `${BASE_URL}${url}`,
      filePath: file,
      name: 'file',
      formData,
      header,
      success: (res) => {
        let body = res.data
        if (typeof body === 'string') {
          try {
            body = JSON.parse(body)
          } catch (e) {
            reject({ code: -1, msg: '响应格式异常' })
            return
          }
        }
        if (body && typeof body === 'object' && 'code' in body) {
          if (body.code === 0) {
            if (!binaryDeliveryOk(q)) {
              reject(binaryStaleError())
              return
            }
            resolve(body.data)
          } else if (body.code === 401) {
            // 登录失效：仅当资格仍当前才清内存 token 并跳转解锁页（不据旧 401 清掉新会话）
            if (binaryDeliveryOk(q)) {
              clearAuthToken()
              uni.removeStorageSync('bitledger_current_ledger')
              uni.reLaunch({ url: '/pages/unlock/index' })
            }
            reject({ code: 401, msg: '登录已失效' })
          } else {
            reject({ code: body.code, msg: body.msg || '请求失败' })
          }
        } else {
          reject({ code: -1, msg: '响应格式异常' })
        }
      },
      fail: (err) => {
        reject({ code: -1, msg: err.errMsg || '网络异常' })
      },
    })
  })
}

/**
 * 导出指定账本数据为备份 ZIP（H5：arraybuffer → Blob）
 * @param {Number} ledgerId 账本 id
 * @returns {Promise<Blob>} application/zip Blob（页面直接 URL.createObjectURL 下载）
 */
export async function exportBackup(ledgerId) {
  await awaitBinaryGate(false)
  const q = captureBinaryQualification()
  // 私有导出接口：必须携带当前有效身份（匿名/失效 → 受控拒绝，不发网络）
  if (!isBinaryIdentityReady(q, storeTokenNow())) throw binaryIdentityRequiredError()
  const token = q.token
  const header = {}
  if (token) {
    header['Authorization'] = `Bearer ${token}`
  }

  return new Promise((resolve, reject) => {
    // 发送前一刻再次核验身份资格
    if (!binaryDeliveryOk(q)) {
      reject(binaryStaleError())
      return
    }
    uni.request({
      url: `${BASE_URL}/backup/export?ledgerId=${ledgerId}`,
      method: 'GET',
      dataType: 'arraybuffer',
      responseType: 'arraybuffer',
      header,
      success: (res) => {
        // 过代际：不交付旧账号备份文件（也不据旧 401 清掉新会话）
        if (!binaryDeliveryOk(q)) {
          reject(binaryStaleError())
          return
        }
        if (res.statusCode === 200) {
          const data = res.data
          if (data instanceof ArrayBuffer && data.byteLength > 0) {
            const bytes = new Uint8Array(data)
            // 尝试 UTF-8 解码，判断是否 CommonResult JSON（如 401 未登录）
            try {
              const text = new TextDecoder('utf-8').decode(bytes)
              if (text.indexOf('"code"') > -1) {
                const body = JSON.parse(text)
                if (body.code !== 0) {
                  if (body.code === 401) {
                    if (binaryDeliveryOk(q)) {
                      clearAuthToken()
                      uni.removeStorageSync('bitledger_current_ledger')
                      uni.reLaunch({ url: '/pages/unlock/index' })
                    }
                    reject({ code: 401, msg: '登录已失效' })
                  } else {
                    reject({ code: body.code, msg: body.msg || '请求失败' })
                  }
                  return
                }
                resolve({ blob: data })
                return
              }
            } catch (e) {
              // 不是 JSON，走正常下载
            }
            // 备份 ZIP 字节 → Blob（application/zip），页面 URL.createObjectURL 可直接消费
            resolve(new Blob([data], { type: 'application/zip' }))
            return
          }
          reject({ code: -1, msg: '响应格式异常' })
        } else {
          let msg = '导出失败'
          try {
            const body = typeof res.data === 'string' ? JSON.parse(res.data) : res.data
            if (body && body.msg) msg = body.msg
          } catch (e) {
            /* ignore */
          }
          reject({ code: res.statusCode || -1, msg })
        }
      },
      fail: (err) => {
        reject({ code: -1, msg: err.errMsg || '网络异常' })
      },
    })
  })
}

/**
 * 上传备份文件进行导入预览（自动识别 v1 JSON / v2 ZIP）
 * @param {Object} file 文件对象（H5 下为 File）
 * @param {Number} ledgerId 目标账本 id
 * @returns {Promise<Object>} { version, sourceLedgerName, wallets, categories, bills, budgets, tags, billTags, categoryKeywords, recurringRules, wishlists, attachments, dashboardCards }
 */
export function previewImport(file, ledgerId) {
  return uploadFile('/backup/import/preview', file, { ledgerId })
}

/**
 * 上传备份文件正式导入到目标账本
 * @param {Object} file 文件对象（H5 下为 File）
 * @param {Number} ledgerId 目标账本 id
 * @returns {Promise<Object>} 各表成功/跳过数
 */
export function importBackup(file, ledgerId) {
  return uploadFile('/backup/import', file, { ledgerId })
}