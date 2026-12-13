<template>
  <view v-if="desktop" class="bl-desktop-nav" role="navigation" aria-label="主导航">
    <view class="bl-desktop-nav__brand" aria-hidden="true">
      <text class="bl-desktop-nav__brand-name">BitLedger</text>
      <text class="bl-desktop-nav__brand-sub">记账本</text>
    </view>
    <view class="bl-desktop-nav__list">
      <view
        v-for="item in items"
        :key="item.key"
        class="bl-desktop-nav__item bl-press-fade"
        :class="{ active: item.key === active }"
        role="link"
        :aria-label="item.label"
        :aria-current="item.key === active ? 'page' : null"
        tabindex="0"
        @tap="go(item)"
        @keydown.enter.prevent="go(item)"
        @keydown.space.prevent="go(item)"
      >
        <text class="iconfont bl-desktop-nav__icon" :class="item.icon" aria-hidden="true"></text>
        <text class="bl-desktop-nav__label">{{ item.label }}</text>
      </view>
    </view>
  </view>
</template>

<script>
// 仅在「普通浏览器 + 鼠标精细指针 + 宽视口」启用；已安装 PWA / 未知模式一律不进入。
const DESKTOP_MIN_WIDTH = 1100
const WIDE_MIN_WIDTH = 1280
const ITEMS = [
  { key: 'bill', label: '账单', icon: 'icon-zhangdan', url: '/pages/bill/index' },
  { key: 'calendar', label: '日历', icon: 'icon-yue', url: '/pages/calendar/index' },
  { key: 'asset', label: '资产', icon: 'icon-zhanghuzonglan', url: '/pages/asset/index' },
  { key: 'stats', label: '统计', icon: 'icon-shujutongji', url: '/pages/stats/index' },
  { key: 'mine', label: '我的', icon: 'icon-wodezhanghu', url: '/pages/mine/index' },
]
const DISPLAY_MODES = [
  '(display-mode: browser)',
  '(display-mode: standalone)',
  '(display-mode: minimal-ui)',
  '(display-mode: fullscreen)',
  '(display-mode: window-controls-overlay)',
  '(hover: hover) and (pointer: fine)',
]

let mountedCount = 0

function matches(query) {
  try {
    return !!(window.matchMedia && window.matchMedia(query).matches)
  } catch (e) {
    return false
  }
}

function detectMode() {
  if (typeof window === 'undefined' || typeof document === 'undefined') {
    return { desktop: false, wide: false }
  }
  // iOS 传统主屏幕模式没有 display-mode 媒体特性，必须显式否决。
  if (window.navigator && window.navigator.standalone === true) {
    return { desktop: false, wide: false }
  }
  // 必须是标准浏览器显示模式；standalone/minimal-ui/fullscreen/未知/不支持均退回现版。
  if (!matches('(display-mode: browser)')) {
    return { desktop: false, wide: false }
  }
  if (matches('(display-mode: standalone)')
      || matches('(display-mode: minimal-ui)')
      || matches('(display-mode: fullscreen)')
      || matches('(display-mode: window-controls-overlay)')) {
    return { desktop: false, wide: false }
  }
  if (!matches('(hover: hover) and (pointer: fine)')) {
    return { desktop: false, wide: false }
  }
  if (!(window.innerWidth >= DESKTOP_MIN_WIDTH)) {
    return { desktop: false, wide: false }
  }
  return { desktop: true, wide: window.innerWidth >= WIDE_MIN_WIDTH }
}

function applyRootMode(desktop, wide) {
  if (typeof document === 'undefined') return
  const root = document.documentElement
  root.classList.toggle('bl-desktop-mode', desktop)
  root.classList.toggle('bl-desktop-wide', desktop && wide)
}

export default {
  name: 'DesktopTabNav',
  props: {
    active: { type: String, default: '' },
  },
  data() {
    return {
      items: ITEMS,
      desktop: false,
    }
  },
  mounted() {
    // #ifdef H5
    mountedCount += 1
    this._mediaQueries = []
    this._onResize = () => this.scheduleSync()
    window.addEventListener('resize', this._onResize)
    DISPLAY_MODES.forEach((query) => {
      try {
        const mql = window.matchMedia(query)
        if (mql.addEventListener) mql.addEventListener('change', this._onResize)
        else if (mql.addListener) mql.addListener(this._onResize)
        this._mediaQueries.push(mql)
      } catch (e) {
        // 不支持的媒体特性交由 detectMode 的显式 false 退回
      }
    })
    this.syncMode()
    // #endif
  },
  beforeUnmount() {
    // #ifdef H5
    if (this._raf) {
      cancelAnimationFrame(this._raf)
      this._raf = 0
    }
    window.removeEventListener('resize', this._onResize)
    ;(this._mediaQueries || []).forEach((mql) => {
      if (mql.removeEventListener) mql.removeEventListener('change', this._onResize)
      else if (mql.removeListener) mql.removeListener(this._onResize)
    })
    this._mediaQueries = []
    mountedCount = Math.max(0, mountedCount - 1)
    if (mountedCount === 0) applyRootMode(false, false)
    // #endif
  },
  methods: {
    scheduleSync() {
      if (this._raf) return
      this._raf = requestAnimationFrame(() => {
        this._raf = 0
        this.syncMode()
      })
    },
    syncMode() {
      const mode = detectMode()
      applyRootMode(mode.desktop, mode.wide)
      this.desktop = mode.desktop
      this.$emit('change', mode)
    },
    // 仅当当前页就是该导航项对应的 tab 首页时才不动作；子页高亮所属 tab 仍应能回到该 tab 首页。
    isCurrentTabPage(item) {
      if (!item || !item.url) return false
      const pages = typeof getCurrentPages === 'function' ? getCurrentPages() : []
      if (!pages.length) return false
      const normalize = (path) => String(path || '').replace(/^\/+/, '').split(/[?#]/)[0]
      const current = normalize((pages[pages.length - 1] || {}).route)
      return !!current && current === normalize(item.url)
    },
    go(item) {
      if (!item || this.isCurrentTabPage(item)) return
      uni.switchTab({
        url: item.url,
        fail: () => uni.showToast({ title: '页面切换失败，请重试', icon: 'none' }),
      })
    },
  },
}
</script>

<style scoped>
.bl-desktop-nav {
  position: fixed;
  left: 0;
  top: calc(44px + env(safe-area-inset-top));
  bottom: 0;
  width: var(--bl-desktop-nav-width, 216px);
  z-index: 940;
  box-sizing: border-box;
  display: flex;
  flex-direction: column;
  padding: 20px 12px calc(16px + env(safe-area-inset-bottom));
  background: var(--surface);
  border-right: 1px solid var(--border);
}

.bl-desktop-nav__brand {
  display: flex;
  flex-direction: column;
  padding: 0 12px 18px;
  margin-bottom: 10px;
  border-bottom: 1px solid var(--border);
}

.bl-desktop-nav__brand-name {
  font-size: var(--pc-font-emphasis);
  font-weight: 600;
  color: var(--text-primary);
}

.bl-desktop-nav__brand-sub {
  margin-top: 2px;
  font-size: var(--pc-font-caption);
  color: var(--text-tertiary);
}

.bl-desktop-nav__list {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.bl-desktop-nav__item {
  display: flex;
  align-items: center;
  gap: 12px;
  min-height: 44px;
  padding: 0 12px;
  border-radius: 10px;
  box-sizing: border-box;
  cursor: pointer;
  color: var(--text-secondary);
  font-size: var(--pc-font-body);
  transition: background-color 140ms ease, color 140ms ease;
}

.bl-desktop-nav__item.active {
  background: var(--color-primary-50);
  color: var(--color-primary-500);
}

.bl-desktop-nav__icon {
  font-size: 20px;
  line-height: 1;
}

.bl-desktop-nav__label {
  font-size: var(--pc-font-body);
}

@media (hover: hover) and (pointer: fine) {
  .bl-desktop-nav__item:not(.active):hover {
    background: var(--color-neutral-100);
  }
}

@media (prefers-reduced-motion: reduce) {
  .bl-desktop-nav__item {
    transition: none;
  }
}
</style>
