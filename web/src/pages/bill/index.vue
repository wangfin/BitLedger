<template>
  <view class="bill-page">
    <!-- 顶部：当前账本 → 点击切换 -->
    <view class="ledger-bar" @tap="goSwitchLedger">
      <text class="ledger-name">{{ currentLedger ? currentLedger.name : '请选择账本' }}</text>
      <text class="ledger-arrow">›</text>
    </view>

    <!-- 数据小卡片（按 cards/list 中 enabled=true、comingSoon=false、sort 升序渲染对应 6 个真实组件） -->
    <view v-if="dashboardCards.length" class="dashboard-cards">
      <component
        v-for="card in dashboardCards"
        :is="cardComponentMap[card.cardCode]"
        :key="card.cardCode"
        :data="card.data"
        @tap="onCardTap(card.cardCode)"
      />
    </view>

    <!-- 顶栏右侧操作：搜索 / 更多 -->
    <view class="top-icons">
      <text class="iconfont icon-lishichaxun top-icon" @tap="goSearch"></text>
      <text class="iconfont icon-gengduo top-icon" @tap="onMore"></text>
    </view>

    <!-- 操作按钮：导入 / 导出（进行中 guard 防重复；沿用现有 disabled 样式 + aria 提示） -->
    <view class="action-bar">
      <view
        class="action-btn"
        :class="{ disabled: importing || exporting || !currentLedgerId }"
        role="button"
        :aria-disabled="importing || exporting || !currentLedgerId"
        :aria-label="importing || exporting ? '导入/导出进行中，不可操作' : '导入账单文件'"
        @tap="onImport"
      >
        <text>{{ importing ? '导入中...' : '导入' }}</text>
      </view>
      <view
        class="action-btn"
        :class="{ disabled: importing || exporting || !currentLedgerId }"
        role="button"
        :aria-disabled="importing || exporting || !currentLedgerId"
        :aria-label="importing || exporting ? '导入/导出进行中，不可操作' : '导出账单'"
        @tap="onExport"
      >
        <text>{{ exporting ? '导出中...' : '导出' }}</text>
      </view>
    </view>

    <!-- 导入预览弹层 -->
    <view v-if="showPreview" class="popup-mask" @tap="closePreview">
      <view class="popup" @tap.stop>
        <view class="popup-title">导入预览</view>
        <view class="preview-row">
          <text class="preview-label">总行数</text>
          <text class="preview-value">{{ preview.totalRows ?? 0 }}</text>
        </view>
        <view class="preview-row">
          <text class="preview-label">可导入</text>
          <text class="preview-value">{{ preview.validRows ?? 0 }}</text>
        </view>
        <view class="preview-row">
          <text class="preview-label">跳过</text>
          <text class="preview-value">{{ preview.skipRows ?? 0 }}</text>
        </view>
        <view class="preview-row">
          <text class="preview-label">将新建分类</text>
          <text class="preview-value">{{ (preview.privateCategories || []).length }}</text>
        </view>
        <view class="preview-row">
          <text class="preview-label">将新建钱包</text>
          <text class="preview-value">{{ (preview.privateWallets || []).length }}</text>
        </view>
        <view v-if="(preview.errorRows || []).length" class="preview-error">
          <text>存在 {{ preview.errorRows.length }} 行错误数据</text>
        </view>
        <view class="popup-btns">
          <view class="popup-btn cancel" role="button" :aria-disabled="importing" aria-label="取消导入" @tap="closePreview">取消</view>
          <view
            class="popup-btn confirm"
            :class="{ disabled: importing }"
            role="button"
            :aria-disabled="importing"
            :aria-label="importing ? '正在导入，不可操作' : '确认导入'"
            @tap="confirmImport"
          >
            <text>{{ importing ? '导入中...' : '确认导入' }}</text>
          </view>
        </view>
      </view>
    </view>

    <!-- AI 净化预览弹层 -->
    <view v-if="showPurify" class="popup-mask" @tap="closePurify">
      <view class="popup purify-popup" @tap.stop>
        <view class="popup-title">AI 净化预览</view>
        <view class="purify-tip">共 {{ purifyItems.length }} 条建议不计入收支，可取消勾选后确认</view>
        <scroll-view scroll-y class="purify-list">
          <view v-for="(it, idx) in purifyItems" :key="it.billId" class="purify-item" @tap="it.checked = !it.checked">
            <view class="purify-checkbox" :class="{ checked: it.checked }">
              <text v-if="it.checked">✓</text>
            </view>
            <view class="purify-info">
              <view class="purify-line1">
                <text class="purify-amount">{{ formatYuan(it.amount) }}</text>
                <text class="purify-source" :class="it.source === 'AI' ? 'ai' : 'rule'">{{ it.source === 'AI' ? 'AI' : '规则' }}</text>
                <text class="purify-time">{{ it.billTime || '' }}</text>
              </view>
              <text v-if="it.remark" class="purify-remark">{{ it.remark }}</text>
              <text class="purify-reason">{{ it.reason || '' }}</text>
            </view>
          </view>
        </scroll-view>
        <view class="popup-btns">
          <view class="popup-btn cancel" role="button" :aria-disabled="purifySubmitting" aria-label="取消AI净化" @tap="closePurify">取消</view>
          <view
            class="popup-btn confirm"
            :class="{ disabled: purifySubmitting }"
            role="button"
            :aria-disabled="purifySubmitting"
            :aria-label="purifySubmitting ? '正在提交，不可操作' : '确认写入净化结果'"
            @tap="onPurifyConfirm"
          >
            <text>{{ purifySubmitting ? '提交中...' : '确认写入' }}</text>
          </view>
        </view>
      </view>
    </view>

    <!-- 本月统计条 -->
    <view class="stats-bar">
      <view class="stat-item">
        <text class="stat-label">本月收入</text>
        <text class="stat-value income">+{{ formatYuan(monthIncome) }}</text>
      </view>
      <view class="stat-item">
        <text class="stat-label">本月支出</text>
        <text class="stat-value expense">-{{ formatYuan(monthExpense) }}</text>
      </view>
      <view class="stat-item">
        <text class="stat-label">结余</text>
        <text class="stat-value">{{ formatYuan(monthBalance) }}</text>
      </view>
    </view>

    <!-- 筛选行 -->
    <view class="filter-bar">
      <view class="type-tabs">
        <view
          v-for="tab in typeTabs"
          :key="tab.value"
          class="type-tab"
          :class="{ active: filterType === tab.value }"
          @tap="onTypeChange(tab.value)"
        >
          {{ tab.label }}
        </view>
      </view>
      <view class="picker-group">
        <picker :range="walletOptions" range-key="name" @change="onWalletChange">
          <view class="picker-chip">{{ walletName || '钱包' }} ▾</view>
        </picker>
        <picker :range="categoryOptions" range-key="name" @change="onCategoryChange">
          <view class="picker-chip">{{ filterCategoryName || '分类' }} ▾</view>
        </picker>
      </view>
    </view>

    <!-- 首屏/刷新加载失败：区别于成功空列表，严格不显示「暂无账单/无账本」 -->
    <view v-if="loadError && groupedBills.length === 0" class="empty no-ledger-empty">
      <text class="empty-title">加载失败，请重试</text>
      <text class="empty-tip">请检查网络后重新加载</text>
      <view
        class="empty-btn"
        role="button"
        aria-label="重新加载账单列表"
        hover-class="empty-btn-hover"
        hover-start-time="0"
        hover-stay-time="100"
        @tap="onRetryLoad"
      >重试</view>
    </view>

    <!-- 无账本空态 -->
    <view v-else-if="!currentLedgerId" class="empty no-ledger-empty">
      <text class="empty-title">请选择账本</text>
      <text class="empty-tip">选择或创建账本后查看账单</text>
      <view class="empty-btn" role="button" aria-label="去选择或创建账本" hover-class="empty-btn-hover" hover-start-time="0" hover-stay-time="100" @tap="goSwitchLedger">选择/创建账本</view>
    </view>

    <!-- 加载中 -->
    <view v-else-if="loading && groupedBills.length === 0" class="loading">
      <text>加载中...</text>
    </view>

    <!-- 空态 -->
    <view v-else-if="groupedBills.length === 0" class="empty">
      <text>暂无账单</text>
    </view>

    <!-- 时间轴分组列表 -->
    <view v-else class="list-wrap">
      <view v-for="group in groupedBills" :key="group.date" class="day-group">
        <view class="day-header">
          <text>{{ group.date }}</text>
          <text class="day-sum">收 {{ formatYuan(group.income) }} 支 {{ formatYuan(group.expense) }}</text>
        </view>
        <view
          v-for="item in group.items"
          :key="item.id"
          class="bill-item"
          @tap="onTap(item)"
          @longpress="onDelete(item)"
        >
          <view class="bill-icon"><category-icon :icon="categoryIconName(item.categoryId)" :name="categoryName(item.categoryId)"/></view>
          <view class="bill-info">
            <view class="bill-title">
              <template v-if="item.type >= 3">
                <text>{{ specialTitle(item) }}</text>
              </template>
              <template v-else>
                <text>{{ categoryName(item.categoryId) }}</text>
                <text class="bill-wallet">{{ walletNameOf(item.walletId) }}</text>
              </template>
            </view>
            <text v-if="item.remark" class="bill-remark">{{ item.remark }}</text>
            <view v-if="item.tags && item.tags.length" class="bill-tags">
              <text v-for="tag in item.tags" :key="tag.id" class="bill-tag">{{ tag.name }}</text>
            </view>
            <text class="bill-time">{{ formatBillTime(item.billTime) }}</text>
          </view>
          <view class="bill-amount" :class="amountClass(item.type)">
            <text v-if="item.type === 7">{{ amountText(item) }}</text>
            <text v-else-if="item.type >= 3">{{ formatYuan(item.amount) }}</text>
            <text v-else>{{ item.type === 1 ? '-' : '+' }}{{ formatYuan(item.amount) }}</text>
          </view>
        </view>
      </view>
      <view v-if="hasMore" class="load-more" @tap="loadMore">
        <text>加载更多</text>
      </view>
      <view v-else-if="total > 0" class="load-more">
        <text>没有更多了</text>
      </view>
    </view>

    <!-- 悬浮记一笔 -->
    <view class="fab" @tap="goAdd">
      <text class="fab-text">记一笔</text>
    </view>
  </view>
</template>

<script>
import { useLedgerStore } from '@/store/ledger'
import { handleError } from '@/utils/error'
import { formatYuan, formatDate, iconClass } from '@/utils/format'
import { getBillPage, deleteBill, previewImport, importBillFile, exportBill } from '@/api/bill'
import { getWalletList } from '@/api/wallet'
import { getCategoryPage } from '@/api/category'
import { getDashboardBundle, listDashboardCards } from '@/api/dashboard'
import { getHomeSummary } from '@/api/stats'
import { purifySuggest, purifyBatch } from '@/api/ai'
import MonthBudgetCard from '@/components/dashboard/MonthBudgetCard.vue'
import MonthExpenseCard from '@/components/dashboard/MonthExpenseCard.vue'
import MonthIncomeCard from '@/components/dashboard/MonthIncomeCard.vue'
import TodayCard from '@/components/dashboard/TodayCard.vue'
import Last7DaysCard from '@/components/dashboard/Last7DaysCard.vue'
import CategoryPieCard from '@/components/dashboard/CategoryPieCard.vue'
import CategoryIcon from '@/components/CategoryIcon.vue'

const PAGE_SIZE = 20

// 卡片 code → 组件（仅 6 张真实卡；9 张 comingSoon 占位卡不在首页出现）
const CARD_COMPONENT_MAP = {
  month_budget: MonthBudgetCard,
  month_expense: MonthExpenseCard,
  month_income: MonthIncomeCard,
  today: TodayCard,
  last7: Last7DaysCard,
  category_pie: CategoryPieCard,
}

// 卡片 code → bundle 数据字段映射
const CARD_BUNDLE_KEY = {
  month_budget: 'monthBudget',
  month_expense: 'monthExpense',
  month_income: 'monthIncome',
  today: 'today',
  last7: 'last7',
  category_pie: 'categoryPie',
}

export default {
  name: 'BillIndex',
  components: { MonthBudgetCard, MonthExpenseCard, MonthIncomeCard, TodayCard, Last7DaysCard, CategoryPieCard, CategoryIcon },
  data() {
    return {
      dashboardBundle: null, // 首页 dashboard 数据（bundle 聚合，6 张真实卡数据源）
      dashboardCards: [], // 首页待渲染卡片（cards/list 过滤 enabled=true、comingSoon=false、按 sort 升序）
      cardComponentMap: CARD_COMPONENT_MAP, // 卡片 code → 组件（模板 :is 用）
      typeTabs: [
        { label: '全部', value: 0 },
        { label: '支出', value: 1 },
        { label: '收入', value: 2 },
        { label: '转账', value: 3 },
        { label: '借出', value: 4 },
        { label: '借入', value: 5 },
        { label: '还款', value: 6 },
      ],
      filterType: 0, // 类型筛选：0全部 1支出 2收入
      filterWalletId: null, // 钱包筛选
      filterCategoryId: null, // 分类筛选
      loading: false,
      billList: [], // 已加载账单（按 query 递增）
      total: 0,
      pageNo: 1,
      hasMore: true,
      monthIncome: 0,
      monthExpense: 0,
      monthBalance: 0,
      wallets: [], // 钱包列表用于名称映射
      categories: [], // 分类列表（预置+当前账本合并）用于名称映射
      showPreview: false, // 导入预览弹层是否显示
      importing: false, // 是否正在解析/正式导入
      exporting: false, // 是否正在导出
      preview: {}, // 预览数据
      fileForImport: null, // 暂存待导入文件（确认时复用）
      showPurify: false, // AI 净化预览弹层是否显示
      purifyLoading: false, // AI 净化建议请求中
      purifySubmitting: false, // AI 净化确认写入中
      purifyItems: [], // AI 净化建议条目（预览）
      loadSeq: 0, // 加载请求序号：账本切换/重复 onShow 时仅采纳最新一次结果
      monthStatSeq: 0, // 月统计请求序号：仅采纳最新一次结果
      loadError: false, // 首屏/刷新主数据加载失败标记（仅在有数据前生效；成功空列表不置位）
    }
  },
  computed: {
    currentLedger() {
      return this.ledgerStore.currentLedger
    },
    currentLedgerId() {
      return this.ledgerStore.currentLedgerId
    },
    // 钱包筛选下拉选项（含"全部"）
    walletOptions() {
      return [{ id: null, name: '全部钱包' }, ...this.wallets]
    },
    // 分类筛选下拉选项（含"全部"，仅一级分类用于筛选）
    categoryOptions() {
      const tops = this.categories.filter((c) => c.parentId === 0)
      return [{ id: null, name: '全部分类' }, ...tops]
    },
    walletName() {
      const found = this.wallets.find((w) => w.id === this.filterWalletId)
      return found ? found.name : ''
    },
    filterCategoryName() {
      const found = this.categories.find((c) => c.id === this.filterCategoryId)
      return found ? found.name : ''
    },
    // 按日期分组
    groupedBills() {
      const groups = []
      const map = {}
      this.billList.forEach((item) => {
        const date = formatDate(item.billTime, 'YYYY-MM-DD')
        if (!map[date]) {
          map[date] = { date, items: [], income: 0, expense: 0 }
          groups.push(map[date])
        }
        const group = map[date]
        group.items.push(item)
        // 与统计口径一致：不计入收支的账单展示但日小计不计入（兼容 JSON 字符串/数字）
        if (Number(item.excludeFromStat) === 1) return
        const type = Number(item.type)
        if (type === 1) group.expense += Number(item.amount) || 0
        else if (type === 2) group.income += Number(item.amount) || 0
      })
      return groups
    },
  },
  created() {
    this.ledgerStore = useLedgerStore()
  },
  onShow() {
    // 每次回到首页都重置到第一页重新加载（快速切换账本/重复 onShow 由 loadSeq 兜底竞态）
    this.loadData(true)
    this.loadDashboard()
  },
  onPullDownRefresh() {
    this.loadData(true)
  },
  onReachBottom() {
    this.loadMore()
  },
  methods: {
    formatYuan, // 将 import 的 formatYuan 注册为组件方法，模板 _ctx.formatYuan 可命中
    // 异步加载首页 dashboard 卡片数据（失败降级为不渲染卡片，不影响账单主列表）
    // 捕获本次 ledgerId 并在写状态前确认未切账本（防旧账本数据覆盖；seq 采用主加载序号）
    async loadDashboard() {
      const seq = this.loadSeq
      const ledgerId = this.currentLedgerId
      if (!ledgerId) {
        this.dashboardBundle = null
        this.dashboardCards = []
        return
      }
      const stale = () => seq !== this.loadSeq || ledgerId !== this.currentLedgerId
      try {
        // 1) bundle：6 张真实卡的数据聚合
        const bundle = (await getDashboardBundle(ledgerId)) || {}
        if (stale()) return
        this.dashboardBundle = bundle
      } catch (err) {
        if (stale()) return
        this.dashboardBundle = {}
        this.dashboardCards = []
        return
      }
      try {
        // 2) cards/list：按 enabled=true、comingSoon=false、sort 升序取卡片定义
        const cards = (await listDashboardCards(ledgerId)) || []
        if (stale()) return
        const enabled = cards
          .filter((c) => c.enabled === 1 && !c.comingSoon && CARD_COMPONENT_MAP[c.cardCode])
          .slice()
          .sort((a, b) => (Number(a.sort) || 0) - (Number(b.sort) || 0))
        this.dashboardCards = enabled.map((c) => ({
          cardCode: c.cardCode,
          data: this.dashboardBundle[CARD_BUNDLE_KEY[c.cardCode]] || null,
        }))
      } catch (err) {
        if (stale()) return
        // 管理页配置接口失败时降级：仍渲染 bundle 提供的真实卡（按 bundle 定义顺序），不影响账单主列表
        const codes = (this.dashboardBundle.enabledCodes || []).filter((code) => CARD_COMPONENT_MAP[code])
        this.dashboardCards = codes.map((code) => ({
          cardCode: code,
          data: this.dashboardBundle[CARD_BUNDLE_KEY[code]] || null,
        }))
      }
    },
    // 卡片点击跳转：仅本月预算卡进预算管理，其余卡片无跳转
    onCardTap(cardCode) {
      if (cardCode === 'month_budget') {
        this.goBudget()
      }
    },
    // 预算卡点击进预算管理页
    goBudget() {
      uni.navigateTo({
        url: '/pages/budget/index',
        fail: () => {
          uni.showToast({ title: '预算功能开发中', icon: 'none' })
        },
      })
    },
    // 加载账本、映射数据与首屏账单（串行化：先确保 currentLedgerId，再加载分页账单与月统计）
    async loadData(refresh = false) {
      const seq = ++this.loadSeq
      // try 外声明：catch/finally 安全引用（进入有效账本后才赋值）
      let ledgerId = null
      // 首屏/刷新开始立即进入加载态并清错误态，避免短暂显示「暂无账单」
      this.loading = true
      this.loadError = false
      if (refresh) {
        this.pageNo = 1
        this.billList = []
      }
      try {
        if (!this.currentLedgerId) {
          await this.ledgerStore.loadLedgerList()
        }
        // 本轮已失效（期间新 loadData/resetAndReload 启动）：不继续查询也不写状态
        if (seq !== this.loadSeq) return
        if (!this.currentLedgerId) {
          this.loading = false
          uni.stopPullDownRefresh()
          return
        }
        ledgerId = this.currentLedgerId
        // loadMaps 返回数据，确认本轮 seq+ledger 仍当前后才提交（旧请求不得改 maps）
        const maps = await this.loadMaps(ledgerId)
        if (seq === this.loadSeq && ledgerId === this.currentLedgerId) {
          this.wallets = maps.wallets
          this.categories = maps.categories
        }
        // 先账单分页、后月统计（两请求在串行段内，快速切换账本由序号+账本 id 兜底）
        await this.loadBills(seq, ledgerId)
        await this.loadStats(seq, ledgerId)
      } catch (err) {
        // 主加载失败：置错误态（重试按钮）；加载更多失败由 loadMore 单独处理，不置错误态。
        // 旧请求（期间已启动新加载/切账本）失败不弹错误，避免新请求成功后弹旧错误
        if (seq === this.loadSeq && this.billList.length === 0) {
          this.loadError = true
        }
        if (seq === this.loadSeq && ledgerId !== null && ledgerId === this.currentLedgerId) {
          handleError(err)
        }
      } finally {
        // 仅采纳最新一次请求的结束状态，避免旧请求覆盖新账本的 loading
        if (seq === this.loadSeq) {
          this.loading = false
          uni.stopPullDownRefresh()
        }
      }
    },
    // 重试：重新执行主数据加载 + 必要 dashboard 加载
    onRetryLoad() {
      this.loadData(true)
      this.loadDashboard()
    },
    // 加载钱包列表 + 分类映射（预置分类 ledgerId=0 和当前账本合并去重）
    // 返回数据，由调用方确认本轮 seq+ledger 仍当前后再提交，避免旧账本数据覆盖。
    // CommonResult 已在 request 层解包：此处结构异常（非数组）显式抛错，由主 loadData 进入 loadError，
    // 不静默写坏状态；preset/private 分类各自安全处理，避免 .forEach/.find 崩溃。
    async loadMaps(ledgerId) {
      const [wallets, presetCats, ownCats] = await Promise.all([
        getWalletList(ledgerId),
        getCategoryPage({ pageNo: 1, pageSize: -1, ledgerId: 0 }),
        getCategoryPage({ pageNo: 1, pageSize: -1, ledgerId }),
      ])
      if (!Array.isArray(wallets)) {
        throw new Error('钱包列表数据格式异常')
      }
      const presetList = (presetCats && Array.isArray(presetCats.list)) ? presetCats.list : []
      const ownList = (ownCats && Array.isArray(ownCats.list)) ? ownCats.list : []
      // 合并去重：以 id 为准，后出现的覆盖（各自安全遍历，元素结构异常跳过）
      const catMap = new Map()
      presetList.forEach((c) => {
        if (c && typeof c === 'object' && c.id !== null && c.id !== undefined) catMap.set(c.id, c)
      })
      ownList.forEach((c) => {
        if (c && typeof c === 'object' && c.id !== null && c.id !== undefined) catMap.set(c.id, c)
      })
      return { wallets, categories: Array.from(catMap.values()) }
    },
    // 本月统计：后端 /stats/home-summary 聚合（口径：type 1/2、过滤 excludeFromStat=1、左闭右开）
    // 捕获本次账本 id，写状态前确认未切账本；seq 由主加载调用方传入（独立调用为 null，仅按统计序号）
    async loadStats(seq = null, ledgerId = this.currentLedgerId) {
      const statSeq = ++this.monthStatSeq
      try {
        const res = (await getHomeSummary({ ledgerId })) || {}
        // 仅采纳最新一次请求结果，避免快速切换账本时旧账本统计覆盖新账本
        if (statSeq !== this.monthStatSeq) return
        if (ledgerId !== this.currentLedgerId) return
        if (seq !== null && seq !== this.loadSeq) return
        this.monthIncome = Number(res.totalIncome) || 0
        this.monthExpense = Number(res.totalExpense) || 0
        this.monthBalance = Number(res.balance) || 0
      } catch (err) {
        if (statSeq !== this.monthStatSeq) return
        if (seq !== null && seq !== this.loadSeq) return
        // 旧请求（期间已切账本）失败不弹错误
        if (ledgerId !== this.currentLedgerId) return
        handleError(err)
      }
    },
    // 加载账单分页（seq/ledgerId 由调用方传入：旧请求不得改 billList/total/hasMore）
    async loadBills(seq = this.loadSeq, ledgerId = this.currentLedgerId) {
      const params = {
        pageNo: this.pageNo,
        pageSize: PAGE_SIZE,
        ledgerId,
      }
      if (this.filterType !== 0) params.type = this.filterType
      if (this.filterWalletId) params.walletId = this.filterWalletId
      if (this.filterCategoryId) params.categoryId = this.filterCategoryId
      const res = await getBillPage(params)
      const list = (res && res.list) || []
      // 旧请求（账本切换/重复 onShow/筛选重载）结果丢弃，避免追加到新列表
      if (seq !== this.loadSeq || ledgerId !== this.currentLedgerId) return
      this.total = (res && res.total) || 0
      this.billList = this.billList.concat(list)
      this.hasMore = this.billList.length < this.total
    },
    // 触底加载更多：本轮 seq/ledger 仍当前才写状态；失败仅回退本轮页码
    async loadMore() {
      if (!this.hasMore || this.loading) return
      const seq = this.loadSeq
      const ledgerId = this.currentLedgerId
      this.loading = true
      this.pageNo += 1
      try {
        await this.loadBills(seq, ledgerId)
      } catch (err) {
        // 仅本轮回退页码（期间未启动新加载）；保留已有列表与页码语义。
        // 旧请求（期间已启动新加载/切账本）失败不弹错误
        if (seq === this.loadSeq) {
          this.pageNo -= 1
          handleError(err)
        }
      } finally {
        if (seq === this.loadSeq) {
          this.loading = false
        }
      }
    },
    // 类型 tab 切换
    onTypeChange(value) {
      if (this.filterType === value) return
      this.filterType = value
      this.resetAndReload()
    },
    onWalletChange(e) {
      const idx = Number(e.detail.value)
      this.filterWalletId = (this.walletOptions[idx] || {}).id
      this.resetAndReload()
    },
    onCategoryChange(e) {
      const idx = Number(e.detail.value)
      this.filterCategoryId = (this.categoryOptions[idx] || {}).id
      this.resetAndReload()
    },
    // 筛选变化后回到第一页重新加载
    resetAndReload() {
      // 递增序号使在途的旧列表请求失效，避免新旧结果重复追加
      const seq = ++this.loadSeq
      const ledgerId = this.currentLedgerId
      this.pageNo = 1
      this.billList = []
      this.loadError = false
      this.loading = true
      this.loadBills(seq, ledgerId)
        .catch((err) => {
          // 本轮仍当前且第一页失败无数据：置错误态，严格不显示「暂无账单」；
          // 旧请求（期间已启动新加载/切账本）失败不弹错误
          if (seq === this.loadSeq && this.billList.length === 0) {
            this.loadError = true
          }
          if (seq === this.loadSeq && ledgerId === this.currentLedgerId) {
            handleError(err)
          }
        })
        .finally(() => {
          if (seq === this.loadSeq) {
            this.loading = false
          }
        })
    },
    // 本月起止时间（/stats/home-summary 缺省即当前月，保留以兼容历史调用语义；当前未再使用）
    monthRange() {
      const now = new Date()
      const start = formatDate(now, 'YYYY-MM') + '-01 00:00:00'
      const end = formatDate(now, 'YYYY-MM-DD') + ' 23:59:59'
      return { start, end }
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
    // 特殊类型标题：3转账「主钱包 → 关联钱包」、4借出「钱包A → 应收款B」、5借入「应付款B → 钱包A」、6还款「钱包A → 应付款B」
    specialTitle(item) {
      if (item.type === 7) return '退款记录'
      const wallet = this.walletNameOf(item.walletId) || `#${item.walletId}`
      const debt = this.walletNameOf(item.fromWalletId) || `#${item.fromWalletId}`
      if (item.type === 5) {
        return `${debt} → ${wallet}`
      }
      return `${wallet} → ${debt}`
    },
    // 退款记录金额语义：后端为正数退款模型，展示「+退款 金额」，不误显示为普通支出
    amountText(item) {
      if (item.type === 7) return '+退款 ' + formatYuan(item.amount)
      return formatYuan(item.amount)
    },
    // 金额样式：退款记录用绿色标识（与收入同色系，语义为「钱加回钱包」）
    amountClass(type) {
      if (type === 7) return 'refund'
      if (type === 1) return 'expense'
      if (type === 2) return 'income'
      return 'transfer'
    },
    // 账单时间展示（HH:mm）
    formatBillTime(t) {
      return formatDate(t, 'HH:mm')
    },
    // 跳转账本切换
    goSwitchLedger() {
      uni.navigateTo({ url: '/pages/ledger/list' })
    },
    // 点击进详情
    onTap(item) {
      uni.navigateTo({ url: `/pages/bill/detail?id=${item.id}` })
    },
    // 长按删除
    onDelete(item) {
      uni.showModal({
        title: '提示',
        content: '确定删除该账单吗？',
        success: async (res) => {
          if (!res.confirm) return
          try {
            await deleteBill(item.id)
            uni.showToast({ title: '已删除', icon: 'success' })
            this.billList = this.billList.filter((b) => b.id !== item.id)
          } catch (err) {
            handleError(err)
          }
        },
      })
    },
    // 悬浮记一笔
    goAdd() {
      uni.navigateTo({ url: '/pages/bill/add' })
    },
    // 跳转全局搜索页
    goSearch() {
      uni.navigateTo({ url: `/pages/bill/search?ledgerId=${this.currentLedgerId || ''}` })
    },
    // 顶栏"更多"：ActionSheet 入口
    onMore() {
      uni.showActionSheet({
        itemList: ['导出账单', '周期记账', 'AI识图', '模板记账', 'AI净化'],
        success: (res) => {
          const items = ['导出账单', '周期记账', 'AI识图', '模板记账', 'AI净化']
          const label = items[res.tapIndex]
          if (label === '导出账单') {
            this.onExport()
          } else if (label === '周期记账') {
            uni.navigateTo({ url: '/pages/recurring/list' })
          } else if (label === 'AI识图') {
            uni.navigateTo({ url: '/pages/ai/ocr' })
          } else if (label === '模板记账') {
            uni.navigateTo({ url: '/pages/bill/add?mode=template' })
          } else if (label === 'AI净化') {
            this.onPurify()
          }
        }
      })
    },
    // 选择文件上传并预览（导入入口；导出中禁止重复触发）
    onImport() {
      if (this.exporting || this.importing) {
        uni.showToast({ title: '导入/导出进行中，请稍候', icon: 'none' })
        return
      }
      if (!this.currentLedgerId) {
        handleError({ code: -1, msg: '请先选择账本' })
        return
      }
      // #ifdef H5
      // H5 下通过 input type=file 选取 Excel 文件（DOM 仅 H5 存在）
      const input = document.createElement('input')
      input.type = 'file'
      input.accept = '.xls,.xlsx'
      input.onchange = () => {
        const file = input.files && input.files[0]
        if (!file) return
        this.doPreview(file)
      }
      input.click()
      // #endif
      // #ifndef H5
      // 非 H5：uni.chooseFile 选取 Excel 文件（返回 tempFilePath，上传沿用 uni.uploadFile filePath 契约）
      if (typeof uni.chooseFile === 'function') {
        uni.chooseFile({
          count: 1,
          extension: ['xls', 'xlsx'],
          success: (res) => {
            const path = res.tempFiles && res.tempFiles[0] ? res.tempFiles[0].path : (res.tempFilePaths && res.tempFilePaths[0])
            if (!path) return
            this.doPreview(path)
          },
          fail: () => {
            // 用户取消选择不提示；其余失败明确提示
            uni.showToast({ title: '未选择文件或当前平台不支持选择文件', icon: 'none' })
          },
        })
      } else {
        uni.showToast({ title: '当前平台暂不支持导入文件', icon: 'none' })
      }
      // #endif
    },
    // 调用预览接口
    async doPreview(file) {
      this.importing = true
      uni.showLoading({ title: '解析中...' })
      try {
        const res = await previewImport(file, this.currentLedgerId)
        this.preview = res || {}
        this.fileForImport = file // 暂存文件供确认导入复用
        this.showPreview = true
      } catch (err) {
        handleError(err)
      } finally {
        this.importing = false
        uni.hideLoading()
      }
    },
    // 关闭预览弹层
    closePreview() {
      if (this.importing) return
      this.showPreview = false
      this.preview = {}
    },
    // 确认导入
    async confirmImport() {
      if (this.importing || !this.fileForImport) return
      this.importing = true
      try {
        const res = await importBillFile(this.fileForImport, this.currentLedgerId)
        uni.showToast({ title: `导入成功:${res.success}条，跳过:${res.skipped}`, icon: 'none' })
        this.fileForImport = null
        this.showPreview = false
        this.preview = {}
        // 刷新当前列表与统计
        this.resetAndReload()
        this.loadStats().catch(handleError)
      } catch (err) {
        handleError(err)
      } finally {
        this.importing = false
      }
    },
    // AI 净化入口：请求建议并展示预览弹层
    async onPurify() {
      if (this.purifyLoading || this.purifySubmitting) {
        uni.showToast({ title: 'AI 净化进行中，请稍候', icon: 'none' })
        return
      }
      if (!this.currentLedgerId) {
        handleError({ code: -1, msg: '请先选择账本' })
        return
      }
      this.purifyLoading = true
      uni.showLoading({ title: 'AI 分析中...' })
      try {
        const res = await purifySuggest(this.currentLedgerId)
        const items = (res && res.items) || []
        if (!items.length) {
          uni.showToast({ title: '暂无需要净化的账单', icon: 'none' })
          return
        }
        // 默认全部勾选，用户可取消
        this.purifyItems = items.map((it) => ({ ...it, checked: true }))
        this.showPurify = true
      } catch (err) {
        handleError(err)
      } finally {
        this.purifyLoading = false
        uni.hideLoading()
      }
    },
    // 关闭 AI 净化预览弹层
    closePurify() {
      if (this.purifySubmitting) return
      this.showPurify = false
      this.purifyItems = []
    },
    // 确认写入勾选的净化条目
    async onPurifyConfirm() {
      if (this.purifySubmitting) return
      const checked = this.purifyItems.filter((it) => it.checked)
      if (!checked.length) {
        uni.showToast({ title: '请至少选择一条', icon: 'none' })
        return
      }
      this.purifySubmitting = true
      try {
        const res = await purifyBatch({
          ledgerId: this.currentLedgerId,
          items: checked.map((it) => ({ billId: it.billId, excludeFromStat: 1 })),
        })
        uni.showToast({ title: `已净化 ${res || 0} 条`, icon: 'success' })
        this.showPurify = false
        this.purifyItems = []
        // 刷新当前列表与统计
        this.resetAndReload()
        this.loadStats().catch(handleError)
      } catch (err) {
        handleError(err)
      } finally {
        this.purifySubmitting = false
      }
    },
    // 导出账单
    onExport() {
      if (this.exporting || this.importing) {
        uni.showToast({ title: '导入/导出进行中，请稍候', icon: 'none' })
        return
      }
      if (!this.currentLedgerId) {
        handleError({ code: -1, msg: '请先选择账本' })
        return
      }
      this.exporting = true
      uni.showLoading({ title: '导出中...' })
      exportBill(this.currentLedgerId)
        .then((res) => {
          // res 为 xlsx Blob（新契约）；兼容历史 { blob } 结构
          const blob = res && res.blob ? res.blob : res
          // #ifdef H5
          // H5：Blob URL 触发下载（DOM 仅 H5 存在）
          if (blob && typeof URL.createObjectURL === 'function') {
            const url = URL.createObjectURL(blob)
            const a = document.createElement('a')
            a.href = url
            a.download = `账单导出_${Date.now()}.xlsx`
            document.body.appendChild(a)
            a.click()
            document.body.removeChild(a)
            setTimeout(() => URL.revokeObjectURL(url), 1000)
            uni.showToast({ title: '导出成功', icon: 'success' })
          } else {
            handleError({ code: -1, msg: '导出失败' })
          }
          // #endif
          // #ifndef H5
          // 非 H5：导出 API 统一返回 Blob；小程序平台无 Blob 构造器、App 无 Blob→文件路径的
          // uni 直传能力，此处给出明确提示而非 ReferenceError；兼容未来 API 层直接返回 tempFilePath 的情况
          if (typeof blob === 'string' && typeof uni.saveFile === 'function') {
            uni.saveFile({
              tempFilePath: blob,
              success: () => uni.showToast({ title: '导出成功', icon: 'success' }),
              fail: () => handleError({ code: -1, msg: '导出文件保存失败' }),
            })
          } else {
            handleError({ code: -1, msg: '当前平台暂不支持导出文件' })
          }
          // #endif
        })
        .catch(handleError)
        .finally(() => {
          this.exporting = false
          uni.hideLoading()
        })
    },
  },
}
</script>

<style scoped>
.bill-page {
  min-height: 100vh;
  padding-bottom: 160rpx;
  background: var(--bg);
  position: relative;
}

/* 首页数据卡片容器（组件自带 margin，容器仅控制负边距抵消首卡顶部多余间距） */
.dashboard-cards {
  margin-top: 8rpx;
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

/* 顶栏右侧操作图标 */
.top-icons {
  position: absolute;
  top: 16rpx;
  right: 24rpx;
  z-index: 10;
  display: flex;
  align-items: center;
  gap: 32rpx;
}

.top-icon {
  font-size: 40rpx;
  color: var(--text-primary);
}

/* 操作按钮 */
.action-bar {
  display: flex;
  justify-content: flex-end;
  padding: 16rpx 20rpx 4rpx;
}

.action-btn {
  margin-left: 16rpx;
  padding: 10rpx 32rpx;
  background: var(--surface);
  border: 1rpx solid var(--border);
  border-radius: 30rpx;
  color: var(--text-primary);
  font-size: 26rpx;
}

.action-btn.disabled {
  opacity: 0.6;
  pointer-events: none;
}

/* 导入预览弹层 */
.popup-mask {
  position: fixed;
  top: 0;
  left: 0;
  right: 0;
  bottom: 0;
  background: rgba(0, 0, 0, 0.5);
  z-index: 999;
  display: flex;
  align-items: center;
  justify-content: center;
}

.popup {
  width: 600rpx;
  background: var(--surface);
  border-radius: 16rpx;
  padding: 32rpx 40rpx;
}

.popup-title {
  font-size: 32rpx;
  font-weight: bold;
  color: var(--text-primary);
  text-align: center;
  margin-bottom: 24rpx;
}

.preview-row {
  display: flex;
  justify-content: space-between;
  padding: 14rpx 0;
  border-bottom: 1rpx solid var(--border);
  font-size: 28rpx;
}

.preview-label {
  color: var(--text-secondary);
}

.preview-value {
  color: var(--text-primary);
  font-weight: bold;
}

.preview-error {
  margin-top: 16rpx;
  font-size: 24rpx;
  color: #ff4d4f;
}

.popup-btns {
  display: flex;
  justify-content: space-between;
  margin-top: 32rpx;
}

.popup-btn {
  flex: 1;
  text-align: center;
  padding: 20rpx 0;
  border-radius: 10rpx;
  font-size: 28rpx;
}

.popup-btn.cancel {
  background: var(--color-neutral-100);
  color: var(--text-secondary);
  margin-right: 20rpx;
}

.popup-btn.confirm {
  background: var(--color-primary-500);
  color: var(--text-inverse);
}

.popup-btn.confirm.disabled {
  background: var(--color-neutral-300);
  pointer-events: none;
}

/* AI 净化预览弹层 */
.purify-popup {
  max-height: 80vh;
  display: flex;
  flex-direction: column;
}

.purify-tip {
  font-size: 24rpx;
  color: var(--text-secondary);
  margin-bottom: 16rpx;
  text-align: center;
}

.purify-list {
  flex: 1;
  min-height: 0;
  max-height: 60vh;
  border-top: 1rpx solid var(--border);
}

.purify-item {
  display: flex;
  align-items: flex-start;
  padding: 20rpx 0;
  border-bottom: 1rpx solid var(--border);
}

.purify-item:last-child {
  border-bottom: none;
}

.purify-checkbox {
  width: 36rpx;
  height: 36rpx;
  border-radius: 50%;
  border: 2rpx solid var(--color-neutral-300);
  display: flex;
  align-items: center;
  justify-content: center;
  margin-right: 16rpx;
  margin-top: 4rpx;
  flex-shrink: 0;
  font-size: 22rpx;
  color: var(--text-inverse);
}

.purify-checkbox.checked {
  background: var(--color-primary-500);
  border-color: var(--color-primary-500);
}

.purify-info {
  flex: 1;
  display: flex;
  flex-direction: column;
  overflow: hidden;
}

.purify-line1 {
  display: flex;
  align-items: center;
}

.purify-amount {
  font-size: 28rpx;
  font-weight: bold;
  color: var(--text-primary);
  margin-right: 12rpx;
}

.purify-source {
  font-size: 20rpx;
  padding: 2rpx 10rpx;
  border-radius: 8rpx;
  margin-right: 12rpx;
}

.purify-source.ai {
  color: var(--color-primary-500);
  background: var(--color-primary-50);
}

.purify-source.rule {
  color: #e6a23c;
  background: #fdf6ec;
}

.purify-time {
  font-size: 22rpx;
  color: var(--text-tertiary);
}

.purify-remark {
  margin-top: 6rpx;
  font-size: 24rpx;
  color: var(--text-secondary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.purify-reason {
  margin-top: 4rpx;
  font-size: 22rpx;
  color: var(--text-tertiary);
}

/* 统计条 */
.stats-bar {
  display: flex;
  margin: 20rpx;
  padding: 28rpx 0;
  background: var(--surface);
  border-radius: 12rpx;
}

.stat-item {
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
}

.stat-label {
  font-size: 24rpx;
  color: var(--text-tertiary);
  margin-bottom: 8rpx;
}

.stat-value {
  font-size: 32rpx;
  font-weight: bold;
  color: var(--text-primary);
}

.stat-value.income {
  color: #07c160;
}

.stat-value.expense {
  color: #ff4d4f;
}

/* 筛选 */
.filter-bar {
  padding: 0 20rpx 10rpx;
}

.type-tabs {
  display: flex;
  background: var(--surface);
  border-radius: 12rpx;
  padding: 8rpx;
}

.type-tab {
  flex: 1;
  text-align: center;
  padding: 14rpx 0;
  font-size: 28rpx;
  color: var(--text-secondary);
  border-radius: 8rpx;
}

.type-tab.active {
  background: var(--color-primary-500);
  color: var(--text-inverse);
}

.picker-group {
  display: flex;
  margin-top: 16rpx;
}

.picker-chip {
  margin-right: 16rpx;
  padding: 10rpx 20rpx;
  background: var(--surface);
  border-radius: 30rpx;
  font-size: 24rpx;
  color: var(--text-primary);
}

/* 列表 */
.list-wrap {
  padding: 0 20rpx 20rpx;
}

.day-group {
  margin-bottom: 20rpx;
  background: var(--surface);
  border-radius: 12rpx;
  overflow: hidden;
}

.day-header {
  display: flex;
  justify-content: space-between;
  padding: 16rpx 24rpx;
  background: #f7f7f7;
  font-size: 24rpx;
  color: var(--text-tertiary);
}

.day-sum {
  color: var(--text-secondary);
}

.bill-item {
  display: flex;
  align-items: center;
  padding: 24rpx;
  border-bottom: 1rpx solid var(--border);
}

.bill-item:last-child {
  border-bottom: none;
}

.bill-icon {
  display: flex;
  align-items: center;
  justify-content: center;
  margin-right: 20rpx;
  flex-shrink: 0;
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
}

.bill-wallet {
  margin-left: 12rpx;
  font-size: 22rpx;
  color: var(--text-tertiary);
}

.bill-remark {
  margin-top: 4rpx;
  font-size: 24rpx;
  color: var(--text-tertiary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.bill-time {
  margin-top: 4rpx;
  font-size: 22rpx;
  color: var(--text-tertiary);
}

.bill-tags {
  display: flex;
  flex-wrap: wrap;
  margin-top: 8rpx;
}

.bill-tag {
  padding: 4rpx 16rpx;
  margin-right: 12rpx;
  font-size: 20rpx;
  color: var(--color-primary-500);
  background: var(--color-primary-50);
  border-radius: 20rpx;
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

.bill-amount.refund {
  color: #07c160;
}

.loading,
.empty {
  padding: 100rpx 0;
  text-align: center;
  color: var(--text-tertiary);
  font-size: 28rpx;
}

/* 无账本空态：区别于「暂无账单」的明确引导 */
.no-ledger-empty {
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

.empty-btn-hover {
  opacity: 0.8;
}

.load-more {
  padding: 20rpx 0;
  text-align: center;
  color: var(--text-tertiary);
  font-size: 24rpx;
}

/* 悬浮按钮 */
.fab {
  position: fixed;
  right: 40rpx;
  bottom: 60rpx;
  width: 140rpx;
  height: 140rpx;
  border-radius: 50%;
  background: var(--color-primary-500);
  display: flex;
  align-items: center;
  justify-content: center;
  box-shadow: 0 6rpx 20rpx rgba(0, 122, 255, 0.4);
}

.fab-text {
  color: var(--text-inverse);
  font-size: 30rpx;
  font-weight: bold;
}
</style>