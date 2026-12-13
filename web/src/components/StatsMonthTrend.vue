<template>
  <view class="month-trend" role="group" aria-label="月度收支趋势图">
    <view class="trend-head">
      <view class="trend-modes" role="group" aria-label="趋势显示">
        <button v-for="option in modes" :key="option.value" type="button" :aria-pressed="displayMode === option.value" @click="displayMode = option.value">{{ option.label }}</button>
      </view>
      <view class="trend-modes trend-scales" role="group" aria-label="趋势刻度">
        <button v-for="option in scaleModes" :key="option.value" type="button" :aria-pressed="scaleMode === option.value" @click="selectScaleMode(option.value)">{{ option.label }}</button>
      </view>
      <view class="trend-legend">
        <text v-if="displayMode !== 'income'"><i class="legend-mark legend-expense money-out" aria-hidden="true"></i>支出</text>
        <text v-if="displayMode !== 'expense'"><i class="legend-mark legend-income money-in" aria-hidden="true"></i>收入</text>
      </view>
    </view>
    <view class="chart-frame" tabindex="0" role="group" :aria-label="chartLabel">
      <view v-if="hasValidMonthData" class="y-axis" aria-hidden="true">
        <text v-for="tick in ticks" :key="tick.value" :style="{ top: `${tick.y / 2.4}%` }">¥{{ formatter(tick.value) }}</text>
      </view>
      <svg v-if="hasValidMonthData" class="chart-svg" viewBox="0 0 1000 240" preserveAspectRatio="none" aria-hidden="true">
        <defs>
          <linearGradient id="stats-trend-fill" x1="0" y1="0" x2="0" y2="1">
            <stop class="money-out" offset="0%" style="stop-color:currentColor;stop-opacity:.18" />
            <stop class="money-out" offset="100%" style="stop-color:currentColor;stop-opacity:.02" />
          </linearGradient>
          <clipPath id="stats-trend-clip"><rect x="0" y="20" width="1000" height="200" /></clipPath>
        </defs>
        <line v-for="tick in ticks" :key="tick.value" x1="0" :y1="tick.y" x2="1000" :y2="tick.y" class="grid-line" />
        <g clip-path="url(#stats-trend-clip)">
        <path v-if="displayMode !== 'income' && expenseArea" :d="expenseArea" class="expense-area" />
        <path v-if="displayMode !== 'income' && expenseLine" :d="expenseLine" class="expense-line money-out" />
        <path v-if="displayMode !== 'expense' && incomeLine" :d="incomeLine" class="income-line money-in" />
        <path v-for="point in displayMode !== 'income' ? expensePoints : []" :key="'e'+point.day" :d="diamondPath(point.day, point.value, 2.5)" class="expense-point money-out" />
        <circle v-for="point in displayMode !== 'expense' ? incomePoints : []" :key="'i'+point.day" :cx="x(point.day)" :cy="y(point.value)" r="2.5" class="income-point money-in" />
        <line v-if="activeDay" :x1="x(activeDay.day)" y1="20" :x2="x(activeDay.day)" y2="220" class="crosshair" />
        <template v-if="activeDay && activeDay.entry">
            <path v-if="displayMode !== 'income'" :d="diamondPath(activeDay.day, activeDay.entry.expense, 5)" class="expense-dot money-out" />
            <circle v-if="displayMode !== 'expense'" :cx="x(activeDay.day)" :cy="y(activeDay.entry.income)" r="5" class="income-dot money-in" />
        </template>
        </g>
      </svg>
      <view v-else class="chart-empty">{{ hasInvalidMonthData ? '金额不可用' : '暂无该月趋势' }}</view>
      <view v-if="activeDay" class="trend-tooltip" :style="tooltipStyle">
        <text class="tooltip-date">{{ month }}-{{ pad(activeDay.day) }}</text>
        <template v-if="activeDay.status === 'valid'">
          <text class="tip-income money-in">收入 {{ formatter(activeDay.entry.income) }}</text>
          <text class="tip-expense money-out">支出 {{ formatter(activeDay.entry.expense) }}</text>
          <text :class="activeDay.entry.balance < 0 ? 'money-out' : 'money-neutral'">结余 {{ netFormatter(activeDay.entry.row) }}</text>
          <button
            v-if="drillable && pinnedDay !== null"
            type="button"
            class="tooltip-drill"
            :aria-label="`查看 ${month}-${pad(activeDay.day)} 的当日账单`"
            @click.stop="drillDay"
          >查看当日账单</button>
        </template>
        <text v-else-if="activeDay.status === 'invalid'">金额不可用</text>
        <text v-else-if="activeDay.status === 'future'">未到该日期</text>
        <text v-else>无收支记录</text>
      </view>
    </view>
    <view class="date-axis">
      <text v-for="day in daysCount" :key="day" :style="{ left: `${x(day) / 10}%` }">{{ isTick(day) ? day : '' }}</text>
    </view>
    <text class="trend-hint">悬停或横移查看；点击或 Enter/空格锁定，Esc 清除 · 左右方向键选日{{ drillable ? ' · 锁定后按 V 查看当日账单' : '' }}{{ scaleMode === 'log' ? ' · 对数刻度（等距=等比）' : '' }}</text>
    <text class="trend-live" aria-live="polite" aria-atomic="true">{{ activeDay ? `${month}-${pad(activeDay.day)}，${activeDay.status === 'valid' ? `收入 ${formatter(activeDay.entry.income)}，支出 ${formatter(activeDay.entry.expense)}，结余 ${netFormatter(activeDay.entry.row)}` : activeDay.status === 'invalid' ? '金额不可用' : activeDay.status === 'future' ? '未到该日期' : '无收支记录'}` : '' }}</text>
  </view>
</template>

<script>
// 父组件以月份/范围作为 StatsMonthTrend 的 key，切月会重建实例；
// 这里用模块级变量记住本次页面会话的刻度选择，避免切月后回落线性。
let preferredScaleMode = 'linear'
export default {
  name: 'StatsMonthTrend',
  props: {
    rows: { type: Array, default: () => [] },
    month: { type: String, required: true },
    formatter: { type: Function, required: true },
    netFormatter: { type: Function, required: true },
    // 是否允许日下钻（scope 范围视图传 false：跨账本语义不提供下钻）
    drillable: { type: Boolean, default: true },
  },
  emits: ['drill-day'],
  data() { return { hoverDay: null, pinnedDay: null, keyboardPreview: false, displayMode: 'both', modes: [{ value: 'both', label: '收支' }, { value: 'expense', label: '仅支出' }, { value: 'income', label: '仅收入' }], scaleMode: preferredScaleMode, scaleModes: [{ value: 'linear', label: '线性' }, { value: 'log', label: '对数' }] } },
  mounted() {
    // uni-app view filters pointer event bindings; attach on the actual H5 plot node.
    this._chartFrame = this.$el.querySelector('.chart-frame')
    this._chartListeners = {
      pointermove: this.moveToPointer.bind(this),
      pointerleave: this.onLeave.bind(this),
      pointerdown: this.lockPointer.bind(this),
      keydown: this.onKeydown.bind(this),
      blur: this.onBlur.bind(this),
    }
    Object.keys(this._chartListeners).forEach((name) => this._chartFrame.addEventListener(name, this._chartListeners[name]))
  },
  beforeUnmount() {
    if (this._chartFrame && this._chartListeners) {
      Object.keys(this._chartListeners).forEach((name) => this._chartFrame.removeEventListener(name, this._chartListeners[name]))
    }
  },
  computed: {
    daysCount() {
      const [year, month] = this.month.split('-').map(Number)
      return new Date(year, month, 0).getDate()
    },
    dayRows() {
      const rows = {}
      this.rows.forEach((row) => {
        const period = String(row.period || '')
        if (!/^\d{4}-\d{2}-\d{2}$/.test(period) || period.slice(0, 7) !== this.month) return
        const [year, month, day] = period.split('-').map(Number)
        const parsed = new Date(year, month - 1, day)
        if (parsed.getFullYear() !== year || parsed.getMonth() !== month - 1 || parsed.getDate() !== day) return
        rows[day] = row
      })
      return rows
    },
    todayDay() {
      const now = new Date()
      return `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, '0')}` === this.month ? now.getDate() : this.month < `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, '0')}` ? this.daysCount : 0
    },
    dayEntries() {
      return Array.from({ length: this.daysCount }, (_, i) => {
        const day = i + 1
        const row = this.dayRows[day]
        if (row) {
          const income = this.amount(row.incomeAmount)
          const expense = this.amount(row.expenseAmount)
          return { day, status: income === null || expense === null ? 'invalid' : 'valid',
            entry: income === null || expense === null ? null : { row, income, expense, balance: income - expense } }
        }
        return { day, status: day > this.todayDay ? 'future' : 'empty', entry: null }
      })
    },
    hasValidMonthData() { return this.dayEntries.some((day) => day.status === 'valid') },
    hasInvalidMonthData() { return this.dayEntries.some((day) => day.status === 'invalid') },
    plottedDays() {
      if (!this.hasValidMonthData) return []
      return this.dayEntries.map((day) => day.status === 'valid' ? { day: day.day, income: day.entry.income, expense: day.entry.expense } :
        day.status === 'empty' ? { day: day.day, income: 0, expense: 0 } : null)
    },
    maxAmount() {
      const fields = this.displayMode === 'expense' ? ['expense'] : this.displayMode === 'income' ? ['income'] : ['income', 'expense']
      const max = Math.max(0, ...this.dayEntries.filter((d) => d.status === 'valid').flatMap((d) => fields.map((field) => d.entry[field])))
      const rawStep = Math.max(1, max) / 3
      const magnitude = 10 ** Math.floor(Math.log10(rawStep))
      const normalized = rawStep / magnitude
      const step = (normalized <= 1 ? 1 : normalized <= 2 ? 2 : normalized <= 5 ? 5 : 10) * magnitude
      return step * 3
    },
    logFloor() {
      const ratio = this.maxAmount / 1000
      if (!(ratio > 0)) return 1
      return Math.max(1, 10 ** Math.floor(Math.log10(ratio)))
    },
    chartLabel() {
      const drill = this.drillable ? '；锁定某一天后按 V 可查看当日账单' : ''
      const base = `趋势绘图区，可用左右方向键选日期，Enter 或空格锁定，Escape 清除${drill}`
      return this.scaleMode === 'log' ? `${base}；当前为对数刻度，等距代表等比` : `${base}；当前为线性刻度`
    },
    ticks() {
      if (this.scaleMode === 'log') return this.logTicks()
      const step = this.maxAmount / 3
      return [this.maxAmount, step * 2, step, 0]
        .map((value) => ({ value, y: this.y(value) }))
    },
    activeDay() {
      const day = this.pinnedDay !== null ? this.pinnedDay : this.hoverDay
      return day !== null ? this.dayEntries[day - 1] : null
    },
    expenseLine() { return this.lineFor('expense') },
    incomeLine() { return this.lineFor('income') },
    expensePoints() { return this.pointList('expense') },
    incomePoints() { return this.pointList('income') },
    expenseArea() { return this.areaFor('expense') },
    tooltipStyle() {
      if (!this.activeDay) return { left: '8px', top: '12px' }
      const ratio = this.x(this.activeDay.day) / 10
      const anchor = ratio > 76 ? `calc(${ratio}% - 168px)` : `calc(${ratio}% + 12px)`
      const top = this.activeDay.entry
        ? `clamp(8px, calc(${this.y(this.displayMode === 'income' ? this.activeDay.entry.income : this.activeDay.entry.expense) / 2.4}% - 26px), calc(100% - 112px))`
        : '12px'
      return { left: `clamp(8px, ${anchor}, calc(100% - 168px))`, top }
    },
    // 下钻类型：支出→1、收入→2、收支都看→0（全部），由当前显示模式决定
    drillType() {
      return this.displayMode === 'expense' ? 1 : this.displayMode === 'income' ? 2 : 0
    },
  },
  watch: { month() { this.hoverDay = null; this.pinnedDay = null; this.keyboardPreview = false } },
  methods: {
    pad(day) { return String(day).padStart(2, '0') },
    selectScaleMode(mode) { this.scaleMode = mode; preferredScaleMode = mode },
    x(day) { return (day - 1) * 1000 / Math.max(1, this.daysCount - 1) },
    amount(value) {
      if (value === null || value === undefined || (typeof value === 'string' && value.trim() === '') || !Number.isFinite(Number(value))) return null
      return Number(value)
    },
    y(value) {
      const numeric = Number(value) || 0
      if (this.scaleMode === 'log') {
        const top = this.maxAmount
        const floor = this.logFloor
        if (top > floor) {
          if (numeric <= floor) return 220
          const clamped = Math.min(numeric, top)
          return 220 - (Math.log10(clamped) - Math.log10(floor)) / (Math.log10(top) - Math.log10(floor)) * 200
        }
      }
      return 220 - numeric / this.maxAmount * 200
    },
    logTicks() {
      const top = this.maxAmount
      const floor = this.logFloor
      if (!(top > floor)) {
        const step = top / 3
        return [top, step * 2, step, 0].map((value) => ({ value, y: this.y(value) }))
      }
      const minExp = Math.ceil(Math.log10(floor))
      const maxExp = Math.floor(Math.log10(top))
      const powers = []
      for (let exp = maxExp; exp >= minExp; exp -= 1) {
        const value = 10 ** exp
        if (value < top && value > floor) powers.push(value)
      }
      let values = [top, ...powers, floor]
      if (values.length > 5) {
        // 保留上下端，按幂次等距抽稀中间档，保证刻度总数不超过 5。
        const need = 3
        const picked = []
        for (let i = 0; i < need; i += 1) {
          picked.push(powers[Math.round(i * (powers.length - 1) / (need - 1))])
        }
        values = [top, ...new Set(picked), floor]
      }
      return values.map((value) => ({ value, y: this.y(value) }))
    },
    diamondPath(day, value, half) {
      const cx = this.x(day)
      const cy = this.y(value)
      return `M ${cx} ${cy - half} L ${cx + half} ${cy} L ${cx} ${cy + half} L ${cx - half} ${cy} Z`
    },
    pointList(field) {
      return this.dayEntries.filter((d) => d.status === 'valid').map((d) => ({ day: d.day, value: d.entry[field] }))
    },
    lineFor(field) {
      const pieces = []
      let segment = []
      this.plottedDays.forEach((d) => {
        if (!d) {
          if (segment.length) pieces.push(segment.length === 1 ? `M ${segment[0]} L ${segment[0]}` : `M ${segment.join(' L ')}`)
          segment = []
        } else segment.push(`${this.x(d.day)},${this.y(d[field])}`)
      })
      if (segment.length) pieces.push(segment.length === 1 ? `M ${segment[0]} L ${segment[0]}` : `M ${segment.join(' L ')}`)
      return pieces.join(' ')
    },
    areaFor(field) {
      const pieces = []
      let segment = []
      const close = () => {
        if (!segment.length) return
        pieces.push(`M ${this.x(segment[0].day)},220 L ${segment.map((point) => `${this.x(point.day)},${this.y(point.value)}`).join(' L ')} L ${this.x(segment[segment.length - 1].day)},220 Z`)
        segment = []
      }
      this.plottedDays.forEach((d) => {
        if (!d) close()
        else segment.push({ day: d.day, value: d[field] })
      })
      close()
      return pieces.join(' ')
    },
    isTick(day) { return [1, 5, 10, 15, 20, 25, this.daysCount].includes(day) },
    setFromRatio(ratio) {
      this.hoverDay = Math.min(this.daysCount, Math.max(1, Math.round(Math.max(0, Math.min(1, ratio)) * (this.daysCount - 1)) + 1))
      this.keyboardPreview = false
    },
    moveToPointer(event) {
      if (this.pinnedDay !== null || !this.hasValidMonthData || this.isDrillButtonEvent(event)) return
      const rect = event.currentTarget.getBoundingClientRect()
      this.setFromRatio((event.clientX - rect.left) / rect.width)
    },
    // 下钻按钮在绘图区内部：点击/按下按钮不应触发行锁定或取消锁定
    isDrillButtonEvent(event) {
      const target = event && event.target
      return !!(target && target.closest && target.closest('.tooltip-drill'))
    },
    lockPointer(event) {
      if (!this.hasValidMonthData || this.isDrillButtonEvent(event)) return
      if (event.button !== undefined && event.button !== 0) return
      const rect = event.currentTarget.getBoundingClientRect()
      const ratio = (event.clientX - rect.left) / rect.width
      const day = Math.min(this.daysCount, Math.max(1, Math.round(ratio * (this.daysCount - 1)) + 1))
      if (this.pinnedDay === day) {
        this.pinnedDay = null
        this.hoverDay = null
      } else {
        this.pinnedDay = day
        this.hoverDay = null
        this.keyboardPreview = false
      }
    },
    onLeave() { if (this.pinnedDay === null) this.hoverDay = null },
    onBlur() {
      if (this.pinnedDay === null && this.keyboardPreview) {
        this.hoverDay = null
        this.keyboardPreview = false
      }
    },
    onKeydown(event) {
      if (event.key === 'Escape') { this.pinnedDay = null; this.hoverDay = null; this.keyboardPreview = false }
      else if (event.key === 'ArrowLeft' || event.key === 'ArrowRight') {
        if (!this.hasValidMonthData) return
        event.preventDefault()
        const step = event.key === 'ArrowLeft' ? -1 : 1
        this.hoverDay = Math.min(this.daysCount, Math.max(1, (this.pinnedDay !== null ? this.pinnedDay : this.hoverDay || 1) + step))
        this.pinnedDay = null
        this.keyboardPreview = true
      } else if (event.key === 'v' || event.key === 'V') {
        // 仅锁定且有效日可下钻；hover 预览态与空/未来/invalid 日不触发
        if (!this.drillable || this.pinnedDay === null) return
        const day = this.dayEntries[this.pinnedDay - 1]
        if (!day || day.status !== 'valid') return
        event.preventDefault()
        this.drillDay()
      } else if (event.key === 'Enter' || event.key === ' ') {
        if (!this.hasValidMonthData) return
        event.preventDefault()
        const day = this.pinnedDay !== null ? this.pinnedDay : this.hoverDay !== null ? this.hoverDay : 1
        if (this.pinnedDay === day) { this.pinnedDay = null; this.hoverDay = null; this.keyboardPreview = false }
        else { this.pinnedDay = day; this.hoverDay = null; this.keyboardPreview = false }
      }
    },
    // 日下钻：仅锁定态的有效日触发（hover 预览与空/未来/invalid 日不触发）
    drillDay() {
      if (!this.drillable || this.pinnedDay === null) return
      const day = this.dayEntries[this.pinnedDay - 1]
      if (!day || day.status !== 'valid') return
      this.$emit('drill-day', { month: this.month, day: day.day, type: this.drillType })
    },
  },
}
</script>

<style scoped>
.month-trend { position: relative; user-select: none; }
/* 固定槽位：左侧显示模式、右侧图例定宽，刻度控件不被图例项增减推挤 */
.trend-head { display:flex; align-items:center; gap:12px; margin-bottom:12px; }
.trend-modes { flex:0 0 auto; display:inline-flex; gap:2px; padding:3px; border:1px solid var(--border); border-radius:var(--radius-sm); background:var(--color-neutral-50); }
.trend-modes button { border:0; border-radius:calc(var(--radius-sm) - 2px); padding:6px 10px; color:var(--text-secondary); background:transparent; font:inherit; font-size:13px; cursor:pointer; }
.trend-modes button[aria-pressed="true"] { color:var(--color-primary-600); background:var(--surface); box-shadow:var(--shadow-sm); }
.trend-modes button:focus-visible { outline:2px solid var(--color-primary-500); outline-offset:2px; }
.trend-scales { margin-left:auto; }
.trend-legend { flex:0 0 132px; min-width:0; display:flex; justify-content:flex-end; gap:16px; color:var(--text-secondary); font-size:13px; overflow:hidden; }
.trend-legend text { display:flex; align-items:center; gap:6px; }
.trend-legend .legend-mark { display:inline-block; width:9px; height:9px; flex:none; }
.trend-legend .legend-income { border-radius:50%; }
.trend-legend .legend-expense { transform:rotate(45deg); }
.chart-frame { height:320px; margin-left:64px; position:relative; outline:none; touch-action:pan-y; }
.chart-frame:focus-visible { box-shadow:0 0 0 2px var(--color-primary-300); border-radius:var(--radius-sm); }
.chart-empty { position:absolute; inset:0; display:flex; align-items:center; justify-content:center; color:var(--text-tertiary); font-size:12px; pointer-events:none; }
.y-axis { position:absolute; right:calc(100% + 10px); top:0; bottom:0; width:50px; color:var(--text-tertiary); font-size:12px; font-variant-numeric:tabular-nums; }
.y-axis text { position:absolute; right:0; transform:translateY(-50%); white-space:nowrap; }
.chart-svg { width:100%; height:100%; overflow:visible; }
.grid-line { stroke:var(--border); stroke-width:1; stroke-dasharray:3 5; }
.expense-area { fill:url(#stats-trend-fill); }
.expense-line { fill:none; stroke-width:3; vector-effect:non-scaling-stroke; }
.income-line { fill:none; stroke-width:3; vector-effect:non-scaling-stroke; }
.crosshair { stroke:var(--text-tertiary); stroke-width:1; stroke-dasharray:3 4; vector-effect:non-scaling-stroke; }
.expense-dot { fill:var(--surface); stroke-width:3; filter:drop-shadow(0 0 3px currentColor); vector-effect:non-scaling-stroke; }
.income-dot { fill:var(--surface); stroke-width:2; filter:drop-shadow(0 0 3px currentColor); vector-effect:non-scaling-stroke; }
.date-axis { height:22px; margin-left:64px; position:relative; color:var(--text-tertiary); font-size:12px; }
.date-axis text { position:absolute; transform:translateX(-50%); }
.trend-tooltip { position:absolute; z-index:2; width:168px; box-sizing:border-box; display:flex; flex-direction:column; gap:5px; padding:10px 12px; border:1px solid var(--color-primary-100); border-radius:var(--radius-md); background:var(--surface-elevated); box-shadow:var(--shadow-md); color:var(--text-secondary); font-size:13px; pointer-events:none; white-space:nowrap; }
.tooltip-drill { pointer-events:auto; align-self:flex-start; margin-top:2px; padding:3px 8px; border:1px solid var(--color-primary-200); border-radius:var(--radius-sm); background:var(--color-primary-50); color:var(--color-primary-600); font:inherit; font-size:12px; line-height:18px; cursor:pointer; }
.tooltip-drill:hover { background:var(--color-primary-100); }
.tooltip-drill:focus-visible { outline:2px solid var(--color-primary-500); outline-offset:2px; }
.tooltip-date { color:var(--text-primary); font-weight:600; }
.trend-hint { display:block; margin-top:8px; text-align:right; color:var(--text-tertiary); font-size:12px; }
.trend-live { position:absolute; width:1px; height:1px; overflow:hidden; clip-path:inset(50%); white-space:nowrap; }
@media (max-width: 760px) { .chart-frame { height:270px; } .trend-modes button { padding:5px 7px; font-size:12px; } .trend-legend { flex:0 0 100px; font-size:11px; gap:9px; } }
@media (prefers-reduced-motion: reduce) { .trend-modes button { transition:none; } }
</style>
