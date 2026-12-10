import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'

const page = await readFile(new URL('../src/pages/budget/index.vue', import.meta.url), 'utf8')
const methodsStart = page.indexOf('  methods: {')
function method(name) {
  const relative = page.slice(methodsStart).search(new RegExp(`^    (?:async\\s+)?${name}\\(`, 'm'))
  const start = relative < 0 ? -1 : methodsStart + relative
  assert.notEqual(start, -1, `missing ${name}`)
  const brace = page.indexOf('{', start)
  let depth = 0
  for (let i = brace; i < page.length; i++) {
    if (page[i] === '{') depth++
    if (page[i] === '}' && --depth === 0) {
      return page.slice(start, i + 1).trim()
    }
  }
  throw new Error(`unbalanced method ${name}`)
}
function makeHarness(api = {}) {
  const funcs = ['loadData', 'loadMonth', 'ratioHint', 'overAmount', 'onDeleteBudget', 'onSaveBudget', 'resetCarryState'].map((name) => method(name)).join(',')
  const env = { getBudgetMonth: api.getBudgetMonth || (async () => null), deleteBudget: api.deleteBudget || (async () => {}), updateBudget: api.updateBudget || (async () => {}), createBudget: async () => {}, handleError: api.handleError || (() => {}) }
  const actions = new Function('getBudgetMonth', 'deleteBudget', 'updateBudget', 'createBudget', 'handleError', 'uni', `return ({${funcs}})`)(env.getBudgetMonth, env.deleteBudget, env.updateBudget, env.createBudget, env.handleError, api.uni || { showToast() {} })
  return Object.assign({ currentLedgerId: 1, viewMonth: '2026-10', requestSeq: 0, loading: false, loadError: false, data: null, saving: false,
    carrySeq: 0, carryLoading: false,
    editor: { isEdit: true, budgetId: 7 }, showEditor: true, closeEditor() { this.showEditor = false }, ledgerStore: { loadLedgerList: async () => {} } }, actions)
}
const deferred = () => { let resolve, reject; const promise = new Promise((a, b) => { resolve = a; reject = b }); return { promise, resolve, reject } }

test('real retry succeeds; stale success, error and finally cannot affect newer month or ledger', async () => {
  let calls = 0
  const vm = makeHarness({ getBudgetMonth: async () => { if (++calls === 1) throw Error('offline'); return { hasBudget: true } }, handleError() {} })
  await vm.loadMonth(); assert.equal(vm.loadError, true); assert.equal(vm.data, null)
  await vm.loadMonth(); assert.equal(vm.loadError, false); assert.equal(vm.data.hasBudget, true)
  for (const outcome of ['resolve', 'reject']) {
    const stale = deferred(); const current = deferred(); let n = 0
    const race = makeHarness({ getBudgetMonth: () => (++n === 1 ? stale.promise : current.promise), handleError() {} })
    const old = race.loadMonth(); race.viewMonth = '2026-11'; const fresh = race.loadMonth()
    current.resolve({ marker: 'new-month' }); await fresh
    if (outcome === 'resolve') stale.resolve({ marker: 'stale-month' }); else stale.reject(Error('old'))
    await old; assert.equal(race.data.marker, 'new-month'); assert.equal(race.loading, false)
  }
  const stale = deferred(); const freshData = deferred(); let n = 0
  const ledgerRace = makeHarness({ getBudgetMonth: () => (++n === 1 ? stale.promise : freshData.promise), handleError() {} })
  const old = ledgerRace.loadMonth(); ledgerRace.currentLedgerId = 2
  const fresh = ledgerRace.loadMonth(); freshData.resolve({ marker: 'ledger-2' }); await fresh
  stale.reject(Error('old ledger')); await old
  assert.equal(ledgerRace.data.marker, 'ledger-2'); assert.equal(ledgerRace.loading, false)
})

test('no ledger issues no request; deletion cancel, captured ID, void success, failure and context changes', async () => {
  let requests = 0; const vm = makeHarness({ getBudgetMonth: async () => { requests++; return {} } })
  vm.currentLedgerId = null; await vm.loadMonth(); assert.equal(requests, 0)
  let modal; let deletes = []; let errors = 0
  vm.currentLedgerId = 1; vm.getBudgetMonth = undefined
  const cancelled = makeHarness({ uni: { showModal: (o) => { modal = o.success } }, deleteBudget: async () => deletes.push(1) })
  const cancelCall = cancelled.onDeleteBudget(); modal({ confirm: false }); await cancelCall; assert.equal(deletes.length, 0)
  const success = makeHarness({ uni: { showModal: (o) => { modal = o.success } }, deleteBudget: async (id) => deletes.push(id) })
  const deleting = success.onDeleteBudget(); const duplicate = success.onDeleteBudget(); modal({ confirm: true }); await Promise.all([deleting, duplicate]); assert.deepEqual(deletes, [7]); assert.equal(success.showEditor, false)
  const fail = makeHarness({ uni: { showModal: (o) => o.success({ confirm: true }) }, deleteBudget: async () => { throw Error('no') }, handleError: () => errors++ })
  await fail.onDeleteBudget(); assert.equal(fail.showEditor, true); assert.equal(errors, 1)
  let resolveModal
  const changed = makeHarness({ uni: { showModal: (o) => { resolveModal = o.success } }, deleteBudget: async () => deletes.push(99) })
  const pending = changed.onDeleteBudget(); changed.currentLedgerId = 2; resolveModal({ confirm: true }); await pending; assert.equal(deletes.includes(99), false)
  const deleteGate = deferred(); let showCount = 0
  const reopened = makeHarness({ uni: { showModal: (o) => o.success({ confirm: true }) }, deleteBudget: () => { showCount++; return deleteGate.promise } })
  const oldEditor = reopened.editor; const pendingDelete = reopened.onDeleteBudget()
  await Promise.resolve(); reopened.showEditor = false; reopened.editor = { ...oldEditor }; reopened.showEditor = true
  deleteGate.resolve(); await pendingDelete
  assert.equal(reopened.showEditor, true); assert.equal(showCount, 1)
  const savingGate = deferred()
  const saving = makeHarness({ updateBudget: () => savingGate.promise, getBudgetMonth: async () => { throw Error('must not refresh new editor') } })
  saving.editor.amount = '12'; const saveCall = saving.onSaveBudget()
  await Promise.resolve(); const savedEditor = saving.editor; saving.showEditor = false; saving.editor = { ...savedEditor }; saving.showEditor = true
  savingGate.resolve(); await saveCall; assert.equal(saving.showEditor, true)
  const running = deferred(); const switchLedger = makeHarness({ uni: { showModal: (o) => o.success({ confirm: true }) }, deleteBudget: () => running.promise, getBudgetMonth: async () => ({ marker: 'new-ledger' }) })
  const runningDelete = switchLedger.onDeleteBudget(); await Promise.resolve(); switchLedger.currentLedgerId = 2
  switchLedger.data = { marker: 'new-ledger' }; running.resolve(); await runningDelete
  assert.deepEqual(switchLedger.data, { marker: 'new-ledger' })
})

test('backend ratio flags drive explicit threshold messaging and category-only state is supported', () => {
  const vm = makeHarness()
  assert.equal(vm.ratioHint({ ratio: 0.79 }), '正常')
  assert.equal(vm.ratioHint({ ratio: 0.8 }), '接近上限')
  assert.equal(vm.ratioHint({ ratio: 1 }), '已用完')
  assert.equal(vm.ratioHint({ ratio: 0.4, overBudget: true }), '已超支')
  assert.equal(vm.overAmount({ remainAmount: -10.25, spentAmount: 999, budgetAmount: 1 }), 10.25)
  assert.equal(vm.overAmount({ remainAmount: 0, spentAmount: 999, budgetAmount: 1 }), 0)
  assert.match(page, /v-else-if="hasBudget"/)
  assert.match(page, /暂无分类预算/)
})
