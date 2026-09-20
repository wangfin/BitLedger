import { defineStore } from 'pinia'
import { getLedgerList } from '@/api/ledger'

const STORAGE_KEY = 'bitledger_current_ledger'

/**
 * 账本 id 统一比较：兼容历史数字 storage 与新字符串 Long（Snowflake 大 ID 以字符串返回）
 */
function sameLedgerId(a, b) {
  if (a === null || a === undefined || b === null || b === undefined) return false
  return String(a) === String(b)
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
    async loadLedgerList() {
      const list = await getLedgerList()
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