<template>
  <view class="ci" :class="[tone, bare ? 'ci-bare' : '']">
    <image v-if="brandSrc" class="ci-brand-img" :style="{ width: size, height: size }" :src="brandSrc" mode="aspectFit" @error="onImgError" />
    <svg v-else-if="displayIcon && svgVisible" class="ci-svg" :style="{ width: size, height: size }"><use :href="'#icon-' + displayIcon"/></svg>
    <!-- 缺图/空 icon/品牌图失败且原 SVG 不可用时回退通用中性图形（icon-gengduo），不显示单字/字母 -->
    <svg v-else class="ci-svg" :style="{ width: size, height: size }" role="img" :aria-label="name"><use :href="'#icon-gengduo'"/></svg>
  </view>
</template>
<script>
import { symbolVersion, ensureSymbolDefs } from '@/assets/iconfont/symbol-loader'

// 分类品牌官方图标映射（购物品牌例外，见 docs/图标清单.md 2026-10-08 品牌例外节）
// - 仅当 name 严格等于 淘宝/京东/拼多多 且 icon 为空或旧默认 'gouwu' 时显示官方本地图标；
// - 用户自定义非默认 icon 保留原展示（原 SVG / 通用图形兜底）；不模糊匹配（淘宝购物/京东金融等不命中）；
// - 图片加载失败回退原 SVG / 通用图形兜底；name / icon 变化重置失败状态。
const BRAND_CATEGORY_ICONS = {
  淘宝: '/static/icons/brands/taobao.jpg',
  京东: '/static/icons/brands/jd.jpg',
  拼多多: '/static/icons/brands/pinduoduo.jpg',
}
// 分类 27/29/30（淘宝/拼多多/京东）预置默认 icon（共用，不能原位改），仅用于判断是否可被品牌图标接管
const BRAND_LEGACY_DEFAULT_ICON = 'gouwu'

// 通用金融六图分类语义兼容（本地映射，不改共用 symbol 与数据库）
// - 仅 name / icon 均严格等于以下组合时映射到新图；其它任何组合保持原 this.icon；
// - 不模糊名称匹配：name='走势指标'/'股票分析' 等 + zoushishuju、name='钱包' + yinhangka、
//   不同名称的保单 + baoxianzhengjian 等均保留旧 SVG；
// - 收入/支出股票靠旧 icon（zoushishuju/bodongfenxi）区分，无需新增 type 字段或 API。
const CATEGORY_FINANCE_ICONS = {
  '股票|bodongfenxi': 'gupiao2', // 支出·股票
  '股票|zoushishuju': 'gupiao2-shouru', // 收入·股票
  '基金|jijin': 'jijin2', // 基金（收/支共用旧 jijin）
  '保险|baoxian': 'baoxian2', // 保险
  '银行卡|yinhangka': 'yinhangka2', // 银行卡
  '车险|baoxianzhengjian': 'chexian', // 车险（旧共用 baoxianzhengjian）
}

// 仅自有 key 严格命中映射；constructor/toString/__proto__/hasOwnProperty 等原型键名不误判
function resolveFinanceIcon(name, icon) {
  const key = name + '|' + icon
  return Object.prototype.hasOwnProperty.call(CATEGORY_FINANCE_ICONS, key)
    ? CATEGORY_FINANCE_ICONS[key]
    : icon
}

export default {
  name: 'CategoryIcon',
  props: {
    icon: { type: String, default: '' },
    name: { type: String, default: '' },
    size: { type: String, default: '64rpx' }, // 图标尺寸（默认 64rpx，适配手绘彩色细节）
    tone: { type: String, default: '' },
    bare: { type: Boolean, default: false } // 去圆底（用于外层已有语义背景的容器）
  },
  data() {
    return {
      svgVisible: false, // 仅 H5 下动态校验 #icon-<icon> 是否存在后置为 true；非 H5 直接视为可用
      imgError: false, // 品牌图片加载失败标记：失败后回退原 SVG / 通用图形兜底
    }
  },
  computed: {
    // 命中品牌映射且未加载失败时返回本地官方图标路径，否则空字符串（走原 SVG / 通用图形兜底）
    brandSrc() {
      if (this.imgError) return ''
      // 仅自有 key 严格命中；constructor/toString/__proto__/hasOwnProperty 等原型键名不误命中
      if (!Object.prototype.hasOwnProperty.call(BRAND_CATEGORY_ICONS, this.name)) return ''
      const src = BRAND_CATEGORY_ICONS[this.name]
      if (this.icon && this.icon !== BRAND_LEGACY_DEFAULT_ICON) return ''
      return src
    },
    // 分类语义兼容后的目标 icon：命中通用金融六图组合时为新图名，否则原 this.icon
    resolvedIcon() {
      return resolveFinanceIcon(this.name, this.icon)
    },
    // 实际渲染 icon：H5 下若映射出的新 symbol 缺失则回退原 this.icon（避免突然空白）；
    // SSR / 无 document 沿原路径直接返回映射结果
    displayIcon() {
      const r = this.resolvedIcon
      if (r === this.icon || typeof document === 'undefined') return r
      // 读取外部 symbol 版本：symbolVersion > 0 表示 symbol-loader 已挂载，值变化时本 computed 重算
      return symbolVersion.value > 0 && document.getElementById('icon-' + r) ? r : this.icon
    },
  },
  watch: {
    icon: {
      immediate: true,
      handler() {
        this.imgError = false
        this.refreshSvgVisible()
      },
    },
    // name / icon 变化时重置品牌图片加载失败状态，并随 name/icon 重查 displayIcon 对应 symbol
    name() {
      this.imgError = false
      this.refreshSvgVisible()
    },
  },
  mounted() {
    this.refreshSvgVisible()
    // 外部 symbol 集晚到时重新校验；模块内单次请求，失败保留内联通用回退
    this._unwatchSymbols = this.$watch(() => symbolVersion.value, () => this.refreshSvgVisible())
    ensureSymbolDefs()
  },
  beforeUnmount() {
    if (this._unwatchSymbols) this._unwatchSymbols()
  },
  methods: {
    onImgError() {
      this.imgError = true
    },
    // 非 H5（无 document，如小程序/SSR）：不查 DOM，直接渲染 SVG（沿用原逻辑）
    // H5：symbol 由 symbol-loader 挂到 #__svgdefs，仅在目标 #icon-<displayIcon> 存在时渲染 SVG，否则回退通用图形兜底
    refreshSvgVisible() {
      const target = this.displayIcon
      if (!target || typeof document === 'undefined') {
        this.svgVisible = !!target
        return
      }
      this.svgVisible = !!document.getElementById('icon-' + target)
    },
  },
}
</script>
<style scoped>
.ci {
  width: 80rpx;
  height: 80rpx;
  border-radius: 50%;
  background: var(--color-primary-100);
  display: flex;
  align-items: center;
  justify-content: center;
}
.ci-bare {
  background: transparent;
}
/* D 主题圆底可见性（2026-12-10 第三轮）：--color-primary-100 (D #25252B) 对卡片 surface (#15151A) 约 1.19:1，
   深色下改用主题内中间灰 --color-secondary-500 (#6E6E7A，实测 3.62:1)；浅色主题与 ci-bare 透明底不变 */
[data-theme="D"] .ci:not(.ci-bare),
.theme-D .ci:not(.ci-bare) {
  background: var(--color-secondary-500);
}
.ci-svg {
  width: 64rpx;
  height: 64rpx;
} /* 彩色原色自动呈现 */
.ci-brand-img {
  display: block;
  object-fit: contain;
} /* 品牌官方图标：原色展示、保持纵横比（aspectFit），不加染色/灰度/裁切滤镜 */
</style>
