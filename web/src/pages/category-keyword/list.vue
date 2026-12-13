<template>
  <view class="ck-page">
    <!-- 宽屏普通浏览器复用固定左栏；分类关键词归「我的」，切换只跳原有 tab -->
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
    <view v-else-if="rules.length === 0" class="empty">
      <text>暂无分类关键词，请点击下方"新增规则"创建</text>
    </view>

    <!-- 规则列表 -->
    <view v-else class="list">
      <view v-for="item in rules" :key="item.id" class="rule-item">
        <view class="rule-left">
          <text class="rule-keyword">{{ item.keyword }}</text>
          <text class="rule-target">{{ item.categoryName }}（{{ item.categoryType === 2 ? '收入' : '支出' }}）</text>
          <text v-if="item.sort" class="rule-sort">排序 {{ item.sort }}</text>
        </view>
        <view class="rule-actions">
          <text class="action-btn bl-press-fade" @tap="onEdit(item)" v-bl-press-text>编辑</text>
          <text class="action-btn danger bl-press-fade" @tap="onDelete(item)" v-bl-press-text>删除</text>
        </view>
      </view>
    </view>

    <!-- 新增按钮 -->
    <view class="add-btn bl-press-scale" role="button" tabindex="0" aria-label="新增规则" @tap="onAdd" @keydown.enter.prevent="onAdd" @keydown.space.prevent="onAdd" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">
      <text>新增规则</text>
    </view>

    <!-- 新增/编辑弹层 -->
    <view v-if="showModal" class="modal-mask" @tap="closeModal">
      <view class="modal" @tap.stop>
        <view class="modal-title">{{ isEdit ? '编辑规则' : '新增规则' }}</view>
        <view class="modal-field">
          <text class="modal-label">关键词</text>
          <input class="modal-input" v-model="form.keyword" placeholder="请输入关键词" maxlength="32" />
        </view>
        <view class="modal-field">
          <text class="modal-label">映射分类</text>
          <picker :range="allCategories" range-key="name" :disabled="saving" @change="onCatPick">
            <view class="modal-input">{{ categorySelectedName }} ▾</view>
          </picker>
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
import { getCategoryPage } from '@/api/category'
import { getCategoryKeywordList, createCategoryKeyword, updateCategoryKeyword, deleteCategoryKeyword } from '@/api/categoryKeyword'
import DesktopTabNav from '@/components/DesktopTabNav.vue'

export default {
  name: 'CategoryKeywordList',
  components: { DesktopTabNav },
  data() {
    return {
      loading: false,
      rules: [],
      allCategories: [],
      showModal: false,
      saving: false,
      isEdit: false,
      editId: null,
      form: {
        keyword: '',
        categoryId: null,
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
    categorySelectedName() {
      const t = this.allCategories.find((x) => x.id === this.form.categoryId)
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
        this.rules = (await getCategoryKeywordList(this.currentLedgerId)) || []
        await this.loadCategories()
      } catch (err) {
        handleError(err)
      } finally {
        this.loading = false
      }
    },
    async loadCategories() {
      const [expenseRes, incomeRes] = await Promise.all([
        getCategoryPage({ pageNo: 1, pageSize: -1, ledgerId: this.currentLedgerId, type: 1 }),
        getCategoryPage({ pageNo: 1, pageSize: -1, ledgerId: this.currentLedgerId, type: 2 }),
      ])
      const catMap = new Map()
      ;(expenseRes && expenseRes.list || []).forEach((c) => catMap.set(c.id, {
        id: c.id,
        name: c.parentId === 0 ? c.name : `${c.name}`,
        type: c.type,
      }))
      ;(incomeRes && incomeRes.list || []).forEach((c) => catMap.set(c.id, {
        id: c.id,
        name: c.parentId === 0 ? c.name : `${c.name}`,
        type: c.type,
      }))
      this.allCategories = Array.from(catMap.values())
    },
    onAdd() {
      if (this.saving) return
      this.isEdit = false
      this.editId = null
      this.form = { keyword: '', categoryId: null, sort: 0 }
      this.showModal = true
    },
    onEdit(rule) {
      if (this.saving) return
      this.isEdit = true
      this.editId = rule.id
      this.form = {
        keyword: rule.keyword || '',
        categoryId: rule.categoryId,
        sort: rule.sort || 0,
      }
      this.showModal = true
    },
    onCatPick(e) {
      if (this.saving) return
      const idx = Number(e.detail.value)
      const cat = this.allCategories[idx]
      if (cat) {
        this.form.categoryId = cat.id
      }
    },
    closeModal() {
      if (this.saving) return
      this.showModal = false
    },
    async onSave() {
      if (this.saving) return
      if (!this.form.keyword) {
        uni.showToast({ title: '请输入关键词', icon: 'none' })
        return
      }
      if (!this.form.categoryId) {
        uni.showToast({ title: '请选择映射分类', icon: 'none' })
        return
      }
      this.saving = true
      const payload = {
        ledgerId: this.currentLedgerId,
        keyword: this.form.keyword,
        categoryId: this.form.categoryId,
        sort: this.form.sort !== '' ? Number(this.form.sort) : 0,
      }
      try {
        if (this.isEdit) {
          await updateCategoryKeyword({ id: this.editId, ...payload })
        } else {
          await createCategoryKeyword(payload)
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
        content: `确定删除关键词「${item.keyword}」吗？`,
        success: async (res) => {
          if (!res.confirm) return
          try {
            await deleteCategoryKeyword(item.id)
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
.ck-page {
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

.rule-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 24rpx;
  border-bottom: 1rpx solid var(--border);
}

.rule-item:last-child {
  border-bottom: none;
}

.rule-left {
  display: flex;
  flex-direction: column;
}

.rule-keyword {
  font-size: 30rpx;
  color: var(--text-primary);
  font-weight: bold;
}

.rule-target {
  margin-top: 6rpx;
  font-size: 24rpx;
  color: var(--text-tertiary);
}

.rule-sort {
  margin-top: 4rpx;
  font-size: 22rpx;
  color: var(--text-tertiary);
}

.rule-actions {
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
/* 宽屏普通浏览器：关键词规则限宽，宽屏两列卡片；编辑/删除与映射选择不变。 */
@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  html:not(.bl-ios-standalone) .ck-page {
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
  html:not(.bl-ios-standalone) .rule-item,
  html:not(.bl-ios-standalone) .rule-item:last-child {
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
.rule-keyword { font-size: var(--pc-font-body); }
.rule-target, .rule-sort, .action-btn { font-size: var(--pc-font-caption); }
.modal-btn { font-size: var(--pc-font-body); }
}

/* 宽屏普通浏览器：复用 DesktopTabNav 固定左栏，仅让本页根节点右移出左栏。 */
@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  html.bl-desktop-mode .ck-page {
    padding-left: var(--bl-desktop-nav-width, 216px);
    box-sizing: border-box;
  }
  /* 全屏浮层需盖住固定左栏，避免外侧点击落到导航；保持在原生头(998)/系统弹层之下。 */
  html.bl-desktop-mode .modal-mask {
    z-index: 950;
  }
}
</style>