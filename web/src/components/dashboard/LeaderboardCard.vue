<template>
  <view class="card" @tap="$emit('tap')">
    <view class="card-heading">
      <text class="card-title">分类排行</text>
      <text class="month">{{ monthLabel }}</text>
    </view>
    <view v-if="!items.length" class="no-data">暂无支出</view>
    <view v-else class="lb-list">
      <view v-for="(item, index) in items" :key="(item.categoryId || 0) + '-' + index" class="lb-row" @tap.stop="onRowTap(item)">
        <text class="lb-rank" :class="{ top: index < 3 }">{{ index + 1 }}</text>
        <view class="lb-icon"><category-icon bare :icon="item.icon" :name="item.name" size="32rpx"/></view>
        <view class="lb-info">
          <view class="lb-line">
            <text class="lb-name">{{ item.name }}</text>
            <text class="lb-amount">¥{{ formatYuan(item.amount) }}</text>
          </view>
          <view class="lb-track">
            <view class="lb-bar" :style="{ width: barWidth(item) }"></view>
          </view>
        </view>
        <text class="lb-percent">{{ percentText(item) }}</text>
      </view>
    </view>
  </view>
</template>

<script>
import { formatYuan } from '@/utils/format'
import CategoryIcon from '@/components/CategoryIcon.vue'

export default {
  name: 'LeaderboardCard',
  components: { CategoryIcon },
  props: {
    data: { type: Object, default: null }
  },
  computed: {
    items() {
      return (this.data && Array.isArray(this.data.items)) ? this.data.items : []
    },
    monthLabel() {
      const month = this.data && this.data.month
      return /^\d{4}-\d{2}$/.test(month || '') ? `${month.slice(0, 4)}年${Number(month.slice(5))}月` : ''
    },
    maxAmount() {
      return this.items.reduce((max, item) => Math.max(max, Number(item.amount) || 0), 0)
    }
  },
  methods: {
    formatYuan,
    // 条形按 Top1 归一化展示，占比文本仍用后端返回的总额百分比
    barWidth(item) {
      if (!this.maxAmount) return '0%'
      const percent = (Number(item.amount) || 0) / this.maxAmount * 100
      return Math.max(2, Math.min(100, Math.round(percent))) + '%'
    },
    percentText(item) {
      const percent = Number(item.percent)
      return Number.isFinite(percent) ? percent.toFixed(1) + '%' : '0.0%'
    },
    // 下钻交由首页决定（PC 点击行 → 该分类当月账单）
    onRowTap(item) {
      if (!item || item.categoryId === null || item.categoryId === undefined) return
      this.$emit('drill-category', { categoryId: item.categoryId, name: item.name })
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
.no-data { padding: 40rpx 0; text-align: center; color: var(--text-tertiary); font-size: 26rpx; }
.lb-list { margin-top: 12rpx; }
.lb-row { display: flex; align-items: center; padding: 12rpx 0; }
.lb-rank {
  width: 36rpx;
  flex-shrink: 0;
  font-size: 22rpx;
  color: var(--text-tertiary);
}
.lb-rank.top { color: var(--color-primary-500); font-weight: bold; }
.lb-icon { margin-right: 12rpx; flex-shrink: 0; }
.lb-info { flex: 1; min-width: 0; }
.lb-line { display: flex; align-items: baseline; justify-content: space-between; gap: 12rpx; }
.lb-name { font-size: 26rpx; color: var(--text-primary); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.lb-amount { font-size: 26rpx; font-weight: bold; color: var(--text-primary); flex-shrink: 0; }
.lb-track { margin-top: 8rpx; height: 10rpx; background: var(--color-neutral-100); border-radius: 6rpx; overflow: hidden; }
.lb-bar { height: 100%; border-radius: 6rpx; background: var(--color-primary-500); }
.lb-percent {
  width: 84rpx;
  flex-shrink: 0;
  text-align: right;
  font-size: 20rpx;
  color: var(--text-tertiary);
}

@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  .card-title { font-size: var(--pc-font-card-title); }
  .month, .lb-rank { font-size: var(--pc-font-caption); }
  .lb-name, .lb-amount { font-size: var(--pc-font-body); }
  .lb-percent { font-size: var(--pc-font-caption); width: 52px; }
  .lb-row { cursor: pointer; }
}
</style>
