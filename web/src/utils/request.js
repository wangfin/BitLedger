/**
 * 基于 uni.request 封装的 Promise 请求层
 * baseURL = '/api'，H5 下由 vite 代理转发到后端（去掉 /api 前缀）
 * 统一解包 CommonResult：code === 0 resolve(data)，否则 reject({ code, msg })
 * 注意：不在本层弹出 toast，由业务侧调用 error.js 统一处理
 *
 * 认证：
 * - access JWT 只从内存取（utils/authToken.js），不落任何 storage。
 * - 401 清内存 token 并跳转 unlock 页（带通用重定向抑制，避免 WebAuthn 公开调用循环跳转）。
 * - WebAuthn 公开调用（unlock options/verify）可传 skipAuthRedirect=true 关闭通用 401 跳转。
 * - 每次请求发出前捕获当时 token：返回 401 时若已出现新会话（当前 token 非空且不等于本次
 *   发出的 token），视为旧 token 的过期响应，只拒绝本请求、不清理新会话。
 * - 并发 401 按失效 token key 去重「当前处理中」：共享同一处理 Promise，处理 finally 后释放
 *   key；同 token 以后再次 401 可重新清理/跳转（含匿名 key）。
 * - 「清理一次」与「是否跳转」分离：任一非 skipAuthRedirect 请求都能在会话仍失效时触发一次跳转。
 */

import { getAuthToken, clearAuthToken, clearLegacyTokenStorage } from '@/utils/authToken'

export const BASE_URL = '/api'

// 当前处理中的 401 清理：key = 失效 token（匿名请求为空字符串），
// 值 = { wantRedirect, didClear, promise }
// - wantRedirect：任一非 skip 请求合并的跳转意愿
// - didClear：本处理链是否真正执行了会话清理（clearLocalSession 或降级清理成功）
// - 仅去重「处理中」的并发 401；处理链结束释放 key，同 token 后续 401 可重新处理
const inflightExpired = new Map()

/**
 * 会话是否仍处于失效态（可处理/可跳转），即「无新 token 出现」：
 * - 当前 token 为空：未登录或已被清理 → 会话失效
 * - 当前 token 非空且仍等于本次发出的失效 token → 会话仍失效
 * - 当前 token 非空且不等于本次发出的 token → 已出现新会话 → 不处理
 */
function isSessionInvalidFor(sentToken) {
  const current = getAuthToken()
  if (!current) return true
  if (sentToken) return current === sentToken
  return false
}

/**
 * 发起请求
 * @param {Object} options
 *   - url: 接口路径（相对 /api，如 /ledger/list）
 *   - method: GET / POST / PUT / DELETE
 *   - data: 请求参数（GET 转为 query，DELETE 转为 query，其他转为 JSON body）
 *   - skipAuthRedirect: 为 true 时 401 不触发通用重定向（WebAuthn 公开调用用）
 * @returns {Promise<any>} resolve 为 CommonResult.data
 */
export function request(options) {
  const { url, method = 'GET', data = {}, skipAuthRedirect = false } = options

  return new Promise((resolve, reject) => {
    const m = (method || '').toUpperCase()
    // GET/DELETE 以 query 传递；其余（POST/PUT）以 JSON body 传递
    const queryMethod = m === 'GET' || m === 'DELETE'

    // 统一注入 Authorization 头：token 有值才带，避免匿名接口（register/login）误带
    // 发出前捕获本次请求使用的 token：401 时据此判断是否为旧 token 的过期响应
    const token = getAuthToken()
    const sentToken = token
    const header = {}
    if (token) {
      header['Authorization'] = `Bearer ${token}`
    }
    // query 方法以 query 传递；body 方法以 JSON body 传递（Content-Type 仅对 body 方法设置）
    if (!queryMethod) {
      header['Content-Type'] = 'application/json'
    }

    uni.request({
      url: buildUrl(withBaseUrl(url), queryMethod ? data : {}),
      method: m,
      data: queryMethod ? {} : data,
      header,
      success: (res) => {
        const body = res.data
        // 后端统一返回 CommonResult
        if (body && typeof body === 'object' && 'code' in body) {
          if (body.code === 0) {
            resolve(body.data)
          } else if (body.code === 401) {
            // 登录失效：仅当会话仍失效（未出现新 token）时才走清理/跳转；
            // 已出现新会话（当前 token 非空且不等于本次发出的 token）→ 只拒绝不清新会话
            if (!isSessionInvalidFor(sentToken)) {
              reject({ code: 401, msg: '登录已失效' })
            } else {
              handleExpiredToken(skipAuthRedirect, sentToken)
              reject({ code: 401, msg: '登录已失效' })
            }
          } else {
            // 403 等业务错误正常 reject，由业务侧 alert
            reject({ code: body.code, msg: body.msg || '请求失败' })
          }
        } else {
          // 非 CommonResult 结构，视为异常
          reject({ code: -1, msg: '响应格式异常' })
        }
      },
      fail: (err) => {
        // HTTP 层失败（网络错误）
        reject({ code: -1, msg: err.errMsg || '网络异常' })
      },
    })
  })
}

/**
 * 将接口相对路径安全拼上 BASE_URL（/api）
 * - 已以 /api 开头的调用不再重复前缀
 * - 以 / 开头直接拼接，避免 /api//x
 * - 其他相对路径补一个 /
 * @param {String} url 接口路径（如 /ledger/list、/ledger/list?x=1 或已带 /api）
 * @returns {String} 完整请求 URL
 */
function withBaseUrl(url) {
  if (!url) return BASE_URL
  if (url.indexOf(BASE_URL) === 0) return url
  if (url.indexOf('/') === 0) return `${BASE_URL}${url}`
  return `${BASE_URL}/${url}`
}

/**
 * 将查询参数对象拼接到 URL 上（query 方法专用）
 * - 正确处理已存在的 ?query：追加时避免产生重复的 ?
 * - 忽略 null / undefined / 空字符串，避免产生无意义空参数
 * - 键与值均做 encodeURIComponent 编码
 * @param {String} url 接口路径（相对 /api，如 /ledger/list，可能已带 ?xxx）
 * @param {Object} [query] 查询参数对象
 * @returns {String} 拼接后的 URL
 */
function buildUrl(url, query) {
  if (!query || typeof query !== 'object') {
    return url
  }
  const parts = []
  Object.keys(query).forEach((k) => {
    const v = query[k]
    // 仅拼接非空值：null / undefined / '' 视为未传
    if (v === null || v === undefined || v === '') {
      return
    }
    parts.push(`${encodeURIComponent(k)}=${encodeURIComponent(v)}`)
  })
  if (parts.length === 0) {
    return url
  }
  return `${url}${url.indexOf('?') > -1 ? '&' : '?'}${parts.join('&')}`
}

/**
 * 登录失效处理：
 * - 「清理一次」：按失效 token key（匿名请求为空字符串）只对「当前处理中」的并发 401 去重，
 *   共享同一处理 Promise；处理 finally 后释放 key，同 token 以后再次 401 可重新清理/跳转。
 * - 「是否跳转」：任一非 skipAuthRedirect 请求都能在会话仍失效时触发一次跳转；
 *   skipAuthRedirect 与普通请求并发时，普通请求的跳转意愿不会被 skip 请求覆盖。
 * - 动态 import userStore 调用 clearLocalSession（清 user token/userInfo、内存 JWT、
 *   旧 token storage、bitledger_current_ledger、ledger Pinia 状态）；
 *   Pinia 不可用时降级：clearAuthToken + removeStorage current ledger。
 * - 每个 in-flight entry 记录 didClear：仅本处理链真正执行清理（clearLocalSession 或降级清理）
 *   后才置 true；中途发现新 token/外部 logout 使 token 为空但本流程未清理 → didClear 保持 false。
 * - 最终仅 `didClear && wantRedirect && getAuthToken() 为空` 时 reLaunch：
 *   仍等于旧 token 不视为已清理；并发共享 entry 正确看到 didClear。
 * 注意：本方法不直接访问静态 store 引用（避免 request.js ↔ store/user.js 循环依赖）。
 * @param {Boolean} skipAuthRedirect 为 true 时本次 401 不触发通用重定向
 * @param {String} sentToken 本次 401 请求发出时捕获的 token（可能为空）
 */
function handleExpiredToken(skipAuthRedirect, sentToken) {
  // 入口确认：会话仍失效（异步/并发期间新 token 出现则放弃）
  if (!isSessionInvalidFor(sentToken)) {
    return
  }
  const key = sentToken || ''
  // 共享当前处理中的 Promise：同 key 并发 401 直接复用（并合并跳转意愿）
  const inflight = inflightExpired.get(key)
  if (inflight) {
    if (!skipAuthRedirect) {
      inflight.wantRedirect = true
    }
    return
  }
  const entry = { wantRedirect: !skipAuthRedirect, didClear: false, promise: null }
  entry.promise = Promise.resolve()
    .then(() => {
      // dynamic import 前确认：会话仍失效
      if (!isSessionInvalidFor(sentToken)) return
      return import('@/store/user')
    })
    .then((mod) => {
      if (!mod) return
      // 动态 import 后、clearLocalSession 前确认：会话仍失效
      if (!isSessionInvalidFor(sentToken)) return
      const { useUserStore } = mod
      useUserStore().clearLocalSession()
      // 真正执行了清理（同步成功后）才标记
      entry.didClear = true
    })
    .catch(() => {
      // Pinia 不可用/加载失败时降级：仅清内存 token 与持久化当前账本
      // 降级清理同样要求会话仍失效；若降级清理成功也算本流程执行了清理
      if (!isSessionInvalidFor(sentToken)) return
      clearAuthToken()
      clearLegacyTokenStorage()
      try {
        uni.removeStorageSync('bitledger_current_ledger')
      } catch (e) {
        // 忽略
      }
      entry.didClear = true
    })
    .then(() => {
      // 清理阶段结束：释放 in-flight key，允许同 token 后续 401 重新处理
      inflightExpired.delete(key)
      // 仅当「本流程真正执行了清理」且「任一请求想跳转」且「当前 token 已为空」时才 reLaunch：
      // - didClear=false（中途发现新 token/外部 logout 但本流程没清）→ 不跳
      // - token 仍等于旧 token（clear 未生效/未执行）→ 不视为已清理，不跳
      if (!entry.didClear) return
      if (!entry.wantRedirect) return
      if (getAuthToken()) return
      // 跳转到解锁页：若无可信设备/不支持，解锁页内提供密码登录入口
      uni.reLaunch({ url: '/pages/unlock/index' })
    })
    .catch(() => {
      // 处理链意外异常：释放 key，避免永久锁死；跳转逻辑已在上面按需执行
      inflightExpired.delete(key)
    })
  inflightExpired.set(key, entry)
}

/**
 * 便捷方法：GET
 */
export function get(url, data = {}, options = {}) {
  return request({ url, method: 'GET', data, ...options })
}

/**
 * 便捷方法：POST
 */
export function post(url, data = {}, options = {}) {
  return request({ url, method: 'POST', data, ...options })
}

/**
 * 便捷方法：PUT
 * @param {String} url 接口路径
 * @param {Object} [data] 请求体
 * @param {Object} [params] 查询参数（可选）。后端用 @RequestParam 接收时传此参数，
 *                          会拼到 URL query 上，data 走 JSON body，保持向后兼容。
 */
export function put(url, data = {}, params = null) {
  let finalUrl = url
  if (params && typeof params === 'object' && Object.keys(params).length > 0) {
    const qs = Object.keys(params)
      .map((k) => `${encodeURIComponent(k)}=${encodeURIComponent(params[k])}`)
      .join('&')
    finalUrl = `${url}?${qs}`
  }
  return request({ url: finalUrl, method: 'PUT', data })
}

/**
 * 便捷方法：DELETE
 * @param {String} url 接口路径
 * @param {Object} [query] 查询参数（后端用 @RequestParam 接收时传此参数，拼到 URL query 上）
 *                         后端 DELETE 均按 @RequestParam 解析，不再发送 JSON body。
 */
export function del(url, query = {}) {
  return request({ url, method: 'DELETE', data: query })
}
