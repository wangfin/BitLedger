<template>
  <view class="calendar-page">
    <!-- 顶部：当前账本 → 点击切换 -->
    <view class="ledger-bar" @tap="goSwitchLedger">
      <text class="ledger-name">{{ currentLedger ? currentLedger.name : '请选择账本' }}</text>
      <text class="ledger-arrow">›</text>
    </view>

    <!-- 无账本空态 -->
    <view v-if="!currentLedgerId" class="empty">
      <text class="empty-title">请选择账本</text>
      <text class="empty-tip">选择账本后查看日历收支</text>
      <view class="empty-btn" @tap="goSwitchLedger">去选择账本</view>
    </view>

    <block v-else>
      <!-- 加载中 -->
      <view v-if="loading" class="loading">
        <text>加载中...</text>
      </view>

      <block v-else>
        <!-- 月份切换 -->
        <view class="month-nav">
          <view class="month-btn" @tap="shiftMonth(-1)">‹</view>
          <text class="month-label">{{ monthText }}</text>
          <view class="month-btn" @tap="shiftMonth(1)">›</view>
        </view>

        <!-- 月汇总卡片 -->
        <view class="card summary-card">
          <view class="summary-item">
            <text class="summary-label">支出</text>
            <text class="summary-value expense">-{{ formatYuan(summary.totalExpense) }}</text>
          </view>
          <view class="summary-item">
            <text class="summary-label">收入</text>
            <text class="summary-value income">+{{ formatYuan(summary.totalIncome) }}</text>
          </view>
          <view class="summary-item">
            <text class="summary-label">结余</text>
            <text class="summary-value">{{ formatYuan(summary.balance) }}</text>
          </view>
        </view>

        <!-- 日历网格 -->
        <view class="card calendar-card">
          <view class="week-row">
            <text v-for="w in weekLabel" :key="w" class="week-cell" :class="{ 'weekend': w === '日' || w === '六' }">{{ w }}</text>
          </view>
          <view class="grid">
            <view v-for="(day, idx) in cells" :key="idx" class="day-cell-wrap" :class="{ 'empty-cell': !day }">
              <view
                v-if="day"
                class="day-cell"
                :class="{ selected: selectedDate === day.dateStr }"
                @tap="selectDay(day)"
              >
                <text class="day-num" :class="{ 'today': isToday(day.dateStr) }">{{ day.day }}</text>
                <text class="day-lunar">{{ day.lunar }}</text>
                <text v-if="day.expense || day.income" class="day-amount expense">{{ shortAmount(day.expense) }}</text>
                <text v-if="day.income" class="day-amount income">{{ shortAmount(day.income) }}</text>
                <text v-if="!day.expense && !day.income" class="day-amount empty-dot">·</text>
              </view>
            </view>
          </view>
        </view>
      </block>

      <!-- 选中日明细 -->
      <view v-if="!loading && selectedDate" class="card day-detail-card">
        <view class="day-detail-header">
          <text class="day-detail-date">{{ selectedDate }}</text>
          <text class="day-detail-sum">收 {{ formatYuan(dayIncome) }} 支 {{ formatYuan(dayExpense) }}</text>
        </view>
        <view v-if="dayBills.length === 0" class="no-data">当日无记账</view>
        <view v-else class="day-detail-list">
          <view v-for="item in dayBills" :key="item.id" class="day-bill-item">
            <view class="bill-icon">
              <category-icon :icon="categoryIconName(item.categoryId)" :name="categoryName(item.categoryId)" size="48rpx"/>
            </view>
            <view class="bill-info">
              <view class="bill-title">
                <template v-if="item.type === 3">
                  <text>{{ transferTitle(item) }}</text>
                </template>
                <template v-else>
                  <text>{{ categoryName(item.categoryId) }}</text>
                  <text class="bill-wallet">{{ walletNameOf(item.walletId) }}</text>
                </template>
              </view>
              <text class="bill-time">{{ formatBillTime(item.billTime) }}</text>
            </view>
            <view class="bill-amount" :class="item.type === 1 ? 'expense' : (item.type === 2 ? 'income' : 'transfer')">
              <text v-if="item.type === 3">{{ formatYuan(item.amount) }}</text>
              <text v-else>{{ item.type === 1 ? '-' : '+' }}{{ formatYuan(item.amount) }}</text>
            </view>
          </view>
        </view>
      </view>
    </block>
  </view>
</template>

<script>
import { useLedgerStore } from '@/store/ledger'
import { handleError } from '@/utils/error'
import { formatYuan, formatDate, iconClass } from '@/utils/format'
import { lunarText } from '@/utils/lunar'
import { getCalendarMonth } from '@/api/stats'
import { getBillPage } from '@/api/bill'
import { getWalletList } from '@/api/wallet'
import { getCategoryPage } from '@/api/category'
import CategoryIcon from '@/components/CategoryIcon.vue'

export default {
  name: 'CalendarIndex',
  components: { CategoryIcon },
  data() {
    const now = new Date()
    return {
      weekLabel: ['日', '一', '二', '三', '四', '五', '六'],
      year: now.getFullYear(),
      month: now.getMonth() + 1, // 1-12
      loading: false,
      summary: { totalExpense: 0, totalIncome: 0, balance: 0 },
      dayMap: {}, // date(yyyy-MM-dd) -> { expenseAmount, incomeAmount }
      cells: [], // 渲染格子，null 为占位
      selectedDate: null,
      dayBills: [],
      dayIncome: 0,
      dayExpense: 0,
      wallets: [],
      categories: [],
    }
  },
  computed: {
    currentLedger() {
      return this.ledgerStore.currentLedger
    },
    currentLedgerId() {
      return this.ledgerStore.currentLedgerId
    },
    monthText() {
      return `${pad(this.year)}-${pad(this.month)}`
    },
  },
  created() {
    this.ledgerStore = useLedgerStore()
    this.buildCells()
  },
  onShow() {
    this.loadData()
  },
  methods: {
    async loadData() {
      this.loading = true
      try {
        if (!this.currentLedgerId) {
          await this.ledgerStore.loadLedgerList()
        }
        if (!this.currentLedgerId) return
        await this.loadMaps()
        await Promise.all([this.loadCalendar(), this.loadCurrentDay()])
      } catch (err) {
        handleError(err)
      } finally {
        this.loading = false
      }
    },
    // 加载钱包 + 分类映射（预置分类 ledgerId=0 与当前账本合并去重）
    async loadMaps() {
      const ledgerId = this.currentLedgerId
      const [wallets, presetCats, ownCats] = await Promise.all([
        getWalletList(ledgerId),
        getCategoryPage({ pageNo: 1, pageSize: -1, ledgerId: 0 }),
        getCategoryPage({ pageNo: 1, pageSize: -1, ledgerId }),
      ])
      this.wallets = wallets || []
      const catMap = new Map()
      ;(presetCats ? presetCats.list : []).forEach((c) => catMap.set(c.id, c))
      ;(ownCats ? ownCats.list : []).forEach((c) => catMap.set(c.id, c))
      this.categories = Array.from(catMap.values())
    },
    // 加载当月日历数据
    async loadCalendar() {
      const res = (await getCalendarMonth({
        ledgerId: this.currentLedgerId,
        month: this.monthText,
      })) || {}
      this.summary = res
      // 构建 date -> day 值的映射
      const map = {}
      ;(res.days || []).forEach((d) => {
        map[d.date] = d
      })
      this.dayMap = map
      this.buildCells()
    },
    // 构建当月格子数组（前面按 1 号是周几补空占位）
    buildCells() {
      const daysInMonth = new Date(this.year, this.month, 0).getDate()
      const firstDow = new Date(this.year, this.month - 1, 1).getDay()
      const cells = []
      for (let i = 0; i < firstDow; i++) cells.push(null)
      for (let d = 1; d <= daysInMonth; d++) {
        const dateStr = `${pad(this.year)}-${pad(this.month)}-${pad(d)}`
        const dayInfo = this.dayMap[dateStr] || {}
        cells.push({
          day: d,
          dateStr,
          lunar: lunarText(new Date(this.year, this.month - 1, d)),
          expense: Number(dayInfo.expenseAmount) || 0,
          income: Number(dayInfo.incomeAmount) || 0,
        })
      }
      this.cells = cells
    },
    // 月份切换
    shiftMonth(dir) {
      let y = this.year
      let m = this.month + dir
      if (m < 1) {
        m = 12
        y -= 1
      } else if (m > 12) {
        m = 1
        y += 1
      }
      this.year = y
      this.month = m
      this.selectedDate = null
      this.dayBills = []
      this.dayIncome = 0
      this.dayExpense = 0
      this.loadCalendar()
    },
    // 选择某天，加载当日明细
    selectDay(day) {
      this.selectedDate = day.dateStr
      this.loadDayBills(day.dateStr)
    },
    // 加载选中日明细（左闭右开：当天 00:00:00 至次日 00:00:00）
    async loadDayBills(dateStr) {
      const start = `${dateStr} 00:00:00`
      const next = new Date(`${dateStr} 00:00:00`)
      next.setDate(next.getDate() + 1)
      const end = formatDate(next, 'YYYY-MM-DD') + ' 00:00:00'
      try {
        const res = await getBillPage({
          pageNo: 1,
          pageSize: -1,
          ledgerId: this.currentLedgerId,
          billTimeStart: start,
          billTimeEnd: end,
        })
        const list = (res && res.list) || []
        let income = 0
        let expense = 0
        list.forEach((b) => {
          // 与统计口径一致：不计入收支的账单展示但不参与日小计（兼容 JSON 字符串/数字）
          if (Number(b.excludeFromStat) === 1) return
          const type = Number(b.type)
          if (type === 1) expense += Number(b.amount) || 0
          else if (type === 2) income += Number(b.amount) || 0
        })
        this.dayBills = list
        this.dayIncome = income
        this.dayExpense = expense
      } catch (err) {
        handleError(err)
      }
    },
    // 加载今天（进入页面默认选中今天）
    async loadCurrentDay() {
      const today = formatDate(new Date(), 'YYYY-MM-DD')
      const currentText = this.monthText
      if (today.slice(0, 7) === currentText) {
        this.selectedDate = today
        await this.loadDayBills(today)
      }
    },
    // 是否今天
    isToday(dateStr) {
      return dateStr === formatDate(new Date(), 'YYYY-MM-DD')
    },
    // 分类名映射
    categoryName(id) {
      const c = this.categories.find((x) => x.id === id)
      return c ? c.name : '未分类'
    },
    // 分类图标映射
    categoryIcon(id) {
      const c = this.categories.find((x) => x.id === id)
      return iconClass(c && c.icon)
    },
    // 分类图标名（彩色 SVG symbol 的 font_class，如 'canyinmeishi'）
    categoryIconName(id) {
      const c = this.categories.find((x) => x.id === id)
      return (c && c.icon) || ''
    },
    // 钱包名映射
    walletNameOf(id) {
      const w = this.wallets.find((x) => x.id === id)
      return w ? w.name : ''
    },
    // 转账标题：转出钱包 → 转入钱包
    transferTitle(item) {
      const out = this.walletNameOf(item.walletId) || `#${item.walletId}`
      const inName = this.walletNameOf(item.fromWalletId) || `#${item.fromWalletId}`
      return `${out} → ${inName}`
    },
    // 账单时间展示（HH:mm）
    formatBillTime(t) {
      return formatDate(t, 'HH:mm')
    },
    // 格子金额小字：超大金额缩写为 万
    shortAmount(v) {
      const n = Number(v) || 0
      if (n <= 0) return ''
      if (n >= 10000) {
        const wan = n / 10000
        return (wan % 1 === 0 ? wan.toFixed(0) : wan.toFixed(1)) + '万'
      }
      return formatYuan(n)
    },
    // 跳转账本切换
    goSwitchLedger() {
      uni.navigateTo({ url: '/pages/ledger/list' })
    },
  },
}

function pad(n) {
  return n < 10 ? '0' + n : '' + n
}
</script>

<style scoped>
.calendar-page {
  min-height: 100vh;
  padding-bottom: 40rpx;
  background: var(--bg);
}

/* 账本栏 */
.ledger-bar {
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 24rpx;
  background: var(--surface);
}

.ledger-name {
  font-size: 32rpx;
  font-weight: bold;
  color: var(--text-primary);
}

.ledger-arrow {
  margin-left: 8rpx;
  font-size: 32rpx;
  color: var(--text-tertiary);
}

/* 月份切换 */
.month-nav {
  display: flex;
  align-items: center;
  justify-content: center;
  margin: 20rpx 20rpx 0;
  padding: 0 24rpx;
}

.month-btn {
  width: 64rpx;
  height: 64rpx;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 36rpx;
  color: var(--text-secondary);
  background: var(--surface);
  border-radius: 50%;
}

.month-label {
  flex: 1;
  text-align: center;
  font-size: 34rpx;
  font-weight: bold;
  color: var(--text-primary);
}

/* 卡片 */
.card {
  margin: 20rpx;
  padding: 28rpx;
  background: var(--surface);
  border-radius: 12rpx;
}

/* 汇总卡片 */
.summary-card {
  display: flex;
}

.summary-item {
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
}

.summary-label {
  font-size: 24rpx;
  color: var(--text-tertiary);
  margin-bottom: 8rpx;
}

.summary-value {
  font-size: 32rpx;
  font-weight: bold;
  color: var(--text-primary);
}

.summary-value.income {
  color: #07c160;
}

.summary-value.expense {
  color: #ff4d4f;
}

/* 日历网格 */
.calendar-card {
  padding: 24rpx 16rpx;
}

.week-row {
  display: flex;
  padding-bottom: 16rpx;
}

.week-cell {
  flex: 1;
  text-align: center;
  font-size: 24rpx;
  color: var(--text-tertiary);
}

.week-cell.weekend {
  color: #ff4d4f;
}

.grid {
  display: flex;
  flex-wrap: wrap;
}

.day-cell-wrap {
  width: 14.28%;
  padding: 4rpx;
  box-sizing: border-box;
}

.empty-cell {
  visibility: hidden;
}

.day-cell {
  display: flex;
  flex-direction: column;
  align-items: center;
  padding: 12rpx 0;
  border-radius: 8rpx;
}

.day-cell.selected {
  background: var(--color-primary-50);
}

.day-num {
  font-size: 28rpx;
  color: var(--text-primary);
}

.day-num.today {
  color: var(--color-primary-500);
  font-weight: bold;
}

.day-lunar {
  width: 100%;
  margin-top: 2rpx;
  font-size: 18rpx;
  color: var(--text-tertiary);
  text-align: center;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.day-amount {
  width: 100%;
  margin-top: 4rpx;
  font-size: 20rpx;
  text-align: center;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.day-amount.expense {
  color: #ff4d4f;
}

.day-amount.income {
  color: #07c160;
}

.day-amount.empty-dot {
  color: var(--text-secondary);
  font-size: 24rpx;
  margin-top: 2rpx;
}

/* 选中日明细 */
.day-detail-card {
  padding: 0;
  overflow: hidden;
}

.day-detail-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 20rpx 24rpx;
  background: #f7f7f7;
  font-size: 24rpx;
  color: var(--text-tertiary);
}

.day-detail-date {
  font-size: 28rpx;
  font-weight: bold;
  color: var(--text-primary);
}

.day-detail-sum {
  color: var(--text-secondary);
}

.no-data {
  padding: 60rpx 0;
  text-align: center;
  color: var(--text-tertiary);
  font-size: 28rpx;
}

.day-detail-list {
  padding: 0;
}

.day-bill-item {
  display: flex;
  align-items: center;
  padding: 24rpx;
  border-bottom: 1rpx solid var(--border);
}

.day-bill-item:last-child {
  border-bottom: none;
}

.bill-icon {
  display: flex;
  align-items: center;
  justify-content: center;
  margin-right: 20rpx;
  flex-shrink: 0;
  /* 圆底由 <category-icon> 内部渲染，外容器不再叠加背景 */
}

.bill-info {
  flex: 1;
  display: flex;
  flex-direction: column;
  overflow: hidden;
}

.bill-title {
  display: flex;
  align-items: center;
}

.bill-title text:first-child {
  font-size: 30rpx;
  color: var(--text-primary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.bill-wallet {
  margin-left: 12rpx;
  font-size: 22rpx;
  color: var(--text-tertiary);
  flex-shrink: 0;
}

.bill-time {
  margin-top: 4rpx;
  font-size: 22rpx;
  color: var(--text-tertiary);
}

.bill-amount {
  font-size: 32rpx;
  font-weight: bold;
  flex-shrink: 0;
}

.bill-amount.expense {
  color: #ff4d4f;
}

.bill-amount.income {
  color: #07c160;
}

.bill-amount.transfer {
  color: var(--color-primary-500);
}

/* 加载 / 空态 */
.loading,
.empty {
  padding: 100rpx 0;
  text-align: center;
  color: var(--text-tertiary);
  font-size: 28rpx;
}

.empty {
  display: flex;
  flex-direction: column;
  align-items: center;
  padding: 140rpx 40rpx;
}

.empty-title {
  font-size: 32rpx;
  color: var(--text-primary);
  margin-bottom: 12rpx;
}

.empty-tip {
  font-size: 26rpx;
  color: var(--text-tertiary);
  margin-bottom: 40rpx;
}

.empty-btn {
  padding: 20rpx 60rpx;
  background: var(--color-primary-500);
  color: var(--text-inverse);
  border-radius: 40rpx;
  font-size: 28rpx;
}
</style>