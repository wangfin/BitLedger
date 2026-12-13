<template>
  <view class="wallet-page">
    <!-- 宽屏普通浏览器复用固定左栏；钱包归「资产」，切换只跳原有 tab -->
    <desktop-tab-nav active="asset" />
    <!-- 账本栏 + 资产总览入口 -->
    <view class="asset-entry bl-press-fade" @tap="goAsset" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">
      <text class="asset-entry-label">资产总览</text>
      <text class="asset-entry-arrow">›</text>
    </view>
    <view class="ledger-bar">
      <text class="ledger-name">{{ currentLedger ? currentLedger.name : '请选择账本' }}</text>
    </view>

    <!-- 加载中 -->
    <view v-if="loading" class="loading">
      <text>加载中...</text>
    </view>

    <!-- 空态 -->
    <view v-else-if="wallets.length === 0" class="empty">
      <text>暂无钱包，请点击右上角"新增"创建</text>
    </view>

    <!-- 钱包列表 -->
    <view v-else class="list">
      <view
        v-for="item in wallets"
        :key="item.id"
        class="wallet-item bl-press-fade"
        @tap="onEdit(item)"
        @longpress="onDelete(item)" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80"
      >
        <view class="wallet-icon">
          <wallet-icon :type="item.type" :icon="item.icon" :name="item.name" size="36rpx" />
        </view>
        <view class="wallet-info">
          <view class="wallet-name">
            <text>{{ item.name }}</text>
            <text class="wallet-type">{{ getTypeName(item.type) }}</text>
          </view>
          <text v-if="item.status === 1" class="wallet-status">已停用</text>
        </view>
        <view class="wallet-balance">¥{{ formatYuan(item.balance) }}</view>
      </view>
    </view>

    <!-- 新增按钮 -->
    <view class="add-btn bl-press-scale" role="button" tabindex="0" aria-label="新增钱包" @tap="onAdd" @keydown.enter.prevent="onAdd" @keydown.space.prevent="onAdd" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">
      <text>新增钱包</text>
    </view>

    <!-- 新增/编辑弹层 -->
    <view v-if="showModal" class="modal-mask" @tap="closeModal">
      <view class="modal" @tap.stop>
        <view class="modal-title">{{ isEdit ? '编辑钱包' : '新增钱包' }}</view>
        <view class="modal-field">
          <text class="modal-label">名称</text>
          <input class="modal-input" v-model="form.name" placeholder="请输入钱包名称" />
        </view>
        <view class="modal-field column">
          <text class="modal-label">类型</text>
          <view class="modal-picker-wrap" :class="{ disabled: saving }">
            <WalletTypePicker class="modal-picker" v-model="form.type" />
          </view>
        </view>
        <view class="modal-field">
          <text class="modal-label">初始余额</text>
          <input class="modal-input" type="digit" v-model="form.balance" placeholder="0.00" />
        </view>
        <view class="modal-actions">
          <view class="modal-btn cancel bl-press-fade" :class="{ disabled: saving }" @tap="closeModal" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">取消</view>
          <view class="modal-btn confirm bl-press-scale" role="button" tabindex="0" :aria-disabled="saving" aria-label="保存钱包" :class="{ disabled: saving }" @tap="onSave" @keydown.enter.prevent="onSave" @keydown.space.prevent="onSave" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">{{ saving ? '保存中…' : '保存' }}</view>
        </view>
      </view>
    </view>
  </view>
</template>

<script>
import { useLedgerStore } from '@/store/ledger'
import { handleError } from '@/utils/error'
import { formatYuan } from '@/utils/format'
import { getTypeName } from '@/utils/walletType'
import { getWalletList, getWallet, createWallet, updateWallet, deleteWallet } from '@/api/wallet'
import WalletTypePicker from '@/components/WalletTypePicker.vue'
import WalletIcon from '@/components/WalletIcon.vue'
import DesktopTabNav from '@/components/DesktopTabNav.vue'

export default {
  name: 'WalletList',
  components: { WalletTypePicker, WalletIcon, DesktopTabNav },
  data() {
    return {
      loading: false,
      saving: false,
      wallets: [],
      showModal: false,
      isEdit: false,
      editId: null,
      form: {
        name: '',
        type: 11,
        balance: '',
      },
    }
  },
  computed: {
    currentLedger() {
      return this.ledgerStore.currentLedger
    },
    currentLedgerId() {
      return this.ledgerStore.currentLedgerId
    },
  },
  created() {
    this.ledgerStore = useLedgerStore()
  },
  onShow() {
    this.loadData()
  },
  methods: {
    formatYuan,
    getTypeName,
    async loadData() {
      this.loading = true
      try {
        if (!this.currentLedgerId) {
          await this.ledgerStore.loadLedgerList()
        }
        if (!this.currentLedgerId) return
        const wallets = await getWalletList(this.currentLedgerId)
        this.wallets = wallets || []
      } catch (err) {
        handleError(err)
      } finally {
        this.loading = false
      }
    },
    onAdd() {
      if (this.saving) return
      this.isEdit = false
      this.editId = null
      this.form = { name: '', type: 11, balance: '' }
      this.showModal = true
    },
    async onEdit(item) {
      if (this.saving) return
      try {
        const w = await getWallet(item.id)
        if (!w) return
        this.isEdit = true
        this.editId = item.id
        this.form = {
          name: w.name || '',
          type: w.type || 11,
          balance: w.balance !== null && w.balance !== undefined ? String(w.balance) : '',
        }
        this.showModal = true
      } catch (err) {
        handleError(err)
      }
    },
    closeModal() {
      if (this.saving) return
      this.showModal = false
    },
    async onSave() {
      if (this.saving) return
      if (!this.form.name) {
        uni.showToast({ title: '请输入名称', icon: 'none' })
        return
      }
      const payload = {
        ledgerId: this.currentLedgerId,
        name: this.form.name,
        type: this.form.type,
        balance: this.form.balance !== '' ? Number(this.form.balance) : 0,
        currency: 'CNY',
        status: 0,
      }
      this.saving = true
      try {
        if (this.isEdit) {
          await updateWallet({ id: this.editId, ...payload })
        } else {
          await createWallet(payload)
        }
        this.showModal = false
        uni.showToast({ title: '保存成功', icon: 'success' })
        this.loadData().catch(handleError)
      } catch (err) {
        handleError(err)
      } finally {
        this.saving = false
      }
    },
    onDelete(item) {
      uni.showModal({
        title: '提示',
        content: '确定删除该钱包吗？',
        success: async (res) => {
          if (!res.confirm) return
          try {
            await deleteWallet(item.id)
            uni.showToast({ title: '已删除', icon: 'success' })
            this.wallets = this.wallets.filter((w) => w.id !== item.id)
          } catch (err) {
            handleError(err)
          }
        },
      })
    },
    goAsset() {
      uni.navigateTo({ url: '/pages/asset/index' })
    },
  },
}
</script>

<style scoped>
.wallet-page {
  min-height: 100vh;
  padding: 20rpx;
  padding-bottom: 160rpx;
  background: var(--bg);
}

.ledger-bar {
  padding: 20rpx 8rpx 24rpx;
}

.asset-entry {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 8rpx;
  padding: 24rpx 28rpx;
  background: var(--surface);
  border-radius: 12rpx;
}

.asset-entry-label {
  font-size: 28rpx;
  color: var(--text-primary);
}

.asset-entry-arrow {
  font-size: 30rpx;
  color: var(--text-secondary);
}

.ledger-name {
  font-size: 34rpx;
  font-weight: bold;
  color: var(--text-primary);
}

.loading,
.empty {
  padding: 80rpx 0;
  text-align: center;
  color: var(--text-tertiary);
  font-size: 28rpx;
}

.list {
  background: var(--surface);
  border-radius: 12rpx;
}

.wallet-item {
  display: flex;
  align-items: center;
  padding: 28rpx;
  border-bottom: 1rpx solid var(--border);
}

.wallet-item:last-child {
  border-bottom: none;
}

.wallet-icon {
  width: 72rpx;
  height: 72rpx;
  border-radius: 50%;
  background: var(--color-primary-50);
  display: flex;
  align-items: center;
  justify-content: center;
  margin-right: 20rpx;
  flex-shrink: 0;
}

/* D 主题圆底可见性（2026-12-10）：--color-primary-50 (#1A1A1F) 对卡片 surface (#15151A) 仅 1.05:1，
   深色下改用主题内中间灰 --color-secondary-500 (#6E6E7A，≥3:1)；浅色主题不变 */
[data-theme="D"] .wallet-icon,
.theme-D .wallet-icon {
  background: var(--color-secondary-500);
}

.wallet-info {
  flex: 1;
}

.wallet-name {
  display: flex;
  align-items: center;
  font-size: 30rpx;
  color: var(--text-primary);
}

.wallet-type {
  margin-left: 12rpx;
  font-size: 22rpx;
  color: var(--text-tertiary);
}

.wallet-status {
  display: block;
  margin-top: 4rpx;
  font-size: 22rpx;
  color: #ff4d4f;
}

.wallet-balance {
  font-size: 32rpx;
  font-weight: bold;
  color: var(--text-primary);
}

.add-btn {
  margin-top: 40rpx;
  padding: 28rpx 0;
  text-align: center;
  background: var(--color-primary-500);
  border-radius: 12rpx;
  color: var(--text-inverse);
  font-size: 32rpx;
  font-weight: bold;
}

/* 弹层 */
.modal-mask {
  position: fixed;
  top: 0;
  left: 0;
  right: 0;
  bottom: 0;
  background: rgba(0, 0, 0, 0.4);
  display: flex;
  align-items: center;
  justify-content: center;
  z-index: 100;
}

.modal {
  width: 680rpx;
  max-height: 80vh;
  overflow-y: auto;
  background: var(--surface);
  border-radius: 16rpx;
  padding: 30rpx;
}

.modal-title {
  font-size: 32rpx;
  font-weight: bold;
  color: var(--text-primary);
  text-align: center;
  margin-bottom: 24rpx;
}

.modal-field {
  display: flex;
  align-items: center;
  padding: 20rpx 0;
  border-bottom: 1rpx solid var(--border);
}

.modal-field.column {
  display: block;
}

.modal-field.column .modal-label {
  width: auto;
  display: block;
  margin-bottom: 12rpx;
}

.modal-field .modal-picker {
  width: 100%;
}

.modal-picker-wrap.disabled {
  pointer-events: none;
}

.modal-label {
  width: 160rpx;
  font-size: 28rpx;
  color: var(--text-primary);
}

.modal-input {
  flex: 1;
  font-size: 28rpx;
  color: #0066cc;
  text-align: right;
}

.modal-actions {
  display: flex;
  margin-top: 30rpx;
}

.modal-btn {
  flex: 1;
  text-align: center;
  padding: 20rpx 0;
  border-radius: 8rpx;
  font-size: 30rpx;
}

.modal-btn.cancel {
  background: var(--bg);
  color: var(--text-secondary);
  margin-right: 20rpx;
}

.modal-btn.confirm {
  background: var(--color-primary-500);
  color: var(--text-inverse);
}

.modal-btn.disabled {
  pointer-events: none;
}

.modal-btn.cancel.disabled {
  background: var(--color-secondary-100);
  color: var(--text-tertiary);
}

.modal-btn.confirm.disabled {
  background: var(--color-primary-300);
  color: var(--text-inverse);
}

/* #ifdef H5 */
/* 宽屏普通浏览器：列表限宽；宽屏两列卡片，编辑/删除/长按与余额展示不变。 */
@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  html:not(.bl-ios-standalone) .wallet-page {
    max-width: 1100px;
    margin: 0 auto;
    padding: 24px;
  }
}
@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1280px) {
  html:not(.bl-ios-standalone) .list {
    display: grid;
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: 16px;
    background: transparent;
    border-radius: 0;
  }
  html:not(.bl-ios-standalone) .wallet-item,
  html:not(.bl-ios-standalone) .wallet-item:last-child {
    background: var(--surface);
    border: 1px solid var(--border);
    border-radius: 12px;
  }
  html:not(.bl-ios-standalone) .add-btn {
    width: calc(50% - 8px);
  }
}
/* #endif */

@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  /* PC 二级页字阶（2026-12-09） */

.ledger-name { font-size: var(--pc-font-card-title); }
.wallet-name { font-size: var(--pc-font-body); }
.wallet-type, .wallet-status { font-size: var(--pc-font-caption); }
.modal-btn { font-size: var(--pc-font-body); }
}

/* 宽屏普通浏览器：复用 DesktopTabNav 固定左栏，仅让本页根节点右移出左栏。 */
@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  html.bl-desktop-mode .wallet-page {
    padding-left: var(--bl-desktop-nav-width, 216px);
    box-sizing: border-box;
  }
  /* 全屏浮层需盖住固定左栏，避免外侧点击落到导航；保持在原生头(998)/系统弹层之下。 */
  html.bl-desktop-mode .modal-mask {
    z-index: 950;
  }
}
</style>