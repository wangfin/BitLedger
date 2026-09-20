<template>
  <view class="stats-page">
    <!-- 顶部：当前账本 → 点击切换 -->
    <view class="ledger-bar" @tap="goSwitchLedger">
      <text class="ledger-name">{{ currentLedger ? currentLedger.name : '请选择账本' }}</text>
      <text class="ledger-arrow">›</text>
    </view>

    <!-- 时间范围切换：日/周/月/年，支持左右翻页 -->
    <view class="range-tabs">
      <view
        v-for="tab in periodTabs"
        :key="tab.value"
        class="range-tab"
        :class="{ active: periodType === tab.value }"
        @tap="onPeriodChange(tab.value)"
      >
        {{ tab.label }}
      </view>
    </view>

    <!-- 周期导航：翻页 + 回当前 -->
    <view class="period-nav">
      <view class="period-btn" @tap="shiftPeriod(-1)">‹</view>
      <view class="period-label" @tap="resetToCurrent">
        <text class="period-text">{{ periodText }}</text>
        <text v-if="!isCurrentPeriod" class="period-back">回到当前</text>
      </view>
      <view class="period-btn" @tap="shiftPeriod(1)">›</view>
    </view>

    <!-- 预算入口 -->
      <view class="budget-entry" @tap="goBudget">
        <text class="budget-entry-label">预算管理</text>
        <text class="budget-entry-arrow">›</text>
      </view>

      <!-- 加载中 -->
    <view v-if="loading" class="loading">
      <text>加载中...</text>
    </view>

    <block v-else>
      <!-- 汇总卡片 -->
      <view class="card summary-card">
        <view class="summary-item">
          <text class="summary-label">收入</text>
          <text class="summary-value income">+{{ formatYuan(summary.totalIncome) }}</text>
        </view>
        <view class="summary-item">
          <text class="summary-label">支出</text>
          <text class="summary-value expense">-{{ formatYuan(summary.totalExpense) }}</text>
        </view>
        <view class="summary-item">
          <text class="summary-label">结余</text>
          <text class="summary-value">{{ formatYuan(summary.balance) }}</text>
        </view>
      </view>

      <!-- 日均收支卡片 -->
      <view class="card daily-card">
        <view class="card-title">日均收支</view>
        <view class="daily-row">
          <view class="daily-item">
            <text class="daily-label">日均支出</text>
            <text class="daily-value expense">¥{{ formatYuan(dailyAverage.avgExpense) }}</text>
          </view>
          <view class="daily-item">
            <text class="daily-label">日均收入</text>
            <text class="daily-value income">¥{{ formatYuan(dailyAverage.avgIncome) }}</text>
          </view>
        </view>
      </view>

      <!-- 资产概览卡片 -->
      <view class="card">
        <view class="card-header">
          <text class="card-title">资产概览</text>
        </view>
        <view class="asset-wrap">
          <!-- 左：环形图（总资产中资产净额/负债占比） -->
          <view class="donut">
            <view class="donut-ring" :style="assetDonutStyle">
              <view class="donut-center">
                <text class="donut-center-label">净资产</text>
                <text class="donut-center-value">{{ formatYuan(assetSummary.netAsset) }}</text>
              </view>
            </view>
          </view>
          <!-- 右：资产明细 -->
          <view class="asset-list">
            <view class="asset-item">
              <view class="asset-color asset"></view>
              <text class="asset-name">总资产</text>
              <text class="asset-amount">{{ formatYuan(assetSummary.totalAsset) }}</text>
            </view>
            <view class="asset-item">
              <view class="asset-color debt"></view>
              <text class="asset-name">负资产</text>
              <text class="asset-amount expense">{{ formatYuan(assetSummary.totalDebt) }}</text>
            </view>
          </view>
        </view>
      </view>

      <!-- AI 查账入口 -->
      <view class="card ai-card">
        <view class="card-title">AI 查账</view>
        <view class="ai-input-row">
          <input
            class="ai-input"
            v-model="aiQuestion"
            placeholder="例如：上月餐饮花了多少？"
            confirm-type="send"
            @confirm="doAiQuery"
          />
          <view
            class="ai-btn"
            :class="{ disabled: aiQueryLoading }"
            role="button"
            :aria-disabled="aiQueryLoading"
            :aria-label="aiQueryLoading ? 'AI正在查询，不可重复提交' : '提交AI查账问题'"
            @tap="doAiQuery"
          >{{ aiQueryLoading ? '查询中...' : '查询' }}</view>
        </view>
        <view v-if="aiQueryLoading" class="ai-tip">AI 正在理解您的提问...</view>
        <block v-else-if="aiResult">
          <view class="ai-result-desc">{{ aiResult.description }}</view>
          <view v-if="aiResult.summary" class="ai-result-summary">
            <text class="ai-sum-item">收 {{ formatYuan(aiResult.summary.totalIncome) }}</text>
            <text class="ai-sum-item">支 {{ formatYuan(aiResult.summary.totalExpense) }}</text>
            <text class="ai-sum-item">余 {{ formatYuan(aiResult.summary.balance) }}</text>
          </view>
          <view v-if="aiResult.bills && aiResult.bills.length > 0" class="ai-bill-list">
            <view v-for="b in aiResult.bills" :key="b.id" class="ai-bill-item">
              <text class="ai-bill-remark">{{ b.remark || '无备注' }}</text>
              <text class="ai-bill-amount" :class="b.type === 1 ? 'expense' : 'income'">
                {{ b.type === 1 ? '-' : '+' }}{{ formatYuan(b.amount) }}
              </text>
            </view>
          </view>
          <view v-else-if="aiResult.total > 0" class="ai-tip">已展示前 {{ aiResult.bills.length }} 条</view>
        </block>
      </view>

      <!-- AI 月度报告入口 -->
      <view class="card ai-card">
        <view class="card-header">
          <text class="card-title">AI 月度报告</text>
          <view
            class="ai-report-btn"
            :class="{ disabled: aiReportLoading }"
            role="button"
            :aria-disabled="aiReportLoading"
            :aria-label="aiReportLoading ? 'AI正在生成报告，不可重复操作' : '生成AI月度报告'"
            @tap="doAiReport"
          >{{ aiReportLoading ? '生成中...' : '生成报告' }}</view>
        </view>
        <view v-if="aiReportLoading" class="ai-tip">AI 正在分析本月收支...</view>
        <block v-else-if="aiReport">
          <view class="ai-report-body">{{ aiReport.report }}</view>
          <!-- 趋势提炼（上/中/下旬 + 单日最高） -->
          <view v-if="aiReport.trendSummary" class="ai-report-sub">
            <view class="ai-report-sub-title">本月支出趋势</view>
            <view class="ai-report-sub-row">
              <view class="ai-report-sub-item">
                <text class="ai-report-sub-label">上旬</text>
                <text class="ai-report-sub-value expense">{{ formatYuan(aiReport.trendSummary.firstPeriodExpense) }}</text>
              </view>
              <view class="ai-report-sub-item">
                <text class="ai-report-sub-label">中旬</text>
                <text class="ai-report-sub-value expense">{{ formatYuan(aiReport.trendSummary.midPeriodExpense) }}</text>
              </view>
              <view class="ai-report-sub-item">
                <text class="ai-report-sub-label">下旬</text>
                <text class="ai-report-sub-value expense">{{ formatYuan(aiReport.trendSummary.lastPeriodExpense) }}</text>
              </view>
            </view>
            <view class="ai-report-sub-note">
              单日最高 {{ aiReport.trendSummary.peakDay }} 支出 ¥{{ formatYuan(aiReport.trendSummary.peakDayExpense) }}
            </view>
          </view>
          <!-- 分类环比异常（增长/下降 Top3） -->
          <view v-if="aiReport.categoryCompare && aiReport.categoryCompare.length > 0" class="ai-report-sub">
            <view class="ai-report-sub-title">分类环比异常</view>
            <view v-for="c in aiReport.categoryCompare" :key="c.categoryName" class="ai-report-cmp-row">
              <text class="ai-report-cmp-name">{{ c.categoryName }}</text>
              <text class="ai-report-cmp-amount">{{ formatYuan(c.currentAmount) }} / {{ formatYuan(c.lastAmount) }}</text>
              <text class="ai-report-cmp-change" :class="Number(c.changeAmount) >= 0 ? 'income' : 'expense'">
                {{ Number(c.changeAmount) >= 0 ? '+' : '' }}{{ formatYuan(c.changeAmount) }}
                <text v-if="c.changeRate !== null && c.changeRate !== undefined"> ({{ changeRatePercent(c) }})</text>
              </text>
            </view>
          </view>
          <!-- 标签占比 Top -->
          <view v-if="aiReport.tagList && aiReport.tagList.length > 0" class="ai-report-sub">
            <view class="ai-report-sub-title">本月标签 Top</view>
            <view v-for="t in aiReport.tagList" :key="t.tagId" class="ai-report-cmp-row">
              <text class="ai-report-cmp-name">{{ t.tagName }}</text>
              <text class="ai-report-cmp-amount">{{ formatYuan(t.totalAmount) }}</text>
              <text class="ai-report-cmp-change">{{ tagRatioPercent(t) }}%</text>
            </view>
          </view>
        </block>
      </view>

      <!-- 多账本场景入口 -->
      <view class="card ai-card">
        <view class="card-header">
          <text class="card-title">多账本场景</text>
          <view class="ai-report-btn" role="button" aria-label="打开多账本组合分析" @tap="openScene">组合分析</view>
        </view>
        <view v-if="sceneResult" class="scene-result">
          <view class="scene-summary">
            <text class="ai-sum-item">收 {{ formatYuan(sceneResult.totalIncome) }}</text>
            <text class="ai-sum-item">支 {{ formatYuan(sceneResult.totalExpense) }}</text>
            <text class="ai-sum-item">余 {{ formatYuan(sceneResult.balance) }}</text>
          </view>
          <view v-if="sceneResult.billCount !== undefined" class="scene-meta">共 {{ sceneResult.billCount }} 笔 · {{ sceneStartDate }} 至 {{ sceneEndDate }}（含当天）</view>
          <view v-if="sceneResult.summary" class="ai-report-body">{{ sceneResult.summary }}</view>
        </view>
      </view>

      <!-- 多账本场景弹层 -->
      <view v-if="showSceneModal" class="scene-mask" @tap="showSceneModal = false">
        <view class="scene-modal" @tap.stop>
          <view class="scene-modal-title">多账本场景组合</view>
          <view class="scene-field">
            <text class="scene-label">账本</text>
            <view class="scene-ledger-chips">
              <view
                v-for="l in ledgerStore.ledgerList"
                :key="l.id"
                class="scene-chip"
                :class="{ active: sceneLedgerIds.indexOf(l.id) > -1 }"
                @tap="onSceneLedgerTap(l.id)"
              >
                {{ l.name }}
              </view>
            </view>
          </view>
          <view class="scene-field">
            <text class="scene-label">开始</text>
            <picker mode="date" :value="sceneStartDate" @change="onSceneStartChange">
              <view class="scene-value">{{ sceneStartDate || '请选择' }} ▾</view>
            </picker>
          </view>
          <view class="scene-field">
            <text class="scene-label">结束（含当天）</text>
            <picker mode="date" :value="sceneEndDate" @change="onSceneEndChange">
              <view class="scene-value">{{ sceneEndDate || '请选择' }} ▾</view>
            </picker>
          </view>
          <view class="scene-field">
            <text class="scene-label">场景名</text>
            <input class="scene-input" v-model="sceneName" placeholder="如：云南旅行（选填）" maxlength="50" />
          </view>
          <view class="scene-field">
            <text class="scene-label">说明</text>
            <input class="scene-input" v-model="sceneQuestion" placeholder="可选问题，供 AI 参考（选填）" maxlength="200" />
          </view>
          <view v-if="sceneLoading" class="scene-tip">AI 正在分析...</view>
          <view class="scene-actions">
            <view class="scene-btn cancel" role="button" :aria-disabled="sceneLoading" aria-label="取消组合分析" @tap="showSceneModal = false">取消</view>
            <view
              class="scene-btn confirm"
              :class="{ disabled: sceneLoading }"
              role="button"
              :aria-disabled="sceneLoading"
              :aria-label="sceneLoading ? 'AI正在生成报告，不可重复操作' : '生成组合分析报告'"
              @tap="doSceneReport"
            >{{ sceneLoading ? '生成中...' : '生成报告' }}</view>
          </view>
        </view>
      </view>

      <!-- 趋势卡片 -->
      <view class="card">
        <view class="card-title">收支趋势</view>
        <view v-if="trendList.length === 0" class="no-data">暂无统计数据</view>
        <view v-else class="trend-list">
          <view v-for="item in trendList" :key="item.period" class="trend-item">
            <text class="trend-period">{{ item.period }}</text>
            <view class="trend-bar-wrap">
              <view
                v-for="bar in splitBars(item)"
                :key="bar.kind"
                class="trend-bar-row"
              >
                <text class="trend-bar-label">{{ bar.kind === 'expense' ? '支' : '收' }}</text>
                <view class="trend-bar-track">
                  <view
                    class="trend-bar"
                    :class="bar.kind === 'expense' ? 'expense' : 'income'"
                    :style="{ width: bar.width + '%' }"
                  ></view>
                </view>
                <text class="trend-bar-val">{{ formatYuan(bar.amount) }}</text>
              </view>
            </view>
          </view>
        </view>
      </view>

      <!-- 分类占比卡片 -->
      <view class="card">
        <view class="card-header">
          <text class="card-title">分类占比</text>
          <view class="cat-tabs">
            <view
              v-for="t in catTabs"
              :key="t.value"
              class="cat-tab"
              :class="{ active: catType === t.value }"
              @tap="onCatTypeChange(t.value)"
            >
              {{ t.label }}
            </view>
          </view>
        </view>
        <view v-if="categoryList.length === 0" class="no-data">暂无统计数据</view>
        <view v-else class="cat-wrap">
          <!-- 左：环形图 -->
          <view class="donut">
            <view class="donut-ring" :style="donutStyle">
              <view class="donut-center">
                <text class="donut-center-label">合计</text>
                <text class="donut-center-value">{{ formatYuan(categoryTotalAmount) }}</text>
              </view>
            </view>
          </view>
          <!-- 右：图例列表 -->
          <view class="cat-list">
            <view v-for="(item, index) in categoryList" :key="item.categoryId" class="cat-item">
              <view class="cat-color" :style="{ background: chartColor(index) }"></view>
              <view class="cat-info">
                <view class="cat-top">
                  <text class="cat-name">{{ item.categoryName }}</text>
                  <text class="cat-amount">{{ formatYuan(item.totalAmount) }}</text>
                </view>
                <view class="cat-bar-row">
                  <view class="cat-bar-track">
                    <view
                      class="cat-bar"
                      :style="{ width: ratioPercent(item) + '%', background: chartColor(index) }"
                    ></view>
                  </view>
                  <text class="cat-ratio">{{ ratioPercent(item) }}%</text>
                </view>
              </view>
            </view>
          </view>
        </view>
      </view>

      <!-- 标签占比卡片 -->
      <view class="card">
        <view class="card-header">
          <text class="card-title">标签占比</text>
          <view class="cat-tabs">
            <view
              v-for="t in tagTabs"
              :key="t.value"
              class="cat-tab"
              :class="{ active: tagType === t.value }"
              @tap="onTagTypeChange(t.value)"
            >
              {{ t.label }}
            </view>
          </view>
        </view>
        <view v-if="tagList.length === 0" class="no-data">暂无统计数据</view>
        <view v-else class="cat-wrap">
          <!-- 左：环形图 -->
          <view class="donut">
            <view class="donut-ring" :style="tagDonutStyle">
              <view class="donut-center">
                <text class="donut-center-label">合计</text>
                <text class="donut-center-value">{{ formatYuan(tagTotalAmount) }}</text>
              </view>
            </view>
          </view>
          <!-- 右：图例列表 -->
          <view class="cat-list">
            <view v-for="(item, index) in tagList" :key="item.tagId" class="cat-item">
              <view class="cat-color" :style="{ background: chartColor(index) }"></view>
              <view class="cat-info">
                <view class="cat-top">
                  <text class="cat-name">{{ item.tagName }}</text>
                  <text class="cat-amount">{{ formatYuan(item.totalAmount) }}</text>
                </view>
                <view class="cat-bar-row">
                  <view class="cat-bar-track">
                    <view
                      class="cat-bar"
                      :style="{ width: tagRatioPercent(item) + '%', background: chartColor(index) }"
                    ></view>
                  </view>
                  <text class="cat-ratio">{{ tagRatioPercent(item) }}%</text>
                </view>
              </view>
            </view>
          </view>
        </view>
        <view v-if="tagList.length > 0" class="tag-note">注：一账单多标签时占比可大于 100%</view>
      </view>

      <!-- 本月预算卡片（仅月份周期展示） -->
      <view v-if="periodType === 'month'" class="card">
        <view class="card-header">
          <text class="card-title">本月预算</text>
          <view class="budget-more-btn" @tap="goBudget">管理 ›</view>
        </view>
        <view v-if="budgetLoading" class="no-data">加载中...</view>
        <block v-else-if="budgetMonth && budgetAmount > 0">
          <view class="budget-row">
            <text class="budget-name">整账本预算</text>
            <text class="budget-amount">{{ formatYuan(budgetSpent) }} / {{ formatYuan(budgetAmount) }}</text>
          </view>
          <view class="budget-bar-track">
            <view class="budget-bar" :style="{ width: budgetPercent() + '%' }"></view>
          </view>
          <view class="budget-foot">
            <text class="budget-ratio">已用 {{ budgetPercent() }}%</text>
            <text class="budget-remain" :class="budgetOver() ? 'over' : ''">剩 {{ formatYuan(budgetRemain()) }}</text>
          </view>
        </block>
        <view v-else class="no-data">本月未设置预算</view>
      </view>
    </block>
  </view>
</template>

<script>
import { useLedgerStore } from '@/store/ledger'
import { useThemeStore } from '@/store/theme'
import { handleError } from '@/utils/error'
import { formatYuan, formatDate } from '@/utils/format'
import { getCategorySummary, getStatsTrend, getStatsSummary, getTagSummary, getDailyAverage } from '@/api/stats'
import { getAssetSummary } from '@/api/wallet'
import { getBudgetMonth } from '@/api/budget'
import { queryBills, monthlyReport, sceneReport } from '@/api/ai'

// 环形图色板（区分色固定，首色随主题主色，按分类顺序循环取色）
const CHART_COLORS_BASE = ['#ff4d4f', '#07c160', '#ff9f43', '#9b59b6', '#00b5ad', '#e91e63', '#607d8b']

// 主题 → 主色映射（与 theme.css --color-primary-500 保持一致）
function themePrimary(theme) {
  if (theme === 'D') return '#5E5CE6'
  if (theme === 'E') return '#F97316'
  if (theme === 'C') return '#8B6F47'
  if (theme === 'B') return '#171717'
  return '#2563EB' // A
}

export default {
  name: 'StatsIndex',
  data() {
    return {
      periodTabs: [
        { label: '日', value: 'day' },
        { label: '周', value: 'week' },
        { label: '月', value: 'month' },
        { label: '年', value: 'year' },
      ],
      periodType: 'month', // 周期：day / week / month / year
      // 周期锚点（周期起点，Date）
      periodStart: null,
      catTabs: [
        { label: '支出', value: 1 },
        { label: '收入', value: 2 },
      ],
      catType: 1, // 分类占比类型：1支出 2收入
      tagTabs: [
        { label: '支出', value: 1 },
        { label: '收入', value: 2 },
      ],
      tagType: 1, // 标签占比类型：1支出 2收入
      loading: false,
      summary: { totalExpense: 0, totalIncome: 0, balance: 0 },
      trendList: [],
      categoryList: [],
      tagList: [],
      // 日均收支
      dailyAverage: { avgExpense: 0, avgIncome: 0 },
      // 资产概览
      assetSummary: { totalAsset: 0, totalDebt: 0, netAsset: 0 },
      // 预算
      budgetMonth: null,
      budgetLoading: false,
      // AI 查账
      aiQuestion: '',
      aiQueryLoading: false,
      aiResult: null,
      // AI 月度报告
      aiReportLoading: false,
      aiReport: null,
      // 多账本场景
      showSceneModal: false,
      sceneLedgerIds: [],
      sceneStartDate: '',
      sceneEndDate: '',
      sceneName: '',
      sceneQuestion: '',
      sceneLoading: false,
      sceneResult: null,
      loadSeq: 0, // 整页加载序号（loading 状态守卫）：仅最新一次 loadData 可关闭 loading
      dataSeq: 0, // 整页统计（汇总/趋势/日均/资产）应用序号：快速切周期/翻页/切账本时旧响应不得覆盖新状态
      categorySeq: 0, // 分类占比刷新序号：与整页/标签互不干扰，单独刷新分类不影响其他组
      tagSeq: 0, // 标签占比刷新序号：与整页/分类互不干扰，单独刷新标签不影响其他组
      budgetSeq: 0, // 预算加载序号：旧预算响应/结束态不得覆盖新预算状态
    }
  },
  computed: {
    currentLedger() {
      return this.ledgerStore.currentLedger
    },
    currentLedgerId() {
      return this.ledgerStore.currentLedgerId
    },
    // 当前自然周期起点（随今天移动）
    naturalStart() {
      return periodStartOf(new Date(), this.periodType)
    },
    // 是否处于当前自然周期
    isCurrentPeriod() {
      return this.periodStart && this.periodStart.getTime() === this.naturalStart.getTime()
    },
    // 当前周期文字（供位移确认）
    periodText() {
      const s = this.periodStart
      if (!s) return ''
      if (this.periodType === 'day') {
        return formatDate(s, 'YYYY-MM-DD')
      }
      if (this.periodType === 'week') {
        return `${s.getFullYear()}年第${this.weekNumber(s)}周`
      }
      if (this.periodType === 'month') {
        return formatDate(s, 'YYYY-MM')
      }
      return `${s.getFullYear()}年`
    },
    // 环形图 totalAmount 合计
    categoryTotalAmount() {
      return this.categoryList.reduce((sum, item) => sum + (Number(item.totalAmount) || 0), 0)
    },
    // conic-gradient 背景
    donutStyle() {
      const list = this.categoryList
      if (list.length === 0) return {}
      let acc = 0
      const segments = list.map((item, index) => {
        const pct = Number(item.ratio) ? Number(item.ratio) * 100 : 0
        const start = acc
        acc += pct
        return `${this.chartColor(index)} ${start}% ${acc}%`
      })
      // 兜底最后一段补足 100%
      if (acc < 100) {
        const last = segments.length - 1
        segments[last] = segments[last].replace(/\d+(\.\d+)?%$/, '100%')
      }
      return { background: `conic-gradient(${segments.join(', ')})` }
    },
    // 资产环形图（netAsset 与 totalDebt 两段，展示总资产中资产净额与负债占比）
    assetDonutStyle() {
      const total = Number(this.assetSummary.totalAsset) || 0
      const debt = Number(this.assetSummary.totalDebt) || 0
      if (total <= 0) return {}
      const netPct = Math.max(0, Math.min(100, ((total - debt) / total) * 100))
      const debtPct = 100 - netPct
      return {
        background: `conic-gradient(#07c160 0% ${netPct}%, #ff4d4f ${netPct}% ${netPct + debtPct}%)`,
      }
    },
    // 本月整账本预算金额（无整账本预算时汇总各分类预算）
    budgetAmount() {
      const v = this.budgetMonth && this.budgetMonth.totalVO
      if (v && v.budgetAmount) return Number(v.budgetAmount)
      const list = this.budgetMonth && this.budgetMonth.categoryList
      if (list && list.length > 0) {
        return list.reduce((s, item) => s + (Number(item.budgetAmount) || 0), 0)
      }
      return 0
    },
    // 本月整账本已用金额（无整账本预算时汇总各分类预算）
    budgetSpent() {
      const v = this.budgetMonth && this.budgetMonth.totalVO
      if (v) return Number(v.spentAmount) || 0
      const list = this.budgetMonth && this.budgetMonth.categoryList
      if (list && list.length > 0) {
        return list.reduce((s, item) => s + (Number(item.spentAmount) || 0), 0)
      }
      return 0
    },
    // 标签环形图 totalAmount 合计
    tagTotalAmount() {
      return this.tagList.reduce((sum, item) => sum + (Number(item.totalAmount) || 0), 0)
    },
    // 标签环形图 conic-gradient 背景
    tagDonutStyle() {
      const list = this.tagList
      if (list.length === 0) return {}
      let acc = 0
      const segments = list.map((item, index) => {
        const pct = Number(item.ratio) ? Number(item.ratio) * 100 : 0
        const start = acc
        acc += pct
        return `${this.chartColor(index)} ${start}% ${acc}%`
      })
      // 兜底最后一段补到 100%
      if (acc < 100) {
        const last = segments.length - 1
        segments[last] = segments[last].replace(/\d+(\.\d+)?%$/, '100%')
      }
      return { background: `conic-gradient(${segments.join(', ')})` }
    },
  },
  created() {
    this.ledgerStore = useLedgerStore()
    this.themeStore = useThemeStore()
    // 初始化周期锚点（日周期锚点即自然日：当天零点，而非月初）
    this.periodStart = this.naturalStart
  },
  onShow() {
    // 进入页面时若锚点失效（跨天/跨月等），重置到当前自然周期
    if (!this.periodStart || this.periodStart.getTime() !== this.naturalStart.getTime()) {
      this.periodStart = this.naturalStart
    }
    this.loadData()
  },
  methods: {
    formatYuan, // 将 import 的 formatYuan 注册为组件方法，模板 _ctx.formatYuan 可命中
    // 加载账本并拉取全部统计数据
    async loadData() {
      const seq = ++this.loadSeq
      this.loading = true
      try {
        if (!this.currentLedgerId) {
          await this.ledgerStore.loadLedgerList()
        }
        if (!this.currentLedgerId) {
          return
        }
        await this.loadAll()
      } catch (err) {
        handleError(err)
      } finally {
        // 仅最新一次请求可关闭 loading，避免旧请求错误关闭新请求的加载态
        if (seq === this.loadSeq) {
          this.loading = false
        }
      }
    },
    // 并行拉取汇总、趋势、分类/标签占比、日均、资产
    async loadAll() {
      const seq = ++this.dataSeq
      // 周期切换/翻页/切账本/重新进入：统一使在途的分类、标签、预算请求失效（整体刷新自带全新数据，
      // 旧分组响应不得再回写）；同时记录本次发起时的分组序号，若期间分类/标签被独立刷新，
      // 本次整页响应不得覆盖其更新结果
      const categorySeqAtStart = ++this.categorySeq
      const tagSeqAtStart = ++this.tagSeq
      this.budgetSeq++
      const { start, end } = this.timeRange()
      const params = { ledgerId: this.currentLedgerId, billTimeStart: start, billTimeEnd: end }
      try {
        const [summary, trend, category, tag, daily, asset] = await Promise.all([
          getStatsSummary(params),
          getStatsTrend(params, this.granularity()),
          getCategorySummary({ ...params, type: this.catType }),
          getTagSummary({ ...params, type: this.tagType }),
          getDailyAverage({ ledgerId: this.currentLedgerId, start, end }),
          getAssetSummary(this.currentLedgerId),
        ])
        // 旧请求（快速切周期/翻页/切账本）结果丢弃，不得覆盖新状态
        if (seq !== this.dataSeq) return
        this.summary = summary || this.summary
        this.trendList = trend || []
        // 分类/标签仅在未被独立刷新时由整页响应回写（互不干扰）
        if (this.categorySeq === categorySeqAtStart) {
          this.categoryList = category || []
        }
        if (this.tagSeq === tagSeqAtStart) {
          this.tagList = tag || []
        }
        this.dailyAverage = daily || { avgExpense: 0, avgIncome: 0 }
        this.assetSummary = asset || { totalAsset: 0, totalDebt: 0, netAsset: 0 }
        this.loadBudget()
      } catch (err) {
        if (seq !== this.dataSeq) return
        // 整页失败：其前的在途预算请求已被本方法统一失效，无法再通过 finally 复位，
        // 这里显式复位预算 loading，避免预算卡片卡在“加载中...”
        this.budgetLoading = false
        handleError(err)
      }
    },
    // 加载本月预算进度（仅月份周期展示）
    async loadBudget() {
      const seq = ++this.budgetSeq
      if (this.periodType !== 'month') {
        // 切换到非月份周期：清空预算并令在途预算请求失效，避免其回写旧月份状态
        this.budgetMonth = null
        this.budgetLoading = false
        return
      }
      this.budgetLoading = true
      try {
        const month = formatDate(this.periodStart, 'YYYY-MM')
        const res = (await getBudgetMonth({
          ledgerId: this.currentLedgerId,
          month,
        })) || null
        // 旧预算请求结果丢弃（快速切周期/切账本时避免旧月份预算覆盖新状态）
        if (seq !== this.budgetSeq) return
        this.budgetMonth = res
      } catch (err) {
        if (seq !== this.budgetSeq) return
        handleError(err)
      } finally {
        // 仅最新一次预算请求可关闭其 loading
        if (seq === this.budgetSeq) {
          this.budgetLoading = false
        }
      }
    },
    // 周期档位切换；切换到新档位后按新 periodType 的 naturalStart 重置锚点
    onPeriodChange(value) {
      if (this.periodType === value) return
      this.periodType = value
      this.periodStart = this.naturalStart
      this.loadAll()
    },
    // 回归当前自然周期
    resetToCurrent() {
      if (this.isCurrentPeriod) return
      this.periodStart = this.naturalStart
      this.loadAll()
    },
    // 左右翻页：按周期单位加减（沿用现有翻页逻辑；不触发整页 loading，数据原地更新）
    shiftPeriod(dir) {
      const type = this.periodType
      if (type === 'day') {
        this.periodStart = addDays(this.periodStart, dir)
      } else if (type === 'week') {
        this.periodStart = addDays(this.periodStart, dir * 7)
      } else if (type === 'month') {
        this.periodStart = new Date(this.periodStart.getFullYear(), this.periodStart.getMonth() + dir, 1)
      } else if (type === 'year') {
        this.periodStart = new Date(this.periodStart.getFullYear() + dir, 0, 1)
      }
      this.loadAll()
    },
    // 分类类型 tab 切换
    onCatTypeChange(value) {
      if (this.catType === value) return
      this.catType = value
      this.refreshCategory()
    },
    async refreshCategory() {
      const seq = ++this.categorySeq
      const { start, end } = this.timeRange()
      try {
        const res = (await getCategorySummary({
          ledgerId: this.currentLedgerId,
          billTimeStart: start,
          billTimeEnd: end,
          type: this.catType,
        })) || []
        // 旧响应（期间又切分类/整页重载/切账本/翻页）丢弃，仅最新一次分类刷新可回写，
        // 与整页(dataSeq)、标签(tagSeq)、预算(budgetSeq)互不干扰
        if (seq !== this.categorySeq) return
        this.categoryList = res
      } catch (err) {
        if (seq !== this.categorySeq) return
        handleError(err)
      }
    },
    // 标签类型 tab 切换
    onTagTypeChange(value) {
      if (this.tagType === value) return
      this.tagType = value
      this.refreshTag()
    },
    async refreshTag() {
      const seq = ++this.tagSeq
      const { start, end } = this.timeRange()
      try {
        const res = (await getTagSummary({
          ledgerId: this.currentLedgerId,
          billTimeStart: start,
          billTimeEnd: end,
          type: this.tagType,
        })) || []
        // 旧响应（期间又切标签/整页重载/切账本/翻页）丢弃，仅最新一次标签刷新可回写，
        // 与整页(dataSeq)、分类(categorySeq)、预算(budgetSeq)互不干扰
        if (seq !== this.tagSeq) return
        this.tagList = res
      } catch (err) {
        if (seq !== this.tagSeq) return
        handleError(err)
      }
    },
    // 当前时间范围起止时间（左闭右开）
    timeRange() {
      const s = this.periodStart
      if (!s) return {}
      const start = formatDate(s, 'YYYY-MM-DD') + ' 00:00:00'
      if (this.periodType === 'day') {
        const end = addDays(s, 1)
        return { start, end: formatDate(end, 'YYYY-MM-DD') + ' 00:00:00' }
      }
      if (this.periodType === 'week') {
        const end = addDays(s, 7)
        return { start, end: formatDate(end, 'YYYY-MM-DD') + ' 00:00:00' }
      }
      if (this.periodType === 'month') {
        const end = new Date(s.getFullYear(), s.getMonth() + 1, 1)
        return { start, end: formatDate(end, 'YYYY-MM-DD') + ' 00:00:00' }
      }
      // 年：次年 1 月 1 日
      const end = new Date(s.getFullYear() + 1, 0, 1)
      return { start, end: formatDate(end, 'YYYY-MM-DD') + ' 00:00:00' }
    },
    // 趋势统计粒度：日/周边界粒度按日，月/年按月
    granularity() {
      return this.periodType === 'day' || this.periodType === 'week' ? 'day' : 'month'
    },
    // 趋势单项拆分为收支两根横条（纯 view 条形）
    splitBars(item) {
      const max = this.maxTrendAmount()
      const widthOf = (v) => (max > 0 ? Math.round((Number(v) / max) * 100) : 0)
      return [
        { kind: 'expense', amount: item.expenseAmount, width: widthOf(item.expenseAmount) },
        { kind: 'income', amount: item.incomeAmount, width: widthOf(item.incomeAmount) },
      ]
    },
    // 趋势列表最大金额（用于横条比例）
    maxTrendAmount() {
      let max = 0
      this.trendList.forEach((item) => {
        max = Math.max(max, Number(item.expenseAmount) || 0, Number(item.incomeAmount) || 0)
      })
      return max
    },
    // 分类占比百分比（保留 1 位小数）
    ratioPercent(item) {
      const ratio = Number(item.ratio)
      if (!ratio || Number.isNaN(ratio)) return '0'
      return (ratio * 100).toFixed(1)
    },
    // 标签占比百分比（保留 1 位小数，可能大于 100%）
    tagRatioPercent(item) {
      const ratio = Number(item.ratio)
      if (!ratio || Number.isNaN(ratio)) return '0'
      return (ratio * 100).toFixed(1)
    },
    // 环比变化率百分比（保留 1 位小数，changeRate 为小数如 0.38 表示 +38%）
    changeRatePercent(item) {
      const rate = Number(item.changeRate)
      if (!rate || Number.isNaN(rate)) return '0'
      return (rate * 100).toFixed(1) + '%'
    },
    // 分类取色（首色随主题，其余区分色固定，按列表顺序循环）
    chartColor(index) {
      const PRIMARY = themePrimary(this.themeStore ? this.themeStore.theme : 'A')
      const all = [PRIMARY, ...CHART_COLORS_BASE]
      return all[index % all.length]
    },
    // 计算 ISO 周序（周一为一周起点）
    weekNumber(date) {
      const d = new Date(Date.UTC(date.getFullYear(), date.getMonth(), date.getDate()))
      const dayNum = d.getUTCDay() || 7
      d.setUTCDate(d.getUTCDate() + 4 - dayNum)
      const yearStart = new Date(Date.UTC(d.getUTCFullYear(), 0, 1))
      return Math.ceil((((d - yearStart) / 86400000) + 1) / 7)
    },
    // 跳转账本切换
    goSwitchLedger() {
      uni.navigateTo({ url: '/pages/ledger/list' })
    },
    // 跳转预算页面
    goBudget() {
      uni.navigateTo({ url: '/pages/budget/index' })
    },
    // 预算使用率（保留 1 位小数，上限 999）
    budgetPercent() {
      if (!this.budgetAmount) return 0
      const pct = (this.budgetSpent / this.budgetAmount) * 100
      return Math.min(999, Math.round(pct * 10) / 10)
    },
    // 预算剩余金额
    budgetRemain() {
      return this.budgetAmount - this.budgetSpent
    },
    // 是否超支
    budgetOver() {
      return this.budgetRemain() < 0
    },
    // AI 自然语言查账
    async doAiQuery() {
      if (this.aiQueryLoading) return
      const question = (this.aiQuestion || '').trim()
      if (!question) {
        uni.showToast({ title: '请输入查询内容', icon: 'none' })
        return
      }
      if (!this.currentLedgerId) {
        uni.showToast({ title: '请先选择账本', icon: 'none' })
        return
      }
      this.aiQueryLoading = true
      try {
        this.aiResult = await queryBills({ ledgerId: this.currentLedgerId, question })
      } catch (err) {
        handleError(err)
      } finally {
        this.aiQueryLoading = false
      }
    },
    // AI 月度报告
    async doAiReport() {
      if (this.aiReportLoading) return
      if (!this.currentLedgerId) {
        uni.showToast({ title: '请先选择账本', icon: 'none' })
        return
      }
      this.aiReportLoading = true
      this.aiReport = null
      try {
        this.aiReport = await monthlyReport({ ledgerId: this.currentLedgerId })
      } catch (err) {
        handleError(err)
      } finally {
        this.aiReportLoading = false
      }
    },
    // 打开多账本场景弹层（初始化默认近 30 天）
    openScene() {
      if (!this.ledgerStore.ledgerList || this.ledgerStore.ledgerList.length === 0) {
        uni.showToast({ title: '请先创建账本', icon: 'none' })
        return
      }
      this.sceneLedgerIds = this.currentLedgerId ? [this.currentLedgerId] : [this.ledgerStore.ledgerList[0].id]
      // 默认近 30 天（自然日语义，含今天）：start = 今天-29 天，end = 今天
      const now = new Date()
      this.sceneStartDate = formatDate(addDays(now, -29), 'YYYY-MM-DD')
      this.sceneEndDate = formatDate(now, 'YYYY-MM-DD')
      this.sceneName = ''
      this.sceneQuestion = ''
      this.showSceneModal = true
    },
    onSceneLedgerTap(id) {
      const idx = this.sceneLedgerIds.indexOf(id)
      if (idx > -1) {
        this.sceneLedgerIds.splice(idx, 1)
      } else {
        if (this.sceneLedgerIds.length >= 10) {
          uni.showToast({ title: '最多选择 10 个账本', icon: 'none' })
          return
        }
        this.sceneLedgerIds.push(id)
      }
    },
    onSceneStartChange(e) {
      this.sceneStartDate = e.detail.value
    },
    onSceneEndChange(e) {
      this.sceneEndDate = e.detail.value
    },
    // 多账本场景：后端算数 + AI 解释；不持久化场景、不自动打标签
    // 结束日期是包含当天的自然日：后端左闭右开（bill_time < end），
    // 故 end 取所选日期的次日 00:00:00，用 Date 运算处理月末/年末/本地时区，不用字符串加数字
    async doSceneReport() {
      if (this.sceneLoading) return
      if (!this.sceneLedgerIds || this.sceneLedgerIds.length === 0) {
        uni.showToast({ title: '请至少选择一个账本', icon: 'none' })
        return
      }
      if (!this.sceneStartDate || !this.sceneEndDate) {
        uni.showToast({ title: '请选择起止日期', icon: 'none' })
        return
      }
      this.sceneLoading = true
      try {
        this.sceneResult = await sceneReport({
          ledgerIds: this.sceneLedgerIds,
          start: `${this.sceneStartDate} 00:00:00`,
          end: `${formatDate(addDays(new Date(this.sceneEndDate), 1), 'YYYY-MM-DD')} 00:00:00`,
          sceneName: this.sceneName || undefined,
          question: this.sceneQuestion || undefined,
        })
        this.showSceneModal = false
      } catch (err) {
        handleError(err)
      } finally {
        this.sceneLoading = false
      }
    },
  },
}

// 加天数（返回新 Date）
function addDays(date, days) {
  const d = new Date(date)
  d.setDate(d.getDate() + days)
  return d
}

// 某日期在当前周期下的起点（左闭右开区间左端）
function periodStartOf(date, type) {
  const y = date.getFullYear()
  const m = date.getMonth()
  const d = date.getDate()
  if (type === 'day') return new Date(y, m, d)
  if (type === 'week') {
    // 周一起点
    const dow = date.getDay() // 0=周日
    const diff = dow === 0 ? -6 : 1 - dow
    return addDays(new Date(y, m, d), diff)
  }
  if (type === 'month') return new Date(y, m, 1)
  return new Date(y, 0, 1) // 年
}
</script>

<style scoped>
.stats-page {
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

/* 时间范围切换 */
.range-tabs {
  display: flex;
  margin: 20rpx 20rpx 0;
  padding: 8rpx;
  background: var(--surface);
  border-radius: 12rpx;
}

.range-tab {
  flex: 1;
  text-align: center;
  padding: 14rpx 0;
  font-size: 28rpx;
  color: var(--text-secondary);
  border-radius: 8rpx;
}

.range-tab.active {
  background: var(--color-primary-500);
  color: var(--text-inverse);
}

/* 周期导航 */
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

.card-title {
  font-size: 30rpx;
  font-weight: bold;
  color: var(--text-primary);
}

.card-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

/* 汇总卡片 */
.summary-card {
  display: flex;
}

/* 预算入口 */
.budget-entry {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin: 20rpx 20rpx 0;
  padding: 24rpx 28rpx;
  background: var(--surface);
  border-radius: 12rpx;
}

.budget-entry-label {
  font-size: 28rpx;
  color: var(--text-primary);
}

.budget-entry-arrow {
  font-size: 30rpx;
  color: var(--text-secondary);
}

.summary-item {
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
}

.summary-label {
  font-size: 24rpx;
  color: var(--text-tertiary);
  margin-bottom: 8rpx;
}

.summary-value {
  font-size: 32rpx;
  font-weight: bold;
  color: var(--text-primary);
}

.summary-value.income {
  color: #07c160;
}

.summary-value.expense {
  color: #ff4d4f;
}

/* 分类类型切换 */
.cat-tabs {
  display: flex;
  background: var(--bg);
  border-radius: 30rpx;
  padding: 4rpx;
}

.cat-tab {
  padding: 8rpx 28rpx;
  font-size: 26rpx;
  color: var(--text-secondary);
  border-radius: 30rpx;
}

.cat-tab.active {
  background: var(--color-primary-500);
  color: var(--text-inverse);
}

/* 趋势 */
.trend-list {
  margin-top: 16rpx;
}

.trend-item {
  padding: 16rpx 0;
  border-bottom: 1rpx solid var(--border);
}

.trend-item:last-child {
  border-bottom: none;
}

.trend-period {
  font-size: 24rpx;
  color: var(--text-tertiary);
}

.trend-bar-wrap {
  margin-top: 12rpx;
}

.trend-bar-row {
  display: flex;
  align-items: center;
  margin-bottom: 8rpx;
}

.trend-bar-row:last-child {
  margin-bottom: 0;
}

.trend-bar-label {
  width: 32rpx;
  font-size: 22rpx;
  color: var(--text-tertiary);
}

.trend-bar-track {
  flex: 1;
  height: 16rpx;
  background: var(--bg);
  border-radius: 8rpx;
  overflow: hidden;
  margin: 0 12rpx;
}

.trend-bar {
  height: 100%;
  border-radius: 8rpx;
}

.trend-bar.income {
  background: #07c160;
}

.trend-bar.expense {
  background: #ff4d4f;
}

.trend-bar-val {
  width: 160rpx;
  text-align: right;
  font-size: 22rpx;
  color: var(--text-secondary);
}

/* 分类占比 */
.cat-wrap {
  display: flex;
  align-items: center;
  margin-top: 16rpx;
}

/* 环形图 */
.donut {
  width: 240rpx;
  height: 240rpx;
  margin-right: 24rpx;
  flex-shrink: 0;
}

.donut-ring {
  width: 240rpx;
  height: 240rpx;
  border-radius: 50%;
  position: relative;
  display: flex;
  align-items: center;
  justify-content: center;
}

.donut-center {
  width: 150rpx;
  height: 150rpx;
  border-radius: 50%;
  background: var(--surface);
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  position: absolute;
  text-align: center;
}

.donut-center-label {
  font-size: 22rpx;
  color: var(--text-tertiary);
}

.donut-center-value {
  margin-top: 6rpx;
  font-size: 26rpx;
  font-weight: bold;
  color: var(--text-primary);
}

.cat-list {
  flex: 1;
  min-width: 0;
}

.cat-item {
  display: flex;
  align-items: center;
  padding: 12rpx 0;
}

.cat-color {
  width: 20rpx;
  height: 20rpx;
  border-radius: 4rpx;
  margin-right: 12rpx;
  flex-shrink: 0;
}

.cat-info {
  flex: 1;
  display: flex;
  flex-direction: column;
  min-width: 0;
}

.cat-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.cat-name {
  font-size: 28rpx;
  color: var(--text-primary);
}

.cat-amount {
  font-size: 28rpx;
  font-weight: bold;
  color: var(--text-primary);
}

.cat-bar-row {
  display: flex;
  align-items: center;
  margin-top: 8rpx;
}

.cat-bar-track {
  flex: 1;
  height: 14rpx;
  background: var(--bg);
  border-radius: 8rpx;
  overflow: hidden;
}

.cat-bar {
  height: 100%;
  background: var(--color-primary-500);
  border-radius: 8rpx;
}

.cat-ratio {
  width: 100rpx;
  text-align: right;
  font-size: 22rpx;
  color: var(--text-tertiary);
}

.loading,
.no-data {
  padding: 60rpx 0;
  text-align: center;
  color: var(--text-tertiary);
  font-size: 28rpx;
}

.tag-note {
  margin-top: 16rpx;
  font-size: 22rpx;
  color: var(--text-tertiary);
}

/* 日均收支 */
.daily-card {
  margin-top: 0;
}

.daily-row {
  display: flex;
  margin-top: 16rpx;
}

.daily-item {
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
}

.daily-label {
  font-size: 24rpx;
  color: var(--text-tertiary);
  margin-bottom: 8rpx;
}

.daily-value {
  font-size: 32rpx;
  font-weight: bold;
}

.daily-value.income {
  color: #07c160;
}

.daily-value.expense {
  color: #ff4d4f;
}

/* 资产概览 */
.asset-wrap {
  display: flex;
  align-items: center;
  margin-top: 16rpx;
}

.asset-list {
  flex: 1;
  min-width: 0;
}

.asset-item {
  display: flex;
  align-items: center;
  padding: 12rpx 0;
}

.asset-color {
  width: 20rpx;
  height: 20rpx;
  border-radius: 50%;
  margin-right: 12rpx;
  flex-shrink: 0;
}

.asset-color.asset {
  background: #07c160;
}

.asset-color.debt {
  background: #ff4d4f;
}

.asset-name {
  flex: 1;
  font-size: 28rpx;
  color: var(--text-primary);
}

.asset-amount {
  font-size: 28rpx;
  font-weight: bold;
  color: var(--text-primary);
}

.asset-amount.expense {
  color: #ff4d4f;
}

/* 本月预算 */
.budget-more-btn {
  font-size: 26rpx;
  color: var(--color-primary-500);
}

.budget-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-top: 16rpx;
}

.budget-name {
  font-size: 26rpx;
  color: var(--text-secondary);
}

.budget-amount {
  font-size: 28rpx;
  font-weight: bold;
  color: var(--text-primary);
}

.budget-bar-track {
  margin-top: 16rpx;
  height: 16rpx;
  background: var(--bg);
  border-radius: 8rpx;
  overflow: hidden;
}

.budget-bar {
  height: 100%;
  background: var(--color-primary-500);
  border-radius: 8rpx;
}

.budget-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-top: 10rpx;
}

.budget-ratio {
  font-size: 22rpx;
  color: var(--text-tertiary);
}

.budget-remain {
  font-size: 22rpx;
  color: #07c160;
}

.budget-remain.over {
  color: #ff4d4f;
}

/* AI 查账 / 报告 */
.ai-card {
  margin-top: 20rpx;
}

.ai-input-row {
  display: flex;
  align-items: center;
  margin-top: 16rpx;
}

.ai-input {
  flex: 1;
  height: 72rpx;
  padding: 0 20rpx;
  background: var(--bg);
  border-radius: 12rpx;
  font-size: 28rpx;
}

.ai-btn {
  margin-left: 16rpx;
  padding: 0 32rpx;
  height: 72rpx;
  line-height: 72rpx;
  background: var(--color-primary-500);
  color: var(--text-inverse);
  font-size: 28rpx;
  border-radius: 12rpx;
}

.ai-btn.disabled {
  background: var(--color-neutral-300);
  opacity: 0.7;
}

.ai-tip {
  margin-top: 16rpx;
  font-size: 26rpx;
  color: var(--text-tertiary);
}

.ai-result-desc {
  margin-top: 16rpx;
  font-size: 28rpx;
  color: var(--text-primary);
}

.ai-result-summary {
  display: flex;
  justify-content: space-between;
  margin-top: 16rpx;
  padding: 16rpx;
  background: var(--bg);
  border-radius: 12rpx;
}

.ai-sum-item {
  font-size: 24rpx;
  color: var(--text-secondary);
}

.ai-bill-list {
  margin-top: 12rpx;
}

.ai-bill-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 14rpx 0;
  border-bottom: 1rpx solid var(--border);
}

.ai-bill-item:last-child {
  border-bottom: none;
}

.ai-bill-remark {
  flex: 1;
  font-size: 26rpx;
  color: var(--text-primary);
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
}

.ai-bill-amount {
  margin-left: 16rpx;
  font-size: 26rpx;
  font-weight: bold;
}

.ai-bill-amount.expense {
  color: #ff4d4f;
}

.ai-bill-amount.income {
  color: #07c160;
}

.ai-report-btn {
  padding: 8rpx 28rpx;
  background: var(--color-primary-500);
  color: var(--text-inverse);
  font-size: 26rpx;
  border-radius: 30rpx;
}

.ai-report-btn.disabled {
  background: var(--color-neutral-300);
  opacity: 0.7;
}

.ai-report-body {
  margin-top: 16rpx;
  font-size: 28rpx;
  line-height: 1.6;
  color: var(--text-primary);
}

/* AI 月度报告：补充数据维度（趋势 / 环比异常 / 标签） */
.ai-report-sub {
  margin-top: 20rpx;
  padding: 16rpx;
  background: var(--bg);
  border-radius: 12rpx;
}

.ai-report-sub-title {
  font-size: 26rpx;
  font-weight: bold;
  color: var(--text-primary);
}

.ai-report-sub-row {
  display: flex;
  margin-top: 12rpx;
}

.ai-report-sub-item {
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
}

.ai-report-sub-label {
  font-size: 22rpx;
  color: var(--text-tertiary);
}

.ai-report-sub-value {
  margin-top: 6rpx;
  font-size: 26rpx;
  font-weight: bold;
  color: var(--text-primary);
}

.ai-report-sub-value.expense {
  color: #ff4d4f;
}

.ai-report-sub-note {
  margin-top: 12rpx;
  font-size: 22rpx;
  color: var(--text-secondary);
}

.ai-report-cmp-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 10rpx 0;
  border-bottom: 1rpx solid var(--border);
}

.ai-report-cmp-row:last-child {
  border-bottom: none;
}

.ai-report-cmp-name {
  flex: 1;
  font-size: 26rpx;
  color: var(--text-primary);
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
}

.ai-report-cmp-amount {
  margin-left: 16rpx;
  font-size: 24rpx;
  color: var(--text-secondary);
}

.ai-report-cmp-change {
  margin-left: 16rpx;
  font-size: 24rpx;
  font-weight: bold;
  color: var(--text-primary);
}

.ai-report-cmp-change.income {
  color: #07c160;
}

.ai-report-cmp-change.expense {
  color: #ff4d4f;
}

/* 多账本场景 */
.scene-result {
  margin-top: 16rpx;
  padding: 16rpx;
  background: var(--bg);
  border-radius: 12rpx;
}

.scene-summary {
  display: flex;
  justify-content: space-between;
  margin-bottom: 8rpx;
}

.scene-meta {
  font-size: 24rpx;
  color: var(--text-tertiary);
  margin-bottom: 8rpx;
}

.scene-mask {
  position: fixed;
  top: 0;
  left: 0;
  right: 0;
  bottom: 0;
  background: rgba(0, 0, 0, 0.4);
  display: flex;
  align-items: center;
  justify-content: center;
  z-index: 200;
}

.scene-modal {
  width: 600rpx;
  max-height: 80vh;
  overflow-y: auto;
  background: var(--surface);
  border-radius: 16rpx;
  padding: 30rpx;
}

.scene-modal-title {
  font-size: 32rpx;
  font-weight: bold;
  color: var(--text-primary);
  text-align: center;
  margin-bottom: 24rpx;
}

.scene-field {
  padding: 16rpx 0;
  border-bottom: 1rpx solid var(--border);
}

.scene-label {
  display: block;
  font-size: 26rpx;
  color: var(--text-secondary);
  margin-bottom: 8rpx;
}

.scene-value {
  font-size: 28rpx;
  color: var(--color-primary-500);
}

.scene-input {
  font-size: 28rpx;
  color: var(--text-primary);
}

.scene-ledger-chips {
  display: flex;
  flex-wrap: wrap;
}

.scene-chip {
  padding: 10rpx 24rpx;
  margin: 0 12rpx 12rpx 0;
  font-size: 24rpx;
  color: var(--text-secondary);
  background: var(--bg);
  border-radius: 30rpx;
}

.scene-chip.active {
  color: var(--text-inverse);
  background: var(--color-primary-500);
}

.scene-tip {
  margin-top: 12rpx;
  font-size: 24rpx;
  color: var(--text-tertiary);
  text-align: center;
}

.scene-actions {
  display: flex;
  margin-top: 30rpx;
}

.scene-btn {
  flex: 1;
  text-align: center;
  padding: 20rpx 0;
  border-radius: 8rpx;
  font-size: 30rpx;
}

.scene-btn.cancel {
  background: var(--bg);
  color: var(--text-secondary);
  margin-right: 20rpx;
}

.scene-btn.confirm {
  background: var(--color-primary-500);
  color: var(--text-inverse);
}

.scene-btn.confirm.disabled {
  background: var(--color-neutral-300);
  opacity: 0.7;
}
</style>