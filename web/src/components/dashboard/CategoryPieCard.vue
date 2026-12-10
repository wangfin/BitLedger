<template>
  <view class="card" @tap="$emit('tap')">
    <view class="card-title">分类占比</view>
    <view class="pie-total">
      <text class="pie-total-label">本月支出合计</text>
      <text class="pie-total-value">¥{{ formatYuan(data && data.totalExpense) }}</text>
    </view>
    <view v-if="slices.length === 0" class="no-data">暂无支出</view>
    <view v-else class="pie-list">
      <view v-for="(slice, index) in slices" :key="slice.name + index" class="pie-item">
        <view class="pie-color" :style="{ background: colorOf(index) }"></view>
        <view class="pie-info">
          <view class="pie-top">
            <text class="pie-name">{{ slice.name }}</text>
            <text class="pie-amount">¥{{ formatYuan(slice.amount) }}</text>
          </view>
          <view class="pie-bar-track">
            <view class="pie-bar" :style="{ width: percentOf(slice) + '%', background: colorOf(index) }"></view>
          </view>
          <text class="pie-ratio">{{ percentOf(slice) }}%</text>
        </view>
      </view>
    </view>
  </view>
</template>

<script>
import { formatYuan } from '@/utils/format'
import { useThemeStore } from '@/store/theme'

// 区分色固定，首色随主题主色（分类环形图/图例）
const CHART_COLORS_BASE = ['#ff4d4f', '#07c160', '#ff9f43', '#9b59b6', '#00b5ad']

// 主题 → 主色映射（与 theme.css --color-primary-500 保持一致）
function themePrimary(theme) {
  if (theme === 'D') return '#5E5CE6'
  if (theme === 'E') return '#F97316'
  if (theme === 'C') return '#8B6F47'
  if (theme === 'B') return '#171717'
  return '#2563EB' // A
}

export default {
  name: 'CategoryPieCard',
  props: {
    data: { type: Object, default: null }
  },
  created() {
    this.themeStore = useThemeStore()
  },
  computed: {
    slices() {
      return (this.data && this.data.slices) || []
    }
  },
  methods: {
    formatYuan,
    // 首色随主题，其余区分色固定，按索引循环
    colorOf(index) {
      const PRIMARY = themePrimary(this.themeStore ? this.themeStore.theme : 'A')
      const all = [PRIMARY, ...CHART_COLORS_BASE]
      return all[index % all.length]
    },
    percentOf(slice) {
      const p = Number(slice.percent)
      return p && !Number.isNaN(p) ? Math.max(0, Math.min(100, p)) : 0
    }
  }
}
</script>

<style scoped>
.card {
  background: var(--surface);
  border-radius: 16rpx;
  padding: 24rpx;
  margin: 24rpx;
  box-shadow: 0 4rpx 12rpx rgba(0, 0, 0, 0.06);
}
.card-title { font-size: 28rpx; color: var(--text-secondary); }
.pie-total { display: flex; align-items: baseline; margin-top: 12rpx; }
.pie-total-label { font-size: 24rpx; color: var(--text-tertiary); margin-right: 12rpx; }
.pie-total-value { font-size: 40rpx; font-weight: bold; color: var(--text-primary); }
.no-data { padding: 40rpx 0; text-align: center; color: var(--text-tertiary); font-size: 26rpx; }
.pie-list { margin-top: 12rpx; }
.pie-item { display: flex; align-items: center; padding: 12rpx 0; }
.pie-color { width: 20rpx; height: 20rpx; border-radius: 4rpx; margin-right: 12rpx; flex-shrink: 0; }
.pie-info { flex: 1; min-width: 0; }
.pie-top { display: flex; align-items: center; justify-content: space-between; }
.pie-name { font-size: 26rpx; color: var(--text-primary); }
.pie-amount { font-size: 26rpx; font-weight: bold; color: var(--text-primary); }
.pie-bar-track { margin-top: 8rpx; height: 14rpx; background: var(--bg); border-radius: 8rpx; overflow: hidden; }
.pie-bar { height: 100%; border-radius: 8rpx; }
.pie-ratio { margin-top: 4rpx; font-size: 20rpx; color: var(--text-tertiary); }
</style>
