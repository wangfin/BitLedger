/* BitLedger 静态壳 Service Worker
 * - 仅缓存同源 GET 静态资源与导航壳页面，不缓存任何用户数据（/api 请求一律放行不缓存）。
 * - 版本化缓存：升级构建后递增 CACHE_VERSION，activate 只清理本应用旧版本缓存。
 * - 导航请求 network-first，网络不可用时回退离线壳。
 */
const CACHE_VERSION = 'bitledger-shell-v20261010-001';
const SHELL_CACHE = CACHE_VERSION;
const SHELL_URLS = ['/', '/index.html'];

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

  event.respondWith(cacheFirst(request));
});
