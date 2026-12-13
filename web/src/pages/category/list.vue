<template>
  <view class="cat-page">
    <!-- 宽屏普通浏览器复用固定左栏；分类管理归「我的」，切换只跳原有 tab -->
    <desktop-tab-nav active="mine" />
    <!-- 账本栏 -->
    <view class="ledger-bar">
      <text class="ledger-name">{{ currentLedger ? currentLedger.name : '请选择账本' }}</text>
    </view>

    <!-- 类型 tab -->
    <view class="type-tabs">
      <view
        v-for="tab in typeTabs"
        :key="tab.value"
        class="type-tab bl-press-fade"
        :class="{ active: type === tab.value }"
        @tap="onTypeChange(tab.value)" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80"
      >
        {{ tab.label }}
      </view>
    </view>

    <!-- 加载中 -->
    <view v-if="loading" class="loading">
      <text>加载中...</text>
    </view>

    <!-- 空态 -->
    <view v-else-if="topCategories.length === 0" class="empty">
      <text>暂无分类，请点击下方"新增分类"创建</text>
    </view>

    <!-- 一级分类列表 -->
    <view v-else class="list">
      <view v-for="item in topCategories" :key="item.id" class="cat-group">
        <view class="cat-item bl-press-fade" @tap="onToggle(item.id)" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">
          <view class="cat-left">
            <view class="cat-icon"><category-icon :icon="item.icon || ''" :name="item.name" size="48rpx"/></view>
            <view class="cat-info">
              <view class="cat-name-row">
                <text class="cat-name">{{ item.name }}</text>
                <text v-if="isPreset(item)" class="preset-tag">系统预置</text>
              </view>
              <text v-if="expandedId === item.id" class="cat-hint">收起</text>
              <text v-else class="cat-hint">展开</text>
            </view>
          </view>
          <view class="cat-actions" @tap.stop>
            <text v-if="!isPreset(item)" class="action-btn" hover-class="action-btn-hover" hover-start-time="0" hover-stay-time="100" @tap="onAddSub(item)">+子类</text>
            <text v-if="!isPreset(item)" class="action-btn" hover-class="action-btn-hover" hover-start-time="0" hover-stay-time="100" @tap="onEdit(item)">编辑</text>
            <text v-if="!isPreset(item)" class="action-btn danger" hover-class="action-btn-hover" hover-start-time="0" hover-stay-time="100" @tap="onDelete(item)">删除</text>
          </view>
        </view>
        <!-- 二级分类 -->
        <view v-if="expandedId === item.id" class="sub-list">
          <view v-for="sub in subOf(item.id)" :key="sub.id" class="sub-item">
            <view class="cat-left">
              <view class="cat-icon small"><category-icon :icon="sub.icon || ''" :name="sub.name" size="40rpx"/></view>
              <view class="cat-name-row">
                <text class="cat-name">{{ sub.name }}</text>
                <text v-if="isPreset(sub)" class="preset-tag">系统预置</text>
              </view>
            </view>
            <view class="cat-actions" @tap.stop>
              <text v-if="!isPreset(sub)" class="action-btn" hover-class="action-btn-hover" hover-start-time="0" hover-stay-time="100" @tap="onEdit(sub)">编辑</text>
              <text v-if="!isPreset(sub)" class="action-btn danger" hover-class="action-btn-hover" hover-start-time="0" hover-stay-time="100" @tap="onDelete(sub)">删除</text>
            </view>
          </view>
          <view v-if="subOf(item.id).length === 0" class="sub-empty">
            <text>暂无二级分类</text>
          </view>
        </view>
      </view>
    </view>

    <!-- 新增按钮 -->
    <view class="add-btn bl-press-scale" role="button" tabindex="0" aria-label="新增分类" @tap="onAdd" @keydown.enter.prevent="onAdd" @keydown.space.prevent="onAdd" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">
      <text>新增分类</text>
    </view>

    <!-- 新增/编辑弹层 -->
    <view v-if="showModal" class="modal-mask" @tap="closeModal">
      <view class="modal" @tap.stop>
        <view class="modal-title">{{ isEdit ? '编辑分类' : '新增分类' }}</view>
        <view v-if="!isEdit || form.parentId !== 0" class="modal-field">
          <text class="modal-label">所属一级</text>
          <picker :range="topOptions" range-key="name" @change="onParentPick">
            <view class="modal-input">{{ parentSelectedName }} ▾</view>
          </picker>
        </view>
        <view class="modal-field">
          <text class="modal-label">名称</text>
          <input class="modal-input" v-model="form.name" placeholder="请输入分类名称" />
        </view>
        <view class="modal-field">
          <text class="modal-label">图标</text>
          <input class="modal-input" v-model="form.icon" placeholder="选填，输入已有图标名称" />
        </view>
        <view class="modal-field">
          <text class="modal-label">排序</text>
          <input class="modal-input" type="number" v-model="form.sort" placeholder="0" />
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
import {
  getCategoryPage,
  createCategory,
  updateCategory,
  deleteCategory,
} from '@/api/category'
import CategoryIcon from '@/components/CategoryIcon.vue'
import DesktopTabNav from '@/components/DesktopTabNav.vue'

export default {
  name: 'CategoryList',
  components: { CategoryIcon, DesktopTabNav },
  data() {
    return {
      typeTabs: [
        { label: '支出', value: 1 },
        { label: '收入', value: 2 },
      ],
      type: 1,
      loading: false,
      topCategories: [],
      subCategories: [],
      expandedId: null,
      showModal: false,
      saving: false,
      isEdit: false,
      editId: null,
      form: {
        name: '',
        parentId: 0,
        icon: '',
        sort: 0,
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
    topOptions() {
      return [{ id: 0, name: '（一级分类）' }, ...this.topCategories]
    },
    parentSelectedName() {
      const t = this.topOptions.find((x) => x.id === this.form.parentId)
      return t ? t.name : ''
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
        const [presetRes, ownRes] = await Promise.all([
          getCategoryPage({ pageNo: 1, pageSize: -1, ledgerId: 0, type: this.type }),
          getCategoryPage({ pageNo: 1, pageSize: -1, ledgerId: this.currentLedgerId, type: this.type }),
        ])
        const catMap = new Map()
        ;(presetRes && presetRes.list || []).forEach((c) => catMap.set(c.id, c))
        ;(ownRes && ownRes.list || []).forEach((c) => catMap.set(c.id, c))
        const all = Array.from(catMap.values())
        this.topCategories = all.filter((c) => c.parentId === 0)
        this.subCategories = all.filter((c) => c.parentId !== 0)
      } catch (err) {
        handleError(err)
      } finally {
        this.loading = false
      }
    },
    subOf(parentId) {
      return this.subCategories.filter((c) => c.parentId === parentId)
    },
    onTypeChange(value) {
      if (this.type === value) return
      this.type = value
      this.expandedId = null
      this.loadData().catch(handleError)
    },
    onToggle(id) {
      this.expandedId = this.expandedId === id ? null : id
    },
    onAdd() {
      if (this.saving) return
      this.isEdit = false
      this.editId = null
      this.form = { name: '', parentId: 0, icon: '', sort: 0 }
      this.showModal = true
    },
    onAddSub(top) {
      if (this.saving) return
      this.isEdit = false
      this.editId = null
      this.form = { name: '', parentId: top.id, icon: '', sort: 0 }
      this.showModal = true
    },
    onEdit(cat) {
      if (this.saving) return
      this.isEdit = true
      this.editId = cat.id
      this.form = {
        name: cat.name || '',
        parentId: cat.parentId || 0,
        icon: cat.icon || '',
        sort: cat.sort || 0,
      }
      this.showModal = true
    },
    isPreset(cat) {
      return !!cat && cat.ledgerId === 0
    },
    onParentPick(e) {
      if (this.saving) return
      const idx = Number(e.detail.value)
      this.form.parentId = (this.topOptions[idx] || {}).id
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
        parentId: this.form.parentId,
        name: this.form.name,
        type: this.type,
        icon: this.form.icon,
        sort: this.form.sort !== '' ? Number(this.form.sort) : 0,
        status: 0,
      }
      try {
        if (this.isEdit) {
          await updateCategory({ id: this.editId, ...payload })
        } else {
          await createCategory(payload)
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
        content: '确定删除该分类吗？',
        success: async (res) => {
          if (!res.confirm) return
          try {
            await deleteCategory(item.id)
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
.cat-page {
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

.type-tabs {
  display: flex;
  background: var(--surface);
  border-radius: 12rpx;
  padding: 8rpx;
  margin-bottom: 20rpx;
}

.type-tab {
  flex: 1;
  text-align: center;
  padding: 16rpx 0;
  font-size: 28rpx;
  color: var(--text-secondary);
  border-radius: 8rpx;
}

.type-tab.active {
  background: var(--color-primary-500);
  color: var(--text-inverse);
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

.cat-group {
  border-bottom: 1rpx solid var(--border);
}

.cat-group:last-child {
  border-bottom: none;
}

.cat-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 24rpx;
}

.cat-left {
  display: flex;
  align-items: center;
}

.cat-icon {
  display: flex;
  align-items: center;
  justify-content: center;
  margin-right: 16rpx;
  /* 圆底由 <category-icon> 内部渲染，外容器不再叠加背景；small 尺寸由 <category-icon size> 控制 */
}

.cat-info {
  display: flex;
  flex-direction: column;
}

.cat-name-row {
  display: flex;
  align-items: center;
  gap: 10rpx;
}

.cat-name {
  font-size: 30rpx;
  color: var(--text-primary);
}

.preset-tag {
  flex-shrink: 0;
  padding: 2rpx 12rpx;
  font-size: 20rpx;
  color: var(--text-secondary);
  background: var(--color-secondary-100);
  border-radius: var(--radius-full);
}

.cat-hint {
  margin-top: 4rpx;
  font-size: 22rpx;
  color: var(--text-tertiary);
}

.cat-actions {
  display: flex;
  align-items: center;
}

.action-btn {
  margin-left: 16rpx;
  padding: 12rpx 20rpx;
  font-size: 24rpx;
  color: var(--color-primary-500);
  background: var(--color-primary-50);
  border-radius: 30rpx;
}

.action-btn-hover {
  opacity: 0.7;
}

.action-btn.danger {
  color: #ff4d4f;
  background: #ffecec;
}

.sub-list {
  padding: 0 24rpx 16rpx;
}

.sub-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 16rpx 0;
  border-top: 1rpx solid var(--border);
}

.sub-empty {
  padding: 20rpx 0;
  text-align: center;
  color: var(--text-tertiary);
  font-size: 24rpx;
  border-top: 1rpx solid var(--border);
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
/* 宽屏普通浏览器：类型切换与分类树限宽；宽屏一级分类两列卡片，展开/子类/动作不变。 */
@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  html:not(.bl-ios-standalone) .cat-page {
    max-width: 1100px;
    margin: 0 auto;
    padding: 24px;
  }
  html:not(.bl-ios-standalone) .type-tabs {
    max-width: 520px;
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
  html:not(.bl-ios-standalone) .cat-group,
  html:not(.bl-ios-standalone) .cat-group:last-child {
    background: var(--surface);
    border: 1px solid var(--border);
    border-radius: 12px;
    overflow: hidden;
  }
  html:not(.bl-ios-standalone) .add-btn {
    width: calc(50% - 8px);
  }
}
/* #endif */

@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  /* PC 二级页字阶（2026-12-09） */

.ledger-name { font-size: var(--pc-font-card-title); }
.cat-name { font-size: var(--pc-font-body); }
.preset-tag, .cat-hint, .action-btn, .sub-empty { font-size: var(--pc-font-caption); }
.modal-btn { font-size: var(--pc-font-body); }
}

/* 宽屏普通浏览器：复用 DesktopTabNav 固定左栏，仅让本页根节点右移出左栏。 */
@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  html.bl-desktop-mode .cat-page {
    padding-left: var(--bl-desktop-nav-width, 216px);
    box-sizing: border-box;
  }
  /* 全屏浮层需盖住固定左栏，避免外侧点击落到导航；保持在原生头(998)/系统弹层之下。 */
  html.bl-desktop-mode .modal-mask {
    z-index: 950;
  }
}
</style>