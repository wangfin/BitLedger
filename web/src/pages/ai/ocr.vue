<template>
  <view class="ocr-page">
    <!-- 宽屏普通浏览器复用固定左栏；AI 识图记账入口在「账单」，切换只跳原有 tab -->
    <desktop-tab-nav active="bill" />
    <!-- 无账本提示 -->
    <view v-if="!currentLedgerId" class="empty-tip">
      <text class="empty-text">请先在"我的-账本"中选择/创建账本</text>
      <view class="save-btn bl-press-scale" @tap="goLedger" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">去选账本</view>
    </view>

    <!-- 态 1 · 选择图片 -->
    <view v-else-if="stage === 'pick'" class="upload-card bl-press-fade" @tap="onChooseImage" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">
      <text class="upload-icon">＋</text>
      <text class="upload-text">点击选择支付截图</text>
      <text class="upload-sub">支持支付宝 / 微信 / 银行等支付凭证</text>
    </view>

    <!-- 态 2 · 识别中 -->
    <view v-else-if="stage === 'recognizing'" class="recognizing-box">
      <view class="loading-spinner"></view>
      <text class="recognizing-text">AI 识别中，请稍候…</text>
    </view>

    <!-- 态 3 · 预填确认表单 -->
    <view v-else class="form-wrap">
      <!-- 已选图片缩略图 -->
      <view v-if="imgSrc" class="img-preview bl-press-fade" @tap="onChooseImage" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">
        <image class="img-preview-img" :src="imgSrc" mode="aspectFill"></image>
        <text class="img-preview-tip">点击重选图片</text>
      </view>

      <!-- 识别结果提示 -->
      <view class="ocr-result-bar" :class="ocrOk ? 'ok' : 'fail'">
        <text>{{ ocrOk ? '识别成功，请核对以下信息' : '识别未成功，请手动填写' }}</text>
      </view>

      <!-- 类型切换 -->
      <view class="type-toggle">
        <view class="type-btn expense bl-press-fade" :class="{ active: form.type === 1 }" @tap="onTypeTap(1)" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">支出</view>
        <view class="type-btn income bl-press-fade" :class="{ active: form.type === 2 }" @tap="onTypeTap(2)" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">收入</view>
      </view>

      <!-- 金额 -->
      <view class="amount-box">
        <text class="amount-symbol">¥</text>
        <input
          class="amount-input"
          type="number"
          inputmode="decimal"
          pattern="[0-9]*\.?[0-9]*"
          v-model="form.amount"
          placeholder="0.00"
          placeholder-class="amount-placeholder"
          confirm-type="done"
        />
      </view>

      <!-- 分类选择（复用 add.vue 的 tab+宫格结构） -->
      <view class="section">
        <view class="section-title">分类</view>
        <view class="cat-tabs">
          <view
            v-for="cat in topCategories"
            :key="cat.id"
            class="cat-tab bl-press-fade"
            :class="{ active: currentParentId === cat.id }"
            @tap="onParentTap(cat)" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80"
          >
            <view class="cat-tab-icon">
              <category-icon :icon="cat.icon || ''" :name="cat.name" size="48rpx"/>
            </view>
            <text>{{ cat.name }}</text>
          </view>
        </view>
        <view v-if="currentSubCategories.length > 0" class="cat-grid">
          <view
            v-for="cat in currentSubCategories"
            :key="cat.id"
            class="cat-cell bl-press-fade"
            :class="{ active: form.categoryId === cat.id }"
            @tap="onCategoryTap(cat.id)" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80"
          >
            <view class="cat-cell-icon">
              <category-icon :icon="cat.icon || ''" :name="cat.name" size="48rpx"/>
            </view>
            <text>{{ cat.name }}</text>
          </view>
        </view>
        <view v-else class="cat-grid">
          <view
            v-for="cat in selectableTopCategories"
            :key="cat.id"
            class="cat-cell bl-press-fade"
            :class="{ active: form.categoryId === cat.id }"
            @tap="onCategoryTap(cat.id)" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80"
          >
            <view class="cat-cell-icon">
              <category-icon :icon="cat.icon || ''" :name="cat.name" size="48rpx"/>
            </view>
            <text>{{ cat.name }}</text>
          </view>
        </view>
      </view>

      <!-- 钱包 -->
      <view class="field">
        <text class="field-label">钱包</text>
        <view class="field-right">
          <picker :range="wallets" range-key="name" @change="onWalletChange">
            <view class="field-value">{{ walletsName || '请选择钱包' }} ▾</view>
          </picker>
        </view>
      </view>

      <!-- 时间（日期+时间合一） -->
      <view class="field field-datetime">
        <text class="field-label">时间</text>
        <DateTimePicker v-model="form.billTime" />
      </view>

      <!-- 备注 -->
      <view class="field">
        <text class="field-label">备注</text>
        <input class="field-input" v-model="form.remark" placeholder="选填备注" />
      </view>

      <!-- 保存 -->
      <view class="save-btn bl-press-scale" :class="{ 'bl-press-busy': saving }" role="button" tabindex="0" aria-label="保存账单" @tap="onSave" @keydown.enter.prevent="onSave" @keydown.space.prevent="onSave" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">
        <text>保存账单</text>
      </view>
    </view>
  </view>
</template>

<script>
import { useLedgerStore } from '@/store/ledger'
import { handleError } from '@/utils/error'
import { formatDate } from '@/utils/format'
import { getCategoryPage } from '@/api/category'
import { getWalletList } from '@/api/wallet'
import { createBill } from '@/api/bill'
import { ocrBill } from '@/api/ai'
import CategoryIcon from '@/components/CategoryIcon.vue'
import DateTimePicker from '@/components/DateTimePicker.vue'
import DesktopTabNav from '@/components/DesktopTabNav.vue'

export default {
  name: 'AiOcr',
  components: { CategoryIcon, DateTimePicker, DesktopTabNav },
  data() {
    return {
      stage: 'pick', // pick | recognizing | form
      imgSrc: '', // 已选图片缩略图（H5 下 tempFilePath 可直接展示）
      imgFile: null, // 待上传的图片（H5 下为 File 对象）
      ocrOk: false, // 是否识别成功
      aiCategoryGuess: null, // AI 猜的分类名（用于加载分类列表后预选）
      form: {
        type: 1, // 1支出 2收入
        amount: '',
        categoryId: null,
        walletId: null,
        remark: '',
        billTime: '',
      },
      topCategories: [],
      subCategories: [],
      currentParentId: null,
      wallets: [],
      saving: false,
    }
  },
  computed: {
    currentLedger() {
      return this.ledgerStore.currentLedger
    },
    currentLedgerId() {
      return this.ledgerStore.currentLedgerId
    },
    currentSubCategories() {
      return this.subCategories.filter((c) => c.parentId === this.currentParentId)
    },
    selectableTopCategories() {
      const withSub = new Set(this.subCategories.map((c) => c.parentId))
      return this.topCategories.filter((c) => !withSub.has(c.id))
    },
    walletsName() {
      const w = this.wallets.find((x) => x.id === this.form.walletId)
      return w ? w.name : ''
    },
  },
  created() {
    this.ledgerStore = useLedgerStore()
  },
  onShow() {
    this.init()
  },
  methods: {
    async init() {
      try {
        if (!this.currentLedgerId) {
          await this.ledgerStore.loadLedgerList()
        }
        if (!this.currentLedgerId) return
        await this.loadCategories()
        await this.loadWallets()
        if (!this.form.billTime) {
          this.form.billTime = formatDate(new Date(), 'YYYY-MM-DD HH:mm:ss')
        }
      } catch (err) {
        handleError(err)
      }
    },
    async loadCategories() {
      const ledgerId = this.currentLedgerId
      const [presetRes, ownRes] = await Promise.all([
        getCategoryPage({ pageNo: 1, pageSize: -1, ledgerId: 0, type: this.form.type }),
        getCategoryPage({ pageNo: 1, pageSize: -1, ledgerId, type: this.form.type }),
      ])
      const catMap = new Map()
      ;(presetRes && presetRes.list || []).forEach((c) => catMap.set(c.id, c))
      ;(ownRes && ownRes.list || []).forEach((c) => catMap.set(c.id, c))
      const all = Array.from(catMap.values())
      this.topCategories = all.filter((c) => c.parentId === 0)
      this.subCategories = all.filter((c) => c.parentId !== 0)
      if (this.topCategories.length > 0) {
        this.currentParentId = this.topCategories[0].id
      } else {
        this.currentParentId = null
      }
      this.applyCategoryGuess()
    },
    async loadWallets() {
      const wallets = await getWalletList(this.currentLedgerId)
      this.wallets = wallets || []
      if (!this.form.walletId && this.wallets.length > 0) {
        this.form.walletId = this.wallets[0].id
      }
    },
    // 根据 AI 猜的分类名预选分类（能精确匹配到当前分类名则预选）
    applyCategoryGuess() {
      const guess = this.aiCategoryGuess
      if (!guess) return
      const cat = this.topCategories.concat(this.subCategories).find(
        (c) => c.name === guess
      )
      if (cat) {
        this.form.categoryId = cat.id
        this.currentParentId = cat.parentId === 0 ? cat.id : cat.parentId
      }
    },
    // 选择图片（H5 下取 tempFilePaths；uni.chooseImage 不直接给 File，
    // 上传时通过 tempFilePath 读取本地文件，uni.uploadFile 支持本地路径）
    onChooseImage() {
      uni.chooseImage({
        count: 1,
        sizeType: ['compressed'],
        success: (res) => {
          const path = (res.tempFilePaths || [])[0]
          if (!path) return
          this.imgSrc = path
          this.imgFile = path
          this.stage = 'recognizing'
          this.recognize()
        },
      })
    },
    // 态 2：调 AI 识别
    async recognize() {
      if (!this.currentLedgerId || !this.imgFile) {
        this.stage = 'pick'
        return
      }
      try {
        const ai = await ocrBill(this.imgFile, this.currentLedgerId)
        this.applyAiResult(ai)
        this.stage = 'form'
      } catch (err) {
        // 识别失败兜底：仍展示表单让用户手动填写，不阻断
        this.ocrOk = false
        this.form.amount = ''
        this.form.remark = ''
        this.stage = 'form'
        uni.showToast({ title: '识别失败，请手动填写', icon: 'none' })
        console.error('[ocr] 识别失败', err)
      }
    },
    // 将识别结果预填到表单（success=false 或字段缺失时不覆盖手动默认值）
    applyAiResult(ai) {
      if (!ai || typeof ai !== 'object') {
        this.ocrOk = false
        return
      }
      const ok = ai.success === true || ai.success === undefined || ai.success === null
      this.ocrOk = !!ok

      if (ai.type === 1 || ai.type === 2) {
        this.form.type = ai.type
      }
      if (ai.amount !== null && ai.amount !== undefined && ai.amount !== '') {
        this.form.amount = String(ai.amount)
      }
      if (ai.billTime) {
        const t = String(ai.billTime).replace('T', ' ')
        if (/^\d{4}-\d{2}-\d{2}/.test(t)) {
          this.form.billTime = t.slice(0, 19)
        }
      }
      // 备注：优先 AI 备注，否则商户名
      if (ai.remark) {
        this.form.remark = String(ai.remark)
      } else if (ai.merchant) {
        this.form.remark = String(ai.merchant)
      }
      // 分类：AI 返回的是分类名，等分类列表加载后匹配（已记录在 aiCategoryGuess）
      if (ai.categoryGuess) {
        this.aiCategoryGuess = String(ai.categoryGuess)
        this.applyCategoryGuess()
      }
      // 字段缺失时，钱包/时间等保持默认值
      if (ai.amount === null || ai.amount === undefined || ai.amount === '') {
        this.ocrOk = false
      }
    },
    onTypeTap(type) {
      if (this.form.type === type) return
      this.form.type = type
      this.form.categoryId = null
      this.currentParentId = null
      this.loadCategories().catch(handleError)
    },
    onParentTap(cat) {
      this.currentParentId = cat.id
      if (this.currentSubCategories.length > 0) {
        this.form.categoryId = null
      }
    },
    onCategoryTap(id) {
      this.form.categoryId = id
    },
    onWalletChange(e) {
      const idx = Number(e.detail.value)
      this.form.walletId = (this.wallets[idx] || {}).id
    },
    validate() {
      const amount = Number(this.form.amount)
      if (!(amount > 0)) {
        uni.showToast({ title: '请输入正确金额', icon: 'none' })
        return false
      }
      if (!this.form.categoryId) {
        uni.showToast({ title: '请选择分类', icon: 'none' })
        return false
      }
      if (!this.form.walletId) {
        uni.showToast({ title: '请选择钱包', icon: 'none' })
        return false
      }
      if (!this.form.billTime) {
        uni.showToast({ title: '请选择时间', icon: 'none' })
        return false
      }
      return true
    },
    async onSave() {
      if (this.saving) return
      if (!this.validate()) return
      this.saving = true
      const payload = {
        ledgerId: this.currentLedgerId,
        walletId: this.form.walletId,
        categoryId: this.form.categoryId,
        type: this.form.type,
        amount: Number(this.form.amount),
        billTime: this.form.billTime,
        remark: this.form.remark,
        sourceType: 3, // AI 识图记账
      }
      try {
        await createBill(payload)
        uni.showToast({ title: '保存成功', icon: 'success' })
        setTimeout(() => {
          uni.navigateBack()
        }, 600)
      } catch (err) {
        handleError(err)
      } finally {
        this.saving = false
      }
    },
    goLedger() {
      uni.navigateTo({ url: '/pages/ledger/list' })
    },
  },
}
</script>

<style scoped>
.ocr-page {
  min-height: 100vh;
  padding: 20rpx;
  background: var(--bg);
}

/* 无账本提示 */
.empty-tip {
  padding: 120rpx 40rpx;
  display: flex;
  flex-direction: column;
  align-items: center;
}
.empty-text {
  font-size: 28rpx;
  color: var(--text-secondary);
  margin-bottom: 40rpx;
}

/* 上传区 */
.upload-card {
  margin-top: 40rpx;
  padding: 120rpx 40rpx;
  display: flex;
  flex-direction: column;
  align-items: center;
  background: var(--surface);
  border: 2rpx dashed var(--border);
  border-radius: 12rpx;
}
.upload-icon {
  font-size: 72rpx;
  color: var(--text-tertiary);
  line-height: 1;
}
.upload-text {
  margin-top: 24rpx;
  font-size: 30rpx;
  color: var(--text-primary);
}
.upload-sub {
  margin-top: 12rpx;
  font-size: 24rpx;
  color: var(--text-tertiary);
}

/* 识别中 */
.recognizing-box {
  margin-top: 200rpx;
  display: flex;
  flex-direction: column;
  align-items: center;
}
.loading-spinner {
  width: 64rpx;
  height: 64rpx;
  border: 6rpx solid var(--color-primary-50);
  border-top-color: var(--color-primary-500);
  border-radius: 50%;
  animation: ocr-spin 0.8s linear infinite;
}
@keyframes ocr-spin {
  to { transform: rotate(360deg); }
}
.recognizing-text {
  margin-top: 24rpx;
  font-size: 28rpx;
  color: var(--text-secondary);
}

/* 结果提示条 */
.ocr-result-bar {
  padding: 16rpx 24rpx;
  border-radius: 12rpx;
  font-size: 26rpx;
  margin-top: 20rpx;
}
.ocr-result-bar.ok {
  background: var(--color-primary-50);
  color: var(--color-primary-500);
}
.ocr-result-bar.fail {
  background: #fff2f0;
  color: #ff4d4f;
}

/* 图片预览 */
.img-preview {
  margin-top: 20rpx;
  background: var(--surface);
  border-radius: 12rpx;
  padding: 20rpx;
  display: flex;
  flex-direction: column;
  align-items: center;
}
.img-preview-img {
  width: 100%;
  max-height: 360rpx;
  border-radius: 8rpx;
}
.img-preview-tip {
  margin-top: 12rpx;
  font-size: 24rpx;
  color: var(--text-tertiary);
}

/* 类型切换 */
.type-toggle {
  display: flex;
  background: var(--surface);
  border-radius: 12rpx;
  padding: 8rpx;
  margin-top: 20rpx;
}
.type-btn {
  flex: 1;
  text-align: center;
  padding: 20rpx 0;
  font-size: 32rpx;
  border-radius: 8rpx;
  color: var(--text-secondary);
}
.type-btn.expense.active {
  background: #ff4d4f;
  color: var(--text-inverse);
}
.type-btn.income.active {
  background: #07c160;
  color: var(--text-inverse);
}

/* 金额 */
.amount-box {
  display: flex;
  align-items: center;
  margin-top: 20rpx;
  padding: 30rpx;
  background: var(--surface);
  border-radius: 12rpx;
}
.amount-symbol {
  font-size: 48rpx;
  color: var(--text-primary);
  font-weight: bold;
  margin-right: 12rpx;
}
.amount-input {
  flex: 1;
  font-size: 56rpx;
  font-weight: bold;
  color: var(--text-primary);
}
.amount-placeholder {
  color: var(--text-secondary);
}

/* 区块 */
.section {
  margin-top: 20rpx;
  padding: 24rpx;
  background: var(--surface);
  border-radius: 12rpx;
}
.section-title {
  font-size: 28rpx;
  color: var(--text-tertiary);
  margin-bottom: 16rpx;
}

.cat-tabs {
  display: flex;
  flex-wrap: wrap;
}
.cat-tab {
  display: flex;
  flex-direction: column;
  align-items: center;
  width: 25%;
  padding: 16rpx 0;
  font-size: 24rpx;
  color: var(--text-secondary);
  border-radius: 8rpx;
}
.cat-tab.active {
  background: var(--color-primary-50);
  color: var(--color-primary-500);
}
.cat-tab text:first-child {
  margin-bottom: 6rpx;
}

.cat-grid {
  display: flex;
  flex-wrap: wrap;
  margin-top: 16rpx;
  border-top: 1rpx solid var(--border);
  padding-top: 16rpx;
}
.cat-cell {
  width: 25%;
  display: flex;
  flex-direction: column;
  align-items: center;
  padding: 16rpx 0;
  font-size: 24rpx;
  color: var(--text-secondary);
}
.cat-cell.active {
  color: var(--color-primary-500);
}
.cat-cell-icon {
  display: flex;
  align-items: center;
  justify-content: center;
  margin-bottom: 8rpx;
  /* 圆底由 <category-icon> 内部渲染，外容器不再叠加背景 */
}
.cat-cell.active .cat-cell-icon {
  /* 圆底由 category-icon 渲染，选中态无需额外背景 */
}

/* 字段 */
.field {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-top: 20rpx;
  padding: 28rpx 24rpx;
  background: var(--surface);
  border-radius: 12rpx;
}
.field-label {
  font-size: 30rpx;
  color: var(--text-primary);
}
.field-value {
  font-size: 30rpx;
  color: var(--color-primary-500);
}
.field-right { display: flex; align-items: center; }
.field-input {
  font-size: 30rpx;
  color: var(--text-primary);
  text-align: right;
}

/* 保存 */
.save-btn {
  margin-top: 40rpx;
  padding: 28rpx 0;
  text-align: center;
  background: var(--color-primary-500);
  border-radius: 12rpx;
  color: var(--text-inverse);
  font-size: 32rpx;
  font-weight: bold;
}

/* 分类图标 fallback */
.cat-icon-fallback { font-size: 28rpx; font-weight: bold; }

/* #ifdef H5 */
/* 宽屏普通浏览器：识图表单按内容限宽居中；选图/识别/分类/时间/保存与请求不变。 */
@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  html:not(.bl-ios-standalone) .ocr-page {
    max-width: 900px;
    margin: 0 auto;
    padding: 24px;
  }
}
/* #endif */

@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  /* PC 二级页字阶（2026-12-09） */

.upload-text, .section-title { font-size: var(--pc-font-card-title); }
.empty-text, .recognizing-text, .field-label, .field-value, .field-input { font-size: var(--pc-font-body); }
.upload-sub, .img-preview-tip, .cat-tab, .cat-cell, .ocr-result-bar { font-size: var(--pc-font-caption); }
.type-btn { font-size: var(--pc-font-card-title); }
}

/* 宽屏普通浏览器：复用 DesktopTabNav 固定左栏，仅让本页根节点右移出左栏。 */
@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  html.bl-desktop-mode .ocr-page {
    padding-left: var(--bl-desktop-nav-width, 216px);
    box-sizing: border-box;
  }
}
</style>
