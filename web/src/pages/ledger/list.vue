<template>
  <view class="ledger-page">
    <view class="header">
      <text class="header-title">账本列表</text>
      <text class="header-sub">点击切换当前账本</text>
    </view>

    <view v-if="loading" class="loading">
      <text>加载中...</text>
    </view>

    <view v-else-if="ledgerList.length === 0" class="empty">
      <text>暂无账本，点击下方"新建账本"创建</text>
    </view>

    <view v-else class="list">
      <view
        v-for="item in ledgerList"
        :key="item.id"
        class="ledger-item"
        :class="{ active: item.id === currentLedgerId }"
        @tap="onSwitch(item)"
        @longpress="onEdit(item)"
      >
        <view class="ledger-info">
          <view class="ledger-name">
            <text>{{ item.name }}</text>
            <text v-if="item.id === currentLedgerId" class="badge">当前</text>
          </view>
          <text v-if="item.remark" class="ledger-remark">{{ item.remark }}</text>
        </view>
        <view class="ledger-actions">
          <text v-if="item.status === 1" class="ledger-status">已停用</text>
          <text class="ledger-sort">排序：{{ item.sort }}</text>
          <text class="ledger-edit" @tap.stop="onEdit(item)">编辑</text>
          <text class="ledger-delete" @tap.stop="onDelete(item)">删除</text>
        </view>
      </view>
    </view>

    <!-- 新建账本按钮 -->
    <view class="add-btn" @tap="onAdd">
      <text>新建账本</text>
    </view>

    <!-- 新增/编辑弹层 -->
    <view v-if="showModal" class="modal-mask" @tap="closeModal">
      <view class="modal" @tap.stop>
        <view class="modal-title">{{ isEdit ? '编辑账本' : '新建账本' }}</view>
        <view class="modal-field">
          <text class="modal-label">名称</text>
          <input class="modal-input" v-model="form.name" placeholder="请输入账本名称" maxlength="32" />
        </view>
        <view class="modal-field">
          <text class="modal-label">备注</text>
          <input class="modal-input" v-model="form.remark" placeholder="可选" />
        </view>
        <view class="modal-field">
          <text class="modal-label">排序</text>
          <input class="modal-input" type="number" v-model="form.sort" placeholder="数值越小越靠前" />
        </view>
        <view class="modal-field column">
          <text class="modal-label">状态</text>
          <view class="modal-switch-line">
            <text class="modal-switch-label">{{ form.status === 1 ? '已停用' : '开启' }}</text>
            <switch :checked="form.status !== 1" :color="'#2563EB'" :disabled="saving" @change="onStatusChange" />
          </view>
        </view>
        <view class="modal-actions">
          <view class="modal-btn cancel" :class="{ disabled: saving }" @tap="closeModal">取消</view>
          <view class="modal-btn confirm" :class="{ disabled: saving }" @tap="onSave">{{ saving ? '保存中…' : '保存' }}</view>
        </view>
      </view>
    </view>
  </view>
</template>

<script>
import { useLedgerStore } from '@/store/ledger'
import { handleError } from '@/utils/error'
import { createLedger, updateLedger, deleteLedger } from '@/api/ledger'

export default {
  name: 'LedgerList',
  data() {
    return {
      loading: false,
      saving: false,
      showModal: false,
      isEdit: false,
      editId: null,
      form: {
        name: '',
        remark: '',
        sort: '',
        status: 0,
      },
    }
  },
  computed: {
    ledgerList() {
      return this.ledgerStore.ledgerList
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
        await this.ledgerStore.loadLedgerList()
      } catch (err) {
        handleError(err)
      } finally {
        this.loading = false
      }
    },
    onSwitch(item) {
      this.ledgerStore.switchLedger(item.id)
    },
    onAdd() {
      if (this.saving) return
      this.isEdit = false
      this.editId = null
      this.form = { name: '', remark: '', sort: '', status: 0 }
      this.showModal = true
    },
    async onEdit(item) {
      if (this.saving) return
      this.isEdit = true
      this.editId = item.id
      this.form = {
        name: item.name || '',
        remark: item.remark || '',
        sort: item.sort !== null && item.sort !== undefined ? String(item.sort) : '',
        status: item.status === 1 ? 1 : 0,
      }
      this.showModal = true
    },
    closeModal() {
      if (this.saving) return
      this.showModal = false
    },
    onStatusChange(e) {
      this.form.status = e.detail.value ? 0 : 1
    },
    async onSave() {
      if (this.saving) return
      const name = (this.form.name || '').trim()
      if (!name) {
        uni.showToast({ title: '请输入账本名称', icon: 'none' })
        return
      }
      if (name.length > 32) {
        uni.showToast({ title: '账本名称长度不能超过 32 个字符', icon: 'none' })
        return
      }
      const payload = {
        name,
        remark: this.form.remark,
        sort: this.form.sort !== '' ? Number(this.form.sort) : 0,
        status: this.form.status,
      }
      this.saving = true
      try {
        if (this.isEdit) {
          await updateLedger({ id: this.editId, ...payload })
          uni.showToast({ title: '保存成功', icon: 'success' })
        } else {
          await createLedger(payload)
          uni.showToast({ title: '创建成功', icon: 'success' })
        }
        this.showModal = false
        // 创建/编辑后刷新列表（store 自动回退/保持当前账本）
        await this.ledgerStore.loadLedgerList()
      } catch (err) {
        handleError(err)
      } finally {
        this.saving = false
      }
    },
    onDelete(item) {
      uni.showModal({
        title: '提示',
        content: `确定删除账本「${item.name}」吗？`,
        success: async (res) => {
          if (!res.confirm) return
          try {
            await deleteLedger(item.id)
            uni.showToast({ title: '已删除', icon: 'success' })
            // 刷新列表：删除当前账本时 store 自动回退到仍存在的账本；无账本时清空 currentLedgerId
            await this.ledgerStore.loadLedgerList()
          } catch (err) {
            // 有数据的账本后端返回 LEDGER_HAS_DATA，handleError 展示后端既有错误
            handleError(err)
          }
        },
      })
    },
  },
}
</script>

<style scoped>
.ledger-page {
  padding: 20rpx;
  padding-bottom: 160rpx;
  background: var(--bg);
  min-height: 100vh;
}

.header {
  padding: 20rpx 8rpx 30rpx;
}

.header-title {
  font-size: 40rpx;
  font-weight: bold;
  color: var(--text-primary);
}

.header-sub {
  display: block;
  margin-top: 8rpx;
  font-size: 24rpx;
  color: var(--text-tertiary);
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

.ledger-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 28rpx;
  border-bottom: 1rpx solid var(--border);
}

.ledger-item:last-child {
  border-bottom: none;
}

.ledger-item.active {
  background: var(--color-primary-50);
}

.ledger-info {
  display: flex;
  flex-direction: column;
  min-width: 0;
  flex: 1;
}

.ledger-name {
  display: flex;
  align-items: center;
  font-size: 32rpx;
  color: var(--text-primary);
}

.badge {
  margin-left: 12rpx;
  padding: 2rpx 12rpx;
  font-size: 20rpx;
  color: var(--color-primary-500);
  background: var(--color-primary-50);
  border-radius: 6rpx;
}

.ledger-remark {
  margin-top: 8rpx;
  font-size: 24rpx;
  color: var(--text-tertiary);
}

.ledger-actions {
  display: flex;
  align-items: center;
  margin-left: 16rpx;
  flex-shrink: 0;
}

.ledger-sort {
  font-size: 22rpx;
  color: var(--text-tertiary);
  margin-right: 16rpx;
}

.ledger-status {
  font-size: 22rpx;
  color: #ff4d4f;
  margin-right: 16rpx;
}

.ledger-edit,
.ledger-delete {
  font-size: 24rpx;
  padding: 6rpx 16rpx;
  border-radius: 6rpx;
}

.ledger-edit {
  color: var(--color-primary-500);
  background: var(--color-primary-50);
  margin-right: 12rpx;
}

.ledger-delete {
  color: #ff4d4f;
  background: #fff1f0;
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

.modal-label {
  width: 160rpx;
  font-size: 28rpx;
  color: var(--text-primary);
}

.modal-input {
  flex: 1;
  font-size: 28rpx;
  color: var(--text-primary);
  text-align: right;
}

.modal-switch-line {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.modal-switch-label {
  font-size: 28rpx;
  color: var(--text-secondary);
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
</style>
