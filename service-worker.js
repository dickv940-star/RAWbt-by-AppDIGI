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
  await Promise.all(APP_FILES.map(async (asset) => {
    try {
      const response = await fetch(asset, { cache: "reload" });
      if (response && response.ok && response.type !== "opaque") {
        await cache.put(asset, response);
      }
    } catch (_) {
      // One missing asset must not block installation of the offline shell.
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

  if (request.mode === "navigate") {
    event.respondWith((async () => {
      const cache = await caches.open(CACHE_NAME);
      try {
        const response = await fetch(request);
        if (response && response.ok) {
          await cache.put("./index.html", response.clone());
        }
        return response;
      } catch (_) {
        return (await cache.match(request)) ||
          (await cache.match("./index.html")) ||
          Response.error();
      }
    })());
    return;
  }

  const cachePromise = caches.open(CACHE_NAME);
  const refreshPromise = cachePromise.then(async (cache) => {
    const response = await fetch(request);
    if (response && response.ok && response.type !== "opaque") {
      await cache.put(request, response.clone());
    }
    return response;
  });

  // Extend the worker lifetime from the synchronous fetch-event handler.
  event.waitUntil(refreshPromise.then(() => undefined).catch(() => undefined));

  event.respondWith(cachePromise.then(async (cache) => {
    const cached = await cache.match(request);
    if (cached) return cached;
    try {
      return await refreshPromise;
    } catch (_) {
      return Response.error();
    }
  }));
});
