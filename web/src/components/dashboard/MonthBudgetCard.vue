<template>
  <view class="card bl-press-fade" @tap="$emit('tap')" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">
    <view class="card-title">本月预算</view>
    <view class="budget-num">
      <text class="budget-label">预算</text>
      <text class="budget-amount">¥{{ formatYuan(data && data.budget) }}</text>
    </view>
    <view class="progress-track">
      <view class="progress-bar" :class="barColorClass" :style="{ width: percent + '%' }"></view>
    </view>
    <view class="progress-foot">
      <text class="progress-ratio">{{ percent }}%</text>
      <text class="progress-spent">已花 ¥{{ formatYuan(data && data.spent) }} / 剩 ¥{{ formatYuan(data && data.remaining) }}</text>
    </view>
  </view>
</template>

<script>
import { formatYuan } from '@/utils/format'

export default {
  name: 'MonthBudgetCard',
  props: {
    data: { type: Object, default: null }
  },
  computed: {
    percent() {
      const p = Number(this.data && this.data.percent)
      return p && !Number.isNaN(p) ? Math.max(0, Math.min(100, p)) : 0
    },
    barColorClass() {
      const p = this.percent
      if (p >= 100) return 'red'
      if (p >= 80) return 'orange'
      return 'blue'
    }
  },
  methods: {
    formatYuan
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
.budget-num { display: flex; align-items: baseline; margin-top: 12rpx; }
.budget-label { font-size: 24rpx; color: var(--text-tertiary); margin-right: 12rpx; }
.budget-amount { font-size: 44rpx; font-weight: bold; color: var(--text-primary); }
.progress-track {
  margin-top: 16rpx;
  height: 16rpx;
  background: var(--bg);
  border-radius: 8rpx;
  overflow: hidden;
}
.progress-bar { height: 100%; border-radius: 8rpx; }
.progress-bar.blue { background: var(--color-primary-500); }
.progress-bar.orange { background: #ff9f43; }
.progress-bar.red { background: #ff4d4f; }
.progress-foot { display: flex; justify-content: space-between; margin-top: 10rpx; }
.progress-ratio { font-size: 24rpx; color: var(--color-primary-500); }
.progress-spent { font-size: 22rpx; color: var(--text-tertiary); }
</style>
