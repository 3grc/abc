/* 错题拾遗 · 离线缓存 */
const CACHE = 'cuoti-local-3.0';
const ASSETS = [
  './',
  './index.html',
  './manifest.webmanifest',
  './manifest-landscape.webmanifest',
  './favicon.svg',
  './landscape.webp',
  './使用说明.html',
  './icons/icon-180.png',
  './icons/icon-192.png',
  './icons/icon-512.png'
];

self.addEventListener('install', (event) => {
  event.waitUntil(caches.open(CACHE).then((cache) => cache.addAll(ASSETS)).then(() => self.skipWaiting()));
});

self.addEventListener('activate', (event) => {
  event.waitUntil(
    caches.keys().then((keys) => Promise.all(keys.filter((k) => k.startsWith('cuoti-local-') && k !== CACHE).map((k) => caches.delete(k)))).then(() => self.clients.claim())
  );
});

self.addEventListener('fetch', (event) => {
  if (event.request.method !== 'GET') return;
  const url = new URL(event.request.url);
  if (url.origin !== location.origin || !url.href.startsWith(self.registration.scope)) return;

  event.respondWith((async () => {
    const cache = await caches.open(CACHE);
    if (event.request.mode === 'navigate') {
      // 含启动参数的链接共用一份页面缓存，避免旧版覆盖或保存配对参数。
      const page = url.pathname.endsWith('/') || url.pathname.endsWith('/index.html')
        ? './index.html' : url.pathname;
      try {
        const response = await fetch(event.request);
        if (response.ok) await cache.put(page, response.clone()).catch(() => {});
        return response;
      } catch {
        return (await cache.match(page)) || (await cache.match('./index.html'));
      }
    }
    const cached = await cache.match(event.request);
    if (cached) return cached;
    const response = await fetch(event.request);
    if (response.ok) await cache.put(event.request, response.clone()).catch(() => {});
    return response;
  })());
});
