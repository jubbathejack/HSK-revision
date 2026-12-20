const THEME_STORAGE_KEY = 'hsk_theme';
const DARK_MEDIA_QUERY = '(prefers-color-scheme: dark)';
const THEME_CYCLE = ['system', 'light', 'dark'];

const THEME_META = {
  system: {
    icon: '◐',
    shortLabel: 'Auto',
    aria: 'Theme: Auto (following device). Tap to switch to Light.',
    title: 'Theme: Auto (device setting)',
  },
  light: {
    icon: '☀',
    shortLabel: 'Light',
    aria: 'Theme: Light. Tap to switch to Dark.',
    title: 'Theme: Light',
  },
  dark: {
    icon: '☾',
    shortLabel: 'Dark',
    aria: 'Theme: Dark. Tap to switch to Auto.',
    title: 'Theme: Dark',
  },
};

/**
 * Returns the persisted theme preference ('system' | 'light' | 'dark').
 * @returns {'system' | 'light' | 'dark'}
 */
export function getThemePreference() {
  try {
    const stored = window.localStorage.getItem(THEME_STORAGE_KEY);
    if (stored === 'light' || stored === 'dark' || stored === 'system') {
      return stored;
    }
  } catch (_err) {
    // Ignore storage access failures.
  }
  return 'system';
}

/**
 * Resolves the effective visual theme ('light' | 'dark') for a preference.
 * @param {'system' | 'light' | 'dark'} [pref]
 * @returns {'light' | 'dark'}
 */
export function getResolvedTheme(pref = getThemePreference()) {
  if (pref === 'light' || pref === 'dark') {
    return pref;
  }
  const prefersDark = Boolean(window.matchMedia && window.matchMedia(DARK_MEDIA_QUERY).matches);
  return prefersDark ? 'dark' : 'light';
}

/**
 * Applies a theme preference to the document root, updates theme-color metadata,
 * and notifies listeners (such as live canvas renderers).
 * @param {'system' | 'light' | 'dark'} pref
 */
export function applyTheme(pref) {
  const root = document.documentElement;
  if (pref === 'light' || pref === 'dark') {
    root.dataset.theme = pref;
  } else {
    delete root.dataset.theme;
  }

  const resolved = getResolvedTheme(pref);
  const meta = document.getElementById('theme-color-meta');
  if (meta) {
    meta.setAttribute('content', resolved === 'dark' ? '#141210' : '#b42b23');
  }

  window.dispatchEvent(new CustomEvent('hsk:theme-changed', {
    detail: { preference: pref, resolved },
  }));
}

/**
 * Persists and applies a theme preference.
 * @param {'system' | 'light' | 'dark'} pref
 * @returns {'system' | 'light' | 'dark'}
 */
export function setThemePreference(pref) {
  const valid = (pref === 'light' || pref === 'dark' || pref === 'system') ? pref : 'system';
  try {
    window.localStorage.setItem(THEME_STORAGE_KEY, valid);
  } catch (_err) {
    // Ignore storage write errors.
  }
  applyTheme(valid);
  return valid;
}

/**
 * Cycles through 'system' -> 'light' -> 'dark' -> 'system'.
 * @returns {'system' | 'light' | 'dark'}
 */
export function cycleThemePreference() {
  const current = getThemePreference();
  const nextIdx = (THEME_CYCLE.indexOf(current) + 1) % THEME_CYCLE.length;
  return setThemePreference(THEME_CYCLE[nextIdx]);
}

/**
 * Wires the compact header theme cycle button and listens for OS color-scheme changes.
 * @param {HTMLButtonElement | null} buttonEl
 */
export function initThemeToggle(buttonEl) {
  const syncButton = (pref) => {
    if (!buttonEl) return;
    const meta = THEME_META[pref] || THEME_META.system;
    while (buttonEl.firstChild) {
      buttonEl.removeChild(buttonEl.firstChild);
    }
    const iconSpan = document.createElement('span');
    iconSpan.className = 'theme-toggle-icon';
    iconSpan.setAttribute('aria-hidden', 'true');
    iconSpan.textContent = meta.icon;
    const labelSpan = document.createElement('span');
    labelSpan.className = 'theme-toggle-label';
    labelSpan.textContent = meta.shortLabel;
    buttonEl.appendChild(iconSpan);
    buttonEl.appendChild(labelSpan);
    buttonEl.setAttribute('aria-label', meta.aria);
    buttonEl.setAttribute('title', meta.title);
    buttonEl.dataset.themeMode = pref;
  };

  const initialPref = getThemePreference();
  applyTheme(initialPref);
  syncButton(initialPref);

  if (buttonEl) {
    buttonEl.addEventListener('click', () => {
      const next = cycleThemePreference();
      syncButton(next);
    });
  }

  if (window.matchMedia) {
    const media = window.matchMedia(DARK_MEDIA_QUERY);
    const onMediaChange = () => {
      if (getThemePreference() === 'system') {
        applyTheme('system');
        syncButton('system');
      }
    };
    if (typeof media.addEventListener === 'function') {
      media.addEventListener('change', onMediaChange);
    } else if (typeof media.addListener === 'function') {
      media.addListener(onMediaChange);
    }
  }
}
