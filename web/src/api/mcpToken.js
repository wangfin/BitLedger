import { get, post, del } from '@/utils/request'

export function listMcpTokens() {
  return get('/user/mcp-token/list')
}

export function createMcpToken(data) {
  return post('/user/mcp-token/create', data)
}

export function revokeMcpToken(id) {
  return del('/user/mcp-token/revoke', { id })
}
