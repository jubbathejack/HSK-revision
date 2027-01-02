import { apiRequest } from './api.js';
import { createCanvasSettingsButton } from './canvas-settings.js';
import { HanziCanvas, getCanvasSettings } from './canvas.js';
import { playPassChime, playRejectThud, playStrokeSnap } from './sfx.js';
import { formatStrokeFailureMessage, matchSingleStrokeClient } from './stroke-matcher.js';

const AUTO_ADVANCE_STORAGE_KEY = 'hsk-hw-auto-advance-ms';
const AUTO_ADVANCE_PRESETS = [0, 800, 1400];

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
  const clozeContext = options.clozeContext && options.clozeContext.sentenceZh
    ? options.clozeContext
    : null;

  const slots = chars.map((ch) => ({
    char: ch,
    strokes: [],
    status: 'neutral',
    passed: false,
    failed: false,
    score: 0,
    attempts: 0,
    summary: '',
    wrongStrokes: 0,
    hintsUsed: 0,
    missedStrokeIndices: new Set(),
  }));

  let activeIndex = 0;
  let revealed = !maskCharacters;
  let autoAdvanceTimer = null;
  let disposed = false;
  let consecutiveMisses = 0;
  let liveCheckInFlight = false;
  const charDataCache = new Map();

  const root = el('div', { className: 'multi-char-writer' });
  const clozeBanner = clozeContext ? el('div', { className: 'writing-cloze-banner', lang: 'zh-Hans' }) : null;
  const weakBanner = el('div', { className: 'weak-strokes-banner hidden', 'aria-live': 'polite' });
  const stepper = el('div', { className: 'char-stepper' });
  const statusLine = el('div', { className: 'char-step-status muted' });
  const frameClass = compact
    ? 'canvas-frame multi-char-canvas-frame-compact'
    : 'canvas-frame multi-char-canvas-frame';
  const canvasEl = el('canvas', { width: 1024, height: 1024 });
  const canvasFrame = el('div', { className: frameClass }, [canvasEl]);
  const feedbackEl = el('div', { className: 'feedback-banner', 'aria-live': 'polite' });

  const renderClozeBanner = () => {
    if (!clozeBanner || !clozeContext) return;
    while (clozeBanner.firstChild) clozeBanner.removeChild(clozeBanner.firstChild);
    const sentence = String(clozeContext.sentenceZh || '');
    const target = String(clozeContext.targetWord || chars.join(''));
    const idx = target ? sentence.indexOf(target) : -1;
    if (idx < 0) {
      clozeBanner.appendChild(document.createTextNode(sentence));
      return;
    }
    const before = sentence.slice(0, idx);
    const after = sentence.slice(idx + target.length);
    if (before) clozeBanner.appendChild(document.createTextNode(before));
    const targetChars = [...target];
    targetChars.forEach((ch, i) => {
      const slot = slots[i];
      const show = revealed || Boolean(slot && slot.passed);
      const cls = show ? 'writing-cloze-slot is-filled' : 'writing-cloze-slot';
      clozeBanner.appendChild(el('span', { className: cls }, [show ? ch : '＿']));
    });
    if (after) clozeBanner.appendChild(document.createTextNode(after));
  };

  const renderWeakBanner = (data) => {
    const weak = Array.isArray(data?.weakStrokeIndices) ? data.weakStrokeIndices : [];
    if (weak.length === 0) {
      weakBanner.classList.add('hidden');
      weakBanner.textContent = '';
      return;
    }
    const formatted = weak.map((i) => `#${i + 1}`).join(', ');
    weakBanner.textContent = `Watch stroke${weak.length === 1 ? '' : 's'} ${formatted} (missed previously)`;
    weakBanner.classList.remove('hidden');
  };

  const clearAutoAdvance = (fromUserTap = false) => {
    if (autoAdvanceTimer !== null) {
      window.clearTimeout(autoAdvanceTimer);
      autoAdvanceTimer = null;
      if (fromUserTap && !disposed) {
        setFeedback('info', 'Auto-advance paused — tap Next Char → or Continue when ready.');
      }
    }
  };

  let handleLiveStroke = null;
  const canvas = new HanziCanvas(canvasEl, {
    onPointerDown: () => clearAutoAdvance(true),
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
    let totalWrongStrokes = 0;
    let hintsUsed = 0;
    let totalExpectedStrokes = 0;
    for (const s of slots) {
      if (s.passed) {
        passedCount += 1;
        scoreSum += s.score;
      }
      if (s.failed && !s.passed) {
        anyFailed = true;
      }
      attempts += s.attempts;
      totalWrongStrokes += s.wrongStrokes;
      hintsUsed += s.hintsUsed;
      const cached = charDataCache.get(s.char);
      totalExpectedStrokes += cached?.strokeCount || 0;
    }
    const averageScore = passedCount > 0 ? scoreSum / passedCount : 0;
    const allPassed = totalCount > 0 && passedCount === totalCount;
    let suggestedRating = 3;
    if (allPassed) {
      if (totalWrongStrokes === 0 && hintsUsed === 0) {
        suggestedRating = 4;
      } else if (totalWrongStrokes <= 2 && hintsUsed <= 1) {
        suggestedRating = 3;
      } else if (totalWrongStrokes > Math.max(4, totalExpectedStrokes / 2 + 2)) {
        suggestedRating = 1;
      } else {
        suggestedRating = 2;
      }
    } else if (anyFailed) {
      suggestedRating = totalWrongStrokes > 4 ? 1 : 2;
    }
    return {
      passedCount,
      totalCount,
      allPassed,
      averageScore,
      attempts,
      anyFailed,
      totalWrongStrokes,
      hintsUsed,
      suggestedRating,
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

    renderClozeBanner();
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
      renderWeakBanner(data);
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
          missedStrokeIndices: Array.from(slot.missedStrokeIndices),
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
        if (!fb.matched && typeof fb.strokeIndex === 'number') {
          slot.missedStrokeIndices.add(fb.strokeIndex);
        }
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
            setFeedback('ok', `✓ Passed (${pct}%) — moving to char ${nextUnpassed + 1} in ${(delayMs / 1000).toFixed(1)}s… (tap canvas to pause)`);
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
    const settings = getCanvasSettings();
    if (settings.writingFidelity === 'rawest' || !settings.liveStrokeRecognition) {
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
    const res = matchSingleStrokeClient(points, data.medians[strokeIdx], 'freehand');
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
      slot.wrongStrokes += 1;
      slot.missedStrokeIndices.add(strokeIdx);
      canvas.flashRejectLastStroke();
      playRejectThud();
      if (consecutiveMisses >= 3) {
        slot.hintsUsed += 1;
        canvas.pulseStrokeHint(strokeIdx);
        setFeedback('bad', `Hint shown for stroke ${strokeIdx + 1}. Try drawing along the pulsed guide.`);
      } else {
        setFeedback('bad', `${formatStrokeFailureMessage(strokeIdx, res.reason)} (${consecutiveMisses}/3 before hint)`);
      }
    }
  };

  const settingsBtn = createCanvasSettingsButton(el);
  settingsBtn.classList.add('small');

  const selfGradeBtn = el('button', {
    type: 'button',
    className: `btn secondary small${getCanvasSettings().writingFidelity === 'rawest' ? '' : ' hidden'}`,
    onClick: async () => {
      clearAutoAdvance();
      revealed = true;
      animateBtn.classList.remove('hidden');
      const slot = slots[activeIndex];
      if (slot) {
        const data = await ensureCharData(slot.char);
        if (!disposed && data) {
          canvas.setCharacterGeometry(data);
          canvas.setShowGuide(true);
        }
      }
      renderStepper();
      setFeedback('info', 'Compare your raw writing to the guide and choose a rating below.');
    },
  }, ['Reveal & Self-Grade']);

  const syncFidelityButtons = () => {
    if (!selfGradeBtn.isConnected) {
      window.removeEventListener('hsk:canvas-settings-changed', syncFidelityButtons);
      return;
    }
    const isRawest = getCanvasSettings().writingFidelity === 'rawest';
    selfGradeBtn.classList.toggle('hidden', !isRawest);
  };
  window.addEventListener('hsk:canvas-settings-changed', syncFidelityButtons);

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
    selfGradeBtn,
    nextBtn,
    createAutoAdvanceToggle(el),
    settingsBtn,
  ]);

  if (clozeBanner) {
    root.appendChild(clozeBanner);
  }
  if (totalCount > 1) {
    root.appendChild(stepper);
  }
  root.appendChild(statusLine);
  root.appendChild(weakBanner);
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
        renderWeakBanner(data);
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
