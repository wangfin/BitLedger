<template>
  <view v-if="state" class="card bl-press-fade" role="button" tabindex="0" :aria-label="ariaLabel" @tap="$emit('tap')" @keydown.enter="$emit('tap')" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">
    <view class="card-heading"><text class="card-title">本月预算预警</text><text v-if="state.month" class="month">{{ state.month }}</text></view>
    <text v-if="!state.hasBudget" class="empty">本月未设置预算，去设置</text>
    <text v-else-if="state.warningCount === 0" class="empty">本月预算正常</text>
    <view v-else class="items">
      <view v-for="item in state.items" :key="item.budgetId" class="item">
        <view class="item-heading"><text class="name">{{ item.categoryId === 0 ? '总预算' : item.categoryName }}</text><text class="status" :class="statusClass(item)">{{ statusText(item) }}</text></view>
        <text class="ratio">{{ ratioText(item.ratio) }}</text>
        <view class="amounts"><text>预算 ¥{{ formatYuan(item.budgetAmount) }}</text><text>已花 ¥{{ formatYuan(item.spentAmount) }}</text></view>
      </view>
      <text v-if="state.remainingCount > 0" class="more">还有{{ state.remainingCount }}项预警，查看全部预算</text>
    </view>
  </view>
</template>

<script>
import { formatYuan } from '@/utils/format'

export default {
  name: 'BudgetWarningCard',
  props: { data: { type: Object, default: null } },
  computed: {
    state() {
      const value = this.data
      if (!value || typeof value.hasBudget !== 'boolean' || !Number.isInteger(value.warningCount)
        || !Number.isInteger(value.remainingCount) || !Array.isArray(value.items)) return null
      return value
    },
    ariaLabel() {
      return this.state && this.state.warningCount ? `本月有${this.state.warningCount}项预算预警，查看预算` : '查看本月预算'
    }
  },
  methods: {
    formatYuan,
    statusText(item) {
      if (item.overBudget === true) return '已超支'
      if (Number(item.ratio) >= 1) return '已用完'
      return '接近上限'
    },
    statusClass(item) {
      if (item.overBudget === true) return 'danger'
      return Number(item.ratio) >= 1 ? 'danger' : 'warning'
    },
    ratioText(value) {
      const ratio = Number(value)
      return `${Number.isFinite(ratio) ? (ratio * 100).toFixed(0) : 0}%`
    }
  }
}
</script>

<style scoped>
.card { margin: 24rpx; padding: 24rpx; background: var(--surface); border: 1rpx solid var(--border); border-radius: 16rpx; box-shadow: var(--shadow-sm); }
.card-heading, .item-heading, .amounts { display: flex; justify-content: space-between; align-items: flex-start; gap: 16rpx; }
.card-title { font-size: 28rpx; color: var(--text-secondary); }
.month { font-size: 22rpx; color: var(--text-tertiary); }
.empty { display: block; padding-top: 20rpx; color: var(--text-secondary); font-size: 26rpx; }
.item { margin-top: 18rpx; padding-top: 18rpx; border-top: 1rpx solid var(--border); }
.name { flex: 1; min-width: 0; color: var(--text-primary); font-size: 27rpx; overflow-wrap: anywhere; }
.status { flex-shrink: 0; font-size: 24rpx; }
.status.warning { color: var(--color-warning-700); }
.status.danger { color: var(--color-danger-600); }
.ratio { display: block; margin-top: 8rpx; color: var(--text-secondary); font-size: 24rpx; }
.amounts { flex-wrap: wrap; margin-top: 8rpx; color: var(--text-tertiary); font-size: 22rpx; }
.more { display: block; margin-top: 16rpx; color: var(--color-primary-500); font-size: 24rpx; }
</style>
