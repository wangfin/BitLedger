<template>
  <view class="manage-page">
    <!-- 宽屏普通浏览器复用固定左栏；数据卡片管理入口在「我的」，切换只跳原有 tab -->
    <desktop-tab-nav active="mine" />
    <PageHeader title="数据卡片管理" />

    <view class="manage-body">
      <view class="summary-bar">
        <text class="summary-text">已开启 <text class="summary-num">{{ enabledCount }}</text>/{{ cards.length }}</text>
        <text v-if="saving" class="summary-saving">保存中…</text>
      </view>

      <view class="card-list">
        <view v-for="(card, index) in cards" :key="card.cardCode" class="card-row">
          <view class="card-info">
            <view class="card-icon">
              <category-icon bare :icon="iconOf(card)" :name="iconNameOf(card)" size="36rpx"/>
            </view>
            <view class="card-text">
              <view class="card-name-line">
                <text class="card-name">{{ card.cardName }}</text>
                <text v-if="card.comingSoon" class="coming-badge">即将上线</text>
              </view>
              <text class="card-desc">{{ descOf(card) }}</text>
            </view>
          </view>
          <view class="card-actions">
            <view
              class="move-btn bl-press-fade"
              :class="{ 'move-btn-disabled': index === 0 }"
              :aria-disabled="index === 0"
              :aria-label="index === 0 ? '已是第一张，不可上移' : '上移'"
              role="button"
              @tap="onMove(index, -1)" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80"
            ><text class="move-btn-arrow">↑</text></view>
            <view
              class="move-btn bl-press-fade"
              :class="{ 'move-btn-disabled': index === cards.length - 1 }"
              :aria-disabled="index === cards.length - 1"
              :aria-label="index === cards.length - 1 ? '已是最后一张，不可下移' : '下移'"
              role="button"
              @tap="onMove(index, 1)" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80"
            ><text class="move-btn-arrow">↓</text></view>
            <switch
              :checked="card.enabled === 1"
              :disabled="saving"
              :color="switchColor"
              @change="onSwitch(card, $event)"
            />
          </view>
        </view>
      </view>
    </view>
  </view>
</template>

<script>
import PageHeader from '@/components/PageHeader.vue'
import CategoryIcon from '@/components/CategoryIcon.vue'
import { useLedgerStore } from '@/store/ledger'
import { useThemeStore } from '@/store/theme'
import { handleError } from '@/utils/error'
import { listDashboardCards, updateDashboardCards } from '@/api/dashboard'
import DesktopTabNav from '@/components/DesktopTabNav.vue'

const CATEGORY_NAME = {
  metrics: '指标',
  chart: '图表',
  quick: '快捷',
}

// 已迁出首页的卡片：排行由分类占比全量图例承担，分类环比在统计页展示；
// 后端 cards/list 仍可能返回旧定义，管理页只展示当前首页职责内的 12 张（7 真实 + 5 占位）。
const REMOVED_CARD_CODES = ['leaderboard', 'category_compare']

// 卡片图标：仅使用 web/src/static/iconfont/symbol-iconfont.js 已确认存在的 SVG Symbol
const CARD_ICON = {
  comingSoon: 'shijushuiju', // 数据/占位
  metrics: 'zoushishuju', // 走势/指标
  chart: 'shujutongji', // 图表/统计
  quick: 'saomiao', // 快捷/扫码
}
const CARD_ICON_NAME = {
  comingSoon: '待开放',
  metrics: '指标',
  chart: '图表',
  quick: '快捷',
}

export default {
  name: 'DashboardManage',
  components: { PageHeader, CategoryIcon, DesktopTabNav },
  data() {
    return {
      cards: [],
      saving: false,
    }
  },
  computed: {
    currentLedgerId() {
      return this.ledgerStore.currentLedgerId
    },
    enabledCount() {
      return this.cards.filter((c) => c.enabled === 1).length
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
  onShow() {
    this.loadCards()
  },
  methods: {
    async loadCards() {
      try {
        if (!this.currentLedgerId) {
          await this.ledgerStore.loadLedgerList()
        }
        if (!this.currentLedgerId) {
          uni.showToast({ title: '请先选择账本', icon: 'none' })
          return
        }
        const all = (await listDashboardCards(this.currentLedgerId)) || []
        this.cards = all.filter((c) => !REMOVED_CARD_CODES.includes(c.cardCode))
      } catch (err) {
        handleError(err)
      }
    },
    iconOf(card) {
      if (card.comingSoon) return CARD_ICON.comingSoon
      return CARD_ICON[card.cardCategory] || CARD_ICON.metrics
    },
    iconNameOf(card) {
      if (card.comingSoon) return CARD_ICON_NAME.comingSoon
      return CARD_ICON_NAME[card.cardCategory] || CARD_ICON_NAME.metrics
    },
    descOf(card) {
      if (card.comingSoon) return '功能开发中，敬请期待'
      const cat = CATEGORY_NAME[card.cardCategory] || '指标'
      return card.cardCode === 'month_budget'
        ? '本月预算总额与进度'
        : card.cardCode === 'month_expense'
          ? '本月支出与环比'
          : card.cardCode === 'month_income'
            ? '本月收入与环比'
            : card.cardCode === 'today'
              ? '今日收支与笔数'
              : card.cardCode === 'last7'
                ? '近7日收支走势'
                : card.cardCode === 'category_pie'
                  ? '本月分类支出占比'
                  : card.cardCode === 'budget_warning'
                    ? '本月总预算与分类预算预警'
                  : `${cat}类卡片`
    },
    async onMove(index, dir) {
      if (this.saving) return
      const target = index + dir
      // 边界项不可移动，直接忽略（视觉已通过 disabled 样式与 aria-label 表达）
      if (target < 0 || target >= this.cards.length) return
      this.saving = true
      const list = [...this.cards]
      const [card] = list.splice(index, 1)
      list.splice(target, 0, card)
      // 重算 sort（按新位置 0..n-1）
      const items = list.map((c, i) => ({ cardCode: c.cardCode, enabled: c.enabled === 1 ? 1 : 0, sort: i }))
      this.cards = list
      try {
        await updateDashboardCards({ ledgerId: this.currentLedgerId, items })
        uni.showToast({ title: '已保存', icon: 'success' })
      } catch (err) {
        await this.loadCards() // 失败重载还原
        handleError(err)
      } finally {
        this.saving = false
      }
    },
    async onSwitch(card, e) {
      if (this.saving) {
        // 恢复为原状态
        card.enabled = card.enabled === 1 ? 0 : 1
        return
      }
      const target = e.detail.value ? 1 : 0
      const origin = card.enabled
      card.enabled = target // 乐观更新
      this.saving = true
      try {
        await updateDashboardCards({
          ledgerId: this.currentLedgerId,
          items: [{ cardCode: card.cardCode, enabled: target }],
        })
        uni.showToast({ title: '已保存', icon: 'success' })
      } catch (err) {
        card.enabled = origin // 失败回滚
        handleError(err)
      } finally {
        this.saving = false
      }
    },
  },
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
.manage-page {
  min-height: 100vh;
  background: var(--bg);
  padding-bottom: 60rpx;
}
.summary-bar {
  margin: 20rpx 24rpx 0;
  padding: 20rpx 24rpx;
  background: var(--surface);
  border-radius: 12rpx;
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.summary-text { font-size: 26rpx; color: var(--text-secondary); }
.summary-num { font-size: 32rpx; font-weight: bold; color: var(--color-primary-500); }
.summary-saving { font-size: 24rpx; color: var(--color-primary-500); }
.card-list { margin: 20rpx 24rpx 0; }
.card-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 24rpx;
  margin-bottom: 16rpx;
  background: var(--surface);
  border-radius: 12rpx;
}
.card-info { display: flex; align-items: center; flex: 1; min-width: 0; }
.card-icon {
  width: 72rpx;
  height: 72rpx;
  border-radius: 50%;
  background: var(--color-primary-50);
  display: flex;
  align-items: center;
  justify-content: center;
  margin-right: 20rpx;
  flex-shrink: 0;
}
.card-icon :deep(.ci) {
  width: 36rpx;
  height: 36rpx;
}
/* D 主题圆底可见性（2026-12-10）：--color-primary-50 (#1A1A1F) 对卡片 surface (#15151A) 仅 1.05:1，
   深色下改用主题内中间灰 --color-secondary-500 (#6E6E7A，≥3:1)；浅色主题不变 */
[data-theme="D"] .card-icon,
.theme-D .card-icon {
  background: var(--color-secondary-500);
}
.card-text { flex: 1; min-width: 0; }
.card-name-line { display: flex; align-items: center; }
.card-name { font-size: 28rpx; font-weight: bold; color: var(--text-primary); }
.coming-badge {
  margin-left: 12rpx;
  padding: 2rpx 12rpx;
  font-size: 20rpx;
  color: var(--color-warning-700);
  background: var(--color-warning-100);
  border-radius: 6rpx;
}
.card-desc { margin-top: 6rpx; font-size: 22rpx; color: var(--text-tertiary); display: block; }
.card-actions { display: flex; align-items: center; }
/* 排序按钮：视觉图标固定 52rpx 圆钮，可点击命中区通过 padding 扩至 88rpx（触达规范） */
.move-btn {
  position: relative;
  width: 52rpx;
  height: 52rpx;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 30rpx;
  color: var(--color-primary-500);
  background: var(--color-primary-50);
  border-radius: 10rpx;
  margin-right: 12rpx;
  padding: 18rpx;
  background-clip: content-box;
}
.move-btn-arrow {
  line-height: 1;
}
.move-btn-disabled {
  opacity: 0.35;
  color: var(--text-secondary);
  background: var(--color-secondary-100);
}

/* #ifdef H5 */
/* 宽屏普通浏览器：卡片管理限宽居中；保留单列排序语义与开关保存逻辑。 */
@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  html:not(.bl-ios-standalone) .manage-page {
    padding-bottom: 40px;
  }
  /* 页头保持全宽锚点与默认页头一致，仅正文维持原 900px 内容宽度。 */
  html:not(.bl-ios-standalone) .manage-body {
    max-width: 900px;
    margin: 0 auto;
  }
}
/* #endif */

@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  /* PC 二级页字阶（2026-12-09） */

.summary-num { font-size: var(--pc-font-card-title); }
.summary-text { font-size: var(--pc-font-secondary); }
.summary-saving, .coming-badge, .card-desc { font-size: var(--pc-font-caption); }
.move-btn { font-size: var(--pc-font-body); }
}

/* 宽屏普通浏览器：复用 DesktopTabNav 固定左栏，仅让本页根节点右移出左栏。 */
@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  html.bl-desktop-mode .manage-page {
    padding-left: var(--bl-desktop-nav-width, 216px);
    box-sizing: border-box;
  }
}
</style>
