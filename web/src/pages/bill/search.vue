<template>
  <view class="search-page">
    <PageHeader title="搜索账单" :showBack="true" />
    <!-- 无账本空态：明确提示并提供去选择账本入口，禁止以 ledgerId:0 发搜索请求 -->
    <view v-if="!hasLedger" class="ledger-empty">
      <text class="ledger-empty-title">请选择账本</text>
      <text class="ledger-empty-tip">选择账本后搜索账单</text>
      <view class="ledger-empty-btn" role="button" aria-label="去选择账本" hover-class="ledger-empty-btn-hover" hover-start-time="0" hover-stay-time="100" @tap="goSwitchLedger">去选择账本</view>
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
          placeholder="搜索备注/金额/分类"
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
    <view class="search-result">
      <view v-if="!searched" class="search-empty">
        <text class="iconfont icon-lishichaxun search-empty-icon">⌕</text>
        <view>输入关键词开始搜索</view>
      </view>
      <view v-else-if="!loading && list.length === 0" class="search-empty">
        <text class="iconfont icon-lishichaxun search-empty-icon">⌕</text>
        <view>未找到匹配账单</view>
      </view>
      <view v-for="b in list" :key="b.id" class="bill-row" @tap="onTapBill(b)">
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
      <view v-if="loading" class="search-loading">加载中…</view>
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
import { useLedgerStore } from '@/store/ledger'

export default {
  components: { PageHeader, CategoryIcon },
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
  },
  created() {
    this.ledgerStore = useLedgerStore()
  },
  onShow() {
    this.init()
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
    async onSearch() {
      if (!this.keyword || !this.keyword.trim()) {
        uni.showToast({ title: '请输入关键词', icon: 'none' })
        return
      }
      // 无账本时不发请求
      if (!this.currentLedgerId) {
        uni.showToast({ title: '请先选择账本', icon: 'none' })
        return
      }
      this.pageNo = 1
      this.list = []
      this.noMore = false
      await this.fetchList()
    },
    onClear() {
      this.keyword = ''
      this.list = []
      this.searched = false
    },
    async loadMore() {
      if (this.loading || this.noMore || !this.searched) return
      // 无账本时不发请求
      if (!this.currentLedgerId) return
      this.pageNo += 1
      await this.fetchList()
    },
    async fetchList() {
      this.loading = true
      try {
        const res = await getBillPage({
          ledgerId: this.currentLedgerId,
          keyword: this.keyword,
          type: this.activeType || undefined,
          pageNo: this.pageNo,
          pageSize: this.pageSize
        })
        const data = res || { list: [], total: 0 }
        const newList = data.list || []
        this.list = this.list.concat(newList)
        this.total = data.total || 0
        this.searched = true
        if (newList.length < this.pageSize || this.list.length >= this.total) this.noMore = true
      } catch (e) {
        console.error('[search] 搜索失败', e)
        uni.showToast({ title: '搜索失败', icon: 'none' })
      } finally {
        this.loading = false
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
.search-result { padding: 20rpx 24rpx 0; }
.search-empty {
  text-align: center; padding: 200rpx 0; color: var(--text-tertiary); font-size: 28rpx;
  display: flex; flex-direction: column; align-items: center; gap: 20rpx;
}
.search-empty-icon { font-size: 80rpx; color: var(--color-neutral-300); }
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
</style>
