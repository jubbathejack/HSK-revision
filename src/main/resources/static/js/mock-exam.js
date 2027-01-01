import { apiRequest as defaultApiRequest } from './api.js';
import { audioPlayer as defaultAudioPlayer } from './audio.js';
import { createMultiCharWriter as defaultCreateMultiCharWriter } from './multi-char-writer.js';

/**
 * Level default question counts and time limits (seconds) mirroring backend defaults.
 */
const LEVEL_DEFAULTS = {
  1: { count: 20, timeLimit: 900 },
  2: { count: 20, timeLimit: 900 },
  3: { count: 20, timeLimit: 900 },
  4: { count: 25, timeLimit: 1200 },
  5: { count: 25, timeLimit: 1200 },
  6: { count: 25, timeLimit: 1200 },
  7: { count: 30, timeLimit: 1500 },
};

/**
 * Safe DOM element builder avoiding raw HTML injection and inline CSS attributes.
 * @param {string} tag
 * @param {Record<string, any>} [attrs]
 * @param {Array<Node|string|number|null|undefined>} [children]
 * @returns {HTMLElement}
 */
function el(tag, attrs = {}, children = []) {
  const node = document.createElement(tag);
  for (const [k, v] of Object.entries(attrs)) {
    if (v === undefined || v === null) {
      continue;
    }
    if (k === 'className') {
      node.className = v;
    } else if (k === 'onClick') {
      node.addEventListener('click', v);
    } else if (k === 'disabled') {
      node.disabled = Boolean(v);
    } else {
      node.setAttribute(k, String(v));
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
 * Clears all child nodes from a DOM container safely.
 * @param {HTMLElement} node
 */
function clearNode(node) {
  while (node.firstChild) {
    node.removeChild(node.firstChild);
  }
}

/**
 * Formats an HSK level number (1..7) for display.
 * @param {number} level
 * @returns {string}
 */
function formatHskLevel(level) {
  return level >= 7 ? 'HSK 7–9' : `HSK ${level}`;
}

/**
 * Formats seconds as mm:ss.
 * @param {number} totalSeconds
 * @returns {string}
 */
function formatClock(totalSeconds) {
  const safe = Math.max(0, Math.floor(Number(totalSeconds) || 0));
  const mins = Math.floor(safe / 60);
  const secs = safe % 60;
  return `${String(mins).padStart(2, '0')}:${String(secs).padStart(2, '0')}`;
}

/**
 * Checks whether a string contains at least one Han (CJK) character.
 * @param {string} text
 * @returns {boolean}
 */
function containsHanzi(text) {
  return typeof text === 'string' && /[\u4e00-\u9fff]/.test(text);
}

/**
 * Creates a standalone Timed Mock HSK Exam controller handling exam configuration,
 * live countdown timer with auto-submit, section navigation, deferred feedback,
 * embedded multi-character handwriting capture, results breakdown, and one-click
 * missed-word SRS enrollment.
 *
 * @param {{
 *   apiRequest?: (url: string, options?: RequestInit) => Promise<any>,
 *   showToast?: (message: string, variant?: string) => void,
 *   audioPlayer?: { play: Function, stop: Function },
 *   createMultiCharWriter?: Function,
 *   onExamCompleted?: (result: any) => void,
 *   onEnrolledMissed?: (enrollResult: any, missedEntries: any[]) => void,
 * }} [options]
 */
export function createMockExamController(options = {}) {
  const request = options.apiRequest || defaultApiRequest;
  const notify = typeof options.showToast === 'function' ? options.showToast : () => {};
  const audio = options.audioPlayer || defaultAudioPlayer;
  const makeWriter = options.createMultiCharWriter || defaultCreateMultiCharWriter;
  const onExamCompleted = typeof options.onExamCompleted === 'function' ? options.onExamCompleted : null;
  const onEnrolledMissed = typeof options.onEnrolledMissed === 'function' ? options.onEnrolledMissed : null;

  let containerEl = null;
  let selectedLevel = 1;
  let selectedPreset = 'standard';

  let activeSession = null;
  let currentQuestionIndex = 0;
  let answersByIndex = new Map();
  let remainingSeconds = 0;
  let startedAtMs = 0;
  let timerId = null;
  let timerDisplayEl = null;
  let submitting = false;
  let reviewMode = false;
  let hasVisitedReview = false;
  let returnedFromReview = false;
  let reviewFilter = 'all';
  let flaggedIndices = new Set();
  let audioPlaysByIndex = new Map();
  let activeWriter = null;
  let lastResult = null;
  let missedEnrolled = false;

  /**
   * Stops and clears the active handwriting writer (guaranteeing canvas.stopAnimation()).
   */
  function disposeActiveWriter() {
    if (activeWriter) {
      try {
        activeWriter.dispose();
      } catch {
        // Ignore cleanup errors on detached nodes.
      }
      activeWriter = null;
    }
  }

  /**
   * Stops the active exam countdown timer interval.
   */
  function stopTimer() {
    if (timerId !== null) {
      window.clearInterval(timerId);
      timerId = null;
    }
  }

  /**
   * Disposes all active resources (timer, audio playback, handwriting animation) safely.
   */
  function dispose() {
    stopTimer();
    disposeActiveWriter();
    if (audio && typeof audio.stop === 'function') {
      audio.stop();
    }
  }

  /**
   * Resolves preset question count and time limit overrides for the setup form.
   * @param {number} level
   * @param {string} preset
   * @returns {{ questionCount?: number, timeLimitSeconds?: number }}
   */
  function resolvePresetParams(level, preset) {
    if (preset === 'quick') {
      return { questionCount: 10, timeLimitSeconds: 420 };
    }
    if (preset === 'extended') {
      return { questionCount: 35, timeLimitSeconds: 1800 };
    }
    const defaults = LEVEL_DEFAULTS[level] || LEVEL_DEFAULTS[1];
    return { questionCount: defaults.count, timeLimitSeconds: defaults.timeLimit };
  }

  /**
   * Returns whether a character-strokes matrix contains at least one drawn stroke.
   * @param {any} characterStrokes
   * @returns {boolean}
   */
  function hasAnyStrokes(characterStrokes) {
    return Array.isArray(characterStrokes)
      && characterStrokes.some((strokes) => Array.isArray(strokes) && strokes.length > 0);
  }

  /**
   * Returns whether question at {@code index} has a saved local answer.
   * @param {number} index
   * @returns {boolean}
   */
  function isQuestionAnswered(index) {
    const entry = answersByIndex.get(index);
    if (!entry) return false;
    if (entry.questionType === 'handwriting') {
      return hasAnyStrokes(entry.characterStrokes);
    }
    return typeof entry.submittedAnswer === 'string' && entry.submittedAnswer.trim().length > 0;
  }

  /**
   * Persists the active handwriting canvas draft into {@code answersByIndex} before navigating
   * away or submitting, so drawn strokes are never lost.
   */
  function captureActiveWritingDraft() {
    if (!activeSession || reviewMode || !activeWriter || typeof activeWriter.getCharacterStrokes !== 'function') {
      return;
    }
    const question = (activeSession.questions || [])[currentQuestionIndex];
    if (!question || question.questionType !== 'handwriting') {
      return;
    }
    const strokes = activeWriter.getCharacterStrokes();
    if (hasAnyStrokes(strokes)) {
      answersByIndex.set(currentQuestionIndex, {
        questionType: 'handwriting',
        characterStrokes: strokes,
      });
    } else if (typeof activeWriter.isDirty === 'function' && activeWriter.isDirty()) {
      answersByIndex.delete(currentQuestionIndex);
    }
  }

  /**
   * Counts the total number of answered questions in the active exam session.
   * @returns {number}
   */
  function countAnswered() {
    if (!activeSession) return 0;
    const total = (activeSession.questions || []).length;
    let count = 0;
    for (let i = 0; i < total; i++) {
      if (isQuestionAnswered(i)) {
        count += 1;
      }
    }
    return count;
  }

  /**
   * Builds a human-readable summary of a learner's saved answer for the pre-submission review screen.
   * @param {any} question
   * @returns {{ answered: boolean, text: string, isHanzi: boolean }}
   */
  function summarizeSavedAnswer(question) {
    const saved = answersByIndex.get(question.questionIndex);
    if (!saved || !isQuestionAnswered(question.questionIndex)) {
      return { answered: false, text: 'Unanswered', isHanzi: false };
    }
    if (question.questionType === 'handwriting') {
      const charStrokes = Array.isArray(saved.characterStrokes) ? saved.characterStrokes : [];
      const totalChars = Number(
        question.targetCharacterCount
          || (Array.isArray(question.targetCharacters) ? question.targetCharacters.length : 0)
          || 1,
      );
      let drawnChars = 0;
      let strokeCount = 0;
      for (const slot of charStrokes) {
        if (Array.isArray(slot) && slot.length > 0) {
          drawnChars += 1;
          strokeCount += slot.length;
        }
      }
      return {
        answered: true,
        text: `Drawing saved (${drawnChars}/${totalChars} char${totalChars === 1 ? '' : 's'}, `
          + `${strokeCount} stroke${strokeCount === 1 ? '' : 's'})`,
        isHanzi: false,
      };
    }
    const answerText = saved.submittedAnswer || '';
    return {
      answered: true,
      text: answerText,
      isHanzi: containsHanzi(answerText),
    };
  }

  /**
   * Resets per-session UI state when starting, exiting, or finishing an exam.
   */
  function resetSessionUiState() {
    reviewMode = false;
    hasVisitedReview = false;
    returnedFromReview = false;
    reviewFilter = 'all';
    flaggedIndices = new Set();
    audioPlaysByIndex = new Map();
  }

  /**
   * Updates the timer badge text and semantic urgency classes.
   */
  function updateTimerDisplay() {
    if (!timerDisplayEl) return;
    timerDisplayEl.textContent = formatClock(remainingSeconds);
    timerDisplayEl.classList.toggle('is-warning', remainingSeconds > 30 && remainingSeconds <= 120);
    timerDisplayEl.classList.toggle('is-urgent', remainingSeconds <= 30);
  }

  /**
   * Starts the 1-second exam countdown timer, auto-submitting at 00:00.
   */
  function startCountdown() {
    stopTimer();
    timerId = window.setInterval(() => {
      if (!activeSession || submitting) {
        stopTimer();
        return;
      }
      remainingSeconds = Math.max(0, remainingSeconds - 1);
      updateTimerDisplay();
      if (remainingSeconds <= 0) {
        stopTimer();
        notify('Time is up! Submitting your mock exam…', 'info');
        submitExam(true);
      }
    }, 1000);
  }

  /**
   * Starts a timed mock HSK exam via POST /api/practice/mock-exam/start.
   * @param {{ level?: number, questionCount?: number, timeLimitSeconds?: number }} [params]
   */
  async function startExam(params = {}) {
    dispose();
    const level = Math.max(1, Math.min(7, Number(params.level || selectedLevel || 1)));
    selectedLevel = level;
    const presetParams = resolvePresetParams(level, selectedPreset);
    const payload = {
      level,
      questionCount: params.questionCount ?? presetParams.questionCount,
      timeLimitSeconds: params.timeLimitSeconds ?? presetParams.timeLimitSeconds,
    };

    try {
      const session = await request('/api/practice/mock-exam/start', {
        method: 'POST',
        body: JSON.stringify(payload),
      });
      activeSession = session;
      lastResult = null;
      missedEnrolled = false;
      currentQuestionIndex = 0;
      answersByIndex = new Map();
      resetSessionUiState();
      submitting = false;
      remainingSeconds = Number(session.timeLimitSeconds || 900);
      startedAtMs = Date.now();
      startCountdown();
      renderActiveExam();
      return session;
    } catch (err) {
      notify(err.message || 'Could not start mock HSK exam.', 'error');
      if (containerEl) {
        renderSetup(err.message || 'Could not start mock HSK exam.');
      }
      return null;
    }
  }

  /**
   * Submits all locally saved exam answers in one deferred batch to POST /api/practice/mock-exam/submit.
   * @param {boolean} [autoSubmitted]
   */
  async function submitExam(autoSubmitted = false) {
    if (!activeSession || submitting) {
      return null;
    }
    submitting = true;
    stopTimer();
    captureActiveWritingDraft();
    disposeActiveWriter();
    if (audio && typeof audio.stop === 'function') {
      audio.stop();
    }

    const elapsedSeconds = Math.max(
      0,
      Math.min(
        7200,
        autoSubmitted
          ? Number(activeSession.timeLimitSeconds || 0)
          : Math.round((Date.now() - startedAtMs) / 1000),
      ),
    );

    const answers = [];
    for (const q of (activeSession.questions || [])) {
      const saved = answersByIndex.get(q.questionIndex);
      if (!saved) {
        continue;
      }
      if (q.questionType === 'handwriting') {
        answers.push({
          questionIndex: q.questionIndex,
          entryId: q.entryId,
          questionType: 'handwriting',
          promptText: q.promptText,
          submittedAnswer: 'handwriting',
          strokes: null,
          targetCharacter: q.targetChar || null,
          speechAttemptId: null,
          characterStrokes: saved.characterStrokes,
        });
      } else {
        answers.push({
          questionIndex: q.questionIndex,
          entryId: q.entryId,
          questionType: q.questionType,
          promptText: q.promptText,
          submittedAnswer: saved.submittedAnswer,
          strokes: null,
          targetCharacter: null,
          speechAttemptId: null,
          characterStrokes: null,
        });
      }
    }

    try {
      const result = await request('/api/practice/mock-exam/submit', {
        method: 'POST',
        body: JSON.stringify({
          sessionId: activeSession.sessionId,
          elapsedSeconds,
          answers,
        }),
      });
      activeSession = null;
      resetSessionUiState();
      lastResult = result;
      submitting = false;
      renderResults(result);
      if (onExamCompleted) {
        onExamCompleted(result);
      }
      return result;
    } catch (err) {
      submitting = false;
      const errMsg = err.message || 'Could not submit mock exam.';
      notify(errMsg, 'error');
      if (!autoSubmitted && remainingSeconds > 0) {
        startCountdown();
      }
      if (reviewMode) {
        renderReviewScreen(errMsg);
      } else {
        renderActiveExam(errMsg);
      }
      return null;
    }
  }

  /**
   * Renders the Mock Exam setup screen.
   * @param {string} [errorMessage]
   */
  function renderSetup(errorMessage = '') {
    if (!containerEl) return;
    dispose();
    clearNode(containerEl);

    const levelSelect = el('select', {
      id: 'mock-exam-level-select',
      'aria-label': 'Mock exam HSK level',
    }, [
      el('option', { value: '1' }, ['HSK 1 (20 Q · 15 min)']),
      el('option', { value: '2' }, ['HSK 2 (20 Q · 15 min)']),
      el('option', { value: '3' }, ['HSK 3 (20 Q · 15 min)']),
      el('option', { value: '4' }, ['HSK 4 (25 Q · 20 min)']),
      el('option', { value: '5' }, ['HSK 5 (25 Q · 20 min)']),
      el('option', { value: '6' }, ['HSK 6 (25 Q · 20 min)']),
      el('option', { value: '7' }, ['HSK 7–9 (30 Q · 25 min)']),
    ]);
    levelSelect.value = String(selectedLevel);

    const presetSelect = el('select', {
      id: 'mock-exam-preset-select',
      'aria-label': 'Mock exam duration preset',
    }, [
      el('option', { value: 'standard' }, ['Standard Level Exam']),
      el('option', { value: 'quick' }, ['Quick Mini-Exam (10 Q · 7 min)']),
      el('option', { value: 'extended' }, ['Extended Exam (35 Q · 30 min)']),
    ]);
    presetSelect.value = selectedPreset;

    const previewNote = el('p', { className: 'muted mock-exam-setup-preview' });
    const syncPreview = () => {
      const cfg = resolvePresetParams(selectedLevel, selectedPreset);
      previewNote.textContent = `${formatHskLevel(selectedLevel)} · ${cfg.questionCount} questions · `
        + `${Math.round(cfg.timeLimitSeconds / 60)} minutes · Pass threshold 60%`;
    };
    syncPreview();

    levelSelect.addEventListener('change', () => {
      selectedLevel = Number(levelSelect.value);
      syncPreview();
    });
    presetSelect.addEventListener('change', () => {
      selectedPreset = presetSelect.value;
      syncPreview();
    });

    const startBtn = el('button', {
      type: 'button',
      className: 'btn primary',
      onClick: () => startExam({ level: selectedLevel }),
    }, ['Start Timed Exam']);

    const card = el('section', { className: 'card mock-exam-setup-card' }, [
      el('h2', { className: 'lesson-section-heading' }, ['Timed Mock HSK Mini-Exam']),
      el('p', { className: 'muted' }, [
        'Simulate an HSK exam with balanced Listening, Reading, Cloze, Tones, and Writing sections. '
          + 'Feedback is deferred until completion, and missed words can be enrolled into SRS in one tap.',
      ]),
      errorMessage ? el('div', { className: 'feedback-banner bad', role: 'alert' }, [errorMessage]) : null,
      el('div', { className: 'toolbar mock-exam-setup-toolbar' }, [
        levelSelect,
        presetSelect,
        startBtn,
      ]),
      previewNote,
    ]);

    containerEl.appendChild(card);
  }

  /**
   * Builds the shared header bar for active question and pre-submission review views.
   * @param {{ answeredCount: number, total: number, primaryLabel: string, onPrimaryClick: Function }} cfg
   * @returns {HTMLElement}
   */
  function buildExamHeader({ answeredCount, total, primaryLabel, onPrimaryClick }) {
    timerDisplayEl = el('span', {
      className: 'pill mock-exam-timer',
      'aria-live': 'off',
      'aria-label': 'Remaining exam time',
    }, [formatClock(remainingSeconds)]);
    updateTimerDisplay();

    const primaryBtn = el('button', {
      type: 'button',
      className: 'btn primary small',
      disabled: submitting,
      onClick: onPrimaryClick,
    }, [primaryLabel]);

    return el('div', { className: 'card mock-exam-header' }, [
      el('div', { className: 'mock-exam-header-meta' }, [
        el('span', { className: 'pill' }, [formatHskLevel(activeSession.hskLevel)]),
        el('span', { className: 'pill' }, [`Answered ${answeredCount} / ${total}`]),
        timerDisplayEl,
      ]),
      el('div', { className: 'mock-exam-header-actions' }, [
        primaryBtn,
        el('button', {
          type: 'button',
          className: 'btn secondary small',
          onClick: () => {
            activeSession = null;
            resetSessionUiState();
            renderSetup();
          },
        }, ['Exit']),
      ]),
    ]);
  }

  /**
   * Switches to a specific question index safely, capturing active writing drafts and stopping
   * audio and handwriting animations first.
   * @param {number} index
   * @param {{ fromReview?: boolean }} [navOptions]
   */
  function goToQuestion(index, navOptions = {}) {
    if (!activeSession) return;
    const total = (activeSession.questions || []).length;
    if (index < 0 || index >= total) return;
    captureActiveWritingDraft();
    disposeActiveWriter();
    if (audio && typeof audio.stop === 'function') {
      audio.stop();
    }
    currentQuestionIndex = index;
    reviewMode = false;
    returnedFromReview = Boolean(navOptions.fromReview);
    renderActiveExam();
  }

  /**
   * Opens the pre-submission question review screen so learners can inspect answered, unanswered,
   * and flagged questions before locking and grading the exam.
   */
  function enterReview() {
    if (!activeSession) return;
    captureActiveWritingDraft();
    disposeActiveWriter();
    if (audio && typeof audio.stop === 'function') {
      audio.stop();
    }
    reviewMode = true;
    hasVisitedReview = true;
    returnedFromReview = false;
    reviewFilter = 'all';
    renderReviewScreen();
  }

  /**
   * Renders the active timed exam interface for {@code currentQuestionIndex}.
   * @param {string} [errorMessage]
   */
  function renderActiveExam(errorMessage = '') {
    if (!containerEl || !activeSession) return;
    disposeActiveWriter();
    clearNode(containerEl);

    const questions = activeSession.questions || [];
    const total = questions.length;
    const question = questions[currentQuestionIndex];
    if (!question) return;

    const answeredCount = countAnswered();
    const isLastQuestion = currentQuestionIndex + 1 >= total;

    const headerBar = buildExamHeader({
      answeredCount,
      total,
      primaryLabel: hasVisitedReview ? 'Return to Review' : 'Review & Submit',
      onPrimaryClick: () => enterReview(),
    });

    // Section jump tabs
    const sectionTabs = el('div', { className: 'mock-exam-section-tabs', role: 'tablist' });
    for (const sec of (activeSession.sections || [])) {
      const secQuestions = questions.filter((q) => q.section === sec.section);
      const secAnswered = secQuestions.filter((q) => isQuestionAnswered(q.questionIndex)).length;
      const isCurrentSec = question.section === sec.section;
      sectionTabs.appendChild(el('button', {
        type: 'button',
        role: 'tab',
        'aria-selected': isCurrentSec ? 'true' : 'false',
        className: `btn secondary small mock-exam-section-tab${isCurrentSec ? ' active' : ''}`,
        onClick: () => {
          if (secQuestions.length > 0) {
            goToQuestion(secQuestions[0].questionIndex);
          }
        },
      }, [`${sec.label} (${secAnswered}/${sec.questionCount})`]));
    }

    // Question index pills
    const navPillByIndex = new Map();
    const buildPillAriaLabel = (idx) => {
      const answered = isQuestionAnswered(idx);
      const flagged = flaggedIndices.has(idx);
      return `Question ${idx + 1}${answered ? ' (answered)' : ' (unanswered)'}${flagged ? ' (flagged)' : ''}`;
    };

    const navPills = el('div', { className: 'mock-exam-nav-pills', 'aria-label': 'Question navigator' });
    for (let i = 0; i < total; i++) {
      const answered = isQuestionAnswered(i);
      const flagged = flaggedIndices.has(i);
      const cls = ['mock-exam-nav-pill'];
      if (i === currentQuestionIndex) cls.push('is-current');
      if (answered) cls.push('is-answered');
      if (flagged) cls.push('is-flagged');
      const pillBtn = el('button', {
        type: 'button',
        className: cls.join(' '),
        'aria-label': buildPillAriaLabel(i),
        'aria-current': i === currentQuestionIndex ? 'step' : null,
        onClick: () => goToQuestion(i),
      }, [String(i + 1)]);
      navPillByIndex.set(i, pillBtn);
      navPills.appendChild(pillBtn);
    }

    // Flag toggle (updates button and nav pill in place so handwriting canvas is preserved)
    const isFlagged = flaggedIndices.has(currentQuestionIndex);
    const flagBtn = el('button', {
      type: 'button',
      className: `btn secondary small mock-exam-flag-btn${isFlagged ? ' is-flagged' : ''}`,
      'aria-pressed': isFlagged ? 'true' : 'false',
      onClick: () => {
        const nowFlagged = !flaggedIndices.has(currentQuestionIndex);
        if (nowFlagged) {
          flaggedIndices.add(currentQuestionIndex);
        } else {
          flaggedIndices.delete(currentQuestionIndex);
        }
        flagBtn.classList.toggle('is-flagged', nowFlagged);
        flagBtn.setAttribute('aria-pressed', nowFlagged ? 'true' : 'false');
        flagBtn.textContent = nowFlagged ? '⚑ Flagged for Review' : '⚑ Flag for Review';
        const pillEl = navPillByIndex.get(currentQuestionIndex);
        if (pillEl) {
          pillEl.classList.toggle('is-flagged', nowFlagged);
          pillEl.setAttribute('aria-label', buildPillAriaLabel(currentQuestionIndex));
        }
      },
    }, [isFlagged ? '⚑ Flagged for Review' : '⚑ Flag for Review']);

    // Active question body
    const saved = answersByIndex.get(currentQuestionIndex);
    const bodyChildren = [
      el('div', { className: 'entry-top' }, [
        el('span', { className: 'pill' }, [
          `Question ${currentQuestionIndex + 1} of ${total} · ${question.sectionLabel || question.section}`,
        ]),
        flagBtn,
      ]),
      el('div', {
        className: 'mock-exam-prompt',
        lang: containsHanzi(question.promptText) ? 'zh-Hans' : null,
      }, [question.promptText]),
      question.hintText
        ? el('p', { className: 'muted mock-exam-hint' }, [question.hintText])
        : null,
    ];

    if (question.questionType === 'listening' && question.audioClipKey) {
      const MAX_REPLAYS = 2;
      const getUsedPlays = () => audioPlaysByIndex.get(currentQuestionIndex) || 0;
      const replayBadge = el('span', { className: 'pill mock-exam-replay-badge' });
      const playBtn = el('button', {
        type: 'button',
        className: 'btn primary',
      }, ['▶ Play Audio']);
      const slowBtn = el('button', {
        type: 'button',
        className: 'btn secondary',
      }, ['0.75× Slow']);

      const syncReplayUi = () => {
        const used = getUsedPlays();
        const remaining = Math.max(0, MAX_REPLAYS - used);
        replayBadge.textContent = `Plays left: ${remaining}/${MAX_REPLAYS}`;
        replayBadge.classList.toggle('mock-exam-badge-warn', remaining === 0);
        playBtn.disabled = remaining === 0;
        slowBtn.disabled = remaining === 0;
      };
      syncReplayUi();

      const triggerPlay = (rate, buttonEl) => {
        const used = getUsedPlays();
        if (used >= MAX_REPLAYS) {
          syncReplayUi();
          return;
        }
        audioPlaysByIndex.set(currentQuestionIndex, used + 1);
        syncReplayUi();
        audio.play(question.audioClipKey, { rate, buttonEl });
      };

      playBtn.addEventListener('click', () => triggerPlay(1.0, playBtn));
      slowBtn.addEventListener('click', () => triggerPlay(0.75, slowBtn));

      bodyChildren.push(el('div', { className: 'mock-exam-audio-row' }, [playBtn, slowBtn, replayBadge]));
    }

    if (question.questionType === 'handwriting') {
      const chars = Array.isArray(question.targetCharacters) && question.targetCharacters.length > 0
        ? question.targetCharacters
        : (question.targetChar ? [question.targetChar] : []);
      const isRecallOnly = chars.length === 0;
      const charCount = Number(question.targetCharacterCount || chars.length || 1);
      const savedStrokes = saved && saved.questionType === 'handwriting' ? saved.characterStrokes : null;

      let submitLabel;
      if (isLastQuestion) {
        submitLabel = 'Save & Review Exam →';
      } else if (returnedFromReview) {
        submitLabel = 'Save & Return to Review';
      } else {
        submitLabel = charCount === 1 ? 'Save Character & Next →' : 'Save Word & Next →';
      }

      const savedBanner = el('div', {
        className: `feedback-banner${isQuestionAnswered(currentQuestionIndex) ? ' ok' : ''}`,
        'aria-live': 'polite',
      }, [
        isQuestionAnswered(currentQuestionIndex)
          ? 'Writing saved locally — your previous strokes are shown below. Edit and save again to replace them.'
          : (isRecallOnly
            ? `Write all ${charCount} character${charCount === 1 ? '' : 's'} from memory in strict stroke order, then save to continue.`
            : 'Draw each character in strict stroke order, then save to continue.'),
      ]);

      activeWriter = makeWriter(el, {
        mode: 'capture',
        characters: chars,
        characterCount: charCount,
        maskCharacters: isRecallOnly,
        compact: false,
        initialStrokes: savedStrokes,
        submitLabel,
        onSubmit: (characterStrokes) => {
          const drawn = hasAnyStrokes(characterStrokes);
          if (drawn) {
            answersByIndex.set(currentQuestionIndex, {
              questionType: 'handwriting',
              characterStrokes,
            });
          } else {
            answersByIndex.delete(currentQuestionIndex);
          }
          if (isLastQuestion || returnedFromReview) {
            notify(
              drawn ? 'Writing saved. Review your exam before submitting.' : 'No strokes drawn — marked as unanswered.',
              drawn ? 'success' : 'info',
            );
            enterReview();
          } else {
            notify(
              drawn ? 'Writing saved for final grading.' : 'No strokes drawn — marked as unanswered.',
              drawn ? 'success' : 'info',
            );
            goToQuestion(currentQuestionIndex + 1);
          }
        },
      });

      bodyChildren.push(savedBanner, activeWriter.element);
    } else {
      const optionsGrid = el('div', { className: 'quiz-options mock-exam-options' });
      const currentChoice = saved ? saved.submittedAnswer : '';
      const isChineseOption = question.questionType === 'meaning_to_hanzi' || question.questionType === 'cloze';

      for (const opt of (question.options || [])) {
        const selected = currentChoice === opt;
        optionsGrid.appendChild(el('button', {
          type: 'button',
          className: `btn secondary quiz-option mock-exam-option${selected ? ' is-selected active' : ''}`,
          'aria-pressed': selected ? 'true' : 'false',
          lang: isChineseOption || containsHanzi(opt) ? 'zh-Hans' : null,
          onClick: () => {
            answersByIndex.set(currentQuestionIndex, {
              questionType: question.questionType,
              submittedAnswer: opt,
            });
            renderActiveExam();
          },
        }, [opt]));
      }
      bodyChildren.push(optionsGrid);
    }

    const footerNav = el('div', { className: 'mock-exam-footer-nav' }, [
      el('button', {
        type: 'button',
        className: 'btn secondary',
        disabled: currentQuestionIndex <= 0,
        onClick: () => goToQuestion(currentQuestionIndex - 1),
      }, ['← Previous']),
      !isLastQuestion
        ? el('button', {
          type: 'button',
          className: 'btn primary',
          onClick: () => goToQuestion(currentQuestionIndex + 1),
        }, ['Next →'])
        : el('button', {
          type: 'button',
          className: 'btn primary',
          onClick: () => enterReview(),
        }, ['Review & Submit →']),
    ]);

    const questionCard = el('section', { className: 'card mock-exam-question-card' }, [
      ...bodyChildren,
      footerNav,
    ]);

    containerEl.appendChild(el('div', { className: 'mock-exam-shell' }, [
      headerBar,
      errorMessage ? el('div', { className: 'feedback-banner bad', role: 'alert' }, [errorMessage]) : null,
      sectionTabs,
      navPills,
      questionCard,
    ]));
  }

  /**
   * Renders the pre-submission question review screen summarizing answered, unanswered, and
   * flagged questions grouped by section prior to final grading.
   * @param {string} [errorMessage]
   */
  function renderReviewScreen(errorMessage = '') {
    if (!containerEl || !activeSession) return;
    disposeActiveWriter();
    clearNode(containerEl);

    const questions = activeSession.questions || [];
    const total = questions.length;
    const answeredCount = countAnswered();
    const unansweredCount = total - answeredCount;
    const flaggedCount = flaggedIndices.size;

    const headerBar = buildExamHeader({
      answeredCount,
      total,
      primaryLabel: 'Submit Final Exam',
      onPrimaryClick: () => submitExam(false),
    });

    const statsRow = el('div', { className: 'pill-row mock-exam-presubmit-stats' }, [
      el('span', { className: 'pill' }, [`Answered: ${answeredCount} / ${total}`]),
      el('span', {
        className: `pill ${unansweredCount > 0 ? 'exam-badge-fail' : 'exam-badge-pass'}`,
      }, [`Unanswered: ${unansweredCount}`]),
      el('span', {
        className: `pill${flaggedCount > 0 ? ' mock-exam-badge-warn' : ''}`,
      }, [`Flagged: ${flaggedCount}`]),
    ]);

    let statusBanner;
    if (unansweredCount > 0) {
      statusBanner = el('div', {
        className: 'feedback-banner mock-exam-confirm-banner',
        role: 'status',
      }, [
        `${unansweredCount} question${unansweredCount === 1 ? '' : 's'} unanswered `
          + '(unanswered items count as missed). Tap any question below to answer or submit now.',
      ]);
    } else if (flaggedCount > 0) {
      statusBanner = el('div', {
        className: 'feedback-banner mock-exam-confirm-banner',
        role: 'status',
      }, [
        `All questions answered, with ${flaggedCount} flagged for review. `
          + 'Double-check your flagged items or submit your final exam.',
      ]);
    } else {
      statusBanner = el('div', {
        className: 'feedback-banner ok',
        role: 'status',
      }, ['All questions answered. Review your responses below or submit your final exam.']);
    }

    const filterOptions = [
      { key: 'all', label: `All (${total})` },
      { key: 'unanswered', label: `Unanswered (${unansweredCount})` },
      { key: 'flagged', label: `Flagged (${flaggedCount})` },
    ];
    const filterBar = el('div', { className: 'mock-exam-presubmit-filters', role: 'tablist' }, filterOptions.map((opt) => el('button', {
      type: 'button',
      role: 'tab',
      'aria-selected': reviewFilter === opt.key ? 'true' : 'false',
      className: `btn secondary small mock-exam-section-tab${reviewFilter === opt.key ? ' active' : ''}`,
      onClick: () => {
        reviewFilter = opt.key;
        renderReviewScreen();
      },
    }, [opt.label])));

    const matchesFilter = (q) => {
      if (reviewFilter === 'unanswered') {
        return !isQuestionAnswered(q.questionIndex);
      }
      if (reviewFilter === 'flagged') {
        return flaggedIndices.has(q.questionIndex);
      }
      return true;
    };

    const rawSections = Array.isArray(activeSession.sections) && activeSession.sections.length > 0
      ? activeSession.sections
      : [{ section: '__all__', label: 'Questions', questionCount: total }];

    const sectionsContainer = el('div', { className: 'mock-exam-presubmit-sections' });
    let renderedCount = 0;

    for (const sec of rawSections) {
      const secQuestions = sec.section === '__all__'
        ? questions
        : questions.filter((q) => q.section === sec.section);
      const visibleQuestions = secQuestions.filter(matchesFilter);
      if (visibleQuestions.length === 0) {
        continue;
      }
      renderedCount += visibleQuestions.length;

      const secAnswered = secQuestions.filter((q) => isQuestionAnswered(q.questionIndex)).length;
      const listEl = el('div', { className: 'mock-exam-presubmit-list' }, visibleQuestions.map((q) => {
        const summary = summarizeSavedAnswer(q);
        const flagged = flaggedIndices.has(q.questionIndex);
        const itemClasses = ['mock-exam-presubmit-item'];
        itemClasses.push(summary.answered ? 'is-answered' : 'is-unanswered');
        if (flagged) {
          itemClasses.push('is-flagged');
        }
        return el('button', {
          type: 'button',
          className: itemClasses.join(' '),
          onClick: () => goToQuestion(q.questionIndex, { fromReview: true }),
        }, [
          el('div', { className: 'mock-exam-presubmit-item-main' }, [
            el('div', { className: 'mock-exam-presubmit-qnum' }, [`Q${q.questionIndex + 1}`]),
            el('div', {
              className: 'mock-exam-presubmit-prompt',
              lang: containsHanzi(q.promptText) ? 'zh-Hans' : null,
            }, [q.promptText]),
            el('div', { className: 'mock-exam-presubmit-answer muted' }, [
              summary.answered ? 'Your answer: ' : '',
              el('span', { lang: summary.isHanzi ? 'zh-Hans' : null }, [summary.text]),
            ]),
          ]),
          el('div', { className: 'mock-exam-presubmit-item-meta' }, [
            flagged ? el('span', { className: 'pill mock-exam-badge-warn' }, ['⚑ Flagged']) : null,
            el('span', {
              className: `pill ${summary.answered ? 'exam-badge-pass' : 'exam-badge-fail'}`,
            }, [summary.answered ? 'Answered' : 'Unanswered']),
            el('span', { className: 'mock-exam-presubmit-action muted' }, ['Review →']),
          ]),
        ]);
      }));

      sectionsContainer.appendChild(el('div', { className: 'mock-exam-presubmit-section' }, [
        el('div', { className: 'mock-exam-presubmit-section-head' }, [
          el('h3', { className: 'lesson-section-heading' }, [sec.label || sec.section]),
          el('span', { className: 'pill' }, [`${secAnswered} / ${secQuestions.length} answered`]),
        ]),
        listEl,
      ]));
    }

    if (renderedCount === 0) {
      const emptyMessage = reviewFilter === 'unanswered'
        ? 'No unanswered questions remaining.'
        : reviewFilter === 'flagged'
          ? 'No questions flagged for review.'
          : 'No questions found.';
      sectionsContainer.appendChild(el('p', { className: 'muted mock-exam-presubmit-empty' }, [emptyMessage]));
    }

    const footerNav = el('div', { className: 'mock-exam-footer-nav' }, [
      el('button', {
        type: 'button',
        className: 'btn secondary',
        onClick: () => goToQuestion(currentQuestionIndex),
      }, ['← Back to Questions']),
      el('button', {
        type: 'button',
        className: 'btn primary',
        disabled: submitting,
        onClick: () => submitExam(false),
      }, ['Submit Final Exam']),
    ]);

    const reviewCard = el('section', { className: 'card mock-exam-presubmit-card' }, [
      el('h2', { className: 'lesson-section-heading' }, ['Review Before Submitting']),
      el('p', { className: 'muted' }, [
        'Official HSK exams let you review and revise your answers before final submission. '
          + 'Tap any question below to inspect or update your answer before grading.',
      ]),
      statsRow,
      statusBanner,
      filterBar,
      sectionsContainer,
      footerNav,
    ]);

    containerEl.appendChild(el('div', { className: 'mock-exam-shell' }, [
      headerBar,
      errorMessage ? el('div', { className: 'feedback-banner bad', role: 'alert' }, [errorMessage]) : null,
      reviewCard,
    ]));
  }

  /**
   * Renders the graded mock exam results view with section breakdown, missed-word enrollment,
   * and per-question review.
   * @param {any} result
   */
  function renderResults(result) {
    if (!containerEl || !result) return;
    dispose();
    clearNode(containerEl);

    const scorePct = Math.round(Number(result.score || 0) * 100);
    const hasScaledScore = typeof result.scaledScore === 'number' && typeof result.maxScaledScore === 'number' && result.maxScaledScore > 0;
    const missedEntries = Array.isArray(result.missedEntries) ? result.missedEntries : [];

    const summaryCard = el('section', { className: 'card mock-exam-results-summary' }, [
      el('div', { className: 'entry-top' }, [
        el('div', {}, [
          el('h2', { className: 'lesson-section-heading' }, [
            `${formatHskLevel(result.hskLevel)} Mock Exam Results`,
          ]),
          el('p', { className: 'muted' }, [
            (hasScaledScore ? `HSK Score: ${result.scaledScore} / ${result.maxScaledScore} · ` : '')
              + `Raw: ${result.correctCount} / ${result.totalQuestions} (${scorePct}%) · `
              + `Time: ${formatClock(result.elapsedSeconds)} / ${formatClock(result.timeLimitSeconds)}`,
          ]),
        ]),
        el('div', { className: 'pill-row' }, [
          hasScaledScore
            ? el('span', { className: 'pill' }, [`${result.scaledScore} / ${result.maxScaledScore}`])
            : null,
          el('span', {
            className: `pill ${result.passed ? 'exam-badge-pass' : 'exam-badge-fail'}`,
          }, [result.passed ? 'PASSED (≥ 60%)' : 'NEEDS REVIEW (< 60%)']),
          result.timedOut
            ? el('span', { className: 'pill mock-exam-badge-warn' }, ['Submitted after time limit'])
            : null,
        ]),
      ]),
      el('progress', {
        className: 'mock-exam-overall-progress',
        value: String(scorePct),
        max: '100',
        'aria-label': `Overall mock exam score: ${scorePct}%`,
      }),
      el('div', { className: 'mock-exam-section-breakdown' }, (result.sectionScores || []).map((sec) => {
        const pct = Math.round(Number(sec.accuracy || 0) * 100);
        return el('div', { className: 'mock-exam-section-score-row' }, [
          el('span', { className: 'mock-exam-section-name' }, [sec.label || sec.section]),
          el('progress', {
            className: 'mock-exam-section-progress',
            value: String(pct),
            max: '100',
            'aria-label': `${sec.label}: ${pct}%`,
          }),
          el('span', { className: 'pill' }, [`${sec.correct}/${sec.total} (${pct}%)`]),
        ]);
      })),
      el('div', { className: 'mock-exam-results-actions' }, [
        el('button', {
          type: 'button',
          className: 'btn primary',
          onClick: () => renderSetup(),
        }, ['Take Another Exam']),
      ]),
    ]);

    let missedCard = null;
    if (missedEntries.length > 0) {
      const enrollStatusEl = el('div', { className: 'feedback-banner hidden', 'aria-live': 'polite' });
      const enrollBtn = el('button', {
        type: 'button',
        className: 'btn primary',
        disabled: missedEnrolled,
      }, [missedEnrolled ? 'Missed Words Enrolled ✓' : 'Review & Enroll Missed Words']);

      enrollBtn.addEventListener('click', async () => {
        if (missedEnrolled) return;
        enrollBtn.disabled = true;
        try {
          const entryIds = missedEntries.map((m) => m.entryId);
          const enrollRes = await request('/api/flashcards/enroll-batch', {
            method: 'POST',
            body: JSON.stringify({
              entryIds,
              cardType: 'recognition',
            }),
          });
          missedEnrolled = true;
          enrollBtn.textContent = 'Missed Words Enrolled ✓';
          const countMsg = enrollRes && typeof enrollRes.enrolledCount === 'number'
            ? `Enrolled ${enrollRes.enrolledCount} new card${enrollRes.enrolledCount === 1 ? '' : 's'} `
              + `from ${entryIds.length} missed word${entryIds.length === 1 ? '' : 's'}.`
            : `Enrolled ${entryIds.length} missed word${entryIds.length === 1 ? '' : 's'} into SRS.`;
          enrollStatusEl.className = 'feedback-banner ok';
          enrollStatusEl.textContent = countMsg;
          notify(countMsg, 'success');
          if (onEnrolledMissed) {
            onEnrolledMissed(enrollRes, missedEntries);
          }
        } catch (err) {
          enrollBtn.disabled = false;
          enrollStatusEl.className = 'feedback-banner bad';
          enrollStatusEl.textContent = err.message || 'Could not enroll missed words.';
          notify(err.message || 'Could not enroll missed words.', 'error');
        }
      });

      const missedList = el('ul', { className: 'mock-exam-missed-list' }, missedEntries.map((item) => el('li', {
        className: 'mock-exam-missed-item',
      }, [
        el('span', { className: 'mock-exam-missed-hanzi', lang: 'zh-Hans' }, [item.simplified]),
        el('span', { className: 'muted' }, [item.primaryPinyin]),
        el('span', {}, [item.primaryDefinition]),
        el('span', { className: 'pill' }, [item.section]),
      ])));

      missedCard = el('section', { className: 'card mock-exam-missed-card' }, [
        el('div', { className: 'entry-top' }, [
          el('div', {}, [
            el('h3', { className: 'lesson-section-heading' }, [
              `Missed Words (${missedEntries.length})`,
            ]),
            el('p', { className: 'muted' }, [
              'Enroll all missed vocabulary into your spaced-repetition deck with one click.',
            ]),
          ]),
          enrollBtn,
        ]),
        enrollStatusEl,
        missedList,
      ]);
    }

    const reviewList = el('div', { className: 'mock-exam-review-list' });
    (result.results || []).forEach((item, idx) => {
      const charNodes = Array.isArray(item.characterResults) && item.characterResults.length > 0
        ? el('div', { className: 'pill-row' }, item.characterResults.map((cr) => el('span', {
          className: `pill ${cr.passed ? 'exam-badge-pass' : 'exam-badge-fail'}`,
          lang: 'zh-Hans',
        }, [`${cr.character}: ${cr.passed ? '✓' : '✗'}`])))
        : null;

      reviewList.appendChild(el('div', {
        className: `mock-exam-review-item ${item.correct ? 'is-correct' : 'is-incorrect'}`,
      }, [
        el('div', { className: 'entry-top' }, [
          el('strong', {}, [`Q${idx + 1} · ${item.questionType}`]),
          el('span', {
            className: `pill ${item.correct ? 'exam-badge-pass' : 'exam-badge-fail'}`,
          }, [item.correct ? '✓ Correct' : '✗ Missed']),
        ]),
        el('div', { className: 'mock-exam-review-answers' }, [
          el('span', {}, ['Expected: ']),
          el('strong', { lang: containsHanzi(item.expectedAnswer) ? 'zh-Hans' : null }, [item.expectedAnswer]),
          el('span', {}, [' · Your answer: ']),
          el('span', { lang: containsHanzi(item.submittedAnswer) ? 'zh-Hans' : null }, [item.submittedAnswer]),
        ]),
        el('p', { className: 'muted mock-exam-review-explanation', lang: containsHanzi(item.explanation) ? 'zh-Hans' : null }, [
          item.explanation,
        ]),
        charNodes,
      ]));
    });

    const reviewCard = el('section', { className: 'card mock-exam-review-card' }, [
      el('h3', { className: 'lesson-section-heading' }, ['Question-by-Question Review']),
      reviewList,
    ]);

    containerEl.appendChild(el('div', { className: 'mock-exam-results-shell' }, [
      summaryCard,
      missedCard,
      reviewCard,
    ]));
  }

  /**
   * Mounts the mock exam controller into {@code container}.
   * @param {HTMLElement} container
   * @param {{ initialLevel?: number }} [mountOptions]
   */
  function mount(container, mountOptions = {}) {
    if (!container) return;
    containerEl = container;
    if (mountOptions.initialLevel) {
      selectedLevel = Math.max(1, Math.min(7, Number(mountOptions.initialLevel)));
    }
    if (activeSession) {
      if (!submitting) {
        const limitSeconds = Number(activeSession.timeLimitSeconds || 900);
        const elapsedSeconds = Math.max(0, Math.floor((Date.now() - startedAtMs) / 1000));
        remainingSeconds = Math.max(0, limitSeconds - elapsedSeconds);
        if (remainingSeconds <= 0) {
          if (reviewMode) {
            renderReviewScreen();
          } else {
            renderActiveExam();
          }
          notify('Time is up! Submitting your mock exam…', 'info');
          submitExam(true);
          return;
        }
        startCountdown();
      }
      if (reviewMode) {
        renderReviewScreen();
      } else {
        renderActiveExam();
      }
    } else if (lastResult) {
      renderResults(lastResult);
    } else {
      renderSetup();
    }
  }

  return {
    mount,
    startExam,
    submitExam,
    dispose,
    isExamActive: () => Boolean(activeSession),
    getLastResult: () => lastResult,
  };
}
