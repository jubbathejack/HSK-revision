/**
 * Configurable offline tone-coloring helpers using CSS custom properties and DOM spans
 * (strictly CSP-safe: no raw HTML injection, no inline styles).
 */

const STORAGE_KEY = 'hsk_tone_color_palette';
const VALID_PALETTES = new Set(['off', 'pleco', 'skritter', 'dummitt']);

const TONE_MARK_MAP = new Map([
  ['ā', 1], ['ē', 1], ['ī', 1], ['ō', 1], ['ū', 1], ['ǖ', 1],
  ['á', 2], ['é', 2], ['í', 2], ['ó', 2], ['ú', 2], ['ǘ', 2],
  ['ǎ', 3], ['ě', 3], ['ǐ', 3], ['ǒ', 3], ['ǔ', 3], ['ǚ', 3],
  ['à', 4], ['è', 4], ['ì', 4], ['ò', 4], ['ù', 4], ['ǜ', 4],
  ['Ā', 1], ['Ē', 1], ['Ī', 1], ['Ō', 1], ['Ū', 1], ['Ǖ', 1],
  ['Á', 2], ['É', 2], ['Í', 2], ['Ó', 2], ['Ú', 2], ['Ǘ', 2],
  ['Ǎ', 3], ['Ě', 3], ['Ǐ', 3], ['Ǒ', 3], ['Ǔ', 3], ['Ǚ', 3],
  ['À', 4], ['È', 4], ['Ì', 4], ['Ò', 4], ['Ù', 4], ['Ǜ', 4],
]);

let currentPalette = readStoredPalette();
applyPaletteAttribute(currentPalette);

/**
 * Reads persisted tone-color palette from localStorage.
 * @returns {'off' | 'pleco' | 'skritter' | 'dummitt'}
 */
function readStoredPalette() {
  if (typeof window === 'undefined' || !window.localStorage) {
    return 'off';
  }
  try {
    const raw = window.localStorage.getItem(STORAGE_KEY);
    if (raw && VALID_PALETTES.has(raw)) {
      return raw;
    }
  } catch {
    // Ignore storage access errors in restricted contexts.
  }
  return 'off';
}

/**
 * Applies the active tone-color palette attribute on the document root.
 * @param {'off' | 'pleco' | 'skritter' | 'dummitt'} palette
 */
function applyPaletteAttribute(palette) {
  if (typeof document === 'undefined' || !document.documentElement) {
    return;
  }
  document.documentElement.dataset.tonePalette = palette;
}

/**
 * Returns the currently selected tone-color palette.
 * @returns {'off' | 'pleco' | 'skritter' | 'dummitt'}
 */
export function getToneColorPalette() {
  return currentPalette;
}

/**
 * Persists and broadcasts a new tone-color palette.
 * @param {'off' | 'pleco' | 'skritter' | 'dummitt'} palette
 * @returns {'off' | 'pleco' | 'skritter' | 'dummitt'}
 */
export function setToneColorPalette(palette) {
  const safe = VALID_PALETTES.has(palette) ? palette : 'off';
  currentPalette = safe;
  applyPaletteAttribute(safe);
  if (typeof window !== 'undefined' && window.localStorage) {
    try {
      window.localStorage.setItem(STORAGE_KEY, safe);
    } catch {
      // Ignore storage access errors.
    }
  }
  if (typeof window !== 'undefined' && typeof window.dispatchEvent === 'function') {
    window.dispatchEvent(new CustomEvent('hsk:tone-palette-changed', { detail: { palette: safe } }));
  }
  return safe;
}

/**
 * Detects the Mandarin tone number (1..5) for a single pinyin syllable.
 * @param {string} syllable
 * @returns {1 | 2 | 3 | 4 | 5}
 */
export function detectSyllableTone(syllable) {
  if (!syllable) return 5;
  const trimmed = String(syllable).trim();
  const digitMatch = trimmed.match(/([1-5])[^1-5]*$/);
  if (digitMatch) {
    return /** @type {1 | 2 | 3 | 4 | 5} */ (Number(digitMatch[1]));
  }
  for (const ch of trimmed) {
    const tone = TONE_MARK_MAP.get(ch);
    if (tone) {
      return /** @type {1 | 2 | 3 | 4 | 5} */ (tone);
    }
  }
  return 5;
}

/**
 * Splits a pinyin string (tone-marked or numbered) into individual syllable tone numbers.
 * @param {string} pinyin
 * @returns {number[]}
 */
export function extractToneNumbers(pinyin) {
  if (!pinyin || typeof pinyin !== 'string') {
    return [];
  }
  const primaryVariant = pinyin.split('/')[0].trim();
  if (!primaryVariant) return [];
  const rawTokens = primaryVariant.split(/[\s'·-]+/).filter(Boolean);
  const tones = [];
  for (const token of rawTokens) {
    const numberedChunks = token.match(/[a-zA-ZüÜ]+[1-5]/g);
    if (numberedChunks && numberedChunks.length > 1) {
      for (const chunk of numberedChunks) {
        tones.push(detectSyllableTone(chunk));
      }
    } else if (/[a-zA-ZāáǎàēéěèīíǐìōóǒòūúǔùǖǘǚǜüÜ]/.test(token)) {
      tones.push(detectSyllableTone(token));
    }
  }
  return tones;
}

/**
 * Renders Simplified Chinese text into a DocumentFragment with per-character `.tone-N` classes
 * aligned to the provided pinyin syllables. When tone coloring is off or syllables are absent,
 * returns plain text nodes.
 * @param {string} hanzi
 * @param {string} pinyin
 * @returns {DocumentFragment}
 */
export function renderToneColoredText(hanzi, pinyin) {
  const frag = document.createDocumentFragment();
  const text = String(hanzi || '');
  if (!text) return frag;
  if (currentPalette === 'off' || !pinyin) {
    frag.appendChild(document.createTextNode(text));
    return frag;
  }
  const tones = extractToneNumbers(pinyin);
  if (tones.length === 0) {
    frag.appendChild(document.createTextNode(text));
    return frag;
  }
  let toneIdx = 0;
  for (const ch of Array.from(text)) {
    const isHan = /\p{Script=Han}/u.test(ch);
    if (!isHan || toneIdx >= tones.length) {
      frag.appendChild(document.createTextNode(ch));
      continue;
    }
    const tone = tones[toneIdx++];
    const span = document.createElement('span');
    span.className = `tone-char tone-${tone}`;
    span.textContent = ch;
    frag.appendChild(span);
  }
  return frag;
}

/**
 * Renders tone-marked pinyin into a DocumentFragment with per-syllable `.tone-N` classes.
 * @param {string} pinyin
 * @returns {DocumentFragment}
 */
export function renderToneColoredPinyin(pinyin) {
  const frag = document.createDocumentFragment();
  const text = String(pinyin || '');
  if (!text) return frag;
  if (currentPalette === 'off') {
    frag.appendChild(document.createTextNode(text));
    return frag;
  }
  const parts = text.split(/(\s+)/);
  for (const part of parts) {
    if (!part) continue;
    if (/^\s+$/.test(part) || !/[a-zA-ZāáǎàēéěèīíǐìōóǒòūúǔùǖǘǚǜüÜ]/.test(part)) {
      frag.appendChild(document.createTextNode(part));
      continue;
    }
    const tone = detectSyllableTone(part);
    const span = document.createElement('span');
    span.className = `tone-pinyin tone-${tone}`;
    span.textContent = part;
    frag.appendChild(span);
  }
  return frag;
}
