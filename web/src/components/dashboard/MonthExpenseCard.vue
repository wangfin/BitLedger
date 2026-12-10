<template>
  <view class="card" @tap="$emit('tap')">
    <view class="card-title">本月支出</view>
    <view class="amount-num expense">-¥{{ formatYuan(data && data.amount) }}</view>
    <view class="trend">
      <text class="trend-arrow" :class="trendClass">{{ trendArrow }}</text>
      <text class="trend-text" :class="trendClass">环比 {{ trendText }}</text>
    </view>
  </view>
</template>

<script>
import { formatYuan } from '@/utils/format'

export default {
  name: 'MonthExpenseCard',
  props: {
    data: { type: Object, default: null }
  },
  computed: {
    growth() {
      const g = Number(this.data && this.data.growthPercent)
      return g && !Number.isNaN(g) ? g : 0
    },
    trendArrow() {
      return this.growth > 0 ? '▲' : (this.growth < 0 ? '▼' : '—')
    },
    trendText() {
      if (!this.growth) return '0%'
      return this.growth > 0 ? '+' + this.growth.toFixed(1) + '%' : this.growth.toFixed(1) + '%'
    },
    trendClass() {
      // 支出上涨为不利（红），下跌为有利（绿）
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
.amount-num { margin-top: 12rpx; font-size: 44rpx; font-weight: bold; }
.amount-num.expense { color: #ff4d4f; }
.trend { display: flex; align-items: center; margin-top: 10rpx; }
.trend-arrow { font-size: 22rpx; margin-right: 6rpx; }
.trend-text { font-size: 22rpx; }
.trend.up { color: #ff4d4f; }
.trend.down { color: #07c160; }
.trend.flat { color: var(--text-tertiary); }
</style>
