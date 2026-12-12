<template>
  <view class="card" @tap="$emit('tap')">
    <view class="card-heading">
      <text class="card-title">分类对比</text>
      <text class="month">{{ monthLabel }}</text>
    </view>
    <view v-if="!increased.length && !decreased.length" class="no-data">本月与上月支出无变化</view>
    <view v-else class="cmp-groups">
      <view v-if="increased.length" class="cmp-group">
        <text class="cmp-title">支出增加</text>
        <!-- 支出增加对用户不利：差额用 money-out 语义色；支出减少用 money-in -->
        <view v-for="(item, index) in increased" :key="'i-' + (item.name || '') + '-' + index" class="cmp-row">
          <view class="cmp-info">
            <text class="cmp-name">{{ item.name }}</text>
            <text class="cmp-pair">本月 ¥{{ formatYuan(item.amount) }} · 上月 ¥{{ formatYuan(item.lastMonthAmount) }}</text>
          </view>
          <text class="cmp-diff money-out">+{{ formatYuan(item.diff) }}</text>
        </view>
      </view>
      <view v-if="decreased.length" class="cmp-group">
        <text class="cmp-title">支出减少</text>
        <view v-for="(item, index) in decreased" :key="'d-' + (item.name || '') + '-' + index" class="cmp-row">
          <view class="cmp-info">
            <text class="cmp-name">{{ item.name }}</text>
            <text class="cmp-pair">本月 ¥{{ formatYuan(item.amount) }} · 上月 ¥{{ formatYuan(item.lastMonthAmount) }}</text>
          </view>
          <text class="cmp-diff money-in">{{ formatYuan(item.diff) }}</text>
        </view>
      </view>
    </view>
  </view>
</template>

<script>
import { formatYuan } from '@/utils/format'

export default {
  name: 'CategoryCompareCard',
  props: {
    data: { type: Object, default: null }
  },
  computed: {
    increased() {
      return (this.data && Array.isArray(this.data.increased)) ? this.data.increased : []
    },
    decreased() {
      return (this.data && Array.isArray(this.data.decreased)) ? this.data.decreased : []
    },
    monthLabel() {
      const month = this.data && this.data.month
      const lastMonth = this.data && this.data.lastMonth
      const ok = (value) => /^\d{4}-\d{2}$/.test(value || '')
      if (!ok(month) || !ok(lastMonth)) return ''
      // 同年只显示月份，跨年补年份避免误读
      const short = (value) => (value.slice(0, 4) === month.slice(0, 4) ? `${Number(value.slice(5))}月` : `${value.slice(0, 4)}年${Number(value.slice(5))}月`)
      return `${short(month)} vs ${short(lastMonth)}`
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
.card-heading { display: flex; align-items: baseline; justify-content: space-between; gap: 16rpx; }
.card-title { font-size: 28rpx; color: var(--text-secondary); }
.month { font-size: 22rpx; color: var(--text-tertiary); }
.no-data { padding: 40rpx 0; text-align: center; color: var(--text-tertiary); font-size: 26rpx; }
.cmp-groups { margin-top: 12rpx; }
.cmp-group + .cmp-group { margin-top: 16rpx; padding-top: 16rpx; border-top: 1rpx solid var(--border); }
.cmp-title { display: block; font-size: 24rpx; color: var(--text-secondary); }
.cmp-row { display: flex; align-items: center; justify-content: space-between; gap: 16rpx; padding: 10rpx 0; }
.cmp-info { flex: 1; min-width: 0; display: flex; flex-direction: column; }
.cmp-name { font-size: 26rpx; color: var(--text-primary); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.cmp-pair { margin-top: 4rpx; font-size: 20rpx; color: var(--text-tertiary); }
.cmp-diff { flex-shrink: 0; font-size: 26rpx; font-weight: bold; }

@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  .card-title { font-size: var(--pc-font-card-title); }
  .month, .cmp-pair { font-size: var(--pc-font-caption); }
  .cmp-title { font-size: var(--pc-font-secondary); }
  .cmp-name, .cmp-diff { font-size: var(--pc-font-body); }
}
</style>
