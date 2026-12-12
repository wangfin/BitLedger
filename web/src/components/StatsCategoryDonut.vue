<template>
  <view class="category-panel" :aria-label="`${kindLabel}分类占比`">
    <view class="category-toolbar">
      <slot name="title"><text class="card-title">分类占比</text></slot>
      <slot name="kind-control" />
      <view class="picker-anchor">
        <button
          ref="filterButton"
          type="button"
          class="filter-button"
          :disabled="!allItems.length"
          :aria-haspopup="'dialog'"
          :aria-expanded="pickerOpen"
          @click="togglePicker"
        >
          {{ levelLabel }} · {{ selectedIds.length ? `已选 ${selectedIds.length} 类` : '全部分类' }} <text class="filter-chevron">▾</text>
        </button>
        <view
          v-if="pickerOpen"
          ref="pickerDialog"
          class="picker-dialog"
          :class="`picker-dialog-${pickerPlacement}`"
          role="dialog"
          aria-labelledby="picker-title"
          tabindex="-1"
          @click.stop
          @keydown.esc.stop.prevent="closePicker(true)"
          @keydown.tab="trapFocus"
        >
          <view class="picker-head">
            <view>
              <text id="picker-title" class="picker-title">筛选分类</text>
              <text class="picker-subtitle">选择层级与分类；应用后仅影响分类占比</text>
            </view>
            <button ref="closeButton" type="button" class="close-button" aria-label="关闭筛选" @click="closePicker(true)">×</button>
          </view>
          <view class="picker-level" role="group" aria-label="分类层级">
            <button type="button" class="level-choice" :aria-pressed="draftLevel === 'parent'" @click="setDraftLevel('parent')">一级</button>
            <button type="button" class="level-choice" :aria-pressed="draftLevel === 'child'" @click="setDraftLevel('child')">二级</button>
          </view>
          <view class="search-wrap">
            <input ref="searchInput" v-model="searchText" type="search" class="search-input" aria-label="搜索分类名称或上级分类" placeholder="搜索分类名称或上级分类" />
          </view>
          <view class="picker-meta">
            <text>{{ pickerItems.length }} 个分类 · 已勾选 {{ draftIds.length }} 个</text>
            <button type="button" class="select-visible" :disabled="!pickerItems.length" :aria-disabled="!pickerItems.length" @click="toggleVisible">{{ visibleSelected ? '取消当前结果' : '全选当前结果' }}</button>
          </view>
          <view class="picker-list" role="group" aria-label="分类列表">
            <view v-if="!pickerItems.length" class="picker-empty">没有匹配的分类</view>
            <template v-for="group in pickerGroups" :key="group.name">
              <text class="picker-group">{{ group.name }}</text>
              <view
                v-for="item in group.items"
                :key="item.key"
                class="picker-option"
                role="checkbox"
                :aria-checked="draftIds.includes(item.key)"
                :aria-label="`${item.name}，${item.parentName || '未识别上级'}，${formatAmount(item.cents)}`"
                tabindex="0"
                @tap="toggleDraft(item.key)"
                @keydown.space.prevent="toggleDraft(item.key)"
                @keydown.enter.prevent="toggleDraft(item.key)"
              >
                <view class="option-check" aria-hidden="true">
                  <text v-if="draftIds.includes(item.key)" class="option-check-mark">✓</text>
                </view>
                <text class="option-name">{{ item.name }}</text>
                <text class="option-parent">{{ item.parentName || '分类' }}</text>
                <text class="option-amount">{{ formatAmount(item.cents) }}</text>
              </view>
            </template>
          </view>
          <view class="picker-foot">
            <text class="picker-range">草稿：{{ draftLevelLabel }} · {{ draftIds.length ? `已选 ${draftIds.length} 类` : '全部分类' }}</text>
            <view class="picker-actions">
              <button type="button" class="picker-button" @click="clearDraft">清除</button>
              <button type="button" class="picker-button" @click="closePicker(true)">取消</button>
              <button type="button" class="picker-button primary" @click="applyFilter">应用</button>
            </view>
          </view>
        </view>
      </view>
    </view>
    <view v-if="metadataError" class="metadata-status" role="status">
      <text>分类层级暂不可用；金额仍按统计结果展示。</text>
      <button type="button" @click="$emit('retry-metadata')">重试</button>
    </view>
    <view v-else-if="metadataLoading" class="metadata-status" role="status">正在读取分类层级…</view>
    <view class="category-summary">
      <text>{{ selectedIds.length ? `已选 ${selectedIds.length} 类` : `${kindLabel}合计` }} · {{ levelLabel }}</text>
      <text class="category-total">{{ amountValid ? formatYuan(displayTotalCents / 100) : '金额不可计算' }}</text>
    </view>
    <view class="category-content">
      <view class="donut-wrap">
        <svg class="donut" viewBox="0 0 200 200" role="group" aria-label="分类金额环图">
          <path
            v-for="sector in sectors"
            :key="sector.key"
            :d="sector.path"
            :class="[sector.rankClass, { 'sector-preview': previewKey === sector.key, 'sector-dim': previewKey && previewKey !== sector.key, 'sector-drillable': drillable && level === 'child' && sector.categoryId }]"
            class="sector"
            :tabindex="amountValid ? 0 : -1"
            role="img"
            :aria-label="sectorAria(sector)"
            @mouseenter="previewKey = sector.key"
            @mouseleave="clearPreview(sector.key)"
            @focus="previewKey = sector.key"
            @blur="clearPreview(sector.key)"
            @click.stop="onSectorActivate(sector)"
            @keydown.enter.prevent="onSectorActivate(sector)"
            @keydown.space.prevent="onSectorActivate(sector)"
          />
        </svg>
        <view class="donut-center" aria-live="polite">
          <text class="center-name">{{ previewItem ? previewItem.name : (selectedIds.length ? `已选 ${selectedIds.length} 类` : `${kindLabel}合计`) }}</text>
          <text class="center-amount">{{ amountValid ? formatYuan((previewItem ? previewItem.cents : displayTotalCents) / 100) : '金额不可计算' }}</text>
          <text class="center-ratio">{{ amountValid ? (previewItem ? ratioText(previewItem.cents, displayTotalCents) : (displayTotalCents > 0 ? '100%' : '')) : '' }}</text>
        </view>
      </view>
      <view class="legend">
        <button
          v-for="item in displayedItems"
          :key="item.key"
          type="button"
          class="legend-item"
          :class="{ 'legend-preview': previewKey === item.key, 'legend-dim': previewKey && previewKey !== item.key, 'legend-drillable': drillable && level === 'child' && item.categoryId }"
          :aria-label="legendAria(item)"
          @mouseenter="previewKey = item.key"
          @mouseleave="clearPreview(item.key)"
          @focus="previewKey = item.key"
          @blur="clearPreview(item.key)"
          @click.stop="onLegendActivate(item)"
        >
          <text class="legend-dot" :class="item.rankClass" aria-hidden="true">●</text>
          <text class="legend-name" :title="item.name">{{ item.name }}</text>
          <text class="legend-amount">{{ formatAmount(item.cents) }}</text>
          <text class="legend-ratio">{{ ratioText(item.cents, displayTotalCents) }}</text>
        </button>
        <view v-if="otherItem" class="other-row" :class="{ 'legend-preview': previewKey === 'other', 'legend-dim': previewKey && previewKey !== 'other' }" @mouseenter="previewKey = 'other'" @mouseleave="clearPreview('other')">
          <text class="legend-dot" :class="otherItem.rankClass" aria-hidden="true">●</text>
          <text class="legend-name">其余 {{ otherItem.count }} 类</text>
          <text class="legend-amount">{{ formatAmount(otherItem.cents) }}</text>
          <text class="legend-ratio">{{ ratioText(otherItem.cents, displayTotalCents) }}</text>
        </view>
        <view v-if="!displayedItems.length && amountValid" class="empty-chart">暂无可显示的分类金额</view>
        <view v-if="!amountValid" class="empty-chart">分类金额不可计算，未生成比例图</view>
      </view>
    </view>
    <view class="category-foot">
      <text>{{ kindLabel }}分类合计 · {{ allItems.length }} 个{{ levelLabel }}分类</text>
      <text>金额精确到分</text>
    </view>

  </view>
</template>

<script>
function centsOf(value) {
  if (value === null || value === undefined || typeof value === 'boolean') return null
  const match = String(value).trim().match(/^(\d+)(?:\.(\d{1,2}))?$/)
  if (!match) return null
  const whole = Number(match[1])
  const fraction = Number((match[2] || '').padEnd(2, '0') || 0)
  const cents = whole * 100 + fraction
  return Number.isSafeInteger(cents) ? cents : null
}
function safeAdd(left, right) {
  const value = left + right
  return Number.isSafeInteger(value) ? value : null
}
function idOf(value) { return value === null || value === undefined ? '' : String(value) }

export default {
  name: 'StatsCategoryDonut',
  props: {
    items: { type: Array, default: () => [] },
    metadata: { type: Array, default: () => [] },
    metadataLoading: { type: Boolean, default: false },
    metadataError: { type: Boolean, default: false },
    formatYuan: { type: Function, default: value => String(value ?? 0) },
    contextKey: { type: String, default: '' },
    kind: { type: String, default: 'expense' },
    // 是否允许分类下钻（scope 范围视图传 false：跨账本语义不提供下钻）
    drillable: { type: Boolean, default: true },
  },
  emits: ['retry-metadata', 'drill-category'],
  data() {
    return { level: 'parent', draftLevel: 'parent', selectedIds: [], pickerOpen: false, pickerPlacement: 'bottom', searchText: '', draftIds: [], previewKey: null }
  },
  computed: {
    kindLabel() { return this.kind === 'income' ? '收入' : '支出' },
    levelLabel() { return this.level === 'parent' ? '一级' : '二级' },
    draftLevelLabel() { return this.draftLevel === 'parent' ? '一级' : '二级' },
    metadataById() {
      const result = new Map()
      this.metadata.forEach((row) => {
        const id = idOf(row && row.id)
        if (!id) return
        if (!result.has(id)) result.set(id, [])
        const entry = {
          id,
          ledgerId: idOf(row.ledgerId),
          parentId: row.parentId === null ? null : idOf(row.parentId),
          name: String(row.name || ''),
          type: idOf(row.type),
        }
        const signature = JSON.stringify([entry.id, entry.ledgerId, entry.parentId, entry.name, entry.type])
        if (!result.get(id).some(existing => existing.signature === signature)) {
          result.get(id).push({ ...entry, signature })
        }
      })
      return result
    },
    amountValid() {
      return this.selectedItems.every(item => Number.isSafeInteger(item.cents))
        && Number.isSafeInteger(this.displayTotalCents)
    },
    resolvedRows() {
      const source = []
      const byKey = new Map()
      this.items.forEach((row, index) => {
        const cents = centsOf(row && row.totalAmount)
        const categoryId = idOf(row && row.categoryId)
        const name = row && row.categoryName ? String(row.categoryName) : ''
        const rowKey = `${categoryId || `missing-${index}`}|${name}`
        if (!byKey.has(rowKey)) {
          const item = { key: `row:${rowKey}`, categoryId, rowName: name, name: name || '未分类 · 层级无法识别', parentName: '', cents, order: index, unresolved: false }
          byKey.set(rowKey, item)
          source.push(item)
        } else {
          const item = byKey.get(rowKey)
          if (item.cents === null || cents === null) item.cents = null
          else item.cents = safeAdd(item.cents, cents)
        }
      })
      return source.map((row) => this.resolveRow(row))
    },
    allItems() {
      return this.itemsAtLevel(this.level)
    },
    selectedItems() {
      return this.selectedIds.length ? this.allItems.filter(item => this.selectedIds.includes(item.key)) : this.allItems
    },
    amountTotalCents() {
      return this.allItems.reduce((sum, item) => sum === null || item.cents === null ? null : safeAdd(sum, item.cents), 0)
    },
    displayTotalCents() {
      return this.selectedItems.reduce((sum, item) => sum === null || item.cents === null ? null : safeAdd(sum, item.cents), 0)
    },
    topItems() {
      return this.selectedItems.slice().sort((a, b) => (b.cents || 0) - (a.cents || 0) || a.order - b.order)
    },
    displayedItems() {
      return this.topItems.slice(0, 6).map((item, index) => ({ ...item, rankClass: this.rankClass(index) }))
    },
    otherItem() {
      if (this.topItems.length <= 6) return null
      let cents = 0
      for (const item of this.topItems.slice(6)) {
        if (item.cents === null) return { key: 'other', count: this.topItems.length - 6, cents: null, rankClass: this.rankClass(6) }
        cents = safeAdd(cents, item.cents)
        if (cents === null) return { key: 'other', count: this.topItems.length - 6, cents: null, rankClass: this.rankClass(6) }
      }
      return { key: 'other', count: this.topItems.length - 6, cents, rankClass: this.rankClass(6) }
    },
    sectors() {
      if (!this.amountValid || !Number.isSafeInteger(this.displayTotalCents) || this.displayTotalCents <= 0) return []
      const entries = [
        ...this.displayedItems.map(item => ({ ...item })),
        ...(this.otherItem ? [{ ...this.otherItem, name: `其余 ${this.otherItem.count} 类` }] : []),
      ].filter(item => item.cents > 0)
      let angle = -90
      return entries.map((item) => {
        const portion = item.cents / this.displayTotalCents
        const start = angle
        angle += portion * 360
        return { ...item, path: this.ringPath(start, angle) }
      })
    },
    previewItem() {
      const items = [...this.displayedItems, ...(this.otherItem ? [{ ...this.otherItem, name: `其余 ${this.otherItem.count} 类` }] : [])]
      return items.find(item => item.key === this.previewKey) || null
    },
    pickerItems() {
      const query = this.searchText.trim().toLocaleLowerCase()
      const items = this.itemsAtLevel(this.draftLevel)
      if (!query) return items
      return items.filter(item => `${item.name} ${item.parentName}`.toLocaleLowerCase().includes(query))
    },
    pickerGroups() {
      const map = new Map()
      this.pickerItems.forEach((item) => {
        const name = item.parentName || (item.unresolved ? '层级无法识别' : this.draftLevelLabel)
        if (!map.has(name)) map.set(name, [])
        map.get(name).push(item)
      })
      return [...map.entries()].map(([name, items]) => ({ name, items }))
    },
    visibleSelected() {
      return this.pickerItems.length > 0 && this.pickerItems.every(item => this.draftIds.includes(item.key))
    },
  },
  watch: {
    contextKey() { this.resetContext() },
    items() { this.resetContext() },
  },
  methods: {
    itemsAtLevel(level) {
      return level === 'parent' ? this.parentRows(this.resolvedRows) : this.childRows(this.resolvedRows)
    },
    // 扇区/图例 aria：下钻可用时补充说明（父类聚合与“其余 N 类”不可下钻）
    drillAriaSuffix(item) {
      if (!this.drillable || item.key === 'other') return ''
      return this.level === 'child' && item.categoryId ? '，按 Enter 查看该分类账单' : '，一级分类聚合不可下钻'
    },
    sectorAria(sector) {
      return `${sector.name} ${this.formatAmount(sector.cents)}，${this.ratioText(sector.cents, this.displayTotalCents)}${this.drillAriaSuffix(sector)}`
    },
    legendAria(item) {
      return `${item.name}，${this.formatAmount(item.cents)}，${this.ratioText(item.cents, this.displayTotalCents)}${this.drillAriaSuffix(item)}`
    },
    // 分类下钻：仅二级（单分类）扇区/图例可下钻；一级聚合与其余 N 类不可下钻
    // 后端 /bill/page 的 categoryId 为精确匹配（不含子类），父类聚合扇区无法用现有参数正确过滤
    onSectorActivate(sector) {
      this.activateDrill(sector)
    },
    onLegendActivate(item) {
      this.activateDrill(item)
    },
    activateDrill(item) {
      if (!this.drillable || !item || item.key === 'other') return
      if (this.level !== 'child') {
        uni.showToast({ title: '一级分类请切换二级后下钻', icon: 'none' })
        return
      }
      if (!item.categoryId || item.unresolved) return
      this.$emit('drill-category', { categoryId: String(item.categoryId), name: item.name, level: this.level })
    },
    rankClass(index) { return index >= 6 ? 'rank-rest' : `rank-${index + 1}` },
    formatAmount(cents) { return cents === null ? '金额不可用' : this.formatYuan(cents / 100) },
    ratioText(cents, total) {
      if (!this.amountValid || !Number.isSafeInteger(cents) || !Number.isSafeInteger(total) || total <= 0) return '—'
      return `${(Math.round(cents / total * 1000) / 10).toFixed(1)}%`
    },
    resolveRow(row) {
      if (!row.categoryId || !row.rowName) return { ...row, unresolved: true }
      const candidates = this.metadataById.get(row.categoryId) || []
      if (candidates.length !== 1) return { ...row, unresolved: true }
      const meta = candidates[0]
      const expectedType = this.kind === 'income' ? '2' : '1'
      if (meta.name !== row.rowName || meta.type !== expectedType) return { ...row, unresolved: true }
      const isRoot = meta.parentId === null || meta.parentId === '0'
      const rootId = isRoot ? meta.id : meta.parentId
      if (rootId === meta.id) return { ...row, meta, rootId, rootName: meta.name, name: meta.name, parentName: '', unresolved: false, direct: true }
      const parents = this.metadataById.get(rootId) || []
      const matching = parents.filter(parent =>
        parent.type === expectedType
        && (parent.ledgerId === meta.ledgerId || parent.ledgerId === '0')
        && (parent.parentId === null || parent.parentId === '0')
      )
      if (parents.length !== 1 || matching.length !== 1) return { ...row, unresolved: true }
      return { ...row, meta, rootId, rootName: matching[0].name, name: row.rowName, parentName: matching[0].name, unresolved: false, direct: false }
    },
    parentRows(rows) {
      const groups = new Map()
      rows.forEach((row) => {
        const key = row.unresolved ? row.key : `parent:${row.rootId}`
        const name = row.unresolved ? row.name : row.rootName
        if (!groups.has(key)) groups.set(key, { key, categoryId: row.categoryId, name, parentName: '', cents: 0, order: row.order, unresolved: row.unresolved })
        const group = groups.get(key)
        group.order = Math.min(group.order, row.order)
        group.categoryId = group.categoryId || row.categoryId
        if (group.cents === null || row.cents === null) group.cents = null
        else group.cents = safeAdd(group.cents, row.cents)
      })
      return [...groups.values()]
    },
    childRows(rows) {
      return rows.map((row) => ({
        ...row,
        key: row.unresolved ? row.key : row.direct ? `direct:${row.rootId}` : row.key,
        name: row.unresolved ? row.name : row.direct ? `${row.rootName} · 直接记账` : row.name,
        parentName: row.unresolved ? '层级无法识别' : row.rootName,
      }))
    },
    ringPath(start, end) {
      const point = angle => [100 + 82 * Math.cos(angle * Math.PI / 180), 100 + 82 * Math.sin(angle * Math.PI / 180)]
      const [sx, sy] = point(start); const [ex, ey] = point(end)
      const [isx, isy] = [100 + 56 * Math.cos(end * Math.PI / 180), 100 + 56 * Math.sin(end * Math.PI / 180)]
      const [iex, iey] = [100 + 56 * Math.cos(start * Math.PI / 180), 100 + 56 * Math.sin(start * Math.PI / 180)]
      const large = end - start > 180 ? 1 : 0
      if (end - start >= 359.999) return `M ${sx} ${sy} A 82 82 0 1 1 ${100 - 82 * Math.cos(start * Math.PI / 180)} ${100 - 82 * Math.sin(start * Math.PI / 180)} A 82 82 0 1 1 ${sx} ${sy} L ${100 + 56 * Math.cos(start * Math.PI / 180)} ${100 + 56 * Math.sin(start * Math.PI / 180)} A 56 56 0 1 0 ${100 - 56 * Math.cos(start * Math.PI / 180)} ${100 - 56 * Math.sin(start * Math.PI / 180)} A 56 56 0 1 0 ${100 + 56 * Math.cos(start * Math.PI / 180)} ${100 + 56 * Math.sin(start * Math.PI / 180)} Z`
      return `M ${sx} ${sy} A 82 82 0 ${large} 1 ${ex} ${ey} L ${isx} ${isy} A 56 56 0 ${large} 0 ${iex} ${iey} Z`
    },
    setDraftLevel(value) {
      if (this.draftLevel === value) return
      this.draftLevel = value
      this.draftIds = []
      this.searchText = ''
    },
    openPicker() {
      this.draftIds = this.selectedIds.slice()
      this.draftLevel = this.level
      this.searchText = ''
      this.pickerOpen = true
      this.$nextTick(() => {
        const anchor = this.$refs.filterButton
        const dialog = this.$refs.pickerDialog
        const anchorEl = anchor && (anchor.$el || anchor)
        const dialogEl = dialog && (dialog.$el || dialog)
        const anchorRect = anchorEl && anchorEl.getBoundingClientRect()
        const dialogRect = dialogEl && dialogEl.getBoundingClientRect()
        this.pickerPlacement = dialogRect && anchorRect && dialogRect.bottom > window.innerHeight - 12
          && anchorRect.top > dialogRect.height + 12 ? 'top' : 'bottom'
        const root = this.$refs.searchInput && (this.$refs.searchInput.$el || this.$refs.searchInput)
        const input = root && (root.matches && root.matches('input') ? root : root.querySelector && root.querySelector('input'))
        if (input && input.focus) input.focus()
        document.addEventListener('click', this.onDocumentClick)
      })
    },
    togglePicker() {
      if (this.pickerOpen) this.closePicker(true)
      else this.openPicker()
    },
    closePicker(restore) {
      this.pickerOpen = false
      this.searchText = ''
      document.removeEventListener('click', this.onDocumentClick)
      if (restore) {
        this.draftLevel = this.level
        this.draftIds = this.selectedIds.slice()
      }
      this.$nextTick(() => {
        const root = this.$refs.filterButton && (this.$refs.filterButton.$el || this.$refs.filterButton)
        const filter = root && (root.matches && root.matches('.filter-button') ? root : root.querySelector && root.querySelector('.filter-button'))
        const button = filter && (filter.matches && filter.matches('button') ? filter : filter.querySelector && filter.querySelector('button'))
        if (button && button.focus) button.focus()
        if (filter && document.activeElement !== button) {
          filter.setAttribute('tabindex', '0')
          filter.focus()
        }
      })
    },
    onDocumentClick(event) {
      const button = this.$refs.filterButton
      const dialog = this.$refs.pickerDialog
      const buttonEl = button && (button.$el || button)
      const dialogEl = dialog && (dialog.$el || dialog)
      if (buttonEl && dialogEl && !buttonEl.contains(event.target) && !dialogEl.contains(event.target)) this.closePicker(true)
    },
    toggleDraft(key) {
      this.draftIds = this.draftIds.includes(key) ? this.draftIds.filter(item => item !== key) : [...this.draftIds, key]
    },
    toggleVisible() {
      const keys = this.pickerItems.map(item => item.key)
      this.draftIds = this.visibleSelected
        ? this.draftIds.filter(key => !keys.includes(key))
        : [...new Set([...this.draftIds, ...keys])]
    },
    clearDraft() { this.draftIds = [] },
    clearFilter() { this.selectedIds = []; this.draftIds = []; this.previewKey = null },
    applyFilter() {
      const valid = new Set(this.itemsAtLevel(this.draftLevel).map(item => item.key))
      this.selectedIds = [...new Set(this.draftIds.filter(key => valid.has(key)))]
      this.level = this.draftLevel
      this.previewKey = null
      this.closePicker(false)
    },
    resetContext() {
      this.level = 'parent'
      this.draftLevel = 'parent'
      this.selectedIds = []
      this.draftIds = []
      this.previewKey = null
      if (this.pickerOpen) this.closePicker(false)
    },
    clearPreview(key) { if (this.previewKey === key) this.previewKey = null },
    trapFocus(event) {
      if (event.key !== 'Tab') return
      const root = this.$refs.pickerDialog && (this.$refs.pickerDialog.$el || this.$refs.pickerDialog)
      if (!root) return
      const nodes = [...root.querySelectorAll('button:not([disabled]),input:not([disabled]),[tabindex="0"]')]
      if (!nodes.length) return
      const first = nodes[0]; const last = nodes[nodes.length - 1]
      if (event.shiftKey && document.activeElement === first) { event.preventDefault(); last.focus() }
      else if (!event.shiftKey && document.activeElement === last) { event.preventDefault(); first.focus() }
    },
  },
  beforeUnmount() {
    document.removeEventListener('click', this.onDocumentClick)
  },
}
</script>

<style scoped>
.category-panel { position:relative; display:flex; flex-direction:column; height:100%; min-height:0; color:var(--text-primary); }
.category-toolbar { position:relative; z-index:2; display:flex; align-items:center; justify-content:flex-end; gap:8px; margin-bottom:10px; }
.category-toolbar :deep(.card-title) { margin-right:auto; white-space:nowrap; }
.picker-anchor { position:relative; flex:none; }
.filter-button { display:flex; align-items:center; gap:7px; min-height:32px; max-width:190px; padding:5px 9px; border:1px solid var(--border); border-radius:var(--radius-sm); background:var(--surface); color:var(--text-secondary); font:inherit; font-size:12px; white-space:nowrap; cursor:pointer; }
.filter-button:disabled { opacity:.55; cursor:default; }
.filter-chevron { color:var(--text-tertiary); font-size:11px; }
.filter-button:focus-visible,.kind-tab:focus-visible,.level-choice:focus-visible,.legend-item:focus-visible,.picker-button:focus-visible,.select-visible:focus-visible,.close-button:focus-visible,.picker-option:focus-visible { outline:2px solid var(--color-primary-500); outline-offset:2px; }
.kind-tabs { display:inline-flex; align-items:center; gap:2px; padding:2px; border-radius:var(--radius-sm); background:var(--color-neutral-50); }
.kind-tab { min-height:28px; padding:4px 8px; border:0; border-radius:calc(var(--radius-sm) - 2px); background:transparent; color:var(--text-tertiary); font:inherit; font-size:12px; cursor:pointer; }
.kind-tab[aria-pressed="true"] { background:var(--surface); color:var(--color-primary-600); box-shadow:var(--shadow-sm); }
.metadata-status { display:flex; align-items:center; justify-content:space-between; gap:8px; margin:0 0 8px; color:var(--text-secondary); font-size:12px; }
.metadata-status button,.select-visible { border:0; background:transparent; color:var(--color-primary-600); font:inherit; cursor:pointer; }
.category-summary { display:flex; align-items:center; gap:10px; min-height:28px; margin-bottom:8px; color:var(--text-secondary); font-size:13px; }
.category-total { margin-left:auto; color:var(--text-primary); font-size:16px; font-weight:650; font-variant-numeric:tabular-nums; }
.category-content { display:grid; grid-template-columns:minmax(190px,.9fr) minmax(0,1.1fr); gap:12px; align-items:center; flex:1; min-height:280px; }
.donut-wrap { width:min(100%,250px); aspect-ratio:1; position:relative; justify-self:center; }
.donut { width:100%; height:100%; overflow:visible; }
.sector { --sector-color: currentColor; fill:var(--sector-color); stroke:var(--surface); stroke-width:1.5; vector-effect:non-scaling-stroke; cursor:pointer; transition:opacity 140ms ease,filter 140ms ease; }
.sector:focus-visible { outline:none; filter:drop-shadow(0 0 4px var(--color-primary-300)); }
.sector-preview { filter:drop-shadow(0 2px 4px var(--color-primary-300)); }
.sector-dim { opacity:.3; }
.donut-center { position:absolute; inset:0; display:flex; flex-direction:column; justify-content:center; align-items:center; pointer-events:none; text-align:center; padding:0 20px; }
.center-name { max-width:100%; color:var(--text-secondary); font-size:13px; overflow:hidden; text-overflow:ellipsis; white-space:nowrap; }
.center-amount { margin-top:4px; color:var(--text-primary); font-size:19px; font-weight:650; font-variant-numeric:tabular-nums; }
.center-ratio { margin-top:2px; color:var(--color-primary-600); font-size:13px; }
.legend { display:flex; flex-direction:column; gap:2px; min-width:0; }
.legend-item,.other-row { display:flex; align-items:center; gap:8px; width:100%; min-width:0; min-height:32px; box-sizing:border-box; padding:6px; border:0; border-radius:7px; background:transparent; color:var(--text-secondary); font:inherit; font-size:13px; text-align:left; }
.legend-item { cursor:pointer; }
.legend-item:hover,.legend-preview { background:var(--color-primary-50); }
.legend-dim { opacity:.46; }
.legend-dot { flex:none; font-size:11px; }
.legend-name { flex:1; min-width:0; overflow:hidden; text-overflow:ellipsis; white-space:nowrap; }
.legend-amount { color:var(--text-primary); font-weight:550; white-space:nowrap; font-variant-numeric:tabular-nums; }
.legend-ratio { width:48px; color:var(--text-tertiary); text-align:right; white-space:nowrap; font-variant-numeric:tabular-nums; }
.other-row { margin-top:2px; border-top:1px solid var(--border); border-radius:0; padding-top:8px; }
.empty-chart { padding:18px 8px; color:var(--text-tertiary); text-align:center; font-size:13px; }
.category-foot { display:flex; justify-content:space-between; gap:8px; margin-top:auto; padding-top:10px; border-top:1px solid var(--border); color:var(--text-tertiary); font-size:12px; }
.picker-dialog { position:absolute; top:calc(100% + 8px); right:0; z-index:1200; display:flex; flex-direction:column; width:min(460px,calc(100vw - 24px)); max-height:min(560px,calc(100vh - 32px)); overflow:hidden; border:1px solid var(--border); border-radius:var(--radius-lg); background:var(--surface); box-shadow:var(--shadow-lg); outline:none; }
.picker-dialog-top { top:auto; bottom:calc(100% + 8px); }
.picker-level { display:flex; gap:3px; padding:10px 16px 0; }
.level-choice { min-height:29px; padding:4px 10px; border:1px solid transparent; border-radius:var(--radius-sm); background:transparent; color:var(--text-tertiary); font:inherit; font-size:12px; cursor:pointer; }
.level-choice[aria-pressed="true"] { border-color:var(--border); background:var(--color-neutral-50); color:var(--color-primary-600); }
.picker-head,.picker-foot { display:flex; align-items:center; justify-content:space-between; gap:12px; padding:14px 18px; border-bottom:1px solid var(--border); }
.picker-title { display:block; color:var(--text-primary); font-size:17px; font-weight:650; }
.picker-subtitle { display:block; margin-top:3px; color:var(--text-secondary); font-size:13px; }
.close-button { width:34px; height:34px; border:0; border-radius:var(--radius-sm); background:transparent; color:var(--text-secondary); font-size:23px; cursor:pointer; }
.search-wrap { padding:12px 18px 8px; }
.search-input { width:100%; height:40px; box-sizing:border-box; padding:0 11px; border:1px solid var(--border); border-radius:var(--radius-sm); background:var(--surface); color:var(--text-primary); font-size:14px; }
.picker-meta { display:flex; justify-content:space-between; gap:8px; padding:0 18px 8px; color:var(--text-tertiary); font-size:12px; }
.select-visible { font-size:12px; }
.select-visible:disabled { color:var(--text-disabled); cursor:default; }
.picker-list { flex:1; min-height:120px; overflow:auto; overscroll-behavior:contain; padding:2px 12px 8px; }
.picker-group { display:block; padding:10px 8px 4px; color:var(--text-secondary); font-size:12px; font-weight:650; }
.picker-option { display:flex; align-items:center; gap:9px; min-height:40px; padding:6px 9px; border-radius:7px; cursor:pointer; }
.picker-option:hover { background:var(--color-neutral-50); }
.option-check { display:flex; align-items:center; justify-content:center; width:16px; height:16px; flex:none; box-sizing:border-box; border:1px solid var(--border); border-radius:4px; background:var(--surface); color:var(--text-inverse); font-size:12px; line-height:1; }
.picker-option[aria-checked="true"] .option-check { border-color:var(--color-primary-500); background:var(--color-primary-500); }
.option-check-mark { font-size:12px; line-height:1; }
.option-name { flex:1; min-width:0; color:var(--text-primary); font-size:14px; overflow:hidden; text-overflow:ellipsis; white-space:nowrap; }
.option-parent,.option-amount { color:var(--text-tertiary); font-size:12px; white-space:nowrap; }
.picker-empty { padding:30px 10px; color:var(--text-tertiary); text-align:center; font-size:13px; }
.picker-foot { border-top:1px solid var(--border); border-bottom:0; }
.picker-range { color:var(--text-tertiary); font-size:12px; }
.picker-actions { display:flex; gap:7px; }
.picker-button { min-height:34px; padding:6px 10px; border:1px solid var(--border); border-radius:var(--radius-sm); background:var(--surface); color:var(--text-primary); font:inherit; font-size:13px; white-space:nowrap; cursor:pointer; }
.picker-button.primary { border-color:var(--color-primary-500); background:var(--color-primary-500); color:var(--text-inverse); }
@media (max-width: 1439px) { .category-content { grid-template-columns:minmax(0,1fr); gap:8px; } .donut-wrap { width:min(100%,230px); } .category-panel { height:auto; min-height:100%; } }
@media (max-width: 760px) { .category-toolbar { justify-content:flex-end; flex-wrap:nowrap; gap:5px; } .category-toolbar :deep(.card-title) { font-size:15px; } .filter-button { max-width:145px; padding:4px 6px; font-size:11px; } .kind-tab { padding:4px 6px; font-size:11px; } .category-summary { font-size:12px; } .category-content { min-height:0; } .donut-wrap { width:190px; } .picker-dialog { width:min(420px,calc(100vw - 24px)); max-height:calc(100vh - 24px); } .picker-head,.picker-foot { padding:12px; } .picker-level { padding-left:12px; } .picker-meta { padding-left:12px; padding-right:12px; } .picker-foot { align-items:flex-start; flex-direction:column; } .picker-actions { align-self:flex-end; } }
@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  .center-amount { font-size: var(--pc-font-emphasis); }
  .picker-title { font-size: var(--pc-font-card-title); }
}
@media (prefers-reduced-motion: reduce) { .sector { transition:none; } }
</style>
