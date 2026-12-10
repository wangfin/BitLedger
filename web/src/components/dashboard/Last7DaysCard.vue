<template>
  <view class="card" @tap="$emit('tap')">
    <view class="card-title">近7日</view>
    <view class="week-nums">
      <text class="week-value expense">支 ¥{{ formatYuan(data && data.totalExpense) }}</text>
      <text class="week-value income">收 ¥{{ formatYuan(data && data.totalIncome) }}</text>
      <text class="week-value">日均 ¥{{ formatYuan(data && data.avgDailyExpense) }}</text>
    </view>
    <view class="bars">
      <view v-for="point in points" :key="point.date" class="bar-col">
        <view class="bar-track">
          <view class="bar expense" :style="{ height: barHeight(point.expense) }"></view>
        </view>
        <text class="bar-date">{{ point.date }}</text>
      </view>
    </view>
  </view>
</template>

<script>
import { formatYuan } from '@/utils/format'

export default {
  name: 'Last7DaysCard',
  props: {
    data: { type: Object, default: null }
  },
  computed: {
    points() {
      return (this.data && this.data.points) || []
    },
    maxExpense() {
      let max = 0
      this.points.forEach((p) => {
        max = Math.max(max, Number(p.expense) || 0)
      })
      return max
    }
  },
  methods: {
    formatYuan,
    barHeight(value) {
      if (!this.maxExpense) return '0%'
      const h = Math.round((Number(value) / this.maxExpense) * 100)
      return Math.max(4, Math.min(100, h)) + '%'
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
.week-nums { display: flex; justify-content: space-between; margin-top: 12rpx; }
.week-value { font-size: 26rpx; font-weight: bold; color: var(--text-primary); }
.week-value.expense { color: #ff4d4f; }
.week-value.income { color: #07c160; }
.bars { display: flex; align-items: flex-end; margin-top: 20rpx; height: 140rpx; }
.bar-col { flex: 1; display: flex; flex-direction: column; align-items: center; height: 100%; }
.bar-track {
  flex: 1;
  width: 20rpx;
  background: var(--color-neutral-100);
  border-radius: 6rpx;
  display: flex;
  align-items: flex-end;
  overflow: hidden;
}
.bar.expense { width: 100%; background: #ff9f43; border-radius: 6rpx; }
.bar-date { margin-top: 8rpx; font-size: 20rpx; color: var(--text-tertiary); }
</style>
