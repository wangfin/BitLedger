import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'

const root = new URL('../', import.meta.url)
const source = async (path) => readFile(new URL(path, root), 'utf8')

async function userStoreHarness({ loadLedgerList = async () => {}, restore = async () => ({}), logoutApi = null } = {}) {
  let activeProofs = null
  const storage = new Map()
  const ledger = { currentLedgerId: null, ledgerList: [], loadLedgerList }
  const revokeCalls = []
  const toasts = []
  const uni = { removeStorageSync: (key) => storage.delete(key), setStorageSync: (key, v) => storage.set(key, v),
    getStorageSync: (key) => storage.get(key), showToast: (o) => toasts.push(o.title), reLaunch() {} }
  let generation = 0
  let memoryToken = ''
  let sharedEpoch = 1
  let unavailable = false
  const readSharedAuthEpoch = () => ({ ok: true, value: sharedEpoch })
  const bumpSharedAuthEpoch = () => { sharedEpoch += 1; return { ok: true, value: sharedEpoch } }
  const isQualificationCurrent = (q) => !!q && q.gen === generation && !!q.epoch && q.epoch.ok && q.epoch.value === sharedEpoch
  const deps = {
    registerUser: async () => {}, loginUser: async () => {}, getMe: async () => ({}),
    logoutApi: logoutApi || (async (...args) => { revokeCalls.push(['logout', ...args]) }),
    restoreSessionApi: restore, lockSessionApi: async (...args) => { revokeCalls.push(['lock', ...args]) }, useLedgerStore: () => ledger,
    setAuthToken: (v) => { memoryToken = v || '' }, getAuthToken: () => memoryToken,
    clearAuthToken: () => { memoryToken = ''; activeProofs = null }, clearLegacyTokenStorage() {}, bumpSessionGeneration: () => ++generation,
    getSessionGeneration: () => generation, isQualificationCurrent, readSharedAuthEpoch, bumpSharedAuthEpoch,
    markSessionSuppressed() {}, clearSessionSuppressed() {}, isSessionSuppressed: () => false,
    markPendingRevoke: (...args) => storage.set('pending', args), getPendingRevoke: () => '',
    getPendingRevokeSnapshot: () => null, clearPendingRevoke: () => storage.delete('pending'),
    setActiveRevokeProofs: (v) => { activeProofs = v }, getActiveRevokeProofs: () => activeProofs,
    markSessionUnavailable: () => { unavailable = true }, markSessionAvailable: () => { unavailable = false },
    AUTH_OPERATION_STALE: 'AUTH_OPERATION_STALE', isAuthLockSupported: () => true, uni, storage, ledger, revokeCalls, readSharedAuthEpoch, toasts,
  }
  let code = await source('src/store/user.js')
  code = code.replace(/import[\s\S]*?from ['"][^'"]+['"]\s*/g, '')
    .replace('export const useUserStore =', 'const useUserStore =') + '\nreturn { options: useUserStore, activeProofs: getActiveRevokeProofs, setActiveProofs: setActiveRevokeProofs, storage, ledger, uni, revokeCalls, toasts }'
  const factory = new Function('defineStore', ...Object.keys(deps), code)
  const result = factory((name, config) => config, ...Object.values(deps))
  return { ...result, store: Object.assign(result.options.state(), result.options.actions) }
}

async function loadAuthTokenHarness() {
  let code = await source('src/utils/authToken.js')
  code = code.replace(/export\s+/g, '') + '\nreturn { setActiveRevokeProofs, getActiveRevokeProofs, markPendingRevoke, getPendingRevoke, getPendingRevokeSnapshot, clearPendingRevoke }'
  const storage = new Map()
  const uni = { getStorageSync: (k) => storage.get(k), setStorageSync: (k, v) => storage.set(k, v), removeStorageSync: (k) => storage.delete(k) }
  return { api: new Function('uni', code)(uni), storage }
}

async function loadCrossTabHarness() {
  let authCode = await source('src/utils/authToken.js')
  authCode = authCode.replace(/export\s+/g, '') + '\nreturn { setAuthToken, getAuthToken, clearAuthToken, readSharedAuthEpoch, getTokenAuthEpoch, isSessionSuppressed, getSuppressStorageKey, getAuthEpochStorageKey, bumpSessionGeneration, getSessionGeneration }'
  const storage = new Map()
  const reLaunched = []
  const uni = {
    getStorageSync: (key) => storage.get(key),
    setStorageSync: (key, value) => storage.set(key, value),
    removeStorageSync: (key) => storage.delete(key),
    reLaunch: (value) => reLaunched.push(value),
  }
  const api = new Function('uni', authCode)(uni)
  let cleared = 0
  const useUserStore = () => ({ clearLocalSession() { cleared += 1; api.clearAuthToken() } })
  let crossCode = await source('src/utils/crossTabSession.js')
  crossCode = crossCode.replace(/import[\s\S]*?from ['"][^'"]+['"]\s*/g, '').replace(/export\s+/g, '')
  const cross = new Function(
    'useUserStore', 'getAuthToken', 'getTokenAuthEpoch', 'readSharedAuthEpoch',
    'isSessionSuppressed', 'getSessionGeneration', 'bumpSessionGeneration',
    'getSuppressStorageKey', 'getAuthEpochStorageKey', 'uni', 'getCurrentPages',
    `${crossCode}\nreturn { handleCrossTabSuppress, handleCrossTabEpoch }`,
  )(
    useUserStore, api.getAuthToken, api.getTokenAuthEpoch, api.readSharedAuthEpoch,
    api.isSessionSuppressed, api.getSessionGeneration, api.bumpSessionGeneration,
    api.getSuppressStorageKey, api.getAuthEpochStorageKey, uni, () => [],
  )
  return { api, cross, storage, cleared: () => cleared, reLaunched }
}

function extractFunction(text, signature) {
  const start = text.indexOf(signature)
  assert.notEqual(start, -1, `missing function: ${signature}`)
  // 跳过参数列表（默认值可能含 {}），再定位函数体起始 {
  let paren = 0
  let brace = -1
  for (let i = start; i < text.length; i++) {
    if (text[i] === '(') paren++
    if (text[i] === ')') {
      paren--
      if (paren === 0) { brace = text.indexOf('{', i + 1); break }
    }
  }
  assert.notEqual(brace, -1, `missing body: ${signature}`)
  let depth = 0
  for (let i = brace; i < text.length; i++) {
    if (text[i] === '{') depth++
    if (text[i] === '}' && --depth === 0) return text.slice(start, i + 1)
  }
  throw new Error('unbalanced function source')
}

test('proof is installed before business loading and hot retry retains newer register/trust proof', async () => {
  let calls = 0
  let rejectFirst
  const harness = await userStoreHarness({
    restore: async () => ({ token: 'restored-token', user: { id: 1 }, lockRevokeProof: 'lock-proof', logoutRevokeProof: 'logout-proof', deviceRevokeProof: 'restore-device' }),
    loadLedgerList: async () => {
      calls++
      if (calls === 1) return new Promise((_resolve, reject) => { rejectFirst = reject })
    },
  })
  const first = harness.store.init()
  await new Promise((resolve) => setTimeout(resolve, 10))
  assert.deepEqual(harness.activeProofs(), { lock: 'lock-proof', logout: 'logout-proof', device: 'restore-device' })
  rejectFirst(new Error('ledger load failed'))
  assert.equal(await first, 'unavailable')
  // A successful register/trust verify may install a newer device target while retry is pending.
  harness.setActiveProofs({ lock: 'new-lock', logout: 'new-logout', device: 'new-device' })
  // The store's next hot-path retry must not rewrite the captured restore response proof.
  assert.equal(await harness.store.init({ force: true }), 'ready')
  assert.equal(harness.activeProofs().device, 'new-device')
  await harness.store.logout()
  assert.deepEqual(harness.revokeCalls[0], ['logout', 'new-logout', 'new-device'])
})

test('failed ledger hydration leaves the original lock proof available for the original target', async () => {
  const harness = await userStoreHarness({
    restore: async () => ({ token: 'restored-token', user: { id: 1 }, lockRevokeProof: 'original-lock', logoutRevokeProof: 'original-logout' }),
    loadLedgerList: async () => { throw new Error('ledger unavailable') },
  })
  assert.equal(await harness.store.init(), 'unavailable')
  assert.equal(harness.activeProofs().lock, 'original-lock')
  await harness.store.lock()
  assert.deepEqual(harness.revokeCalls[0], ['lock', 'original-lock'])
})

test('pending device-only snapshot is executable and cannot borrow a new target', async () => {
  const { api, storage } = await loadAuthTokenHarness()
  api.markPendingRevoke('logout', '', 2, 'op-device-only', 'device-proof')
  const snapshot = api.getPendingRevokeSnapshot()
  assert.equal(snapshot.type, 'logout')
  assert.equal(snapshot.deviceProof, 'device-proof')
  api.markPendingRevoke('logout', '', 2, 'op-empty', '')
  assert.equal(api.getPendingRevokeSnapshot(), null)
  api.markPendingRevoke('logout', 'old-session-proof', 2, 'op-old', '')
  api.setActiveRevokeProofs({ lock: 'new-lock', logout: 'new-logout', device: 'new-device' })
  assert.equal(api.getPendingRevokeSnapshot().proof, 'old-session-proof')
  api.clearPendingRevoke('different-operation')
  assert.equal(storage.has('bitledger_pending_revoke'), true)
})

test('logout/lock with no authorized target is local-only and creates no pending revoke', async () => {
  const harness = await userStoreHarness()
  await harness.store.logout()
  assert.equal(harness.revokeCalls.length, 0)
  assert.equal(harness.storage.has('pending'), false)
  await harness.store.lock()
  assert.equal(harness.revokeCalls.length, 0)
  assert.equal(harness.storage.has('pending'), false)
})

test('real crossTabSession invalidates a stale token and ignores a current-epoch event', async () => {
  const h = await loadCrossTabHarness()
  h.storage.set('bitledger_auth_epoch', '1')
  h.api.setAuthToken('token-A')
  assert.equal(h.api.getTokenAuthEpoch().value, 1)

  h.storage.set('bitledger_auth_epoch', '2')
  assert.equal(h.cross.handleCrossTabEpoch('2'), true)
  assert.equal(h.cleared(), 1)
  assert.equal(h.api.getAuthToken(), '')

  h.api.setAuthToken('token-B')
  assert.equal(h.cross.handleCrossTabEpoch('2'), false)
  assert.equal(h.cleared(), 1)

  h.storage.set('bitledger_session_suppressed', '1')
  assert.equal(h.cross.handleCrossTabSuppress('1'), true)
  assert.equal(h.cleared(), 2)
  assert.equal(h.api.getAuthToken(), '')
})

test('without Web Locks explicit auth paths require compat opt-in; restore remains unavailable', async () => {
  const request = await source('src/utils/request.js')
  const pathStart = request.indexOf('const AUTH_COOKIE_PATHS = ')
  const pathEnd = request.indexOf('\n]', pathStart) + 2
  const paths = request.slice(pathStart, pathEnd)
  const normalize = extractFunction(request, 'export function normalizeAuthPath(url)').replace('export ', '')
  const classify = extractFunction(request, 'export function isAuthCookiePath(url)').replace('export ', '')
  const isAuthCookiePath = new Function('normalizeAuthPath', `${paths}; ${classify}; return isAuthCookiePath`)(
    new Function(`${normalize}; return normalizeAuthPath`)())
  for (const path of ['/auth/login', '/auth/password', '/auth/webauthn/register/verify', '/auth/webauthn/trust/verify', '/auth/webauthn/disable/verify']) {
    assert.equal(isAuthCookiePath(path), true, `${path} must remain an auth-cookie request`)
  }
  const fnSource = extractFunction(request, 'function runAuthCookieRequest(url, run, options = {})')
  const run = new Function(
    'normalizeAuthPath', 'preflightSharedAuthStorage', 'getAuthToken', 'getTokenAuthEpoch', 'getSessionGeneration',
    'confirmSharedEpoch', 'publishSharedAuthEpoch', 'clearAuthToken', 'markSessionUnavailable', 'settleSharedEpoch',
    'FRESH_AUTH_PATHS', 'AUTH_BEARER_PATHS', 'isAuthLockSupported', 'withAuthLock', 'controlledError',
    'AUTH_SHARED_STORAGE_UNAVAILABLE', 'AUTH_OPERATION_STALE', 'AUTH_LOCK_UNAVAILABLE',
    `${fnSource}; return runAuthCookieRequest`)(
    (p) => p, () => ({ ok: true, value: 1 }), () => '', () => null, () => 0,
    async () => true, () => ({ ok: true, value: 2 }), () => {}, () => {}, async () => {},
    ['/auth/login', '/auth/webauthn/unlock/verify'], [], () => false,
    () => Promise.reject(new Error('must not acquire lock')), (code) => ({ code }),
    'AUTH_SHARED_STORAGE_UNAVAILABLE', 'AUTH_OPERATION_STALE', 'AUTH_LOCK_UNAVAILABLE')
  for (const path of ['/auth/password', '/auth/webauthn/register/verify', '/auth/webauthn/trust/verify', '/auth/webauthn/disable/verify']) {
    assert.equal(await run(path, async () => path, { compatAuthCookie: true }), path)
  }
  assert.equal(await run('/auth/login', async () => 'login', {
    compatAuthCookie: true, data: { recoverySupported: false },
  }), 'login')
  await assert.rejects(run('/auth/session/restore', async () => 'bad', { compatAuthCookie: true }), { code: 'AUTH_LOCK_UNAVAILABLE' })
  // 无 Web Locks 时撤销不得裸跑；空 proof 的本地防护由 store 层覆盖（上一用例）
  await assert.rejects(run('/auth/logout', async () => 'bad', {}), { code: 'AUTH_LOCK_UNAVAILABLE' })
})

test('current source keeps cookie secrets JSON-ignored and old pending strings display-only', async () => {
  const backend = new URL('../pojo/src/main/java/com/bitledger/pojo/vo/', root)
  const trust = await readFile(new URL('DeviceTrustResultVO.java', backend), 'utf8')
  const unlock = await readFile(new URL('WebAuthnUnlockResultVO.java', backend), 'utf8')
  const login = await readFile(new URL('LoginRespVO.java', backend), 'utf8')
  assert.match(trust, /@JsonIgnore\s+private String cookieValue/)
  assert.match(unlock, /@JsonIgnore\s+private String sessionCookieSecret/)
  assert.match(login, /@JsonIgnore\s+private String sessionCookieSecret/)
  const { api, storage } = await loadAuthTokenHarness()
  storage.set('bitledger_pending_revoke', 'logout')
  assert.equal(api.getPendingRevoke(), 'logout')
  assert.equal(api.getPendingRevokeSnapshot(), null)
})

// 设备验证页真实方法的夹具：原生 WebAuthn 与 verify 都成功/失败由 mock 控制，
// verify 响应体按真实 DeviceTrustResultVO（无 token）构造。
async function loadSecurityIndexPage({ registerVerify, trustVerify } = {}) {
  const text = await source('src/pages/security/index.vue')
  const start = text.indexOf('<script>') + '<script>'.length
  const end = text.indexOf('</script>')
  assert.ok(start > '<script>'.length && end > start, 'security page script block must exist')
  const code = text.slice(start, end)
    .replace(/import[\s\S]*?from ['"][^'"]+['"]\s*/g, '')
    .replace('export default', 'return')
  const state = { token: 'session-token', gen: 0, epoch: 1 }
  const calls = { registerVerify: [], trustVerify: [], toasts: [] }
  const deps = {
    CategoryIcon: {},
    DesktopTabNav: {},
    getWebAuthnStatus: async () => ({ enabled: true, credentialEnabled: false, deviceSessionActive: false }),
    registerWebAuthnOptions: async () => ({ optionsJson: '{"challenge":"register"}' }),
    registerWebAuthnVerify: async (credentialJson) => {
      calls.registerVerify.push(credentialJson)
      return registerVerify ? registerVerify({ state }) : { expiresTime: 1, deviceRevokeProof: 'register-proof' }
    },
    trustWebAuthnOptions: async () => ({ optionsJson: '{"challenge":"trust"}' }),
    trustWebAuthnVerify: async (credentialJson) => {
      calls.trustVerify.push(credentialJson)
      return trustVerify ? trustVerify({ state }) : { expiresTime: 1, deviceRevokeProof: 'trust-proof' }
    },
    disableWebAuthnOptions: async () => ({ optionsJson: '{}' }),
    disableWebAuthnVerify: async () => {},
    changePassword: async () => {},
    useUserStore: () => { throw new Error('设备验证成功判定不得读写用户 store/JWT') },
    checkWebAuthnSupport: async () => ({ supported: true }),
    createCredential: async () => '{"id":"register-credential"}',
    getCredential: async () => '{"id":"trust-credential"}',
    handleError: () => {},
    getAuthToken: () => state.token,
    getSessionGeneration: () => state.gen,
    readSharedAuthEpoch: () => ({ ok: true, value: state.epoch }),
    isQualificationCurrent: (q) => !!q && q.gen === state.gen && !!q.epoch && q.epoch.ok && q.epoch.value === state.epoch,
    uni: { showToast: (o) => calls.toasts.push(o.title), showModal() { throw new Error('unexpected modal') } },
  }
  const options = new Function(...Object.keys(deps), code)(...Object.values(deps))
  assert.equal(options.name, 'SecurityIndex')
  const vm = Object.assign({}, options.data(), options.methods)
  vm.enabled = true
  return { vm, state, calls }
}

test('security page treats register/trust verify success as trusted without installing a new JWT', async () => {
  assert.doesNotMatch(await source('src/pages/security/index.vue'), /replaceDeviceToken|result\.token/)
  const enable = await loadSecurityIndexPage()
  await enable.vm.onEnable()
  assert.deepEqual(enable.calls.registerVerify, ['{"id":"register-credential"}'])
  assert.deepEqual(enable.calls.toasts, ['设备验证已开启'])
  assert.equal(enable.vm.errorText, '')
  assert.equal(enable.vm.busy, false)
  assert.equal(enable.vm.credentialEnabled, true)
  assert.equal(enable.vm.deviceSessionActive, true)
  const trust = await loadSecurityIndexPage()
  await trust.vm.onReTrust()
  assert.deepEqual(trust.calls.trustVerify, ['{"id":"trust-credential"}'])
  assert.deepEqual(trust.calls.toasts, ['已重新信任此设备'])
  assert.equal(trust.vm.errorText, '')
  assert.equal(trust.vm.busy, false)
  assert.equal(trust.vm.deviceSessionActive, true)
})

test('security page still reports verify business failure honestly', async () => {
  const enable = await loadSecurityIndexPage({ registerVerify: async () => { throw { msg: '设备验证注册校验失败' } } })
  await enable.vm.onEnable()
  assert.equal(enable.vm.errorText, '设备验证注册校验失败')
  assert.deepEqual(enable.calls.toasts, [])
  assert.equal(enable.vm.credentialEnabled, false)
  assert.equal(enable.vm.deviceSessionActive, false)
  assert.equal(enable.vm.busy, false)
  const trust = await loadSecurityIndexPage({ trustVerify: async () => { throw { name: 'NotAllowedError' } } })
  await trust.vm.onReTrust()
  assert.equal(trust.vm.errorText, '已取消或未获授权，请重试')
  assert.deepEqual(trust.calls.toasts, [])
  assert.equal(trust.vm.deviceSessionActive, false)
})

test('late security verify results cannot overwrite the UI of a switched session', async () => {
  const tokenSwapped = await loadSecurityIndexPage({ registerVerify: async ({ state }) => { state.token = 'other-session-token' } })
  await tokenSwapped.vm.onEnable()
  assert.deepEqual(tokenSwapped.calls.toasts, [])
  assert.equal(tokenSwapped.vm.credentialEnabled, false)
  assert.equal(tokenSwapped.vm.deviceSessionActive, false)
  assert.equal(tokenSwapped.vm.errorText, '')
  assert.equal(tokenSwapped.vm.busy, false)
  const epochBumped = await loadSecurityIndexPage({ trustVerify: async ({ state }) => { state.epoch += 1 } })
  await epochBumped.vm.onReTrust()
  assert.deepEqual(epochBumped.calls.toasts, [])
  assert.equal(epochBumped.vm.deviceSessionActive, false)
  const generationBumped = await loadSecurityIndexPage({ trustVerify: async ({ state }) => { state.gen += 1 } })
  await generationBumped.vm.onReTrust()
  assert.deepEqual(generationBumped.calls.toasts, [])
  assert.equal(generationBumped.vm.deviceSessionActive, false)
  // 迟到失败也不展示给已切换的会话
  const lateFailure = await loadSecurityIndexPage({
    trustVerify: async ({ state }) => { state.token = 'other-session-token'; throw { msg: '服务端拒绝' } },
  })
  await lateFailure.vm.onReTrust()
  assert.deepEqual(lateFailure.calls.toasts, [])
  assert.equal(lateFailure.vm.errorText, '')
})

// 真实请求层夹具：加载 src/utils/request.js 真源码（仅替换 @/utils/authToken 依赖与 uni/navigator），
// 用于验证 doRequest 的 success 判定，不重写请求逻辑。
async function loadRequestLayerHarness({ response } = {}) {
  let code = await source('src/utils/request.js')
  code = code.replace(/import\s*\{[\s\S]*?\}\s*from\s*['"][^'"]+['"]\s*/, '')
    .replace(/^export\s+/gm, '')
  code += '\nreturn { request, normalizeAuthPath, isAuthCookiePath }'
  const epoch = 1
  const deps = {
    getAuthToken: () => '',
    clearAuthToken() {},
    clearLegacyTokenStorage() {},
    isSessionSuppressed: () => false,
    getTokenAuthEpoch: () => null,
    readSharedAuthEpoch: () => ({ ok: true, value: epoch }),
    preflightSharedAuthStorage: () => ({ ok: true, value: epoch }),
    publishSharedAuthEpoch: (value) => ({ ok: true, value }),
    isSessionUnavailable: () => false,
    markSessionUnavailable() {},
    bumpSessionGeneration: () => 1,
    getSessionGeneration: () => 0,
  }
  const sent = []
  const uni = {
    request(options) {
      sent.push({ url: options.url, method: options.method, header: options.header })
      Promise.resolve().then(() => {
        const res = response(options)
        // 形如 { errMsg } 视为 HTTP 层失败（网络/超时），否则按 uni.request success 回调
        if (res && res.errMsg) options.fail(res)
        else options.success(res)
      })
      return { abort() {} }
    },
    removeStorageSync() {},
    setStorageSync() {},
    getStorageSync() { return undefined },
    reLaunch() {},
  }
  // 与真实 H5 一致：Web Locks 可用，认证写 Cookie 请求持锁执行
  const navigator = { locks: { request: (name, opts, cb) => Promise.resolve().then(cb) } }
  const api = new Function('uni', 'navigator', ...Object.keys(deps), code)(uni, navigator, ...Object.values(deps))
  return { api, sent }
}

async function logoutOutcome(response, { url = '/auth/logout', method = 'POST', data = {} } = {}) {
  const harness = await loadRequestLayerHarness({ response: () => response })
  const outcome = await harness.api.request({ url, method, data, skipAuthRedirect: true, bypassGate: true })
    .then((value) => ({ resolved: true, value }), (error) => ({ resolved: false, error }))
  return { ...outcome, sent: harness.sent }
}

test('logout accepts only the real void 200 empty response', async () => {
  for (const empty of ['', null, undefined]) {
    const outcome = await logoutOutcome({ statusCode: 200, data: empty, header: {} })
    assert.equal(outcome.resolved, true, `200 + ${String(empty)} 空体应视为退出成功`)
    assert.equal(outcome.value, undefined)
    assert.deepEqual(outcome.sent[0], { url: '/api/auth/logout', method: 'POST', header: { 'Content-Type': 'application/json' } })
  }
  // 明确 /api 前缀的同一内部路径同样命中
  const prefixed = await logoutOutcome({ statusCode: 200, data: '' }, { url: '/api/auth/logout' })
  assert.equal(prefixed.resolved, true)
  assert.equal(prefixed.sent[0].url, '/api/auth/logout')
})

test('logout keeps the CommonResult contract for bodies that are not empty', async () => {
  const ok = await logoutOutcome({ statusCode: 200, data: { code: 0, data: null, msg: '' } })
  assert.equal(ok.resolved, true)
  assert.equal(ok.value, null)
  const business = await logoutOutcome({ statusCode: 200, data: { code: 400, msg: '请求参数不正确' } })
  assert.equal(business.resolved, false)
  assert.deepEqual(business.error, { code: 400, msg: '请求参数不正确' })
})

test('logout empty-body success does not widen to other statuses, paths, methods or shapes', async () => {
  const rejected = [
    [{ statusCode: 401, data: '' }, {}, '401 空体'],
    [{ statusCode: 403, data: '' }, {}, '403 空体'],
    [{ statusCode: 500, data: '' }, {}, '500 空体'],
    [{ data: '' }, {}, '缺 statusCode'],
    [{ statusCode: 201, data: '' }, {}, '201 空体'],
    [{ statusCode: 200, data: '   ' }, {}, '空白串'],
    [{ statusCode: 200, data: '<html>ok</html>' }, {}, 'HTML'],
    [{ statusCode: 200, data: {} }, {}, '空对象'],
    [{ statusCode: 200, data: [] }, {}, '空数组'],
    [{ statusCode: 200, data: 0 }, {}, '数字 0'],
    [{ statusCode: 200, data: '' }, { url: '/auth/session/lock' }, '同层其它 void 路径未纳入'],
    [{ statusCode: 200, data: '' }, { url: '/auth/password' }, '改密路径未纳入'],
    [{ statusCode: 200, data: '' }, { method: 'GET' }, 'GET 同路径未纳入'],
  ]
  for (const [response, extra, label] of rejected) {
    const outcome = await logoutOutcome(response, extra)
    assert.equal(outcome.resolved, false, `${label} 必须仍拒绝`)
    // 诚实失败：CommonResult 之外的失败为 -1，改密等需身份资格的路径为受控 stale
    assert.ok([-1, 'AUTH_OPERATION_STALE'].includes(outcome.error.code), `${label} 应保持诚实失败，实际 ${outcome.error.code}`)
  }
  const network = await logoutOutcome({ errMsg: 'request:fail' })
  assert.equal(network.resolved, false)
  assert.deepEqual(network.error, { code: -1, msg: '网络异常，请重试' })
  const timeout = await logoutOutcome({ errMsg: 'request:fail timeout' })
  assert.deepEqual(timeout.error, { code: -1, msg: '请求超时，请重试' })
})

test('resolved void logout clears the pending revoke without the unfinished toast', async () => {
  const layer = await loadRequestLayerHarness({ response: () => ({ statusCode: 200, data: '', header: {} }) })
  const harness = await userStoreHarness({
    logoutApi: (proof, deviceProof) => layer.api.request({
      url: '/auth/logout', method: 'POST', data: { revokeProof: proof, deviceRevokeProof: deviceProof }, skipAuthRedirect: true, bypassGate: true,
    }),
  })
  harness.setActiveProofs({ logout: 'proof-logout', device: 'proof-device' })
  await harness.store.logout()
  assert.deepEqual(harness.toasts, [])
  assert.equal(harness.storage.has('pending'), false)
})
