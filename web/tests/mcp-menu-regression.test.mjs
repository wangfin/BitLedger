import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile, access } from 'node:fs/promises'

// 2026-11-17 回归：已发布 H5 候选的“我的”页漏移植 MCP 授权菜单项与方法，
// 导致已登录用户在“安全与登录”之后看不到 MCP 授权入口（/pages/security/mcp-token 路由与页面本身均存在）。
// 本测试直接读取候选源码（不是主树），未修复时必须失败。
const pagePath = new URL('../src/pages/mine/index.vue', import.meta.url)
const pagesPath = new URL('../src/pages.json', import.meta.url)
const mcpPagePath = new URL('../src/pages/security/mcp-token.vue', import.meta.url)

const src = await readFile(pagePath, 'utf8')
const scriptStart = src.indexOf('<script>')
const template = src.slice(0, scriptStart)

test('已登录“我的”在安全与登录之后、数据备份之前有可见 MCP 授权菜单项', () => {
  const securityIdx = template.indexOf('@tap="goSecurity"')
  const mcpIdx = template.indexOf('@tap="goMcpToken"')
  const backupIdx = template.indexOf('@tap="goBackup"')
  const notLoginIdx = template.indexOf('<!-- 未登录态 -->')
  assert.notEqual(securityIdx, -1, 'missing 安全与登录 menu item')
  assert.notEqual(backupIdx, -1, 'missing 数据备份 menu item')
  assert.notEqual(mcpIdx, -1, 'mine template missing MCP 授权 menu item (@tap="goMcpToken")')
  assert.ok(securityIdx < mcpIdx, 'MCP 授权 should follow 安全与登录')
  assert.ok(mcpIdx < backupIdx, 'MCP 授权 should precede 数据备份')
  assert.ok(notLoginIdx === -1 || mcpIdx < notLoginIdx, 'MCP 授权 must be in the logged-in branch')

  const item = template.slice(securityIdx, backupIdx)
  assert.match(item, /class="mine-menu-item"/)
  assert.match(item, /role="button"/)
  assert.match(item, /aria-label="MCP 授权"/)
  assert.match(item, /<view class="menu-text">MCP 授权<\/view>/)
  assert.match(item, /<category-icon[^>]*:icon="'zhinengshebei'"/)
})

test('goMcpToken 实际导航到已注册的 /pages/security/mcp-token', async () => {
  const script = src.match(/<script>([\s\S]*?)<\/script>/)?.[1]
  assert.ok(script, 'missing <script> block')
  const code = script
    .replace(/import[\s\S]*?from ['"][^'"]+['"]\s*/g, '')
    .replace('export default {', 'const page = {')

  const navigations = []
  globalThis.uni = {
    navigateTo: (options) => { navigations.push(options.url) },
  }
  const deps = {
    CategoryIcon: {},
    DesktopTabNav: {},
    useUserStore: () => ({ userInfo: {} }),
    useThemeStore: () => ({}),
    getTokenMonitorAccess: async () => false,
    awaitRestoreGate: async () => {},
    updateUserNickname: async () => null,
    getSessionGeneration: () => 1,
    getAuthToken: () => 'token-test',
    readSharedAuthEpoch: () => ({ ok: true, value: 1 }),
    isQualificationCurrent: () => true,
  }
  const page = new Function(...Object.keys(deps), `${code}\nreturn page`)(...Object.values(deps))
  const vm = Object.assign(page.data(), page.methods, { userStore: { userInfo: {} }, themeStore: {} })

  assert.equal(typeof vm.goMcpToken, 'function', 'missing goMcpToken method')
  vm.goMcpToken()
  assert.deepEqual(navigations, ['/pages/security/mcp-token'])

  const pagesJson = await readFile(pagesPath, 'utf8')
  assert.match(pagesJson, /"path":\s*"pages\/security\/mcp-token"/)
  await access(mcpPagePath)
})
