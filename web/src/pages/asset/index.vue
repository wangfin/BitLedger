<template>
  <view class="asset-page">
    <!-- 顶部：当前账本 → 点击切换 -->
    <view class="ledger-bar" @tap="goSwitchLedger">
      <text class="ledger-name">{{ currentLedger ? currentLedger.name : '请选择账本' }}</text>
      <text class="ledger-arrow">›</text>
    </view>

    <!-- 顶栏右侧操作：搜索 / 日历 / 更多 -->
    <view class="top-icons">
      <text class="iconfont icon-lishichaxun top-icon" @tap="goSearch"></text>
      <text class="iconfont icon-yue top-icon" @tap="goCalendar"></text>
      <text class="iconfont icon-gengduo top-icon" @tap="onMore"></text>
    </view>

    <!-- 加载中 -->
    <view v-if="loading" class="loading">
      <text>加载中...</text>
    </view>

    <block v-else>
      <!-- 无钱包空态 -->
      <view v-if="hasNoWallets" class="empty">
        <text class="empty-title">暂无钱包</text>
        <text class="empty-tip">去添加钱包，查看你的资产概览</text>
        <view class="empty-btn" @tap="goWallet">去添加钱包</view>
      </view>

      <block v-else>
        <!-- 汇总卡片 -->
        <view class="card summary-card">
          <view class="summary-main">
            <text class="summary-main-label">净资产</text>
            <text class="summary-main-value">{{ formatYuan(summary.netAsset) }}</text>
          </view>
          <view class="summary-sub">
            <view class="summary-item">
              <text class="summary-label">总资产</text>
              <text class="summary-value asset">{{ formatYuan(summary.totalAsset) }}</text>
            </view>
            <view class="summary-item">
              <text class="summary-label">负资产</text>
              <text class="summary-value debt">{{ formatYuan(summary.totalDebt) }}</text>
            </view>
          </view>
        </view>

        <!-- 报销·债务·理财 三卡：从 summary.groups[].wallets[] 计算（BigDecimal JSON 按字符串安全转 Number 仅展示，空值0） -->
        <view class="card three-card" v-if="threeCards.length > 0">
          <view class="three-item" v-for="c in threeCards" :key="c.key" @tap="locateGroup(c.group)">
            <view class="three-label">
              <text>{{ c.label }}</text>
              <text v-if="c.count > 0" class="three-count">{{ c.count }}个</text>
            </view>
            <text class="three-value" :class="c.tone">{{ formatYuan(c.value) }}</text>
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
            <view class="group-header" @tap="toggleGroup(g.group)">
              <text class="group-title">{{ g.groupName }}</text>
              <view class="group-right">
                <text class="group-subtotal">{{ formatYuan(g.subtotal) }}</text>
                <text class="group-arrow">{{ expanded[g.group] ? '▾' : '▸' }}</text>
              </view>
            </view>
            <block v-if="expanded[g.group]">
              <view v-if="g.wallets.length === 0" class="group-empty">暂无钱包</view>
              <view v-for="w in g.wallets" :key="w.id" class="wallet-row">
                <view class="wallet-icon" :class="{ 'debt-icon': isDebtGroup(g.group) }">
                  <category-icon :icon="w.icon || ''" :name="w.name" bare size="40rpx"/>
                </view>
                <view class="wallet-info">
                  <text class="wallet-name">{{ w.name }}</text>
                  <text class="wallet-type">{{ w.typeName }}</text>
                </view>
                <text class="wallet-balance" :class="{ 'debt': isDebtGroup(g.group) && Number(w.balance) < 0 }">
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
      class="asset-fab"
      role="button"
      aria-label="新增钱包"
      hover-class="asset-fab-hover"
      hover-start-time="0"
      hover-stay-time="100"
      @tap="showWalletDialog = true"
    >
      <text class="asset-fab-plus" aria-hidden="true">+</text>
      <text class="asset-fab-text">新增钱包</text>
    </view>
    <WalletCreateDialog v-model="showWalletDialog" @created="onWalletCreated" />
  </view>
</template>

<script>
import { useLedgerStore } from '@/store/ledger'
import { handleError } from '@/utils/error'
import { formatYuan } from '@/utils/format'
import { getAssetSummary } from '@/api/wallet'
import { exportBill } from '@/api/bill'
import WalletCreateDialog from '@/components/WalletCreateDialog.vue'
import CategoryIcon from '@/components/CategoryIcon.vue'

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
  components: { WalletCreateDialog, CategoryIcon },
  data() {
    return {
      loading: false,
      showWalletDialog: false,
      summary: { totalAsset: 0, totalDebt: 0, netAsset: 0 },
      groups: [],
      expanded: {},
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
    // 默认展开第一个分组
    this.expanded = {}
  },
  onShow() {
    this.loadData()
  },
  methods: {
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
    async loadData() {
      this.loading = true
      try {
        if (!this.currentLedgerId) {
          await this.ledgerStore.loadLedgerList()
        }
        if (!this.currentLedgerId) return
        const data = (await getAssetSummary(this.currentLedgerId)) || {}
        this.summary = data
        this.groups = data.groups || []
        // 初始化展开态：默认展开第一个分组
        this.expanded = {}
        if (this.groups.length > 0) {
          const first = this.groups[0].group
          this.expanded[first] = true
        }
      } catch (err) {
        handleError(err)
      } finally {
        this.loading = false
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

.summary-value.asset {
  color: #07c160;
}

.summary-value.debt {
  color: #ff4d4f;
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

.three-value.asset {
  color: #07c160;
}

.three-value.debt {
  color: #ff4d4f;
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

.wallet-icon {
  width: 64rpx;
  height: 64rpx;
  border-radius: 50%;
  background: var(--color-primary-50);
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 32rpx;
  color: var(--color-primary-500);
  margin-right: 20rpx;
  flex-shrink: 0;
}

.wallet-icon.debt-icon {
  background: #ffecec;
  color: #ff4d4f;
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

.wallet-balance.debt {
  color: #ff4d4f;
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
</style>