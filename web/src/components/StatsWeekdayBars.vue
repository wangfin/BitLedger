<template>
  <view class="weekday-bars" :class="{ 'has-active': hoverIndex >= 0 }" role="group" aria-label="星期消费分布">
    <text class="weekday-readout" aria-live="polite">{{ readoutText }}</text>
    <view
      v-for="(row, index) in rows"
      :key="row.label"
      class="weekday-row"
      :class="{ active: hoverIndex === index }"
      :tabindex="0"
      :aria-label="`${row.label}，支出 ${formatter(row.amount)}`"
      @mouseenter="hoverIndex = index"
      @mouseleave="hoverIndex = -1"
      @focus="hoverIndex = index"
      @blur="hoverIndex = -1"
    >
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
  data() {
    return { hoverIndex: -1 }
  },
  computed: {
    readoutText() {
      if (this.hoverIndex >= 0) {
        const row = this.rows[this.hoverIndex]
        if (row) return `${row.label} · 支出 ${this.formatter(row.amount)}`
      }
      return '悬停或聚焦查看每日支出'
    },
  },
}
</script>

<style scoped>
.weekday-bars { display: flex; flex-direction: column; gap: 7px; margin-top: 12px; }
.weekday-readout { color: var(--text-tertiary); font-size: 12px; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.weekday-row { display: flex; align-items: center; gap: 10px; min-height: 24px; border-radius: var(--radius-sm); outline: none; transition: background-color 150ms ease; }
.weekday-row:focus-visible { outline: 2px solid var(--color-primary-500); outline-offset: 1px; }
.weekday-label { flex: none; width: 36px; color: var(--text-secondary); font-size: 12px; }
.weekday-track { flex: 1; min-width: 0; height: 14px; border-radius: 7px; background: var(--color-neutral-50); overflow: hidden; transition: box-shadow 150ms ease; }
.weekday-bar { height: 100%; border-radius: 7px; background: currentColor; transition: opacity 150ms ease; }
.weekday-amount { flex: none; min-width: 74px; text-align: right; color: var(--text-primary); font-size: 12px; font-variant-numeric: tabular-nums; transition: opacity 150ms ease; }
/* 与分类环一致的预览语言：当前横条强调、其余横条/数值淡化 */
.weekday-row.active .weekday-track { box-shadow: inset 0 0 0 1px var(--border-strong); }
.weekday-bars.has-active .weekday-row:not(.active) .weekday-bar,
.weekday-bars.has-active .weekday-row:not(.active) .weekday-amount { opacity: 0.32; }
@media (max-width: 760px) {
  .weekday-label { width: 32px; }
  .weekday-amount { min-width: 66px; }
}
@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  .weekday-readout, .weekday-label, .weekday-amount { font-size: var(--pc-font-caption); }
  .weekday-track { height: 15px; }
}
@media (prefers-reduced-motion: reduce) {
  .weekday-row, .weekday-track, .weekday-bar, .weekday-amount { transition: none; }
}
</style>
