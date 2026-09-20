/**
 * 格式化工具：金额、日期、枚举映射
 */

/**
 * 金额格式化（分 -> 元）
 * @param {Number|String} value 金额（单位：分）
 * @param {Number} decimals 保留小数位，默认 2
 * @returns {String} 如 "12.34"
 */
export function fenToYuan(value, decimals = 2) {
  if (value === null || value === undefined || value === '') return '0.00'
  const num = Number(value) / 100
  if (Number.isNaN(num)) return '0.00'
  return num.toFixed(decimals)
}

/**
 * 金额格式化（元 -> 元，千分位）
 * @param {Number|String} value 金额（单位：元）
 * @returns {String} 如 "1,234.56"
 */
export function formatYuan(value) {
  if (value === null || value === undefined || value === '') return '0.00'
  const num = Number(value)
  if (Number.isNaN(num)) return '0.00'
  return num.toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
}

/**
 * 日期格式化
 * @param {String|Number|Date} date 可被 Date 解析的日期
 * @param {String} fmt 格式，默认 'YYYY-MM-DD HH:mm:ss'
 * @returns {String}
 */
export function formatDate(date, fmt = 'YYYY-MM-DD HH:mm:ss') {
  if (date === null || date === undefined || date === '') return ''
  const d = new Date(date)
  if (Number.isNaN(d.getTime())) return ''
  const pad = (n) => (n < 10 ? '0' + n : '' + n)
  return fmt
    .replace('YYYY', d.getFullYear())
    .replace('MM', pad(d.getMonth() + 1))
    .replace('DD', pad(d.getDate()))
    .replace('HH', pad(d.getHours()))
    .replace('mm', pad(d.getMinutes()))
    .replace('ss', pad(d.getSeconds()))
}

/**
 * 账单类型枚举映射（1支出 2收入 3转账）
 */
export const BILL_TYPE = {
  1: '支出',
  2: '收入',
  3: '转账',
}

export function billTypeName(type) {
  return BILL_TYPE[type] || '未知'
}

/**
 * 钱包类型枚举映射（1现金 2银行卡 3支付宝 4微信）
 */
export const WALLET_TYPE = {
  1: '现金',
  2: '银行卡',
  3: '支付宝',
  4: '微信',
}

export function walletTypeName(type) {
  return WALLET_TYPE[type] || '未知'
}

/**
 * 图标名称 -> iconfont 完整类名
 * @param {String} icon 图标（iconfont 类名后缀，如 'canyinmeishi'）
 * @returns {String} 完整类名，如 'iconfont icon-canyinmeishi'；为空返回 ''
 */
export function iconClass(icon) {
  return icon ? `iconfont icon-${icon}` : ''
}