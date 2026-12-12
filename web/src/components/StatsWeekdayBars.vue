<template>
  <view class="weekday-bars" role="group" aria-label="星期消费分布">
    <view v-for="row in rows" :key="row.label" class="weekday-row">
      <text class="weekday-label">{{ row.label }}</text>
      <view class="weekday-track">
        <view class="weekday-bar money-out" :style="{ width: row.width + '%' }"></view>
      </view>
      <text class="weekday-amount">{{ formatter(row.amount) }}</text>
    </view>
  </view>
</template>

<script>
export default {
  name: 'StatsWeekdayBars',
  props: {
    // 固定 7 项（周一~周日）：{ label, amount, width }
    rows: { type: Array, default: () => [] },
    formatter: { type: Function, default: value => String(value ?? 0) },
  },
}
</script>

<style scoped>
.weekday-bars { display: flex; flex-direction: column; gap: 7px; margin-top: 12px; }
.weekday-row { display: flex; align-items: center; gap: 10px; min-height: 24px; }
.weekday-label { flex: none; width: 36px; color: var(--text-secondary); font-size: 12px; }
.weekday-track { flex: 1; min-width: 0; height: 14px; border-radius: 7px; background: var(--color-neutral-50); overflow: hidden; }
.weekday-bar { height: 100%; border-radius: 7px; background: currentColor; }
.weekday-amount { flex: none; min-width: 74px; text-align: right; color: var(--text-primary); font-size: 12px; font-variant-numeric: tabular-nums; }
@media (max-width: 760px) {
  .weekday-label { width: 32px; }
  .weekday-amount { min-width: 66px; }
}
@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  .weekday-label, .weekday-amount { font-size: var(--pc-font-caption); }
  .weekday-track { height: 15px; }
}
</style>
