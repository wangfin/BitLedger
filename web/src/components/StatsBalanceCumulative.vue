<template>
  <view class="balance-cum" :class="{ 'has-active': !!activePoint }" role="group" aria-label="结余累计曲线">
    <view class="balance-cum-head">
      <view class="balance-cum-modes" role="group" aria-label="累计口径">
        <button
          v-for="option in modes"
          :key="option.value"
          type="button"
          :aria-pressed="mode === option.value"
          @click="selectMode(option.value)"
        >{{ option.label }}</button>
      </view>
      <text class="balance-cum-caption">{{ modeCaption }}</text>
    </view>
    <view ref="frame" class="balance-cum-frame" tabindex="0" :aria-label="frameLabel">
      <view class="balance-cum-yaxis" aria-hidden="true">
        <text v-for="tick in ticks" :key="tick.value" :style="{ top: `${tick.y / 2.4}%` }">{{ formatter(tick.value) }}</text>
      </view>
      <svg class="balance-cum-svg" viewBox="0 0 1000 240" preserveAspectRatio="none" aria-hidden="true">
        <line v-for="tick in gridTicks" :key="'g' + tick.value" x1="0" :y1="tick.y" x2="1000" :y2="tick.y" class="grid-line" />
        <line x1="0" :y1="zeroY" x2="1000" :y2="zeroY" class="zero-line" />
        <line
          v-for="segment in segments"
          :key="segment.key"
          :x1="segment.x1"
          :y1="segment.y1"
          :x2="segment.x2"
          :y2="segment.y2"
          class="cum-line"
          :class="segment.sign === 'out' ? 'money-out' : segment.sign === 'in' ? 'money-in' : 'money-neutral'"
        />
        <line v-if="activePoint" :x1="activePoint.x" y1="20" :x2="activePoint.x" y2="220" class="crosshair" />
        <circle
          v-if="points.length === 1"
          :cx="points[0].x"
          :cy="points[0].y"
          r="4"
          class="cum-dot"
          :class="mode === 'expense' ? 'money-out' : seriesValues[0] < 0 ? 'money-out' : seriesValues[0] > 0 ? 'money-in' : 'money-neutral'"
        />
        <circle
          v-if="activePoint"
          :cx="activePoint.x"
          :cy="activePoint.y"
          r="5"
          class="cum-dot cum-dot-active"
          :class="mode === 'expense' ? 'money-out' : activeValue < 0 ? 'money-out' : activeValue > 0 ? 'money-in' : 'money-neutral'"
        />
      </svg>
      <view v-if="activeRow" class="balance-cum-tooltip" :style="tooltipStyle">
        <text class="cum-tip-date">{{ activeRow.date }}</text>
        <text v-if="mode !== 'expense'" class="cum-tip income money-in">收入 {{ formatter(activeRow.income) }}</text>
        <text class="cum-tip expense money-out">支出 {{ formatter(activeRow.expense) }}</text>
        <text v-if="mode === 'expense'" class="cum-tip balance money-out">累计支出 {{ formatter(activeValue) }}</text>
        <text v-else class="cum-tip balance" :class="activeValue < 0 ? 'money-out' : activeValue > 0 ? 'money-in' : 'money-neutral'">
          累计 {{ signed(activeValue) }}
        </text>
      </view>
      <view v-else class="balance-cum-hint">{{ mode === 'expense' ? '悬停或横移查看每日累计支出' : '悬停或横移查看每日累计' }}</view>
    </view>
    <view class="balance-cum-axis" aria-hidden="true">
      <text v-for="label in axisLabels" :key="label.date" :style="{ left: `${label.pct}%` }">{{ label.text }}</text>
    </view>
    <text class="balance-cum-live" aria-live="polite">{{ liveText }}</text>
  </view>
</template>

<script>
export default {
  name: 'StatsBalanceCumulative',
  props: {
    // 周期内每日累计：{ date: 'yyyy-MM-dd', income, expense, balance }
    rows: { type: Array, default: () => [] },
    formatter: { type: Function, default: value => String(value ?? 0) },
  },
  data() {
    return { hoverIndex: -1, mode: 'both', modes: [{ value: 'both', label: '收支' }, { value: 'expense', label: '仅支出' }] }
  },
  computed: {
    // 仅支出口径：逐日累加当日支出（只增不减），复用现有 day 行，不新增请求
    cumulativeExpense() {
      let sum = 0
      return (this.rows || []).map((row) => {
        sum += Number(row.expense) || 0
        return sum
      })
    },
    seriesValues() {
      if (this.mode === 'expense') return this.cumulativeExpense
      return (this.rows || []).map(row => Number(row.balance) || 0)
    },
    points() {
      const list = this.rows || []
      return list.map((row, index) => ({
        index,
        x: list.length <= 1 ? 500 : index * 1000 / (list.length - 1),
        y: this.y(this.seriesValues[index]),
      }))
    },
    bounds() {
      const max = Math.max(0, ...this.seriesValues)
      const min = Math.min(0, ...this.seriesValues)
      return { max, min, span: max - min }
    },
    zeroY() {
      return this.y(0)
    },
    ticks() {
      const values = [...new Set([this.bounds.max, 0, this.bounds.min])]
      return values.map(value => ({ value, y: this.y(value) }))
    },
    gridTicks() {
      return this.ticks.filter(tick => tick.value !== 0)
    },
    segments() {
      const list = this.rows || []
      const out = []
      for (let i = 1; i < list.length; i += 1) {
        const previous = this.seriesValues[i - 1]
        const current = this.seriesValues[i]
        const from = this.points[i - 1]
        const to = this.points[i]
        if (previous === 0 && current === 0) {
          out.push({ key: `z${i}`, x1: from.x, y1: from.y, x2: to.x, y2: to.y, sign: 'zero' })
          continue
        }
        if (previous * current < 0) {
          const ratio = previous / (previous - current)
          const crossX = from.x + (to.x - from.x) * ratio
          out.push({ key: `a${i}`, x1: from.x, y1: from.y, x2: crossX, y2: this.zeroY, sign: previous < 0 ? 'out' : 'in' })
          out.push({ key: `b${i}`, x1: crossX, y1: this.zeroY, x2: to.x, y2: to.y, sign: current < 0 ? 'out' : 'in' })
          continue
        }
        // 仅支出口径恒为 money-out；收支口径沿用正负语义色
        out.push({ key: `s${i}`, x1: from.x, y1: from.y, x2: to.x, y2: to.y, sign: this.mode === 'expense' ? 'out' : previous < 0 || current < 0 ? 'out' : 'in' })
      }
      return out
    },
    activeRow() {
      return this.hoverIndex >= 0 ? this.rows[this.hoverIndex] || null : null
    },
    activeValue() {
      return this.hoverIndex >= 0 ? this.seriesValues[this.hoverIndex] || 0 : 0
    },
    activePoint() {
      return this.hoverIndex >= 0 ? this.points[this.hoverIndex] || null : null
    },
    tooltipStyle() {
      if (!this.activePoint) return {}
      const left = this.activePoint.x / 10
      const top = this.activePoint.y / 2.4
      return {
        left: `clamp(8px, calc(${left}% - 64px), calc(100% - 136px))`,
        top: `clamp(8px, calc(${top}% - 58px), calc(100% - 104px))`,
      }
    },
    axisLabels() {
      const list = this.rows || []
      if (!list.length) return []
      const picks = [...new Set([0, Math.floor((list.length - 1) / 2), list.length - 1])]
      return picks.map((index) => ({
        date: list[index].date,
        text: String(list[index].date || '').slice(5),
        pct: list.length <= 1 ? 50 : index / (list.length - 1) * 100,
      }))
    },
    frameLabel() {
      if (!this.rows.length) return this.mode === 'expense' ? '仅支出累计曲线，暂无数据' : '结余累计曲线，暂无数据'
      const first = this.rows[0].date
      const last = this.rows[this.rows.length - 1].date
      if (this.mode === 'expense') return `仅支出累计曲线，${first} 至 ${last}，末值累计支出 ${this.formatter(this.seriesValues[this.seriesValues.length - 1])}`
      return `结余累计曲线，${first} 至 ${last}，末值 ${this.signed(this.seriesValues[this.seriesValues.length - 1])}`
    },
    modeCaption() {
      return this.mode === 'expense' ? '仅支出累计 · 逐日累加支出，只增不减' : '收支累计 · 每日结余的累计'
    },
    liveText() {
      if (!this.activeRow) return ''
      if (this.mode === 'expense') return `${this.activeRow.date}，支出 ${this.formatter(this.activeRow.expense)}，累计支出 ${this.formatter(this.activeValue)}`
      return `${this.activeRow.date}，收入 ${this.formatter(this.activeRow.income)}，支出 ${this.formatter(this.activeRow.expense)}，累计 ${this.signed(this.activeValue)}`
    },
  },
  mounted() {
    this._frame = this.$el.querySelector('.balance-cum-frame')
    this._onMove = event => this.onMove(event)
    this._onLeave = () => { this.hoverIndex = -1 }
    this._onKeydown = event => this.onKeydown(event)
    if (this._frame) {
      this._frame.addEventListener('mousemove', this._onMove)
      this._frame.addEventListener('mouseleave', this._onLeave)
      this._frame.addEventListener('keydown', this._onKeydown)
    }
  },
  beforeUnmount() {
    if (this._frame) {
      this._frame.removeEventListener('mousemove', this._onMove)
      this._frame.removeEventListener('mouseleave', this._onLeave)
      this._frame.removeEventListener('keydown', this._onKeydown)
    }
  },
  methods: {
    selectMode(value) {
      this.mode = value
    },
    y(value) {
      const { max, span } = this.bounds
      if (!(span > 0)) return 120
      return 20 + (max - value) / span * 200
    },
    signed(value) {
      const numeric = Number(value) || 0
      return `${numeric > 0 ? '+' : numeric < 0 ? '−' : ''}${this.formatter(Math.abs(numeric))}`
    },
    onMove(event) {
      if (!this.points.length) return
      const rect = event.currentTarget.getBoundingClientRect()
      if (!rect.width) return
      const ratio = Math.max(0, Math.min(1, (event.clientX - rect.left) / rect.width))
      this.hoverIndex = Math.min(this.points.length - 1, Math.round(ratio * (this.points.length - 1)))
    },
    onKeydown(event) {
      if (!this.points.length) return
      if (event.key === 'Escape') {
        this.hoverIndex = -1
      } else if (event.key === 'ArrowLeft' || event.key === 'ArrowRight') {
        event.preventDefault()
        const step = event.key === 'ArrowLeft' ? -1 : 1
        const base = this.hoverIndex < 0 ? this.points.length - 1 : this.hoverIndex
        this.hoverIndex = Math.max(0, Math.min(this.points.length - 1, base + step))
      }
    },
  },
}
</script>

<style scoped>
.balance-cum { position: relative; margin-top: 12px; }
.balance-cum-head { display: flex; align-items: center; justify-content: space-between; gap: 10px; margin-bottom: 8px; }
/* 与 StatsMonthTrend 的 trend-modes 同款分段控件 */
.balance-cum-modes { display: inline-flex; gap: 2px; padding: 3px; border: 1px solid var(--border); border-radius: var(--radius-sm); background: var(--color-neutral-50); }
.balance-cum-modes button { border: 0; border-radius: calc(var(--radius-sm) - 2px); padding: 6px 10px; color: var(--text-secondary); background: transparent; font: inherit; font-size: 13px; cursor: pointer; }
.balance-cum-modes button[aria-pressed="true"] { color: var(--color-primary-600); background: var(--surface); box-shadow: var(--shadow-sm); }
.balance-cum-modes button:focus-visible { outline: 2px solid var(--color-primary-500); outline-offset: 2px; }
.balance-cum-caption { flex: 1 1 0; min-width: 0; text-align: right; color: var(--text-tertiary); font-size: 12px; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.balance-cum-frame { position: relative; height: 200px; margin-left: 56px; outline: none; touch-action: pan-y; }
.balance-cum-frame:focus-visible { box-shadow: 0 0 0 2px var(--color-primary-300); border-radius: var(--radius-sm); }
.balance-cum-svg { width: 100%; height: 100%; overflow: visible; }
.balance-cum-yaxis { position: absolute; right: calc(100% + 8px); top: 0; bottom: 0; width: 50px; color: var(--text-tertiary); font-size: 11px; font-variant-numeric: tabular-nums; }
.balance-cum-yaxis text { position: absolute; right: 0; transform: translateY(-50%); white-space: nowrap; }
.grid-line { stroke: var(--border); stroke-width: 1; stroke-dasharray: 3 5; }
.zero-line { stroke: var(--border-strong); stroke-width: 1.5; }
.cum-line { stroke: currentColor; stroke-width: 2.5; vector-effect: non-scaling-stroke; transition: opacity 150ms ease; }
.crosshair { stroke: var(--text-tertiary); stroke-width: 1; stroke-dasharray: 3 4; vector-effect: non-scaling-stroke; }
.cum-dot { fill: var(--surface); stroke: currentColor; stroke-width: 2.5; vector-effect: non-scaling-stroke; transition: stroke-width 150ms ease; }
.cum-dot-active { stroke-width: 4; }
/* 与分类环一致的预览语言：当前点/十字线强调，其余曲线淡化 */
.balance-cum.has-active .cum-line { opacity: 0.32; }
.balance-cum-tooltip { position: absolute; z-index: 2; width: 128px; box-sizing: border-box; display: flex; flex-direction: column; gap: 3px; padding: 8px 10px; border: 1px solid var(--color-primary-100); border-radius: var(--radius-md); background: var(--surface-elevated); box-shadow: var(--shadow-md); color: var(--text-secondary); font-size: 12px; pointer-events: none; white-space: nowrap; }
.cum-tip-date { color: var(--text-primary); font-weight: 600; }
.balance-cum-hint { position: absolute; right: 4px; top: 4px; color: var(--text-tertiary); font-size: 11px; pointer-events: none; }
.balance-cum-axis { position: relative; height: 20px; margin-left: 56px; color: var(--text-tertiary); font-size: 11px; }
.balance-cum-axis text { position: absolute; transform: translateX(-50%); }
.balance-cum-live { position: absolute; width: 1px; height: 1px; overflow: hidden; clip-path: inset(50%); white-space: nowrap; }
@media (max-width: 760px) {
  .balance-cum-head { gap: 6px; }
  .balance-cum-caption { font-size: 11px; }
  .balance-cum-frame { height: 170px; margin-left: 48px; }
  .balance-cum-axis { margin-left: 48px; }
}
@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  .balance-cum-frame { height: 210px; }
  .balance-cum-yaxis, .balance-cum-axis { font-size: var(--pc-font-caption); }
  .balance-cum-caption { font-size: var(--pc-font-caption); }
}
@media (prefers-reduced-motion: reduce) { .cum-line, .cum-dot { transition: none; } }
</style>
