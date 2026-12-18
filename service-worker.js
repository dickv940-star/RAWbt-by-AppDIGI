const CACHE_NAME = "rawbt-v5";
const APP_FILES = [
  "./",
  "./index.html",
  "./manifest.json",
  "./icon.png",
  "./icon-192.png",
  "./icon-512.png",
  "./splash-logo.png",
  "./js/bluetooth.js",
  "./js/escpos.js",
  "./js/thermal.js"
];

async function cacheAppShell() {
  const cache = await caches.open(CACHE_NAME);
  // Cache assets independently: one missing optional icon must not prevent
  // the service worker from installing and taking control.
  await Promise.all(APP_FILES.map(async (asset) => {
    try {
      const response = await fetch(asset, { cache: "reload" });
      if (response && response.ok && response.type !== "opaque") {
        await cache.put(asset, response);
      }
    } catch (error) {
      // Keep installation resilient; online fetch or a later visit can retry.
    }
  }));
}

self.addEventListener("install", (event) => {
  event.waitUntil((async () => {
    await cacheAppShell();
    await self.skipWaiting();
  })());
});

self.addEventListener("activate", (event) => {
  event.waitUntil((async () => {
    const keys = await caches.keys();
    await Promise.all(
      keys
        .filter((key) => key.startsWith("rawbt-") && key !== CACHE_NAME)
        .map((key) => caches.delete(key))
    );
    await self.clients.claim();
  })());
});

self.addEventListener("fetch", (event) => {
  const request = event.request;
  const url = new URL(request.url);

  if (request.method !== "GET" || url.origin !== self.location.origin) return;

  // HTML navigation: prefer the newest app shell, but fall back offline.
  if (request.mode === "navigate") {
    event.respondWith((async () => {
      const cache = await caches.open(CACHE_NAME);
      try {
        const response = await fetch(request);
        if (response && response.ok) {
          await cache.put("./index.html", response.clone());
        }
        return response;
      } catch (error) {
        return (await cache.match(request)) ||
          (await cache.match("./index.html")) ||
          Response.error();
      }
    })());
    return;
  }

  // Static same-origin assets: serve cached content immediately and refresh
  // in the background. This avoids a network round-trip for every asset.
  event.respondWith((async () => {
    const cache = await caches.open(CACHE_NAME);
    const cached = await cache.match(request);

    const refresh = fetch(request).then(async (response) => {
      if (response && response.ok && response.type !== "opaque") {
        await cache.put(request, response.clone());
      }
      return response;
    }).catch(() => null);

    if (cached) {
      event.waitUntil(refresh.then(() => undefined));
      return cached;
    }

    return (await refresh) || Response.error();
  })());
});
