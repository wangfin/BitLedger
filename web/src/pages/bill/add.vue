<template>
  <view class="add-page">
    <!-- 宽屏普通浏览器复用固定左栏；记一笔归「账单」，切换只跳原有 tab，不改本页表单/校验 -->
    <desktop-tab-nav active="bill" />
    <!-- 从模板 -->
    <view class="template-bar">
      <view class="template-bar-btn bl-press-fade" @tap="onOpenTemplate" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">
        <text class="iconfont icon-lishichaxun"></text>
        <text>从模板</text>
      </view>
    </view>

    <!-- 一句话记账（AI 解析 → 预填表单，不直接落库） -->
    <view class="parse-bar">
      <input
        class="parse-input"
        v-model="aiParseText"
        placeholder="一句话记账，如：中午肯德基花了45"
        maxlength="200"
        confirm-type="send"
        @confirm="doAiParseBill"
      />
      <view class="parse-btn bl-press-fade" @tap="doAiParseBill" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">AI解析</view>
    </view>
    <view v-if="aiParseLoading" class="parse-tip">AI 正在解析...</view>

    <!-- 模板弹层 -->
    <view v-if="showTemplatePopup" class="tpl-popup-mask" @tap="showTemplatePopup = false">
      <view class="tpl-popup" @tap.stop>
        <view class="tpl-popup-title">从模板记账</view>
        <scroll-view scroll-y class="tpl-popup-list">
          <view v-for="(t, idx) in templateList" :key="idx" class="tpl-item bl-press-fade" @tap="onPickTemplate(t)" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">
            <view class="tpl-icon">
              <category-icon v-if="t.categoryName" bare size="28rpx" :icon="t.categoryIcon" :name="t.categoryName" />
              <text v-else class="iconfont icon-lishichaxun">?</text>
            </view>
            <view class="tpl-info">
              <view class="tpl-remark">{{ t.remark }}</view>
              <view class="tpl-meta">{{ t.categoryName }} · {{ t.walletName }}</view>
            </view>
            <view class="tpl-amount">¥{{ t.amount }}</view>
          </view>
        </scroll-view>
        <view class="tpl-popup-close bl-press-fade" @tap="showTemplatePopup = false" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">取消</view>
      </view>
    </view>

    <!-- 类型切换 -->
    <view class="type-toggle">
      <view
        class="type-btn expense bl-press-fade"
        :class="{ active: form.type === 1 }"
        @tap="onTypeTap(1)" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80"
      >
        支出
      </view>
      <view
        class="type-btn income bl-press-fade"
        :class="{ active: form.type === 2 }"
        @tap="onTypeTap(2)" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80"
      >
        收入
      </view>
      <view
        class="type-btn transfer bl-press-fade"
        :class="{ active: form.type === 3 }"
        @tap="onTypeTap(3)" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80"
      >
        转账
      </view>
      <view
        class="type-btn transfer bl-press-fade"
        :class="{ active: form.type === 4 }"
        @tap="onTypeTap(4)" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80"
      >
        借出
      </view>
      <view
        class="type-btn transfer bl-press-fade"
        :class="{ active: form.type === 5 }"
        @tap="onTypeTap(5)" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80"
      >
        借入
      </view>
      <view
        class="type-btn transfer bl-press-fade"
        :class="{ active: form.type === 6 }"
        @tap="onTypeTap(6)" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80"
      >
        还款
      </view>
    </view>

    <!-- 金额 -->
    <view class="amount-box" @tap="focusAmount">
      <text class="amount-symbol">¥</text>
      <input
        ref="amountInput"
        class="amount-input"
        type="number"
        inputmode="decimal"
        pattern="[0-9]*\.?[0-9]*"
        v-model="form.amount"
        placeholder="0.00"
        placeholder-class="amount-placeholder"
        @blur="onAmountBlur"
        confirm-type="done"
      />
    </view>

    <!-- 分类选择（特殊类型转账/借出/借入/还款无分类，隐藏） -->
    <view v-if="form.type < 3" class="section">
      <!-- 一级分类：独立横向滚动导航卡片（尺寸/间距清晰；active 含描边+高亮非纯颜色） -->
      <view class="section-title">一级分类</view>
      <!-- 一级分类：窄屏/PWA 横滑；宽屏普通浏览器换行网格（同一组选项与点击逻辑） -->
      <scroll-view
        :scroll-x="!pcCategoryGrid"
        class="level1-scroll"
        :class="{ 'level1-scroll--grid': pcCategoryGrid }"
        :show-scrollbar="false"
      >
        <view class="level1-track">
          <view
            v-for="cat in topCategories"
            :key="cat.id"
            class="level1-card bl-press-fade"
            :class="{ active: currentParentId === cat.id }"
            role="button"
            :aria-pressed="currentParentId === cat.id"
            @tap="onParentTap(cat)" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80"
          >
            <view class="level1-icon">
              <category-icon :icon="cat.icon || ''" :name="cat.name" size="56rpx"/>
            </view>
            <view class="level1-name-line">
              <text class="level1-name">{{ cat.name }}</text>
            </view>
          </view>
        </view>
      </scroll-view>

      <!-- 二级分类：独立区域（标题含一级名；网格；selected 含描边+文字加粗） -->
      <view class="section-title level2-title">
        二级分类
        <text v-if="currentParentName" class="level2-parent">· {{ currentParentName }}</text>
      </view>
      <view v-if="currentSubCategories.length > 0" class="cat-grid">
        <view
          v-for="cat in currentSubCategories"
          :key="cat.id"
          class="cat-cell bl-press-fade"
          :class="{ active: form.categoryId === cat.id }"
          role="button"
          :aria-pressed="form.categoryId === cat.id"
          @tap="onCategoryTap(cat.id)" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80"
        >
          <view class="cat-cell-icon">
            <category-icon :icon="cat.icon || ''" :name="cat.name" size="48rpx"/>
          </view>
          <text class="cat-cell-name">{{ cat.name }}</text>
        </view>
      </view>
      <!-- 无二级：不渲染任何网格（不得显示所有无二级一级），点击一级卡片即直接选自身 -->

      <!-- 分类面包屑：有二级时「一级 > 二级」；无二级选一级显示单级面包屑 -->
      <view class="cat-crumbs">
        <template v-if="currentParentName && selectedCategoryName && currentParentName !== selectedCategoryName">
          <text class="crumb-seg">{{ currentParentName }}</text>
          <text class="crumb-sep">></text>
          <text class="crumb-seg crumb-current">{{ selectedCategoryName }}</text>
        </template>
        <template v-else-if="selectedCategoryName">
          <text class="crumb-seg crumb-current">{{ selectedCategoryName }}</text>
        </template>
        <template v-else>
          <text class="crumb-seg">{{ currentParentName }}</text>
          <text class="crumb-sep">></text>
          <text class="crumb-seg crumb-placeholder">请选择二级分类</text>
        </template>
      </view>
    </view>

    <!-- 钱包 -->
    <view class="field">
      <text class="field-label">{{ walletFieldLabel }}</text>
      <view class="field-right">
        <picker :range="walletPickOptions" range-key="name" @change="onWalletChange">
          <view class="field-value">{{ walletsName || '请选择钱包' }} ▾</view>
        </picker>
        <text class="add-wallet-btn bl-press-fade" @tap.stop="showWalletDialog = true" @click.stop="showWalletDialog = true" v-bl-press-text>+</text>
      </view>
    </view>
    <view v-if="isSpecialType" class="field">
      <text class="field-label">{{ debtFieldLabel }}</text>
      <view class="field-right">
        <picker :range="debtWalletOptions" range-key="name" @change="onFromWalletChange">
          <view class="field-value">{{ fromWalletsName || '请选择钱包' }} ▾</view>
        </picker>
        <text class="add-wallet-btn bl-press-fade" @tap.stop="showWalletDialog = true" @click.stop="showWalletDialog = true" v-bl-press-text>+</text>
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

    <!-- 标签（可选，最多 5 个） -->
    <view v-if="tags.length > 0" class="section">
      <view class="section-title">
        标签
        <text class="tag-count-hint">已选 {{ selectTagIds.length }}/5</text>
      </view>
      <view class="tag-chips">
        <view
          v-for="tag in tags"
          :key="tag.id"
          class="tag-chip bl-press-fade"
          :class="{ active: selectTagIds.indexOf(tag.id) > -1 }"
          @tap="onTagTap(tag.id)" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80"
        >
          <text>{{ tag.name }}</text>
        </view>
      </view>
    </view>

    <!-- 图片附件（可选，最多 9 张；保存账单调用小票图） -->
    <view class="section">
      <view class="section-title">
        附件
        <text class="tag-count-hint">已选 {{ attachmentTotal }}/9</text>
      </view>
      <view class="attachment-grid">
        <view
          v-for="(img, i) in attachmentItems"
          :key="img.key"
          class="attachment-cell"
        >
          <image
            class="attachment-thumb"
            :src="img.src"
            mode="aspectFill"
          ></image>
          <view class="attachment-del bl-press-fade" @tap.stop="onRemoveAttachment(i)" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">×</view>
        </view>
        <view
          v-if="attachmentTotal < 9"
          class="attachment-add bl-press-fade"
          @tap="onChooseImage" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80"
        >
          <text class="attachment-add-icon">+</text>
        </view>
      </view>
    </view>

    <!-- 不计入收支 / 不计入预算 开关 -->
    <view class="field">
      <text class="field-label">不计入收支</text>
      <view class="field-right">
        <switch :checked="form.excludeFromStat === 1" :color="switchColor" @change="onExcludeStatChange" />
      </view>
    </view>
    <view class="field">
      <text class="field-label">不计入预算</text>
      <view class="field-right">
        <switch :checked="form.excludeFromBudget === 1" :color="switchColor" @change="onExcludeBudgetChange" />
      </view>
    </view>

    <!-- 保存 -->
    <view class="save-btn bl-press-scale" :class="{ 'bl-press-busy': saving }" role="button" tabindex="0" aria-label="保存账单" @tap="onSave" @keydown.enter.prevent="onSave" @keydown.space.prevent="onSave" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">
      <text>{{ isEdit ? '保存修改' : '保存' }}</text>
    </view>

    <!-- 钱包创建弹层 -->
    <WalletCreateDialog v-model="showWalletDialog" @created="onWalletCreated" />
  </view>
</template>

<script>
import { useLedgerStore } from '@/store/ledger'
import { useThemeStore } from '@/store/theme'
import { handleError } from '@/utils/error'
import { formatDate } from '@/utils/format'
import { getCategoryPage } from '@/api/category'
import { getWalletList } from '@/api/wallet'
import { getBill, createBill, updateBill, uploadBillAttachment, getBillAttachmentList, deleteBillAttachment, listBillTemplates } from '@/api/bill'
import { getTagList } from '@/api/tag'
import { parseBill } from '@/api/ai'
import { loadAttachmentUrl, revokeAttachmentUrl } from '@/utils/attachment'
import DesktopTabNav from '@/components/DesktopTabNav.vue'
import WalletCreateDialog from '@/components/WalletCreateDialog.vue'
import CategoryIcon from '@/components/CategoryIcon.vue'
import DateTimePicker from '@/components/DateTimePicker.vue'

export default {
  name: 'BillAdd',
  components: { WalletCreateDialog, CategoryIcon, DateTimePicker, DesktopTabNav },
  data() {
    const now = new Date()
    return {
      id: null, // 编辑模式时的账单 id
      showWalletDialog: false,
      showTemplatePopup: false,
      templateList: [],
      form: {
        type: 1, // 1支出 2收入 3转账 4借出 5借入 6还款
        amount: '',
        categoryId: null,
        walletId: null,
        fromWalletId: null, // 关联钱包（转账转入/应收款/应付款）
        remark: '',
        billTime: '',
        excludeFromStat: 0, // 不计入收支（0否 1是）
        excludeFromBudget: 0, // 不计入预算（0否 1是）
      },
      topCategories: [], // 一级分类
      subCategories: [], // 全部二级分类（用于按 parentId 分组）
      currentParentId: null, // 当前选中一级
      wallets: [],
      tags: [], // 当前账本全部标签
      selectTagIds: [], // 已选标签 id
      attachmentItems: [], // 附件展示项：{ key, src, id?, tempFile? } 已存在(id) + 新增暂存(tempFile)
      saving: false,
      autoOpenTemplate: false, // mode=template 入口进入后自动打开「从模板」弹层
      aiParseText: '', // 一句话记账输入
      aiParseLoading: false, // 一句话记账解析中
      // 宽屏普通浏览器：一级分类改为换行网格，避免 scroll-view 单行裁切；窄屏/PWA 保持横滑
      pcCategoryGrid: isPcCategoryGrid(),
    }
  },
  computed: {
    currentLedger() {
      return this.ledgerStore.currentLedger
    },
    currentLedgerId() {
      return this.ledgerStore.currentLedgerId
    },
    isEdit() {
      return !!this.id
    },
    // 当前一级分类下的二级分类
    currentSubCategories() {
      return this.subCategories.filter((c) => c.parentId === this.currentParentId)
    },
    // 当前一级分类名（二级区域标题与面包屑用）
    currentParentName() {
      const c = this.topCategories.find((x) => x.id === this.currentParentId)
      return c ? c.name : ''
    },
    // 已选二级/一级分类名（面包屑右侧显示）
    selectedCategoryName() {
      const c = this.topCategories.concat(this.subCategories).find((x) => x.id === this.form.categoryId)
      return c ? c.name : ''
    },
    // 无二级的一级分类可直接被 onParentTap 选中（不再渲染网格，仅保留选择逻辑）
    isSpecialType() {
      return this.form.type >= 3
    },
    // 主钱包字段标签
    walletFieldLabel() {
      if (this.form.type === 3) return '转出钱包'
      if (this.form.type === 4) return '出借钱包'
      if (this.form.type === 5 || this.form.type === 6) return '还款钱包'
      return '钱包'
    },
    // 关联钱包字段标签
    debtFieldLabel() {
      if (this.form.type === 3) return '转入钱包'
      if (this.form.type === 4) return '应收款钱包'
      return '应付款钱包'
    },
    walletPickOptions() {
      return this.wallets
    },
    // 关联钱包可选列表：转账可选全部；借出需应收款(62)、借入/还款需应付款(61)
    debtWalletOptions() {
      if (this.form.type <= 3) return this.wallets
      const expectedType = this.form.type === 4 ? 62 : 61
      return (this.wallets || []).filter((w) => w.groupType === 6 && w.type === expectedType)
    },
    walletsName() {
      const w = this.wallets.find((x) => x.id === this.form.walletId)
      return w ? w.name : ''
    },
    fromWalletsName() {
      const w = this.wallets.find((x) => x.id === this.form.fromWalletId)
      return w ? w.name : ''
    },
    // 附件总数（含已存在与新增暂存）
    attachmentTotal() {
      return this.attachmentItems.length
    },
    // switch 原生组件色，CSS 变量无效，绑定当前主题主色
    switchColor() {
      return themePrimary(this.themeStore ? this.themeStore.theme : 'A')
    },
  },
  created() {
    this.ledgerStore = useLedgerStore()
    this.themeStore = useThemeStore()
  },
  onLoad(options) {
    // 路由 id 原样按字符串保存/请求，不做数值转换，避免 Snowflake 大 ID 精度丢失
    if (options && options.id) {
      this.id = options.id
    }
    // 模板记账入口：mode=template 时进入后自动打开「从模板」弹层
    if (options && options.mode === 'template') {
      this.autoOpenTemplate = true
    }
  },
  mounted() {
    // #ifdef H5
    // 与下方 PC 媒体查询同一条件；仅切换一级分类横滑/换行，不改分类数据与选中逻辑
    if (typeof window !== 'undefined' && window.matchMedia) {
      this._pcGridMql = window.matchMedia(PC_GRID_MEDIA)
      this._onPcGridChange = () => { this.pcCategoryGrid = isPcCategoryGrid() }
      if (this._pcGridMql.addEventListener) this._pcGridMql.addEventListener('change', this._onPcGridChange)
      else if (this._pcGridMql.addListener) this._pcGridMql.addListener(this._onPcGridChange)
    }
    // #endif
  },
  beforeUnmount() {
    // #ifdef H5
    if (this._pcGridMql) {
      if (this._pcGridMql.removeEventListener) this._pcGridMql.removeEventListener('change', this._onPcGridChange)
      else if (this._pcGridMql.removeListener) this._pcGridMql.removeListener(this._onPcGridChange)
    }
    this._pcGridMql = null
    this._onPcGridChange = null
    // #endif
  },
  onShow() {
    this.init()
  },
  onUnload() {
    // 销毁页面前释放 H5 附件 Object URL，避免内存泄漏（本地暂存路径不需要释放）
    this.attachmentItems.forEach((item) => {
      if (item.id) {
        revokeAttachmentUrl(item.src)
      }
    })
  },
  methods: {
    async init() {
      try {
        if (!this.currentLedgerId) {
          await this.ledgerStore.loadLedgerList()
        }
        if (!this.currentLedgerId) {
          uni.showToast({ title: '请先选择账本', icon: 'none' })
          return
        }
        await this.loadCategories()
        await this.loadWallets()
        await this.loadTags()
        if (this.isEdit) {
          await this.loadBill()
        } else {
          this.form.billTime = formatDate(new Date(), 'YYYY-MM-DD HH:mm:ss')
        }
        // 自动打开模板弹层（mode=template 入口；失败静默，不阻塞记账页）
        if (this.autoOpenTemplate) {
          this.autoOpenTemplate = false
          this.onOpenTemplate().catch(() => {})
        }
      } catch (err) {
        handleError(err)
      }
    },
    // 加载分类（预置+当前账本合并去重）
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
      // 默认选中第一个一级分类
      if (this.topCategories.length > 0) {
        this.currentParentId = this.topCategories[0].id
      } else {
        this.currentParentId = null
      }
    },
    async loadWallets() {
      const wallets = await getWalletList(this.currentLedgerId)
      this.wallets = wallets || []
    },
    async loadTags() {
      const tags = await getTagList(this.currentLedgerId)
      this.tags = tags || []
    },
    // 编辑模式回填
    async loadBill() {
      const bill = await getBill(this.id)
      if (!bill) return
      this.form.type = bill.type
      this.form.amount = bill.amount !== null && bill.amount !== undefined ? String(bill.amount) : ''
      this.form.categoryId = bill.categoryId
      this.form.walletId = bill.walletId
      this.form.fromWalletId = bill.fromWalletId
      this.form.remark = bill.remark || ''
      this.form.billTime = formatDate(bill.billTime, 'YYYY-MM-DD HH:mm:ss')
      // 回填不计入收支 / 不计入预算开关
      this.form.excludeFromStat = bill.excludeFromStat === 1 ? 1 : 0
      this.form.excludeFromBudget = bill.excludeFromBudget === 1 ? 1 : 0
      // 回填已选标签
      this.selectTagIds = (bill.tags || []).map((t) => t.id)
      // 编辑模式并行回填已存在附件（缩略图，不可在此删除已存在附件以最小改动）
      try {
        const list = await getBillAttachmentList(this.id)
        this.attachmentItems = (await Promise.all((list || []).map(async (a) => ({
          key: 'saved-' + a.id,
          id: a.id,
          src: await loadAttachmentUrl(a.id),
        })))).filter((item) => item.src)
      } catch (e) {
        handleError(e)
      }
      // 特殊类型无分类，回填后无需定位分类
      if (bill.type >= 3) return
      // 分类加载默认按 type=1（支出）；编辑收入账单时需按账单真实类型重载，否则无法定位到该分类
      if (bill.type === 1 || bill.type === 2) {
        await this.loadCategories()
      }
      // 编辑回填统一走 locateCategorySelection 定位一级并保持选中
      this.locateCategorySelection(bill.categoryId)
    },
    // 分类定位：编辑回填 / 模板应用 / AI 解析统一调用。
    // categoryId 可能是二级（定位到其父一级并选中）或一级（无二级时直接作为最终分类）；
    // 目标分类不存在（如已删除/类型不符）时保持当前一级选择不变，不强制跳转。
    locateCategorySelection(categoryId) {
      if (categoryId === null || categoryId === undefined || categoryId === 0) {
        return false
      }
      const cat = this.topCategories.concat(this.subCategories).find((c) => c.id === categoryId)
      if (!cat) return false
      if (cat.parentId === 0) {
        // 一级分类：当前一级即其本身；无二级的一级分类 categoryId 即最终分类
        this.currentParentId = cat.id
        const withSub = new Set(this.subCategories.map((c) => c.parentId))
        if (!withSub.has(cat.id)) {
          this.form.categoryId = cat.id
        } else {
          // 有二级的一级分类本身不可作为最终分类（由用户选二级）
          this.form.categoryId = null
        }
      } else {
        this.currentParentId = cat.parentId
        this.form.categoryId = cat.id
      }
      return true
    },
    // H5 端点击 amount-box 空白处也聚焦到输入框
    focusAmount() {
      this.$nextTick(() => {
        const el = this.$refs.amountInput && this.$refs.amountInput.$el
        if (el && typeof el.focus === 'function') el.focus()
      })
    },
    onAmountBlur() { /* 失焦可选空 */ },
    onTypeTap(type) {
      if (this.form.type === type) return
      this.form.type = type
      this.form.categoryId = null
      this.form.fromWalletId = null
      this.currentParentId = null
      // 特殊类型无分类，无需加载分类
      if (type >= 3) return
      this.loadCategories().catch(handleError)
    },
    onParentTap(cat) {
      this.currentParentId = cat.id
      // 切换一级分类时，清空已选二级（避免残留上次选择）
      this.form.categoryId = null
      // 无二级的一级分类：点击一级直接成为最终分类（面包屑单级显示）
      const withSub = new Set(this.subCategories.map((c) => c.parentId))
      if (!withSub.has(cat.id)) {
        this.form.categoryId = cat.id
      }
    },
    // 选择二级分类
    onCategoryTap(id) {
      this.form.categoryId = id
    },
    onTagTap(id) {
      const idx = this.selectTagIds.indexOf(id)
      if (idx > -1) {
        this.selectTagIds.splice(idx, 1)
      } else {
        if (this.selectTagIds.length >= 5) {
          uni.showToast({ title: '单账单最多添加 5 个标签', icon: 'none' })
          return
        }
        this.selectTagIds.push(id)
      }
    },
    onWalletChange(e) {
      const idx = Number(e.detail.value)
      this.form.walletId = (this.wallets[idx] || {}).id
    },
    onFromWalletChange(e) {
      const idx = Number(e.detail.value)
      this.form.fromWalletId = (this.debtWalletOptions[idx] || {}).id
    },
    onWalletCreated(newWallet) { this.wallets.push(newWallet); this.form.walletId = newWallet.id },
    onExcludeStatChange(e) {
      this.form.excludeFromStat = e.detail.value ? 1 : 0
    },
    onExcludeBudgetChange(e) {
      this.form.excludeFromBudget = e.detail.value ? 1 : 0
    },
    async onOpenTemplate() {
      if (!this.currentLedgerId) {
        uni.showToast({ title: '请先选择账本', icon: 'none' })
        return
      }
      if (this.templateList.length === 0) {
        try {
          const res = await listBillTemplates(this.currentLedgerId)
          this.templateList = res || []
        } catch (e) {
          console.error('[add] 加载模板失败', e)
          uni.showToast({ title: '加载模板失败', icon: 'none' })
          return
        }
      }
      if (this.templateList.length === 0) {
        uni.showToast({ title: '暂无可用模板', icon: 'none' })
        return
      }
      this.showTemplatePopup = true
    },
    onPickTemplate(t) {
      // 只填 4 个字段，不碰日期/不调 onSave
      this.form.categoryId = t.categoryId
      this.form.walletId = t.walletId
      this.form.amount = Number(t.amount)
      this.form.remark = t.remark
      // 模板只带 categoryId 未定位父级：统一走 locateCategorySelection 修复（分类加载已完成）
      this.locateCategorySelection(t.categoryId)
      this.showTemplatePopup = false
      uni.showToast({ title: '已应用模板', icon: 'success' })
    },
    // 一句话记账：AI 解析 → 预填现有表单（不落库，用户确认后手动保存）
    async doAiParseBill() {
      const text = (this.aiParseText || '').trim()
      if (!text) {
        uni.showToast({ title: '请输入一句话记账内容', icon: 'none' })
        return
      }
      if (!this.currentLedgerId) {
        uni.showToast({ title: '请先选择账本', icon: 'none' })
        return
      }
      this.aiParseLoading = true
      try {
        const vo = await parseBill({ ledgerId: this.currentLedgerId, text })
        if (!vo || !vo.success) {
          uni.showToast({ title: '解析未成功，请手动填写', icon: 'none' })
          return
        }
        // 只预填 type=1/2 字段；AI 缺省或非法字段后端已返回空值，保留用户当前选择
        if (vo.type === 1 || vo.type === 2) {
          this.form.type = vo.type
        }
        if (vo.amount !== null && vo.amount !== undefined) {
          this.form.amount = String(vo.amount)
        }
        if (vo.billTime) {
          this.form.billTime = vo.billTime
        }
        if (vo.walletId) {
          this.form.walletId = vo.walletId
        }
        if (vo.categoryId) {
          this.form.categoryId = vo.categoryId
        }
        if (vo.remark) {
          this.form.remark = vo.remark
        }
        // 分类类型切换后重载对应分类，并统一定位到该分类所属一级
        if (vo.type === 1 || vo.type === 2) {
          await this.loadCategories()
          this.locateCategorySelection(this.form.categoryId)
        }
        uni.showToast({ title: '已填入表单，请确认后保存', icon: 'success' })
      } catch (err) {
        handleError(err)
      } finally {
        this.aiParseLoading = false
      }
    },
    validate() {
      const amount = Number(this.form.amount)
      if (!(amount > 0)) {
        uni.showToast({ title: '请输入正确金额', icon: 'none' })
        return false
      }
      if (this.form.type >= 3) {
        // 特殊类型：主钱包 + 关联钱包都必填且不能相同
        if (!this.form.walletId || !this.form.fromWalletId) {
          uni.showToast({ title: '请选择关联钱包', icon: 'none' })
          return false
        }
        if (this.form.walletId === this.form.fromWalletId) {
          uni.showToast({ title: '主钱包与关联钱包不能相同', icon: 'none' })
          return false
        }
      } else if (!this.form.categoryId) {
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
    // 选择图片（可多选），前端拦截 9 张上限
    onChooseImage() {
      const max = 9 - this.attachmentItems.length
      if (max <= 0) {
        uni.showToast({ title: '单账单附件最多 9 张', icon: 'none' })
        return
      }
      uni.chooseImage({
        count: max,
        success: (res) => {
          const paths = res.tempFilePaths || []
          // H5 下 tempFilePath 即为本地可用 src；如需上传原始 File，chooseImage 不直接给 File，
          // 上传时通过 tempFilePath 读取（uni.uploadFile 支持传本地路径）
          paths.forEach((p) => {
            this.attachmentItems.push({
              key: 'temp-' + Date.now() + '-' + Math.random().toString(36).slice(2, 8),
              src: p,
              tempPath: p,
            })
          })
        },
      })
    },
    // 移除附件：已存在（id）实时删除；新增暂存仅从列表移除（未上传无孤儿）
    async onRemoveAttachment(index) {
      const item = this.attachmentItems[index]
      if (!item) return
      if (item.id) {
        try {
          await deleteBillAttachment(item.id)
        } catch (e) {
          handleError(e)
          return
        }
      }
      // 已存在附件持有 H5 Object URL，移除时释放
      if (item.id) {
        revokeAttachmentUrl(item.src)
      }
      this.attachmentItems.splice(index, 1)
    },
    async onSave() {
      if (this.saving) return
      if (!this.validate()) return
      this.saving = true
      const payload = {
        ledgerId: this.currentLedgerId,
        walletId: this.form.walletId,
        // 特殊类型无分类传 0，收支传所选分类
        categoryId: this.form.type >= 3 ? 0 : this.form.categoryId,
        type: this.form.type,
        amount: Number(this.form.amount),
        billTime: this.form.billTime,
        remark: this.form.remark,
        tagIds: this.selectTagIds,
        excludeFromStat: this.form.excludeFromStat || 0,
        excludeFromBudget: this.form.excludeFromBudget || 0,
      }
      // 特殊类型额外携带关联钱包，后台校验必填
      if (this.form.type >= 3) {
        payload.fromWalletId = this.form.fromWalletId
      }
      try {
        let billId = this.id
        if (this.isEdit) {
          await updateBill({ id: this.id, ...payload })
        } else {
          billId = await createBill(payload)
        }
        // 账单保存成功后，逐个上传暂存的新增附件（此时 billId 已知，不会产生孤儿）
        await this.uploadPendingAttachments(billId)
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
    // 逐个上传尚未上传的附件（tempPath 存在且有值即为待上传）
    async uploadPendingAttachments(billId) {
      for (const item of this.attachmentItems) {
        if (!item.id && item.tempPath) {
          await uploadBillAttachment(item.tempPath, billId)
        }
      }
    },
  },
}

// 与 PC 限宽同一条件：普通浏览器 + 鼠标精细指针 + 宽视口；已安装 PWA/窄屏保持横滑
const PC_GRID_MEDIA = '(display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px)'

function isPcCategoryGrid() {
  if (typeof window === 'undefined' || !window.matchMedia) return false
  // iOS 传统主屏幕（standalone）没有可靠的 display-mode 否决，与全站 PC 判定一致显式排除
  if (window.navigator && window.navigator.standalone === true) return false
  try {
    return window.matchMedia(PC_GRID_MEDIA).matches
  } catch (e) {
    return false
  }
}

// 主题 → 主色映射（switch 等原生组件色用；与 theme.css --color-primary-500 保持一致）
function themePrimary(theme) {
  if (theme === 'D') return '#5E5CE6'
  if (theme === 'E') return '#F97316'
  if (theme === 'C') return '#8B6F47'
  if (theme === 'B') return '#171717'
  return '#2563EB' // A
}
</script>

<style scoped>
.add-page {
  min-height: 100vh;
  padding: 20rpx;
  background: var(--bg);
}

/* 类型切换 */
.type-toggle {
  display: flex;
  background: var(--surface);
  border-radius: 12rpx;
  padding: 8rpx;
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

.type-btn.transfer.active {
  background: var(--color-primary-500);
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

/* 一级分类：独立横向滚动导航卡片（scroll-view 滚动；卡片尺寸/间距清晰） */.level1-scroll {
  width: 100%;
  white-space: nowrap;
}

.level1-track {
  display: inline-flex;
  padding: 4rpx 2rpx 12rpx;
}

.level1-card {
  display: inline-flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  width: 168rpx;
  min-height: 168rpx;
  margin-right: 20rpx;
  padding: 20rpx 8rpx;
  background: var(--bg);
  border: 3rpx solid var(--border);
  border-radius: 16rpx;
  vertical-align: top;
}

.level1-card.active {
  border-color: var(--color-primary-500);
  background: var(--color-primary-50);
  box-shadow: 0 0 0 4rpx var(--color-primary-100);
}

.level1-icon {
  display: flex;
  align-items: center;
  justify-content: center;
  margin-bottom: 12rpx;
}

.level1-name-line {
  display: flex;
  flex-direction: column;
  align-items: center;
}

.level1-name {
  font-size: 26rpx;
  color: var(--text-primary);
  max-width: 150rpx;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.level1-card.active .level1-name {
  font-weight: bold;
  color: var(--color-primary-600);
}

/* 二级分类区域标题 */
.level2-title {
  display: flex;
  align-items: baseline;
  margin-top: 28rpx;
}

.level2-parent {
  margin-left: 8rpx;
  font-size: 24rpx;
  color: var(--color-primary-500);
  font-weight: normal;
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
  justify-content: center;
  padding: 16rpx 4rpx 20rpx;
  font-size: 30rpx;
  color: var(--text-secondary);
  border: 3rpx solid transparent;
  border-radius: 16rpx;
}

.cat-cell.active {
  border-color: var(--color-primary-500);
  background: var(--color-primary-50);
  color: var(--color-primary-600);
}

.cat-cell-name {
  font-size: 26rpx;
  color: var(--text-secondary);
  max-width: 150rpx;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.cat-cell.active .cat-cell-name {
  font-weight: bold;
  color: var(--color-primary-600);
}

/* 分类面包屑 */
.cat-crumbs {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  margin-top: 16rpx;
  padding: 16rpx 20rpx;
  background: var(--bg);
  border-radius: 12rpx;
  font-size: 26rpx;
}

.crumb-seg {
  color: var(--text-primary);
}

.crumb-current {
  font-weight: bold;
  color: var(--color-primary-600);
}

.crumb-placeholder {
  color: var(--text-tertiary);
}

.crumb-sep {
  margin: 0 10rpx;
  color: var(--text-tertiary);
}

.cat-cell-icon {
  display: flex;
  align-items: center;
  justify-content: center;
  margin-bottom: 8rpx;
  /* 圆底由 <category-icon> 内部渲染，外容器不再叠加背景 */
}

/* 分类图标圆底已由 <category-icon> 渲染，不再需要 icon-tone-N 色值 */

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
.add-wallet-btn { margin-left: 16rpx; width: 48rpx; height: 48rpx; line-height: 44rpx; text-align: center; border: 1rpx solid var(--color-primary-500); color: var(--color-primary-500); border-radius: 50%; font-size: 36rpx; }

.field-input {
  font-size: 30rpx;
  color: var(--text-primary);
  text-align: right;
}

/* 标签 */
.tag-count-hint {
  font-size: 24rpx;
  color: var(--text-tertiary);
  margin-left: 12rpx;
}

.tag-chips {
  display: flex;
  flex-wrap: wrap;
  border-top: 1rpx solid var(--border);
  padding-top: 16rpx;
}

.tag-chip {
  padding: 12rpx 28rpx;
  margin: 0 16rpx 16rpx 0;
  font-size: 26rpx;
  color: var(--text-secondary);
  background: var(--bg);
  border-radius: 30rpx;
}

.tag-chip.active {
  color: var(--text-inverse);
  background: var(--color-primary-500);
}

/* 附件 */
.attachment-grid {
  display: flex;
  flex-wrap: wrap;
  border-top: 1rpx solid var(--border);
  padding-top: 16rpx;
}

.attachment-cell,
.attachment-add {
  position: relative;
  width: 160rpx;
  height: 160rpx;
  margin: 0 16rpx 16rpx 0;
  border-radius: 8rpx;
  overflow: hidden;
}

.attachment-thumb {
  width: 100%;
  height: 100%;
}

.attachment-del {
  position: absolute;
  top: 0;
  right: 0;
  width: 44rpx;
  height: 44rpx;
  line-height: 40rpx;
  text-align: center;
  background: rgba(0, 0, 0, 0.5);
  color: var(--text-inverse);
  font-size: 32rpx;
  border-bottom-left-radius: 8rpx;
}

.attachment-add {
  display: flex;
  align-items: center;
  justify-content: center;
  background: var(--bg);
  border: 1rpx dashed var(--border);
}

.attachment-add-icon {
  font-size: 60rpx;
  color: var(--text-secondary);
  line-height: 1;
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

/* 从模板 */
.template-bar {
  padding: 20rpx 30rpx 0;
  display: flex;
  justify-content: flex-end;
}
.template-bar-btn {
  display: flex;
  align-items: center;
  gap: 6rpx;
  padding: 8rpx 20rpx;
  background: var(--color-primary-50);
  border: 1rpx solid #B3D8FF;
  border-radius: 32rpx;
  font-size: 26rpx;
  color: var(--color-primary-500);
}

/* 一句话记账 */
.parse-bar {
  display: flex;
  align-items: center;
  margin: 20rpx 0 0;
  padding: 16rpx 24rpx;
  background: var(--surface);
  border-radius: 12rpx;
}
.parse-input {
  flex: 1;
  font-size: 28rpx;
  color: var(--text-primary);
}
.parse-btn {
  margin-left: 16rpx;
  padding: 12rpx 28rpx;
  background: var(--color-primary-500);
  color: var(--text-inverse);
  font-size: 26rpx;
  border-radius: 30rpx;
}
.parse-tip {
  margin-top: 12rpx;
  padding: 0 8rpx;
  font-size: 24rpx;
  color: var(--text-tertiary);
}
.tpl-popup-mask {
  position: fixed; top: 0; left: 0; right: 0; bottom: 0;
  background: rgba(0,0,0,0.5); z-index: 9999;
  display: flex; align-items: flex-end;
}
.tpl-popup {
  width: 100%; max-height: 80vh;
  background: var(--surface); border-radius: 24rpx 24rpx 0 0;
  display: flex; flex-direction: column;
}
.tpl-popup-title {
  text-align: center; padding: 24rpx; font-size: 32rpx; font-weight: 600; color: var(--text-primary);
  border-bottom: 1rpx solid var(--border);
}
.tpl-popup-list {
  flex: 1; max-height: 60vh;
}
.tpl-item {
  display: flex; align-items: center; gap: 20rpx;
  padding: 24rpx 30rpx; border-bottom: 1rpx solid var(--border);
}
.tpl-icon {
  width: 72rpx; height: 72rpx; border-radius: 50%;
  background: var(--color-primary-50); color: var(--color-primary-500);
  display: flex; align-items: center; justify-content: center;
  font-size: 28rpx; flex-shrink: 0;
}
.tpl-info { flex: 1; min-width: 0; }
.tpl-remark { font-size: 28rpx; color: var(--text-primary); font-weight: 500; }
.tpl-meta { font-size: 22rpx; color: var(--text-tertiary); margin-top: 4rpx; }
.tpl-amount { font-size: 30rpx; color: #FF4D4F; font-weight: 600; }
.tpl-popup-close {
  text-align: center; padding: 28rpx; font-size: 30rpx; color: var(--text-secondary);
  border-top: 1rpx solid var(--border);
}

/* #ifdef H5 */
/* 宽屏普通浏览器：记一笔表单按内容限宽居中，字段/分类/附件/保存位置与事件不变。 */
@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  html:not(.bl-ios-standalone) .add-page {
    max-width: 900px;
    margin: 0 auto;
    padding: 24px;
  }

  /* 一级分类：单行横滑改为换行网格，复用同一组卡片与 onParentTap，末项不再被裁切 */
  html:not(.bl-ios-standalone) .level1-scroll {
    white-space: normal;
  }

  html:not(.bl-ios-standalone) .level1-scroll :deep(.uni-scroll-view),
  html:not(.bl-ios-standalone) .level1-scroll :deep(.uni-scroll-view-content) {
    height: auto;
  }

  html:not(.bl-ios-standalone) .level1-track {
    display: grid;
    width: 100%;
    grid-template-columns: repeat(auto-fill, minmax(96px, 1fr));
    gap: 10px;
    padding: 4rpx 2rpx 12rpx;
  }

  html:not(.bl-ios-standalone) .level1-card {
    width: auto;
    margin-right: 0;
  }
}
/* #endif */

@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  /* PC 二级页字阶（2026-12-09） */

.section-title { font-size: var(--pc-font-card-title); }
.cat-cell, .field-label, .field-value, .field-input { font-size: var(--pc-font-body); }
.level1-name, .cat-cell-name, .cat-crumbs, .tag-chip, .template-bar-btn, .parse-btn { font-size: var(--pc-font-secondary); }
.level2-parent, .tag-count-hint, .parse-tip, .tpl-meta { font-size: var(--pc-font-caption); }
.tpl-amount { font-size: var(--pc-font-card-title); }
}

/* 宽屏普通浏览器：复用 DesktopTabNav 固定左栏，仅让本页根节点右移出左栏。 */
@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  html.bl-desktop-mode .add-page {
    padding-left: var(--bl-desktop-nav-width, 216px);
    box-sizing: border-box;
  }
}
</style>
