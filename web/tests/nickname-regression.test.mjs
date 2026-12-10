import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'

const deferred = () => {
  let resolve
  let reject
  const promise = new Promise((yes, no) => { resolve = yes; reject = no })
  return { promise, resolve, reject }
}
const tick = () => new Promise((resolve) => setImmediate(resolve))

async function loadStore({ getMe = async () => null } = {}) {
  let generation = 3
  let token = 'token-A'
  let revokeProofs = null
  const deps = {
    defineStore: (_name, options) => options,
    registerUser: async () => {}, loginUser: async () => {}, getMe,
    logoutApi: async () => {}, restoreSessionApi: async () => {}, lockSessionApi: async () => {},
    useLedgerStore: () => ({ currentLedgerId: null, ledgerList: [] }),
    setAuthToken: (value) => { token = value || '' }, getAuthToken: () => token,
    clearAuthToken: () => { token = '' }, clearLegacyTokenStorage() {},
    bumpSessionGeneration: () => ++generation, getSessionGeneration: () => generation,
    readSharedAuthEpoch: () => ({ ok: true, value: 1 }),
    isQualificationCurrent: (q) => !!q && q.gen === generation && !!q.epoch && q.epoch.ok,
    markSessionSuppressed() {}, clearSessionSuppressed() {}, isSessionSuppressed: () => false,
    markPendingRevoke() {}, getPendingRevoke: () => '', getPendingRevokeSnapshot: () => null, clearPendingRevoke() {},
    setActiveRevokeProofs: (value) => { revokeProofs = value }, getActiveRevokeProofs: () => revokeProofs,
    markSessionUnavailable() {}, markSessionAvailable() {}, AUTH_OPERATION_STALE: 'AUTH_OPERATION_STALE',
    isAuthLockSupported: () => true, uni: { removeStorageSync() {}, reLaunch() {} },
  }
  let source = await readFile(new URL('../src/store/user.js', import.meta.url), 'utf8')
  source = source.replace(/import[\s\S]*?from ['"][^'"]+['"]\s*/g, '')
    .replace('export const useUserStore =', 'const useUserStore =')
  const { options } = new Function(...Object.keys(deps), `${source}\nreturn { options: useUserStore }`)(...Object.values(deps))
  const store = Object.assign(options.state(), options.actions)
  return { store, generation: () => generation, setGeneration: (value) => { generation = value }, token: () => token, setToken: (value) => { token = value }, setProofs: (value) => { revokeProofs = value }, getProofs: () => revokeProofs }
}

async function loadPage(harness, api = async () => null) {
  const toast = []
  const deps = {
    CategoryIcon: {}, DesktopTabNav: {}, useUserStore: () => harness.store, useThemeStore: () => ({}),
    getTokenMonitorAccess: async () => false, awaitRestoreGate: async () => {}, updateUserNickname: api,
    getSessionGeneration: harness.generation, getAuthToken: harness.token,
    readSharedAuthEpoch: () => ({ ok: true, value: 1 }),
    isQualificationCurrent: (q) => !!q && q.gen === harness.generation() && !!q.epoch && q.epoch.ok,
  }
  let source = await readFile(new URL('../src/pages/mine/index.vue', import.meta.url), 'utf8')
  source = source.match(/<script>([\s\S]*?)<\/script>/)[1]
  source = source.replace(/import[\s\S]*?from ['"][^'"]+['"]\s*/g, '')
    .replace('export default {', 'const page = {')
  const options = new Function(...Object.keys(deps), `${source}\nreturn page`)(...Object.values(deps))
  const instance = Object.assign(options.data(), options.methods, { userStore: harness.store, themeStore: {}, syncCount: 0 })
  instance.syncUserInfo = function () { this.syncCount++ }
  globalThis.uni = { showToast: (value) => toast.push(value) }
  return { instance, toast }
}

test('页面真实打开、取消、空白/超长校验、同值不请求、trim 与 32 字符保存', async () => {
  let writes = 0
  const harness = await loadStore()
  harness.store.userInfo = { id: 42, username: 'account', nickname: '旧名', theme: 'A' }
  const { instance } = await loadPage(harness, async () => { writes++ })
  instance.onEditProfile()
  assert.equal(instance.nicknameEditor.value, '旧名')
  instance.closeNicknameEditor()
  assert.equal(writes, 0)
  instance.onEditProfile()
  instance.nicknameEditor.value = '   '
  await instance.saveNickname()
  assert.equal(instance.nicknameEditor.error, '昵称不能为空')
  instance.nicknameEditor.value = '新'.repeat(33)
  await instance.saveNickname()
  assert.equal(instance.nicknameEditor.error, '昵称不能超过 32 个字符')
  assert.equal(writes, 0)
  instance.nicknameEditor.value = '旧名'
  await instance.saveNickname()
  assert.equal(instance.nicknameEditor, null)
  assert.equal(writes, 0)
  instance.onEditProfile()
  instance.nicknameEditor.value = `  ${'新'.repeat(32)}  `
  await instance.saveNickname()
  assert.equal(writes, 1)
  assert.equal(harness.store.userInfo.nickname, '新'.repeat(32))
})

test('真实save阻止重复提交，写失败保留编辑值且原方法可重试', async () => {
  let write = deferred()
  let writes = 0
  const harness = await loadStore()
  harness.store.userInfo = { id: 42, username: 'account', nickname: '旧名', theme: 'A' }
  const { instance } = await loadPage(harness, () => { writes++; return write.promise })
  instance.onEditProfile()
  instance.nicknameEditor.value = '新名'
  const first = instance.saveNickname()
  const second = instance.saveNickname()
  assert.equal(writes, 1)
  write.reject(new Error('offline'))
  await Promise.all([first, second])
  assert.equal(instance.nicknameEditor.value, '新名')
  assert.match(instance.nicknameEditor.error, /保存失败/)
  write = deferred()
  const retry = instance.saveNickname()
  assert.equal(writes, 2)
  write.resolve(null)
  await retry
  assert.equal(harness.store.userInfo.nickname, '新名')
})

test('void写入后只patch昵称并刷新；刷新失败反馈已保存而非写入失败', async () => {
  const refresh = deferred()
  let getCalls = 0
  const harness = await loadStore({ getMe: () => { getCalls++; return refresh.promise } })
  harness.store.userInfo = { id: 42, username: 'account', nickname: '旧名', theme: 'A', status: 0 }
  const { instance, toast } = await loadPage(harness, async () => null)
  instance.onEditProfile()
  instance.nicknameEditor.value = '新名'
  const save = instance.saveNickname()
  await tick()
  assert.equal(harness.store.userInfo.nickname, '新名')
  assert.equal(harness.store.userInfo.theme, 'A')
  assert.equal(harness.store.userInfo.status, 0)
  assert.equal(harness.store.userInfo.username, 'account')
  assert.equal(instance.nicknameEditor, null)
  refresh.reject(new Error('refresh failed'))
  await save
  assert.equal(getCalls, 1)
  assert.ok(toast.some((item) => item.title.includes('昵称已保存')))
  assert.ok(!toast.some((item) => item.title.includes('保存失败')))
})

test('登出或新会话后迟到写入响应不修改新用户或其编辑状态', async () => {
  const write = deferred()
  const harness = await loadStore()
  harness.store.userInfo = { id: 42, nickname: '旧名', theme: 'A' }
  const { instance, toast } = await loadPage(harness, () => write.promise)
  instance.onEditProfile()
  instance.nicknameEditor.value = '被丢弃'
  const save = instance.saveNickname()
  await tick()
  harness.setGeneration(4)
  harness.setToken('token-B')
  harness.store.userInfo = { id: 99, nickname: '新账户', theme: 'E' }
  instance.onEditProfile()
  instance.nicknameEditor.value = '新会话编辑'
  instance.nicknameEditor.saving = true
  const replacementEditor = instance.nicknameEditor
  write.resolve(null)
  await save
  assert.deepEqual(harness.store.userInfo, { id: 99, nickname: '新账户', theme: 'E' })
  assert.equal(instance.nicknameEditor, replacementEditor)
  assert.equal(instance.nicknameEditor.saving, true)
  assert.equal(toast.length, 0)
})

test('同一用户ID的新会话期间迟到资料刷新不写新state、不toast、不关闭新编辑', async () => {
  const refresh = deferred()
  const harness = await loadStore({ getMe: () => refresh.promise })
  harness.store.userInfo = { id: 42, nickname: '原昵称', theme: 'A' }
  const { instance, toast } = await loadPage(harness, async () => null)
  instance.onEditProfile()
  instance.nicknameEditor.value = '已保存昵称'
  const save = instance.saveNickname()
  await tick()
  harness.setGeneration(4)
  harness.setToken('token-next')
  harness.store.userInfo = { id: 42, nickname: '新会话昵称', theme: 'E' }
  instance.onEditProfile()
  instance.nicknameEditor.value = '新会话草稿'
  instance.nicknameEditor.saving = true
  const newerEditor = instance.nicknameEditor
  refresh.resolve({ id: 42, nickname: '旧响应', theme: 'A' })
  await save
  assert.deepEqual(harness.store.userInfo, { id: 42, nickname: '新会话昵称', theme: 'E' })
  assert.equal(instance.nicknameEditor, newerEditor)
  assert.equal(instance.nicknameEditor.saving, true)
  assert.equal(toast.length, 0)
})

test('A刷新迟到时打开并保存B，A刷新成功或失败均不提示旧结果也不关闭B', async (t) => {
  for (const fail of [false, true]) {
    await t.test(fail ? 'refresh failure' : 'refresh success', async () => {
      const refresh = deferred()
      let writes = 0
      const harness = await loadStore({ getMe: () => refresh.promise })
      harness.store.userInfo = { id: 42, nickname: '原昵称', theme: 'A' }
      const { instance, toast } = await loadPage(harness, async () => { writes++; if (writes === 2) throw new Error('B failed') })
      instance.onEditProfile()
      instance.nicknameEditor.value = 'A'
      const saveA = instance.saveNickname()
      await tick()
      instance.onEditProfile()
      instance.nicknameEditor.value = 'B'
      await instance.saveNickname()
      assert.match(instance.nicknameEditor.error, /保存失败/)
      const priorToasts = toast.length
      if (fail) refresh.reject(new Error('A refresh failed'))
      else refresh.resolve({ id: 42, nickname: 'A', theme: 'A' })
      await saveA
      assert.equal(instance.nicknameEditor.value, 'B')
      assert.equal(toast.length, priorToasts)
    })
  }
})

test('仅patch昵称会立即作废旧me请求，不请求第二次且保留其余会话字段', async () => {
  const old = deferred()
  let calls = 0
  const harness = await loadStore({ getMe: () => { calls++; return old.promise } })
  harness.store.userInfo = { id: 42, username: 'account', nickname: '旧名', theme: 'B', status: 0 }
  harness.store.token = 'token-A'
  const proofs = { logout: 'proof-A' }
  harness.setProofs(proofs)
  const pending = harness.store.fetchMe()
  await tick()
  assert.equal(harness.store.patchCurrentNickname('新名', { gen: harness.generation(), epoch: { ok: true, value: 1 } }, 'token-A', 42), true)
  assert.deepEqual(harness.store.userInfo, { id: 42, username: 'account', nickname: '新名', theme: 'B', status: 0 })
  assert.equal(harness.store.token, 'token-A')
  old.resolve({ id: 42, username: 'old-response', nickname: '旧名', theme: 'A', status: 1 })
  await pending
  assert.equal(calls, 1)
  assert.deepEqual(harness.store.userInfo, { id: 42, username: 'account', nickname: '新名', theme: 'B', status: 0 })
  assert.deepEqual(harness.getProofs(), { logout: 'proof-A' })
})
