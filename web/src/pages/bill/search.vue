<template>
  <view class="search-page">
    <!-- 宽屏普通浏览器复用固定左栏；页头「← 返回」仍走原 handler（普通搜索/钱包模式不变） -->
    <desktop-tab-nav active="bill" />
    <PageHeader :title="headerTitle" :showBack="true" />
    <!-- 无账本空态：明确提示并提供去选择账本入口，禁止以 ledgerId:0 发搜索请求（仅普通搜索；钱包模式由下方账本不一致态接管） -->
    <view v-if="!isWalletMode && !hasLedger" class="ledger-empty">
      <text class="ledger-empty-title">请选择账本</text>
      <text class="ledger-empty-tip">选择账本后搜索账单</text>
      <view class="ledger-empty-btn" role="button" aria-label="去选择账本" hover-class="ledger-empty-btn-hover" hover-start-time="0" hover-stay-time="100" @tap="goSwitchLedger">去选择账本</view>
    </view>
    <!-- 钱包模式 / 统计下钻：路由账本与当前账本不一致 → 清空旧数据并显示状态/返回，不带不一致账本发请求 -->
    <view v-else-if="(isWalletMode || isDrillMode) && ledgerMismatch" class="wallet-state">
      <text class="wallet-state-icon" aria-hidden="true">!</text>
      <text class="wallet-state-title">账本已切换</text>
      <text class="wallet-state-tip">{{ isDrillMode ? '当前账本与统计来源不一致，请返回统计页重新进入' : `当前账本与「${walletName || '该钱包'}」账单不一致，请返回资产页重新进入` }}</text>
      <view class="wallet-state-btn" role="button" :aria-label="isDrillMode ? '返回统计页' : '返回资产页'" hover-class="wallet-state-btn-hover" hover-start-time="0" hover-stay-time="100" @tap="goBack">返回</view>
    </view>
    <!-- 钱包模式 / 统计下钻：加载失败可重试 -->
    <view v-else-if="(isWalletMode || isDrillMode) && loadError" class="wallet-state">
      <text class="wallet-state-icon" aria-hidden="true">!</text>
      <text class="wallet-state-title">加载失败</text>
      <text class="wallet-state-tip">账单加载失败，请重试</text>
      <view class="wallet-state-btn" role="button" aria-label="重新加载账单" hover-class="wallet-state-btn-hover" hover-start-time="0" hover-stay-time="100" @tap="onRetry">重试</view>
    </view>
    <block v-else>
    <view class="search-bar">
      <view class="search-input-wrap">
        <text class="iconfont icon-lishichaxun">⌕</text>
        <input
          class="search-input"
          v-model="keyword"
          type="text"
          confirm-type="search"
          :placeholder="isWalletMode ? '搜索该钱包的备注/金额/分类' : '搜索备注/金额/分类'"
          @confirm="onSearch"
        />
        <text v-if="keyword" class="search-clear" role="button" aria-label="清除搜索关键词" hover-class="search-clear-hover" hover-start-time="0" hover-stay-time="100" @tap="onClear">×</text>
      </view>
    </view>
    <view class="search-chips">
      <view
        v-for="c in chips"
        :key="c.value"
        :class="['search-chip', { active: activeType === c.value }]"
        role="button"
        :aria-label="'筛选：' + c.label"
        hover-class="search-chip-hover"
        hover-start-time="0"
        hover-stay-time="100"
        @tap="activeType = c.value; onSearch()"
      >{{ c.label }}</view>
    </view>
    <!-- 统计下钻：固定范围以可清除 chip 呈现，清除后回到普通搜索态 -->
    <view v-if="isDrillMode" class="drill-chip-row">
      <view
        class="drill-chip"
        role="button"
        :aria-label="`清除下钻筛选：${drillChipText}`"
        hover-class="drill-chip-hover"
        hover-start-time="0"
        hover-stay-time="100"
        @tap="clearDrill"
      >
        <text class="drill-chip-text">{{ drillChipText }}</text>
        <text class="drill-chip-x" aria-hidden="true">×</text>
      </view>
    </view>
    <view class="search-result">
      <view v-if="!searched && !isWalletMode" class="search-empty">
        <text class="iconfont icon-lishichaxun search-empty-icon">⌕</text>
        <view>输入关键词开始搜索</view>
      </view>
      <view v-else-if="!loading && list.length === 0 && !walletInitializing" class="search-empty">
        <!-- 钱包模式空态：{钱包名}账单 + 提示，可重新加载 -->
        <template v-if="isWalletMode">
          <text class="search-empty-title">{{ walletName ? walletName + '账单' : '钱包账单' }}</text>
          <text class="search-empty-tip">暂无相关账单</text>
          <view class="search-empty-btn" role="button" aria-label="重新加载钱包账单" hover-class="search-empty-btn-hover" hover-start-time="0" hover-stay-time="100" @tap="onRetry">重新加载</view>
        </template>
        <template v-else>
          <text class="iconfont icon-lishichaxun search-empty-icon">⌕</text>
          <view>未找到匹配账单</view>
        </template>
      </view>
      <view v-for="b in list" :key="b.id" class="bill-row bl-press-fade" @tap="onTapBill(b)" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">
        <view class="bill-icon">
          <category-icon
            :icon="categoryIconOf(b)"
            :name="categoryNameOf(b)"
            size="48rpx"
          />
        </view>
        <view class="bill-mid">
          <view class="bill-cat">{{ categoryNameOf(b) }}</view>
          <view class="bill-meta">{{ formatDate(b.billTime) }}{{ b.remark ? ' · ' + b.remark : '' }}</view>
        </view>
        <view class="bill-amount" :class="b.type === 1 ? 'amount-out' : (b.type === 7 ? 'amount-refund' : 'amount-in')">
          {{ b.type === 7 ? '+退款 ' + b.amount : (b.type === 1 ? '-' : '+') + b.amount }}
        </view>
      </view>
      <view v-if="loading || walletInitializing" class="search-loading">加载中…</view>
      <view v-if="noMore && list.length > 0" class="search-loading">— 没有更多了 —</view>
    </view>
    </block>
  </view>
</template>

<script>
import { getBillPage } from '@/api/bill.js'
import { getCategoryPage } from '@/api/category'
import PageHeader from '@/components/PageHeader.vue'
import CategoryIcon from '@/components/CategoryIcon.vue'
import DesktopTabNav from '@/components/DesktopTabNav.vue'
import { useLedgerStore } from '@/store/ledger'

export default {
  components: { PageHeader, CategoryIcon, DesktopTabNav },
  data() {
    return {
      keyword: '',
      activeType: 0, // 0全部 1支出 2收入 3转账
      list: [],
      pageNo: 1,
      pageSize: 20,
      total: 0,
      loading: false,
      noMore: false,
      searched: false,
      categories: [], // 分类映射（预置+当前账本合并），用于结果分类名与图标
      // 钱包模式（复用本页，无新页面/路由）：由资产页钱包行携带 ledgerId/walletId/walletName 进入
      routeLedgerId: null, // URL 传入的账本 id（字符串，Snowflake 不转 Number）
      walletId: null, // URL 传入的钱包 id（字符串，Snowflake 不转 Number）
      walletName: '', // URL 传入的显示用钱包名称（已编码，onLoad 解码）
      ledgerMismatch: false, // 钱包模式/下钻模式下路由账本与当前账本不一致 → 清数据并提示返回，不发请求
      loadError: false, // 钱包模式/下钻模式加载失败态（可重试）
      pageInited: false, // 钱包模式/下钻模式是否已完成首次加载
      reqSeq: 0, // 请求序号：旧请求响应晚到时丢弃，避免覆盖切账本/重复操作后的新数据
      categoriesLoaded: false, // 分类映射只加载一次
      // 统计下钻模式（复用本页，无新页面）：由统计页趋势/分类环携带 dateStart/dateEnd/categoryId/type/ledgerId/title 进入
      drillDateStart: '',
      drillDateEnd: '',
      drillCategoryId: null,
      drillType: 0,
      drillTitle: '',
      chips: [
        { label: '全部', value: 0 },
        { label: '支出', value: 1 },
        { label: '收入', value: 2 },
        { label: '转账', value: 3 }
      ]
    }
  },
  computed: {
    // 当前账本 id：从 ledger store 取，无账本时为 null（禁止回落 0 发请求）
    currentLedgerId() {
      return this.ledgerStore ? this.ledgerStore.currentLedgerId : null
    },
    hasLedger() {
      return !!this.currentLedgerId
    },
    // 钱包模式：URL 携带 walletId 即进入；不新增页面/路由，复用本页
    isWalletMode() {
      return !!this.walletId
    },
    // 统计下钻模式：URL 携带日期范围或分类 id 即进入（与钱包模式互斥；不新增页面/路由）
    isDrillMode() {
      return !!(this.drillDateStart && this.drillDateEnd) || !!this.drillCategoryId
    },
    // 下钻筛选 chip 文案：上下文标题 + 当前收/支筛选
    drillChipText() {
      const typeLabel = this.activeType ? (this.chips.find((c) => c.value === this.activeType) || {}).label : ''
      return [this.drillTitle || '统计下钻', typeLabel].filter(Boolean).join(' · ')
    },
    headerTitle() {
      if (this.isDrillMode) return this.drillTitle || '统计下钻'
      return this.isWalletMode ? (this.walletName ? this.walletName + '账单' : '钱包账单') : '搜索账单'
    },
    // 钱包模式首屏初始化中（首次进入至首屏请求发起前）：显示加载态，避免空态闪现
    walletInitializing() {
      return this.isWalletMode && !this.pageInited
    },
  },
  created() {
    this.ledgerStore = useLedgerStore()
  },
  onLoad(options) {
    const opts = options || {}
    // 钱包模式路由参数：ledgerId/walletId 均为字符串原样保存（Snowflake 大 ID 不做 Number 转换）；
    // walletName 已由资产页 encodeURIComponent 编码，此处解码（兼容已解码入参，解码失败保持原值）
    if (opts.walletId) {
      this.walletId = String(opts.walletId)
      this.routeLedgerId = opts.ledgerId ? String(opts.ledgerId) : null
      let name = opts.walletName || ''
      try {
        name = decodeURIComponent(name)
      } catch (e) {
        /* 非编码入参，保持原值 */
      }
      this.walletName = name
    } else if (opts.dateStart || opts.categoryId) {
      // 统计下钻模式：日期范围/分类为字符串原样保存（时间串已含空格，需先解码）；账本与标题同钱包模式处理
      const decode = (value) => {
        const text = value === undefined || value === null ? '' : String(value)
        try {
          return decodeURIComponent(text)
        } catch (e) {
          return text
        }
      }
      this.drillDateStart = decode(opts.dateStart)
      this.drillDateEnd = decode(opts.dateEnd)
      this.drillCategoryId = opts.categoryId ? String(opts.categoryId) : null
      this.drillType = Number(opts.type) || 0
      this.drillTitle = decode(opts.title)
      this.routeLedgerId = opts.ledgerId ? String(opts.ledgerId) : null
      this.activeType = this.drillType
    }
  },
  onShow() {
    if (this.isDrillMode) {
      this.onDrillModeShow()
    } else if (this.isWalletMode) {
      this.onWalletModeShow()
    } else {
      this.init()
    }
  },
  onReachBottom() {
    this.loadMore()
  },
  methods: {
    // 初始化：无当前账本时尝试加载账本列表（自动选首个账本），并加载分类映射供结果图标使用
    async init() {
      if (!this.currentLedgerId) {
        try {
          await this.ledgerStore.loadLedgerList()
        } catch (e) {
          console.error('[search] 加载账本失败', e)
          return
        }
      }
      if (!this.currentLedgerId) return
      await this.loadCategories()
    },
    // 加载分类映射（预置分类 ledgerId=0 与当前账本合并去重），用于分类名/图标
    async loadCategories() {
      const ledgerId = this.currentLedgerId
      try {
        const [presetRes, ownRes] = await Promise.all([
          getCategoryPage({ pageNo: 1, pageSize: -1, ledgerId: 0 }),
          getCategoryPage({ pageNo: 1, pageSize: -1, ledgerId }),
        ])
        const catMap = new Map()
        ;(presetRes ? presetRes.list : []).forEach((c) => catMap.set(c.id, c))
        ;(ownRes ? ownRes.list : []).forEach((c) => catMap.set(c.id, c))
        this.categories = Array.from(catMap.values())
      } catch (e) {
        // 分类映射加载失败不影响搜索主流程，仅图标回退首字
        console.error('[search] 加载分类失败', e)
        this.categories = []
      }
    },
    // 钱包模式 onShow 入口：明确的当前账本校验
    // - 路由账本与当前账本（store）不一致 → 清空旧数据并显示状态/返回，不带不一致账本发请求
    // - onShow 从详情/账本切换返回时刷新或保留正确账本的数据
    async onWalletModeShow() {
      // 当前账本缺失时先尝试加载账本列表（自动恢复/回退当前账本）
      if (!this.ledgerStore.currentLedgerId) {
        try {
          await this.ledgerStore.loadLedgerList()
        } catch (e) {
          console.error('[search] 加载账本失败', e)
        }
      }
      const storeLedgerId = this.ledgerStore.currentLedgerId
      if (!storeLedgerId || !this.routeLedgerId || String(this.routeLedgerId) !== String(storeLedgerId)) {
        this.enterLedgerMismatch()
        return
      }
      this.ledgerMismatch = false
      this.loadError = false
      if (!this.pageInited) {
        // 首次进入：默认不要求关键词，加载该钱包全部历史账单；
        // 初始化期间保持加载态（覆盖分类映射与首屏请求），避免空态闪现
        this.pageInited = true
        this.searched = true
        this.loading = true
        if (!this.categoriesLoaded) {
          this.categoriesLoaded = true
          await this.loadCategories()
        }
        // loadCategories 等待期间可能已切账本：再次比对路由账本与当前账本，
        // 不一致立即进入账本不一致态并禁发首屏请求
        const storeLedgerIdAfterCats = this.ledgerStore.currentLedgerId
        if (!this.routeLedgerId || !storeLedgerIdAfterCats || String(this.routeLedgerId) !== String(storeLedgerIdAfterCats)) {
          this.enterLedgerMismatch()
          return
        }
        await this.fetchList()
      } else if (this.searched) {
        // 从详情返回：刷新第一页，保证编辑/删除后的数据一致
        await this.reloadList()
      }
    },
    // 统计下钻模式 onShow 入口：账本保护/首屏加载/返回刷新与钱包模式同一套机制
    async onDrillModeShow() {
      if (!this.ledgerStore.currentLedgerId) {
        try {
          await this.ledgerStore.loadLedgerList()
        } catch (e) {
          console.error('[search] 加载账本失败', e)
        }
      }
      const storeLedgerId = this.ledgerStore.currentLedgerId
      if (!storeLedgerId || !this.routeLedgerId || String(this.routeLedgerId) !== String(storeLedgerId)) {
        this.enterLedgerMismatch()
        return
      }
      this.ledgerMismatch = false
      this.loadError = false
      if (!this.pageInited) {
        this.pageInited = true
        this.searched = true
        this.loading = true
        if (!this.categoriesLoaded) {
          this.categoriesLoaded = true
          await this.loadCategories()
        }
        const storeLedgerIdAfterCats = this.ledgerStore.currentLedgerId
        if (!this.routeLedgerId || !storeLedgerIdAfterCats || String(this.routeLedgerId) !== String(storeLedgerIdAfterCats)) {
          this.enterLedgerMismatch()
          return
        }
        await this.fetchList()
      } else if (this.searched) {
        await this.reloadList()
      }
    },
    // 清除下钻筛选：回到普通搜索态（保留当前账本，不触发请求）
    clearDrill() {
      this.drillDateStart = ''
      this.drillDateEnd = ''
      this.drillCategoryId = null
      this.drillType = 0
      this.drillTitle = ''
      this.activeType = 0
      this.keyword = ''
      this.reqSeq++
      this.loading = false
      this.ledgerMismatch = false
      this.loadError = false
      this.pageInited = false
      this.list = []
      this.total = 0
      this.noMore = false
      this.searched = false
    },
    // 账本不一致：清空旧数据并进入提示/返回态（不发任何请求）
    enterLedgerMismatch() {      this.ledgerMismatch = true
      this.list = []
      this.total = 0
      this.noMore = false
      this.loading = false
      this.loadError = false
      this.reqSeq++ // 作废在途请求，旧响应不得落到不一致态
    },
    // 钱包模式重试（加载失败/空态重新加载）
    async onRetry() {
      if (this.ledgerMismatch) return
      await this.reloadList()
    },
    // 钱包模式返回：回资产页（无历史时兜底切资产 tab）
    goBack() {
      const pages = getCurrentPages()
      if (pages.length > 1) uni.navigateBack()
      else uni.switchTab({ url: '/pages/asset/index' })
    },
    // 重置到第一页并重新加载（钱包模式：默认不要求关键词）
    async reloadList() {
      if (this.loading) return
      this.pageNo = 1
      this.list = []
      this.noMore = false
      this.searched = true
      await this.fetchList()
    },
    async onSearch() {
      const kw = (this.keyword || '').trim()
      // 普通搜索仍要求非空关键词（原行为）；钱包/下钻模式默认不要求关键词
      if (!this.isWalletMode && !this.isDrillMode && !kw) {
        uni.showToast({ title: '请输入关键词', icon: 'none' })
        return
      }
      // 无账本时不发请求
      if (!this.currentLedgerId) {
        uni.showToast({ title: '请先选择账本', icon: 'none' })
        return
      }
      // 重复触发（连续点击/输入确认）时忽略，避免并发请求交错
      if (this.loading) return
      this.pageNo = 1
      this.list = []
      this.noMore = false
      this.searched = true
      await this.fetchList()
    },
    onClear() {
      this.keyword = ''
      if (this.isWalletMode || this.isDrillMode) {
        // 清空关键词回到该钱包/该下钻范围的全部账单
        this.reqSeq++ // 作废在途关键词请求（旧响应晚到即丢弃）
        this.loading = false // 在途请求的 finally 因序号不匹配不再清 loading，这里显式复位
        this.pageNo = 1
        this.list = []
        this.noMore = false
        this.searched = true
        this.fetchList()
      } else {
        this.list = []
        this.searched = false
      }
    },
    async loadMore() {
      if (this.loading || this.noMore || !this.searched) return
      // 无账本不发请求；钱包模式账本不一致/加载失败态不发请求
      if (!this.currentLedgerId || this.ledgerMismatch || this.loadError) return
      this.pageNo += 1
      await this.fetchList()
    },
    async fetchList() {
      // 钱包模式/下钻模式：发起前校验路由账本与当前账本一致（防切账本后旧请求/旧分页越界），不一致立即进入不一致态并禁发请求
      if (this.isWalletMode || this.isDrillMode) {
        const storeId = this.ledgerStore.currentLedgerId
        if (!this.routeLedgerId || !storeId || String(this.routeLedgerId) !== String(storeId)) {
          this.enterLedgerMismatch()
          return
        }
      }
      this.loading = true
      const seq = ++this.reqSeq
      try {
        const params = {
          ledgerId: this.currentLedgerId,
          pageNo: this.pageNo,
          pageSize: this.pageSize
        }
        // 钱包模式才发送钱包筛选（wallet_id OR from_wallet_id，同笔只一次）；普通搜索不传
        if (this.isWalletMode) {
          params.walletId = this.walletId
          params.includeRelatedWallet = true
        }
        // 统计下钻：日期半开区间与分类精确过滤，复用 /bill/page 既有参数
        if (this.isDrillMode) {
          if (this.drillDateStart && this.drillDateEnd) {
            params.billTimeStart = this.drillDateStart
            params.billTimeEnd = this.drillDateEnd
          }
          if (this.drillCategoryId) params.categoryId = this.drillCategoryId
        }
        // 关键词：钱包模式允许为空；普通搜索经 onSearch 保证非空
        if (this.keyword && this.keyword.trim()) params.keyword = this.keyword.trim()
        if (this.activeType) params.type = this.activeType
        const res = await getBillPage(params)
        // 旧请求晚到不覆盖新数据（防切账本/重复操作后旧响应覆盖）
        if (seq !== this.reqSeq) return
        // 钱包/下钻模式：提交响应前再校验路由账本身份（等待期间已切账本 → 进入不一致态，不落盘）
        if ((this.isWalletMode || this.isDrillMode) && (!this.routeLedgerId || String(this.routeLedgerId) !== String(this.ledgerStore.currentLedgerId))) {
          this.enterLedgerMismatch()
          return
        }
        const data = res || { list: [], total: 0 }
        const newList = data.list || []
        this.list = this.list.concat(newList)
        this.total = data.total || 0
        this.searched = true
        this.loadError = false
        if (newList.length < this.pageSize || this.list.length >= this.total) this.noMore = true
      } catch (e) {
        if (seq !== this.reqSeq) return
        console.error('[search] 加载失败', e)
        if (this.isWalletMode || this.isDrillMode) {
          // 钱包/下钻模式：进入可重试失败态；普通搜索保持原有 toast 行为
          this.loadError = true
        } else {
          uni.showToast({ title: '搜索失败', icon: 'none' })
        }
      } finally {
        if (seq === this.reqSeq) this.loading = false
      }
    },
    onTapBill(b) {
      uni.navigateTo({ url: `/pages/bill/detail?id=${b.id}` })
    },
    // 分类名映射（结果列表以分类 id 查名，与 bill/index.vue 一致）
    categoryNameOf(b) {
      if (!b) return ''
      if (b.categoryName) return b.categoryName
      const c = this.categories.find((x) => x.id === b.categoryId)
      return c ? c.name : this.typeNameOf(b.type)
    },
    // 分类图标名（彩色 SVG symbol 的 font_class），无匹配时回退空串由 CategoryIcon 显示首字
    categoryIconOf(b) {
      if (!b || !b.categoryId) return ''
      const c = this.categories.find((x) => x.id === b.categoryId)
      return (c && c.icon) || ''
    },
    typeNameOf(t) {
      const m = { 1: '支出', 2: '收入', 3: '转账', 4: '借出', 5: '借入', 6: '还款', 7: '退款' }
      return m[t] || '账单'
    },
    // 跳转账本切换
    goSwitchLedger() {
      uni.navigateTo({ url: '/pages/ledger/list' })
    },
    formatDate(dt) {
      if (!dt) return ''
      const d = typeof dt === 'string' ? new Date(dt) : dt
      if (Number.isNaN(d.getTime())) return ''
      const pad = n => (n < 10 ? '0' + n : '' + n)
      return `${d.getMonth() + 1}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`
    }
  }
}
</script>

<style scoped>
.search-page { background: var(--bg); min-height: 100vh; }

/* 无账本空态 */
.ledger-empty {
  display: flex; flex-direction: column; align-items: center;
  padding: 160rpx 40rpx;
}
.ledger-empty-title {
  font-size: 32rpx; color: var(--text-primary); margin-bottom: 12rpx;
}
.ledger-empty-tip {
  font-size: 26rpx; color: var(--text-tertiary); margin-bottom: 40rpx;
}
.ledger-empty-btn {
  padding: 20rpx 60rpx;
  background: var(--color-primary-500);
  color: var(--text-inverse);
  border-radius: var(--radius-full);
  font-size: 28rpx;
}
.ledger-empty-btn-hover { opacity: 0.85; }

/* 钱包模式：账本不一致 / 加载失败 状态（文字+操作按钮，非纯颜色表达） */
.wallet-state {
  display: flex; flex-direction: column; align-items: center;
  padding: 160rpx 60rpx;
}
.wallet-state-icon {
  width: 96rpx; height: 96rpx; border-radius: 50%;
  background: var(--color-neutral-100); color: var(--text-tertiary);
  font-size: 48rpx; font-weight: 600;
  display: flex; align-items: center; justify-content: center;
  margin-bottom: 24rpx;
}
.wallet-state-title {
  font-size: 32rpx; color: var(--text-primary); margin-bottom: 12rpx;
}
.wallet-state-tip {
  font-size: 26rpx; color: var(--text-tertiary); margin-bottom: 40rpx;
  text-align: center; line-height: 1.6;
}
.wallet-state-btn {
  padding: 20rpx 60rpx;
  background: var(--color-primary-500);
  color: var(--text-inverse);
  border-radius: var(--radius-full);
  font-size: 28rpx;
  min-width: 200rpx;
  text-align: center;
}
.wallet-state-btn-hover { opacity: 0.85; }

.search-bar { padding: 20rpx 24rpx; background: var(--surface); }
.search-input-wrap {
  display: flex; align-items: center; gap: 12rpx;
  background: var(--color-neutral-100); border-radius: var(--radius-full); padding: 0 24rpx; height: 72rpx;
}
.search-input { flex: 1; font-size: 28rpx; }
.search-clear {
  font-size: 36rpx; color: var(--text-tertiary); padding: 0 8rpx;
  min-width: 72rpx; min-height: 72rpx;
  display: flex; align-items: center; justify-content: center;
  margin-right: -8rpx;
}
.search-clear-hover { color: var(--text-secondary); }
.search-chips {
  display: flex; gap: 16rpx; padding: 20rpx 24rpx; background: var(--surface);
  border-top: 1rpx solid var(--border); overflow-x: auto;
}
.search-chip {
  padding: 14rpx 24rpx; border-radius: var(--radius-full); font-size: 26rpx;
  background: var(--bg); color: var(--text-secondary); white-space: nowrap;
  display: flex; align-items: center; justify-content: center;
  min-height: 72rpx;
}
.search-chip-hover { background: var(--color-primary-50); }
.search-chip.active { background: var(--color-primary-50); color: var(--color-primary-500); }
/* 统计下钻：可清除的固定范围 chip */
.drill-chip-row { padding: 0 24rpx 16rpx; background: var(--surface); }
.drill-chip { display: inline-flex; align-items: center; gap: 8rpx; padding: 10rpx 20rpx; border-radius: var(--radius-full); background: var(--color-primary-50); color: var(--color-primary-600); font-size: 24rpx; }
.drill-chip-hover { opacity: 0.85; }
.drill-chip-x { font-size: 28rpx; line-height: 1; }
.search-result { padding: 20rpx 24rpx 0; }
.search-empty {
  text-align: center; padding: 200rpx 0; color: var(--text-tertiary); font-size: 28rpx;
  display: flex; flex-direction: column; align-items: center; gap: 20rpx;
}
.search-empty-icon { font-size: 80rpx; color: var(--color-neutral-300); }
/* 钱包模式空态：{钱包名}账单 + 提示 + 重新加载 */
.search-empty-title {
  font-size: 32rpx; color: var(--text-primary); font-weight: 600;
}
.search-empty-tip {
  font-size: 26rpx; color: var(--text-tertiary);
}
.search-empty-btn {
  margin-top: 20rpx;
  padding: 18rpx 48rpx;
  background: var(--color-primary-50);
  color: var(--color-primary-500);
  border-radius: var(--radius-full);
  font-size: 26rpx;
  min-width: 200rpx;
  text-align: center;
}
.search-empty-btn-hover { opacity: 0.8; }
.bill-row {
  display: flex; align-items: center; gap: 20rpx;
  background: var(--surface); border-radius: var(--radius-lg); padding: 24rpx;
  margin-bottom: 16rpx;
}
.bill-icon {
  display: flex; align-items: center; justify-content: center;
  flex-shrink: 0;
  /* 圆底由 <category-icon> 内部渲染，外容器不再叠加背景 */
}
.bill-mid { flex: 1; min-width: 0; }
.bill-cat { font-size: 30rpx; color: var(--text-primary); font-weight: 500; }
.bill-meta { font-size: 22rpx; color: var(--text-tertiary); margin-top: 6rpx; }
.bill-amount { font-size: 32rpx; font-weight: 600; }
.amount-out { color: var(--color-danger-500); }
.amount-in { color: var(--color-success-500); }
.amount-refund { color: var(--color-success-500); }
.search-loading {
  text-align: center; padding: 24rpx; color: var(--text-tertiary); font-size: 24rpx;
}

/* #ifdef H5 */
/* 宽屏普通浏览器：搜索条、筛选与结果列限宽居中；原搜索/筛选/分页与钱包模式状态不变。 */
@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  html:not(.bl-ios-standalone) .search-bar,
  html:not(.bl-ios-standalone) .search-chips,
  html:not(.bl-ios-standalone) .drill-chip-row,
  html:not(.bl-ios-standalone) .search-result,
  html:not(.bl-ios-standalone) .ledger-empty,
  html:not(.bl-ios-standalone) .wallet-state {
    max-width: 1080px;
    margin-left: auto;
    margin-right: auto;
  }
  html:not(.bl-ios-standalone) .search-input-wrap {
    height: 48px;
  }
  html:not(.bl-ios-standalone) .bill-row {
    padding: 18px 20px;
  }
}
/* 宽屏普通浏览器：复用 DesktopTabNav 固定左栏（同一 1100 + fine 门控由组件与根类保证）。
   页头/搜索区/结果整体让位左栏宽度，只改本页局部样式，不动全局 shell。 */
@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  html.bl-desktop-mode .search-page {
    padding-left: var(--bl-desktop-nav-width, 216px);
    box-sizing: border-box;
  }
}
/* #endif */

@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  /* PC 二级页字阶（2026-12-09） */

.search-input, .bill-cat { font-size: var(--pc-font-body); }
.search-chip { font-size: var(--pc-font-secondary); }
.drill-chip { font-size: var(--pc-font-secondary); }
.bill-meta, .search-loading { font-size: var(--pc-font-caption); }
.search-empty-btn { font-size: var(--pc-font-secondary); }
}
</style>
