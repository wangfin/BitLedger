<template>
  <view class="calendar-page">
    <desktop-tab-nav active="calendar" />
    <!-- 顶部：查看范围。默认跟随当前账本；固定自选/ALL 走日历范围只读端点。 -->
    <desktop-ledger-picker
      ref="ledgerPicker"
      mode="scope"
      label="查看范围"
      :scope-enabled="true"
      @scope-change="onScopeChanged"
      @change="onLedgerChanged"
    />

    <!-- 当前范围仍需要当前账本时的空态 -->
    <view v-if="needsCurrentLedger" class="empty">
      <text class="empty-title">请选择账本</text>
      <text class="empty-tip">选择账本后查看日历收支</text>
      <view class="empty-btn bl-press-scale" @tap="goSwitchLedger" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">去选择账本</view>
    </view>

    <block v-else>
      <!-- 加载中 -->
      <view v-if="loading" class="loading">
        <text>加载中...</text>
      </view>

      <block v-else>
        <!-- 月份切换：左右逐月 + PC 直选年月 + 回到本月 -->
        <view class="month-nav">
          <view class="month-btn bl-press-fade" @tap="shiftMonth(-1)" role="button" tabindex="0" aria-label="上个月" @keydown.enter.prevent="shiftMonth(-1)" @keydown.space.prevent="shiftMonth(-1)" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">‹</view>
          <picker
            ref="monthPicker"
            class="month-picker"
            mode="date"
            fields="month"
            :value="monthValue"
            @change="onMonthPick"
          >
            <view
              class="month-label month-label-pc"
              role="button"
              tabindex="0"
              aria-label="选择年份和月份"
              @keydown.enter.prevent="openMonthPicker"
              @keydown.space.prevent="openMonthPicker"
            >{{ monthText }}</view>
          </picker>
          <text class="month-label month-label-mobile">{{ monthText }}</text>
          <view class="month-btn bl-press-fade" @tap="shiftMonth(1)" role="button" tabindex="0" aria-label="下个月" @keydown.enter.prevent="shiftMonth(1)" @keydown.space.prevent="shiftMonth(1)" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">›</view>
          <view
            class="month-current bl-press-fade"
            :class="{ 'is-current': isCurrentMonth }"
            role="button"
            tabindex="0"
            @tap="goCurrentMonth"
            @keydown.enter.prevent="goCurrentMonth"
            @keydown.space.prevent="goCurrentMonth"
            hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80"
          >回到本月</view>
        </view>

        <view v-if="scopeMismatch" class="card scope-notice">
          <text class="scope-notice-title">查看范围已变化</text>
          <text class="scope-notice-desc">月与当日实际账本集合不一致，未展示旧/部分数据。</text>
          <text class="scope-notice-action" role="button" tabindex="0" @tap="reloadAll" @keydown.enter.prevent="reloadAll" @keydown.space.prevent="reloadAll">重新加载</text>
        </view>
        <view v-else-if="scopeInvalid" class="card scope-notice">
          <text class="scope-notice-title">账本范围无效</text>
          <text class="scope-notice-desc">所选账本已停用、删除或不属于当前账号，请重新选择查看范围。</text>
        </view>
        <view v-else-if="scopeEmpty" class="card scope-notice">
          <text class="scope-notice-title">全部账本暂无可用账本</text>
          <text class="scope-notice-desc">当前账号没有启用账本，未展示正常账本零合计。</text>
        </view>

        <block v-else>
        <!-- 日历网格 -->
        <view class="card calendar-card">
          <view class="week-row">
            <text v-for="w in weekLabel" :key="w" class="week-cell" :class="{ 'weekend': w === '日' || w === '六' }">{{ w }}</text>
          </view>
          <view class="grid">
            <view v-for="(day, idx) in cells" :key="idx" class="day-cell-wrap" :class="{ 'empty-cell': !day }">
              <view
                v-if="day"
                class="day-cell bl-press-fade"
                :class="{
                  selected: selectedDate === day.dateStr,
                  'day-today': isToday(day.dateStr),
                  'day-weekend': day.holidayKind === 'weekend',
                  'day-holiday': day.holidayKind === 'holiday',
                  'day-makeup': day.holidayKind === 'makeup'
                }"
                :aria-label="dayAria(day)"
                :style="heatStyle(day)"
                @tap="selectDay(day)" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80"
              >
                <text v-if="day.holidayTag" class="day-tag" :class="'day-tag-' + day.holidayKind">{{ day.holidayTag }}</text>
                <text class="day-num" :class="{ 'today': isToday(day.dateStr) }">{{ day.day }}</text>
                <text class="day-lunar">{{ day.lunar }}</text>
                <text v-if="day.expense || day.income" class="day-amount expense money-out">{{ shortAmount(day.expense) }}</text>
                <text v-if="day.income" class="day-amount income money-in">{{ shortAmount(day.income) }}</text>
                <text v-if="!day.expense && !day.income" class="day-amount empty-dot">·</text>
              </view>
            </view>
          </view>
          <text class="holiday-note">节假日以国务院 2026 年安排为准；其他年份仅区分工作日/周末。</text>
        </view>

        <view class="calendar-side">
          <!-- 月汇总卡片 -->
          <view class="card summary-card">
            <text class="summary-caption">本月概览</text>
            <view v-if="calendarError" class="summary-error">
              <text class="summary-error-text">本月数据加载失败</text>
              <text
                class="summary-retry"
                role="button"
                tabindex="0"
                @tap="retryCalendar"
                @keydown.enter.prevent="retryCalendar"
                @keydown.space.prevent="retryCalendar"
              >重试</text>
            </view>
            <template v-else>
              <view v-if="!amountsAvailable" class="summary-unavailable">混合币种，暂不合计</view>
              <template v-else>
                <view class="summary-item">
                  <text class="summary-label">支出</text>
                  <text class="summary-value expense money-out">{{ calendarLoaded ? ('-¥' + formatYuan(summary.totalExpense)) : '—' }}</text>
                </view>
                <view class="summary-item">
                  <text class="summary-label">收入</text>
                  <text class="summary-value income money-in">{{ calendarLoaded ? ('+¥' + formatYuan(summary.totalIncome)) : '—' }}</text>
                </view>
                <view class="summary-item">
                  <text class="summary-label">结余</text>
                  <text class="summary-value" :class="[Number(summary.balance) < 0 ? 'money-out' : 'money-neutral', { negative: Number(summary.balance) < 0 }]">{{ calendarLoaded ? formatBalance(summary.balance) : '—' }}</text>
                </view>
              </template>
            </template>
          </view>

        <!-- 选中日明细 -->
        <view v-if="!loading && selectedDate" class="card day-detail-card">
          <view class="day-detail-header">
            <view class="day-detail-date-wrap">
              <text class="day-detail-caption">当日明细</text>
              <text class="day-detail-date">{{ selectedDate }}</text>
            </view>
            <text v-if="!dayError && dayAmountsAvailable" class="day-detail-sum"><text class="income money-in">收 +¥{{ formatYuan(dayIncome) }}</text> <text class="expense money-out">支 -¥{{ formatYuan(dayExpense) }}</text></text>
            <text v-else-if="!dayError" class="day-detail-sum unavailable">混合币种，暂不合计</text>
          </view>
          <view v-if="dayError" class="no-data">
            当日明细加载失败
            <text
              class="day-detail-retry"
              role="button"
              tabindex="0"
              @tap="retryDay"
              @keydown.enter.prevent="retryDay"
              @keydown.space.prevent="retryDay"
            >重试</text>
          </view>
          <view v-else-if="!dayLoaded" class="no-data">加载中...</view>
          <view v-else-if="dayBills.length === 0" class="no-data">当日无记账</view>
          <view v-else class="day-detail-list">
            <view v-for="item in dayBills" :key="item.id" class="day-bill-item">
              <view class="bill-icon">
                <category-icon :icon="categoryIconName(item)" :name="categoryName(item)" size="48rpx"/>
              </view>
              <view class="bill-info">
                <view class="bill-title">
                  <template v-if="Number(item.type) === 3">
                    <text>{{ transferTitle(item) }}</text>
                  </template>
                  <template v-else>
                    <text>{{ categoryName(item) }}</text>
                    <text class="bill-wallet">{{ walletNameOf(item) }}</text>
                  </template>
                </view>
                <text class="bill-time">{{ formatBillTime(item.billTime) }}</text>
                <text v-if="isScopeQuery && item.ledgerName" class="bill-ledger">{{ item.ledgerName }}</text>
              </view>
              <view class="bill-amount" :class="amountClass(item.type)">
                <text>{{ amountText(item) }}</text>
              </view>
            </view>
          </view>
          <view v-if="isScopeQuery && dayTotal > 0" class="day-pager">
            <view
              class="day-pager-btn"
              :class="{ disabled: dayPaging || dayPageNo <= 1 }"
              role="button"
              :tabindex="dayPaging || dayPageNo <= 1 ? -1 : 0"
              :aria-disabled="dayPaging || dayPageNo <= 1 ? 'true' : 'false'"
              @tap="prevDayPage"
              @keydown.enter.prevent="prevDayPage"
              @keydown.space.prevent="prevDayPage"
            >上一页</view>
            <text class="day-pager-info">第 {{ dayPageNo }} / {{ dayPageCount }} 页 · 共 {{ dayTotal }} 条</text>
            <view
              class="day-pager-btn"
              :class="{ disabled: dayPaging || dayPageNo >= dayPageCount }"
              role="button"
              :tabindex="dayPaging || dayPageNo >= dayPageCount ? -1 : 0"
              :aria-disabled="dayPaging || dayPageNo >= dayPageCount ? 'true' : 'false'"
              @tap="nextDayPage"
              @keydown.enter.prevent="nextDayPage"
              @keydown.space.prevent="nextDayPage"
            >下一页</view>
          </view>
        </view>
        </view>
        </block>
      </block>

    </block>
  </view>
</template>

<script>
import { useLedgerStore } from '@/store/ledger'
import { useLedgerScopeStore, SCOPE_CURRENT, SCOPE_ALL, SCOPE_IDS } from '@/store/ledgerScope'
import { useThemeStore } from '@/store/theme'
import { getSessionGeneration } from '@/utils/authToken'
import { handleError } from '@/utils/error'
import { formatYuan, formatDate } from '@/utils/format'
import { lunarText } from '@/utils/lunar'
import { getCalendarDayKind } from '@/utils/holidays'
import { getCalendarMonth, getCalendarMonthScope } from '@/api/stats'
import { getBillPage, getCalendarDayScope } from '@/api/bill'
import { getWalletList } from '@/api/wallet'
import { getCategoryPage } from '@/api/category'
import CategoryIcon from '@/components/CategoryIcon.vue'
import DesktopTabNav from '@/components/DesktopTabNav.vue'
import DesktopLedgerPicker from '@/components/DesktopLedgerPicker.vue'

const DAY_PAGE_SIZE = 50
const SCOPE_INVALID_CODE = 1002000005

// 热力色阶透明度（与首页旧热力图一致）：日号文字在浅/深底上仍可读
const HEAT_LEVEL_ALPHA = [0.10, 0.22, 0.34, 0.46]

// 主题 → 主色映射（与 theme.css --color-primary-500 保持一致）
function themePrimary(theme) {
  if (theme === 'D') return '#5E5CE6'
  if (theme === 'E') return '#F97316'
  if (theme === 'C') return '#8B6F47'
  if (theme === 'B') return '#171717'
  return '#2563EB' // A
}

function hexToRgb(hex) {
  return [1, 3, 5].map((start) => parseInt(hex.slice(start, start + 2), 16))
}

function sameIdSet(a, b) {
  const left = (a || []).map(String)
  const right = (b || []).map(String)
  if (left.length !== right.length) return false
  const set = new Set(left)
  if (set.size !== left.length) return false
  return right.every((id) => set.has(id))
}

// 旧单账本月汇总合同：三个汇总字段始终存在，合法无数据是明确的 0
function isValidCalendarMonth(res) {
  if (!res || typeof res !== 'object' || Array.isArray(res)) return false
  return ['totalExpense', 'totalIncome', 'balance'].every((key) => {
    const value = res[key]
    if (value === null || value === undefined || value === '') return false
    return Number.isFinite(Number(value))
  })
}

function isValidScopeMonth(res, month) {
  if (!res || typeof res !== 'object' || Array.isArray(res)) return false
  if (res.month !== month) return false
  if (!Array.isArray(res.ledgerIds) || !Array.isArray(res.ledgers) || !Array.isArray(res.days)) return false
  if (typeof res.amountsAvailable !== 'boolean') return false
  if (res.amountsAvailable) {
    return ['totalExpense', 'totalIncome', 'balance'].every((key) => {
      const value = res[key]
      return value !== null && value !== undefined && value !== '' && Number.isFinite(Number(value))
    })
  }
  return res.totalExpense === null && res.totalIncome === null && res.balance === null
}

function isValidScopeDay(res, date) {
  if (!res || typeof res !== 'object' || Array.isArray(res)) return false
  if (res.date !== date) return false
  if (!Array.isArray(res.ledgerIds) || !Array.isArray(res.ledgers) || !Array.isArray(res.list)) return false
  if (typeof res.amountsAvailable !== 'boolean') return false
  if (!Number.isFinite(Number(res.total))) return false
  if (!Number.isFinite(Number(res.pageNo)) || !Number.isFinite(Number(res.pageSize))) return false
  if (res.amountsAvailable) {
    return ['dayExpense', 'dayIncome'].every((key) => {
      const value = res[key]
      return value !== null && value !== undefined && value !== '' && Number.isFinite(Number(value))
    })
  }
  return res.dayExpense === null && res.dayIncome === null
}

function isScopeInvalidError(err) {
  return Number(err && err.code) === SCOPE_INVALID_CODE
}

export default {
  name: 'CalendarIndex',
  components: { CategoryIcon, DesktopTabNav, DesktopLedgerPicker },
  data() {
    const now = new Date()
    return {
      weekLabel: ['日', '一', '二', '三', '四', '五', '六'],
      year: now.getFullYear(),
      month: now.getMonth() + 1, // 1-12
      loading: false,
      calendarLoaded: false,
      calendarError: false,
      dayLoaded: false,
      dayError: false,
      // 查看范围快照（来自内存 scope store；不写 currentLedgerId）
      scopeMode: SCOPE_CURRENT,
      scopeIds: [],
      amountsAvailable: true,
      dayAmountsAvailable: true,
      scopeEmpty: false,
      scopeMismatch: false,
      scopeInvalid: false,
      isScopeQuery: false,
      summary: { totalExpense: 0, totalIncome: 0, balance: 0 },
      dayMap: {}, // date(yyyy-MM-dd) -> { expenseAmount, incomeAmount }
      cells: [], // 渲染格子，null 为占位
      selectedDate: null,
      dayBills: [],
      dayIncome: 0,
      dayExpense: 0,
      dayTotal: 0,
      dayPageNo: 1,
      dayPageSize: DAY_PAGE_SIZE,
      dayPaging: false,
      wallets: [],
      categories: [],
      // 页面局部请求序号：快速切月/日/范围时只接受最后一次响应，不改全局 store
      refreshSeq: 0,
      mapsSeq: 0,
      calendarSeq: 0,
      daySeq: 0,
      _dataScopeKey: '',
      monthScopeIds: [],
      dayScopeIds: [],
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
    monthValue() {
      return this.monthText
    },
    isCurrentMonth() {
      const now = new Date()
      return this.year === now.getFullYear() && this.month === now.getMonth() + 1
    },
    needsCurrentLedger() {
      return this.scopeMode === SCOPE_CURRENT && !this.currentLedgerId
    },
    dayPageCount() {
      return Math.max(1, Math.ceil(this.dayTotal / this.dayPageSize))
    },
    // 当月单日最高支出，用于热力色阶归一
    maxDayExpense() {
      return this.cells.reduce((max, day) => {
        const value = day ? Number(day.expense) : 0
        return Number.isFinite(value) && value > max ? value : max
      }, 0)
    },
  },
  created() {
    this.ledgerStore = useLedgerStore()
    this.themeStore = useThemeStore()
    this.scopeStore = useLedgerScopeStore()
    this.syncActiveScope()
    this.buildCells()
  },
  onShow() {
    this.loadData()
  },
  methods: {
    // 模板需要实例方法：普通 <script> 中导入的函数不会自动暴露给模板
    formatYuan,
    formatBalance(value) {
      const n = Number(value)
      if (!Number.isFinite(n)) return '¥0.00'
      return (n < 0 ? '-¥' : '¥') + formatYuan(Math.abs(n))
    },
    syncActiveScope() {
      this.scopeStore.ensureSession()
      this.scopeMode = this.scopeStore.mode
      this.scopeIds = this.scopeStore.fixedIds
    },
    activeRequest() {
      if (this.scopeMode === SCOPE_ALL) return { mode: SCOPE_ALL, ids: [] }
      if (this.scopeMode === SCOPE_IDS) return { mode: SCOPE_IDS, ids: this.scopeIds.map(String) }
      return {
        mode: SCOPE_CURRENT,
        ids: this.currentLedgerId === null || this.currentLedgerId === undefined
          ? []
          : [String(this.currentLedgerId)],
      }
    },
    scopeKey(request) {
      if (request.mode === SCOPE_ALL) return 'ALL'
      if (request.mode === SCOPE_IDS) {
        return 'SELECTED:' + request.ids.slice().sort().join(',')
      }
      return 'CURRENT:' + (request.ids[0] || '')
    },
    scopeRequestBody(request) {
      if (request.mode === SCOPE_ALL) return { scope: 'ALL' }
      if (request.mode === SCOPE_IDS) return { scope: 'SELECTED', ledgerIds: request.ids.map(String) }
      return null
    },
    onScopeChanged() {
      this.syncActiveScope()
      this.scopeMismatch = false
      this.scopeInvalid = false
      this.scopeEmpty = false
      this.reloadAll()
    },
    onLedgerChanged() {
      this.reloadAll()
    },
    async loadData() {
      this.syncActiveScope()
      if (this.needsCurrentLedger) {
        this.loading = true
        try {
          await this.ledgerStore.loadLedgerList()
        } catch (err) {
          handleError(err)
          this.loading = false
          return
        }
        this.syncActiveScope()
        if (this.needsCurrentLedger) {
          this.loading = false
          return
        }
      }
      await this.reloadAll()
    },
    resetScopeData() {
      this.calendarLoaded = false
      this.calendarError = false
      this.summary = { totalExpense: 0, totalIncome: 0, balance: 0 }
      this.amountsAvailable = true
      this.dayAmountsAvailable = true
      this.dayMap = {}
      this.monthScopeIds = []
      this.dayScopeIds = []
      this.scopeEmpty = false
      this.scopeMismatch = false
      this.scopeInvalid = false
      this.isScopeQuery = false
      this.dayBills = []
      this.dayIncome = 0
      this.dayExpense = 0
      this.dayTotal = 0
      this.dayPageNo = 1
      this.dayLoaded = false
      this.dayError = false
      this.dayPaging = false
      this.wallets = []
      this.categories = []
      this.buildCells()
    },
    async reloadAll() {
      const run = ++this.refreshSeq
      this.syncActiveScope()
      const request = this.activeRequest()
      const key = this.scopeKey(request)
      if (request.mode === SCOPE_CURRENT && !this.currentLedgerId) {
        this.loading = false
        return
      }
      if (this._dataScopeKey !== key) {
        this._dataScopeKey = key
        this.resetScopeData()
      }
      // 重试同一范围时先退出失效/不一致提示，由本次响应重新判定
      this.scopeMismatch = false
      this.scopeInvalid = false
      this.scopeEmpty = false
      this.loading = true
      try {
        if (request.mode === SCOPE_CURRENT) {
          const mapsSeq = ++this.mapsSeq
          const mapsOk = await this.loadMaps(mapsSeq, this.currentLedgerId)
          if (!mapsOk || run !== this.refreshSeq) return
        }
        const calSeq = ++this.calendarSeq
        const daySeq = ++this.daySeq
        const jobs = [this.loadCalendar(calSeq, request)]
        if (this.selectedDate) jobs.push(this.loadDayBills(this.selectedDate, daySeq, request, 1))
        else jobs.push(this.loadCurrentDay(daySeq, request))
        await Promise.all(jobs)
        if (run === this.refreshSeq) this.checkScopeConsistency()
      } catch (err) {
        if (run === this.refreshSeq) handleError(err)
      } finally {
        if (run === this.refreshSeq) this.loading = false
      }
    },
    // 仅当前账本旧单本查询需要钱包/分类映射；范围查询使用回包名称，不发跨本全量请求
    async loadMaps(seq, ledgerId) {
      const run = seq === undefined ? ++this.mapsSeq : seq
      const targetLedgerId = ledgerId === undefined ? this.currentLedgerId : ledgerId
      const [wallets, presetCats, ownCats] = await Promise.all([
        getWalletList(targetLedgerId),
        getCategoryPage({ pageNo: 1, pageSize: -1, ledgerId: 0 }),
        getCategoryPage({ pageNo: 1, pageSize: -1, ledgerId: targetLedgerId }),
      ])
      if (run !== this.mapsSeq || String(this.currentLedgerId) !== String(targetLedgerId)) return false
      this.wallets = wallets || []
      const catMap = new Map()
      ;(presetCats ? presetCats.list : []).forEach((c) => catMap.set(c.id, c))
      ;(ownCats ? ownCats.list : []).forEach((c) => catMap.set(c.id, c))
      this.categories = Array.from(catMap.values())
      return true
    },
    async loadCalendar(seq, request) {
      const run = seq === undefined ? ++this.calendarSeq : seq
      const month = this.monthText
      const key = this.scopeKey(request)
      const gen = getSessionGeneration()
      this.calendarLoaded = false
      this.calendarError = false
      try {
        let res
        let scopeIds
        let scopeQuery = request.mode !== SCOPE_CURRENT
        if (!scopeQuery) {
          res = await getCalendarMonth({ ledgerId: this.currentLedgerId, month })
          scopeIds = this.currentLedgerId === null || this.currentLedgerId === undefined
            ? []
            : [String(this.currentLedgerId)]
        } else {
          const body = this.scopeRequestBody(request)
          body.month = month
          res = await getCalendarMonthScope(body)
        }
        if (run !== this.calendarSeq
            || key !== this.scopeKey(this.activeRequest())
            || this.monthText !== month
            || gen !== getSessionGeneration()) return
        if (scopeQuery) {
          if (!isValidScopeMonth(res, month)) throw new Error('本月范围汇总数据无效')
          scopeIds = (res.ledgerIds || []).map(String)
          if (request.mode === SCOPE_IDS && !sameIdSet(scopeIds, request.ids)) {
            this.markScopeMismatch()
            return
          }
          this.monthScopeIds = scopeIds
          this.isScopeQuery = true
          if (request.mode === SCOPE_ALL && scopeIds.length === 0) {
            this.scopeEmpty = true
            this.calendarLoaded = false
            this.amountsAvailable = true
            this.summary = { totalExpense: 0, totalIncome: 0, balance: 0 }
            this.dayMap = {}
            this.buildCells()
            return
          }
          this.amountsAvailable = res.amountsAvailable !== false
          if (this.amountsAvailable) {
            this.summary = {
              totalExpense: res.totalExpense,
              totalIncome: res.totalIncome,
              balance: res.balance,
            }
          } else {
            this.summary = { totalExpense: null, totalIncome: null, balance: null }
          }
          this.dayMap = {}
          ;(res.days || []).forEach((d) => {
            this.dayMap[d.date] = d
          })
          this.scopeEmpty = false
        } else {
          if (!isValidCalendarMonth(res)) throw new Error('本月汇总数据无效')
          this.amountsAvailable = true
          this.summary = res
          this.monthScopeIds = scopeIds
          this.isScopeQuery = false
          this.dayMap = {}
          ;(res.days || []).forEach((d) => {
            this.dayMap[d.date] = d
          })
        }
        this.buildCells()
        this.calendarLoaded = true
        this.checkScopeConsistency()
      } catch (err) {
        if (run !== this.calendarSeq
            || key !== this.scopeKey(this.activeRequest())
            || this.monthText !== month
            || gen !== getSessionGeneration()) return
        if (isScopeInvalidError(err)) {
          this.markScopeInvalid()
          return
        }
        this.calendarLoaded = false
        this.calendarError = true
        this.dayMap = {}
        this.buildCells()
        handleError(err)
      }
    },
    retryCalendar() {
      this.loadCalendar(++this.calendarSeq, this.activeRequest())
    },
    buildCells() {
      const daysInMonth = new Date(this.year, this.month, 0).getDate()
      const firstDow = new Date(this.year, this.month - 1, 1).getDay()
      const cells = []
      for (let i = 0; i < firstDow; i++) cells.push(null)
      for (let d = 1; d <= daysInMonth; d++) {
        const dateStr = `${pad(this.year)}-${pad(this.month)}-${pad(d)}`
        const dayInfo = this.dayMap[dateStr] || {}
        const holiday = getCalendarDayKind(dateStr)
        const rawExpense = dayInfo.expenseAmount
        const rawIncome = dayInfo.incomeAmount
        cells.push({
          day: d,
          dateStr,
          lunar: lunarText(new Date(this.year, this.month - 1, d)),
          expense: rawExpense === null || rawExpense === undefined ? null : Number(rawExpense),
          income: rawIncome === null || rawIncome === undefined ? null : Number(rawIncome),
          holidayKind: holiday.kind,
          holidayTag: holiday.tag,
          holidayCovered: holiday.covered,
        })
      }
      this.cells = cells
    },
    applyMonth(y, m) {
      const nextYear = Number(y)
      const nextMonth = Number(m)
      if (!nextYear || !nextMonth || nextMonth < 1 || nextMonth > 12) return
      if (nextYear === this.year && nextMonth === this.month) return
      this.year = nextYear
      this.month = nextMonth
      this.selectedDate = null
      this.dayBills = []
      this.dayIncome = 0
      this.dayExpense = 0
      this.dayTotal = 0
      this.dayPageNo = 1
      this.dayLoaded = false
      this.dayError = false
      this.dayPaging = false
      this.dayScopeIds = []
      this.scopeMismatch = false
      this.scopeInvalid = false
      this.scopeEmpty = false
      ++this.daySeq // 作废上一月/上一日仍在途的明细
      this.loadCalendar(++this.calendarSeq, this.activeRequest())
    },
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
      this.applyMonth(y, m)
    },
    onMonthPick(e) {
      const raw = e && e.detail && e.detail.value
      if (!raw) return
      const parts = String(raw).split('-')
      this.applyMonth(parts[0], parts[1])
    },
    openMonthPicker(e) {
      // #ifdef H5
      const target = e && e.currentTarget
      if (target && typeof target.closest === 'function') {
        const host = target.closest('uni-picker')
        if (host && typeof host.click === 'function') {
          host.click()
          return
        }
      }
      const picker = this.$refs.monthPicker
      const root = picker && (picker.$el || picker)
      if (root && typeof root.click === 'function') root.click()
      // #endif
    },
    goCurrentMonth() {
      const now = new Date()
      const y = now.getFullYear()
      const m = now.getMonth() + 1
      if (y === this.year && m === this.month) {
        this.selectDay({ dateStr: formatDate(now, 'YYYY-MM-DD') })
        return
      }
      this.applyMonth(y, m)
      this.loadCurrentDay(++this.daySeq, this.activeRequest())
    },
    selectDay(day) {
      this.selectedDate = day.dateStr
      this.dayBills = []
      this.dayIncome = 0
      this.dayExpense = 0
      this.dayTotal = 0
      this.dayPageNo = 1
      this.dayScopeIds = []
      this.dayLoaded = false
      this.dayError = false
      this.dayPaging = false
      this.loadDayBills(day.dateStr, ++this.daySeq, this.activeRequest(), 1)
    },
    async loadDayBills(dateStr, seq, request, pageNo = 1) {
      const run = seq === undefined ? ++this.daySeq : seq
      const key = this.scopeKey(request)
      const gen = getSessionGeneration()
      const page = pageNo || 1
      if (page === 1) {
        this.dayLoaded = false
        this.dayError = false
      } else {
        this.dayPaging = true
      }
      try {
        let res
        let scopeIds
        let scopeQuery = request.mode !== SCOPE_CURRENT
        if (!scopeQuery) {
          const start = `${dateStr} 00:00:00`
          const next = new Date(`${dateStr} 00:00:00`)
          next.setDate(next.getDate() + 1)
          const end = formatDate(next, 'YYYY-MM-DD') + ' 00:00:00'
          res = await getBillPage({
            pageNo: 1,
            pageSize: -1,
            ledgerId: this.currentLedgerId,
            billTimeStart: start,
            billTimeEnd: end,
          })
          scopeIds = this.currentLedgerId === null || this.currentLedgerId === undefined
            ? []
            : [String(this.currentLedgerId)]
        } else {
          const body = this.scopeRequestBody(request)
          body.date = dateStr
          body.pageNo = page
          body.pageSize = DAY_PAGE_SIZE
          res = await getCalendarDayScope(body)
        }
        if (run !== this.daySeq
            || key !== this.scopeKey(this.activeRequest())
            || this.selectedDate !== dateStr
            || gen !== getSessionGeneration()) return
        if (scopeQuery) {
          if (!isValidScopeDay(res, dateStr)) throw new Error('当日范围明细数据无效')
          scopeIds = (res.ledgerIds || []).map(String)
          if (request.mode === SCOPE_IDS && !sameIdSet(scopeIds, request.ids)) {
            this.markScopeMismatch()
            return
          }
          if (page > 1 && !sameIdSet(scopeIds, this.dayScopeIds)) {
            this.markScopeMismatch()
            return
          }
          this.dayScopeIds = scopeIds
          this.dayAmountsAvailable = res.amountsAvailable !== false
          this.dayBills = res.list || []
          this.dayTotal = Number(res.total) || 0
          this.dayPageNo = Number(res.pageNo) || page
          this.dayPageSize = Number(res.pageSize) || DAY_PAGE_SIZE
          this.dayIncome = this.dayAmountsAvailable ? Number(res.dayIncome) : null
          this.dayExpense = this.dayAmountsAvailable ? Number(res.dayExpense) : null
          this.isScopeQuery = true
        } else {
          const list = (res && res.list) || []
          let income = 0
          let expense = 0
          list.forEach((b) => {
            if (Number(b.excludeFromStat) === 1) return
            const type = Number(b.type)
            if (type === 1) expense += Number(b.amount) || 0
            else if (type === 2) income += Number(b.amount) || 0
          })
          this.dayBills = list
          this.dayIncome = income
          this.dayExpense = expense
          this.dayTotal = list.length
          this.dayPageNo = 1
          this.dayPageSize = Math.max(1, list.length)
          this.dayAmountsAvailable = true
          this.dayScopeIds = scopeIds
          this.isScopeQuery = false
        }
        this.dayLoaded = true
        this.checkScopeConsistency()
      } catch (err) {
        if (run !== this.daySeq
            || key !== this.scopeKey(this.activeRequest())
            || this.selectedDate !== dateStr
            || gen !== getSessionGeneration()) return
        if (isScopeInvalidError(err)) {
          this.markScopeInvalid()
          return
        }
        if (page > 1) {
          // 分页失败保留原页，不把当前页显示成整日空数据
          this.dayPaging = false
          handleError(err)
          return
        }
        this.dayBills = []
        this.dayIncome = 0
        this.dayExpense = 0
        this.dayTotal = 0
        this.dayLoaded = false
        this.dayError = true
        handleError(err)
      } finally {
        if (run === this.daySeq) this.dayPaging = false
      }
    },
    prevDayPage() {
      if (this.dayPaging || this.dayPageNo <= 1) return
      this.loadDayBills(this.selectedDate, ++this.daySeq, this.activeRequest(), this.dayPageNo - 1)
    },
    nextDayPage() {
      if (this.dayPaging || this.dayPageNo >= this.dayPageCount) return
      this.loadDayBills(this.selectedDate, ++this.daySeq, this.activeRequest(), this.dayPageNo + 1)
    },
    retryDay() {
      if (this.selectedDate) {
        this.loadDayBills(this.selectedDate, ++this.daySeq, this.activeRequest(), Math.max(1, this.dayPageNo))
      }
    },
    async loadCurrentDay(seq, request) {
      const today = formatDate(new Date(), 'YYYY-MM-DD')
      const currentText = this.monthText
      if (today.slice(0, 7) !== currentText) return
      if (request.mode === SCOPE_CURRENT && !this.currentLedgerId) return
      this.selectedDate = today
      this.dayBills = []
      this.dayIncome = 0
      this.dayExpense = 0
      this.dayTotal = 0
      this.dayPageNo = 1
      this.dayScopeIds = []
      this.dayLoaded = false
      this.dayError = false
      await this.loadDayBills(today, seq, request, 1)
    },
    checkScopeConsistency() {
      if (!this.isScopeQuery || this.scopeMismatch || this.scopeInvalid || this.scopeEmpty) return
      if (!this.calendarLoaded || !this.dayLoaded) return
      if (!this.monthScopeIds.length || !this.dayScopeIds.length) return
      if (!sameIdSet(this.monthScopeIds, this.dayScopeIds)) this.markScopeMismatch()
    },
    markScopeMismatch() {
      this.scopeMismatch = true
      this.calendarLoaded = false
      this.calendarError = false
      this.dayLoaded = false
      this.dayError = false
      this.amountsAvailable = true
      this.dayAmountsAvailable = true
      this.summary = { totalExpense: null, totalIncome: null, balance: null }
      this.dayMap = {}
      this.buildCells()
      this.dayBills = []
      this.dayIncome = 0
      this.dayExpense = 0
      this.dayTotal = 0
      this.dayPageNo = 1
      this.dayPaging = false
      this.monthScopeIds = []
      this.dayScopeIds = []
    },
    markScopeInvalid() {
      this.scopeInvalid = true
      this.calendarLoaded = false
      this.calendarError = false
      this.dayLoaded = false
      this.dayError = false
      this.amountsAvailable = true
      this.dayAmountsAvailable = true
      this.summary = { totalExpense: null, totalIncome: null, balance: null }
      this.dayMap = {}
      this.buildCells()
      this.dayBills = []
      this.dayIncome = 0
      this.dayExpense = 0
      this.dayTotal = 0
      this.dayPageNo = 1
      this.dayPaging = false
      this.monthScopeIds = []
      this.dayScopeIds = []
      uni.showToast({ title: '账本范围无效，请重新选择查看范围', icon: 'none' })
    },
    isToday(dateStr) {
      return dateStr === formatDate(new Date(), 'YYYY-MM-DD')
    },
    // 日格子热力底色：按当日支出/当月最高支出映射 4 档；空日、零支出、选中日保持原底。
    // 用 background-image 叠加在既有 background-color 之上，不覆盖选中/节假日样式，也不改布局。
    heatStyle(day) {
      if (!day || this.selectedDate === day.dateStr) return null
      const value = Number(day.expense) || 0
      if (!this.maxDayExpense || value <= 0) return null
      const ratio = value / this.maxDayExpense
      const level = ratio >= 0.75 ? 4 : ratio >= 0.5 ? 3 : ratio >= 0.25 ? 2 : 1
      const [r, g, b] = hexToRgb(themePrimary(this.themeStore ? this.themeStore.theme : 'A'))
      const alpha = HEAT_LEVEL_ALPHA[level - 1]
      return { backgroundImage: `linear-gradient(rgba(${r}, ${g}, ${b}, ${alpha}), rgba(${r}, ${g}, ${b}, ${alpha}))` }
    },
    dayAria(day) {
      const parts = [day.dateStr]
      if (day.holidayKind === 'holiday') parts.push('休假')
      else if (day.holidayKind === 'makeup') parts.push('补班')
      else if (day.holidayKind === 'weekend') parts.push('周末')
      if (this.isToday(day.dateStr)) parts.push('今天')
      if (this.selectedDate === day.dateStr) parts.push('已选中')
      return parts.join(' ')
    },
    categoryName(item) {
      if (item && item.categoryName) return item.categoryName
      const id = item && item.categoryId
      const c = this.categories.find((x) => String(x.id) === String(id))
      return c ? c.name : '未分类'
    },
    categoryIconName(item) {
      if (item && item.categoryIcon) return item.categoryIcon
      const id = item && item.categoryId
      const c = this.categories.find((x) => String(x.id) === String(id))
      return (c && c.icon) || ''
    },
    walletNameOf(item) {
      if (item && item.walletName) return item.walletName
      const id = item && item.walletId
      const w = this.wallets.find((x) => String(x.id) === String(id))
      return w ? w.name : ''
    },
    transferTitle(item) {
      const out = (item && item.walletName) || this.walletNameOf(item) || `#${item && item.walletId}`
      const inName = (item && item.fromWalletName) || this.walletNameOf({ walletId: item && item.fromWalletId }) || `#${item && item.fromWalletId}`
      return `${out} → ${inName}`
    },
    formatBillTime(t) {
      return formatDate(t, 'HH:mm')
    },
    currencyOf(item) {
      if (!this.isScopeQuery) return 'CNY'
      const type = Number(item && item.type)
      if (type === 3) {
        const out = item.walletCurrency ? String(item.walletCurrency) : ''
        const from = item.fromWalletCurrency ? String(item.fromWalletCurrency) : ''
        if (!out || !from) return null
        return out === from ? out : 'MIXED'
      }
      return item && item.walletCurrency ? String(item.walletCurrency) : null
    },
    moneyText(amount, currency) {
      const value = formatYuan(amount)
      if (currency === 'CNY') return '¥' + value
      if (!currency || currency === 'MIXED') return '币种未确认 ' + value
      return currency + ' ' + value
    },
    amountClass(type) {
      const t = Number(type)
      if (t === 1) return 'expense money-out'
      if (t === 2) return 'income money-in'
      if (t === 7) return 'refund money-in'
      return 'transfer money-neutral'
    },
    amountText(item) {
      const type = Number(item && item.type)
      const currency = this.currencyOf(item)
      const money = this.moneyText(item && item.amount, currency)
      if (type === 1) return '-' + money
      if (type === 2) return '+' + money
      if (type === 7) return '+退款 ' + money
      return money
    },
    shortAmount(v) {
      if (v === null || v === undefined) return ''
      const n = Number(v)
      if (!Number.isFinite(n) || n <= 0) return ''
      if (n >= 10000) {
        const wan = n / 10000
        return (wan % 1 === 0 ? wan.toFixed(0) : wan.toFixed(1)) + '万'
      }
      return formatYuan(n)
    },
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

/* 移动/安装态保留纯文本月份；PC 直选年月由下方媒体查询启用 */
.month-picker,
.month-label-pc {
  display: none;
}

.month-current {
  display: none;
}

.summary-caption,
.day-detail-caption {
  display: none;
}

.summary-error {
  flex: 1;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 12rpx;
  color: var(--text-tertiary);
}

.summary-error-text {
  font-size: 24rpx;
}

.summary-retry,
.day-detail-retry {
  color: var(--color-primary-500);
  text-decoration: underline;
  padding: 4rpx 8rpx;
}

.summary-unavailable {
  width: 100%;
  padding: 10rpx 0;
  text-align: center;
  font-size: 26rpx;
  color: var(--color-warning-700);
}

/* 查看范围状态卡：失效/集合变化/ALL 零账本时替代正常合计 */
.scope-notice {
  margin: 20rpx;
  display: flex;
  flex-direction: column;
  gap: 8rpx;
}

.scope-notice-title {
  font-size: 30rpx;
  font-weight: 600;
  color: var(--text-primary);
}

.scope-notice-desc {
  font-size: 24rpx;
  line-height: 1.6;
  color: var(--text-tertiary);
}

.scope-notice-action {
  align-self: flex-start;
  font-size: 26rpx;
  color: var(--color-primary-600);
  text-decoration: underline;
  padding: 4rpx 0;
}

/* 日明细分页：只影响右侧明细卡高度，不把左日历拉长 */
.day-pager {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12rpx;
  padding: 16rpx 18rpx;
  border-top: 1rpx solid var(--border);
}

.day-pager-btn {
  padding: 8rpx 16rpx;
  border-radius: 8rpx;
  font-size: 24rpx;
  color: var(--color-primary-600);
  background: var(--color-primary-50);
}

.day-pager-btn.disabled {
  opacity: 0.45;
  pointer-events: none;
}

.day-pager-info {
  font-size: 22rpx;
  color: var(--text-tertiary);
}

.bill-ledger {
  margin-top: 2rpx;
  font-size: 20rpx;
  color: var(--text-tertiary);
}

/* #ifdef H5 */
/* H5 窄屏沿用旧视觉顺序：月汇总 → 日历 → 当日明细；右列容器透明。 */
@media (max-width: 1099.98px) {
  .calendar-page {
    display: flex;
    flex-direction: column;
  }
  .calendar-page > .dlp-root { order: 0; }
  .calendar-page > .month-nav { order: 1; }
  .calendar-page > .scope-notice { order: 2; }
  .calendar-page > .calendar-side { display: contents; }
  .calendar-page > .calendar-side > .summary-card { order: 2; }
  .calendar-page > .calendar-card { order: 3; }
  .calendar-page > .calendar-side > .day-detail-card { order: 4; }
}
/* #endif */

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
  display: flex;
  align-items: stretch;
}

.empty-cell {
  visibility: hidden;
}

.day-cell {
  position: relative;
  display: flex;
  flex-direction: column;
  align-items: center;
  width: 100%;
  min-width: 0;
  flex: 1 1 auto;
  box-sizing: border-box;
  padding: 12rpx 0;
  border-radius: 8rpx;
}

.day-cell.selected {
  background: var(--color-primary-50);
}

/* 移动/安装态保持原样：节假日只作为无障碍描述，不改变布局与配色 */
.day-tag,
.holiday-note {
  display: none;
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

/* #ifdef H5 */
/* 宽屏普通浏览器：左日历自然高度、右侧月概览/日明细独立；不改取数与选中口径。 */
@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  html:not(.bl-ios-standalone) .calendar-page {
    display: grid;
    grid-template-columns: minmax(250px, 330px) minmax(0, 1fr) 300px;
    grid-template-areas:
      "ledger month month"
      "cal cal side";
    column-gap: 20px;
    align-content: start;
    align-items: start;
    box-sizing: border-box;
    /* 保留 App 宽屏侧栏偏移，再补窄桌面内边距；不要用 padding 简写覆盖 padding-left */
    padding-top: 0;
    padding-right: 24px;
    padding-bottom: 40px;
    padding-left: calc(var(--bl-desktop-nav-width, 216px) + 24px);
  }
  html:not(.bl-ios-standalone) .calendar-page > .scope-notice {
    grid-column: 1 / -1;
    justify-self: start;
    width: 100%;
    max-width: 760px;
    margin: 14px 0 0;
  }
  html:not(.bl-ios-standalone) .calendar-side {
    grid-area: side;
    display: flex;
    flex-direction: column;
    gap: 14px;
    align-self: start;
    margin-top: 14px;
  }
  html:not(.bl-ios-standalone) .calendar-page > .dlp-root {
    grid-area: ledger;
    justify-self: start;
    align-self: center;
    z-index: 30;
    width: max-content;
    max-width: 100%;
  }
  html:not(.bl-ios-standalone) .calendar-page > .dlp-root :deep(.dlp-menu) {
    width: 330px;
    max-width: min(330px, calc(100vw - 260px));
  }
  html:not(.bl-ios-standalone) .calendar-page > .month-nav {
    grid-area: month;
    justify-content: center;
    gap: 4px;
    min-width: 0;
    margin: 0;
    padding: 0 8px;
  }
  html:not(.bl-ios-standalone) .month-btn {
    width: 34px;
    height: 34px;
    font-size: 18px;
    background: var(--surface);
    border: 1px solid var(--border);
    border-radius: 10px;
    cursor: pointer;
  }
  html:not(.bl-ios-standalone) .month-btn:focus-visible {
    outline: 2px solid var(--color-primary-500);
    outline-offset: 1px;
  }
  html:not(.bl-ios-standalone) .month-picker {
    display: block;
    flex: 0 0 auto;
  }
  html:not(.bl-ios-standalone) .month-label-pc {
    display: block;
    min-width: 104px;
    padding: 4px 10px;
    border-radius: 8px;
    font-size: var(--pc-font-emphasis);
    line-height: 34px;
    text-align: center;
    font-weight: 600;
    font-variant-numeric: tabular-nums;
    color: var(--text-primary);
    cursor: pointer;
  }
  html:not(.bl-ios-standalone) .month-label-mobile {
    display: none;
  }
  html:not(.bl-ios-standalone) .month-current {
    display: block;
    margin-left: auto;
    padding: 8px 6px;
    border-radius: 8px;
    font-size: 13px;
    color: var(--color-primary-600);
    cursor: pointer;
  }
  html:not(.bl-ios-standalone) .month-current.is-current {
    color: var(--text-tertiary);
  }
  html:not(.bl-ios-standalone) .calendar-page > .calendar-card {
    grid-area: cal;
    align-self: start;
    margin: 14px 0 0;
    padding: 16px;
  }
  html:not(.bl-ios-standalone) .calendar-side > .summary-card {
    align-self: start;
    display: grid;
    grid-template-columns: minmax(0, 1fr);
    gap: 8px;
    margin: 0;
    padding: 16px 18px;
  }
  html:not(.bl-ios-standalone) .summary-caption {
    display: block;
    grid-column: 1 / -1;
    margin-bottom: 2px;
    font-size: 12px;
    letter-spacing: 0.02em;
    color: var(--text-tertiary);
  }
  html:not(.bl-ios-standalone) .summary-item {
    flex-direction: row;
    align-items: baseline;
    justify-content: space-between;
    gap: 12px;
    min-width: 0;
  }
  html:not(.bl-ios-standalone) .summary-label {
    margin-bottom: 0;
    font-size: 13px;
  }
  html:not(.bl-ios-standalone) .summary-value {
    font-size: var(--pc-font-metric);
    line-height: 1.2;
    white-space: nowrap;
    font-variant-numeric: tabular-nums;
    letter-spacing: -0.01em;
  }
  html:not(.bl-ios-standalone) .summary-unavailable {
    grid-column: 1 / -1;
    padding: 4px 0;
    font-size: 13px;
  }
  html:not(.bl-ios-standalone) .day-pager {
    padding: 10px 14px;
    gap: 8px;
  }
  html:not(.bl-ios-standalone) .day-pager-btn {
    padding: 4px 10px;
    font-size: 12px;
  }
  html:not(.bl-ios-standalone) .day-pager-info {
    font-size: var(--pc-font-caption);
  }
  html:not(.bl-ios-standalone) .bill-ledger {
    font-size: var(--pc-font-caption);
  }
  html:not(.bl-ios-standalone) .summary-error {
    grid-column: 1 / -1;
    justify-content: flex-start;
    gap: 10px;
    font-size: 13px;
  }
  html:not(.bl-ios-standalone) .summary-error-text {
    font-size: 13px;
  }
  html:not(.bl-ios-standalone) .summary-retry,
  html:not(.bl-ios-standalone) .day-detail-retry {
    font-size: 13px;
    cursor: pointer;
  }
  html:not(.bl-ios-standalone) .calendar-side > .day-detail-card {
    align-self: start;
    margin: 0;
  }
  html:not(.bl-ios-standalone) .scope-notice {
    margin: 14px 0 0;
  }
  html:not(.bl-ios-standalone) .week-row {
    padding-bottom: 8px;
  }
  html:not(.bl-ios-standalone) .week-cell {
    font-size: 12px;
  }
  html:not(.bl-ios-standalone) .day-cell-wrap {
    padding: 3px;
  }
  html:not(.bl-ios-standalone) .day-cell {
    min-height: 66px;
    padding: 7px 4px;
    justify-content: flex-start;
    background: var(--surface);
  }
  /* 优先级：补班/休假 > 周末 > 工作日；选中只加描边，不覆盖底色 */
  html:not(.bl-ios-standalone) .day-cell.day-weekend {
    background: var(--color-secondary-100);
    box-shadow: inset 0 0 0 1px var(--border);
  }
  html:not(.bl-ios-standalone) .day-cell.day-holiday {
    background: var(--color-danger-100);
  }
  html:not(.bl-ios-standalone) .day-cell.day-makeup {
    background: var(--color-warning-100);
  }
  html:not(.bl-ios-standalone) .day-cell.day-weekend.selected {
    background: var(--color-secondary-100);
  }
  html:not(.bl-ios-standalone) .day-cell.day-holiday.selected {
    background: var(--color-danger-100);
  }
  html:not(.bl-ios-standalone) .day-cell.day-makeup.selected {
    background: var(--color-warning-100);
  }
  html:not(.bl-ios-standalone) .day-cell:not(.selected):hover {
    /* 悬停只加描边，不覆盖休/班/周末底色 */
    box-shadow: inset 0 0 0 2px var(--color-primary-200);
  }
  html:not(.bl-ios-standalone) .day-cell.selected {
    box-shadow: inset 0 0 0 2px var(--color-primary-500);
  }
  html:not(.bl-ios-standalone) .day-tag {
    display: block;
    position: absolute;
    top: 3px;
    right: 5px;
    /* 密集日历格子内角标：11px 例外，保证不溢出格子 */
    font-size: 11px;
    font-weight: 700;
    line-height: 1.2;
  }
  html:not(.bl-ios-standalone) .day-tag-holiday {
    color: var(--color-danger-600);
  }
  html:not(.bl-ios-standalone) .day-tag-makeup {
    color: var(--color-warning-700);
  }
  html:not(.bl-ios-standalone) .day-num {
    font-size: 16px;
    line-height: 1.2;
  }
  html:not(.bl-ios-standalone) .day-num.today {
    color: var(--color-primary-600);
    box-shadow: inset 0 -2px 0 var(--color-primary-500);
  }
  html:not(.bl-ios-standalone) .holiday-note {
    display: block;
    margin-top: 10px;
    padding-top: 8px;
    border-top: 1px solid var(--border);
    font-size: var(--pc-font-caption);
    line-height: 1.5;
    color: var(--text-tertiary);
  }
  html:not(.bl-ios-standalone) .day-lunar {
    /* 密集日历格子内农历：保留 11px 例外，避免挤压日期数字与金额 */
    margin-top: 1px;
    font-size: 11px;
  }
  html:not(.bl-ios-standalone) .day-amount {
    margin-top: 3px;
    font-size: var(--pc-font-secondary);
    font-variant-numeric: tabular-nums;
  }
  html:not(.bl-ios-standalone) .day-amount.empty-dot {
    font-size: 14px;
  }
  html:not(.bl-ios-standalone) .day-detail-header {
    align-items: flex-start;
    gap: 8px;
    padding: 14px 18px;
    background: var(--color-neutral-50);
    border-bottom: 1px solid var(--border);
  }
  html:not(.bl-ios-standalone) .day-detail-date-wrap {
    display: flex;
    flex-direction: column;
    gap: 2px;
  }
  html:not(.bl-ios-standalone) .day-detail-caption {
    display: block;
    font-size: 12px;
    color: var(--text-tertiary);
  }
  html:not(.bl-ios-standalone) .day-detail-date {
    font-size: 16px;
    line-height: 1.3;
  }
  html:not(.bl-ios-standalone) .day-detail-sum {
    font-size: 13px;
    white-space: nowrap;
    font-variant-numeric: tabular-nums;
  }
  html:not(.bl-ios-standalone) .day-detail-list {
    max-height: calc(100vh - 320px);
    overflow-y: auto;
  }
  html:not(.bl-ios-standalone) .day-bill-item {
    gap: 12px;
    padding: 14px 18px;
  }
  html:not(.bl-ios-standalone) .bill-icon {
    margin-right: 0;
  }
  html:not(.bl-ios-standalone) .bill-info,
  html:not(.bl-ios-standalone) .bill-title {
    min-width: 0;
    overflow: hidden;
  }
  html:not(.bl-ios-standalone) .bill-title text:first-child {
    flex: 0 1 auto;
    min-width: 0;
    font-size: var(--pc-font-body);
  }
  html:not(.bl-ios-standalone) .bill-wallet {
    max-width: 42%;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
    font-size: 12px;
  }
  html:not(.bl-ios-standalone) .bill-time {
    margin-top: 2px;
    font-size: 12px;
  }
  html:not(.bl-ios-standalone) .bill-amount {
    margin-left: 10px;
    font-size: var(--pc-font-emphasis);
    white-space: nowrap;
    font-variant-numeric: tabular-nums;
  }
  html:not(.bl-ios-standalone) .no-data {
    padding: 32px 16px;
    font-size: 13px;
  }
  html:not(.bl-ios-standalone) .calendar-page > .empty,
  html:not(.bl-ios-standalone) .calendar-page > .loading {
    grid-column: 1 / -1;
  }
}
@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1360px) {
  html:not(.bl-ios-standalone) .calendar-page {
    grid-template-columns: minmax(0, 680px) 380px;
    column-gap: 24px;
    justify-content: center;
  }
  html:not(.bl-ios-standalone) .summary-value {
    font-size: var(--pc-font-metric);
  }
}
/* #endif */
</style>
