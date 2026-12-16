/* SAKINAH - service worker (GitHub Pages build) */
const SHELL = 'sakinah-shell-v13';
const PACKS = 'sakinah-packs-v5';
const SHELL_FILES = [
  './', './index.html', './manifest.webmanifest',
  './icons/appicon-a-32.png', './icons/appicon-a-180.png', './icons/appicon-a-192.png',
  './icons/appicon-a-384.png', './icons/appicon-a-512.png',
  './icons/appicon-a-maskable-192.png', './icons/appicon-a-maskable-512.png',
  './assets/logo-square.jpg', './assets/logo-mark.png', './assets/img/mosque-hero.jpg', './assets/img/kaaba-hero.jpg', './assets/img/arch-bg.jpg', './assets/img/tilawat-hero.jpg', './data/hadith/index.json',
'./assets/icons3d/quran-96.png',
  './assets/icons3d/quran-192.png',
  './assets/icons3d/hadith-96.png',
  './assets/icons3d/hadith-192.png',
  './assets/icons3d/adhkar-96.png',
  './assets/icons3d/adhkar-192.png',
  './assets/icons3d/prayer-96.png',
  './assets/icons3d/prayer-192.png',
  './assets/icons3d/library-96.png',
  './assets/icons3d/library-192.png',
  './assets/icons3d/search-96.png',
  './assets/icons3d/search-192.png',
  './assets/icons3d/times-96.png',
  './assets/icons3d/times-192.png',
  './assets/icons3d/settings-96.png',
  './assets/icons3d/settings-192.png',
  './assets/icons3d/reading-96.png',
  './assets/icons3d/reading-192.png',
  './assets/icons3d/tilawat-96.png',
  './assets/icons3d/tilawat-192.png'
];

self.addEventListener('install', e => {
  e.waitUntil((async () => {
    const c = await caches.open(SHELL);
    for (const f of SHELL_FILES) {
      try { await c.add(new Request(f, { cache: 'reload' })); } catch (err) { }
    }
    self.skipWaiting();
  })());
});

self.addEventListener('activate', e => {
  e.waitUntil((async () => {
    const keys = await caches.keys();
    await Promise.all(keys.filter(k => k !== SHELL && k !== PACKS).map(k => caches.delete(k)));
    await self.clients.claim();
  })());
});

self.addEventListener('fetch', e => {
  const req = e.request;
  if (req.method !== 'GET') return;
  const url = new URL(req.url);
  if (url.origin !== location.origin) return;

  if (req.mode === 'navigate') {
    e.respondWith((async () => {
      const c = await caches.open(SHELL);
      try {
        const fresh = await fetch(req);
        if (fresh && fresh.ok) await c.put('./index.html', fresh.clone());
        return fresh;
      } catch (err) {
        return (await c.match('./index.html')) || (await c.match('./')) || Response.error();
      }
    })());
    return;
  }

  e.respondWith((async () => {
    const packs = await caches.open(PACKS);
    const shell = await caches.open(SHELL);
    const hit = (await packs.match(req)) || (await shell.match(req));
    const network = fetch(req).then(async res => {
      if (res && res.ok && /\/data\//.test(url.pathname)) await packs.put(req, res.clone());
      else if (res && res.ok) await shell.put(req, res.clone());
      return res;
    });
    if (hit) { e.waitUntil(network.catch(() => {})); return hit; }
    try {
      return await network;
    } catch (err) {
      if (/\/data\//.test(url.pathname)) {
        return new Response(JSON.stringify({ error: 'offline', path: url.pathname }), { status: 503, headers: { 'Content-Type': 'application/json' } });
      }
      throw err;
    }
  })());
});

self.addEventListener('notificationclick', e => {
  e.notification.close();
  e.waitUntil(self.clients.matchAll({ type: 'window' }).then(list => {
    for (const c of list) { if ('focus' in c) return c.focus(); }
    if (self.clients.openWindow) return self.clients.openWindow('./index.html#/prayer');
  }));
});
