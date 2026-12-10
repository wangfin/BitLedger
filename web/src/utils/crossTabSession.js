/**
 * 跨标签会话同步（H5 storage 事件）——App.vue 与测试共用的唯一实现。
 *
 * - 其他标签主动退出/锁定（写抑制标记）：本标签立即清本地并回安全页（仅本地行为）。
 * - 其他标签发布新认证/退出意图（共享认证代际变化）：本标签旧 JWT/用户/账本/在途回调资格立即失效，
 *   **仅清本地**，不自动登录、不服务器撤销、不写抑制标记（避免影响发布方的新会话）。
 * 非凭据：仅依赖 authToken 里的非秘密代际/抑制标记。
 */
import {
  getSuppressStorageKey,
  getAuthEpochStorageKey,
  bumpSessionGeneration,
  getAuthToken,
  getTokenAuthEpoch,
  readSharedAuthEpoch,
  isSessionSuppressed,
} from '@/utils/authToken'
import { useUserStore } from '@/store/user'

/**
 * 解析共享代际 storage 值（仅接受合法非负整数串；畸形返回 null）
 * @param {*} raw
 * @returns {Number|null}
 */
function parseEpochValue(raw) {
  if (raw === null || raw === undefined || raw === '') return null
  const s = String(raw).trim()
  if (!/^\d+$/.test(s)) return null
  const n = Number(s)
  return Number.isSafeInteger(n) ? n : null
}

function redirectToAuthPage() {
  const pages = typeof getCurrentPages === 'function' ? getCurrentPages() : []
  const current = pages.length > 0 ? pages[pages.length - 1].route : ''
  if (current !== 'pages/login/login' && current !== 'pages/unlock/index') {
    uni.reLaunch({ url: '/pages/unlock/index' })
  }
}

/**
 * 处理跨标签「退出/锁定抑制」事件：其他标签主动退出 → 本标签清本地并回安全页。
 * - 读取「当前」真实抑制态 + 本标签 token/权威资格，**不信任 storage 事件携带的历史值**；
 * - 迟到旧事件（当前抑制标记已被自身新认证清除，且本标签 token 绑定当前权威）→ 忽略，
 *   绝不清掉新 token/user/账本/ready；
 * - 真实其他标签退出（当前抑制态为真，或其退出意图已推进共享代际使本标签绑定落后）→ 照常清本地 + 回安全页。
 * @param {String} newValue storage 新值
 * @returns {Boolean} 是否命中并处理
 */
export function handleCrossTabSuppress(newValue) {
  const isSuppress = newValue === '1' || newValue === '"1"' || newValue === 'true'
  if (!isSuppress) return false
  const token = getAuthToken()
  const bound = getTokenAuthEpoch()
  const now = readSharedAuthEpoch()
  const suppressedNow = isSessionSuppressed()
  // 迟到旧事件：当前抑制已清且本标签 token 绑定当前权威（自身即当前会话）→ 忽略
  if (!suppressedNow && token && bound && bound.ok && now.ok && bound.value === now.value) {
    return false
  }
  bumpSessionGeneration()
  useUserStore().clearLocalSession()
  redirectToAuthPage()
  return true
}

/**
 * 处理跨标签「新认证/退出意图」事件：仅在「本标签当前 token 资格已不再当前」时才失效本标签旧会话。
 * - 不信任 storage 事件的 newValue 作为触发依据（可能迟到/同值）：以当前权威代际 vs 本标签 token 绑定代际为准。
 * - 本标签 token 绑定代际 == 当前权威代际（自身即当前会话）→ 忽略迟到旧事件，绝不清掉新 token/ready。
 * - 已无本地会话（无 token 且已抑制）→ 无需失效，不做无谓代际自增/导航。
 * 仅清本地、不自动登录、不服务器撤销。
 * @param {String} newValue storage 新值（仅用于确认是代际事件；不直接采信）
 * @returns {Boolean} 是否命中并处理
 */
export function handleCrossTabEpoch(newValue) {
  if (parseEpochValue(newValue) === null) return false
  // 无本地会话可失效：忽略（避免迟到事件无谓自增/清空）
  const token = getAuthToken()
  if (!token) return false
  const bound = getTokenAuthEpoch()
  const boundV = (bound && bound.ok) ? bound.value : null
  const now = readSharedAuthEpoch()
  const authority = now.ok ? now.value : null
  // 权威不可读：fail-closed 仅在本标签已被抑制态时才认定为失效，避免误清新会话
  if (authority === null) {
    return false
  }
  // 本标签 token 仍绑定当前权威（含同一发布值的迟到/同值事件）→ 忽略
  if (boundV !== null && boundV === authority) return false
  // 本标签已处于本地抑制态且无有效绑定：无需重复处理
  if (isSessionSuppressed() && boundV === null) return false
  // 权威已推进且本标签 token 绑定落后（或无法绑定）→ 本标签旧会话失效（仅清本地）
  bumpSessionGeneration()
  useUserStore().clearLocalSession()
  return true
}

/**
 * 绑定跨标签会话同步（H5 storage 事件）。
 * @returns {Function|null} 解绑函数（非浏览器环境返回 null）
 */
export function bindCrossTabSessionSync() {
  if (typeof window === 'undefined') return null
  const suppressKey = getSuppressStorageKey()
  const epochKey = getAuthEpochStorageKey()
  const onStorage = (e) => {
    if (!e || !e.key) return
    if (e.key === suppressKey || e.key.endsWith(suppressKey)) {
      handleCrossTabSuppress(e.newValue)
    } else if (e.key === epochKey || e.key.endsWith(epochKey)) {
      handleCrossTabEpoch(e.newValue)
    }
  }
  window.addEventListener('storage', onStorage)
  return () => window.removeEventListener('storage', onStorage)
}
