<template>
  <view class="page-header" :style="{ paddingTop: statusBarHeight + 'px' }">
    <view class="page-header-bar">
      <view class="page-header-left" @tap="onBack">
        <text v-if="showBack" class="iconfont icon-left">‹</text>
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
export default {
  props: {
    title: { type: String, default: '' },
    showBack: { type: Boolean, default: true }
  },
  data() {
    return { statusBarHeight: 20 }
  },
  mounted() {
    try {
      const info = uni.getSystemInfoSync()
      this.statusBarHeight = info.statusBarHeight || 20
    } catch (e) { this.statusBarHeight = 20 }
  },
  methods: {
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
</style>
