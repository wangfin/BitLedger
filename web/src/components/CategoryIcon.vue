<template>
  <view class="ci" :class="[tone, bare ? 'ci-bare' : '']">
    <svg v-if="icon && svgVisible" class="ci-svg" :style="{ width: size, height: size }"><use :href="'#icon-' + icon"/></svg>
    <text v-else class="ci-fallback">{{ fallback }}</text>
  </view>
</template>
<script>
export default {
  name: 'CategoryIcon',
  props: {
    icon: { type: String, default: '' },
    name: { type: String, default: '' },
    size: { type: String, default: '48rpx' }, // 图标尺寸
    tone: { type: String, default: '' },
    bare: { type: Boolean, default: false } // 去圆底（用于外层已有语义背景的容器）
  },
  data() {
    return {
      svgVisible: false, // 仅 H5 下动态校验 #icon-<icon> 是否存在后置为 true；非 H5 直接视为可用
    }
  },
  computed: {
    fallback() {
      return (this.name || '').charAt(0) || '·'
    }
  },
  watch: {
    icon: {
      immediate: true,
      handler() {
        this.refreshSvgVisible()
      },
    },
  },
  mounted() {
    this.refreshSvgVisible()
  },
  methods: {
    // 非 H5（无 document，如小程序/SSR）：不查 DOM，直接渲染 SVG（沿用原逻辑）
    // H5：symbol 已内联在 index.html 的 #__svgdefs，仅在目标 #icon-<icon> 存在时渲染 SVG，否则回退首字
    refreshSvgVisible() {
      if (!this.icon || typeof document === 'undefined') {
        this.svgVisible = !!this.icon
        return
      }
      this.svgVisible = !!document.getElementById('icon-' + this.icon)
    },
  },
}
</script>
<style scoped>
.ci {
  width: 80rpx;
  height: 80rpx;
  border-radius: 50%;
  background: var(--color-primary-100);
  display: flex;
  align-items: center;
  justify-content: center;
}
.ci-bare {
  background: transparent;
}
.ci-svg {
  width: 48rpx;
  height: 48rpx;
} /* 彩色原色自动呈现 */
.ci-fallback {
  font-size: 28rpx;
  font-weight: bold;
  color: var(--color-primary-600);
}
</style>
