<template>
  <view class="month-compare" role="group" aria-label="近 12 月收支对比">
    <view class="compare-head">
      <view class="compare-legend">
        <text class="legend-item money-in"><i class="legend-swatch legend-income" aria-hidden="true"></i>收入</text>
        <text class="legend-item money-out"><i class="legend-swatch legend-expense" aria-hidden="true"></i>支出</text>
      </view>
      <text class="compare-readout" aria-live="polite">{{ readoutText }}</text>
    </view>
    <view class="compare-plot">
      <view
        v-for="(group, index) in groups"
        :key="group.period"
        class="compare-group"
        :class="{ active: hoverIndex === index, drillable }"
        :role="drillable ? 'button' : 'group'"
        :tabindex="drillable ? 0 : -1"
        :aria-label="groupAria(group)"
        @mouseenter="hoverIndex = index"
        @mouseleave="hoverIndex = -1"
        @focus="hoverIndex = index"
        @blur="hoverIndex = -1"
        @click.stop="drillGroup(group)"
        @keydown.enter.prevent="drillGroup(group)"
        @keydown.space.prevent="drillGroup(group)"
      >
        <view class="compare-bars">
          <view class="compare-track"><view class="compare-bar income money-in" :style="{ height: group.incomePct + '%' }"></view></view>
          <view class="compare-track"><view class="compare-bar expense money-out" :style="{ height: group.expensePct + '%' }"></view></view>
        </view>
        <text class="compare-label">{{ group.label }}</text>
      </view>
    </view>
  </view>
</template>

<script>
export default {
  name: 'StatsMonthCompare',
  props: {
    // 固定 12 项，含当前月：{ period: 'yyyy-MM', income, expense }
    rows: { type: Array, default: () => [] },
    formatter: { type: Function, default: value => String(value ?? 0) },
    drillable: { type: Boolean, default: true },
  },
  emits: ['drill-month'],
  data() {
    return { hoverIndex: -1 }
  },
  computed: {
    groups() {
      const list = (this.rows || []).map((row) => {
        const income = Number(row && row.income) || 0
        const expense = Number(row && row.expense) || 0
        const period = String((row && row.period) || '')
        return { period, income, expense, label: period.slice(5) }
      })
      const max = list.reduce((value, row) => Math.max(value, row.income, row.expense), 0)
      return list.map(row => ({
        ...row,
        incomePct: max > 0 ? (row.income / max) * 100 : 0,
        expensePct: max > 0 ? (row.expense / max) * 100 : 0,
      }))
    },
    activeGroup() {
      return this.hoverIndex >= 0 ? this.groups[this.hoverIndex] : null
    },
    readoutText() {
      const group = this.activeGroup || this.groups[this.groups.length - 1]
      if (!group) return ''
      return `${group.period} · 收入 ${this.formatter(group.income)} · 支出 ${this.formatter(group.expense)}`
    },
  },
  methods: {
    groupAria(group) {
      const drill = this.drillable ? '，按 Enter 查看该月账单' : ''
      return `${group.period}，收入 ${this.formatter(group.income)}，支出 ${this.formatter(group.expense)}${drill}`
    },
    drillGroup(group) {
      if (!this.drillable || !group || !group.period) return
      this.$emit('drill-month', group.period)
    },
  },
}
</script>

<style scoped>
.month-compare { margin-top: 12px; }
.compare-head { display: flex; align-items: center; justify-content: space-between; gap: 12px; margin-bottom: 8px; }
.compare-legend { display: flex; gap: 14px; color: var(--text-secondary); font-size: 12px; }
.legend-item { display: inline-flex; align-items: center; gap: 5px; }
.legend-swatch { display: inline-block; width: 8px; height: 8px; }
.legend-income { border-radius: 50%; background: currentColor; }
.legend-expense { transform: rotate(45deg); background: currentColor; }
.compare-readout { color: var(--text-tertiary); font-size: 12px; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.compare-plot { display: grid; grid-template-columns: repeat(12, minmax(0, 1fr)); align-items: end; gap: 2px; }
.compare-group { position: relative; display: flex; flex-direction: column; align-items: center; gap: 4px; min-width: 0; padding: 2px 0 0; border-radius: var(--radius-sm); }
.compare-group.drillable { cursor: pointer; }
.compare-group.drillable:hover, .compare-group.active { background: var(--color-primary-50); }
.compare-group:focus-visible { outline: 2px solid var(--color-primary-500); outline-offset: 1px; }
.compare-bars { display: flex; align-items: flex-end; justify-content: center; gap: 2px; width: 100%; height: 120px; border-bottom: 1px solid var(--border); }
.compare-track { display: flex; align-items: flex-end; width: 7px; height: 100%; background: var(--color-neutral-50); border-radius: 2px 2px 0 0; overflow: hidden; }
.compare-bar { width: 100%; border-radius: 2px 2px 0 0; }
.compare-bar.income { background: currentColor; }
.compare-bar.expense { background: currentColor; }
.compare-label { color: var(--text-tertiary); font-size: 11px; line-height: 1.2; font-variant-numeric: tabular-nums; }
@media (max-width: 760px) {
  .compare-head { align-items: flex-start; flex-direction: column; gap: 4px; }
  .compare-bars { height: 92px; }
  .compare-label { font-size: 10px; }
}
@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  .month-compare { margin-top: 14px; }
  .compare-readout { font-size: var(--pc-font-caption); }
  .compare-legend { font-size: var(--pc-font-caption); }
  .compare-label { font-size: 11px; }
}
@media (prefers-reduced-motion: reduce) { .compare-group { transition: none; } }
</style>
