import { get } from '@/utils/request'

/**
 * Token Monitor（上游额度/用量监控）相关接口
 * 后端：GET /token-monitor/access、GET /token-monitor/snapshot
 * 说明：浏览器只需携带 BitLedger JWT；上游由后端代理读取（Basic 凭据在服务端），
 * 本模块绝不请求上游 URL，也不向后端传身份字段。
 *
 * 后端已按 0.54 契约裁剪，本契约即快照出参（TokenMonitorSnapshotVO）：
 * {
 *   updatedAt: string|null,           // ISO-8601 UTC，解析失败为 null
 *   periods: {                        // 三周期；缺失为 null
 *     today|month|allTime: {
 *       totalTokens: number|null,     // 整数，JSON number（BigDecimal/超界为 null）
 *       costUsd: number|string|null,  // 金额，最多 8 位小数（展示时安全 Number）
 *       openCodeTokens: number|null,
 *       tools: Array<{clientId, clientName, tokens, costUsd}> | null,   // [0..64]，tokens 降序
 *       models: Array<{clientId, clientName, modelName, tokens, costUsd}> | null, // [0..200]
 *     }
 *   },
 *   limits: {                         // 缺失为 null
 *     providers: Array<{             // 固定白名单顺序，多账户按输入顺序
 *       provider: string, providerName: string, accountNo: number|null,
 *       planLabel: string|null, status: string, stale: boolean|null,
 *       updatedAt: string|null, windows: Array<{   // [0..32]/账号，kind 固定顺序
 *         kind: 'session'|'daily'|'weekly'|'billing', metric: 'credits'|'spend'|null,
 *         label: string|null, used: number|string|null, limit: number|string|null,
 *         remaining: number|string|null, usedPercent: number|null, remainingPercent: number|null,
 *         resetsAt: string|null, currency: string|null, additional: boolean|null, showMeter: boolean,
 *       }> | null,
 *     }>,
 *   },
 *   devices: Array<{                  // 缺失为 null，存在合法空数组为 []
 *     deviceId: string|null, hostname: string|null, platform: string|null,
 *     osName: string|null, osVersion: string|null, stale: boolean|null, updatedAt: string|null,
 *     today|month|allTime: { totalTokens: number|null } | null,  // 仅 totalTokens
 *   }>,
 *   history: {                        // 新增于 0.54，缺失为 null
 *     daily: Array<{key, tokens, costUsd, activeTimeMs}> | null,   // [0..30] 升序
 *     monthly: Array<{key, tokens, costUsd, activeTimeMs}> | null, // [0..12] 升序
 *   },
 * }
 *  注意：数字字段后端严格 JSON number（不接受字符串）；本前端展示一律安全 Number，
 * 非法显示为 —；绝不渲染任何身份/余额/会话/项目字段。
 *  showMeter 按 0.54 语义：缺失代表 true（默认显示仪表），仅显式 false 才为 false。
 */

/**
 * 当前用户是否有权访问 Token Monitor
 * @returns {Promise<Boolean>} 有权为 true；功能未启用或不在白名单为 false
 */
export function getTokenMonitorAccess() {
  return get('/token-monitor/access')
}

/**
 * 获取 Token Monitor 用量/额度快照（后端已裁剪字段，不含 accountKey/accountEmail 等身份字段）
 * @returns {Promise<Object>} TokenMonitorSnapshotVO（见文件头契约注释）
 */
export function getTokenMonitorSnapshot() {
  return get('/token-monitor/snapshot')
}
