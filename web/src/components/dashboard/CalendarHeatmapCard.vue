<template>
  <view class="card" @tap="$emit('tap')">
    <view class="card-heading">
      <text class="card-title">记账日历</text>
      <text class="month">{{ monthLabel }}</text>
    </view>
    <view class="heat-summary">
      <text class="summary-item">支 ¥{{ formatYuan(data && data.totalExpense) }}</text>
      <text class="summary-item money-in">收 ¥{{ formatYuan(data && data.totalIncome) }}</text>
    </view>
    <view v-if="days.length === 0" class="no-data">暂无数据</view>
    <view v-else class="heat-wrap">
      <view class="week-row">
        <text v-for="w in WEEK_LABELS" :key="w" class="week-cell">{{ w }}</text>
      </view>
      <view class="heat-grid">
        <view v-for="cell in cells" :key="cell.key" class="heat-slot">
          <view
            v-if="cell.day"
            class="heat-cell"
            :class="{ empty: cell.level === 0 }"
            :style="cell.level > 0 ? { background: cell.background } : null"
            @tap.stop="onDayTap(cell.day)"
          >
            <text class="heat-day">{{ cell.dayNumber }}</text>
          </view>
          <view v-else class="heat-cell placeholder"></view>
        </view>
      </view>
      <view class="heat-legend">
        <text class="legend-label">少</text>
        <view v-for="level in 4" :key="level" class="legend-block" :style="{ background: levelColor(level) }"></view>
        <text class="legend-label">多</text>
      </view>
    </view>
  </view>
</template>

<script>
import { formatYuan } from '@/utils/format'
import { useThemeStore } from '@/store/theme'

// 周日为一周首日，与日历页 weekLabel 顺序一致
const WEEK_LABELS = ['日', '一', '二', '三', '四', '五', '六']
// 色阶透明度（0.10-0.46）：保证日号文字在各主题浅/深底上仍可读
const LEVEL_ALPHA = [0.10, 0.22, 0.34, 0.46]

// 主题 → 主色映射（与 theme.css --color-primary-500 保持一致）
function themePrimary(theme) {
  if (theme === 'D') return '#5E5CE6'
  if (theme === 'E') return '#F97316'
  if (theme === 'C') return '#8B6F47'
  if (theme === 'B') return '#171717'
  return '#2563EB' // A
}

function hexToRgb(hex) {
  return [1, 3, 5].map((start) => parseInt(hex.slice(start, start + 2), 16))
}

export default {
  name: 'CalendarHeatmapCard',
  props: {
    data: { type: Object, default: null }
  },
  created() {
    this.themeStore = useThemeStore()
  },
  data() {
    return { WEEK_LABELS }
  },
  computed: {
    days() {
      return (this.data && Array.isArray(this.data.days)) ? this.data.days : []
    },
    monthLabel() {
      const month = this.data && this.data.month
      return /^\d{4}-\d{2}$/.test(month || '') ? `${month.slice(0, 4)}年${Number(month.slice(5))}月` : ''
    },
    maxExpense() {
      return this.days.reduce((max, day) => Math.max(max, Number(day.expense) || 0), 0)
    },
    cells() {
      const [year, month] = (this.data && this.data.month || '').split('-').map(Number)
      if (!year || !month) return []
      const leading = new Date(year, month - 1, 1).getDay()
      const result = []
      for (let i = 0; i < leading; i += 1) result.push({ key: `blank-${i}`, day: null })
      this.days.forEach((day, index) => {
        const level = this.levelOf(day.expense)
        result.push({
          key: day.date || `${index}`,
          day,
          dayNumber: Number(String(day.date || '').slice(8)) || index + 1,
          level,
          background: level > 0 ? this.rgba(LEVEL_ALPHA[level - 1]) : ''
        })
      })
      return result
    }
  },
  methods: {
    formatYuan,
    levelOf(expense) {
      const value = Number(expense) || 0
      if (!this.maxExpense || value <= 0) return 0
      const ratio = value / this.maxExpense
      if (ratio >= 0.75) return 4
      if (ratio >= 0.5) return 3
      if (ratio >= 0.25) return 2
      return 1
    },
    levelColor(level) {
      return this.rgba(LEVEL_ALPHA[level - 1])
    },
    rgba(alpha) {
      const [r, g, b] = hexToRgb(themePrimary(this.themeStore ? this.themeStore.theme : 'A'))
      return `rgba(${r}, ${g}, ${b}, ${alpha})`
    },
    // 下钻交由首页决定（PC 跳搜索当日报表，移动端进日历页），组件只上报日期
    onDayTap(day) {
      if (!day || !day.date) return
      this.$emit('drill-day', day.date)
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
.card-heading { display: flex; align-items: baseline; justify-content: space-between; gap: 16rpx; }
.card-title { font-size: 28rpx; color: var(--text-secondary); }
.month { font-size: 22rpx; color: var(--text-tertiary); }
.heat-summary { display: flex; gap: 24rpx; margin-top: 12rpx; }
.summary-item { font-size: 26rpx; font-weight: bold; color: var(--text-primary); }
.no-data { padding: 40rpx 0; text-align: center; color: var(--text-tertiary); font-size: 26rpx; }
.heat-wrap { margin-top: 16rpx; }
.week-row { display: flex; }
.week-cell { flex: 1; text-align: center; font-size: 20rpx; color: var(--text-tertiary); }
.heat-grid { display: flex; flex-wrap: wrap; margin-top: 8rpx; }
.heat-slot { width: 14.2857%; padding: 4rpx; box-sizing: border-box; }
.heat-cell {
  display: flex;
  align-items: center;
  justify-content: center;
  height: 64rpx;
  border-radius: 8rpx;
  background: var(--color-neutral-100);
  box-shadow: inset 0 0 0 1rpx var(--border);
}
.heat-cell.placeholder { background: transparent; box-shadow: none; }
.heat-day { font-size: 20rpx; color: var(--text-primary); }
.heat-legend { display: flex; align-items: center; justify-content: flex-end; gap: 8rpx; margin-top: 12rpx; }
.legend-label { font-size: 20rpx; color: var(--text-tertiary); }
.legend-block { width: 20rpx; height: 20rpx; border-radius: 4rpx; }

@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  .card-title { font-size: var(--pc-font-card-title); }
  .month, .legend-label { font-size: var(--pc-font-caption); }
  .summary-item { font-size: var(--pc-font-body); }
  .week-cell, .heat-day { font-size: var(--pc-font-caption); }
  .heat-cell { height: 40px; cursor: pointer; }
  .heat-cell.placeholder { cursor: default; }
}
</style>
