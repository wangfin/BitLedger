<template>
  <image
    v-if="brandSrc"
    class="wallet-brand-img"
    :style="{ width: size, height: size }"
    :src="brandSrc"
    mode="aspectFit"
    @error="onImgError"
  />
  <svg
    v-else-if="genericIcon && genericSvgVisible"
    class="wallet-svg"
    :style="{ width: size, height: size }"
  ><use :href="'#icon-' + genericIcon"/></svg>
  <!-- 缺品牌/新金融接管时不再渲染 slot 文字：持久化 icon 有效用该现有 SVG，icon 为空用旧默认，缺失/未知回退通用中性图形 -->
  <svg
    v-else
    class="wallet-svg"
    :style="{ width: size, height: size }"
  ><use :href="'#icon-' + fallbackIcon"/></svg>
</template>
<script>
import { getBrandIcon, getTypeIcon } from '@/utils/walletType'
import { symbolVersion, ensureSymbolDefs } from '@/assets/iconfont/symbol-loader'

/**
 * 钱包领域图标组件（官方品牌图 + 通用金融六图新图 + 通用图形回退，无文字兜底）
 * - 仅当钱包类型为 12 支付宝 / 13 微信 且 icon 为空或为旧默认 'zhuanzhang' 时显示官方本地图标（brandSrc 优先）；
 * - 类型严格 Number==14/41/42/43（银行卡/基金/股票/保险）且 icon 为空或该类型已证默认时，
 *   显示对应通用金融新 symbol（yinhangka2/jijin2/gupiao2/baoxian2）；用户自定义非默认 icon 保留原展示；
 * - 其余钱包类型 / 自定义 icon 走 fallbackIcon：持久化 icon 有效时用该现有 SVG（含自定义/显式新图，不覆盖），
 *   icon 为空时用 getTypeIcon(type) 默认（不改持久化数据），15/16/34 的旧默认（kabao/gouwu1/quan）
 *   按 WALLET_LEGACY_ICONS 显示新图（存量钱包不改数据库），缺失/未知 symbol 回退通用 gengduo 图形；
 * - 自定义钱包（type=19/29/39/49/59）icon 为空或旧默认时显示中性钱袋占位（symbol zhongxing-qianbao，钱袋+问号吊牌），
 *   用户自定义非默认 icon 仍保留；
 * - 名称严格映射（本地，仅 icon 为空或旧默认 gengduo/kabao 时接管）：'美团月付'→yuefu、
 *   '数字人民币'/'数字人名币'（用户实际错字）→shuzihuobi；键必须完全相等，不模糊匹配、原型键安全；
 *   名称映射优先于类型占位；WalletTypePicker 等无钱包名称的场景不传 name，保持类型默认图；
 * - 品牌图片加载失败回退 fallbackIcon SVG；type / icon / name 变化时重置加载失败状态并重查 symbol，允许重新尝试。
 */
export default {
  name: 'WalletIcon',
  props: {
    // 钱包类型（Number 或数字字符串，如 12 / '12'）
    type: { type: [Number, String], default: null },
    // 钱包持久化图标（wallet.icon）
    icon: { type: String, default: '' },
    // 钱包名称（wallet.name，仅用于严格名称映射；类型选择器等无名称场景不传）
    name: { type: String, default: '' },
    // 品牌图片尺寸（保持与各入口原图标一致）
    size: { type: String, default: '40rpx' },
  },
  data() {
    return {
      imgError: false, // 品牌图片加载失败标记：失败后回退 fallbackIcon SVG
      genericSvgVisible: false, // 仅 H5 下动态校验 #icon-<genericIcon> 是否存在后置为 true；非 H5 直接视为可用
    }
  },
  computed: {
    // 命中品牌映射且未加载失败时返回本地官方图标路径，否则空字符串（走 generic / fallbackIcon）
    brandSrc() {
      if (this.imgError) return ''
      return getBrandIcon(this.type, this.icon)
    },
    // 通用金融六图局部映射：类型严格 Number==14/41/42/43 且 icon 为空或该类型已证默认
    // （不改 getBrandIcon / WALLET_TYPES 持久化 icon 或数据库，本地 4 条）
    // 名称精确命中的钱包不使用通用六图（名称映射优先于类型默认图）
    genericIcon() {
      if (resolveWalletNameIcon(this.name, this.icon)) return ''
      const t = Number(this.type)
      const m = WALLET_GENERIC_ICONS[t]
      if (!m) return ''
      // 仅接管空 icon 或该类型默认 icon；用户自定义非默认 icon 保留
      if (this.icon && this.icon !== m.legacy) return ''
      return m.target
    },
    // 兜底 SVG（取代原 slot 文字）：只用于缺品牌/新金融接管的分支
    // - 持久化 icon 非空且该 symbol 存在 → 用该现有 SVG（含用户自定义/显式新图，不覆盖）；
    // - 名称严格命中且 icon 为空/旧默认 → 名称专属新图（优先于类型默认与占位）；
    // - icon 为空 → 用既有 getTypeIcon(type) 默认（2026-12-10 起 15/16/34 的默认已换成新图）；
    // - icon 仍是该类型旧默认 → 按 WALLET_LEGACY_ICONS 显示新图（存量钱包不改数据库，自定义 icon 原样保留）；
    // - 自定义钱包（type x9）icon 为空 / 旧默认 → 中性钱袋占位；
    // - 缺失/未知 symbol → 回退通用中性图形 gengduo（非文字）。type/icon/name 变化随依赖自动重算。
    fallbackIcon() {
      let candidate = resolveWalletNameIcon(this.name, this.icon) || this.icon || getTypeIcon(this.type)
      if (!candidate) return GENERIC_SYMBOL
      const legacy = WALLET_LEGACY_ICONS[Number(this.type)]
      if (legacy && candidate === legacy.legacy) candidate = legacy.target
      // 自定义类型走到这里只可能是 icon 为空或旧默认（其余自定义 icon 原样保留）
      if (candidate === 'gengduo' && CUSTOM_WALLET_TYPES.has(Number(this.type))) candidate = CUSTOM_WALLET_PLACEHOLDER
      if (typeof document === 'undefined') return candidate
      // 读取外部 symbol 版本：symbolVersion > 0 表示 symbol-loader 已挂载，值变化时本 computed 重算
      return symbolVersion.value > 0 && document.getElementById('icon-' + candidate) ? candidate : GENERIC_SYMBOL
    },
  },
  watch: {
    // 类型/图标/名称变化时重置加载失败状态并重查新 symbol，允许重新尝试品牌图片
    type() {
      this.imgError = false
      this.refreshGenericSvgVisible()
    },
    icon() {
      this.imgError = false
      this.refreshGenericSvgVisible()
    },
    name() {
      this.imgError = false
      this.refreshGenericSvgVisible()
    },
  },
  mounted() {
    this.refreshGenericSvgVisible()
    // 外部 symbol 集晚到时重新校验；模块内单次请求，失败保留内联通用回退
    this._unwatchSymbols = this.$watch(() => symbolVersion.value, () => this.refreshGenericSvgVisible())
    ensureSymbolDefs()
  },
  beforeUnmount() {
    if (this._unwatchSymbols) this._unwatchSymbols()
  },
  methods: {
    onImgError() {
      this.imgError = true
    },
    // 非 H5（无 document，如小程序/SSR）：不查 DOM，直接视为可用（沿用原逻辑）
    // H5：新 symbol 由 symbol-loader 挂载，存在时渲染 SVG；缺失走 fallbackIcon（持久化 icon / 旧默认 / 通用 gengduo），不突然空白
    refreshGenericSvgVisible() {
      const target = this.genericIcon
      if (!target || typeof document === 'undefined') {
        this.genericSvgVisible = !!target
        return
      }
      this.genericSvgVisible = !!document.getElementById('icon-' + target)
    },
  },
}
// 通用中性图形回退 symbol（用于缺失/未知 icon，非文字；已确认 icon-gengduo 存在于共用 symbol 集）
const GENERIC_SYMBOL = 'gengduo'
// 钱包类型 14/41/42/43 的通用金融新图映射（本地，仅接管默认 icon/空 icon）
const WALLET_GENERIC_ICONS = {
  14: { legacy: 'yinhangka', target: 'yinhangka2' }, // 银行卡
  41: { legacy: 'jijin', target: 'jijin2' }, // 基金
  42: { legacy: 'touzizijin', target: 'gupiao2' }, // 股票
  43: { legacy: 'baoxian', target: 'baoxian2' }, // 保险
}
// 钱包类型默认图标迁移（2026-12-10）：WALLET_TYPES 已改用新图，存量钱包持久化的旧默认按类型接管显示新图
const WALLET_LEGACY_ICONS = {
  15: { legacy: 'kabao', target: 'qiandai' }, // QQ 钱包：卡包 → 钱袋
  16: { legacy: 'gouwu1', target: 'banka' }, // 京东金融：购物袋 → 银行卡（近似通用图，非品牌图）
  34: { legacy: 'quan', target: 'diya' }, // 押金：票券 → 抵押
  44: { legacy: 'huangjin', target: 'xunihuobi' }, // 虚拟货币：金条 → 虚拟币（2026-12-10 第二轮草稿接入）
  52: { legacy: 'qichuang', target: 'qiche' }, // 车子：旧车厢图 → 小汽车（2026-12-10 第二轮草稿接入）
}
// 自定义钱包类型（各组 type=x9）：icon 为空或旧默认时用中性钱袋占位（钱袋+问号吊牌，“未指定/待核”语义）
const CUSTOM_WALLET_TYPES = new Set([19, 29, 39, 49, 59])
const CUSTOM_WALLET_PLACEHOLDER = 'zhongxing-qianbao'
// 钱包名称严格映射（本地，仅接管空 icon 或旧默认 gengduo/kabao；不模糊匹配，原型键安全）
const WALLET_NAME_ICONS = {
  '美团月付': 'yuefu',
  '数字人民币': 'shuzihuobi',
  // 用户实际钱包名含错字，两种写法都精确命中
  '数字人名币': 'shuzihuobi',
}
const WALLET_NAME_LEGACY_ICONS = new Set(['', 'gengduo', 'kabao'])

// 仅自有 key 严格命中；constructor/toString/__proto__ 等原型键名不误判
function resolveWalletNameIcon(name, icon) {
  if (!Object.prototype.hasOwnProperty.call(WALLET_NAME_ICONS, name)) return ''
  // 仅接管空 icon 或旧默认；用户自定义非默认 icon 保留
  if (icon && !WALLET_NAME_LEGACY_ICONS.has(icon)) return ''
  return WALLET_NAME_ICONS[name]
}
</script>
<style scoped>
/* 品牌官方图标：原色展示、保持纵横比（aspectFit），不加染色/灰度/裁切滤镜 */
.wallet-brand-img {
  display: block;
  object-fit: contain;
}
/* 通用金融新图：沿用现有 size，不新增 80rpx 圆底，避免列表布局变化 */
.wallet-svg {
  display: block;
}
</style>
