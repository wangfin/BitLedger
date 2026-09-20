/**
 * 统一错误处理
 * - 业务错误：code !== 0，弹出后端返回的 msg
 * - 网络错误：HTTP 层失败，提示「网络异常，请检查后端服务」
 */

/**
 * 处理请求错误
 * @param {Object} err
 *   - { code, msg }：业务错误或网络错误
 */
export function handleError(err = {}) {
  // 网络层错误（HTTP fail、或非业务码）
  if (err.network || err.code === -1 || !err.msg) {
    uni.showToast({
      title: '网络异常，请检查后端服务',
      icon: 'none',
      duration: 2000,
    })
    return
  }
  // 业务错误
  uni.showToast({
    title: err.msg || '操作失败',
    icon: 'none',
    duration: 2000,
  })
}