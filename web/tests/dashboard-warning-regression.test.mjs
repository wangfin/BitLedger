import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'

const componentFile = await readFile(new URL('../src/components/dashboard/BudgetWarningCard.vue', import.meta.url), 'utf8')
const page = await readFile(new URL('../src/pages/bill/index.vue', import.meta.url), 'utf8')
const manageFile = await readFile(new URL('../src/pages/dashboard/manage.vue', import.meta.url), 'utf8')
const formatSource = await readFile(new URL('../src/utils/format.js', import.meta.url), 'utf8')
const formatModule = await import(`data:text/javascript;base64,${Buffer.from(formatSource).toString('base64')}`)

function loadOptions(source, params, values) {
  const script = source.match(/<script>([\s\S]*?)<\/script>/)[1]
    .replace(/^import .*\n/gm, '').replace('export default {', 'return {')
  return new Function(...params, script)(...values)
}

const componentOptions = loadOptions(componentFile, ['formatYuan'], [formatModule.formatYuan])
function pageOptions(api = {}) {
  const params = ['formatYuan', 'formatDate', 'iconClass', 'getBillPage', 'previewImport', 'importBillFile', 'exportBill',
    'getWalletList', 'getCategoryPage', 'getDashboardBundle', 'listDashboardCards', 'getHomeSummary', 'purifySuggest', 'purifyBatch',
    'useLedgerStore', 'useUserStore', 'handleError', 'uni', 'MonthBudgetCard', 'MonthExpenseCard', 'MonthIncomeCard', 'TodayCard',
    'Last7DaysCard', 'CategoryPieCard', 'BudgetWarningCard', 'CategoryIcon', 'DesktopTabNav', 'DesktopLedgerPicker', 'SCOPE_CURRENT', 'SCOPE_ALL', 'SCOPE_IDS', 'useLedgerScopeStore',
    'CalendarHeatmapCard', 'LeaderboardCard', 'CategoryCompareCard']
  const values = [formatModule.formatYuan, formatModule.formatDate, () => '', async () => ({}), async () => ({}),
    api.importBillFile || (async () => ({ success: 1, skipped: 0 })), async () => ({}), async () => [], async () => ({ list: [] }),
    api.getDashboardBundle || (async () => ({})), api.listDashboardCards || (async () => []), async () => ({}), async () => ({}), async () => ({}),
    () => ({}), () => ({ whenReady: async () => 'ready', isLogin: true }), () => {}, api.uni || { navigateTo() {}, showToast() {}, stopPullDownRefresh() {} },
    {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, 'current', 'all', 'ids', () => ({ mode: 'current', fixedIds: [], ensureSession() {} }),
    {}, {}, {}]
  return loadOptions(page, params, values)
}
function manageOptions(api = {}) {
  const params = ['PageHeader', 'CategoryIcon', 'useLedgerStore', 'useThemeStore', 'handleError', 'listDashboardCards', 'updateDashboardCards', 'uni', 'themePrimary']
  const values = [{}, {}, () => ({}), () => ({}), api.handleError || (() => {}), async () => [],
    api.updateDashboardCards || (async () => {}), api.uni || { showToast() {} }, () => '#2563EB']
  return loadOptions(manageFile, params, values)
}
const deferred = () => { let resolve; let reject; const promise = new Promise((yes, no) => { resolve = yes; reject = no }); return { promise, resolve, reject } }
const warning = (budgetId, categoryName, budgetAmount, spentAmount) => ({ month: '2026-10', hasBudget: true, warningCount: 1, remainingCount: 0, items: [{
  budgetId, month: '2026-10', categoryId: 9, categoryName, budgetAmount, spentAmount,
  remainAmount: budgetAmount - spentAmount, ratio: spentAmount / budgetAmount, overBudget: false,
}] })
const validWarning = warning(1, '餐饮', 100, 80)
const bundle = (amount, codes = ['budget_warning', 'month_expense'], budgetWarning = validWarning) => ({ budgetWarning, monthExpense: { amount }, enabledCodes: codes })
const enabledCards = (sort = 1) => [{ cardCode: 'budget_warning', enabled: 1, comingSoon: false, sort }]
function pageVm(options, ledger = 1) {
  return Object.assign({ ...options.methods, ...options.data(), currentLedgerId: ledger, loadSeq: 0, dashboardRequestSeq: 0 }, {
    currentLedgerId: ledger, dashboardRequestSeq: 0, dashboardBundle: { old: true }, dashboardCards: [{ cardCode: 'old' }],
  })
}

test('component exposes no false normal state and uses real money formatter and status precedence', () => {
  const state = componentOptions.computed.state
  assert.equal(state.call({ data: null }), null)
  assert.equal(state.call({ data: { hasBudget: true } }), null)
  assert.equal(state.call({ data: { hasBudget: false, warningCount: 0, remainingCount: 0, items: [] } }).hasBudget, false)
  assert.equal(state.call({ data: { hasBudget: true, warningCount: 0, remainingCount: 0, items: [] } }).warningCount, 0)
  assert.equal(componentOptions.methods.statusText({ overBudget: true, ratio: 0 }), '已超支')
  assert.equal(componentOptions.methods.statusText({ overBudget: false, ratio: 1 }), '已用完')
  assert.equal(componentOptions.methods.statusText({ overBudget: false, ratio: 0.8 }), '接近上限')
  assert.equal(componentOptions.methods.ratioText(0.8), '80%')
  assert.equal(componentOptions.methods.formatYuan('123456.78'), '123,456.78')
  assert.match(componentFile, /v-for="item in state\.items"/)
  assert.match(componentFile, /还有\{\{ state\.remainingCount \}\}项预警，查看全部预算/)
})

test('real loadDashboard maps warning and legacy cards, filters disabled/placeholders, and sorts', async () => {
  const options = pageOptions({ getDashboardBundle: async () => bundle(12), listDashboardCards: async () => [
    { cardCode: 'month_expense', enabled: 1, comingSoon: false, sort: 2 }, ...enabledCards(1),
    { cardCode: 'budget_warning', enabled: 0, comingSoon: false, sort: 0 },
    { cardCode: 'asset_trend', enabled: 1, comingSoon: true, sort: -1 },
  ] })
  const vm = pageVm(options)
  await vm.loadDashboard()
  assert.deepEqual(vm.dashboardCards, [
    { cardCode: 'budget_warning', data: validWarning },
    { cardCode: 'month_expense', data: { amount: 12 } },
  ])
})

test('bundle failure clears cards; list failure falls back to this call bundle only', async () => {
  const failedBundle = pageVm(pageOptions({ getDashboardBundle: async () => { throw Error('bundle') } }))
  await failedBundle.loadDashboard()
  assert.deepEqual(failedBundle.dashboardCards, [])
  const options = pageOptions({ getDashboardBundle: async () => bundle(44), listDashboardCards: async () => { throw Error('list') } })
  const vm = pageVm(options)
  vm.dashboardBundle = bundle(99)
  await vm.loadDashboard()
  assert.deepEqual(vm.dashboardCards, [
    { cardCode: 'budget_warning', data: validWarning },
    { cardCode: 'month_expense', data: { amount: 44 } },
  ])
})

test('start clears stale cards; reverse same-ledger responses and list races cannot overwrite latest', async () => {
  const b1 = deferred(); const b2 = deferred(); const l1 = deferred(); const l2 = deferred(); let calls = 0
  const options = pageOptions({ getDashboardBundle: () => (++calls === 1 ? b1.promise : b2.promise), listDashboardCards: () => calls === 1 ? l1.promise : l2.promise })
  const vm = pageVm(options)
  const old = vm.loadDashboard()
  assert.equal(vm.dashboardBundle, null); assert.deepEqual(vm.dashboardCards, [])
  const latest = vm.loadDashboard()
  const latestWarning = warning(22, '当前分类', 220, 110)
  const staleWarning = warning(11, '旧分类', 110, 99)
  b2.resolve(bundle(22, undefined, latestWarning)); await Promise.resolve(); await Promise.resolve()
  l2.resolve(enabledCards()); await latest
  assert.deepEqual(vm.dashboardBundle.budgetWarning, latestWarning)
  assert.deepEqual(vm.dashboardCards[0], { cardCode: 'budget_warning', data: latestWarning })
  b1.resolve(bundle(11, undefined, staleWarning)); await old
  assert.deepEqual(vm.dashboardBundle.budgetWarning, latestWarning)
  assert.deepEqual(vm.dashboardCards[0], { cardCode: 'budget_warning', data: latestWarning })
  assert.equal(vm.dashboardRequestSeq, 2)
  // A late old list response is rejected after a newer request completes.
  const oldList = deferred(); const newList = deferred(); let bundleIndex = 0; let listIndex = 0
  const staleListWarning = warning(31, '旧列表分类', 310, 279)
  const currentListWarning = warning(32, '当前列表分类', 320, 288)
  const listOptions = pageOptions({ getDashboardBundle: async () => bundle(
    bundleIndex++ === 0 ? 31 : 32, undefined, bundleIndex === 1 ? staleListWarning : currentListWarning),
    listDashboardCards: () => (++listIndex === 1 ? oldList.promise : newList.promise) })
  const listVm = pageVm(listOptions)
  const pOld = listVm.loadDashboard(); await Promise.resolve(); await Promise.resolve()
  const pNew = listVm.loadDashboard(); await Promise.resolve(); await Promise.resolve()
  newList.resolve(enabledCards()); await pNew
  assert.deepEqual(listVm.dashboardBundle.budgetWarning, currentListWarning)
  assert.deepEqual(listVm.dashboardCards.find((card) => card.cardCode === 'budget_warning'),
    { cardCode: 'budget_warning', data: currentListWarning })
  oldList.resolve(enabledCards()); await pOld
  assert.deepEqual(listVm.dashboardBundle.budgetWarning, currentListWarning)
  assert.deepEqual(listVm.dashboardCards.find((card) => card.cardCode === 'budget_warning'),
    { cardCode: 'budget_warning', data: currentListWarning })
})

test('cross-ledger late success/error and listSeq changes do not affect current cards', async () => {
  for (const lateOutcome of ['success', 'error']) {
    const oldBundle = deferred(); const currentBundle = deferred(); let call = 0
    const currentList = deferred()
    const currentWarning = warning(52, '账本二分类', 520, 260)
    const oldWarning = warning(51, '账本一分类', 510, 500)
    const options = pageOptions({ getDashboardBundle: () => (++call === 1 ? oldBundle.promise : currentBundle.promise), listDashboardCards: () => currentList.promise })
    const vm = pageVm(options, 1)
    const stale = vm.loadDashboard()
    vm.currentLedgerId = 2
    const current = vm.loadDashboard()
    // Change the list-filter sequence while the real dashboard call is still pending.
    vm.loadSeq += 1
    currentBundle.resolve(bundle(52, undefined, currentWarning))
    await Promise.resolve(); await Promise.resolve()
    currentList.resolve(enabledCards())
    await current
    assert.deepEqual(vm.dashboardBundle.budgetWarning, currentWarning)
    assert.deepEqual(vm.dashboardCards[0], { cardCode: 'budget_warning', data: currentWarning })
    if (lateOutcome === 'success') oldBundle.resolve(bundle(51, undefined, oldWarning))
    else oldBundle.reject(Error('old request'))
    await stale
    assert.deepEqual(vm.dashboardBundle.budgetWarning, currentWarning)
    assert.deepEqual(vm.dashboardCards[0], { cardCode: 'budget_warning', data: currentWarning })
    assert.equal(vm.dashboardCards.some((card) => card.data?.amount === 51), false)
  }
})

test('late old list rejection cannot clear a newer card set', async () => {
  const oldList = deferred(); let bundleCalls = 0; let listCalls = 0
  const options = pageOptions({ getDashboardBundle: async () => bundle(++bundleCalls === 1 ? 61 : 62),
    listDashboardCards: () => (++listCalls === 1 ? oldList.promise : Promise.resolve(enabledCards())) })
  const vm = pageVm(options)
  const old = vm.loadDashboard(); await Promise.resolve(); await Promise.resolve()
  const latest = vm.loadDashboard(); await latest
  oldList.reject(Error('stale list')); await old
  assert.equal(vm.dashboardCards.length, 1)
  assert.equal(vm.dashboardCards[0].cardCode, 'budget_warning')
})

test('real pull refresh and import success call actual dashboard loader once', async () => {
  let dashboardCalls = 0; let listCalls = 0
  const options = pageOptions({ getDashboardBundle: async () => { dashboardCalls++; return bundle(70 + dashboardCalls) },
    listDashboardCards: async () => { listCalls++; return enabledCards() } })
  const vm = pageVm(options)
  vm.loadData = () => {} // unrelated bill-list request boundary
  const pendingDashboardLoads = []
  const loadDashboard = vm.loadDashboard
  vm.loadDashboard = function () { const pending = loadDashboard.call(this); pendingDashboardLoads.push(pending); return pending }
  options.onPullDownRefresh.call(vm)
  await pendingDashboardLoads.shift()
  assert.equal(vm.dashboardCards[0].cardCode, 'budget_warning')
  const before = dashboardCalls
  vm.fileForImport = { file: true }; vm.resetAndReload = () => {}; vm.loadStats = async () => {}
  await vm.confirmImport()
  await pendingDashboardLoads.shift()
  assert.equal(dashboardCalls, before + 1)
  assert.equal(vm.dashboardCards[0].cardCode, 'budget_warning')
  assert.equal(listCalls, dashboardCalls)
})

test('real card tap invokes real goBudget route', () => {
  const calls = []
  const options = pageOptions({ uni: { navigateTo: (arg) => calls.push(arg), showToast() {} } })
  const vm = { ...options.methods }
  vm.onCardTap('budget_warning')
  assert.equal(typeof vm.goBudget, 'function')
  assert.equal(calls[0].url, '/pages/budget/index')
})

test('real management switch and move methods preserve existing enabled/sort payload behavior', async () => {
  const payloads = []
  const options = manageOptions({ updateDashboardCards: async (body) => { payloads.push(body) } })
  const vm = { ...options.data(), ...options.methods, currentLedgerId: 7 }
  const warning = { cardCode: 'budget_warning', enabled: 0, sort: 8 }
  vm.cards = [warning, { cardCode: 'month_budget', enabled: 1, sort: 9 }]
  await vm.onSwitch(warning, { detail: { value: true } })
  assert.deepEqual(payloads[0], { ledgerId: 7, items: [{ cardCode: 'budget_warning', enabled: 1 }] })
  assert.equal(vm.cards[0].enabled, 1)
  await vm.onMove(0, 1)
  assert.deepEqual(payloads[1].items, [
    { cardCode: 'month_budget', enabled: 1, sort: 0 }, { cardCode: 'budget_warning', enabled: 1, sort: 1 },
  ])
  const failed = manageOptions({ updateDashboardCards: async () => { throw Error('save') }, handleError() {} })
  const failedWarning = { cardCode: 'budget_warning', enabled: 1, sort: 8 }
  const failedVm = { ...failed.data(), ...failed.methods, currentLedgerId: 7, cards: [failedWarning] }
  await failedVm.onSwitch(failedWarning, { detail: { value: false } })
  assert.equal(failedVm.cards[0].enabled, 1)
})
