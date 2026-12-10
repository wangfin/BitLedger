<script>
import { useUserStore } from '@/store/user'
import { useThemeStore } from '@/store/theme'
import { getAuthToken, clearLegacyTokenStorage, bumpSessionGeneration, classifyTokenBinding } from '@/utils/authToken'
import { setRestoreGate } from '@/utils/request'
import { bindCrossTabSessionSync } from '@/utils/crossTabSession'

// 后台超过 30 分钟需重新验证（B 批可信设备；刷新/冷启动/超时后用可信设备快速解锁）
const RELOCK_THRESHOLD_MS = 30 * 60 * 1000

// 宽屏普通浏览器业务子页：增强 uni H5 已有的返回按钮，不新增按钮/不改返回调用。
// 与 DesktopTabNav 同一门控：display-mode:browser + fine hover + >=1100；已安装 PWA/iOS 主屏不进入。
const PC_BACK_MIN_WIDTH = 1100
const PC_BACK_PAGES = [
  'pages/ledger/list',
  'pages/bill/add',
  'pages/bill/batch',
  'pages/wallet/list',
  'pages/category/list',
  'pages/tag/list',
  'pages/category-keyword/list',
  'pages/budget/index',
  'pages/recurring/list',
  'pages/wishlist/list',
  'pages/backup/index',
  'pages/theme/index',
  'pages/ai/ocr',
  'pages/token-monitor/index',
]
const PC_BACK_BTN_CLASS = 'bl-pc-head-back'
const PC_BACK_TEXT_CLASS = 'bl-pc-back-text'

function pcBackMedia(query) {
  try {
    return !!(window.matchMedia && window.matchMedia(query).matches)
  } catch (e) {
    return false
  }
}

function detectPcBackMode() {
  if (typeof window === 'undefined' || typeof document === 'undefined') return false
  // iOS 传统主屏没有 display-mode 媒体特性，必须由 navigator.standalone 显式否决。
  if (window.navigator && window.navigator.standalone === true) return false
  if (!pcBackMedia('(display-mode: browser)')) return false
  if (pcBackMedia('(display-mode: standalone)')
      || pcBackMedia('(display-mode: minimal-ui)')
      || pcBackMedia('(display-mode: fullscreen)')
      || pcBackMedia('(display-mode: window-controls-overlay)')) {
    return false
  }
  if (!pcBackMedia('(hover: hover) and (pointer: fine)')) return false
  return window.innerWidth >= PC_BACK_MIN_WIDTH
}

function restoreAttr(el, name, value) {
  if (value === null) el.removeAttribute(name)
  else el.setAttribute(name, value)
}

function teardownPcBackButton(btn) {
  if (!btn || !btn.classList.contains(PC_BACK_BTN_CLASS)) return
  if (btn._blPcBackKeydown) {
    btn.removeEventListener('keydown', btn._blPcBackKeydown)
    btn._blPcBackKeydown = null
  }
  const text = btn.querySelector('.' + PC_BACK_TEXT_CLASS)
  if (text) text.remove()
  const prev = btn._blPcBackPrev || {}
  restoreAttr(btn, 'tabindex', prev.tabindex === undefined ? null : prev.tabindex)
  restoreAttr(btn, 'role', prev.role === undefined ? null : prev.role)
  restoreAttr(btn, 'aria-label', prev.ariaLabel === undefined ? null : prev.ariaLabel)
  btn.classList.remove(PC_BACK_BTN_CLASS)
  if (btn.dataset) delete btn.dataset.blPcBack
  btn._blPcBackPrev = null
}

function teardownPcBackPage(page) {
  if (!page) return
  page.querySelectorAll('.' + PC_BACK_BTN_CLASS).forEach(teardownPcBackButton)
}

function teardownPcBackButtons() {
  if (typeof document === 'undefined') return
  document.querySelectorAll('.' + PC_BACK_BTN_CLASS).forEach(teardownPcBackButton)
}

function applyPcBackButton(btn) {
  if (!btn) return
  if (btn.classList.contains(PC_BACK_BTN_CLASS) || (btn.dataset && btn.dataset.blPcBack === '1')) return
  btn._blPcBackPrev = {
    tabindex: btn.getAttribute('tabindex'),
    role: btn.getAttribute('role'),
    ariaLabel: btn.getAttribute('aria-label'),
  }
  if (btn.dataset) btn.dataset.blPcBack = '1'
  btn.classList.add(PC_BACK_BTN_CLASS)
  btn.setAttribute('tabindex', '0')
  if (!btn.hasAttribute('role')) btn.setAttribute('role', 'button')
  if (!btn.hasAttribute('aria-label')) btn.setAttribute('aria-label', '返回')
  const text = document.createElement('span')
  text.className = PC_BACK_TEXT_CLASS
  text.textContent = '← 返回'
  btn.appendChild(text)
  // 只转发原按钮的 click（Vue 绑定的 onPageHeadBackButton），不改返回目的地/历史规则。
  const onKeydown = (e) => {
    if (e.key !== 'Enter' && e.key !== ' ' && e.key !== 'Spacebar') return
    if (e.repeat || e.defaultPrevented || e.altKey || e.ctrlKey || e.metaKey) return
    e.preventDefault()
    btn.click()
  }
  btn.addEventListener('keydown', onKeydown)
  btn._blPcBackKeydown = onKeydown
}

function enhancePcBackButtons(app, enabled) {
  if (!app) return false
  const pages = Array.from(app.children || []).filter((el) => el.tagName === 'UNI-PAGE')
  if (!pages.length) {
    teardownPcBackButtons()
    document.documentElement.classList.remove('bl-pc-back')
    return false
  }
  const current = pages[pages.length - 1]
  pages.forEach((page) => {
    if (page !== current) teardownPcBackPage(page)
  })
  const route = current.getAttribute('data-page')
  const allowed = !!enabled && PC_BACK_PAGES.indexOf(route) !== -1
  // 只在白名单业务子页给 html 加类，登录/设备验证/安全页/tab 页完全不进入样式范围。
  document.documentElement.classList.toggle('bl-pc-back', allowed)
  if (!allowed) {
    teardownPcBackPage(current)
    return true
  }
  const head = current.querySelector('uni-page-head')
  if (!head) return false
  // 只在 uni H5 真实渲染出的默认返回按钮上增强；isQuit 不渲染时保持没有返回。
  const btn = head.querySelector('.uni-page-head-hd > .uni-page-head-btn')
  if (!btn) return true
  applyPcBackButton(btn)
  return true
}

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
    // 启动恢复门闸：恢复未结束前，非恢复链的普通请求在此等待，避免空内存 token 误 401；
    // 单一恢复 Promise：init 内部只有一次 /session/restore + /auth/me + /ledger/list
    const initPromise = userStore.init().finally(() => setRestoreGate(null))
    setRestoreGate(initPromise)
    // 启动链自带 catch 自我消化，避免未处理 rejection；成功与否由 _launchThemeSynced 单独记录
    this._initPromise = initPromise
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
    // H5 visibilitychange：切后台回前台时做服务器权威复验（不由本地计时撤销共享会话）
    this.bindVisibilityChange()
    // H5 跨标签 storage 同步：其他标签主动退出/锁定时本标签立即清内存并跳安全页
    this.bindStorageSync()
    // H5 PWA 安装支持：捕获 beforeinstallprompt / appinstalled / standalone（不自动弹安装）
    this.bindPwaInstall()
    // H5 宽屏普通浏览器：只增强业务子页已渲染的默认返回按钮
    this.bindPcBackEnhance()
  },
  beforeUnmount: function () {
    // 解绑所有 H5 全局监听（visibilitychange + storage + PWA），避免残留监听
    this.unbindVisibilityChange()
    this.unbindStorageSync()
    this.unbindPwaInstall()
    this.unbindNativeTabbarPress()
    this.unbindPcBackEnhance()
  },
  onShow: function () {
    console.log('App Show')
    // H5 原生底栏被动按压反馈：仅绑定可见 bottom tabbar 宿主，一次注册/清理
    this.bindNativeTabbarPress()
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
    // 从后台返回：>30min 时按会话绑定类型处理（见 handleResume）
    if (this.shouldRelock()) {
      this.handleResume()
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
    // 后台返回处理：按 token 是否绑定服务端 sid 会话分流（仅前端 UX 判定，服务端始终验签+会话校验）
    // - sid 会话：服务端按空闲/绝对期限权威判定，其他标签活跃时共享会话仍有效，不由本地计时撤销
    // - legacy/无法判定：保留原 30 分钟本地锁定保护（仅清本地并回解锁页，不调服务端撤销共享会话）
    handleResume() {
      const token = getAuthToken()
      if (!token) return
      if (classifyTokenBinding(token) === 'sid') {
        this.revalidateOnResume()
        return
      }
      this.relock()
    },
    relock() {
      // legacy 本地锁定：仅清本标签内存会话并回解锁页（不调后端、不撤销可信设备/共享会话）
      const token = getAuthToken()
      if (!token) return
      // 递增代际，使旧的 in-flight ledger/user 回调失效，不能再写新 state
      bumpSessionGeneration()
      useUserStore().clearLocalSession()
      const pages = getCurrentPages()
      const current = pages.length > 0 ? pages[pages.length - 1].route : ''
      if (current !== 'pages/unlock/index' && current !== 'pages/login/login') {
        uni.reLaunch({ url: '/pages/unlock/index' })
      }
    },
    // 后台回来只做服务器权威验证：发一次合法 /auth/me，由服务端按 sid 会话空闲/绝对期限判定；
    // 其他标签活跃时共享会话仍有效，不得用旧标签本地的 _lastActiveAt 误杀新会话。
    // 401 由 request 层清理并跳转 unlock/login；网络失败静默（可重试），不发心跳。
    revalidateOnResume() {
      const token = getAuthToken()
      if (!token) return
      useUserStore()
        .fetchMe()
        .catch(() => {
          // 静默：失效由 request 层处理，暂态失败后续请求可重试
        })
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
    // ==================== PWA 安装支持（H5） ====================
    // 捕获 beforeinstallprompt 供「我的」页用户主动点击触发安装；绝不自动弹出。
    bindPwaInstall() {
      // #ifdef H5
      if (typeof window === 'undefined' || typeof document === 'undefined') return
      this._deferredInstallPrompt = null
      this._pwaInstalled = false
      this._onBeforeInstallPrompt = (e) => {
        // 阻止浏览器默认安装 UI，改为由用户点击「安装 BitLedger」时调用 prompt()
        e.preventDefault()
        this._deferredInstallPrompt = e
      }
      this._onAppInstalled = () => {
        this._deferredInstallPrompt = null
        this._pwaInstalled = true
      }
      window.addEventListener('beforeinstallprompt', this._onBeforeInstallPrompt)
      window.addEventListener('appinstalled', this._onAppInstalled)
      // #endif
    },
    unbindPwaInstall() {
      // #ifdef H5
      if (typeof window === 'undefined') return
      if (this._onBeforeInstallPrompt) {
        window.removeEventListener('beforeinstallprompt', this._onBeforeInstallPrompt)
      }
      if (this._onAppInstalled) {
        window.removeEventListener('appinstalled', this._onAppInstalled)
      }
      this._deferredInstallPrompt = null
      // #endif
    },
    // ==================== H5 原生底栏按压淡显 ====================
  // CSS :active 在部分真实触屏不会稳定生效；这里只在 bottom tabbar 宿主上做一次被动委托，
  // 仅增删视觉 class，不拦截事件、不绑定点击、不新增请求；抬起/取消/拖动即清理。
  bindNativeTabbarPress() {
    // #ifdef H5
    if (typeof document === 'undefined') return
    if (this._tabbarPressHost) {
      if (this._tabbarPressHost.isConnected) return
      this.unbindNativeTabbarPress()
    }
    const host = document.querySelector('.uni-tabbar-bottom')
    if (!host) return
    let pressed = null
    let startX = 0
    let startY = 0
    const clear = () => {
      if (pressed) {
        pressed.classList.remove('bl-tabbar-press')
        pressed = null
      }
    }
    const onStart = (e) => {
      const target = e.target
      const item = target && target.closest ? target.closest('.uni-tabbar__item') : null
      if (!item || !host.contains(item)) return
      const point = e.touches && e.touches[0]
      if (!point) return
      clear()
      pressed = item
      startX = point.clientX
      startY = point.clientY
      item.classList.add('bl-tabbar-press')
    }
    const onMove = (e) => {
      if (!pressed) return
      const point = e.touches && e.touches[0]
      if (!point) return
      if (Math.abs(point.clientX - startX) > 8 || Math.abs(point.clientY - startY) > 8) clear()
    }
    const onEnd = () => clear()
    const onVisibility = () => {
      if (document.visibilityState === 'hidden') clear()
    }
    host.addEventListener('touchstart', onStart, { passive: true })
    host.addEventListener('touchmove', onMove, { passive: true })
    host.addEventListener('touchend', onEnd, { passive: true })
    host.addEventListener('touchcancel', onEnd, { passive: true })
    document.addEventListener('visibilitychange', onVisibility)
    this._tabbarPressHost = host
    this._tabbarPressClear = clear
    this._tabbarPressHandlers = { onStart, onMove, onEnd }
    this._tabbarPressVisibility = onVisibility
    // #endif
  },
  unbindNativeTabbarPress() {
    // #ifdef H5
    if (this._tabbarPressHost) {
      const { onStart, onMove, onEnd } = this._tabbarPressHandlers || {}
      this._tabbarPressHost.removeEventListener('touchstart', onStart)
      this._tabbarPressHost.removeEventListener('touchmove', onMove)
      this._tabbarPressHost.removeEventListener('touchend', onEnd)
      this._tabbarPressHost.removeEventListener('touchcancel', onEnd)
      if (this._tabbarPressVisibility) {
        document.removeEventListener('visibilitychange', this._tabbarPressVisibility)
      }
      if (this._tabbarPressClear) this._tabbarPressClear()
      this._tabbarPressHost = null
      this._tabbarPressHandlers = null
      this._tabbarPressClear = null
      this._tabbarPressVisibility = null
    }
    // #endif
  },
  // PWA 安装可用状态：仅当浏览器已捕获 beforeinstallprompt 且未消费时可用
    pwaInstallable() {
      // #ifdef H5
      if (typeof window === 'undefined') return false
      return !!this._deferredInstallPrompt
      // #endif
      // #ifndef H5
      return false
      // #endif
    },
    // 是否运行于独立窗口（已安装 / 已添加到主屏幕）
    // 单一方法同时覆盖两条路径，任一路径命中即视为已安装：
    // - iOS 主屏幕模式：window.navigator.standalone === true（传统 iOS 检测）
    // - Android/桌面/现代浏览器：window.matchMedia('(display-mode: standalone)').matches
    pwaStandalone() {
      // #ifdef H5
      if (typeof window === 'undefined') return false
      const iosStandalone = !!(window.navigator && window.navigator.standalone === true)
      const matchMediaStandalone = !!(window.matchMedia && window.matchMedia('(display-mode: standalone)').matches)
      return iosStandalone || matchMediaStandalone
      // #endif
      // #ifndef H5
      return false
      // #endif
    },
    // 是否已完成安装（appinstalled 事件触发）
    pwaInstalled() {
      // #ifdef H5
      return !!this._pwaInstalled
      // #endif
      // #ifndef H5
      return false
      // #endif
    },
    // 触发安装（必须由用户点击调用；无可用 prompt 时返回 false）
    promptPwaInstall() {
      // #ifdef H5
      const promptEvent = this._deferredInstallPrompt
      if (!promptEvent || typeof promptEvent.prompt !== 'function') return false
      promptEvent.prompt()
      // 无论用户接受与否，该事件只能使用一次
      promptEvent.userChoice
        .then(() => {
          this._deferredInstallPrompt = null
        })
        .catch(() => {
          this._deferredInstallPrompt = null
        })
      return true
      // #endif
      // #ifndef H5
      return false
      // #endif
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
        // 保存监听引用以便 beforeUnmount 解绑（避免匿名不可解绑的监听清理缺口）
        this._onVisibilityChange = () => {
          if (document.visibilityState === 'hidden') {
            this._lastActiveAt = Date.now()
          } else if (document.visibilityState === 'visible') {
            if (this.shouldRelock()) {
              this.handleResume()
            }
          }
        }
        document.addEventListener('visibilitychange', this._onVisibilityChange)
      }
      // #endif
    },
    unbindVisibilityChange() {
      // #ifdef H5
      if (typeof document === 'undefined') return
      if (this._onVisibilityChange) {
        document.removeEventListener('visibilitychange', this._onVisibilityChange)
        this._onVisibilityChange = null
      }
      // #endif
    },
    // H5 跨标签 storage 同步：其他标签主动退出/锁定时（写入抑制标记）本标签立即清内存并跳安全页；
    // 其他标签发布新认证/退出意图（共享认证代际变化）时本标签旧会话资格立即失效（仅清本地）。
    // 统一实现见 utils/crossTabSession.js（测试共用同一实现，不在此重复逻辑）。
    bindStorageSync() {
      // #ifdef H5
      this._crossTabUnbind = bindCrossTabSessionSync()
      // #endif
    },
    unbindStorageSync() {
      // #ifdef H5
      if (this._crossTabUnbind) {
        this._crossTabUnbind()
        this._crossTabUnbind = null
      }
      // #endif
    },
    // ==================== H5 宽屏业务子页返回增强 ====================
    // 只观察 uni-app 直接子级的路由壳（页面入栈/出栈），不监听页面内容变化；
    // 仅对当前可见页的已有默认返回按钮补文案与键盘语义，页面切换/缩窄时立即复原。
    bindPcBackEnhance() {
      // #ifdef H5
      if (typeof window === 'undefined' || typeof document === 'undefined') return
      if (this._pcBackObserver && this._pcBackApp && this._pcBackApp.isConnected) {
        this.applyPcBackMode()
        return
      }
      this.unbindPcBackEnhance()
      this._pcBackDestroyed = false
      this._pcBackBootAttempts = 0
      const start = () => {
        if (this._pcBackDestroyed) return
        const app = document.querySelector('uni-app')
        if (!app) {
          if (this._pcBackBootAttempts < 120) {
            this._pcBackBootAttempts += 1
            this._pcBackBootTimer = setTimeout(start, 16)
          }
          return
        }
        this._pcBackApp = app
        this._pcBackObserver = new MutationObserver(() => this.queuePcBackEnhance(0))
        this._pcBackObserver.observe(app, { childList: true })
        this._onPcBackResize = () => this.applyPcBackMode()
        window.addEventListener('resize', this._onPcBackResize)
        this.applyPcBackMode()
      }
      start()
      // #endif
    },
    unbindPcBackEnhance() {
      // #ifdef H5
      this._pcBackDestroyed = true
      if (this._pcBackBootTimer) {
        clearTimeout(this._pcBackBootTimer)
        this._pcBackBootTimer = null
      }
      if (this._pcBackTimer) {
        clearTimeout(this._pcBackTimer)
        this._pcBackTimer = null
      }
      if (this._pcBackObserver) {
        this._pcBackObserver.disconnect()
        this._pcBackObserver = null
      }
      if (this._onPcBackResize && typeof window !== 'undefined') {
        window.removeEventListener('resize', this._onPcBackResize)
      }
      this._onPcBackResize = null
      this._pcBackApp = null
      this._pcBackOn = false
      if (typeof document !== 'undefined' && document.documentElement) {
        document.documentElement.classList.remove('bl-pc-back')
      }
      teardownPcBackButtons()
      // #endif
    },
    applyPcBackMode() {
      // #ifdef H5
      if (typeof document === 'undefined' || !this._pcBackApp) return
      const on = detectPcBackMode()
      this._pcBackOn = on
      if (!on) {
        document.documentElement.classList.remove('bl-pc-back')
        teardownPcBackButtons()
        return
      }
      this.queuePcBackEnhance(0)
      // #endif
    },
    queuePcBackEnhance(attempt) {
      // #ifdef H5
      if (!this._pcBackOn || !this._pcBackApp) return
      if (this._pcBackTimer) clearTimeout(this._pcBackTimer)
      this._pcBackTimer = setTimeout(() => {
        this._pcBackTimer = null
        if (!this._pcBackOn || !this._pcBackApp) return
        // 页面壳先插入、页头随后渲染时做有限重试，避免引入持续轮询。
        const done = enhancePcBackButtons(this._pcBackApp, this._pcBackOn)
        if (!done && attempt < 8) this.queuePcBackEnhance(attempt + 1)
      }, attempt === 0 ? 0 : 50)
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

/* #ifdef H5 */
/* H5 控件按压反馈（opt-in）：只有显式加入 bl-press-* 的控件生效；
   不写全局 button/[role]/:active 选择器，不改变任何业务事件与布局。
   仅可用态生效：disabled/loading/aria-disabled/.disabled/.bl-press-busy 完全保留原样式。 */
.bl-press-scale:not([disabled]):not([loading]):not([aria-disabled="true"]):not(.disabled):not(.bl-press-busy) {
  transform: scale(1);
  transform-origin: center;
  transition: transform 220ms cubic-bezier(0.34, 1.56, 0.64, 1), opacity 140ms ease;
  -webkit-tap-highlight-color: transparent;
}
.bl-press-scale:not([disabled]):not([loading]):not([aria-disabled="true"]):not(.disabled):not(.bl-press-busy):active {
  transform: scale(0.94);
  transition-duration: 70ms;
}
.bl-press-fade:not([disabled]):not([loading]):not([aria-disabled="true"]):not(.disabled):not(.bl-press-busy) {
  transition: opacity 140ms ease, background-color 140ms ease;
  -webkit-tap-highlight-color: transparent;
}
.bl-press-fade:not([disabled]):not([loading]):not([aria-disabled="true"]):not(.disabled):not(.bl-press-busy):active {
  opacity: 0.72;
}
/* uni hover-class 触屏通道：仅 view/button 原生 hover 能力可加 bl-press-touch；
   与 :active 共用同一视觉，不替换标签/事件。 */
.bl-press-scale.bl-press-touch:not([disabled]):not([loading]):not([aria-disabled="true"]):not(.disabled):not(.bl-press-busy) {
  transform: scale(0.94);
  transition-duration: 70ms;
}
.bl-press-fade.bl-press-touch:not([disabled]):not([loading]):not([aria-disabled="true"]):not(.disabled):not(.bl-press-busy) {
  opacity: 0.72;
}
.bl-press-scale:focus-visible,
.bl-press-fade:focus-visible {
  outline: 2px solid var(--text-primary);
  outline-offset: 3px;
}
@media (hover: hover) and (pointer: fine) {
  .bl-press-scale:not([disabled]):not([loading]):not([aria-disabled="true"]):not(.disabled):not(.bl-press-busy):not(:active):hover { opacity: 0.96; }
  .bl-press-fade:not([disabled]):not([loading]):not([aria-disabled="true"]):not(.disabled):not(.bl-press-busy):not(:active):hover { opacity: 0.86; }
}
@media (prefers-reduced-motion: reduce) {
  .bl-press-scale:not([disabled]):not([loading]):not([aria-disabled="true"]):not(.disabled):not(.bl-press-busy),
  .bl-press-scale:not([disabled]):not([loading]):not([aria-disabled="true"]):not(.disabled):not(.bl-press-busy):active,
  .bl-press-scale.bl-press-touch:not([disabled]):not([loading]):not([aria-disabled="true"]):not(.disabled):not(.bl-press-busy),
  .bl-press-fade:not([disabled]):not([loading]):not([aria-disabled="true"]):not(.disabled):not(.bl-press-busy),
  .bl-press-fade.bl-press-touch:not([disabled]):not([loading]):not([aria-disabled="true"]):not(.disabled):not(.bl-press-busy) {
    transition: none;
  }
  .bl-press-scale:not([disabled]):not([loading]):not([aria-disabled="true"]):not(.disabled):not(.bl-press-busy):active,
  .bl-press-scale.bl-press-touch:not([disabled]):not([loading]):not([aria-disabled="true"]):not(.disabled):not(.bl-press-busy) {
    transform: none;
    opacity: 0.86;
  }
}

/* 宽屏普通浏览器业务子页：只增强 uni 已渲染的默认返回按钮（App 侧仅按同一门控加类）。
   移动端、已安装 PWA、iOS 主屏不会带 bl-pc-back，因此不出现新文案/尺寸/焦点。 */
html.bl-pc-back .uni-page-head-hd > .uni-page-head-btn.bl-pc-head-back {
  display: inline-flex;
  align-items: center;
  width: auto;
  height: 38px;
  margin: 0 4px 0 6px;
  padding: 0 12px;
  border: 1px solid var(--color-primary-200);
  border-radius: 8px;
  box-sizing: border-box;
  color: var(--text-primary);
  background: var(--color-primary-50);
  cursor: pointer;
  -webkit-user-select: none;
  user-select: none;
  -webkit-tap-highlight-color: transparent;
  transition: background-color 140ms ease, transform 140ms ease;
}

html.bl-pc-back .uni-page-head-btn.bl-pc-head-back > svg {
  display: none;
}

html.bl-pc-back .uni-page-head-btn.bl-pc-head-back .bl-pc-back-text {
  display: inline-block;
  font-size: 16px;
  font-weight: 500;
  line-height: 1;
  white-space: nowrap;
}

html.bl-pc-back .uni-page-head-btn.bl-pc-head-back:active {
  background: var(--color-primary-200);
  transform: scale(0.97);
}

html.bl-pc-back .uni-page-head-btn.bl-pc-head-back:focus-visible {
  outline: 2px solid var(--text-primary);
  outline-offset: 2px;
}

@media (hover: hover) and (pointer: fine) {
  html.bl-pc-back .uni-page-head-btn.bl-pc-head-back:not(:active):hover {
    background: var(--color-primary-100);
  }
}

@media (prefers-reduced-motion: reduce) {
  html.bl-pc-back .uni-page-head-btn.bl-pc-head-back {
    transition: none;
  }
  html.bl-pc-back .uni-page-head-btn.bl-pc-head-back:active {
    transform: none;
  }
}

/* 宽屏普通浏览器导航（DesktopTabNav 只在 display-mode:browser + fine hover + >=1100 时加类）。
   已安装 PWA、窄屏、未知显示模式不会命中；底栏保持原样。 */
html.bl-desktop-mode {
  --bl-desktop-nav-width: 216px;
  --tab-bar-height: 0px !important;
  --window-bottom: 0px !important;
}

/* H5 原生底栏原位按压淡显：只作用于可见的 bottom 原生 tabbar 项，不改布局/图标/选中色/点击。 */
.uni-tabbar-bottom .uni-tabbar .uni-tabbar__item {
  opacity: 1;
  transition: opacity 140ms ease;
  -webkit-tap-highlight-color: transparent;
}

.uni-tabbar-bottom .uni-tabbar .uni-tabbar__item:active,
.uni-tabbar-bottom .uni-tabbar .uni-tabbar__item.bl-tabbar-press {
  opacity: 0.72;
  transition-duration: 70ms;
}

@media (prefers-reduced-motion: reduce) {
  .uni-tabbar-bottom .uni-tabbar .uni-tabbar__item {
    transition: none;
  }
  .uni-tabbar-bottom .uni-tabbar .uni-tabbar__item:active,
  .uni-tabbar-bottom .uni-tabbar .uni-tabbar__item.bl-tabbar-press {
    opacity: 0.72;
    transition: none;
  }
}

html.bl-desktop-mode .uni-tabbar-bottom {
  display: none !important;
}

html.bl-desktop-mode .bill-page,
html.bl-desktop-mode .calendar-page,
html.bl-desktop-mode .asset-page,
html.bl-desktop-mode .stats-page,
html.bl-desktop-mode .mine-page {
  padding-left: var(--bl-desktop-nav-width);
  box-sizing: border-box;
}

/* 账单页：同一实例内重排，不复制数据加载与筛选状态。 */
html.bl-desktop-mode .bill-page {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  grid-template-areas:
    "ledger"
    "cta"
    "cards"
    "actions"
    "stats"
    "filters"
    "list";
  align-content: start;
  padding-right: 16px;
  padding-bottom: 40px;
}

html.bl-desktop-wide .bill-page {
  grid-template-columns: minmax(0, 1fr) 300px;
  grid-template-areas:
    "ledger aside"
    "cta aside"
    "cards aside"
    "actions aside"
    "stats aside"
    "filters aside"
    "list aside";
  column-gap: 20px;
}

html.bl-desktop-mode .bill-page > .ledger-bar,
html.bl-desktop-mode .bill-page > .dlp-root {
  grid-area: ledger;
}

html.bl-desktop-mode .bill-page > .dashboard-cards {
  grid-area: cards;
}

html.bl-desktop-mode .bill-page > .action-bar {
  grid-area: actions;
}

/* 宽屏账单操作区：主次动作同一排，14–15px 字、40px 点击高；仍复用同一批按钮与原有 guard。 */
html.bl-desktop-mode .bill-page > .action-bar {
  position: relative;
  z-index: 20;
  flex-wrap: wrap;
  align-items: center;
  justify-content: flex-end;
  gap: 10px;
  padding: 10px 20px 6px;
}

html.bl-desktop-mode .bill-page > .action-bar .action-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  margin-left: 0;
  min-height: 40px;
  padding: 0 16px;
  border-radius: 8px;
  font-size: var(--pc-font-body);
  line-height: 1.2;
  box-sizing: border-box;
}

html.bl-desktop-mode .bill-page > .action-bar .action-add {
  padding: 0 18px;
  font-size: var(--pc-font-card-title);
  font-weight: 600;
}

html.bl-desktop-mode .bill-page > .action-bar .action-add-plus {
  margin-right: 2px;
  font-size: var(--pc-font-card-title);
}

html.bl-desktop-mode .bill-page > .action-bar .help-btn {
  width: 40px;
  min-width: 40px;
  padding: 0;
  font-size: var(--pc-font-body);
}

html.bl-desktop-mode .bill-page > .bill-aside {
  grid-area: stats;
}

html.bl-desktop-mode .bill-page > .filter-bar {
  grid-area: filters;
}

html.bl-desktop-mode .bill-page > .list-wrap,
html.bl-desktop-mode .bill-page > .empty,
html.bl-desktop-mode .bill-page > .loading {
  grid-area: list;
}

/* 账单页仪表卡（共享组件）在 PC 的归一；移动端继续使用组件 rpx 原值。 */
html.bl-desktop-mode .bill-page .dashboard-cards .card-title,
html.bl-desktop-mode .bill-page .dashboard-cards .placeholder-title {
  font-size: var(--pc-font-card-title);
}

html.bl-desktop-mode .bill-page .dashboard-cards .amount-num,
html.bl-desktop-mode .bill-page .dashboard-cards .budget-amount,
html.bl-desktop-mode .bill-page .dashboard-cards .pie-total-value {
  font-size: var(--pc-font-metric);
}

html.bl-desktop-mode .bill-page .dashboard-cards .today-value {
  font-size: var(--pc-font-emphasis);
}

html.bl-desktop-mode .bill-page .dashboard-cards .month,
html.bl-desktop-mode .bill-page .dashboard-cards .status,
html.bl-desktop-mode .bill-page .dashboard-cards .ratio,
html.bl-desktop-mode .bill-page .dashboard-cards .amounts,
html.bl-desktop-mode .bill-page .dashboard-cards .more,
html.bl-desktop-mode .bill-page .dashboard-cards .pie-ratio,
html.bl-desktop-mode .bill-page .dashboard-cards .bar-date,
html.bl-desktop-mode .bill-page .dashboard-cards .budget-label,
html.bl-desktop-mode .bill-page .dashboard-cards .progress-ratio,
html.bl-desktop-mode .bill-page .dashboard-cards .progress-spent,
html.bl-desktop-mode .bill-page .dashboard-cards .trend-arrow,
html.bl-desktop-mode .bill-page .dashboard-cards .trend-text,
html.bl-desktop-mode .bill-page .dashboard-cards .today-label,
html.bl-desktop-mode .bill-page .dashboard-cards .compare-arrow,
html.bl-desktop-mode .bill-page .dashboard-cards .compare-text,
html.bl-desktop-mode .bill-page .dashboard-cards .placeholder-sub {
  font-size: var(--pc-font-caption);
}

html.bl-desktop-mode .bill-page .dashboard-cards .name {
  font-size: var(--pc-font-body);
}

/* 复用已发布「＋记一笔」的同一节点：宽屏从固定悬浮改为主列单一 CTA，按压仍为 0.94。 */
html.bl-desktop-mode .bill-page > .fab {
  position: static;
  right: auto;
  bottom: auto;
  grid-area: cta;
  justify-self: end;
  align-self: start;
  z-index: auto;
  margin: 8rpx 20rpx 4rpx 0;
}

html.bl-desktop-mode .bill-page > .fab:active {
  transform: scale(0.94);
  transition-duration: 70ms;
}

html.bl-desktop-mode .bill-page > .fab:focus-visible {
  outline: 2px solid var(--text-primary);
  outline-offset: 3px;
}

html.bl-desktop-wide .bill-page > .top-icons {
  right: calc(300px + 40rpx);
}

html.bl-desktop-wide .bill-page > .bill-aside {
  grid-area: aside;
  align-self: start;
  min-width: 0;
  display: flex;
  flex-direction: column;
}

html.bl-desktop-wide .bill-page .bill-aside .stats-bar {
  margin: 0 0 20rpx;
}

html.bl-desktop-wide .bill-page .bill-aside .card {
  margin: 0 0 20rpx;
}

@media (prefers-reduced-motion: reduce) {
  html.bl-desktop-mode .bill-page > .fab:active {
    transform: none;
    opacity: 0.86;
  }
}
/* #endif */
</style>
