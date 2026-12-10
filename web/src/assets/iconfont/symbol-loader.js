/**
 * H5 SVG symbol set loader.
 *
 * The 277 financial/category symbols live in a Vite-hashed, same-origin SVG
 * asset and are attached to #__svgdefs. The inline index keeps only the
 * existing generic fallback (icon-gengduo), so a failed load still has a
 * valid glyph.
 *
 * R1 fix (2026-12-10): the request starts when this module is evaluated (app
 * boot, imported from main.js) instead of on the first icon component mount,
 * so the 3.6 MB asset download overlaps Vue mount/first paint. Bounded retry
 * (2 retries, 300/900 ms backoff) covers transient network/DOM-parse failures;
 * after the final failure the inline fallback stays and nothing throws.
 * One in-flight request per page load; concurrent callers share it. Late
 * insertion bumps symbolVersion so the SVG consumers re-check their targets.
 *
 * Still out of scope: SW precache of this asset (PWA cache behaviour is
 * evaluated separately before the external-symbol scheme ships).
 */
import { ref } from 'vue'
import symbolDefsUrl from './symbol-defs.svg?url'

const SVG_NS = 'http://www.w3.org/2000/svg'
const SYMBOL_ID = /^icon-[A-Za-z0-9_-]+$/
const RETRY_DELAYS = [300, 900] // 1 initial attempt + 2 retries

export const symbolVersion = ref(0)

let state = 'idle' // idle | loading | loaded | failed
let loadingPromise = null
let attempts = 0

function delay(ms) {
  return new Promise((resolve) => setTimeout(resolve, ms))
}

function getSymbolContainer() {
  let host = document.getElementById('__svgdefs')
  if (!host) {
    host = document.createElement('div')
    host.id = '__svgdefs'
    host.setAttribute('aria-hidden', 'true')
    host.style.cssText = 'display:none;position:absolute;width:0;height:0;overflow:hidden'
    document.body.appendChild(host)
  }
  let svg = host.querySelector('svg')
  if (!svg) {
    svg = document.createElementNS(SVG_NS, 'svg')
    host.appendChild(svg)
  }
  return svg
}

// The asset is our own fixed build output; still reject executable/external content.
function isSafeSymbol(symbol) {
  const nodes = [symbol, ...symbol.querySelectorAll('*')]
  for (const node of nodes) {
    if (node.localName === 'script' || node.localName === 'foreignObject' || node.localName === 'image' || node.localName === 'style') {
      return false
    }
    for (const attr of node.attributes) {
      if (/^on/i.test(attr.name)) return false
      if ((attr.name === 'href' || attr.name.endsWith(':href')) && !attr.value.startsWith('#')) return false
    }
  }
  return true
}

// One fetch+parse+attach pass; throws on any failure so the caller can retry.
async function loadOnce() {
  const response = await fetch(symbolDefsUrl, { credentials: 'same-origin' })
  if (!response.ok) throw new Error('symbol defs HTTP ' + response.status)
  const text = await response.text()
  const doc = new DOMParser().parseFromString(text, 'image/svg+xml')
  if (doc.querySelector('parsererror')) throw new Error('symbol defs parse error')
  if (doc.documentElement.namespaceURI !== SVG_NS) throw new Error('symbol defs namespace')
  const symbols = doc.querySelectorAll('symbol')
  if (!symbols.length) throw new Error('symbol defs empty')

  const container = getSymbolContainer()
  for (const symbol of symbols) {
    const id = symbol.getAttribute('id') || ''
    if (!SYMBOL_ID.test(id)) continue
    // Keep the synchronous inline fallback (and any already-loaded target) as-is.
    if (document.getElementById(id)) continue
    if (!isSafeSymbol(symbol)) continue
    container.appendChild(document.importNode(symbol, true))
  }
}

async function loadWithRetry() {
  for (let i = 0; i <= RETRY_DELAYS.length; i++) {
    attempts = i + 1
    try {
      await loadOnce()
      return true
    } catch (err) {
      // transient failure: retry after backoff, keep the inline fallback meanwhile
    }
    if (i < RETRY_DELAYS.length) await delay(RETRY_DELAYS[i])
  }
  return false
}

/**
 * Ensure the external symbol set is attached. Safe to call from every
 * CategoryIcon/WalletIcon mount; concurrent callers share one request and
 * the same retry budget.
 * @returns {Promise<boolean>} true when definitions are present
 */
export function ensureSymbolDefs() {
  if (typeof document === 'undefined') return Promise.resolve(false)
  if (state === 'loaded') return Promise.resolve(true)
  if (state === 'failed') return Promise.resolve(false)
  if (state === 'loading') return loadingPromise

  state = 'loading'
  loadingPromise = (async () => {
    const ok = await loadWithRetry()
    state = ok ? 'loaded' : 'failed'
    if (ok) symbolVersion.value += 1
    return ok
  })()
  return loadingPromise
}

/**
 * Read-only diagnostics for release checks (harness): attempt count and state.
 * @returns {{state: string, attempts: number}}
 */
export function getSymbolLoadState() {
  return { state, attempts }
}

// R1: start at module evaluation (app boot, imported from main.js) so the
// download overlaps mount/first paint. Modules may evaluate before <body>
// exists; defer to DOMContentLoaded in that case (still before any icon mount).
function startEarly() {
  if (typeof document === 'undefined') return
  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', () => { ensureSymbolDefs() }, { once: true })
  } else {
    ensureSymbolDefs()
  }
}

startEarly()
