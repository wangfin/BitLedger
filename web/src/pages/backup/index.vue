<template>
  <view class="backup-page">
    <!-- 宽屏普通浏览器复用固定左栏；数据备份归「我的」，切换只跳原有 tab，不改导入导出流程 -->
    <desktop-tab-nav active="mine" />
    <view class="card">
      <view class="card-title">数据备份</view>
      <view class="card-sub">导出当前账本的全部数据（含附件）为 ZIP 备份文件</view>
      <view class="cur-ledger">
        当前账本：<text class="ledger-name">{{ currentLedgerName }}</text>
      </view>
      <button class="btn-primary bl-press-scale" :loading="exporting" :disabled="!currentLedgerId" @tap="onExport" hover-class="button-hover bl-press-touch">
        导出备份
      </button>
      <view v-if="!currentLedgerId" class="tip">请先在「账本」页选择或创建账本</view>
    </view>

    <view class="card">
      <view class="card-title">数据恢复</view>
      <view class="card-sub">支持 v1 JSON / v2 ZIP 备份；仅支持导入到<b>新账本</b>，请先新建一个空账本作为恢复目标</view>
      <view class="btn-group">
        <button class="btn-plain bl-press-fade" @tap="onNewLedger" hover-class="button-hover bl-press-touch">+ 新建空账本</button>
        <button class="btn-plain bl-press-fade" :loading="importing" @tap="onPickFile" hover-class="button-hover bl-press-touch">选择备份文件</button>
      </view>
      <view v-if="targetLedgerId" class="cur-ledger">
        恢复目标：<text class="ledger-name">{{ targetLedgerName }}</text>
      </view>
    </view>

    <!-- 预览结果 -->
    <view v-if="preview" class="card">
      <view class="card-title">导入预览</view>
      <view class="preview-sub">源账本：{{ preview.sourceLedgerName }}（版本 {{ preview.version }}）</view>
      <view class="row">
        <view class="row-label">钱包</view><view class="row-val">{{ preview.wallets }}</view>
        <view class="row-label">分类</view><view class="row-val">{{ preview.categories }}</view>
        <view class="row-label">账单</view><view class="row-val">{{ preview.bills }}</view>
      </view>
      <view class="row">
        <view class="row-label">预算</view><view class="row-val">{{ preview.budgets }}</view>
        <view class="row-label">标签</view><view class="row-val">{{ preview.tags }}</view>
        <view class="row-label">关联</view><view class="row-val">{{ preview.billTags }}</view>
      </view>
      <view class="row">
        <view class="row-label">关键词</view><view class="row-val">{{ preview.categoryKeywords }}</view>
        <view class="row-label">周期</view><view class="row-val">{{ preview.recurringRules }}</view>
        <view class="row-label">愿望</view><view class="row-val">{{ preview.wishlists }}</view>
      </view>
      <view class="row" v-if="preview.attachments > 0">
        <view class="row-label">附件</view><view class="row-val">{{ preview.attachments }}</view>
      </view>
      <view class="row" v-if="preview.dashboardCards > 0">
        <view class="row-label">卡片</view><view class="row-val">{{ preview.dashboardCards }}</view>
      </view>
      <view class="tip warn">
        仅支持导入到<b>新建空账本</b>：目标账本已存在任何数据（钱包/分类/账单/预算/标签/关联/关键词/周期/愿望/附件）将被拒绝；同一账本不允许二次导入。
      </view>
      <view v-if="!targetLedgerId" class="tip warn">请先新建一个目标账本后再确认导入</view>
      <button class="btn-primary bl-press-fade" :loading="importing" :disabled="!targetLedgerId" @tap="onConfirmImport" hover-class="button-hover bl-press-touch">
        确认导入
      </button>
    </view>

    <!-- 无账本提示 -->
    <view v-if="showNoLedger" class="tip center">当前没有可用账本，请先在「账本」页创建</view>
  </view>
</template>

<script>
import { useLedgerStore } from '@/store/ledger'
import { createLedger } from '@/api/ledger'
import { handleError } from '@/utils/error'
import { exportBackup, previewImport, importBackup } from '@/api/backup'
import DesktopTabNav from '@/components/DesktopTabNav.vue'

export default {
  name: 'BackupIndex',
  components: { DesktopTabNav },
  data() {
    return {
      exporting: false,
      importing: false,
      targetLedgerId: null,
      targetLedgerName: '',
      preview: null,
      fileForImport: null,
      showNoLedger: false,
    }
  },
  computed: {
    currentLedgerId() {
      return this.ledgerStore.currentLedgerId
    },
    currentLedgerName() {
      return (this.ledgerStore.currentLedger && this.ledgerStore.currentLedger.name) || ''
    },
  },
  created() {
    this.ledgerStore = useLedgerStore()
  },
  onShow() {
    this.loadLedgers()
  },
  methods: {
    async loadLedgers() {
      try {
        await this.ledgerStore.loadLedgerList()
        if (this.ledgerStore.ledgerList.length === 0) {
          this.showNoLedger = true
        }
      } catch (err) {
        handleError(err)
      }
    },
    // 导出当前账本
    onExport() {
      if (!this.currentLedgerId) {
        handleError({ code: -1, msg: '请先选择账本' })
        return
      }
      this.exporting = true
      uni.showLoading({ title: '导出中...' })
      exportBackup(this.currentLedgerId)
        .then((res) => {
          // res 为 application/zip Blob（新契约）；兼容历史 { blob } 结构
          const blob = res && res.blob ? res.blob : res
          if (blob && typeof URL.createObjectURL === 'function') {
            const url = URL.createObjectURL(blob)
            const a = document.createElement('a')
            a.href = url
            a.download = `bitledger备份_${this.currentLedgerName || '账本'}_${Date.now()}.zip`
            document.body.appendChild(a)
            a.click()
            document.body.removeChild(a)
            setTimeout(() => URL.revokeObjectURL(url), 1000)
            uni.showToast({ title: '导出成功', icon: 'success' })
          } else {
            handleError({ code: -1, msg: '导出失败' })
          }
        })
        .catch(handleError)
        .finally(() => {
          uni.hideLoading()
          this.exporting = false
        })
    },
    // 新建空账本作为恢复目标（按决策：仅导入到新账本）
    async onNewLedger() {
      uni.showModal({
        title: '新建空账本',
        editable: true,
        placeholderText: '请输入账本名称',
        success: async (res) => {
          if (!res.confirm) return
          const name = (res.content || '').trim()
          if (!name) {
            handleError({ code: -1, msg: '账本名称不能为空' })
            return
          }
          try {
            const id = await createLedger({ name })
            this.targetLedgerId = id
            this.targetLedgerName = name
            // 刷新账本列表到 store
            await this.ledgerStore.loadLedgerList()
            uni.showToast({ title: '账本已创建', icon: 'success' })
          } catch (err) {
            handleError(err)
          }
        },
      })
    },
    // 选择备份文件 → 预览（允许 v1 .json 与 v2 .zip）
    onPickFile() {
      const input = document.createElement('input')
      input.type = 'file'
      input.accept = '.json,.zip'
      input.onchange = () => {
        const file = input.files && input.files[0]
        if (!file) return
        this.doPreview(file)
      }
      input.click()
    },
    async doPreview(file) {
      uni.showLoading({ title: '解析中...' })
      try {
        const res = await previewImport(file, this.targetLedgerId || this.currentLedgerId)
        this.preview = res || {}
        this.fileForImport = file
      } catch (err) {
        handleError(err)
      } finally {
        uni.hideLoading()
      }
    },
    // 确认导入到目标账本
    async onConfirmImport() {
      if (this.importing || !this.fileForImport) return
      if (!this.targetLedgerId) {
        handleError({ code: -1, msg: '请先新建目标账本' })
        return
      }
      this.importing = true
      uni.showLoading({ title: '导入中...' })
      try {
        const res = await importBackup(this.fileForImport, this.targetLedgerId)
        const parts = [
          `账单${res.bills}条(${res.billsSkipped}跳过)`,
          `钱包${res.wallets}个(${res.walletsSkipped}复用)`,
          `分类${res.categories}个(${res.categoriesSkipped}复用)`,
          `标签${res.tags}个(${res.tagsSkipped}复用)`,
        ]
        if (res.attachments > 0 || res.attachmentsSkipped > 0) {
          parts.push(`附件${res.attachments}个(${res.attachmentsSkipped}跳过)`)
        }
        if (res.dashboardCards > 0) {
          parts.push(`卡片${res.dashboardCards}个`)
        }
        const msg = parts.join('\n')
        uni.showModal({
          title: '导入完成',
          content: msg,
          showCancel: false,
        })
        this.fileForImport = null
        this.preview = null
      } catch (err) {
        handleError(err)
      } finally {
        uni.hideLoading()
        this.importing = false
      }
    },
  },
}
</script>

<style scoped>
.backup-page {
  min-height: 100vh;
  padding: 24rpx;
  background: var(--bg);
}
.card {
  background: var(--surface);
  border-radius: 16rpx;
  padding: 30rpx;
  margin-bottom: 24rpx;
}
.card-title {
  font-size: 34rpx;
  font-weight: bold;
  color: var(--text-primary);
}
.card-sub {
  font-size: 26rpx;
  color: var(--text-tertiary);
  margin-top: 10rpx;
  line-height: 1.5;
}
.cur-ledger {
  margin-top: 20rpx;
  font-size: 26rpx;
  color: var(--text-secondary);
}
.ledger-name {
  color: var(--color-primary-500);
  font-weight: bold;
}
.btn-primary {
  margin-top: 24rpx;
  background: var(--color-primary-500);
  color: var(--text-inverse);
  border-radius: 12rpx;
  font-size: 30rpx;
}
.btn-group {
  display: flex;
  gap: 20rpx;
  margin-top: 24rpx;
}
.btn-plain {
  flex: 1;
  background: #f0f6ff;
  color: var(--color-primary-500);
  border-radius: 12rpx;
  font-size: 28rpx;
}
.tip {
  margin-top: 16rpx;
  font-size: 24rpx;
  color: var(--text-tertiary);
}
.tip.center {
  text-align: center;
}
.tip.warn {
  color: #fa8c16;
}
.preview-sub {
  font-size: 26rpx;
  color: var(--text-secondary);
  margin: 14rpx 0;
}
.row {
  display: flex;
  align-items: center;
  padding: 10rpx 0;
  border-top: 1rpx solid var(--border);
}
.row-label {
  flex: 1;
  font-size: 26rpx;
  color: var(--text-secondary);
}
.row-val {
  flex: 1;
  font-size: 26rpx;
  color: var(--text-primary);
  text-align: center;
}

/* #ifdef H5 */
/* 宽屏普通浏览器：备份/恢复按内容限宽居中；导出、恢复目标与确认导入流程不变。 */
@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  html:not(.bl-ios-standalone) .backup-page {
    max-width: 820px;
    margin: 0 auto;
    padding: 24px;
  }
}
/* #endif */

@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  /* PC 二级页字阶（2026-12-09） */

.card-title { font-size: var(--pc-font-card-title); }
.card-sub, .cur-ledger, .preview-sub, .row-label, .row-val { font-size: var(--pc-font-secondary); }
.btn-primary, .btn-plain { font-size: var(--pc-font-body); }
.tip { font-size: var(--pc-font-caption); }
}

/* 宽屏普通浏览器：复用 DesktopTabNav 固定左栏，仅让本页根节点右移出左栏。 */
@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  html.bl-desktop-mode .backup-page {
    padding-left: var(--bl-desktop-nav-width, 216px);
    box-sizing: border-box;
  }
}
</style>