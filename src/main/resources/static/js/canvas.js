import { setSfxEnabled } from './sfx.js';

const INSTANT_ANIMATION_MODES = new Set(['instant', 'step', 'discrete']);
const GRID_STYLES = new Set(['mizige', 'tianzige', 'none']);
const WRITING_FIDELITY_MODES = new Set(['standard', 'raw', 'rawest']);
const CANVAS_SETTINGS_STORAGE_KEY = 'hsk_canvas_settings';
const STROKE_HOLD_MS = 160;
const FALLBACK_STROKE_HOLD_MS = 650;
const SNAP_TRANSITION_MS = 180;
const REJECT_FLASH_MS = 250;
const HINT_PULSE_MS = 1400;

const serverCanvasDefaults = {
  strokeAnimationMode: 'smooth',
  writingFidelity: 'standard',
  snapStrokes: true,
  thinStylusInk: false,
  gridStyle: 'mizige',
  colorByComponent: false,
  liveStrokeRecognition: true,
  pencilOnly: false,
  soundEffects: false,
};

/**
 * Derives canonical writingFidelity mode from legacy liveStrokeRecognition and snapStrokes flags.
 * @param {boolean} liveRec
 * @param {boolean} snap
 * @returns {'standard' | 'raw' | 'rawest'}
 */
function deriveWritingFidelity(liveRec, snap) {
  if (!liveRec) {
    return 'rawest';
  }
  return snap ? 'standard' : 'raw';
}

let userCanvasOverrides = readStoredCanvasOverrides();
let defaultStrokeAnimationMode = getCanvasSettings().strokeAnimationMode;
let configLoadPromise = null;
setSfxEnabled(getCanvasSettings().soundEffects);

/**
 * Safely reads and validates sparse user canvas setting overrides from localStorage.
 * @returns {Record<string, any>}
 */
function readStoredCanvasOverrides() {
  if (typeof window === 'undefined' || !window.localStorage) {
    return {};
  }
  try {
    const raw = window.localStorage.getItem(CANVAS_SETTINGS_STORAGE_KEY);
    if (!raw) {
      return {};
    }
    const parsed = JSON.parse(raw);
    if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
      return {};
    }
    const validated = {};
    if (typeof parsed.strokeAnimationMode === 'string') {
      validated.strokeAnimationMode = normalizeStrokeAnimationMode(parsed.strokeAnimationMode);
    }
    if (typeof parsed.snapStrokes === 'boolean') {
      validated.snapStrokes = parsed.snapStrokes;
    }
    if (typeof parsed.thinStylusInk === 'boolean') {
      validated.thinStylusInk = parsed.thinStylusInk;
    }
    if (typeof parsed.gridStyle === 'string' && GRID_STYLES.has(parsed.gridStyle)) {
      validated.gridStyle = parsed.gridStyle;
    }
    if (typeof parsed.colorByComponent === 'boolean') {
      validated.colorByComponent = parsed.colorByComponent;
    }
    if (typeof parsed.liveStrokeRecognition === 'boolean') {
      validated.liveStrokeRecognition = parsed.liveStrokeRecognition;
    }
    if (typeof parsed.writingFidelity === 'string' && WRITING_FIDELITY_MODES.has(parsed.writingFidelity)) {
      validated.writingFidelity = parsed.writingFidelity;
      if (parsed.writingFidelity === 'standard') {
        validated.liveStrokeRecognition = true;
        validated.snapStrokes = true;
      } else if (parsed.writingFidelity === 'raw') {
        validated.liveStrokeRecognition = true;
        validated.snapStrokes = false;
      } else {
        validated.liveStrokeRecognition = false;
        validated.snapStrokes = false;
      }
    } else if (validated.liveStrokeRecognition !== undefined || validated.snapStrokes !== undefined) {
      const liveRec = validated.liveStrokeRecognition ?? serverCanvasDefaults.liveStrokeRecognition;
      const snap = validated.snapStrokes ?? serverCanvasDefaults.snapStrokes;
      validated.writingFidelity = deriveWritingFidelity(liveRec, snap);
    }
    if (typeof parsed.pencilOnly === 'boolean') {
      validated.pencilOnly = parsed.pencilOnly;
    }
    if (typeof parsed.soundEffects === 'boolean') {
      validated.soundEffects = parsed.soundEffects;
    }
    return validated;
  } catch {
    return {};
  }
}

/**
 * Persists sparse user canvas setting overrides to localStorage.
 */
function persistCanvasOverrides() {
  if (typeof window === 'undefined' || !window.localStorage) {
    return;
  }
  try {
    if (Object.keys(userCanvasOverrides).length === 0) {
      window.localStorage.removeItem(CANVAS_SETTINGS_STORAGE_KEY);
    } else {
      window.localStorage.setItem(CANVAS_SETTINGS_STORAGE_KEY, JSON.stringify(userCanvasOverrides));
    }
  } catch {
    // Ignore storage access errors in restricted contexts.
  }
}

/**
 * Dispatches the global canvas-settings-changed event with current effective settings.
 */
function emitCanvasSettingsChanged() {
  const effective = getCanvasSettings();
  defaultStrokeAnimationMode = effective.strokeAnimationMode;
  setSfxEnabled(effective.soundEffects);
  if (typeof window !== 'undefined' && typeof window.dispatchEvent === 'function') {
    window.dispatchEvent(new CustomEvent('hsk:canvas-settings-changed', {
      detail: effective,
    }));
  }
}

/**
 * Returns the merged effective canvas settings (user localStorage overrides over server defaults).
 * @returns {{
 *   strokeAnimationMode: 'smooth' | 'instant',
 *   snapStrokes: boolean,
 *   thinStylusInk: boolean,
 *   gridStyle: 'mizige' | 'tianzige' | 'none',
 *   colorByComponent: boolean,
 *   liveStrokeRecognition: boolean,
 *   pencilOnly: boolean,
 *   soundEffects: boolean
 * }}
 */
export function getCanvasSettings() {
  return {
    ...serverCanvasDefaults,
    ...userCanvasOverrides,
  };
}

/**
 * Validates and persists one or more user canvas setting overrides and notifies all listeners.
 * @param {Partial<{
 *   strokeAnimationMode: 'smooth' | 'instant',
 *   snapStrokes: boolean,
 *   thinStylusInk: boolean,
 *   gridStyle: 'mizige' | 'tianzige' | 'none',
 *   colorByComponent: boolean,
 *   liveStrokeRecognition: boolean,
 *   pencilOnly: boolean,
 *   soundEffects: boolean
 * }>} partial
 * @returns {ReturnType<typeof getCanvasSettings>}
 */
export function updateCanvasSettings(partial) {
  if (!partial || typeof partial !== 'object') {
    return getCanvasSettings();
  }
  if (typeof partial.strokeAnimationMode === 'string') {
    userCanvasOverrides.strokeAnimationMode = normalizeStrokeAnimationMode(partial.strokeAnimationMode);
  }
  if (typeof partial.writingFidelity === 'string' && WRITING_FIDELITY_MODES.has(partial.writingFidelity)) {
    userCanvasOverrides.writingFidelity = partial.writingFidelity;
    if (partial.writingFidelity === 'standard') {
      userCanvasOverrides.liveStrokeRecognition = true;
      userCanvasOverrides.snapStrokes = true;
    } else if (partial.writingFidelity === 'raw') {
      userCanvasOverrides.liveStrokeRecognition = true;
      userCanvasOverrides.snapStrokes = false;
    } else {
      userCanvasOverrides.liveStrokeRecognition = false;
      userCanvasOverrides.snapStrokes = false;
    }
  } else {
    if (typeof partial.snapStrokes === 'boolean') {
      userCanvasOverrides.snapStrokes = partial.snapStrokes;
    }
    if (typeof partial.liveStrokeRecognition === 'boolean') {
      userCanvasOverrides.liveStrokeRecognition = partial.liveStrokeRecognition;
    }
    if (typeof partial.snapStrokes === 'boolean' || typeof partial.liveStrokeRecognition === 'boolean') {
      const liveRec = userCanvasOverrides.liveStrokeRecognition ?? serverCanvasDefaults.liveStrokeRecognition;
      const snap = userCanvasOverrides.snapStrokes ?? serverCanvasDefaults.snapStrokes;
      userCanvasOverrides.writingFidelity = deriveWritingFidelity(liveRec, snap);
    }
  }
  if (typeof partial.thinStylusInk === 'boolean') {
    userCanvasOverrides.thinStylusInk = partial.thinStylusInk;
  }
  if (typeof partial.gridStyle === 'string' && GRID_STYLES.has(partial.gridStyle)) {
    userCanvasOverrides.gridStyle = partial.gridStyle;
  }
  if (typeof partial.colorByComponent === 'boolean') {
    userCanvasOverrides.colorByComponent = partial.colorByComponent;
  }
  if (typeof partial.pencilOnly === 'boolean') {
    userCanvasOverrides.pencilOnly = partial.pencilOnly;
  }
  if (typeof partial.soundEffects === 'boolean') {
    userCanvasOverrides.soundEffects = partial.soundEffects;
  }
  persistCanvasOverrides();
  emitCanvasSettingsChanged();
  return getCanvasSettings();
}

/**
 * Clears all localStorage user canvas overrides so server/default settings take effect again.
 * @returns {ReturnType<typeof getCanvasSettings>}
 */
export function resetCanvasSettings() {
  userCanvasOverrides = {};
  persistCanvasOverrides();
  emitCanvasSettingsChanged();
  return getCanvasSettings();
}

/**
 * Normalizes a configured handwriting stroke animation mode to 'smooth' or 'instant'.
 * @param {string | null | undefined} mode
 * @returns {'smooth' | 'instant'}
 */
export function normalizeStrokeAnimationMode(mode) {
  if (typeof mode !== 'string') {
    return 'smooth';
  }
  const normalized = mode.trim().toLowerCase();
  return INSTANT_ANIMATION_MODES.has(normalized) ? 'instant' : 'smooth';
}

/**
 * Returns the currently effective default stroke animation mode.
 * @returns {'smooth' | 'instant'}
 */
export function getDefaultStrokeAnimationMode() {
  return getCanvasSettings().strokeAnimationMode;
}

/**
 * Updates the server-default stroke animation mode and clears any local override for it.
 * @param {string | null | undefined} mode
 */
export function setDefaultStrokeAnimationMode(mode) {
  serverCanvasDefaults.strokeAnimationMode = normalizeStrokeAnimationMode(mode);
  delete userCanvasOverrides.strokeAnimationMode;
  defaultStrokeAnimationMode = getCanvasSettings().strokeAnimationMode;
}

/**
 * Loads server handwriting configuration once (unless forced) and updates server defaults.
 * @param {boolean} [force]
 * @returns {Promise<'smooth' | 'instant'>}
 */
export function loadHandwritingConfig(force = false) {
  if (!force && configLoadPromise) {
    return configLoadPromise;
  }
  if (typeof fetch !== 'function') {
    return Promise.resolve(getCanvasSettings().strokeAnimationMode);
  }
  configLoadPromise = fetch('/api/handwriting/config', { credentials: 'same-origin' })
    .then(async (res) => {
      if (!res.ok) {
        return getCanvasSettings().strokeAnimationMode;
      }
      const data = await res.json();
      if (data && typeof data.strokeAnimationMode === 'string') {
        serverCanvasDefaults.strokeAnimationMode = normalizeStrokeAnimationMode(data.strokeAnimationMode);
      } else if (data && data.smoothStrokeAnimation === false) {
        serverCanvasDefaults.strokeAnimationMode = 'instant';
      } else if (data && data.smoothStrokeAnimation === true) {
        serverCanvasDefaults.strokeAnimationMode = 'smooth';
      }
      if (data && typeof data.snapStrokes === 'boolean') {
        serverCanvasDefaults.snapStrokes = data.snapStrokes;
      }
      if (data && typeof data.thinStylusInk === 'boolean') {
        serverCanvasDefaults.thinStylusInk = data.thinStylusInk;
      }
      emitCanvasSettingsChanged();
      return getCanvasSettings().strokeAnimationMode;
    })
    .catch(() => getCanvasSettings().strokeAnimationMode);
  return configLoadPromise;
}

/**
 * Builds an extended median polyline with tangent start/end padding so a clipped brush covers
 * the full calligraphy outline tips while preserving exact arc-length cumulative distances.
 * @param {Array<{x: number, y: number}> | null | undefined} medianPoints
 * @param {number} [startPad]
 * @param {number} [endPad]
 * @returns {{
 *   points: Array<{x: number, y: number}>,
 *   cumLengths: number[],
 *   totalLength: number,
 *   medianLength: number
 * } | null}
 */
export function buildExtendedStrokePath(medianPoints, startPad = 56, endPad = 128) {
  if (!Array.isArray(medianPoints) || medianPoints.length < 2) {
    return null;
  }
  const deduped = [];
  for (const pt of medianPoints) {
    if (!pt || !Number.isFinite(pt.x) || !Number.isFinite(pt.y)) {
      continue;
    }
    if (deduped.length === 0) {
      deduped.push({ x: pt.x, y: pt.y });
    } else {
      const prev = deduped[deduped.length - 1];
      if (Math.hypot(pt.x - prev.x, pt.y - prev.y) >= 0.01) {
        deduped.push({ x: pt.x, y: pt.y });
      }
    }
  }
  if (deduped.length < 2) {
    return null;
  }

  let medianLength = 0;
  for (let i = 1; i < deduped.length; i += 1) {
    medianLength += Math.hypot(deduped[i].x - deduped[i - 1].x, deduped[i].y - deduped[i - 1].y);
  }

  const first = deduped[0];
  const second = deduped[1];
  const startLen = Math.hypot(second.x - first.x, second.y - first.y);
  const ux0 = (second.x - first.x) / startLen;
  const uy0 = (second.y - first.y) / startLen;

  const last = deduped[deduped.length - 1];
  const prevLast = deduped[deduped.length - 2];
  const endLen = Math.hypot(last.x - prevLast.x, last.y - prevLast.y);
  const ux1 = (last.x - prevLast.x) / endLen;
  const uy1 = (last.y - prevLast.y) / endLen;

  const points = [
    { x: first.x - ux0 * startPad, y: first.y - uy0 * startPad },
    ...deduped,
    { x: last.x + ux1 * endPad, y: last.y + uy1 * endPad },
  ];

  const cumLengths = [0];
  let totalLength = 0;
  for (let i = 1; i < points.length; i += 1) {
    totalLength += Math.hypot(points[i].x - points[i - 1].x, points[i].y - points[i - 1].y);
    cumLengths.push(totalLength);
  }

  return {
    points,
    cumLengths,
    totalLength,
    medianLength,
  };
}

/**
 * Returns the prefix of a polyline path up to the requested cumulative arc length.
 * @param {{ points: Array<{x: number, y: number}>, cumLengths: number[], totalLength: number } | null | undefined} pathData
 * @param {number} targetDistance
 * @returns {Array<{x: number, y: number}>}
 */
export function samplePolylineToDistance(pathData, targetDistance) {
  if (!pathData || !Array.isArray(pathData.points) || pathData.points.length < 2 || targetDistance <= 0) {
    return [];
  }
  if (targetDistance >= pathData.totalLength) {
    return pathData.points.slice();
  }
  const result = [pathData.points[0]];
  for (let i = 1; i < pathData.points.length; i += 1) {
    const segStart = pathData.cumLengths[i - 1];
    const segEnd = pathData.cumLengths[i];
    if (segEnd <= targetDistance) {
      result.push(pathData.points[i]);
      if (segEnd === targetDistance) {
        return result;
      }
    } else {
      const segLen = segEnd - segStart;
      const ratio = segLen > 0 ? (targetDistance - segStart) / segLen : 0;
      const p0 = pathData.points[i - 1];
      const p1 = pathData.points[i];
      result.push({
        x: p0.x + (p1.x - p0.x) * ratio,
        y: p0.y + (p1.y - p0.y) * ratio,
      });
      return result;
    }
  }
  return result;
}

/**
 * Quadratic ease-in-out curve clamped to [0, 1].
 * @param {number} t
 * @returns {number}
 */
export function easeInOutQuad(t) {
  const clamped = Math.max(0, Math.min(1, t));
  return clamped < 0.5
    ? 2 * clamped * clamped
    : 1 - ((-2 * clamped + 2) ** 2) / 2;
}

/**
 * Computes stroke draw duration in milliseconds scaled to canonical median length.
 * @param {number} medianLength
 * @returns {number}
 */
export function computeStrokeDrawDurationMs(medianLength) {
  const safeLen = Number.isFinite(medianLength) && medianLength > 0 ? medianLength : 0;
  return Math.round(Math.max(260, Math.min(720, 220 + safeLen * 0.55)));
}

/**
 * Interactive 1024x1024 Pointer-Events handwriting canvas controller tailored for
 * iPad (touch + Apple Pencil), iPhone, and desktop pointers.
 */
export class HanziCanvas {
  /**
   * @param {HTMLCanvasElement} canvas
   * @param {{
   *   onStrokeComplete?: (strokeIndex: number, points: Array<{x:number,y:number}>) => void,
   *   onPointerDown?: () => void,
   *   strokeAnimationMode?: 'smooth' | 'instant',
   *   snapStrokes?: boolean,
   *   thinStylusInk?: boolean
   * }} [hooks]
   */
  constructor(canvas, hooks = {}) {
    this.canvas = canvas;
    this.ctx = canvas.getContext('2d');
    this.hooks = hooks;

    const initialSettings = getCanvasSettings();
    this.gridStyle = initialSettings.gridStyle; // 'mizige' | 'tianzige' | 'none'
    this.showGuide = true;
    this.svgPaths = [];
    this.compiledPaths = [];
    this.medians = [];
    this.compiledAnimationPaths = [];
    this.strokeComponents = [];
    this.colorByComponent = initialSettings.colorByComponent;
    this.cachedPalette = null;
    this.strokeAnimationModeOverride = hooks.strokeAnimationMode
      ? normalizeStrokeAnimationMode(hooks.strokeAnimationMode)
      : null;
    this.snapStrokesOverride = typeof hooks.snapStrokes === 'boolean' ? hooks.snapStrokes : null;
    this.thinStylusInkOverride = typeof hooks.thinStylusInk === 'boolean' ? hooks.thinStylusInk : null;

    this.strokes = []; // Array of { points: [{x, y, p}], status: 'neutral'|'ok'|'bad', snappedAt?: number }
    this.activeStroke = null;
    this.activePointerId = null;
    this.hoverPoint = null;
    this.rejectFlash = null;
    this.rejectFlashFrameId = null;
    this.hintPulse = null;
    this.hintPulseFrameId = null;
    this.activeTouches = new Map();
    this.twoFingerGesture = null;
    this.animatingIndex = -1;
    this.animProgress = 1;
    this.animTimer = null;
    this.animFrameId = null;
    this.snapFrameId = null;

    if (typeof window !== 'undefined' && typeof fetch === 'function' && !configLoadPromise) {
      loadHandwritingConfig();
    }

    this.bindEvents();
    this.render();
  }

  /**
   * Sets an instance-level stroke animation mode override, or clears it to inherit the default.
   * @param {'smooth' | 'instant' | null | undefined} mode
   */
  setStrokeAnimationMode(mode) {
    this.strokeAnimationModeOverride = mode === null || mode === undefined
      ? null
      : normalizeStrokeAnimationMode(mode);
  }

  /**
   * Returns the effective stroke animation mode for this canvas instance.
   * @returns {'smooth' | 'instant'}
   */
  getStrokeAnimationMode() {
    return this.strokeAnimationModeOverride || getCanvasSettings().strokeAnimationMode || defaultStrokeAnimationMode;
  }

  /**
   * Returns whether accepted strokes snap into crisp calligraphy glyphs on this canvas.
   * @returns {boolean}
   */
  getSnapStrokes() {
    return this.snapStrokesOverride !== null ? this.snapStrokesOverride : getCanvasSettings().snapStrokes;
  }

  /**
   * Returns whether thinner Apple Pencil raw ink widths are active on this canvas.
   * @returns {boolean}
   */
  getThinStylusInk() {
    return this.thinStylusInkOverride !== null ? this.thinStylusInkOverride : getCanvasSettings().thinStylusInk;
  }

  /**
   * Pre-compiles Make Me a Hanzi SVG path strings into reusable Path2D objects and extended
   * median animation paths.
   */
  compilePaths() {
    this.compiledPaths = typeof Path2D !== 'undefined'
      ? this.svgPaths.map((d) => new Path2D(d))
      : [];
    this.compiledAnimationPaths = this.medians.map((m) => buildExtendedStrokePath(m));
  }

  /**
   * Loads character SVG stroke paths, medians, and component indices onto the canvas and clears strokes.
   * @param {{ svgPaths?: string[], medians?: Array<Array<{x:number,y:number}>>, strokeComponents?: Array<number|null> } | null} charData
   */
  setCharacter(charData) {
    this.stopAnimation();
    this.stopSnapTransitions();
    this.svgPaths = charData?.svgPaths || [];
    this.medians = charData?.medians || [];
    this.strokeComponents = Array.isArray(charData?.strokeComponents) ? charData.strokeComponents : [];
    this.compilePaths();
    this.clear();
  }

  /**
   * Updates character SVG stroke paths, medians, and component indices without clearing user-drawn strokes.
   * @param {{ svgPaths?: string[], medians?: Array<Array<{x:number,y:number}>>, strokeComponents?: Array<number|null> } | null} charData
   */
  setCharacterGeometry(charData) {
    this.stopAnimation();
    this.svgPaths = charData?.svgPaths || [];
    this.medians = charData?.medians || [];
    this.strokeComponents = Array.isArray(charData?.strokeComponents) ? charData.strokeComponents : [];
    this.compilePaths();
    this.render();
  }

  /**
   * Enables or disables coloring guide strokes by their structural radical/component group.
   * @param {boolean} enabled
   */
  setColorByComponent(enabled) {
    this.colorByComponent = Boolean(enabled);
    this.render();
  }

  /**
   * Restores canonical strokes onto the canvas without modifying guide geometry.
   * @param {Array<Array<{x: number, y: number}>>} canonicalStrokes
   * @param {'neutral'|'ok'|'bad'} [status]
   */
  setStrokes(canonicalStrokes, status = 'neutral') {
    this.stopSnapTransitions();
    this.activeStroke = null;
    this.activePointerId = null;
    const restored = [];
    for (const stroke of (canonicalStrokes || [])) {
      if (!Array.isArray(stroke) || stroke.length < 2) {
        continue;
      }
      restored.push({
        points: stroke.map((pt) => ({ x: pt.x, y: pt.y, p: 0.5 })),
        status,
      });
    }
    this.strokes = restored;
    this.render();
  }

  /**
   * Toggles ghost guide rendering (on for Guided mode, off for Freehand Recall).
   * @param {boolean} visible
   */
  setShowGuide(visible) {
    this.showGuide = visible;
    this.render();
  }

  /**
   * Cycles between Mi-zi-ge, Tian-zi-ge, and blank practice grids and persists the selection.
   * @returns {string}
   */
  cycleGrid() {
    if (this.gridStyle === 'mizige') {
      this.gridStyle = 'tianzige';
    } else if (this.gridStyle === 'tianzige') {
      this.gridStyle = 'none';
    } else {
      this.gridStyle = 'mizige';
    }
    updateCanvasSettings({ gridStyle: this.gridStyle });
    this.render();
    return this.gridStyle;
  }

  /**
   * Clears all user-drawn strokes.
   */
  clear() {
    this.stopSnapTransitions();
    this.strokes = [];
    this.activeStroke = null;
    this.activePointerId = null;
    this.render();
  }

  /**
   * Removes the most recently drawn stroke.
   */
  undo() {
    if (this.strokes.length > 0) {
      this.strokes.pop();
      this.render();
    }
  }

  /**
   * Marks a stroke index with validation status ('ok' | 'bad' | 'neutral') and triggers a smooth
   * calligraphy snap cross-fade when enabled.
   * @param {number} index
   * @param {'ok'|'bad'|'neutral'} status
   */
  setStrokeStatus(index, status) {
    const stroke = this.strokes[index];
    if (!stroke) {
      return;
    }
    const prevStatus = stroke.status;
    stroke.status = status;
    const hasGlyph = Boolean(this.compiledPaths[index] || this.svgPaths[index]);
    if (status === 'ok' && prevStatus !== 'ok' && this.getSnapStrokes() && hasGlyph) {
      stroke.snappedAt = typeof performance !== 'undefined' && typeof performance.now === 'function'
        ? performance.now()
        : 0;
      this.startSnapTransitionLoop();
      return;
    }
    if (status !== 'ok') {
      delete stroke.snappedAt;
    }
    this.render();
  }

  /**
   * Runs a lightweight RAF loop while any accepted stroke is still cross-fading into its glyph.
   */
  startSnapTransitionLoop() {
    if (typeof window === 'undefined' || typeof window.requestAnimationFrame !== 'function') {
      this.render();
      return;
    }
    if (this.snapFrameId !== null) {
      this.render();
      return;
    }
    const tick = () => {
      if (!this.canvas.isConnected) {
        this.snapFrameId = null;
        return;
      }
      const now = typeof performance !== 'undefined' && typeof performance.now === 'function'
        ? performance.now()
        : Date.now();
      let hasActive = false;
      for (const s of this.strokes) {
        if (s.status === 'ok' && typeof s.snappedAt === 'number' && (now - s.snappedAt) < SNAP_TRANSITION_MS) {
          hasActive = true;
          break;
        }
      }
      this.render();
      if (hasActive) {
        this.snapFrameId = window.requestAnimationFrame(tick);
      } else {
        this.snapFrameId = null;
      }
    };
    this.render();
    this.snapFrameId = window.requestAnimationFrame(tick);
  }

  /**
   * Cancels any active stroke-snap cross-fade animation loop.
   */
  stopSnapTransitions() {
    if (this.snapFrameId !== null) {
      if (typeof window !== 'undefined' && typeof window.cancelAnimationFrame === 'function') {
        window.cancelAnimationFrame(this.snapFrameId);
      }
      this.snapFrameId = null;
    }
  }

  /**
   * Removes the last stroke if a guided stroke failed strict order validation.
   */
  rejectLastStroke() {
    if (this.strokes.length > 0) {
      this.strokes.pop();
      this.render();
    }
  }

  /**
   * Briefly flashes the last stroke in red and fades it away before removing it.
   */
  flashRejectLastStroke() {
    if (this.strokes.length === 0) {
      return;
    }
    const popped = this.strokes.pop();
    this.stopRejectFlash();
    const canRaf = typeof window !== 'undefined' && typeof window.requestAnimationFrame === 'function';
    const start = typeof performance !== 'undefined' && typeof performance.now === 'function'
      ? performance.now()
      : Date.now();
    if (!canRaf) {
      this.render();
      return;
    }
    this.rejectFlash = { points: popped.points, start };
    const tick = (ts) => {
      if (!this.rejectFlash) return;
      const now = Number.isFinite(ts) ? ts : performance.now();
      if (now - this.rejectFlash.start >= REJECT_FLASH_MS || !this.canvas.isConnected) {
        this.rejectFlash = null;
        this.rejectFlashFrameId = null;
        this.render();
        return;
      }
      this.render();
      this.rejectFlashFrameId = window.requestAnimationFrame(tick);
    };
    this.render();
    this.rejectFlashFrameId = window.requestAnimationFrame(tick);
  }

  /**
   * Cancels any active red rejection flash animation.
   */
  stopRejectFlash() {
    if (this.rejectFlashFrameId !== null && typeof window !== 'undefined' && window.cancelAnimationFrame) {
      window.cancelAnimationFrame(this.rejectFlashFrameId);
    }
    this.rejectFlashFrameId = null;
    this.rejectFlash = null;
  }

  /**
   * Temporarily pulses a single stroke's ghost outline as a non-spoiling nudge (even when showGuide is false).
   * @param {number} strokeIndex
   */
  pulseStrokeHint(strokeIndex) {
    if (!Number.isInteger(strokeIndex) || strokeIndex < 0 || strokeIndex >= this.svgPaths.length) {
      return;
    }
    this.stopHintPulse();
    const canRaf = typeof window !== 'undefined' && typeof window.requestAnimationFrame === 'function';
    const start = typeof performance !== 'undefined' && typeof performance.now === 'function'
      ? performance.now()
      : Date.now();
    this.hintPulse = { index: strokeIndex, start };
    if (!canRaf) {
      this.render();
      return;
    }
    const tick = (ts) => {
      if (!this.hintPulse) return;
      const now = Number.isFinite(ts) ? ts : performance.now();
      if (now - this.hintPulse.start >= HINT_PULSE_MS || !this.canvas.isConnected) {
        this.hintPulse = null;
        this.hintPulseFrameId = null;
        this.render();
        return;
      }
      this.render();
      this.hintPulseFrameId = window.requestAnimationFrame(tick);
    };
    this.render();
    this.hintPulseFrameId = window.requestAnimationFrame(tick);
  }

  /**
   * Cancels any active single-stroke hint pulse animation.
   */
  stopHintPulse() {
    if (this.hintPulseFrameId !== null && typeof window !== 'undefined' && window.cancelAnimationFrame) {
      window.cancelAnimationFrame(this.hintPulseFrameId);
    }
    this.hintPulseFrameId = null;
    this.hintPulse = null;
  }

  /**
   * Returns user strokes in canonical 1024x1024 format expected by the Java backend.
   * @returns {Array<Array<{x: number, y: number}>>}
   */
  getCanonicalStrokes() {
    return this.strokes.map((s) => s.points.map((pt) => ({
      x: Math.round(pt.x * 10) / 10,
      y: Math.round(pt.y * 10) / 10,
    })));
  }

  /**
   * Returns current number of completed user strokes.
   * @returns {number}
   */
  getStrokeCount() {
    return this.strokes.length;
  }

  /**
   * Plays a step-by-step animation of strokes 1..N in strict order using either smooth
   * directional stroke fill (default) or instant whole-stroke highlighting.
   */
  playStrokeOrderAnimation() {
    this.stopAnimation();
    if (this.svgPaths.length === 0) {
      return;
    }
    if (this.compiledPaths.length !== this.svgPaths.length
      || this.compiledAnimationPaths.length !== this.medians.length) {
      this.compilePaths();
    }

    const useSmooth = this.getStrokeAnimationMode() === 'smooth'
      && typeof window.requestAnimationFrame === 'function';
    if (!useSmooth) {
      this.animatingIndex = 0;
      this.animProgress = 1;
      this.render();
      this.animTimer = window.setInterval(() => {
        this.animatingIndex += 1;
        if (this.animatingIndex >= this.svgPaths.length) {
          this.stopAnimation();
        } else {
          this.render();
        }
      }, FALLBACK_STROKE_HOLD_MS);
      return;
    }

    this.animatingIndex = 0;
    this.animProgress = 0;
    let strokeStartTime = null;
    let holdRendered = false;

    const tick = (timestamp) => {
      if (this.animatingIndex < 0 || !this.canvas.isConnected) {
        this.stopAnimation();
        return;
      }
      const now = Number.isFinite(timestamp) ? timestamp : performance.now();
      if (strokeStartTime === null) {
        strokeStartTime = now;
      }
      const elapsed = Math.max(0, now - strokeStartTime);
      const animPath = this.compiledAnimationPaths[this.animatingIndex];
      const drawDurationMs = animPath ? computeStrokeDrawDurationMs(animPath.medianLength) : 0;
      const totalStrokeMs = animPath ? drawDurationMs + STROKE_HOLD_MS : FALLBACK_STROKE_HOLD_MS;

      if (elapsed >= totalStrokeMs) {
        this.animatingIndex += 1;
        if (this.animatingIndex >= this.svgPaths.length) {
          this.stopAnimation();
          return;
        }
        strokeStartTime = now;
        holdRendered = false;
        this.animProgress = this.compiledAnimationPaths[this.animatingIndex] ? 0 : 1;
        this.render();
      } else if (animPath && elapsed < drawDurationMs) {
        this.animProgress = easeInOutQuad(elapsed / drawDurationMs);
        holdRendered = false;
        this.render();
      } else if (!holdRendered) {
        this.animProgress = 1;
        holdRendered = true;
        this.render();
      }

      this.animFrameId = window.requestAnimationFrame(tick);
    };

    const initialPath = this.compiledAnimationPaths[0];
    this.animProgress = initialPath ? 0 : 1;
    holdRendered = !initialPath;
    this.render();
    this.animFrameId = window.requestAnimationFrame(tick);
  }

  /**
   * Stops any running stroke-order animation.
   */
  stopAnimation() {
    if (this.animTimer !== null) {
      window.clearInterval(this.animTimer);
      this.animTimer = null;
    }
    if (this.animFrameId !== null) {
      if (typeof window.cancelAnimationFrame === 'function') {
        window.cancelAnimationFrame(this.animFrameId);
      }
      this.animFrameId = null;
    }
    this.animatingIndex = -1;
    this.animProgress = 1;
    this.render();
  }

  /**
   * Stops stroke animation and removes global window listeners so detached canvases can be GC'd.
   */
  dispose() {
    this.stopAnimation();
    this.stopSnapTransitions();
    this.stopRejectFlash();
    this.stopHintPulse();
    if (this.handleThemeChange) {
      window.removeEventListener('hsk:theme-changed', this.handleThemeChange);
    }
    if (this.handleCanvasSettingsChange) {
      window.removeEventListener('hsk:canvas-settings-changed', this.handleCanvasSettingsChange);
    }
  }

  /**
   * Binds Pointer Events with touch-action suppression, Apple Pencil hover/coalesced samples,
   * optional palm rejection, and two-finger tap undo for iPad & iPhone Safari.
   */
  bindEvents() {
    const toCanvasPoint = (ev) => {
      const rect = this.canvas.getBoundingClientRect();
      if (!rect.width || !rect.height) {
        return null;
      }
      const x = ((ev.clientX - rect.left) / rect.width) * 1024;
      const y = ((ev.clientY - rect.top) / rect.height) * 1024;
      const p = ev.pressure && ev.pressure > 0 ? ev.pressure : 0.5;
      return {
        x: Math.max(-128, Math.min(1152, x)),
        y: Math.max(-128, Math.min(1152, y)),
        p,
      };
    };

    const appendPointerSamples = (ev) => {
      const samples = typeof ev.getCoalescedEvents === 'function' ? ev.getCoalescedEvents() : [ev];
      let added = false;
      for (const sample of samples) {
        const pt = toCanvasPoint(sample);
        if (!pt || !this.activeStroke) continue;
        const pts = this.activeStroke.points;
        const last = pts[pts.length - 1];
        if (Math.hypot(pt.x - last.x, pt.y - last.y) >= 3) {
          pts.push(pt);
          added = true;
        }
      }
      if (added) {
        this.render();
      }
    };

    this.canvas.addEventListener('pointerdown', (ev) => {
      const isTouch = ev.pointerType === 'touch';
      if (isTouch) {
        this.activeTouches.set(ev.pointerId, {
          startX: ev.clientX,
          startY: ev.clientY,
          lastX: ev.clientX,
          lastY: ev.clientY,
          startTime: performance.now(),
        });
        if (this.activeTouches.size === 2) {
          // Begin tracking potential two-finger tap undo and cancel any half-started touch stroke.
          this.twoFingerGesture = {
            startTime: performance.now(),
            maxMove: 0,
            pointerIds: Array.from(this.activeTouches.keys()),
          };
          if (this.activeStroke && this.activeTouches.has(this.activePointerId)) {
            this.activeStroke = null;
            this.activePointerId = null;
            this.render();
          }
          return;
        }
      }

      if (isTouch && getCanvasSettings().pencilOnly) {
        return;
      }

      if (this.activePointerId !== null) {
        return;
      }
      const pt = toCanvasPoint(ev);
      if (!pt) {
        return;
      }
      ev.preventDefault();
      this.hoverPoint = null;
      this.stopAnimation();
      this.stopHintPulse();
      if (this.hooks.onPointerDown) {
        this.hooks.onPointerDown();
      }
      this.activePointerId = ev.pointerId;
      if (this.canvas.setPointerCapture) {
        try {
          this.canvas.setPointerCapture(ev.pointerId);
        } catch (_) {
          // Ignore capture errors on synthetic pointers
        }
      }
      this.activeStroke = { points: [pt], status: 'neutral' };
      this.render();
    });

    this.canvas.addEventListener('pointermove', (ev) => {
      if (ev.pointerType === 'touch' && this.activeTouches.has(ev.pointerId)) {
        const entry = this.activeTouches.get(ev.pointerId);
        entry.lastX = ev.clientX;
        entry.lastY = ev.clientY;
        if (this.twoFingerGesture) {
          const move = Math.hypot(ev.clientX - entry.startX, ev.clientY - entry.startY);
          this.twoFingerGesture.maxMove = Math.max(this.twoFingerGesture.maxMove, move);
        }
      }

      // Apple Pencil Hover preview when stylus floats above the canvas.
      if (ev.pointerType === 'pen' && ev.buttons === 0 && this.activePointerId === null) {
        const hoverPt = toCanvasPoint(ev);
        if (hoverPt) {
          this.hoverPoint = hoverPt;
          this.render();
        }
        return;
      }

      if (ev.pointerId !== this.activePointerId || !this.activeStroke) {
        return;
      }
      ev.preventDefault();
      appendPointerSamples(ev);
    });

    this.canvas.addEventListener('pointerleave', (ev) => {
      if (ev.pointerType === 'pen' && this.hoverPoint !== null) {
        this.hoverPoint = null;
        this.render();
      }
    });

    const finishStroke = (ev) => {
      if (ev.pointerType === 'touch' && this.activeTouches.has(ev.pointerId)) {
        const gesture = this.twoFingerGesture;
        this.activeTouches.delete(ev.pointerId);
        if (gesture && this.activeTouches.size === 0) {
          const elapsed = performance.now() - gesture.startTime;
          this.twoFingerGesture = null;
          if (elapsed <= 280 && gesture.maxMove < 24 && this.strokes.length > 0) {
            this.undo();
            if (this.hooks.onUndoGesture) {
              this.hooks.onUndoGesture();
            }
            return;
          }
        }
      }

      if (ev.pointerId !== this.activePointerId || !this.activeStroke) {
        return;
      }
      ev.preventDefault();
      const pts = this.activeStroke.points;
      this.activeStroke = null;
      this.activePointerId = null;

      if (pts.length >= 2) {
        const strokeIndex = this.strokes.length;
        this.strokes.push({ points: pts, status: 'neutral' });
        this.render();
        if (this.hooks.onStrokeComplete) {
          this.hooks.onStrokeComplete(
            strokeIndex,
            pts.map((pt) => ({ x: Math.round(pt.x * 10) / 10, y: Math.round(pt.y * 10) / 10 })),
          );
        }
      } else {
        this.render();
      }
    };

    const cancelStroke = (ev) => {
      if (ev.pointerType === 'touch') {
        this.activeTouches.delete(ev.pointerId);
        if (this.activeTouches.size === 0) {
          this.twoFingerGesture = null;
        }
      }
      if (ev.pointerId !== this.activePointerId && !this.activeStroke) {
        return;
      }
      this.activeStroke = null;
      this.activePointerId = null;
      this.render();
    };

    this.canvas.addEventListener('pointerup', finishStroke);
    this.canvas.addEventListener('pointercancel', cancelStroke);

    this.handleThemeChange = () => {
      if (!this.canvas.isConnected) {
        window.removeEventListener('hsk:theme-changed', this.handleThemeChange);
        return;
      }
      this.cachedPalette = null;
      this.render();
    };
    window.addEventListener('hsk:theme-changed', this.handleThemeChange);

    this.handleCanvasSettingsChange = () => {
      if (!this.canvas.isConnected) {
        window.removeEventListener('hsk:canvas-settings-changed', this.handleCanvasSettingsChange);
        return;
      }
      const next = getCanvasSettings();
      this.gridStyle = next.gridStyle;
      this.colorByComponent = next.colorByComponent;
      this.cachedPalette = null;
      this.render();
    };
    window.addEventListener('hsk:canvas-settings-changed', this.handleCanvasSettingsChange);
  }

  /**
   * Resolves and caches theme-aware stroke, grid, and guide colors from CSS custom properties.
   * @returns {Record<string, string>}
   */
  getPalette() {
    if (this.cachedPalette) {
      return this.cachedPalette;
    }
    const styles = window.getComputedStyle ? window.getComputedStyle(this.canvas) : null;
    const pick = (name, fallback) => {
      const val = styles ? styles.getPropertyValue(name).trim() : '';
      return val || fallback;
    };
    this.cachedPalette = {
      grid: pick('--canvas-grid', '#e4ddd0'),
      ink: pick('--canvas-ink', '#1f1c18'),
      inkOk: pick('--canvas-ink-ok', '#17826c'),
      inkBad: pick('--canvas-ink-bad', '#b91c1c'),
      snapInk: pick('--canvas-snap-ink', '#2c3a42'),
      guide: pick('--canvas-guide', 'rgba(120, 110, 98, 0.14)'),
      guideStatic: pick('--canvas-guide-static', 'rgba(120, 110, 98, 0.25)'),
      guideDone: pick('--canvas-guide-done', 'rgba(31, 122, 76, 0.14)'),
      guideNext: pick('--canvas-guide-next', 'rgba(180, 43, 35, 0.25)'),
      guideAnim: pick('--canvas-guide-anim', 'rgba(180, 43, 35, 0.72)'),
      compColors: [
        pick('--stroke-comp-0', 'rgba(37, 99, 235, 0.42)'),
        pick('--stroke-comp-1', 'rgba(217, 119, 6, 0.45)'),
        pick('--stroke-comp-2', 'rgba(5, 150, 105, 0.42)'),
        pick('--stroke-comp-3', 'rgba(147, 51, 234, 0.42)'),
      ],
    };
    return this.cachedPalette;
  }

  /**
   * Redraws grid, ghost strokes, animation highlight, and snapped or raw user strokes.
   */
  render() {
    const ctx = this.ctx;
    const palette = this.getPalette();
    ctx.clearRect(0, 0, 1024, 1024);

    this.drawGrid(ctx, palette);
    this.drawGuidePaths(ctx, palette);

    const now = typeof performance !== 'undefined' && typeof performance.now === 'function'
      ? performance.now()
      : Date.now();
    const canRaf = typeof window !== 'undefined' && typeof window.requestAnimationFrame === 'function';
    const snapEnabled = this.getSnapStrokes();

    for (let i = 0; i < this.strokes.length; i += 1) {
      const stroke = this.strokes[i];
      const hasGlyph = Boolean(this.compiledPaths[i] || this.svgPaths[i]);
      if (stroke.status === 'ok' && snapEnabled && hasGlyph) {
        const snapAlpha = (typeof stroke.snappedAt === 'number' && canRaf)
          ? Math.min(1, Math.max(0, (now - stroke.snappedAt) / SNAP_TRANSITION_MS))
          : 1;
        if (snapAlpha < 1) {
          this.drawUserStroke(ctx, stroke.points, stroke.status, palette, 1 - snapAlpha);
        }
        this.drawSnappedGlyph(ctx, i, palette, snapAlpha);
      } else {
        this.drawUserStroke(ctx, stroke.points, stroke.status, palette, 1);
      }
    }

    if (this.hintPulse && !this.showGuide) {
      const pulseElapsed = Math.max(0, now - this.hintPulse.start);
      const pulsePhase = Math.min(1, pulseElapsed / HINT_PULSE_MS);
      const pulseAlpha = Math.sin(pulsePhase * Math.PI) * 0.72;
      const hintPath = this.compiledPaths[this.hintPulse.index]
        || (this.svgPaths[this.hintPulse.index] ? new Path2D(this.svgPaths[this.hintPulse.index]) : null);
      if (hintPath && pulseAlpha > 0.02) {
        ctx.save();
        ctx.globalAlpha = pulseAlpha;
        ctx.translate(0, 900);
        ctx.scale(1, -1);
        ctx.fillStyle = palette.guideAnim;
        ctx.fill(hintPath);
        ctx.restore();
      }
    }

    if (this.rejectFlash) {
      const elapsed = Math.max(0, now - this.rejectFlash.start);
      const flashAlpha = Math.max(0, 1 - elapsed / REJECT_FLASH_MS);
      if (flashAlpha > 0.01) {
        this.drawUserStroke(ctx, this.rejectFlash.points, 'bad', palette, flashAlpha);
      }
    }

    if (this.activeStroke) {
      this.drawUserStroke(ctx, this.activeStroke.points, 'neutral', palette, 1);
    }

    if (this.hoverPoint && !this.activeStroke) {
      ctx.save();
      ctx.strokeStyle = palette.guideAnim;
      ctx.lineWidth = 3;
      ctx.beginPath();
      ctx.arc(this.hoverPoint.x, this.hoverPoint.y, 16, 0, Math.PI * 2);
      ctx.stroke();
      ctx.restore();
    }
  }

  /**
   * Draws Mǐzìgé or Tiánzìgé character reference lines.
   * @param {CanvasRenderingContext2D} ctx
   * @param {Record<string, string>} palette
   */
  drawGrid(ctx, palette) {
    if (this.gridStyle === 'none') {
      return;
    }
    ctx.save();
    ctx.strokeStyle = palette.grid;
    ctx.lineWidth = 3;
    ctx.setLineDash([14, 12]);

    // Crosshairs
    ctx.beginPath();
    ctx.moveTo(512, 0);
    ctx.lineTo(512, 1024);
    ctx.moveTo(0, 512);
    ctx.lineTo(1024, 512);
    ctx.stroke();

    if (this.gridStyle === 'mizige') {
      ctx.beginPath();
      ctx.moveTo(0, 0);
      ctx.lineTo(1024, 1024);
      ctx.moveTo(1024, 0);
      ctx.lineTo(0, 1024);
      ctx.stroke();
    }
    ctx.restore();
  }

  /**
   * Renders a snapped Make Me a Hanzi calligraphy glyph for an accepted stroke.
   * @param {CanvasRenderingContext2D} ctx
   * @param {number} strokeIndex
   * @param {Record<string, string>} palette
   * @param {number} [alpha]
   */
  drawSnappedGlyph(ctx, strokeIndex, palette, alpha = 1) {
    const path = this.compiledPaths[strokeIndex] || (this.svgPaths[strokeIndex] ? new Path2D(this.svgPaths[strokeIndex]) : null);
    if (!path || alpha <= 0) {
      return;
    }
    ctx.save();
    ctx.globalAlpha = Math.max(0, Math.min(1, alpha));
    ctx.translate(0, 900);
    ctx.scale(1, -1);
    ctx.fillStyle = palette.snapInk;
    ctx.fill(path);
    ctx.restore();
  }

  /**
   * Renders Make Me a Hanzi ghost calligraphy shapes and active animation highlight.
   * @param {CanvasRenderingContext2D} ctx
   * @param {Record<string, string>} palette
   */
  drawGuidePaths(ctx, palette) {
    if (this.svgPaths.length === 0) {
      return;
    }
    if (this.compiledPaths.length !== this.svgPaths.length
      || this.compiledAnimationPaths.length !== this.medians.length) {
      this.compilePaths();
    }
    const resolveComponentColor = (strokeIdx) => {
      if (!this.colorByComponent || strokeIdx >= this.strokeComponents.length) {
        return null;
      }
      const compIdx = this.strokeComponents[strokeIdx];
      if (!Number.isInteger(compIdx) || compIdx < 0) {
        return null;
      }
      return palette.compColors[compIdx % palette.compColors.length];
    };
    const isSmoothInProgress = this.animatingIndex >= 0
      && this.getStrokeAnimationMode() === 'smooth'
      && this.animProgress < 1
      && Boolean(this.compiledAnimationPaths[this.animatingIndex]);
    const snapEnabled = this.getSnapStrokes();

    ctx.save();
    // Make Me a Hanzi coordinates are Y-up with baseline y=900
    ctx.translate(0, 900);
    ctx.scale(1, -1);

    if (this.showGuide) {
      for (let i = 0; i < this.svgPaths.length; i++) {
        const isAlreadySnapped = i !== this.animatingIndex
          && i < this.strokes.length
          && this.strokes[i]?.status === 'ok'
          && snapEnabled;
        if (isAlreadySnapped) {
          continue;
        }
        const path = this.compiledPaths[i] || new Path2D(this.svgPaths[i]);
        const compColor = resolveComponentColor(i);
        if (i === this.animatingIndex) {
          if (isSmoothInProgress) {
            ctx.fillStyle = i < this.strokes.length
              ? palette.guideDone
              : (compColor || palette.guide);
          } else {
            ctx.fillStyle = palette.guideAnim;
          }
        } else if (i < this.strokes.length) {
          ctx.fillStyle = palette.guideDone;
        } else if (compColor) {
          ctx.fillStyle = compColor;
        } else if (i === this.strokes.length && this.animatingIndex < 0) {
          ctx.fillStyle = palette.guideNext;
        } else {
          ctx.fillStyle = palette.guide;
        }
        ctx.fill(path);
      }
    } else if (this.animatingIndex >= 0) {
      for (let i = 0; i <= this.animatingIndex && i < this.svgPaths.length; i++) {
        const path = this.compiledPaths[i] || new Path2D(this.svgPaths[i]);
        const compColor = resolveComponentColor(i);
        if (i === this.animatingIndex) {
          if (!isSmoothInProgress) {
            ctx.fillStyle = palette.guideAnim;
            ctx.fill(path);
          }
        } else {
          ctx.fillStyle = compColor || palette.guideStatic;
          ctx.fill(path);
        }
      }
    }
    ctx.restore();

    if (isSmoothInProgress) {
      this.drawSmoothAnimatedStroke(ctx, this.animatingIndex, this.animProgress, palette);
    }
  }

  /**
   * Progressively strokes the active animation highlight along its median direction, clipped to
   * the stroke's exact Make Me a Hanzi calligraphy outline.
   * @param {CanvasRenderingContext2D} ctx
   * @param {number} strokeIndex
   * @param {number} progress
   * @param {Record<string, string>} palette
   */
  drawSmoothAnimatedStroke(ctx, strokeIndex, progress, palette) {
    const path = this.compiledPaths[strokeIndex] || new Path2D(this.svgPaths[strokeIndex]);
    const animPath = this.compiledAnimationPaths[strokeIndex];
    if (!path || !animPath || progress <= 0) {
      return;
    }
    const pts = samplePolylineToDistance(animPath, animPath.totalLength * Math.min(1, progress));
    if (pts.length < 2) {
      return;
    }
    ctx.save();
    ctx.translate(0, 900);
    ctx.scale(1, -1);
    ctx.clip(path);
    ctx.scale(1, -1);
    ctx.translate(0, -900);

    ctx.strokeStyle = palette.guideAnim;
    ctx.lineWidth = 200;
    ctx.lineCap = 'butt';
    ctx.lineJoin = 'round';
    ctx.beginPath();
    ctx.moveTo(pts[0].x, pts[0].y);
    for (let j = 1; j < pts.length; j += 1) {
      ctx.lineTo(pts[j].x, pts[j].y);
    }
    ctx.stroke();
    ctx.restore();
  }

  /**
   * Renders a user-drawn polyline with quadratic midpoint smoothing and refined pressure-sensitive width.
   * @param {CanvasRenderingContext2D} ctx
   * @param {Array<{x:number,y:number,p:number}>} points
   * @param {'neutral'|'ok'|'bad'} status
   * @param {Record<string, string>} palette
   * @param {number} [alpha]
   */
  drawUserStroke(ctx, points, status, palette = this.getPalette(), alpha = 1) {
    if (points.length < 2 || alpha <= 0) {
      return;
    }
    const thin = this.getThinStylusInk();
    ctx.save();
    ctx.globalAlpha = Math.max(0, Math.min(1, alpha));
    ctx.lineCap = 'round';
    ctx.lineJoin = 'round';
    ctx.strokeStyle = status === 'ok' ? palette.inkOk : status === 'bad' ? palette.inkBad : palette.ink;

    if (points.length === 2) {
      const p0 = points[0];
      const p1 = points[1];
      const pressure = p1.p || p0.p || 0.5;
      ctx.lineWidth = thin ? 7 + pressure * 12 : 12 + pressure * 14;
      ctx.beginPath();
      ctx.moveTo(p0.x, p0.y);
      ctx.lineTo(p1.x, p1.y);
      ctx.stroke();
      ctx.restore();
      return;
    }

    let prevMid = {
      x: (points[0].x + points[1].x) / 2,
      y: (points[0].y + points[1].y) / 2,
    };
    ctx.lineWidth = thin ? 7 + (points[0].p || 0.5) * 12 : 12 + (points[0].p || 0.5) * 14;
    ctx.beginPath();
    ctx.moveTo(points[0].x, points[0].y);
    ctx.lineTo(prevMid.x, prevMid.y);
    ctx.stroke();

    for (let i = 1; i < points.length - 1; i += 1) {
      const curr = points[i];
      const next = points[i + 1];
      const mid = {
        x: (curr.x + next.x) / 2,
        y: (curr.y + next.y) / 2,
      };
      const pressure = curr.p || 0.5;
      ctx.lineWidth = thin ? 7 + pressure * 12 : 12 + pressure * 14;
      ctx.beginPath();
      ctx.moveTo(prevMid.x, prevMid.y);
      ctx.quadraticCurveTo(curr.x, curr.y, mid.x, mid.y);
      ctx.stroke();
      prevMid = mid;
    }

    const last = points[points.length - 1];
    const lastPressure = last.p || 0.5;
    ctx.lineWidth = thin ? 7 + lastPressure * 12 : 12 + lastPressure * 14;
    ctx.beginPath();
    ctx.moveTo(prevMid.x, prevMid.y);
    ctx.lineTo(last.x, last.y);
    ctx.stroke();
    ctx.restore();
  }
}
