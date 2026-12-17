/**
 * Optional callback registered by host application to surface offline API errors.
 * @type {((info: {url: string, method: string, isWrite: boolean, message: string}) => void) | null}
 */
let offlineErrorCallback = null;

/**
 * Registers an optional global callback invoked whenever an API request fails due to being offline.
 * @param {((info: {url: string, method: string, isWrite: boolean, message: string}) => void) | null} handler
 */
export function setOfflineErrorHandler(handler) {
  offlineErrorCallback = typeof handler === 'function' ? handler : null;
}

/**
 * Reads a cookie value by name (used for Spring Security's XSRF-TOKEN cookie).
 * @param {string} name
 * @returns {string}
 */
function getCookie(name) {
  const prefix = `${name}=`;
  for (const part of document.cookie.split(';')) {
    const trimmed = part.trim();
    if (trimmed.startsWith(prefix)) {
      return decodeURIComponent(trimmed.slice(prefix.length));
    }
  }
  return '';
}

/**
 * Creates a standardized offline Error and dispatches window events / registered handler.
 * @param {string} url
 * @param {string} method
 * @param {string} [customMessage]
 * @returns {Error & { offline: boolean }}
 */
function createOfflineError(url, method, customMessage = '') {
  const isWrite = method !== 'GET' && method !== 'HEAD';
  const fallback = isWrite
    ? 'You are offline. Changes cannot be saved until the server is reachable.'
    : 'You are offline or the server is unreachable.';
  const message = customMessage && customMessage.trim() ? customMessage.trim() : fallback;
  const err = /** @type {Error & { offline: boolean }} */ (new Error(message));
  err.offline = true;

  const detail = { url, method, isWrite, message };
  if (typeof window !== 'undefined' && typeof window.dispatchEvent === 'function') {
    window.dispatchEvent(new CustomEvent('hsk:offline-error', { detail }));
    if (isWrite) {
      window.dispatchEvent(new CustomEvent('hsk:offline-write', { detail }));
    }
  }
  if (typeof offlineErrorCallback === 'function') {
    try {
      offlineErrorCallback(detail);
    } catch {
      // Ignore host callback errors.
    }
  }
  return err;
}

/**
 * Attempts to parse an error payload from a non-OK HTTP response.
 * @param {Response} response
 * @param {string} url
 * @param {string} method
 * @param {string} fallbackPrefix
 * @returns {Promise<Error>}
 */
async function parseHttpError(response, url, method, fallbackPrefix) {
  const text = await response.text().catch(() => '');
  let parsed = null;
  if (text) {
    try {
      parsed = JSON.parse(text);
    } catch {
      parsed = null;
    }
  }

  if (response.status === 503 && parsed && parsed.offline === true) {
    return createOfflineError(url, method, typeof parsed.error === 'string' ? parsed.error : '');
  }

  let message = text;
  if (parsed && typeof parsed.error === 'string' && parsed.error.trim()) {
    message = parsed.error.trim();
  } else if (parsed && typeof parsed.message === 'string' && parsed.message.trim()) {
    message = parsed.message.trim();
  }
  return new Error(message || `${fallbackPrefix} (${response.status})`);
}

/**
 * Ensures the Spring Security CSRF cookie is populated before a mutating request.
 * @param {string} url
 * @param {string} method
 * @returns {Promise<string>}
 */
async function ensureCsrfToken(url, method) {
  let token = getCookie('XSRF-TOKEN');
  if (!token) {
    let healthRes;
    try {
      healthRes = await fetch('/api/health', { credentials: 'same-origin' });
    } catch {
      throw createOfflineError(url, method);
    }
    if (healthRes.status === 503) {
      const body = await healthRes.json().catch(() => null);
      if (body && body.offline === true) {
        throw createOfflineError(url, method, typeof body.error === 'string' ? body.error : '');
      }
    }
    token = getCookie('XSRF-TOKEN');
  }
  return token;
}

/**
 * Performs an HTTP JSON request against the same-origin backend API.
 * @param {string} url
 * @param {RequestInit} [options]
 * @returns {Promise<any>}
 */
export async function apiRequest(url, options = {}) {
  const method = (options.method || 'GET').toUpperCase();
  const headers = new Headers(options.headers || {});
  headers.set('Accept', 'application/json');

  if (method !== 'GET' && method !== 'HEAD') {
    headers.set('Content-Type', 'application/json');
    const token = await ensureCsrfToken(url, method);
    if (token) {
      headers.set('X-XSRF-TOKEN', token);
    }
  }

  let response;
  try {
    response = await fetch(url, {
      ...options,
      method,
      headers,
      credentials: 'same-origin',
    });
  } catch {
    throw createOfflineError(url, method);
  }

  if (!response.ok) {
    throw await parseHttpError(response, url, method, 'Request failed');
  }
  if (response.status === 204) {
    return null;
  }
  return response.json();
}

/**
 * Performs an HTTP multipart FormData upload against the same-origin backend API
 * with automatic CSRF token handling (without overriding the browser multipart Content-Type boundary).
 * @param {string} url
 * @param {FormData} formData
 * @returns {Promise<any>}
 */
export async function apiUpload(url, formData) {
  const method = 'POST';
  const headers = new Headers();
  headers.set('Accept', 'application/json');

  const token = await ensureCsrfToken(url, method);
  if (token) {
    headers.set('X-XSRF-TOKEN', token);
  }

  let response;
  try {
    response = await fetch(url, {
      method,
      headers,
      body: formData,
      credentials: 'same-origin',
    });
  } catch {
    throw createOfflineError(url, method);
  }

  if (!response.ok) {
    throw await parseHttpError(response, url, method, 'Upload failed');
  }
  if (response.status === 204) {
    return null;
  }
  return response.json();
}
