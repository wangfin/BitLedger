<template>
  <view class="bill-page">
    <desktop-tab-nav active="bill" @change="onDesktopModeChange" />
    <!-- 顶部：当前账本 → PC 显式单选；窄屏/安装态仍进管理页 -->
    <desktop-ledger-picker
      mode="scope"
      label="查看范围"
      :scope-enabled="desktopEnabled"
      @scope-change="onScopeChanged"
      @change="onLedgerChanged"
    />
    <view v-if="desktopEnabled && currentLedger" class="current-operation-ledger">
      当前操作账本：{{ currentLedger.name }}
    </view>
    <view v-if="desktopEnabled && scopeMode !== 'current'" class="scope-current-month-note">
      月度卡片仍为当前操作账本本月数据
    </view>

    <!-- 数据小卡片（按 cards/list 中 enabled=true、comingSoon=false、sort 升序渲染对应 10 个真实组件） -->
    <view v-if="mainDashboardCards.length" class="dashboard-cards">
      <component
        v-for="card in mainDashboardCards"
        :is="cardComponentMap[card.cardCode]"
        :key="card.cardCode"
        :data="card.data"
        @tap="onCardTap(card.cardCode)"
        @drill-day="onHeatmapDay"
        @drill-category="onLeaderboardCategory"
      />
    </view>

    <!-- 顶栏右侧操作：搜索 / 更多 -->
    <view class="top-icons">
      <text class="iconfont icon-lishichaxun top-icon bl-press-fade" @tap="goSearch" v-bl-press-text></text>
      <text class="iconfont icon-gengduo top-icon bl-press-fade" @tap="onMore" v-bl-press-text></text>
    </view>

    <!-- 操作按钮：宽屏以「记一笔」为主按钮，导入/导出为次要动作（进行中 guard 防重复；沿用现有 disabled 样式 + aria 提示） -->
    <view class="action-bar">
      <!-- 宽屏普通浏览器：记一笔回操作区作为主按钮；窄屏/PWA 仍用下方悬浮按钮 -->
      <view
        v-if="desktopEnabled"
        class="action-btn action-add bl-press-fade"
        role="button"
        tabindex="0"
        aria-label="记一笔"
        @tap="goAdd"
        @keydown.enter.prevent="goAdd"
        @keydown.space.prevent="goAdd"
        hover-class="bl-press-touch"
        hover-start-time="0"
        hover-stay-time="80"
      >
        <text class="action-add-plus" aria-hidden="true">＋</text>
        <text>记一笔</text>
      </view>
      <!-- 宽屏：批量账单文件入口；移动端仍在「导入/导出」之后保持原顺序 -->
      <view
        v-if="desktopEnabled && billBatchEnabled"
        class="action-btn bl-press-fade"
        :class="{ disabled: importing || exporting || !currentLedgerId }"
        role="button"
        tabindex="0"
        :aria-disabled="importing || exporting || !currentLedgerId"
        :aria-label="importing || exporting ? '导入/导出进行中，不可操作' : '导入账单文件'"
        @tap="goBatch"
        @keydown.enter.prevent="!importing && !exporting && currentLedgerId && goBatch()"
        @keydown.space.prevent="!importing && !exporting && currentLedgerId && goBatch()"
        hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80"
      >
        <text>导入账单文件</text>
      </view>
      <view
        class="action-btn bl-press-fade"
        :class="{ disabled: importing || exporting || !currentLedgerId }"
        role="button"
        :tabindex="desktopEnabled ? 0 : null"
        :aria-disabled="importing || exporting || !currentLedgerId"
        :aria-label="importing || exporting ? '导入/导出进行中，不可操作' : (desktopEnabled ? '按模板导入' : '导入账单文件')"
        @tap="onImport"
        @keydown.enter.prevent="desktopEnabled && onImport()"
        @keydown.space.prevent="desktopEnabled && onImport()"
        hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80"
      >
        <text>{{ importing ? '导入中...' : (desktopEnabled ? '按模板导入' : '导入') }}</text>
      </view>
      <view
        class="action-btn bl-press-fade"
        :class="{ disabled: importing || exporting || !currentLedgerId }"
        role="button"
        :tabindex="desktopEnabled ? 0 : null"
        :aria-disabled="importing || exporting || !currentLedgerId"
        :aria-label="importing || exporting ? '导入/导出进行中，不可操作' : '导出账单'"
        @tap="onExport"
        @keydown.enter.prevent="desktopEnabled && onExport()"
        @keydown.space.prevent="desktopEnabled && onExport()"
        hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80"
      >
        <text>{{ exporting ? '导出中...' : (desktopEnabled ? '导出账单' : '导出') }}</text>
      </view>
      <!-- 移动端/安装态：保留原「批量」入口位置与样式 -->
      <view
        v-if="!desktopEnabled && billBatchEnabled"
        class="action-btn"
        :class="{ disabled: importing || exporting || !currentLedgerId }"
        role="button"
        :aria-disabled="importing || exporting || !currentLedgerId"
        :aria-label="importing || exporting ? '导入/导出进行中，不可操作' : '批量账单导入'"
        @tap="goBatch"
        hover-class="none" hover-start-time="50" hover-stay-time="400"
      >
        <text>批量</text>
      </view>
      <!-- 宽屏：导入/导出说明（默认收起；悬停/聚焦查看，点击固定） -->
      <view
        v-if="desktopEnabled"
        class="help-wrap"
        @mouseenter="onHelpEnter"
        @mouseleave="onHelpLeave"
        @focusin="onHelpFocusIn"
        @focusout="onHelpFocusOut"
        @wheel="closeHelp"
      >
        <view
          class="action-btn help-btn bl-press-fade"
          role="button"
          tabindex="0"
          aria-label="导入说明"
          aria-haspopup="true"
          :aria-expanded="helpVisible ? 'true' : 'false'"
          aria-controls="bill-import-help"
          @tap="toggleHelpPin"
          @keydown.enter.prevent="toggleHelpPin"
          @keydown.space.prevent="toggleHelpPin"
          @keydown.esc.prevent="closeHelp"
          hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80"
        >
          <text aria-hidden="true">?</text>
        </view>
        <view v-if="helpPinned" class="help-mask" @tap="closeHelp" @wheel="closeHelp"></view>
        <view v-if="helpVisible" id="bill-import-help" class="help-pop" role="tooltip">
          <view class="help-pop-text">平台原件（支付宝 / 微信 / 浦发）请用「导入账单文件」；按标准表格整理的记录用「按模板导入」；「导出账单」与备份不同，可写备份在「我的」→「数据备份」。</view>
        </view>
      </view>
    </view>
    <view v-if="!desktopEnabled" class="import-hint">Excel「导入」用于记一笔模板；支付宝/微信/浦发原件请用「批量」。</view>

    <!-- 导入预览弹层 -->
    <view v-if="showPreview" class="popup-mask" @tap="closePreview">
      <view class="popup" @tap.stop>
        <view class="popup-title">导入预览</view>
        <view class="preview-row">
          <text class="preview-label">总行数</text>
          <text class="preview-value">{{ preview.totalRows ?? 0 }}</text>
        </view>
        <view class="preview-row">
          <text class="preview-label">可导入</text>
          <text class="preview-value">{{ preview.validRows ?? 0 }}</text>
        </view>
        <view class="preview-row">
          <text class="preview-label">跳过</text>
          <text class="preview-value">{{ preview.skipRows ?? 0 }}</text>
        </view>
        <view class="preview-row">
          <text class="preview-label">将新建分类</text>
          <text class="preview-value">{{ (preview.privateCategories || []).length }}</text>
        </view>
        <view class="preview-row">
          <text class="preview-label">将新建钱包</text>
          <text class="preview-value">{{ (preview.privateWallets || []).length }}</text>
        </view>
        <view v-if="(preview.errors || []).length" class="preview-error">
          <text>存在 {{ preview.errors.length }} 行错误数据</text>
        </view>
        <view class="popup-btns">
          <view class="popup-btn cancel bl-press-fade" role="button" :aria-disabled="importing" aria-label="取消导入" @tap="closePreview" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">取消</view>
          <view
            class="popup-btn confirm bl-press-scale"
            :class="{ disabled: importing }"
            role="button"
            :aria-disabled="importing"
            :aria-label="importing ? '正在导入，不可操作' : '确认导入'"
            @tap="confirmImport" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80"
          >
            <text>{{ importing ? '导入中...' : '确认导入' }}</text>
          </view>
        </view>
      </view>
    </view>

    <!-- AI 净化预览弹层 -->
    <view v-if="showPurify" class="popup-mask" @tap="closePurify">
      <view class="popup purify-popup" @tap.stop>
        <view class="popup-title">AI 净化预览</view>
        <view class="purify-tip">共 {{ purifyItems.length }} 条建议不计入收支，可取消勾选后确认</view>
        <scroll-view scroll-y class="purify-list">
          <view v-for="(it, idx) in purifyItems" :key="it.billId" class="purify-item bl-press-fade" @tap="it.checked = !it.checked" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">
            <view class="purify-checkbox" :class="{ checked: it.checked }">
              <text v-if="it.checked">✓</text>
            </view>
            <view class="purify-info">
              <view class="purify-line1">
                <text class="purify-amount">{{ formatYuan(it.amount) }}</text>
                <text class="purify-source" :class="it.source === 'AI' ? 'ai' : 'rule'">{{ it.source === 'AI' ? 'AI' : '规则' }}</text>
                <text class="purify-time">{{ it.billTime || '' }}</text>
              </view>
              <text v-if="it.remark" class="purify-remark">{{ it.remark }}</text>
              <text class="purify-reason">{{ it.reason || '' }}</text>
            </view>
          </view>
        </scroll-view>
        <view class="popup-btns">
          <view class="popup-btn cancel bl-press-fade" role="button" :aria-disabled="purifySubmitting" aria-label="取消AI净化" @tap="closePurify" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">取消</view>
          <view
            class="popup-btn confirm bl-press-scale"
            :class="{ disabled: purifySubmitting }"
            role="button"
            :aria-disabled="purifySubmitting"
            :aria-label="purifySubmitting ? '正在提交，不可操作' : '确认写入净化结果'"
            @tap="onPurifyConfirm" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80"
          >
            <text>{{ purifySubmitting ? '提交中...' : '确认写入' }}</text>
          </view>
        </view>
      </view>
    </view>

    <!-- 本月统计条：宽屏进入右侧摘要列；窄屏保持原位原样 -->
    <view v-if="desktopEnabled" class="bill-aside">
      <view class="stats-bar">
        <view class="stat-item">
          <text class="stat-label">本月收入</text>
          <text class="stat-value income money-in">+{{ formatYuan(monthIncome) }}</text>
        </view>
        <view class="stat-item">
          <text class="stat-label">本月支出</text>
          <text class="stat-value expense money-out">-{{ formatYuan(monthExpense) }}</text>
        </view>
        <view class="stat-item">
          <text class="stat-label">结余</text>
          <text class="stat-value" :class="[Number(monthBalance) < 0 ? 'money-out' : 'money-neutral', { negative: Number(monthBalance) < 0 }]">{{ formatYuan(monthBalance) }}</text>
        </view>
      </view>
      <component
        v-for="card in asideDashboardCards"
        :is="cardComponentMap[card.cardCode]"
        :key="card.cardCode"
        :data="card.data"
        @tap="onCardTap(card.cardCode)"
        @drill-day="onHeatmapDay"
        @drill-category="onLeaderboardCategory"
      />
    </view>
    <view v-else class="stats-bar">
      <view class="stat-item">
        <text class="stat-label">本月收入</text>
        <text class="stat-value income money-in">+{{ formatYuan(monthIncome) }}</text>
      </view>
      <view class="stat-item">
        <text class="stat-label">本月支出</text>
        <text class="stat-value expense money-out">-{{ formatYuan(monthExpense) }}</text>
      </view>
      <view class="stat-item">
        <text class="stat-label">结余</text>
        <text class="stat-value" :class="[Number(monthBalance) < 0 ? 'money-out' : 'money-neutral', { negative: Number(monthBalance) < 0 }]">{{ formatYuan(monthBalance) }}</text>
      </view>
    </view>

    <!-- 筛选行 -->
    <view class="filter-bar">
      <view class="type-tabs">
        <view
          v-for="tab in typeTabs"
          :key="tab.value"
          class="type-tab bl-press-fade"
          :class="{ active: filterType === tab.value }"
          @tap="onTypeChange(tab.value)" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80"
        >
          {{ tab.label }}
        </view>
      </view>
      <view class="picker-group">
        <picker :range="walletOptions" range-key="displayName" @change="onWalletChange">
          <view class="picker-chip">{{ walletName || '钱包' }} ▾</view>
        </picker>
        <picker :range="categoryOptions" range-key="displayName" @change="onCategoryChange">
          <view class="picker-chip">{{ filterCategoryName || '分类' }} ▾</view>
        </picker>
      </view>
      <view v-if="desktopEnabled" class="picker-group">
        <picker mode="date" fields="month" :value="monthPickerValue" @change="onMonthChange">
          <view class="picker-chip">{{ selectedMonth ? `从 ${selectedMonth} 月末` : '定位月份' }} ▾</view>
        </picker>
        <view v-if="selectedMonth" class="picker-chip" role="button" tabindex="0" aria-label="回到最新账单" @tap="clearMonth" @keydown.enter.prevent="clearMonth" @keydown.space.prevent="clearMonth">回到最新</view>
      </view>
    </view>
    <view v-if="desktopEnabled && scopeFilterInvalid" class="scope-notice">
      当前筛选项不属于此账本范围。请在钱包或分类筛选中选择“全部”后重试；未自动扩大查询范围。
      <text class="scope-notice-action" role="button" tabindex="0" @tap="clearScopeFilters" @keydown.enter.prevent="clearScopeFilters" @keydown.space.prevent="clearScopeFilters">清除筛选</text>
    </view>
    <view v-if="desktopEnabled && scopeMismatch" class="scope-notice">
      <text>查看范围账本集合已变化，未拼接不同集合的数据。</text>
      <text class="scope-notice-action" role="button" tabindex="0" @tap="loadData(true)" @keydown.enter.prevent="loadData(true)" @keydown.space.prevent="loadData(true)">重新加载</text>
    </view>
    <view v-if="desktopEnabled && scopeInvalid" class="scope-notice">
      <text>所选账本范围已失效，请重新选择查看范围。</text>
    </view>
    <view v-if="desktopEnabled && scopeEmpty" class="scope-notice">当前没有启用账本，未展示账单。</view>

    <!-- 首屏/刷新加载失败：区别于成功空列表，严格不显示「暂无账单/无账本」 -->
    <view id="bill-list-anchor" v-if="loadError && groupedBills.length === 0" class="empty no-ledger-empty">
      <text class="empty-title">加载失败，请重试</text>
      <text class="empty-tip">请检查网络后重新加载</text>
      <view
        class="empty-btn bl-press-scale"
        role="button"
        aria-label="重新加载账单列表"
        hover-class="empty-btn-hover bl-press-touch"
        hover-start-time="0"
        hover-stay-time="100"
        @tap="onRetryLoad"
      >重试</view>
    </view>

    <!-- 无账本空态 -->
    <view id="bill-list-anchor" v-else-if="needsCurrentLedger" class="empty no-ledger-empty">
      <text class="empty-title">请选择账本</text>
      <text class="empty-tip">选择或创建账本后查看账单</text>
      <view class="empty-btn bl-press-scale" role="button" aria-label="去选择或创建账本" hover-class="empty-btn-hover bl-press-touch" hover-start-time="0" hover-stay-time="100" @tap="goSwitchLedger">选择/创建账本</view>
    </view>

    <view id="bill-list-anchor" v-else-if="scopeEmpty" class="empty">
      <text>当前没有启用账本，未展示账单</text>
    </view>

    <view id="bill-list-anchor" v-else-if="scopeFilterInvalid || scopeInvalid || scopeMismatch" class="empty">
      <text v-if="scopeFilterInvalid">当前筛选项不属于此账本范围，请清除筛选后重试。</text>
      <text v-else-if="scopeInvalid">所选账本范围已失效，请重新选择查看范围。</text>
      <text v-else>账本范围已变化，请重新加载后查看。</text>
    </view>

    <!-- 加载中 -->
    <view id="bill-list-anchor" v-else-if="loading && groupedBills.length === 0" class="loading">
      <text>加载中...</text>
    </view>

    <!-- 空态 -->
    <view id="bill-list-anchor" v-else-if="groupedBills.length === 0" class="empty">
      <text>暂无账单</text>
    </view>

    <!-- 时间轴分组列表 -->
    <view id="bill-list-anchor" v-else class="list-wrap">
      <view v-for="group in groupedBills" :key="group.date" class="day-group">
        <view class="day-header">
          <text>{{ group.date }}</text>
          <text v-if="!scopeIsQuery || (scopeMode === SCOPE_CURRENT && group.cnyOnly)" class="day-sum"><text class="income money-in">收 {{ formatYuan(group.income) }}</text> <text class="expense money-out">支 {{ formatYuan(group.expense) }}</text>{{ scopeIsQuery ? '（已加载）' : '' }}</text>
        </view>
        <view
          v-for="item in group.items"
          :key="item.id"
          class="bill-item bl-press-fade"
          @tap="onTap(item)" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80"
        >
          <view class="bill-icon"><category-icon :icon="scopeIsQuery ? item.categoryIcon : categoryIconName(item.categoryId)" :name="scopeIsQuery ? item.categoryName : categoryName(item.categoryId)"/></view>
          <view class="bill-info">
            <view class="bill-title">
              <template v-if="item.type >= 3">
                <text>{{ specialTitle(item) }}</text>
              </template>
              <template v-else>
                <text>{{ scopeIsQuery ? (item.categoryName || '未分类') : categoryName(item.categoryId) }}</text>
                <text class="bill-wallet">{{ scopeIsQuery ? (item.walletName || `#${item.walletId}`) : walletNameOf(item.walletId) }}</text>
              </template>
            </view>
            <text v-if="item.remark" class="bill-remark">{{ item.remark }}</text>
            <view v-if="item.tags && item.tags.length" class="bill-tags">
              <text v-for="tag in item.tags" :key="tag.id" class="bill-tag">{{ tag.name }}</text>
            </view>
            <text v-if="scopeIsQuery" class="bill-ledger">{{ item.ledgerName || `#${item.ledgerId}` }}</text>
            <text class="bill-time">{{ formatBillTime(item.billTime) }}</text>
          </view>
          <view class="bill-amount" :class="amountClass(item.type)">
            <text v-if="item.type === 7">{{ amountText(item) }}</text>
            <text v-else-if="item.type >= 3">{{ scopeIsQuery ? formatScopeAmount(item.amount, item.walletCurrency) : formatYuan(item.amount) }}</text>
            <text v-else>{{ item.type === 1 ? '-' : '+' }}{{ scopeIsQuery ? formatScopeAmount(item.amount, item.walletCurrency) : formatYuan(item.amount) }}</text>
          </view>
        </view>
      </view>
      <view v-if="hasMore" class="load-more bl-press-fade" :class="{ 'bl-press-busy': loading }" @tap="loadMore" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">
        <text>加载更多</text>
      </view>
      <view v-else-if="(scopeIsQuery && billList.length > 0) || (!scopeIsQuery && total > 0)" class="load-more">
        <text>没有更多了</text>
      </view>
    </view>

    <!-- 悬浮记一笔（窄屏 / 已安装 PWA；宽屏普通浏览器改用操作区内按钮） -->
    <view
      v-if="!desktopEnabled"
      class="fab"
      role="button"
      tabindex="0"
      aria-label="记一笔"
      hover-class="fab-hover"
      hover-start-time="0"
      hover-stay-time="80"
      @tap="goAdd"
      @keydown.enter.prevent="goAdd"
      @keydown.space.prevent="goAdd"
    >
      <text class="fab-plus" aria-hidden="true">＋</text>
      <text class="fab-text">记一笔</text>
    </view>
  </view>
</template>

<script>
import { useLedgerStore } from '@/store/ledger'
import { useLedgerScopeStore, SCOPE_CURRENT, SCOPE_ALL, SCOPE_IDS } from '@/store/ledgerScope'
import { useUserStore } from '@/store/user'
import { handleError } from '@/utils/error'
import { formatYuan, formatDate, iconClass } from '@/utils/format'
import { getBillPage, getBillPageScope, previewImport, importBillFile, exportBill } from '@/api/bill'
import { getBillBatchCapability } from '@/api/billBatch'
import { getWalletList } from '@/api/wallet'
import { getCategoryPage } from '@/api/category'
import { getDashboardBundle, listDashboardCards } from '@/api/dashboard'
import { getHomeSummary } from '@/api/stats'
import { purifySuggest, purifyBatch } from '@/api/ai'
import MonthBudgetCard from '@/components/dashboard/MonthBudgetCard.vue'
import MonthExpenseCard from '@/components/dashboard/MonthExpenseCard.vue'
import MonthIncomeCard from '@/components/dashboard/MonthIncomeCard.vue'
import TodayCard from '@/components/dashboard/TodayCard.vue'
import Last7DaysCard from '@/components/dashboard/Last7DaysCard.vue'
import CategoryPieCard from '@/components/dashboard/CategoryPieCard.vue'
import BudgetWarningCard from '@/components/dashboard/BudgetWarningCard.vue'
import CalendarHeatmapCard from '@/components/dashboard/CalendarHeatmapCard.vue'
import LeaderboardCard from '@/components/dashboard/LeaderboardCard.vue'
import CategoryCompareCard from '@/components/dashboard/CategoryCompareCard.vue'
import CategoryIcon from '@/components/CategoryIcon.vue'
import DesktopTabNav from '@/components/DesktopTabNav.vue'
import DesktopLedgerPicker from '@/components/DesktopLedgerPicker.vue'
import { getSessionGeneration } from '@/utils/authToken'

const PAGE_SIZE = 20
const ASIDE_CARD_CODES = ['month_budget', 'budget_warning']
const SCOPE_INVALID_CODE = 1002000005
const SCOPE_FILTER_INVALID_CODE = 1004000023

function sameIdSet(a, b) {
  const left = (a || []).map(String)
  const right = (b || []).map(String)
  if (left.length !== right.length || new Set(left).size !== left.length) return false
  const set = new Set(left)
  return right.every((id) => set.has(id))
}

function isScopeInvalidError(err) {
  return Number(err && err.code) === SCOPE_INVALID_CODE
}

function isScopeFilterInvalidError(err) {
  return Number(err && err.code) === SCOPE_FILTER_INVALID_CODE
}

// 卡片 code → 组件（仅 10 张真实卡；5 张 comingSoon 占位卡不在首页出现）
const CARD_COMPONENT_MAP = {
  month_budget: MonthBudgetCard,
  month_expense: MonthExpenseCard,
  month_income: MonthIncomeCard,
  today: TodayCard,
  last7: Last7DaysCard,
  category_pie: CategoryPieCard,
  budget_warning: BudgetWarningCard,
  calendar_heatmap: CalendarHeatmapCard,
  leaderboard: LeaderboardCard,
  category_compare: CategoryCompareCard,
}

// 卡片 code → bundle 数据字段映射
const CARD_BUNDLE_KEY = {
  month_budget: 'monthBudget',
  month_expense: 'monthExpense',
  month_income: 'monthIncome',
  today: 'today',
  last7: 'last7',
  category_pie: 'categoryPie',
  budget_warning: 'budgetWarning',
  calendar_heatmap: 'calendarHeatmap',
  leaderboard: 'leaderboard',
  category_compare: 'categoryCompare',
}

export default {
  name: 'BillIndex',
  components: { MonthBudgetCard, MonthExpenseCard, MonthIncomeCard, TodayCard, Last7DaysCard, CategoryPieCard, BudgetWarningCard, CalendarHeatmapCard, LeaderboardCard, CategoryCompareCard, CategoryIcon, DesktopTabNav, DesktopLedgerPicker },
  data() {
    return {
      dashboardBundle: null, // 首页 dashboard 数据（bundle 聚合，10 张真实卡数据源）
      dashboardCards: [], // 首页待渲染卡片（cards/list 过滤 enabled=true、comingSoon=false、按 sort 升序）
      cardComponentMap: CARD_COMPONENT_MAP, // 卡片 code → 组件（模板 :is 用）
      typeTabs: [
        { label: '全部', value: 0 },
        { label: '支出', value: 1 },
        { label: '收入', value: 2 },
        { label: '转账', value: 3 },
        { label: '借出', value: 4 },
        { label: '借入', value: 5 },
        { label: '还款', value: 6 },
      ],
      filterType: 0, // 类型筛选：0全部 1支出 2收入
      filterWalletId: null, // 钱包筛选
      filterCategoryId: null, // 分类筛选
      scopeMode: SCOPE_CURRENT,
      scopeIds: [],
      scopeLedgerIds: [],
      scopeLedgers: [],
      scopeEmpty: false,
      scopeInvalid: false,
      scopeMismatch: false,
      scopeFilterInvalid: false,
      scopeIsQuery: false,
      nextCursor: null,
      monthPickerValue: formatDate(new Date(), 'YYYY-MM-DD'),
      selectedMonth: '', // PC 账单时间上界；不限制下界，以便继续向更早分页
      loading: false,
      billList: [], // 已加载账单（按 query 递增）
      total: 0,
      pageNo: 1,
      hasMore: true,
      monthIncome: 0,
      monthExpense: 0,
      monthBalance: 0,
      wallets: [], // 钱包列表用于名称映射
      categories: [], // 分类列表（预置+当前账本合并）用于名称映射
      showPreview: false, // 导入预览弹层是否显示
      importing: false, // 是否正在解析/正式导入
      exporting: false, // 是否正在导出
      preview: {}, // 预览数据
      fileForImport: null, // 暂存待导入文件（确认时复用）
      showPurify: false, // AI 净化预览弹层是否显示
      purifyLoading: false, // AI 净化建议请求中
      purifySubmitting: false, // AI 净化确认写入中
      purifyItems: [], // AI 净化建议条目（预览）
      loadSeq: 0, // 加载请求序号：账本切换/重复 onShow 时仅采纳最新一次结果
      dashboardRequestSeq: 0,
      monthStatSeq: 0, // 月统计请求序号：仅采纳最新一次结果
      loadError: false, // 首屏/刷新主数据加载失败标记（仅在有数据前生效；成功空列表不置位）
      billBatchEnabled: false, // 批量账单独立开关；关闭时隐藏“批量”入口（真实权限仍在后端）
      desktopEnabled: false, // 宽屏普通浏览器（DesktopTabNav 门控同步；不触发业务重载）
      desktopWide: false, // >=1280：启用右侧摘要/预算列
      helpVisible: false, // 导入/导出说明是否展开（悬停/聚焦临时、点击固定）
      helpPinned: false, // 说明是否被点击固定（固定后才用遮罩响应点外关闭）
    }
  },
  computed: {
    currentLedger() {
      return this.ledgerStore.currentLedger
    },
    currentLedgerId() {
      return this.ledgerStore.currentLedgerId
    },
    needsCurrentLedger() {
      return this.desktopEnabled
        ? this.scopeMode === SCOPE_CURRENT && (this.currentLedgerId === null || this.currentLedgerId === undefined || this.currentLedgerId === '')
        : !this.currentLedgerId
    },
    scopeRequestKey() {
      if (this.scopeMode === SCOPE_ALL) return 'ALL'
      if (this.scopeMode === SCOPE_IDS) return 'SELECTED:' + this.scopeIds.map(String).slice().sort().join(',')
      return 'CURRENT:' + (this.currentLedgerId === null || this.currentLedgerId === undefined ? '' : String(this.currentLedgerId))
    },
    // 钱包筛选下拉选项（含"全部"）
    walletOptions() {
      const options = this.scopeIsQuery
        ? this.wallets.filter((w) => w.archivedMergeSource !== true).map((w) => ({
          ...w,
          displayName: this.scopeOptionName(w.name, w.ledgerId, this.wallets, w.id),
        }))
        : this.wallets.map((w) => ({ ...w, displayName: w.name }))
      return [{ id: null, displayName: '全部钱包' }, ...options]
    },
    // 分类筛选下拉选项（含"全部"，仅一级分类用于筛选）
    categoryOptions() {
      const tops = this.categories.filter((c) => c.parentId === 0 || c.parentId === '0')
      return [{ id: null, displayName: '全部分类' }, ...tops.map((c) => ({
        ...c,
        displayName: this.scopeIsQuery ? this.scopeOptionName(c.name, c.ledgerId, this.categories, c.id) : c.name,
      }))]
    },
    walletName() {
      const found = this.wallets.find((w) => String(w.id) === String(this.filterWalletId))
      return found ? (this.scopeIsQuery ? this.scopeOptionName(found.name, found.ledgerId, this.wallets, found.id) : found.name) : ''
    },
    filterCategoryName() {
      const found = this.categories.find((c) => String(c.id) === String(this.filterCategoryId))
      return found ? (this.scopeIsQuery ? this.scopeOptionName(found.name, found.ledgerId, this.categories, found.id) : found.name) : ''
    },
    // 按日期分组
    groupedBills() {
      const groups = []
      const map = {}
      this.billList.forEach((item) => {
        const date = formatDate(item.billTime, 'YYYY-MM-DD')
        if (!map[date]) {
          map[date] = { date, items: [], income: 0, expense: 0, cnyOnly: true }
          groups.push(map[date])
        }
        const group = map[date]
        group.items.push(item)
        // 与统计口径一致：不计入收支的账单展示但日小计不计入（兼容 JSON 字符串/数字）
        if (Number(item.excludeFromStat) === 1) return
        const type = Number(item.type)
        if (this.scopeIsQuery && (this.scopeMode !== SCOPE_CURRENT || item.walletCurrency !== 'CNY')) {
          group.cnyOnly = false
          return
        }
        if (type === 1) group.expense += Number(item.amount) || 0
        else if (type === 2) group.income += Number(item.amount) || 0
        else if (this.scopeIsQuery) group.cnyOnly = false
      })
      return groups
    },
    // 宽屏时预算类卡片进入右侧列；窄屏保持原有 dashboardCards 顺序与入口
    mainDashboardCards() {
      if (!this.desktopWide) return this.dashboardCards
      return this.dashboardCards.filter((card) => !ASIDE_CARD_CODES.includes(card.cardCode))
    },
    asideDashboardCards() {
      if (!this.desktopWide) return []
      return this.dashboardCards.filter((card) => ASIDE_CARD_CODES.includes(card.cardCode))
    },
  },
  created() {
    this.ledgerStore = useLedgerStore()
    this.scopeStore = useLedgerScopeStore()
    this.syncActiveScope()
  },
  async onShow() {
    // 启动恢复未完成前先等待（init 内已加载本人账本）；避免用旧/空账本调用私有 API
    const status = await useUserStore().whenReady()
    if (status === 'unavailable') {
      // 账本/恢复暂时失败：展示可重试入口，不发起私有请求
      this.loadError = true
      this.loading = false
      return
    }
    if (status !== 'ready' && !useUserStore().isLogin) {
      // 未登录/无会话：由 App.checkLogin 跳转处理，不发起私有请求
      return
    }
    // 每次回到首页都重置到第一页重新加载（快速切换账本/重复 onShow 由 loadSeq 兜底竞态）
    this.loadData(true)
    this.loadDashboard()
    this.loadBillBatchCapability()
  },
  onPullDownRefresh() {
    this.loadData(true)
    this.loadDashboard()
  },
  onReachBottom() {
    this.loadMore()
  },
  methods: {
    formatYuan, // 将 import 的 formatYuan 注册为组件方法，模板 _ctx.formatYuan 可命中
    syncActiveScope() {
      this.scopeStore.ensureSession()
      this.scopeMode = this.scopeStore.mode
      this.scopeIds = this.scopeStore.fixedIds.map(String)
    },
    activeScopeRequest() {
      if (this.scopeMode === SCOPE_ALL) return { mode: SCOPE_ALL, ids: [] }
      if (this.scopeMode === SCOPE_IDS) return { mode: SCOPE_IDS, ids: this.scopeIds.map(String) }
      return {
        mode: SCOPE_CURRENT,
        ids: this.currentLedgerId === null || this.currentLedgerId === undefined || this.currentLedgerId === ''
          ? []
          : [String(this.currentLedgerId)],
      }
    },
    activeListKey() {
      return [
        this.scopeRequestKey,
        this.filterType,
        this.filterWalletId === null ? '' : String(this.filterWalletId),
        this.filterCategoryId === null ? '' : String(this.filterCategoryId),
        this.selectedMonth,
      ].join('|')
    },
    onScopeChanged() {
      this.syncActiveScope()
      this.loadData(true)
    },
    scopeOptionName(name, ledgerId, options, optionId) {
      const ledger = this.scopeLedgers.find((item) => String(item.id) === String(ledgerId))
      const sameName = options.filter((item) => String(item.name) === String(name))
      const sameLedgerName = sameName.some((item) => String(item.ledgerId) === String(ledgerId) && String(item.id) !== String(optionId))
      const otherLedgerSameName = sameName.some((item) => String(item.ledgerId) !== String(ledgerId))
      const otherLedger = this.scopeLedgers.find((item) => String(item.id) !== String(ledgerId)
        && String(item.name) === String(ledger && ledger.name))
      const ledgerLabel = ledger ? `${ledger.name}${otherLedgerSameName && otherLedger ? ` (#${ledger.id})` : ''}` : (String(ledgerId) === '0' ? '预置' : '')
      const optionLabel = sameLedgerName ? ` (#${optionId})` : ''
      return ledgerLabel ? `${name} · ${ledgerLabel}${optionLabel}` : `${name}${optionLabel}`
    },
    formatScopeAmount(amount, currency) {
      if (currency === 'CNY') return formatYuan(amount)
      return `${amount === null || amount === undefined ? '' : amount}${currency ? ` ${currency}` : ''}`
    },
    clearScopeFilters() {
      this.filterWalletId = null
      this.filterCategoryId = null
      this.resetAndReload()
    },
    async loadScopeBills(seq, pageNo, expectedCursor = null) {
      const request = this.activeScopeRequest()
      const requestKey = this.scopeRequestKey
      const queryKey = this.activeListKey()
      const sessionGeneration = getSessionGeneration()
      if (request.mode === SCOPE_CURRENT && !request.ids.length) return false
      const body = request.mode === SCOPE_ALL
        ? { scope: 'ALL' }
        : { scope: 'SELECTED', ledgerIds: request.ids.map(String) }
      body.pageSize = PAGE_SIZE
      if (pageNo > 1) body.cursor = expectedCursor
      if (this.filterType !== 0) body.type = Number(this.filterType)
      if (this.filterWalletId !== null && this.filterWalletId !== undefined) body.walletId = String(this.filterWalletId)
      if (this.filterCategoryId !== null && this.filterCategoryId !== undefined) body.categoryId = String(this.filterCategoryId)
      if (this.selectedMonth) {
        const [year, month] = this.selectedMonth.split('-').map(Number)
        const nextYear = month === 12 ? year + 1 : year
        const nextMonth = month === 12 ? 1 : month + 1
        body.billTimeEnd = `${nextYear}-${String(nextMonth).padStart(2, '0')}-01 00:00:00`
      }
      try {
        const res = await getBillPageScope(body)
        if (seq !== this.loadSeq
            || requestKey !== this.scopeRequestKey
            || queryKey !== this.activeListKey()
            || sessionGeneration !== getSessionGeneration()
            || !this.desktopEnabled) return false
        if (!res || res.scope !== body.scope || !Array.isArray(res.ledgerIds) || !Array.isArray(res.ledgers) || !Array.isArray(res.list)
            || typeof res.hasMore !== 'boolean') {
          throw new Error('账单范围分页数据格式异常')
        }
        const actualIds = res.ledgerIds.map(String)
        if (new Set(actualIds).size !== actualIds.length) throw new Error('账单范围账本集合重复')
        if (request.mode !== SCOPE_ALL && !sameIdSet(actualIds, request.ids)) {
          this.scopeMismatch = true
          this.billList = []
          this.nextCursor = null
          this.hasMore = false
          return false
        }
        if (pageNo > 1 && !sameIdSet(actualIds, this.scopeLedgerIds)) {
          this.scopeMismatch = true
          this.billList = []
          this.nextCursor = null
          this.hasMore = false
          return false
        }
        if (pageNo === 1) {
          this.scopeLedgerIds = actualIds
          this.scopeLedgers = res.ledgers
          this.scopeIsQuery = true
          if (!Array.isArray(res.wallets) || !Array.isArray(res.categories)) {
            throw new Error('账单范围首屏选项数据格式异常')
          }
          this.wallets = res.wallets
          this.categories = res.categories
        }
        if (request.mode === SCOPE_ALL && actualIds.length === 0) {
          this.scopeEmpty = true
          this.billList = []
          this.hasMore = false
          this.nextCursor = null
          return true
        }
        this.scopeEmpty = false
        this.billList = pageNo === 1 ? res.list : this.billList.concat(res.list)
        this.hasMore = res.hasMore
        if (res.hasMore) {
          if (typeof res.nextCursor !== 'string' || !res.nextCursor) throw new Error('账单范围分页游标无效')
          this.nextCursor = res.nextCursor
        } else {
          this.nextCursor = null
        }
        return true
      } catch (err) {
        if (seq !== this.loadSeq
            || requestKey !== this.scopeRequestKey
            || queryKey !== this.activeListKey()
            || sessionGeneration !== getSessionGeneration()) return false
        if (isScopeInvalidError(err)) {
          this.scopeInvalid = true
          this.billList = []
          this.hasMore = false
          this.nextCursor = null
          return false
        }
        if (isScopeFilterInvalidError(err)) {
          this.scopeFilterInvalid = true
          this.billList = []
          this.hasMore = false
          this.nextCursor = null
          return false
        }
        throw err
      }
    },
    // 仅切换布局状态；PC 普通浏览器改用范围分页，移动/PWA 保持旧账单路径。
    onDesktopModeChange(mode) {
      const desktopEnabled = !!(mode && mode.desktop)
      const desktopWide = desktopEnabled && !!(mode && mode.wide)
      if (this.desktopEnabled === desktopEnabled && this.desktopWide === desktopWide) return
      this.desktopEnabled = desktopEnabled
      this.desktopWide = desktopWide
      if (useUserStore().isLogin) this.loadData(true)
    },
    // 显式选择账本后才触发：store 已切换 currentLedgerId，这里原地刷新账单与仪表盘。
    // 不改筛选、不改导入/导出进行中的选择；失败由各加载函数既有错误态处理。
    onLedgerChanged() {
      this.syncActiveScope()
      this.loadData(true)
      this.loadDashboard()
    },
    // 异步加载首页 dashboard 卡片数据（失败降级为不渲染卡片，不影响账单主列表）
    // dashboard 请求序号独立于账单筛选/分页序号。
    async loadDashboard() {
      const seq = ++this.dashboardRequestSeq
      const ledgerId = this.currentLedgerId
      this.dashboardBundle = null
      this.dashboardCards = []
      if (!ledgerId) {
        return
      }
      const stale = () => seq !== this.dashboardRequestSeq || ledgerId !== this.currentLedgerId
      let bundle = null
      try {
        // 1) bundle：10 张真实卡的数据聚合
        bundle = (await getDashboardBundle(ledgerId)) || {}
        if (stale()) return
        this.dashboardBundle = bundle
      } catch (err) {
        if (stale()) return
        this.dashboardBundle = {}
        this.dashboardCards = []
        return
      }
      try {
        // 2) cards/list：按 enabled=true、comingSoon=false、sort 升序取卡片定义
        const cards = (await listDashboardCards(ledgerId)) || []
        if (stale()) return
        const enabled = cards
          .filter((c) => c.enabled === 1 && !c.comingSoon && CARD_COMPONENT_MAP[c.cardCode])
          .slice()
          .sort((a, b) => (Number(a.sort) || 0) - (Number(b.sort) || 0))
        this.dashboardCards = enabled.map((c) => ({
          cardCode: c.cardCode,
          data: bundle[CARD_BUNDLE_KEY[c.cardCode]] || null,
        }))
      } catch (err) {
        if (stale()) return
        // 管理页配置接口失败时降级：仍渲染 bundle 提供的真实卡（按 bundle 定义顺序），不影响账单主列表
        const codes = (bundle.enabledCodes || []).filter((code) => CARD_COMPONENT_MAP[code])
        this.dashboardCards = codes.map((code) => ({
          cardCode: code,
          data: bundle[CARD_BUNDLE_KEY[code]] || null,
        }))
      }
    },
    // 预算与预警卡均进入预算管理页。
    onCardTap(cardCode) {
      if (cardCode === 'month_budget' || cardCode === 'budget_warning') {
        this.goBudget()
      }
    },
    // 预算卡点击进预算管理页
    goBudget() {
      uni.navigateTo({
        url: '/pages/budget/index',
        fail: () => {
          uni.showToast({ title: '打开预算失败，请重试', icon: 'none' })
        },
      })
    },
    // 热力图单日：PC 跳搜索当日账单；移动端进日历 tab（首页不承载整月日历）
    onHeatmapDay(date) {
      if (!/^\d{4}-\d{2}-\d{2}$/.test(date || '')) return
      if (!this.desktopEnabled) {
        uni.switchTab({
          url: '/pages/calendar/index',
          fail: () => {
            uni.showToast({ title: '打开日历失败，请重试', icon: 'none' })
          },
        })
        return
      }
      const ledgerId = this.currentLedgerId
      if (!ledgerId) {
        uni.showToast({ title: '请先选择账本', icon: 'none' })
        return
      }
      const [year, month, day] = date.split('-').map(Number)
      const end = formatDate(new Date(year, month - 1, day + 1), 'YYYY-MM-DD')
      this.openSearchDrill({
        dateStart: `${date} 00:00:00`,
        dateEnd: `${end} 00:00:00`,
        ledgerId,
        title: `${date.slice(5)} 账单`,
      })
    },
    // 排行分类：PC 点击行跳该分类当月账单（移动端不提供下钻）
    onLeaderboardCategory(payload) {
      if (!this.desktopEnabled) return
      const ledgerId = this.currentLedgerId
      const categoryId = payload && payload.categoryId
      if (!ledgerId || categoryId === null || categoryId === undefined || categoryId === '') return
      const month = (this.dashboardBundle && this.dashboardBundle.leaderboard && this.dashboardBundle.leaderboard.month) || ''
      if (!/^\d{4}-\d{2}$/.test(month)) return
      const [year, monthNumber] = month.split('-').map(Number)
      const nextYear = monthNumber === 12 ? year + 1 : year
      const nextMonth = monthNumber === 12 ? 1 : monthNumber + 1
      this.openSearchDrill({
        dateStart: `${month}-01 00:00:00`,
        dateEnd: `${nextYear}-${String(nextMonth).padStart(2, '0')}-01 00:00:00`,
        categoryId: String(categoryId),
        type: 1,
        ledgerId,
        title: `${(payload && payload.name) || '分类'} · ${Number(month.slice(5))}月`,
      })
    },
    // 与统计页下钻参数保持一致：账本/标题按字符串原样传递，标题编码
    openSearchDrill({ dateStart, dateEnd, categoryId, type, ledgerId, title }) {
      const query = [
        'dateStart=' + encodeURIComponent(dateStart),
        'dateEnd=' + encodeURIComponent(dateEnd),
        'ledgerId=' + encodeURIComponent(String(ledgerId)),
        'title=' + encodeURIComponent(title || ''),
      ]
      if (categoryId) query.push('categoryId=' + encodeURIComponent(categoryId))
      if (type) query.push('type=' + encodeURIComponent(String(type)))
      uni.navigateTo({ url: '/pages/bill/search?' + query.join('&') })
    },
    // 加载账本、映射数据与首屏账单（串行化：先确保 currentLedgerId，再加载分页账单与月统计）
    async loadData(refresh = false) {
      const seq = ++this.loadSeq
      this.syncActiveScope()
      // try 外声明：catch/finally 安全引用（进入有效账本后才赋值）
      let ledgerId = null
      // 首屏/刷新开始立即进入加载态并清错误态，避免短暂显示「暂无账单」
      this.loading = true
      this.loadError = false
      if (refresh) {
        this.pageNo = 1
        this.billList = []
        this.nextCursor = null
        this.scopeEmpty = false
        this.scopeInvalid = false
        this.scopeMismatch = false
        this.scopeFilterInvalid = false
      }
      try {
        if (this.desktopEnabled) {
          if (this.scopeMode === SCOPE_CURRENT && !this.currentLedgerId) {
            await this.ledgerStore.loadLedgerList()
          }
          if (seq !== this.loadSeq) return
          if (this.scopeMode === SCOPE_CURRENT && !this.currentLedgerId) {
            this.billList = []
            this.scopeIsQuery = false
            this.hasMore = false
            return
          }
          this.scopeIsQuery = true
          await this.loadScopeBills(seq, 1, null)
          return
        }
        if (!this.currentLedgerId) {
          await this.ledgerStore.loadLedgerList()
        }
        this.scopeIsQuery = false
        // 本轮已失效（期间新 loadData/resetAndReload 启动）：不继续查询也不写状态
        if (seq !== this.loadSeq) return
        if (!this.currentLedgerId) {
          this.loading = false
          uni.stopPullDownRefresh()
          return
        }
        ledgerId = this.currentLedgerId
        // loadMaps 返回数据，确认本轮 seq+ledger 仍当前后才提交（旧请求不得改 maps）
        const maps = await this.loadMaps(ledgerId)
        if (seq === this.loadSeq && ledgerId === this.currentLedgerId) {
          this.wallets = maps.wallets
          this.categories = maps.categories
        }
        // 先账单分页、后月统计（两请求在串行段内，快速切换账本由序号+账本 id 兜底）
        await this.loadBills(seq, ledgerId)
        await this.loadStats(seq, ledgerId)
      } catch (err) {
        // 主加载失败：置错误态（重试按钮）；加载更多失败由 loadMore 单独处理，不置错误态。
        // 旧请求（期间已启动新加载/切账本）失败不弹错误，避免新请求成功后弹旧错误
        if (seq === this.loadSeq && this.billList.length === 0) {
          this.loadError = true
        }
        if (seq === this.loadSeq && ledgerId !== null && ledgerId === this.currentLedgerId) {
          handleError(err)
        }
      } finally {
        // 仅采纳最新一次请求的结束状态，避免旧请求覆盖新账本的 loading
        if (seq === this.loadSeq) {
          this.loading = false
          uni.stopPullDownRefresh()
        }
      }
    },
    // 重试：恢复暂时失败时先重试登录恢复；否则重新执行主数据加载 + 必要 dashboard 加载
    onRetryLoad() {
      if (useUserStore().restoreStatus === 'unavailable') {
        this.loading = true
        useUserStore()
          .retryRestore()
          .then((status) => {
            if (status === 'ready') {
              this.loadError = false
              this.loadData(true)
              this.loadDashboard()
            } else {
              this.loading = false
              this.loadError = true
            }
          })
        return
      }
      this.loadData(true)
      this.loadDashboard()
    },
    // 加载钱包列表 + 分类映射（预置分类 ledgerId=0 和当前账本合并去重）
    // 返回数据，由调用方确认本轮 seq+ledger 仍当前后再提交，避免旧账本数据覆盖。
    // CommonResult 已在 request 层解包：此处结构异常（非数组）显式抛错，由主 loadData 进入 loadError，
    // 不静默写坏状态；preset/private 分类各自安全处理，避免 .forEach/.find 崩溃。
    async loadMaps(ledgerId) {
      const [wallets, presetCats, ownCats] = await Promise.all([
        getWalletList(ledgerId),
        getCategoryPage({ pageNo: 1, pageSize: -1, ledgerId: 0 }),
        getCategoryPage({ pageNo: 1, pageSize: -1, ledgerId }),
      ])
      if (!Array.isArray(wallets)) {
        throw new Error('钱包列表数据格式异常')
      }
      const presetList = (presetCats && Array.isArray(presetCats.list)) ? presetCats.list : []
      const ownList = (ownCats && Array.isArray(ownCats.list)) ? ownCats.list : []
      // 合并去重：以 id 为准，后出现的覆盖（各自安全遍历，元素结构异常跳过）
      const catMap = new Map()
      presetList.forEach((c) => {
        if (c && typeof c === 'object' && c.id !== null && c.id !== undefined) catMap.set(c.id, c)
      })
      ownList.forEach((c) => {
        if (c && typeof c === 'object' && c.id !== null && c.id !== undefined) catMap.set(c.id, c)
      })
      return { wallets, categories: Array.from(catMap.values()) }
    },
    // 本月统计：后端 /stats/home-summary 聚合（口径：type 1/2、过滤 excludeFromStat=1、左闭右开）
    // 捕获本次账本 id，写状态前确认未切账本；seq 由主加载调用方传入（独立调用为 null，仅按统计序号）
    async loadStats(seq = null, ledgerId = this.currentLedgerId) {
      const statSeq = ++this.monthStatSeq
      try {
        const res = (await getHomeSummary({ ledgerId })) || {}
        // 仅采纳最新一次请求结果，避免快速切换账本时旧账本统计覆盖新账本
        if (statSeq !== this.monthStatSeq) return
        if (ledgerId !== this.currentLedgerId) return
        if (seq !== null && seq !== this.loadSeq) return
        this.monthIncome = Number(res.totalIncome) || 0
        this.monthExpense = Number(res.totalExpense) || 0
        this.monthBalance = Number(res.balance) || 0
      } catch (err) {
        if (statSeq !== this.monthStatSeq) return
        if (seq !== null && seq !== this.loadSeq) return
        // 旧请求（期间已切账本）失败不弹错误
        if (ledgerId !== this.currentLedgerId) return
        handleError(err)
      }
    },
    // 加载账单分页（seq/ledgerId 由调用方传入：旧请求不得改 billList/total/hasMore）
    async loadBills(seq = this.loadSeq, ledgerId = this.currentLedgerId) {
      const params = {
        pageNo: this.pageNo,
        pageSize: PAGE_SIZE,
        ledgerId,
      }
      if (this.filterType !== 0) params.type = this.filterType
      if (this.filterWalletId) params.walletId = this.filterWalletId
      if (this.filterCategoryId) params.categoryId = this.filterCategoryId
      if (this.selectedMonth) {
        const [year, month] = this.selectedMonth.split('-').map(Number)
        const nextYear = month === 12 ? year + 1 : year
        const nextMonth = month === 12 ? 1 : month + 1
        params.billTimeEnd = `${nextYear}-${String(nextMonth).padStart(2, '0')}-01 00:00:00`
      }
      const res = await getBillPage(params)
      const list = (res && res.list) || []
      // 旧请求（账本切换/重复 onShow/筛选重载）结果丢弃，避免追加到新列表
      if (seq !== this.loadSeq || ledgerId !== this.currentLedgerId) return
      this.total = (res && res.total) || 0
      this.billList = this.billList.concat(list)
      this.hasMore = this.billList.length < this.total
    },
    // 触底加载更多：本轮 seq/ledger 仍当前才写状态；失败仅回退本轮页码
    async loadMore() {
      if (!this.hasMore || this.loading) return
      const seq = this.loadSeq
      if (this.desktopEnabled) {
        const cursor = this.nextCursor
        this.loading = true
        this.pageNo += 1
        try {
          await this.loadScopeBills(seq, this.pageNo, cursor)
        } catch (err) {
          if (seq === this.loadSeq) {
            this.pageNo -= 1
            handleError(err)
          }
        } finally {
          if (seq === this.loadSeq) this.loading = false
        }
        return
      }
      const ledgerId = this.currentLedgerId
      this.loading = true
      this.pageNo += 1
      try {
        await this.loadBills(seq, ledgerId)
      } catch (err) {
        // 仅本轮回退页码（期间未启动新加载）；保留已有列表与页码语义。
        // 旧请求（期间已启动新加载/切账本）失败不弹错误
        if (seq === this.loadSeq) {
          this.pageNo -= 1
          handleError(err)
        }
      } finally {
        if (seq === this.loadSeq) {
          this.loading = false
        }
      }
    },
    // 类型 tab 切换
    onTypeChange(value) {
      if (this.filterType === value) return
      this.filterType = value
      this.resetAndReload()
    },
    onWalletChange(e) {
      const idx = Number(e.detail.value)
      this.filterWalletId = (this.walletOptions[idx] || {}).id
      this.resetAndReload()
    },
    onCategoryChange(e) {
      const idx = Number(e.detail.value)
      this.filterCategoryId = (this.categoryOptions[idx] || {}).id
      this.resetAndReload()
    },
    onMonthChange(e) {
      const value = String(e.detail.value || '')
      const match = value.match(/^(\d{4})-(\d{2})/)
      if (!match) return
      this.monthPickerValue = value
      this.selectedMonth = `${match[1]}-${match[2]}`
      this.resetAndReload(true)
    },
    clearMonth() {
      if (!this.selectedMonth) return
      this.selectedMonth = ''
      this.monthPickerValue = formatDate(new Date(), 'YYYY-MM-DD')
      this.resetAndReload(true)
    },
    // 筛选变化后回到第一页重新加载
    resetAndReload(scrollToList = false) {
      if (this.desktopEnabled) {
        const seq = this.loadSeq + 1
        this.loadData(true).then(() => {
          if (!scrollToList || seq !== this.loadSeq || this.loadError || this.scopeFilterInvalid || this.scopeInvalid || this.scopeMismatch) return
          this.$nextTick(() => {
            if (seq !== this.loadSeq || this.loadError || this.scopeFilterInvalid || this.scopeInvalid || this.scopeMismatch) return
            const anchor = document.getElementById('bill-list-anchor')
            if (anchor) anchor.scrollIntoView({ behavior: 'smooth', block: 'start' })
          })
        })
        return
      }
      // 递增序号使在途的旧列表请求失效，避免新旧结果重复追加
      const seq = ++this.loadSeq
      const ledgerId = this.currentLedgerId
      this.pageNo = 1
      this.billList = []
      this.loadError = false
      this.loading = true
      this.loadBills(seq, ledgerId)
        .catch((err) => {
          // 本轮仍当前且第一页失败无数据：置错误态，严格不显示「暂无账单」；
          // 旧请求（期间已启动新加载/切账本）失败不弹错误
          if (seq === this.loadSeq && this.billList.length === 0) {
            this.loadError = true
          }
          if (seq === this.loadSeq && ledgerId === this.currentLedgerId) {
            handleError(err)
          }
        })
        .finally(() => {
          if (seq === this.loadSeq) {
            this.loading = false
            if (scrollToList && !this.loadError) {
              this.$nextTick(() => uni.pageScrollTo({ selector: '#bill-list-anchor', duration: 0 }))
            }
          }
        })
    },
    // 本月起止时间（/stats/home-summary 缺省即当前月，保留以兼容历史调用语义；当前未再使用）
    monthRange() {
      const now = new Date()
      const start = formatDate(now, 'YYYY-MM') + '-01 00:00:00'
      const end = formatDate(now, 'YYYY-MM-DD') + ' 23:59:59'
      return { start, end }
    },
    // 分类名映射
    categoryName(id) {
      const c = this.categories.find((x) => String(x.id) === String(id))
      return c ? c.name : '未分类'
    },
    // 分类图标映射
    categoryIcon(id) {
      const c = this.categories.find((x) => String(x.id) === String(id))
      return iconClass(c && c.icon)
    },
    // 分类图标名（彩色 SVG symbol 的 font_class，如 'canyinmeishi'）
    categoryIconName(id) {
      const c = this.categories.find((x) => String(x.id) === String(id))
      return (c && c.icon) || ''
    },
    // 钱包名映射
    walletNameOf(id) {
      const w = this.wallets.find((x) => String(x.id) === String(id))
      return w ? w.name : ''
    },
    // 特殊类型标题：3转账「主钱包 → 关联钱包」、4借出「钱包A → 应收款B」、5借入「应付款B → 钱包A」、6还款「钱包A → 应付款B」
    specialTitle(item) {
      if (item.type === 7) return '退款记录'
      const wallet = (this.scopeIsQuery ? item.walletName : this.walletNameOf(item.walletId)) || `#${item.walletId}`
      const debt = (this.scopeIsQuery ? item.fromWalletName : this.walletNameOf(item.fromWalletId)) || `#${item.fromWalletId}`
      if (item.type === 5) {
        return `${debt} → ${wallet}`
      }
      return `${wallet} → ${debt}`
    },
    // 退款记录金额语义：后端为正数退款模型，展示「+退款 金额」，不误显示为普通支出
    amountText(item) {
      const amount = this.scopeIsQuery
        ? this.formatScopeAmount(item.amount, item.walletCurrency)
        : formatYuan(item.amount)
      if (item.type === 7) return '+退款 ' + amount
      return amount
    },
    // 金额样式：退款记录用绿色标识（与收入同色系，语义为「钱加回钱包」）
    amountClass(type) {
      if (type === 7) return 'refund money-in'
      if (type === 1) return 'expense money-out'
      if (type === 2) return 'income money-in'
      return 'transfer money-neutral'
    },
    // 账单时间展示（HH:mm）
    formatBillTime(t) {
      return formatDate(t, 'HH:mm')
    },
    // 跳转账本切换
    goSwitchLedger() {
      uni.navigateTo({ url: '/pages/ledger/list' })
    },
    // 点击行：进入详情
    onTap(item) {
      const readOnly = this.scopeIsQuery && this.scopeMode !== SCOPE_CURRENT
      uni.navigateTo({ url: `/pages/bill/detail?id=${item.id}${readOnly ? '&readOnly=1' : ''}` })
    },
    // 悬浮记一笔
    goAdd() {
      uni.navigateTo({ url: '/pages/bill/add' })
    },
    // 跳转全局搜索页
    goSearch() {
      uni.navigateTo({ url: `/pages/bill/search?ledgerId=${this.currentLedgerId || ''}` })
    },
    goBatch() {
      if (!this.currentLedgerId) {
        handleError({ code: -1, msg: '请先选择账本' })
        return
      }
      uni.navigateTo({ url: '/pages/bill/batch' })
    },
    // 导入/导出说明：默认收起；悬停/聚焦临时展开，点击固定，点外或 Esc 关闭。
    // 弹层与问号同属 .help-wrap，移入弹层不会触发 mouseleave；Esc 后不再因指针/焦点停留而重开。
    onHelpEnter() {
      this.clearHelpHideTimer()
      this.helpVisible = true
    },
    onHelpLeave() {
      if (this.helpPinned) return
      this.clearHelpHideTimer()
      this._helpHideTimer = setTimeout(() => {
        this._helpHideTimer = null
        if (!this.helpPinned) this.helpVisible = false
      }, 120)
    },
    onHelpFocusIn() {
      this.clearHelpHideTimer()
      this.helpVisible = true
    },
    onHelpFocusOut() {
      if (this.helpPinned) return
      this.helpVisible = false
    },
    toggleHelpPin() {
      if (this.helpPinned) {
        this.closeHelp()
        return
      }
      this.clearHelpHideTimer()
      this.helpPinned = true
      this.helpVisible = true
    },
    closeHelp() {
      this.clearHelpHideTimer()
      this.helpPinned = false
      this.helpVisible = false
    },
    clearHelpHideTimer() {
      if (this._helpHideTimer) {
        clearTimeout(this._helpHideTimer)
        this._helpHideTimer = null
      }
    },
    async loadBillBatchCapability() {
      try {
        const res = await getBillBatchCapability()
        this.billBatchEnabled = !!(res && res.enabled)
      } catch (e) {
        // 关闭时 Controller 不注册，探测 404；UI 隐藏入口，不做安全判断
        this.billBatchEnabled = false
      }
    },
    // 顶栏"更多"：ActionSheet 入口
    onMore() {
      uni.showActionSheet({
        itemList: ['导出账单', '周期记账', 'AI识图', '模板记账', 'AI净化'],
        success: (res) => {
          const items = ['导出账单', '周期记账', 'AI识图', '模板记账', 'AI净化']
          const label = items[res.tapIndex]
          if (label === '导出账单') {
            this.onExport()
          } else if (label === '周期记账') {
            uni.navigateTo({ url: '/pages/recurring/list' })
          } else if (label === 'AI识图') {
            uni.navigateTo({ url: '/pages/ai/ocr' })
          } else if (label === '模板记账') {
            uni.navigateTo({ url: '/pages/bill/add?mode=template' })
          } else if (label === 'AI净化') {
            this.onPurify()
          }
        }
      })
    },
    // 选择文件上传并预览（导入入口；导出中禁止重复触发）
    onImport() {
      if (this.exporting || this.importing) {
        uni.showToast({ title: '导入/导出进行中，请稍候', icon: 'none' })
        return
      }
      if (!this.currentLedgerId) {
        handleError({ code: -1, msg: '请先选择账本' })
        return
      }
      // #ifdef H5
      // H5 下通过 input type=file 选取 Excel 文件（DOM 仅 H5 存在）
      const input = document.createElement('input')
      input.type = 'file'
      input.accept = '.xls,.xlsx'
      input.onchange = () => {
        const file = input.files && input.files[0]
        if (!file) return
        this.doPreview(file)
      }
      input.click()
      // #endif
      // #ifndef H5
      // 非 H5：uni.chooseFile 选取 Excel 文件（返回 tempFilePath，上传沿用 uni.uploadFile filePath 契约）
      if (typeof uni.chooseFile === 'function') {
        uni.chooseFile({
          count: 1,
          extension: ['xls', 'xlsx'],
          success: (res) => {
            const path = res.tempFiles && res.tempFiles[0] ? res.tempFiles[0].path : (res.tempFilePaths && res.tempFilePaths[0])
            if (!path) return
            this.doPreview(path)
          },
          fail: () => {
            // 用户取消选择不提示；其余失败明确提示
            uni.showToast({ title: '未选择文件或当前平台不支持选择文件', icon: 'none' })
          },
        })
      } else {
        uni.showToast({ title: '当前平台暂不支持导入文件', icon: 'none' })
      }
      // #endif
    },
    // 调用预览接口
    async doPreview(file) {
      this.importing = true
      uni.showLoading({ title: '解析中...' })
      try {
        const res = await previewImport(file, this.currentLedgerId)
        this.preview = res || {}
        this.fileForImport = file // 暂存文件供确认导入复用
        this.showPreview = true
      } catch (err) {
        handleError(err)
      } finally {
        this.importing = false
        uni.hideLoading()
      }
    },
    // 关闭预览弹层
    closePreview() {
      if (this.importing) return
      this.showPreview = false
      this.preview = {}
    },
    // 确认导入
    async confirmImport() {
      if (this.importing || !this.fileForImport) return
      this.importing = true
      try {
        const res = await importBillFile(this.fileForImport, this.currentLedgerId)
        uni.showToast({ title: `导入成功:${res.success}条，跳过:${res.skipped}`, icon: 'none' })
        this.fileForImport = null
        this.showPreview = false
        this.preview = {}
        // 刷新当前列表与统计
        this.resetAndReload()
        this.loadStats().catch(handleError)
        this.loadDashboard()
      } catch (err) {
        handleError(err)
      } finally {
        this.importing = false
      }
    },
    // AI 净化入口：请求建议并展示预览弹层
    async onPurify() {
      if (this.purifyLoading || this.purifySubmitting) {
        uni.showToast({ title: 'AI 净化进行中，请稍候', icon: 'none' })
        return
      }
      if (!this.currentLedgerId) {
        handleError({ code: -1, msg: '请先选择账本' })
        return
      }
      this.purifyLoading = true
      uni.showLoading({ title: 'AI 分析中...' })
      try {
        const res = await purifySuggest(this.currentLedgerId)
        const items = (res && res.items) || []
        if (!items.length) {
          uni.showToast({ title: '暂无需要净化的账单', icon: 'none' })
          return
        }
        // 默认全部勾选，用户可取消
        this.purifyItems = items.map((it) => ({ ...it, checked: true }))
        this.showPurify = true
      } catch (err) {
        handleError(err)
      } finally {
        this.purifyLoading = false
        uni.hideLoading()
      }
    },
    // 关闭 AI 净化预览弹层
    closePurify() {
      if (this.purifySubmitting) return
      this.showPurify = false
      this.purifyItems = []
    },
    // 确认写入勾选的净化条目
    async onPurifyConfirm() {
      if (this.purifySubmitting) return
      const checked = this.purifyItems.filter((it) => it.checked)
      if (!checked.length) {
        uni.showToast({ title: '请至少选择一条', icon: 'none' })
        return
      }
      this.purifySubmitting = true
      try {
        const res = await purifyBatch({
          ledgerId: this.currentLedgerId,
          items: checked.map((it) => ({ billId: it.billId, excludeFromStat: 1 })),
        })
        uni.showToast({ title: `已净化 ${res || 0} 条`, icon: 'success' })
        this.showPurify = false
        this.purifyItems = []
        // 刷新当前列表与统计
        this.resetAndReload()
        this.loadStats().catch(handleError)
      } catch (err) {
        handleError(err)
      } finally {
        this.purifySubmitting = false
      }
    },
    // 导出账单
    onExport() {
      if (this.exporting || this.importing) {
        uni.showToast({ title: '导入/导出进行中，请稍候', icon: 'none' })
        return
      }
      if (!this.currentLedgerId) {
        handleError({ code: -1, msg: '请先选择账本' })
        return
      }
      this.exporting = true
      uni.showLoading({ title: '导出中...' })
      exportBill(this.currentLedgerId)
        .then((res) => {
          // res 为 xlsx Blob（新契约）；兼容历史 { blob } 结构
          const blob = res && res.blob ? res.blob : res
          // #ifdef H5
          // H5：Blob URL 触发下载（DOM 仅 H5 存在）
          if (blob && typeof URL.createObjectURL === 'function') {
            const url = URL.createObjectURL(blob)
            const a = document.createElement('a')
            a.href = url
            a.download = `账单导出_${Date.now()}.xlsx`
            document.body.appendChild(a)
            a.click()
            document.body.removeChild(a)
            setTimeout(() => URL.revokeObjectURL(url), 1000)
            uni.showToast({ title: '导出成功', icon: 'success' })
          } else {
            handleError({ code: -1, msg: '导出失败' })
          }
          // #endif
          // #ifndef H5
          // 非 H5：导出 API 统一返回 Blob；小程序平台无 Blob 构造器、App 无 Blob→文件路径的
          // uni 直传能力，此处给出明确提示而非 ReferenceError；兼容未来 API 层直接返回 tempFilePath 的情况
          if (typeof blob === 'string' && typeof uni.saveFile === 'function') {
            uni.saveFile({
              tempFilePath: blob,
              success: () => uni.showToast({ title: '导出成功', icon: 'success' }),
              fail: () => handleError({ code: -1, msg: '导出文件保存失败' }),
            })
          } else {
            handleError({ code: -1, msg: '当前平台暂不支持导出文件' })
          }
          // #endif
        })
        .catch(handleError)
        .finally(() => {
          this.exporting = false
          uni.hideLoading()
        })
    },
  },
}
</script>

<style scoped>
.bill-page {
  min-height: 100vh;
  padding-bottom: 160rpx;
  background: var(--bg);
  position: relative;
}

.current-operation-ledger {
  margin: 0 24rpx;
  padding: 10rpx 16rpx;
  color: var(--text-secondary);
  font-size: 24rpx;
}

.scope-current-month-note {
  margin: 0 24rpx 8rpx;
  color: var(--text-tertiary);
  font-size: 22rpx;
}

.scope-notice {
  margin: 12rpx 24rpx;
  padding: 16rpx 20rpx;
  color: var(--text-secondary);
  background: var(--surface);
  border-radius: 12rpx;
  font-size: 24rpx;
}

.scope-notice-action {
  margin-left: 12rpx;
  color: var(--color-primary-500);
}

.bill-ledger {
  display: block;
  margin-top: 4rpx;
  color: var(--text-tertiary);
  font-size: 22rpx;
}

/* 首页数据卡片容器（组件自带 margin，容器仅控制负边距抵消首卡顶部多余间距） */
.dashboard-cards {
  margin-top: 8rpx;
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

/* 顶栏右侧操作图标 */
.top-icons {
  position: absolute;
  top: 16rpx;
  right: 24rpx;
  z-index: 10;
  display: flex;
  align-items: center;
  gap: 32rpx;
}

.top-icon {
  font-size: 40rpx;
  color: var(--text-primary);
}

/* 操作按钮 */
.action-bar {
  display: flex;
  justify-content: flex-end;
  padding: 16rpx 20rpx 4rpx;
}

.action-btn {
  margin-left: 16rpx;
  padding: 10rpx 32rpx;
  background: var(--surface);
  border: 1rpx solid var(--border);
  border-radius: 30rpx;
  color: var(--text-primary);
  font-size: 26rpx;
}

.action-btn.disabled {
  opacity: 0.6;
  pointer-events: none;
}

/* 宽屏操作区的「记一笔」是唯一主按钮：主色实底，其余导入/导出保持次要样式；
   按压/悬停/键盘焦点反馈沿用 bl-press-fade（含 reduced-motion）。 */
.action-add {
  display: inline-flex;
  align-items: center;
  padding: 10rpx 24rpx;
  background: var(--color-primary-500);
  border-color: var(--color-primary-500);
  color: var(--text-inverse);
  font-size: 24rpx;
  font-weight: 600;
}

.action-add-plus {
  margin-right: 4rpx;
  font-size: 26rpx;
  font-weight: 400;
  line-height: 1;
}

/* 导入/导出说明：问号 + 按需弹层（宽屏才渲染）。弹层紧贴问号下沿，不覆盖同一工具栏。 */
.help-wrap {
  position: relative;
  display: inline-flex;
  align-items: center;
}

.help-btn {
  position: relative;
  z-index: 42;
  color: var(--text-secondary);
  background: var(--surface);
  border-color: var(--border);
  font-weight: 600;
}

.help-mask {
  position: fixed;
  top: 0;
  left: 0;
  right: 0;
  bottom: 0;
  z-index: 40;
  background: transparent;
}

.help-pop {
  position: absolute;
  top: 100%;
  right: 0;
  z-index: 41;
  width: 340px;
  max-width: calc(100vw - 32px);
  padding-top: 8px;
}

.help-pop-text {
  padding: 10px 12px;
  background: var(--surface-elevated);
  border: 1px solid var(--border);
  border-radius: 8px;
  box-shadow: 0 8px 24px rgba(0, 0, 0, 0.12);
  color: var(--text-secondary);
  font-size: 13px;
  line-height: 1.6;
  white-space: normal;
}

.import-hint {
  padding: 0 20rpx 12rpx;
  text-align: right;
  font-size: 22rpx;
  color: var(--text-tertiary);
}

/* 导入预览弹层 */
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

.popup-title {
  font-size: 32rpx;
  font-weight: bold;
  color: var(--text-primary);
  text-align: center;
  margin-bottom: 24rpx;
}

.preview-row {
  display: flex;
  justify-content: space-between;
  padding: 14rpx 0;
  border-bottom: 1rpx solid var(--border);
  font-size: 28rpx;
}

.preview-label {
  color: var(--text-secondary);
}

.preview-value {
  color: var(--text-primary);
  font-weight: bold;
}

.preview-error {
  margin-top: 16rpx;
  font-size: 24rpx;
  color: #ff4d4f;
}

.popup-btns {
  display: flex;
  justify-content: space-between;
  margin-top: 32rpx;
}

.popup-btn {
  flex: 1;
  text-align: center;
  padding: 20rpx 0;
  border-radius: 10rpx;
  font-size: 28rpx;
}

.popup-btn.cancel {
  background: var(--color-neutral-100);
  color: var(--text-secondary);
  margin-right: 20rpx;
}

.popup-btn.confirm {
  background: var(--color-primary-500);
  color: var(--text-inverse);
}

.popup-btn.confirm.disabled {
  background: var(--color-neutral-300);
  pointer-events: none;
}

/* AI 净化预览弹层 */
.purify-popup {
  max-height: 80vh;
  display: flex;
  flex-direction: column;
}

.purify-tip {
  font-size: 24rpx;
  color: var(--text-secondary);
  margin-bottom: 16rpx;
  text-align: center;
}

.purify-list {
  flex: 1;
  min-height: 0;
  max-height: 60vh;
  border-top: 1rpx solid var(--border);
}

.purify-item {
  display: flex;
  align-items: flex-start;
  padding: 20rpx 0;
  border-bottom: 1rpx solid var(--border);
}

.purify-item:last-child {
  border-bottom: none;
}

.purify-checkbox {
  width: 36rpx;
  height: 36rpx;
  border-radius: 50%;
  border: 2rpx solid var(--color-neutral-300);
  display: flex;
  align-items: center;
  justify-content: center;
  margin-right: 16rpx;
  margin-top: 4rpx;
  flex-shrink: 0;
  font-size: 22rpx;
  color: var(--text-inverse);
}

.purify-checkbox.checked {
  background: var(--color-primary-500);
  border-color: var(--color-primary-500);
}

.purify-info {
  flex: 1;
  display: flex;
  flex-direction: column;
  overflow: hidden;
}

.purify-line1 {
  display: flex;
  align-items: center;
}

.purify-amount {
  font-size: 28rpx;
  font-weight: bold;
  color: var(--text-primary);
  margin-right: 12rpx;
}

.purify-source {
  font-size: 20rpx;
  padding: 2rpx 10rpx;
  border-radius: 8rpx;
  margin-right: 12rpx;
}

.purify-source.ai {
  color: var(--color-primary-500);
  background: var(--color-primary-50);
}

.purify-source.rule {
  color: #e6a23c;
  background: #fdf6ec;
}

.purify-time {
  font-size: 22rpx;
  color: var(--text-tertiary);
}

.purify-remark {
  margin-top: 6rpx;
  font-size: 24rpx;
  color: var(--text-secondary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.purify-reason {
  margin-top: 4rpx;
  font-size: 22rpx;
  color: var(--text-tertiary);
}

/* 统计条 */
.stats-bar {
  display: flex;
  margin: 20rpx;
  padding: 28rpx 0;
  background: var(--surface);
  border-radius: 12rpx;
}

.stat-item {
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
}

.stat-label {
  font-size: 24rpx;
  color: var(--text-tertiary);
  margin-bottom: 8rpx;
}

.stat-value {
  font-size: 32rpx;
  font-weight: bold;
  color: var(--text-primary);
}

/* 筛选 */
.filter-bar {
  padding: 0 20rpx 10rpx;
}

.type-tabs {
  display: flex;
  background: var(--surface);
  border-radius: 12rpx;
  padding: 8rpx;
}

.type-tab {
  flex: 1;
  text-align: center;
  padding: 14rpx 0;
  font-size: 28rpx;
  color: var(--text-secondary);
  border-radius: 8rpx;
}

.type-tab.active {
  background: var(--color-primary-500);
  color: var(--text-inverse);
}

.picker-group {
  display: flex;
  margin-top: 16rpx;
}

.picker-chip {
  margin-right: 16rpx;
  padding: 10rpx 20rpx;
  background: var(--surface);
  border-radius: 30rpx;
  font-size: 24rpx;
  color: var(--text-primary);
}

/* 列表 */
.list-wrap {
  padding: 0 20rpx 20rpx;
}

.day-group {
  margin-bottom: 20rpx;
  background: var(--surface);
  border-radius: 12rpx;
  overflow: hidden;
}

.day-header {
  display: flex;
  justify-content: space-between;
  padding: 16rpx 24rpx;
  background: #f7f7f7;
  font-size: 24rpx;
  color: var(--text-tertiary);
}

.day-sum {
  color: var(--text-secondary);
}

.bill-item {
  display: flex;
  align-items: center;
  padding: 24rpx;
  border-bottom: 1rpx solid var(--border);
}

.bill-item:last-child {
  border-bottom: none;
}

.bill-icon {
  display: flex;
  align-items: center;
  justify-content: center;
  margin-right: 20rpx;
  flex-shrink: 0;
}

.bill-info {
  flex: 1;
  display: flex;
  flex-direction: column;
  overflow: hidden;
}

.bill-title {
  display: flex;
  align-items: center;
}

.bill-title text:first-child {
  font-size: 30rpx;
  color: var(--text-primary);
}

.bill-wallet {
  margin-left: 12rpx;
  font-size: 22rpx;
  color: var(--text-tertiary);
}

.bill-remark {
  margin-top: 4rpx;
  font-size: 24rpx;
  color: var(--text-tertiary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.bill-time {
  margin-top: 4rpx;
  font-size: 22rpx;
  color: var(--text-tertiary);
}

.bill-tags {
  display: flex;
  flex-wrap: wrap;
  margin-top: 8rpx;
}

.bill-tag {
  padding: 4rpx 16rpx;
  margin-right: 12rpx;
  font-size: 20rpx;
  color: var(--color-primary-500);
  background: var(--color-primary-50);
  border-radius: 20rpx;
}

.bill-amount {
  font-size: 32rpx;
  font-weight: bold;
  flex-shrink: 0;
}

.loading,
.empty {
  padding: 100rpx 0;
  text-align: center;
  color: var(--text-tertiary);
  font-size: 28rpx;
}

/* 无账本空态：区别于「暂无账单」的明确引导 */
.no-ledger-empty {
  display: flex;
  flex-direction: column;
  align-items: center;
  padding: 140rpx 40rpx;
}

.empty-title {
  font-size: 32rpx;
  color: var(--text-primary);
  margin-bottom: 12rpx;
}

.empty-tip {
  font-size: 26rpx;
  color: var(--text-tertiary);
  margin-bottom: 40rpx;
}

.empty-btn {
  padding: 20rpx 60rpx;
  background: var(--color-primary-500);
  color: var(--text-inverse);
  border-radius: 40rpx;
  font-size: 28rpx;
}

.empty-btn-hover {
  opacity: 0.8;
}

.load-more {
  padding: 20rpx 0;
  text-align: center;
  color: var(--text-tertiary);
  font-size: 24rpx;
}

/* 悬浮按钮：右下胶囊，避开 H5 原生 tabbar */
.fab {
  position: fixed;
  right: 16px;
  bottom: 60rpx;
  z-index: 900;
  min-width: 104px;
  height: 48px;
  padding: 0 16px;
  border-radius: 24px;
  background: var(--color-primary-500);
  color: var(--text-inverse);
  display: flex;
  align-items: center;
  justify-content: center;
  box-shadow: var(--shadow-md);
  transform: scale(1);
  transform-origin: center;
  transition: transform 220ms cubic-bezier(0.34, 1.56, 0.64, 1);
}

/* #ifdef H5 */
/* uni H5 tabbar 占位由运行时写入 --window-bottom（已含 safe-area），再留 14px 视觉间隙 */
.fab {
  bottom: calc(var(--window-bottom, 50px) + 14px);
}
/* #endif */

.fab-hover {
  transform: scale(0.94);
  transition-duration: 70ms;
}

.fab:focus-visible {
  outline: 2px solid var(--text-primary);
  outline-offset: 3px;
}

.fab-plus {
  color: var(--text-inverse);
  font-size: 17px;
  font-weight: 600;
  line-height: 1;
  margin-right: 6px;
}

.fab-text {
  color: var(--text-inverse);
  font-size: 14px;
  font-weight: 600;
  line-height: 1;
  white-space: nowrap;
}

/* 主题可访问性：只调整按钮自身颜色（现有 token），不改全局 theme */
[data-theme="D"] .fab,
.theme-D .fab {
  background: var(--color-primary-600);
}

[data-theme="E"] .fab,
[data-theme="E"] .fab-plus,
[data-theme="E"] .fab-text,
.theme-E .fab,
.theme-E .fab-plus,
.theme-E .fab-text {
  color: var(--text-primary);
}

@media (prefers-reduced-motion: reduce) {
  .fab,
  .fab-hover {
    transition: none;
  }

  .fab-hover {
    transform: none;
    opacity: 0.86;
  }
}
/* PC 浏览器共享工具栏：账本在左，搜索/更多与原操作组靠右；移动/PWA 保持原布局。 */
/* #ifdef H5 */
@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1360px) {
  html.bl-desktop-wide:not(.bl-ios-standalone) .bill-page > .top-icons {
    right: 340px;
  }
}
@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  html.bl-desktop-mode .bill-page {
    grid-template-areas:
      "actions aside"
      "cards aside"
      "stats aside"
      "filters aside"
      "list aside";
  }
  html:not(.bl-ios-standalone) .bill-page > .dlp-root {
    grid-area: actions;
    justify-self: start;
    align-self: center;
    margin: 0 0 0 20px;
    z-index: 30;
  }
  html:not(.bl-ios-standalone) .bill-page > .top-icons {
    position: absolute;
    top: 16rpx;
    right: 24rpx;
    z-index: 35;
  }
  html:not(.bl-ios-standalone) .bill-page > .action-bar {
    grid-area: actions;
    justify-self: end;
    align-self: center;
    width: 100%;
    box-sizing: border-box;
    flex-wrap: wrap;
    gap: 6px;
    padding: 8px 20px;
    padding-left: 220px;
    padding-right: 88px;
  }
  html:not(.bl-ios-standalone) .bill-page > .action-bar .action-btn {
    margin-left: 0;
    white-space: nowrap;
  }
  html:not(.bl-ios-standalone) .bill-page > .action-bar .help-wrap {
    flex: 0 0 auto;
  }
  html:not(.bl-ios-standalone) .bill-page > .dlp-root .dlp-trigger {
    min-width: 0;
  }
  html:not(.bl-ios-standalone) .bill-page > .dlp-root :deep(.dlp-menu) {
    width: 330px;
    max-width: min(330px, calc(100vw - 260px));
  }
  /* PC 统一字阶：辅助/徽标 11/10px → 12px，列表主文本 15px → 14px；移动端 rpx 原值不动。 */
  html:not(.bl-ios-standalone) .bill-page .scope-current-month-note,
  html:not(.bl-ios-standalone) .bill-page .bill-ledger,
  html:not(.bl-ios-standalone) .bill-page .import-hint,
  html:not(.bl-ios-standalone) .bill-page .purify-time,
  html:not(.bl-ios-standalone) .bill-page .purify-reason,
  html:not(.bl-ios-standalone) .bill-page .purify-checkbox,
  html:not(.bl-ios-standalone) .bill-page .bill-wallet,
  html:not(.bl-ios-standalone) .bill-page .bill-time,
  html:not(.bl-ios-standalone) .bill-page .purify-source,
  html:not(.bl-ios-standalone) .bill-page .bill-tag {
    font-size: var(--pc-font-caption);
  }
  html:not(.bl-ios-standalone) .bill-page .bill-title text:first-child {
    font-size: var(--pc-font-body);
  }
}
/* #endif */
</style>
