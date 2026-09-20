<template>
  <view class="budget-page">
    <!-- 顶部：当前账本 → 点击切换 -->
    <view class="ledger-bar" @tap="goSwitchLedger">
      <text class="ledger-name">{{ currentLedger ? currentLedger.name : '请选择账本' }}</text>
      <text class="ledger-arrow">›</text>
    </view>

    <!-- 月份导航 -->
    <view class="period-nav">
      <view class="period-btn" @tap="shiftMonth(-1)">‹</view>
      <view class="period-label" @tap="resetToCurrent">
        <text class="period-text">{{ viewMonth }}</text>
        <text v-if="!isCurrentMonth" class="period-back">回到当前月</text>
      </view>
      <view class="period-btn" @tap="shiftMonth(1)">›</view>
    </view>

    <!-- 加载中 -->
    <view v-if="loading" class="loading">
      <text>加载中...</text>
    </view>

    <block v-else>
      <!-- 整账本预算进度卡 -->
      <view class="card total-card">
        <!-- a) 有整账本预算 -->
        <block v-if="totalVO">
          <view class="total-top">
            <text class="total-label">整账本总预算</text>
            <text class="total-edit" @tap="onEdit(totalVO)">管理预算 ›</text>
          </view>
          <view class="progress-wrap">
            <view class="progress-track">
              <view
                class="progress-bar"
                :class="barColorClass(totalVO.ratio)"
                :style="{ width: barPercent(totalVO.ratio) }"
              ></view>
            </view>
            <text class="progress-ratio">{{ ratioText(totalVO.ratio) }}</text>
          </view>
          <view class="total-amounts">
            <text>预算 <text class="amount">{{ formatYuan(totalVO.budgetAmount) }}</text></text>
            <text>已花 <text class="amount expense">{{ formatYuan(totalVO.spentAmount) }}</text></text>
            <text>剩余 <text class="amount">{{ formatYuan(totalVO.remainAmount) }}</text></text>
          </view>
          <view v-if="totalVO.overBudget" class="over-budget-tip">
            <text>已超支 {{ formatYuan(overAmount(totalVO)) }} 元</text>
          </view>
        </block>

        <!-- b) 仅分类预算，无整账本预算 -->
        <block v-else-if="hasBudget">
          <view class="total-top">
            <text class="total-label">本月总支出</text>
            <text class="total-edit" @tap="openCreate('total')">设置总预算 ›</text>
          </view>
          <view class="total-amounts">
            <text>当月总支出 <text class="amount expense">{{ formatYuan(totalSpentAmount) }}</text></text>
          </view>
          <view class="hint">已设分类预算，未设整账本总预算</view>
        </block>

        <!-- c) 无任何预算 -->
        <block v-else>
          <view class="total-top">
            <text class="total-label">本月还没有预算</text>
          </view>
          <view class="empty-setting">
            <view class="set-total-btn" @tap="openCreate('total')">
              <text>设置本月预算</text>
            </view>
          </view>
        </block>
      </view>

      <!-- 分类预算列表卡 -->
      <view class="card">
        <view class="card-header">
          <text class="card-title">分类预算</text>
          <text class="card-add" @tap="openCreate('category')">+ 新增预算</text>
        </view>
        <!-- 整账本预算单独一行入口 -->
        <view class="cat-item total-row" @tap="onEdit(totalVO)">
          <view class="cat-info">
            <text class="cat-name">整账本总预算</text>
            <text v-if="totalVO" class="cat-desc">
              {{ formatYuan(totalVO.budgetAmount) }} / 已花 {{ formatYuan(totalVO.spentAmount) }}
            </text>
            <text v-else class="cat-desc none">未设置</text>
          </view>
          <text class="cat-arrow">›</text>
        </view>
        <view v-if="categoryList.length === 0" class="no-data">暂无分类预算</view>
        <view
          v-for="item in categoryList"
          :key="item.budgetId"
          class="cat-item"
          @tap="onEdit(item)"
        >
          <view class="cat-info">
            <view class="cat-name-row">
              <text class="cat-name">{{ item.categoryName }}</text>
              <text v-if="item.overBudget" class="over-badge">超支</text>
            </view>
            <view class="progress-wrap small">
              <view class="progress-track">
                <view
                  class="progress-bar"
                  :class="barColorClass(item.ratio)"
                  :style="{ width: barPercent(item.ratio) }"
                ></view>
              </view>
              <text class="progress-ratio small">{{ ratioText(item.ratio) }}</text>
            </view>
            <view class="cat-amounts">
              <text>预算 {{ formatYuan(item.budgetAmount) }}</text>
              <text class="{{ item.overBudget ? 'expense' : '' }}">已花 {{ formatYuan(item.spentAmount) }}</text>
              <text>剩余 {{ formatYuan(item.remainAmount) }}</text>
            </view>
          </view>
          <view class="cat-detail">
            <text class="cat-arrow">›</text>
          </view>
        </view>
      </view>
    </block>

    <!-- 新建/编辑预算浮层 -->
    <view v-if="showEditor" class="mask" @tap="closeEditor">
      <view class="editor" @tap.stop>
        <view class="editor-title">{{ editor.isEdit ? '编辑预算' : '新增预算' }}</view>
        <view class="editor-type-label">
          {{ editor.categoryId === 0 ? '整账本总预算' : editor.categoryName }}
        </view>
        <input
          class="editor-input"
          type="digit"
          v-model="editor.amount"
          placeholder="请输入预算金额"
          placeholder-class="editor-placeholder"
        />
        <view class="editor-btns">
          <view class="editor-btn cancel" @tap="closeEditor">取消</view>
          <view class="editor-btn confirm" @tap="onSaveBudget">保存</view>
        </view>
      </view>
    </view>

    <!-- 新增预算类型选择浮层 -->
    <view v-if="showCreateType" class="mask" @tap="closeCreateType">
      <view class="editor" @tap.stop>
        <view class="editor-title">新增预算</view>
        <view class="type-option" @tap="onCreateType('total')">
          <text>整账本总预算</text>
          <text class="option-arrow">›</text>
        </view>
        <view
          v-for="cat in payableTopCategories"
          :key="cat.id"
          class="type-option"
          @tap="onCreateType('category', cat)"
        >
          <text>{{ cat.name }}</text>
          <text class="option-arrow">›</text>
        </view>
        <view class="editor-btns">
          <view class="editor-btn cancel" @tap="closeCreateType">取消</view>
        </view>
      </view>
    </view>
  </view>
</template>

<script>
import { useLedgerStore } from '@/store/ledger'
import { handleError } from '@/utils/error'
import { formatYuan } from '@/utils/format'
import { getBudgetMonth, createBudget, updateBudget } from '@/api/budget'
import { getCategoryPage } from '@/api/category'

export default {
  name: 'BudgetIndex',
  data() {
    return {
      viewMonth: '', // 当前查看月份 yyyy-MM
      loading: false,
      data: null, // BudgetMonthVO
      saving: false,
      // 新建/编辑浮层
      showEditor: false,
      editor: { isEdit: false, budgetId: null, categoryId: 0, categoryName: '', amount: '' },
      // 新增类型选择浮层
      showCreateType: false,
      payableTopCategories: [],
    }
  },
  computed: {
    currentLedger() {
      return this.ledgerStore.currentLedger
    },
    currentLedgerId() {
      return this.ledgerStore.currentLedgerId
    },
    isCurrentMonth() {
      return this.viewMonth === this.currentMonthText()
    },
    totalVO() {
      return this.data ? this.data.totalVO : null
    },
    hasBudget() {
      return this.data ? !!this.data.hasBudget : false
    },
    totalSpentAmount() {
      return this.data ? this.data.totalSpentAmount : 0
    },
    categoryList() {
      return this.data ? this.data.categoryList : []
    },
  },
  created() {
    this.ledgerStore = useLedgerStore()
    this.viewMonth = this.currentMonthText()
  },
  onShow() {
    this.loadData()
  },
  methods: {
    // 当前自然月 yyyy-MM
    currentMonthText() {
      const d = new Date()
      return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}`
    },
    async loadData() {
      this.loading = true
      try {
        if (!this.currentLedgerId) {
          await this.ledgerStore.loadLedgerList()
        }
        if (!this.currentLedgerId) {
          return
        }
        await this.loadMonth()
      } catch (err) {
        handleError(err)
      } finally {
        this.loading = false
      }
    },
    async loadMonth() {
      try {
        this.data = (await getBudgetMonth({
          ledgerId: this.currentLedgerId,
          month: this.viewMonth,
        })) || null
      } catch (err) {
        handleError(err)
      }
    },
    // 月份左右切换
    shiftMonth(dir) {
      const [y, m] = this.viewMonth.split('-').map(Number)
      const d = new Date(y, m - 1 + dir, 1)
      this.viewMonth = `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}`
      this.loadMonth()
    },
    resetToCurrent() {
      if (this.isCurrentMonth) return
      this.viewMonth = this.currentMonthText()
      this.loadMonth()
    },
    // 进度条宽度百分比
    barPercent(ratio) {
      const num = Number(ratio)
      if (!num || Number.isNaN(num)) return '0%'
      const capped = Math.min(num, 1) // 宽度上限 100%
      return Math.round(capped * 100) + '%'
    },
    barColorClass(ratio) {
      const num = Number(ratio)
      if (num > 1) return 'red'
      if (num >= 0.8) return 'orange'
      return 'blue'
    },
    ratioText(ratio) {
      const num = Number(ratio)
      if (!num || Number.isNaN(num)) return '0%'
      return Math.round(num * 100) + '%'
    },
    overAmount(vo) {
      const over = Number(vo.spentAmount) - Number(vo.budgetAmount)
      return over > 0 ? over : 0
    },
    // 跳转账本切换
    goSwitchLedger() {
      uni.navigateTo({ url: '/pages/ledger/list' })
    },
    // 打开新增类型选择
    async openCreate(kind) {
      if (kind === 'total') {
        this.editor = { isEdit: false, budgetId: null, categoryId: 0, categoryName: '整账本总预算', amount: '' }
        this.showEditor = true
        return
      }
      // 分类：先拉当前账本一级支出分类
      try {
        const res = await getCategoryPage({
          pageNo: 1,
          pageSize: -1,
          ledgerId: this.currentLedgerId,
          type: 1, // 支出
        })
        this.payableTopCategories = (res && res.list || []).filter((c) => c.parentId === 0)
      } catch (err) {
        handleError(err)
        return
      }
      this.showCreateType = true
    },
    onCreateType(kind, cat) {
      this.showCreateType = false
      if (kind === 'total') {
        this.editor = { isEdit: false, budgetId: null, categoryId: 0, categoryName: '整账本总预算', amount: '' }
      } else {
        this.editor = {
          isEdit: false,
          budgetId: null,
          categoryId: cat.id,
          categoryName: cat.name,
          amount: '',
        }
      }
      this.showEditor = true
    },
    closeCreateType() {
      this.showCreateType = false
    },
    // 打开编辑已有预算
    onEdit(vo) {
      if (!vo || !vo.budgetId) return
      this.editor = {
        isEdit: true,
        budgetId: vo.budgetId,
        categoryId: vo.categoryId || 0,
        categoryName: vo.categoryId === 0 ? '整账本总预算' : vo.categoryName,
        amount: vo.budgetAmount !== null && vo.budgetAmount !== undefined ? String(vo.budgetAmount) : '',
      }
      this.showEditor = true
    },
    closeEditor() {
      this.showEditor = false
    },
    async onSaveBudget() {
      if (this.saving) return
      const amount = Number(this.editor.amount)
      if (!(amount > 0)) {
        uni.showToast({ title: '请输入正确金额', icon: 'none' })
        return
      }
      this.saving = true
      const payload = {
        ledgerId: this.currentLedgerId,
        month: this.viewMonth,
        amount,
        categoryId: this.editor.categoryId || 0,
      }
      try {
        if (this.editor.isEdit && this.editor.budgetId) {
          await updateBudget({ id: this.editor.budgetId, ...payload })
        } else {
          await createBudget(payload)
        }
        uni.showToast({ title: '保存成功', icon: 'success' })
        this.closeEditor()
        await this.loadMonth()
      } catch (err) {
        handleError(err)
      } finally {
        this.saving = false
      }
    },
  },
}
</script>

<style scoped>
.budget-page {
  min-height: 100vh;
  padding-bottom: 40rpx;
  background: var(--bg);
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

/* 月份导航 */
.period-nav {
  display: flex;
  align-items: center;
  justify-content: center;
  margin: 16rpx 20rpx 0;
  padding: 0 24rpx;
}

.period-btn {
  width: 64rpx;
  height: 64rpx;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 36rpx;
  color: var(--text-secondary);
  background: var(--surface);
  border-radius: 50%;
}

.period-label {
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
}

.period-text {
  font-size: 30rpx;
  font-weight: bold;
  color: var(--text-primary);
}

.period-back {
  margin-top: 4rpx;
  font-size: 22rpx;
  color: var(--color-primary-500);
}

/* 卡片 */
.card {
  margin: 20rpx;
  padding: 28rpx;
  background: var(--surface);
  border-radius: 12rpx;
}

.card-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.card-title {
  font-size: 30rpx;
  font-weight: bold;
  color: var(--text-primary);
}

.card-add {
  font-size: 26rpx;
  color: var(--color-primary-500);
}

/* 总预算卡 */
.total-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.total-label {
  font-size: 30rpx;
  font-weight: bold;
  color: var(--text-primary);
}

.total-edit {
  font-size: 24rpx;
  color: var(--color-primary-500);
}

.progress-wrap {
  display: flex;
  align-items: center;
  margin-top: 20rpx;
}

.progress-wrap.small {
  margin-top: 8rpx;
}

.progress-track {
  flex: 1;
  height: 16rpx;
  background: var(--bg);
  border-radius: 8rpx;
  overflow: hidden;
}

.progress-bar {
  height: 100%;
  border-radius: 8rpx;
}

.progress-bar.blue {
  background: var(--color-primary-500);
}

.progress-bar.orange {
  background: #ff9f43;
}

.progress-bar.red {
  background: #ff4d4f;
}

.progress-ratio {
  width: 80rpx;
  text-align: right;
  font-size: 22rpx;
  color: var(--text-tertiary);
}

.progress-ratio.small {
  width: 70rpx;
}

.total-amounts {
  display: flex;
  flex-wrap: wrap;
  gap: 20rpx;
  margin-top: 20rpx;
  font-size: 24rpx;
  color: var(--text-secondary);
}

.amount {
  font-size: 28rpx;
  font-weight: bold;
  color: var(--text-primary);
}

.amount.expense {
  color: #ff4d4f;
}

.over-budget-tip {
  margin-top: 14rpx;
  font-size: 26rpx;
  color: #ff4d4f;
}

.hint {
  margin-top: 16rpx;
  font-size: 24rpx;
  color: var(--text-tertiary);
}

.empty-setting {
  display: flex;
  margin-top: 24rpx;
}

.set-total-btn {
  flex: 1;
  padding: 24rpx 0;
  text-align: center;
  background: var(--color-primary-500);
  border-radius: 12rpx;
  color: var(--text-inverse);
  font-size: 30rpx;
  font-weight: bold;
}

/* 分类列表 */
.cat-item {
  display: flex;
  align-items: center;
  padding: 20rpx 0;
  border-bottom: 1rpx solid var(--border);
}

.cat-item:last-child {
  border-bottom: none;
}

.cat-item.total-row {
  cursor: pointer;
}

.cat-info {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
}

.cat-name-row {
  display: flex;
  align-items: center;
}

.cat-name {
  font-size: 28rpx;
  color: var(--text-primary);
}

.over-badge {
  margin-left: 12rpx;
  padding: 2rpx 12rpx;
  font-size: 20rpx;
  color: var(--text-inverse);
  background: #ff4d4f;
  border-radius: 6rpx;
}

.cat-desc {
  margin-top: 6rpx;
  font-size: 24rpx;
  color: var(--text-tertiary);
}

.cat-desc.none {
  color: #c0c0c0;
}

.cat-amounts {
  display: flex;
  flex-wrap: wrap;
  gap: 20rpx;
  margin-top: 10rpx;
  font-size: 24rpx;
  color: var(--text-secondary);
}

.expense {
  color: #ff4d4f;
}

.cat-detail {
  margin-left: 12rpx;
}

.cat-arrow {
  font-size: 30rpx;
  color: var(--text-secondary);
}

/* 浮层 */
.mask {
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

.editor {
  width: 600rpx;
  padding: 32rpx;
  background: var(--surface);
  border-radius: 16rpx;
}

.editor-title {
  font-size: 32rpx;
  font-weight: bold;
  color: var(--text-primary);
  text-align: center;
}

.editor-type-label {
  margin-top: 20rpx;
  font-size: 26rpx;
  color: var(--text-tertiary);
  text-align: center;
}

.editor-input {
  margin-top: 20rpx;
  height: 88rpx;
  padding: 0 24rpx;
  background: var(--color-neutral-100);
  border-radius: 12rpx;
  font-size: 34rpx;
  font-weight: bold;
  color: var(--text-primary);
}

.editor-placeholder {
  color: var(--text-secondary);
  font-weight: normal;
}

.editor-btns {
  display: flex;
  margin-top: 32rpx;
}

.editor-btn {
  flex: 1;
  padding: 24rpx 0;
  text-align: center;
  border-radius: 12rpx;
  font-size: 30rpx;
  font-weight: bold;
}

.editor-btn.cancel {
  margin-right: 16rpx;
  background: var(--color-neutral-100);
  color: var(--text-secondary);
}

.editor-btn.confirm {
  background: var(--color-primary-500);
  color: var(--text-inverse);
}

.type-option {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 28rpx 0;
  border-bottom: 1rpx solid var(--border);
  font-size: 30rpx;
  color: var(--text-primary);
}

.type-option:last-of-type {
  border-bottom: none;
}

.option-arrow {
  font-size: 30rpx;
  color: var(--text-secondary);
}

.loading,
.no-data {
  padding: 40rpx 0;
  text-align: center;
  color: var(--text-tertiary);
  font-size: 28rpx;
}
</style>