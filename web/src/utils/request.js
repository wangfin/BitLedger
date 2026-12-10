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

import {
  getAuthToken,
  clearAuthToken,
  clearLegacyTokenStorage,
  isSessionSuppressed,
  getTokenAuthEpoch,
  readSharedAuthEpoch,
  preflightSharedAuthStorage,
  publishSharedAuthEpoch,
  isSessionUnavailable,
  markSessionUnavailable,
  bumpSessionGeneration,
  getSessionGeneration,
} from '@/utils/authToken'

export const BASE_URL = '/api'

// 本地受控错误码（前端语义，非服务端；不携带任何凭据）
export const AUTH_LOCK_UNAVAILABLE = 'AUTH_LOCK_UNAVAILABLE'
export const AUTH_LOCK_BUSY = 'AUTH_LOCK_BUSY'
export const AUTH_OPERATION_STALE = 'AUTH_OPERATION_STALE'
export const AUTH_RESTORE_UNAVAILABLE = 'AUTH_RESTORE_UNAVAILABLE'
// 共享认证代际存储不可用（读/写/回读失败或值畸形）：认证请求 fail-closed 不发送
export const AUTH_SHARED_STORAGE_UNAVAILABLE = 'AUTH_SHARED_STORAGE_UNAVAILABLE'
// 私有二进制/文件接口缺少（或已失效）身份资格：fail-closed，不发网络（需要先登录/重新认证）
export const AUTH_IDENTITY_REQUIRED = 'AUTH_IDENTITY_REQUIRED'

function controlledError(code, msg) {
  return { code, msg }
}

/**
 * 认证会写/清浏览器 Cookie 的请求路径（规范化后精确匹配）：仅这些请求参与跨标签在途互斥，
 * 避免 late 响应的 Set-Cookie 覆盖另一标签刚成功登录的 Cookie。
 * 覆盖：密码登录、退出、普通会话恢复/锁定、改密（清 Cookie）、
 * WebAuthn unlock/register/trust/disable 的 verify（写/清设备 Cookie）。
 * 不含普通业务/财务请求，不做全局串行。
 */
const AUTH_COOKIE_PATHS = [
  '/auth/login',
  '/auth/logout',
  '/auth/session/restore',
  '/auth/session/lock',
  '/auth/password',
  '/auth/webauthn/unlock/verify',
  '/auth/webauthn/register/verify',
  '/auth/webauthn/trust/verify',
  '/auth/webauthn/disable/verify',
]

// 成功即代表一次“新认证”的路径：在锁内、释放前发布共享认证代际（跨标签资格失效）
const FRESH_AUTH_PATHS = ['/auth/login', '/auth/webauthn/unlock/verify']

// 公开匿名路径：不携带任何（可能陈旧的）Bearer，避免用旧令牌发起公开登录/解锁
const PUBLIC_ANON_PATHS = [
  '/auth/login',
  '/auth/register',
  '/auth/webauthn/unlock/options',
  '/auth/webauthn/unlock/verify',
]

// 需以「原 Bearer 身份」发送的认证写 Cookie 路径：发送前必须校验原 token 仍属当前共享代际；
// 不允许「捕获新代际 + 旧 token」借 writer 豁免绕过身份资格（logout/lock/retry 为无 token 撤销，不在内）
const AUTH_BEARER_PATHS = [
  '/auth/password',
  '/auth/webauthn/register/verify',
  '/auth/webauthn/trust/verify',
  '/auth/webauthn/disable/verify',
]

/**
 * 规范化认证路径：支持 '/auth/x'、'/api/auth/x'、'auth/x'、绝对 URL、query/fragment、重复斜杠、末尾斜杠。
 * 采用精确匹配（非 endsWith），避免 '/evil/api/auth/login' 之类前缀被误判。
 * @param {String} url
 * @returns {String} 以 '/' 开头的规范化路径（无匹配时返回规范化结果，不在白名单即 false）
 */
export function normalizeAuthPath(url) {
  if (!url || typeof url !== 'string') return ''
  let p = url.split('?')[0].split('#')[0]
  if (/^https?:\/\//i.test(p)) {
    try { p = new URL(p).pathname } catch (e) { /* 保持原样 */ }
  }
  if (p === '/api' || p === 'api') {
    p = ''
  } else if (p.startsWith('/api/')) {
    p = p.slice(4)
  } else if (p.startsWith('api/')) {
    p = p.slice(3)
  }
  if (!p.startsWith('/')) p = '/' + p
  p = p.replace(/\/{2,}/g, '/')
  if (p.length > 1 && p.endsWith('/')) p = p.slice(0, -1)
  return p
}

/**
 * 是否为认证会写/清 Cookie 的请求（仅前端 URL 分类，不含任何凭据）
 * @param {String} url
 * @returns {Boolean}
 */
export function isAuthCookiePath(url) {
  return AUTH_COOKIE_PATHS.indexOf(normalizeAuthPath(url)) > -1
}

/**
 * 是否为公开匿名路径（不带旧 Bearer）
 * @param {String} url
 * @returns {Boolean}
 */
export function isPublicAnonPath(url) {
  return PUBLIC_ANON_PATHS.indexOf(normalizeAuthPath(url)) > -1
}

/**
 * 是否需要以原 Bearer 身份发送（认证写 Cookie 且携带身份）
 * @param {String} url
 * @returns {Boolean}
 */
export function isAuthBearerPath(url) {
  return AUTH_BEARER_PATHS.indexOf(normalizeAuthPath(url)) > -1
}

// 认证请求跨标签互斥锁名（Web Locks API：同源跨标签共享）
const AUTH_LOCK_NAME = 'bitledger-auth'

// 等待跨标签认证锁的上限（毫秒）：仅作用于“等待锁”阶段；超时受控拒绝，绝不裸跑/重放
const AUTH_LOCK_WAIT_MS = 15000

// 认证写 Cookie 请求的 HTTP 硬超时（毫秒）：确保持锁方最终释放，避免无限占用
const AUTH_HTTP_TIMEOUT_MS = 20000

// 共享认证代际跨进程可见性收敛等待（毫秒）：浏览器 localStorage 由浏览器进程持有，其他渲染进程的
// 同步读存在毫秒级可见性延迟（实测 ~2ms）。发布方在释放锁前等待收敛、读取方让出一轮宏任务再复读，
// 避免「新认证已发布但旧撤销仍读到旧代际」导致误发旧撤销。仅为共享代际一致性，非协议/凭据变更。
const AUTH_EPOCH_SETTLE_MS = 15

/**
 * 发布后收敛等待：让本轮共享代际写入对其他标签进程可见，再继续/释放锁
 * @returns {Promise}
 */
function settleSharedEpoch() {
  return new Promise((resolve) => { setTimeout(resolve, AUTH_EPOCH_SETTLE_MS) })
}

/**
 * 带收敛复读的共享代际确认：首次同步读匹配后，让出一轮宏任务再复读一次，两次都等于 expected 才算有效。
 * @param {Number} expected
 * @returns {Promise<Boolean>}
 */
function confirmSharedEpoch(expected) {
  const first = readSharedAuthEpoch()
  if (!first.ok || first.value !== expected) return Promise.resolve(false)
  return new Promise((resolve) => {
    setTimeout(() => {
      const second = readSharedAuthEpoch()
      resolve(second.ok && second.value === expected)
    }, AUTH_EPOCH_SETTLE_MS)
  })
}

/**
 * 跨标签认证互斥是否可用（特性探测，不安装任何库）
 * @returns {Boolean}
 */
export function isAuthLockSupported() {
  return typeof navigator !== 'undefined'
    && navigator.locks
    && typeof navigator.locks.request === 'function'
}

/**
 * 在跨标签认证锁内执行（持锁直到 fn 的 HTTP 往返完成，即浏览器已应用 Set-Cookie 且提交已发生）。
 * 安全 fail-closed：
 * - 不支持 Web Locks：受控拒绝（不发请求），不裸跑、不降级为“尽力而为”后宣称安全。
 * - 等待锁超时/获取异常：受控拒绝（可重试），绝不裸跑 fn、绝不重放认证 POST。
 * - 锁已授予后 fn 自身失败（含 HTTP 取消/超时）：原样透传，绝不重放。
 * - 持锁期间不再对锁发起 abort；仅“等待阶段”可被超时取消；HTTP 由 AUTH_HTTP_TIMEOUT_MS 兜底。
 * @param {Function} fn 返回 Promise 的请求执行函数
 * @returns {Promise}
 */
function withAuthLock(fn) {
  if (!isAuthLockSupported()) {
    return Promise.reject(controlledError(AUTH_LOCK_UNAVAILABLE,
      '当前浏览器无法安全完成登录/解锁，请使用受支持的浏览器'))
  }
  let granted = false
  let expired = false
  let timer = null
  const now = () => typeof performance !== 'undefined' && typeof performance.now === 'function'
    ? performance.now() : Date.now()
  const deadline = now() + AUTH_LOCK_WAIT_MS
  const clearTimer = () => { if (timer !== null) { clearTimeout(timer); timer = null } }

  return new Promise((resolve, reject) => {
    timer = setTimeout(() => {
      if (!granted) {
        expired = true
        reject(controlledError(AUTH_LOCK_BUSY, '认证操作繁忙，请稍后重试'))
      }
    }, AUTH_LOCK_WAIT_MS)
    let lockPromise
    try {
      lockPromise = navigator.locks.request(AUTH_LOCK_NAME, { mode: 'exclusive' }, () => {
        if (expired || now() >= deadline) {
          expired = true
          clearTimer()
          throw controlledError(AUTH_LOCK_BUSY, '认证操作繁忙，请稍后重试')
        }
        granted = true
        clearTimer()
        return fn()
      })
    } catch (e) {
      clearTimer()
      reject(controlledError(AUTH_LOCK_BUSY, '认证操作繁忙，请稍后重试'))
      return
    }
    Promise.resolve(lockPromise).then(
      (value) => { clearTimer(); resolve(value) },
      (error) => {
        clearTimer()
        if (!granted) reject(controlledError(AUTH_LOCK_BUSY, '认证操作繁忙，请稍后重试'))
        else reject(error)
      }
    )
  })
}

/**
 * 认证写 Cookie 请求的统一入口：锁内资格校验 + 锁内提交 + 新认证代际发布（跨标签）。
 * - 发送前共享存储能力预检（read+write+readback）：不可用则 fail-closed，绝不发送认证网络请求，
 *   也绝不把「读失败」伪装成合法代际 0（否则旧队列会误判仍有效并删掉新会话）。
 * - 入队时捕获共享认证代际 opEpoch；取得锁、网络发送前再次实时比对；不一致则受控拒绝且不发请求。
 * - 仅当仍有效的 fresh 认证（login / unlock verify）在锁内、释放前才能发布新代际；若认证已被
 *   更新的退出/认证意图取代（代际已变），不发布、不借此取消对方的撤销，交回受控 stale。
 * - fresh 认证发布新代际失败（HTTP Set-Cookie 已写）时 fail-closed：清本地 token、标记暂不可用、
 *   受控报错，绝不伪装新会话成功。
 * @param {String} url
 * @param {Function} run 实际网络执行函数
 * @returns {Promise}
 */
function runAuthCookieRequest(url, run, options = {}) {
  const path = normalizeAuthPath(url)
  const isFresh = FRESH_AUTH_PATHS.indexOf(path) > -1
  const requireBearer = AUTH_BEARER_PATHS.indexOf(path) > -1
  const onFreshQualification = (options && typeof options.onFreshQualification === 'function')
    ? options.onFreshQualification : null
  const pre = preflightSharedAuthStorage()
  if (!pre.ok) {
    return Promise.reject(controlledError(AUTH_SHARED_STORAGE_UNAVAILABLE, '登录状态无法安全保存，请稍后重试'))
  }
  const opEpoch = pre.value
  // 入队时捕获本次请求将携带的 Bearer 身份与其所属共享代际 / 本标签代际
  const bearerToken = requireBearer ? getAuthToken() : ''
  const bearerEpoch = bearerToken ? getTokenAuthEpoch() : null
  const bearerGen = bearerToken ? getSessionGeneration() : null
  const executeQualified = async () => {
    if (!(await confirmSharedEpoch(opEpoch))) {
      return Promise.reject(controlledError(AUTH_OPERATION_STALE, '操作已过期，请重试'))
    }
    // 需身份资格的 writer：发送网络前校验原 token 仍有效且仍属当前共享代际/本标签代际，
    // 拒绝「新代际 + 旧 token」的 writer 豁免绕过
    if (requireBearer) {
      const tokenNow = getAuthToken()
      const boundNow = getTokenAuthEpoch()
      const nowEpoch = readSharedAuthEpoch()
      const bearerEpochOk = bearerEpoch && bearerEpoch.ok
      if (!bearerToken || tokenNow !== bearerToken
          || bearerGen !== getSessionGeneration()
          || !boundNow || !boundNow.ok || !nowEpoch.ok
          || !bearerEpochOk || bearerEpoch.value !== boundNow.value
          || boundNow.value !== nowEpoch.value) {
        return Promise.reject(controlledError(AUTH_OPERATION_STALE, '会话已更新，请重试'))
      }
    }
    const data = await run()
    if (isFresh) {
      // fresh 认证发布新代际前再次实时校验：已被更新的退出/认证意图取代则不再发布，
      // 使对方的撤销/新认证能按其入队资格继续执行（保序，不用 Cookie 盲补撤销）。
      if (!(await confirmSharedEpoch(opEpoch))) {
        return Promise.reject(controlledError(AUTH_OPERATION_STALE, '操作已被更新的会话变更取代，请重试'))
      }
      const pub = publishSharedAuthEpoch(opEpoch + 1)
      if (!pub.ok) {
        clearAuthToken()
        markSessionUnavailable()
        throw controlledError(AUTH_SHARED_STORAGE_UNAVAILABLE, '登录状态无法安全保存，请重试')
      }
      // 把本次认证自身发布的代际（其原有资格）回传调用方，供提交/绑定/导航核验；
      // 不在此重新从 current epoch 认领结果。
      if (onFreshQualification) {
        try {
          onFreshQualification({ gen: getSessionGeneration(), epoch: { ok: true, value: pub.value } })
        } catch (e) { /* 回调异常不影响认证结果 */ }
      }
      // 释放锁前等待发布对其他标签可见，避免其后拿到锁的旧撤销/旧认证读到旧代际
      await settleSharedEpoch()
    }
    return data
  }
  if (!isAuthLockSupported()) {
    const compatPathAllowed = options.compatAuthCookie === true
      && path !== '/auth/session/restore'
      && (!isFresh || (options.data && options.data.recoverySupported === false))
    if (!compatPathAllowed) return Promise.reject(controlledError(AUTH_LOCK_UNAVAILABLE, '此环境不支持自动恢复，请刷新后需密码或设备验证'))
    return executeQualified()
  }
  return withAuthLock(executeQualified)
}

// 当前处理中的 401 清理：key = 失效 token（匿名请求为空字符串），
// 值 = { wantRedirect, didClear, promise }
// - wantRedirect：任一非 skip 请求合并的跳转意愿
// - didClear：本处理链是否真正执行了会话清理（clearLocalSession 或降级清理成功）
// - 仅去重「处理中」的并发 401；处理链结束释放 key，同 token 后续 401 可重新处理
const inflightExpired = new Map()

// 在途认证写 Cookie 请求（按路径）：同路径新请求发起时取消旧 RequestTask，
// 避免旧响应到达时浏览器仍应用其 Set-Cookie（与跨标签 Web Locks 配合）
const inflightAuthRequests = new Map()

// 启动恢复门闸：非 bypassGate 的普通请求在恢复未结束前等待该 Promise，避免用空内存 token 触发误 401。
// 恢复链内部请求（/session/restore、/auth/me、/ledger/list）显式 bypassGate 以免自等待。
let restoreGate = null

/**
 * 设置启动恢复门闸 Promise（App 启动时调用；恢复结束置 null）
 * @param {Promise|null} promise
 */
export function setRestoreGate(promise) {
  restoreGate = promise || null
}

/**
 * 等待启动恢复门闸结束（无门闸时立即 resolve）
 * @returns {Promise}
 */
export function awaitRestoreGate() {
  return restoreGate || Promise.resolve()
}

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
 * 自请求发出后共享认证代际是否已被推进（其他标签新认证/退出意图取代本次响应）。
 * 用于旧匿名/旧会话 401：即便仍「无新 token」，只要 P共享代际已变，就不得清理/覆盖新会话状态。
 * @param {{ok:Boolean, value:Number}|null} epochAtSend 发送时捕获的共享代际
 * @returns {Boolean}
 */
function isSupersededSince(epochAtSend) {
  if (!epochAtSend) return false
  const now = readSharedAuthEpoch()
  return !epochAtSend.ok || !now.ok || now.value !== epochAtSend.value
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
  const { bypassGate = false } = options || {}
  // 启动恢复未结束时，普通受认证请求等待门闸：
  // - 恢复成功（ready/no-session）：放行（无 session 时由后端 401 受控处理，不自动重放）
  // - 恢复暂不可用（unavailable）或门闸异常：受控可重试错误，绝不发私有网络请求
  // 门闸释放后仍保留「恢复暂不可用」拒绝条件（isSessionUnavailable），直到真正重试/新认证成功，
  // 避免 App finally 置空门闸后普通私请求带着空/旧 token 发出并制造误 401。
  // 公众密码/验证码/WebAuthn 解锁 options/verify/登出/恢复链等以 bypassGate 显式放行（见 api/auth.js）
  if (!bypassGate) {
    if (isSessionUnavailable()) {
      return Promise.reject(controlledError(AUTH_RESTORE_UNAVAILABLE, '登录服务暂不可用，请稍后重试'))
    }
    if (restoreGate) {
      return restoreGate.then(
        (status) => {
          if (status === 'unavailable' || isSessionUnavailable()) {
            return Promise.reject(controlledError(AUTH_RESTORE_UNAVAILABLE, '登录服务暂不可用，请稍后重试'))
          }
          return doRequest(options)
        },
        () => Promise.reject(controlledError(AUTH_RESTORE_UNAVAILABLE, '登录服务暂不可用，请稍后重试'))
      )
    }
  }
  return doRequest(options)
}

/**
 * 实际发起请求（门闸后执行）
 * @param {Object} options 同 request
 * @returns {Promise<any>}
 */
function doRequest(options) {
  const { url, method = 'GET', data = {}, skipAuthRedirect = false, bypassGate = false } = options

  const isAuthRequest = isAuthCookiePath(url)
  // 普通（非认证写 Cookie）请求：发出前实时校验当前 token 所属共享代际仍有效，避免跨标签新认证后
  // 旧 JWT 继续访问旧账号（在 storage 事件到达前即时生效，不依赖事件时序），也不发旧 Bearer。
  // 认证写 Cookie 请求由 runAuthCookieRequest 的锁内预检负责，不在此重复。
  if (!isAuthRequest) {
    const preflightToken = getAuthToken()
    if (preflightToken) {
      const bound = getTokenAuthEpoch()
      const nowEpoch = readSharedAuthEpoch()
      if (!bound || !bound.ok || !nowEpoch.ok || nowEpoch.value !== bound.value) {
        return Promise.reject(controlledError(AUTH_OPERATION_STALE, '会话已更新，请重试'))
      }
    }
  }
  // 认证写 Cookie 请求：跨标签互斥（持锁到 HTTP 往返结束），避免 late Set-Cookie 覆盖新会话
  const run = () => new Promise((resolve, reject) => {
    const m = (method || '').toUpperCase()
    // GET/DELETE 以 query 传递；其余（POST/PUT）以 JSON body 传递
    const queryMethod = m === 'GET' || m === 'DELETE'

    // 抑制态（本标签或跨标签主动退出/锁定）：不携带旧内存 JWT，避免用已退出会话访问受保护数据
    if (!bypassGate && isSessionSuppressed() && getAuthToken()) {
      clearAuthToken()
    }

    // 公开匿名路径（登录/注册/解锁 options/verify）：不携带任何（可能陈旧的）Bearer
    const anonPath = isPublicAnonPath(url)
    // 统一注入 Authorization 头：token 有值才带，避免匿名接口（register/login）误带
    // 发出前捕获本次请求使用的 token：401 时据此判断是否为旧 token 的过期响应
    const revokePath = normalizeAuthPath(url) === '/auth/logout' || normalizeAuthPath(url) === '/auth/session/lock'
    const token = anonPath ? '' : (revokePath ? (typeof options.revokeProofToken === 'string' ? options.revokeProofToken : '') : getAuthToken())
    const sentToken = token
    // 发送时捕获共享代际：供旧匿名/旧会话 401 判别是否已被其他标签新认证取代
    const sentEpoch = readSharedAuthEpoch()
    const header = {}
    if (token) {
      header['Authorization'] = `Bearer ${token}`
    }
    // query 方法以 query 传递；body 方法以 JSON body 传递（Content-Type 仅对 body 方法设置）
    if (!queryMethod) {
      header['Content-Type'] = 'application/json'
    }

    // 认证写 Cookie 请求：同路径新请求发起时取消仍在途的旧请求（RequestTask.abort）。
    // 注意：该 Map 为本标签（JS 上下文）私有，仅能取消本标签在途请求，不能取消其他标签的请求；
    // 跨标签协同由 Web Locks 负责。
    const authKey = isAuthRequest ? normalizeAuthPath(url) : null
    if (authKey) {
      const prev = inflightAuthRequests.get(authKey)
      if (prev && typeof prev.abort === 'function') {
        try { prev.abort() } catch (e) { /* 忽略 */ }
      }
    }

    const requestOptions = {
      url: buildUrl(withBaseUrl(url), queryMethod ? data : {}),
      method: m,
      data: queryMethod ? {} : data,
      header,
    }
    // 认证写 Cookie 请求使用显式 HTTP 硬超时：确保持锁方最终释放
    if (isAuthRequest) {
      requestOptions.timeout = AUTH_HTTP_TIMEOUT_MS
    }

    const currentTask = uni.request({
      ...requestOptions,
      success: (res) => {
        if (authKey && inflightAuthRequests.get(authKey) === currentTask) {
          inflightAuthRequests.delete(authKey)
        }
        const body = res.data
        // 退出成功无响应体：后端 AuthController.logout 为 void，成功即 HTTP 200 + body_bytes=0（生产 2026-11-20 已证）。
        // 严格限定本次实际发出的 POST 且规范化路径恰为 /auth/logout，并要求 statusCode 恰为 200、
        // body 为真空白体（''/null/undefined）。不推广到其它 2xx、空对象/空数组/空白串/HTML/0。
        if (m === 'POST' && normalizeAuthPath(requestOptions.url) === '/auth/logout'
          && res.statusCode === 200 && (body === '' || body == null)) {
          resolve(undefined)
          return
        }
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
              handleExpiredToken(skipAuthRedirect, sentToken, sentEpoch)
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
        if (authKey && inflightAuthRequests.get(authKey) === currentTask) {
          inflightAuthRequests.delete(authKey)
        }
        // HTTP 层失败（网络/超时）：受控文案，不回显底层细节
        const msg = err && /timeout/i.test(err.errMsg || '') ? '请求超时，请重试' : '网络异常，请重试'
        reject({ code: -1, msg })
      },
    })
    if (authKey) {
      inflightAuthRequests.set(authKey, currentTask)
    }
  })
  return isAuthRequest ? runAuthCookieRequest(url, run, options) : run()
}

/**
 * 二进制/文件请求发送前门闸：等待启动恢复结束；恢复不可用或会话暂不可用 → 受控拒绝（不发网络）。
 * 供下载/导出/上传（非公共 HTTP API schema）复用同一恢复门闸语义。
 * @param {Boolean} [bypassGate]
 * @returns {Promise<void>}
 */
export async function awaitBinaryGate(bypassGate) {
  if (bypassGate) return
  if (isSessionUnavailable()) {
    throw controlledError(AUTH_RESTORE_UNAVAILABLE, '登录服务暂不可用，请稍后重试')
  }
  if (restoreGate) {
    const status = await restoreGate.then((s) => s, () => 'unavailable')
    if (status === 'unavailable' || isSessionUnavailable()) {
      throw controlledError(AUTH_RESTORE_UNAVAILABLE, '登录服务暂不可用，请稍后重试')
    }
  }
}

/**
 * 捕获二进制请求发送时的身份资格（内存 token + 其绑定共享代际 + 本标签代际）。
 * 匿名请求同样捕获发送时的共享代际，供响应阶段判别是否已被新会话取代。
 * @returns {{token:String, epoch:(Object|null), gen:Number, anonymous:Boolean}}
 */
export function captureBinaryQualification() {
  const token = getAuthToken()
  return {
    token,
    epoch: token ? getTokenAuthEpoch() : readSharedAuthEpoch(),
    gen: getSessionGeneration(),
    anonymous: !token,
  }
}

/**
 * 二进制请求资格是否仍当前（严格，不再对空 token 无条件放行）：
 * - 当前内存 token 必须仍等于发起时的 token（含空=仍匿名）；
 * - 本标签代际必须未变（同 token 但新 generation 亦视为失效）；
 * - 共享代际必须可读且等于发起时捕获值（含匿名请求捕获的发送时代际）。
 * 过代际/被新认证取代 → false：不得交付旧账号结果，也不得据旧 401 清掉新会话。
 * @param {{token:String, epoch:(Object|null), gen:Number}} q
 * @returns {Boolean}
 */
export function isBinaryQualificationCurrent(q, storeToken) {
  if (!q) return false
  // 若调用方提供 store token：必须与内存 token 一致（同 token 但代际/store 不一致也算失效）
  if (typeof storeToken === 'string' && storeToken !== q.token) return false
  if (getAuthToken() !== q.token) return false
  if (q.gen !== undefined && q.gen !== getSessionGeneration()) return false
  const now = readSharedAuthEpoch()
  if (!now.ok) return false
  const cap = q.epoch
  if (!cap || !cap.ok || now.value !== cap.value) return false
  return true
}

/**
 * 私有二进制/文件接口发送前的身份资格：必须携带「当前有效」的已认证身份（非匿名）。
 * 匿名（无 token）或不当前 → false：调用方 fail-closed 不发网络。
 * @param {Object} q captureBinaryQualification() 结果
 * @param {String} [storeToken] 当前 store token（与内存 token 校验一致）
 * @returns {Boolean}
 */
export function isBinaryIdentityReady(q, storeToken) {
  if (!q || !q.token) return false
  if (typeof storeToken === 'string' && storeToken !== q.token) return false
  return isBinaryQualificationCurrent(q, storeToken)
}

/**
 * 私有二进制接口缺少身份资格的受控错误（不携带凭据）
 * @returns {{code:String, msg:String}}
 */
export function binaryIdentityRequiredError() {
  return controlledError(AUTH_IDENTITY_REQUIRED, '需要登录后再进行该操作')
}

/**
 * 二进制请求的受控过期错误（过代际 → 不交付、不清理新会话）
 * @returns {{code:String, msg:String}}
 */
export function binaryStaleError() {
  return controlledError(AUTH_OPERATION_STALE, '会话已更新，请重试')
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
function handleExpiredToken(skipAuthRedirect, sentToken, epochAtSend) {
  // 入口确认：会话仍失效（异步/并发期间新 token 出现则放弃）
  if (!isSessionInvalidFor(sentToken)) {
    return
  }
  // 旧匿名/旧会话响应：若发送后共享代际已被其他标签新认证推进，则本次 401 属过期响应，
  // 不得清理本地/共享（bitledger_current_ledger）状态或覆盖新会话
  if (isSupersededSince(epochAtSend)) {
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
      // dynamic import 前确认：会话仍失效 且 未被新共享代际取代
      if (!isSessionInvalidFor(sentToken)) return
      if (isSupersededSince(epochAtSend)) return
      return import('@/store/user')
    })
    .then((mod) => {
      if (!mod) return
      // 动态 import 后、clearLocalSession 前确认：会话仍失效 且 未被新共享代际取代
      if (!isSessionInvalidFor(sentToken)) return
      if (isSupersededSince(epochAtSend)) return
      const { useUserStore } = mod
      // 会话失效清理：递增代际，使旧 ledger/user 异步回调不能再写新 state
      bumpSessionGeneration()
      useUserStore().clearLocalSession()
      // 真正执行了清理（同步成功后）才标记
      entry.didClear = true
    })
    .catch(() => {
      // Pinia 不可用/加载失败时降级：仅清内存 token 与持久化当前账本
      // 降级清理同样要求会话仍失效 且 未被新共享代际取代；若降级清理成功也算本流程执行了清理
      if (!isSessionInvalidFor(sentToken)) return
      if (isSupersededSince(epochAtSend)) return
      bumpSessionGeneration()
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
export function put(url, data = {}, params = null, options = {}) {
  let finalUrl = url
  if (params && typeof params === 'object' && Object.keys(params).length > 0) {
    const qs = Object.keys(params)
      .map((k) => `${encodeURIComponent(k)}=${encodeURIComponent(params[k])}`)
      .join('&')
    finalUrl = `${url}?${qs}`
  }
  return request({ url: finalUrl, method: 'PUT', data, ...options })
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
