import { get, post, put } from '@/utils/request'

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
  return post('/auth/register', data)
}

/**
 * 登录
 * @param {Object} data { username, password }
 * @returns {Promise<Object>} { token, user: { id, username, nickname, status, createTime } }
 */
export function loginUser(data) {
  return post('/auth/login', data)
}

/**
 * 当前用户信息
 * @returns {Promise<Object>} UserVO（不含 password）
 */
export function getMe() {
  return get('/auth/me')
}

/**
 * 获取登录图形验证码
 * @returns {Promise<{uuid:string, imgBase64:string}>}
 */
export function getCaptcha() {
  return get('/auth/captcha')
}

/**
 * 登出（公开路径）：按可信设备 Cookie 撤销当前设备会话并清 Cookie；重复登出幂等
 */
export function logoutApi() {
  return post('/auth/logout', {}, { skipAuthRedirect: true })
}

/**
 * 修改当前登录用户密码（CAS 更新 + 撤销全部可信设备会话 + 清 Cookie）
 * @param {Object} data { oldPassword, newPassword, confirmPassword }
 * @returns {Promise<void>}
 */
export function changePassword(data) {
  return put('/auth/password', data)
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
  return post('/auth/webauthn/register/verify', { credentialJson })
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
  return post('/auth/webauthn/trust/verify', { credentialJson })
}

/**
 * 设备解锁开始（公开 + 可信设备 Cookie）
 * @returns {Promise<{optionsJson:string}>}
 */
export function unlockWebAuthnOptions() {
  return post('/auth/webauthn/unlock/options', {}, { skipAuthRedirect: true })
}

/**
 * 设备解锁验证（公开 + Cookie + 断言），通过后签发内存 JWT
 * @param {String} credentialJson
 * @returns {Promise<{token:string, cookieValue:string, expiresTime:string}>}
 */
export function unlockWebAuthnVerify(credentialJson) {
  return post('/auth/webauthn/unlock/verify', { credentialJson }, { skipAuthRedirect: true })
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
  return post('/auth/webauthn/disable/verify', { credentialJson })
}
