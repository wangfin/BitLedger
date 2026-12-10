<template>
  <view class="card" @tap="$emit('tap')">
    <view class="card-title">今日</view>
    <view class="today-nums">
      <view class="today-item">
        <text class="today-label">支出</text>
        <text class="today-value expense">-¥{{ formatYuan(data && data.expense) }}</text>
      </view>
      <view class="today-item">
        <text class="today-label">收入</text>
        <text class="today-value income">+¥{{ formatYuan(data && data.income) }}</text>
      </view>
      <view class="today-item">
        <text class="today-label">笔数</text>
        <text class="today-value">{{ data ? data.billCount : 0 }}</text>
      </view>
    </view>
    <view class="today-compare">
      <text class="compare-arrow" :class="compareClass">{{ compareArrow }}</text>
      <text class="compare-text" :class="compareClass">昨日支出 ¥{{ formatYuan(data && data.yesterdayExpense) }} {{ compareText }}</text>
    </view>
  </view>
</template>

<script>
import { formatYuan } from '@/utils/format'

export default {
  name: 'TodayCard',
  props: {
    data: { type: Object, default: null }
  },
  computed: {
    growth() {
      const g = Number(this.data && this.data.growthPercent)
      return g && !Number.isNaN(g) ? g : 0
    },
    compareArrow() {
      return this.growth > 0 ? '▲' : (this.growth < 0 ? '▼' : '—')
    },
    compareText() {
      if (!this.growth) return '与昨日持平'
      return this.growth > 0 ? '+' + this.growth.toFixed(1) + '%' : this.growth.toFixed(1) + '%'
    },
    compareClass() {
      // 今日支出高于昨日为红，低于为绿
      if (this.growth > 0) return 'up'
      if (this.growth < 0) return 'down'
      return 'flat'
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
.today-nums { display: flex; margin-top: 16rpx; }
.today-item { flex: 1; display: flex; flex-direction: column; align-items: center; }
.today-label { font-size: 22rpx; color: var(--text-tertiary); }
.today-value { margin-top: 8rpx; font-size: 34rpx; font-weight: bold; color: var(--text-primary); }
.today-value.expense { color: #ff4d4f; }
.today-value.income { color: #07c160; }
.today-compare { display: flex; align-items: center; margin-top: 16rpx; padding-top: 14rpx; border-top: 1rpx solid var(--border); }
.compare-arrow { font-size: 22rpx; margin-right: 6rpx; }
.compare-text { font-size: 22rpx; }
.compare.up { color: #ff4d4f; }
.compare.down { color: #07c160; }
.compare.flat { color: var(--text-tertiary); }
</style>
