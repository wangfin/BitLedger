<template>
  <view class="tm-page">
    <!-- 宽屏普通浏览器复用固定左栏；Token Monitor 归「我的」，切换只跳原有 tab -->
    <desktop-tab-nav active="mine" />
    <!-- 首次加载 -->
    <view v-if="loading" class="tm-state-card" role="status" aria-live="polite">
      <text class="tm-state-title">加载中…</text>
    </view>

    <!-- 无权限 -->
    <view v-else-if="state === 'forbidden'" class="tm-state-card">
      <text class="tm-state-title">无访问权限</text>
      <text class="tm-state-text">当前账号无权查看 Token Monitor，请联系管理员将用户名加入白名单。</text>
    </view>

    <!-- 首次失败整页错误 -->
    <view v-else-if="state === 'error' && !snapshot" class="tm-state-card">
      <text class="tm-state-title">加载失败</text>
      <text class="tm-state-text">{{ errorMsg }}</text>
      <view class="tm-retry-btn" hover-class="tm-hover" role="button" @tap="manualRefresh">
        <text>重新加载</text>
      </view>
    </view>

    <block v-else>
      <!-- 顶部更新时间 + stale/warning + 刷新 -->
      <view class="tm-update-bar">
        <view class="tm-update-left">
          <text class="tm-update-text">{{ updatedAtText }}</text>
          <text v-if="snapshot && staleSnap" class="tm-stale-chip">数据可能过期</text>
          <text v-if="hasRefreshWarning" class="tm-stale-chip">刷新失败，当前为上次数据</text>
        </view>
        <view class="tm-refresh-btn" hover-class="tm-hover" role="button" @tap="manualRefresh">
          <text>{{ refreshing ? '刷新中…' : '刷新' }}</text>
        </view>
      </view>

      <!-- 空态 -->
      <view v-if="isEmpty" class="tm-state-card">
        <text class="tm-state-title">暂无数据</text>
        <text class="tm-state-text">上游尚未上报任何用量，请稍后刷新。</text>
      </view>

      <block v-else>
        <!-- ============ 一、总览 ============ -->
        <view class="tm-section">
          <view class="tm-card">
            <view class="tm-card-title">总览</view>
            <view class="tm-row">
              <view class="tm-cell">
                <text class="tm-cell-label">今日</text>
                <text class="tm-cell-value">{{ formatTokens(periodTotal('today')) }}</text>
                <text class="tm-cell-sub">{{ formatUsd(periodCost('today')) }}</text>
              </view>
              <view class="tm-cell">
                <text class="tm-cell-label">本月</text>
                <text class="tm-cell-value">{{ formatTokens(periodTotal('month')) }}</text>
                <text class="tm-cell-sub">{{ formatUsd(periodCost('month')) }}</text>
              </view>
              <view class="tm-cell">
                <text class="tm-cell-label">累计</text>
                <text class="tm-cell-value">{{ formatTokens(periodTotal('allTime')) }}</text>
                <text class="tm-cell-sub">{{ formatUsd(periodCost('allTime')) }}</text>
              </view>
            </view>
          </view>

          <!-- 趋势：纯 CSS 柱状图 -->
          <view v-if="hasDaily || hasMonthly" class="tm-card">
            <view class="tm-card-title">用量趋势</view>
            <view v-if="hasDaily" class="tm-bar-chart tm-chart-daily">
              <view class="tm-chart-label-row">
                <text class="tm-chart-label">近 30 天</text>
                <text v-if="dailyPeakTokens" class="tm-chart-legend">峰值 {{ formatCompact(dailyPeakTokens) }}</text>
              </view>
              <view class="tm-chart">
                <view v-for="(d, idx) in daily" :key="d.key" class="tm-chart-col">
                  <view class="tm-chart-bar-wrap">
                    <view class="tm-chart-bar" :style="{ height: barPercent(d.tokens, dailyPeakTokens) }" role="img" :aria-label="chartBarAria(d)"></view>
                  </view>
                  <text class="tm-chart-day" :class="dailyLabelClass(idx)">{{ dayLabel(d.key) }}</text>
                </view>
              </view>
            </view>
            <view v-if="hasMonthly" class="tm-bar-chart tm-bar-chart-monthly">
              <view class="tm-chart-label-row">
                <text class="tm-chart-label">近 12 个月</text>
                <text v-if="monthlyPeakTokens" class="tm-chart-legend">峰值 {{ formatCompact(monthlyPeakTokens) }}</text>
              </view>
              <view class="tm-chart">
                <view v-for="m in monthly" :key="m.key" class="tm-chart-col">
                  <view class="tm-chart-bar-wrap">
                    <view class="tm-chart-bar" :style="{ height: barPercent(m.tokens, monthlyPeakTokens) }" role="img" :aria-label="chartBarAria(m)"></view>
                  </view>
                  <text class="tm-chart-day">{{ monthLabel(m.key) }}</text>
                </view>
              </view>
            </view>
          </view>
        </view>

        <!-- ============ 二、额度 ============ -->
        <view v-if="hasProviders" class="tm-section">
          <view class="tm-section-title">额度</view>
          <view v-for="(p, idx) in providers" :key="providerKey(p, idx)" class="tm-card">
            <view class="tm-provider-status">
              <view class="tm-provider-head">
                <text class="tm-provider-name">{{ providerTitle(p) }}</text>
                <text class="tm-provider-plan">{{ providerPlanText(p) }}</text>
              </view>
              <view class="tm-status-chip" :class="statusClass(p.status)">{{ statusLabel(p.status) }}</view>
            </view>
            <text v-if="p.stale" class="tm-stale-chip tm-stale-line">额度数据可能过期</text>
            <block v-if="p.windows && p.windows.length > 0">
              <view v-for="(w, wi) in p.windows" :key="wi" class="tm-window">
                <view class="tm-window-head">
                  <text class="tm-window-label">{{ windowTitle(w) }}</text>
                  <text class="tm-window-pct">{{ windowMainText(w) }}</text>
                </view>
                <view class="tm-bar-track">
                  <view
                    v-if="windowBarPercent(w) !== null"
                    class="tm-bar-fill"
                    :class="barClass(windowBarPercent(w))"
                    :style="{ width: windowBarPercent(w) + '%' }"
                  ></view>
                </view>
                <view class="tm-window-foot">
                  <text class="tm-window-abs">{{ windowAbsText(w) }}</text>
                  <text class="tm-window-reset">{{ resetsAtText(w.resetsAt) }}</text>
                </view>
              </view>
            </block>
            <text v-else class="tm-empty-tip">未上报额度窗口</text>
          </view>
        </view>

        <!-- ============ 三、用量 ============ -->
        <view v-if="hasUsage" class="tm-section">
          <view class="tm-section-title">用量</view>
          <view class="tm-card">
            <view class="tm-segmented">
              <view
                v-for="seg in usageSegments"
                :key="seg.value"
                class="tm-seg-item bl-press-fade"
                :class="{ 'tm-seg-active': usagePeriod === seg.value }"
                role="button"
                @tap="setUsagePeriod(seg.value)" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80"
              >{{ seg.label }}</view>
            </view>
            <view class="tm-segmented tm-seg-sub">
              <view
                v-for="sub in usageSubSegments"
                :key="sub.value"
                class="tm-seg-item bl-press-fade"
                :class="{ 'tm-seg-active': usageKind === sub.value }"
                role="button"
                @tap="setUsageKind(sub.value)" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80"
              >{{ sub.label }}</view>
            </view>

            <block v-if="usageKind === 'tools'">
              <view v-if="usageTools.length > 0" class="tm-usage-list">
                <view v-for="(t, i) in usageTools" :key="'t' + i" class="tm-usage-row">
                  <view class="tm-usage-head">
                    <text class="tm-usage-name">{{ t.clientName || t.clientId || '—' }}</text>
                    <text class="tm-usage-val">{{ formatTokens(t.tokens) }}<text v-if="t.costUsd != null" class="tm-usage-cost"> · {{ formatUsd(t.costUsd) }}</text></text>
                  </view>
                  <view class="tm-bar-track">
                    <view class="tm-bar-fill tm-bar-primary" :style="{ width: relPercent(t.tokens, usagePeak) + '%' }"></view>
                  </view>
                </view>
              </view>
              <text v-else class="tm-empty-tip">该周期暂无工具用量</text>
            </block>
            <block v-else>
              <view v-if="usageModels.length > 0" class="tm-usage-list">
                <view v-for="(m, i) in usageModels" :key="'m' + i" class="tm-usage-row">
                  <view class="tm-usage-head">
                    <view class="tm-usage-model-head">
                      <text class="tm-usage-name">{{ m.modelName || '—' }}</text>
                      <text class="tm-usage-tool">{{ m.clientName || m.clientId || '' }}</text>
                    </view>
                    <text class="tm-usage-val">{{ formatTokens(m.tokens) }}<text v-if="m.costUsd != null" class="tm-usage-cost"> · {{ formatUsd(m.costUsd) }}</text></text>
                  </view>
                  <view class="tm-bar-track">
                    <view class="tm-bar-fill tm-bar-primary" :style="{ width: relPercent(m.tokens, usagePeak) + '%' }"></view>
                  </view>
                </view>
              </view>
              <text v-else class="tm-empty-tip">该周期暂无模型用量</text>
            </block>
          </view>
        </view>

        <!-- ============ 四、设备 ============ -->
        <view v-if="hasDevices" class="tm-section">
          <view class="tm-section-title">设备</view>
          <view v-for="(d, i) in devices" :key="deviceKey(d, i)" class="tm-card">
            <view class="tm-device-head">
              <view class="tm-device-head-left">
                <text class="tm-device-name">{{ deviceName(d) }}</text>
                <text v-if="d.platform" class="tm-device-platform">{{ d.platform }}</text>
              </view>
              <text v-if="d.stale" class="tm-stale-chip">过期</text>
            </view>
            <view v-if="d.osName || d.osVersion" class="tm-device-os">
              <text>{{ [d.osName, d.osVersion].filter(Boolean).join(' ') }}</text>
            </view>
            <view class="tm-device-row">
              <text class="tm-device-row-label">今日</text>
              <text class="tm-device-row-val">{{ formatTokens(deviceTotal(d, 'today')) }}</text>
            </view>
            <view class="tm-device-row">
              <text class="tm-device-row-label">本月</text>
              <text class="tm-device-row-val">{{ formatTokens(deviceTotal(d, 'month')) }}</text>
            </view>
            <view class="tm-device-row">
              <text class="tm-device-row-label">累计</text>
              <text class="tm-device-row-val">{{ formatTokens(deviceTotal(d, 'allTime')) }}</text>
            </view>
            <text v-if="d.updatedAt" class="tm-device-updated">{{ formatDateTime(d.updatedAt) }} 更新</text>
          </view>
        </view>
      </block>
    </block>
  </view>
</template>

<script>
import { getTokenMonitorSnapshot } from '@/api/tokenMonitor'
import DesktopTabNav from '@/components/DesktopTabNav.vue'

const POLL_INTERVAL = 30000

export default {
  name: 'TokenMonitorIndex',
  components: { DesktopTabNav },
  data() {
    return {
      loading: true,
      refreshing: false,
      state: 'loading', // loading | forbidden | error | ok
      errorMsg: '',
      snapshot: null,
      pollTimer: null,
      polling: false,
      refreshFailed: false,
      // 页面快照只存内存，不 storage
      usagePeriod: 'today', // today | month | allTime
      usageKind: 'tools', // tools | models
    }
  },
  computed: {
    isEmpty() {
      if (!this.snapshot) return true
      return !this.snapshot.periods
        && !(this.snapshot.limits && this.snapshot.limits.providers && this.snapshot.limits.providers.length)
        && !(this.snapshot.devices && this.snapshot.devices.length)
        && !(this.snapshot.history && this.snapshot.history.daily && this.snapshot.history.daily.length)
        && !(this.snapshot.history && this.snapshot.history.monthly && this.snapshot.history.monthly.length)
    },
    updatedAtText() {
      if (!this.snapshot || !this.snapshot.updatedAt) return '更新时间：—'
      return `更新时间：${this.formatDateTime(this.snapshot.updatedAt)}`
    },
    // 任一 provider 或设备 stale
    staleSnap() {
      if (!this.snapshot) return false
      if (this.snapshot.limits && this.snapshot.limits.providers && this.snapshot.limits.providers.some((p) => p && p.stale)) return true
      if (this.snapshot.devices && this.snapshot.devices.some((d) => d && d.stale)) return true
      return false
    },
    hasRefreshWarning() {
      // 已有成功 snapshot 后刷新失败 → 顶部 warning，不把 state 变 error
      return this.refreshFailed && !!this.snapshot
    },
    providers() {
      return (this.snapshot && this.snapshot.limits && this.snapshot.limits.providers) || []
    },
    hasProviders() {
      return this.providers.length > 0
    },
    devices() {
      return (this.snapshot && this.snapshot.devices) || []
    },
    hasDevices() {
      return this.devices.length > 0
    },
    history() {
      return (this.snapshot && this.snapshot.history) || null
    },
    daily() {
      return (this.history && this.history.daily) || []
    },
    monthly() {
      return (this.history && this.history.monthly) || []
    },
    hasDaily() {
      return this.daily.length > 0
    },
    hasMonthly() {
      return this.monthly.length > 0
    },
    dailyPeakTokens() {
      return this.daily.reduce((mx, d) => Math.max(mx, safeNum(d.tokens, 0)), 0)
    },
    monthlyPeakTokens() {
      return this.monthly.reduce((mx, m) => Math.max(mx, safeNum(m.tokens, 0)), 0)
    },
    hasUsage() {
      if (!this.snapshot || !this.snapshot.periods) return false
      const p = this.snapshot.periods[this.usagePeriod]
      return !!(p && ((p.tools && p.tools.length) || (p.models && p.models.length)))
    },
    usagePeriodData() {
      return (this.snapshot && this.snapshot.periods && this.snapshot.periods[this.usagePeriod]) || null
    },
    usageTools() {
      return (this.usagePeriodData && this.usagePeriodData.tools) || []
    },
    usageModels() {
      return (this.usagePeriodData && this.usagePeriodData.models) || []
    },
    usagePeak() {
      const list = this.usageKind === 'tools' ? this.usageTools : this.usageModels
      return list.reduce((mx, x) => Math.max(mx, safeNum(x.tokens, 0)), 0)
    },
    usageSegments() {
      return [
        { value: 'today', label: '今日' },
        { value: 'month', label: '本月' },
        { value: 'allTime', label: '累计' },
      ]
    },
    usageSubSegments() {
      return [
        { value: 'tools', label: '工具' },
        { value: 'models', label: '模型' },
      ]
    },
  },
  onLoad() {
    this.loadFirstTime()
  },
  onShow() {
    // visible 轮询：从其他页面返回时若已成功加载且轮询被 onHide 清掉，则重启
    if (this.state === 'ok' && !this.pollTimer) {
      this.startPolling()
    }
  },
  onHide() {
    this.clearTimer()
  },
  onUnload() {
    this.clearTimer()
  },
  methods: {
    // 首次加载（或从错误态重试）：全量加载并启动轮询
    async loadFirstTime() {
      this.clearTimer()
      this.loading = true
      this.state = 'loading'
      await this.doFetch(true)
      if (this.state === 'ok') {
        this.startPolling()
      }
    },
    // 手动刷新：有反馈；与轮询共享 inFlight 防重叠
    async manualRefresh() {
      if (this.refreshing || this.loading || this.polling) return
      this.refreshing = true
      await this.doFetch(false)
      this.refreshing = false
      // 错误态/首次失败后手动刷新成功：恢复 30s 轮询，且不重复创建 timer
      if (this.state === 'ok' && !this.pollTimer) {
        this.startPolling()
      }
    },
    // 统一拉取快照
    // first=true 首次加载（失败整页 error）；false 为已有数据后的刷新（失败保留数据 + warning）
    async doFetch(first) {
      try {
        const data = await getTokenMonitorSnapshot()
        this.snapshot = data || null
        this.state = 'ok'
        this.errorMsg = ''
        this.refreshFailed = false
      } catch (e) {
        if (e && e.code === 403) {
          this.state = 'forbidden'
          this.errorMsg = '无访问权限'
        } else if (first) {
          this.state = 'error'
          this.errorMsg = (e && e.msg) || '数据加载失败'
        } else {
          // 已有成功快照：保留数据，仅标记刷新失败，下一轮继续轮询
          this.refreshFailed = true
        }
      } finally {
        this.loading = false
      }
    },
    // 30 秒轮询：避免重叠请求，仅当页面可见且已成功加载时继续
    startPolling() {
      this.clearTimer()
      this.pollTimer = setInterval(() => {
        if (this.polling || this.state !== 'ok' || this.refreshing) return
        this.polling = true
        this.doFetch(false).finally(() => {
          this.polling = false
        })
      }, POLL_INTERVAL)
    },
    clearTimer() {
      if (this.pollTimer) {
        clearInterval(this.pollTimer)
        this.pollTimer = null
      }
    },
    setUsagePeriod(v) {
      this.usagePeriod = v
    },
    setUsageKind(v) {
      this.usageKind = v
    },
    /* ---------- 展示辅助 ---------- */
    period(name) {
      return (this.snapshot && this.snapshot.periods && this.snapshot.periods[name]) || null
    },
    periodTotal(name) {
      const p = this.period(name)
      return (p && p.totalTokens) ?? null
    },
    periodCost(name) {
      const p = this.period(name)
      return (p && p.costUsd) ?? null
    },
    providerKey(p, idx) {
      return `${p.provider || ''}-${idx}-${p.accountNo != null ? p.accountNo : ''}`
    },
    providerTitle(p) {
      if (!p) return '—'
      const base = p.providerName || p.provider || ''
      // 多账户显示 Provider · 账户N
      if (p.accountNo != null) {
        return `${base} · 账户${p.accountNo}`
      }
      return base
    },
    providerPlanText(p) {
      return (p && p.planLabel) || ''
    },
    deviceKey(d, i) {
      return `${d.deviceId || d.hostname || 'd'}-${i}`
    },
    deviceName(d) {
      return (d && (d.hostname || d.deviceId)) || '未知设备'
    },
    deviceTotal(d, name) {
      return (d && d[name] && d[name].totalTokens) ?? null
    },
    /* ---------- 额度窗口 ---------- */
    windowTitle(w) {
      if (!w) return ''
      // credits（余额）优先于 billing 窗口期：DeepSeek 余额窗 kind='billing'、metric='credits'，不应标为“近 1 月”
      if (w.metric === 'credits') return '账户余额'
      const kind = w.kind || ''
      if (kind === 'session') return '当前会话'
      if (kind === 'daily') return '今日'
      if (kind === 'weekly') return '近 1 周'
      if (kind === 'billing') return '近 1 月'
      return w.label || kind || ''
    },
    // 主展示文本：有百分比显示百分比；metric=credits 无 denominator 时显示绝对余额，不虚构进度
    windowMainText(w) {
      if (!w) return ''
      if (w.usedPercent != null || w.remainingPercent != null) {
        const base = w.usedPercent != null ? w.usedPercent : (w.remainingPercent != null ? (100 - w.remainingPercent) : null)
        if (base != null) {
          const num = Number(base)
          if (Number.isFinite(num)) return `已用 ${num.toFixed(1)}%`
        }
      }
      // credits 无 denominator：绝对余额
      if (w.metric === 'credits' && w.remaining != null && w.limit == null) {
        return formatAbsolute(w.remaining)
      }
      if (w.used != null && w.limit != null) {
        return `${formatAbsolute(w.used)} / ${formatAbsolute(w.limit)}`
      }
      return ''
    },
    // 进度条百分比：percent 有值用它；credits 无 denominator 且 used/limit 齐才推算；否则 null（不虚构进度）
    windowBarPercent(w) {
      if (!w) return null
      if (w.usedPercent != null) return clampPercent(w.usedPercent)
      if (w.remainingPercent != null) return clampPercent(100 - w.remainingPercent)
      if (w.metric === 'credits') {
        const used = safeNum(w.used, null)
        const limit = safeNum(w.limit, null)
        if (used !== null && limit !== null && limit > 0) {
          return clampPercent((used / limit) * 100)
        }
        return null
      }
      return null
    },
    windowAbsText(w) {
      if (!w) return ''
      const parts = []
      if (w.used != null) parts.push(`已用 ${formatAbsolute(w.used)}`)
      if (w.remaining != null) parts.push(`剩余 ${formatAbsolute(w.remaining)}`)
      if (w.limit != null) parts.push(`上限 ${formatAbsolute(w.limit)}`)
      const currency = w.currency || ''
      return parts.length ? parts.join(' · ') + (currency ? ` ${currency}` : '') : ''
    },
    resetsAtText(iso) {
      if (!iso) return ''
      const ts = Date.parse(iso)
      if (!Number.isFinite(ts)) return ''
      const diff = ts - Date.now()
      if (diff <= 0) return '即将重置'
      const totalMinutes = Math.ceil(diff / 60000)
      if (totalMinutes < 60) return `${totalMinutes} 分钟后重置`
      if (totalMinutes < 24 * 60) {
        const hours = Math.floor(totalMinutes / 60)
        const minutes = totalMinutes % 60
        return `${hours} 小时${minutes > 0 ? ` ${minutes} 分` : ''}后重置`
      }
      const d = new Date(ts)
      return `于 ${d.getMonth() + 1} 月 ${d.getDate()} 日重置`
    },
    /* ---------- 趋势图 ---------- */
    barPercent(value, peak) {
      const num = safeNum(value, 0)
      const max = safeNum(peak, 0)
      if (max <= 0) return '0%'
      const pct = (num / max) * 100
      return `${Math.max(pct, 2)}%`
    },
    dayLabel(key) {
      if (!key) return ''
      return String(key).slice(5).replace('-', '/')
    },
    monthLabel(key) {
      if (!key) return ''
      return String(key).slice(2)
    },
    // 每根柱的可访问语义（日期 + 数值）：标签视觉隐藏时仍可被读屏读出
    chartBarAria(point) {
      if (!point) return ''
      const date = point.key || ''
      const val = formatAbsolute(point.tokens)
      return date ? `${date} 用量 ${val}` : `用量 ${val}`
    },
    // 30 天标签密度：375px 下点数较多（>12）时仅首/尾 + 每 5 点显示，
    // 其余视觉隐藏（布局不位移）；点数少时全部保留可读
    dailyLabelClass(idx) {
      if (!this.daily.length || this.daily.length <= 12) return ''
      const showEvery5 = idx % 5 === 0
      const isLast = idx === this.daily.length - 1
      return showEvery5 || isLast ? '' : 'tm-chart-day-minor'
    },
    /* ---------- 用量 ---------- */
    relPercent(value, peak) {
      const num = safeNum(value, 0)
      const max = safeNum(peak, 0)
      if (max <= 0) return 0
      return Math.max((num / max) * 100, 4)
    },
    /* ---------- 格式化 ---------- */
    formatTokens(value) {
      if (value === null || value === undefined || value === '') return '—'
      const num = Number(value)
      if (!Number.isFinite(num)) return '—'
      return Math.round(num).toLocaleString('en-US')
    },
    formatCompact(value) {
      const num = safeNum(value, 0)
      if (num >= 1e6) return `${(num / 1e6).toFixed(1)}M`
      if (num >= 1e3) return `${(num / 1e3).toFixed(1)}k`
      return String(Math.round(num))
    },
    formatUsd(value) {
      if (value === null || value === undefined || value === '') return ''
      const num = Number(value)
      if (!Number.isFinite(num)) return ''
      return `$${num.toLocaleString('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 2 })}`
    },
    formatDateTime(iso) {
      if (!iso) return '—'
      const ts = Date.parse(iso)
      if (!Number.isFinite(ts)) return '—'
      const d = new Date(ts)
      const pad = (n) => (n < 10 ? '0' + n : '' + n)
      return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`
    },
    statusClass(status) {
      if (status === 'ok') return 'tm-status-ok'
      if (status === 'notConfigured') return 'tm-status-neutral'
      if (status === 'unauthorized') return 'tm-status-warn'
      if (status === 'rateLimited' || status === 'sourceRateLimited') return 'tm-status-warn'
      if (status === 'unavailable' || status === 'error') return 'tm-status-danger'
      return 'tm-status-neutral'
    },
    statusLabel(status) {
      const map = {
        ok: '正常',
        notConfigured: '未配置',
        unauthorized: '未授权',
        rateLimited: '已达速率限制',
        sourceRateLimited: '已达速率限制',
        unavailable: '不可用',
        error: '错误',
        disabled: '已停用',
      }
      return map[status] || (status || '未知')
    },
    barClass(value) {
      if (value === null || value === undefined) return 'tm-bar-muted'
      const num = Number(value)
      if (!Number.isFinite(num)) return 'tm-bar-muted'
      if (num >= 90) return 'tm-bar-danger'
      if (num >= 60) return 'tm-bar-warn'
      return 'tm-bar-ok'
    },
    clampPercent(v) {
      const num = Number(v)
      if (!Number.isFinite(num)) return null
      return Math.min(Math.max(num, 0), 100)
    },
    safeNum(v, fallback) {
      if (v === null || v === undefined || v === '') return fallback
      const num = Number(v)
      return Number.isFinite(num) ? num : fallback
    },
  },
}

function formatAbsolute(v) {
  if (v === null || v === undefined || v === '') return '—'
  const num = Number(v)
  if (!Number.isFinite(num)) return '—'
  return num.toLocaleString('en-US', { maximumFractionDigits: 4 })
}
</script>

<style scoped>
.tm-page {
  min-height: 100vh;
  padding: 24rpx 24rpx calc(24rpx + env(safe-area-inset-bottom));
  background: var(--bg);
  box-sizing: border-box;
}
.tm-section {
  margin-bottom: 24rpx;
}
.tm-section-title {
  font-size: 30rpx;
  font-weight: 600;
  color: var(--text-primary);
  margin: 8rpx 8rpx 16rpx;
}
.tm-card {
  background: var(--surface);
  border-radius: var(--radius-lg);
  padding: 30rpx;
  margin-bottom: 24rpx;
  box-shadow: var(--shadow-sm);
}
.tm-card-title {
  font-size: 30rpx;
  font-weight: 600;
  color: var(--text-primary);
  margin-bottom: 20rpx;
}
.tm-row {
  display: flex;
}
.tm-cell {
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8rpx;
  min-width: 0;
}
.tm-cell-label {
  font-size: 24rpx;
  color: var(--text-tertiary);
}
.tm-cell-value {
  font-size: 32rpx;
  font-weight: 700;
  color: var(--text-primary);
  font-variant-numeric: tabular-nums;
}
.tm-cell-sub {
  font-size: 22rpx;
  color: var(--text-tertiary);
}
.tm-update-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 8rpx 8rpx 20rpx;
  flex-wrap: wrap;
  gap: 8rpx;
}
.tm-update-left {
  display: flex;
  align-items: center;
  gap: 12rpx;
  flex-wrap: wrap;
  min-width: 0;
}
.tm-update-text {
  font-size: 24rpx;
  color: var(--text-tertiary);
}
.tm-refresh-btn {
  min-width: 96rpx;
  min-height: 64rpx;
  padding: 8rpx 24rpx;
  border-radius: var(--radius-full);
  background: var(--color-primary-100);
  color: var(--color-primary-600);
  font-size: 24rpx;
  display: flex;
  align-items: center;
  justify-content: center;
}
.tm-state-card {
  background: var(--surface);
  border-radius: var(--radius-lg);
  padding: 60rpx 40rpx;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 16rpx;
}
.tm-state-title {
  font-size: 32rpx;
  font-weight: 600;
  color: var(--text-primary);
}
.tm-state-text {
  font-size: 26rpx;
  color: var(--text-tertiary);
  text-align: center;
  line-height: 1.6;
}
.tm-retry-btn {
  margin-top: 20rpx;
  padding: 14rpx 48rpx;
  border-radius: var(--radius-full);
  background: var(--color-primary-500);
  color: var(--text-inverse);
  font-size: 28rpx;
}
.tm-hover {
  opacity: 0.85;
}
.tm-stale-chip {
  font-size: 20rpx;
  padding: 4rpx 12rpx;
  border-radius: var(--radius-full);
  background: var(--color-warning-100);
  color: var(--color-warning-700);
}
.tm-stale-line {
  display: inline-block;
  margin-bottom: 12rpx;
}
.tm-provider-status {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12rpx;
  margin-bottom: 12rpx;
}
.tm-provider-head {
  display: flex;
  flex-direction: column;
  gap: 4rpx;
  min-width: 0;
}
.tm-provider-name {
  font-size: 28rpx;
  font-weight: 600;
  color: var(--text-primary);
}
.tm-provider-plan {
  font-size: 22rpx;
  color: var(--text-secondary);
}
.tm-status-chip {
  font-size: 20rpx;
  padding: 6rpx 14rpx;
  border-radius: var(--radius-full);
  font-weight: 600;
  flex-shrink: 0;
}
.tm-status-ok {
  background: var(--color-success-100);
  color: var(--color-success-600);
}
.tm-status-warn {
  background: var(--color-warning-100);
  color: var(--color-warning-700);
}
.tm-status-danger {
  background: var(--color-danger-100);
  color: var(--color-danger-600);
}
.tm-status-neutral {
  background: var(--color-neutral-200);
  color: var(--text-secondary);
}
.tm-window {
  margin-bottom: 20rpx;
}
.tm-window:last-child {
  margin-bottom: 0;
}
.tm-window-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12rpx;
  margin-bottom: 8rpx;
}
.tm-window-label {
  font-size: 26rpx;
  font-weight: 600;
  color: var(--text-primary);
}
.tm-window-pct {
  font-size: 24rpx;
  color: var(--text-secondary);
  font-variant-numeric: tabular-nums;
}
.tm-bar-track {
  height: 14rpx;
  border-radius: var(--radius-full);
  background: var(--color-neutral-200);
  overflow: hidden;
}
.tm-bar-fill {
  height: 100%;
  border-radius: var(--radius-full);
}
.tm-bar-ok {
  background: var(--color-success-500);
}
.tm-bar-warn {
  background: var(--color-warning-500);
}
.tm-bar-danger {
  background: var(--color-danger-500);
}
.tm-bar-muted {
  background: var(--color-neutral-400);
}
.tm-bar-primary {
  background: var(--color-primary-500);
}
.tm-window-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12rpx;
  margin-top: 8rpx;
}
.tm-window-abs {
  font-size: 22rpx;
  color: var(--text-tertiary);
}
.tm-window-reset {
  font-size: 22rpx;
  color: var(--text-tertiary);
}
.tm-empty-tip {
  font-size: 26rpx;
  color: var(--text-tertiary);
}
/* 趋势柱状图（纯 CSS） */
.tm-bar-chart {
  margin-bottom: 24rpx;
}
.tm-bar-chart-monthly {
  margin-bottom: 0;
}
.tm-chart-label-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 12rpx;
}
.tm-chart-label {
  font-size: 24rpx;
  color: var(--text-secondary);
}
.tm-chart-legend {
  font-size: 22rpx;
  color: var(--text-tertiary);
}
.tm-chart {
  display: flex;
  align-items: flex-end;
  gap: 6rpx;
  height: 180rpx;
}
.tm-chart-col {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  align-items: center;
  height: 100%;
}
.tm-chart-bar-wrap {
  flex: 1;
  width: 100%;
  display: flex;
  align-items: flex-end;
  justify-content: center;
}
.tm-chart-bar {
  width: 60%;
  min-height: 4rpx;
  border-radius: 4rpx 4rpx 0 0;
  background: var(--color-primary-500);
}
.tm-chart-day {
  font-size: 18rpx;
  color: var(--text-tertiary);
  margin-top: 6rpx;
  white-space: nowrap;
  overflow: hidden;
  max-width: 100%;
}
/* 375px 及以下：30 天标签降密度（首/尾 + 每 5 点显示，其余视觉隐藏但不占位位移，
   每根柱的日期/数值语义由柱的 aria-label 保留，读屏仍可访问） */
@media (max-width: 375px) {
  .tm-chart-day-minor {
    visibility: hidden;
  }
}
/* 分段控件 */
.tm-segmented {
  display: flex;
  background: var(--color-neutral-100);
  border-radius: var(--radius-md);
  padding: 4rpx;
  margin-bottom: 12rpx;
}
.tm-seg-sub {
  margin-bottom: 20rpx;
}
.tm-seg-item {
  flex: 1;
  text-align: center;
  font-size: 24rpx;
  color: var(--text-secondary);
  padding: 12rpx 0;
  border-radius: var(--radius-md);
  min-height: 44rpx;
  display: flex;
  align-items: center;
  justify-content: center;
}
.tm-seg-active {
  background: var(--surface);
  color: var(--text-primary);
  font-weight: 600;
  box-shadow: var(--shadow-sm);
}
.tm-usage-list {
  display: flex;
  flex-direction: column;
  gap: 18rpx;
}
.tm-usage-row {
  display: flex;
  flex-direction: column;
  gap: 8rpx;
}
.tm-usage-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 12rpx;
}
.tm-usage-model-head {
  display: flex;
  flex-direction: column;
  gap: 2rpx;
  min-width: 0;
}
.tm-usage-name {
  font-size: 26rpx;
  font-weight: 600;
  color: var(--text-primary);
  max-width: 70%;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.tm-usage-tool {
  font-size: 20rpx;
  color: var(--text-tertiary);
}
.tm-usage-val {
  font-size: 24rpx;
  color: var(--text-secondary);
  font-variant-numeric: tabular-nums;
  flex-shrink: 0;
}
.tm-usage-cost {
  font-size: 20rpx;
  color: var(--text-tertiary);
}
/* 设备 */
.tm-device-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12rpx;
}
.tm-device-head-left {
  display: flex;
  flex-direction: column;
  gap: 4rpx;
  min-width: 0;
}
.tm-device-name {
  font-size: 28rpx;
  font-weight: 600;
  color: var(--text-primary);
}
.tm-device-platform {
  font-size: 22rpx;
  color: var(--text-tertiary);
}
.tm-device-os {
  font-size: 22rpx;
  color: var(--text-tertiary);
  margin-top: 6rpx;
}
.tm-device-row {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  padding: 8rpx 0;
}
.tm-device-row-label {
  font-size: 24rpx;
  color: var(--text-tertiary);
}
.tm-device-row-val {
  font-size: 24rpx;
  font-weight: 600;
  color: var(--text-primary);
  font-variant-numeric: tabular-nums;
}
.tm-device-updated {
  font-size: 20rpx;
  color: var(--text-tertiary);
  display: block;
  margin-top: 6rpx;
}

/* #ifdef H5 */
/* 宽屏普通浏览器：站内页按桌面宽度分列（总览/额度/用量），避免卡片横拉与重叠；
   不改数据来源、刷新/权限/错误态与请求。 */
@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  html:not(.bl-ios-standalone) .tm-page {
    max-width: 1200px;
    margin: 0 auto;
    padding: 24px 24px 40px;
  }
  html:not(.bl-ios-standalone) .tm-section {
    display: flex;
    flex-wrap: wrap;
    gap: 16px;
    align-items: flex-start;
  }
  html:not(.bl-ios-standalone) .tm-section > .tm-section-title {
    flex: 0 0 100%;
    margin: 0;
  }
  html:not(.bl-ios-standalone) .tm-section > .tm-card {
    flex: 1 1 420px;
    margin-bottom: 0;
  }
  /* 左栏占位后内容区变窄：允许卡片按可用宽度收缩，避免图表最小内容宽把页面撑出横向滚动。 */
  html.bl-desktop-mode .tm-section > .tm-card {
    min-width: 0;
  }
}
/* #endif */

@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  /* PC 二级页字阶（2026-12-09） */

.tm-section-title, .tm-card-title, .tm-cell-value, .tm-state-title { font-size: var(--pc-font-card-title); }
.tm-provider-name, .tm-device-name { font-size: var(--pc-font-body); }
.tm-state-text, .tm-empty-tip, .tm-window-label, .tm-usage-name { font-size: var(--pc-font-secondary); }
.tm-retry-btn { font-size: var(--pc-font-body); }
.tm-cell-label, .tm-cell-sub, .tm-update-text, .tm-refresh-btn, .tm-stale-chip, .tm-provider-plan, .tm-status-chip, .tm-window-pct, .tm-window-abs, .tm-window-reset, .tm-chart-label, .tm-chart-legend, .tm-chart-day, .tm-seg-item, .tm-usage-tool, .tm-usage-val, .tm-usage-cost, .tm-device-platform, .tm-device-os, .tm-device-row-label, .tm-device-row-val, .tm-device-updated { font-size: var(--pc-font-caption); }
}

/* 宽屏普通浏览器：复用 DesktopTabNav 固定左栏，仅让本页根节点右移出左栏。 */
@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  html.bl-desktop-mode .tm-page {
    padding-left: var(--bl-desktop-nav-width, 216px);
    box-sizing: border-box;
  }
}
</style>
