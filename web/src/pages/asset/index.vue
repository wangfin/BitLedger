<template>
  <view class="asset-page">
    <desktop-tab-nav active="asset" />
    <!-- 顶部：查看范围；默认跟随当前账本，多账本待真实范围查询接入后开放 -->
    <view class="asset-toolbar">
      <desktop-ledger-picker mode="scope" label="查看范围" :scope-enabled="true" @scope-change="onScopeChanged" @change="onLedgerChanged" />
      <view v-if="!isScopeView" class="top-icons">
        <text class="iconfont icon-lishichaxun top-icon bl-press-fade" @tap="goSearch" v-bl-press-text></text>
        <text class="iconfont icon-yue top-icon bl-press-fade" @tap="goCalendar" v-bl-press-text></text>
        <text class="iconfont icon-gengduo top-icon bl-press-fade" @tap="onMore" v-bl-press-text></text>
      </view>
    </view>
    <block v-if="isScopeView">
      <view v-if="scopeLoading" class="loading"><text>加载中...</text></view>
      <view v-else-if="scopeError" class="loading">
        <text>加载失败，请重试</text>
        <text class="retry" role="button" tabindex="0" @tap="loadData" @keydown.enter.prevent="loadData" @keydown.space.prevent="loadData">重试</text>
      </view>
      <view v-else-if="scopeInvalid" class="card scope-notice">
        <text class="scope-notice-title">账本范围无效</text>
        <text class="scope-notice-desc">所选账本已停用、删除或不属于当前账号，请重新选择查看范围。</text>
      </view>
      <view v-else-if="scopeEmpty" class="card scope-notice">
        <text class="scope-notice-title">全部账本暂无可用账本</text>
        <text class="scope-notice-desc">当前账号没有启用账本，未展示跨账本合计。</text>
      </view>
      <block v-else>
        <view class="scope-caption">查看 {{ scopeLedgers.length }} 个账本 · 只读快照</view>
        <view v-for="ledger in scopeLedgers" :key="ledger.ledgerId" class="card scope-ledger-card">
          <view class="scope-ledger-head">
            <text class="scope-ledger-name">{{ ledger.ledgerName }}</text>
            <text v-if="ledger.amountsAvailable" class="scope-currency">{{ ledger.currency }}</text>
            <text v-else class="scope-currency unavailable">{{ scopeCurrencies(ledger) }}</text>
          </view>
          <view v-if="ledger.amountsAvailable" class="scope-total-row">
            <view class="scope-total-item"><text class="scope-total-label">总资产</text><text class="scope-total-value money-neutral">{{ scopeMoney(ledger.totalAsset, ledger.currency) }}</text></view>
            <view class="scope-total-item"><text class="scope-total-label">负资产</text><text class="scope-total-value expense money-out">{{ scopeMoney(ledger.totalDebt, ledger.currency) }}</text></view>
            <view class="scope-total-item"><text class="scope-total-label">净资产</text><text class="scope-total-value" :class="Number(ledger.netAsset) < 0 ? 'money-out' : 'money-neutral'">{{ scopeMoney(ledger.netAsset, ledger.currency) }}</text></view>
          </view>
          <view v-else class="scope-unavailable">该账本币种不统一或无法确认，暂不合计；以下为真实钱包余额。</view>
          <view v-for="g in (ledger.groups || [])" :key="ledger.ledgerId + '-' + g.group" class="scope-group">
            <view class="scope-group-head">
              <text class="scope-group-name">{{ g.groupName }}</text>
              <text v-if="ledger.amountsAvailable" class="scope-group-sub" :class="Number(g.subtotal) < 0 ? 'money-out' : 'money-neutral'">{{ scopeMoney(g.subtotal, ledger.currency) }}</text>
            </view>
            <view v-for="w in (g.wallets || [])" :key="w.id" class="scope-wallet-row">
              <view class="wallet-icon">
                <wallet-icon :type="w.type" :icon="w.icon" :name="w.name" size="var(--asset-wallet-icon, 40rpx)" />
              </view>
              <view class="wallet-info">
                <text class="wallet-name">{{ w.name }}</text>
                <text class="wallet-type">{{ w.typeName }}</text>
              </view>
              <text class="wallet-balance" :class="[Number(w.balance) < 0 ? 'money-out' : 'money-neutral', { negative: Number(w.balance) < 0 }]">{{ scopeWalletMoney(w) }}</text>
            </view>
          </view>
        </view>
      </block>
    </block>
    <block v-else>

    <!-- 加载中 -->
    <view v-if="loading" class="loading">
      <text>加载中...</text>
    </view>

    <block v-else>
      <!-- 无钱包空态 -->
      <view v-if="hasNoWallets" class="empty">
        <text class="empty-title">暂无钱包</text>
        <text class="empty-tip">去添加钱包，查看你的资产概览</text>
        <view class="empty-btn bl-press-scale" @tap="goWallet" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">去添加钱包</view>
      </view>

      <block v-else>
        <!-- 汇总卡片 -->
        <view class="card summary-card">
          <view class="summary-main">
            <text class="summary-main-label">净资产</text>
            <text class="summary-main-value" :class="[Number(summary.netAsset) < 0 ? 'money-out' : 'money-neutral', { 'is-negative': Number(summary.netAsset) < 0 }]">{{ formatYuan(summary.netAsset) }}</text>
          </view>
          <view class="summary-sub">
            <view class="summary-item">
              <text class="summary-label">总资产</text>
              <text class="summary-value asset money-neutral">{{ formatYuan(summary.totalAsset) }}</text>
            </view>
            <view class="summary-item">
              <text class="summary-label">负资产</text>
              <text class="summary-value debt money-out">{{ formatYuan(summary.totalDebt) }}</text>
            </view>
          </view>
        </view>

        <!-- 报销·债务·理财 三卡：从 summary.groups[].wallets[] 计算（BigDecimal JSON 按字符串安全转 Number 仅展示，空值0） -->
        <view class="card three-card" v-if="threeCards.length > 0">
          <view class="three-item bl-press-fade" v-for="c in threeCards" :key="c.key" @tap="locateGroup(c.group)" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">
            <view class="three-label">
              <text>{{ c.label }}</text>
              <text v-if="c.count > 0" class="three-count">{{ c.count }}个</text>
            </view>
            <text class="three-value" :class="[c.tone, c.tone === 'debt' ? 'money-out' : 'money-neutral']">{{ formatYuan(c.value) }}</text>
          </view>
        </view>

        <!-- 分组折叠卡 -->
        <view v-if="groups.length > 0" class="group-list">
          <view
            v-for="g in groups"
            :key="g.group"
            class="card group-card"
            :data-group="g.group"
          >
            <view class="group-header bl-press-fade" @tap="toggleGroup(g.group)" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">
              <text class="group-title">{{ g.groupName }}</text>
              <view class="group-right">
                <text class="group-subtotal" :class="[Number(g.subtotal) < 0 ? 'money-out' : 'money-neutral', { negative: Number(g.subtotal) < 0 }]">{{ formatYuan(g.subtotal) }}</text>
                <text class="group-arrow">{{ expanded[g.group] ? '▾' : '▸' }}</text>
              </view>
            </view>
            <block v-if="expanded[g.group]">
              <view v-if="g.wallets.length === 0" class="group-empty">暂无钱包</view>
              <view
                v-for="w in g.wallets"
                :key="w.id"
                class="wallet-row"
                role="button"
                :aria-label="'查看' + (w.name || '钱包') + '的账单'"
                hover-class="wallet-row-hover"
                hover-start-time="0"
                hover-stay-time="100"
                @tap="goWalletBills(w)"
              >
                <view class="wallet-icon" :class="{ 'debt-icon': isDebtGroup(g.group) }">
                  <wallet-icon :type="w.type" :icon="w.icon" :name="w.name" size="var(--asset-wallet-icon, 40rpx)" />
                </view>
                <view class="wallet-info">
                  <text class="wallet-name">{{ w.name }}</text>
                  <text class="wallet-type">{{ w.typeName }}</text>
                </view>
                <text class="wallet-balance" :class="[Number(w.balance) < 0 ? 'money-out' : 'money-neutral', { 'debt': isDebtGroup(g.group) && Number(w.balance) < 0, negative: Number(w.balance) < 0 }]">
                  ¥{{ formatYuan(w.balance) }}
                </text>
              </view>
            </block>
          </view>
        </view>
      </block>
    </block>

    <!-- 新增钱包 FAB -->
    <view
      class="asset-fab bl-press-scale"
      role="button"
      tabindex="0"
      aria-label="新增钱包"
      hover-class="asset-fab-hover bl-press-touch"
      hover-start-time="0"
      hover-stay-time="100"
      @tap="showWalletDialog = true"
      @keydown.enter.prevent="showWalletDialog = true"
      @keydown.space.prevent="showWalletDialog = true"
    >
      <text class="asset-fab-plus" aria-hidden="true">+</text>
      <text class="asset-fab-text">新增钱包</text>
    </view>
    <WalletCreateDialog v-model="showWalletDialog" @created="onWalletCreated" />
    </block>
  </view>
</template>

<script>
import { useLedgerStore } from '@/store/ledger'
import { handleError } from '@/utils/error'
import { formatYuan } from '@/utils/format'
import { getAssetSummary, getAssetSummaryScope } from '@/api/wallet'
import { exportBill } from '@/api/bill'
import { useLedgerScopeStore, SCOPE_CURRENT, SCOPE_ALL, SCOPE_IDS } from '@/store/ledgerScope'
import { getSessionGeneration } from '@/utils/authToken'
import WalletCreateDialog from '@/components/WalletCreateDialog.vue'
import DesktopTabNav from '@/components/DesktopTabNav.vue'
import DesktopLedgerPicker from '@/components/DesktopLedgerPicker.vue'
import WalletIcon from '@/components/WalletIcon.vue'

// 债务分组编码（负值/负债场景红字）
const DEBT_GROUP = 6
// 报销/债务/理财 三卡配置：
// - 报销 = type 63（报销账户）余额合计
// - 债务 = type 61（应付款）与 type 62（应收款）分开展示（信用卡 2x 组不混入）
// - 理财 = 分组 4 钱包余额合计
const THREE_CARD_DEFS = [
  { key: 'reimburse', label: '报销', type: 63, tone: 'asset' },
  { key: 'debtPayable', label: '应付款', type: 61, tone: 'debt' },
  { key: 'debtReceivable', label: '应收款', type: 62, tone: 'asset' },
  { key: 'finance', label: '理财', group: 4, tone: 'asset' },
]

export default {
  name: 'AssetIndex',
  components: { WalletCreateDialog, WalletIcon, DesktopTabNav, DesktopLedgerPicker },
  data() {
    return {
      loading: false,
      showWalletDialog: false,
      summary: { totalAsset: 0, totalDebt: 0, netAsset: 0 },
      groups: [],
      expanded: {},
      reqSeq: 0, // 请求序号：旧账本慢响应/旧请求晚到不得覆盖新账本数据
      loadedLedgerId: null, // 当前已展示 groups 归属的账本 id（切账本识别 + 钱包点击归属校验）
      // 查看范围（固定/ALL 只读快照；current 仍走旧单本行为）
      scopeMode: SCOPE_CURRENT,
      scopeIds: [],
      scopeLedgers: [],
      scopeLoading: false,
      scopeError: false,
      scopeInvalid: false,
      scopeEmpty: false,
    }
  },
  computed: {
    currentLedger() {
      return this.ledgerStore.currentLedger
    },
    currentLedgerId() {
      return this.ledgerStore.currentLedgerId
    },
    hasNoWallets() {
      return !this.groups || this.groups.length === 0
    },
    isScopeView() {
      return this.scopeMode !== SCOPE_CURRENT
    },
    // 报销·债务·理财 三卡（从 summary.groups[].wallets[] 计算；BigDecimal JSON 按字符串安全转 Number 仅展示，空值0）
    threeCards() {
      return THREE_CARD_DEFS.map((def) => {
        let total = 0
        let count = 0
        for (const g of this.groups || []) {
          for (const w of g.wallets || []) {
            if (def.type && Number(w.type) === def.type) {
              total += this.toNumber(w.balance)
              count++
            } else if (def.group && Number(g.group) === def.group) {
              total += this.toNumber(w.balance)
              count++
            }
          }
        }
        return { key: def.key, label: def.label, tone: def.tone, value: total, count, group: def.type ? DEBT_GROUP : def.group }
      })
    },
  },
  created() {
    this.ledgerStore = useLedgerStore()
    this.scopeStore = useLedgerScopeStore()
    this.syncActiveScope()
    // 默认展开第一个分组
    this.expanded = {}
  },
  onShow() {
    this.loadData()
  },
  methods: {
    formatYuan, // 将 import 的 formatYuan 注册为方法，否则模板编译为 _ctx.formatYuan 找不到函数，金额节点渲染为空
    // BigDecimal JSON 按字符串安全转 Number；null/undefined/NaN/'' 一律 0
    toNumber(value) {
      const num = Number(value)
      return Number.isNaN(num) ? 0 : num
    },
    // 定位/展开对应钱包组（group=6 债务 或 group=4 理财）；滚动到分组卡位置
    locateGroup(group) {
      if (group === null || group === undefined) return
      this.expanded[group] = true
      const query = uni.createSelectorQuery ? uni.createSelectorQuery() : null
      if (query) {
        query
          .selectAll('.group-card')
          .boundingClientRect()
          .selectViewport()
          .scrollOffset()
          .exec((res) => {
            const rects = res && res[0]
            const offset = res && res[2] && res[2].scrollTop
            if (rects && offset !== undefined) {
              for (const r of rects) {
                // 定位最近的目标分组卡：用 data-group 匹配
                if (r && r.dataset && Number(r.dataset.group) === Number(group)) {
                  uni.pageScrollTo({ scrollTop: offset + r.top - 40, duration: 200 })
                  break
                }
              }
            }
          })
      }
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
      if (request.mode === SCOPE_IDS) return 'SELECTED:' + request.ids.slice().sort().join(',')
      return 'CURRENT:' + (request.ids[0] || '')
    },
    scopeRequestBody(request) {
      if (request.mode === SCOPE_ALL) return { scope: 'ALL' }
      if (request.mode === SCOPE_IDS) return { scope: 'SELECTED', ledgerIds: request.ids.map(String) }
      return null
    },
    sameIdSet(a, b) {
      const left = (a || []).map(String)
      const right = (b || []).map(String)
      if (left.length !== right.length) return false
      const set = new Set(left)
      if (set.size !== left.length) return false
      return right.every((id) => set.has(id))
    },
    onScopeChanged() {
      this.syncActiveScope()
      this.scopeLedgers = []
      this.scopeEmpty = false
      this.scopeInvalid = false
      this.scopeError = false
      this.loadData()
    },
    onLedgerChanged() {
      this.loadData()
    },
    async loadScope() {
      const seq = ++this.reqSeq
      const request = this.activeRequest()
      const key = this.scopeKey(request)
      const gen = getSessionGeneration()
      this.scopeLoading = true
      this.scopeError = false
      this.scopeInvalid = false
      this.scopeEmpty = false
      try {
        const data = (await getAssetSummaryScope(this.scopeRequestBody(request))) || {}
        if (seq !== this.reqSeq
            || key !== this.scopeKey(this.activeRequest())
            || gen !== getSessionGeneration()) return
        if (!Array.isArray(data.ledgerIds) || !Array.isArray(data.ledgers)) {
          throw new Error('资产范围数据无效')
        }
        if (request.mode === SCOPE_IDS && !this.sameIdSet(data.ledgerIds, request.ids)) {
          this.scopeInvalid = true
          this.scopeLedgers = []
          return
        }
        const ids = (data.ledgerIds || []).map(String)
        if (request.mode === SCOPE_ALL && ids.length === 0) {
          this.scopeEmpty = true
          this.scopeLedgers = []
          return
        }
        this.scopeLedgers = data.ledgers || []
      } catch (err) {
        if (seq !== this.reqSeq
            || key !== this.scopeKey(this.activeRequest())
            || gen !== getSessionGeneration()) return
        if (Number(err && err.code) === 1002000005) {
          this.scopeInvalid = true
        } else {
          this.scopeError = true
          handleError(err)
        }
        this.scopeLedgers = []
      } finally {
        if (seq === this.reqSeq) this.scopeLoading = false
      }
    },
    scopeCurrencies(ledger) {
      const list = (ledger && ledger.currencies) || []
      return list.length ? list.join('、') : '币种未确认'
    },
    scopeMoney(value, currency) {
      if (value === null || value === undefined || value === '') return '—'
      const amount = formatYuan(value)
      if (currency === 'CNY') return '¥' + amount
      if (!currency) return '币种未确认 ' + amount
      return currency + ' ' + amount
    },
    scopeWalletMoney(wallet) {
      return this.scopeMoney(wallet && wallet.balance, wallet && wallet.currency)
    },
    async loadData() {
      this.syncActiveScope()
      if (this.isScopeView) return this.loadScope()
      const seq = ++this.reqSeq
      let ledgerId = this.currentLedgerId
      // 账本已切换：立即清空旧账本分组/汇总，避免短暂展示并误点旧钱包（新账本+旧钱包拼接）
      if (this.loadedLedgerId && ledgerId && String(this.loadedLedgerId) !== String(ledgerId)) {
        this.summary = { totalAsset: 0, totalDebt: 0, netAsset: 0 }
        this.groups = []
      }
      this.loading = true
      try {
        if (!ledgerId) {
          await this.ledgerStore.loadLedgerList()
          ledgerId = this.currentLedgerId
          if (!ledgerId) return
          // 等待账本列表期间可能已触发新的 loadData（切账本/刷新）：旧请求不再继续
          if (seq !== this.reqSeq) return
        }
        const data = (await getAssetSummary(ledgerId)) || {}
        // 落盘前校验：序号仍最新且当前账本未变，旧账本慢响应不得覆盖新账本数据
        if (seq !== this.reqSeq || String(this.currentLedgerId) !== String(ledgerId)) return
        this.summary = data
        this.groups = data.groups || []
        this.loadedLedgerId = ledgerId
        // 初始化展开态：默认展开第一个分组
        this.expanded = {}
        if (this.groups.length > 0) {
          const first = this.groups[0].group
          this.expanded[first] = true
        }
      } catch (err) {
        if (seq !== this.reqSeq || String(this.currentLedgerId) !== String(ledgerId)) return
        handleError(err)
      } finally {
        if (seq === this.reqSeq) this.loading = false
      }
    },
    toggleGroup(group) {
      this.expanded[group] = !this.expanded[group]
    },
    isDebtGroup(group) {
      return Number(group) === DEBT_GROUP
    },
    goSwitchLedger() {
      uni.navigateTo({ url: '/pages/ledger/list' })
    },
    goSearch() {
      uni.navigateTo({ url: `/pages/bill/search?ledgerId=${this.currentLedgerId || ''}` })
    },
    // 查看钱包历史账单：复用搜索页（钱包模式）
    // URL 仅传当前 ledgerId、walletId（Snowflake 大 ID 保持字符串，不做 Number 转换）与显示用钱包名称（编码），
    // 不放任何 token/余额/用户备注
    goWalletBills(w) {
      if (!this.currentLedgerId) {
        handleError({ code: -1, msg: '请先选择账本' })
        return
      }
      if (!w || w.id === null || w.id === undefined) return
      // 校验当前展示的钱包确实归属当前账本（防旧账本慢响应错配：新账本+旧钱包拼接跳转）
      if (!this.loadedLedgerId || String(this.loadedLedgerId) !== String(this.currentLedgerId)) {
        handleError({ code: -1, msg: '账本数据加载中，请稍候' })
        return
      }
      const query = [
        'ledgerId=' + encodeURIComponent(this.currentLedgerId),
        'walletId=' + encodeURIComponent(String(w.id)),
        'walletName=' + encodeURIComponent(w.name || '')
      ].join('&')
      uni.navigateTo({ url: '/pages/bill/search?' + query })
    },
    goCalendar() {
      uni.switchTab({ url: '/pages/calendar/index' })
    },
    onMore() {
      uni.showActionSheet({
        itemList: ['导出账单', '周期记账', 'AI识图', '模板记账'],
        success: (res) => {
          const items = ['导出账单', '周期记账', 'AI识图', '模板记账']
          const label = items[res.tapIndex]
          if (label === '导出账单') {
            this.onExport()
          } else if (label === '周期记账') {
            uni.navigateTo({ url: '/pages/recurring/list' })
          } else if (label === 'AI识图') {
            uni.navigateTo({ url: '/pages/ai/ocr' })
          } else if (label === '模板记账') {
            uni.navigateTo({ url: '/pages/bill/add?mode=template' })
          }
        }
      })
    },
    // 导出账单：复用 api/bill 的 exportBill（Blob → a 标签下载）
    onExport() {
      if (!this.currentLedgerId) {
        handleError({ code: -1, msg: '请先选择账本' })
        return
      }
      uni.showLoading({ title: '导出中...' })
      exportBill(this.currentLedgerId)
        .then((res) => {
          // res 为 xlsx Blob（新契约）；兼容历史 { blob } 结构
          const blob = res && res.blob ? res.blob : res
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
        })
        .catch(handleError)
        .finally(() => {
          uni.hideLoading()
        })
    },
    goWallet() {
      uni.navigateTo({ url: '/pages/wallet/list' })
    },
    onWalletCreated() {
      this.loadData().catch(handleError)
    },
  },
}
</script>

<style scoped>
.asset-page {
  min-height: 100vh;
  padding-bottom: calc(220rpx + env(safe-area-inset-bottom));
  background: var(--bg);
  position: relative;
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

/* 卡片 */
.card {
  margin: 20rpx;
  padding: 28rpx;
  background: var(--surface);
  border-radius: 12rpx;
}

/* 汇总卡片 */
.summary-card {
  padding: 36rpx 28rpx;
}

.summary-main {
  display: flex;
  flex-direction: column;
  align-items: center;
  padding-bottom: 24rpx;
  border-bottom: 1rpx solid var(--border);
}

.summary-main-label {
  font-size: 24rpx;
  color: var(--text-tertiary);
}

.summary-main-value {
  margin-top: 12rpx;
  font-size: 64rpx;
  font-weight: bold;
  color: var(--text-primary);
}

.summary-sub {
  display: flex;
  margin-top: 24rpx;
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

/* 报销·债务·理财 三卡 */
.three-card {
  display: flex;
  justify-content: space-between;
  padding: 24rpx 16rpx;
}

.three-item {
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  padding: 12rpx 0;
}

.three-label {
  display: flex;
  align-items: center;
  font-size: 24rpx;
  color: var(--text-tertiary);
}

.three-count {
  margin-left: 6rpx;
  font-size: 20rpx;
  color: var(--text-tertiary);
  background: var(--color-primary-50);
  padding: 2rpx 10rpx;
  border-radius: 999rpx;
}

.three-value {
  margin-top: 10rpx;
  font-size: 32rpx;
  font-weight: bold;
  color: var(--text-primary);
}

/* 分组折叠卡 */
.group-card {
  padding: 0;
}

.group-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 28rpx;
}

.group-title {
  font-size: 30rpx;
  font-weight: bold;
  color: var(--text-primary);
}

.group-right {
  display: flex;
  align-items: center;
}

.group-subtotal {
  font-size: 30rpx;
  color: var(--text-primary);
  margin-right: 12rpx;
}

.group-arrow {
  font-size: 30rpx;
  color: var(--text-secondary);
}

.group-empty {
  padding: 20rpx 28rpx;
  font-size: 26rpx;
  color: var(--text-tertiary);
}

/* 组内钱包行 */
.wallet-row {
  display: flex;
  align-items: center;
  padding: 22rpx 28rpx;
  border-top: 1rpx solid var(--border);
}

/* 钱包行点击态（查看该钱包历史账单） */
.wallet-row-hover {
  background: var(--color-neutral-100);
}

.wallet-icon {
  width: 64rpx;
  height: 64rpx;
  border-radius: 50%;
  background: var(--color-primary-50);
  display: flex;
  align-items: center;
  justify-content: center;
  margin-right: 20rpx;
  flex-shrink: 0;
}

/* 债务分组圆底走语义 token（2026-12-10）：原硬编码 #ffecec/#ff4d4f 在 D 主题前景对背景仅 2.87:1 */
.wallet-icon.debt-icon {
  background: var(--color-danger-100);
  color: var(--color-danger-500);
}

/* D 主题圆底可见性（2026-12-10）：--color-primary-50 (#1A1A1F) 对卡片 surface (#15151A) 仅 1.05:1，
   深色下改用主题内中间灰 --color-secondary-500 (#6E6E7A，≥3:1)；浅色主题与债务红底不变 */
[data-theme="D"] .wallet-icon:not(.debt-icon),
.theme-D .wallet-icon:not(.debt-icon) {
  background: var(--color-secondary-500);
}

.wallet-info {
  flex: 1;
  display: flex;
  align-items: center;
}

.wallet-name {
  font-size: 28rpx;
  color: var(--text-primary);
}

.wallet-type {
  margin-left: 12rpx;
  font-size: 22rpx;
  color: var(--text-tertiary);
}

.wallet-balance {
  font-size: 30rpx;
  color: var(--text-primary);
}

/* 加载/空态 */
.loading {
  padding: 80rpx 0;
  text-align: center;
  color: var(--text-tertiary);
  font-size: 28rpx;
}

.empty {
  display: flex;
  flex-direction: column;
  align-items: center;
  padding: 120rpx 40rpx;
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

.asset-fab {
  position: fixed;
  right: 40rpx;
  bottom: calc(120rpx + env(safe-area-inset-bottom));
  width: 100rpx;
  height: 100rpx;
  border-radius: 50%;
  background: var(--color-primary-500);
  color: var(--text-inverse);
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  box-shadow: 0 6rpx 20rpx rgba(0,122,255,0.4);
}

.asset-fab-hover {
  opacity: 0.85;
}

.asset-fab-plus {
  font-size: 48rpx;
  line-height: 1;
  color: var(--text-inverse);
}

.asset-fab-text {
  margin-top: 4rpx;
  font-size: 18rpx;
  line-height: 1;
  color: var(--text-inverse);
}

/* 查看范围：按账本只读快照；同名钱包按 id 分行，不跨本合计 */
.scope-caption {
  margin: 20rpx 20rpx 0;
  padding: 14rpx 18rpx;
  font-size: 24rpx;
  color: var(--text-tertiary);
  background: var(--surface);
  border-radius: 12rpx;
}

.scope-ledger-card {
  padding: 24rpx;
}

.scope-ledger-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12rpx;
}

.scope-ledger-name {
  font-size: 30rpx;
  font-weight: 600;
  color: var(--text-primary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.scope-currency {
  flex-shrink: 0;
  padding: 2rpx 10rpx;
  border-radius: 9999rpx;
  font-size: 20rpx;
  color: var(--color-primary-600);
  background: var(--color-primary-50);
}

.scope-currency.unavailable {
  color: var(--color-warning-700);
  background: var(--color-warning-100);
}

.scope-total-row {
  display: flex;
  gap: 12rpx;
  margin-top: 18rpx;
}

.scope-total-item {
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 4rpx;
  min-width: 0;
}

.scope-total-label {
  font-size: 22rpx;
  color: var(--text-tertiary);
}

.scope-total-value {
  font-size: 28rpx;
  font-weight: 600;
  color: var(--text-primary);
  word-break: break-all;
}

.scope-unavailable {
  margin-top: 16rpx;
  padding: 12rpx 14rpx;
  border-radius: 8rpx;
  font-size: 24rpx;
  line-height: 1.6;
  color: var(--color-warning-700);
  background: var(--color-warning-100);
}

.scope-group {
  margin-top: 18rpx;
  padding-top: 14rpx;
  border-top: 1rpx solid var(--border);
}

.scope-group-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12rpx;
  font-size: 24rpx;
  color: var(--text-secondary);
}

.scope-group-sub {
  color: var(--text-primary);
  font-weight: 600;
}

.scope-wallet-row {
  display: flex;
  align-items: center;
  padding: 14rpx 0;
  border-bottom: 1rpx solid var(--border);
}

.scope-wallet-row:last-child {
  border-bottom: none;
}

.scope-wallet-row .wallet-balance {
  white-space: nowrap;
}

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

/* #ifdef H5 */
/* 宽屏普通浏览器：资产卡与分组限宽；宽屏分组两列，避免单卡横跨全屏。 */
@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  html:not(.bl-ios-standalone) .asset-toolbar {
    width: calc(100% - 48px);
    max-width: 1108px;
    margin: 12px auto 20px;
    min-height: 48px;
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 24px;
    box-sizing: border-box;
  }
  html:not(.bl-ios-standalone) .asset-toolbar > .dlp-root {
    margin: 0;
    flex: 0 1 auto;
    min-width: 0;
    max-width: calc(100% - 150px);
  }
  html:not(.bl-ios-standalone) .asset-toolbar :deep(.dlp-trigger) {
    max-width: 100%;
  }
  html:not(.bl-ios-standalone) .asset-toolbar :deep(.dlp-value) {
    max-width: min(220px, calc(100vw - 520px));
  }
  html:not(.bl-ios-standalone) .asset-toolbar .top-icons {
    position: static;
    z-index: auto;
    gap: 10px;
    margin-left: auto;
  }
  html:not(.bl-ios-standalone) .asset-toolbar .top-icon {
    width: 38px;
    height: 38px;
    display: inline-flex;
    align-items: center;
    justify-content: center;
  }
  html:not(.bl-ios-standalone) .asset-toolbar :deep(.dlp-menu) {
    width: 330px;
    max-width: calc(100vw - 280px);
    border-radius: 12px;
    box-shadow: var(--shadow-md);
  }
  html:not(.bl-ios-standalone) .summary-card,
  html:not(.bl-ios-standalone) .scope-caption,
  html:not(.bl-ios-standalone) .scope-ledger-card {
    width: calc(100% - 48px);
    max-width: 1108px;
    box-sizing: border-box;
    margin-left: auto;
    margin-right: auto;
  }
  html:not(.bl-ios-standalone) .three-card,
  html:not(.bl-ios-standalone) .group-list,
  html:not(.bl-ios-standalone) .loading,
  html:not(.bl-ios-standalone) .empty,
  html:not(.bl-ios-standalone) .scope-notice {
    max-width: 1080px;
    margin-left: auto;
    margin-right: auto;
  }
  html:not(.bl-ios-standalone) .scope-caption {
    margin-top: 20px;
    margin-bottom: 12px;
  }
  html:not(.bl-ios-standalone) .scope-ledger-card {
    margin-top: 0;
    margin-bottom: 20px;
  }
  html:not(.bl-ios-standalone) .summary-card {
    margin-top: 20px;
    margin-bottom: 20px;
  }
  html:not(.bl-ios-standalone) .three-card {
    margin-top: 0;
    margin-bottom: 20px;
  }
  /* PC 统一字阶：9/10/11px 辅助与徽标 → 12px，30rpx 区块标题/数字 → 16px，净资产 32px → 28px。
     移动端 rpx 原值保持不变。 */
  html:not(.bl-ios-standalone) .asset-page .summary-main-value {
    font-size: var(--pc-font-display);
    line-height: 1.2;
  }
  /* 总资产/负资产：数值 16px 档 → 24px（metric），标签 12px → 13px；净资产 28px 保持 */
  html:not(.bl-ios-standalone) .asset-page .summary-label {
    font-size: var(--pc-font-secondary);
  }
  html:not(.bl-ios-standalone) .asset-page .summary-value {
    font-size: var(--pc-font-metric);
    line-height: 1.2;
    white-space: nowrap;
    font-variant-numeric: tabular-nums;
  }
  html:not(.bl-ios-standalone) .asset-page .group-title,
  html:not(.bl-ios-standalone) .asset-page .group-subtotal,
  html:not(.bl-ios-standalone) .asset-page .wallet-balance,
  html:not(.bl-ios-standalone) .asset-page .scope-ledger-name,
  html:not(.bl-ios-standalone) .asset-page .scope-notice-title {
    font-size: var(--pc-font-card-title);
  }
  html:not(.bl-ios-standalone) .asset-page .three-count,
  html:not(.bl-ios-standalone) .asset-page .scope-currency,
  html:not(.bl-ios-standalone) .asset-page .scope-total-label,
  html:not(.bl-ios-standalone) .asset-page .wallet-type,
  html:not(.bl-ios-standalone) .asset-page .asset-fab-text {
    font-size: var(--pc-font-caption);
  }
  /* PC 钱包图标放大（2026-12-10 第二轮）：圆底 32px→44px、图标 20px→28px；
     图标尺寸经 --asset-wallet-icon 覆盖 WalletIcon 的 rpx 尺寸（移动端仍取 40rpx 回退值，几何不变）；
     纵向内边距同幅略减（22rpx→8px、14rpx→4px），行高只随图标增高，保持垂直居中与行间呼吸。 */
  html:not(.bl-ios-standalone) .asset-page {
    --asset-wallet-icon: 28px;
  }
  html:not(.bl-ios-standalone) .asset-page .wallet-icon {
    width: 44px;
    height: 44px;
  }
  html:not(.bl-ios-standalone) .asset-page .wallet-row {
    padding: 8px 14px;
  }
  html:not(.bl-ios-standalone) .asset-page .scope-wallet-row {
    padding: 4px 0;
  }
}
@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1280px) {
  html:not(.bl-ios-standalone) .group-list {
    display: grid;
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: 16px;
    align-items: start;
  }
  html:not(.bl-ios-standalone) .group-card {
    margin: 0;
  }
}
/* #endif */
</style>
