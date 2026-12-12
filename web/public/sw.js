/* BitLedger 静态壳 Service Worker
 * - 仅缓存同源 GET 静态资源与导航壳页面，不缓存任何用户数据（/api 请求一律放行不缓存）。
 * - 版本化缓存：升级构建后递增 CACHE_VERSION，activate 只清理本应用旧版本缓存。
 *   外置 symbol 集这一轮不递增：sw.js 字节变化本身就会触发 install/activate，同名缓存
 *   保留仍可能被已打开会话引用的旧哈希资源，避免升级瞬间删除造成空白/降级。
 * - 导航请求 network-first，网络不可用时回退离线壳。
 * - 外置图标：index 只内联 icon-gengduo 兜底，277 个 symbol 在哈希 SVG 资源里；安装时
 *   预热该资源并缓存，运行时命中同一缓存。否则离线冷启动会退化为兜底图形（对已安装
 *   PWA 是可见回归）。
 */
const CACHE_VERSION = 'bitledger-shell-v20261010-001';
const SHELL_CACHE = CACHE_VERSION;
const SHELL_URLS = ['/', '/index.html'];
const SPRITE_URL_RE = /^\/assets\/symbol-defs-[A-Za-z0-9_-]+\.svg$/;
const SPRITE_IN_BUNDLE_RE = /(assets\/symbol-defs-[A-Za-z0-9_-]+\.svg)/;

// 从当前构建的入口 chunk 中发现哈希 symbol 文件并预热缓存。
// 失败不阻断安装：页面自身请求会由下方 fetch 规则缓存，下一次在线访问即补齐。
async function precacheSymbolDefs(cache) {
  try {
    const indexResponse = await fetch('/index.html', { cache: 'no-cache' });
    if (!indexResponse.ok) return;
    const html = await indexResponse.text();
    const scriptTag = /<script[^>]+src="([^"]+)"/g;
    const sources = [];
    let tag = scriptTag.exec(html);
    while (tag && sources.length < 4) {
      sources.push(tag[1]);
      tag = scriptTag.exec(html);
    }
    for (const source of sources) {
      let response;
      try {
        response = await fetch(source, { cache: 'no-cache' });
      } catch (err) {
        continue;
      }
      if (!response.ok) continue;
      const match = SPRITE_IN_BUNDLE_RE.exec(await response.text());
      if (!match) continue;
      const spriteUrl = '/' + match[1];
      if (await cache.match(spriteUrl)) return;
      // force-cache：优先复用同一次页面加载刚发出的请求，避免重复下载整包 symbol
      const sprite = await fetch(spriteUrl, { cache: 'force-cache' });
      if (sprite.ok) await cache.put(spriteUrl, sprite.clone());
      return;
    }
  } catch (err) {
    // 预热是兜底优化，任何失败都不影响安装与在线可用性
  }
}

self.addEventListener('install', (event) => {
  event.waitUntil((async () => {
    const cache = await caches.open(SHELL_CACHE);
    await Promise.all(SHELL_URLS.map(async (url) => {
      try {
        await cache.add(url);
      } catch (err) {
        // 壳预缓存失败不阻断安装，导航 network-first 会在首次在线访问时补齐
      }
    }));
    await precacheSymbolDefs(cache);
  })());
});

self.addEventListener('activate', (event) => {
  event.waitUntil((async () => {
    const keys = await caches.keys();
    await Promise.all(keys
      .filter((name) => name.startsWith('bitledger-shell-') && name !== SHELL_CACHE)
      .map((name) => caches.delete(name)));
  })());
});

async function networkFirst(request) {
  const cache = await caches.open(SHELL_CACHE);
  try {
    const response = await fetch(request);
    if (response && response.ok) {
      cache.put(request, response.clone());
    }
    return response;
  } catch (err) {
    const fallback = await cache.match(request)
      || await cache.match('/index.html')
      || await cache.match('/');
    if (fallback) {
      return fallback;
    }
    throw err;
  }
}

async function cacheFirst(request) {
  const cache = await caches.open(SHELL_CACHE);
  const cached = await cache.match(request);
  if (cached) {
    return cached;
  }
  const response = await fetch(request);
  if (response && response.ok) {
    cache.put(request, response.clone());
  }
  return response;
}

self.addEventListener('fetch', (event) => {
  const { request } = event;

  if (request.method !== 'GET') {
    return;
  }

  const url = new URL(request.url);

  // 仅同源，跨源请求不拦截、不缓存
  if (url.origin !== self.location.origin) {
    return;
  }

  // 严格排除 API 请求（pathname 含 /api/ 或以 /api 结尾），用户数据不经过 SW
  if (url.pathname.includes('/api/') || url.pathname.endsWith('/api')) {
    return;
  }

  // 排除带认证信息或 Range 的请求
  if (request.headers.has('Authorization') || request.headers.has('Range')) {
    return;
  }

  if (request.mode === 'navigate') {
    event.respondWith(networkFirst(request));
    return;
  }

  // 外置 symbol 集：哈希文件名内容寻址，缓存命中即终态；未命中走网络并写入缓存
  if (SPRITE_URL_RE.test(url.pathname)) {
    event.respondWith(cacheFirst(request));
    return;
  }

  event.respondWith(cacheFirst(request));
});
