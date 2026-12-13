<template>
  <view class="wl-page">
    <!-- 宽屏普通浏览器复用固定左栏；愿望清单归「我的」，切换只跳原有 tab -->
    <desktop-tab-nav active="mine" />
    <!-- 账本栏 -->
    <view class="ledger-bar">
      <text class="ledger-name">{{ currentLedger ? currentLedger.name : '请选择账本' }}</text>
    </view>

    <!-- 加载中 -->
    <view v-if="loading" class="loading">
      <text>加载中...</text>
    </view>

    <!-- 空态 -->
    <view v-else-if="wishlists.length === 0" class="empty">
      <text>还没有愿望，点击下方"新增愿望"创建</text>
    </view>

    <!-- 愿望列表 -->
    <view v-else class="list">
      <view v-for="item in wishlists" :key="item.id" class="wl-item">
        <view class="wl-left">
          <view class="wl-title-row">
            <text class="wl-title">{{ item.name }}</text>
            <text v-if="item.completed" class="done-badge">已完成</text>
          </view>
          <view class="progress-wrap">
            <view class="progress-track">
              <view
                class="progress-bar"
                :class="barColorClass(item.ratio)"
                :style="{ width: barPercent(item.ratio) }"
              ></view>
            </view>
            <text class="progress-ratio">{{ ratioText(item.ratio) }}</text>
          </view>
          <view class="wl-amounts">
            <text>目标 {{ formatYuan(item.targetAmount) }}</text>
            <text>已存 {{ formatYuan(item.savedAmount) }}</text>
            <text :class="item.remainAmount < 0 ? 'over-text' : ''">剩余 {{ formatYuan(item.remainAmount) }}</text>
          </view>
          <text v-if="item.deadline" class="wl-deadline">截止 {{ item.deadline }}</text>
          <text v-if="item.remark" class="wl-remark">{{ item.remark }}</text>
        </view>
        <view class="wl-actions">
          <text class="action-btn bl-press-fade" @tap="openSave(item)" v-bl-press-text>存一笔</text>
          <text class="action-btn bl-press-fade" @tap="onEdit(item)" v-bl-press-text>编辑</text>
          <text class="action-btn danger bl-press-fade" @tap="onDelete(item)" v-bl-press-text>删除</text>
        </view>
      </view>
    </view>

    <!-- 新增按钮 -->
    <view class="add-btn bl-press-scale" role="button" tabindex="0" aria-label="新增愿望" @tap="onAdd" @keydown.enter.prevent="onAdd" @keydown.space.prevent="onAdd" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">
      <text>新增愿望</text>
    </view>

    <!-- 新增/编辑弹层 -->
    <view v-if="showModal" class="modal-mask" @tap="closeModal">
      <view class="modal" @tap.stop>
        <view class="modal-title">{{ isEdit ? '编辑愿望' : '新增愿望' }}</view>
        <view class="modal-field">
          <text class="modal-label">名称</text>
          <input class="modal-input" v-model="form.name" placeholder="请输入愿望名称" maxlength="64" />
        </view>
        <view class="modal-field">
          <text class="modal-label">目标金额</text>
          <input class="modal-input" type="digit" v-model="form.targetAmount" placeholder="0.00" />
        </view>
        <view class="modal-field">
          <text class="modal-label">截止日期</text>
          <picker mode="date" :disabled="saving" @change="onDeadlinePick">
            <view class="modal-input">{{ form.deadline || '选填' }} ▾</view>
          </picker>
        </view>
        <view class="modal-field">
          <text class="modal-label">备注</text>
          <input class="modal-input" v-model="form.remark" placeholder="选填" maxlength="255" />
        </view>
        <view class="modal-actions">
          <view class="modal-btn cancel bl-press-fade" :class="{ disabled: saving }" @tap="closeModal" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">取消</view>
          <view class="modal-btn confirm bl-press-scale" role="button" tabindex="0" :aria-disabled="saving" aria-label="保存愿望" :class="{ disabled: saving }" @tap="onSave" @keydown.enter.prevent="onSave" @keydown.space.prevent="onSave" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">{{ saving ? '保存中…' : '保存' }}</view>
        </view>
      </view>
    </view>

    <!-- 存一笔/取一笔弹层 -->
    <view v-if="showSave" class="modal-mask" @tap="closeSave">
      <view class="modal" @tap.stop>
        <view class="modal-title">为「{{ saveTarget.name }}」存一笔</view>
        <view class="save-hint">当前已存 {{ formatYuan(saveTarget.savedAmount) }} / 目标 {{ formatYuan(saveTarget.targetAmount) }}</view>
        <view class="modal-field">
          <text class="modal-label">金额</text>
          <input class="modal-input" type="digit" v-model="saveAmount" placeholder="正数存入、负数取出" />
        </view>
        <view class="modal-actions">
          <view class="modal-btn cancel bl-press-fade" :class="{ disabled: amountSaving }" @tap="closeSave" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">取消</view>
          <view class="modal-btn confirm bl-press-scale" role="button" tabindex="0" :aria-disabled="amountSaving" aria-label="确认存入金额" :class="{ disabled: amountSaving }" @tap="onSaveAmount" @keydown.enter.prevent="onSaveAmount" @keydown.space.prevent="onSaveAmount" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">{{ amountSaving ? '处理中…' : '确认' }}</view>
        </view>
      </view>
    </view>
  </view>
</template>

<script>
import { useLedgerStore } from '@/store/ledger'
import { handleError } from '@/utils/error'
import { formatYuan } from '@/utils/format'
import { getWishlistList, createWishlist, updateWishlist, deleteWishlist, saveWishlist } from '@/api/wishlist'
import DesktopTabNav from '@/components/DesktopTabNav.vue'

export default {
  name: 'WishlistList',
  components: { DesktopTabNav },
  data() {
    return {
      loading: false,
      wishlists: [],
      showModal: false,
      isEdit: false,
      editId: null,
      saving: false,
      form: {
        name: '',
        targetAmount: '',
        deadline: '',
        remark: '',
      },
      showSave: false,
      saveTarget: null,
      saveAmount: '',
      amountSaving: false,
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
    async loadData() {
      this.loading = true
      try {
        if (!this.currentLedgerId) {
          await this.ledgerStore.loadLedgerList()
        }
        if (!this.currentLedgerId) return
        this.wishlists = (await getWishlistList(this.currentLedgerId)) || []
      } catch (err) {
        handleError(err)
      } finally {
        this.loading = false
      }
    },
    // 进度条宽度百分比（封顶 100%，超存仍显示 100%）
    barPercent(ratio) {
      const num = Number(ratio)
      if (!num || Number.isNaN(num)) return '0%'
      const capped = Math.min(num, 1)
      return Math.round(capped * 100) + '%'
    },
    // 进度条三态色（同预算页）
    barColorClass(ratio) {
      const num = Number(ratio)
      if (num >= 0.8) return 'orange'
      if (num >= 0.5) return 'blue'
      return 'gray'
    },
    ratioText(ratio) {
      const num = Number(ratio)
      if (!num || Number.isNaN(num)) return '0%'
      return Math.round(num * 100) + '%'
    },
    onAdd() {
      if (this.saving) return
      this.isEdit = false
      this.editId = null
      this.form = { name: '', targetAmount: '', deadline: '', remark: '' }
      this.showModal = true
    },
    onEdit(item) {
      if (this.saving) return
      this.isEdit = true
      this.editId = item.id
      this.form = {
        name: item.name,
        targetAmount: item.targetAmount || '',
        deadline: item.deadline || '',
        remark: item.remark || '',
      }
      this.showModal = true
    },
    onDeadlinePick(e) {
      this.form.deadline = e.detail.value
    },
    closeModal() {
      if (this.saving) return
      this.showModal = false
    },
    async onSave() {
      if (this.saving) return
      if (!this.form.name) {
        uni.showToast({ title: '请输入愿望名称', icon: 'none' })
        return
      }
      if (!this.form.targetAmount || Number(this.form.targetAmount) <= 0) {
        uni.showToast({ title: '请输入正确的目标金额', icon: 'none' })
        return
      }
      const payload = {
        ledgerId: this.currentLedgerId,
        name: this.form.name,
        targetAmount: Number(this.form.targetAmount),
        deadline: this.form.deadline || null,
        remark: this.form.remark || '',
      }
      this.saving = true
      try {
        if (this.isEdit) {
          await updateWishlist({ id: this.editId, ...payload })
        } else {
          await createWishlist(payload)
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
    openSave(item) {
      if (this.amountSaving) return
      this.saveTarget = item
      this.saveAmount = ''
      this.showSave = true
    },
    closeSave() {
      if (this.amountSaving) return
      this.showSave = false
    },
    async onSaveAmount() {
      if (this.amountSaving) return
      const amount = Number(this.saveAmount)
      if (!amount) {
        uni.showToast({ title: '请输入金额（正数存入、负数取出）', icon: 'none' })
        return
      }
      this.amountSaving = true
      try {
        await saveWishlist({ id: this.saveTarget.id, amount })
        uni.showToast({ title: '保存成功', icon: 'success' })
        this.closeSave()
        this.loadData().catch(handleError)
      } catch (err) {
        handleError(err)
      } finally {
        this.amountSaving = false
      }
    },
    onDelete(item) {
      uni.showModal({
        title: '提示',
        content: `确定删除「${item.name}」愿望吗？`,
        success: async (res) => {
          if (!res.confirm) return
          try {
            await deleteWishlist(item.id)
            uni.showToast({ title: '已删除', icon: 'success' })
            this.loadData().catch(handleError)
          } catch (err) {
            handleError(err)
          }
        },
      })
    },
  },
}
</script>

<style scoped>
.wl-page {
  min-height: 100vh;
  padding: 20rpx;
  padding-bottom: 160rpx;
  background: var(--bg);
}

.ledger-bar {
  padding: 20rpx 8rpx 24rpx;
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

.wl-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 24rpx;
  border-bottom: 1rpx solid var(--border);
}

.wl-item:last-child {
  border-bottom: none;
}

.wl-left {
  display: flex;
  flex-direction: column;
  flex: 1;
  margin-right: 12rpx;
  min-width: 0;
}

.wl-title-row {
  display: flex;
  align-items: center;
}

.wl-title {
  font-size: 30rpx;
  color: var(--text-primary);
  font-weight: bold;
}

.done-badge {
  margin-left: 12rpx;
  padding: 2rpx 12rpx;
  font-size: 20rpx;
  color: var(--text-inverse);
  background: #2ecc71;
  border-radius: 6rpx;
}

.progress-wrap {
  display: flex;
  align-items: center;
  margin-top: 12rpx;
}

.progress-track {
  flex: 1;
  height: 14rpx;
  background: var(--bg);
  border-radius: 7rpx;
  overflow: hidden;
}

.progress-bar {
  height: 100%;
  border-radius: 7rpx;
}

.progress-bar.gray {
  background: #c0c0c0;
}

.progress-bar.blue {
  background: var(--color-primary-500);
}

.progress-bar.orange {
  background: #ff9f43;
}

.progress-ratio {
  width: 70rpx;
  text-align: right;
  font-size: 22rpx;
  color: var(--text-tertiary);
}

.wl-amounts {
  display: flex;
  flex-wrap: wrap;
  gap: 20rpx;
  margin-top: 8rpx;
  font-size: 24rpx;
  color: var(--text-secondary);
}

.over-text {
  color: #ff4d4f;
}

.wl-deadline,
.wl-remark {
  margin-top: 4rpx;
  font-size: 22rpx;
  color: var(--text-tertiary);
}

.wl-actions {
  display: flex;
  align-items: center;
}

.action-btn {
  margin-left: 12rpx;
  padding: 8rpx 18rpx;
  font-size: 24rpx;
  color: var(--color-primary-500);
  background: var(--color-primary-50);
  border-radius: 30rpx;
}

.action-btn.danger {
  color: #ff4d4f;
  background: #ffecec;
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
  width: 600rpx;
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

.save-hint {
  font-size: 24rpx;
  color: var(--text-tertiary);
  text-align: center;
  margin-bottom: 20rpx;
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
  opacity: 0.6;
}

/* #ifdef H5 */
/* 宽屏普通浏览器：愿望清单限宽，宽屏两列卡片；存一笔/编辑/删除与进度展示不变。 */
@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  html:not(.bl-ios-standalone) .wl-page {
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
    align-items: start;
    background: transparent;
    border-radius: 0;
  }
  html:not(.bl-ios-standalone) .wl-item,
  html:not(.bl-ios-standalone) .wl-item:last-child {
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
.wl-title { font-size: var(--pc-font-body); }
.done-badge, .progress-ratio, .wl-deadline, .wl-remark, .action-btn { font-size: var(--pc-font-caption); }
.modal-btn { font-size: var(--pc-font-body); }
}

/* 宽屏普通浏览器：复用 DesktopTabNav 固定左栏，仅让本页根节点右移出左栏。 */
@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  html.bl-desktop-mode .wl-page {
    padding-left: var(--bl-desktop-nav-width, 216px);
    box-sizing: border-box;
  }
  /* 全屏浮层需盖住固定左栏，避免外侧点击落到导航；保持在原生头(998)/系统弹层之下。 */
  html.bl-desktop-mode .modal-mask {
    z-index: 950;
  }
}
</style>