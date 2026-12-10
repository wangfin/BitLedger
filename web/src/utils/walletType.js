/**
 * 钱包类型两级定义：分组 + 类型
 * - type 为两位编码：分组*10 + 序号（如 11 = 资金·现金）
 * - group 分组：1资金 2信贷 3充值 4理财 5二手货物 6债务
 * - icon 为 SVG symbol id 后缀（WalletIcon 渲染为 #icon-<icon>；2026-12-10 更正：
 *   已不是 iconfont 类名，钱包图标统一走 symbol，字体图标 iconClass 仅分类展示仍在用）
 */

/**
 * 分组数组
 * @type {Array<{group:Number, name:String}>}
 */
export const GROUPS = [
  { group: 1, name: '资金账户' },
  { group: 2, name: '信贷账户' },
  { group: 3, name: '充值账户' },
  { group: 4, name: '投资理财' },
  { group: 5, name: '二手货物' },
  { group: 6, name: '债务' },
]

/**
 * 类型数组（完整 6 组，含各组自定义 type=x9）
 * @type {Array<{type:Number, group:Number, name:String, icon:String}>}
 */
export const WALLET_TYPES = [
  // 1 资金
  { type: 11, group: 1, name: '现金', icon: 'jinbi' },
  { type: 12, group: 1, name: '支付宝', icon: 'zhuanzhang' },
  { type: 13, group: 1, name: '微信', icon: 'zhuanzhang' },
  { type: 14, group: 1, name: '银行卡', icon: 'yinhangka' },
  { type: 15, group: 1, name: 'QQ钱包', icon: 'qiandai' },
  { type: 16, group: 1, name: '京东金融', icon: 'banka' },
  { type: 19, group: 1, name: '自定义', icon: 'gengduo' },
  // 2 信贷
  { type: 21, group: 2, name: '信用卡', icon: 'xinyongka' },
  { type: 22, group: 2, name: '花呗', icon: 'fenqifukuan' },
  { type: 23, group: 2, name: '白条', icon: 'daikuan' },
  { type: 29, group: 2, name: '自定义', icon: 'gengduo' },
  // 3 充值
  { type: 31, group: 3, name: '会员卡', icon: 'jihuoka' },
  { type: 32, group: 3, name: '公交卡', icon: 'jiaotongchuhang' },
  { type: 33, group: 3, name: '饭卡', icon: 'canyinmeishi' },
  { type: 34, group: 3, name: '押金', icon: 'diya' },
  { type: 39, group: 3, name: '自定义', icon: 'gengduo' },
  // 4 理财
  { type: 41, group: 4, name: '基金', icon: 'jijin' },
  { type: 42, group: 4, name: '股票', icon: 'touzizijin' },
  { type: 43, group: 4, name: '保险', icon: 'baoxian' },
  { type: 44, group: 4, name: '虚拟货币', icon: 'xunihuobi' },
  { type: 49, group: 4, name: '自定义', icon: 'gengduo' },
  // 5 二手货物
  { type: 51, group: 5, name: '房子', icon: 'fangdai' },
  { type: 52, group: 5, name: '车子', icon: 'qiche' },
  { type: 59, group: 5, name: '自定义', icon: 'gengduo' },
  // 6 债务
  { type: 61, group: 6, name: '应付款', icon: 'jiekuan' },
  { type: 62, group: 6, name: '应收款', icon: 'daiyangshoukuan' },
  { type: 63, group: 6, name: '报销账户', icon: 'butiebaoxiao' },
]

/**
 * 获取某分组下的类型列表
 * @param {Number} group 分组编码
 * @returns {Array} 类型数组
 */
export function getTypesByGroup(group) {
  return WALLET_TYPES.filter((item) => item.group === group)
}

/**
 * 根据类型码取类型名
 * @param {Number} type 类型码（如 11）
 * @returns {String}
 */
export function getTypeName(type) {
  const t = WALLET_TYPES.find((x) => x.type === Number(type))
  return t ? t.name : '未知'
}

/**
 * 根据类型码取图标（iconfont 类名后缀）
 * @param {Number} type 类型码
 * @returns {String}
 */
export function getTypeIcon(type) {
  const t = WALLET_TYPES.find((x) => x.type === Number(type))
  return t ? t.icon : ''
}

/**
 * 品牌官方图标映射（钱包领域专用，非通用图标机制）
 * - 仅 type=12 支付宝 / type=13 微信 且 icon 为空或为旧默认 'zhuanzhang' 时，返回本地官方图标路径；
 * - 用户自定义非默认 icon 时返回 ''（保留原展示，不擅覆盖）；
 * - 按类型码匹配（接受 Number 或数字字符串），不以钱包名称匹配品牌。
 * @param {Number|String} type 钱包类型码（如 12 / '12'）
 * @param {String} icon 钱包持久化图标（wallet.icon）
 * @returns {String} 本地官方图标路径；不命中品牌时返回 ''
 */
export function getBrandIcon(type, icon) {
  const brand = BRAND_WALLET_ICONS[Number(type)]
  if (!brand) return ''
  // 仅接管空图标或旧默认图标；用户自定义非默认 icon 保留
  if (icon && icon !== BRAND_LEGACY_DEFAULT_ICON) return ''
  return brand
}

// 品牌官方图标本地资源（原始字节，见 docs/图标清单.md 2026-10-07 品牌例外节）
const BRAND_WALLET_ICONS = {
  12: '/static/icons/brands/alipay.jpg',
  13: '/static/icons/brands/wechat.jpg',
}
// 钱包类型 12/13 的旧默认图标（与 WALLET_TYPES 中 icon 一致，仅用于判断是否可被品牌图标接管）
const BRAND_LEGACY_DEFAULT_ICON = 'zhuanzhang'

/**
 * 根据分组编码取组名
 * @param {Number} group 分组编码
 * @returns {String}
 */
export function getGroupName(group) {
  const g = GROUPS.find((x) => x.group === Number(group))
  return g ? g.name : ''
}