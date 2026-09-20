<script>
import { useUserStore } from '@/store/user'
import { useThemeStore } from '@/store/theme'
import { getAuthToken, clearLegacyTokenStorage } from '@/utils/authToken'

// 后台超过 30 秒需重新验证（B 批可信设备）
const RELOCK_THRESHOLD_MS = 30 * 1000

export default {
  onLaunch: function () {
    console.log('App Launch')
    // 升级清理：主动删除旧持久化 bitledger_token（access JWT 只存内存）
    clearLegacyTokenStorage()
    // 主题初始化（最早）：init → applyTheme → applyNativeUI（导航栏+tabBar 首次同步）
    const themeStore = useThemeStore()
    themeStore.init()
    // 冷启动恢复登录态（token + userInfo）并同步服务端主题：
    // await init 完成后再 syncThemeFromServer，保证用户信息就绪且整个启动只发一次 /auth/me；
    // 无 token 时 init 直接完成，不触发 /auth/me
    const userStore = useUserStore()
    // 本次启动的主题同步是否已成功完成：仅当启动链完整执行 syncThemeFromServer 后置 true；
    // 失败/未执行保持 false，onShow 据此判断是否需要兜底补偿（避免同次 onShow 重复执行启动同步）
    this._launchThemeSynced = false
    // 启动链自带 catch 自我消化，避免未处理 rejection；成功与否由 _launchThemeSynced 单独记录
    this._initPromise = userStore
      .init()
      .then(() => {
        // 登录态校验（等待 init 结束，避免竞态）
        this.checkLogin()
        // 已登录态拉服务端主题（fetchFromServer → applyTheme → applyNativeUI 已自动同步）
        return this.syncThemeFromServer()
      })
      .then(() => {
        // 启动同步完整执行（无 token 时 syncThemeFromServer 为 no-op，同样视为完成）
        this._launchThemeSynced = true
      })
      .catch(() => {
        // 启动链异常（init/校验/同步失败）：保持未完成标记，onShow 仍可兜底补偿；
        // 主题同步本身按现有容错处理，此处不向上抛，避免未处理 rejection
        this._launchThemeSynced = false
      })
    // 记录启动时间（无后台时间可依赖时视为无法确定 → 冷启动不自动重锁，靠 onShow 兜底）
    this._lastActiveAt = Date.now()
    // H5 visibilitychange：切后台 >30s 回前台时清 token 并重锁（避免依赖 setTimeout）
    this.bindVisibilityChange()
  },
  onShow: function () {
    console.log('App Show')
    // 启动主题同步链兜底：仅当本次启动同步未完成时，才在 init 完成后补偿一次；
    // 若启动链已成功同步（_launchThemeSynced=true），同次 onShow 不再重复执行
    if (this._initPromise && !this._launchThemeSynced) {
      const p = this._initPromise
      this._initPromise = null
      p.finally(() => {
        // 启动链已成功完成的场景（例如 onShow 挂载时链仍在途、随后成功），不再补偿
        if (!this._launchThemeSynced) {
          this.ensureThemeSynced()
        }
      }).catch(() => {
        // 补偿链失败不影响 App 生命周期
      })
    }
    // 从后台返回：若离开超过 30 秒则清 access token 并重锁（无离开记录按重锁处理）
    if (this.shouldRelock()) {
      this.relock()
    }
  },
  onHide: function () {
    console.log('App Hide')
    this._lastActiveAt = Date.now()
  },
  methods: {
    shouldRelock() {
      // 未记录后台时间 → 无法确定，重锁
      if (!this._lastActiveAt) return true
      return Date.now() - this._lastActiveAt > RELOCK_THRESHOLD_MS
    },
    relock() {
      // 仅清本地会话（不调后端 logout、不撤销可信设备）；页面栈保留，reLaunch 到解锁页
      const token = getAuthToken()
      if (!token) return
      useUserStore().clearLocalSession()
      const pages = getCurrentPages()
      const current = pages.length > 0 ? pages[pages.length - 1].route : ''
      if (current !== 'pages/unlock/index' && current !== 'pages/login/login') {
        uni.reLaunch({ url: '/pages/unlock/index' })
      }
    },
    checkLogin() {
      const token = getAuthToken()
      if (token) return
      const pages = getCurrentPages()
      const current = pages.length > 0 ? pages[pages.length - 1].route : ''
      if (current !== 'pages/login/login' && current !== 'pages/unlock/index') {
        uni.reLaunch({ url: '/pages/unlock/index' })
      }
    },
    // 重新登录/解锁后幂等同步服务端主题（登录/解锁写入 token 后调用）
    syncThemeAfterLogin() {
      if (getAuthToken() && useUserStore().userInfo) {
        this.syncThemeFromServer()
      }
    },
    // 启动主题同步链兜底：init 完成后若用户信息已就绪则补同步（onShow 幂等复用，不重复 /auth/me）
    ensureThemeSynced() {
      if (getAuthToken() && useUserStore().userInfo) {
        this.syncThemeFromServer()
      }
    },
    bindVisibilityChange() {
      // #ifdef H5
      if (typeof document !== 'undefined') {
        document.addEventListener('visibilitychange', () => {
          if (document.visibilityState === 'hidden') {
            this._lastActiveAt = Date.now()
          } else if (document.visibilityState === 'visible') {
            if (this.shouldRelock()) {
              this.relock()
            }
          }
        })
      }
      // #endif
    },
    async syncThemeFromServer() {
      // token 存于内存，以此判断登录态
      const token = getAuthToken()
      if (!token) return
      // 已在 onLaunch await userStore.init()：同一内存 token 下整个启动最多一次 /auth/me。
      // 此处只消费 init 已拉取的用户信息（含 WebAuthn 解锁后进入首页的情况：此时 token 与 userInfo
      // 已由解锁/登录流程写入，本方法被 onShow 兜底调用时不重复请求 /auth/me）。
      const userStore = useUserStore()
      const me = userStore.userInfo
      if (me && me.theme) {
        const themeStore = useThemeStore()
        themeStore.fetchFromServer(me.theme)
      }
    },
  },
}
</script>

<style>
@import "@/static/styles/theme.css";

/* 全局基础样式跟随主题 */
page {
  background: var(--bg);
  color: var(--text-primary);
  font-family: var(--font-family);
  transition: background-color 200ms, color 200ms;
}

/*每个页面公共css */
</style>
