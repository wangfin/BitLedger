import { defineStore } from 'pinia'
import { getSessionGeneration } from '@/utils/authToken'

/**
 * 查看范围（仅查看页使用，内存态，不写 storage、不落账号偏好）。
 *
 * 语义：
 * - current：跟随当前账本（默认）
 * - all：动态“全部账本”，请求只传明确的 all 模式，由后端解析，前端不展开快照
 * - ids：固定自选（单本/多个/手勾全）；保存用户当时确认的整组 id，不因列表刷新静默缩小
 *
 * 账号/会话隔离：以 authToken 的 sessionGeneration 为代际，代际变化（登录/登出/切换账号）
 * 立即回到默认 current 并清空 ids；不持久化，因此刷新/新会话不会串数据。
 *
 * 权限：前端只做“当前可见启用列表”的失效提示与草稿防部分落地，是否授权仍由后端判定。
 */
export const SCOPE_CURRENT = 'current'
export const SCOPE_ALL = 'all'
export const SCOPE_IDS = 'ids'

function activeOf(list) {
  return (list || []).filter((item) => item && item.status === 0)
}

export const useLedgerScopeStore = defineStore('ledgerScope', {
  state: () => ({
    generation: null,
    mode: SCOPE_CURRENT,
    ids: [],
  }),
  getters: {
    isCurrentMode(state) {
      return state.mode === SCOPE_CURRENT
    },
    isAllMode(state) {
      return state.mode === SCOPE_ALL
    },
    fixedIds(state) {
      return state.ids.slice()
    },
  },
  actions: {
    /** 每次进入查看页/应用范围前调用，确保内存态属于当前登录代际。 */
    ensureSession() {
      const gen = getSessionGeneration()
      if (this.generation !== gen) {
        this.generation = gen
        this.mode = SCOPE_CURRENT
        this.ids = []
      }
      return this.generation
    },
    /**
     * 应用一个查看范围。固定自选必须整组有效且非空，任一失效/空则整体失败、不部分落地。
     * 已应用过的固定集合不会因账本列表变化被这里改写。
     * @param {{mode:String, ids:Array}} next
     * @param {Array} activeList 当前可见启用账本列表（仅用于前端失效提示，不是授权依据）
     * @returns {Boolean}
     */
    applyScope(next, activeList) {
      this.ensureSession()
      const mode = next && next.mode
      if (mode === SCOPE_CURRENT) {
        this.mode = SCOPE_CURRENT
        this.ids = []
        return true
      }
      if (mode === SCOPE_ALL) {
        this.mode = SCOPE_ALL
        this.ids = []
        return true
      }
      if (mode === SCOPE_IDS) {
        const activeIds = new Set(activeOf(activeList).map((item) => String(item.id)))
        const ids = []
        ;((next && next.ids) || []).forEach((id) => {
          const text = String(id)
          if (ids.indexOf(text) === -1) ids.push(text)
        })
        if (ids.length === 0) return false
        // 任一所选不在当前启用列表：整组拒绝，不保留“能用的部分”。
        if (!ids.every((id) => activeIds.has(id))) return false
        this.mode = SCOPE_IDS
        this.ids = ids
        return true
      }
      return false
    },
    /**
     * 已应用固定集合中当前不可见的 id（删除/停用/列表未刷新）。
     * 只读、不修改已应用集合；用于组件提示“请重新应用”。
     * @param {Array} activeList
     * @returns {String[]}
     */
    missingIds(activeList) {
      this.ensureSession()
      if (this.mode !== SCOPE_IDS) return []
      const activeIds = new Set(activeOf(activeList).map((item) => String(item.id)))
      return this.ids.filter((id) => !activeIds.has(String(id)))
    },
    /**
     * 生成请求范围描述，供真实多账本接口使用：
     * - all：只传 mode=all，不展开当前前端快照
     * - ids：原样传固定整组 id（即使其中已有失效项，也不私自缩小/回退 current；由后端判定）
     * - current：仅在用户明确选择“跟随当前账本”时，传当前账本 id
     * 调用方必须按 mode 分支，不得用 ids.length > 1 判断是否走 scope。
     * @param {String|Number} currentLedgerId
     * @returns {{mode:String, ids?:String[]}}
     */
    getRequestScope(currentLedgerId) {
      this.ensureSession()
      if (this.mode === SCOPE_ALL) return { mode: SCOPE_ALL }
      if (this.mode === SCOPE_IDS) return { mode: SCOPE_IDS, ids: this.ids.slice() }
      const id = currentLedgerId === null || currentLedgerId === undefined
        ? null
        : String(currentLedgerId)
      return { mode: SCOPE_CURRENT, ids: id ? [id] : [] }
    },
  },
})
