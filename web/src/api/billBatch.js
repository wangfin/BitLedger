import { get, post, put, BASE_URL } from '@/utils/request'
import { getAuthToken, clearAuthToken } from '@/utils/authToken'

const UPLOAD_TIMEOUT_MS = 120 * 1000

function unwrapBody(body) {
  if (!body || typeof body !== 'object' || !('code' in body)) {
    throw { code: -1, msg: '响应格式异常' }
  }
  if (body.code === 0) return body.data
  if (body.code === 401) {
    clearAuthToken()
    uni.removeStorageSync('bitledger_current_ledger')
    uni.reLaunch({ url: '/pages/unlock/index' })
    throw { code: 401, msg: '登录已失效' }
  }
  throw { code: body.code, msg: body.msg || '请求失败' }
}

function uploadFile(file, formData) {
  const token = getAuthToken()
  const header = token ? { Authorization: `Bearer ${token}` } : {}
  if (typeof File !== 'undefined' && file instanceof File) {
    return new Promise((resolve, reject) => {
      let settled = false
      const settle = (fn, val) => {
        if (settled) return
        settled = true
        fn(val)
      }
      const fd = new FormData()
      fd.append('file', file, file.name || 'bill-batch')
      Object.keys(formData || {}).forEach((k) => fd.append(k, formData[k]))
      const xhr = new XMLHttpRequest()
      xhr.open('POST', `${BASE_URL}/bill/batch/upload`)
      xhr.timeout = UPLOAD_TIMEOUT_MS
      Object.keys(header).forEach((k) => xhr.setRequestHeader(k, header[k]))
      xhr.onload = () => {
        let body = null
        try { body = JSON.parse(xhr.responseText) } catch (e) { /* fall through */ }
        if (xhr.status >= 200 && xhr.status < 300 && body) {
          try { settle(resolve, unwrapBody(body)) } catch (err) { settle(reject, err) }
          return
        }
        if (body && typeof body === 'object' && 'code' in body) {
          try { settle(reject, unwrapBody(body)) } catch (err) { settle(reject, err) }
          return
        }
        settle(reject, { code: xhr.status || -1, msg: xhr.status === 413 ? '文件超过上传上限' : '上传失败' })
      }
      xhr.ontimeout = () => settle(reject, { code: -1, msg: '上传超时，请稍后重试' })
      xhr.onerror = () => settle(reject, { code: -1, msg: '网络异常' })
      xhr.send(fd)
    })
  }
  return new Promise((resolve, reject) => {
    uni.uploadFile({
      url: `${BASE_URL}/bill/batch/upload`,
      filePath: file,
      name: 'file',
      formData,
      header,
      success: (res) => {
        let body = res.data
        if (typeof body === 'string') {
          try { body = JSON.parse(body) } catch (e) {
            reject({ code: -1, msg: '响应格式异常' })
            return
          }
        }
        try { resolve(unwrapBody(body)) } catch (err) { reject(err) }
      },
      fail: (err) => reject({ code: -1, msg: err.errMsg || '网络异常' }),
    })
  })
}

export function uploadBillBatch(file, { ledgerId, sourceAccountAlias, requestKey }) {
  return uploadFile(file, { ledgerId, sourceAccountAlias, requestKey })
}

export function getBillBatchCapability() {
  return get('/bill/batch/capability')
}

export function getBillBatch(batchId, params = {}) {
  return get('/bill/batch/get', { batchId, ...params })
}

export function updateBillBatchRow(data) {
  return put('/bill/batch/row', data)
}

export function prepareBillBatch(data) {
  return post('/bill/batch/prepare', data)
}

export function confirmBillBatch(data) {
  return post('/bill/batch/confirm', data)
}

export function getBillBatchReceipt(batchId) {
  return get('/bill/batch/receipt', { batchId })
}
