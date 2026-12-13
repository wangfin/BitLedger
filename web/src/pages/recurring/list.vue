<template>
  <view class="rc-page">
    <!-- 宽屏普通浏览器复用固定左栏；周期记账归「我的」，切换只跳原有 tab -->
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
      <text>暂无周期规则，请点击下方"新增规则"创建</text>
    </view>

    <!-- 规则列表 -->
    <view v-else class="list">
      <view v-for="item in rules" :key="item.id" class="rule-item">
        <view class="rule-left">
          <text class="rule-title">
            {{ item.categoryName }}（{{ item.type === 2 ? '收入' : '支出' }}）· {{ item.amount }}
          </text>
          <text class="rule-target">
            {{ item.walletName }} · {{ periodText(item) }}
          </text>
          <text v-if="item.remark" class="rule-sort">{{ item.remark }}</text>
          <text v-if="item.lastGenerateTime" class="rule-sort">最近生成 {{ item.lastGenerateTime }}</text>
        </view>
        <view class="rule-actions">
          <text class="action-btn bl-press-fade" :class="{ disabled: triggeringId === item.id }" @tap="onTrigger(item)" v-bl-press-text>{{ triggeringId === item.id ? '生成中…' : '立即生成' }}</text>
          <text class="action-btn bl-press-fade" @tap="onEdit(item)" v-bl-press-text>编辑</text>
          <text class="action-btn danger bl-press-fade" @tap="onDelete(item)" v-bl-press-text>删除</text>
        </view>
      </view>
    </view>

    <!-- 新增按钮 -->
    <view class="add-bar">
      <view class="add-btn bl-press-scale" role="button" tabindex="0" aria-label="新增规则" @tap="onAdd" @keydown.enter.prevent="onAdd" @keydown.space.prevent="onAdd" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">
        <text>新增规则</text>
      </view>
      <view class="ai-add-btn bl-press-fade" @tap="openAiSuggest" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">
        <text>AI发现</text>
      </view>
    </view>

    <!-- AI 周期发现候选弹层 -->
    <view v-if="showAiModal" class="modal-mask" @tap="closeAiModal">
      <view class="modal" @tap.stop>
        <view class="modal-title">AI 周期发现（建议）</view>
        <view v-if="aiLoading" class="ai-tip">AI 正在扫描历史账单...</view>
        <scroll-view v-else scroll-y class="ai-list">
          <view v-for="(c, idx) in aiCandidates" :key="idx" class="ai-cand">
            <view class="ai-cand-head">
              <text class="ai-cand-title">
                {{ c.type === 2 ? '收入' : '支出' }} · {{ formatYuan(c.amount) }} · {{ c.periodType === 2 ? '每周' : '每月' }}
                {{ c.periodType === 2 ? weekNameOf(c.dayOfWeek) : (c.dayOfMonth + '日') }}
              </text>
              <view class="ai-cand-btn bl-press-fade" @tap="onAdoptCandidate(c)" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">采用</view>
            </view>
            <view class="ai-cand-reason">{{ c.reason || '后端按历史账单聚合推断' }}</view>
            <view v-if="c.occurrenceCount !== undefined && c.occurrenceCount !== null" class="ai-cand-remark">
              出现 {{ c.occurrenceCount }} 次 · 最近 {{ c.dateList && c.dateList.length ? c.dateList[c.dateList.length - 1] : '-' }}
            </view>
            <view v-if="c.remark" class="ai-cand-remark">备注：{{ c.remark }}</view>
          </view>
          <view v-if="aiCandidates.length === 0" class="ai-tip">未发现稳定周期支出</view>
        </scroll-view>
        <view class="modal-actions">
          <view class="modal-btn cancel bl-press-fade" @tap="closeAiModal" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">关闭</view>
        </view>
      </view>
    </view>

    <!-- 新增/编辑弹层 -->
    <view v-if="showModal" class="modal-mask" @tap="closeModal">
      <view class="modal" @tap.stop>
        <view class="modal-title">{{ isEdit ? '编辑规则' : '新增规则' }}</view>
        <view class="modal-field">
          <text class="modal-label">类型</text>
          <view class="segment" :class="{ disabled: saving }">
            <view class="segment-item bl-press-fade" :class="{ active: form.type === 1 }" @tap="form.type = 1" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">支出</view>
            <view class="segment-item bl-press-fade" :class="{ active: form.type === 2 }" @tap="form.type = 2" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">收入</view>
          </view>
        </view>
        <view class="modal-field">
          <text class="modal-label">钱包</text>
          <picker :range="wallets" range-key="name" :disabled="saving" @change="onWalletPick">
            <view class="modal-input">{{ walletSelectedName }} ▾</view>
          </picker>
        </view>
        <view class="modal-field">
          <text class="modal-label">分类</text>
          <picker :range="allCategories" range-key="name" :disabled="saving" @change="onCatPick">
            <view class="modal-input">{{ categorySelectedName }} ▾</view>
          </picker>
        </view>
        <view class="modal-field">
          <text class="modal-label">金额</text>
          <input class="modal-input" type="digit" v-model="form.amount" placeholder="0.00" />
        </view>
        <view class="modal-field">
          <text class="modal-label">周期</text>
          <view class="segment" :class="{ disabled: saving }">
            <view class="segment-item bl-press-fade" :class="{ active: form.periodType === 1 }" @tap="form.periodType = 1" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">每月</view>
            <view class="segment-item bl-press-fade" :class="{ active: form.periodType === 2 }" @tap="form.periodType = 2" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">每周</view>
          </view>
        </view>
        <view v-if="form.periodType === 1" class="modal-field">
          <text class="modal-label">每月触发日</text>
          <input class="modal-input" type="number" v-model="form.dayOfMonth" placeholder="1-31" />
        </view>
        <view v-else class="modal-field">
          <text class="modal-label">每周星期</text>
          <picker :range="weekNames" :disabled="saving" @change="onWeekPick">
            <view class="modal-input">{{ weekSelectedName }} ▾</view>
          </picker>
        </view>
        <view class="modal-field">
          <text class="modal-label">备注</text>
          <input class="modal-input" v-model="form.remark" placeholder="选填" maxlength="255" />
        </view>
        <view class="modal-actions">
          <view class="modal-btn cancel bl-press-fade" :class="{ disabled: saving }" @tap="closeModal" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">取消</view>
          <view class="modal-btn confirm bl-press-scale" role="button" tabindex="0" :aria-disabled="saving" aria-label="保存周期规则" :class="{ disabled: saving }" @tap="onSave" @keydown.enter.prevent="onSave" @keydown.space.prevent="onSave" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">{{ saving ? '保存中…' : '保存' }}</view>
        </view>
      </view>
    </view>
  </view>
</template>

<script>
import { useLedgerStore } from '@/store/ledger'
import { handleError } from '@/utils/error'
import { formatYuan } from '@/utils/format'
import { getWalletList } from '@/api/wallet'
import { getCategoryPage } from '@/api/category'
import { recurringSuggest } from '@/api/ai'
import DesktopTabNav from '@/components/DesktopTabNav.vue'
import {
  getRecurringList,
  createRecurring,
  updateRecurring,
  deleteRecurring,
  triggerRecurring,
} from '@/api/recurring'

const WEEK_NAMES = ['周一', '周二', '周三', '周四', '周五', '周六', '周日']

export default {
  name: 'RecurringList',
  components: { DesktopTabNav },
  data() {
    return {
      loading: false,
      saving: false,
      triggeringId: null,
      rules: [],
      wallets: [],
      allCategories: [],
      showModal: false,
      isEdit: false,
      editId: null,
      form: {
        type: 1,
        walletId: null,
        categoryId: null,
        amount: '',
        periodType: 1,
        dayOfMonth: '',
        dayOfWeek: '',
        remark: '',
      },
      showAiModal: false,
      aiLoading: false,
      aiCandidates: [],
    }
  },
  computed: {
    currentLedger() {
      return this.ledgerStore.currentLedger
    },
    currentLedgerId() {
      return this.ledgerStore.currentLedgerId
    },
    walletSelectedName() {
      const t = this.wallets.find((x) => x.id === this.form.walletId)
      return t ? t.name : ''
    },
    categorySelectedName() {
      const t = this.allCategories.find((x) => x.id === this.form.categoryId)
      return t ? t.name : ''
    },
    weekSelectedName() {
      if (!this.form.dayOfWeek) return ''
      return WEEK_NAMES[this.form.dayOfWeek - 1] || ''
    },
  },
  created() {
    this.ledgerStore = useLedgerStore()
  },
  onShow() {
    this.loadData()
  },
  methods: {
    periodText(item) {
      if (item.periodType === 2) {
        const weekName = WEEK_NAMES[(item.dayOfWeek || 1) - 1] || ''
        return `每周${weekName}`
      }
      return `每月${item.dayOfMonth}日`
    },
    async loadData() {
      this.loading = true
      try {
        if (!this.currentLedgerId) {
          await this.ledgerStore.loadLedgerList()
        }
        if (!this.currentLedgerId) return
        this.rules = (await getRecurringList(this.currentLedgerId)) || []
        await Promise.all([this.loadWallets(), this.loadCategories()])
      } catch (err) {
        handleError(err)
      } finally {
        this.loading = false
      }
    },
    async loadWallets() {
      this.wallets = (await getWalletList(this.currentLedgerId)) || []
    },
    async loadCategories() {
      const [expenseRes, incomeRes] = await Promise.all([
        getCategoryPage({ pageNo: 1, pageSize: -1, ledgerId: this.currentLedgerId, type: 1 }),
        getCategoryPage({ pageNo: 1, pageSize: -1, ledgerId: this.currentLedgerId, type: 2 }),
      ])
      const catMap = new Map()
      const pick = (res, type) => {
        ;(res && res.list || []).forEach((c) => {
          if (!c.parentId) return
          catMap.set(c.id, { id: c.id, name: c.name, type })
        })
      }
      pick(expenseRes, 1)
      pick(incomeRes, 2)
      // 加入一级分类（支持选中一级）
      const addTop = (res, type) => {
        ;(res && res.list || []).forEach((c) => {
          if (c.parentId === 0) catMap.set(c.id, { id: c.id, name: c.name, type })
        })
      }
      addTop(expenseRes, 1)
      addTop(incomeRes, 2)
      this.allCategories = Array.from(catMap.values())
    },
    onAdd() {
      if (this.saving) return
      this.isEdit = false
      this.editId = null
      this.form = { type: 1, walletId: null, categoryId: null, amount: '', periodType: 1, dayOfMonth: '', dayOfWeek: '', remark: '' }
      this.showModal = true
    },
    onEdit(rule) {
      if (this.saving) return
      this.isEdit = true
      this.editId = rule.id
      this.form = {
        type: rule.type,
        walletId: rule.walletId,
        categoryId: rule.categoryId,
        amount: rule.amount || '',
        periodType: rule.periodType,
        dayOfMonth: rule.dayOfMonth || '',
        dayOfWeek: rule.dayOfWeek || '',
        remark: rule.remark || '',
      }
      this.showModal = true
    },
    onWalletPick(e) {
      const idx = Number(e.detail.value)
      const w = this.wallets[idx]
      if (w) {
        this.form.walletId = w.id
      }
    },
    onCatPick(e) {
      const idx = Number(e.detail.value)
      const cat = this.allCategories[idx]
      if (cat) {
        this.form.categoryId = cat.id
      }
    },
    onWeekPick(e) {
      this.form.dayOfWeek = Number(e.detail.value) + 1
    },
    closeModal() {
      if (this.saving) return
      this.showModal = false
    },
    async onSave() {
      if (this.saving) return
      if (!this.form.walletId) {
        uni.showToast({ title: '请选择钱包', icon: 'none' })
        return
      }
      if (!this.form.categoryId) {
        uni.showToast({ title: '请选择分类', icon: 'none' })
        return
      }
      if (!this.form.amount || Number(this.form.amount) <= 0) {
        uni.showToast({ title: '请输入正确金额', icon: 'none' })
        return
      }
      const isMonthly = this.form.periodType === 1
      if (isMonthly && (!this.form.dayOfMonth || Number(this.form.dayOfMonth) < 1 || Number(this.form.dayOfMonth) > 31)) {
        uni.showToast({ title: '请设置 1-31 的每月触发日', icon: 'none' })
        return
      }
      if (!isMonthly && (!this.form.dayOfWeek || Number(this.form.dayOfWeek) < 1 || Number(this.form.dayOfWeek) > 7)) {
        uni.showToast({ title: '请选择每周星期', icon: 'none' })
        return
      }
      const payload = {
        ledgerId: this.currentLedgerId,
        type: this.form.type,
        walletId: this.form.walletId,
        categoryId: this.form.categoryId,
        amount: Number(this.form.amount),
        periodType: this.form.periodType,
        dayOfMonth: isMonthly ? Number(this.form.dayOfMonth) : null,
        dayOfWeek: !isMonthly ? Number(this.form.dayOfWeek) : null,
        remark: this.form.remark || '',
      }
      this.saving = true
      try {
        if (this.isEdit) {
          await updateRecurring({ id: this.editId, ...payload })
        } else {
          await createRecurring(payload)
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
    async onTrigger(item) {
      if (this.triggeringId) return
      this.triggeringId = item.id
      try {
        const billId = await triggerRecurring(item.id, null)
        uni.showToast({ title: billId ? '已生成账单' : '该期次已存在', icon: 'none' })
      } catch (err) {
        handleError(err)
      } finally {
        this.triggeringId = null
      }
    },
    onDelete(item) {
      uni.showModal({
        title: '提示',
        content: `确定删除「${item.categoryName}」周期规则吗？`,
        success: async (res) => {
          if (!res.confirm) return
          try {
            await deleteRecurring(item.id)
            uni.showToast({ title: '已删除', icon: 'success' })
            this.loadData().catch(handleError)
          } catch (err) {
            handleError(err)
          }
        },
      })
    },
    // 打开 AI 周期发现候选弹层（只建议，不自动创建）
    async openAiSuggest() {
      if (!this.currentLedgerId) {
        uni.showToast({ title: '请先选择账本', icon: 'none' })
        return
      }
      this.showAiModal = true
      this.aiLoading = true
      this.aiCandidates = []
      try {
        const vo = await recurringSuggest({ ledgerId: this.currentLedgerId, lookbackDays: 180, limit: 10 })
        this.aiCandidates = (vo && vo.candidates) || []
      } catch (err) {
        handleError(err)
      } finally {
        this.aiLoading = false
      }
    },
    closeAiModal() {
      this.showAiModal = false
    },
    // 用户点"采用"：只把候选值填入现有创建表单，再由用户点保存走 /recurring/create
    onAdoptCandidate(c) {
      this.isEdit = false
      this.editId = null
      this.form = {
        type: c.type,
        walletId: c.walletId,
        categoryId: c.categoryId,
        amount: c.amount || '',
        periodType: c.periodType,
        dayOfMonth: c.dayOfMonth || '',
        dayOfWeek: c.dayOfWeek || '',
        remark: c.remark || '',
      }
      this.showAiModal = false
      this.showModal = true
    },
    weekNameOf(dow) {
      return WEEK_NAMES[(dow || 1) - 1] || ''
    },
  },
}
</script>

<style scoped>
.rc-page {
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
  flex: 1;
  margin-right: 12rpx;
}

.rule-title {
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

.action-btn.disabled {
  pointer-events: none;
  opacity: 0.6;
}

.add-bar {
  display: flex;
  margin-top: 40rpx;
}

.add-btn {
  flex: 1;
  padding: 28rpx 0;
  text-align: center;
  background: var(--color-primary-500);
  border-radius: 12rpx;
  color: var(--text-inverse);
  font-size: 32rpx;
  font-weight: bold;
}

.ai-add-btn {
  flex: 1;
  margin-left: 16rpx;
  padding: 28rpx 0;
  text-align: center;
  background: var(--color-primary-50);
  border: 1rpx solid #B3D8FF;
  border-radius: 12rpx;
  color: var(--color-primary-500);
  font-size: 32rpx;
  font-weight: bold;
}

/* AI 周期发现候选弹层 */
.ai-tip {
  padding: 40rpx 0;
  text-align: center;
  font-size: 26rpx;
  color: var(--text-tertiary);
}

.ai-list {
  max-height: 60vh;
}

.ai-cand {
  padding: 20rpx;
  margin-bottom: 16rpx;
  background: var(--bg);
  border-radius: 12rpx;
}

.ai-cand-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.ai-cand-title {
  flex: 1;
  font-size: 28rpx;
  font-weight: bold;
  color: var(--text-primary);
}

.ai-cand-btn {
  margin-left: 16rpx;
  padding: 8rpx 24rpx;
  background: var(--color-primary-500);
  color: var(--text-inverse);
  font-size: 24rpx;
  border-radius: 30rpx;
}

.ai-cand-reason {
  margin-top: 8rpx;
  font-size: 24rpx;
  color: var(--text-secondary);
}

.ai-cand-remark {
  margin-top: 4rpx;
  font-size: 22rpx;
  color: var(--text-tertiary);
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

.segment {
  flex: 1;
  display: flex;
}

.segment.disabled {
  pointer-events: none;
  opacity: 0.6;
}

.segment-item {
  flex: 1;
  text-align: center;
  padding: 10rpx 0;
  border: 1rpx solid var(--border);
  border-radius: 8rpx;
  color: var(--text-secondary);
  font-size: 28rpx;
}

.segment-item + .segment-item {
  margin-left: 12rpx;
}

.segment-item.active {
  background: var(--color-primary-500);
  border-color: var(--color-primary-500);
  color: var(--text-inverse);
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
/* 宽屏普通浏览器：周期规则限宽，宽屏两列卡片；生成/编辑/删除与 AI 发现弹层不变。 */
@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  html:not(.bl-ios-standalone) .rc-page {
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
  html:not(.bl-ios-standalone) .add-bar {
    width: calc(50% - 8px);
  }
}
/* #endif */

@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  /* PC 二级页字阶（2026-12-09） */

.ledger-name { font-size: var(--pc-font-card-title); }
.rule-title { font-size: var(--pc-font-body); }
.rule-target, .rule-sort, .action-btn, .ai-cand-remark { font-size: var(--pc-font-caption); }
.modal-btn, .segment-item { font-size: var(--pc-font-body); }
}

/* 宽屏普通浏览器：复用 DesktopTabNav 固定左栏，仅让本页根节点右移出左栏。 */
@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  html.bl-desktop-mode .rc-page {
    padding-left: var(--bl-desktop-nav-width, 216px);
    box-sizing: border-box;
  }
  /* 全屏浮层需盖住固定左栏，避免外侧点击落到导航；保持在原生头(998)/系统弹层之下。 */
  html.bl-desktop-mode .modal-mask {
    z-index: 950;
  }
}
</style>