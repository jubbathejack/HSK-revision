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
    if (typeof child === 'string' || typeof child === 'number') {
      node.appendChild(document.createTextNode(String(child)));
    } else {
      node.appendChild(child);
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
  let confirmPending = false;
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
   * Returns whether question at {@code index} has a saved local answer.
   * @param {number} index
   * @returns {boolean}
   */
  function isQuestionAnswered(index) {
    const entry = answersByIndex.get(index);
    if (!entry) return false;
    if (entry.questionType === 'handwriting') {
      return Array.isArray(entry.characterStrokes)
        && entry.characterStrokes.some((strokes) => Array.isArray(strokes) && strokes.length > 0);
    }
    return typeof entry.submittedAnswer === 'string' && entry.submittedAnswer.trim().length > 0;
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
      confirmPending = false;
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
    confirmPending = false;
    stopTimer();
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
      lastResult = result;
      submitting = false;
      renderResults(result);
      if (onExamCompleted) {
        onExamCompleted(result);
      }
      return result;
    } catch (err) {
      submitting = false;
      notify(err.message || 'Could not submit mock exam.', 'error');
      renderActiveExam(err.message || 'Could not submit mock exam.');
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
   * Switches to a specific question index safely, stopping audio and handwriting animations first.
   * @param {number} index
   */
  function goToQuestion(index) {
    if (!activeSession) return;
    const total = (activeSession.questions || []).length;
    if (index < 0 || index >= total) return;
    disposeActiveWriter();
    if (audio && typeof audio.stop === 'function') {
      audio.stop();
    }
    currentQuestionIndex = index;
    confirmPending = false;
    renderActiveExam();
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

    let answeredCount = 0;
    for (let i = 0; i < total; i++) {
      if (isQuestionAnswered(i)) {
        answeredCount += 1;
      }
    }

    timerDisplayEl = el('span', {
      className: 'pill mock-exam-timer',
      'aria-live': 'off',
      'aria-label': 'Remaining exam time',
    }, [formatClock(remainingSeconds)]);
    updateTimerDisplay();

    const submitTriggerBtn = el('button', {
      type: 'button',
      className: 'btn primary small',
      disabled: submitting,
      onClick: () => {
        if (answeredCount < total && !confirmPending) {
          confirmPending = true;
          renderActiveExam();
          return;
        }
        submitExam(false);
      },
    }, [confirmPending ? 'Confirm Submit' : 'Submit Exam']);

    const headerBar = el('div', { className: 'card mock-exam-header' }, [
      el('div', { className: 'mock-exam-header-meta' }, [
        el('span', { className: 'pill' }, [formatHskLevel(activeSession.hskLevel)]),
        el('span', { className: 'pill' }, [`Answered ${answeredCount} / ${total}`]),
        timerDisplayEl,
      ]),
      el('div', { className: 'mock-exam-header-actions' }, [
        submitTriggerBtn,
        el('button', {
          type: 'button',
          className: 'btn secondary small',
          onClick: () => {
            activeSession = null;
            renderSetup();
          },
        }, ['Exit']),
      ]),
    ]);

    const confirmBanner = confirmPending
      ? el('div', { className: 'feedback-banner mock-exam-confirm-banner', role: 'alert' }, [
        el('span', {}, [
          `${total - answeredCount} question${total - answeredCount === 1 ? '' : 's'} unanswered `
            + '(unanswered items count as missed). Submit now?',
        ]),
        el('div', { className: 'mock-exam-confirm-actions' }, [
          el('button', {
            type: 'button',
            className: 'btn primary small',
            onClick: () => submitExam(false),
          }, ['Yes, Submit Exam']),
          el('button', {
            type: 'button',
            className: 'btn secondary small',
            onClick: () => {
              confirmPending = false;
              renderActiveExam();
            },
          }, ['Keep Working']),
        ]),
      ])
      : null;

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
    const navPills = el('div', { className: 'mock-exam-nav-pills', 'aria-label': 'Question navigator' });
    for (let i = 0; i < total; i++) {
      const answered = isQuestionAnswered(i);
      const cls = ['mock-exam-nav-pill'];
      if (i === currentQuestionIndex) cls.push('is-current');
      if (answered) cls.push('is-answered');
      navPills.appendChild(el('button', {
        type: 'button',
        className: cls.join(' '),
        'aria-label': `Question ${i + 1}${answered ? ' (answered)' : ' (unanswered)'}`,
        'aria-current': i === currentQuestionIndex ? 'step' : null,
        onClick: () => goToQuestion(i),
      }, [String(i + 1)]));
    }

    // Active question body
    const saved = answersByIndex.get(currentQuestionIndex);
    const bodyChildren = [
      el('div', { className: 'entry-top' }, [
        el('span', { className: 'pill' }, [
          `Question ${currentQuestionIndex + 1} of ${total} · ${question.sectionLabel || question.section}`,
        ]),
        el('span', { className: 'muted' }, ['Deferred grading']),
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
      const playBtn = el('button', {
        type: 'button',
        className: 'btn primary',
      }, ['▶ Play Audio']);
      playBtn.addEventListener('click', () => {
        audio.play(question.audioClipKey, { rate: 1.0, buttonEl: playBtn });
      });

      const slowBtn = el('button', {
        type: 'button',
        className: 'btn secondary',
      }, ['0.75× Slow']);
      slowBtn.addEventListener('click', () => {
        audio.play(question.audioClipKey, { rate: 0.75, buttonEl: slowBtn });
      });

      bodyChildren.push(el('div', { className: 'mock-exam-audio-row' }, [playBtn, slowBtn]));
    }

    if (question.questionType === 'handwriting') {
      const chars = Array.isArray(question.targetCharacters) && question.targetCharacters.length > 0
        ? question.targetCharacters
        : (question.targetChar ? [question.targetChar] : []);
      const charCount = Number(question.targetCharacterCount || chars.length || 1);

      const savedBanner = el('div', {
        className: `feedback-banner${isQuestionAnswered(currentQuestionIndex) ? ' ok' : ''}`,
        'aria-live': 'polite',
      }, [
        isQuestionAnswered(currentQuestionIndex)
          ? 'Writing saved locally for final grading. You may redraw and save again to replace it.'
          : 'Draw each character in strict stroke order, then tap Submit to save your writing for final grading.',
      ]);

      activeWriter = makeWriter(el, {
        mode: 'capture',
        characters: chars,
        characterCount: charCount,
        maskCharacters: true,
        compact: false,
        onSubmit: (characterStrokes) => {
          answersByIndex.set(currentQuestionIndex, {
            questionType: 'handwriting',
            characterStrokes,
          });
          notify('Writing saved for final grading.', 'success');
          if (currentQuestionIndex + 1 < total) {
            goToQuestion(currentQuestionIndex + 1);
          } else {
            renderActiveExam();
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
      currentQuestionIndex + 1 < total
        ? el('button', {
          type: 'button',
          className: 'btn primary',
          onClick: () => goToQuestion(currentQuestionIndex + 1),
        }, ['Next →'])
        : el('button', {
          type: 'button',
          className: 'btn primary',
          onClick: () => {
            if (answeredCount < total && !confirmPending) {
              confirmPending = true;
              renderActiveExam();
              return;
            }
            submitExam(false);
          },
        }, ['Finish & Submit Exam']),
    ]);

    const questionCard = el('section', { className: 'card mock-exam-question-card' }, [
      ...bodyChildren,
      footerNav,
    ]);

    containerEl.appendChild(el('div', { className: 'mock-exam-shell' }, [
      headerBar,
      errorMessage ? el('div', { className: 'feedback-banner bad', role: 'alert' }, [errorMessage]) : null,
      confirmBanner,
      sectionTabs,
      navPills,
      questionCard,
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
    const missedEntries = Array.isArray(result.missedEntries) ? result.missedEntries : [];

    const summaryCard = el('section', { className: 'card mock-exam-results-summary' }, [
      el('div', { className: 'entry-top' }, [
        el('div', {}, [
          el('h2', { className: 'lesson-section-heading' }, [
            `${formatHskLevel(result.hskLevel)} Mock Exam Results`,
          ]),
          el('p', { className: 'muted' }, [
            `Score: ${result.correctCount} / ${result.totalQuestions} (${scorePct}%) · `
              + `Time: ${formatClock(result.elapsedSeconds)} / ${formatClock(result.timeLimitSeconds)}`,
          ]),
        ]),
        el('span', {
          className: `pill ${result.passed ? 'exam-badge-pass' : 'exam-badge-fail'}`,
        }, [result.passed ? 'PASSED (≥ 60%)' : 'NEEDS REVIEW (< 60%)']),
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
          renderActiveExam();
          notify('Time is up! Submitting your mock exam…', 'info');
          submitExam(true);
          return;
        }
        startCountdown();
      }
      renderActiveExam();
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
