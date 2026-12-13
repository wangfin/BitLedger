<template>
  <view class="page">
    <!-- 宽屏普通浏览器复用固定左栏；MCP 授权归「我的」，切换只跳原有 tab，不改创建/撤销/校验。
         创建/撤销进行中（busy）时让新侧栏临时 inert，避免切页丢失只展示一次的一次性明文；结束后自动恢复。 -->
    <desktop-tab-nav active="mine" :inert="busy ? true : null" />
    <view class="card">
      <view class="title">MCP 授权</view>
      <view class="desc">授权外部 AI 访问所选账本：只读档只能查账与预览草稿；读写档另可保存分类/钱包建议、上传账单文件建草稿（不入账）、按显式选集或本地整理内容入账（会写账并更新余额），并在已批准清单内修复历史备注。备注原文是否出站由下方单独勾选，默认不出站。授权账本为创建时的显式快照，之后新建的账本不会自动纳入。Token 明文只展示一次。</view>
      <view class="desc">新增授权后，在 OpenCode 的同一个 bitledger MCP 连接中使用并重连；不要把 Token 发到聊天。首次在站内创建并配置一次即可，之后同一连接复用，不必按银行或每次切换 Token；仅在撤销、过期或需要改变授权范围时再创建并更新配置，系统不会自动改动你的 OpenCode。聊天里同意不等于服务端授权，能看见工具也不等于有执行权限，实际执行仍按本授权范围和开关校验。</view>

      <view class="field name-field">
        <text class="label">授权名称</text>
        <input v-model="form.name" class="input name-input" maxlength="64" placeholder="如：OpenCode 批量整理" placeholder-class="name-placeholder" aria-label="授权名称" />
      </view>

      <view class="field-block">
        <view class="field-head">
          <text class="label">授权账本</text>
          <text class="count">已选 {{ selectedLedgerIds.length }}/{{ ledgers.length }}</text>
        </view>
        <view v-if="loading" class="desc">加载账本中...</view>
        <view v-else-if="!ledgers.length" class="desc">暂无可授权账本，请先创建账本</view>
        <template v-else>
          <view class="bulk">
            <text class="link" role="button" aria-label="全选当前账本" @tap="selectAllLedgers">全选当前账本</text>
            <text class="link" role="button" aria-label="清空已选账本" @tap="clearLedgers">清空</text>
          </view>
          <view class="ledger-list">
            <view
              v-for="l in ledgers"
              :key="ledgerKey(l)"
              class="ledger-row"
              role="checkbox"
              :aria-checked="isLedgerSelected(l.id)"
              :aria-label="l.name"
              @tap="toggleLedger(l.id)"
            >
              <view class="checkbox" :class="{ checked: isLedgerSelected(l.id) }">{{ isLedgerSelected(l.id) ? '✓' : '' }}</view>
              <text class="ledger-name">{{ l.name }}</text>
            </view>
          </view>
        </template>
        <view class="desc">已选：{{ selectedLedgerNamesText }}</view>
        <view class="desc">仅提交当前勾选的账本编号快照，不使用“全部账本”通配。</view>
      </view>

      <view class="field">
        <text class="label">权限</text>
        <picker :range="scopeLabels" :value="scopeIndex" @change="onScopeChange">
          <view class="picker">{{ scopeLabels[scopeIndex] }}</view>
        </picker>
      </view>
      <view v-if="scopeHelp" class="desc scope-help">{{ scopeHelp }}</view>
      <view v-if="!twoTierSupported" class="desc">服务端暂不支持两档授权（未返回 mcpWriteEnabled），请升级后端后再创建；已有授权仍可查看与撤销。</view>

      <view class="remark-block">
        <view class="remark-check" role="checkbox" :aria-checked="includeRemark" aria-label="备注出站" @tap="toggleIncludeRemark">
          <view class="checkbox" :class="{ checked: includeRemark }">{{ includeRemark ? '✓' : '' }}</view>
          <view class="remark-check-body">
            <text class="remark-check-text">备注出站</text>
            <text class="remark-check-hint">默认不勾选：勾选后允许返回账单/账本/愿望备注原文；不解除草稿、来源核对与回执的脱敏。</text>
          </view>
        </view>
      </view>

      <view v-if="isHighRiskScope" class="risk">
        <view class="risk-title">{{ riskTitle }}</view>
        <view class="risk-text">{{ riskText }}</view>
        <view class="risk-check" role="checkbox" :aria-checked="riskConsent" aria-label="高风险授权风险同意" @tap="toggleRiskConsent">
          <view class="checkbox" :class="{ checked: riskConsent }">{{ riskConsent ? '✓' : '' }}</view>
          <text class="risk-check-text">{{ riskCheckText }}</text>
        </view>
      </view>

      <view class="field">
        <text class="label">有效天数</text>
        <input v-model="form.expiresDays" class="input" type="number" maxlength="4" aria-label="有效天数" />
      </view>
      <button class="btn" :disabled="busy || !currentScope" :loading="busy" @tap="create">创建授权</button>
      <view v-if="createdToken" class="token-box">
        <view class="token-title">Token 明文（仅本次展示，请立即保存）</view>
        <text selectable class="token">{{ createdToken }}</text>
      </view>
      <view v-if="errorText" class="error">{{ errorText }}</view>
    </view>

    <view class="card">
      <view class="title">已有授权</view>
      <view v-if="loading" class="desc">加载中...</view>
      <view v-else-if="!tokens.length" class="desc">暂无授权</view>
      <view v-for="t in tokens" :key="t.id" class="token-row" :class="'token-row-' + tokenStatusKind(t)">
        <view class="token-main">
          <view class="token-head">
            <view class="token-name">{{ t.name || '未命名授权' }}</view>
            <text class="token-status" :class="'token-status-' + tokenStatusKind(t)">{{ tokenStatusLabel(t) }}</text>
          </view>
          <view class="token-meta">{{ t.tokenPrefix }} · {{ tokenScopeLabel(t) }}</view>
          <view class="token-meta">账本：{{ tokenLedgerText(t) }} · 到期：{{ tokenExpiryText(t) }}</view>
        </view>
        <button v-if="t.status === 0" class="revoke" :disabled="busy" @tap="revoke(t.id)">撤销</button>
      </view>
    </view>
  </view>
</template>

<script>
import { listMcpTokens, createMcpToken, revokeMcpToken } from '@/api/mcpToken'
import { getBillBatchCapability } from '@/api/billBatch'
import { getLedgerList } from '@/api/ledger'
import DesktopTabNav from '@/components/DesktopTabNav.vue'

export default {
  name: 'McpTokenPage',
  components: { DesktopTabNav },
  data() {
    return {
      tokens: [],
      ledgers: [],
      // 授权账本快照：只存字符串编号，避免超出 JS 安全整数的 Long 被 Number() 截断
      selectedLedgerIds: [],
      // 作用域按值保存（不是下标），避免能力变化/选项过滤后下标复用导致权限被静默改变
      scopeValue: 'read',
      scopeOptions: [
        { value: 'read', label: '只读（查账与草稿预览）' },
        { value: 'write', label: '读写（建草稿并可按选集入账）', highRisk: true },
        // 以下为历史 scope，只用于既有授权展示，不再作为新签选项（服务端已停止新签）
        { value: 'bill_draft', label: '只整理草稿（历史）', historical: true },
        { value: 'bill_structured', label: '日常账单授权（普通收支·历史）', historical: true },
        { value: 'bill_structured_exception', label: '日常账单授权（含受限补录·历史）', historical: true },
        { value: 'bill_apply', label: '快速入账（普通收支·历史）', historical: true },
        { value: 'bill_apply_exception', label: '快速入账（含受限补录·历史）', historical: true },
        { value: 'bill_import', label: '旧版整批入账（历史）', historical: true },
        { value: 'bill_remark_repair', label: '历史备注修复（历史）', historical: true },
        { value: 'read_with_remark', label: '只读（含备注·历史）', historical: true },
      ],
      // 备注出站勾选：两档都显示，默认不勾
      includeRemark: false,
      // 服务端 capability 是否已提供两档签发契约（缺失时禁止签发新档，列表/撤销不受影响）
      twoTierSupported: false,
      mcpWriteEnabled: false,
      riskConsent: false,
      form: { name: '', expiresDays: 30 },
      createdToken: '',
      busy: false,
      loading: false,
      errorText: '',
    }
  },
  computed: {
    scopeLabels() {
      return this.availableScopes.map((s) => s.label)
    },
    availableScopes() {
      // 服务端 capability 未提供两档契约（缺 mcpWriteEnabled）时禁止签发新档，避免旧后端静默拒绝/降级
      if (!this.twoTierSupported) return []
      return this.scopeOptions.filter((s) => {
        // 历史 scope 只用于既有授权展示，不再作为新签选项
        if (s.historical) return false
        // 读写档还需服务端显式开启总闸（关闭时只允许签发只读档）
        if (s.value === 'write') return this.mcpWriteEnabled
        return true
      })
    },
    scopeIndex() {
      const index = this.availableScopes.findIndex((s) => s.value === this.scopeValue)
      return index >= 0 ? index : 0
    },
    currentScope() {
      return this.availableScopes.find((s) => s.value === this.scopeValue) || this.availableScopes[0] || null
    },
    isHighRiskScope() {
      return !!(this.currentScope && this.currentScope.highRisk)
    },
    scopeHelp() {
      const scope = this.currentScope && this.currentScope.value
      if (scope === 'read') {
        return '可查询所选账本的账单/统计/资产/预算/愿望，并可预览批量草稿与核对来源；不能保存建议、上传或入账。'
      }
      if (scope === 'write') {
        return '在只读能力之上，可保存草稿分类/钱包建议、上传账单文件建草稿（只建草稿，不入账）、'
          + '按我显式列出的行精确选集入账、提交我在本地整理好的普通人民币收支（会写账并更新钱包余额），'
          + '并在已批准清单内修复历史备注；不含旧版整批入账与受限补录例外。'
      }
      return ''
    },
    riskTitle() {
      return '高风险授权：读写（会写账并更新余额）'
    },
    riskCheckText() {
      return '我已阅读并同意上述风险，仅授权其在明确操作范围内建草稿、按选集入账并修复已批准清单备注'
    },
    riskText() {
      return '该授权允许外部 AI 在所选账本内查询账务，并保存草稿分类/钱包建议（不入账），'
        + '也可上传账单文件——上传只建草稿，不入账。'
        + '入账仅限我显式列出的草稿行，或我在本地整理后提交的普通人民币收支，会写入账单并更新钱包余额；'
        + '金额/时间/方向/来源身份由服务端数据决定，AI 不能修改。'
        + '历史备注修复仅限我已批准清单内的备注列条件更新：不创建账单、不改金额/钱包/分类/时间，也不读取或回传备注内容。'
        + '不含旧版整批入账与受限补录例外；退款、划转、借贷、理财、充值提现、红包、外币等非普通行不会写入。'
        + '同一 requestKey 重试前先查回执，不要换键。'
    },
    selectedLedgerNames() {
      const byId = {}
      this.ledgers.forEach((l) => {
        byId[String(l.id)] = l.name
      })
      return this.selectedLedgerIds.map((id) => byId[id]).filter((name) => !!name)
    },
    selectedLedgerNamesText() {
      if (!this.selectedLedgerIds.length) return '未选择'
      return this.selectedLedgerNames.length ? this.selectedLedgerNames.join('、') : '未选择'
    },
  },
  onShow() {
    this.load()
  },
  methods: {
    async load() {
      this.loading = true
      try {
        const [tokens, ledgers] = await Promise.all([listMcpTokens(), getLedgerList()])
        this.tokens = tokens || []
        this.ledgers = ledgers || []
        // 只裁剪已不存在的账本；绝不因“全选”状态自动纳入新加载的账本
        const currentIds = {}
        this.ledgers.forEach((l) => {
          currentIds[String(l.id)] = true
        })
        this.selectedLedgerIds = this.selectedLedgerIds.filter((id) => currentIds[id])
        try {
          const cap = await getBillBatchCapability()
          // capability 缺失 mcpWriteEnabled 说明后端仍是旧契约：禁止签发新档（列表/撤销不受影响）
          this.twoTierSupported = !!(cap && Object.prototype.hasOwnProperty.call(cap, 'mcpWriteEnabled'))
          this.mcpWriteEnabled = !!(cap && cap.mcpWriteEnabled)
        } catch (e) {
          this.twoTierSupported = false
          this.mcpWriteEnabled = false
        }
        // 作用域仍可用则保留，否则回退到第一个可用低权限选项（不自动选高权限）
        if (!this.availableScopes.some((s) => s.value === this.scopeValue)) {
          this.scopeValue = this.availableScopes.length ? this.availableScopes[0].value : ''
        }
        // 任何重新加载/能力变化都要求重新显式勾选风险同意（fail-closed）
        this.riskConsent = false
      } catch (e) {
        this.errorText = e.msg || '加载失败'
      } finally {
        this.loading = false
      }
    },
    ledgerKey(ledger) {
      return String(ledger && ledger.id)
    },
    isLedgerSelected(id) {
      return this.selectedLedgerIds.indexOf(String(id)) >= 0
    },
    toggleLedger(id) {
      const key = String(id)
      const index = this.selectedLedgerIds.indexOf(key)
      if (index >= 0) {
        this.selectedLedgerIds.splice(index, 1)
      } else {
        this.selectedLedgerIds.push(key)
      }
    },
    selectAllLedgers() {
      const next = []
      this.ledgers.forEach((l) => {
        const key = String(l.id)
        if (next.indexOf(key) < 0) next.push(key)
      })
      // 显式快照：仅当前已加载账本，未来新建账本不会自动加入
      this.selectedLedgerIds = next
    },
    clearLedgers() {
      this.selectedLedgerIds = []
    },
    onScopeChange(e) {
      const index = Number(e.detail.value) || 0
      const scope = this.availableScopes[index]
      if (scope) this.scopeValue = scope.value
      this.riskConsent = false
    },
    toggleRiskConsent() {
      this.riskConsent = !this.riskConsent
    },
    toggleIncludeRemark() {
      this.includeRemark = !this.includeRemark
    },
    scopeName(scope) {
      const item = this.scopeOptions.find((s) => s.value === scope)
      return item ? item.label : scope
    },
    /**
     * 既有授权的作用域展示：新两档显示备注出站勾选；旧 Token 原样展示（read 保持“只读（不含备注）”）。
     */
    tokenScopeLabel(t) {
      const scope = t && t.scope
      const includeRemark = t && t.includeRemark
      if (scope === 'read' || scope === 'write') {
        const tier = scope === 'read' ? '只读' : '读写'
        if (typeof includeRemark === 'boolean') {
          return `${tier}（${includeRemark ? '含备注出站' : '不含备注'}）`
        }
        return scope === 'read' ? '只读（不含备注）' : tier
      }
      return this.scopeName(scope)
    },
    isTokenExpired(t) {
      if (!t || !t.expiresTime) return false
      const time = Date.parse(String(t.expiresTime).replace(' ', 'T'))
      return !Number.isNaN(time) && time <= Date.now()
    },
    tokenStatusKind(t) {
      if (t.status !== 0) return 'revoked'
      return this.isTokenExpired(t) ? 'expired' : 'active'
    },
    tokenStatusText(t) {
      return { revoked: '已撤销', expired: '已过期', active: '启用' }[this.tokenStatusKind(t)]
    },
    tokenStatusLabel(t) {
      return { revoked: '已撤销', expired: '已过期', active: '使用中' }[this.tokenStatusKind(t)]
    },
    tokenExpiryText(t) {
      if (!t || !t.expiresTime) return '无'
      const text = String(t.expiresTime).slice(0, 10)
      return this.isTokenExpired(t) ? `${text}（已过期）` : text
    },
    tokenLedgerText(t) {
      const ids = (t && t.ledgerIds) || []
      if (!ids.length) return '未绑定'
      const names = ids
        .map((id) => {
          const ledger = this.ledgers.find((l) => String(l.id) === String(id))
          return ledger ? ledger.name : null
        })
        .filter((name) => !!name)
      return names.length ? `${names.join('、')}（${ids.length} 个）` : `${ids.length} 个账本`
    },
    async create() {
      if (this.busy) return
      this.errorText = ''
      this.createdToken = ''
      if (!this.form.name.trim()) {
        this.errorText = '请填写授权名称'
        return
      }
      if (!this.selectedLedgerIds.length) {
        this.errorText = '请至少选择一个授权账本'
        return
      }
      const days = Number(this.form.expiresDays)
      if (!Number.isInteger(days) || days < 1 || days > 3650) {
        this.errorText = '有效天数须为 1-3650 的整数'
        return
      }
      if (!this.currentScope) {
        this.errorText = this.twoTierSupported ? '当前没有可用的授权权限' : '服务端暂不支持新的两档授权，请升级后再创建'
        return
      }
      if (this.isHighRiskScope && !this.riskConsent) {
        this.errorText = '请先勾选风险同意'
        return
      }
      this.busy = true
      try {
        const payload = {
          name: this.form.name.trim(),
          // 字符串编号快照，原样提交，不做 Number 转换
          ledgerIds: this.selectedLedgerIds.slice(),
          scope: this.currentScope.value,
          // 两档签发必须显式声明备注出站（默认不勾）
          includeRemark: !!this.includeRemark,
          expiresDays: days,
        }
        if (this.isHighRiskScope) payload.riskConsent = true
        const res = await createMcpToken(payload)
        this.createdToken = res.token
        this.riskConsent = false
        this.includeRemark = false
        await this.load()
      } catch (e) {
        this.errorText = e.msg || '创建失败'
      } finally {
        this.busy = false
      }
    },
    async revoke(id) {
      const res = await new Promise((resolve) => {
        uni.showModal({
          title: '撤销授权',
          content: '撤销后该 Token 立即失效，且不能恢复。确定撤销吗？',
          success: resolve,
        })
      })
      if (!res.confirm) return
      this.busy = true
      try {
        await revokeMcpToken(id)
        await this.load()
      } catch (e) {
        this.errorText = e.msg || '撤销失败'
      } finally {
        this.busy = false
      }
    },
  },
}
</script>

<style scoped>
.page { min-height: 100vh; padding: 30rpx; background: var(--bg); }
.card { background: var(--surface); border-radius: var(--radius-lg); padding: 30rpx; margin-bottom: 24rpx; }
.title { font-size: 32rpx; font-weight: 600; color: var(--text-primary); }
.desc { margin-top: 10rpx; font-size: 24rpx; color: var(--text-tertiary); line-height: 1.6; }
.field { display: flex; align-items: center; padding: 22rpx 0; border-bottom: 1rpx solid var(--border); }
.field-block { padding: 22rpx 0; border-bottom: 1rpx solid var(--border); }
.field-head { display: flex; align-items: center; justify-content: space-between; }
.label { font-size: 28rpx; color: var(--text-primary); }
/* 授权名称行：标签在上、输入框在下，避免标签与占位文字连成一行；仅作用于本行 */
.name-field { flex-direction: column; align-items: stretch; gap: 14rpx; }
.name-field .label { font-size: 26rpx; font-weight: 500; color: var(--text-secondary); }
.name-field .name-input { flex: none; width: 100%; min-width: 0; box-sizing: border-box; height: 88rpx; min-height: 88rpx; padding: 0 20rpx; font-size: 28rpx; background: var(--bg); border: 1rpx solid var(--border-strong); border-radius: var(--radius-md); }
.name-field .name-input:focus-within { border-color: var(--color-primary-500); }
.name-field :deep(.name-placeholder) { color: var(--text-placeholder); }
.count { font-size: 24rpx; color: var(--text-tertiary); }
.input, .picker { flex: 1; font-size: 28rpx; color: var(--text-primary); }
.bulk { display: flex; gap: 28rpx; margin-top: 14rpx; }
.link { font-size: 26rpx; color: var(--color-primary-500); }
.ledger-list { margin-top: 8rpx; }
.ledger-row { display: flex; align-items: center; gap: 16rpx; padding: 18rpx 0; border-bottom: 1rpx solid var(--border); }
.ledger-row:last-child { border-bottom: none; }
.checkbox { width: 40rpx; height: 40rpx; line-height: 40rpx; text-align: center; font-size: 26rpx; border-radius: var(--radius-sm); border: 1rpx solid var(--border); color: var(--text-inverse); background: var(--surface); }
.checkbox.checked { background: var(--color-primary-500); border-color: var(--color-primary-500); }
.ledger-name { flex: 1; font-size: 28rpx; color: var(--text-primary); }
.risk { margin-top: 20rpx; padding: 20rpx; border-radius: var(--radius-md); background: var(--color-primary-50); }
.risk-title { font-size: 28rpx; font-weight: 600; color: var(--color-danger-500); }
.risk-text { margin-top: 10rpx; font-size: 24rpx; line-height: 1.6; color: var(--text-secondary); }
.risk-strong { color: var(--color-danger-500); }
.risk-check { display: flex; align-items: center; gap: 16rpx; margin-top: 16rpx; }
.risk-check-text { font-size: 26rpx; color: var(--text-primary); }
.remark-block { margin-top: 16rpx; padding: 18rpx 20rpx; border-radius: var(--radius-md); background: var(--bg); border: 1rpx solid var(--border); }
.remark-check { display: flex; align-items: flex-start; gap: 16rpx; }
.remark-check .checkbox { flex: none; }
.remark-check-body { flex: 1; min-width: 0; }
.remark-check-text { display: block; font-size: 26rpx; color: var(--text-primary); }
.remark-check-hint { display: block; margin-top: 6rpx; font-size: 22rpx; line-height: 1.5; color: var(--text-tertiary); }
.btn { margin-top: 28rpx; min-height: 88rpx; line-height: 88rpx; background: var(--color-primary-500); color: var(--text-inverse); border-radius: var(--radius-md); font-size: 30rpx; }
.btn[disabled], .revoke[disabled] { opacity: .5; }
.token-box { margin-top: 20rpx; padding: 18rpx; background: var(--color-primary-50); border-radius: var(--radius-sm); }
.token-title { font-size: 24rpx; color: var(--text-secondary); }
.token { display: block; margin-top: 8rpx; font-size: 24rpx; word-break: break-all; color: var(--text-primary); }
.error { margin-top: 16rpx; color: var(--color-danger-500); font-size: 24rpx; }
.token-row { display: flex; align-items: center; gap: 16rpx; padding: 20rpx 0; border-bottom: 1rpx solid var(--border); }
/* 撤销/过期行用浅底+左侧色边区分，名称仍可读；不使用整行 opacity */
.token-row-revoked, .token-row-expired { margin-top: 12rpx; padding: 20rpx 18rpx; border: none; border-left: 6rpx solid transparent; border-radius: var(--radius-md); }
.token-row-revoked { background: var(--color-secondary-50); border-left-color: var(--color-secondary-400); }
.token-row-expired { background: var(--color-warning-100); border-left-color: var(--color-warning-500); }
.token-main { flex: 1; min-width: 0; }
.token-head { display: flex; align-items: center; gap: 12rpx; }
.token-name { flex: 1; min-width: 0; font-size: 28rpx; line-height: 1.4; color: var(--text-primary); overflow-wrap: anywhere; }
.token-row-revoked .token-name, .token-row-expired .token-name { color: var(--text-secondary); }
.token-status { flex: none; padding: 2rpx 12rpx; font-size: 22rpx; line-height: 1.6; white-space: nowrap; border: 1rpx solid transparent; border-radius: var(--radius-full); }
.token-status-active { background: var(--color-success-100); color: var(--text-primary); border-color: var(--color-success-500); }
.token-status-expired { background: var(--color-warning-100); color: var(--text-primary); border-color: var(--color-warning-500); }
.token-status-revoked { background: var(--color-secondary-100); color: var(--color-secondary-600); border-color: var(--color-secondary-300); }
.token-meta { margin-top: 6rpx; font-size: 22rpx; line-height: 1.5; color: var(--text-tertiary); overflow-wrap: anywhere; }
.token-row-revoked .token-meta, .token-row-expired .token-meta { color: var(--text-secondary); }
.revoke { flex: none; font-size: 24rpx; color: var(--color-danger-500); background: transparent; border: 1rpx solid var(--color-danger-500); border-radius: var(--radius-sm); padding: 0 18rpx; line-height: 56rpx; }

/* #ifdef H5 */
/* 宽屏普通浏览器：创建授权与已有授权并排，账本/权限/风险说明适合宽屏阅读；
   交付说明、风险提示、勾选状态、校验与创建/撤销请求均保持原样。 */
@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  html:not(.bl-ios-standalone) .page {
    display: grid;
    grid-template-columns: minmax(0, 1.15fr) minmax(0, 1fr);
    gap: 20px;
    align-items: start;
    max-width: 1280px;
    margin: 0 auto;
    padding: 24px;
  }
  html:not(.bl-ios-standalone) .card {
    margin-bottom: 0;
  }
}
/* #endif */

@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  /* PC 二级页字阶（2026-12-09） */

.title { font-size: var(--pc-font-card-title); }
.label, .ledger-name, .risk-title, .token-name { font-size: var(--pc-font-body); }
.desc, .count, .risk-text, .remark-check-hint, .token-title, .token, .error, .revoke, .token-status, .token-meta { font-size: var(--pc-font-caption); }
.name-field .label, .link, .checkbox, .risk-check-text, .remark-check-text { font-size: var(--pc-font-secondary); }
.btn { font-size: var(--pc-font-body); }
}

/* 宽屏普通浏览器：复用 DesktopTabNav 固定左栏，仅让本页根节点右移出左栏。 */
@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  html.bl-desktop-mode .page {
    padding-left: var(--bl-desktop-nav-width, 216px);
    box-sizing: border-box;
  }
}
</style>
