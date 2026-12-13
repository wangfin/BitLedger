<template>
  <view class="theme-page">
    <!-- 宽屏普通浏览器复用固定左栏；主题外观归「我的」，切换只跳原有 tab -->
    <desktop-tab-nav active="mine" />
    <view class="theme-list">
      <view
        v-for="t in themes"
        :key="t.key"
        class="theme-card bl-press-fade"
        :class="{ 'is-active': themeStore.theme === t.key }"
        :data-theme="t.key"
        @tap="onSelect(t.key)" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80"
      >
        <view class="theme-card-head">
          <text class="theme-card-name">{{ t.key }} · {{ t.name }}</text>
          <view v-if="themeStore.theme === t.key" class="theme-card-check">✓</view>
        </view>
        <view class="theme-card-desc">{{ t.desc }}</view>
        <view class="theme-card-swatches">
          <view
            v-for="(c, idx) in t.swatches"
            :key="idx"
            class="theme-swatch"
            :style="{ background: c }"
          />
        </view>
      </view>
    </view>
  </view>
</template>

<script>
import { useThemeStore } from '@/store/theme'
import DesktopTabNav from '@/components/DesktopTabNav.vue'

const THEMES = [
  { key: 'A', name: 'iOS 17 标准清爽', desc: '专业清爽，半透明顶栏与软色图标', swatches: ['#EEF4FF', '#DCE7FF', '#2563EB', '#10B981', '#F59E0B'] },
  { key: 'B', name: 'Notion 极简黑白', desc: '理性高效，锐利圆角与单色描边', swatches: ['#F4F4F4', '#E8E8E8', '#171717', '#10B981', '#F59E0B'] },
  { key: 'C', name: '和风治愈暖调', desc: '温润治愈，宋体大字与暖色基底', swatches: ['#F7F1E8', '#EFE3D0', '#8B6F47', '#5B8C5A', '#C8956A'] },
  { key: 'D', name: '深色夜间护眼', desc: '夜间护眼，OLED 真黑与紫蓝高亮', swatches: ['#1A1A1F', '#25252B', '#5E5CE6', '#34D399', '#FBBF24'] },
  { key: 'E', name: 'iOS 17 暖橙变体', desc: '活力温暖，相同骨架仅换主色', swatches: ['#FFF7ED', '#FFEDD5', '#F97316', '#10B981', '#F59E0B'] },
]

export default {
  components: { DesktopTabNav },
  data() {
    return { themes: THEMES }
  },
  created() {
    this.themeStore = useThemeStore()
  },
  methods: {
    async onSelect(t) {
      if (t === this.themeStore.theme) return
      await this.themeStore.setTheme(t)
    },
  },
}
</script>

<style scoped>
.theme-page {
  min-height: 100vh;
  background: var(--bg);
  padding: 24rpx;
}
.theme-list {
  display: flex;
  flex-direction: column;
  gap: 24rpx;
}
.theme-card {
  background: var(--surface);
  border-radius: var(--radius-lg);
  padding: 32rpx;
  border: 2rpx solid transparent;
  box-shadow: var(--shadow-sm);
  transition: all 200ms;
}
.theme-card.is-active {
  border-color: var(--border-strong);
  background: var(--color-primary-50);
}
.theme-card-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 8rpx;
}
.theme-card-name {
  font-size: 32rpx;
  font-weight: 600;
  color: var(--text-primary);
}
.theme-card-check {
  width: 40rpx;
  height: 40rpx;
  border-radius: 50%;
  background: var(--color-primary-500);
  color: var(--text-inverse);
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 28rpx;
  font-weight: 700;
}
.theme-card-desc {
  font-size: 26rpx;
  color: var(--text-secondary);
  margin-bottom: 24rpx;
  line-height: 1.4;
}
.theme-card-swatches {
  display: flex;
  gap: 12rpx;
}
.theme-swatch {
  width: 64rpx;
  height: 64rpx;
  border-radius: var(--radius-md);
  border: 1rpx solid var(--border);
}

/* #ifdef H5 */
/* 宽屏普通浏览器：主题卡按桌面宽度分列；选择/保存与主题 token 不变。 */
@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  html:not(.bl-ios-standalone) .theme-page {
    max-width: 1100px;
    margin: 0 auto;
    padding: 24px;
  }
  html:not(.bl-ios-standalone) .theme-list {
    display: grid;
    grid-template-columns: repeat(3, minmax(0, 1fr));
    gap: 16px;
  }
}
/* #endif */

/* 宽屏普通浏览器：复用 DesktopTabNav 固定左栏，仅让本页根节点右移出左栏。 */
@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  html.bl-desktop-mode .theme-page {
    padding-left: var(--bl-desktop-nav-width, 216px);
    box-sizing: border-box;
  }
}
</style>
