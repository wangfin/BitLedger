<template>
  <view class="page-header" :class="{ 'page-header-pc': pcBack }" :style="{ paddingTop: pcBack ? '0px' : statusBarHeight + 'px' }">
    <view class="page-header-bar">
      <view
        class="page-header-left bl-press-fade"
        :tabindex="pcBack ? 0 : null"
        :role="pcBack ? 'button' : null"
        :aria-label="pcBack ? '返回' : null"
        @tap="onBack"
        @keydown="onBackKey"
        hover-class="bl-press-touch"
        hover-start-time="0"
        hover-stay-time="80"
      >
        <text v-if="showBack && !pcBack" class="iconfont icon-left">‹</text>
        <text v-if="showBack && pcBack" class="page-header-back-label">← 返回</text>
        <slot name="left"></slot>
      </view>
      <view class="page-header-title">
        <slot>{{ title }}</slot>
      </view>
      <view class="page-header-right">
        <slot name="right"></slot>
      </view>
    </view>
  </view>
</template>

<script>
// 只用于普通浏览器宽屏业务子页；已安装 PWA / iOS 主屏 / 窄屏保持原返回图标与行为。
function isPcBackMode() {
  if (typeof window === 'undefined') return false
  if (window.navigator && window.navigator.standalone === true) return false
  const matches = (query) => {
    try {
      return !!(window.matchMedia && window.matchMedia(query).matches)
    } catch (e) {
      return false
    }
  }
  if (!matches('(display-mode: browser)')) return false
  if (matches('(display-mode: standalone)')
      || matches('(display-mode: minimal-ui)')
      || matches('(display-mode: fullscreen)')
      || matches('(display-mode: window-controls-overlay)')) {
    return false
  }
  if (!matches('(hover: hover) and (pointer: fine)')) return false
  return window.innerWidth >= 1100
}

export default {
  props: {
    title: { type: String, default: '' },
    showBack: { type: Boolean, default: true }
  },
  data() {
    return { statusBarHeight: 20, pcBack: false }
  },
  mounted() {
    try {
      const info = uni.getSystemInfoSync()
      this.statusBarHeight = info.statusBarHeight || 20
    } catch (e) { this.statusBarHeight = 20 }
    this.syncPcBack()
    // #ifdef H5
    window.addEventListener('resize', this.syncPcBack)
    // #endif
  },
  beforeUnmount() {
    // #ifdef H5
    window.removeEventListener('resize', this.syncPcBack)
    // #endif
  },
  methods: {
    syncPcBack() {
      this.pcBack = isPcBackMode()
    },
    onBackKey(e) {
      if (!this.pcBack) return
      if (e.key !== 'Enter' && e.key !== ' ' && e.key !== 'Spacebar') return
      if (e.repeat || e.defaultPrevented || e.altKey || e.ctrlKey || e.metaKey) return
      e.preventDefault()
      this.onBack()
    },
    onBack() {
      if (!this.showBack) return
      const pages = getCurrentPages()
      if (pages.length > 1) uni.navigateBack()
      // 无历史时回退到真实存在的首个 tab 页（账单），避免跳到不存在的 /pages/index/index
      else uni.switchTab({ url: '/pages/bill/index' })
    }
  }
}
</script>

<style scoped>
.page-header {
  position: sticky;
  top: 0;
  z-index: 10;
  background: var(--surface-elevated);
  backdrop-filter: var(--backdrop-blur);
  -webkit-backdrop-filter: var(--backdrop-blur);
}
/* 降级：不支持 backdrop-filter 时回退实色 surface */
@supports not (backdrop-filter: blur(1px)) {
  .page-header { background: var(--surface); }
}
.page-header-bar {
  height: 88rpx;
  display: flex; align-items: center;
  padding: 0 24rpx;
  position: relative;
}
.page-header-left {
  width: 80rpx; display: flex; align-items: center;
  font-size: 40rpx; color: var(--text-primary);
}
.page-header-title {
  flex: 1; text-align: center; font-size: 32rpx; font-weight: 600; color: var(--text-primary);
  overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
}
.page-header-right {
  min-width: 80rpx; display: flex; justify-content: flex-end; align-items: center; gap: 16rpx;
}

/* 宽屏普通浏览器：返回改为「← 返回」并保持标题水平居中；仅 .page-header-pc 生效。 */
.page-header-back-label {
  display: inline-block;
  font-size: 16px;
  font-weight: 500;
  line-height: 1;
  white-space: nowrap;
}
.page-header-pc .page-header-bar {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto minmax(0, 1fr);
  padding: 0 3px;
}
.page-header-pc .page-header-left {
  width: auto;
  min-width: 0;
  height: 38px;
  margin-left: 6px;
  padding: 0 12px;
  border: 1px solid var(--color-primary-200);
  border-radius: 8px;
  gap: 4px;
  box-sizing: border-box;
  justify-self: start;
  font-size: 16px;
  color: var(--text-primary);
  background: var(--color-primary-50);
  cursor: pointer;
  -webkit-user-select: none;
  user-select: none;
  transition: background-color 140ms ease, transform 140ms ease;
}
.page-header-pc .page-header-left:active {
  background: var(--color-primary-200);
  transform: scale(0.97);
}
.page-header-pc .page-header-left:focus-visible {
  outline: 2px solid var(--text-primary);
  outline-offset: 2px;
}
.page-header-pc .page-header-title {
  justify-self: center;
  min-width: 0;
}
.page-header-pc .page-header-right {
  min-width: 0;
  justify-self: end;
}
@media (hover: hover) and (pointer: fine) {
  .page-header-pc .page-header-left:not(:active):hover {
    background: var(--color-primary-100);
  }
}
@media (prefers-reduced-motion: reduce) {
  .page-header-pc .page-header-left {
    transition: none;
  }
  .page-header-pc .page-header-left:active {
    transform: none;
  }
}
</style>
