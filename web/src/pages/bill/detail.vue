<template>
  <view class="detail-page" :class="{ 'detail-page-pc': pcBack }">
    <!-- 宽屏普通浏览器复用固定左栏；仅切换模块时离开，返回仍走本页原 handler -->
    <desktop-tab-nav active="bill" />
    <!-- 顶部：返回 + 标题 + 更多菜单 -->
    <view class="nav-bar">
      <view
        class="nav-back"
        :tabindex="pcBack ? 0 : null"
        hover-class="nav-btn-hover"
        hover-start-time="0"
        hover-stay-time="200"
        role="button"
        aria-label="返回"
        @tap="onBack"
        @keydown="onBackKey"
      >
        <text v-if="!pcBack" class="nav-arrow">‹</text>
        <text v-if="pcBack" class="nav-back-label">← 返回</text>
      </view>
      <text class="nav-title">账单详情</text>
      <view v-if="canWrite" class="nav-more" hover-class="nav-btn-hover" hover-start-time="0" hover-stay-time="200" role="button" aria-label="更多操作" @tap="showMenu = true">
        <text class="nav-more-dot">⋮</text>
      </view>
    </view>

    <view class="detail-body">
      <view v-if="viewOnly && bill" class="readonly-notice">只读查看 · 所属账本：{{ ledgerName }}</view>
      <!-- 更多菜单弹层 -->
      <view v-if="showMenu && canWrite" class="popup-mask" @tap="showMenu = false">
      <view class="popup" @tap.stop>
        <view class="popup-item bl-press-fade" @tap="onEdit" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">编辑</view>
        <view class="popup-item danger bl-press-fade" @tap="onDelete" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">删除</view>
        <view class="popup-cancel bl-press-fade" @tap="showMenu = false" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">取消</view>
      </view>
    </view>

    <!-- 加载中 -->
    <view v-if="loading" class="loading">
      <text>加载中...</text>
    </view>

    <template v-else-if="bill">
      <!-- 头部卡片 -->
      <view class="head-card">
        <view class="head-icon">
          <category-icon :icon="categoryIconName" :name="headTitle" size="80rpx"/>
        </view>
        <text class="head-title">{{ headTitle }}</text>
        <text class="head-amount" :class="amountClass">{{ amountText }}</text>
        <text v-if="bill.isRefund" class="refund-badge">退款记录</text>
      </view>

      <!-- 字段列表 -->
      <view class="field-card">
        <view class="field">
          <text class="field-label">账单日期</text>
          <text class="field-value">{{ formatDate(bill.billTime) }}</text>
        </view>
        <view class="field">
          <text class="field-label">收支账户</text>
          <text class="field-value">{{ walletName }}</text>
        </view>
        <view class="field">
          <text class="field-label">备注</text>
          <text class="field-value">{{ bill.remark || '—' }}</text>
        </view>
        <view class="field" v-if="bill.tags && bill.tags.length">
          <text class="field-label">标签</text>
          <text class="field-value">{{ bill.tags.map((t) => t.name).join('、') }}</text>
        </view>
        <view class="field" v-if="attachments.length">
          <text class="field-label">附件</text>
          <view class="field-attachments">
            <image
              v-for="a in attachments"
              :key="a.id"
              class="attachment-thumb bl-press-fade"
              :src="attachSrc(a)"
              mode="aspectFill"
              @tap="previewAttachment(a)"
            ></image>
          </view>
        </view>
        <view class="field">
          <text class="field-label">不计入预算</text>
          <view class="field-right">
            <switch :checked="bill.excludeFromBudget === 1" :color="switchColor" disabled />
            <text class="field-value">{{ bill.excludeFromBudget === 1 ? '是' : '否' }}</text>
          </view>
        </view>
        <view class="field">
          <text class="field-label">不计入收支</text>
          <view class="field-right">
            <switch :checked="bill.excludeFromStat === 1" :color="switchColor" disabled />
            <text class="field-value">{{ bill.excludeFromStat === 1 ? '是' : '否' }}</text>
          </view>
        </view>
        <view class="field">
          <text class="field-label">所属账本</text>
          <text class="field-value">{{ ledgerName }}</text>
        </view>
        <view class="field">
          <text class="field-label">记录时间</text>
          <text class="field-value">{{ formatDate(bill.createTime) }}</text>
        </view>
        <view class="field">
          <text class="field-label">记录方式</text>
          <text class="field-value">{{ bill.sourceTypeName || '页面添加' }}</text>
        </view>
        <view class="field" v-if="bill.relatedBillId">
          <text class="field-label">关联账单</text>
          <text class="field-value link bl-press-fade" @tap="goRelated(bill.relatedBillId)" v-bl-press-text>#{{ bill.relatedBillId }}</text>
        </view>
      </view>

      <!-- 底部按钮 -->
      <view v-if="canWrite" class="bottom-btns">
        <view
          class="action-btn refund bl-press-fade"
          :class="{ disabled: refundDisabled }"
          @tap="onRefund" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80"
        >
          <text>{{ refundDisabled ? '不可退款' : '退款' }}</text>
        </view>
        <view class="action-btn edit bl-press-fade" @tap="onEdit" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">
          <text>编辑</text>
        </view>
      </view>
      </template>
    </view>
  </view>
</template>

<script>
import { useLedgerStore } from '@/store/ledger'
import { useThemeStore } from '@/store/theme'
import { handleError } from '@/utils/error'
import { formatDate, formatYuan, iconClass } from '@/utils/format'
import { getBill, deleteBill, refundBill, getBillAttachmentList } from '@/api/bill'
import { getWalletList } from '@/api/wallet'
import { getCategoryPage } from '@/api/category'
import { loadAttachmentUrl, revokeAttachmentUrl } from '@/utils/attachment'
import CategoryIcon from '@/components/CategoryIcon.vue'
import DesktopTabNav from '@/components/DesktopTabNav.vue'

// 只用于普通浏览器宽屏业务子页；已安装 PWA / iOS 主屏 / 窄屏保持原返回图标与行为。
function isPcBackMode() {
  if (typeof window === 'undefined') return false
  if (window.navigator && window.navigator.standalone === true) return false
  const matches = (query) => {
    try {
      return !!(window.matchMedia && window.matchMedia(query).matches)
    } catch (e) {
      return false
    }
  }
  if (!matches('(display-mode: browser)')) return false
  if (matches('(display-mode: standalone)')
      || matches('(display-mode: minimal-ui)')
      || matches('(display-mode: fullscreen)')
      || matches('(display-mode: window-controls-overlay)')) {
    return false
  }
  if (!matches('(hover: hover) and (pointer: fine)')) return false
  return window.innerWidth >= 1100
}

export default {
  name: 'BillDetail',
  components: { CategoryIcon, DesktopTabNav },
  data() {
    return {
      id: null,
      readOnly: false,
      loading: false,
      showMenu: false,
      pcBack: false,
      bill: null,
      wallets: [],
      categories: [],
      attachments: [],
      attachmentUrls: {}, // 附件 id -> 受认证加载地址（H5 Object URL / 非 H5 临时路径）
    }
  },
  computed: {
    currentLedgerId() {
      return this.ledgerStore ? this.ledgerStore.currentLedgerId : null
    },
    // 退款按钮：仅「尚未退款的支出(type=1)」可退款；收入/转账/借还/退款记录(type=7)均不可退款
    refundDisabled() {
      const type = this.bill ? this.bill.type : null
      return !this.bill || type !== 1 || this.bill.isRefund === true
    },
    viewOnly() {
      return this.readOnly || (!!this.bill && (!this.bill.ledgerId || !this.currentLedgerId || String(this.bill.ledgerId) !== String(this.currentLedgerId)))
    },
    canWrite() {
      return !!this.bill
        && !!this.bill.ledgerId
        && !!this.currentLedgerId
        && String(this.bill.ledgerId) === String(this.currentLedgerId)
        && !this.loading
        && !this.readOnly
    },
    headTitle() {
      if (!this.bill) return ''
      if (this.bill.type >= 3) {
        return this.specialTitle()
      }
      const c = this.categories.find((x) => x.id === this.bill.categoryId)
      return c ? c.name : '未分类'
    },
    categoryIcon() {
      if (!this.bill || this.bill.type >= 3) return ''
      const c = this.categories.find((x) => x.id === this.bill.categoryId)
      return iconClass(c && c.icon)
    },
    // 分类图标名（彩色 SVG symbol 的 font_class，如 'canyinmeishi'）
    categoryIconName() {
      if (!this.bill || this.bill.type >= 3) return ''
      const c = this.categories.find((x) => x.id === this.bill.categoryId)
      return (c && c.icon) || ''
    },
    amountClass() {
      if (!this.bill) return ''
      if (this.bill.type === 1) return 'expense'
      if (this.bill.type === 2) return 'income'
      return 'transfer'
    },
    amountText() {
      if (!this.bill) return ''
      if (this.bill.type === 1) return '-' + formatYuan(this.bill.amount)
      if (this.bill.type === 2) return '+' + formatYuan(this.bill.amount)
      // 退款记录（type=7）：后端为正数退款模型，展示「退款 +金额」语义，不误显示为普通支出
      if (this.bill.type === 7) return '+退款 ' + formatYuan(this.bill.amount)
      return formatYuan(this.bill.amount)
    },
    walletName() {
      if (!this.bill) return ''
      const w = this.wallets.find((x) => x.id === this.bill.walletId)
      return w ? w.name : `#${this.bill.walletId}`
    },
    ledgerName() {
      if (!this.bill) return ''
      const l = this.ledgerStore ? this.ledgerStore.ledgerList.find((x) => x.id === this.bill.ledgerId) : null
      return l ? l.name : `#${this.bill.ledgerId}`
    },
    // switch 原生组件色，CSS 变量无效，绑定当前主题主色
    switchColor() {
      return themePrimary(this.themeStore ? this.themeStore.theme : 'A')
    },
  },
  created() {
    this.ledgerStore = useLedgerStore()
    this.themeStore = useThemeStore()
  },
  mounted() {
    this.syncPcBack()
    // #ifdef H5
    window.addEventListener('resize', this.syncPcBack)
    // #endif
  },
  beforeUnmount() {
    // #ifdef H5
    window.removeEventListener('resize', this.syncPcBack)
    // #endif
  },
  onLoad(options) {
    // 路由 id 原样按字符串保存/请求，不做数值转换，避免 Snowflake 大 ID 精度丢失
    if (options && options.id) {
      this.id = options.id
    }
    this.readOnly = !!(options && (options.readOnly === '1' || options.readOnly === 'true'))
  },
  onShow() {
    this.loadDetail()
  },
  onUnload() {
    // 销毁页面前释放 H5 附件 Object URL
    Object.keys(this.attachmentUrls).forEach((id) => revokeAttachmentUrl(this.attachmentUrls[id]))
  },
  methods: {
    async loadDetail() {
      if (!this.id) return
      this.loading = true
      this.bill = null
      try {
        if (!this.currentLedgerId) {
          await this.ledgerStore.loadLedgerList()
        }
        await this.loadBill()
        if (this.bill) await this.loadMaps(this.bill.ledgerId)
      } catch (err) {
        handleError(err)
      } finally {
        this.loading = false
      }
    },
    async loadMaps(ledgerId) {
      if (!ledgerId) return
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
    async loadBill() {
      const bill = await getBill(this.id)
      this.bill = bill
      try {
        this.attachments = (await getBillAttachmentList(this.id)) || []
      } catch (e) {
        this.attachments = []
      }
      // 并行受认证加载每个附件可显示地址（<image> 无法带 Authorization，改为 Blob/临时路径）
      const urlMap = {}
      await Promise.all(this.attachments.map(async (a) => {
        try {
          urlMap[a.id] = await loadAttachmentUrl(a.id)
        } catch (e) {
          urlMap[a.id] = ''
        }
      }))
      // 替换旧的 Object URL，避免累积泄漏
      Object.keys(this.attachmentUrls).forEach((id) => revokeAttachmentUrl(this.attachmentUrls[id]))
      this.attachmentUrls = urlMap
    },
    attachSrc(a) {
      return this.attachmentUrls[a.id] || ''
    },
    previewAttachment(a) {
      const src = this.attachSrc(a)
      if (!src) {
        uni.showToast({ title: '附件加载失败', icon: 'none' })
        return
      }
      uni.previewImage({ urls: [src] })
    },
    // 特殊类型标题：3转账「主钱包 → 关联钱包」、4借出「钱包A → 应收款B」、5借入「应付款B → 钱包A」、6还款「钱包A → 应付款B」
    specialTitle() {
      const wallet = this.walletNameOf(this.bill.walletId) || `#${this.bill.walletId}`
      const debt = this.walletNameOf(this.bill.fromWalletId) || `#${this.bill.fromWalletId}`
      if (this.bill.type === 5) {
        return `${debt} → ${wallet}`
      }
      return `${wallet} → ${debt}`
    },
    walletNameOf(id) {
      const w = this.wallets.find((x) => x.id === id)
      return w ? w.name : ''
    },
    syncPcBack() {
      this.pcBack = isPcBackMode()
    },
    onBackKey(e) {
      if (!this.pcBack) return
      if (e.key !== 'Enter' && e.key !== ' ' && e.key !== 'Spacebar') return
      if (e.repeat || e.defaultPrevented || e.altKey || e.ctrlKey || e.metaKey) return
      e.preventDefault()
      this.onBack()
    },
    onBack() {
      uni.navigateBack()
    },
    onEdit() {
      if (!this.canWrite) return
      // 退款记录（type=7）为系统生成、不允许进入普通编辑（后端 REFUND_BILL_UPDATE_DENIED）
      if (this.bill && this.bill.type === 7) {
        uni.showToast({ title: '退款记录不可编辑', icon: 'none' })
        return
      }
      this.showMenu = false
      uni.navigateTo({ url: `/pages/bill/add?id=${this.id}` })
    },
    onDelete() {
      if (!this.canWrite) return
      this.showMenu = false
      uni.showModal({
        title: '提示',
        content: '确定删除该账单吗？',
        success: async (res) => {
          if (!res.confirm || !this.canWrite) return
          try {
            await deleteBill(this.id)
            uni.showToast({ title: '已删除', icon: 'success' })
            setTimeout(() => {
              uni.navigateBack()
            }, 600)
          } catch (err) {
            handleError(err)
          }
        },
      })
    },
    onRefund() {
      if (!this.canWrite) return
      if (this.refundDisabled) {
        uni.showToast({ title: '该账单不可退款', icon: 'none' })
        return
      }
      uni.showModal({
        title: '退款',
        content: `确认对该账单执行退款吗？将自动生成一笔退款记录并加回钱包余额。`,
        success: async (res) => {
          if (!res.confirm || !this.canWrite) return
          try {
            await refundBill(this.id)
            uni.showToast({ title: '退款成功', icon: 'success' })
            setTimeout(() => {
              uni.navigateBack()
            }, 600)
          } catch (err) {
            handleError(err)
          }
        },
      })
    },
    goRelated(relatedId) {
      uni.navigateTo({ url: `/pages/bill/detail?id=${relatedId}${this.viewOnly ? '&readOnly=1' : ''}` })
    },
  },
}

// 主题 → 主色映射（switch 等原生组件色用；与 theme.css --color-primary-500 保持一致）
function themePrimary(theme) {
  if (theme === 'D') return '#5E5CE6'
  if (theme === 'E') return '#F97316'
  if (theme === 'C') return '#8B6F47'
  if (theme === 'B') return '#171717'
  return '#2563EB' // A
}
</script>

<style scoped>
.detail-page {
  min-height: 100vh;
  background: var(--bg);
  padding-bottom: calc(160rpx + env(safe-area-inset-bottom));
}

.readonly-notice {
  max-width: 900rpx;
  margin: 20rpx auto;
  padding: 16rpx 24rpx;
  color: var(--text-secondary);
  background: var(--surface);
  border-radius: 12rpx;
  font-size: 26rpx;
}

/* 顶部导航 */
.nav-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 20rpx 24rpx;
  background: var(--surface);
  position: sticky;
  top: 0;
  z-index: 10;
}

.nav-back {
  width: 64rpx;
  height: 64rpx;
  display: flex;
  align-items: center;
  justify-content: center;
  border-radius: 16rpx;
}

.nav-btn-hover {
  background: var(--color-primary-50);
}

.nav-arrow {
  font-size: 56rpx;
  color: var(--text-primary);
  line-height: 1;
}

.nav-title {
  font-size: 32rpx;
  font-weight: bold;
  color: var(--text-primary);
}

.nav-more {
  width: 64rpx;
  height: 64rpx;
  display: flex;
  align-items: center;
  justify-content: center;
  border-radius: 16rpx;
}

.nav-more-dot {
  font-size: 48rpx;
  color: var(--text-primary);
  line-height: 1;
}

/* 更多菜单弹层 */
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

.popup-item {
  padding: 28rpx 0;
  text-align: center;
  font-size: 32rpx;
  color: var(--text-primary);
  border-bottom: 1rpx solid var(--border);
}

.popup-item.danger {
  color: #ff4d4f;
}

.popup-cancel {
  padding-top: 28rpx;
  text-align: center;
  font-size: 28rpx;
  color: var(--text-tertiary);
}

/* 加载中 */
.loading {
  padding: 120rpx 0;
  text-align: center;
  color: var(--text-tertiary);
  font-size: 28rpx;
}

/* 头部卡片 */
.head-card {
  display: flex;
  flex-direction: column;
  align-items: center;
  margin: 20rpx;
  padding: 48rpx 24rpx;
  background: var(--surface);
  border-radius: 16rpx;
}

.head-icon {
  display: flex;
  align-items: center;
  justify-content: center;
  margin-bottom: 16rpx;
  /* 圆底由 <category-icon> 内部渲染，外容器不再叠加背景 */
}

.head-title {
  font-size: 32rpx;
  color: var(--text-primary);
  margin-bottom: 16rpx;
}

.head-amount {
  font-size: 56rpx;
  font-weight: bold;
}

.head-amount.expense {
  color: #ff4d4f;
}

.head-amount.income {
  color: #07c160;
}

.head-amount.transfer {
  color: var(--color-primary-500);
}

.refund-badge {
  margin-top: 16rpx;
  padding: 6rpx 20rpx;
  font-size: 22rpx;
  color: #ff4d4f;
  background: #fff1f0;
  border-radius: 20rpx;
}

/* 字段列表 */
.field-card {
  margin: 20rpx;
  background: var(--surface);
  border-radius: 16rpx;
  padding: 8rpx 24rpx;
}

.field {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 28rpx 0;
  border-bottom: 1rpx solid var(--border);
}

.field:last-child {
  border-bottom: none;
}

.field-label {
  font-size: 30rpx;
  color: var(--text-secondary);
  flex-shrink: 0;
}

.field-value {
  font-size: 30rpx;
  color: var(--text-primary);
  text-align: right;
}

.field-value.link {
  color: var(--color-primary-500);
}

.field-right {
  display: flex;
  align-items: center;
}

.field-right .field-value {
  margin-left: 8rpx;
}

.field-attachments {
  display: flex;
  flex-wrap: wrap;
  justify-content: flex-end;
}

.attachment-thumb {
  width: 120rpx;
  height: 120rpx;
  margin-left: 12rpx;
  border-radius: 8rpx;
  background: var(--bg);
}

/* 底部按钮 */
.bottom-btns {
  position: fixed;
  left: 0;
  right: 0;
  bottom: 0;
  display: flex;
  padding: 20rpx 24rpx calc(20rpx + env(safe-area-inset-bottom));
  background: var(--surface);
  box-shadow: 0 -2rpx 12rpx rgba(0, 0, 0, 0.05);
}

.action-btn {
  flex: 1;
  padding: 28rpx 0;
  text-align: center;
  border-radius: 12rpx;
  font-size: 32rpx;
  font-weight: bold;
}

.action-btn.refund {
  background: #ff4d4f;
  color: var(--text-inverse);
  margin-right: 20rpx;
}

.action-btn.refund.disabled {
  background: #ccc;
}

.action-btn.edit {
  background: var(--color-primary-500);
  color: var(--text-inverse);
}

/* 宽屏普通浏览器：页头全宽、返回锚点与默认 uni 页头一致；正文仍由 .detail-body 限宽。 */
.detail-page-pc .nav-bar {
  height: 44px;
  padding: 3px;
  box-sizing: border-box;
}
.detail-page-pc .nav-back {
  width: auto;
  height: 38px;
  margin-left: 6px;
  padding: 0 12px;
  border: 1px solid var(--color-primary-200);
  border-radius: 8px;
  gap: 4px;
  box-sizing: border-box;
  color: var(--text-primary);
  background: var(--color-primary-50);
  cursor: pointer;
  -webkit-user-select: none;
  user-select: none;
  transition: background-color 140ms ease, transform 140ms ease;
}
.detail-page-pc .nav-arrow {
  font-size: 15px;
  line-height: 1;
}
.detail-page-pc .nav-back-label {
  font-size: 16px;
  font-weight: 500;
  line-height: 1;
  white-space: nowrap;
}
.detail-page-pc .nav-title {
  position: absolute;
  left: 50%;
  top: 50%;
  max-width: calc(100% - 200px);
  transform: translate(-50%, -50%);
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
}
.detail-page-pc .nav-back:active {
  background: var(--color-primary-200);
  transform: scale(0.97);
}
.detail-page-pc .nav-back:focus-visible {
  outline: 2px solid var(--text-primary);
  outline-offset: 2px;
}
@media (hover: hover) and (pointer: fine) {
  .detail-page-pc .nav-back:not(:active):hover {
    background: var(--color-primary-100);
  }
}
@media (prefers-reduced-motion: reduce) {
  .detail-page-pc .nav-back {
    transition: none;
  }
  .detail-page-pc .nav-back:active {
    transform: none;
  }
}

/* #ifdef H5 */
/* 宽屏普通浏览器：详情内容限宽居中，底部操作条同步限宽；弹层/返回/删除逻辑不变。 */
@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  html:not(.bl-ios-standalone) .detail-body {
    max-width: 800px;
    margin: 0 auto;
  }
  html:not(.bl-ios-standalone) .bottom-btns {
    max-width: 800px;
    margin: 0 auto;
  }
}
/* 宽屏普通浏览器：复用 DesktopTabNav 固定左栏（同一 1100 + fine 门控由组件与根类保证）。
   页头/正文/底栏/更多弹层整体让位左栏宽度，只改本页局部样式，不动全局 shell。 */
@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  html.bl-desktop-mode .detail-page {
    padding-left: var(--bl-desktop-nav-width, 216px);
    box-sizing: border-box;
  }
  html.bl-desktop-mode .bottom-btns {
    left: var(--bl-desktop-nav-width, 216px);
  }
  html.bl-desktop-mode .popup-mask {
    left: var(--bl-desktop-nav-width, 216px);
  }
}
/* #endif */

@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  /* PC 二级页字阶（2026-12-09） */

.head-title { font-size: var(--pc-font-card-title); }
.field-label, .field-value, .popup-cancel { font-size: var(--pc-font-body); }
.action-btn, .popup-item { font-size: var(--pc-font-card-title); }
.refund-badge { font-size: var(--pc-font-caption); }
}
</style>
