const INSTANT_ANIMATION_MODES = new Set(['instant', 'step', 'discrete']);
const STROKE_HOLD_MS = 160;
const FALLBACK_STROKE_HOLD_MS = 650;

let defaultStrokeAnimationMode = 'smooth';
let configLoadPromise = null;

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
 * Returns the currently cached default stroke animation mode.
 * @returns {'smooth' | 'instant'}
 */
export function getDefaultStrokeAnimationMode() {
  return defaultStrokeAnimationMode;
}

/**
 * Updates the default stroke animation mode used by HanziCanvas instances without an override.
 * @param {string | null | undefined} mode
 */
export function setDefaultStrokeAnimationMode(mode) {
  defaultStrokeAnimationMode = normalizeStrokeAnimationMode(mode);
}

/**
 * Loads server handwriting configuration once (unless forced) and caches the default animation mode.
 * @param {boolean} [force]
 * @returns {Promise<'smooth' | 'instant'>}
 */
export function loadHandwritingConfig(force = false) {
  if (!force && configLoadPromise) {
    return configLoadPromise;
  }
  if (typeof fetch !== 'function') {
    return Promise.resolve(defaultStrokeAnimationMode);
  }
  configLoadPromise = fetch('/api/handwriting/config', { credentials: 'same-origin' })
    .then(async (res) => {
      if (!res.ok) {
        return defaultStrokeAnimationMode;
      }
      const data = await res.json();
      if (data && typeof data.strokeAnimationMode === 'string') {
        defaultStrokeAnimationMode = normalizeStrokeAnimationMode(data.strokeAnimationMode);
      } else if (data && data.smoothStrokeAnimation === false) {
        defaultStrokeAnimationMode = 'instant';
      } else if (data && data.smoothStrokeAnimation === true) {
        defaultStrokeAnimationMode = 'smooth';
      }
      return defaultStrokeAnimationMode;
    })
    .catch(() => defaultStrokeAnimationMode);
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
   *   strokeAnimationMode?: 'smooth' | 'instant'
   * }} [hooks]
   */
  constructor(canvas, hooks = {}) {
    this.canvas = canvas;
    this.ctx = canvas.getContext('2d');
    this.hooks = hooks;

    this.gridStyle = 'mizige'; // 'mizige' | 'tianzige' | 'none'
    this.showGuide = true;
    this.svgPaths = [];
    this.compiledPaths = [];
    this.medians = [];
    this.compiledAnimationPaths = [];
    this.strokeComponents = [];
    this.colorByComponent = false;
    this.cachedPalette = null;
    this.strokeAnimationModeOverride = hooks.strokeAnimationMode
      ? normalizeStrokeAnimationMode(hooks.strokeAnimationMode)
      : null;

    this.strokes = []; // Array of { points: [{x, y, p}], status: 'neutral'|'ok'|'bad' }
    this.activeStroke = null;
    this.activePointerId = null;
    this.animatingIndex = -1;
    this.animProgress = 1;
    this.animTimer = null;
    this.animFrameId = null;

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
    return this.strokeAnimationModeOverride || defaultStrokeAnimationMode;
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
   * Cycles between Mi-zi-ge, Tian-zi-ge, and blank practice grids.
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
    this.render();
    return this.gridStyle;
  }

  /**
   * Clears all user-drawn strokes.
   */
  clear() {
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
   * Marks a stroke index with validation status ('ok' | 'bad' | 'neutral').
   * @param {number} index
   * @param {'ok'|'bad'|'neutral'} status
   */
  setStrokeStatus(index, status) {
    if (this.strokes[index]) {
      this.strokes[index].status = status;
      this.render();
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
    if (this.handleThemeChange) {
      window.removeEventListener('hsk:theme-changed', this.handleThemeChange);
    }
  }

  /**
   * Binds Pointer Events with touch-action suppression for iPad & iPhone Safari.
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

    this.canvas.addEventListener('pointerdown', (ev) => {
      if (this.activePointerId !== null) {
        return;
      }
      const pt = toCanvasPoint(ev);
      if (!pt) {
        return;
      }
      ev.preventDefault();
      this.stopAnimation();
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
      if (ev.pointerId !== this.activePointerId || !this.activeStroke) {
        return;
      }
      const pt = toCanvasPoint(ev);
      if (!pt) {
        return;
      }
      ev.preventDefault();
      const pts = this.activeStroke.points;
      const last = pts[pts.length - 1];
      if (Math.hypot(pt.x - last.x, pt.y - last.y) >= 4) {
        pts.push(pt);
        this.render();
      }
    });

    const finishStroke = (ev) => {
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
      inkOk: pick('--canvas-ink-ok', '#1f7a4c'),
      inkBad: pick('--canvas-ink-bad', '#b91c1c'),
      guide: pick('--canvas-guide', 'rgba(120, 110, 98, 0.14)'),
      guideStatic: pick('--canvas-guide-static', 'rgba(120, 110, 98, 0.25)'),
      guideDone: pick('--canvas-guide-done', 'rgba(31, 122, 76, 0.14)'),
      guideNext: pick('--canvas-guide-next', 'rgba(180, 43, 35, 0.25)'),
      guideAnim: pick('--canvas-guide-anim', 'rgba(180, 43, 35, 0.72)'),
      dot: pick('--canvas-dot', '#b42b23'),
      dotText: pick('--canvas-dot-text', '#ffffff'),
      dir: pick('--canvas-dir', 'rgba(180, 43, 35, 0.55)'),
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
   * Redraws grid, ghost strokes, animation highlight, and user ink strokes.
   */
  render() {
    const ctx = this.ctx;
    const palette = this.getPalette();
    ctx.clearRect(0, 0, 1024, 1024);

    this.drawGrid(ctx, palette);
    this.drawGuidePaths(ctx, palette);

    for (const stroke of this.strokes) {
      this.drawUserStroke(ctx, stroke.points, stroke.status, palette);
    }
    if (this.activeStroke) {
      this.drawUserStroke(ctx, this.activeStroke.points, 'neutral', palette);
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
   * Renders Make Me a Hanzi ghost calligraphy shapes and next-stroke cue.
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

    ctx.save();
    // Make Me a Hanzi coordinates are Y-up with baseline y=900
    ctx.translate(0, 900);
    ctx.scale(1, -1);

    if (this.showGuide) {
      for (let i = 0; i < this.svgPaths.length; i++) {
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

    // Draw stroke start dot for next expected stroke in Guided mode
    const nextIdx = this.animatingIndex >= 0 ? this.animatingIndex : this.strokes.length;
    if ((this.showGuide || this.animatingIndex >= 0) && this.medians[nextIdx]?.length >= 2) {
      const start = this.medians[nextIdx][0];
      const nextPt = this.medians[nextIdx][1];
      ctx.save();
      ctx.fillStyle = palette.dot;
      ctx.beginPath();
      ctx.arc(start.x, start.y, 16, 0, Math.PI * 2);
      ctx.fill();

      ctx.fillStyle = palette.dotText;
      ctx.font = 'bold 18px sans-serif';
      ctx.textAlign = 'center';
      ctx.textBaseline = 'middle';
      ctx.fillText(String(nextIdx + 1), start.x, start.y + 1);

      // Subtle direction indicator
      ctx.strokeStyle = palette.dir;
      ctx.lineWidth = 6;
      ctx.beginPath();
      ctx.moveTo(start.x, start.y);
      ctx.lineTo(nextPt.x, nextPt.y);
      ctx.stroke();
      ctx.restore();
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
   * Renders a user-drawn polyline with pressure-sensitive thickness.
   * @param {CanvasRenderingContext2D} ctx
   * @param {Array<{x:number,y:number,p:number}>} points
   * @param {'neutral'|'ok'|'bad'} status
   * @param {Record<string, string>} palette
   */
  drawUserStroke(ctx, points, status, palette = this.getPalette()) {
    if (points.length < 2) {
      return;
    }
    ctx.save();
    ctx.lineCap = 'round';
    ctx.lineJoin = 'round';
    ctx.strokeStyle = status === 'ok' ? palette.inkOk : status === 'bad' ? palette.inkBad : palette.ink;

    for (let i = 1; i < points.length; i++) {
      const prev = points[i - 1];
      const curr = points[i];
      const pressure = curr.p || 0.5;
      ctx.lineWidth = 18 + pressure * 24;
      ctx.beginPath();
      ctx.moveTo(prev.x, prev.y);
      ctx.lineTo(curr.x, curr.y);
      ctx.stroke();
    }
    ctx.restore();
  }
}
