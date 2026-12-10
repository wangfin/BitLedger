/**
 * WebAuthn 浏览器端工具
 *
 * - 只做 base64url <-> ArrayBuffer 转换 与 navigator.credentials.create/get 调用，不做任何验签。
 * - 校验 secureContext / PublicKeyCredential 可用 / platform authenticator 支持。
 * - options 强制 platform + userVerification required（由后端 options 保证，这里二次校验提示）。
 * - 全部验签/UV/UP/RP ID hash/challenge 校验由服务端 Yubico 库完成。
 */

/**
 * base64url -> ArrayBuffer
 * @param {String} base64url
 * @returns {ArrayBuffer}
 */
export function base64UrlToArrayBuffer(base64url) {
  const padding = '='.repeat((4 - (base64url.length % 4)) % 4)
  const base64 = (base64url + padding).replace(/-/g, '+').replace(/_/g, '/')
  const raw = atob(base64)
  const bytes = new Uint8Array(raw.length)
  for (let i = 0; i < raw.length; i++) {
    bytes[i] = raw.charCodeAt(i)
  }
  return bytes.buffer
}

/**
 * ArrayBuffer -> base64url
 * @param {ArrayBuffer} buffer
 * @returns {String}
 */
export function arrayBufferToBase64Url(buffer) {
  const bytes = new Uint8Array(buffer)
  let binary = ''
  const chunkSize = 0x8000
  for (let i = 0; i < bytes.length; i += chunkSize) {
    binary += String.fromCharCode.apply(null, bytes.subarray(i, i + chunkSize))
  }
  return btoa(binary).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '')
}

/**
 * 将服务端 options JSON 转为供 navigator.credentials.create/get 使用的 publicKey 对象
 *
 * - 注册 options：服务端返回平铺的 PublicKeyCredentialCreationOptions（challenge/rp/user/... 平铺）。
 * - 断言 options（trust/unlock/disable）：服务端返回 Yubico toCredentialsGetJson() 的
 *   { publicKey: {...} } 包装结构。
 * 统一解包并解码 challenge / user.id / allowCredentials[].id / excludeCredentials[].id 等 base64url 字段，
 * 其余字段（rp、extensions 等）原样保留。
 * @param {Object} options 服务端返回的 optionsJson 解析后对象
 * @returns {Object} 解码后的 publicKey 对象
 */
export function toPublicKeyOptions(options) {
  if (!options || typeof options !== 'object') {
    throw new Error('WebAuthn options 缺失或格式错误')
  }
  // 断言包装 { publicKey: {...} }（注册平铺结构无 publicKey 字段，直接整体作为 publicKey）
  const publicKey =
    options.publicKey && typeof options.publicKey === 'object'
      ? options.publicKey
      : options
  if (!publicKey || typeof publicKey !== 'object') {
    throw new Error('WebAuthn options 缺少 publicKey 结构')
  }
  const out = { ...publicKey }
  if (typeof out.challenge !== 'string' || !out.challenge) {
    throw new Error('WebAuthn options 缺少 challenge')
  }
  out.challenge = base64UrlToArrayBuffer(out.challenge)
  if (out.user && typeof out.user.id === 'string' && out.user.id) {
    out.user.id = base64UrlToArrayBuffer(out.user.id)
  }
  if (Array.isArray(out.allowCredentials)) {
    out.allowCredentials = out.allowCredentials.map((c) => ({
      ...c,
      id: base64UrlToArrayBuffer(c.id),
    }))
  }
  if (Array.isArray(out.excludeCredentials)) {
    out.excludeCredentials = out.excludeCredentials.map((c) => ({
      ...c,
      id: base64UrlToArrayBuffer(c.id),
    }))
  }
  return out
}

/**
 * 将浏览器返回的 PublicKeyCredential 序列化为服务端可解析的 JSON（id/rawId/response 二进制字段转 base64url）
 *
 * - 注册（attestation）响应：含 attestationObject，可附 transports。
 * - 断言（assertion）响应：含 authenticatorData/signature/userHandle，Yubico 2.5.4 parseAssertionResponseJson
 *   拒绝未知 transports 字段，故绝不输出 transports。
 * @param {Object} credential navigator.credentials.create/get 返回
 * @returns {String} JSON 字符串
 */
export function serializeCredential(credential) {
  const response = credential.response || {}
  // 注册响应以 attestationObject 为标志；仅此情形允许带 transports
  const isAttestation = !!response.attestationObject
  const out = {
    id: credential.id,
    rawId: arrayBufferToBase64Url(credential.rawId),
    type: credential.type,
    authenticatorAttachment: credential.authenticatorAttachment || null,
    response: {
      authenticatorData: response.authenticatorData
        ? arrayBufferToBase64Url(response.authenticatorData)
        : undefined,
      attestationObject: response.attestationObject
        ? arrayBufferToBase64Url(response.attestationObject)
        : undefined,
      clientDataJSON: response.clientDataJSON
        ? arrayBufferToBase64Url(response.clientDataJSON)
        : undefined,
      signature: response.signature
        ? arrayBufferToBase64Url(response.signature)
        : undefined,
      userHandle: response.userHandle
        ? arrayBufferToBase64Url(response.userHandle)
        : undefined,
    },
    clientExtensionResults: credential.getClientExtensionResults
      ? credential.getClientExtensionResults()
      : {},
  }
  if (isAttestation && response.getTransports) {
    out.response.transports = response.getTransports()
  }
  return JSON.stringify(out)
}

/**
 * 检查当前环境是否支持 WebAuthn（secureContext + PublicKeyCredential + platform authenticator + UV 能力）
 *
 * 内部可选参数 { probePlatform }：
 * - probePlatform=true（默认）：保留 isUserVerifyingPlatformAuthenticatorAvailable 异步能力探测，
 *   供登录/解锁等「能力探测仅作可选提示」的既有调用路径使用（探测永不 resolve 时只提示，不阻断主链路）。
 * - probePlatform=false：只做 H5 基础 API 检查（window / secureContext / PublicKeyCredential /
 *   navigator.credentials.create|get），跳过该 advisory 探测。跳过探测不代表系统身份验证成功：
 *   注册/信任仍以 native create/get 成功 + 服务端 Yubico 验签通过为准，本模式不放宽任何后端校验。
 * @param {Object} [opts]
 * @param {boolean} [opts.probePlatform=true]
 * @returns {Promise<{ supported: boolean, reason: string }>}
 */
export async function checkWebAuthnSupport({ probePlatform = true } = {}) {
  // #ifdef H5
  if (typeof window === 'undefined') {
    return { supported: false, reason: '非浏览器环境' }
  }
  if (!window.isSecureContext) {
    return { supported: false, reason: '非安全上下文（需 HTTPS 或 localhost）' }
  }
  if (!window.PublicKeyCredential) {
    return { supported: false, reason: '浏览器不支持 WebAuthn' }
  }
  // 快速基础检查模式（注册/信任发起）：跳过 isUserVerifyingPlatformAuthenticatorAvailable 这一
  // advisory 能力探测（部分浏览器该探测可能永不 resolve，但 navigator.credentials.create 本身可用）。
  // 跳过探测不等于系统身份验证成功：最终信任仍由 native create/get 成功 + 服务端验签保证。
  if (!probePlatform) {
    if (
      !navigator.credentials ||
      typeof navigator.credentials.create !== 'function' ||
      typeof navigator.credentials.get !== 'function'
    ) {
      return { supported: false, reason: '浏览器不支持设备验证 API' }
    }
    return { supported: true, reason: '' }
  }
  // 平台认证器（指纹/面容/PIN）能力异步探测：失败/无能力仅回退密码登录，不误称不安全
  if (typeof window.PublicKeyCredential.isUserVerifyingPlatformAuthenticatorAvailable === 'function') {
    try {
      const available = await window.PublicKeyCredential.isUserVerifyingPlatformAuthenticatorAvailable()
      if (!available) {
        return { supported: false, reason: '本机无可用生物识别或平台认证器' }
      }
    } catch (e) {
      // 探测失败：保守回退密码登录，不阻断登录主链路
      return { supported: false, reason: '无法探测本机生物识别能力' }
    }
  }
  // #endif
  // #ifndef H5
  if (typeof uni === 'undefined' || !uni.requireNativePlugin) {
    return { supported: false, reason: '当前端不支持设备验证' }
  }
  // #endif
  return { supported: true, reason: '' }
}

/**
 * 发起 WebAuthn 注册（navigator.credentials.create）
 * @param {Object} options 服务端 register/options 返回的 optionsJson 解析后对象
 * @returns {Promise<String>} 序列化后的 credential JSON
 */
export async function createCredential(options) {
  const converted = toPublicKeyOptions(options)
  const credential = await navigator.credentials.create({ publicKey: converted })
  if (!credential) {
    throw new Error('已取消')
  }
  return serializeCredential(credential)
}

/**
 * 发起 WebAuthn 断言（navigator.credentials.get）
 * @param {Object} options 服务端 trust/unlock/disable options 解析后对象
 * @returns {Promise<String>} 序列化后的 credential JSON
 */
export async function getCredential(options) {
  const converted = toPublicKeyOptions(options)
  const credential = await navigator.credentials.get({ publicKey: converted })
  if (!credential) {
    throw new Error('已取消')
  }
  return serializeCredential(credential)
}
