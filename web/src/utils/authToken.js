/**
 * 内存访问令牌模块（集中唯一来源）
 *
 * - access JWT 只允许存在内存变量（JS 堆栈），绝不写入
 *   localStorage / sessionStorage / IndexedDB / Cache / uni storage（升级时主动删除旧 bitledger_token）。
 * - 刷新/冷启动后 token 自然丢失 → App.vue 检测到无 token 且无可信设备时会 reLaunch 到 unlock/登录。
 * - 提供 set/get/clear + 删除旧存储的兼容清理。
 */

const OLD_TOKEN_KEY = 'bitledger_token'

let token = ''

/**
 * 设置内存 token（唯一入口）
 * @param {String} value
 */
export function setAuthToken(value) {
  token = value || ''
}

/**
 * 读取内存 token
 * @returns {String}
 */
export function getAuthToken() {
  return token
}

/**
 * 清空内存 token
 */
export function clearAuthToken() {
  token = ''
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
