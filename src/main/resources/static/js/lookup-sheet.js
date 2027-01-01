import { apiRequest } from './api.js';
import { createAudioControls } from './audio.js';
import { renderToneColoredPinyin, renderToneColoredText } from './tone-colors.js';

/**
 * Builds a DOM element safely using textContent and Node-only child appending (strict CSP).
 * @param {string} tag
 * @param {Record<string, any>} [attrs]
 * @param {Array<Node | string | number | null | undefined | false>} [children]
 * @returns {HTMLElement}
 */
function el(tag, attrs = {}, children = []) {
  const node = document.createElement(tag);
  for (const [k, v] of Object.entries(attrs)) {
    if (v === null || v === undefined || v === false) continue;
    if (k === 'className') {
      node.className = String(v);
    } else if (k.startsWith('on') && typeof v === 'function') {
      node.addEventListener(k.slice(2).toLowerCase(), v);
    } else if (k === 'dataset' && v && typeof v === 'object') {
      for (const [dk, dv] of Object.entries(v)) {
        node.dataset[dk] = String(dv);
      }
    } else if (v === true) {
      node.setAttribute(k, '');
    } else {
      node.setAttribute(k, String(v));
    }
  }
  for (const child of children) {
    if (child === null || child === undefined || child === false) continue;
    node.appendChild(child instanceof Node ? child : document.createTextNode(String(child)));
  }
  return node;
}

let sheetHost = null;
let keyListenerBound = false;
let currentRequestSeq = 0;

/**
 * Returns the persistent non-modal lookup sheet element in index.html.
 * @returns {HTMLElement | null}
 */
function getSheetHost() {
  if (!sheetHost) {
    sheetHost = document.getElementById('lookup-sheet');
  }
  return sheetHost;
}

/**
 * Closes the non-modal docked lookup sheet without stopping background audio playback.
 */
export function closeLookupSheet() {
  const host = getSheetHost();
  if (!host) return;
  currentRequestSeq++;
  host.classList.add('hidden');
  host.removeAttribute('data-open');
}

/**
 * Binds Escape key dismissal once for the lookup sheet.
 */
function ensureEscapeListener() {
  if (keyListenerBound || typeof document === 'undefined') return;
  keyListenerBound = true;
  document.addEventListener('keydown', (ev) => {
    if (ev.key === 'Escape') {
      const host = getSheetHost();
      if (host && !host.classList.contains('hidden')) {
        closeLookupSheet();
      }
    }
  });
}

/**
 * Renders a concise, non-modal docked lookup sheet (bottom sheet on mobile/portrait,
 * side card on desktop/landscape) so reading flow and background audio stay uninterrupted.
 *
 * @param {string} word
 * @param {{
 *   onOpenFull?: (word: string, entryId?: number | null) => void,
 *   onPracticeWrite?: (char: string) => void,
 *   onEnrolled?: (entryId: number) => void,
 *   onNotify?: (message: string, type?: string) => void
 * }} [options]
 * @returns {Promise<void>}
 */
export async function openLookupSheet(word, options = {}) {
  const cleanWord = String(word || '').trim();
  const host = getSheetHost();
  if (!cleanWord || !host) {
    if (options.onOpenFull) {
      options.onOpenFull(cleanWord, null);
    }
    return;
  }
  ensureEscapeListener();
  const reqId = ++currentRequestSeq;

  host.replaceChildren(
    el('div', { className: 'lookup-sheet-header' }, [
      el('div', { className: 'lookup-sheet-title-wrap' }, [
        el('span', { className: 'lookup-sheet-word', lang: 'zh-Hans' }, [cleanWord]),
        el('span', { className: 'muted small-text' }, ['Looking up...']),
      ]),
      el('button', {
        type: 'button',
        className: 'btn secondary small',
        'aria-label': 'Close lookup',
        onClick: () => closeLookupSheet(),
      }, ['Close']),
    ]),
  );
  host.classList.remove('hidden');
  host.setAttribute('data-open', 'true');

  try {
    const data = await apiRequest(`/api/dictionary/lookup?word=${encodeURIComponent(cleanWord)}`);
    if (reqId !== currentRequestSeq) return;

    const hskMatch = (data.hskMatches && data.hskMatches[0]) || null;
    const cedictMatch = (data.cedictMatches && data.cedictMatches[0]) || null;
    const primaryReading = hskMatch && hskMatch.readings && hskMatch.readings[0];
    const displayPinyin = primaryReading ? primaryReading.pinyinTone : (cedictMatch ? cedictMatch.pinyinTone : '');
    const displayDef = primaryReading
      ? (primaryReading.fullDefinition || primaryReading.definition)
      : (cedictMatch ? cedictMatch.definitions : 'No offline definition found.');
    const clipKey = primaryReading ? primaryReading.audioClipKey : null;
    const chars = Array.from(cleanWord).filter((ch) => /\p{Script=Han}/u.test(ch));

    const headerMeta = [];
    if (hskMatch) {
      const levelLabel = hskMatch.hskLevel === 7 ? 'HSK 7–9' : `HSK ${hskMatch.hskLevel}`;
      headerMeta.push(el('span', { className: `badge hsk-${hskMatch.hskLevel}` }, [levelLabel]));
      if (hskMatch.enrolledInSrs) {
        headerMeta.push(el('span', { className: 'badge badge-srs' }, ['In SRS']));
      }
    } else if (cedictMatch) {
      headerMeta.push(el('span', { className: 'pill' }, ['CC-CEDICT']));
    }

    const actions = [];
    if (hskMatch) {
      const enrollBtn = el('button', {
        type: 'button',
        className: 'btn primary small',
        disabled: Boolean(hskMatch.enrolledInSrs),
        onClick: async () => {
          enrollBtn.disabled = true;
          try {
            await apiRequest('/api/flashcards/enroll', {
              method: 'POST',
              body: JSON.stringify({ entryId: hskMatch.id, cardType: 'recognition' }),
            });
            enrollBtn.textContent = 'Enrolled';
            if (options.onEnrolled) options.onEnrolled(hskMatch.id);
            if (options.onNotify) options.onNotify(`Added "${hskMatch.simplified}" to SRS.`, 'success');
          } catch (err) {
            enrollBtn.disabled = false;
            if (options.onNotify) options.onNotify(err.message || 'Could not enroll word.', 'error');
          }
        },
      }, [hskMatch.enrolledInSrs ? 'Enrolled' : '+ SRS']);
      actions.push(enrollBtn);
    }

    if (chars.length > 0 && options.onPracticeWrite) {
      actions.push(el('button', {
        type: 'button',
        className: 'btn secondary small',
        onClick: () => {
          closeLookupSheet();
          options.onPracticeWrite(chars[0]);
        },
      }, ['Write']));
    }

    if (options.onOpenFull) {
      actions.push(el('button', {
        type: 'button',
        className: 'btn secondary small',
        onClick: () => {
          const id = hskMatch ? hskMatch.id : null;
          closeLookupSheet();
          options.onOpenFull(cleanWord, id);
        },
      }, ['Full Detail']));
    }

    const audioSlot = clipKey
      ? el('div', { className: 'lookup-sheet-audio' }, [createAudioControls(el, clipKey, { compact: true })])
      : null;

    host.replaceChildren(
      el('div', { className: 'lookup-sheet-header' }, [
        el('div', { className: 'lookup-sheet-title-wrap' }, [
          el('span', { className: 'lookup-sheet-word', lang: 'zh-Hans' }, [
            renderToneColoredText(cleanWord, displayPinyin),
          ]),
          el('span', { className: 'lookup-sheet-pinyin' }, [
            renderToneColoredPinyin(displayPinyin),
          ]),
          ...headerMeta,
        ]),
        el('button', {
          type: 'button',
          className: 'btn secondary small',
          'aria-label': 'Close lookup',
          onClick: () => closeLookupSheet(),
        }, ['Close']),
      ]),
      el('p', { className: 'lookup-sheet-def' }, [displayDef]),
      hskMatch && hskMatch.examplePhrase
        ? el('div', { className: 'lookup-sheet-example muted' }, [
            el('span', { lang: 'zh-Hans' }, [hskMatch.examplePhrase.chineseText]),
            ' — ',
            el('span', {}, [hskMatch.examplePhrase.englishTranslation]),
          ])
        : null,
      el('div', { className: 'lookup-sheet-footer' }, [
        audioSlot,
        el('div', { className: 'lookup-sheet-actions' }, actions),
      ]),
    );
  } catch (err) {
    if (reqId !== currentRequestSeq) return;
    const msg = el('p', { className: 'muted small-text' });
    msg.textContent = err && err.message ? err.message : 'Lookup unavailable offline.';
    host.replaceChildren(
      el('div', { className: 'lookup-sheet-header' }, [
        el('span', { className: 'lookup-sheet-word', lang: 'zh-Hans' }, [cleanWord]),
        el('button', {
          type: 'button',
          className: 'btn secondary small',
          onClick: () => closeLookupSheet(),
        }, ['Close']),
      ]),
      msg,
    );
  }
}
