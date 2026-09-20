import { defineStore } from 'pinia'
import { registerUser, loginUser, getMe, logoutApi } from '@/api/auth'
import { useLedgerStore } from '@/store/ledger'
import { setAuthToken, getAuthToken, clearAuthToken, clearLegacyTokenStorage } from '@/utils/authToken'

/**
 * 用户 store
 * - 管理登录 token + 用户信息
 * - access JWT 只存内存（utils/authToken.js 集中管理），不持久化到任何 storage；
 *   升级时由 authToken.clearLegacyTokenStorage 删除旧 bitledger_token。
 */
export const useUserStore = defineStore('user', {
  state: () => ({
    // 从内存恢复 token（冷启动自然为空；有 token 且无用户信息时由 init 静默拉取）
    token: getAuthToken() || '',
    userInfo: null,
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
      clearAuthToken()
      clearLegacyTokenStorage()
      uni.removeStorageSync('bitledger_current_ledger')
      const ledgerStore = useLedgerStore()
      if (ledgerStore) {
        ledgerStore.currentLedgerId = null
        ledgerStore.ledgerList = []
      }
    },
    /**
     * 恢复会话（登录/解锁共用）：
     * - 先清旧状态 → 写内存 JWT + store token（JWT 只存内存，不落 storage/日志）
     * - 有 userInfo 直接用，否则 await fetchMe
     * - 然后 await ledgerStore.loadLedgerList，成功才返回
     * - 任一步失败再次 clear 并抛出；空 token 显式拒绝（不写空会话）
     * @param {String} token 服务端签发的 access JWT
     * @param {Object} [userInfo] 可选用户信息（密码登录响应直接带 user，免 /auth/me）
     * @returns {Promise<Object>} 用户信息
     */
    async restoreSession(token, userInfo) {
      if (!token) {
        throw new Error('无效的会话令牌')
      }
      this.clearLocalSession()
      try {
        setAuthToken(token)
        this.token = token
        if (userInfo) {
          this.userInfo = userInfo
        } else {
          await this.fetchMe()
        }
        const ledgerStore = useLedgerStore()
        await ledgerStore.loadLedgerList()
      } catch (err) {
        this.clearLocalSession()
        throw err
      }
      return this.userInfo
    },
    /**
     * 登录：密码登录响应带 user 直接复用 restoreSession（恢复用户与新账本）
     * @param {Object} form { username, password }
     * @returns {Promise<Object>} 登录接口返回的 data
     */
    async login(form) {
      const data = await loginUser(form)
      if (data && data.token) {
        await this.restoreSession(data.token, data.user || null)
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
     * 退出登录：先尽力调用后端 logout（撤销可信设备会话），
     * 失败不阻断；再复用 clearLocalSession 清本地会话，并跳转密码登录页。
     */
    async logout() {
      // 先通知后端撤销可信设备会话（失败不阻断本地清理）
      try {
        await logoutApi()
      } catch (e) {
        // 静默：网络失败也继续本地清理
      }
      this.clearLocalSession()
      uni.reLaunch({ url: '/pages/login/login' })
    },
    /**
     * 刷新当前用户信息
     */
    async fetchMe() {
      const info = await getMe()
      if (info) {
        this.userInfo = info
      }
      return this.userInfo
    },
    /**
     * 冷启动恢复：内存 token 有值且无用户信息时静默拉取
     * （登录态过期由 request 拦截处理；token 只在内存，刷新后自然清空）
     */
    async init() {
      if (!this.token) {
        this.token = getAuthToken() || ''
      }
      if (this.token && !this.userInfo) {
        try {
          await this.fetchMe()
        } catch (e) {
          // 静默：登录态可能过期，由 request 拦截处理
        }
      }
    },
  },
})
