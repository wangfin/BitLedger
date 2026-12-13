<template>
  <view class="budget-page">
    <!-- 宽屏普通浏览器复用固定左栏；高亮「统计」（预算主入口），切换只跳原有 tab，不改本页返回/读写 -->
    <desktop-tab-nav active="stats" />
    <!-- 顶部：当前账本 → PC 显式单选；窄屏/安装态仍进管理页 -->
    <view class="budget-toolbar">
      <desktop-ledger-picker mode="single" label="当前账本" @change="loadData" />
      <!-- 月份导航 -->
      <view class="period-nav">
      <view class="period-btn bl-press-fade" @tap="shiftMonth(-1)" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">‹</view>
      <view class="period-label bl-press-fade" @tap="resetToCurrent" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">
        <text class="period-text">{{ viewMonth }}</text>
        <text v-if="!isCurrentMonth" class="period-back">回到当前月</text>
      </view>
      <view class="period-btn bl-press-fade" @tap="shiftMonth(1)" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">›</view>
      </view>
    </view>

    <!-- 加载中 -->
    <view v-if="loading" class="loading">
      <text>加载中...</text>
    </view>

    <view v-else-if="loadError" class="loading">
      <text>加载失败，请重试</text>
      <text class="retry bl-press-fade" @tap="loadData" v-bl-press-text>重试</text>
    </view>

    <view v-else-if="!currentLedgerId" class="loading">请选择账本</view>

    <view v-else class="budget-cards">
      <!-- 整账本预算进度卡 -->
      <view class="card total-card">
        <!-- a) 有整账本预算 -->
        <block v-if="totalVO">
          <view class="total-top">
            <text class="total-label">整账本总预算</text>
            <text class="total-edit bl-press-fade" @tap="onEdit(totalVO)" v-bl-press-text>管理预算 ›</text>
          </view>
          <view class="progress-wrap">
            <view class="progress-track">
              <view
                class="progress-bar"
                :class="barColorClass(totalVO.ratio)"
                :style="{ width: barPercent(totalVO.ratio) }"
              ></view>
            </view>
              <view class="progress-status"><text class="progress-ratio">{{ ratioText(totalVO.ratio) }}</text><text class="status-text">{{ ratioHint(totalVO) }}</text></view>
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
            <text class="total-edit bl-press-fade" @tap="openCreate('total')" v-bl-press-text>设置总预算 ›</text>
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
            <view class="set-total-btn bl-press-scale" role="button" tabindex="0" aria-label="设置本月预算" @tap="openCreate('total')" @keydown.enter.prevent="openCreate('total')" @keydown.space.prevent="openCreate('total')" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">
              <text>设置本月预算</text>
            </view>
          </view>
        </block>
      </view>

      <!-- 分类预算列表卡 -->
      <view class="card">
        <view class="card-header">
          <text class="card-title">分类预算</text>
          <text class="card-add bl-press-fade" @tap="openCreate('category')" v-bl-press-text>+ 新增预算</text>
        </view>
        <!-- 整账本预算单独一行入口 -->
        <view class="cat-item total-row bl-press-fade" @tap="onEdit(totalVO)" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">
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
          class="cat-item bl-press-fade"
          @tap="onEdit(item)" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80"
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
              <view class="progress-status small"><text class="progress-ratio small">{{ ratioText(item.ratio) }}</text><text class="status-text">{{ ratioHint(item) }}</text></view>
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
    </view>

    <!-- 新建/编辑预算浮层 -->
    <view v-if="showEditor" class="mask" @tap="closeEditor">
      <view class="editor" @tap.stop>
        <view class="editor-title">{{ editor.isEdit ? '编辑预算' : '新增预算' }}</view>
        <view class="editor-type-label">
          {{ editor.categoryId === 0 ? '整账本总预算' : editor.categoryName }}
        </view>
        <!-- 新建态：沿用上月同项预算金额（仅预填，保存仍需用户点击） -->
        <view v-if="!editor.isEdit" class="carry-row">
          <view
            class="carry-btn bl-press-fade"
            :class="{ disabled: carryLoading || saving }"
            role="button"
            :aria-disabled="carryLoading || saving"
            :aria-label="carryLoading ? '正在加载上月预算金额' : (saving ? '保存中不可沿用' : '沿用上月预算金额')"
            @tap="onCarryLastMonth" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80"
          >
            <text>{{ carryLoading ? '加载中…' : '沿用 ' + prevMonthText + ' 金额' }}</text>
          </view>
        </view>
        <input
          class="editor-input"
          type="digit"
          v-model="editor.amount"
          placeholder="请输入预算金额"
          placeholder-class="editor-placeholder"
          @input="onAmountInput"
        />
        <view class="editor-btns">
          <view class="editor-btn cancel bl-press-fade" :class="{ disabled: saving }" @tap="closeEditor" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">取消</view>
          <view v-if="editor.isEdit" class="editor-btn cancel bl-press-fade" :class="{ disabled: saving }" @tap="onDeleteBudget" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">{{ saving ? '处理中...' : '删除' }}</view>
          <view class="editor-btn confirm bl-press-scale" role="button" tabindex="0" :aria-disabled="saving" aria-label="保存预算" :class="{ disabled: saving }" @tap="onSaveBudget" @keydown.enter.prevent="onSaveBudget" @keydown.space.prevent="onSaveBudget" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">{{ saving ? '保存中...' : '保存' }}</view>
        </view>
      </view>
    </view>

    <!-- 新增预算类型选择浮层 -->
    <view v-if="showCreateType" class="mask" @tap="closeCreateType">
      <view class="editor" @tap.stop>
        <view class="editor-title">新增预算</view>
        <view class="type-option bl-press-fade" @tap="onCreateType('total')" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">
          <text>整账本总预算</text>
          <text class="option-arrow">›</text>
        </view>
        <view
          v-for="cat in payableTopCategories"
          :key="cat.id"
          class="type-option bl-press-fade"
          @tap="onCreateType('category', cat)" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80"
        >
          <text>{{ cat.name }}</text>
          <text class="option-arrow">›</text>
        </view>
        <view class="editor-btns">
          <view class="editor-btn cancel bl-press-fade" @tap="closeCreateType" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">取消</view>
        </view>
      </view>
    </view>
  </view>
</template>

<script>
import { useLedgerStore } from '@/store/ledger'
import { handleError } from '@/utils/error'
import { formatYuan } from '@/utils/format'
import { getBudgetMonth, createBudget, updateBudget, deleteBudget } from '@/api/budget'
import { getCategoryPage } from '@/api/category'
import DesktopLedgerPicker from '@/components/DesktopLedgerPicker.vue'
import DesktopTabNav from '@/components/DesktopTabNav.vue'

export default {
  name: 'BudgetIndex',
  components: { DesktopLedgerPicker, DesktopTabNav },
  data() {
    return {
      viewMonth: '', // 当前查看月份 yyyy-MM
      loading: false,
      loadError: false,
      data: null, // BudgetMonthVO
      saving: false,
      requestSeq: 0,
      // 新建/编辑浮层
      showEditor: false,
      editor: { isEdit: false, budgetId: null, categoryId: 0, categoryName: '', amount: '' },
      // 沿用上月金额：请求中反馈与迟到响应隔离
      carryLoading: false,
      carrySeq: 0,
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
    // 当前查看月份的上一自然月 yyyy-MM（跨年自动回退到上年 12 月）
    prevMonthText() {
      const parts = String(this.viewMonth || '').split('-')
      const year = Number(parts[0])
      const month = Number(parts[1])
      if (!year || !month) return ''
      const d = new Date(year, month - 2, 1)
      return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}`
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
      const seq = ++this.requestSeq
      this.data = null
      this.loadError = false
      this.loading = true
      const month = this.viewMonth
      try {
        if (!this.currentLedgerId) {
          await this.ledgerStore.loadLedgerList()
        }
        if (seq !== this.requestSeq || month !== this.viewMonth) return
        if (!this.currentLedgerId) {
          this.data = null
          return
        }
        await this.loadMonth(seq, this.currentLedgerId, month)
      } catch (err) {
        if (seq === this.requestSeq) {
          this.loadError = true
          handleError(err)
        }
      } finally {
        if (seq === this.requestSeq) this.loading = false
      }
    },
    async loadMonth(seq = ++this.requestSeq, ledgerId = this.currentLedgerId, month = this.viewMonth) {
      if (!ledgerId) {
        if (seq === this.requestSeq) { this.data = null; this.loadError = false; this.loading = false }
        return
      }
      this.loading = true
      this.loadError = false
      this.data = null
      try {
        const result = await getBudgetMonth({ ledgerId, month })
        if (seq === this.requestSeq && ledgerId === this.currentLedgerId && month === this.viewMonth) this.data = result || null
      } catch (err) {
        if (seq === this.requestSeq && ledgerId === this.currentLedgerId && month === this.viewMonth) {
          this.loadError = true
          handleError(err)
        }
      } finally {
        if (seq === this.requestSeq && ledgerId === this.currentLedgerId && month === this.viewMonth) this.loading = false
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
    ratioHint(vo) {
      if (vo.overBudget) return '已超支'
      const num = Number(vo.ratio)
      if (num >= 1) return '已用完'
      if (num >= 0.8) return '接近上限'
      return '正常'
    },
    overAmount(vo) {
      const remain = Number(vo.remainAmount)
      return remain < 0 ? Math.abs(remain) : 0
    },
    // 跳转账本切换
    goSwitchLedger() {
      uni.navigateTo({ url: '/pages/ledger/list' })
    },
    // 打开新增类型选择
    async openCreate(kind) {
      if (kind === 'total') {
        this.resetCarryState()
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
      this.resetCarryState()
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
      this.resetCarryState()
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
      this.resetCarryState()
    },
    // 沿用上月金额：重置进行中状态并使旧请求失效
    resetCarryState() {
      this.carrySeq += 1
      this.carryLoading = false
    },
    // 用户真实输入金额：使在途沿用请求立即失效（改回原值也不恢复其有效性）
    onAmountInput() {
      if (this.carryLoading) this.resetCarryState()
    },
    // 迟到响应仍属当前编辑上下文：同一编辑器、同账本/月份/分类、未保存中、且金额未被用户改动
    isCarryContextCurrent(ctx) {
      return ctx.seq === this.carrySeq
        && this.showEditor
        && !this.saving
        && this.editor === ctx.editor
        && !this.editor.isEdit
        && this.currentLedgerId === ctx.ledgerId
        && this.viewMonth === ctx.viewMonth
        && String(this.editor.categoryId || 0) === ctx.categoryId
        && this.editor.amount === ctx.amountSnapshot
    },
    // 沿用上月同分类预算金额：仅预填输入框，不创建/不覆盖预算
    async onCarryLastMonth() {
      if (this.carryLoading || this.saving) return
      const editor = this.editor
      if (!editor || editor.isEdit) return
      const ledgerId = this.currentLedgerId
      const viewMonth = this.viewMonth
      const sourceMonth = this.prevMonthText
      const categoryId = String(editor.categoryId || 0)
      if (!ledgerId || !sourceMonth) return
      const seq = ++this.carrySeq
      const ctx = {
        seq,
        editor,
        ledgerId,
        viewMonth,
        categoryId,
        amountSnapshot: editor.amount,
      }
      this.carryLoading = true
      try {
        const res = await getBudgetMonth({ ledgerId, month: sourceMonth })
        if (!this.isCarryContextCurrent(ctx)) return
        const source = categoryId === '0'
          ? (res && res.totalVO)
          : ((res && res.categoryList) || []).find((it) => it && String(it.categoryId) === categoryId)
        const amount = source ? source.budgetAmount : null
        if (amount === null || amount === undefined || amount === '') {
          uni.showToast({ title: `${sourceMonth} 无同项预算`, icon: 'none' })
          return
        }
        this.editor.amount = String(amount)
      } catch (err) {
        if (this.isCarryContextCurrent(ctx)) handleError(err)
      } finally {
        if (seq === this.carrySeq) this.carryLoading = false
      }
    },
    async onSaveBudget() {
      if (this.saving) return
      const amount = Number(this.editor.amount)
      if (!(amount > 0)) {
        uni.showToast({ title: '请输入正确金额', icon: 'none' })
        return
      }
      // 保存开始：使在途沿用请求失效，避免保存期间回填另一金额
      this.resetCarryState()
      this.saving = true
      const editor = this.editor
      const context = { ledgerId: this.currentLedgerId, month: this.viewMonth, budgetId: this.editor.budgetId }
      const payload = {
        ledgerId: this.currentLedgerId,
        month: this.viewMonth,
        amount,
        categoryId: this.editor.categoryId || 0,
      }
      try {
        if (this.editor.isEdit && this.editor.budgetId) {
          await updateBudget({ id: context.budgetId, ...payload })
        } else {
          await createBudget(payload)
        }
        uni.showToast({ title: '保存成功', icon: 'success' })
        if (this.editor === editor && context.ledgerId === this.currentLedgerId && context.month === this.viewMonth && context.budgetId === this.editor.budgetId) {
          this.closeEditor()
          await this.loadMonth()
        }
      } catch (err) {
        if (context.ledgerId === this.currentLedgerId && context.month === this.viewMonth) handleError(err)
      } finally {
        this.saving = false
      }
    },
    async onDeleteBudget() {
      if (this.saving || !this.editor.isEdit || !this.editor.budgetId) return
      const editor = this.editor
      const context = { ledgerId: this.currentLedgerId, month: this.viewMonth, budgetId: this.editor.budgetId }
      this.saving = true
      const result = await new Promise((resolve) => uni.showModal({ title: '删除预算', content: '确定删除此预算吗？', success: resolve, fail: () => resolve({ confirm: false }) }))
      if (!result.confirm || this.editor !== editor || context.ledgerId !== this.currentLedgerId || context.month !== this.viewMonth || context.budgetId !== this.editor.budgetId) {
        this.saving = false
        return
      }
      try {
        await deleteBudget(context.budgetId)
        if (this.editor === editor && context.ledgerId === this.currentLedgerId && context.month === this.viewMonth && context.budgetId === this.editor.budgetId) {
          this.closeEditor()
          await this.loadMonth()
        }
      } catch (err) {
        if (context.ledgerId === this.currentLedgerId && context.month === this.viewMonth) handleError(err)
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

.progress-status {
  width: 80rpx;
  display: flex;
  flex-direction: column;
  align-items: flex-end;
}

.progress-status.small {
  width: 70rpx;
}

.status-text {
  font-size: 20rpx;
  color: var(--text-tertiary);
  white-space: nowrap;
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

.carry-row {
  display: flex;
  justify-content: center;
  margin-top: 16rpx;
}

.carry-btn {
  padding: 10rpx 24rpx;
  border: 1rpx solid var(--border);
  border-radius: 999rpx;
  background: var(--surface);
  font-size: 24rpx;
  color: var(--color-primary-500);
}

.carry-btn.disabled {
  color: var(--text-tertiary);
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

.editor-btn.disabled {
  opacity: 0.6;
  pointer-events: none;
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

/* #ifdef H5 */
/* 宽屏普通浏览器：总预算与分类预算并排，页头控件限宽；不改预算读写与浮层。 */
@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  html:not(.bl-ios-standalone) .budget-toolbar,
  html:not(.bl-ios-standalone) .budget-cards {
    max-width: 1180px;
    margin-left: auto;
    margin-right: auto;
  }
  html:not(.bl-ios-standalone) .budget-toolbar {
    display: grid;
    grid-template-columns: minmax(220px, 1fr) auto minmax(220px, 1fr);
    align-items: center;
    padding: 12px 24px 0;
  }
  html:not(.bl-ios-standalone) .budget-toolbar > .dlp-root {
    margin: 0;
  }
  html:not(.bl-ios-standalone) .budget-toolbar > .period-nav {
    grid-column: 2;
    margin: 0;
    padding: 0;
    gap: 4px;
  }
  html:not(.bl-ios-standalone) .budget-toolbar .period-label {
    flex: 0 0 auto;
    min-width: 100px;
  }
  html:not(.bl-ios-standalone) .budget-toolbar .period-btn {
    width: 38px;
    height: 38px;
  }
  html:not(.bl-ios-standalone) .budget-toolbar .period-text {
    font-size: 16px;
  }
  html:not(.bl-ios-standalone) .budget-toolbar .period-back {
    font-size: 12px;
  }
  html:not(.bl-ios-standalone) .budget-toolbar :deep(.dlp-menu) {
    width: 250px;
    max-width: calc(100vw - 32px);
    border-radius: 10px;
    box-shadow: var(--shadow-md);
  }
  html:not(.bl-ios-standalone) .budget-toolbar :deep(.dlp-menu:not(:has(.dlp-edit-head)) .dlp-head) {
    display: none;
  }
  html:not(.bl-ios-standalone) .budget-toolbar :deep(.dlp-menu:not(:has(.dlp-edit-head)) .dlp-option) {
    min-height: 40px;
  }
  html:not(.bl-ios-standalone) .budget-cards {
    display: grid;
    grid-template-columns: minmax(0, 1fr) minmax(0, 1.4fr);
    gap: 16px;
    align-items: start;
    padding: 0 24px;
  }
  html:not(.bl-ios-standalone) .budget-cards > .card {
    margin: 16px 0 0;
  }
}
/* #endif */

@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  /* PC 二级页字阶（2026-12-09） */

.total-label, .card-title { font-size: var(--pc-font-card-title); }
.amount { font-size: var(--pc-font-body); }
.total-amounts, .progress-ratio, .status-text, .over-badge, .carry-btn, .cat-desc, .cat-amounts, .hint { font-size: var(--pc-font-caption); }
.editor-input { font-size: var(--pc-font-emphasis); }
.editor-btn, .type-option, .set-total-btn { font-size: var(--pc-font-body); }
}

/* 宽屏普通浏览器：复用 DesktopTabNav 固定左栏（同一 1100 + fine 门控由组件与根类保证）。
   仅让本页根节点右移出左栏，页内原有 1180 限宽/两列/浮层不变。 */
@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  html.bl-desktop-mode .budget-page {
    padding-left: var(--bl-desktop-nav-width, 216px);
    box-sizing: border-box;
  }
  /* 全屏浮层需盖住固定左栏，避免外侧点击落到导航；保持在原生头(998)/系统弹层之下。 */
  html.bl-desktop-mode .mask {
    z-index: 950;
  }
}
</style>
