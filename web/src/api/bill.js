import { get, post, put, del, request, BASE_URL, awaitBinaryGate, captureBinaryQualification, isBinaryQualificationCurrent, isBinaryIdentityReady, binaryStaleError, binaryIdentityRequiredError } from '@/utils/request'
import { clearAuthToken } from '@/utils/authToken'
import { useUserStore } from '@/store/user'

/**
 * 收支账单相关接口（bill 无 /list，只有分页）
 * 后端：GET /bill/page、POST /bill/create、PUT /bill/update、DELETE /bill/delete、GET /bill/get
 */
/**
 * 获取账单分页
 * @param {Object} params { pageNo, pageSize, ledgerId, walletId, categoryId, type, billTimeStart, billTimeEnd }
 *     注：pageSize = -1 表示不分页取全量
 * @returns {Promise<PageResult>} { list: BillVO[], total }
 */
/**
 * 多账本查看范围日历日明细（只读）
 * @param {Object} data { scope:'ALL'|'SELECTED', ledgerIds?:String[], date:'yyyy-MM-dd', pageNo, pageSize }
 *   ALL 不得携带 ledgerIds；pageSize 使用合理页大小（不用 -1）。
 * @returns {Promise<Object>} { date, scope, ledgerIds, ledgers, amountsAvailable, dayExpense, dayIncome, total, pageNo, pageSize, list }
 */
export function getCalendarDayScope(data = {}) {
  return post('/bill/calendar-day/scope', data)
}

export function getBillPage(params = {}) {
  return get('/bill/page', params)
}

/**
 * 多账本账单流分页（只读查看范围；游标由服务端签发并原样回传）。
 */
export function getBillPageScope(data = {}) {
  return post('/bill/page/scope', data)
}

/**
 * 获取账单详情
 * @param {Number} id 账单 id
 * @returns {Promise<BillVO>} BillVO: { id, ledgerId, walletId, fromWalletId, categoryId, type, amount, billTime, remark }（type=3 时为转账）
 */
export function getBill(id) {
  return get('/bill/get', { id })
}

/**
 * 创建账单
 * @param {Object} data { ledgerId, walletId, fromWalletId?, categoryId, type, amount, billTime, remark }
 *     注：type=3 转账时 categoryId 传 0，fromWalletId 必填（转入钱包）
 * @returns {Promise<Number>} 新账单 id
 */
export function createBill(data) {
  return post('/bill/create', data)
}

/**
 * 更新账单
 * @param {Object} data { id, ledgerId, walletId, fromWalletId?, categoryId, type, amount, billTime, remark }
 *     注：转账与收支类型不可互改
 * @returns {Promise<Boolean>}
 */
export function updateBill(data) {
  return put('/bill/update', data)
}

/**
 * 删除账单
 * @param {Number|String} id
 * @returns {Promise<Boolean>}
 */
export function deleteBill(id) {
  return del('/bill/delete', { id })
}

/**
 * 批量删除账单（单事务整批成功/整批回滚；同步调整钱包余额，不可撤销）
 * ID 全程按字符串原样传递（Snowflake 大 ID 精度），不做 Number 转换
 * @param {Object} params { ledgerId: String, billIds: String[] }
 * @returns {Promise<Number>} 成功删除条数
 */
export function batchDeleteBills({ ledgerId, billIds }) {
  return post('/bill/batch-delete', { ledgerId, billIds })
}

/**
 * 批量修改账单分类（单事务整批成功/整批回滚；仅收支账单，目标分类 type 需一致）
 * @param {Object} params { ledgerId: String, billIds: String[], categoryId: String }
 * @returns {Promise<Number>} 成功修改条数
 */
export function batchUpdateBillCategory({ ledgerId, billIds, categoryId }) {
  return put('/bill/batch-category', { ledgerId, billIds, categoryId })
}

/**
 * 退款：复制原账单，type=7，钱包加回
 * 后端 POST /bill/refund 以 query 接收原账单 id（@RequestParam("id")），
 * 故走 request 层 query 语义（与 DELETE 相同拼到 URL 上，不再发 JSON body）
 * @param {Number} id 原账单 id
 * @returns {Promise<Number>} 新账单 id
 */
export function refundBill(id) {
  return request({ url: `/bill/refund?id=${encodeURIComponent(id)}`, method: 'POST' })
}

/**
 * 模板记账候选
 * @param {Number} ledgerId 账本 id
 * @returns {Promise<Array>} [{ categoryId, categoryName, categoryIcon, walletId, walletName, remark, amount }]
 */
export function listBillTemplates(ledgerId) {
  return get('/bill/templates', { ledgerId })
}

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
 * 登录失效处理：清内存 token 并跳转解锁页（与 request.js 同规则）
 */
function clearAuthAndRedirect() {
  clearAuthToken()
  uni.removeStorageSync('bitledger_current_ledger')
  uni.reLaunch({ url: '/pages/unlock/index' })
}

/**
 * 解包后端 CommonResult：code === 0 resolve(data)，401 清 token 跳解锁页，其余按业务错误 reject。
 * 不泄露响应正文（仅透出 code/msg）。
 * - 传入资格 q 时：仅当资格仍当前才据 401 清理/跳转，避免旧响应的 401 清掉新会话。
 * @param {Object} body 已解析的 CommonResult 对象
 * @param {Object} [q] 发送时捕获的二进制身份资格
 * @returns {any} CommonResult.data
 */
function unwrapCommonResult(body, q) {
  if (!body || typeof body !== 'object' || !('code' in body)) {
    throw { code: -1, msg: '响应格式异常' }
  }
  if (body.code === 0) {
    return body.data
  }
  if (body.code === 401) {
    if (!q || binaryDeliveryOk(q)) {
      clearAuthAndRedirect()
    }
    throw { code: 401, msg: '登录已失效' }
  }
  throw { code: body.code, msg: body.msg || '请求失败' }
}

/**
 * 通用文件上传（multipart/form-data），自动带 Authorization 头
 * 解包后端 CommonResult（与 request.js 同样规则）
 *
 * 平台差异（账单附件/导入预览来自原生 input/chooseImage，可能得到 File 或 tempFilePath）：
 * - H5：浏览器 File 不能传 uni.uploadFile.filePath，改走 FormData + XMLHttpRequest
 *       （token 只在 Authorization header，不放 URL；正确解析项目 CommonResult；
 *        处理 401 / 413 / 网络 / JSON 与业务错误；超时/中止/网络错误统一单次 reject）。
 * - 非 H5（App/小程序）：沿用 uni.uploadFile + tempFilePath。
 *
 * @param {String} url 接口路径（相对 /api）
 * @param {File|String} file 上传文件（H5 为 File；非 H5 为 tempFilePath）
 * @param {Object} formData 额外表单字段
 * @returns {Promise<any>} resolve 为 CommonResult.data
 */
// H5 上传超时：与后端 multipart max-file-size（220MB）上传耗时对齐，选区间最小值 120s
const UPLOAD_TIMEOUT_MS = 120 * 1000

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

  // H5：浏览器 File → FormData + XHR（token 只在 header，不放 URL）
  if (typeof File !== 'undefined' && file instanceof File) {
    return new Promise((resolve, reject) => {
      let settled = false
      const settle = (fn, val) => {
        if (settled) return
        settled = true
        fn(val)
      }
      const fd = new FormData()
      fd.append('file', file, file.name || 'bill-file')
      Object.keys(formData || {}).forEach((k) => {
        fd.append(k, formData[k])
      })
      const xhr = new XMLHttpRequest()
      xhr.open('POST', `${BASE_URL}${url}`)
      xhr.timeout = UPLOAD_TIMEOUT_MS
      Object.keys(header).forEach((k) => xhr.setRequestHeader(k, header[k]))
      xhr.onload = () => {
        // 先判断 HTTP 状态：413 明确「文件超过上传上限」，其他非 2xx 优先解析 CommonResult
        if (xhr.status >= 200 && xhr.status < 300) {
          let body
          try {
            body = JSON.parse(xhr.responseText)
          } catch (e) {
            settle(reject, { code: -1, msg: '响应格式异常' })
            return
          }
          try {
            const data = unwrapCommonResult(body, q)
            if (!binaryDeliveryOk(q)) {
              settle(reject, binaryStaleError())
              return
            }
            settle(resolve, data)
          } catch (err) {
            settle(reject, err)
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
          try {
            settle(reject, unwrapCommonResult(parsed, q))
          } catch (err) {
            settle(reject, err)
          }
          return
        }
        if (xhr.status === 413) {
          settle(reject, { code: 413, msg: '文件超过上传上限' })
        } else {
          settle(reject, { code: xhr.status || -1, msg: '上传失败' })
        }
      }
      // 超时/中止/网络错误统一单次 reject，避免 Promise 长期 pending 或重复 settle
      xhr.ontimeout = () => {
        settle(reject, { code: -1, msg: '上传超时，请稍后重试' })
      }
      xhr.onabort = () => {
        settle(reject, { code: -1, msg: '上传已取消' })
      }
      xhr.onerror = () => {
        settle(reject, { code: -1, msg: '网络异常' })
      }
      // 发送前一刻再次核验身份资格（不得在捕获后被新会话取代仍发送）
      if (!binaryDeliveryOk(q)) {
        settle(reject, binaryStaleError())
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
        try {
          const data = unwrapCommonResult(body, q)
          if (!binaryDeliveryOk(q)) {
            reject(binaryStaleError())
            return
          }
          resolve(data)
        } catch (err) {
          reject(err)
        }
      },
      fail: (err) => {
        reject({ code: -1, msg: err.errMsg || '网络异常' })
      },
    })
  })
}

/**
 * 上传账单文件进行导入预览
 * @param {Object} file 文件对象（H5 下为 File）
 * @param {Number} ledgerId 当前账本 id
 * @returns {Promise<Object>} { totalRows, validRows, skipRows, privateCategories, privateWallets, errorRows }
 */
export function previewImport(file, ledgerId) {
  return uploadFile('/bill/import/preview', file, { ledgerId })
}

/**
 * 上传账单文件正式导入
 * @param {Object} file 文件对象（H5 下为 File）
 * @param {Number} ledgerId 当前账本 id
 * @returns {Promise<Object>} { success, failed, skipped, newCategories, newWallets }
 */
export function importBillFile(file, ledgerId) {
  return uploadFile('/bill/import', file, { ledgerId })
}

/**
 * 上传账单图片附件（复用通用 uploadFile，自动带 Authorization）
 * @param {Object} file 图片文件对象（H5 下为 File）
 * @param {Number} billId 账单 id
 * @returns {Promise<Object>} { id, ledgerId, billId, fileName, fileSize, url, createTime }
 *   url 为受认证下载端点 `/bill/attachment/download?id=`（不含 token），取文件按 id 走 loadAttachmentUrl
 */
export function uploadBillAttachment(file, billId) {
  return uploadFile('/bill/attachment/upload', file, { billId })
}

/**
 * 获得账单附件列表
 * @param {Number} billId 账单 id
 * @returns {Promise<Array>} 附件列表，元素含 id 与 url（url 为受认证下载端点
 *   `/bill/attachment/download?id=`，不含 token，禁止直接用作 `<image>` src）；
 *   取文件请按附件 id 走 loadAttachmentUrl(id)（受认证下载，token 不放 URL）
 */
export function getBillAttachmentList(billId) {
  return get('/bill/attachment/list', { billId })
}

/**
 * 删除账单附件
 * @param {Number} id 附件 id
 * @returns {Promise<Boolean>}
 */
export function deleteBillAttachment(id) {
  return del('/bill/attachment/delete', { id })
}

/**
 * 导出账单为 xlsx（H5：arraybuffer → Blob）
 * @param {Number} ledgerId 当前账本 id
 * @returns {Promise<Blob>} xlsx Blob（页面直接 URL.createObjectURL 下载）
 */
export async function exportBill(ledgerId) {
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
    // 导出响应体较大（xlsx 全部账单），沿用上传超时下限 120s，避免异常卡住时 Promise 长期 pending
    uni.request({
      url: `${BASE_URL}/bill/export?ledgerId=${ledgerId}`,
      method: 'GET',
      dataType: 'arraybuffer',
      responseType: 'arraybuffer',
      header,
      timeout: UPLOAD_TIMEOUT_MS,
      success: (res) => {
        // 过代际：不交付旧账号导出文件（也不据旧 401 清掉新会话）
        if (!binaryDeliveryOk(q)) {
          reject(binaryStaleError())
          return
        }
        // H5 下正常导出返回 xlsx 字节（200 且非 CommonResult 结构）直接转 Blob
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
            // xlsx 字节 → Blob（application/vnd.openxmlformats-officedocument.spreadsheetml.sheet）
            resolve(new Blob([data], {
              type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
            }))
            return
          }
          reject({ code: -1, msg: '响应格式异常' })
        } else {
          // 非 200，尝试解析 CommonResult 取 msg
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
