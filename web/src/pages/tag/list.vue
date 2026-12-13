<template>
  <view class="tag-page">
    <!-- 宽屏普通浏览器复用固定左栏；标签管理归「我的」，切换只跳原有 tab -->
    <desktop-tab-nav active="mine" />
    <!-- 账本名 -->
    <view class="ledger-bar">
      <text class="ledger-name">{{ currentLedger ? currentLedger.name : '请选择账本' }}</text>
    </view>

    <!-- 加载中 -->
    <view v-if="loading" class="loading">
      <text>加载中...</text>
    </view>

    <!-- 空态 -->
    <view v-else-if="tags.length === 0" class="empty">
      <text>暂无标签，请点击下方"新增标签"创建</text>
    </view>

    <!-- 标签列表 -->
    <view v-else class="list">
      <view v-for="item in tags" :key="item.id" class="tag-item">
        <view class="tag-left">
          <text class="tag-name">#{{ item.name }}</text>
        </view>
        <view class="tag-actions">
          <text class="action-btn bl-press-fade" @tap="onEdit(item)" v-bl-press-text>改名</text>
          <text class="action-btn danger bl-press-fade" @tap="onDelete(item)" v-bl-press-text>删除</text>
        </view>
      </view>
    </view>

    <!-- 新增按钮 -->
    <view class="add-btn bl-press-scale" role="button" tabindex="0" aria-label="新增标签" @tap="onAdd" @keydown.enter.prevent="onAdd" @keydown.space.prevent="onAdd" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">
      <text>新增标签</text>
    </view>

    <!-- 新增/改名弹层 -->
    <view v-if="showModal" class="modal-mask" @tap="closeModal">
      <view class="modal" @tap.stop>
        <view class="modal-title">{{ isEdit ? '标签改名' : '新增标签' }}</view>
        <view class="modal-field">
          <text class="modal-label">名称</text>
          <input class="modal-input" v-model="form.name" placeholder="请输入标签名称" maxlength="32" />
        </view>
        <view class="modal-actions">
          <view class="modal-btn cancel" hover-class="modal-btn-hover" hover-start-time="0" hover-stay-time="100" :class="{ disabled: saving }" @tap="closeModal">取消</view>
          <view class="modal-btn confirm" hover-class="modal-btn-hover" hover-start-time="0" hover-stay-time="100" :class="{ disabled: saving }" @tap="onSave">{{ saving ? '保存中…' : '保存' }}</view>
        </view>
      </view>
    </view>
  </view>
</template>

<script>
import { useLedgerStore } from '@/store/ledger'
import { handleError } from '@/utils/error'
import { getTagList, createTag, updateTag, deleteTag } from '@/api/tag'
import DesktopTabNav from '@/components/DesktopTabNav.vue'

export default {
  name: 'TagList',
  components: { DesktopTabNav },
  data() {
    return {
      loading: false,
      tags: [],
      showModal: false,
      saving: false,
      isEdit: false,
      editId: null,
      form: {
        name: '',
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
    async loadData() {
      this.loading = true
      try {
        if (!this.currentLedgerId) {
          await this.ledgerStore.loadLedgerList()
        }
        if (!this.currentLedgerId) return
        this.tags = (await getTagList(this.currentLedgerId)) || []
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
      this.form = { name: '' }
      this.showModal = true
    },
    onEdit(tag) {
      if (this.saving) return
      this.isEdit = true
      this.editId = tag.id
      this.form = { name: tag.name || '' }
      this.showModal = true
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
      this.saving = true
      const payload = {
        ledgerId: this.currentLedgerId,
        name: this.form.name,
      }
      try {
        if (this.isEdit) {
          await updateTag({ id: this.editId, ...payload })
        } else {
          await createTag(payload)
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
        content: `确定删除标签「${item.name}」吗？账单将保留但摘除该标签`,
        success: async (res) => {
          if (!res.confirm) return
          try {
            await deleteTag(item.id)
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
.tag-page {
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

.tag-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 24rpx;
  border-bottom: 1rpx solid var(--border);
}

.tag-item:last-child {
  border-bottom: none;
}

.tag-name {
  font-size: 30rpx;
  color: var(--text-primary);
}

.tag-actions {
  display: flex;
  align-items: center;
}

.action-btn {
  margin-left: 16rpx;
  padding: 8rpx 20rpx;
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

.modal-btn-hover {
  opacity: 0.8;
}

.modal-btn.disabled {
  opacity: 0.6;
}

/* #ifdef H5 */
/* 宽屏普通浏览器：标签列表限宽，宽屏两列卡片；改名/删除与弹层不变。 */
@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  html:not(.bl-ios-standalone) .tag-page {
    max-width: 1000px;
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
  html:not(.bl-ios-standalone) .tag-item,
  html:not(.bl-ios-standalone) .tag-item:last-child {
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
.tag-name { font-size: var(--pc-font-body); }
.action-btn { font-size: var(--pc-font-caption); }
.modal-btn { font-size: var(--pc-font-body); }
}

/* 宽屏普通浏览器：复用 DesktopTabNav 固定左栏，仅让本页根节点右移出左栏。 */
@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  html.bl-desktop-mode .tag-page {
    padding-left: var(--bl-desktop-nav-width, 216px);
    box-sizing: border-box;
  }
  /* 全屏浮层需盖住固定左栏，避免外侧点击落到导航；保持在原生头(998)/系统弹层之下。 */
  html.bl-desktop-mode .modal-mask {
    z-index: 950;
  }
}
</style>