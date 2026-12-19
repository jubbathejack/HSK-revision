/* eslint-env serviceworker */
/**
 * Same-origin offline PWA Service Worker for HSK 3.0 Practice.
 * Compatible with strict CSP (default-src 'self'; worker-src 'self').
 */

const CACHE_VERSION = 'hsk-pwa-v4';
const SHELL_CACHE = `${CACHE_VERSION}-shell`;
const RUNTIME_CACHE = `${CACHE_VERSION}-runtime`;
const AUDIO_CACHE = `${CACHE_VERSION}-audio`;
const MAX_AUDIO_CACHE_ENTRIES = 120;

const EXPECTED_CACHES = new Set([SHELL_CACHE, RUNTIME_CACHE, AUDIO_CACHE]);

/**
 * Core app shell assets precached during install.
 */
const APP_SHELL_ASSETS = [
  '/',
  '/index.html',
  '/styles.css',
  '/manifest.webmanifest',
  '/icon.svg',
  '/fonts/LXGWWenKaiGB-Regular.woff2',
  '/js/analytics.js',
  '/js/api.js',
  '/js/app.js',
  '/js/audio.js',
  '/js/canvas.js',
  '/js/components.js',
  '/js/lessons.js',
  '/js/mock-exam.js',
  '/js/multi-char-writer.js',
  '/js/notes.js',
  '/js/pcm-worklet.js',
  '/js/profiles.js',
  '/js/pwa.js',
  '/js/reader.js',
  '/js/speech.js',
  '/js/srs-controls.js',
  '/js/theme-init.js',
  '/js/theme.js',
  '/js/tone-calibration.js',
  '/js/tone-pairs.js',
  '/js/wordlists.js',
];

/**
 * Builds a JSON 503 Response for offline API failures.
 * @param {string} message
 * @returns {Response}
 */
function buildOfflineJsonResponse(message) {
  return new Response(
    JSON.stringify({ offline: true, error: message }),
    {
      status: 503,
      statusText: 'Service Unavailable',
      headers: {
        'Content-Type': 'application/json; charset=utf-8',
        'Cache-Control': 'no-store',
      },
    },
  );
}

/**
 * Trims a named cache to at most maxEntries using FIFO eviction.
 * @param {string} cacheName
 * @param {number} maxEntries
 * @returns {Promise<void>}
 */
async function trimCache(cacheName, maxEntries) {
  const cache = await caches.open(cacheName);
  const keys = await cache.keys();
  if (keys.length <= maxEntries) {
    return;
  }
  const excess = keys.length - maxEntries;
  await Promise.all(keys.slice(0, excess).map((key) => cache.delete(key)));
}

/**
 * Precaches shell assets individually so a single transient miss never aborts installation.
 * @returns {Promise<void>}
 */
async function precacheAppShell() {
  const cache = await caches.open(SHELL_CACHE);
  await Promise.allSettled(
    APP_SHELL_ASSETS.map(async (assetUrl) => {
      const response = await fetch(assetUrl, { cache: 'reload', credentials: 'same-origin' });
      if (response.ok && response.status === 200) {
        await cache.put(assetUrl, response);
      }
    }),
  );
}

/**
 * Handles font asset requests with cache-first strategy for fast offline rendering.
 * @param {Request} request
 * @returns {Promise<Response>}
 */
async function handleFontAsset(request) {
  const cache = await caches.open(SHELL_CACHE);
  const cached = await cache.match(request);
  if (cached) {
    return cached;
  }
  const networkResponse = await fetch(request);
  if (networkResponse.ok && networkResponse.status === 200) {
    cache.put(request, networkResponse.clone()).catch(() => {});
  }
  return networkResponse;
}

/**
 * Handles static shell assets with network-first + cache fallback so LAN updates propagate
 * immediately while staying 100% available offline.
 * @param {Request} request
 * @returns {Promise<Response>}
 */
async function handleStaticAsset(request) {
  const cache = await caches.open(SHELL_CACHE);
  try {
    const networkResponse = await fetch(request);
    if (networkResponse.ok && networkResponse.status === 200) {
      cache.put(request, networkResponse.clone());
    }
    return networkResponse;
  } catch (_err) {
    const cached = await cache.match(request);
    if (cached) {
      return cached;
    }
    if (request.mode === 'navigate') {
      const fallbackRoot = (await cache.match('/')) || (await cache.match('/index.html'));
      if (fallbackRoot) {
        return fallbackRoot;
      }
    }
    throw _err;
  }
}

/**
 * Handles non-Range GET requests for offline audio clips with cache-first and bounded retention.
 * Never caches HTTP 206 partial responses.
 * @param {Request} request
 * @returns {Promise<Response>}
 */
async function handleAudioClip(request) {
  const cache = await caches.open(AUDIO_CACHE);
  const cached = await cache.match(request);
  if (cached) {
    return cached;
  }
  try {
    const networkResponse = await fetch(request);
    if (networkResponse.ok && networkResponse.status === 200) {
      await cache.put(request, networkResponse.clone()).catch(() => {});
      await trimCache(AUDIO_CACHE, MAX_AUDIO_CACHE_ENTRIES).catch(() => {});
    }
    return networkResponse;
  } catch (_err) {
    return buildOfflineJsonResponse('Offline: audio clip unreachable');
  }
}

/**
 * Handles API GET requests with network-first and runtime cache fallback (never caching /api/health).
 * @param {Request} request
 * @param {URL} url
 * @returns {Promise<Response>}
 */
async function handleApiGet(request, url) {
  const isHealthCheck = url.pathname === '/api/health';
  try {
    const networkResponse = await fetch(request);
    if (!isHealthCheck && networkResponse.ok && networkResponse.status === 200) {
      const cache = await caches.open(RUNTIME_CACHE);
      cache.put(request, networkResponse.clone()).catch(() => {});
    }
    return networkResponse;
  } catch (_err) {
    if (!isHealthCheck) {
      const cache = await caches.open(RUNTIME_CACHE);
      const cached = await cache.match(request);
      if (cached) {
        return cached;
      }
    }
    return buildOfflineJsonResponse('Offline: server unreachable');
  }
}

/**
 * Passes non-GET API requests straight to the network and returns a clean 503 JSON error offline.
 * @param {Request} request
 * @returns {Promise<Response>}
 */
async function handleMutationRequest(request) {
  try {
    return await fetch(request);
  } catch (_err) {
    return buildOfflineJsonResponse(
      'You are offline. Changes cannot be saved until the server is reachable.',
    );
  }
}

self.addEventListener('install', (event) => {
  event.waitUntil(precacheAppShell());
});

self.addEventListener('activate', (event) => {
  event.waitUntil(
    caches.keys()
      .then((cacheNames) => Promise.all(
        cacheNames
          .filter((name) => !EXPECTED_CACHES.has(name))
          .map((name) => caches.delete(name)),
      ))
      .then(() => self.clients.claim()),
  );
});

self.addEventListener('message', (event) => {
  if (event.data && event.data.type === 'SKIP_WAITING') {
    self.skipWaiting();
  }
});

self.addEventListener('fetch', (event) => {
  const { request } = event;
  const url = new URL(request.url);

  if (url.origin !== self.location.origin) {
    return;
  }

  if (request.method !== 'GET') {
    if (url.pathname.startsWith('/api/')) {
      event.respondWith(handleMutationRequest(request));
    }
    return;
  }

  // Pass HTTP Range requests straight through to the browser/network so iOS/iPadOS Safari
  // HTTP 206 Partial Content audio streaming works without interference.
  if (request.headers.has('range')) {
    return;
  }

  if (url.pathname.startsWith('/api/audio/') && url.pathname !== '/api/audio/status') {
    event.respondWith(handleAudioClip(request));
    return;
  }

  if (url.pathname.startsWith('/api/')) {
    event.respondWith(handleApiGet(request, url));
    return;
  }

  if (url.pathname.startsWith('/fonts/')) {
    event.respondWith(handleFontAsset(request));
    return;
  }

  event.respondWith(handleStaticAsset(request));
});
