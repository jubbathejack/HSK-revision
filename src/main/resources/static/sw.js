/* eslint-env serviceworker */
/**
 * Same-origin offline PWA Service Worker for HSK 3.0 Practice.
 * Compatible with strict CSP (default-src 'self'; worker-src 'self').
 */

const CACHE_VERSION = 'hsk-pwa-v22';
const SHELL_CACHE = `${CACHE_VERSION}-shell`;
const RUNTIME_CACHE = `${CACHE_VERSION}-runtime`;
const PROFILE_CACHE = `${CACHE_VERSION}-profile`;
const AUDIO_CACHE = `${CACHE_VERSION}-audio`;
const MAX_AUDIO_CACHE_ENTRIES = 120;
const MAX_RUNTIME_CACHE_ENTRIES = 200;
const MAX_PROFILE_CACHE_ENTRIES = 120;

const EXPECTED_CACHES = new Set([SHELL_CACHE, RUNTIME_CACHE, PROFILE_CACHE, AUDIO_CACHE]);

const SHARED_CURRICULUM_API_PREFIXES = [
  '/api/dictionary/compounds',
  '/api/handwriting/components',
  '/api/handwriting/config',
  '/api/handwriting/confusables',
  '/api/handwriting/radicals',
  '/api/phrases',
  '/api/audio/status',
];

/**
 * Returns true if an API GET pathname serves shared read-only curriculum content
 * safe to retain across learner profile switches.
 * @param {string} pathname
 * @returns {boolean}
 */
function isSharedCurriculumApi(pathname) {
  return pathname === '/api/handwriting/character'
    || SHARED_CURRICULUM_API_PREFIXES.some((prefix) => pathname.startsWith(prefix));
}

/**
 * Core app shell assets precached during install.
 */
const APP_SHELL_ASSETS = [
  '/',
  '/index.html',
  '/styles.css',
  '/css/base.css',
  '/css/components.css',
  '/css/studio.css',
  '/css/responsive.css',
  '/manifest.webmanifest',
  '/icon.svg',
  '/apple-touch-icon.png',
  '/icon-192.png',
  '/icon-512.png',
  '/fonts/LXGWWenKaiGB-Regular.woff2',
  '/js/analytics.js',
  '/js/api.js',
  '/js/app.js',
  '/js/audio.js',
  '/js/canvas-settings.js',
  '/js/canvas.js',
  '/js/components.js',
  '/js/dict-drawer.js',
  '/js/interop.js',
  '/js/lessons.js',
  '/js/lookup-sheet.js',
  '/js/mini-player.js',
  '/js/mock-exam.js',
  '/js/multi-char-writer.js',
  '/js/notes.js',
  '/js/onboarding.js',
  '/js/pcm-worklet.js',
  '/js/placement.js',
  '/js/profiles.js',
  '/js/pwa.js',
  '/js/reader.js',
  '/js/session-summary.js',
  '/js/sfx.js',
  '/js/speech.js',
  '/js/srs-controls.js',
  '/js/stroke-matcher.js',
  '/js/theme-init.js',
  '/js/theme.js',
  '/js/today.js',
  '/js/tone-calibration.js',
  '/js/tone-canvas.js',
  '/js/tone-colors.js',
  '/js/tone-pairs.js',
  '/js/wordlists.js',
  '/js/worksheet.js',
  '/js/zen-studio.js',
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
 * Builds an HTTP 206 Partial Content response (or 416) by slicing a full cached audio response.
 * @param {Response} fullResponse
 * @param {string} rangeHeader
 * @returns {Promise<Response>}
 */
async function buildRangeResponse(fullResponse, rangeHeader) {
  const match = /^bytes=(\d*)-(\d*)$/i.exec(rangeHeader.trim());
  const buf = await fullResponse.arrayBuffer();
  const total = buf.byteLength;
  if (!match || total === 0) {
    return new Response(buf, {
      status: 200,
      headers: {
        'Content-Type': fullResponse.headers.get('Content-Type') || 'audio/mpeg',
        'Accept-Ranges': 'bytes',
        'Content-Length': String(total),
      },
    });
  }

  let start;
  let end;
  if (match[1] === '' && match[2] === '') {
    return new Response(null, {
      status: 416,
      headers: { 'Content-Range': `bytes */${total}` },
    });
  }
  if (match[1] === '') {
    const suffixLen = Number.parseInt(match[2], 10);
    start = Math.max(0, total - suffixLen);
    end = total - 1;
  } else {
    start = Number.parseInt(match[1], 10);
    end = match[2] === '' ? total - 1 : Math.min(total - 1, Number.parseInt(match[2], 10));
  }

  if (Number.isNaN(start) || Number.isNaN(end) || start > end || start >= total) {
    return new Response(null, {
      status: 416,
      headers: { 'Content-Range': `bytes */${total}` },
    });
  }

  const slice = buf.slice(start, end + 1);
  return new Response(slice, {
    status: 206,
    statusText: 'Partial Content',
    headers: {
      'Content-Type': fullResponse.headers.get('Content-Type') || 'audio/mpeg',
      'Accept-Ranges': 'bytes',
      'Content-Range': `bytes ${start}-${end}/${total}`,
      'Content-Length': String(slice.byteLength),
    },
  });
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
      cache.put(request, networkResponse.clone()).catch(() => {});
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
 * Handles GET requests for offline audio clips including HTTP Range requests used by
 * iOS/iPadOS Safari so full clips cache cleanly and play back offline.
 * @param {Request} request
 * @param {FetchEvent} event
 * @returns {Promise<Response>}
 */
async function handleAudioClip(request, event) {
  const cache = await caches.open(AUDIO_CACHE);
  const cacheKey = new Request(request.url, { method: 'GET' });
  const rangeHeader = request.headers.get('range');
  const cached = await cache.match(cacheKey);
  if (cached) {
    return rangeHeader ? buildRangeResponse(cached, rangeHeader) : cached;
  }
  try {
    const networkResponse = await fetch(request);
    if (!rangeHeader && networkResponse.ok && networkResponse.status === 200) {
      await cache.put(cacheKey, networkResponse.clone()).catch(() => {});
      await trimCache(AUDIO_CACHE, MAX_AUDIO_CACHE_ENTRIES).catch(() => {});
    } else if (rangeHeader && (networkResponse.status === 206 || networkResponse.status === 200)) {
      event.waitUntil(
        fetch(cacheKey, { credentials: 'same-origin' })
          .then(async (fullResp) => {
            if (fullResp.ok && fullResp.status === 200) {
              await cache.put(cacheKey, fullResp.clone()).catch(() => {});
              await trimCache(AUDIO_CACHE, MAX_AUDIO_CACHE_ENTRIES).catch(() => {});
            }
          })
          .catch(() => {}),
      );
    }
    return networkResponse;
  } catch (_err) {
    return buildOfflineJsonResponse('Offline: audio clip unreachable');
  }
}

/**
 * Handles API GET requests with network-first and segregated runtime/profile cache fallback
 * (never caching /api/health).
 * @param {Request} request
 * @param {URL} url
 * @returns {Promise<Response>}
 */
async function handleApiGet(request, url) {
  const isHealthCheck = url.pathname === '/api/health';
  const targetCacheName = isSharedCurriculumApi(url.pathname) ? RUNTIME_CACHE : PROFILE_CACHE;
  const maxEntries = targetCacheName === RUNTIME_CACHE
    ? MAX_RUNTIME_CACHE_ENTRIES
    : MAX_PROFILE_CACHE_ENTRIES;
  try {
    const networkResponse = await fetch(request);
    if (!isHealthCheck && networkResponse.ok && networkResponse.status === 200) {
      const cache = await caches.open(targetCacheName);
      cache.put(request, networkResponse.clone())
        .then(() => trimCache(targetCacheName, maxEntries))
        .catch(() => {});
    }
    return networkResponse;
  } catch (_err) {
    if (!isHealthCheck) {
      const cache = await caches.open(targetCacheName);
      const cached = await cache.match(request);
      if (cached) {
        return cached;
      }
    }
    return buildOfflineJsonResponse('Offline: server unreachable');
  }
}

/**
 * Passes non-GET API requests straight to the network, clearing profile-scoped cache after
 * profile switches or deletions.
 * @param {Request} request
 * @param {URL} url
 * @returns {Promise<Response>}
 */
async function handleMutationRequest(request, url) {
  try {
    const response = await fetch(request);
    const isProfileSwitch = request.method === 'POST'
      && /^\/api\/profiles\/[^/]+\/select$/.test(url.pathname);
    const isProfileDelete = request.method === 'DELETE'
      && /^\/api\/profiles\/[^/]+$/.test(url.pathname);
    if (response.ok && (isProfileSwitch || isProfileDelete)) {
      await caches.delete(PROFILE_CACHE).catch(() => {});
    }
    return response;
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
  if (!event.data) {
    return;
  }
  if (event.data.type === 'SKIP_WAITING') {
    self.skipWaiting();
    return;
  }
  if (event.data.type === 'CLEAR_PROFILE_CACHE') {
    const port = event.ports && event.ports[0];
    event.waitUntil(
      caches.delete(PROFILE_CACHE)
        .catch(() => false)
        .then(() => {
          if (port) {
            port.postMessage({ ok: true });
          }
        }),
    );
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
      event.respondWith(handleMutationRequest(request, url));
    }
    return;
  }

  const isAudioClipRequest = url.pathname.startsWith('/api/audio/') && url.pathname !== '/api/audio/status';
  if (request.headers.has('range') && !isAudioClipRequest) {
    return;
  }

  if (isAudioClipRequest) {
    event.respondWith(handleAudioClip(request, event));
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
