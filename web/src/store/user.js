import { defineStore } from 'pinia'
import {
  registerUser,
  loginUser,
  getMe,
  logoutApi,
  restoreSession as restoreSessionApi,
  lockSession as lockSessionApi,
} from '@/api/auth'
import { useLedgerStore } from '@/store/ledger'
import {
  setAuthToken,
  getAuthToken,
  clearAuthToken,
  clearLegacyTokenStorage,
  bumpSessionGeneration,
  getSessionGeneration,
  isQualificationCurrent,
  readSharedAuthEpoch,
  bumpSharedAuthEpoch,
  markSessionSuppressed,
  clearSessionSuppressed,
  isSessionSuppressed,
  markPendingRevoke,
  getPendingRevoke,
  getPendingRevokeSnapshot,
  clearPendingRevoke,
  setActiveRevokeProofs,
  getActiveRevokeProofs,
  markSessionUnavailable,
  markSessionAvailable,
} from '@/utils/authToken'
import { AUTH_OPERATION_STALE, isAuthLockSupported } from '@/utils/request'

// 冷启动 Cookie 恢复的单一启动 Promise（并发 init 复用，避免多次恢复）
let bootstrapPromise = null

// 启动实例序号：每次开启新恢复自增；失效的旧恢复回调据此不写任何 state
let bootstrapSeq = 0

let fetchMeRequestSequence = 0

// 撤销操作快照：proof 仅短期绑定原 Cookie/会话/用途；持久化标记不含 Cookie secret/JWT。
function newRevokeOperation(type, proof, deviceProof, epoch) {
  return Object.freeze({
    type,
    proof: proof || '',
    deviceProof: deviceProof || '',
    originalEpoch: epoch,
    operationId: `${Date.now()}-${Math.random()}`,
  })
}

// 「登录会话恢复功能未启用」业务码（后端 LOGIN_SESSION_DISABLED）：旧无恢复能力，回退密码/设备登录
const LOGIN_SESSION_DISABLED_CODE = 1006002004

/**
 * 用户 store
 * - 管理登录 token + 用户信息
 * - access JWT 只存内存（utils/authToken.js 集中管理），不持久化到任何 storage；
 *   冷启动用 HttpOnly 恢复 Cookie（服务端会话）换取新内存 JWT，绝不在前端存储 token/secret。
 * - 所有异步恢复/登录写 state 前校验会话代际（generation），防止退出/切换账号后 late 响应复活会话。
 */
export const useUserStore = defineStore('user', {
  state: () => ({
    // 从内存恢复 token（冷启动自然为空；有 token 且无用户信息时由 init 静默拉取）
    token: getAuthToken() || '',
    userInfo: null,
    // 恢复状态：idle | restoring | ready | no-session | unavailable（unavailable=暂时失败可重试，Cookie 保留）
    restoreStatus: 'idle',
    initialized: false,
  }),
  getters: {
    isLogin(state) {
      return !!state.token
    },
  },
  actions: {
    /**
     * 仅清本地会话（不调后端、不撤销可信设备）：
     * - 清 user token/userInfo、内存 JWT、旧 token storage、bitledger_current_ledger
     * - 联动清 ledger Pinia 当前账本 id 与列表
     */
    clearLocalSession() {
      this.token = ''
      this.userInfo = null
      setActiveRevokeProofs(null)
      clearAuthToken()
      clearLegacyTokenStorage()
      uni.removeStorageSync('bitledger_current_ledger')
      const ledgerStore = useLedgerStore()
      if (ledgerStore) {
        ledgerStore.currentLedgerId = null
        ledgerStore.ledgerList = []
      }
    },
    replaceDeviceToken(token, expectedToken, generation, epoch) {
      if (!token || getAuthToken() !== expectedToken || this.token !== expectedToken
          || generation !== getSessionGeneration()
          || !isQualificationCurrent({ gen: generation, epoch })) return false
      setAuthToken(token, epoch)
      this.token = token
      return true
    },
    /**
     * 应用会话（内存 token + user + 账本），带代际保护：
     * 请求开始捕获的「本标签代际 + 共享认证代际」与当前不一致（期间登出/切换用户/跨标签新认证）时，
     * 丢弃本次写入，不落旧用户/旧账本。
     * @param {String} token 服务端签发的 access JWT
     * @param {Object} [userInfo] 可选用户信息
     * @param {Number} [generation] 期望的会话代际（可选）
     * @returns {Promise<Object|null>} 用户信息；资格失效返回 null
     */
    async applySession(token, userInfo, generation, epoch, revokeProofs) {
      const q = { gen: generation !== undefined ? generation : getSessionGeneration(), epoch: epoch !== undefined ? epoch : readSharedAuthEpoch() }
      if (!isQualificationCurrent(q)) {
        return null
      }
      if (revokeProofs !== undefined) setActiveRevokeProofs(revokeProofs)
      // 绑定为该认证自身的发布代际（q.epoch），不从当前代际重新认领
      setAuthToken(token, q.epoch)
      this.token = token
      this.userInfo = userInfo || null
      if (!this.userInfo) {
        await this.fetchMe({ bypassGate: true }, generation, q.epoch)
        if (!isQualificationCurrent(q)) {
          return null
        }
      }
      const ledgerStore = useLedgerStore()
      await ledgerStore.loadLedgerList({ bypassGate: true }, generation, q.epoch)
      if (!isQualificationCurrent(q)) {
        return null
      }
      return this.userInfo
    },
    /**
     * 恢复会话（登录/解锁共用）：
     * - 先清旧状态 → 写内存 JWT + store token（JWT 只存内存，不落 storage/日志）
     * - 任一步失败再次 clear 并抛出（仅资格仍有效时 clear，避免清掉并发新会话）
     * @param {String} token 服务端签发的 access JWT
     * @param {Object} [userInfo] 可选用户信息
     * @param {Number} [generation] 请求开始时捕获的代际（可选）
     * @returns {Promise<Object>} 用户信息
     */
    async restoreSession(token, userInfo, generation, epoch, revokeProofs) {
      if (!token) {
        throw new Error('无效的会话令牌')
      }
      const gen = generation !== undefined ? generation : getSessionGeneration()
      const q = { gen, epoch: epoch !== undefined ? epoch : readSharedAuthEpoch() }
      this.clearLocalSession()
      try {
        const info = await this.applySession(token, userInfo, gen, q.epoch, revokeProofs)
        // 真实认证 + 用户/账本全部加载完成后才置 ready，清除上次不可用状态（避免新登录仍显示重试）
        if (isQualificationCurrent(q)) {
          this.restoreStatus = 'ready'
          this.initialized = true
          markSessionAvailable()
        }
        return info
      } catch (err) {
        if (isQualificationCurrent(q)) {
          this.clearLocalSession()
        }
        throw err
      }
    },
    /**
     * 完成一次真正的密码/设备认证：递增会话代际、解除本地抑制、清除待重试退出标记、
     * 清除「会话暂不可用」态（新认证成功后旧 pending revoke 的重试按钮不再可用，避免误撤新会话 Cookie）
     */
    completeFreshAuth() {
      // 一次真正新认证：仅递增本标签代际 + 标记会话可用 + 丢弃旧会话 proof。
      // 抑制/待重试标记的清除必须等会话真正提交成功后再做（见 commitFreshAuth），
      // 避免被更新退出意图取代的旧认证误清新会话的抑制态。
      bumpSessionGeneration()
      markSessionAvailable()
      setActiveRevokeProofs(null)
    },
    /**
     * 会话真正提交成功（资格仍有效）后，才解除本地抑制并清除待重试退出标记
     */
    commitFreshAuth() {
      clearSessionSuppressed()
      clearPendingRevoke()
    },
    /**
     * 登录：密码登录响应带 user 直接复用 restoreSession（恢复用户与新账本）
     * <p>请求开始捕获代际；响应到达时若已退出/切换账号则丢弃 late 成功，不解除抑制/不写内存/不跳转
     * @param {Object} form { username, password }
     * @returns {Promise<Object>} 登录接口返回的 data
     */
    async login(form) {
      const startGen = getSessionGeneration()
      // 捕获本次 fresh 认证自身真正发布的共享代际（不随后从 current epoch 重新认领）
      let authEpoch = null
      const data = await loginUser(form, { onFreshQualification: (qf) => { authEpoch = qf.epoch } })
      if (startGen !== getSessionGeneration()) {
        // 登录期间已发生退出/切换用户：丢弃本次 late 成功，明确告知调用方取消（不得再展示成功/跳转）
        return { cancelled: true }
      }
      if (!authEpoch) authEpoch = readSharedAuthEpoch()
      // 认证自身资格：其发布代际必须仍是当前权威代际（此前若已被其他标签退出意图推进 → 取代）
      if (!isQualificationCurrent({ gen: startGen, epoch: authEpoch })) {
        return { cancelled: true }
      }
      if (data && data.token) {
        this.completeFreshAuth()
        const gen = getSessionGeneration()
        await this.restoreSession(data.token, data.user || null, gen, authEpoch,
          { lock: data.lockRevokeProof, logout: data.logoutRevokeProof, device: data.deviceRevokeProof })
        if (gen !== getSessionGeneration() || !isQualificationCurrent({ gen, epoch: authEpoch })) {
          // 恢复/加载期间又有新会话/退出意图介入：本次导航作废，且不清除抑制/待重试
          return { cancelled: true }
        }
        // 会话真正提交成功后才清除抑制与待重试标记
        this.commitFreshAuth()
      }
      return data
    },
    /**
     * 注册
     * @param {Object} form { username, password, nickname? }
     * @returns {Promise<Number>} 新用户 id
     */
    async register(form) {
      const data = await registerUser(form)
      return data
    },
    /**
     * 退出登录：
     * - 立即递增代际 + 标记抑制 + 清本地（不等 server 响应，杜绝可恢复窗口与 late 复活）
     * - 再尽力调用后端 logout 撤销服务端会话与设备；失败明确提示「服务器退出未完成，请重试」
     */
    async logout() {
      const existing = getPendingRevokeSnapshot()
      // A repeated click while the original logout is pending must not advance the
      // shared epoch and stale the request already carrying its captured proof.
      if (!getAuthToken() && existing && existing.type === 'logout') return
      const proofs = getActiveRevokeProofs() || {}
      bumpSessionGeneration()
      markSessionSuppressed()
      this.clearLocalSession()
      const gen = getSessionGeneration()
      // 发布退出意图（递增共享代际）：使并发在途 fresh 认证在返回时判定被取代，不发布新代际、
      // 不借此取消本次撤销；本次撤销以发布后的代际为自身资格。发布失败仍继续本地+服务端撤销。
      const intent = bumpSharedAuthEpoch()
      const myEpoch = intent.ok ? intent.value : null
      const operation = newRevokeOperation('logout', proofs.logout, proofs.device, myEpoch === null ? 0 : myEpoch)
      if (!operation.proof && !operation.deviceProof) {
        clearPendingRevoke()
        uni.reLaunch({ url: '/pages/login/login' })
        return
      }
      markPendingRevoke('logout', operation.proof, operation.originalEpoch, operation.operationId, operation.deviceProof)
      let serverError = null
      try {
        await logoutApi(operation.proof, operation.deviceProof)
      } catch (e) {
        serverError = e
      }
      if (gen !== getSessionGeneration()) {
        // 本标签已有新的真实登录/解锁：不覆盖其提示与导航
        return
      }
      if (myEpoch !== null) {
        const nowEpoch = readSharedAuthEpoch()
        if (!nowEpoch.ok || nowEpoch.value !== myEpoch) {
          // 其他标签已完成新认证/新的退出意图：本次旧撤销资格失效，不置/清 pending、不导航
          return
        }
      }
      if (serverError) {
        // 服务端撤销未确认：保留待重试快照（proof 非 Cookie/JWT），HttpOnly Cookie 由服务端失败时保留
        uni.showToast({ title: '本机已退出，服务器退出未完成，可重试', icon: 'none' })
      } else {
        clearPendingRevoke(operation.operationId)
      }
      uni.reLaunch({ url: '/pages/login/login' })
    },
    /**
     * 后台/主动锁定：立即清本地 + 抑制，再撤销服务端普通会话（保留可信设备 Cookie 供解锁）；
     * 服务端撤销失败明确反馈「服务器锁定未完成，请重试」（不静默当成功）。
     */
    async lock() {
      const existing = getPendingRevokeSnapshot()
      // Keep the first lock operation's proof/epoch intact across duplicate calls.
      if (!getAuthToken() && existing && existing.type === 'lock') return
      const proofs = getActiveRevokeProofs() || {}
      bumpSessionGeneration()
      markSessionSuppressed()
      this.clearLocalSession()
      const gen = getSessionGeneration()
      // 与 logout 一致：先发布退出意图代际，再以该代际为本次锁定撤销的资格
      const intent = bumpSharedAuthEpoch()
      const myEpoch = intent.ok ? intent.value : null
      const operation = newRevokeOperation('lock', proofs.lock, '', myEpoch === null ? 0 : myEpoch)
      if (!operation.proof) {
        clearPendingRevoke()
        return
      }
      markPendingRevoke('lock', operation.proof, operation.originalEpoch, operation.operationId)
      const epochStillMine = () => {
        if (myEpoch === null) return true
        const nowEpoch = readSharedAuthEpoch()
        return nowEpoch.ok && nowEpoch.value === myEpoch
      }
      try {
        await lockSessionApi(operation.proof)
        if (gen === getSessionGeneration() && epochStillMine()) {
          clearPendingRevoke(operation.operationId)
        }
      } catch (e) {
        // 服务端锁定未确认：保留待重试快照（proof 非 Cookie/JWT），Cookie 由服务端失败时保留供重试
        if (gen === getSessionGeneration() && epochStillMine()) {
          uni.showToast({ title: '本机已锁定，服务器锁定未完成，可重试', icon: 'none' })
        }
      }
    },
    /**
     * 重试「服务端退出/锁定未完成」：按待重试快照调用正确撤销端点（bypassGate、不依赖 Bearer），
     * 不恢复任何会话；成功后清除待重试标记（Cookie 由服务端确认撤销后清理）。
     * 重试不再发布新意图代际（避免误伤并发在途 fresh 认证），仅以快照代际作为自身资格。
     * @returns {Promise<String>} 'done' | 'failed' | 'none' | 'stale'
     */
    async retryRevoke() {
      const type = getPendingRevoke()
      if (!type) return 'none'
      const operation = getPendingRevokeSnapshot()
      if (!operation || operation.type !== type) {
        // 旧版纯字符串/无 proof 快照不具备重试资格，不借当前 Cookie 撤销新会话
        uni.showToast({ title: '原会话凭证不可用，请重新登录后确认退出', icon: 'none' })
        return 'failed'
      }
      const nowEpoch = readSharedAuthEpoch()
      if (!nowEpoch.ok || !operation.originalEpoch || nowEpoch.value !== operation.originalEpoch) return 'stale'
      try {
        if (type === 'lock') {
          await lockSessionApi(operation.proof)
        } else {
          await logoutApi(operation.proof, operation.deviceProof)
        }
        // 仅当本次操作资格仍有效时才清 pending（避免旧 retry 完成清掉新 pending/Cookie）
        const afterEpoch = readSharedAuthEpoch()
        if (!afterEpoch.ok || afterEpoch.value !== operation.originalEpoch) return 'stale'
        clearPendingRevoke(operation.operationId)
        return 'done'
      } catch (e) {
        if (e && e.code === AUTH_OPERATION_STALE) return 'stale'
        return 'failed'
      }
    },
    /**
     * 刷新当前用户信息（代际保护：await 期间退出/切换则不写入）
     * @param {Object} [options] 透传请求选项（恢复链内部传 { bypassGate: true }）
     * @param {Number} [generation] 请求开始时捕获的代际（可选）
     * @returns {Promise<Object|null>}
     */
    async fetchMe(options = {}, generation, epoch) {
      const q = { gen: generation !== undefined ? generation : getSessionGeneration(), epoch: epoch !== undefined ? epoch : readSharedAuthEpoch() }
      const requestSequence = ++fetchMeRequestSequence
      const info = await getMe(options)
      if (!isQualificationCurrent(q) || requestSequence !== fetchMeRequestSequence) {
        return null
      }
      if (info) {
        this.userInfo = info
      }
      return this.userInfo
    },
    /** 仅在认证资格、令牌和用户身份仍匹配时更新昵称，并保留其余用户资料。 */
    patchCurrentNickname(nickname, qualification, expectedToken, expectedUserId) {
      if (!isQualificationCurrent(qualification) || !expectedToken || getAuthToken() !== expectedToken
          || this.token !== expectedToken || !this.userInfo || this.userInfo.id !== expectedUserId) return false
      fetchMeRequestSequence++
      this.userInfo = { ...this.userInfo, nickname }
      return true
    },
    /**
     * 冷启动恢复（单一 Promise，幂等）：已初始化则直接返回当前状态（不重复恢复）；
     * force=true 用于「重试登录恢复」按钮。
     * @param {Object} [options] { force }
     * @returns {Promise<String>} restoreStatus
     */
    async init(options = {}) {
      const force = !!(options && options.force)
      // 已有在途恢复（含 force 重试）：复用同一 Promise，避免重叠恢复与旧 finally 清掉新实例
      if (bootstrapPromise) {
        return bootstrapPromise
      }
      if (this.initialized && !force) {
        return this.restoreStatus
      }
      if (force) {
        this.initialized = false
        this.restoreStatus = 'idle'
      }
      const mySeq = ++bootstrapSeq
      const myPromise = this._bootstrap(mySeq)
      bootstrapPromise = myPromise
      try {
        return await myPromise
      } finally {
        // 仅清理属于本次启动的 Promise（并发 force 复用同一实例，不误清）
        if (bootstrapPromise === myPromise) {
          bootstrapPromise = null
        }
      }
    },
    /**
     * 重试登录恢复（恢复暂时失败时由 UI 按钮调用）
     * @returns {Promise<String>} restoreStatus
     */
    async retryRestore() {
      return this.init({ force: true })
    },
    /**
     * 等待首次恢复完成（供页面在调用私有 API 前判断是否 ready）
     * @returns {Promise<String>} restoreStatus
     */
    whenReady() {
      if (this.restoreStatus === 'restoring' && bootstrapPromise) {
        return bootstrapPromise.then(() => this.restoreStatus)
      }
      return Promise.resolve(this.restoreStatus)
    },
    /**
     * 冷启动恢复真实逻辑：区分 401（无会话）与暂时网络/Redis 失败（保留 Cookie 可重试）
     * 所有异步后的写入（restoreStatus/token/userInfo/initialized/ledger/storage/异常清理）都必须满足
     * 「本标签代际 + 共享认证代际 + 本次启动实例」三者有效；失效只返回、不写、不清新 ready。
     * @param {Number} mySeq 本次启动实例序号
     * @returns {Promise<String>} restoreStatus
     */
    async _bootstrap(mySeq) {
      const q = { gen: getSessionGeneration(), epoch: readSharedAuthEpoch() }
      // 本标签未被取代：本次启动实例仍当前且本标签代际未变（不含共享代际比对）
      const notSupersededLocal = () => mySeq === bootstrapSeq && q.gen === getSessionGeneration()
      // 完整资格：本标签未被取代且共享代际仍等于捕获值
      const valid = () => notSupersededLocal() && isQualificationCurrent(q)
      // status：正常落定状态。observedEpoch（可选，仅 401 catch 分支传入）：该分支唯一一次资格读取的快照。
      // 传入快照时绝不复读共享代际——读故障一律判 unavailable（不因「下一读同 epoch 成功」把已观测故障洗回
      // restoring/ready）；读到明确新 epoch 则判为被取代只丢弃（保护 B）。从而修正「bool valid() 丢掉故障原因
      // + settle 复读同 epoch 成功再写回旧状态」的洗故障路径。
      const settle = (status, observedEpoch) => {
        if (!notSupersededLocal()) return this.restoreStatus
        if (observedEpoch !== undefined) {
          if (!observedEpoch || !observedEpoch.ok) {
            this.restoreStatus = 'unavailable'
            markSessionUnavailable()
            return this.restoreStatus
          }
          if (!q.epoch || !q.epoch.ok || observedEpoch.value !== q.epoch.value) {
            return this.restoreStatus
          }
          this.restoreStatus = status
          if (status === 'ready' || status === 'no-session') {
            markSessionAvailable()
          } else if (status === 'unavailable') {
            markSessionUnavailable()
          }
          return this.restoreStatus
        }
        // 共享存储不可读：不得 claim ready/no-session；仅写可重试 unavailable 并标记不可用
        if (!q.epoch || !q.epoch.ok) {
          this.restoreStatus = 'unavailable'
          markSessionUnavailable()
          return this.restoreStatus
        }
        const currentEpochSnapshot = readSharedAuthEpoch()
        if (!currentEpochSnapshot.ok) {
          this.restoreStatus = 'unavailable'
          markSessionUnavailable()
          return this.restoreStatus
        }
        if (currentEpochSnapshot.value !== q.epoch.value) {
          return this.restoreStatus
        }
        this.restoreStatus = status
        if (status === 'ready' || status === 'no-session') {
          markSessionAvailable()
        } else if (status === 'unavailable') {
          markSessionUnavailable()
        }
        return this.restoreStatus
      }
      if (!notSupersededLocal()) return this.restoreStatus
      if (!q.epoch || !q.epoch.ok) return settle('unavailable')
      this.restoreStatus = 'restoring'
      if (!this.token && !isAuthLockSupported()) {
        return settle('no-session')
      }
      try {
        // L4：先检查本地抑制态，再决定是否使用内存 token（主动退出/锁定后不复用旧 token）
        if (isSessionSuppressed()) {
          this.clearLocalSession()
          return settle('no-session')
        }
        if (!this.token) {
          this.token = getAuthToken() || ''
        }
        if (this.token) {
          // 热路径：有内存 token，补齐用户信息 + 账本（受代际 + 共享代际保护）
          if (!this.userInfo) {
            try {
              await this.fetchMe({ bypassGate: true }, q.gen)
            } catch (e) {
              if (!notSupersededLocal()) return this.restoreStatus
              return settle((e && e.code === 401) ? 'no-session' : 'unavailable')
            }
          }
          if (!notSupersededLocal()) return this.restoreStatus
          try {
            await useLedgerStore().loadLedgerList({ bypassGate: true }, q.gen)
          } catch (e) {
            // 账本未加载完不 claim ready（避免用旧/空账本放行私有 API）
            if (!notSupersededLocal()) return this.restoreStatus
            return settle('unavailable')
          }
          if (!notSupersededLocal()) return this.restoreStatus
          return settle('ready')
        }
        // 冷启动 Cookie 恢复
        let data
        try {
          data = await restoreSessionApi()
        } catch (err) {
          if (!notSupersededLocal()) return this.restoreStatus
          if (err && err.code === 401) {
            // 旧恢复 401：只有「完整资格仍当前」时才允许 clearLocalSession（其会 remove 共享
            // bitledger_current_ledger）。绝不删除/覆盖 B 的会话与共享账本选择。
            // 本标签实例/代际已被取代 → 只丢弃，不读不写。
            if (!notSupersededLocal()) return this.restoreStatus
            // 唯一一次资格读取快照：不先 bool valid() 丢掉故障原因、再由 settle 复读同 epoch 成功
            // 把 restoring/ready 写回而洗掉已观测的共享存储读故障。
            const obsEpoch = readSharedAuthEpoch()
            if (!obsEpoch.ok) {
              // 当前实例共享存储读故障 → 可重试 unavailable（markSessionUnavailable，不 clearLocalSession/
              // 共享账本）；即便其后复读同 epoch 成功也不洗掉该已观测故障，直到显式重试。
              return settle('unavailable', obsEpoch)
            }
            if (!q.epoch || !q.epoch.ok || obsEpoch.value !== q.epoch.value) {
              // 读到明确新共享 epoch（其他标签新认证/退出取代）→ 只丢弃，保护 B 状态与共享账本
              return this.restoreStatus
            }
            // 完整资格仍当前 → 清本 session + no-session（保留 B5 原行为）
            this.clearLocalSession()
            return settle('no-session', obsEpoch)
          }
          // 恢复功能未启用（业务码明确）：旧无恢复能力，回退密码/设备登录，不做无限网络重试
          if (err && err.code === LOGIN_SESSION_DISABLED_CODE) {
            return settle('no-session')
          }
          // 网络/Redis/共享存储暂时失败：保留 Cookie，可重试（共享存储故障 → unavailable + 阻止私请求）
          return settle('unavailable')
        }
        if (!notSupersededLocal()) return this.restoreStatus
        if (!data || !data.token) {
          return settle('no-session')
        }
        try {
          await this.applySession(data.token, data.user, q.gen, q.epoch,
            { lock: data.lockRevokeProof, logout: data.logoutRevokeProof, device: data.deviceRevokeProof })
        } catch (e) {
          // 账本等后续失败：保留内存 token，标记可重试（不清 Cookie）
          if (!notSupersededLocal()) return this.restoreStatus
          return settle('unavailable')
        }
        if (!notSupersededLocal()) return this.restoreStatus
        return settle('ready')
      } finally {
        // 仅当本次仍为当前启动实例且资格有效时才置 initialized；失效/共享存储故障不覆盖新 ready
        if (valid()) {
          this.initialized = true
        }
      }
    },
  },
})
