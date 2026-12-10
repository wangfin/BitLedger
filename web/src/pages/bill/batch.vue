<template>
  <desktop-tab-nav active="bill" />
  <view class="batch-layout">
  <view class="batch-page" :class="{ 'batch-page--new': isDesktop && !batch, 'batch-page--loaded': isDesktop && !!batch }">
    <view v-if="!batch" class="header-card">
      <view class="header-title">{{ isDesktop ? '上传新文件' : '批量账单导入' }}</view>
      <view class="header-desc">上传支付宝 CSV、微信 XLSX（≤1MiB）或浦发文本型 PDF（≤5MiB，按内容识别）；原文件不保存，最多 2000 行。扫描 PDF 只生成可人工核对的待核草稿，不会直接可提交。</view>
      <view v-if="isDesktop" class="ledger-line">导入目标账本：{{ currentLedger ? currentLedger.name : '请选择账本' }}<text v-if="currentLedgerId">（{{ currentLedgerId }}）</text></view>
      <view v-else class="ledger-line">当前账本：{{ currentLedger ? currentLedger.name : '请选择账本' }}</view>

      <view class="field">
        <text class="label">来源账户别名</text>
        <input v-model="sourceAlias" class="input" maxlength="64" placeholder="如：支付宝-日常、微信-零钱" aria-label="来源账户别名" />
      </view>
      <view class="hint">别名不是钱包；同一真实账户跨文件请使用相同别名。对方账号不会被当作本方账户。</view>

      <view class="upload-row">
        <view class="file-name">{{ file ? file.name : '未选择文件' }}</view>
        <button class="file-btn" :disabled="busy" @tap="chooseFile">选择文件</button>
      </view>
      <button class="primary-btn" :disabled="busy || !file || !currentLedgerId || !sourceAlias.trim()" :loading="busy" @tap="upload">
        {{ busy ? '处理中...' : '上传并解析' }}
      </button>
      <view v-if="errorText" class="error">{{ errorText }}</view>
    </view>

    <view v-if="isDesktop && (!batch || resumeOpen)" class="resume-card" id="batch-resume-panel">
      <view class="card-title">继续核对</view>
      <view class="resume-desc">粘贴批次号或本站批次链接，打开后只读取该批当前状态；不会切换当前账本，也不会自动提交或重试。</view>
      <view class="resume-row">
        <input
          v-model="batchIdInput"
          class="input resume-input"
          type="text"
          maxlength="256"
          placeholder="批次号或本站批次链接"
          aria-label="批次号或本站批次链接"
          @confirm="openBatch"
        />
        <button class="file-btn" :disabled="busy || !batchIdInput.trim()" @tap="openBatch">打开批次</button>
      </view>
      <view v-if="resumeError" class="error">{{ resumeError }}</view>
    </view>

    <view v-if="batch" class="summary-card">
      <view class="summary-title">{{ isDesktop ? '批量账单核对 · ' : '' }}批次 #{{ batch.id }} · 版本 {{ batch.version }}</view>
      <view class="ledger-line">归属账本：{{ batchLedgerName }}（{{ batch.ledgerId }}）<text v-if="isDesktop && batchLedgerDiffers" class="ledger-warn"> · 与当前账本不同，预览/提交均按该批账本，不会自动切换</text></view>
      <view class="summary-actions">
        <button v-if="isDesktop" class="pager-btn" aria-controls="batch-resume-panel" :aria-expanded="resumeOpen" @tap="resumeOpen = !resumeOpen">打开其他批次</button>
        <button class="pager-btn" :class="{ 'refresh-urgent': isDesktop && submitUncertain }" :disabled="busy" @tap="refreshBatch">刷新预览/回执</button>
        <button class="pager-btn" :disabled="busy" @tap="copyBatchLink">复制本批链接</button>
      </view>
      <view v-if="isDesktop && errorText" class="error batch-error">{{ errorText }}</view>
      <view v-if="isDesktop && submitStateText" class="batch-state" :class="submitUncertain ? 'state-warn' : 'state-ok'">{{ submitStateText }}</view>
      <view class="summary-grid">
        <view class="summary-item"><text class="num">{{ batch.totalRows || 0 }}</text><text class="lbl">源交易行</text></view>
        <view class="summary-item"><text class="num">{{ batch.readyRows || 0 }}</text><text class="lbl">可提交</text></view>
        <view class="summary-item"><text class="num">{{ batch.pendingRows || 0 }}</text><text class="lbl">{{ isDesktop ? '待核' : '待处理' }}</text></view>
        <view class="summary-item"><text class="num">{{ batch.excludedRows || 0 }}</text><text class="lbl">不导入</text></view>
      </view>
      <view class="amount-line">支出 {{ formatAmount(batch.expenseAmount) }} · 收入 {{ formatAmount(batch.incomeAmount) }} · 未知方向 {{ formatAmount(batch.unknownAmount) }}</view>
      <view class="expire-line">草稿有效期至 {{ batch.expiresTime || '-' }}；过期后不可继续使用。</view>
      <view v-if="isDesktop" class="hint">只写入普通「可提交」行，以及本人明确勾选确认的合资格待核行；未勾选确认的行与「不导入」行不写入；READY 不保证全部成功，以回执为准。</view>
      <view class="hint">旧脚本/旧导入缺少来源元数据，无法由本机制完整查重；旧历史、备份恢复后的账务不承诺自动防重。</view>
    </view>

    <view v-if="batch" class="rows-card">
      <view class="rows-head">
        <text class="rows-title">草稿行</text>
        <text class="rows-page">第 {{ pageNo }} 页</text>
      </view>
      <view v-if="!batch.rows || !batch.rows.length" class="empty">当前页没有草稿行</view>
      <view v-if="isDesktop && batch.rows && batch.rows.length" class="row-table-head" aria-hidden="true">
        <text>行号 · 日期 / 摘要</text>
        <text class="table-amount">金额</text>
        <text>分类</text>
        <text>钱包</text>
        <text>状态</text>
      </view>
      <view v-for="row in batch.rows" :key="row.id" class="row-card">
        <view class="row-top">
          <text v-if="!isDesktop" class="row-no">#{{ row.rowNo }}</text>
          <text class="row-amount">{{ formatAmount(row.amount) }}</text>
          <text v-if="!isDesktop" class="row-status" :class="'status-' + row.status">{{ statusName(row.status) }}</text>
          <text v-else class="row-status row-status--desktop" :class="'status-' + row.status">{{ statusName(row.status) }}</text>
        </view>
        <view class="row-meta"><text v-if="isDesktop" class="row-no">#{{ row.rowNo }} · </text>{{ row.occurredAt || '-' }} · {{ row.direction === 1 ? '支出' : row.direction === 2 ? '收入' : '方向未知' }} · {{ row.summary || '未分类' }}</view>
        <view v-if="row.reasonText" class="row-reason">{{ row.reasonText }}</view>
        <view v-if="row.warningText" class="row-warning">{{ row.warningText }}</view>
        <view v-if="row.status !== 2" class="row-map">
          <picker :range="categoryLabels(row)" :value="categoryIndex(row)" @change="onCategory(row, $event)">
             <view class="picker">{{ categoryName(row) }}<text class="picker-caret" aria-hidden="true">⌄</text></view>
          </picker>
          <picker :range="walletLabels" :value="walletIndex(row)" @change="onWallet(row, $event)">
             <view class="picker">{{ walletName(row) }}<text class="picker-caret" aria-hidden="true">⌄</text></view>
          </picker>
        </view>
        <view v-else-if="isDesktop" class="row-map row-map--excluded"><text>—</text><text>—</text></view>
        <view v-if="isExternalRow(row) || needsWalletConfirm(row)" class="external-confirm" :class="{ checked: !!externalSelections[row.rowNo] }" role="checkbox" :aria-checked="!!externalSelections[row.rowNo]" @tap="toggleExternal(row)">
          <text class="external-check">{{ externalSelections[row.rowNo] ? '✓' : '○' }}</text>
          <text>{{ isExternalRow(row) ? '本人确认：该笔微信转账记为对外支出' : '本人确认：使用所选钱包' }}</text>
        </view>
        <view v-if="(isExternalRow(row) || needsWalletConfirm(row)) && (!row.categoryId || !row.walletId)" class="row-hint">请先选择分类和钱包，再勾选确认</view>
        <view v-if="row.billId" class="row-bill">已生成账单 #{{ row.billId }}</view>
      </view>
      <view class="pager">
        <button class="pager-btn" :disabled="pageNo <= 1 || busy" @tap="prevPage">上一页</button>
        <button class="pager-btn" :disabled="(batch.rows || []).length < pageSize || busy" @tap="nextPage">下一页</button>
      </view>
      <button class="confirm-btn" :disabled="busy || batch.status === 1 || submitUncertain || (!batch.readyRows && !externalConfirmCount)" :loading="busy" @tap="confirm">
        {{ batch.status === 1 ? '已提交' : submitUncertain ? '提交结果待核对，暂不可提交' : `确认提交 ${(batch.readyRows || 0) + externalConfirmCount} 行` }}
      </button>
      <view v-if="batch.receipt" class="receipt">
        <view class="receipt-title">稳定回执</view>
        <text selectable class="receipt-text">{{ batch.receipt }}</text>
      </view>
      <view class="hint">{{ isDesktop ? '存在待核行时，只提交普通可提交行与本人明确确认的合格行，不代表整份文件都已入库。' : '存在待处理行时，只提交 ready 集合，不代表整份文件都已入库。' }}</view>
    </view>
  </view>
  </view>
</template>

<script>
import DesktopTabNav from '@/components/DesktopTabNav.vue'
import { useLedgerStore } from '@/store/ledger'
import { getCategoryPage } from '@/api/category'
import { getWalletList } from '@/api/wallet'
import { handleError } from '@/utils/error'
import { uploadBillBatch, getBillBatch, updateBillBatchRow, confirmBillBatch } from '@/api/billBatch'

// 与已发布 DesktopTabNav 的桌面判定保持同一门控：普通浏览器 + 精细指针 + 1100px；
// 已安装 PWA（standalone/minimal-ui/fullscreen）与 iOS 主屏幕模式一律按非桌面处理。
const DESKTOP_MIN_WIDTH = 1100
// 发布后端批量账单的明确业务拒绝码：版本过期 / 内容摘要过期（事务已回滚，可安全刷新后人工重新确认）
const BATCH_VERSION_STALE_CODE = 1022000008
const BATCH_HASH_STALE_CODE = 1022000020
// 发布版 utils/request.js 在发起网络前（启动门闸/共享认证代际校验）拒绝时使用的非数字受控错误码；
// 只有这些码能证明 confirm POST 尚未发出，其他无可用错误码的失败一律按结果未知处理。
const PRE_SEND_CONTROL_CODES = [
  'AUTH_LOCK_UNAVAILABLE',
  'AUTH_LOCK_BUSY',
  'AUTH_OPERATION_STALE',
  'AUTH_RESTORE_UNAVAILABLE',
  'AUTH_SHARED_STORAGE_UNAVAILABLE',
  'AUTH_IDENTITY_REQUIRED',
]
function mediaMatches(query) {
  try {
    return !!(typeof window !== 'undefined' && window.matchMedia && window.matchMedia(query).matches)
  } catch (e) {
    return false
  }
}
function detectDesktopMode() {
  if (typeof window === 'undefined' || typeof document === 'undefined') {
    return { desktop: false }
  }
  if (window.navigator && window.navigator.standalone === true) {
    return { desktop: false }
  }
  if (!mediaMatches('(display-mode: browser)')) {
    return { desktop: false }
  }
  if (mediaMatches('(display-mode: standalone)')
      || mediaMatches('(display-mode: minimal-ui)')
      || mediaMatches('(display-mode: fullscreen)')
      || mediaMatches('(display-mode: window-controls-overlay)')) {
    return { desktop: false }
  }
  if (!mediaMatches('(hover: hover) and (pointer: fine)')) {
    return { desktop: false }
  }
  if (!(window.innerWidth >= DESKTOP_MIN_WIDTH)) {
    return { desktop: false }
  }
  return { desktop: true }
}

export default {
  name: 'BillBatchPage',
  components: { DesktopTabNav },
  data() {
    return {
      ledgerStore: useLedgerStore(),
      file: null,
      sourceAlias: '',
      requestKey: '',
      batch: null,
      pageNo: 1,
      pageSize: 50,
      categories: [],
      wallets: [],
      busy: false,
      errorText: '',
      isDesktop: false,
      batchIdInput: '',
      resumeOpen: false,
      resumeError: '',
      submitUncertain: false,
      submitStateText: '',
      externalSelections: {},
    }
  },
  computed: {
    currentLedger() {
      return this.ledgerStore.currentLedger
    },
    currentLedgerId() {
      return this.ledgerStore.currentLedgerId
    },
    externalSelectionList() {
      if (!this.batch) return []
      return Object.values(this.externalSelections).filter((item) => item && item.version === this.batch.version)
    },
    externalConfirmCount() {
      return this.externalSelectionList.filter((item) => item.kind === 'external').length
    },
    batchLedgerName() {
      if (!this.batch) return ''
      const ledger = this.ledgerStore.ledgerList.find((l) => String(l.id) === String(this.batch.ledgerId))
      return ledger ? ledger.name : `账本 ${this.batch.ledgerId}`
    },
    batchLedgerDiffers() {
      return !!this.batch && !!this.currentLedgerId
        && String(this.batch.ledgerId) !== String(this.currentLedgerId)
    },
    walletLabels() {
      return this.wallets.map((w) => w.name)
    },
  },
  async onLoad(options = {}) {
    if (!this.currentLedgerId) {
      await this.ledgerStore.loadLedgerList()
    }
    if (options && options.batchId) {
      await this.loadBatch(options.batchId)
    } else {
      await this.loadOptions()
    }
  },
  mounted() {
    // #ifdef H5
    this._desktopQueries = []
    this._onDesktopResize = () => this.syncDesktopMode()
    window.addEventListener('resize', this._onDesktopResize)
    ;[
      '(display-mode: browser)',
      '(display-mode: standalone)',
      '(display-mode: minimal-ui)',
      '(display-mode: fullscreen)',
      '(display-mode: window-controls-overlay)',
      '(hover: hover) and (pointer: fine)',
    ].forEach((query) => {
      try {
        const mql = window.matchMedia(query)
        if (mql.addEventListener) mql.addEventListener('change', this._onDesktopResize)
        else if (mql.addListener) mql.addListener(this._onDesktopResize)
        this._desktopQueries.push(mql)
      } catch (e) {
        // 不支持该媒体查询时保持非桌面，避免误伤窄屏/安装态
      }
    })
    this.syncDesktopMode()
    // #endif
  },
  beforeUnmount() {
    // #ifdef H5
    if (this._onDesktopResize) window.removeEventListener('resize', this._onDesktopResize)
    ;(this._desktopQueries || []).forEach((mql) => {
      if (mql.removeEventListener) mql.removeEventListener('change', this._onDesktopResize)
      else if (mql.removeListener) mql.removeListener(this._onDesktopResize)
    })
    this._desktopQueries = []
    // #endif
  },
  methods: {
    syncDesktopMode() {
      const mode = detectDesktopMode()
      this.isDesktop = mode.desktop
    },
    async loadOptions(ledgerId = this.currentLedgerId) {
      if (!ledgerId) return
      try {
        const [cats, wallets] = await Promise.all([
          getCategoryPage({ ledgerId, pageSize: -1 }),
          getWalletList(ledgerId),
        ])
        this.categories = (cats && cats.list) || []
        this.wallets = wallets || []
      } catch (e) {
        handleError(e)
      }
    },
    chooseFile() {
      if (this.busy) return
      // #ifdef H5
      const input = document.createElement('input')
      input.type = 'file'
      input.accept = '.csv,.xlsx,.xls,.pdf'
      input.onchange = () => {
        const f = input.files && input.files[0]
        if (!f) return
        this.file = f
        this.requestKey = `${Date.now()}-${Math.random().toString(16).slice(2)}`
      }
      input.click()
      // #endif
      // #ifndef H5
      uni.chooseFile({
        count: 1,
        extension: ['csv', 'xlsx', 'xls', 'pdf'],
        success: (res) => {
          const p = res.tempFiles && res.tempFiles[0] ? res.tempFiles[0].path : (res.tempFilePaths && res.tempFilePaths[0])
          if (!p) return
          this.file = { name: p.split('/').pop(), path: p }
          this.requestKey = `${Date.now()}-${Math.random().toString(16).slice(2)}`
        },
      })
      // #endif
    },
    async upload() {
      if (this.busy) return
      if (!this.file || !this.currentLedgerId || !this.sourceAlias.trim()) {
        this.errorText = '请选择文件、账本并填写来源账户别名'
        return
      }
      this.busy = true
      this.errorText = ''
      try {
        const res = await uploadBillBatch(this.file.path || this.file, {
          ledgerId: this.currentLedgerId,
          sourceAccountAlias: this.sourceAlias.trim(),
          requestKey: this.requestKey,
        })
        await this.loadBatch(res.batchId, 1)
      } catch (e) {
        this.errorText = e.msg || '上传失败'
      } finally {
        this.busy = false
      }
    },
    async loadBatch(batchId = this.batch && this.batch.id, pageNo = this.pageNo) {
      if (!batchId) return
      const res = await getBillBatch(batchId, { pageNo, pageSize: this.pageSize })
      const previousBatch = this.batch
      this.batch = res
      this.pageNo = pageNo
      this.resumeError = ''
      if (!previousBatch || String(previousBatch.id) !== String(res && res.id)) {
        this.externalSelections = {}
        this.submitUncertain = false
        this.submitStateText = ''
      }
      if (this.submitUncertain) {
        if (this.batch && Number(this.batch.status) === 1) {
          this.errorText = ''
          this.submitUncertain = false
          this.submitStateText = '已提交，回执已按当前批次刷新。'
        } else {
          this.submitStateText = '已按当前批次刷新回执；提交结果仍未确认，请继续核对，确认前不要重复提交。'
        }
      }
      if (res && res.ledgerId) {
        await this.loadOptions(res.ledgerId)
      }
    },
    async refreshBatch() {
      if (this.busy || !this.batch) return
      this.busy = true
      this.errorText = ''
      try {
        await this.loadBatch(this.batch.id)
      } catch (e) {
        this.errorText = e.msg || '刷新失败'
        if (this.submitUncertain) {
          this.submitStateText = '提交结果未确认，刷新回执失败；请稍后重试「刷新预览/回执」，确认前不要再次提交。'
        }
      } finally {
        this.busy = false
      }
    },
    // 只接受纯十进制批次号，或本站已知 hash 链接：
    // <origin><pathname>#/pages/bill/batch?batchId=...
    // 不解引用链接、不跟随跳转；批次号始终保留字符串，以服务端 signed Long 为边界。
    parseBatchId(raw) {
      const text = String(raw || '').trim()
      if (!text) return { id: '', error: '请输入批次号或粘贴本站批次链接' }
      if (/^\d+$/.test(text)) {
        if (!this.isSignedLongDecimal(text)) {
          return { id: '', error: '批次号超出有效范围（需为正的 64 位整数）' }
        }
        return { id: text, error: '' }
      }
      if (typeof window === 'undefined' || typeof URL === 'undefined' || typeof URLSearchParams === 'undefined') {
        return { id: '', error: '当前环境无法解析批次链接，请直接输入批次号' }
      }
      let url = null
      try {
        url = new URL(text, window.location.href)
      } catch (e) {
        return { id: '', error: '只支持批次号或本站「#/pages/bill/batch?batchId=…」链接' }
      }
      if (!url || url.origin !== window.location.origin) {
        return { id: '', error: '只支持本站批次链接' }
      }
      const hash = url.hash || ''
      const queryIndex = hash.indexOf('?')
      if (queryIndex < 0) {
        if (hash === '#/pages/bill/batch') {
          return { id: '', error: '链接中缺少 batchId，请粘贴完整批次链接' }
        }
        return { id: '', error: '只支持「#/pages/bill/batch?batchId=…」链接' }
      }
      if (hash.slice(0, queryIndex) !== '#/pages/bill/batch') {
        return { id: '', error: '只支持「#/pages/bill/batch?batchId=…」链接' }
      }
      if (url.searchParams && url.searchParams.has('batchId')) {
        return { id: '', error: '链接中包含多个批次号，请只保留一个' }
      }
      const ids = new URLSearchParams(hash.slice(queryIndex + 1)).getAll('batchId')
      if (ids.length === 0) {
        return { id: '', error: '链接中缺少 batchId，请粘贴完整批次链接' }
      }
      if (ids.length > 1) {
        return { id: '', error: '链接中包含多个批次号，请只保留一个' }
      }
      const id = String(ids[0] || '').trim()
      if (!/^\d+$/.test(id)) {
        return { id: '', error: '批次号格式不正确' }
      }
      if (!this.isSignedLongDecimal(id)) {
        return { id: '', error: '批次号超出有效范围（需为正的 64 位整数）' }
      }
      return { id, error: '' }
    },
    isSignedLongDecimal(text) {
      const s = String(text || '').replace(/^0+(?=\d)/, '')
      if (!/^\d+$/.test(s)) return false
      if (s.length < 19) return true
      if (s.length > 19) return false
      return s <= '9223372036854775807'
    },
    async openBatch() {
      if (this.busy || !this.isDesktop) return
      const parsed = this.parseBatchId(this.batchIdInput)
      if (!parsed.id) {
        this.resumeError = parsed.error
        return
      }
      this.busy = true
      this.resumeError = ''
      try {
        await this.loadBatch(parsed.id, 1)
        this.batchIdInput = ''
        this.errorText = ''
      } catch (e) {
        this.resumeError = e.msg || '打开批次失败，请稍后重试'
      } finally {
        this.busy = false
      }
    },
    copyBatchLink() {
      if (!this.batch) return
      const url = `${location.origin}${location.pathname}#/pages/bill/batch?batchId=${this.batch.id}`
      uni.setClipboardData({ data: url, success: () => uni.showToast({ title: '批次链接已复制', icon: 'none' }) })
    },
    async prevPage() {
      if (this.pageNo <= 1 || this.busy) return
      this.pageNo -= 1
      await this.loadBatch()
    },
    async nextPage() {
      if ((this.batch.rows || []).length < this.pageSize || this.busy) return
      this.pageNo += 1
      await this.loadBatch()
    },
    categoryOptions(row) {
      return this.categories.filter((c) => c.type === row.direction && c.status !== 1)
    },
    categoryLabels(row) {
      return ['未选择', ...this.categoryOptions(row).map((c) => c.name)]
    },
    categoryIndex(row) {
      const idx = this.categoryOptions(row).findIndex((c) => String(c.id) === String(row.categoryId))
      return idx < 0 ? 0 : idx + 1
    },
    categoryName(row) {
      const c = this.categoryOptions(row).find((x) => String(x.id) === String(row.categoryId))
      return c ? c.name : '选择分类'
    },
    walletIndex(row) {
      const idx = this.wallets.findIndex((w) => String(w.id) === String(row.walletId))
      return idx < 0 ? 0 : idx
    },
    walletName(row) {
      const w = this.wallets.find((x) => String(x.id) === String(row.walletId))
      return w ? w.name : '选择钱包'
    },
    async onCategory(row, e) {
      const idx = Number(e.detail.value)
      const c = idx > 0 ? this.categoryOptions(row)[idx - 1] : null
      await this.saveRow(row, c ? c.id : null, row.walletId)
    },
    async onWallet(row, e) {
      const idx = Number(e.detail.value)
      const w = this.wallets[idx]
      await this.saveRow(row, row.categoryId, w ? w.id : null)
    },
    async saveRow(row, categoryId, walletId) {
      if (this.busy || !this.batch) return
      this.busy = true
      this.errorText = ''
      try {
        const res = await updateBillBatchRow({
          batchId: this.batch.id,
          rowId: row.id,
          expectedVersion: this.batch.version,
          categoryId,
          walletId,
        })
        this.batch = res
        this.externalSelections = {}
      } catch (e) {
        this.errorText = e.msg || '保存失败'
        if (e.code && String(e.msg || '').includes('版本')) await this.loadBatch()
      } finally {
        this.busy = false
      }
    },
    isExternalRow(row) {
      return !!row && row.reasonCode === 'EXTERNAL_PAYMENT_CONFIRM'
    },
    needsWalletConfirm(row) {
      return !!row && !this.isExternalRow(row) && row.status === 1
        && !!row.warningText && row.warningText.includes('多个钱包')
    },
    toggleExternal(row) {
      if (this.busy || !this.batch || this.batch.status === 1
          || !row || (!this.isExternalRow(row) && !this.needsWalletConfirm(row))) return
      if (!row.categoryId || !row.walletId) {
        uni.showToast({ title: '请先选择分类和钱包', icon: 'none' })
        return
      }
      const key = String(row.rowNo)
      const next = { ...this.externalSelections }
      if (next[key]) {
        delete next[key]
      } else {
        next[key] = {
          rowNo: row.rowNo,
          categoryId: row.categoryId,
          walletId: row.walletId,
          kind: this.isExternalRow(row) ? 'external' : 'wallet',
          version: this.batch.version,
        }
      }
      this.externalSelections = next
    },
    async confirm() {
      if (this.busy || !this.batch) return
      if (this.submitUncertain) {
        this.errorText = '提交结果尚未确认，请先点「刷新预览/回执」核对，确认前不要再次提交。'
        return
      }
      const selections = this.externalSelectionList
      if (Object.keys(this.externalSelections).length !== selections.length) {
        this.externalSelections = {}
        this.errorText = '批次内容已变化，请重新确认对外支出/钱包行'
        return
      }
      const externalRows = selections.filter((item) => item.kind === 'external')
      const walletRows = selections.filter((item) => item.kind === 'wallet')
      const snapshot = {
        batchId: this.batch.id,
        expectedVersion: this.batch.version,
        contentHash: this.batch.contentHash,
        readyRows: this.batch.readyRows || 0,
      }
      const total = snapshot.readyRows + externalRows.length
      if (!total) return
      const externalText = externalRows.length
        ? `；另勾选 ${externalRows.length} 笔可确认微信转账`
        : ''
      const walletText = walletRows.length
        ? `；其中 ${walletRows.length} 行已确认使用所选钱包`
        : ''
      const ok = await new Promise((resolve) => {
        uni.showModal({
          title: '确认提交',
          content: `将提交当前版本 ${snapshot.expectedVersion} 的 ${snapshot.readyRows} 行 READY 账单`
            + externalText + walletText
            + '。未勾选的可确认转账/未解决歧义行不会写入；服务端仍逐行核验，READY 不保证全部成功。',
          success: (r) => resolve(r.confirm),
        })
      })
      if (!ok) return
      if (!this.batch
          || String(this.batch.id) !== String(snapshot.batchId)
          || Number(this.batch.version) !== Number(snapshot.expectedVersion)
          || String(this.batch.contentHash) !== String(snapshot.contentHash)) {
        this.externalSelections = {}
        this.errorText = '批次已变化，请重新预览并确认'
        return
      }
      // 锁定本次实际发送时所在的桌面条件：响应回来前窗口可能已缩窄，不能按当前 isDesktop 改走小屏旧分支
      const desktopAtSubmit = this.isDesktop
      this.busy = true
      this.errorText = ''
      try {
        this.batch = await confirmBillBatch({
          batchId: snapshot.batchId,
          expectedVersion: snapshot.expectedVersion,
          contentHash: snapshot.contentHash,
          externalExpenseRows: externalRows.map((item) => ({
            rowNo: item.rowNo,
            categoryId: item.categoryId,
            walletId: item.walletId,
          })),
          confirmedWalletRows: walletRows.map((item) => ({
            rowNo: item.rowNo,
            categoryId: item.categoryId,
            walletId: item.walletId,
          })),
        })
        this.externalSelections = {}
        this.submitUncertain = false
        this.submitStateText = ''
        uni.showToast({ title: '提交完成', icon: 'success' })
      } catch (e) {
        this.errorText = (e && e.msg) || '提交失败'
        if (!desktopAtSubmit) {
          // 保留既有小屏行为：仅版本冲突自动刷新，其余仍由用户手动刷新
          if (e && e.code && String((e && e.msg) || '').includes('版本')) await this.loadBatch()
        } else if (Number(e && e.code) === 401) {
          // 登录失效：请求层已清理会话并跳转；认证失败不代表提交结果未知，不锁定确认
          this.submitUncertain = false
          this.submitStateText = '登录状态已变化；请重新进入后再核对回执，不要重复提交。'
        } else if (this.isConfirmResultUncertain(e)) {
          // 网络/超时/5xx/不可解析：结果不可证明，先禁用确认并突出刷新回执
          this.submitUncertain = true
          this.submitStateText = '提交结果未确认；请先点「刷新预览/回执」核对，确认前不要再次提交。'
          try {
            await this.loadBatch(snapshot.batchId)
          } catch (refreshError) {
            this.submitStateText = '提交结果未确认，刷新回执也失败；请先点「刷新预览/回执」重试，确认前不要再次提交。'
          }
        } else {
          // 明确业务拒绝（含版本/内容过期冲突）：事务未提交，保留刷新预览与人工重新确认
          this.submitUncertain = false
          this.submitStateText = ''
          if (this.isConfirmStaleConflict(e)) {
            try {
              await this.loadBatch(snapshot.batchId)
            } catch (refreshError) {
              // 刷新失败时保留原拒绝提示，用户仍可手动点「刷新预览/回执」
            }
          }
        }
      } finally {
        this.busy = false
      }
    },
    // 仅把网络/超时/全部 5xx/不可解析这类“无法证明是否已提交”的失败视为未知；
    // 明确业务错误码与 401 有单独处理，避免把已回滚的拒绝永久锁住确认。
    // 非数字码只有发布版 request.js 已证实的发送前受控拒绝可判定 POST 未发出；其余无可用错误码一律按未知。
    isConfirmResultUncertain(error) {
      const code = error && error.code
      if (typeof code === 'number' && Number.isFinite(code)) {
        if (code < 0) return true
        if (code >= 500 && code <= 599) return true
        // 拒绝路径出现成功码说明响应形状不可用，不能据此判定未提交
        if (code === 0) return true
        return false
      }
      if (typeof code === 'string') {
        return PRE_SEND_CONTROL_CODES.indexOf(code) < 0
      }
      return true
    },
    isConfirmStaleConflict(error) {
      const code = Number(error && error.code)
      return code === BATCH_VERSION_STALE_CODE || code === BATCH_HASH_STALE_CODE
    },
    statusName(status) {
      if (status === 1) return '可提交'
      if (status === 2) return '不导入'
      return this.isDesktop ? '待核' : '待处理'
    },
    formatAmount(v) {
      if (v === null || v === undefined || v === '') return '0.00'
      return String(v)
    },
  },
}
</script>

<style scoped>
.batch-page { min-height: 100vh; padding: 30rpx; background: var(--bg); }
.header-card, .resume-card, .summary-card, .rows-card { background: var(--surface); border-radius: var(--radius-lg); padding: 30rpx; margin-bottom: 24rpx; }
/* 继续核对只在宽屏普通浏览器出现；窄屏与已安装 PWA 仍走原有批次链接 */
.resume-card { display: none; }
.header-title, .card-title { font-size: 34rpx; font-weight: 600; color: var(--text-primary); }
.header-desc, .hint { margin-top: 10rpx; font-size: 23rpx; color: var(--text-tertiary); line-height: 1.6; }
.ledger-line { margin-top: 18rpx; font-size: 26rpx; color: var(--text-secondary); }
.ledger-warn { color: var(--color-warning-700); }
.resume-desc { margin-top: 10rpx; font-size: 23rpx; color: var(--text-tertiary); line-height: 1.6; }
.resume-row { display: flex; align-items: center; gap: 16rpx; margin-top: 16rpx; }
.resume-input { min-width: 0; padding: 12rpx 16rpx; background: var(--color-primary-50); border-radius: var(--radius-sm); }
.field { display: flex; align-items: center; padding: 20rpx 0; border-bottom: 1rpx solid var(--border); }
.label { width: 190rpx; font-size: 27rpx; color: var(--text-primary); }
.input { flex: 1; font-size: 27rpx; color: var(--text-primary); }
.upload-row { display: flex; align-items: center; gap: 16rpx; margin-top: 20rpx; }
.file-name { flex: 1; font-size: 24rpx; color: var(--text-secondary); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.file-btn, .pager-btn { font-size: 24rpx; line-height: 60rpx; padding: 0 18rpx; background: var(--color-primary-50); color: var(--color-primary-600); border-radius: var(--radius-sm); }
/* 提交结果未确认时，把「刷新预览/回执」作为唯一可继续核对的操作突出显示 */
.refresh-urgent { background: var(--color-warning-100); color: var(--color-warning-700); box-shadow: inset 0 0 0 2rpx var(--color-warning-500); }
.primary-btn, .confirm-btn { margin-top: 24rpx; min-height: 88rpx; line-height: 88rpx; background: var(--color-primary-500); color: var(--text-inverse); border-radius: var(--radius-md); font-size: 30rpx; }
.primary-btn[disabled], .confirm-btn[disabled], .file-btn[disabled], .pager-btn[disabled] { opacity: .5; }
.error { margin-top: 16rpx; color: var(--color-danger-500); font-size: 24rpx; line-height: 1.5; }
.batch-error { margin-top: 12rpx; }
.batch-state { margin-top: 12rpx; padding: 14rpx 16rpx; border-radius: var(--radius-sm); font-size: 24rpx; line-height: 1.5; }
.state-ok { background: var(--color-success-100); color: var(--color-success-600); }
.state-warn { background: var(--color-warning-100); color: var(--color-warning-700); }
.summary-title, .rows-title { font-size: 30rpx; font-weight: 600; color: var(--text-primary); }
.summary-grid { display: flex; margin-top: 18rpx; }
.summary-item { flex: 1; text-align: center; }
.num { display: block; font-size: 34rpx; font-weight: 600; color: var(--text-primary); }
.lbl { display: block; margin-top: 4rpx; font-size: 22rpx; color: var(--text-tertiary); }
.amount-line, .expire-line { margin-top: 12rpx; font-size: 24rpx; color: var(--text-secondary); }
.summary-actions { display: flex; gap: 16rpx; margin-top: 16rpx; }
.rows-head { display: flex; justify-content: space-between; align-items: center; }
.rows-page { font-size: 24rpx; color: var(--text-tertiary); }
.empty { padding: 40rpx 0; text-align: center; color: var(--text-tertiary); font-size: 24rpx; }
  .row-card { margin-top: 18rpx; padding: 20rpx 0; border-bottom: 1rpx solid var(--border); }
.row-top { display: flex; align-items: center; gap: 12rpx; }
.row-no { font-size: 24rpx; color: var(--text-tertiary); }
.row-amount { flex: 1; font-size: 30rpx; font-weight: 600; color: var(--text-primary); }
.row-status { font-size: 22rpx; padding: 4rpx 14rpx; border-radius: var(--radius-full); }
.status-0 { background: var(--color-warning-100); color: var(--color-warning-700); }
.status-1 { background: var(--color-success-100); color: var(--color-success-600); }
.status-2 { background: var(--color-secondary-100); color: var(--text-secondary); }
.row-meta, .row-reason, .row-bill, .row-warning { margin-top: 8rpx; font-size: 24rpx; color: var(--text-secondary); line-height: 1.5; }
.row-reason { color: var(--color-warning-700); }
.row-warning { color: var(--color-warning-700); }
.row-bill { color: var(--color-success-600); }
.row-map { display: flex; gap: 16rpx; margin-top: 12rpx; }
.row-map picker { flex: 1; }
.external-confirm { display: flex; align-items: center; gap: 12rpx; margin-top: 12rpx; padding: 12rpx 16rpx; border: 1rpx solid var(--color-primary-300); border-radius: var(--radius-sm); color: var(--color-primary-600); font-size: 24rpx; }
.external-confirm.checked { background: var(--color-primary-50); border-color: var(--color-primary-500); }
.external-check { width: 34rpx; height: 34rpx; line-height: 34rpx; text-align: center; border: 1rpx solid currentColor; border-radius: 50%; font-size: 22rpx; }
.row-hint { margin-top: 8rpx; font-size: 22rpx; color: var(--text-tertiary); }
.picker { padding: 14rpx 16rpx; background: var(--color-primary-50); border-radius: var(--radius-sm); font-size: 24rpx; color: var(--color-primary-600); }
.pager { display: flex; gap: 16rpx; margin-top: 20rpx; }
.receipt { margin-top: 20rpx; padding: 18rpx; background: var(--color-success-100); border-radius: var(--radius-sm); }
.receipt-title { font-size: 24rpx; color: var(--color-success-600); }
.receipt-text { display: block; margin-top: 8rpx; font-size: 22rpx; color: var(--text-secondary); word-break: break-all; }
.row-table-head { display: none; }

/* #ifdef H5 */
/*
 * 桌面宽度（普通浏览器 + 精细指针）从 1100 起统一展示「继续核对」；
 * 已安装 PWA、iOS 主屏幕与窄屏仍走原有批次链接。
 * 新建态：上传与续办同屏并列；宽度不足时紧凑上下堆叠。
 * 已有批次：1100 起摘要居上，宽度充足时草稿行按列对齐。
 * align-content:start 防止 min-height 页面把 auto 行拉伸成大片空白。
 */
@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  html:not(.bl-ios-standalone) .batch-page {
    max-width: 1000px;
    margin: 0 auto;
    padding: 24px;
  }
  html:not(.bl-ios-standalone) .batch-page > .resume-card {
    display: block;
  }
  html:not(.bl-ios-standalone) .batch-page.batch-page--new {
    max-width: 1280px;
    display: grid;
    grid-template-columns: minmax(0, 1fr);
    gap: 12px;
    align-items: start;
    align-content: start;
  }
  html:not(.bl-ios-standalone) .batch-page.batch-page--new > .header-card,
  html:not(.bl-ios-standalone) .batch-page.batch-page--new > .resume-card {
    margin-bottom: 0;
  }
}
@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1200px) {
  html:not(.bl-ios-standalone) .batch-page.batch-page--new {
    grid-template-columns: minmax(0, 1fr) minmax(320px, 400px);
    gap: 20px;
    align-items: start;
    align-content: start;
  }
}
@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  html.bl-desktop-mode .batch-layout {
    box-sizing: border-box;
    padding-left: var(--bl-desktop-nav-width, 216px);
  }
  html:not(.bl-ios-standalone) .batch-page.batch-page--loaded {
    max-width: 1280px;
    display: grid;
    grid-template-columns: minmax(0, 1fr);
    gap: 20px;
    align-items: start;
    align-content: start;
  }
  html:not(.bl-ios-standalone) .batch-page.batch-page--loaded > .resume-card,
  html:not(.bl-ios-standalone) .batch-page.batch-page--loaded > .summary-card {
    margin-bottom: 0;
  }
  html:not(.bl-ios-standalone) .batch-page.batch-page--loaded > .resume-card {
    grid-column: 1;
  }
  html:not(.bl-ios-standalone) .batch-page.batch-page--loaded > .summary-card {
    display: grid;
    grid-template-columns: minmax(240px, 1fr) auto;
    column-gap: 24px;
    align-items: start;
  }
  html:not(.bl-ios-standalone) .batch-page.batch-page--loaded > .summary-card > .summary-title,
  html:not(.bl-ios-standalone) .batch-page.batch-page--loaded > .summary-card > .ledger-line,
  html:not(.bl-ios-standalone) .batch-page.batch-page--loaded > .summary-card > .batch-error,
  html:not(.bl-ios-standalone) .batch-page.batch-page--loaded > .summary-card > .batch-state,
  html:not(.bl-ios-standalone) .batch-page.batch-page--loaded > .summary-card > .amount-line,
  html:not(.bl-ios-standalone) .batch-page.batch-page--loaded > .summary-card > .expire-line,
  html:not(.bl-ios-standalone) .batch-page.batch-page--loaded > .summary-card > .hint {
    grid-column: 1 / -1;
    overflow-wrap: anywhere;
  }
  html:not(.bl-ios-standalone) .batch-page.batch-page--loaded > .summary-card > .summary-grid {
    grid-column: 2;
    grid-row: 2;
    min-width: 320px;
    margin-top: 0;
  }
  html:not(.bl-ios-standalone) .batch-page.batch-page--loaded > .summary-card > .summary-title {
    grid-column: 1;
    grid-row: 1;
  }
  html:not(.bl-ios-standalone) .batch-page.batch-page--loaded > .summary-card > .ledger-line {
    grid-column: 1;
    grid-row: 2;
    margin-top: 6px;
  }
  html:not(.bl-ios-standalone) .batch-page.batch-page--loaded > .rows-card {
    grid-column: 1;
    margin-bottom: 0;
  }
  html:not(.bl-ios-standalone) .batch-page--loaded .row-table-head,
  html:not(.bl-ios-standalone) .batch-page--loaded .row-card {
    display: grid;
    grid-template-columns: minmax(0, 1fr) 104px 128px 128px 78px;
    column-gap: 12px;
    align-items: center;
    box-sizing: border-box;
  }
  html:not(.bl-ios-standalone) .batch-page--loaded .row-table-head {
    margin-top: 12px;
    padding: 10px 12px;
    border-bottom: 1px solid var(--border);
    background: var(--surface);
    color: var(--text-secondary);
    font-size: var(--pc-font-caption);
    font-weight: 600;
  }
  html:not(.bl-ios-standalone) .batch-page--loaded .row-card {
    grid-template-rows: auto auto;
    margin-top: 0;
    padding: 10px 12px;
    border: 0;
    border-bottom: 1px solid var(--border);
  }
  html:not(.bl-ios-standalone) .batch-page--loaded .row-meta { grid-column: 1; grid-row: 1; min-width: 0; margin-top: 0; overflow-wrap: anywhere; }
  html:not(.bl-ios-standalone) .batch-page--loaded .row-top { display: contents; }
  html:not(.bl-ios-standalone) .batch-page--loaded .row-amount { flex: none; min-width: 0; font-variant-numeric: tabular-nums; text-align: right; white-space: nowrap; }
  html:not(.bl-ios-standalone) .batch-page--loaded .row-amount { grid-column: 2; grid-row: 1; justify-self: stretch; }
  html:not(.bl-ios-standalone) .batch-page--loaded .row-table-head .table-amount { grid-column: 2; text-align: right; justify-self: stretch; }
  html:not(.bl-ios-standalone) .batch-page--loaded .row-status--desktop { grid-column: 5; grid-row: 1; justify-self: start; }
  html:not(.bl-ios-standalone) .batch-page--loaded .row-map { display: contents; }
  html:not(.bl-ios-standalone) .batch-page--loaded .row-map uni-picker { display: block; grid-row: 1; min-width: 0; }
  html:not(.bl-ios-standalone) .batch-page--loaded .row-map uni-picker:first-child { grid-column: 3; }
  html:not(.bl-ios-standalone) .batch-page--loaded .row-map uni-picker:nth-child(2) { grid-column: 4; }
  html:not(.bl-ios-standalone) .batch-page--loaded .row-map--excluded { display: contents; color: var(--text-tertiary); }
  html:not(.bl-ios-standalone) .batch-page--loaded .row-map--excluded > text:first-child { grid-column: 3; grid-row: 1; }
  html:not(.bl-ios-standalone) .batch-page--loaded .row-map--excluded > text:nth-child(2) { grid-column: 4; grid-row: 1; }
  html:not(.bl-ios-standalone) .batch-page--loaded .row-status { grid-column: 5; grid-row: 1; justify-self: start; }
  html:not(.bl-ios-standalone) .batch-page--loaded .row-reason,
  html:not(.bl-ios-standalone) .batch-page--loaded .row-warning,
  html:not(.bl-ios-standalone) .batch-page--loaded .external-confirm,
  html:not(.bl-ios-standalone) .batch-page--loaded .row-hint,
  html:not(.bl-ios-standalone) .batch-page--loaded .row-bill {
    grid-column: 1 / -1;
    overflow-wrap: anywhere;
  }
  html:not(.bl-ios-standalone) .batch-page--loaded .external-confirm { margin-top: 8px; }
  html:not(.bl-ios-standalone) .batch-page--loaded .row-map .picker {
    display: flex; align-items: center; justify-content: space-between; gap: 6px;
    box-sizing: border-box; width: 100%; height: 32px; min-height: 32px;
    padding: 0 8px; overflow: hidden; border: 1px solid var(--border);
    border-radius: var(--radius-sm); background: var(--surface);
    color: var(--text-secondary); font-size: var(--pc-font-body); white-space: nowrap;
  }
  html:not(.bl-ios-standalone) .batch-page--loaded .picker-caret { flex: none; color: var(--text-tertiary); }
  html:not(.bl-ios-standalone) .batch-page--loaded .row-map uni-picker { width: 128px; max-width: 128px; }
  html:not(.bl-ios-standalone) .batch-page--loaded .row-map--excluded > text { padding-left: 8px; }
  html:not(.bl-ios-standalone) .batch-page--loaded .summary-actions {
    grid-column: 2; grid-row: 1; justify-content: flex-end; gap: 8px; margin-top: 0;
  }
  html:not(.bl-ios-standalone) .batch-page--loaded .summary-actions .pager-btn {
    flex: none; margin: 0; padding: 0 12px; line-height: 36px; white-space: nowrap;
  }
  html:not(.bl-ios-standalone) .batch-page--loaded .resume-desc { margin-top: 6px; }
  html:not(.bl-ios-standalone) .batch-page--loaded .resume-row { gap: 10px; margin-top: 10px; }
  html:not(.bl-ios-standalone) .batch-page--loaded .resume-input { flex: 0 1 420px; }
  html:not(.bl-ios-standalone) .batch-page--loaded .resume-row .file-btn { flex: none; margin: 0; }
  html:not(.bl-ios-standalone) .batch-page--loaded .summary-card {
    padding: 18px 22px;
    border-radius: var(--radius-md);
  }
  html:not(.bl-ios-standalone) .batch-page--loaded .summary-title { font-size: var(--pc-font-card-title); }
  html:not(.bl-ios-standalone) .batch-page--loaded .ledger-line,
  html:not(.bl-ios-standalone) .batch-page--loaded .amount-line,
  html:not(.bl-ios-standalone) .batch-page--loaded .expire-line,
  html:not(.bl-ios-standalone) .batch-page--loaded .hint { margin-top: 6px; font-size: var(--pc-font-caption); }
  html:not(.bl-ios-standalone) .batch-page--loaded .summary-grid { min-width: 0; gap: 12px; }
  html:not(.bl-ios-standalone) .batch-page--loaded .summary-item { text-align: right; }
  html:not(.bl-ios-standalone) .batch-page--loaded .summary-item .num { display: inline; font-size: var(--pc-font-emphasis); }
  html:not(.bl-ios-standalone) .batch-page--loaded .summary-item .lbl { display: inline; margin: 0 0 0 5px; font-size: var(--pc-font-caption); }
  html:not(.bl-ios-standalone) .batch-page--loaded .rows-card { padding: 18px 22px; }
  html:not(.bl-ios-standalone) .batch-page--loaded .rows-card { display: grid; grid-template-columns: 1fr auto; align-items: center; }
  html:not(.bl-ios-standalone) .batch-page--loaded .rows-card > .rows-head,
  html:not(.bl-ios-standalone) .batch-page--loaded .rows-card > .row-table-head,
  html:not(.bl-ios-standalone) .batch-page--loaded .rows-card > .row-card,
  html:not(.bl-ios-standalone) .batch-page--loaded .rows-card > .empty,
  html:not(.bl-ios-standalone) .batch-page--loaded .rows-card > .receipt,
  html:not(.bl-ios-standalone) .batch-page--loaded .rows-card > .hint { grid-column: 1 / -1; }
  html:not(.bl-ios-standalone) .batch-page--loaded .pager { grid-column: 1; grid-row: 100; gap: 8px; margin-top: 12px; }
  html:not(.bl-ios-standalone) .batch-page--loaded .confirm-btn {
    grid-column: 2; grid-row: 100; justify-self: end; width: auto; min-height: 36px;
    margin: 12px 0 0; padding: 0 18px; line-height: 36px; font-size: var(--pc-font-body);
  }
  html:not(.bl-ios-standalone) .batch-page--loaded .pager-btn { margin: 0; }
}
@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) and (max-width: 1199px) {
  html:not(.bl-ios-standalone) .batch-page--loaded .row-table-head,
  html:not(.bl-ios-standalone) .batch-page--loaded .row-card {
    grid-template-columns: minmax(0, 1fr) 96px 120px 120px 72px;
    column-gap: 8px; padding-left: 8px; padding-right: 8px;
  }
  html:not(.bl-ios-standalone) .batch-page--loaded .row-map uni-picker { width: 120px; max-width: 120px; }
}
/* #endif */
@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  /* PC 二级页字阶（2026-12-09） */
  .header-title, .card-title, .summary-title, .rows-title { font-size: var(--pc-font-card-title); }
  .header-desc, .resume-desc { font-size: var(--pc-font-caption); }
  .label, .input { font-size: var(--pc-font-body); }
  .primary-btn { font-size: var(--pc-font-body); }
  .row-amount { font-size: var(--pc-font-card-title); }
  .row-status, .row-hint, .receipt-text { font-size: var(--pc-font-caption); }
}
</style>
