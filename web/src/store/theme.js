import { defineStore } from 'pinia'
import { updateUserTheme } from '@/api/user'

const STORAGE_KEY = 'bitledger_theme'
const VALID_THEMES = ['A', 'B', 'C', 'D', 'E']

/**
 * 各主题的原生 UI 色（导航栏背景/文字、tabBar 背景/选中/文字）
 * 运行时 JS 覆盖 pages.json 的静态默认值
 */
const THEME_NATIVE = {
  A: { navBg: '#FAFAFA', navText: 'black', tabBarBg: '#FFFFFF', tabBarColor: '#7A7E83', tabBarSelected: '#2563EB' },
  B: { navBg: '#FFFFFF', navText: 'black', tabBarBg: '#FFFFFF', tabBarColor: '#7A7E83', tabBarSelected: '#171717' },
  C: { navBg: '#FAF6F0', navText: 'black', tabBarBg: '#FDFAF4', tabBarColor: '#6B5D47', tabBarSelected: '#8B6F47' },
  D: { navBg: '#0A0A0B', navText: 'white', tabBarBg: '#15151A', tabBarColor: '#80808A', tabBarSelected: '#5E5CE6' },
  E: { navBg: '#FAFAFA', navText: 'black', tabBarBg: '#FFFFFF', tabBarColor: '#7A7E83', tabBarSelected: '#F97316' },
}

/**
 * 主题 store
 * - A iOS 17 / B Notion / C 和风 / D 深色 / E 暖橙
 * - 运行时切换：本地 storage 缓存 + 服务端同步（多端一致）
 * - 三端兼容：H5 写 document.documentElement.dataset.theme，小程序/App 写根 view 的 class
 */
export const useThemeStore = defineStore('theme', {
  state: () => ({
    theme: 'A',
  }),
  getters: {
    themeClass: (state) => `theme-${state.theme}`,
  },
  actions: {
    /**
     * 初始化：本地优先，无则用默认 A
     * 在 App.vue onLaunch 调用
     */
    init() {
      try {
        const cached = uni.getStorageSync(STORAGE_KEY)
        if (cached && VALID_THEMES.includes(cached)) {
          this.theme = cached
        }
      } catch (e) {
        // 静默
      }
      this.applyTheme(this.theme)
    },
    /**
     * 拉取服务端主题（登录后调用）覆盖本地
     * @param {String} serverTheme 服务端返回值
     */
    fetchFromServer(serverTheme) {
      if (serverTheme && VALID_THEMES.includes(serverTheme)) {
        this.theme = serverTheme
        try {
          uni.setStorageSync(STORAGE_KEY, serverTheme)
        } catch (e) {}
        this.applyTheme(serverTheme)
      }
    },
    /**
     * 应用主题到 DOM（不写存储、不调接口）
     */
    applyTheme(theme) {
      // H5 写 :root data 属性
      // #ifdef H5
      try {
        document.documentElement.setAttribute('data-theme', theme)
      } catch (e) {}
      // #endif
      // 小程序/App 写根节点的 class（运行时由组件 :class 消费）
      // 通过响应式 getter themeClass 暴露给组件
      // 原生 UI（导航栏 + tabBar）跟随主题
      this.applyNativeUI(theme)
    },
    /**
     * 原生 UI 同步（导航栏 + tabBar）
     * uni.setNavigationBarColor / uni.setTabBarStyle 三端通用，不包 #ifdef H5
     */
    applyNativeUI(theme) {
      const ui = THEME_NATIVE[theme] || THEME_NATIVE.A
      try {
        // frontColor 只接受 #ffffff / #000000（不是 'white'/'black'）
        const navResult = uni.setNavigationBarColor({
          frontColor: ui.navText === 'white' ? '#ffffff' : '#000000',
          backgroundColor: ui.navBg,
          animation: { duration: 0 },
        })
        // H5 返回 Promise，页面未就绪时异步 reject；原生 UI 属 best-effort，静默消费
        Promise.resolve(navResult).catch(() => {})
      } catch (e) {}
      try {
        // tabBar（小程序/App 支持；H5 部分支持）
        const tabBarResult = uni.setTabBarStyle({
          color: ui.tabBarColor,
          selectedColor: ui.tabBarSelected,
          backgroundColor: ui.tabBarBg,
          borderStyle: 'black',
        })
        // 同上：非 TabBar 页面等情况异步 reject，不影响主题与页面使用
        Promise.resolve(tabBarResult).catch(() => {})
      } catch (e) {}
    },
    /**
     * 切换主题：乐观更新视觉 → 异步写服务端 → 失败回滚
     * @param {String} theme A/B/C/D/E
     */
    async setTheme(theme) {
      if (!VALID_THEMES.includes(theme)) {
        uni.showToast({ title: '主题值不合法', icon: 'none' })
        return false
      }
      const oldTheme = this.theme
      // 乐观更新
      this.theme = theme
      this.applyTheme(theme)
      try {
        uni.setStorageSync(STORAGE_KEY, theme)
      } catch (e) {}
      // 同步服务端
      try {
        await updateUserTheme(theme)
        return true
      } catch (e) {
        // 回滚
        this.theme = oldTheme
        this.applyTheme(oldTheme)
        try {
          uni.setStorageSync(STORAGE_KEY, oldTheme)
        } catch (e2) {}
        uni.showToast({ title: '主题保存失败，已恢复', icon: 'none' })
        return false
      }
    },
    /**
     * 退出登录时清本地缓存
     */
    clear() {
      try {
        uni.removeStorageSync(STORAGE_KEY)
      } catch (e) {}
      this.theme = 'A'
      this.applyTheme('A')
    },
  },
})
