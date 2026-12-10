import { defineStore } from 'pinia'
import { getLedgerList, reorderLedgers } from '@/api/ledger'
import { getSessionGeneration, readSharedAuthEpoch, isQualificationCurrent } from '@/utils/authToken'

const STORAGE_KEY = 'bitledger_current_ledger'

function sameLedgerId(a, b) {
  if (a === null || a === undefined || b === null || b === undefined) return false
  return String(a) === String(b)
}

// 大 Long 只按十进制字符串比较：长度优先，再字典序；不转 Number
function compareDecimalIdDesc(a, b) {
  const x = String(a === null || a === undefined ? '' : a)
  const y = String(b === null || b === undefined ? '' : b)
  if (x.length !== y.length) return y.length - x.length
  if (x === y) return 0
  return x < y ? 1 : -1
}

// 界面展示顺序：sort asc，同 sort 按 id desc；不改动原始 ledgerList
function compareLedgerDisplay(a, b) {
  const sa = Number(a && a.sort)
  const sb = Number(b && b.sort)
  const na = Number.isFinite(sa) ? sa : 0
  const nb = Number.isFinite(sb) ? sb : 0
  return na - nb || compareDecimalIdDesc(a && a.id, b && b.id)
}

/**
 * 账本 store
 * - 管理当前账本 id + 账本列表
 * - 持久化到 storage（uni.setStorageSync）
 */
export const useLedgerStore = defineStore('ledger', {
  state: () => ({
    currentLedgerId: null,
    ledgerList: [],
  }),
  getters: {
    currentLedger(state) {
      return state.ledgerList.find((item) => sameLedgerId(item.id, state.currentLedgerId)) || null
    },
    // 只供界面消费的排序副本；原始 ledgerList 仍保持 GET 返回顺序
    sortedLedgerList(state) {
      return state.ledgerList.slice().sort(compareLedgerDisplay)
    },
  },
  actions: {
    /**
     * 当前账本 id 是否仍为列表中的启用账本（存在且 status===0）。
     */
    isActiveLedgerId(id) {
      return this.ledgerList.some((item) => sameLedgerId(item.id, id) && item.status === 0)
    },
    /**
     * 当前账本 id 失效（被删除/停用/列表已变化）时的回退规则：
     * 仅从启用账本（status===0）中回退：优先启用中的「日常」，否则第一个启用账本；
     * 无启用账本返回 null（由调用方清空/清持久化）。
     */
    pickFallbackLedgerId() {
      const active = this.ledgerList.filter((item) => item.status === 0)
      if (active.length === 0) return null
      const daily = active.find((item) => item.name === '日常')
      return (daily || active[0]).id
    },
    /**
     * 加载账本列表，并初始化/回退当前账本
     * 规则：
     * - 已有当前账本 id 且仍是列表中的启用账本 → 保持不变
     * - 已有当前账本 id 但已不在最新列表、或已停用 → 回退：优先启用中的「日常」，否则第一个启用账本
     * - 尚无当前账本 id → 从 storage 恢复（须属于最新列表且启用），否则同上回退
     * - 列表为空或无任何启用账本 → 清空当前账本 id 与持久化
     */
    async loadLedgerList(options = {}, generation, epoch) {
      // 入口即捕获资格（本标签代际 + 共享认证代际），保证所有写 state/storage 前都有所属资格保护
      const q = { gen: generation !== undefined ? generation : getSessionGeneration(), epoch: epoch !== undefined ? epoch : readSharedAuthEpoch() }
      const list = await getLedgerList(options)
      // 资格失效（期间登出/切换用户/跨标签新认证）→ 丢弃本次结果，不写 state/storage
      if (!isQualificationCurrent(q)) {
        return this.ledgerList
      }
      this.ledgerList = list || []
      // 当前 id 不在最新列表中（被删除）或已停用 → 自动回退到启用账本
      if (this.currentLedgerId !== null && this.currentLedgerId !== undefined
          && !this.isActiveLedgerId(this.currentLedgerId)) {
        this.currentLedgerId = this.pickFallbackLedgerId()
      }
      // 尚无当前账本：尝试从 storage 恢复（须属于最新列表且启用），否则同上回退
      if (this.currentLedgerId === null || this.currentLedgerId === undefined) {
        const saved = uni.getStorageSync(STORAGE_KEY)
        if (saved && this.isActiveLedgerId(saved)) {
          this.currentLedgerId = saved
        } else {
          this.currentLedgerId = this.pickFallbackLedgerId()
        }
      }
      // 回退后仍无启用账本（列表为空或全部停用）→ 清空并清持久化
      if (this.currentLedgerId === null || this.currentLedgerId === undefined) {
        this.currentLedgerId = null
        this.clearPersist()
      } else {
        this.persist()
      }
      return this.ledgerList
    },
    /**
     * 切换当前账本
     * @param {string} id 账本 id（服务端 Long 转字符串返回，避免大数精度丢失）
     */
    switchLedger(id) {
      if (id === null || id === undefined) return
      this.currentLedgerId = id
      this.persist()
    },
    /**
     * 整组保存排序；成功后不自动重放/不写本地伪顺序，由调用方重新 GET 列表
     * @param {{expected:Array,order:Array}} payload
     */
    async saveLedgerOrder(payload) {
      return reorderLedgers(payload)
    },
    /**
     * 持久化当前账本 id
     */
    persist() {
      if (this.currentLedgerId !== null && this.currentLedgerId !== undefined) {
        uni.setStorageSync(STORAGE_KEY, this.currentLedgerId)
      }
    },
    /**
     * 清空持久化的当前账本 id（列表为空时）
     */
    clearPersist() {
      uni.removeStorageSync(STORAGE_KEY)
    },
  },
})