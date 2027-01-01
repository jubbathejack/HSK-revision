import {
  getCanvasSettings,
  resetCanvasSettings,
  updateCanvasSettings,
} from './canvas.js';
import { getToneColorPalette, setToneColorPalette } from './tone-colors.js';

const AUTO_ADVANCE_STORAGE_KEY = 'hsk-hw-auto-advance-ms';
const AUTO_ADVANCE_PRESETS = [0, 800, 1400];
const SVG_NS = 'http://www.w3.org/2000/svg';

/**
 * Safe DOM element builder using createElement and text nodes without raw HTML injection.
 * @param {string} tag
 * @param {Record<string, any>} [attrs]
 * @param {Array<Node|string|number|null|undefined>} [children]
 * @returns {HTMLElement}
 */
function el(tag, attrs = {}, children = []) {
  const node = document.createElement(tag);
  for (const [key, value] of Object.entries(attrs)) {
    if (value === undefined || value === null) {
      continue;
    }
    if (key === 'className') {
      node.className = value;
    } else if (key === 'onClick') {
      node.addEventListener('click', value);
    } else if (key === 'onChange') {
      node.addEventListener('change', value);
    } else if (key === 'checked') {
      node.checked = Boolean(value);
    } else if (key === 'disabled') {
      node.disabled = Boolean(value);
    } else {
      node.setAttribute(key, String(value));
    }
  }
  for (const child of children) {
    if (child === undefined || child === null) {
      continue;
    }
    if (typeof child === 'object' && child instanceof Node) {
      node.append(child);
    } else {
      node.append(document.createTextNode(String(child)));
    }
  }
  return node;
}

/**
 * Builds an inline SVG gear icon using createElementNS (no innerHTML or external assets).
 * @returns {SVGElement}
 */
function createGearIcon() {
  const svg = document.createElementNS(SVG_NS, 'svg');
  svg.setAttribute('viewBox', '0 0 24 24');
  svg.setAttribute('width', '20');
  svg.setAttribute('height', '20');
  svg.setAttribute('fill', 'none');
  svg.setAttribute('stroke', 'currentColor');
  svg.setAttribute('stroke-width', '2');
  svg.setAttribute('stroke-linecap', 'round');
  svg.setAttribute('stroke-linejoin', 'round');
  svg.setAttribute('aria-hidden', 'true');
  svg.setAttribute('class', 'canvas-gear-icon');

  const circle = document.createElementNS(SVG_NS, 'circle');
  circle.setAttribute('cx', '12');
  circle.setAttribute('cy', '12');
  circle.setAttribute('r', '3');

  const path = document.createElementNS(SVG_NS, 'path');
  path.setAttribute(
    'd',
    'M19.4 15a1.65 1.65 0 0 0 .33 1.82l.06.06a2 2 0 1 1-2.83 2.83l-.06-.06'
      + 'a1.65 1.65 0 0 0-1.82-.33 1.65 1.65 0 0 0-1 1.51V21a2 2 0 1 1-4 0v-.09'
      + 'A1.65 1.65 0 0 0 9 19.4a1.65 1.65 0 0 0-1.82.33l-.06.06a2 2 0 1 1-2.83-2.83'
      + 'l.06-.06a1.65 1.65 0 0 0 .33-1.82 1.65 1.65 0 0 0-1.51-1H3a2 2 0 1 1 0-4h.09'
      + 'A1.65 1.65 0 0 0 4.6 9a1.65 1.65 0 0 0-.33-1.82l-.06-.06a2 2 0 1 1 2.83-2.83'
      + 'l.06.06a1.65 1.65 0 0 0 1.82.33H9a1.65 1.65 0 0 0 1-1.51V3a2 2 0 1 1 4 0v.09'
      + 'a1.65 1.65 0 0 0 1 1.51 1.65 1.65 0 0 0 1.82-.33l.06-.06a2 2 0 1 1 2.83 2.83'
      + 'l-.06.06a1.65 1.65 0 0 0-.33 1.82V9c.26.6.85 1 1.51 1H21a2 2 0 1 1 0 4h-.09'
      + 'a1.65 1.65 0 0 0-1.51 1z',
  );

  svg.append(circle, path);
  return svg;
}

/**
 * Reads the persisted auto-advance delay preset in milliseconds.
 * @returns {number}
 */
function readAutoAdvanceDelayMs() {
  try {
    const raw = window.localStorage.getItem(AUTO_ADVANCE_STORAGE_KEY);
    const parsed = Number(raw);
    if (AUTO_ADVANCE_PRESETS.includes(parsed)) {
      return parsed;
    }
  } catch {
    // Ignore storage access errors in restricted contexts.
  }
  return 0;
}

/**
 * Persists the auto-advance delay preset and notifies all listeners.
 * @param {number} delayMs
 */
function writeAutoAdvanceDelayMs(delayMs) {
  const safe = AUTO_ADVANCE_PRESETS.includes(delayMs) ? delayMs : 0;
  try {
    window.localStorage.setItem(AUTO_ADVANCE_STORAGE_KEY, String(safe));
  } catch {
    // Ignore storage access errors.
  }
  window.dispatchEvent(new CustomEvent('hsk:auto-advance-changed', { detail: { delayMs: safe } }));
}

let dialogEl = null;
let syncControlsFn = null;

/**
 * Creates a Skritter-style toggle row using native `<input type="checkbox" switch>` with a
 * zero-dependency pill-switch fallback for browsers without native switch support.
 * @param {string} id
 * @param {string} title
 * @param {string} description
 * @param {(checked: boolean) => void} onToggle
 * @returns {{ row: HTMLElement, input: HTMLInputElement }}
 */
function buildSwitchRow(id, title, description, onToggle) {
  const supportsNativeSwitch = typeof HTMLInputElement !== 'undefined'
    && 'switch' in HTMLInputElement.prototype;
  const inputAttrs = {
    id,
    type: 'checkbox',
    switch: '',
    className: supportsNativeSwitch ? 'canvas-switch' : 'canvas-switch canvas-switch-fallback',
    onChange: (ev) => onToggle(Boolean(ev.target.checked)),
  };
  if (!supportsNativeSwitch) {
    inputAttrs.role = 'switch';
  }
  const input = el('input', inputAttrs);
  const label = el('label', { className: 'canvas-setting-row', for: id }, [
    el('span', { className: 'canvas-setting-meta' }, [
      el('span', { className: 'canvas-setting-title' }, [title]),
      el('span', { className: 'canvas-setting-desc muted' }, [description]),
    ]),
    input,
  ]);
  return { row: label, input };
}

/**
 * Creates a 3-option segmented control row inside the Writing Canvas Settings drawer.
 * @param {string} title
 * @param {string} description
 * @param {Array<{ value: string | number, label: string }>} options
 * @param {(value: any) => void} onSelect
 * @returns {{ row: HTMLElement, buttons: Map<any, HTMLButtonElement> }}
 */
function buildSegmentedRow(title, description, options, onSelect) {
  const buttons = new Map();
  const group = el('div', { className: 'canvas-segmented', role: 'group', 'aria-label': title });
  for (const opt of options) {
    const btn = el('button', {
      type: 'button',
      className: 'canvas-seg-btn',
      'aria-pressed': 'false',
      onClick: () => onSelect(opt.value),
    }, [opt.label]);
    buttons.set(opt.value, btn);
    group.append(btn);
  }
  const row = el('div', { className: 'canvas-setting-block' }, [
    el('div', { className: 'canvas-setting-meta' }, [
      el('div', { className: 'canvas-setting-title' }, [title]),
      el('div', { className: 'canvas-setting-desc muted' }, [description]),
    ]),
    group,
  ]);
  return { row, buttons };
}

/**
 * Builds and mounts the singleton native `<dialog>` for Writing Canvas Settings.
 * @returns {HTMLDialogElement}
 */
function ensureCanvasSettingsDialog() {
  if (dialogEl && dialogEl.isConnected) {
    return dialogEl;
  }

  const FIDELITY_CAPTIONS = {
    standard: 'Live stroke recognition with snapped calligraphy and adaptive 3-miss hints.',
    raw: 'Live stroke recognition and hints active, keeping your authentic un-snapped ink.',
    rawest: 'Pen-and-paper self-grade: no live checks, no snapping, and no auto-hints.',
  };
  const fidelityCaptionEl = el('div', { className: 'canvas-setting-desc muted fidelity-caption' }, [
    FIDELITY_CAPTIONS.standard,
  ]);
  const fidelitySeg = buildSegmentedRow(
    'Writing fidelity',
    'Choose how strictly strokes are snapped and guided',
    [
      { value: 'standard', label: 'Standard' },
      { value: 'raw', label: 'Raw Squigs' },
      { value: 'rawest', label: 'Rawest Squigs' },
    ],
    (val) => updateCanvasSettings({ writingFidelity: val }),
  );
  fidelitySeg.row.append(fidelityCaptionEl);

  const liveRecRow = buildSwitchRow(
    'canvas-opt-live-rec',
    'Live stroke recognition',
    'Skritter-style instant per-stroke check with adaptive hints (off = batch exam mode)',
    (checked) => updateCanvasSettings({ liveStrokeRecognition: checked }),
  );
  const snapRow = buildSwitchRow(
    'canvas-opt-snap',
    'Snap strokes',
    'Snap accepted strokes into crisp calligraphy (off = raw strokes)',
    (checked) => updateCanvasSettings({ snapStrokes: checked }),
  );
  const thinInkRow = buildSwitchRow(
    'canvas-opt-thin-ink',
    'Thin stylus ink',
    'Thinner, pressure-sensitive raw strokes for Apple Pencil',
    (checked) => updateCanvasSettings({ thinStylusInk: checked }),
  );
  const pencilOnlyRow = buildSwitchRow(
    'canvas-opt-pencil-only',
    'Apple Pencil only (palm rejection)',
    'Ignore single-finger touch drawing while keeping two-finger tap undo',
    (checked) => updateCanvasSettings({ pencilOnly: checked }),
  );
  const sfxRow = buildSwitchRow(
    'canvas-opt-sfx',
    'Sound effects',
    'Subtle synthesized chimes on stroke snap, pass, and mismatch',
    (checked) => updateCanvasSettings({ soundEffects: checked }),
  );
  const smoothAnimRow = buildSwitchRow(
    'canvas-opt-smooth-anim',
    'Smooth stroke animation',
    'Fill animated strokes along their direction',
    (checked) => updateCanvasSettings({ strokeAnimationMode: checked ? 'smooth' : 'instant' }),
  );
  const colorPartsRow = buildSwitchRow(
    'canvas-opt-color-parts',
    'Color parts by radical',
    'Tint guide strokes by structural component',
    (checked) => updateCanvasSettings({ colorByComponent: checked }),
  );

  const gridSeg = buildSegmentedRow(
    'Practice grid',
    'Reference lines behind each character',
    [
      { value: 'mizige', label: '米 Mi' },
      { value: 'tianzige', label: '田 Tian' },
      { value: 'none', label: 'Off' },
    ],
    (val) => updateCanvasSettings({ gridStyle: val }),
  );

  const autoAdvSeg = buildSegmentedRow(
    'Auto-advance',
    'Delay before moving on after passing a character',
    [
      { value: 0, label: 'Off' },
      { value: 800, label: '0.8s' },
      { value: 1400, label: '1.4s' },
    ],
    (val) => writeAutoAdvanceDelayMs(val),
  );

  const toneSeg = buildSegmentedRow(
    'Tone colors',
    'Highlight Hanzi & pinyin tones across Dictionary, Reader, and Cards',
    [
      { value: 'off', label: 'Off' },
      { value: 'pleco', label: 'Pleco' },
      { value: 'skritter', label: 'Skritter' },
      { value: 'dummitt', label: 'Dummitt' },
    ],
    (val) => setToneColorPalette(val),
  );

  const headerCloseBtn = el('button', {
    type: 'submit',
    className: 'btn secondary small',
    'aria-label': 'Close Writing Canvas Settings',
  }, ['Done']);

  const footerDoneBtn = el('button', {
    type: 'submit',
    className: 'btn primary',
  }, ['Done']);

  const resetBtn = el('button', {
    type: 'button',
    className: 'btn secondary',
    onClick: () => {
      resetCanvasSettings();
      writeAutoAdvanceDelayMs(0);
      setToneColorPalette('off');
    },
  }, ['Reset defaults']);

  const headerForm = el('form', { method: 'dialog' }, [headerCloseBtn]);
  const footerForm = el('form', { method: 'dialog', className: 'canvas-settings-footer-form' }, [
    resetBtn,
    footerDoneBtn,
  ]);

  const dialog = el('dialog', {
    id: 'canvas-settings-dialog',
    className: 'canvas-settings-dialog',
    closedby: 'any',
    'aria-labelledby': 'canvas-settings-title',
  }, [
    el('div', { className: 'canvas-settings-header' }, [
      el('h1', { id: 'canvas-settings-title', className: 'canvas-settings-title' }, ['Writing Canvas Settings']),
      headerForm,
    ]),
    el('div', { className: 'canvas-settings-body' }, [
      el('div', { className: 'canvas-settings-group-label' }, ['Writing Canvas']),
      fidelitySeg.row,
      liveRecRow.row,
      snapRow.row,
      thinInkRow.row,
      pencilOnlyRow.row,
      smoothAnimRow.row,
      sfxRow.row,
      el('div', { className: 'canvas-settings-group-label canvas-settings-group-spaced' }, ['Practice Helpers']),
      colorPartsRow.row,
      gridSeg.row,
      autoAdvSeg.row,
      toneSeg.row,
    ]),
    el('div', { className: 'canvas-settings-footer' }, [footerForm]),
  ]);

  syncControlsFn = () => {
    const s = getCanvasSettings();
    const fidelity = s.writingFidelity || (s.liveStrokeRecognition ? (s.snapStrokes ? 'standard' : 'raw') : 'rawest');
    for (const [val, btn] of fidelitySeg.buttons.entries()) {
      const active = val === fidelity;
      btn.classList.toggle('is-active', active);
      btn.setAttribute('aria-pressed', active ? 'true' : 'false');
    }
    fidelityCaptionEl.textContent = FIDELITY_CAPTIONS[fidelity] || FIDELITY_CAPTIONS.standard;
    liveRecRow.input.checked = Boolean(s.liveStrokeRecognition);
    snapRow.input.checked = Boolean(s.snapStrokes);
    thinInkRow.input.checked = Boolean(s.thinStylusInk);
    pencilOnlyRow.input.checked = Boolean(s.pencilOnly);
    sfxRow.input.checked = Boolean(s.soundEffects);
    smoothAnimRow.input.checked = s.strokeAnimationMode === 'smooth';
    colorPartsRow.input.checked = Boolean(s.colorByComponent);
    for (const [val, btn] of gridSeg.buttons.entries()) {
      const active = val === s.gridStyle;
      btn.classList.toggle('is-active', active);
      btn.setAttribute('aria-pressed', active ? 'true' : 'false');
    }
    const delayMs = readAutoAdvanceDelayMs();
    for (const [val, btn] of autoAdvSeg.buttons.entries()) {
      const active = val === delayMs;
      btn.classList.toggle('is-active', active);
      btn.setAttribute('aria-pressed', active ? 'true' : 'false');
    }
    const palette = getToneColorPalette();
    for (const [val, btn] of toneSeg.buttons.entries()) {
      const active = val === palette;
      btn.classList.toggle('is-active', active);
      btn.setAttribute('aria-pressed', active ? 'true' : 'false');
    }
  };

  dialog.addEventListener('close', () => {
    dialog.returnValue = '';
  });

  // Safari fallback for closedby="any" light dismiss (requires press & release outside dialog rect).
  if (typeof HTMLDialogElement !== 'undefined' && !('closedBy' in HTMLDialogElement.prototype)) {
    const isOutside = (ev) => {
      const r = dialog.getBoundingClientRect();
      return ev.clientX < r.left || ev.clientX > r.right || ev.clientY < r.top || ev.clientY > r.bottom;
    };
    let pressedOutside = false;
    dialog.addEventListener('pointerdown', (ev) => {
      pressedOutside = isOutside(ev);
    });
    dialog.addEventListener('pointerup', (ev) => {
      if (pressedOutside && isOutside(ev)) {
        dialog.close();
      }
      pressedOutside = false;
    });
  }

  window.addEventListener('hsk:canvas-settings-changed', () => {
    if (syncControlsFn) {
      syncControlsFn();
    }
  });
  window.addEventListener('hsk:auto-advance-changed', () => {
    if (syncControlsFn) {
      syncControlsFn();
    }
  });
  window.addEventListener('hsk:tone-palette-changed', () => {
    if (syncControlsFn) {
      syncControlsFn();
    }
  });

  document.body.append(dialog);
  dialogEl = dialog;
  syncControlsFn();
  return dialog;
}

/**
 * Opens the singleton Writing Canvas Settings modal drawer/bottom sheet.
 */
export function openCanvasSettingsDialog() {
  const dialog = ensureCanvasSettingsDialog();
  if (syncControlsFn) {
    syncControlsFn();
  }
  if (!dialog.open && typeof dialog.showModal === 'function') {
    dialog.showModal();
  }
}

/**
 * Creates a touch-friendly gear button that opens the Writing Canvas Settings sheet.
 * @param {Function} elementBuilder
 * @returns {HTMLButtonElement}
 */
export function createCanvasSettingsButton(elementBuilder = el) {
  return elementBuilder('button', {
    type: 'button',
    className: 'btn secondary icon-btn canvas-settings-trigger',
    'aria-label': 'Writing Canvas Settings',
    title: 'Writing Canvas Settings',
    onClick: () => openCanvasSettingsDialog(),
  }, [createGearIcon()]);
}
