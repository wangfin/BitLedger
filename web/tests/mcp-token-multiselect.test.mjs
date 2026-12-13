import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'

// 2026-11-17 自主导入增量：MCP 授权页多选账本 + 显式风险同意 + 到期/绑定展示回归。
// 直接读取页面源码执行 methods/computed（与 mcp-menu-regression.test.mjs 同法），不启动浏览器。
const pagePath = new URL('../src/pages/security/mcp-token.vue', import.meta.url)
const src = await readFile(pagePath, 'utf8')
const script = src.match(/<script>([\s\S]*?)<\/script>/)?.[1]
assert.ok(script, 'missing <script> block')

function buildPage(deps) {
  deps = Object.assign({ DesktopTabNav: {} }, deps)
  const code = script
    .replace(/import[\s\S]*?from ['"][^'"]+['"]\s*/g, '')
    .replace('export default {', 'const page = {')
  return new Function(...Object.keys(deps), `${code}\nreturn page`)(...Object.values(deps))
}

function vmFor(page) {
  const vm = Object.assign(page.data(), page.methods)
  for (const [key, getter] of Object.entries(page.computed || {})) {
    Object.defineProperty(vm, key, { get: getter.bind(vm), configurable: true })
  }
  return vm
}

function setup({ tokens = [], ledgers = [], capability = { enabled: true, mcpWriteEnabled: false } } = {}) {
  const created = []
  const page = buildPage({
    listMcpTokens: async () => tokens,
    getLedgerList: async () => ledgers,
    getBillBatchCapability: async () => capability,
    createMcpToken: async (payload) => {
      created.push(payload)
      return { token: 'bmcp_test_token' }
    },
    revokeMcpToken: async () => true,
  })
  return { vm: vmFor(page), created }
}

test('多选账本按字符串快照提交，不丢 Long 精度', async () => {
  const bigId = '2092527586858619001'
  const { vm, created } = setup({
    ledgers: [
      { id: bigId, name: '大账本' },
      { id: 12, name: '小账本' },
    ],
  })
  await vm.load()
  assert.equal(vm.availableScopes[0].value, 'read')
  assert.equal(vm.isHighRiskScope, false)

  vm.toggleLedger(bigId)
  vm.toggleLedger(12)
  assert.deepEqual(vm.selectedLedgerIds, [bigId, '12'])
  assert.match(vm.selectedLedgerNamesText, /大账本/)
  assert.match(vm.selectedLedgerNamesText, /小账本/)

  vm.form.name = '多选授权'
  await vm.create()
  assert.equal(created.length, 1)
  assert.deepEqual(created[0].ledgerIds, [bigId, '12'])
  assert.equal(created[0].scope, 'read')
  assert.equal(created[0].includeRemark, false)
  assert.ok(created[0].ledgerIds.every((id) => typeof id === 'string'))
  assert.equal(Object.hasOwn(created[0], 'riskConsent'), false, '低权限不应携带风险同意字段')
})

test('全选只快照当前账本，重新加载不自动纳入新账本', async () => {
  let ledgers = [
    { id: '1', name: 'A' },
    { id: '2', name: 'B' },
  ]
  const page = buildPage({
    listMcpTokens: async () => [],
    getLedgerList: async () => ledgers,
    getBillBatchCapability: async () => ({ enabled: true, mcpWriteEnabled: false }),
    createMcpToken: async () => ({ token: 'x' }),
    revokeMcpToken: async () => true,
  })
  const vm = vmFor(page)
  await vm.load()
  vm.selectAllLedgers()
  assert.deepEqual(vm.selectedLedgerIds, ['1', '2'])

  ledgers = [...ledgers, { id: '3', name: 'C' }]
  await vm.load()
  assert.deepEqual(vm.selectedLedgerIds, ['1', '2'], '新加载账本不得因旧全选状态自动扩大选择')
  assert.equal(vm.isLedgerSelected('3'), false)

  vm.selectAllLedgers()
  assert.deepEqual(vm.selectedLedgerIds, ['1', '2', '3'], '再次显式全选才纳入当前全部账本')

  vm.clearLedgers()
  assert.deepEqual(vm.selectedLedgerIds, [])
})

test('读写 scope 仅在 mcpWriteEnabled 开启时出现，且默认只读、未同意不可创建', async () => {
  const { vm, created } = setup({
    ledgers: [{ id: '1', name: 'A' }],
    capability: { enabled: true, mcpWriteEnabled: false },
  })
  await vm.load()
  assert.equal(vm.availableScopes.some((s) => s.value === 'write'), false, '总闸关闭时必须隐藏读写档')

  // 重新加载为读写档开启
  const enabled = setup({
    ledgers: [{ id: '1', name: 'A' }],
    capability: { enabled: true, mcpWriteEnabled: true },
  })
  await enabled.vm.load()
  const highIndex = enabled.vm.availableScopes.findIndex((s) => s.value === 'write')
  assert.ok(highIndex > 0, '读写档存在但不得作为默认值')
  assert.equal(enabled.vm.availableScopes[0].value, 'read')

  enabled.vm.onScopeChange({ detail: { value: highIndex } })
  enabled.vm.selectedLedgerIds = ['1']
  enabled.vm.form.name = '读写授权'
  await enabled.vm.create()
  assert.equal(enabled.created.length, 0, '未勾选风险同意不得创建')
  assert.match(enabled.vm.errorText, /风险同意/)

  enabled.vm.toggleRiskConsent()
  await enabled.vm.create()
  assert.equal(enabled.created.length, 1)
  assert.equal(enabled.created[0].scope, 'write')
  assert.equal(enabled.created[0].riskConsent, true)
  assert.equal(enabled.created[0].includeRemark, false)
  assert.deepEqual(enabled.created[0].ledgerIds, ['1'])
  assert.equal(enabled.vm.riskConsent, false, '创建后需要重新显式同意')

  assert.equal(created.length, 0)
})

test('读写档消失后回退只读并清除同意状态', async () => {
  let capability = { enabled: true, mcpWriteEnabled: true }
  const page = buildPage({
    listMcpTokens: async () => [],
    getLedgerList: async () => [{ id: '1', name: 'A' }],
    getBillBatchCapability: async () => capability,
    createMcpToken: async () => ({ token: 'x' }),
    revokeMcpToken: async () => true,
  })
  const vm = vmFor(page)
  await vm.load()
  vm.onScopeChange({ detail: { value: vm.availableScopes.findIndex((s) => s.value === 'write') } })
  vm.riskConsent = true

  capability = { enabled: true, mcpWriteEnabled: false }
  await vm.load()
  assert.equal(vm.scopeIndex, 0)
  assert.equal(vm.currentScope.value, 'read')
  assert.equal(vm.riskConsent, false)
})

test('授权名称标签与输入框视觉分离，且只作用于名称行', () => {
  // 取到 <script> 之前的完整模板（内含 <template v-else>，不能用首个 </template> 截断）
  const template = src.slice(0, src.indexOf('<script>'))
  const style = src.match(/<style scoped>([\s\S]*?)<\/style>/)?.[1] || ''
  assert.ok(template && style, 'missing template/style block')

  const nameField = template.match(/<view class="field name-field">[\s\S]*?<\/view>/)
  assert.ok(nameField, '授权名称行应带专用 name-field class')
  const block = nameField[0]
  assert.match(block, /<text class="label">授权名称<\/text>/, '标签必须保留为独立文本节点')
  assert.match(block, /class="input name-input"/, '输入框应带专用 name-input class')
  assert.match(block, /v-model="form\.name"/, '业务绑定不得改变')
  assert.match(block, /placeholder="如：OpenCode 批量整理"/, '占位文案不得改变')
  assert.match(block, /aria-label="授权名称"/, '无障碍标签不得丢失')
  assert.ok(block.indexOf('授权名称') < block.indexOf('name-input'), '标签应在输入框之前')
  assert.match(block, /<\/text>[\s\S]*?<input/, '标签与输入框须为相邻但独立的元素')

  // 仅名称行使用 name-field；权限/有效天数保持原 field 行布局
  assert.equal((template.match(/class="field"/g) || []).length, 2)
  assert.equal((template.match(/class="field name-field"/g) || []).length, 1)

  const nameFieldRule = style.match(/\.name-field \{[^}]*\}/)
  assert.ok(nameFieldRule, '缺少 .name-field 规则')
  assert.match(nameFieldRule[0], /flex-direction:\s*column/, '名称行须改为上下堆叠')
  const gap = nameFieldRule[0].match(/gap:\s*(\d+)rpx/)
  assert.ok(gap, '名称行须有明确间隔')
  assert.ok(Number(gap[1]) >= 12 && Number(gap[1]) <= 16, `名称行间隔应为 12-16rpx，实际 ${gap[1]}`)

  const inputRule = style.match(/\.name-field \.name-input \{[^}]*\}/)
  assert.ok(inputRule, '缺少名称输入框专用规则')
  assert.match(inputRule[0], /background:\s*var\(--bg\)/)
  assert.match(inputRule[0], /border:\s*1rpx solid var\(--border-strong\)/, '输入框须有完整边框 token')
  assert.match(inputRule[0], /border-radius:\s*var\(--radius-md\)/)
  assert.match(inputRule[0], /flex:\s*none/, '列布局下必须覆盖 flex:1 避免塌陷')
  assert.match(inputRule[0], /width:\s*100%/)
  assert.match(inputRule[0], /min-width:\s*0/)
  assert.match(inputRule[0], /box-sizing:\s*border-box/)
  const minHeight = inputRule[0].match(/min-height:\s*(\d+)rpx/)
  assert.ok(minHeight && Number(minHeight[1]) >= 88, '输入框可点高度须 ≥88rpx')
  assert.match(style, /\.name-field \.name-input:focus-within[^{]*\{[^}]*border-color:\s*var\(--color-primary-500\)/)

  // 不新增硬编码颜色，公共 .field/.input 规则不受影响
  assert.doesNotMatch(style, /#[0-9a-fA-F]{3,8}\b/, '样式不得新增硬编码 hex')
  assert.doesNotMatch(style, /rgba?\(/i, '样式不得新增 RGBA')
  assert.match(style, /\.input, \.picker \{ flex: 1; font-size: 28rpx; color: var\(--text-primary\); \}/, '公共 .input/.picker 规则须保持不变')
})

test('已有授权展示绑定账本与到期/撤销状态，过期不再显示启用', async () => {
  const { vm } = setup({
    tokens: [
      { id: 1, name: '过期授权', status: 0, expiresTime: '2020-01-01 00:00:00', ledgerIds: ['1', '2'], scope: 'bill_draft', tokenPrefix: 'bmcp_aaaa' },
      { id: 2, name: '有效授权', status: 0, expiresTime: '2999-01-01 00:00:00', ledgerIds: ['1'], scope: 'read', tokenPrefix: 'bmcp_bbbb' },
      { id: 3, name: '撤销授权', status: 1, expiresTime: '2999-01-01 00:00:00', ledgerIds: [], scope: 'read', tokenPrefix: 'bmcp_cccc' },
    ],
    ledgers: [
      { id: '1', name: 'A' },
      { id: '2', name: 'B' },
    ],
  })
  await vm.load()
  assert.equal(vm.tokenStatusText(vm.tokens[0]), '已过期')
  assert.equal(vm.tokenStatusText(vm.tokens[1]), '启用')
  assert.equal(vm.tokenStatusText(vm.tokens[2]), '已撤销')
  assert.match(vm.tokenExpiryText(vm.tokens[0]), /已过期/)
  assert.match(vm.tokenLedgerText(vm.tokens[0]), /A、B（2 个）/)
  assert.match(vm.tokenLedgerText(vm.tokens[2]), /未绑定/)
})
