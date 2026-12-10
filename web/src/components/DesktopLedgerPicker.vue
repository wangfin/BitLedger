<template>
  <view ref="root" class="dlp-root">
    <!-- 入口：PC 普通浏览器为浮层选择器；窄屏/安装态保持原“账本栏 → 管理页”。 -->
    <view
      ref="trigger"
      class="dlp-trigger"
      role="button"
      tabindex="0"
      aria-haspopup="menu"
      :aria-expanded="open ? 'true' : 'false'"
      :aria-label="triggerAria"
      @tap="onTrigger"
      @keydown.enter.prevent="onTriggerKey"
      @keydown.space.prevent="onTriggerKey"
    >
      <view class="dlp-trigger-text">
        <text class="dlp-label">{{ labelText }}</text>
        <text class="dlp-value" :title="displayValue">{{ displayValue }}</text>
        <text v-if="scopeMissingIds.length" class="dlp-hint">{{ displayHint }}</text>
      </view>
      <text class="dlp-arrow" aria-hidden="true">{{ pcWide ? (open ? '⌃' : '⌄') : '›' }}</text>
    </view>

    <view
      v-if="open && pcWide"
      ref="menu"
      class="dlp-menu"
      role="dialog"
      :aria-label="labelText"
      @keydown.down.prevent="moveFocus(1)"
      @keydown.up.prevent="moveFocus(-1)"
      @keydown.esc.stop.prevent="closeMenu(true)"
    >
      <view class="dlp-head">
        <text class="dlp-head-title">{{ labelText }}</text>
        <text class="dlp-head-desc">{{ menuHint }}</text>
      </view>

      <view class="dlp-scroll">
        <view v-if="mode === 'scope' && isAppliedFixed && scopeMissingIds.length" class="dlp-warning">
          刷新后 {{ scopeMissingIds.length }} 个已选账本不可用，请重新勾选并应用。
        </view>
        <!-- 常规选择 -->
        <block v-if="!editMode">
          <block v-if="mode === 'scope'">
            <view
              v-for="row in scopeRows"
              :key="row.key"
              class="dlp-scope-row"
            >
              <view v-if="row.kind === 'ledger' && row.key === scopeRows.find((item) => item.kind === 'ledger')?.key" class="dlp-scope-tools">
                <view class="dlp-section-copy">
                  <text class="dlp-section-label">固定账本</text>
                  <text class="dlp-section-hint">不含以后新增</text>
                </view>
                <view class="dlp-mini-actions">
                  <view
                    class="dlp-mini dlp-focusable"
                    role="button"
                    tabindex="0"
                    @tap="selectAllFixed"
                    @keydown.enter.prevent="selectAllFixed"
                    @keydown.space.prevent="selectAllFixed"
                  >全选</view>
                  <view
                    class="dlp-mini dlp-focusable"
                    role="button"
                    tabindex="0"
                    @tap="clearFixed"
                    @keydown.enter.prevent="clearFixed"
                    @keydown.space.prevent="clearFixed"
                  >清空</view>
                </view>
              </view>
              <view
                class="dlp-option dlp-focusable"
                :class="{ 'is-selected': row.selected, 'is-disabled': row.disabled }"
                :role="row.role"
                :aria-checked="row.selected ? 'true' : 'false'"
                :aria-disabled="row.disabled ? 'true' : 'false'"
                :tabindex="row.disabled ? -1 : 0"
                @tap="onScopeRow(row)"
                @keydown.enter.prevent="onScopeRow(row)"
                @keydown.space.prevent="onScopeRow(row)"
              >
                <view class="dlp-option-main">
                  <text class="dlp-option-name" :title="row.name">{{ row.name }}</text>
                  <text v-if="row.sub" class="dlp-option-sub">{{ row.sub }}</text>
                </view>
                <text v-if="row.kind === 'ledger'" class="dlp-box" :class="{ 'is-checked': row.selected }" aria-hidden="true">{{ row.selected ? '✓' : '' }}</text>
                <text v-else class="dlp-radio" :class="{ 'is-checked': row.selected }" aria-hidden="true"></text>
              </view>
            </view>
            <view v-if="scopeEnabled && !activeLedgers.length" class="dlp-scope-tools">
              <view class="dlp-section-copy">
                <text class="dlp-section-label">固定账本</text>
                <text class="dlp-section-hint">不含以后新增</text>
              </view>
              <view class="dlp-mini-actions">
                <view class="dlp-mini dlp-focusable" role="button" tabindex="0" @tap="selectAllFixed" @keydown.enter.prevent="selectAllFixed" @keydown.space.prevent="selectAllFixed">全选</view>
                <view class="dlp-mini dlp-focusable" role="button" tabindex="0" @tap="clearFixed" @keydown.enter.prevent="clearFixed" @keydown.space.prevent="clearFixed">清空</view>
              </view>
            </view>
            <view v-if="!scopeEnabled" class="dlp-note">多账本查看范围待接入；当前仅跟随当前账本。</view>
          </block>

          <block v-else>
            <view
              v-for="item in activeLedgers"
              :key="item.id"
              class="dlp-option dlp-focusable"
              :class="{ 'is-selected': isCurrentLedger(item) }"
              role="menuitemradio"
              :aria-checked="isCurrentLedger(item) ? 'true' : 'false'"
              tabindex="0"
              @tap="chooseLedger(item)"
              @keydown.enter.prevent="chooseLedger(item)"
              @keydown.space.prevent="chooseLedger(item)"
            >
              <view class="dlp-option-main">
                <text class="dlp-option-name" :title="item.name">{{ item.name }}</text>
                <text v-if="item.id === currentLedgerId" class="dlp-option-sub">当前账本</text>
              </view>
              <text v-if="isCurrentLedger(item)" class="dlp-check" aria-hidden="true">✓</text>
            </view>
            <view v-if="!activeLedgers.length" class="dlp-empty">暂无启用账本</view>
          </block>

          <view v-if="refreshError" class="dlp-warning">列表刷新失败，当前显示上次结果，暂不能调整顺序。</view>
        </block>

        <!-- 排序：进入后才出现手柄与上/下移 -->
        <block v-else>
          <view class="dlp-edit-head">
            <text>调整账本顺序</text>
            <text class="dlp-edit-hint">拖动或使用 ↑↓</text>
          </view>
          <view
            v-for="(item, index) in editOrder"
            :key="item.id"
            class="dlp-option dlp-edit-row"
            :class="{ 'drag-over': dragOverIndex === index }"
            :data-id="item.id"
            role="listitem"
            draggable="true"
            @dragstart="onDragStart(index, $event)"
            @dragover.prevent="onDragOver(index)"
            @drop.prevent="onDrop(index)"
            @dragend="onDragEnd"
            @keydown.up.stop.prevent="moveEdit(index, -1)"
            @keydown.down.stop.prevent="moveEdit(index, 1)"
          >
            <text class="dlp-handle" aria-hidden="true">≡</text>
            <text class="dlp-option-name" :title="item.name">{{ item.name }}</text>
            <view class="dlp-move-actions">
              <view
                class="dlp-move-btn dlp-focusable"
                role="button"
                tabindex="0"
                :aria-label="'上移 ' + item.name"
                @tap.stop="moveEdit(index, -1)"
                @keydown.enter.stop.prevent="moveEdit(index, -1)"
                @keydown.space.stop.prevent="moveEdit(index, -1)"
              >↑</view>
              <view
                class="dlp-move-btn dlp-focusable"
                role="button"
                tabindex="0"
                :aria-label="'下移 ' + item.name"
                @tap.stop="moveEdit(index, 1)"
                @keydown.enter.stop.prevent="moveEdit(index, 1)"
                @keydown.space.stop.prevent="moveEdit(index, 1)"
              >↓</view>
            </view>
          </view>
        </block>
      </view>

      <view class="dlp-footer">
        <block v-if="!editMode">
          <view class="dlp-secondary-row">
            <view
              class="dlp-secondary dlp-focusable"
              :class="{ disabled: refreshError }"
              role="button"
              :tabindex="refreshError ? -1 : 0"
              :aria-disabled="refreshError ? 'true' : 'false'"
              @tap="startEdit"
              @keydown.enter.prevent="startEdit"
              @keydown.space.prevent="startEdit"
            >调整顺序</view>
            <view
              class="dlp-secondary dlp-focusable"
              role="button"
              tabindex="0"
              @tap="goManage"
              @keydown.enter.prevent="goManage"
              @keydown.space.prevent="goManage"
            >管理账本</view>
          </view>
          <view v-if="mode === 'scope' && scopeEnabled" class="dlp-apply-row">
            <view
              class="dlp-btn cancel dlp-focusable"
              role="button"
              tabindex="0"
              @tap="cancelScope"
              @keydown.enter.prevent="cancelScope"
              @keydown.space.prevent="cancelScope"
            >取消</view>
            <view
              class="dlp-btn save dlp-focusable"
              :class="{ disabled: !canApplyScope }"
              role="button"
              :tabindex="canApplyScope ? 0 : -1"
              :aria-disabled="canApplyScope ? 'false' : 'true'"
              @tap="applyScope"
              @keydown.enter.prevent="applyScope"
              @keydown.space.prevent="applyScope"
            >{{ canApplyScope ? '应用' : '请选择账本' }}</view>
          </view>
        </block>
        <block v-else>
          <view
            class="dlp-btn cancel dlp-focusable"
            role="button"
            tabindex="0"
            @tap="cancelEdit"
            @keydown.enter.prevent="cancelEdit"
            @keydown.space.prevent="cancelEdit"
          >取消</view>
          <view
            class="dlp-btn save dlp-focusable"
            :class="{ disabled: saving }"
            role="button"
            :tabindex="saving ? -1 : 0"
            :aria-disabled="saving ? 'true' : 'false'"
            @tap="saveEdit"
            @keydown.enter.prevent="saveEdit"
            @keydown.space.prevent="saveEdit"
          >{{ saving ? '保存中…' : '保存顺序' }}</view>
        </block>
      </view>
    </view>
  </view>
</template>

<script>
import { useLedgerStore } from '@/store/ledger'
import { useLedgerScopeStore, SCOPE_CURRENT, SCOPE_ALL, SCOPE_IDS } from '@/store/ledgerScope'
import { handleError } from '@/utils/error'

const PC_MEDIA = '(display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px)'

function matchesMedia(query) {
  try {
    return !!(window.matchMedia && window.matchMedia(query).matches)
  } catch (e) {
    return false
  }
}

// 与 DesktopTabNav / 各页 PC 门控一致：已安装 PWA、传统 iOS 主屏、窄屏一律退回旧账本栏。
function detectPcWide() {
  if (typeof window === 'undefined' || typeof document === 'undefined') return false
  if (window.navigator && window.navigator.standalone === true) return false
  if (!matchesMedia('(display-mode: browser)')) return false
  if (matchesMedia('(display-mode: standalone)')
      || matchesMedia('(display-mode: minimal-ui)')
      || matchesMedia('(display-mode: fullscreen)')
      || matchesMedia('(display-mode: window-controls-overlay)')) {
    return false
  }
  return matchesMedia(PC_MEDIA) && window.innerWidth >= 1100
}

function sameId(a, b) {
  if (a === null || a === undefined || b === null || b === undefined) return false
  return String(a) === String(b)
}

/**
 * PC 共用账本选择器。
 *
 * mode="single"：当前账本单选；显式选择后才 switchLedger，并 emit change，供页面原地刷新。
 * mode="scope"：查看范围；默认跟随当前账本，scopeEnabled 时提供“全部账本（动态）”与固定自选。
 *   查看范围只写内存 scope store，绝不改 currentLedgerId / 默认账本 / 记账 / 预算 / AI。
 *
 * 排序与管理是独立次级入口；排序只对完整启用账本集合操作，不拿查看范围筛选子集。
 */
export default {
  name: 'DesktopLedgerPicker',
  props: {
    mode: { type: String, default: 'single' }, // single | scope
    scopeEnabled: { type: Boolean, default: false },
    label: { type: String, default: '' },
    manageUrl: { type: String, default: '/pages/ledger/list' },
  },
  emits: ['change', 'scope-change', 'mode-change'],
  data() {
    return {
      pcWide: false,
      open: false,
      refreshError: false,
      editMode: false,
      editOrder: [],
      expected: [],
      saving: false,
      dragIndex: -1,
      dragOverIndex: -1,
      scopeDraftMode: SCOPE_CURRENT,
      scopeDraftIds: [],
      // 已应用的查看范围镜像：只用于入口展示，真正权威仍是内存 scope store。
      appliedMode: SCOPE_CURRENT,
      appliedIds: [],
    }
  },
  computed: {
    labelText() {
      if (this.label) return this.label
      return this.mode === 'scope' ? '查看范围' : '当前账本'
    },
    menuHint() {
      if (this.editMode) return '整组保存；保存后不自动重试'
      return this.mode === 'scope'
        ? '仅影响查看页，不改变记账账本'
        : '显式选择后切换操作账本'
    },
    activeLedgers() {
      const list = (this.ledgerStore && this.ledgerStore.sortedLedgerList) || []
      return list.filter((item) => item && item.status === 0)
    },
    currentLedgerId() {
      return this.ledgerStore ? this.ledgerStore.currentLedgerId : null
    },
    currentLedger() {
      return this.ledgerStore ? this.ledgerStore.currentLedger : null
    },
    displayValue() {
      if (this.mode === 'scope') {
        if (this.appliedMode === SCOPE_ALL) return '全部账本'
        if (this.appliedMode === SCOPE_IDS) {
          const ids = this.appliedIds
          if (ids.length === 1) {
            const item = this.activeLedgers.find((x) => sameId(x.id, ids[0]))
            return item ? item.name : '1 个账本'
          }
          return `${ids.length} 个账本`
        }
      }
      return this.currentLedger ? this.currentLedger.name : '请选择账本'
    },
    displayHint() {
      if (this.mode !== 'scope') return ''
      if (this.appliedMode === SCOPE_ALL) return '动态包含全部启用账本'
      if (this.appliedMode === SCOPE_IDS) {
        if (this.scopeMissingIds.length > 0) return `${this.scopeMissingIds.length} 个已选账本已失效，请重新应用`
        const ids = this.appliedIds
        if (ids.length > 0 && ids.length === this.activeLedgers.length) return '固定全选（不含以后新增）'
        return '固定范围'
      }
      return '跟随当前账本'
    },
    isAppliedFixed() {
      return this.appliedMode === SCOPE_IDS
    },
    scopeMissingIds() {
      if (this.mode !== 'scope' || this.appliedMode !== SCOPE_IDS) return []
      const activeIds = new Set(this.activeLedgers.map((item) => String(item.id)))
      return this.appliedIds.filter((id) => !activeIds.has(String(id)))
    },
    triggerAria() {
      return `${this.labelText}：${this.displayValue}`
    },
    scopeRows() {
      const rows = []
      const enabled = this.scopeEnabled
      rows.push({
        key: 'scope-current',
        kind: 'current',
        role: 'menuitemradio',
        name: '跟随当前账本',
        sub: enabled ? '默认；随当前账本变化' : '当前仅支持跟随当前账本',
        selected: this.scopeDraftMode === SCOPE_CURRENT,
        disabled: false,
      })
      if (enabled) {
        rows.push({
          key: 'scope-all',
          kind: 'all',
          role: 'menuitemradio',
          name: '全部账本',
          sub: '动态包含所有启用账本，以后新增也会包含',
          selected: this.scopeDraftMode === SCOPE_ALL,
          disabled: this.activeLedgers.length === 0,
        })
      }
      if (enabled) {
        this.activeLedgers.forEach((item) => {
          rows.push({
            key: 'ledger-' + item.id,
            kind: 'ledger',
            role: 'menuitemcheckbox',
            id: item.id,
            name: item.name,
            sub: '',
            selected: this.scopeDraftMode === SCOPE_IDS
              && this.scopeDraftIds.some((id) => sameId(id, item.id)),
            disabled: false,
          })
        })
      }
      return rows
    },
    canApplyScope() {
      if (this.scopeDraftMode === SCOPE_CURRENT) return true
      if (this.scopeDraftMode === SCOPE_ALL) return this.activeLedgers.length > 0
      return this.scopeDraftIds.length > 0
    },
  },
  created() {
    this.ledgerStore = useLedgerStore()
    this.scopeStore = useLedgerScopeStore()
    this.scopeStore.ensureSession()
    this.syncDraftFromScope()
    this.syncAppliedFromStore()
    // 三个查看页共享内存范围：keep-alive 页面返回时入口需跟随 store 更新
    this._unwatchScope = this.$watch(
      () => `${this.scopeStore.mode}:${this.scopeStore.fixedIds.join(',')}`,
      () => {
        this.syncAppliedFromStore()
        if (!this.open) this.syncDraftFromScope()
      },
    )
  },
  mounted() {
    // #ifdef H5
    this.syncPcWide()
    this._onWindowResize = () => this.syncPcWide()
    window.addEventListener('resize', this._onWindowResize)
    // #endif
  },
  beforeUnmount() {
    // #ifdef H5
    window.removeEventListener('resize', this._onWindowResize)
    // #endif
    if (this._unwatchScope) {
      this._unwatchScope()
      this._unwatchScope = null
    }
    this.unbindOutside()
  },
  methods: {
    isCurrentLedger(item) {
      return !!item && sameId(item.id, this.currentLedgerId)
    },
    syncPcWide() {
      const next = detectPcWide()
      this.pcWide = next
      if (!next && this.open) this.closeMenu(false)
    },
    syncDraftFromScope() {
      this.scopeDraftMode = this.scopeStore.mode
      this.scopeDraftIds = this.scopeStore.fixedIds
    },
    syncAppliedFromStore() {
      this.appliedMode = this.scopeStore.mode
      this.appliedIds = this.scopeStore.fixedIds
    },
    refEl(name) {
      const ref = this.$refs[name]
      return ref ? (ref.$el || ref) : null
    },
    async onTrigger() {
      if (!this.pcWide) {
        this.goManage()
        return
      }
      if (this.open) {
        this.closeMenu(true)
        return
      }
      this.refreshError = false
      this.scopeStore.ensureSession()
      const beforeLedgerId = this.currentLedgerId
      try {
        await this.ledgerStore.loadLedgerList()
      } catch (err) {
        this.refreshError = true
        handleError(err)
      }
      this.syncDraftFromScope()
      this.syncAppliedFromStore()
      // 列表刷新可能因删除/停用把当前账本回退；沿用旧行为通知页面原地刷新。
      if (String(beforeLedgerId) !== String(this.currentLedgerId)) {
        this.$emit('change', { id: this.currentLedgerId, item: this.currentLedger })
      }
      if (!this.activeLedgers.length && this.mode !== 'scope') {
        this.goManage()
        return
      }
      this.openMenu(false)
    },
    async onTriggerKey() {
      await this.onTrigger()
      if (this.open) this.$nextTick(() => this.focusFirst())
    },
    openMenu(focusFirst) {
      this.open = true
      this.editMode = false
      this.editOrder = []
      this.expected = []
      this.dragIndex = -1
      this.dragOverIndex = -1
      this.bindOutside()
      if (focusFirst) this.$nextTick(() => this.focusFirst())
    },
    closeMenu(restoreFocus) {
      if (!this.open) {
        if (restoreFocus) this.focusTrigger()
        return
      }
      this.open = false
      this.editMode = false
      this.editOrder = []
      this.expected = []
      this.dragIndex = -1
      this.dragOverIndex = -1
      this.unbindOutside()
      if (restoreFocus) this.$nextTick(() => this.focusTrigger())
    },
    bindOutside() {
      // #ifdef H5
      this.unbindOutside()
      this._onDocMouseDown = (e) => {
        const root = this.refEl('root')
        if (root && !root.contains(e.target)) this.closeMenu(false)
      }
      this._onDocKeyDown = (e) => {
        if (e.key !== 'Escape') return
        e.preventDefault()
        this.closeMenu(true)
      }
      document.addEventListener('mousedown', this._onDocMouseDown, true)
      document.addEventListener('keydown', this._onDocKeyDown, true)
      // #endif
    },
    unbindOutside() {
      // #ifdef H5
      if (this._onDocMouseDown) {
        document.removeEventListener('mousedown', this._onDocMouseDown, true)
        this._onDocMouseDown = null
      }
      if (this._onDocKeyDown) {
        document.removeEventListener('keydown', this._onDocKeyDown, true)
        this._onDocKeyDown = null
      }
      // #endif
    },
    focusTrigger() {
      const el = this.refEl('trigger')
      if (el && typeof el.focus === 'function') el.focus()
    },
    focusFirst() {
      const menu = this.refEl('menu')
      if (!menu) return
      const current = menu.querySelector('.dlp-option.is-selected')
      const el = current || menu.querySelector('.dlp-focusable')
      if (el && typeof el.focus === 'function') el.focus()
    },
    moveFocus(delta) {
      const menu = this.refEl('menu')
      if (!menu) return
      const list = Array.prototype.slice.call(menu.querySelectorAll('.dlp-focusable'))
        .filter((el) => el.tabIndex !== -1 && !el.classList.contains('disabled'))
      if (!list.length) return
      const active = document.activeElement
      let index = list.indexOf(active)
      if (index === -1) index = delta > 0 ? -1 : 0
      const next = list[(index + delta + list.length) % list.length]
      if (next && typeof next.focus === 'function') next.focus()
    },
    chooseLedger(item) {
      if (!item) return
      const same = this.isCurrentLedger(item)
      this.closeMenu(true)
      if (same) return
      this.ledgerStore.switchLedger(item.id)
      this.$emit('change', { id: item.id, item })
    },
    onScopeRow(row) {
      if (!row || row.disabled) return
      if (row.kind === 'current') {
        if (!this.scopeEnabled) {
          this.closeMenu(true)
          return
        }
        this.scopeDraftMode = SCOPE_CURRENT
        this.scopeDraftIds = []
        return
      }
      if (row.kind === 'all') {
        this.scopeDraftMode = SCOPE_ALL
        this.scopeDraftIds = []
        return
      }
      const id = String(row.id)
      let ids
      if (this.scopeDraftMode !== SCOPE_IDS) {
        ids = [id]
      } else {
        ids = this.scopeDraftIds.slice()
        const index = ids.findIndex((x) => sameId(x, id))
        if (index >= 0) ids.splice(index, 1)
        else ids.push(id)
      }
      this.scopeDraftIds = ids
      // 取消到空仍停留在“固定自选”，让“应用”保持禁用，不静默退回当前账本
      this.scopeDraftMode = SCOPE_IDS
    },
    selectAllFixed() {
      if (!this.scopeEnabled) return
      this.scopeDraftMode = SCOPE_IDS
      this.scopeDraftIds = this.activeLedgers.map((item) => String(item.id))
    },
    clearFixed() {
      if (!this.scopeEnabled) return
      this.scopeDraftMode = SCOPE_IDS
      this.scopeDraftIds = []
    },
    cancelScope() {
      this.syncDraftFromScope()
      this.closeMenu(true)
    },
    applyScope() {
      if (!this.scopeEnabled) return
      if (!this.canApplyScope) return
      const next = this.scopeDraftMode === SCOPE_IDS
        ? { mode: SCOPE_IDS, ids: this.scopeDraftIds.slice() }
        : { mode: this.scopeDraftMode, ids: [] }
      const ok = this.scopeStore.applyScope(next, this.activeLedgers)
      if (!ok) {
        uni.showToast({
          title: next.mode === SCOPE_IDS && next.ids.length === 0
            ? '请选择账本'
            : '所选账本已失效，请刷新后重新应用',
          icon: 'none',
        })
        return
      }
      const request = this.scopeStore.getRequestScope(this.currentLedgerId)
      this.syncDraftFromScope()
      this.syncAppliedFromStore()
      this.closeMenu(true)
      this.$emit('scope-change', request)
    },
    goManage() {
      this.closeMenu(false)
      uni.navigateTo({ url: this.manageUrl })
    },
    // ---- 排序：整组保存，失败不自动重发 ----
    startEdit() {
      if (this.refreshError) {
        uni.showToast({ title: '列表刷新失败，暂不能调整顺序', icon: 'none' })
        return
      }
      if (!this.activeLedgers.length) return
      const expected = []
      for (let i = 0; i < this.activeLedgers.length; i += 1) {
        const item = this.activeLedgers[i]
        const rawSort = item.sort
        const sort = Number(rawSort)
        // 真实 wire 要求 expected sort 非 null；缺失/非法明确报错，不默认旧值 0
        if (rawSort === null || rawSort === undefined || rawSort === '' || !Number.isInteger(sort)) {
          uni.showToast({ title: '账本排序数据不完整，请刷新后重试', icon: 'none' })
          return
        }
        expected.push({ id: String(item.id), sort })
      }
      this.expected = expected
      this.editOrder = this.activeLedgers.map((item) => ({ ...item }))
      this.dragIndex = -1
      this.dragOverIndex = -1
      this.editMode = true
      this.$nextTick(() => this.focusFirstEdit())
    },
    cancelEdit() {
      this.editMode = false
      this.editOrder = []
      this.expected = []
      this.dragIndex = -1
      this.dragOverIndex = -1
      this.$nextTick(() => this.focusFirst())
    },
    restoreEditOrder() {
      this.editOrder = this.activeLedgers.map((item) => ({ ...item }))
      this.dragIndex = -1
      this.dragOverIndex = -1
    },
    focusFirstEdit() {
      const menu = this.refEl('menu')
      if (!menu) return
      const el = menu.querySelector('.dlp-move-btn')
      if (el && typeof el.focus === 'function') el.focus()
    },
    moveEdit(index, delta) {
      if (!this.editMode || this.saving) return
      const target = index + delta
      if (index < 0 || index >= this.editOrder.length || target < 0 || target >= this.editOrder.length) return
      const order = this.editOrder.slice()
      const moved = order[index]
      order.splice(index, 1)
      order.splice(target, 0, moved)
      this.editOrder = order
      this.dragIndex = -1
      this.dragOverIndex = -1
      this.$nextTick(() => {
        const menu = this.refEl('menu')
        if (!menu) return
        const row = menu.querySelector(`.dlp-edit-row[data-id="${String(moved.id)}"]`)
        const buttons = row ? row.querySelectorAll('.dlp-move-btn') : []
        const el = buttons[delta < 0 ? 0 : 1]
        if (el && typeof el.focus === 'function') el.focus()
      })
    },
    onDragStart(index, event) {
      if (!this.editMode || this.saving) return
      this.dragIndex = index
      this.dragOverIndex = index
      if (event && event.dataTransfer) {
        try {
          event.dataTransfer.effectAllowed = 'move'
          event.dataTransfer.setData('text/plain', String(index))
        } catch (e) { /* 合成事件可能无 dataTransfer */ }
      }
    },
    onDragOver(index) {
      if (!this.editMode || this.dragIndex < 0) return
      this.dragOverIndex = index
    },
    onDrop(index) {
      if (!this.editMode) return
      const from = this.dragIndex
      this.dragIndex = -1
      this.dragOverIndex = -1
      if (from < 0 || from === index) return
      this.moveEdit(from, index - from)
    },
    onDragEnd() {
      this.dragIndex = -1
      this.dragOverIndex = -1
    },
    async saveEdit() {
      if (!this.editMode || this.saving) return
      const order = this.editOrder.map((item) => String(item.id))
      const expectedIds = this.expected.map((item) => item.id)
      const unique = new Set(order)
      const isPermutation = order.length === expectedIds.length
        && unique.size === order.length
        && expectedIds.every((id) => unique.has(id))
      if (!isPermutation) {
        uni.showToast({ title: '账本集合已变化，请刷新后重试', icon: 'none' })
        return
      }
      this.saving = true
      const beforeLedgerId = this.currentLedgerId
      try {
        // 一次整组保存；成功 data 为 null 也按成功处理
        await this.ledgerStore.saveLedgerOrder({
          expected: this.expected.map((item) => ({ id: item.id, sort: item.sort })),
          order,
        })
        uni.showToast({ title: '排序已保存', icon: 'success' })
        this.editMode = false
        this.editOrder = []
        this.expected = []
        try {
          await this.ledgerStore.loadLedgerList()
          if (String(beforeLedgerId) !== String(this.currentLedgerId)) {
            this.$emit('change', { id: this.currentLedgerId, item: this.currentLedger })
          }
          this.$nextTick(() => this.focusFirst())
        } catch (refreshErr) {
          // 保存本身已成功，不把刷新失败伪装成排序失败或清空列表
          this.refreshError = true
          uni.showToast({ title: '排序已保存，列表刷新失败，请重新打开', icon: 'none' })
        }
      } catch (err) {
        if (Number(err && err.code) === 1002000004) {
          // 冲突：提示后仅只读刷新一次；绝不自动换 expected 重发
          uni.showToast({ title: '账本顺序已变化，请刷新后重新调整', icon: 'none' })
          this.editMode = false
          this.editOrder = []
          this.expected = []
          const conflictLedgerId = this.currentLedgerId
          try {
            await this.ledgerStore.loadLedgerList()
            if (String(conflictLedgerId) !== String(this.currentLedgerId)) {
              this.$emit('change', { id: this.currentLedgerId, item: this.currentLedger })
            }
            this.$nextTick(() => this.focusFirst())
          } catch (refreshErr) {
            this.refreshError = true
            handleError(refreshErr)
          }
        } else {
          // 上传失败：恢复正式顺序，保留编辑态供用户重试，不自动重放
          this.restoreEditOrder()
          handleError(err)
        }
      } finally {
        this.saving = false
      }
    },
  },
}
</script>

<style scoped>
.dlp-root {
  position: relative;
}

/* 窄屏/安装态：保持原账本栏外观与「点击进管理页」行为 */
.dlp-trigger {
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 24rpx;
  background: var(--surface);
  cursor: pointer;
  box-sizing: border-box;
}

.dlp-trigger-text {
  display: flex;
  flex-direction: column;
  align-items: center;
  min-width: 0;
}

.dlp-label {
  display: none;
}

.dlp-value {
  max-width: 62vw;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 32rpx;
  font-weight: bold;
  color: var(--text-primary);
}

.dlp-hint {
  display: none;
}

.dlp-arrow {
  margin-left: 8rpx;
  font-size: 32rpx;
  line-height: 1;
  color: var(--text-tertiary);
}

.dlp-trigger:focus-visible {
  outline: 2px solid var(--text-primary);
  outline-offset: 2px;
}

.dlp-menu {
  display: none;
}

/* #ifdef H5 */
/* 宽屏普通浏览器：显式「当前账本 / 查看范围」入口 + 单列均衡浮层。 */
@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  html:not(.bl-ios-standalone) .dlp-root {
    width: max-content;
    max-width: 100%;
  }
  html:not(.bl-ios-standalone) .dlp-trigger {
    justify-content: flex-start;
    gap: 9px;
    min-height: 38px;
    padding: 5px 10px;
    border: 1px solid var(--border);
    border-radius: 9px;
    background: var(--surface);
    text-align: left;
    transition: background-color 140ms ease;
  }
  html:not(.bl-ios-standalone) .dlp-trigger:hover {
    background: var(--color-neutral-50);
  }
  html:not(.bl-ios-standalone) .dlp-trigger-text {
    flex-direction: row;
    align-items: center;
    gap: 8px;
    min-width: 0;
  }
  html:not(.bl-ios-standalone) .dlp-label {
    display: block;
    font-size: 12px;
    line-height: 1.2;
    color: var(--text-tertiary);
  }
  html:not(.bl-ios-standalone) .dlp-value {
    max-width: 220px;
    font-size: 14px;
    line-height: 1.2;
  }
  html:not(.bl-ios-standalone) .dlp-hint {
    display: block;
    margin-left: 2px;
    font-size: var(--pc-font-caption);
    line-height: 1.3;
    color: var(--text-tertiary);
  }
  html:not(.bl-ios-standalone) .dlp-arrow {
    margin-left: 4px;
    font-size: 14px;
    color: var(--text-secondary);
  }
  html:not(.bl-ios-standalone) .dlp-menu {
    display: flex;
    flex-direction: column;
    position: absolute;
    top: calc(100% + 8px);
    left: 0;
    width: 360px;
    max-width: calc(100vw - 260px);
    z-index: 60;
    background: var(--surface);
    border: 1px solid var(--border);
    border-radius: 14px;
    box-shadow: var(--shadow-lg);
    overflow: hidden;
  }
  html:not(.bl-ios-standalone) .dlp-head {
    display: flex;
    flex-direction: column;
    gap: 2px;
    padding: 12px 14px 10px;
    border-bottom: 1px solid var(--border);
  }
  html:not(.bl-ios-standalone) .dlp-head-title {
    font-size: 14px;
    font-weight: 600;
    color: var(--text-primary);
  }
  html:not(.bl-ios-standalone) .dlp-head-desc {
    font-size: 12px;
    line-height: 1.45;
    color: var(--text-tertiary);
  }
  html:not(.bl-ios-standalone) .dlp-scroll {
    max-height: min(480px, calc(100vh - 350px));
    overflow-y: auto;
    padding: 6px;
    box-sizing: border-box;
  }
  html:not(.bl-ios-standalone) .dlp-option {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 12px;
    min-height: 44px;
    padding: 6px 10px;
    border-radius: 8px;
    box-sizing: border-box;
    cursor: pointer;
    color: var(--text-primary);
  }
  html:not(.bl-ios-standalone) .dlp-option:hover,
  html:not(.bl-ios-standalone) .dlp-option:focus-visible,
  html:not(.bl-ios-standalone) .dlp-mini:hover,
  html:not(.bl-ios-standalone) .dlp-mini:focus-visible,
  html:not(.bl-ios-standalone) .dlp-secondary:hover,
  html:not(.bl-ios-standalone) .dlp-secondary:focus-visible,
  html:not(.bl-ios-standalone) .dlp-btn:focus-visible,
  html:not(.bl-ios-standalone) .dlp-move-btn:hover,
  html:not(.bl-ios-standalone) .dlp-move-btn:focus-visible {
    background: var(--color-neutral-100);
    outline: none;
  }
  html:not(.bl-ios-standalone) .dlp-option.is-selected {
    background: var(--surface);
  }
  html:not(.bl-ios-standalone) .dlp-option.is-selected .dlp-option-name {
    font-weight: 600;
    color: var(--color-primary-600);
  }
  html:not(.bl-ios-standalone) .dlp-option.is-disabled {
    opacity: 0.55;
    cursor: default;
  }
  html:not(.bl-ios-standalone) .dlp-option-main {
    display: flex;
    flex-direction: column;
    min-width: 0;
    flex: 1;
  }
  html:not(.bl-ios-standalone) .dlp-option-name {
    font-size: 14px;
    line-height: 1.35;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
  html:not(.bl-ios-standalone) .dlp-option-sub {
    margin-top: 1px;
    font-size: var(--pc-font-caption);
    line-height: 1.4;
    color: var(--text-tertiary);
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
  html:not(.bl-ios-standalone) .dlp-check {
    flex-shrink: 0;
    width: 20px;
    text-align: center;
    font-size: 15px;
    font-weight: 700;
    color: var(--color-primary-600);
  }
  html:not(.bl-ios-standalone) .dlp-box {
    flex-shrink: 0;
    width: 16px;
    height: 16px;
    border: 1.5px solid var(--border-strong);
    border-radius: 4px;
    box-sizing: border-box;
  }
  html:not(.bl-ios-standalone) .dlp-box.is-checked {
    border-color: var(--color-primary-500);
    background: var(--color-primary-500);
    color: var(--text-inverse);
    line-height: 14px;
    text-align: center;
    font-size: var(--pc-font-caption);
    font-weight: 700;
  }
  html:not(.bl-ios-standalone) .dlp-radio {
    flex: 0 0 16px;
    width: 16px;
    height: 16px;
    border: 1.5px solid var(--border-strong);
    border-radius: 50%;
    box-sizing: border-box;
  }
  html:not(.bl-ios-standalone) .dlp-radio.is-checked {
    border: 5px solid var(--color-primary-500);
  }
  html:not(.bl-ios-standalone) .dlp-scope-row {
    display: contents;
  }
  html:not(.bl-ios-standalone) .dlp-scope-tools {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 8px;
    margin: 8px 4px 2px;
    padding: 8px 6px 4px;
    border-top: 1px solid var(--border);
  }
  html:not(.bl-ios-standalone) .dlp-section-label {
    font-size: var(--pc-font-caption);
    color: var(--text-tertiary);
  }
  html:not(.bl-ios-standalone) .dlp-section-copy {
    display: flex;
    flex-direction: column;
    gap: 2px;
  }
  html:not(.bl-ios-standalone) .dlp-section-hint {
    font-size: var(--pc-font-caption);
    line-height: 1.2;
    color: var(--text-tertiary);
  }
  html:not(.bl-ios-standalone) .dlp-mini-actions {
    display: flex;
    gap: 4px;
  }
  html:not(.bl-ios-standalone) .dlp-mini {
    padding: 3px 8px;
    border-radius: 6px;
    font-size: var(--pc-font-caption);
    color: var(--color-primary-600);
    cursor: pointer;
  }
  html:not(.bl-ios-standalone) .dlp-note,
  html:not(.bl-ios-standalone) .dlp-empty {
    padding: 10px 12px;
    font-size: 12px;
    line-height: 1.5;
    color: var(--text-tertiary);
  }
  html:not(.bl-ios-standalone) .dlp-warning {
    margin: 4px 6px 0;
    padding: 8px 10px;
    border-radius: 6px;
    background: var(--color-danger-100);
    color: var(--color-danger-600);
    font-size: 12px;
    line-height: 1.5;
  }
  html:not(.bl-ios-standalone) .dlp-edit-head {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 8px;
    padding: 8px 10px 6px;
    font-size: 12px;
    color: var(--text-tertiary);
  }
  html:not(.bl-ios-standalone) .dlp-edit-hint {
    font-size: var(--pc-font-caption);
    color: var(--text-placeholder);
  }
  html:not(.bl-ios-standalone) .dlp-edit-row {
    cursor: grab;
    user-select: none;
  }
  html:not(.bl-ios-standalone) .dlp-edit-row.drag-over {
    box-shadow: inset 0 2px 0 var(--color-primary-500);
    background: var(--color-primary-50);
  }
  html:not(.bl-ios-standalone) .dlp-handle {
    flex-shrink: 0;
    color: var(--text-tertiary);
    font-size: 16px;
    line-height: 1;
    letter-spacing: -3px;
    cursor: grab;
  }
  html:not(.bl-ios-standalone) .dlp-edit-row .dlp-option-name {
    flex: 1;
    min-width: 0;
  }
  html:not(.bl-ios-standalone) .dlp-move-actions {
    display: flex;
    gap: 4px;
    flex-shrink: 0;
  }
  html:not(.bl-ios-standalone) .dlp-move-btn {
    width: 26px;
    height: 26px;
    line-height: 26px;
    text-align: center;
    border-radius: 6px;
    background: var(--color-neutral-100);
    color: var(--text-secondary);
    font-size: 13px;
    cursor: pointer;
  }
  html:not(.bl-ios-standalone) .dlp-footer {
    display: flex;
    flex-direction: column;
    gap: 6px;
    padding: 8px 10px 10px;
    border-top: 1px solid var(--border);
    background: var(--surface);
  }
  html:not(.bl-ios-standalone) .dlp-secondary-row {
    display: flex;
    gap: 6px;
  }
  html:not(.bl-ios-standalone) .dlp-secondary {
    flex: 0 0 auto;
    min-height: 28px;
    line-height: 28px;
    padding: 0 10px;
    text-align: center;
    border-radius: 7px;
    font-size: 12px;
    color: var(--text-secondary);
    background: transparent;
    cursor: pointer;
  }
  html:not(.bl-ios-standalone) .dlp-secondary.disabled {
    opacity: 0.5;
    cursor: default;
    pointer-events: none;
  }
  html:not(.bl-ios-standalone) .dlp-apply-row {
    display: flex;
    justify-content: flex-end;
    align-items: center;
    gap: 8px;
  }
  html:not(.bl-ios-standalone) .dlp-btn {
    flex: 0 0 auto;
    min-width: 74px;
    padding: 0 14px;
    min-height: 34px;
    line-height: 34px;
    text-align: center;
    border-radius: 8px;
    font-size: 13px;
    cursor: pointer;
  }
  html:not(.bl-ios-standalone) .dlp-btn.cancel {
    background: var(--color-neutral-100);
    color: var(--text-secondary);
  }
  html:not(.bl-ios-standalone) .dlp-btn.save {
    background: var(--color-primary-500);
    color: var(--text-inverse);
  }
  html:not(.bl-ios-standalone) .dlp-btn.disabled {
    opacity: 0.5;
    pointer-events: none;
  }
}
/* #endif */
</style>
