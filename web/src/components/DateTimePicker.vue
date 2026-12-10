<template>
  <view class="dtp">
    <!-- 触发器：统一展示日期+时间 -->
    <view class="dtp-trigger bl-press-fade" @tap="open" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">
      <text class="dtp-value" :class="{ placeholder: !modelValue }">{{ displayText }}</text>
      <text class="dtp-arrow">▾</text>
    </view>

    <!-- 弹层：picker-view 多列选择（年/月/日/时/分），确认/取消 -->
    <view v-if="show" class="dtp-mask" @tap="cancel">
      <view class="dtp-panel" @tap.stop>
        <view class="dtp-header">
          <text class="dtp-action cancel bl-press-fade" @tap="cancel" v-bl-press-text>取消</text>
          <text class="dtp-title">选择时间</text>
          <text class="dtp-action confirm bl-press-fade" @tap="confirm" v-bl-press-text>确定</text>
        </view>
        <picker-view
          class="dtp-picker"
          :value="pickIndex"
          :indicator-style="indicatorStyle"
          :mask-style="maskStyle"
          @change="onChange"
        >
          <picker-view-column>
            <view v-for="y in years" :key="y" class="dtp-col-item">{{ y }}年</view>
          </picker-view-column>
          <picker-view-column>
            <view v-for="m in months" :key="m" class="dtp-col-item">{{ pad2(m) }}月</view>
          </picker-view-column>
          <picker-view-column>
            <view v-for="d in dayItems" :key="d" class="dtp-col-item">{{ pad2(d) }}日</view>
          </picker-view-column>
          <picker-view-column>
            <view v-for="h in hours" :key="h" class="dtp-col-item">{{ pad2(h) }}时</view>
          </picker-view-column>
          <picker-view-column>
            <view v-for="min in minutes" :key="min" class="dtp-col-item">{{ pad2(min) }}分</view>
          </picker-view-column>
        </picker-view>
      </view>
    </view>
  </view>
</template>

<script>
const YEAR_START = 1990
const YEAR_END = 2100

export default {
  name: 'DateTimePicker',
  props: {
    // 值格式固定 yyyy-MM-dd HH:mm:ss
    modelValue: { type: String, default: '' },
  },
  emits: ['update:modelValue'],
  data() {
    return {
      show: false,
      local: { y: 2000, m: 1, d: 1, h: 0, min: 0 }, // 弹层当前选中（值，非索引）
    }
  },
  computed: {
    years() {
      const arr = []
      for (let y = YEAR_START; y <= YEAR_END; y++) arr.push(y)
      return arr
    },
    months() {
      return [1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12]
    },
    // 按选中 年+月 生成天数，闰年/月末正确
    dayItems() {
      const dim = this.daysInMonth(this.local.y, this.local.m)
      const arr = []
      for (let d = 1; d <= dim; d++) arr.push(d)
      return arr
    },
    hours() {
      const arr = []
      for (let i = 0; i < 24; i++) arr.push(i)
      return arr
    },
    minutes() {
      const arr = []
      for (let i = 0; i < 60; i++) arr.push(i)
      return arr
    },
    // picker-view value：各列索引
    pickIndex() {
      const l = this.local
      return [
        this.years.indexOf(l.y),
        this.months.indexOf(l.m),
        this.dayItems.indexOf(l.d),
        this.hours.indexOf(l.h),
        this.minutes.indexOf(l.min),
      ]
    },
    displayText() {
      return this.modelValue ? this.modelValue.slice(0, 16) : '请选择时间'
    },
    indicatorStyle() {
      return 'height: 44px;'
    },
    maskStyle() {
      return 'background-image: linear-gradient(180deg, var(--surface), transparent 50%), linear-gradient(0deg, var(--surface), transparent 50%);'
    },
  },
  methods: {
    pad2(n) {
      return n < 10 ? '0' + n : '' + n
    },
    daysInMonth(y, m) {
      return new Date(y, m, 0).getDate()
    },
    parseValue(v) {
      if (!v) return null
      const m = String(v).match(/^(\d{4})-(\d{2})-(\d{2})[T ](\d{2}):(\d{2})/)
      if (!m) return null
      return {
        y: Number(m[1]),
        m: Number(m[2]),
        d: Number(m[3]),
        h: Number(m[4]),
        min: Number(m[5]),
      }
    },
    formatValue(l) {
      const p = (n) => (n < 10 ? '0' + n : '' + n)
      return `${l.y}-${p(l.m)}-${p(l.d)} ${p(l.h)}:${p(l.min)}:00`
    },
    // 打开弹层：加载已有时间（无则默认当前时刻，秒补00）
    open() {
      const parsed = this.parseValue(this.modelValue)
      if (parsed) {
        this.local = parsed
      } else {
        const now = new Date()
        this.local = {
          y: now.getFullYear(),
          m: now.getMonth() + 1,
          d: now.getDate(),
          h: now.getHours(),
          min: now.getMinutes(),
        }
      }
      this.show = true
    },
    // 取消不保存
    cancel() {
      this.show = false
    },
    // 确认更新 v-model
    confirm() {
      this.$emit('update:modelValue', this.formatValue(this.local))
      this.show = false
    },
    // 跨日/月份边界：切换年/月后按新月份天数夹取日期（闰年月末正确）
    onChange(e) {
      const idx = e.detail.value || []
      const y = this.years[idx[0]]
      const m = this.months[idx[1]]
      if (y === undefined || m === undefined) return
      const dim = this.daysInMonth(y, m)
      const dFromEvent = this.dayItems[idx[2]]
      const d = dFromEvent === undefined ? this.local.d : dFromEvent
      const h = this.hours[idx[3]] === undefined ? this.local.h : this.hours[idx[3]]
      const min = this.minutes[idx[4]] === undefined ? this.local.min : this.minutes[idx[4]]
      this.local = { y, m, d: Math.min(d, dim), h, min }
    },
  },
}
</script>

<style scoped>
.dtp {
  display: flex;
  align-items: center;
}

.dtp-trigger {
  display: flex;
  align-items: center;
  padding: 8rpx 4rpx;
}

.dtp-value {
  font-size: 30rpx;
  color: var(--color-primary-500);
}

.dtp-value.placeholder {
  color: var(--text-tertiary);
}

.dtp-arrow {
  margin-left: 8rpx;
  font-size: 24rpx;
  color: var(--text-tertiary);
}

/* 弹层遮罩（与页面从模板弹层一致） */
.dtp-mask {
  position: fixed;
  top: 0;
  left: 0;
  right: 0;
  bottom: 0;
  background: rgba(0, 0, 0, 0.5);
  z-index: 9999;
  display: flex;
  align-items: flex-end;
}

.dtp-panel {
  width: 100%;
  background: var(--surface);
  border-radius: 24rpx 24rpx 0 0;
  border-top: 1rpx solid var(--border);
}

.dtp-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 24rpx 30rpx;
  border-bottom: 1rpx solid var(--border);
}

.dtp-title {
  font-size: 30rpx;
  color: var(--text-primary);
  font-weight: 600;
}

.dtp-action {
  font-size: 30rpx;
  padding: 0 8rpx;
}

.dtp-action.cancel {
  color: var(--text-secondary);
}

.dtp-action.confirm {
  color: var(--color-primary-500);
}

.dtp-picker {
  height: 264px;
  padding: 0 20rpx;
}

.dtp-col-item {
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 32rpx;
  color: var(--text-primary);
  overflow: hidden;
}
@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  .dtp-value { font-size: var(--pc-font-body); }
  .dtp-title { font-size: var(--pc-font-card-title); }
  .dtp-action { font-size: var(--pc-font-body); }
}
</style>
