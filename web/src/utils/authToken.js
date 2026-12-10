/**
 * 内存访问令牌模块（集中唯一来源）
 *
 * - access JWT 只允许存在内存变量（JS 堆栈），绝不写入
 *   localStorage / sessionStorage / IndexedDB / Cache / uni storage（升级时主动删除旧 bitledger_token）。
 * - 刷新/冷启动后 token 自然丢失 → App.vue 检测到无 token 且无可信设备时会 reLaunch 到 unlock/登录。
 * - 提供 set/get/clear + 删除旧存储的兼容清理。
 */

const OLD_TOKEN_KEY = 'bitledger_token'

// 主动退出/锁定的本地抑制标记（跨刷新/多标签共享；仅本地行为提示，非服务端安全保证）
const SUPPRESS_KEY = 'bitledger_session_suppressed'

// 服务端退出/锁定未完成的待重试标记（非秘密类型值：'logout' | 'lock'；不存任何凭据）
const PENDING_REVOKE_KEY = 'bitledger_pending_revoke'

// 跨标签共享认证代际（非秘密整数）：新认证/退出使排队中的旧认证/撤销资格失效。
// 与本标签内存 sessionGeneration 不同：此值经 storage 跨标签可见，用于 Web Locks 内的资格比对。
const AUTH_EPOCH_KEY = 'bitledger_auth_epoch'

// 共享存储能力探测键（固定、非秘密）：仅用于 write+readback 探测 storage 是否可写可读。
// 绝不代表任何会话/凭据，也绝不作为权威代际；预检不得用它推断跨标签可见性。
const AUTH_EPOCH_PROBE_KEY = 'bitledger_auth_probe'

/**
 * 抑制标记的 storage key（供跨标签 storage 事件监听使用）
 * @returns {String}
 */
export function getSuppressStorageKey() {
  return SUPPRESS_KEY
}

/**
 * 跨标签共享认证代际 storage key（供跨标签 storage 事件监听使用）
 * @returns {String}
 */
export function getAuthEpochStorageKey() {
  return AUTH_EPOCH_KEY
}

/**
 * 共享存储能力探测键（固定非秘密；仅供预检 write+readback，不删除）
 * @returns {String}
 */
export function getAuthEpochProbeKey() {
  return AUTH_EPOCH_PROBE_KEY
}

let token = ''

// 服务端签发的定向撤销 proof（lock/logout/device），仅内存；Cookie secret 与 proof 均不落盘。
let activeRevokeProofs = null

// token 所属的共享认证代际快照（{ok,value} 或 null）：token 一旦建立即绑定当时的共享代际，
// 普通请求发出前实时比对，避免旧 JWT 在跨标签新认证后继续访问旧账号。非秘密，仅内存。
let tokenEpoch = null

// 会话暂时不可用（冷启动恢复失败：网络/Redis/共享存储不可用）：普通私有请求在重试/新认证成功前
// 不得发送（不发 network、不制造 401、保留恢复 Cookie 可重试）。进程内本地标志，非凭据。
let sessionUnavailable = false

// 会话代际（epoch）：新登录/登出/切换用户时自增，late 异步回调据此丢弃过期写入
let sessionGeneration = 0

/**
 * 设置内存 token（唯一入口）。绑定共享认证代际快照：
 * - 默认绑定「当前」共享代际；
 * - 新认证提交时由调用方传入该认证自身真正发布的代际 epoch（{ok,value}），
 *   使 token 属于其认证结果原有资格，而不是从当前（可能被其他标签退出意图推进的）代际重新认领。
 * @param {String} value
 * @param {{ok:Boolean, value:Number}} [epoch] 该 token 所属的认证发布代际
 */
export function setAuthToken(value, epoch) {
  token = value || ''
  if (!token) activeRevokeProofs = null
  tokenEpoch = token ? ((epoch && epoch.ok) ? epoch : readSharedAuthEpoch()) : null
}

/**
 * 安装本次认证响应携带的撤销 proof（仅内存）
 * @param {{lock:String, logout:String, device:String}|null} value
 */
export function setActiveRevokeProofs(value) {
  activeRevokeProofs = value || null
}

/**
 * 读取当前会话可用的撤销 proof（仅内存）
 * @returns {{lock:String, logout:String, device:String}|null}
 */
export function getActiveRevokeProofs() {
  return activeRevokeProofs
}

/**
 * 读取内存 token
 * @returns {String}
 */
export function getAuthToken() {
  return token
}

/**
 * 读取当前 token 所属的共享认证代际快照（未登录/清空后为 null）
 * @returns {{ok:Boolean, value:(Number|null), reason:String}|null}
 */
export function getTokenAuthEpoch() {
  return tokenEpoch
}

/**
 * 清空内存 token（同时解除其代际绑定）
 */
export function clearAuthToken() {
  token = ''
  tokenEpoch = null
  activeRevokeProofs = null
}

/**
 * 标记「会话暂时不可用」：普通私有请求在此之前不发送
 */
export function markSessionUnavailable() {
  sessionUnavailable = true
}

/**
 * 清除「会话暂时不可用」（恢复成功/无会话/新认证成功）
 */
export function markSessionAvailable() {
  sessionUnavailable = false
}

/**
 * 会话当前是否处于暂时不可用态
 * @returns {Boolean}
 */
export function isSessionUnavailable() {
  return sessionUnavailable
}

/**
 * 是否已登录（内存中有 token）
 * @returns {Boolean}
 */
export function hasAuthToken() {
  return !!token
}

/**
 * 升级清理：删除历史持久化的 bitledger_token（旧版 7 天 token 不再落盘）
 * 在 App 启动时调用一次。
 */
export function clearLegacyTokenStorage() {
  try {
    // 覆盖 uni storage / localStorage / sessionStorage 三个历史可能位置，幂等
    if (typeof uni !== 'undefined' && uni.removeStorageSync) {
      uni.removeStorageSync(OLD_TOKEN_KEY)
    }
    if (typeof localStorage !== 'undefined') {
      localStorage.removeItem(OLD_TOKEN_KEY)
    }
    if (typeof sessionStorage !== 'undefined') {
      sessionStorage.removeItem(OLD_TOKEN_KEY)
    }
  } catch (e) {
    // 忽略：清理失败不影响业务
  }
}

/**
 * 读取当前会话代际
 * @returns {Number}
 */
export function getSessionGeneration() {
  return sessionGeneration
}

/**
 * 递增会话代际（新登录/登出/切换用户时调用），返回新值
 * @returns {Number}
 */
export function bumpSessionGeneration() {
  sessionGeneration += 1
  return sessionGeneration
}

/**
 * 标记「本地主动退出/锁定」抑制：阻止冷启动 Cookie 恢复在真正新认证前复活会话
 */
export function markSessionSuppressed() {
  try {
    if (typeof uni !== 'undefined' && uni.setStorageSync) {
      uni.setStorageSync(SUPPRESS_KEY, '1')
    }
  } catch (e) {
    // 忽略
  }
}

/**
 * 清除抑制标记（真正完成密码/设备新认证后调用）
 */
export function clearSessionSuppressed() {
  try {
    if (typeof uni !== 'undefined' && uni.removeStorageSync) {
      uni.removeStorageSync(SUPPRESS_KEY)
    }
  } catch (e) {
    // 忽略
  }
}

/**
 * 是否处于本地主动退出/锁定抑制态
 * @returns {Boolean}
 */
export function isSessionSuppressed() {
  try {
    if (typeof uni !== 'undefined' && uni.getStorageSync) {
      return uni.getStorageSync(SUPPRESS_KEY) === '1'
    }
  } catch (e) {
    // 忽略
  }
  return false
}

/**
 * 保存服务端撤销失败后的不可变目标快照：proof 仅短期绑定原 Cookie/会话/用途，
 * 旧版字符串仅用于页面展示，不具备重试资格。
 * @param {String} type 'logout'（退出）| 'lock'（锁定）
 * @param {String} [proof] 普通会话 proof
 * @param {Number} [originalEpoch] 本次撤销入队时的共享认证代际
 * @param {String} [operationId] 本次撤销操作标识
 * @param {String} [deviceProof] 可信设备 logout proof
 */
export function markPendingRevoke(type, proof = '', originalEpoch = 0, operationId = '', deviceProof = '') {
  try {
    if (typeof uni !== 'undefined' && uni.setStorageSync) {
      uni.setStorageSync(PENDING_REVOKE_KEY, JSON.stringify({
        type: type === 'lock' ? 'lock' : 'logout', proof, originalEpoch, operationId, deviceProof,
      }))
    }
  } catch (e) {
    // 忽略
  }
}

/**
 * 读取待重试的服务端退出/锁定类型（兼容旧版纯字符串，仅供展示）
 * @returns {String} 'logout' | 'lock' | ''
 */
export function getPendingRevoke() {
  try {
    if (typeof uni !== 'undefined' && uni.getStorageSync) {
      const v = uni.getStorageSync(PENDING_REVOKE_KEY)
      if (v === 'lock' || v === 'logout') return v
      const parsed = typeof v === 'string' ? JSON.parse(v) : v
      return parsed && (parsed.type === 'lock' || parsed.type === 'logout') ? parsed.type : ''
    }
  } catch (e) {
    // 忽略
  }
  return ''
}

/**
 * 读取待重试撤销的不可变快照；旧版纯字符串/缺失目标返回 null（不得据此重试）
 * @returns {Object|null}
 */
export function getPendingRevokeSnapshot() {
  try {
    if (typeof uni === 'undefined' || typeof uni.getStorageSync !== 'function') return null
    const raw = uni.getStorageSync(PENDING_REVOKE_KEY)
    if (!raw || raw === 'lock' || raw === 'logout') return null
    const value = typeof raw === 'string' ? JSON.parse(raw) : raw
    return value && (value.proof || (value.type === 'logout' && value.deviceProof)) && value.operationId
      ? Object.freeze({ ...value }) : null
  } catch (e) {
    return null
  }
}

/**
 * 清除待重试标记（服务端确认撤销成功后/真正新认证成功时调用）
 * @param {String} [operationId] 仅当当前快照仍属于该操作时才清除
 */
export function clearPendingRevoke(operationId) {
  try {
    if (typeof uni !== 'undefined' && uni.removeStorageSync) {
      if (operationId) {
        const current = getPendingRevokeSnapshot()
        if (!current || current.operationId !== operationId) return
      }
      uni.removeStorageSync(PENDING_REVOKE_KEY)
    }
  } catch (e) {
    // 忽略
  }
}

/**
 * 读取跨标签共享认证代际（非秘密整数）。
 * - 首装/缺省（key 不存在）视为合法初值 0（非凭据、不代表任何会话）；
 * - storage 不可用/读取抛错/值畸形 一律返回 { ok:false }，绝不伪造成 0（否则旧操作会被误判“仍有效”）；
 * - write 成功后必须回读校验，读写任一失败都不声称发布成功。
 * @returns {{ok:Boolean, value:(Number|null), reason:String}}
 */
export function readSharedAuthEpoch() {
  if (typeof uni === 'undefined' || typeof uni.getStorageSync !== 'function') {
    return { ok: false, value: null, reason: 'no-storage' }
  }
  let raw
  try {
    raw = uni.getStorageSync(AUTH_EPOCH_KEY)
  } catch (e) {
    return { ok: false, value: null, reason: 'read-failed' }
  }
  if (raw === '' || raw === null || raw === undefined) {
    return { ok: true, value: 0 }
  }
  const s = String(raw).trim()
  if (!/^\d+$/.test(s)) {
    return { ok: false, value: null, reason: 'malformed' }
  }
  const n = Number(s)
  if (!Number.isSafeInteger(n)) {
    return { ok: false, value: null, reason: 'malformed' }
  }
  return { ok: true, value: n }
}

/**
 * 写入共享认证代际并回读校验（write + readback）。任一步失败返回 { ok:false }，不伪造成功。
 * @param {Number} next
 * @returns {{ok:Boolean, value:(Number|null), reason:String}}
 */
export function publishSharedAuthEpoch(next) {
  const n = Number(next)
  if (!Number.isSafeInteger(n) || n < 0) {
    return { ok: false, value: null, reason: 'bad-value' }
  }
  if (typeof uni === 'undefined' || typeof uni.setStorageSync !== 'function') {
    return { ok: false, value: null, reason: 'no-storage' }
  }
  try {
    uni.setStorageSync(AUTH_EPOCH_KEY, String(n))
  } catch (e) {
    return { ok: false, value: null, reason: 'write-failed' }
  }
  const back = readSharedAuthEpoch()
  if (!back.ok) return { ok: false, value: null, reason: 'readback-' + back.reason }
  if (back.value !== n) return { ok: false, value: null, reason: 'readback-mismatch' }
  return { ok: true, value: n }
}

/**
 * 递增共享认证代际并发布（新认证落定 / 退出锁定意图）。失败返回 { ok:false }，不伪造成功。
 * @returns {{ok:Boolean, value:(Number|null), reason:String}}
 */
export function bumpSharedAuthEpoch() {
  const cur = readSharedAuthEpoch()
  if (!cur.ok) return { ok: false, value: null, reason: 'read-' + cur.reason }
  return publishSharedAuthEpoch(cur.value + 1)
}

/**
 * 共享代际存储能力预检（认证网络发送前调用）。
 * - 权威共享代际只读：绝不「读 n 后回写 n」到 AUTH_EPOCH_KEY（避免跨标签发布 n+1 被本次回写倒退）。
 * - 能力探测在固定、非秘密、独立的 probeKey 上做 write + readback（保留该 key，不 delete）；
 *   探测冲突（回读不一致）或读写抛错一律 fail-closed 返回 { ok:false }。
 * - 探测只代表本标签 storage 可读写，**不代表**跨标签发布可见性收敛（那由锁内实时比对负责）。
 * @returns {{ok:Boolean, value:(Number|null), reason:String}}
 */
export function preflightSharedAuthStorage() {
  const cur = readSharedAuthEpoch()
  if (!cur.ok) return { ok: false, value: null, reason: 'read-' + cur.reason }
  if (typeof uni === 'undefined' || typeof uni.setStorageSync !== 'function' || typeof uni.getStorageSync !== 'function') {
    return { ok: false, value: null, reason: 'no-storage' }
  }
  const PROBE_VALUE = '1'
  try {
    uni.setStorageSync(AUTH_EPOCH_PROBE_KEY, PROBE_VALUE)
  } catch (e) {
    return { ok: false, value: null, reason: 'probe-write-failed' }
  }
  let back
  try {
    back = uni.getStorageSync(AUTH_EPOCH_PROBE_KEY)
  } catch (e) {
    return { ok: false, value: null, reason: 'probe-read-failed' }
  }
  if (String(back) !== PROBE_VALUE) {
    return { ok: false, value: null, reason: 'probe-readback-mismatch' }
  }
  return { ok: true, value: cur.value }
}

/**
 * 会话资格是否仍有效：本标签代际一致，且共享代际当前可读并与捕获值相等。
 * 共享存储不可读/畸形 一律视为无效（fail-closed，不伪造 0）。
 * @param {{gen:Number, epoch:{ok:Boolean, value:Number}}} q
 * @returns {Boolean}
 */
export function isQualificationCurrent(q) {
  if (!q) return false
  if (q.gen !== sessionGeneration) return false
  if (!q.epoch || !q.epoch.ok) return false
  const now = readSharedAuthEpoch()
  return now.ok && now.value === q.epoch.value
}

/**
 * 解析 JWT 载荷（仅前端 UX 判定「是否绑定服务端 sid 会话」；绝不用于权限/信任判断，
 * 服务端 AuthInterceptor 始终验签 + 服务端会话校验）。base64url 解码/结构异常返回 null。
 * @param {String} token
 * @returns {Object|null}
 */
function decodeJwtPayload(token) {
  if (!token || typeof token !== 'string') return null
  const parts = token.split('.')
  if (parts.length !== 3) return null
  try {
    let b64 = parts[1].replace(/-/g, '+').replace(/_/g, '/')
    while (b64.length % 4 !== 0) b64 += '='
    let json
    if (typeof atob === 'function') {
      json = decodeURIComponent(escape(atob(b64)))
    } else if (typeof Buffer !== 'undefined') {
      json = Buffer.from(b64, 'base64').toString('utf-8')
    } else {
      return null
    }
    const payload = JSON.parse(json)
    return payload && typeof payload === 'object' ? payload : null
  } catch (e) {
    return null
  }
}

/**
 * 会话绑定类型（仅前端 UX 分支）：
 * - 'sid'：载荷含 sid claim（即使值为空/畸形也按 sid 处理，交服务端权威校验，不降级 legacy）
 * - 'legacy'：载荷可解析且无 sid claim（旧无状态 token，保留 30 分钟本地锁定保护）
 * - 'unknown'：无 token / 载荷不可解析（fail-closed：不授予继续本地使用，按需要重新验证处理）
 * @param {String} token
 * @returns {String} 'sid' | 'legacy' | 'unknown'
 */
export function classifyTokenBinding(token) {
  const payload = decodeJwtPayload(token)
  if (!payload) return 'unknown'
  return Object.prototype.hasOwnProperty.call(payload, 'sid') ? 'sid' : 'legacy'
}
