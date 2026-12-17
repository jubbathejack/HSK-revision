/**
 * Offline PWA lifecycle helper: registers the same-origin Service Worker, tracks
 * online/offline transitions, and surfaces clean update hooks compatible with strict CSP.
 */

const SERVICE_WORKER_URL = '/sw.js';

/**
 * Safely invokes an optional callback function.
 * @param {Function | undefined | null} fn
 * @param {...any} args
 */
function safeCall(fn, ...args) {
  if (typeof fn === 'function') {
    fn(...args);
  }
}

/**
 * Initializes PWA Service Worker registration, update handling, and online/offline tracking.
 *
 * @param {{
 *   onOfflineChange?: (offline: boolean) => void,
 *   onUpdateAvailable?: (applyUpdate: () => void) => void,
 *   showToast?: (message: string, level?: 'info' | 'warning' | 'error') => void,
 * }} [options]
 * @returns {{
 *   isOffline: () => boolean,
 *   applyUpdate: () => boolean,
 *   checkForUpdate: () => Promise<void>,
 *   getRegistration: () => ServiceWorkerRegistration | null,
 *   dispose: () => void,
 * }}
 */
export function initPwa(options = {}) {
  const { onOfflineChange, onUpdateAvailable, showToast } = options;

  let registration = null;
  let waitingWorker = null;
  let reloadOnControllerChange = false;
  let reloading = false;
  let updateNotified = false;

  const isOffline = () => typeof navigator !== 'undefined' && navigator.onLine === false;

  const notifyUpdateReady = (worker) => {
    if (!worker) return;
    waitingWorker = worker;
    if (updateNotified) return;
    updateNotified = true;
    safeCall(onUpdateAvailable, applyUpdate);
    if (typeof onUpdateAvailable !== 'function') {
      safeCall(showToast, 'A new version is ready. Reload to update.', 'info');
    }
  };

  /**
   * Prompts a waiting Service Worker to activate immediately and reloads once it takes control.
   * @returns {boolean} true if a waiting worker was signalled
   */
  const applyUpdate = () => {
    const target = waitingWorker || (registration && registration.waiting) || null;
    if (!target) {
      return false;
    }
    reloadOnControllerChange = true;
    target.postMessage({ type: 'SKIP_WAITING' });
    return true;
  };

  /**
   * Triggers a background check for an updated Service Worker script.
   * @returns {Promise<void>}
   */
  const checkForUpdate = async () => {
    if (!registration || typeof registration.update !== 'function') {
      return;
    }
    try {
      await registration.update();
    } catch (_err) {
      // Ignore offline update check failures.
    }
  };

  const handleOnline = () => {
    safeCall(onOfflineChange, false);
    safeCall(showToast, 'Back online. Syncing with server.', 'info');
    checkForUpdate();
  };

  const handleOffline = () => {
    safeCall(onOfflineChange, true);
    safeCall(
      showToast,
      'You are offline. Cached content remains readable; changes require the server.',
      'warning',
    );
  };

  const handleControllerChange = () => {
    if (!reloadOnControllerChange || reloading) {
      return;
    }
    reloading = true;
    window.location.reload();
  };

  const handleUpdateFound = () => {
    if (!registration) return;
    const installing = registration.installing;
    if (!installing) return;
    installing.addEventListener('statechange', () => {
      if (installing.state === 'installed' && navigator.serviceWorker.controller) {
        notifyUpdateReady(installing);
      }
    });
  };

  window.addEventListener('online', handleOnline);
  window.addEventListener('offline', handleOffline);

  // Publish initial connectivity state immediately so callers can synchronize any offline banner.
  safeCall(onOfflineChange, isOffline());

  const supportsServiceWorker = typeof navigator !== 'undefined'
    && 'serviceWorker' in navigator
    && (window.isSecureContext || window.location.hostname === 'localhost'
      || window.location.hostname === '127.0.0.1');

  if (supportsServiceWorker) {
    navigator.serviceWorker.addEventListener('controllerchange', handleControllerChange);

    navigator.serviceWorker.register(SERVICE_WORKER_URL, { scope: '/' })
      .then((reg) => {
        registration = reg;
        if (reg.waiting && navigator.serviceWorker.controller) {
          notifyUpdateReady(reg.waiting);
        }
        reg.addEventListener('updatefound', handleUpdateFound);
      })
      .catch(() => {
        // Gracefully ignore registration failures (e.g., private browsing or restricted origins).
      });
  }

  const dispose = () => {
    window.removeEventListener('online', handleOnline);
    window.removeEventListener('offline', handleOffline);
    if (supportsServiceWorker) {
      navigator.serviceWorker.removeEventListener('controllerchange', handleControllerChange);
    }
    if (registration) {
      registration.removeEventListener('updatefound', handleUpdateFound);
    }
  };

  return {
    isOffline,
    applyUpdate,
    checkForUpdate,
    getRegistration: () => registration,
    dispose,
  };
}
