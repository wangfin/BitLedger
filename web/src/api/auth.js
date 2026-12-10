import { get, post, put, isAuthLockSupported } from '@/utils/request'
import {
  getSessionGeneration,
  readSharedAuthEpoch,
  isQualificationCurrent,
  setActiveRevokeProofs,
  getActiveRevokeProofs,
} from '@/utils/authToken'

function compatOptions(options = {}) {
  return isAuthLockSupported() ? options : { ...options, compatAuthCookie: true }
}

// 认证响应携带的设备 proof 仅在原认证资格仍当前时安装（late 响应不得覆盖新会话）
function rememberDeviceProof(result) {
  if (!result || !result.deviceRevokeProof) return
  const current = getActiveRevokeProofs() || {}
  setActiveRevokeProofs({ ...current, device: result.deviceRevokeProof })
}

/**
 * 登录认证相关接口
 * 后端：POST /auth/register、POST /auth/login、GET /auth/me、POST /auth/logout、
 *      POST /auth/webauthn/{register,trust,unlock,disable}/options|verify、GET /auth/webauthn/status
 */

/**
 * 注册
 * @param {Object} data { username, password, nickname? }
 * @returns {Promise<Number>} 用户 id
 */
export function registerUser(data) {
  return post('/auth/register', data, { bypassGate: true })
}

/**
 * 登录
 * @param {Object} data { username, password }
 * @param {Object} [options] 透传请求选项（如 onFreshQualification 捕获本次认证发布代际）
 * @returns {Promise<Object>} { token, user: { id, username, nickname, status, createTime } }
 */
export function loginUser(data, options = {}) {
  const compat = !isAuthLockSupported()
  return post('/auth/login', { ...data, recoverySupported: !compat },
    { bypassGate: true, ...options, compatAuthCookie: compat })
}

/**
 * 当前用户信息
 * @param {Object} [options] 透传请求选项（恢复链内部传 { bypassGate: true } 避免自等待）
 * @returns {Promise<Object>} UserVO（不含 password）
 */
export function getMe(options = {}) {
  return get('/auth/me', {}, options)
}

/**
 * 获取登录图形验证码
 * @returns {Promise<{uuid:string, imgBase64:string}>}
 */
export function getCaptcha() {
  return get('/auth/captcha', {}, { bypassGate: true })
}

/**
 * 登出（公开路径）：按可信设备/恢复 Cookie 撤销会话并清 Cookie；重复登出幂等。
 * bypassGate：退出/重试不等待启动恢复门闸（否则重试按钮可能因恢复未结束而挂起）。
 */
export function logoutApi(revokeProof, deviceRevokeProof) {
  return post('/auth/logout', { revokeProof, deviceRevokeProof },
    { skipAuthRedirect: true, bypassGate: true, ...compatOptions() })
}

/**
 * 会话恢复：用恢复 Cookie（HttpOnly）换取新内存 JWT；不轮换 Cookie
 * <p>恢复链内部请求：bypassGate 避免自等待；skipAuthRedirect 由调用方按 401 处理（区分无效与可重试）。
 * @returns {Promise<Object>} { token, user }
 */
export function restoreSession() {
  return post('/auth/session/restore', {}, { skipAuthRedirect: true, bypassGate: true })
}

/**
 * 后台锁定：撤销当前浏览器普通登录会话并清恢复 Cookie（不撤销可信设备会话）
 * @returns {Promise<void>}
 */
export function lockSession(revokeProof) {
  return post('/auth/session/lock', { revokeProof },
    { skipAuthRedirect: true, bypassGate: true, ...compatOptions() })
}

/**
 * 修改当前登录用户密码（CAS 更新 + 撤销全部可信设备会话 + 清 Cookie）
 * @param {Object} data { oldPassword, newPassword, confirmPassword }
 * @returns {Promise<void>}
 */
export function changePassword(data) {
  return put('/auth/password', data, null, { compatAuthCookie: !isAuthLockSupported() })
}

/**
 * 设备验证安全状态（当前登录用户）
 * @returns {Promise<{enabled:boolean, credentialEnabled:boolean, deviceSessionActive:boolean}>}
 */
export function getWebAuthnStatus() {
  return get('/auth/webauthn/status')
}

/**
 * 设备验证注册开始（已登录）
 * @returns {Promise<{optionsJson:string}>}
 */
export function registerWebAuthnOptions() {
  return post('/auth/webauthn/register/options', {})
}

/**
 * 设备验证注册完成（已登录）
 * @param {String} credentialJson 浏览器 WebAuthn PublicKeyCredential JSON
 * @returns {Promise<{cookieValue:string, expiresTime:string}>}
 */
export function registerWebAuthnVerify(credentialJson) {
  const q = { gen: getSessionGeneration(), epoch: readSharedAuthEpoch() }
  return post('/auth/webauthn/register/verify', { credentialJson }, compatOptions()).then((result) => {
    if (isQualificationCurrent(q)) rememberDeviceProof(result)
    return result
  })
}

/**
 * 重新信任开始（已登录 + 已有凭据）
 * @returns {Promise<{optionsJson:string}>}
 */
export function trustWebAuthnOptions() {
  return post('/auth/webauthn/trust/options', {})
}

/**
 * 重新信任完成（已登录 + 断言）
 * @param {String} credentialJson
 * @returns {Promise<{cookieValue:string, expiresTime:string}>}
 */
export function trustWebAuthnVerify(credentialJson) {
  const q = { gen: getSessionGeneration(), epoch: readSharedAuthEpoch() }
  return post('/auth/webauthn/trust/verify', { credentialJson }, compatOptions()).then((result) => {
    if (isQualificationCurrent(q)) rememberDeviceProof(result)
    return result
  })
}

/**
 * 设备解锁开始（公开 + 可信设备 Cookie）
 * @returns {Promise<{optionsJson:string}>}
 */
export function unlockWebAuthnOptions() {
  return post('/auth/webauthn/unlock/options', {}, { skipAuthRedirect: true, bypassGate: true })
}

/**
 * 设备解锁验证（公开 + Cookie + 断言），通过后签发内存 JWT
 * @param {String} credentialJson
 * @param {Object} [options] 透传请求选项（如 onFreshQualification 捕获本次认证发布代际）
 * @returns {Promise<{token:string, cookieValue:string, expiresTime:string}>}
 */
export function unlockWebAuthnVerify(credentialJson, options = {}) {
  const compat = !isAuthLockSupported()
  const gen = getSessionGeneration()
  let authEpoch = null
  const callerQualification = options.onFreshQualification
  return post('/auth/webauthn/unlock/verify', { credentialJson, recoverySupported: !compat },
    {
      skipAuthRedirect: true,
      bypassGate: true,
      ...options,
      compatAuthCookie: compat,
      onFreshQualification: (qf) => {
        authEpoch = qf.epoch
        if (typeof callerQualification === 'function') callerQualification(qf)
      },
    }).then((result) => {
      // 仅本次解锁自身发布的代际仍当前时才安装 proof；late/被取代响应不得留下可撤销新会话的凭据
      if (authEpoch && isQualificationCurrent({ gen, epoch: authEpoch }) && result && result.token) {
        setActiveRevokeProofs({
          lock: result.lockRevokeProof,
          logout: result.logoutRevokeProof,
          device: result.deviceRevokeProof,
        })
      }
      return result
    })
}

/**
 * 关闭设备验证开始（已登录）：用当前用户凭据生成 assertion options
 * @returns {Promise<{optionsJson:string}>}
 */
export function disableWebAuthnOptions() {
  return post('/auth/webauthn/disable/options', {})
}

/**
 * 关闭设备验证（已登录 + Cookie + 断言），撤销凭据与会话并清 Cookie
 * @param {String} credentialJson
 */
export function disableWebAuthnVerify(credentialJson) {
  return post('/auth/webauthn/disable/verify', { credentialJson }, compatOptions())
}
