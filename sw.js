// Rockr Studio web: funciona sin internet una vez abierta. La IA (model/magic.rseg) se guarda la primera vez que se usa.
const VERSION = 'rockr-studio-1.0.0';
const SHELL = ['./', 'index.html', 'css/app.css', 'js/app.js', 'js/view.js', 'js/worker.js', 'js/engine.js', 'js/exif.js', 'js/carousel.js',
  'manifest.json', 'img/logo.png', 'img/icon-192.png', 'img/icon-512.png', 'img/apple-touch-icon.png'];

self.addEventListener('install', e => {
  e.waitUntil(caches.open(VERSION).then(c => c.addAll(SHELL)).then(() => self.skipWaiting()));
});

self.addEventListener('activate', e => {
  e.waitUntil(caches.keys().then(keys => Promise.all(keys.filter(k => k !== VERSION).map(k => caches.delete(k)))).then(() => self.clients.claim()));
});

self.addEventListener('fetch', e => {
  const req = e.request;
  if (req.method !== 'GET' || new URL(req.url).origin !== location.origin) return;
  // primero lo de internet (para tomar las versiones nuevas); sin internet, lo guardado
  e.respondWith(fetch(req).then(res => {
    if (res.ok) { const copy = res.clone(); caches.open(VERSION).then(c => c.put(req, copy)); }
    return res;
  }).catch(() => caches.match(req, { ignoreSearch: true }).then(r => r || caches.match('index.html'))));
});
