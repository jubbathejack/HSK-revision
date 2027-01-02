/**
 * Dedicated offline Mandarin Tone-Drawing Canvas widget (Skritter-style Tone Cards).
 * Displays Hanzi with toneless pinyin syllable chips on a gridless tinted pad, classifies
 * gestures for Tones 1-4 and neutral tap Tone 5, and honors Mandarin sandhi (一, 不, 3+3).
 * Strictly CSP-safe: no raw HTML injection, no inline style attributes, no external URLs.
 */

import { playPassChime, playRejectThud, playStrokeSnap } from './sfx.js';
import { polylineLength } from './stroke-matcher.js';
import { detectSyllableTone } from './tone-colors.js';

const CANVAS_SIZE = 1024;
const TONE_LABELS = {
  1: '1st ¯ (high flat)',
  2: '2nd ˊ (rising)',
  3: '3rd ˇ (dipping)',
  4: '4th ˋ (falling)',
  5: '5th · (neutral)',
};
const TONE_SYMBOLS = { 1: '¯', 2: 'ˊ', 3: 'ˇ', 4: 'ˋ', 5: '·' };
const TONE_STROKE_COLORS = {
  1: '#c63b30',
  2: '#d97706',
  3: '#15803d',
  4: '#2563eb',
  5: '#64748b',
};

const TONE_DIACRITIC_STRIP = {
  ā: 'a', á: 'a', ǎ: 'a', à: 'a',
  ē: 'e', é: 'e', ě: 'e', è: 'e',
  ī: 'i', í: 'i', ǐ: 'i', ì: 'i',
  ō: 'o', ó: 'o', ǒ: 'o', ò: 'o',
  ū: 'u', ú: 'u', ǔ: 'u', ù: 'u',
  ǖ: 'ü', ǘ: 'ü', ǚ: 'ü', ǜ: 'ü',
  Ā: 'A', Á: 'A', Ǎ: 'A', À: 'A',
  Ē: 'E', É: 'E', Ě: 'E', È: 'E',
  Ī: 'I', Í: 'I', Ǐ: 'I', Ì: 'I',
  Ō: 'O', Ó: 'O', Ǒ: 'O', Ò: 'O',
  Ū: 'U', Ú: 'U', Ǔ: 'U', Ù: 'U',
  Ǖ: 'Ü', Ǘ: 'Ü', Ǚ: 'Ü', Ǜ: 'Ü',
};

/**
 * Strips tone diacritics and trailing tone digits from a pinyin syllable.
 * @param {string} syllable
 * @returns {string}
 */
export function stripToneMarks(syllable) {
  if (!syllable) return '';
  let out = '';
  for (const ch of String(syllable).trim()) {
    out += TONE_DIACRITIC_STRIP[ch] || ch;
  }
  return out.replace(/[1-5]$/g, '').replace(/v/gi, (m) => (m === 'V' ? 'Ü' : 'ü'));
}

/**
 * Extracts Hanzi characters in order from text.
 * @param {string} text
 * @returns {string[]}
 */
function extractHanzi(text) {
  if (!text) return [];
  const out = [];
  for (const ch of String(text)) {
    if (/[\u3400-\u4dbf\u4e00-\u9fff\uf900-\ufaff]/.test(ch)) {
      out.push(ch);
    }
  }
  return out;
}

/**
 * Splits a pinyin string into syllable tokens preserving primary pronunciation before '/'.
 * @param {string} pinyin
 * @returns {string[]}
 */
function splitPinyinSyllables(pinyin) {
  if (!pinyin || typeof pinyin !== 'string') return [];
  const primary = pinyin.split('/')[0].trim();
  if (!primary) return [];
  const raw = primary.split(/[\s'·-]+/).filter(Boolean);
  const tokens = [];
  for (const tok of raw) {
    const numberedChunks = tok.match(/[a-zA-ZüÜvV]+[1-5]/g);
    if (numberedChunks && numberedChunks.length > 1) {
      tokens.push(...numberedChunks);
    } else {
      tokens.push(tok);
    }
  }
  return tokens;
}

/**
 * Parses syllable entries with citation tones, sandhi-adjusted acceptable tones, and notes
 * mirroring ToneSandhiNormalizer.java rules for 一, 不, and third-tone chains.
 * @param {string} simplified
 * @param {string} pinyinTone
 * @param {string} [pinyinNumbered]
 * @returns {Array<{
 *   char: string,
 *   marked: string,
 *   toneless: string,
 *   baseLower: string,
 *   citationTone: number,
 *   spokenTone: number,
 *   acceptedTones: number[],
 *   sandhiNote: string
 * }>}
 */
export function buildToneSyllables(simplified, pinyinTone, pinyinNumbered = '') {
  const chars = extractHanzi(simplified);
  const markedTokens = splitPinyinSyllables(pinyinTone);
  const numberedTokens = splitPinyinSyllables(pinyinNumbered);
  const sourceTokens = markedTokens.length > 0 ? markedTokens : numberedTokens;
  const count = sourceTokens.length;
  if (count === 0) return [];

  const entries = sourceTokens.map((tok, i) => {
    const marked = markedTokens[i] || tok;
    const numbered = numberedTokens[i] || '';
    const toneless = stripToneMarks(marked);
    const citationTone = numbered ? detectSyllableTone(numbered) : detectSyllableTone(marked);
    return {
      char: chars[i] || '',
      marked,
      toneless,
      baseLower: toneless.toLowerCase().replace(/ü/g, 'u'),
      citationTone,
      spokenTone: citationTone,
      acceptedTones: [citationTone],
      sandhiNote: '',
    };
  });

  // Pass 1: 不 (bu4 -> bu2 before Tone 4) and 一 (yi1 -> yi2 before Tone 4, yi4 before Tone 1/2/3)
  for (let i = 0; i < count - 1; i += 1) {
    const cur = entries[i];
    const nextTone = entries[i + 1].citationTone;
    if (cur.char === '不' && cur.citationTone === 4 && nextTone === 4) {
      cur.spokenTone = 2;
      cur.acceptedTones = [2, 4];
      cur.sandhiNote = 'Sandhi: 不 is spoken as 2nd tone (bú) before 4th tone; both 2 and 4 accepted.';
    } else if (cur.char === '一' && cur.citationTone === 1) {
      const afterDi = i > 0 && entries[i - 1].char === '第';
      if (!afterDi && nextTone === 4) {
        cur.spokenTone = 2;
        cur.acceptedTones = [2, 1];
        cur.sandhiNote = 'Sandhi: 一 is spoken as 2nd tone (yí) before 4th tone; both 2 and 1 accepted.';
      } else if (!afterDi && nextTone >= 1 && nextTone <= 3) {
        cur.spokenTone = 4;
        cur.acceptedTones = [4, 1];
        cur.sandhiNote = 'Sandhi: 一 is spoken as 4th tone (yì) before tones 1–3; both 4 and 1 accepted.';
      }
    }
  }

  // Pass 2: Third-tone sandhi (3 + 3 -> 2 + 3)
  for (let i = 0; i < count - 1; i += 1) {
    if (entries[i].spokenTone === 3 && entries[i + 1].spokenTone === 3) {
      entries[i].spokenTone = 2;
      entries[i].acceptedTones = [2, 3];
      entries[i].sandhiNote = 'Sandhi: 3rd tone shifts to 2nd before another 3rd; both 2 and 3 accepted.';
    }
  }

  return entries;
}

/**
 * Classifies a drawn stroke in 1024x1024 canvas space into Mandarin tone 1..5, or 0 if unclear.
 * @param {Array<{x: number, y: number}>} points
 * @returns {0 | 1 | 2 | 3 | 4 | 5}
 */
export function classifyToneGesture(points) {
  if (!Array.isArray(points) || points.length === 0) {
    return 0;
  }
  const len = polylineLength(points);
  if (len < 95) {
    return 5;
  }
  const start = points[0];
  const end = points[points.length - 1];
  const dx = end.x - start.x;
  const dy = end.y - start.y;

  let maxY = start.y;
  let maxYIndex = 0;
  for (let i = 1; i < points.length; i += 1) {
    if (points[i].y > maxY) {
      maxY = points[i].y;
      maxYIndex = i;
    }
  }
  const dipBelowStart = maxY - start.y;
  const dipBelowEnd = maxY - end.y;
  const interiorDip = maxYIndex > 0 && maxYIndex < points.length - 1;

  // Tone 3: clear V/U dipping contour OR deep low half-3rd dip
  if ((interiorDip && dipBelowStart > 55 && dipBelowEnd > 45)
      || (interiorDip && dipBelowStart > 75 && Math.abs(dy) < 95 && maxY > 560)) {
    return 3;
  }
  // Tone 2: rising stroke (canvas Y decreases upward)
  if (dy < -70) {
    return 2;
  }
  // Tone 4: falling stroke (canvas Y increases downward)
  if (dy > 70) {
    return 4;
  }
  // Tone 1: relatively flat horizontal stroke
  if (Math.abs(dx) >= 95 && Math.abs(dy) <= Math.max(90, Math.abs(dx) * 0.35)) {
    return 1;
  }
  return 0;
}

/**
 * Generates canonical polyline points for drawing a visual tone contour guide.
 * @param {number} tone
 * @returns {Array<{x: number, y: number}>}
 */
function canonicalToneContour(tone) {
  switch (tone) {
    case 1:
      return [{ x: 220, y: 280 }, { x: 804, y: 280 }];
    case 2:
      return [{ x: 240, y: 690 }, { x: 520, y: 500 }, { x: 790, y: 260 }];
    case 3:
      return [{ x: 200, y: 560 }, { x: 460, y: 800 }, { x: 810, y: 390 }];
    case 4:
      return [{ x: 240, y: 250 }, { x: 520, y: 510 }, { x: 790, y: 780 }];
    default:
      return [{ x: 512, y: 512 }];
  }
}

/**
 * Suggests an SRS rating (1..4) from total tone misses.
 * @param {number} wrongCount
 * @returns {1 | 2 | 3 | 4}
 */
function computeSuggestedRating(wrongCount) {
  if (wrongCount === 0) return 4;
  if (wrongCount === 1) return 3;
  if (wrongCount <= 3) return 2;
  return 1;
}

/**
 * Creates a standalone Tone-Drawing Canvas pad for tone_draw flashcards.
 * @param {Function} el
 * @param {{
 *   simplified: string,
 *   pinyinTone: string,
 *   pinyinNumbered?: string,
 *   onProgressChange?: (summary: {
 *     allPassed: boolean,
 *     passedCount: number,
 *     totalCount: number,
 *     wrongCount: number,
 *     suggestedRating: 1 | 2 | 3 | 4
 *   }) => void,
 *   onComplete?: () => void
 * }} options
 * @returns {{ element: HTMLElement, revealAll: () => void, getSummary: () => object, dispose: () => void }}
 */
export function createToneDrawPad(el, options) {
  const syllables = buildToneSyllables(options.simplified, options.pinyinTone, options.pinyinNumbered || '');
  const state = syllables.map((s) => ({
    ...s,
    passed: false,
    drawnTone: null,
    misses: 0,
  }));

  let activeIdx = 0;
  let wrongCount = 0;
  let revealed = false;
  let disposed = false;
  let drawing = false;
  let activePointerId = null;
  let currentPoints = [];
  let flashTimer = null;
  let advanceTimer = null;
  let guideContourTone = null;
  let guideContourColor = null;

  const root = el('div', { className: 'tone-draw-pad' });
  const chipRow = el('div', { className: 'tone-syllable-row', role: 'group', 'aria-label': 'Syllable tones' });
  const promptLine = el('div', { className: 'tone-prompt-line' });
  const canvasEl = el('canvas', {
    className: 'tone-draw-canvas',
    width: String(CANVAS_SIZE),
    height: String(CANVAS_SIZE),
    'aria-label': 'Draw the tone contour for the active syllable',
  });
  const canvasFrame = el('div', { className: 'tone-canvas-frame' }, [canvasEl]);
  const feedbackEl = el('div', { className: 'feedback-banner tone-feedback', 'aria-live': 'polite' });
  const quickRow = el('div', { className: 'tone-quick-row', role: 'group', 'aria-label': 'Quick tone buttons' });

  const ctx = canvasEl.getContext('2d');

  const clearTimers = () => {
    if (flashTimer !== null) {
      window.clearTimeout(flashTimer);
      flashTimer = null;
    }
    if (advanceTimer !== null) {
      window.clearTimeout(advanceTimer);
      advanceTimer = null;
    }
  };

  const getSummary = () => {
    const passedCount = state.filter((s) => s.passed).length;
    const totalCount = state.length;
    return {
      allPassed: totalCount > 0 && passedCount === totalCount,
      passedCount,
      totalCount,
      wrongCount,
      suggestedRating: computeSuggestedRating(wrongCount),
    };
  };

  const emitProgress = () => {
    if (typeof options.onProgressChange === 'function') {
      options.onProgressChange(getSummary());
    }
  };

  const drawCanvas = (userPts = [], toneOverride = null) => {
    if (!ctx || disposed) return;
    ctx.clearRect(0, 0, CANVAS_SIZE, CANVAS_SIZE);

    // Subtle pitch-range guide bands (no character grid — visually distinct from Hanzi pad)
    ctx.save();
    ctx.fillStyle = 'rgba(217, 119, 6, 0.05)';
    ctx.fillRect(0, 170, CANVAS_SIZE, 200);
    ctx.fillStyle = 'rgba(15, 23, 42, 0.03)';
    ctx.fillRect(0, 410, CANVAS_SIZE, 200);
    ctx.fillStyle = 'rgba(37, 99, 235, 0.05)';
    ctx.fillRect(0, 650, CANVAS_SIZE, 200);

    ctx.strokeStyle = 'rgba(148, 163, 184, 0.35)';
    ctx.lineWidth = 3;
    ctx.setLineDash([16, 16]);
    for (const y of [270, 512, 750]) {
      ctx.beginPath();
      ctx.moveTo(90, y);
      ctx.lineTo(934, y);
      ctx.stroke();
    }
    ctx.setLineDash([]);

    ctx.fillStyle = 'rgba(100, 116, 139, 0.72)';
    ctx.font = '600 34px system-ui, -apple-system, sans-serif';
    ctx.fillText('High', 28, 282);
    ctx.fillText('Mid', 28, 524);
    ctx.fillText('Low', 28, 762);

    // Canonical overlay guide (on pass, reveal, or repeated miss)
    const active = state[activeIdx];
    const overlayTone = guideContourTone ?? (revealed && active ? active.spokenTone : null);
    if (overlayTone) {
      const color = guideContourColor || TONE_STROKE_COLORS[overlayTone] || '#2563eb';
      const pts = canonicalToneContour(overlayTone);
      ctx.strokeStyle = color;
      ctx.fillStyle = color;
      ctx.lineWidth = 22;
      ctx.lineCap = 'round';
      ctx.lineJoin = 'round';
      ctx.globalAlpha = guideContourTone ? 0.85 : 0.45;
      if (overlayTone === 5) {
        ctx.beginPath();
        ctx.arc(pts[0].x, pts[0].y, 44, 0, Math.PI * 2);
        ctx.fill();
      } else {
        ctx.beginPath();
        ctx.moveTo(pts[0].x, pts[0].y);
        if (pts.length === 3) {
          ctx.quadraticCurveTo(pts[1].x, pts[1].y, pts[2].x, pts[2].y);
        } else {
          for (let i = 1; i < pts.length; i += 1) {
            ctx.lineTo(pts[i].x, pts[i].y);
          }
        }
        ctx.stroke();
      }
      ctx.globalAlpha = 1;
    }

    // Active user stroke
    if (userPts.length === 1) {
      ctx.fillStyle = toneOverride ? (TONE_STROKE_COLORS[toneOverride] || '#1e293b') : '#1e293b';
      ctx.beginPath();
      ctx.arc(userPts[0].x, userPts[0].y, 28, 0, Math.PI * 2);
      ctx.fill();
    } else if (userPts.length > 1) {
      ctx.strokeStyle = toneOverride ? (TONE_STROKE_COLORS[toneOverride] || '#1e293b') : '#1e293b';
      ctx.lineWidth = 26;
      ctx.lineCap = 'round';
      ctx.lineJoin = 'round';
      ctx.beginPath();
      ctx.moveTo(userPts[0].x, userPts[0].y);
      for (let i = 1; i < userPts.length; i += 1) {
        ctx.lineTo(userPts[i].x, userPts[i].y);
      }
      ctx.stroke();
    }
    ctx.restore();
  };

  const renderChips = () => {
    while (chipRow.firstChild) {
      chipRow.removeChild(chipRow.firstChild);
    }
    state.forEach((s, idx) => {
      const showTone = revealed || s.passed;
      const cls = ['tone-syllable-chip'];
      if (idx === activeIdx) cls.push('active');
      if (s.passed) cls.push('passed', `tone-${s.drawnTone || s.spokenTone}`);
      const chip = el('button', {
        type: 'button',
        className: cls.join(' '),
        onClick: () => {
          clearTimers();
          activeIdx = idx;
          guideContourTone = s.passed ? (s.drawnTone || s.spokenTone) : null;
          guideContourColor = null;
          renderChips();
          drawCanvas();
        },
      }, [
        s.char ? el('span', { className: 'tone-chip-hanzi', lang: 'zh-Hans' }, [s.char]) : null,
        el('span', { className: 'tone-chip-pinyin' }, [showTone ? s.marked : s.toneless]),
        showTone ? el('span', { className: 'tone-chip-mark' }, [TONE_SYMBOLS[s.drawnTone || s.spokenTone] || '']) : null,
      ]);
      chipRow.appendChild(chip);
    });

    const active = state[activeIdx];
    if (active) {
      const displayPinyin = (revealed || active.passed) ? active.marked : active.toneless;
      promptLine.textContent = `Draw tone for "${displayPinyin}" (${activeIdx + 1}/${state.length}) — draw ¯ ˊ ˇ ˋ or tap for neutral`;
    } else {
      promptLine.textContent = 'No pinyin syllables available for tone drawing.';
    }
  };

  const setFeedback = (type, msg) => {
    feedbackEl.className = type ? `feedback-banner tone-feedback ${type}` : 'feedback-banner tone-feedback';
    feedbackEl.textContent = msg || '';
  };

  const evaluateToneChoice = (detectedTone) => {
    const active = state[activeIdx];
    if (!active || disposed) return;
    if (detectedTone === 0) {
      setFeedback('bad', 'Gesture unclear — draw flat (1), rising (2), dipping (3), falling (4), or tap (5).');
      drawCanvas();
      return;
    }

    if (active.acceptedTones.includes(detectedTone)) {
      active.passed = true;
      active.drawnTone = detectedTone;
      guideContourTone = detectedTone;
      guideContourColor = TONE_STROKE_COLORS[detectedTone];
      playStrokeSnap();

      const sandhiSuffix = active.sandhiNote ? ` (${active.sandhiNote})` : '';
      const summary = getSummary();
      renderChips();
      drawCanvas();
      emitProgress();

      if (summary.allPassed) {
        playPassChime();
        setFeedback('ok', `✓ All ${summary.totalCount} tone${summary.totalCount === 1 ? '' : 's'} correct!${sandhiSuffix}`);
        if (typeof options.onComplete === 'function') {
          advanceTimer = window.setTimeout(() => {
            advanceTimer = null;
            if (!disposed) options.onComplete();
          }, 550);
        }
      } else {
        setFeedback('ok', `✓ ${TONE_LABELS[detectedTone]} matched ${active.marked}!${sandhiSuffix}`);
        const nextIdx = state.findIndex((s, i) => !s.passed && i > activeIdx);
        const fallbackIdx = nextIdx >= 0 ? nextIdx : state.findIndex((s) => !s.passed);
        if (fallbackIdx >= 0) {
          advanceTimer = window.setTimeout(() => {
            advanceTimer = null;
            if (!disposed) {
              activeIdx = fallbackIdx;
              guideContourTone = null;
              guideContourColor = null;
              renderChips();
              drawCanvas();
            }
          }, 520);
        }
      }
    } else {
      active.misses += 1;
      wrongCount += 1;
      playRejectThud();
      emitProgress();
      if (active.misses >= 2) {
        guideContourTone = active.spokenTone;
        guideContourColor = TONE_STROKE_COLORS[active.spokenTone];
        setFeedback(
          'bad',
          `Detected ${TONE_LABELS[detectedTone]}. Hint: try ${TONE_LABELS[active.spokenTone]} for ${active.char || active.toneless}.`,
        );
        drawCanvas();
      } else {
        setFeedback('bad', `Detected ${TONE_LABELS[detectedTone]} — not quite. Try again!`);
        drawCanvas(currentPoints, detectedTone);
        flashTimer = window.setTimeout(() => {
          flashTimer = null;
          drawCanvas();
        }, 380);
      }
    }
  };

  const toCanvasPoint = (ev) => {
    const rect = canvasEl.getBoundingClientRect();
    const scaleX = rect.width > 0 ? CANVAS_SIZE / rect.width : 1;
    const scaleY = rect.height > 0 ? CANVAS_SIZE / rect.height : 1;
    return {
      x: Math.max(0, Math.min(CANVAS_SIZE, (ev.clientX - rect.left) * scaleX)),
      y: Math.max(0, Math.min(CANVAS_SIZE, (ev.clientY - rect.top) * scaleY)),
    };
  };

  const onPointerDown = (ev) => {
    if (disposed || activePointerId !== null) return;
    if (ev.button !== undefined && ev.button !== 0 && ev.pointerType === 'mouse') return;
    clearTimers();
    activePointerId = ev.pointerId;
    drawing = true;
    try {
      canvasEl.setPointerCapture(ev.pointerId);
    } catch {
      // Ignore synthetic pointer events without capture support.
    }
    currentPoints = [toCanvasPoint(ev)];
    drawCanvas(currentPoints);
  };

  const onPointerMove = (ev) => {
    if (!drawing || ev.pointerId !== activePointerId) return;
    const pts = typeof ev.getCoalescedEvents === 'function' ? ev.getCoalescedEvents() : [ev];
    for (const sample of pts) {
      currentPoints.push(toCanvasPoint(sample));
    }
    drawCanvas(currentPoints);
  };

  const finishStroke = (ev) => {
    if (!drawing || ev.pointerId !== activePointerId) return;
    drawing = false;
    activePointerId = null;
    const captured = currentPoints.slice();
    currentPoints = [];
    const tone = classifyToneGesture(captured);
    evaluateToneChoice(tone);
  };

  canvasEl.addEventListener('pointerdown', onPointerDown);
  canvasEl.addEventListener('pointermove', onPointerMove);
  canvasEl.addEventListener('pointerup', finishStroke);
  canvasEl.addEventListener('pointercancel', finishStroke);

  for (const t of [1, 2, 3, 4, 5]) {
    const btn = el('button', {
      type: 'button',
      className: `btn secondary small tone-quick-btn tone-${t}`,
      'aria-label': `Select tone ${t}`,
      onClick: () => {
        clearTimers();
        evaluateToneChoice(t);
      },
    }, [`${t} ${TONE_SYMBOLS[t]}`]);
    quickRow.appendChild(btn);
  }

  root.appendChild(chipRow);
  root.appendChild(promptLine);
  root.appendChild(canvasFrame);
  root.appendChild(quickRow);
  root.appendChild(feedbackEl);

  renderChips();
  drawCanvas();

  return {
    element: root,
    revealAll: () => {
      if (revealed || disposed) return;
      revealed = true;
      renderChips();
      drawCanvas();
    },
    getSummary,
    dispose: () => {
      disposed = true;
      clearTimers();
      canvasEl.removeEventListener('pointerdown', onPointerDown);
      canvasEl.removeEventListener('pointermove', onPointerMove);
      canvasEl.removeEventListener('pointerup', finishStroke);
      canvasEl.removeEventListener('pointercancel', finishStroke);
    },
  };
}
