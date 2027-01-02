/**
 * Arch Chinese-style offline printable SVG stroke-order practice worksheet generator.
 * Uses native <dialog> with closedby="any" (+ Safari light-dismiss fallback) and @media print CSS.
 * Strictly CSP-safe: createElement/createElementNS only, zero raw HTML injection, zero inline styles.
 */

const SVG_NS = 'http://www.w3.org/2000/svg';
const TRACE_BOX_COUNT = 2;
const BLANK_BOX_COUNT = 5;

/**
 * Helper building DOM nodes safely without raw HTML injection.
 * @param {string} tag
 * @param {Record<string, any>} [attrs]
 * @param {Array<Node|string|null|undefined>} [children]
 * @returns {HTMLElement}
 */
function el(tag, attrs = {}, children = []) {
  const node = document.createElement(tag);
  for (const [key, val] of Object.entries(attrs)) {
    if (val === undefined || val === null) continue;
    if (key === 'className') {
      node.className = val;
    } else if (key === 'onClick') {
      node.addEventListener('click', val);
    } else if (key === 'disabled') {
      node.disabled = Boolean(val);
    } else {
      node.setAttribute(key, String(val));
    }
  }
  for (const child of children) {
    if (child === undefined || child === null) continue;
    node.append(child instanceof Node ? child : document.createTextNode(String(child)));
  }
  return node;
}

/**
 * Helper building SVG elements in the SVG namespace.
 * @param {string} tag
 * @param {Record<string, string | number>} [attrs]
 * @returns {SVGElement}
 */
function svgEl(tag, attrs = {}) {
  const node = document.createElementNS(SVG_NS, tag);
  for (const [key, val] of Object.entries(attrs)) {
    node.setAttribute(key, String(val));
  }
  return node;
}

/**
 * Adds a crisp 米字格 background grid inside a 1024x1024 SVG element.
 * @param {SVGElement} svg
 */
function appendMizigeGrid(svg) {
  svg.append(
    svgEl('rect', { x: 8, y: 8, width: 1008, height: 1008, class: 'ws-grid-border' }),
    svgEl('line', { x1: 512, y1: 8, x2: 512, y2: 1016, class: 'ws-grid-axis' }),
    svgEl('line', { x1: 8, y1: 512, x2: 1016, y2: 512, class: 'ws-grid-axis' }),
    svgEl('line', { x1: 8, y1: 8, x2: 1016, y2: 1016, class: 'ws-grid-diag' }),
    svgEl('line', { x1: 1016, y1: 8, x2: 8, y2: 1016, class: 'ws-grid-diag' }),
  );
}

/**
 * Builds one SVG practice box containing Make Me a Hanzi paths transformed to top-down coordinates.
 * @param {string[]} svgPaths
 * @param {number} upToInclusive zero-based stroke index drawn up to (-1 for blank box)
 * @param {number} highlightIndex stroke index rendered in accent ink (-1 for none)
 * @param {boolean} faded render all strokes as light trace guide
 * @param {string} cssClass
 * @returns {SVGElement}
 */
function buildStrokeSvgBox(svgPaths, upToInclusive, highlightIndex, faded, cssClass) {
  const svg = svgEl('svg', {
    viewBox: '0 0 1024 1024',
    class: cssClass,
    'aria-hidden': 'true',
  });
  appendMizigeGrid(svg);
  if (upToInclusive >= 0 && Array.isArray(svgPaths) && svgPaths.length > 0) {
    const group = svgEl('g', { transform: 'scale(1, -1) translate(0, -900)' });
    const limit = Math.min(upToInclusive, svgPaths.length - 1);
    for (let i = 0; i <= limit; i += 1) {
      let pathClass = 'ws-stroke-prior';
      if (faded) {
        pathClass = 'ws-stroke-trace';
      } else if (i === highlightIndex) {
        pathClass = 'ws-stroke-active';
      }
      group.append(svgEl('path', { d: svgPaths[i], class: pathClass }));
    }
    svg.append(group);
  }
  return svg;
}

/**
 * Renders one printable character row block with progressive stroke order, trace boxes, and blank boxes.
 * @param {object} data CharacterPracticeDto
 * @returns {HTMLElement}
 */
function buildCharacterBlock(data) {
  const svgPaths = Array.isArray(data.svgPaths) ? data.svgPaths : [];
  const header = el('div', { className: 'worksheet-char-header' }, [
    el('span', { className: 'worksheet-char-glyph', lang: 'zh-Hans' }, [data.character]),
    el('span', { className: 'worksheet-char-pinyin' }, [(data.pinyin || []).join(', ')]),
    el('span', { className: 'worksheet-char-meta muted' }, [
      `Radical: ${data.radical || '—'} · ${data.strokeCount} strokes`,
    ]),
  ]);

  const progressStrip = el('div', { className: 'worksheet-progress-strip', 'aria-label': `Stroke progression for ${data.character}` });
  const maxMini = Math.min(svgPaths.length, 16);
  for (let i = 0; i < maxMini; i += 1) {
    const mini = buildStrokeSvgBox(svgPaths, i, i, false, 'ws-mini-box');
    const wrap = el('div', { className: 'ws-mini-cell' }, [
      mini,
      el('span', { className: 'ws-mini-num' }, [String(i + 1)]),
    ]);
    progressStrip.appendChild(wrap);
  }

  const practiceRow = el('div', { className: 'worksheet-practice-row' });
  practiceRow.appendChild(buildStrokeSvgBox(svgPaths, svgPaths.length - 1, -1, false, 'ws-practice-box ws-practice-model'));
  for (let i = 0; i < TRACE_BOX_COUNT; i += 1) {
    practiceRow.appendChild(buildStrokeSvgBox(svgPaths, svgPaths.length - 1, -1, true, 'ws-practice-box'));
  }
  for (let i = 0; i < BLANK_BOX_COUNT; i += 1) {
    practiceRow.appendChild(buildStrokeSvgBox(svgPaths, -1, -1, false, 'ws-practice-box'));
  }

  return el('section', { className: 'worksheet-char-block' }, [
    header,
    progressStrip,
    practiceRow,
  ]);
}

let activeDialog = null;

/**
 * Opens an Arch Chinese-style printable SVG stroke-order practice worksheet preview dialog.
 * @param {string[]} characters primary characters (single char or word chars)
 * @param {{
 *   apiRequest: Function,
 *   title?: string,
 *   pageCharacters?: string[]
 * }} options
 */
export function openPrintableWorksheetDialog(characters, options) {
  const { apiRequest } = options;
  const primaryChars = Array.from(new Set((characters || []).filter(Boolean))).slice(0, 12);
  const pageChars = Array.from(new Set((options.pageCharacters || []).filter(Boolean))).slice(0, 8);
  const canTogglePage = pageChars.length > 1;
  let currentScope = 'active';

  if (activeDialog && activeDialog.isConnected) {
    activeDialog.remove();
    activeDialog = null;
  }

  const sheetHost = el('div', { className: 'worksheet-sheet' }, [
    el('p', { className: 'muted' }, ['Loading stroke geometry…']),
  ]);

  const titleId = 'worksheet-dialog-title';
  const titleEl = el('h2', { id: titleId, className: 'worksheet-dialog-title' }, [
    options.title || 'Printable Stroke-Order Worksheet',
  ]);

  const activeScopeBtn = canTogglePage
    ? el('button', { type: 'button', className: 'btn primary small' }, ['Active Char'])
    : null;
  const pageScopeBtn = canTogglePage
    ? el('button', { type: 'button', className: 'btn secondary small' }, [`Page (${pageChars.length})`])
    : null;

  const printBtn = el('button', {
    type: 'button',
    className: 'btn primary small',
    onClick: () => window.print(),
  }, ['Print Worksheet']);

  const closeForm = el('form', { method: 'dialog' }, [
    el('button', { type: 'submit', className: 'btn secondary small' }, ['Close']),
  ]);

  const headerControls = el('div', { className: 'worksheet-header-actions' }, [
    activeScopeBtn,
    pageScopeBtn,
    printBtn,
    closeForm,
  ]);

  const dialog = el('dialog', {
    id: 'worksheet-dialog',
    className: 'worksheet-dialog',
    closedby: 'any',
    'aria-labelledby': titleId,
  }, [
    el('div', { className: 'worksheet-dialog-header' }, [titleEl, headerControls]),
    sheetHost,
  ]);

  // Safari fallback for closedby="any" light dismiss.
  if (typeof HTMLDialogElement !== 'undefined' && !('closedBy' in HTMLDialogElement.prototype)) {
    dialog.addEventListener('click', (ev) => {
      if (ev.target !== dialog) return;
      const r = dialog.getBoundingClientRect();
      const inside = r.top <= ev.clientY && ev.clientY <= r.top + r.height
        && r.left <= ev.clientX && ev.clientX <= r.left + r.width;
      if (!inside) {
        dialog.close();
      }
    });
  }

  dialog.addEventListener('close', () => {
    dialog.remove();
    if (activeDialog === dialog) {
      activeDialog = null;
    }
  });

  const loadScope = async (scope) => {
    currentScope = scope;
    const targetChars = scope === 'page' && canTogglePage ? pageChars : primaryChars;
    if (activeScopeBtn && pageScopeBtn) {
      activeScopeBtn.className = scope === 'active' ? 'btn primary small' : 'btn secondary small';
      pageScopeBtn.className = scope === 'page' ? 'btn primary small' : 'btn secondary small';
    }
    while (sheetHost.firstChild) sheetHost.removeChild(sheetHost.firstChild);
    sheetHost.appendChild(el('p', { className: 'muted' }, ['Loading stroke geometry…']));

    const results = await Promise.all(
      targetChars.map((ch) => apiRequest(`/api/handwriting/character?char=${encodeURIComponent(ch)}`).catch(() => null)),
    );
    if (currentScope !== scope || !dialog.isConnected) return;

    while (sheetHost.firstChild) sheetHost.removeChild(sheetHost.firstChild);
    const valid = results.filter(Boolean);
    if (valid.length === 0) {
      sheetHost.appendChild(el('p', { className: 'muted' }, ['No stroke geometry available for these characters.']));
      return;
    }

    sheetHost.appendChild(el('div', { className: 'worksheet-print-title' }, [
      el('strong', {}, [options.title || 'HSK 3.0 Stroke-Order Practice Sheet']),
      el('span', { className: 'muted' }, [`${valid.length} character${valid.length === 1 ? '' : 's'} · Offline SVG`]),
    ]));
    for (const data of valid) {
      sheetHost.appendChild(buildCharacterBlock(data));
    }
  };

  if (activeScopeBtn && pageScopeBtn) {
    activeScopeBtn.addEventListener('click', () => loadScope('active'));
    pageScopeBtn.addEventListener('click', () => loadScope('page'));
  }

  document.body.appendChild(dialog);
  activeDialog = dialog;
  if (typeof dialog.showModal === 'function') {
    dialog.showModal();
  }
  loadScope('active');
}
