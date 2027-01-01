import { apiRequest } from './api.js';
import { createCanvasSettingsButton } from './canvas-settings.js';
import { HanziCanvas, getCanvasSettings } from './canvas.js';
import { playPassChime, playRejectThud, playStrokeSnap } from './sfx.js';

const AUTO_ADVANCE_STORAGE_KEY = 'hsk-hw-auto-advance-ms';
const AUTO_ADVANCE_PRESETS = [0, 800, 1400];
const RESAMPLE_POINTS = 24;
const FREEHAND_MAX_MEAN_DIST = 235;
const MAX_ENDPOINT_DIST = 275;
const MIN_LEN_RATIO = 0.35;
const MAX_LEN_RATIO = 2.45;

/**
 * Computes Euclidean distance between two points.
 * @param {{x: number, y: number}} a
 * @param {{x: number, y: number}} b
 * @returns {number}
 */
function ptDist(a, b) {
  return Math.hypot(a.x - b.x, a.y - b.y);
}

/**
 * Computes total arc length of a polyline.
 * @param {Array<{x: number, y: number}>} pts
 * @returns {number}
 */
function polylineLen(pts) {
  let len = 0;
  for (let i = 1; i < pts.length; i++) {
    len += ptDist(pts[i - 1], pts[i]);
  }
  return len;
}

/**
 * Resamples a polyline into equidistant points.
 * @param {Array<{x: number, y: number}>} raw
 * @param {number} count
 * @returns {Array<{x: number, y: number}>}
 */
function resamplePolyline(raw, count) {
  const total = polylineLen(raw);
  if (total < 1e-6) {
    return Array.from({ length: count }, () => ({ x: raw[0].x, y: raw[0].y }));
  }
  const step = total / (count - 1);
  const src = raw.map((p) => ({ x: p.x, y: p.y }));
  const dst = [src[0]];
  let acc = 0;
  let i = 1;
  while (i < src.length && dst.length < count) {
    const prev = src[i - 1];
    const curr = src[i];
    const seg = ptDist(prev, curr);
    if (acc + seg >= step && seg > 1e-6) {
      const r = (step - acc) / seg;
      const interp = { x: prev.x + r * (curr.x - prev.x), y: prev.y + r * (curr.y - prev.y) };
      dst.push(interp);
      src[i - 1] = interp;
      acc = 0;
    } else {
      acc += seg;
      i += 1;
    }
  }
  while (dst.length < count) {
    dst.push(src[src.length - 1]);
  }
  return dst;
}

/**
 * Computes cosine similarity between two directed segments.
 * @param {{x: number, y: number}} a0
 * @param {{x: number, y: number}} a1
 * @param {{x: number, y: number}} b0
 * @param {{x: number, y: number}} b1
 * @returns {number}
 */
function dirCosine(a0, a1, b0, b1) {
  const ax = a1.x - a0.x;
  const ay = a1.y - a0.y;
  const bx = b1.x - b0.x;
  const by = b1.y - b0.y;
  const mag = Math.hypot(ax, ay) * Math.hypot(bx, by);
  if (mag < 1e-6) return 1;
  return (ax * bx + ay * by) / mag;
}

/**
 * Finds the dominant turning-point vertex index for bent/hooked strokes.
 * @param {Array<{x: number, y: number}>} pts
 * @returns {number}
 */
function findCornerIndex(pts) {
  if (pts.length < 8) return -1;
  let minCos = 0.82;
  let best = -1;
  for (let i = 3; i <= pts.length - 4; i++) {
    const cos = dirCosine(pts[i - 2], pts[i], pts[i], pts[i + 2]);
    if (cos < minCos) {
      minCos = cos;
      best = i;
    }
  }
  return best;
}

/**
 * Mirrors StrictStrokeMatcher client-side for zero-latency Skritter-style live per-stroke feedback.
 * @param {Array<{x: number, y: number}>} rawUser
 * @param {Array<{x: number, y: number}>} rawCanon
 * @returns {{ matched: boolean, reason: string }}
 */
function matchSingleStrokeClient(rawUser, rawCanon) {
  if (!rawUser || rawUser.length < 2 || !rawCanon || rawCanon.length < 2) {
    return { matched: false, reason: 'too_short' };
  }
  const cLen = polylineLen(rawCanon);
  if (cLen < 1) return { matched: false, reason: 'invalid' };
  const ratio = polylineLen(rawUser) / cLen;
  if (ratio < MIN_LEN_RATIO || ratio > MAX_LEN_RATIO) {
    return { matched: false, reason: 'wrong_length' };
  }
  const user = resamplePolyline(rawUser, RESAMPLE_POINTS);
  const canon = resamplePolyline(rawCanon, RESAMPLE_POINTS);
  const endToEnd = ptDist(canon[0], canon[canon.length - 1]);
  if (endToEnd > 40 && dirCosine(user[0], user[user.length - 1], canon[0], canon[canon.length - 1]) < 0.28) {
    return { matched: false, reason: 'wrong_direction' };
  }
  const cCorner = findCornerIndex(canon);
  const uCorner = findCornerIndex(user);
  const splitC = cCorner >= 0 ? cCorner : Math.floor(RESAMPLE_POINTS / 2);
  const splitU = cCorner >= 0 ? (uCorner >= 0 ? uCorner : splitC) : Math.floor(RESAMPLE_POINTS / 2);
  const cos1 = dirCosine(user[0], user[splitU], canon[0], canon[splitC]);
  const cos2 = dirCosine(user[splitU], user[user.length - 1], canon[splitC], canon[canon.length - 1]);
  if (cos1 < -0.15 || cos2 < -0.15) {
    return { matched: false, reason: 'wrong_direction' };
  }
  let sum = 0;
  for (let i = 0; i < RESAMPLE_POINTS; i++) {
    sum += ptDist(user[i], canon[i]);
  }
  const meanDist = sum / RESAMPLE_POINTS;
  const startDist = ptDist(user[0], canon[0]);
  const endDist = ptDist(user[user.length - 1], canon[canon.length - 1]);
  if (meanDist > FREEHAND_MAX_MEAN_DIST || startDist > MAX_ENDPOINT_DIST || endDist > MAX_ENDPOINT_DIST) {
    return { matched: false, reason: 'wrong_position' };
  }
  return { matched: true, reason: 'ok' };
}

/**
 * Reads the persisted iPad palm/stylus auto-advance delay in milliseconds.
 * @returns {number}
 */
export function getAutoAdvanceDelayMs() {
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
 * Cycles the auto-advance delay preset (Off -> 0.8s -> 1.4s -> Off) and notifies listeners.
 * @returns {number}
 */
export function cycleAutoAdvanceDelayMs() {
  const current = getAutoAdvanceDelayMs();
  const idx = AUTO_ADVANCE_PRESETS.indexOf(current);
  const next = AUTO_ADVANCE_PRESETS[(idx + 1) % AUTO_ADVANCE_PRESETS.length];
  try {
    window.localStorage.setItem(AUTO_ADVANCE_STORAGE_KEY, String(next));
  } catch {
    // Ignore storage access errors.
  }
  window.dispatchEvent(new CustomEvent('hsk:auto-advance-changed', { detail: { delayMs: next } }));
  return next;
}

/**
 * Formats the auto-advance button label for display.
 * @param {number} delayMs
 * @returns {string}
 */
export function formatAutoAdvanceLabel(delayMs) {
  if (!delayMs || delayMs <= 0) {
    return 'Auto-advance: Off';
  }
  return `Auto-advance: ${(delayMs / 1000).toFixed(1)}s`;
}

/**
 * Creates a touch-friendly button toggling the iPad palm/stylus auto-advance delay.
 * @param {Function} el
 * @returns {HTMLButtonElement}
 */
export function createAutoAdvanceToggle(el) {
  const btn = el('button', {
    type: 'button',
    className: 'btn secondary small auto-advance-toggle',
    title: 'Auto-advance delay after passing a character (helps avoid iPad palm/stylus smudges)',
  });

  const sync = () => {
    const delayMs = getAutoAdvanceDelayMs();
    btn.textContent = formatAutoAdvanceLabel(delayMs);
    btn.classList.toggle('is-on', delayMs > 0);
    btn.setAttribute('aria-pressed', delayMs > 0 ? 'true' : 'false');
  };

  const handleChanged = () => {
    if (!btn.isConnected) {
      window.removeEventListener('hsk:auto-advance-changed', handleChanged);
      return;
    }
    sync();
  };

  btn.addEventListener('click', () => {
    cycleAutoAdvanceDelayMs();
    sync();
  });

  window.addEventListener('hsk:auto-advance-changed', handleChanged);
  sync();
  return btn;
}

/**
 * Creates a multi-character strict stroke-order writer component supporting both
 * flashcard per-character verification ('verify') and quiz multi-character stroke capture ('capture').
 * @param {Function} el
 * @param {{
 *   mode: 'verify' | 'capture',
 *   characters?: string[],
 *   characterCount?: number,
 *   maskCharacters?: boolean,
 *   compact?: boolean,
 *   initialStrokes?: Array<Array<Array<{x: number, y: number}>>> | null,
 *   submitLabel?: string,
 *   onProgressChange?: (summary: { passedCount: number, totalCount: number, allPassed: boolean, averageScore: number, attempts: number, anyFailed: boolean }) => void,
 *   onAllPassedAutoAdvance?: () => void,
 *   onSubmit?: (characterStrokes: Array<Array<Array<{x: number, y: number}>>>) => void
 * }} options
 * @returns {{
 *   element: HTMLElement,
 *   revealAll?: () => void,
 *   dispose: () => void,
 *   getSummary?: () => object,
 *   getCharacterStrokes?: () => Array<Array<Array<{x: number, y: number}>>>,
 *   isDirty?: () => boolean
 * }}
 */
export function createMultiCharWriter(el, options) {
  const mode = options.mode || 'verify';
  if (mode === 'capture') {
    return createCaptureWriter(el, options);
  }
  return createVerifyWriter(el, options);
}

function createVerifyWriter(el, options) {
  const chars = Array.isArray(options.characters) ? options.characters : [];
  const totalCount = chars.length;
  const maskCharacters = options.maskCharacters !== false;
  const compact = options.compact !== false;

  const slots = chars.map((ch) => ({
    char: ch,
    strokes: [],
    status: 'neutral',
    passed: false,
    failed: false,
    score: 0,
    attempts: 0,
    summary: '',
  }));

  let activeIndex = 0;
  let revealed = !maskCharacters;
  let autoAdvanceTimer = null;
  let disposed = false;
  let consecutiveMisses = 0;
  let liveCheckInFlight = false;
  const charDataCache = new Map();

  const root = el('div', { className: 'multi-char-writer' });
  const stepper = el('div', { className: 'char-stepper' });
  const statusLine = el('div', { className: 'char-step-status muted' });
  const frameClass = compact
    ? 'canvas-frame multi-char-canvas-frame-compact'
    : 'canvas-frame multi-char-canvas-frame';
  const canvasEl = el('canvas', { width: 1024, height: 1024 });
  const canvasFrame = el('div', { className: frameClass }, [canvasEl]);
  const feedbackEl = el('div', { className: 'feedback-banner', 'aria-live': 'polite' });

  const clearAutoAdvance = () => {
    if (autoAdvanceTimer !== null) {
      window.clearTimeout(autoAdvanceTimer);
      autoAdvanceTimer = null;
    }
  };

  let handleLiveStroke = null;
  const canvas = new HanziCanvas(canvasEl, {
    onPointerDown: () => clearAutoAdvance(),
    onStrokeComplete: (strokeIdx, points) => {
      if (handleLiveStroke) {
        handleLiveStroke(strokeIdx, points);
      }
    },
  });
  canvas.setShowGuide(revealed);

  const setFeedback = (type, msg) => {
    feedbackEl.className = type ? `feedback-banner ${type}` : 'feedback-banner';
    feedbackEl.textContent = msg || '';
  };

  const ensureCharData = async (ch) => {
    if (!ch) return null;
    if (charDataCache.has(ch)) {
      return charDataCache.get(ch);
    }
    try {
      const data = await apiRequest(`/api/handwriting/character?char=${encodeURIComponent(ch)}`);
      charDataCache.set(ch, data);
      return data;
    } catch {
      return null;
    }
  };

  const computeSummary = () => {
    let passedCount = 0;
    let scoreSum = 0;
    let attempts = 0;
    let anyFailed = false;
    for (const s of slots) {
      if (s.passed) {
        passedCount += 1;
        scoreSum += s.score;
      }
      if (s.failed && !s.passed) {
        anyFailed = true;
      }
      attempts += s.attempts;
    }
    const averageScore = passedCount > 0 ? scoreSum / passedCount : 0;
    return {
      passedCount,
      totalCount,
      allPassed: totalCount > 0 && passedCount === totalCount,
      averageScore,
      attempts,
      anyFailed,
    };
  };

  const formatGridLabel = (style) => (style === 'mizige' ? 'Grid: 米' : style === 'tianzige' ? 'Grid: 田' : 'Grid: Off');
  const gridBtn = el('button', { type: 'button', className: 'btn secondary small' }, [formatGridLabel(getCanvasSettings().gridStyle)]);
  gridBtn.addEventListener('click', () => {
    const style = canvas.cycleGrid();
    gridBtn.textContent = formatGridLabel(style);
  });
  const syncGridBtn = () => {
    if (!gridBtn.isConnected) {
      window.removeEventListener('hsk:canvas-settings-changed', syncGridBtn);
      return;
    }
    gridBtn.textContent = formatGridLabel(getCanvasSettings().gridStyle);
  };
  window.addEventListener('hsk:canvas-settings-changed', syncGridBtn);

  const animateBtn = el('button', {
    type: 'button',
    className: `btn secondary small${revealed ? '' : ' hidden'}`,
    onClick: async () => {
      clearAutoAdvance();
      const slot = slots[activeIndex];
      if (!slot) return;
      const data = await ensureCharData(slot.char);
      if (disposed || !data) return;
      canvas.setCharacterGeometry(data);
      canvas.playStrokeOrderAnimation();
    },
  }, ['Animate']);

  const prevBtn = totalCount > 1
    ? el('button', {
      type: 'button',
      className: 'btn secondary small',
      onClick: () => {
        clearAutoAdvance();
        if (activeIndex > 0) {
          selectSlot(activeIndex - 1);
        }
      },
    }, ['← Prev'])
    : null;

  const nextBtn = totalCount > 1
    ? el('button', {
      type: 'button',
      className: 'btn secondary small',
      onClick: () => {
        clearAutoAdvance();
        if (activeIndex + 1 < totalCount) {
          selectSlot(activeIndex + 1);
        }
      },
    }, ['Next Char →'])
    : null;

  const renderStepper = () => {
    while (stepper.firstChild) {
      stepper.removeChild(stepper.firstChild);
    }
    slots.forEach((slot, idx) => {
      const showChar = revealed || slot.passed;
      const chipCls = ['char-step-chip'];
      if (idx === activeIndex) chipCls.push('active');
      if (slot.passed) chipCls.push('passed');
      else if (slot.failed) chipCls.push('failed');

      const labelNode = showChar
        ? el('span', { lang: 'zh-Hans' }, [slot.char])
        : el('span', {}, [String(idx + 1)]);
      const badgeText = slot.passed ? '✓' : slot.failed ? '✗' : '';
      const chip = el('button', {
        type: 'button',
        className: chipCls.join(' '),
        'aria-label': `Character ${idx + 1} of ${totalCount}`,
        onClick: () => {
          clearAutoAdvance();
          selectSlot(idx);
        },
      }, [
        labelNode,
        badgeText ? el('span', { className: 'char-step-badge' }, [badgeText]) : null,
      ]);
      stepper.appendChild(chip);
    });

    const summary = computeSummary();
    const activeSlot = slots[activeIndex];
    const cached = activeSlot ? charDataCache.get(activeSlot.char) : null;
    const strokeInfo = (revealed || activeSlot?.passed) && cached?.strokeCount
      ? ` · ${cached.strokeCount} strokes`
      : '';
    statusLine.textContent = `Character ${activeIndex + 1} of ${totalCount} · Passed ${summary.passedCount} / ${totalCount}${strokeInfo}`;

    if (prevBtn) {
      prevBtn.disabled = activeIndex <= 0;
    }
    if (nextBtn) {
      nextBtn.disabled = activeIndex >= totalCount - 1;
    }
  };

  const saveCurrentStrokes = () => {
    if (slots[activeIndex]) {
      slots[activeIndex].strokes = canvas.getCanonicalStrokes();
    }
  };

  const selectSlot = async (idx) => {
    if (idx < 0 || idx >= totalCount || disposed) return;
    saveCurrentStrokes();
    consecutiveMisses = 0;
    activeIndex = idx;
    const slot = slots[activeIndex];
    canvas.stopAnimation();
    canvas.stopHintPulse();
    canvas.setStrokes(slot.strokes, slot.status);
    canvas.setShowGuide(revealed);
    const data = await ensureCharData(slot.char);
    if (!disposed && data && activeIndex === idx) {
      canvas.setCharacterGeometry(data);
      canvas.setShowGuide(revealed);
    }
    renderStepper();
    if (slot.passed) {
      setFeedback('ok', `Character ${idx + 1} passed (${Math.round(slot.score * 100)}%).`);
    } else if (slot.failed && slot.summary) {
      setFeedback('bad', slot.summary);
    } else {
      setFeedback('', '');
    }
  };

  const findNextUnpassedIndex = () => {
    for (let i = activeIndex + 1; i < totalCount; i++) {
      if (!slots[i].passed) return i;
    }
    for (let i = 0; i < activeIndex; i++) {
      if (!slots[i].passed) return i;
    }
    return -1;
  };

  const checkCurrentChar = async () => {
    clearAutoAdvance();
    const slot = slots[activeIndex];
    if (!slot) return;
    const strokes = canvas.getCanonicalStrokes();
    if (strokes.length === 0) {
      setFeedback('bad', 'Draw the character on the pad first.');
      return;
    }
    slot.strokes = strokes;
    try {
      const res = await apiRequest('/api/handwriting/evaluate', {
        method: 'POST',
        body: JSON.stringify({
          character: slot.char,
          mode: 'freehand',
          strokes,
        }),
      });
      if (disposed) return;

      if ((res.passed || revealed) && canvas.svgPaths.length === 0) {
        const data = await ensureCharData(slot.char);
        if (!disposed && data && activeIndex === slots.indexOf(slot)) {
          canvas.setCharacterGeometry(data);
        }
      }

      for (const fb of (res.strokeResults || [])) {
        canvas.setStrokeStatus(fb.strokeIndex, fb.matched ? 'ok' : 'bad');
      }
      slot.attempts += 1;
      slot.passed = Boolean(res.passed);
      slot.failed = !res.passed;
      slot.status = res.passed ? 'ok' : 'bad';
      slot.score = res.overallScore || 0;
      slot.summary = res.feedbackSummary || '';

      renderStepper();
      const summary = computeSummary();
      if (options.onProgressChange) {
        options.onProgressChange(summary);
      }

      if (res.passed) {
        playPassChime();
        const pct = Math.round((res.overallScore || 0) * 100);
        const delayMs = getAutoAdvanceDelayMs();
        const nextUnpassed = findNextUnpassedIndex();
        if (nextUnpassed >= 0) {
          if (delayMs > 0) {
            setFeedback('ok', `✓ Passed (${pct}%) — moving to char ${nextUnpassed + 1} in ${(delayMs / 1000).toFixed(1)}s…`);
            autoAdvanceTimer = window.setTimeout(() => {
              autoAdvanceTimer = null;
              if (!disposed) {
                selectSlot(nextUnpassed);
              }
            }, delayMs);
          } else {
            setFeedback('ok', `✓ Passed (${pct}%)! Tap Next Char → to continue.`);
          }
        } else {
          const avgPct = Math.round(summary.averageScore * 100);
          setFeedback('ok', `✓ All ${totalCount}/${totalCount} characters passed strict stroke order! (Avg ${avgPct}%)`);
          if (delayMs > 0 && options.onAllPassedAutoAdvance) {
            autoAdvanceTimer = window.setTimeout(() => {
              autoAdvanceTimer = null;
              if (!disposed) {
                options.onAllPassedAutoAdvance();
              }
            }, delayMs);
          }
        }
      } else {
        playRejectThud();
        setFeedback('bad', res.feedbackSummary || 'Stroke order did not match.');
      }
    } catch (err) {
      setFeedback('bad', err.message);
    } finally {
      liveCheckInFlight = false;
    }
  };

  handleLiveStroke = async (strokeIdx, points) => {
    if (disposed || liveCheckInFlight) return;
    if (!getCanvasSettings().liveStrokeRecognition) {
      return;
    }
    const slot = slots[activeIndex];
    if (!slot || slot.passed) return;
    const data = await ensureCharData(slot.char);
    if (disposed || !data || !Array.isArray(data.medians) || activeIndex !== slots.indexOf(slot)) {
      return;
    }
    if (canvas.svgPaths.length === 0) {
      canvas.setCharacterGeometry(data);
    }
    if (strokeIdx >= data.medians.length) {
      canvas.flashRejectLastStroke();
      playRejectThud();
      return;
    }
    const res = matchSingleStrokeClient(points, data.medians[strokeIdx]);
    if (res.matched) {
      consecutiveMisses = 0;
      canvas.setStrokeStatus(strokeIdx, 'ok');
      playStrokeSnap();
      slot.strokes = canvas.getCanonicalStrokes();
      if (canvas.getStrokeCount() === data.medians.length) {
        liveCheckInFlight = true;
        checkCurrentChar();
      } else {
        setFeedback('ok', `Stroke ${strokeIdx + 1}/${data.medians.length} matched.`);
      }
    } else {
      consecutiveMisses += 1;
      canvas.flashRejectLastStroke();
      playRejectThud();
      if (consecutiveMisses >= 3) {
        canvas.pulseStrokeHint(strokeIdx);
        setFeedback('bad', `Hint shown for stroke ${strokeIdx + 1}. Try drawing along the pulsed guide.`);
      } else {
        const hint = res.reason === 'wrong_direction'
          ? 'wrong direction or out of order'
          : res.reason === 'wrong_length'
            ? 'stroke length mismatch'
            : 'did not match expected position';
        setFeedback('bad', `Stroke ${strokeIdx + 1}: ${hint}. (${consecutiveMisses}/3 before hint)`);
      }
    }
  };

  const settingsBtn = createCanvasSettingsButton(el);
  settingsBtn.classList.add('small');

  const actions = el('div', { className: 'hw-actions' }, [
    el('button', {
      type: 'button',
      className: 'btn secondary small',
      onClick: () => {
        clearAutoAdvance();
        canvas.undo();
        if (slots[activeIndex]) {
          slots[activeIndex].strokes = canvas.getCanonicalStrokes();
          slots[activeIndex].status = 'neutral';
        }
      },
    }, ['Undo']),
    el('button', {
      type: 'button',
      className: 'btn secondary small',
      onClick: () => {
        clearAutoAdvance();
        consecutiveMisses = 0;
        canvas.clear();
        if (slots[activeIndex]) {
          slots[activeIndex].strokes = [];
          slots[activeIndex].status = 'neutral';
        }
        setFeedback('', '');
      },
    }, ['Clear']),
    gridBtn,
    animateBtn,
    prevBtn,
    el('button', {
      type: 'button',
      className: 'btn primary small',
      onClick: checkCurrentChar,
    }, ['Check Char']),
    nextBtn,
    createAutoAdvanceToggle(el),
    settingsBtn,
  ]);

  if (totalCount > 1) {
    root.appendChild(stepper);
  }
  root.appendChild(statusLine);
  root.appendChild(canvasFrame);
  root.appendChild(actions);
  root.appendChild(feedbackEl);

  renderStepper();
  if (slots[0]) {
    ensureCharData(slots[0].char).then((data) => {
      if (!disposed && data && activeIndex === 0) {
        // Preload geometry even when showGuide is false so live snapping & hint pulses work offline.
        canvas.setCharacterGeometry(data);
        canvas.setShowGuide(revealed);
        renderStepper();
      }
    });
  }

  return {
    element: root,
    revealAll: async () => {
      if (revealed || disposed) return;
      clearAutoAdvance();
      revealed = true;
      animateBtn.classList.remove('hidden');
      renderStepper();
      const slot = slots[activeIndex];
      if (slot) {
        const data = await ensureCharData(slot.char);
        if (!disposed && data) {
          canvas.setCharacterGeometry(data);
          canvas.setShowGuide(true);
          renderStepper();
        }
      }
    },
    getSummary: computeSummary,
    dispose: () => {
      disposed = true;
      clearAutoAdvance();
      canvas.dispose();
    },
  };
}

function createCaptureWriter(el, options) {
  const chars = Array.isArray(options.characters) ? options.characters : [];
  const totalCount = Math.max(1, options.characterCount || chars.length || 1);
  const maskCharacters = Boolean(options.maskCharacters);
  const compact = Boolean(options.compact);

  const savedStrokes = Array.from({ length: totalCount }, (_, i) => {
    const slot = Array.isArray(options.initialStrokes) ? options.initialStrokes[i] : null;
    if (!Array.isArray(slot)) {
      return [];
    }
    return slot
      .filter((stroke) => Array.isArray(stroke) && stroke.length >= 2)
      .map((stroke) => stroke.map((pt) => ({ x: pt.x, y: pt.y })));
  });
  let activeIndex = 0;
  let dirty = false;
  let disposed = false;

  const root = el('div', { className: 'multi-char-writer' });
  const stepper = el('div', { className: 'char-stepper' });
  const statusLine = el('div', { className: 'char-step-status muted' });
  const frameClass = compact
    ? 'canvas-frame multi-char-canvas-frame-compact'
    : 'canvas-frame multi-char-canvas-frame';
  const canvasEl = el('canvas', { width: 1024, height: 1024 });
  const canvasFrame = el('div', { className: frameClass }, [canvasEl]);

  const prevBtn = totalCount > 1
    ? el('button', {
      type: 'button',
      className: 'btn secondary',
      onClick: () => {
        if (activeIndex > 0) {
          switchSlot(activeIndex - 1);
        }
      },
    }, ['← Prev Char'])
    : null;

  const nextBtn = totalCount > 1
    ? el('button', {
      type: 'button',
      className: 'btn primary',
      onClick: () => {
        if (activeIndex + 1 < totalCount) {
          switchSlot(activeIndex + 1);
        }
      },
    }, ['Next Char →'])
    : null;

  const submitBtn = el('button', {
    type: 'button',
    className: 'btn primary',
    onClick: () => {
      savedStrokes[activeIndex] = canvas.getCanonicalStrokes();
      if (options.onSubmit) {
        options.onSubmit(savedStrokes.map((s) => s.slice()));
      }
    },
  }, [options.submitLabel || (totalCount === 1 ? 'Submit Character' : 'Submit Word')]);

  const refreshChrome = () => {
    savedStrokes[activeIndex] = canvas.getCanonicalStrokes();
    while (stepper.firstChild) {
      stepper.removeChild(stepper.firstChild);
    }

    let drawnCount = 0;
    for (let i = 0; i < totalCount; i++) {
      const count = savedStrokes[i].length;
      if (count > 0) {
        drawnCount += 1;
      }
      const chipCls = ['char-step-chip'];
      if (i === activeIndex) chipCls.push('active');
      if (count > 0) chipCls.push('captured');

      const ch = !maskCharacters && chars[i] ? chars[i] : null;
      const labelNode = ch
        ? el('span', { lang: 'zh-Hans' }, [ch])
        : el('span', {}, [String(i + 1)]);
      const badge = count > 0
        ? el('span', { className: 'char-step-badge' }, [`✓ ${count}s`])
        : null;

      stepper.appendChild(el('button', {
        type: 'button',
        className: chipCls.join(' '),
        'aria-label': `Character ${i + 1} of ${totalCount}`,
        onClick: () => switchSlot(i),
      }, [labelNode, badge]));
    }

    while (statusLine.firstChild) {
      statusLine.removeChild(statusLine.firstChild);
    }
    if (totalCount > 1 && !maskCharacters && chars[activeIndex]) {
      statusLine.append(
        `Writing character ${activeIndex + 1} of ${totalCount}: `,
        el('strong', { lang: 'zh-Hans' }, [chars[activeIndex]]),
        ` · Drawn ${drawnCount} / ${totalCount}`,
      );
    } else {
      statusLine.textContent = `Character ${activeIndex + 1} of ${totalCount} · Drawn ${drawnCount} / ${totalCount}`;
    }

    if (prevBtn) {
      prevBtn.disabled = activeIndex <= 0;
    }
    if (nextBtn) {
      const hasNext = activeIndex < totalCount - 1;
      nextBtn.classList.toggle('hidden', !hasNext);
      submitBtn.className = hasNext ? 'btn secondary' : 'btn primary';
    }
  };

  const canvas = new HanziCanvas(canvasEl, {
    onStrokeComplete: () => {
      dirty = true;
      refreshChrome();
    },
  });
  canvas.setShowGuide(false);
  if (savedStrokes[0] && savedStrokes[0].length > 0) {
    canvas.setStrokes(savedStrokes[0], 'neutral');
  }

  const switchSlot = (newIndex) => {
    if (disposed || newIndex < 0 || newIndex >= totalCount) return;
    savedStrokes[activeIndex] = canvas.getCanonicalStrokes();
    activeIndex = newIndex;
    canvas.setStrokes(savedStrokes[activeIndex], 'neutral');
    refreshChrome();
  };

  const formatGridLabel = (style) => (style === 'mizige' ? 'Grid: 米' : style === 'tianzige' ? 'Grid: 田' : 'Grid: Off');
  const gridBtn = el('button', { type: 'button', className: 'btn secondary' }, [formatGridLabel(getCanvasSettings().gridStyle)]);
  gridBtn.addEventListener('click', () => {
    const style = canvas.cycleGrid();
    gridBtn.textContent = formatGridLabel(style);
  });
  const syncGridBtn = () => {
    if (!gridBtn.isConnected) {
      window.removeEventListener('hsk:canvas-settings-changed', syncGridBtn);
      return;
    }
    gridBtn.textContent = formatGridLabel(getCanvasSettings().gridStyle);
  };
  window.addEventListener('hsk:canvas-settings-changed', syncGridBtn);

  const actions = el('div', { className: 'hw-actions' }, [
    el('button', {
      type: 'button',
      className: 'btn secondary',
      onClick: () => {
        if (canvas.getStrokeCount() > 0) {
          dirty = true;
        }
        canvas.undo();
        refreshChrome();
      },
    }, ['Undo']),
    el('button', {
      type: 'button',
      className: 'btn secondary',
      onClick: () => {
        if (canvas.getStrokeCount() > 0) {
          dirty = true;
        }
        canvas.clear();
        refreshChrome();
      },
    }, ['Clear']),
    gridBtn,
    createCanvasSettingsButton(el),
    prevBtn,
    nextBtn,
    submitBtn,
  ]);

  if (totalCount > 1) {
    root.appendChild(stepper);
  }
  root.appendChild(statusLine);
  root.appendChild(canvasFrame);
  root.appendChild(actions);

  refreshChrome();

  return {
    element: root,
    getCharacterStrokes: () => {
      savedStrokes[activeIndex] = canvas.getCanonicalStrokes();
      return savedStrokes.map((s) => s.slice());
    },
    isDirty: () => dirty,
    dispose: () => {
      disposed = true;
      canvas.stopAnimation();
    },
  };
}
