<template>
  <view class="detail-page">
    <!-- 顶部：返回 + 标题 + 更多菜单 -->
    <view class="nav-bar">
      <view class="nav-back" hover-class="nav-btn-hover" hover-start-time="0" hover-stay-time="200" role="button" aria-label="返回" @tap="onBack">
        <text class="nav-arrow">‹</text>
      </view>
      <text class="nav-title">账单详情</text>
      <view class="nav-more" hover-class="nav-btn-hover" hover-start-time="0" hover-stay-time="200" role="button" aria-label="更多操作" @tap="showMenu = true">
        <text class="nav-more-dot">⋮</text>
      </view>
    </view>

    <!-- 更多菜单弹层 -->
    <view v-if="showMenu" class="popup-mask" @tap="showMenu = false">
      <view class="popup" @tap.stop>
        <view class="popup-item" @tap="onEdit">编辑</view>
        <view class="popup-item danger" @tap="onDelete">删除</view>
        <view class="popup-cancel" @tap="showMenu = false">取消</view>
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
              class="attachment-thumb"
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
          <text class="field-value link" @tap="goRelated(bill.relatedBillId)">#{{ bill.relatedBillId }}</text>
        </view>
      </view>

      <!-- 底部按钮 -->
      <view class="bottom-btns">
        <view
          class="action-btn refund"
          :class="{ disabled: refundDisabled }"
          @tap="onRefund"
        >
          <text>{{ refundDisabled ? '不可退款' : '退款' }}</text>
        </view>
        <view class="action-btn edit" @tap="onEdit">
          <text>编辑</text>
        </view>
      </view>
    </template>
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

export default {
  name: 'BillDetail',
  components: { CategoryIcon },
  data() {
    return {
      id: null,
      loading: false,
      showMenu: false,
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
  onLoad(options) {
    // 路由 id 原样按字符串保存/请求，不做数值转换，避免 Snowflake 大 ID 精度丢失
    if (options && options.id) {
      this.id = options.id
    }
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
      try {
        if (!this.currentLedgerId) {
          await this.ledgerStore.loadLedgerList()
        }
        await Promise.all([this.loadMaps(), this.loadBill()])
      } catch (err) {
        handleError(err)
      } finally {
        this.loading = false
      }
    },
    async loadMaps() {
      const ledgerId = this.currentLedgerId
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
    onBack() {
      uni.navigateBack()
    },
    onEdit() {
      // 退款记录（type=7）为系统生成、不允许进入普通编辑（后端 REFUND_BILL_UPDATE_DENIED）
      if (this.bill && this.bill.type === 7) {
        uni.showToast({ title: '退款记录不可编辑', icon: 'none' })
        return
      }
      this.showMenu = false
      uni.navigateTo({ url: `/pages/bill/add?id=${this.id}` })
    },
    onDelete() {
      this.showMenu = false
      uni.showModal({
        title: '提示',
        content: '确定删除该账单吗？',
        success: async (res) => {
          if (!res.confirm) return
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
      if (this.refundDisabled) {
        uni.showToast({ title: '该账单不可退款', icon: 'none' })
        return
      }
      uni.showModal({
        title: '退款',
        content: `确认对该账单执行退款吗？将自动生成一笔退款记录并加回钱包余额。`,
        success: async (res) => {
          if (!res.confirm) return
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
      uni.navigateTo({ url: `/pages/bill/detail?id=${relatedId}` })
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
</style>
