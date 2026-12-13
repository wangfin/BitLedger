<template>
  <view class="stats-page">
    <desktop-tab-nav active="stats" />
    <!-- 顶部：查看范围；默认跟随当前账本，多账本待真实范围查询接入后开放 -->
    <desktop-ledger-picker mode="scope" label="查看范围" :scope-enabled="true" @scope-change="onScopeChanged" @change="onLedgerChanged" />

    <!-- 时间范围切换：日/周/月/年，支持左右翻页 -->
    <view class="range-tabs">
      <view
        v-for="tab in periodTabs"
        :key="tab.value"
        class="range-tab bl-press-fade"
        :class="{ active: periodType === tab.value }"
        @tap="onPeriodChange(tab.value)" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80"
      >
        {{ tab.label }}
      </view>
    </view>

    <!-- 周期导航：翻页 + 回当前 -->
    <view class="period-nav">
      <view class="period-btn bl-press-fade" @tap="shiftPeriod(-1)" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">‹</view>
      <picker v-if="periodType === 'month'" ref="monthPicker" class="stats-month-picker" mode="date" fields="month" :value="periodMonthValue" @change="onMonthPick">
        <view class="period-label period-label-pc" role="button" tabindex="0" aria-label="选择年份和月份" @keydown.enter.prevent="openMonthPicker" @keydown.space.prevent="openMonthPicker">
          <text class="period-text">{{ periodText }}</text>
        </view>
      </picker>
      <view class="period-label period-label-mobile bl-press-fade" @tap="resetToCurrent" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">
        <text class="period-text">{{ periodText }}</text>
        <text v-if="!isCurrentPeriod" class="period-back">回到当前</text>
      </view>
      <view class="period-btn bl-press-fade" @tap="shiftPeriod(1)" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">›</view>
      <view v-if="periodType === 'month'" class="period-current bl-press-fade" :class="{ 'is-current': isCurrentPeriod }" role="button" tabindex="0" @tap="resetToCurrent" @keydown.enter.prevent="resetToCurrent" @keydown.space.prevent="resetToCurrent" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">回到本月</view>
    </view>

    <!-- 预算入口：仅当前账本语义 -->
      <view v-if="!isScopeView" class="budget-entry bl-press-fade" @tap="goBudget" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">
        <text class="budget-entry-label">预算管理</text>
        <text class="budget-entry-arrow">›</text>
      </view>

      <!-- 加载中 -->
    <view v-if="loading" class="loading">
      <text>加载中...</text>
    </view>

    <view v-else-if="scopeBlocked" class="card scope-notice">
      <text class="scope-notice-title">{{ scopeNoticeTitle }}</text>
      <text class="scope-notice-desc">{{ scopeNoticeDesc }}</text>
      <text
        v-if="scopeError"
        class="scope-notice-action"
        role="button"
        tabindex="0"
        @tap="loadData"
        @keydown.enter.prevent="loadData"
        @keydown.space.prevent="loadData"
      >重试</text>
    </view>

    <view v-else class="stats-cards" :class="{ 'stats-cards-month': interactiveTrend, 'stats-cards-scope': isScopeView }">
      <view v-if="isScopeView" class="scope-caption">
        查看 {{ scopeLedgerCount }} 个账本 · 只读范围；单本口径，不做跨本加总
      </view>
      <!-- 汇总卡片 -->
      <view class="card summary-card">
        <view v-if="scopeAmountsUnavailable" class="scope-unavailable">混合币种或币种未确认，暂不合计</view>
        <template v-else>
          <view class="summary-item">
            <text class="summary-label">收入</text>
            <text class="summary-value income money-in">+{{ formatYuan(summary.totalIncome) }}</text>
          </view>
          <view class="summary-item">
            <text class="summary-label">支出</text>
            <text class="summary-value expense money-out">-{{ formatYuan(summary.totalExpense) }}</text>
          </view>
          <view class="summary-item">
            <text class="summary-label">结余</text>
            <text class="summary-value" :class="[Number(summary.balance) < 0 ? 'money-out' : 'money-neutral', { negative: Number(summary.balance) < 0 }]">{{ formatYuan(summary.balance) }}</text>
          </view>
        </template>
      </view>

      <!-- 日均收支卡片 -->
      <view v-if="!desktopStats" class="card daily-card">
        <view class="card-title">日均收支</view>
        <view v-if="scopeAmountsUnavailable" class="scope-unavailable">混合币种或币种未确认，暂不显示日均</view>
        <view v-else class="daily-row">
          <view class="daily-item">
            <text class="daily-label">日均支出</text>
            <text class="daily-value expense money-out">¥{{ formatYuan(dailyAverage.avgExpense) }}</text>
          </view>
          <view class="daily-item">
            <text class="daily-label">日均收入</text>
            <text class="daily-value income money-in">¥{{ formatYuan(dailyAverage.avgIncome) }}</text>
          </view>
        </view>
      </view>

      <!-- 资产概览卡片：仅当前账本语义，范围模式不引入统计期末值 -->
      <view v-if="!desktopStats && !isScopeView" class="card asset-overview-card">
        <view class="card-header">
          <text class="card-title">资产概览</text>
        </view>
        <view class="asset-wrap">
          <!-- 左：环形图（总资产中资产净额/负债占比） -->
          <view class="donut">
            <view class="donut-ring asset-donut-ring" :style="assetDonutStyle">
              <view class="donut-center">
                <text class="donut-center-label">净资产</text>
                <text class="donut-center-value" :class="[Number(assetSummary.netAsset) < 0 ? 'money-out' : 'money-neutral', { negative: Number(assetSummary.netAsset) < 0 }]">{{ formatYuan(assetSummary.netAsset) }}</text>
              </view>
            </view>
          </view>
          <!-- 右：资产明细 -->
          <view class="asset-list">
            <view class="asset-item">
              <view class="asset-color asset money-neutral"></view>
              <text class="asset-name">总资产</text>
              <text class="asset-amount money-neutral">{{ formatYuan(assetSummary.totalAsset) }}</text>
            </view>
            <view class="asset-item">
              <view class="asset-color debt money-out"></view>
              <text class="asset-name">负资产</text>
              <text class="asset-amount expense money-out">{{ formatYuan(assetSummary.totalDebt) }}</text>
            </view>
          </view>
        </view>
      </view>

      <!-- AI 查账入口：仅当前账本语义 -->
      <view v-if="!isScopeView" class="card ai-card">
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
            class="ai-btn bl-press-fade"
            :class="{ disabled: aiQueryLoading }"
            role="button"
            :aria-disabled="aiQueryLoading"
            :aria-label="aiQueryLoading ? 'AI正在查询，不可重复提交' : '提交AI查账问题'"
            @tap="doAiQuery" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80"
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

      <!-- AI 月度报告入口：仅当前账本语义 -->
      <view v-if="!isScopeView" class="card ai-card ai-report-card">
        <view v-if="!desktopStats" class="card-header">
          <text class="card-title">AI 月度报告</text>
          <view
            class="ai-report-btn bl-press-fade"
            :class="{ disabled: aiReportLoading }"
            role="button"
            :aria-disabled="aiReportLoading"
            :aria-label="aiReportLoading ? 'AI正在生成报告，不可重复操作' : '生成AI月度报告'"
            @tap="doAiReport" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80"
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

      <!-- 多账本场景入口：仅当前账本语义（范围模式已有统一查看范围） -->
      <view v-if="!isScopeView" class="card ai-card scene-card">
        <view class="card-header">
          <text class="card-title">多账本场景</text>
          <view class="ai-report-btn bl-press-fade" role="button" aria-label="打开多账本组合分析" @tap="openScene" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">组合分析</view>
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
                class="scene-chip bl-press-fade"
                :class="{ active: sceneLedgerIds.indexOf(l.id) > -1 }"
                @tap="onSceneLedgerTap(l.id)" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80"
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
            <view class="scene-btn cancel bl-press-fade" role="button" :aria-disabled="sceneLoading" aria-label="取消组合分析" @tap="showSceneModal = false" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">取消</view>
            <view
              class="scene-btn confirm bl-press-fade"
              :class="{ disabled: sceneLoading }"
              role="button"
              :aria-disabled="sceneLoading"
              :aria-label="sceneLoading ? 'AI正在生成报告，不可重复操作' : '生成组合分析报告'"
              @tap="doSceneReport" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80"
            >{{ sceneLoading ? '生成中...' : '生成报告' }}</view>
          </view>
        </view>
      </view>

      <!-- 趋势卡片 -->
      <view class="card trend-card">
        <view class="card-title">收支趋势</view>
        <view v-if="scopeAmountsUnavailable" class="scope-unavailable">混合币种或币种未确认，暂不显示趋势</view>
        <view v-else-if="trendList.length === 0" class="no-data">暂无统计数据</view>
        <StatsMonthTrend v-else-if="interactiveTrend" :key="`${scopeMode}:${scopeIds.join(',')}:${currentLedgerId}:${periodMonthValue}`" :rows="trendList" :month="periodMonthValue"
          :formatter="formatYuan" :net-formatter="signedDayBalance" :drillable="!isScopeView" @drill-day="onDrillDay" />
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
                    :class="bar.kind === 'expense' ? 'expense money-out' : 'income money-in'"
                    :style="{ width: bar.width + '%' }"
                  ></view>
                </view>
                <text class="trend-bar-val">{{ formatYuan(bar.amount) }}</text>
              </view>
            </view>
          </view>
        </view>
      </view>

      <view v-if="desktopStats" class="desktop-metrics-strip">
        <view class="desktop-metrics-group daily-metrics">
          <text class="desktop-metrics-title">日均收支</text>
          <view v-if="scopeAmountsUnavailable" class="scope-unavailable">混合币种或币种未确认，暂不显示日均</view>
          <view v-else class="desktop-metrics-values">
            <view class="desktop-metric">
              <text class="desktop-metric-label">日均支出</text>
              <text class="desktop-metric-value expense money-out">¥{{ formatYuan(dailyAverage.avgExpense) }}</text>
            </view>
            <view class="desktop-metric">
              <text class="desktop-metric-label">日均收入</text>
              <text class="desktop-metric-value income money-in">¥{{ formatYuan(dailyAverage.avgIncome) }}</text>
            </view>
          </view>
        </view>
        <view v-if="!isScopeView" class="desktop-metrics-group asset-metrics">
          <text class="desktop-metrics-title">资产概览 · 当前账本</text>
          <view class="desktop-metrics-values">
            <view class="desktop-metric net-asset-metric">
              <text class="desktop-metric-label">净资产</text>
              <text class="desktop-metric-value" :class="[Number(assetSummary.netAsset) < 0 ? 'money-out' : 'money-neutral', { 'is-negative': Number(assetSummary.netAsset) < 0 }]">{{ formatYuan(assetSummary.netAsset) }}</text>
            </view>
            <view class="desktop-metric">
              <text class="desktop-metric-label">总资产</text>
              <text class="desktop-metric-value money-neutral">{{ formatYuan(assetSummary.totalAsset) }}</text>
            </view>
            <view class="desktop-metric">
              <text class="desktop-metric-label">负债</text>
              <text class="desktop-metric-value expense money-out">{{ formatYuan(assetSummary.totalDebt) }}</text>
            </view>
          </view>
        </view>
      </view>

      <!-- 分类占比卡片 -->
      <view class="card category-card">
        <view v-if="!desktopStats" class="card-header">
          <text class="card-title">分类占比</text>
          <view class="cat-tabs">
            <view
              v-for="t in catTabs"
              :key="t.value"
              class="cat-tab bl-press-fade"
              :class="{ active: catType === t.value }"
              @tap="onCatTypeChange(t.value)" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80"
            >
              {{ t.label }}
            </view>
          </view>
        </view>
        <view v-if="scopeAmountsUnavailable" class="scope-unavailable">混合币种或币种未确认，暂不显示分类占比</view>
        <view v-else-if="categoryList.length === 0" class="no-data">暂无统计数据</view>
        <StatsCategoryDonut
          v-else-if="desktopStats"
          class="category-donut-desktop"
          :items="categoryList"
          :metadata="categoryMetadata"
          :metadata-loading="categoryMetadataLoading"
          :metadata-error="categoryMetadataError"
          @retry-metadata="loadCategoryMetadata(activeCategoryLedgerIds(), true)"
          :format-yuan="formatYuan"
          :kind="catType === 2 ? 'income' : 'expense'"
          :context-key="`${scopeKey(activeRequest())}|${periodType}|${periodStart ? periodStart.getTime() : ''}|${catType}`"
          :drillable="!isScopeView"
          @drill-category="onDrillCategory"
        >
          <template #title><text class="card-title">分类占比</text></template>
          <template #kind-control>
            <view v-if="desktopStats" class="kind-tabs" role="group" aria-label="分类收支">
              <button
                v-for="t in catTabs"
                :key="t.value"
                type="button"
                class="kind-tab"
                :aria-pressed="catType === t.value"
                @click="onCatTypeChange(t.value)"
              >{{ t.label }}</button>
            </view>
          </template>
        </StatsCategoryDonut>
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
                    <text class="cat-name">{{ categoryDisplayName(item) }}</text>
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

      <!-- 月视图洞察区：对比卡固定宽槽，星期/累计/Top10 采用次宽槽；分类环比独占整行 -->
      <view class="stats-insights" :class="{ 'stats-insights-scope': isScopeView }">
        <!-- 近 12 月收支对比 -->
        <view class="card month-compare-card">
          <view class="card-header">
            <text class="card-title">近 12 月收支对比</text>
            <text class="card-sub">含当前月</text>
          </view>
          <view v-if="isScopeView" class="scope-unavailable">该维度仅支持当前账本；范围视图不展示跨账本近 12 月对比。</view>
          <view v-else-if="monthCompareLoading && monthCompareList.length === 0" class="no-data">加载中...</view>
          <view v-else-if="monthCompareError" class="no-data">
            近 12 月收支加载失败
            <text class="inline-retry" role="button" tabindex="0" @tap="loadMonthCompare" @keydown.enter.prevent="loadMonthCompare" @keydown.space.prevent="loadMonthCompare">重试</text>
          </view>
          <StatsMonthCompare
            v-else
            :rows="monthCompareList"
            :formatter="formatYuan"
            :drillable="!isScopeView"
            @drill-month="onDrillMonth"
          />
        </view>

        <!-- 星期消费分布 -->
        <view class="card weekday-card">
          <view class="card-header">
            <text class="card-title">星期消费分布</text>
            <text class="card-sub">{{ periodText }}</text>
          </view>
          <view v-if="scopeAmountsUnavailable" class="scope-unavailable">混合币种或币种未确认，暂不显示星期分布</view>
          <view v-else-if="weekdayHint" class="no-data">{{ weekdayHint }}</view>
          <StatsWeekdayBars v-else :rows="weekdayRows" :formatter="formatYuan" />
        </view>

        <!-- 结余累计曲线 -->
        <view class="card balance-card">
          <view class="card-header">
            <text class="card-title">结余累计</text>
            <text class="card-sub">{{ periodText }}</text>
          </view>
          <view v-if="scopeAmountsUnavailable" class="scope-unavailable">混合币种或币种未确认，暂不显示结余累计</view>
          <view v-else-if="balanceHint" class="no-data">{{ balanceHint }}</view>
          <StatsBalanceCumulative v-else :rows="cumulativeRows" :formatter="formatYuan" />
        </view>

        <!-- 大额支出 Top 10（当前账本） -->
        <view class="card top-expense-card">
          <view class="card-header">
            <text class="card-title">大额支出 Top 10</text>
            <text class="card-sub">{{ periodText }}</text>
          </view>
          <view v-if="isScopeView" class="scope-unavailable">该维度仅支持当前账本；范围视图不展示跨账本大额支出。</view>
          <view v-else-if="topExpensesLoading" class="no-data">加载中...</view>
          <view v-else-if="topExpensesError" class="no-data">
            大额支出加载失败
            <text class="inline-retry" role="button" tabindex="0" @tap="retryTopExpenses" @keydown.enter.prevent="retryTopExpenses" @keydown.space.prevent="retryTopExpenses">重试</text>
          </view>
          <view v-else-if="!topExpenses.length" class="no-data">本周期暂无支出</view>
          <view v-else class="top-expense-list">
            <view
              v-for="(item, index) in topExpenses"
              :key="item.billId"
              class="top-expense-row"
              role="button"
              tabindex="0"
              :aria-label="`第 ${index + 1} 名，${item.categoryName || '未分类'}，${formatYuan(item.amount)}，查看账单详情`"
              @tap="openBillDetail(item)"
              @keydown.enter.prevent="openBillDetail(item)"
              @keydown.space.prevent="openBillDetail(item)"
            >
              <text class="top-expense-rank" :class="{ 'rank-top': index < 3 }">{{ index + 1 }}</text>
              <view class="top-expense-main">
                <text class="top-expense-name">{{ item.categoryName || '未分类' }}</text>
                <text class="top-expense-meta">{{ topExpenseMeta(item) }}</text>
              </view>
              <text class="top-expense-amount money-out">-{{ formatYuan(item.amount) }}</text>
            </view>
          </view>
        </view>

        <!-- 分类环比：首页迁入，复用 dashboard bundle.categoryCompare -->
        <view class="card category-compare-card">
          <view class="card-header">
            <text class="card-title">分类环比</text>
            <text class="card-sub">{{ categoryCompareMonthLabel }}</text>
          </view>
          <view v-if="isScopeView" class="scope-unavailable">该维度仅支持当前账本；范围视图不展示跨账本分类环比。</view>
          <view v-else-if="categoryCompareLoading" class="no-data">加载中...</view>
          <view v-else-if="categoryCompareError" class="no-data">
            分类环比加载失败
            <text class="inline-retry" role="button" tabindex="0" @tap="loadCategoryCompare" @keydown.enter.prevent="loadCategoryCompare" @keydown.space.prevent="loadCategoryCompare">重试</text>
          </view>
          <view v-else-if="!categoryCompare" class="no-data">暂无分类环比数据</view>
          <CategoryCompareCard v-else :data="categoryCompare" embedded />
        </view>
      </view>

      <!-- 标签占比卡片 -->
      <view class="card tag-card">
        <view class="card-header">
          <text class="card-title">标签占比</text>
          <view class="cat-tabs">
            <view
              v-for="t in tagTabs"
              :key="t.value"
              class="cat-tab bl-press-fade"
              :class="{ active: tagType === t.value }"
              @tap="onTagTypeChange(t.value)" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80"
            >
              {{ t.label }}
            </view>
          </view>
        </view>
        <view v-if="scopeAmountsUnavailable" class="scope-unavailable">混合币种或币种未确认，暂不显示标签占比</view>
        <view v-else-if="tagList.length === 0" class="no-data">暂无统计数据</view>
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
      <view v-if="!isScopeView && periodType === 'month'" class="card budget-card">
        <view class="card-header">
          <text class="card-title">本月预算</text>
          <view class="budget-more-btn bl-press-fade" @tap="goBudget" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">管理 ›</view>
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
    </view>
  </view>
</template>

<script>
import { useLedgerStore } from '@/store/ledger'
import { useThemeStore } from '@/store/theme'
import { handleError } from '@/utils/error'
import { formatYuan, formatDate } from '@/utils/format'
import { getCategorySummary, getStatsTrend, getStatsSummary, getTagSummary, getDailyAverage, getStatsScope, getTopExpenses } from '@/api/stats'
import { getCategoryPage } from '@/api/category'
import { getDashboardBundle } from '@/api/dashboard'
import { getAssetSummary } from '@/api/wallet'
import { getBudgetMonth } from '@/api/budget'
import { queryBills, monthlyReport, sceneReport } from '@/api/ai'
import { useLedgerScopeStore, SCOPE_CURRENT, SCOPE_ALL, SCOPE_IDS } from '@/store/ledgerScope'
import { getSessionGeneration } from '@/utils/authToken'
import DesktopTabNav from '@/components/DesktopTabNav.vue'
import DesktopLedgerPicker from '@/components/DesktopLedgerPicker.vue'
import StatsMonthTrend from '@/components/StatsMonthTrend.vue'
import StatsCategoryDonut from '@/components/StatsCategoryDonut.vue'
import StatsMonthCompare from '@/components/StatsMonthCompare.vue'
import StatsWeekdayBars from '@/components/StatsWeekdayBars.vue'
import StatsBalanceCumulative from '@/components/StatsBalanceCumulative.vue'
import CategoryCompareCard from '@/components/dashboard/CategoryCompareCard.vue'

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
  components: { DesktopTabNav, DesktopLedgerPicker, StatsMonthTrend, StatsCategoryDonut, StatsMonthCompare, StatsWeekdayBars, StatsBalanceCumulative, CategoryCompareCard },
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
      desktopStats: false,
      categoryList: [],
      categoryMetadata: [],
      categoryMetadataLoading: false,
      categoryMetadataError: false,
      categoryMetadataScopeKey: '',
      categoryMetadataRequestKey: '',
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
      categoryMetadataSeq: 0,
      tagSeq: 0, // 标签占比刷新序号：与整页/分类互不干扰，单独刷新标签不影响其他组
      budgetSeq: 0, // 预算加载序号：旧预算响应/结束态不得覆盖新预算状态
      // 查看范围（固定/ALL 只读；current 仍走旧单本接口与预算/AI/资产概览）
      scopeMode: SCOPE_CURRENT,
      scopeIds: [],
      scopeLedgers: [],
      scopeAmountsAvailable: true,
      scopeEmpty: false,
      scopeInvalid: false,
      scopeError: false,
      scopeCategoryExpense: [],
      scopeCategoryIncome: [],
      scopeTagExpense: [],
      scopeTagIncome: [],
      // 近 12 月收支对比（当前账本；固定含当前月 12 个月）
      monthCompareList: [],
      monthCompareLoading: false,
      monthCompareError: false,
      monthCompareKey: '',
      // 大额支出 Top 10（当前账本；仅支出）
      topExpenses: [],
      topExpensesLoading: false,
      topExpensesError: false,
      // 星期分布/结余累计共用的日粒度趋势（趋势已为 day 时直接复用 trendList）
      dayTrendList: [],
      dayTrendLoading: false,
      dayTrendError: false,
      monthCompareSeq: 0,
      topExpensesSeq: 0,
      dayTrendSeq: 0,
      // 分类环比（当前账本；复用 dashboard bundle.categoryCompare）
      categoryCompare: null,
      categoryCompareLoading: false,
      categoryCompareError: false,
      categoryCompareKey: '',
      categoryCompareSeq: 0,
    }
  },
  computed: {
    currentLedger() {
      return this.ledgerStore.currentLedger
    },
    currentLedgerId() {
      return this.ledgerStore.currentLedgerId
    },
    isScopeView() {
      return this.scopeMode !== SCOPE_CURRENT
    },
    scopeBlocked() {
      return this.isScopeView && (this.scopeError || this.scopeInvalid || this.scopeEmpty)
    },
    scopeAmountsUnavailable() {
      return this.isScopeView && !this.scopeAmountsAvailable
    },
    interactiveTrend() {
      return this.desktopStats && this.periodType === 'month'
    },
    scopeLedgerCount() {
      return this.scopeLedgers.length
    },
    categoryCompareMonthLabel() {
      const month = this.categoryCompare && this.categoryCompare.month
      const lastMonth = this.categoryCompare && this.categoryCompare.lastMonth
      const ok = (value) => /^\d{4}-\d{2}$/.test(value || '')
      if (!ok(month) || !ok(lastMonth)) return ''
      const short = (value) => (value.slice(0, 4) === month.slice(0, 4) ? `${Number(value.slice(5))}月` : `${value.slice(0, 4)}年${Number(value.slice(5))}月`)
      return `${short(month)} vs ${short(lastMonth)}`
    },
    scopeNoticeTitle() {
      if (this.scopeError) return '统计加载失败'
      if (this.scopeInvalid) return '账本范围无效'
      if (this.scopeEmpty) return '全部账本暂无可用账本'
      return ''
    },
    scopeNoticeDesc() {
      if (this.scopeError) return '请检查网络后重试；未展示旧范围或旧周期的数据。'
      if (this.scopeInvalid) return '所选账本已停用、删除或不属于当前账号，请重新选择查看范围。'
      if (this.scopeEmpty) return '当前账号没有启用账本，未展示正常账本零合计。'
      return ''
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
    periodMonthValue() {
      const s = this.periodStart
      return s ? `${s.getFullYear()}-${String(s.getMonth() + 1).padStart(2, '0')}` : ''
    },
    // 环形图 totalAmount 合计
    categoryTotalAmount() {
      return this.categoryList.reduce((sum, item) => sum + (Number(item.totalAmount) || 0), 0)
    },
    // 移动端沿用原有分类环图；桌面分类图由 StatsCategoryDonut 负责。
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
      return {
        '--asset-net-pct': `${netPct}%`,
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
    // 星期分布/结余累计共用的日粒度行：趋势本身是 day 时直接复用，否则使用补充的日粒度请求
    periodDayRows() {
      const source = this.granularity() === 'day' ? this.trendList : this.dayTrendList
      return (source || []).filter(row => /^\d{4}-\d{2}-\d{2}$/.test(String(row && row.period)))
    },
    weekdayHint() {
      if (this.periodType === 'year') return '当前周期过长，切换到月查看'
      if (this.isScopeView && this.granularity() !== 'day') return '当前范围暂不支持日粒度，切换到月查看'
      if (this.dayTrendLoading) return '加载中...'
      if (this.dayTrendError) return '星期分布加载失败'
      return ''
    },
    weekdayRows() {
      const labels = ['周一', '周二', '周三', '周四', '周五', '周六', '周日']
      const buckets = [0, 0, 0, 0, 0, 0, 0]
      this.periodDayRows.forEach((row) => {
        const date = new Date(`${row.period}T00:00:00`)
        if (Number.isNaN(date.getTime())) return
        buckets[(date.getDay() + 6) % 7] += Number(row.expenseAmount) || 0
      })
      const max = Math.max(...buckets, 0)
      return labels.map((label, index) => ({
        label,
        amount: buckets[index],
        width: max > 0 ? Math.round(buckets[index] / max * 100) : 0,
      }))
    },
    balanceHint() {
      if (this.periodType === 'year') return '当前周期过长，切换到月/周查看'
      if (this.isScopeView && this.granularity() !== 'day') return '当前范围暂不支持日粒度，切换到月/周查看'
      if (this.dayTrendLoading) return '加载中...'
      if (this.dayTrendError) return '结余累计加载失败'
      if (!this.cumulativeRows.length) return '暂无数据'
      return ''
    },
    // 周期内每日累计 income - expense；当前周期只累计到今天，过去周期累计完整周期
    cumulativeRows() {
      const { start, end } = this.timeRange()
      if (!start || !end) return []
      const startDate = new Date(start.replace(' ', 'T'))
      const endDate = new Date(end.replace(' ', 'T'))
      if (Number.isNaN(startDate.getTime()) || Number.isNaN(endDate.getTime())) return []
      const byDate = new Map(this.periodDayRows.map(row => [String(row.period), row]))
      const today = new Date()
      today.setHours(0, 0, 0, 0)
      const tomorrow = addDays(today, 1)
      const limit = Math.min(endDate.getTime(), tomorrow.getTime())
      const rows = []
      let cumulative = 0
      for (const cursor = new Date(startDate.getTime()); cursor.getTime() < limit; cursor.setDate(cursor.getDate() + 1)) {
        const key = formatDate(cursor, 'YYYY-MM-DD')
        const row = byDate.get(key)
        const income = row ? Number(row.incomeAmount) || 0 : 0
        const expense = row ? Number(row.expenseAmount) || 0 : 0
        cumulative += income - expense
        rows.push({ date: key, income, expense, balance: cumulative })
      }
      return rows
    },
  },
  created() {
    this.ledgerStore = useLedgerStore()
    this.themeStore = useThemeStore()
    this.scopeStore = useLedgerScopeStore()
    this.syncActiveScope()
    // 初始化周期锚点（日周期锚点即自然日：当天零点，而非月初）
    this.periodStart = this.naturalStart
    this.syncDesktopStats()
  },
  onShow() {
    this.syncDesktopStats()
    // 进入页面时若锚点失效（跨天/跨月等），重置到当前自然周期
    if (!this.periodStart || this.periodStart.getTime() !== this.naturalStart.getTime()) {
      this.periodStart = this.naturalStart
    }
    this.loadData()
  },
  onResize() {
    this.onResizeStats()
  },
  mounted() {
    // H5 视口宽度、指针能力或显示模式变化时沿用 DesktopTabNav 的准入条件。
    // #ifdef H5
    this._statsModeQueries = []
    this._statsModeChange = () => this.onResizeStats()
    window.addEventListener('resize', this._statsModeChange)
    ;[
      '(display-mode: browser)', '(display-mode: standalone)', '(display-mode: minimal-ui)',
      '(display-mode: fullscreen)', '(display-mode: window-controls-overlay)',
      '(hover: hover) and (pointer: fine)',
    ].forEach((query) => {
      try {
        const mql = window.matchMedia(query)
        if (mql.addEventListener) mql.addEventListener('change', this._statsModeChange)
        else if (mql.addListener) mql.addListener(this._statsModeChange)
        this._statsModeQueries.push(mql)
      } catch (e) { /* unsupported mode safely remains outside the desktop feature */ }
    })
    // #endif
  },
  beforeUnmount() {
    // #ifdef H5
    window.removeEventListener('resize', this._statsModeChange)
    ;(this._statsModeQueries || []).forEach((mql) => {
      if (mql.removeEventListener) mql.removeEventListener('change', this._statsModeChange)
      else if (mql.removeListener) mql.removeListener(this._statsModeChange)
    })
    this._statsModeQueries = []
    // #endif
  },
  methods: {
    formatYuan, // 将 import 的 formatYuan 注册为组件方法，模板 _ctx.formatYuan 可命中
    isDesktopStatsViewport() {
      if (typeof window === 'undefined' || typeof document === 'undefined'
          || (window.navigator && window.navigator.standalone === true)) return false
      const matches = (query) => {
        try { return !!(window.matchMedia && window.matchMedia(query).matches) } catch (e) { return false }
      }
      if (!matches('(display-mode: browser)')) return false
      if (matches('(display-mode: standalone)')
          || matches('(display-mode: minimal-ui)')
          || matches('(display-mode: fullscreen)')
          || matches('(display-mode: window-controls-overlay)')) return false
      return matches('(hover: hover) and (pointer: fine)') && window.innerWidth >= 1100
    },
    syncDesktopStats() {
      const next = this.isDesktopStatsViewport()
      this.desktopStats = next
    },
    onResizeStats() {
      const before = this.desktopStats
      this.desktopStats = this.isDesktopStatsViewport()
      if (before !== this.desktopStats) {
        if (this.periodType === 'month') this.loadData()
        else if (!this.desktopStats) this.resetCategoryMetadata()
      }
    },
    dayBalance(item) {
      const toCents = (value) => {
        if (value === null || value === undefined || value === '' || !Number.isFinite(Number(value))) return null
        const match = String(value).match(/^(-?)(\d+)(?:\.(\d{1,2}))?$/)
        if (!match) return null
        const cents = Number(match[2]) * 100 + Number((match[3] || '').padEnd(2, '0') || '0')
        if (!Number.isSafeInteger(cents)) return null
        return match[1] ? -cents : cents
      }
      const income = toCents(item.incomeAmount)
      const expense = toCents(item.expenseAmount)
      if (income === null || expense === null) return null
      const result = income - expense
      if (!Number.isSafeInteger(result)) return null
      return result / 100
    },
    signedDayBalance(item) {
      const balance = this.dayBalance(item)
      if (balance === null) return '不可计算'
      return `${balance > 0 ? '+' : balance < 0 ? '−' : ''}${this.formatYuan(Math.abs(balance))}`
    },
    categoryDisplayName(item) {
      return item && item.categoryName ? item.categoryName : '未分类'
    },
    syncActiveScope() {
      this.scopeStore.ensureSession()
      this.scopeMode = this.scopeStore.mode
      this.scopeIds = this.scopeStore.fixedIds
    },
    activeRequest() {
      if (this.scopeMode === SCOPE_ALL) return { mode: SCOPE_ALL, ids: [] }
      if (this.scopeMode === SCOPE_IDS) return { mode: SCOPE_IDS, ids: this.scopeIds.map(String) }
      return {
        mode: SCOPE_CURRENT,
        ids: this.currentLedgerId === null || this.currentLedgerId === undefined
          ? []
          : [String(this.currentLedgerId)],
      }
    },
    scopeKey(request) {
      if (request.mode === SCOPE_ALL) return 'ALL'
      if (request.mode === SCOPE_IDS) return 'SELECTED:' + request.ids.slice().sort().join(',')
      return 'CURRENT:' + (request.ids[0] || '')
    },
    activeCategoryLedgerIds() {
      if (this.isScopeView) return (this.scopeLedgers || []).map(ledger => String(ledger.id))
      return this.currentLedgerId === null || this.currentLedgerId === undefined
        ? []
        : [String(this.currentLedgerId)]
    },
    async loadCategoryMetadata(ledgerIds, force = false) {
      const ids = [...new Set((ledgerIds || []).map(String))].sort()
      const generation = getSessionGeneration()
      const scope = this.scopeKey(this.activeRequest())
      const scopeContext = `${generation}|${scope}`
      if (!this.desktopStats || !ids.length) {
        this.resetCategoryMetadata()
        return
      }
      if (this.categoryMetadataScopeKey !== scopeContext) this.resetCategoryMetadata()
      this.categoryMetadataScopeKey = scopeContext
      const requestKey = `${scopeContext}|${ids.join(',')}`
      if (!force && requestKey === this.categoryMetadataRequestKey) return
      const seq = ++this.categoryMetadataSeq
      const current = () => seq === this.categoryMetadataSeq
        && generation === getSessionGeneration()
        && this.desktopStats
        && scopeContext === `${getSessionGeneration()}|${this.scopeKey(this.activeRequest())}`
        && ids.join(',') === this.activeCategoryLedgerIds().slice().sort().join(',')
      this.categoryMetadataRequestKey = requestKey
      this.categoryMetadata = []
      this.categoryMetadataLoading = true
      this.categoryMetadataError = false
      try {
        const metadata = []
        for (const ledgerId of ids) {
          const page = await getCategoryPage({ pageNo: 1, pageSize: -1, ledgerId })
          if (!current()) return
          if (!page || !Array.isArray(page.list)) throw new Error('分类层级数据无效')
          for (const row of page.list) {
            const validId = value => (typeof value === 'string' && value.trim() !== '')
              || (typeof value === 'number' && Number.isSafeInteger(value))
            if (!row || typeof row !== 'object'
                || !Object.prototype.hasOwnProperty.call(row, 'ledgerId')
                || !validId(row.ledgerId)
                || ![ledgerId, '0'].includes(String(row.ledgerId))
                || !validId(row.id)
                || !Object.prototype.hasOwnProperty.call(row, 'parentId')
                || (row.parentId !== null && !validId(row.parentId))
                || typeof row.name !== 'string'
                || row.name.trim() === ''
                || ![1, 2, '1', '2'].includes(row.type)) {
              throw new Error('分类层级记录无效')
            }
          }
          metadata.push(...page.list)
        }
        if (!current()) return
        this.categoryMetadata = metadata
      } catch (err) {
        if (!current()) return
        this.categoryMetadata = []
        this.categoryMetadataError = true
      } finally {
        if (current()) {
          this.categoryMetadataLoading = false
        }
      }
    },
    resetCategoryMetadata() {
      this.categoryMetadataSeq++
      this.categoryMetadata = []
      this.categoryMetadataLoading = false
      this.categoryMetadataError = false
      this.categoryMetadataScopeKey = ''
      this.categoryMetadataRequestKey = ''
    },
    scopeRequestBody(request) {
      if (request.mode === SCOPE_ALL) return { scope: 'ALL' }
      if (request.mode === SCOPE_IDS) return { scope: 'SELECTED', ledgerIds: request.ids.map(String) }
      return null
    },
    sameIdSet(a, b) {
      const left = (a || []).map(String)
      const right = (b || []).map(String)
      if (left.length !== right.length) return false
      const set = new Set(left)
      if (set.size !== left.length) return false
      return right.every((id) => set.has(id))
    },
    onScopeChanged() {
      this.syncActiveScope()
      this.scopeLedgers = []
      this.scopeEmpty = false
      this.scopeInvalid = false
      this.scopeError = false
      this.scopeAmountsAvailable = true
      this.loadData()
    },
    onLedgerChanged() {
      this.loadData()
    },
    async loadScope() {
      const seq = ++this.dataSeq
      // 切换范围/周期后，作废在途的单本分类、标签、预算与整页请求
      this.categorySeq++
      this.tagSeq++
      this.budgetSeq++
      const request = this.activeRequest()
      const { start, end } = this.timeRange()
      const granularity = this.granularity()
      const key = `${this.scopeKey(request)}|${start}|${end}|${granularity}`
      const gen = getSessionGeneration()
      this.scopeError = false
      this.scopeInvalid = false
      this.scopeEmpty = false
      try {
        const body = this.scopeRequestBody(request)
        body.billTimeStart = start
        body.billTimeEnd = end
        body.granularity = granularity
        const data = (await getStatsScope(body)) || {}
        if (seq !== this.dataSeq
            || key !== `${this.scopeKey(this.activeRequest())}|${this.timeRange().start}|${this.timeRange().end}|${this.granularity()}`
            || gen !== getSessionGeneration()) return
        if (!Array.isArray(data.ledgerIds) || !Array.isArray(data.ledgers) || typeof data.amountsAvailable !== 'boolean') {
          throw new Error('统计范围数据无效')
        }
        if (request.mode === SCOPE_IDS && !this.sameIdSet(data.ledgerIds, request.ids)) {
          this.scopeInvalid = true
          this.scopeLedgers = []
          this.categoryList = []
          this.tagList = []
          return
        }
        const ids = (data.ledgerIds || []).map(String)
        if (request.mode === SCOPE_ALL && ids.length === 0) {
          this.scopeEmpty = true
          this.scopeLedgers = []
          this.categoryList = []
          this.tagList = []
          return
        }
        this.scopeLedgers = data.ledgers || []
        this.scopeAmountsAvailable = data.amountsAvailable !== false
        if (!this.scopeAmountsAvailable) {
          // 不做前端二次归算，也不显示 0/空图假象
          this.summary = { totalExpense: null, totalIncome: null, balance: null }
          this.trendList = []
          this.dailyAverage = { avgExpense: null, avgIncome: null }
          this.scopeCategoryExpense = []
          this.scopeCategoryIncome = []
          this.scopeTagExpense = []
          this.scopeTagIncome = []
          this.categoryList = []
          this.tagList = []
          return
        }
        this.summary = data.summary || { totalExpense: 0, totalIncome: 0, balance: 0 }
        this.trendList = data.trend || []
        this.dailyAverage = data.dailyAverage || { avgExpense: 0, avgIncome: 0 }
        this.scopeCategoryExpense = data.categoryExpense || []
        this.scopeCategoryIncome = data.categoryIncome || []
        this.scopeTagExpense = data.tagExpense || []
        this.scopeTagIncome = data.tagIncome || []
        this.categoryList = this.catType === 1 ? this.scopeCategoryExpense : this.scopeCategoryIncome
        this.tagList = this.tagType === 1 ? this.scopeTagExpense : this.scopeTagIncome
        this.loadCategoryMetadata(ids)
      } catch (err) {
        if (seq !== this.dataSeq
            || key !== `${this.scopeKey(this.activeRequest())}|${this.timeRange().start}|${this.timeRange().end}|${this.granularity()}`
            || gen !== getSessionGeneration()) return
        if (Number(err && err.code) === 1002000005) {
          this.scopeInvalid = true
        } else {
          this.scopeError = true
          handleError(err)
        }
        this.scopeLedgers = []
        this.categoryList = []
        this.tagList = []
      }
    },
    // 加载账本并拉取全部统计数据
    async loadData() {
      const seq = ++this.loadSeq
      this.syncActiveScope()
      const metadataScope = `${getSessionGeneration()}|${this.scopeKey(this.activeRequest())}`
      if (!this.desktopStats || (this.categoryMetadataScopeKey && this.categoryMetadataScopeKey !== metadataScope)) {
        this.resetCategoryMetadata()
      }
      this.loading = true
      try {
        if (this.isScopeView) {
          // 新统计卡独立加载：任一失败只影响自身卡片，不阻塞既有整页统计
          this.loadEnhancements()
          await this.loadScope()
          return
        }
        if (!this.currentLedgerId) {
          await this.ledgerStore.loadLedgerList()
        }
        if (!this.currentLedgerId) {
          return
        }
        this.loadEnhancements()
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
    // 新统计卡统一入口：各自带序号与降级，互不影响既有整页统计
    loadEnhancements() {
      this.loadMonthCompare()
      this.loadTopExpenses()
      this.loadDayGranularityTrend()
      this.loadCategoryCompare()
    },
    // 分类环比：复用 dashboard bundle 的 categoryCompare 块；仅当前账本，按账本+当前月缓存
    async loadCategoryCompare() {
      const seq = ++this.categoryCompareSeq
      if (this.isScopeView) {
        this.categoryCompare = null
        this.categoryCompareLoading = false
        this.categoryCompareError = false
        this.categoryCompareKey = ''
        return
      }
      const ledgerId = this.currentLedgerId
      if (!ledgerId) {
        this.categoryCompare = null
        this.categoryCompareLoading = false
        this.categoryCompareError = false
        return
      }
      const key = `${ledgerId}|${formatDate(new Date(), 'YYYY-MM')}`
      if (this.categoryCompareKey === key && this.categoryCompare && !this.categoryCompareError) return
      this.categoryCompareKey = key
      this.categoryCompareError = false
      this.categoryCompareLoading = true
      try {
        const bundle = (await getDashboardBundle(ledgerId)) || {}
        if (seq !== this.categoryCompareSeq || this.isScopeView
            || String(this.currentLedgerId) !== String(ledgerId)) return
        this.categoryCompare = bundle.categoryCompare || null
      } catch (err) {
        if (seq !== this.categoryCompareSeq) return
        this.categoryCompare = null
        this.categoryCompareError = true
      } finally {
        if (seq === this.categoryCompareSeq) this.categoryCompareLoading = false
      }
    },
    // 近 12 月收支对比：锚定当前自然月，固定 12 个月（含当前月），空月补 0
    async loadMonthCompare() {
      const seq = ++this.monthCompareSeq
      if (this.isScopeView) {
        this.monthCompareList = []
        this.monthCompareLoading = false
        this.monthCompareError = false
        this.monthCompareKey = ''
        return
      }
      const ledgerId = this.currentLedgerId
      if (!ledgerId) {
        this.monthCompareList = []
        this.monthCompareLoading = false
        this.monthCompareError = false
        return
      }
      const anchor = new Date()
      const startMonth = new Date(anchor.getFullYear(), anchor.getMonth() - 11, 1)
      const endMonth = new Date(anchor.getFullYear(), anchor.getMonth() + 1, 1)
      const key = `${ledgerId}|${formatDate(startMonth, 'YYYY-MM')}`
      if (this.monthCompareKey === key && this.monthCompareList.length && !this.monthCompareError) return
      this.monthCompareKey = key
      this.monthCompareError = false
      this.monthCompareLoading = true
      try {
        const rows = await getStatsTrend({
          ledgerId,
          billTimeStart: formatDate(startMonth, 'YYYY-MM-DD') + ' 00:00:00',
          billTimeEnd: formatDate(endMonth, 'YYYY-MM-DD') + ' 00:00:00',
        }, 'month')
        if (seq !== this.monthCompareSeq || this.isScopeView
            || String(this.currentLedgerId) !== String(ledgerId)) return
        const byPeriod = new Map((rows || []).map(row => [String(row.period), row]))
        const list = []
        for (let offset = 11; offset >= 0; offset -= 1) {
          const date = new Date(anchor.getFullYear(), anchor.getMonth() - offset, 1)
          const period = formatDate(date, 'YYYY-MM')
          const row = byPeriod.get(period)
          list.push({
            period,
            income: Number(row && row.incomeAmount) || 0,
            expense: Number(row && row.expenseAmount) || 0,
          })
        }
        this.monthCompareList = list
      } catch (err) {
        if (seq !== this.monthCompareSeq) return
        this.monthCompareList = []
        this.monthCompareError = true
      } finally {
        if (seq === this.monthCompareSeq) this.monthCompareLoading = false
      }
    },
    // 大额支出 Top 10：仅当前账本，范围视图不提供
    async loadTopExpenses() {
      const seq = ++this.topExpensesSeq
      if (this.isScopeView) {
        this.topExpenses = []
        this.topExpensesLoading = false
        this.topExpensesError = false
        return
      }
      const ledgerId = this.currentLedgerId
      const { start, end } = this.timeRange()
      if (!ledgerId || !start || !end) {
        this.topExpenses = []
        this.topExpensesLoading = false
        this.topExpensesError = false
        return
      }
      this.topExpensesError = false
      this.topExpensesLoading = true
      try {
        const rows = await getTopExpenses({ ledgerId, billTimeStart: start, billTimeEnd: end, limit: 10 })
        if (seq !== this.topExpensesSeq || this.isScopeView
            || String(this.currentLedgerId) !== String(ledgerId)) return
        this.topExpenses = Array.isArray(rows) ? rows.slice(0, 10) : []
      } catch (err) {
        if (seq !== this.topExpensesSeq) return
        this.topExpenses = []
        this.topExpensesError = true
      } finally {
        if (seq === this.topExpensesSeq) this.topExpensesLoading = false
      }
    },
    // 星期分布/结余累计需要日粒度；趋势本身已是 day 时直接复用，否则补一次日粒度请求（年周期不请求）
    async loadDayGranularityTrend() {
      const seq = ++this.dayTrendSeq
      this.dayTrendList = []
      this.dayTrendError = false
      this.dayTrendLoading = false
      if (this.isScopeView || this.granularity() === 'day') return
      if (this.periodType !== 'day' && this.periodType !== 'week' && this.periodType !== 'month') return
      const ledgerId = this.currentLedgerId
      const { start, end } = this.timeRange()
      if (!ledgerId || !start || !end) return
      this.dayTrendLoading = true
      try {
        const rows = await getStatsTrend({ ledgerId, billTimeStart: start, billTimeEnd: end }, 'day')
        if (seq !== this.dayTrendSeq || this.isScopeView
            || this.granularity() === 'day'
            || String(this.currentLedgerId) !== String(ledgerId)) return
        this.dayTrendList = Array.isArray(rows) ? rows : []
      } catch (err) {
        if (seq !== this.dayTrendSeq) return
        this.dayTrendError = true
      } finally {
        if (seq === this.dayTrendSeq) this.dayTrendLoading = false
      }
    },
    // 近 12 月柱状下钻：该月全部账单（沿用搜索页既有参数）
    onDrillMonth(period) {
      if (this.isScopeView) return
      const ledgerId = this.currentLedgerId
      if (!ledgerId) {
        uni.showToast({ title: '请先选择账本', icon: 'none' })
        return
      }
      if (!/^\d{4}-\d{2}$/.test(period || '')) return
      const [year, monthNumber] = period.split('-').map(Number)
      const next = new Date(year, monthNumber, 1)
      this.openDrill({
        dateStart: `${period}-01 00:00:00`,
        dateEnd: formatDate(next, 'YYYY-MM-DD') + ' 00:00:00',
        categoryId: '',
        ledgerId,
        title: `${period} 账单`,
      })
    },
    topExpenseMeta(item) {
      const time = formatDate(item && item.billTime, 'MM-DD HH:mm')
      const wallet = (item && item.walletName) || '钱包未知'
      return time ? `${time} · ${wallet}` : wallet
    },
    // 大额支出行 → 既有账单详情页
    openBillDetail(item) {
      const billId = item && item.billId
      if (billId === null || billId === undefined || billId === '') return
      uni.navigateTo({ url: `/pages/bill/detail?id=${billId}` })
    },
    retryTopExpenses() {
      this.loadTopExpenses()
    },
    // 并行拉取汇总、趋势、分类/标签占比、日均、资产
    async loadAll() {
      if (this.isScopeView) return this.loadScope()
      this.scopeAmountsAvailable = true
      this.scopeError = false
      this.scopeInvalid = false
      this.scopeEmpty = false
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
        this.loadCategoryMetadata([String(this.currentLedgerId)])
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
      this.loadEnhancements()
      this.loadAll()
    },
    // 回归当前自然周期
    resetToCurrent() {
      if (this.isCurrentPeriod) return
      this.periodStart = this.naturalStart
      this.loadEnhancements()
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
      this.loadEnhancements()
      this.loadAll()
    },
    onMonthPick(e) {
      const raw = e && e.detail && e.detail.value
      const match = typeof raw === 'string' && raw.match(/^(\d{4})-(\d{1,2})$/)
      if (!match) return
      const year = Number(match[1])
      const month = Number(match[2])
      if (month < 1 || month > 12 || year < 1) return
      if (this.periodStart && this.periodStart.getFullYear() === year && this.periodStart.getMonth() + 1 === month) return
      this.periodStart = new Date(year, month - 1, 1)
      this.loadEnhancements()
      this.loadAll()
    },
    openMonthPicker(e) {
      // #ifdef H5
      const target = e && e.currentTarget
      const host = target && typeof target.closest === 'function' && target.closest('uni-picker')
      if (host && typeof host.click === 'function') {
        host.click()
        return
      }
      const picker = this.$refs.monthPicker
      const root = picker && (picker.$el || picker)
      if (root && typeof root.click === 'function') root.click()
      // #endif
    },
    // 分类类型 tab 切换
    onCatTypeChange(value) {
      if (this.catType === value) return
      this.catType = value
      if (this.isScopeView) {
        // 范围模式：同一 /stats/scope 已返回收支两组，本地切换，不再请求
        this.categoryList = value === 1 ? this.scopeCategoryExpense : this.scopeCategoryIncome
        return
      }
      this.refreshCategory()
    },
    // 统计下钻：趋势图锁定日 → 账单搜索（当日范围；type 由趋势显示模式映射 支出1/收入2/全部0）
    onDrillDay(payload) {
      if (this.isScopeView) return
      const ledgerId = this.currentLedgerId
      if (!ledgerId) {
        uni.showToast({ title: '请先选择账本', icon: 'none' })
        return
      }
      const month = (payload && payload.month) || this.periodMonthValue
      const day = Number(payload && payload.day)
      if (!/^\d{4}-\d{2}$/.test(month) || !day) return
      const start = `${month}-${String(day).padStart(2, '0')} 00:00:00`
      const [year, monthNumber] = month.split('-').map(Number)
      const end = formatDate(addDays(new Date(year, monthNumber - 1, day), 1), 'YYYY-MM-DD') + ' 00:00:00'
      const type = payload && payload.type
      const title = `${month.slice(5)}-${String(day).padStart(2, '0')} 账单`
      this.openDrill({ dateStart: start, dateEnd: end, categoryId: '', type, ledgerId, title })
    },
    // 统计下钻：分类环/图例 → 账单搜索（当前统计周期范围 + 分类 + 当前收/支 tab）
    onDrillCategory(payload) {
      if (this.isScopeView) return
      const ledgerId = this.currentLedgerId
      const categoryId = payload && payload.categoryId
      if (!ledgerId) {
        uni.showToast({ title: '请先选择账本', icon: 'none' })
        return
      }
      if (!categoryId) return
      const { start, end } = this.timeRange()
      const title = `${(payload && payload.name) || '分类'} · ${this.periodText}`
      this.openDrill({ dateStart: start, dateEnd: end, categoryId: String(categoryId), type: this.catType, ledgerId, title })
    },
    // 统一拼装下钻跳转参数：账本 id / 标题按字符串原样传递（Snowflake 不转 Number），标题编码
    openDrill({ dateStart, dateEnd, categoryId, type, ledgerId, title }) {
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
      if (this.isScopeView) {
        this.tagList = value === 1 ? this.scopeTagExpense : this.scopeTagIncome
        return
      }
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
      return this.periodType === 'day' || this.periodType === 'week' || (this.periodType === 'month' && this.desktopStats) ? 'day' : 'month'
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

.stats-month-picker,
.period-label-pc,
.period-current {
  display: none;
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

@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  html:not(.bl-ios-standalone) .stats-page > .period-nav {
    gap: 8px;
    padding: 0;
  }
  html:not(.bl-ios-standalone) .stats-page > .period-nav .period-btn {
    width: 34px;
    height: 34px;
    font-size: 18px;
    cursor: pointer;
  }
  html:not(.bl-ios-standalone) .stats-month-picker { display: block; flex: 0 0 auto; }
  html:not(.bl-ios-standalone) .period-text {
    font-size: var(--pc-font-emphasis);
    line-height: 1.3;
  }
  html:not(.bl-ios-standalone) .period-label-pc {
    display: block;
    min-width: 104px;
    padding: 4px 10px;
    cursor: pointer;
  }
  html:not(.bl-ios-standalone) .period-label-mobile { display: none; }
  html:not(.bl-ios-standalone) .period-current {
    display: block;
    margin-left: 2px;
    padding: 8px 10px;
    cursor: pointer;
    color: var(--color-primary-500);
  }
  html:not(.bl-ios-standalone) .period-current.is-current { color: var(--text-tertiary); }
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

/* 月视图洞察区：移动端保持原卡片流；PC 在其内部单独控制对比卡/次卡配比 */
.stats-insights {
  display: contents;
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
.scope-caption {
  grid-column: 1 / -1;
  margin: 20rpx;
  padding: 14rpx 18rpx;
  font-size: 24rpx;
  color: var(--text-tertiary);
  background: var(--surface);
  border-radius: 12rpx;
}

.scope-unavailable {
  margin-top: 12rpx;
  padding: 12rpx 14rpx;
  border-radius: 8rpx;
  font-size: 24rpx;
  line-height: 1.6;
  color: var(--color-warning-700);
  background: var(--color-warning-100);
}

.scope-notice {
  margin: 20rpx;
  display: flex;
  flex-direction: column;
  gap: 8rpx;
}

.scope-notice-title {
  font-size: 30rpx;
  font-weight: 600;
  color: var(--text-primary);
}

.scope-notice-desc {
  font-size: 24rpx;
  line-height: 1.6;
  color: var(--text-tertiary);
}

.scope-notice-action {
  align-self: flex-start;
  font-size: 26rpx;
  color: var(--color-primary-600);
  text-decoration: underline;
  padding: 4rpx 0;
}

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

/* 新增统计维度卡片 */
.card-sub {
  flex: none;
  font-size: 22rpx;
  color: var(--text-tertiary);
  white-space: nowrap;
}

.inline-retry {
  margin-left: 10rpx;
  color: var(--color-primary-600);
  text-decoration: underline;
  cursor: pointer;
}

.top-expense-list {
  margin-top: 8rpx;
}

.top-expense-row {
  display: flex;
  align-items: center;
  gap: 14rpx;
  padding: 16rpx 6rpx;
  border-bottom: 1rpx solid var(--border);
}

.top-expense-row:last-child {
  border-bottom: none;
}

.top-expense-row:focus-visible {
  outline: 2px solid var(--color-primary-500);
  outline-offset: 2px;
  border-radius: 8rpx;
}

.top-expense-rank {
  flex: none;
  width: 40rpx;
  text-align: center;
  font-size: 24rpx;
  color: var(--text-tertiary);
  font-variant-numeric: tabular-nums;
}

.top-expense-rank.rank-top {
  color: var(--color-primary-600);
  font-weight: 650;
}

.top-expense-main {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 4rpx;
}

.top-expense-name {
  font-size: 28rpx;
  color: var(--text-primary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.top-expense-meta {
  font-size: 22rpx;
  color: var(--text-tertiary);
}

.top-expense-amount {
  flex: none;
  font-size: 28rpx;
  font-weight: 650;
  font-variant-numeric: tabular-nums;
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

/* #ifdef H5 */
  /* 宽屏普通浏览器：月趋势与分类并排，其余卡片保持原有取数与展示。 */
@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  html:not(.bl-ios-standalone) .stats-page {
    display: grid;
    grid-template-columns: minmax(0, 1fr) minmax(230px, auto) minmax(0, 1fr);
    grid-template-areas:
      "scope period tabs"
      "budget budget budget"
      "notice notice notice"
      "cards cards cards";
    column-gap: 16px;
    align-content: start;
    padding-right: 24px;
  }
  html:not(.bl-ios-standalone) .stats-page > .dlp-root,
  html:not(.bl-ios-standalone) .stats-page > .range-tabs,
  html:not(.bl-ios-standalone) .stats-page > .period-nav,
  html:not(.bl-ios-standalone) .stats-page > .budget-entry,
  html:not(.bl-ios-standalone) .stats-page > .scope-notice,
  html:not(.bl-ios-standalone) .stats-cards {
    max-width: 1180px;
    margin-left: 0;
    margin-right: 0;
  }
  html:not(.bl-ios-standalone) .stats-page > .dlp-root {
    grid-area: scope;
    justify-self: start;
    align-self: center;
    width: max-content;
    max-width: 100%;
    z-index: 30;
    margin-left: 24px;
  }
  html:not(.bl-ios-standalone) .stats-page > .dlp-root :deep(.dlp-menu) {
    width: 330px;
    max-width: min(330px, calc(100vw - 260px));
  }
  html:not(.bl-ios-standalone) .stats-page > .period-nav {
    grid-area: period;
    justify-self: center;
    width: 100%;
    min-width: 0;
    margin-top: 0;
    gap: 12px;
    padding: 0;
  }
  html:not(.bl-ios-standalone) .stats-page > .period-nav .period-label {
    flex: 0 0 auto;
  }
  html:not(.bl-ios-standalone) .stats-page > .range-tabs {
    grid-area: tabs;
    justify-self: end;
    align-self: center;
    width: max-content;
    margin-top: 0;
    gap: 4px;
    padding: 4px;
  }
  html:not(.bl-ios-standalone) .stats-page > .range-tabs .range-tab {
    flex: 0 0 36px;
    box-sizing: border-box;
    min-height: 36px;
    padding: 10px 0;
    line-height: 16px;
  }
  html:not(.bl-ios-standalone) .stats-page > .budget-entry {
    grid-area: budget;
    justify-self: start;
    margin-left: 24px;
  }
  html:not(.bl-ios-standalone) .stats-page > .scope-notice {
    grid-area: notice;
  }
  html:not(.bl-ios-standalone) .stats-page > .loading {
    grid-area: notice;
  }
  html:not(.bl-ios-standalone) .stats-cards {
    grid-area: cards;
    width: 100%;
    box-sizing: border-box;
    display: grid;
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: 16px;
    align-items: stretch;
    padding: 0 24px 40px;
  }
  html:not(.bl-ios-standalone) .stats-cards > .card {
    margin: 0;
  }
  html:not(.bl-ios-standalone) .stats-cards > .category-card {
    position: relative;
    z-index: 3;
    overflow: visible;
  }
  html:not(.bl-ios-standalone) .desktop-metrics-strip {
    grid-column: 1 / -1;
    display: flex;
    align-items: stretch;
    gap: 0;
    min-width: 0;
    padding: 16px 20px;
    border: 1px solid var(--border);
    border-radius: var(--radius-lg);
    background: var(--surface);
  }
  html:not(.bl-ios-standalone) .kind-tabs {
    display: inline-flex;
    align-items: center;
    gap: 2px;
    padding: 2px;
    border-radius: var(--radius-sm);
    background: var(--color-neutral-50);
  }
  html:not(.bl-ios-standalone) .kind-tab {
    min-height: 28px;
    padding: 4px 8px;
    border: 0;
    border-radius: calc(var(--radius-sm) - 2px);
    background: transparent;
    color: var(--text-tertiary);
    font: inherit;
    font-size: 12px;
    cursor: pointer;
  }
  html:not(.bl-ios-standalone) .kind-tab[aria-pressed="true"] {
    background: var(--surface);
    color: var(--color-primary-600);
    box-shadow: var(--shadow-sm);
  }
  html:not(.bl-ios-standalone) .kind-tab:focus-visible {
    outline: 2px solid var(--color-primary-500);
    outline-offset: 2px;
  }
  html:not(.bl-ios-standalone) .desktop-metrics-group {
    display: flex;
    flex-direction: column;
    justify-content: center;
    min-width: 0;
    padding: 0 24px;
  }
  html:not(.bl-ios-standalone) .daily-metrics {
    flex: 1;
    padding-left: 0;
  }
  html:not(.bl-ios-standalone) .asset-metrics {
    flex: 1.35;
    border-left: 1px solid var(--border);
  }
  html:not(.bl-ios-standalone) .desktop-metrics-title {
    margin-bottom: 12px;
    color: var(--text-secondary);
    font-size: 13px;
    font-weight: 600;
  }
  html:not(.bl-ios-standalone) .desktop-metrics-values {
    display: flex;
    align-items: flex-end;
    gap: clamp(20px, 4vw, 64px);
    min-width: 0;
  }
  html:not(.bl-ios-standalone) .desktop-metric {
    display: flex;
    flex-direction: column;
    gap: 5px;
    min-width: 0;
  }
  html:not(.bl-ios-standalone) .desktop-metric-label {
    color: var(--text-tertiary);
    font-size: 12px;
    white-space: nowrap;
  }
  html:not(.bl-ios-standalone) .desktop-metric-value {
    font-size: var(--pc-font-emphasis);
    font-weight: 600;
    line-height: 1.2;
    white-space: nowrap;
    font-variant-numeric: tabular-nums;
  }
  html:not(.bl-ios-standalone) .net-asset-metric .desktop-metric-value {
    font-size: var(--pc-font-metric);
  }
  html:not(.bl-ios-standalone) .stats-cards.stats-cards-month > .desktop-metrics-strip {
    grid-row: 3;
  }
  html:not(.bl-ios-standalone) .stats-cards.stats-cards-month.stats-cards-scope > .desktop-metrics-strip {
    grid-row: 4;
  }
  html:not(.bl-ios-standalone) .stats-cards > .budget-card {
    grid-column: 1 / -1;
  }
  html:not(.bl-ios-standalone) .stats-cards.stats-cards-month > .summary-card {
    grid-column: 1 / -1;
    grid-row: 1;
  }
  html:not(.bl-ios-standalone) .stats-cards.stats-cards-month > .trend-card,
  html:not(.bl-ios-standalone) .stats-cards.stats-cards-month > .category-card {
    grid-row: 2;
  }
  html:not(.bl-ios-standalone) .stats-cards.stats-cards-month > .trend-card {
    grid-column: 1;
  }
  html:not(.bl-ios-standalone) .stats-cards.stats-cards-month > .category-card {
    grid-column: 2;
  }
  html:not(.bl-ios-standalone) .stats-cards.stats-cards-month.stats-cards-scope > .scope-caption {
    grid-column: 1 / -1;
    grid-row: 1;
    margin: 0;
  }
  html:not(.bl-ios-standalone) .stats-cards.stats-cards-month.stats-cards-scope > .summary-card {
    grid-row: 2;
  }
  html:not(.bl-ios-standalone) .stats-cards.stats-cards-month.stats-cards-scope > .trend-card,
  html:not(.bl-ios-standalone) .stats-cards.stats-cards-month.stats-cards-scope > .category-card {
    grid-row: 3;
  }
  html:not(.bl-ios-standalone) .stats-cards.stats-cards-month > .trend-card,
  html:not(.bl-ios-standalone) .stats-cards.stats-cards-month > .category-card {
    display: flex;
    flex-direction: column;
    min-height: 0;
  }
  html:not(.bl-ios-standalone) .stats-cards.stats-cards-month > .trend-card :deep(.month-trend),
  html:not(.bl-ios-standalone) .stats-cards.stats-cards-month > .category-card :deep(.category-donut-desktop) {
    flex: 1;
    min-height: 0;
  }
  html:not(.bl-ios-standalone) .stats-cards.stats-cards-month > .category-card :deep(.category-donut-desktop) {
    display: block;
  }
  html:not(.bl-ios-standalone) .stats-cards.stats-cards-month .summary-label {
    font-size: var(--pc-font-secondary);
  }
  html:not(.bl-ios-standalone) .stats-cards.stats-cards-month .summary-value {
    font-size: var(--pc-font-metric);
    line-height: 1.2;
  }
  html:not(.bl-ios-standalone) .stats-cards.stats-cards-month .card-title {
    font-size: var(--pc-font-card-title);
  }
  html:not(.bl-ios-standalone) .card-sub {
    font-size: var(--pc-font-caption);
  }
  html:not(.bl-ios-standalone) .top-expense-row {
    gap: 10px;
    padding: 10px 4px;
    cursor: pointer;
  }
  html:not(.bl-ios-standalone) .top-expense-row:hover {
    background: var(--color-primary-50);
  }
  html:not(.bl-ios-standalone) .top-expense-rank {
    width: 24px;
    font-size: 12px;
  }
  html:not(.bl-ios-standalone) .top-expense-name {
    font-size: var(--pc-font-secondary);
  }
  html:not(.bl-ios-standalone) .top-expense-meta {
    font-size: var(--pc-font-caption);
  }
  html:not(.bl-ios-standalone) .top-expense-amount {
    font-size: var(--pc-font-emphasis);
  }
  html:not(.bl-ios-standalone) .scope-caption {
    padding: 8px 14px;
    font-size: 13px;
  }
  @media (min-width: 1440px) {
    html.bl-desktop-mode:not(.bl-ios-standalone) .stats-cards.stats-cards-month {
      /* 分类卡加宽：1.53fr:1fr → 1.2fr:1fr，让环图/图例有更多横向空间 */
      grid-template-columns: minmax(0, 1.2fr) minmax(440px, 1fr);
    }
  }
  /* 月视图：洞察区固定为 metrics 之后的独立区块，避免与 AI/标签卡随机混排。
     对比卡与星期/累计/Top 卡在区块内单独配比（对比卡主槽更宽），分类环比独占整行；
     外层 trend/category 的列配比不受影响。 */
  @media (min-width: 1240px) {
    html:not(.bl-ios-standalone) .stats-cards .stats-insights {
      grid-column: 1 / -1;
      display: grid;
      grid-template-columns: minmax(0, 1.3fr) minmax(0, 1fr);
      gap: 16px;
      align-items: stretch;
    }
    html:not(.bl-ios-standalone) .stats-cards.stats-cards-month .stats-insights {
      grid-row: 4;
    }
    html:not(.bl-ios-standalone) .stats-cards.stats-cards-month.stats-cards-scope .stats-insights {
      grid-row: 5;
    }
    html:not(.bl-ios-standalone) .stats-insights > .card {
      margin: 0;
      min-width: 0;
    }
    html:not(.bl-ios-standalone) .stats-insights > .category-compare-card {
      grid-column: 1 / -1;
    }
    @media (min-width: 1440px) {
      html:not(.bl-ios-standalone) .stats-cards .stats-insights {
        /* 近 12 月对比需要 12 组柱位，进一步向对比卡倾斜（参照分类卡 1.2:1 的成对思路） */
        grid-template-columns: minmax(0, 1.4fr) minmax(0, 1fr);
      }
    }
  }
  @media (min-width: 1800px) {
    html:not(.bl-ios-standalone) .stats-page > .stats-cards {
      max-width: 1600px;
      justify-self: center;
      margin-left: auto;
      margin-right: auto;
    }
    html:not(.bl-ios-standalone) .stats-page > .range-tabs {
      margin-right: 88px;
    }
  }
  @media (max-width: 1239px) {
    html:not(.bl-ios-standalone) .stats-cards.stats-cards-month {
      grid-template-columns: minmax(0, 1fr);
    }
    html:not(.bl-ios-standalone) .stats-cards.stats-cards-month:not(.stats-cards-scope) > .summary-card {
      grid-row: 1;
    }
    html:not(.bl-ios-standalone) .stats-cards.stats-cards-month:not(.stats-cards-scope) > .trend-card {
      grid-column: 1;
      grid-row: 2;
    }
    html:not(.bl-ios-standalone) .stats-cards.stats-cards-month:not(.stats-cards-scope) > .category-card {
      grid-column: 1;
      grid-row: 3;
    }
    html:not(.bl-ios-standalone) .stats-cards.stats-cards-month:not(.stats-cards-scope) > .desktop-metrics-strip {
      grid-row: 4;
    }
    html:not(.bl-ios-standalone) .stats-cards.stats-cards-month.stats-cards-scope > .scope-caption {
      grid-column: 1 / -1;
      grid-row: 1;
    }
    html:not(.bl-ios-standalone) .stats-cards.stats-cards-month.stats-cards-scope > .summary-card {
      grid-row: 2;
    }
    html:not(.bl-ios-standalone) .stats-cards.stats-cards-month.stats-cards-scope > .trend-card,
    html:not(.bl-ios-standalone) .stats-cards.stats-cards-month.stats-cards-scope > .category-card {
      grid-column: 1;
    }
    html:not(.bl-ios-standalone) .stats-cards.stats-cards-month.stats-cards-scope > .trend-card {
      grid-row: 3;
    }
    html:not(.bl-ios-standalone) .stats-cards.stats-cards-month.stats-cards-scope > .category-card {
      grid-row: 4;
    }
    html:not(.bl-ios-standalone) .stats-cards.stats-cards-month.stats-cards-scope > .desktop-metrics-strip {
      grid-row: 5;
    }
    html:not(.bl-ios-standalone) .desktop-metrics-strip {
      flex-wrap:wrap;
      gap:14px 0;
    }
    html:not(.bl-ios-standalone) .desktop-metrics-group {
      padding-left:0;
      padding-right:12px;
    }
    html:not(.bl-ios-standalone) .asset-metrics {
      padding-left:16px;
    }
    html:not(.bl-ios-standalone) .desktop-metrics-values {
      gap:clamp(16px,5vw,48px);
    }
    html:not(.bl-ios-standalone) .desktop-metric-value {
      font-size: var(--pc-font-card-title);
    }
    html:not(.bl-ios-standalone) .kind-tab {
      padding:4px 6px;
      font-size: var(--pc-font-caption);
    }
  }
}
/* #endif */
</style>
