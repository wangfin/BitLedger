<template>
  <view class="month-compare" :class="{ 'has-active': hoverIndex >= 0 }" role="group" :aria-label="cardLabel">
    <view class="compare-head">
      <view class="compare-legend">
        <text class="legend-item money-in"><i class="legend-swatch legend-income" aria-hidden="true"></i>收入</text>
        <text class="legend-item money-out"><i class="legend-swatch legend-expense" aria-hidden="true"></i>支出</text>
      </view>
      <view class="compare-scales" role="group" aria-label="对比刻度">
        <button
          v-for="option in scaleModes"
          :key="option.value"
          type="button"
          :aria-pressed="scaleMode === option.value"
          :disabled="option.value === 'log' && !logAvailable"
          @click="selectScaleMode(option.value)"
        >{{ option.label }}</button>
      </view>
      <text class="compare-readout" aria-live="polite">{{ readoutText }}</text>
    </view>
    <view class="compare-plot" :class="{ 'compare-plot-log': logActive }">
      <view v-if="logActive" class="compare-y-axis" aria-hidden="true">
        <text v-for="tick in logTicks" :key="tick.value" :style="{ bottom: `${tick.pct}%` }">¥{{ formatter(tick.value) }}</text>
      </view>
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
          <i
            v-for="tick in logActive ? logTicks : []"
            :key="'g' + tick.value"
            class="compare-grid-line"
            :style="{ bottom: `${tick.pct}%` }"
            aria-hidden="true"
          ></i>
          <view class="compare-track"><view class="compare-bar income money-in" :style="{ height: group.incomePct + '%' }"></view></view>
          <view class="compare-track"><view class="compare-bar expense money-out" :style="{ height: group.expensePct + '%' }"></view></view>
        </view>
        <text class="compare-label">{{ group.label }}</text>
      </view>
    </view>
    <text v-if="logActive" class="compare-hint">对数刻度（等距=等比）</text>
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
    return { hoverIndex: -1, scaleMode: 'linear', scaleModes: [{ value: 'linear', label: '线性' }, { value: 'log', label: '对数' }] }
  },
  computed: {
    maxAmount() {
      return (this.rows || []).reduce((max, row) => Math.max(max, Number(row && row.income) || 0, Number(row && row.expense) || 0), 0)
    },
    groups() {
      return (this.rows || []).map((row) => {
        const income = Number(row && row.income) || 0
        const expense = Number(row && row.expense) || 0
        const period = String((row && row.period) || '')
        return { period, income, expense, label: period.slice(5), incomePct: this.barPct(income), expensePct: this.barPct(expense) }
      })
    },
    // 12 个月中收入/支出的最大值；全 0 时禁用对数（无正数无法取对数基准）
    logAvailable() { return this.maxAmount > 0 },
    logFloor() {
      const ratio = this.maxAmount / 1000
      if (!(ratio > 0)) return 1
      return Math.max(1, 10 ** Math.floor(Math.log10(ratio)))
    },
    // top 与 floor 相等时对数映射退化（分母为 0），退回线性渲染
    logActive() { return this.scaleMode === 'log' && this.logAvailable && this.maxAmount > this.logFloor },
    logTicks() {
      if (!this.logActive) return []
      const top = this.maxAmount
      const floor = this.logFloor
      const minExp = Math.ceil(Math.log10(floor))
      const maxExp = Math.floor(Math.log10(top))
      const powers = []
      for (let exp = maxExp; exp >= minExp; exp -= 1) {
        const value = 10 ** exp
        if (value < top && value > floor) powers.push(value)
      }
      let values = [top, ...powers, floor]
      if (values.length > 5) {
        // 保留上下端，按幂次等距抽稀中间档，刻度总数不超过 5。
        const need = 3
        const picked = []
        for (let i = 0; i < need; i += 1) {
          picked.push(powers[Math.round(i * (powers.length - 1) / (need - 1))])
        }
        values = [top, ...picked, floor]
      }
      return [...new Set(values)].map((value) => ({ value, pct: this.barPct(value) }))
    },
    cardLabel() {
      return this.logActive ? '近 12 月收支对比，对数刻度，等距代表等比' : '近 12 月收支对比，线性刻度'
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
  watch: {
    // 数据刷新后若最大值归零，对数失去基准，回到线性并让开关禁用
    maxAmount(value) {
      if (!(value > 0)) this.scaleMode = 'linear'
    },
  },
  methods: {
    selectScaleMode(mode) {
      if (mode === 'log' && !this.logAvailable) return
      this.scaleMode = mode
    },
    // 线性分支逐字保持原几何；对数分支：v<=F 贴底 2px，其余按 log10 等比映射
    barPct(value) {
      const numeric = Number(value) || 0
      const top = this.maxAmount
      if (!(top > 0)) return 0
      if (!this.logActive) return numeric / top * 100
      const floor = this.logFloor
      if (numeric <= floor) return 2 / 120 * 100
      const clamped = Math.min(numeric, top)
      const height = 2 + (Math.log10(clamped) - Math.log10(floor)) / (Math.log10(top) - Math.log10(floor)) * 118
      return height / 120 * 100
    },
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
/* 固定槽位：图例与读出台各占等宽弹性槽，刻度控件居中；读出台文本变化不推挤控件 */
.compare-head { display: flex; align-items: center; gap: 12px; margin-bottom: 8px; }
.compare-legend { flex: 1 1 0; min-width: 0; display: flex; gap: 14px; color: var(--text-secondary); font-size: 12px; }
.legend-item { display: inline-flex; align-items: center; gap: 5px; }
.legend-swatch { display: inline-block; width: 8px; height: 8px; }
.legend-income { border-radius: 50%; background: currentColor; }
.legend-expense { transform: rotate(45deg); background: currentColor; }
/* 与 StatsMonthTrend 的 trend-scales 同款分段控件 */
.compare-scales { flex: 0 0 auto; display: inline-flex; gap: 2px; padding: 3px; border: 1px solid var(--border); border-radius: var(--radius-sm); background: var(--color-neutral-50); }
.compare-scales button { border: 0; border-radius: calc(var(--radius-sm) - 2px); padding: 6px 10px; color: var(--text-secondary); background: transparent; font: inherit; font-size: 13px; cursor: pointer; }
.compare-scales button[aria-pressed="true"] { color: var(--color-primary-600); background: var(--surface); box-shadow: var(--shadow-sm); }
.compare-scales button:focus-visible { outline: 2px solid var(--color-primary-500); outline-offset: 2px; }
.compare-scales button:disabled { opacity: .55; cursor: default; }
.compare-readout { flex: 1 1 0; min-width: 0; color: var(--text-tertiary); font-size: 12px; text-align: right; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.compare-plot { position: relative; display: grid; grid-template-columns: repeat(12, minmax(0, 1fr)); align-items: end; gap: 2px; }
.compare-plot-log { padding-left: 56px; }
.compare-y-axis { position: absolute; left: 0; top: 2px; width: 50px; height: 120px; color: var(--text-tertiary); font-size: 12px; font-variant-numeric: tabular-nums; }
.compare-y-axis text { position: absolute; right: 0; transform: translateY(50%); white-space: nowrap; }
.compare-group { position: relative; display: flex; flex-direction: column; align-items: center; gap: 4px; min-width: 0; padding: 2px 0 0; border-radius: var(--radius-sm); transition: background-color 150ms ease; }
.compare-group.drillable { cursor: pointer; }
.compare-group.drillable:hover, .compare-group.active { background: var(--color-primary-50); }
/* 与分类环一致的预览语言：当前组强调、其余组淡化；读出台已在头部联动 */
.compare-group.active .compare-track { box-shadow: inset 0 0 0 1px var(--border-strong); }
.month-compare.has-active .compare-group:not(.active) .compare-bar { opacity: 0.28; }
.month-compare.has-active .compare-group:not(.active) .compare-label { opacity: 0.55; }
.compare-track, .compare-bar, .compare-label { transition: opacity 150ms ease, box-shadow 150ms ease; }
.compare-group:focus-visible { outline: 2px solid var(--color-primary-500); outline-offset: 1px; }
.compare-bars { position: relative; display: flex; align-items: flex-end; justify-content: center; gap: 2px; width: 100%; height: 120px; border-bottom: 1px solid var(--border); }
.compare-grid-line { position: absolute; left: 0; right: 0; height: 0; border-top: 1px dashed var(--border); pointer-events: none; }
.compare-track { position: relative; z-index: 1; display: flex; align-items: flex-end; width: 7px; height: 100%; background: var(--color-neutral-50); border-radius: 2px 2px 0 0; overflow: hidden; }
.compare-bar { width: 100%; border-radius: 2px 2px 0 0; }
.compare-bar.income { background: currentColor; }
.compare-bar.expense { background: currentColor; }
.compare-label { color: var(--text-tertiary); font-size: 11px; line-height: 1.2; font-variant-numeric: tabular-nums; }
.compare-hint { display: block; margin-top: 6px; text-align: right; color: var(--text-tertiary); font-size: 12px; }
@media (max-width: 760px) {
  .compare-head { align-items: flex-start; flex-direction: column; gap: 4px; }
  .compare-bars { height: 92px; }
  .compare-y-axis { height: 92px; font-size: 11px; }
  .compare-label { font-size: 10px; }
}
@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  .month-compare { margin-top: 14px; }
  .compare-readout { font-size: var(--pc-font-caption); }
  .compare-legend { font-size: var(--pc-font-caption); }
  .compare-label { font-size: 11px; }
}
@media (prefers-reduced-motion: reduce) {
  .compare-group, .compare-track, .compare-bar, .compare-label { transition: none; }
}
</style>
