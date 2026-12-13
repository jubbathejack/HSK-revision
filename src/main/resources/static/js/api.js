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
    let token = getCookie('XSRF-TOKEN');
    if (!token) {
      await fetch('/api/health', { credentials: 'same-origin' });
      token = getCookie('XSRF-TOKEN');
    }
    if (token) {
      headers.set('X-XSRF-TOKEN', token);
    }
  }

  const response = await fetch(url, {
    ...options,
    method,
    headers,
    credentials: 'same-origin',
  });

  if (!response.ok) {
    const text = await response.text().catch(() => '');
    throw new Error(text || `Request failed (${response.status})`);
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
  const headers = new Headers();
  headers.set('Accept', 'application/json');

  let token = getCookie('XSRF-TOKEN');
  if (!token) {
    await fetch('/api/health', { credentials: 'same-origin' });
    token = getCookie('XSRF-TOKEN');
  }
  if (token) {
    headers.set('X-XSRF-TOKEN', token);
  }

  const response = await fetch(url, {
    method: 'POST',
    headers,
    body: formData,
    credentials: 'same-origin',
  });

  if (!response.ok) {
    const text = await response.text().catch(() => '');
    let msg = text;
    try {
      const parsed = JSON.parse(text);
      if (parsed && parsed.error) {
        msg = parsed.error;
      }
    } catch (_err) {
      // Keep raw error text.
    }
    throw new Error(msg || `Upload failed (${response.status})`);
  }
  if (response.status === 204) {
    return null;
  }
  return response.json();
}
