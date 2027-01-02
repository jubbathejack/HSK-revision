import { apiRequest } from './api.js';
import { createCanvasSettingsButton } from './canvas-settings.js';
import { HanziCanvas, getCanvasSettings, updateCanvasSettings } from './canvas.js';
import { buildEtymologyCard, renderIdsDecomposition } from './components.js';
import {
  createAutoAdvanceToggle,
  createMultiCharWriter,
  getAutoAdvanceDelayMs,
} from './multi-char-writer.js';
import { playRejectThud, playStrokeSnap } from './sfx.js';
import { formatStrokeFailureMessage, matchSingleStrokeClient } from './stroke-matcher.js';

const STEP_DEFS = [
  { num: '1', full: '1. Overview', short: 'Intro' },
  { num: '2', full: '2. Vocabulary', short: 'Vocab' },
  { num: '3', full: '3. Grammar & Phrases', short: 'Grammar' },
  { num: '4', full: '4. Writing Drill', short: 'Write' },
  { num: '5', full: '5. Checkpoint Quiz', short: 'Quiz' },
];

const LEVEL_PILL_OPTIONS = [
  { value: '0', label: 'All' },
  { value: '1', label: 'HSK 1' },
  { value: '2', label: 'HSK 2' },
  { value: '3', label: 'HSK 3' },
  { value: '4', label: 'HSK 4' },
  { value: '5', label: 'HSK 5' },
  { value: '6', label: 'HSK 6' },
  { value: '7', label: 'HSK 7–9' },
];

/**
 * Creates the controller managing the Lessons curriculum directory and 5-step guided player.
 * @param {{
 *   el: Function,
 *   clearNode: Function,
 *   hskBadge: Function,
 *   formatHskLevel?: Function,
 *   renderPhraseElement: Function,
 *   openEntryDetailModal: Function,
 *   showWordLookupModal: Function,
 *   openModal: Function,
 *   closeModal?: Function,
 *   enrollEntry: Function,
 *   audioPlayer: { stop: Function },
 *   createAudioControls: Function,
 *   createSpeakToggle: Function,
 *   disposeSpeechWidgets: Function,
 *   onDailyPlanAction?: Function
 * }} deps
 * @returns {{ init: Function, onTabActivated: Function, openLesson: Function, stopAnimations: Function }}
 */
export function createLessonsController(deps) {
  const {
    el,
    clearNode,
    hskBadge,
    formatHskLevel: formatLevelDep,
    renderPhraseElement,
    openEntryDetailModal,
    showWordLookupModal,
    openModal,
    closeModal,
    enrollEntry,
    audioPlayer,
    createAudioControls,
    createSpeakToggle,
    disposeSpeechWidgets,
    onDailyPlanAction,
    onComponentClick,
    onCramLesson,
    showDailyPlan = true,
  } = deps;

  const formatHskLevel = formatLevelDep || ((lvl) => (Number(lvl) === 7 ? '7–9' : String(lvl)));

  const state = {
    loadedOnce: false,
    levelFilter: '0',
    statusFilter: 'all',
    searchQuery: '',
    page: 0,
    pageSize: 24,
    directoryData: null,
    dailyPlan: null,
    activeLesson: null,
    activeStep: 0,
    hwFilter: 'new',
    hwMode: 'guided',
    hwActiveChar: null,
    hwActiveCharData: null,
    hwCanvas: null,
    hwTileEls: new Map(),
    hwStatsPill: null,
    hwFeedbackEl: null,
    hwAutoAdvanceTimer: null,
    quizSession: null,
    quizIndex: 0,
    quizAnswers: [],
    quizResult: null,
    quizCanvas: null,
    quizWriter: null,
    enrollFeedbackText: '',
    enrollFeedbackOk: true,
  };

  function getRoot() {
    return document.getElementById('lessons-root');
  }

  function makeTextEl(tag, className, text) {
    const node = document.createElement(tag);
    if (className) {
      node.className = className;
    }
    node.textContent = String(text ?? '');
    return node;
  }

  function isLessonsTabActive() {
    const panel = document.getElementById('tab-lessons');
    return Boolean(panel && panel.classList.contains('active'));
  }

  function syncMobileLessonChrome() {
    document.body.classList.toggle('mobile-lesson-active', Boolean(state.activeLesson) && isLessonsTabActive());
  }

  function scrollToTop() {
    window.scrollTo({ top: 0, behavior: 'instant' });
  }

  function clearHwAutoAdvance() {
    if (state.hwAutoAdvanceTimer !== null) {
      window.clearTimeout(state.hwAutoAdvanceTimer);
      state.hwAutoAdvanceTimer = null;
    }
  }

  function stopAnimations() {
    clearHwAutoAdvance();
    if (audioPlayer) {
      audioPlayer.stop();
    }
    if (disposeSpeechWidgets) {
      disposeSpeechWidgets('lessons');
    }
    if (state.hwCanvas) {
      state.hwCanvas.stopAnimation();
    }
    if (state.quizCanvas) {
      state.quizCanvas.stopAnimation();
    }
    if (state.quizWriter) {
      state.quizWriter.dispose();
      state.quizWriter = null;
    }
  }

  function statusLabel(status) {
    if (status === 'completed') return 'Completed';
    if (status === 'in_progress') return 'In Progress';
    return 'Not Started';
  }

  function statusClass(status) {
    if (status === 'completed') return 'status-completed';
    if (status === 'in_progress') return 'status-in-progress';
    return 'status-not-started';
  }

  async function loadDirectory() {
    state.loadedOnce = true;
    const [data, dailyPlan] = await Promise.all([
      apiRequest(`/api/lessons?level=${encodeURIComponent(state.levelFilter)}`),
      apiRequest('/api/progress/daily-plan').catch(() => null),
    ]);
    state.directoryData = data;
    state.dailyPlan = dailyPlan;
    if (!state.activeLesson) {
      renderDirectory();
    }
  }

  async function openLesson(lessonId) {
    stopAnimations();
    state.hwCanvas = null;
    state.quizCanvas = null;
    state.quizSession = null;
    state.quizIndex = 0;
    state.quizAnswers = [];
    state.quizResult = null;
    state.enrollFeedbackText = '';

    const lesson = await apiRequest(`/api/lessons/${lessonId}`);
    state.activeLesson = lesson;
    const step = lesson.progress?.currentStep ?? 0;
    state.activeStep = Math.max(0, Math.min(4, step));

    const hasNewChars = (lesson.characters || []).some((ch) => ch.isNewInLesson);
    state.hwFilter = hasNewChars ? 'new' : 'all';
    state.hwActiveChar = null;
    state.hwActiveCharData = null;

    renderPlayer();
    syncMobileLessonChrome();
    scrollToTop();
  }

  async function backToDirectory() {
    stopAnimations();
    state.activeLesson = null;
    state.hwCanvas = null;
    state.quizCanvas = null;
    syncMobileLessonChrome();
    await loadDirectory();
    renderDirectory();
    scrollToTop();
  }

  async function persistProgress(payload) {
    if (!state.activeLesson) return null;
    const updated = await apiRequest(`/api/lessons/${state.activeLesson.id}/progress`, {
      method: 'POST',
      body: JSON.stringify(payload),
    });
    state.activeLesson.progress = updated;
    if (payload.passedHandwritingChar) {
      const ch = (state.activeLesson.characters || []).find(
        (item) => item.character === payload.passedHandwritingChar,
      );
      if (ch) {
        ch.passedInLesson = true;
      }
    }
    return updated;
  }

  async function goToStep(stepIndex, extraPayload = {}) {
    stopAnimations();
    state.activeStep = stepIndex;
    await persistProgress({ currentStep: stepIndex, ...extraPayload });
    renderPlayer();
    scrollToTop();
  }

  let searchDebounceTimer = null;
  let directoryResultsHost = null;

  function clearSearchDebounce() {
    if (searchDebounceTimer !== null) {
      window.clearTimeout(searchDebounceTimer);
      searchDebounceTimer = null;
    }
  }

  function renderDirectoryResults() {
    const host = directoryResultsHost;
    const data = state.directoryData;
    if (!host || !data) {
      return;
    }
    clearNode(host);

    const queryLower = state.searchQuery.trim().toLowerCase();
    const filtered = (data.lessons || []).filter((lesson) => {
      if (state.statusFilter !== 'all' && lesson.progress?.status !== state.statusFilter) {
        return false;
      }
      if (!queryLower) {
        return true;
      }
      const haystack = `${lesson.title} ${lesson.summary} unit ${lesson.lessonNumber} hsk ${formatHskLevel(lesson.hskLevel)}`.toLowerCase();
      return haystack.includes(queryLower);
    });

    if (filtered.length === 0) {
      host.appendChild(el('div', { className: 'card' }, [
        el('p', { className: 'muted' }, ['No lessons match the current filter.']),
      ]));
      return;
    }

    const totalPages = Math.max(1, Math.ceil(filtered.length / state.pageSize));
    if (state.page >= totalPages) {
      state.page = totalPages - 1;
    }
    const startIdx = state.page * state.pageSize;
    const pageItems = filtered.slice(startIdx, startIdx + state.pageSize);

    const grid = el('div', { className: 'lesson-grid' });
    for (const lesson of pageItems) {
      const prog = lesson.progress || { status: 'not_started', currentStep: 0, attemptsCount: 0, bestQuizScore: 0 };
      const dots = el('div', { className: 'lesson-step-dots' });
      for (let i = 0; i < 5; i++) {
        let dotCls = 'step-dot';
        if (prog.status === 'completed' || i < prog.currentStep) {
          dotCls += ' done';
        } else if (prog.status === 'in_progress' && i === prog.currentStep) {
          dotCls += ' current';
        }
        dots.appendChild(el('span', { className: dotCls }));
      }

      const metaRight = prog.attemptsCount > 0
        ? `Best: ${Math.round(prog.bestQuizScore * 100)}%`
        : `~${lesson.estimatedMinutes} min`;

      const card = el('article', {
        className: 'card lesson-card',
        tabIndex: 0,
        onClick: () => openLesson(lesson.id),
      }, [
        el('div', { className: 'lesson-card-header' }, [
          el('div', { className: 'lesson-card-badges' }, [
            hskBadge(lesson.hskLevel),
            el('span', { className: 'pill' }, [`Unit ${lesson.lessonNumber}`]),
          ]),
          el('span', { className: `pill ${statusClass(prog.status)}` }, [statusLabel(prog.status)]),
        ]),
        el('h3', { className: 'lesson-card-title' }, [lesson.title]),
        el('p', { className: 'lesson-card-summary' }, [lesson.summary]),
        dots,
        el('div', { className: 'lesson-card-meta' }, [
          el('span', {}, [`${lesson.wordCount} words · ${lesson.newCharCount} new chars`]),
          el('span', {}, [metaRight]),
        ]),
        prog.status !== 'completed'
          ? el('div', { className: 'lesson-card-actions' }, [
            el('button', {
              type: 'button',
              className: 'btn secondary small',
              onClick: async (ev) => {
                ev.stopPropagation();
                await openLesson(lesson.id);
                if (state.activeLesson && state.activeLesson.id === lesson.id) {
                  state.activeStep = 4;
                  startCheckpointQuiz(state.activeLesson);
                }
              },
            }, ['Test Out']),
          ])
          : null,
      ]);
      card.addEventListener('keydown', (ev) => {
        if (ev.key === 'Enter' || ev.key === ' ') {
          ev.preventDefault();
          openLesson(lesson.id);
        }
      });
      grid.appendChild(card);
    }

    host.appendChild(grid);
    if (totalPages > 1) {
      const pagRow = el('div', { className: 'pagination-row lesson-pagination' });
      if (state.page > 0) {
        pagRow.appendChild(el('button', {
          type: 'button',
          className: 'btn secondary',
          onClick: () => {
            state.page = Math.max(0, state.page - 1);
            renderDirectoryResults();
          },
        }, ['Previous']));
      }
      pagRow.appendChild(el('span', { className: 'pagination-meta' }, [
        `Page ${state.page + 1} of ${totalPages} (${filtered.length} lessons)`,
      ]));
      if (state.page + 1 < totalPages) {
        pagRow.appendChild(el('button', {
          type: 'button',
          className: 'btn secondary',
          onClick: () => {
            state.page = Math.min(totalPages - 1, state.page + 1);
            renderDirectoryResults();
          },
        }, ['Next']));
      }
      host.appendChild(pagRow);
    }
  }

  function renderDirectory() {
    const root = getRoot();
    if (!root) return;
    clearSearchDebounce();
    clearNode(root);

    const stack = el('div', { className: 'lesson-directory-stack' });
    const data = state.directoryData;
    if (!data) {
      directoryResultsHost = null;
      stack.appendChild(el('p', { className: 'muted' }, ['Loading HSK 3.0 lessons...']));
      root.appendChild(stack);
      return;
    }

    const levelSelect = el('select', { 'aria-label': 'Filter lessons by HSK level' }, [
      el('option', { value: '0' }, ['All Levels (386)']),
      el('option', { value: '1' }, ['HSK Level 1 (15)']),
      el('option', { value: '2' }, ['HSK Level 2 (10)']),
      el('option', { value: '3' }, ['HSK Level 3 (25)']),
      el('option', { value: '4' }, ['HSK Level 4 (40)']),
      el('option', { value: '5' }, ['HSK Level 5 (64)']),
      el('option', { value: '6' }, ['HSK Level 6 (72)']),
      el('option', { value: '7' }, ['HSK Level 7–9 (160)']),
    ]);
    levelSelect.value = state.levelFilter;
    levelSelect.addEventListener('change', async () => {
      state.levelFilter = levelSelect.value;
      state.page = 0;
      await loadDirectory();
    });

    const statusSelect = el('select', { 'aria-label': 'Filter lessons by completion status' }, [
      el('option', { value: 'all' }, ['All Statuses']),
      el('option', { value: 'in_progress' }, ['In Progress']),
      el('option', { value: 'not_started' }, ['Not Started']),
      el('option', { value: 'completed' }, ['Completed']),
    ]);
    statusSelect.value = state.statusFilter;
    statusSelect.addEventListener('change', () => {
      state.statusFilter = statusSelect.value;
      state.page = 0;
      renderDirectoryResults();
    });

    const searchInput = el('input', {
      type: 'search',
      className: 'search-input lesson-search-input',
      value: state.searchQuery,
      placeholder: 'Search lessons by title, topic, or unit...',
      'aria-label': 'Search lessons',
    });
    searchInput.addEventListener('input', () => {
      state.searchQuery = searchInput.value;
      state.page = 0;
      clearSearchDebounce();
      searchDebounceTimer = window.setTimeout(() => {
        searchDebounceTimer = null;
        renderDirectoryResults();
      }, 120);
    });

    const toolbar = el('div', { className: 'card toolbar lesson-filter-toolbar' }, [
      el('div', { className: 'lesson-filter-row' }, [
        el('div', { className: 'toolbar-group lesson-level-select-group' }, [
          el('label', {}, ['Level']),
          levelSelect,
        ]),
        searchInput,
        el('div', { className: 'toolbar-group lesson-status-select-group' }, [
          el('label', { className: 'lesson-status-label' }, ['Status']),
          statusSelect,
        ]),
      ]),
      el('div', { className: 'lesson-level-pills', role: 'group', 'aria-label': 'Filter lessons by HSK level' }, (
        LEVEL_PILL_OPTIONS.map((opt) => el('button', {
          type: 'button',
          className: `lesson-level-pill${state.levelFilter === opt.value ? ' active' : ''}`,
          'aria-pressed': String(state.levelFilter === opt.value),
          onClick: async () => {
            if (state.levelFilter === opt.value) return;
            state.levelFilter = opt.value;
            state.page = 0;
            await loadDirectory();
          },
        }, [opt.label]))
      )),
      el('div', { className: 'pill-row lesson-toolbar-meta' }, [
        el('span', { className: 'pill status-completed' }, [
          `Completed: ${data.completedLessons} / ${data.totalLessons}`,
        ]),
      ]),
    ]);

    if (showDailyPlan && state.dailyPlan && Array.isArray(state.dailyPlan.steps) && state.dailyPlan.steps.length > 0) {
      const plan = state.dailyPlan;
      const firstIncompleteId = (plan.steps.find((s) => !s.completed) || {}).id || null;
      const stepRows = plan.steps.map((step, idx) => {
        const isNext = !step.completed && step.id === firstIncompleteId;
        const btnCls = isNext ? 'btn primary small daily-plan-step-btn' : 'btn secondary small daily-plan-step-btn';
        return el('div', { className: `daily-plan-step${step.completed ? ' is-done' : ''}` }, [
          el('span', { className: 'daily-plan-step-index', 'aria-hidden': 'true' }, [
            step.completed ? '✓' : String(idx + 1),
          ]),
          el('div', { className: 'daily-plan-step-body' }, [
            el('div', { className: 'daily-plan-step-title' }, [step.title]),
            el('div', { className: 'daily-plan-step-sub muted' }, [step.subtitle]),
            el('div', { className: 'daily-plan-step-progress' }, [
              step.completed ? `${step.progressText} · Done` : `${step.progressText} · ~${step.estimatedMinutes} min`,
            ]),
          ]),
          el('button', {
            type: 'button',
            className: btnCls,
            onClick: () => {
              if (step.actionType === 'open_lesson' && step.lessonId) {
                openLesson(step.lessonId);
              } else if (typeof onDailyPlanAction === 'function') {
                onDailyPlanAction(step);
              }
            },
          }, [step.actionLabel]),
        ]);
      });

      const recLevel = Number(plan.recommendedLevel || 0);
      const remainingSteps = Math.max(0, plan.totalSteps - plan.completedSteps);
      const dailyCard = el('section', {
        className: 'card daily-plan-card',
        'aria-label': "Today's Study Plan",
      }, [
        el('div', { className: 'daily-plan-header' }, [
          el('div', { className: 'daily-plan-heading-group' }, [
            el('span', { className: 'lesson-hero-eyebrow' }, ["Today's Study Plan"]),
            el('h2', { className: 'daily-plan-title' }, [
              plan.completedSteps >= plan.totalSteps
                ? 'Daily study plan complete!'
                : `${remainingSteps} ${remainingSteps === 1 ? 'step' : 'steps'} left today`,
            ]),
          ]),
          el('div', { className: 'daily-plan-badges' }, [
            el('span', { className: 'pill' }, [`Streak: ${plan.streakDays}d`]),
            el('span', { className: `pill${plan.completedSteps >= plan.totalSteps ? ' status-completed' : ''}` }, [
              `${plan.completedSteps} / ${plan.totalSteps} done`,
            ]),
            el('span', { className: 'pill' }, [
              plan.estimatedMinutesRemaining > 0
                ? `~${plan.estimatedMinutesRemaining} min left`
                : 'All done today!',
            ]),
          ]),
        ]),
        el('progress', {
          className: 'curriculum-progress daily-plan-progress',
          value: String(plan.completedSteps),
          max: String(Math.max(1, plan.totalSteps)),
          'aria-label': "Today's Study Plan progress",
        }),
        el('div', { className: 'daily-plan-steps' }, stepRows),
        el('div', { className: 'daily-plan-quick-drills' }, [
          el('span', { className: 'muted' }, ['Intermediate Drills:']),
          el('button', {
            type: 'button',
            className: 'btn secondary small',
            lang: 'zh-Hans',
            onClick: () => {
              if (typeof onDailyPlanAction === 'function') {
                onDailyPlanAction({
                  actionType: 'start_quiz',
                  targetTab: 'practice',
                  level: recLevel,
                  quizMode: 'measure_word',
                  focusWeak: false,
                });
              }
            },
          }, ['量词 Measure Words']),
          el('button', {
            type: 'button',
            className: 'btn secondary small',
            lang: 'zh-Hans',
            onClick: () => {
              if (typeof onDailyPlanAction === 'function') {
                onDailyPlanAction({
                  actionType: 'start_quiz',
                  targetTab: 'practice',
                  level: recLevel,
                  quizMode: 'polyphone',
                  focusWeak: false,
                });
              }
            },
          }, ['多音字 Polyphones']),
        ]),
      ]);
      stack.appendChild(dailyCard);
    }

    if (data.nextRecommendedLessonId) {
      const recLesson = (data.lessons || []).find((l) => l.id === data.nextRecommendedLessonId);
      if (recLesson) {
        const recProg = recLesson.progress || { status: 'not_started', currentStep: 0 };
        const isResuming = recProg.status === 'in_progress';
        const heroDots = el('div', { className: 'lesson-step-dots lesson-hero-dots' });
        for (let i = 0; i < 5; i++) {
          let dotCls = 'step-dot';
          if (recProg.status === 'completed' || i < recProg.currentStep) {
            dotCls += ' done';
          } else if (isResuming && i === recProg.currentStep) {
            dotCls += ' current';
          }
          heroDots.appendChild(el('span', { className: dotCls }));
        }
        const recStepName = STEP_DEFS[Math.max(0, Math.min(4, recProg.currentStep || 0))].short;
        const heroCard = el('section', { className: 'card lesson-continue-hero' }, [
          el('div', { className: 'lesson-hero-main' }, [
            el('div', { className: 'lesson-card-badges' }, [
              el('span', { className: 'lesson-hero-eyebrow' }, [isResuming ? 'Continue Learning' : 'Up Next']),
              hskBadge(recLesson.hskLevel),
              el('span', { className: 'pill' }, [`Unit ${recLesson.lessonNumber}`]),
              el('span', { className: 'pill status-completed' }, [`${data.completedLessons} / ${data.totalLessons} done`]),
            ]),
            el('h2', { className: 'lesson-hero-title' }, [recLesson.title]),
            el('div', { className: 'lesson-hero-meta muted' }, [
              isResuming
                ? `Step ${Math.min(5, (recProg.currentStep || 0) + 1)} of 5 (${recStepName}) · ~${recLesson.estimatedMinutes} min`
                : `${recLesson.wordCount} words · ${recLesson.newCharCount} new chars · ~${recLesson.estimatedMinutes} min`,
            ]),
            heroDots,
          ]),
          el('div', { className: 'lesson-hero-cta' }, [
            el('button', {
              type: 'button',
              className: 'btn primary',
              onClick: () => openLesson(recLesson.id),
            }, [isResuming ? 'Continue Lesson →' : 'Start Lesson →']),
          ]),
        ]);
        stack.appendChild(heroCard);
      }
    }

    stack.appendChild(toolbar);
    directoryResultsHost = el('div', { className: 'lesson-results-host' });
    stack.appendChild(directoryResultsHost);
    root.appendChild(stack);
    renderDirectoryResults();
  }

  function renderPlayer() {
    clearSearchDebounce();
    directoryResultsHost = null;
    const root = getRoot();
    if (!root || !state.activeLesson) return;
    clearNode(root);

    const lesson = state.activeLesson;
    const prog = lesson.progress || {
      status: 'not_started',
      currentStep: 0,
      vocabReviewed: false,
      grammarReviewed: false,
      handwritingPassedChars: [],
      bestQuizScore: 0,
      attemptsCount: 0,
    };

    const isTakingQuiz = state.activeStep === 4 && Boolean(state.quizSession);
    const player = el('div', { className: `lesson-player${isTakingQuiz ? ' is-taking-quiz' : ''}` });

    const stepper = el('div', { className: 'lesson-stepper', role: 'tablist', 'aria-label': 'Lesson steps' });
    STEP_DEFS.forEach((stepDef, idx) => {
      const isDone = (idx === 0 && prog.status !== 'not_started')
        || (idx === 1 && prog.vocabReviewed)
        || (idx === 2 && prog.grammarReviewed)
        || (idx === 3 && areAllNewCharsPassed(lesson))
        || (idx === 4 && prog.status === 'completed');
      let btnCls = 'stepper-btn';
      if (state.activeStep === idx) {
        btnCls += ' active';
      } else if (isDone) {
        btnCls += ' done';
      }
      stepper.appendChild(el('button', {
        type: 'button',
        role: 'tab',
        'aria-selected': String(state.activeStep === idx),
        className: btnCls,
        onClick: () => goToStep(idx),
      }, [
        el('span', { className: 'step-label-full' }, [stepDef.full]),
        el('span', { className: 'step-mobile-inner' }, [
          el('span', { className: 'step-num-badge' }, [isDone ? '✓' : stepDef.num]),
          el('span', { className: 'step-label-short' }, [stepDef.short]),
        ]),
      ]));
    });

    const openLessonInfoSheet = () => {
      const content = el('div', { className: 'progress-stack' }, [
        el('div', { className: 'lesson-card-badges' }, [
          hskBadge(lesson.hskLevel),
          el('span', { className: 'pill' }, [`Lesson ${lesson.lessonNumber}`]),
          el('span', { className: `pill ${statusClass(prog.status)}` }, [statusLabel(prog.status)]),
          el('span', { className: 'pill' }, [`~${lesson.estimatedMinutes} min`]),
        ]),
        el('p', { className: 'lesson-card-summary' }, [lesson.summary]),
        (lesson.objectives || []).length > 0 ? el('div', { className: 'card' }, [
          el('h3', { className: 'lesson-section-heading' }, ['Lesson Objectives']),
          el('ul', { className: 'objectives-list' }, (lesson.objectives || []).map((obj) => el('li', {}, [obj]))),
        ]) : null,
      ]);
      openModal(lesson.title, content);
    };

    const mobileBar = el('div', { className: 'lesson-mobile-bar' }, [
      el('button', {
        type: 'button',
        className: 'btn-ghost-back',
        onClick: backToDirectory,
        'aria-label': 'Back to all lessons',
      }, ['‹ Lessons']),
      el('div', { className: 'lesson-mobile-title-block' }, [
        el('div', { className: 'lesson-mobile-title' }, [lesson.title]),
        el('div', { className: 'lesson-mobile-sub' }, [
          `HSK ${formatHskLevel(lesson.hskLevel)} · Lesson ${lesson.lessonNumber} · ~${lesson.estimatedMinutes} min`,
        ]),
      ]),
      el('button', {
        type: 'button',
        className: 'btn-icon-circle',
        onClick: openLessonInfoSheet,
        'aria-label': 'Lesson info and objectives',
      }, ['ⓘ']),
    ]);

    const headerCard = el('div', { className: 'card lesson-player-header' }, [
      mobileBar,
      el('div', { className: 'lesson-player-top' }, [
        el('div', {}, [
          el('div', { className: 'lesson-card-badges' }, [
            el('button', {
              type: 'button',
              className: 'btn secondary small',
              onClick: backToDirectory,
            }, ['← All Lessons']),
            hskBadge(lesson.hskLevel),
            el('span', { className: 'pill' }, [`Lesson ${lesson.lessonNumber}`]),
            el('span', { className: `pill ${statusClass(prog.status)}` }, [statusLabel(prog.status)]),
            el('span', { className: 'pill' }, [`~${lesson.estimatedMinutes} min`]),
          ]),
          el('h2', { className: 'lesson-player-heading' }, [lesson.title]),
          el('p', { className: 'lesson-card-summary' }, [lesson.summary]),
        ]),
      ]),
      stepper,
    ]);
    player.appendChild(headerCard);

    if (state.activeStep === 0) {
      player.appendChild(renderOverviewStep(lesson));
    } else if (state.activeStep === 1) {
      player.appendChild(renderVocabularyStep(lesson));
    } else if (state.activeStep === 2) {
      player.appendChild(renderGrammarPhrasesStep(lesson));
    } else if (state.activeStep === 3) {
      player.appendChild(renderWritingDrillStep(lesson));
    } else {
      player.appendChild(renderCheckpointStep(lesson));
    }

    root.appendChild(player);
    syncMobileLessonChrome();
  }

  function areAllNewCharsPassed(lesson) {
    const newChars = (lesson.characters || []).filter((c) => c.isNewInLesson);
    return newChars.length > 0 && newChars.every((c) => c.passedInLesson);
  }

  function renderOverviewStep(lesson) {
    const newCharsCount = (lesson.characters || []).filter((c) => c.isNewInLesson).length;
    const container = el('div', { className: 'progress-stack' });

    const statsCard = el('div', { className: 'card' }, [
      el('h3', { className: 'lesson-section-heading' }, ['Lesson Objectives']),
      el('ul', { className: 'objectives-list' }, (lesson.objectives || []).map((obj) => el('li', {}, [obj]))),
      el('div', { className: 'stats-grid lesson-quiz-actions' }, [
        el('div', { className: 'stat-box' }, [
          el('div', { className: 'muted' }, ['Vocabulary']),
          el('div', { className: 'stat-value' }, [`${(lesson.entries || []).length} words`]),
        ]),
        el('div', { className: 'stat-box' }, [
          el('div', { className: 'muted' }, ['Characters']),
          el('div', { className: 'stat-value' }, [`${newCharsCount} new / ${(lesson.characters || []).length}`]),
        ]),
        el('div', { className: 'stat-box' }, [
          el('div', { className: 'muted' }, ['Grammar & Phrases']),
          el('div', { className: 'stat-value' }, [
            `${(lesson.grammarNotes || []).length} / ${(lesson.phrases || []).length}`,
          ]),
        ]),
        el('div', { className: 'stat-box' }, [
          el('div', { className: 'muted' }, ['Pass Target']),
          el('div', { className: 'stat-value' }, ['80%']),
        ]),
      ]),
    ]);
    container.appendChild(statsCard);

    const previewCard = el('div', { className: 'card' }, [
      el('h3', { className: 'lesson-section-heading' }, ['Lesson Vocabulary Preview']),
      el('p', { className: 'muted' }, ['Tap any word to preview its readings, character breakdown, and phrases.']),
      el('div', { className: 'lesson-chip-grid' }, (lesson.entries || []).map((entry) => {
        const primary = entry.readings?.[0];
        return el('button', {
          className: 'word-chip',
          lang: 'zh-Hans',
          onClick: () => openEntryDetailModal(entry.id),
        }, [
          entry.simplified,
          primary ? el('span', { className: 'word-chip-pinyin' }, [primary.pinyinTone]) : null,
        ]);
      })),
    ]);
    container.appendChild(previewCard);

    container.appendChild(el('div', { className: 'lesson-footer-nav' }, [
      el('button', { className: 'btn secondary', onClick: backToDirectory }, ['← All Lessons']),
      el('div', { className: 'toolbar-actions' }, [
        typeof onCramLesson === 'function'
          ? el('button', {
            type: 'button',
            className: 'btn secondary',
            onClick: () => onCramLesson(lesson),
          }, ['Cram Vocab'])
          : null,
        lesson.progress?.status !== 'completed'
          ? el('button', {
            type: 'button',
            className: 'btn secondary',
            onClick: () => {
              state.activeStep = 4;
              startCheckpointQuiz(lesson);
            },
          }, ['Test Out'])
          : null,
        el('button', {
          className: 'btn primary',
          onClick: () => goToStep(1),
        }, ['Start Vocabulary →']),
      ]),
    ]));

    return container;
  }

  /**
   * Builds a lightweight client-side active-recall quick check card (up to 3 questions)
   * directly from bundled lesson entries, grammar examples, or phrases.
   * @param {string} title
   * @param {Array<{ prompt: string, promptLang?: string, answer: string, options: string[], optLang?: string }>} questions
   * @returns {HTMLElement | null}
   */
  function buildMicroQuickCheckCard(title, questions) {
    if (!questions || questions.length === 0) return null;
    const scorePill = el('span', { className: 'pill' }, [`0 / ${questions.length} checked`]);
    let answered = 0;
    let correct = 0;

    const qBlocks = questions.map((q, qi) => {
      const fb = el('div', { className: 'micro-quiz-fb muted', 'aria-live': 'polite' });
      const opts = q.options.map((opt) => el('button', {
        type: 'button',
        className: 'btn secondary small micro-quiz-opt',
        lang: q.optLang || undefined,
        onClick: () => {
          opts.forEach((b) => { b.disabled = true; });
          const isOk = opt === q.answer;
          answered += 1;
          if (isOk) {
            correct += 1;
            fb.className = 'micro-quiz-fb ok-text';
            fb.textContent = '✓ Correct!';
          } else {
            fb.className = 'micro-quiz-fb bad-text';
            fb.textContent = `✗ Answer: ${q.answer}`;
          }
          opts.forEach((b, bi) => {
            if (q.options[bi] === q.answer) b.classList.add('placement-opt-correct');
            else if (q.options[bi] === opt && !isOk) b.classList.add('placement-opt-wrong');
          });
          scorePill.textContent = `${correct} / ${answered} correct`;
          if (answered === questions.length && correct === questions.length) {
            scorePill.classList.add('status-completed');
          }
        },
      }, [opt]));

      return el('div', { className: 'micro-quiz-item' }, [
        el('div', { className: 'micro-quiz-prompt' }, [
          el('span', { className: 'muted' }, [`Q${qi + 1}. `]),
          el('span', { lang: q.promptLang || undefined }, [q.prompt]),
        ]),
        el('div', { className: 'micro-quiz-options' }, opts),
        fb,
      ]);
    });

    return el('details', { className: 'card micro-quiz-card', open: true }, [
      el('summary', { className: 'micro-quiz-summary' }, [
        el('span', {}, [title]),
        scorePill,
      ]),
      el('div', { className: 'micro-quiz-list' }, qBlocks),
    ]);
  }

  function renderVocabularyStep(lesson) {
    const container = el('div', { className: 'progress-stack' });
    const entries = lesson.entries || [];

    const vocabBarActions = [
      audioPlayer && typeof audioPlayer.playQueue === 'function' && entries.length > 0
        ? el('button', {
          type: 'button',
          className: 'btn secondary small',
          onClick: () => {
            const tracks = entries.map((entry) => {
              const pr = (entry.readings || []).find((r) => r.primary) || entry.readings?.[0] || {};
              return {
                clipKey: pr.audioClipKey || null,
                title: entry.simplified,
                pinyin: pr.pinyinTone || '',
                translation: pr.definition || '',
              };
            });
            audioPlayer.playQueue(tracks, 0);
          },
        }, ['▶ Commute Play'])
        : null,
      typeof onCramLesson === 'function'
        ? el('button', {
          type: 'button',
          className: 'btn secondary small',
          onClick: () => onCramLesson(lesson),
        }, ['Cram Vocab'])
        : null,
    ].filter(Boolean);
    if (vocabBarActions.length > 0) {
      container.appendChild(el('div', { className: 'card lesson-step-actions' }, [
        el('span', { className: 'muted' }, [`${entries.length} vocabulary words`]),
        el('div', { className: 'toolbar-actions' }, vocabBarActions),
      ]));
    }

    const grid = el('div', { className: 'lesson-vocab-grid' });
    for (const entry of entries) {
      const enrollBtn = el('button', {
        className: 'btn secondary small',
      }, [entry.enrolledInSrs ? 'In Flashcards ✓' : '+ Flashcards']);

      enrollBtn.addEventListener('click', async () => {
        await enrollEntry(entry.id, 'recognition');
        entry.enrolledInSrs = true;
        enrollBtn.textContent = 'In Flashcards ✓';
      });

      const primaryReading = (entry.readings || []).find((r) => r.primary) || entry.readings?.[0];
      const speakToggle = createSpeakToggle
        ? createSpeakToggle({
          targetType: 'entry',
          entryId: entry.id,
          expectedText: entry.simplified,
          expectedPinyin: primaryReading?.pinyinTone || primaryReading?.pinyinNumbered || '',
          audioClipKey: primaryReading?.audioClipKey || null,
        }, { scope: 'lessons', compact: true, label: 'Speak' })
        : null;

      const card = el('div', { className: 'card lesson-vocab-card' }, [
        el('div', { className: 'entry-top' }, [
          el('span', { className: 'hanzi-word', lang: 'zh-Hans' }, [entry.simplified]),
          hskBadge(entry.hskLevel),
        ]),
        el('div', { className: 'lesson-vocab-readings' }, (entry.readings || []).map((r) => el('p', {
          className: 'lesson-vocab-reading reading-audio-row',
        }, [
          r.primary ? '' : 'also: ',
          el('span', { className: 'pinyin-text' }, [r.pinyinTone]),
          ` — ${r.fullDefinition}`,
          createAudioControls ? createAudioControls(el, r.audioClipKey, {
            label: `Play ${entry.simplified} (${r.pinyinTone})`,
          }) : null,
        ]))),
        el('div', { className: 'toolbar-actions' }, [
          el('button', {
            className: 'btn secondary small',
            onClick: () => openEntryDetailModal(entry.id),
          }, ['Details']),
          enrollBtn,
          speakToggle ? speakToggle.button : null,
        ]),
        speakToggle ? speakToggle.slot : null,
      ]);
      grid.appendChild(card);
    }
    container.appendChild(grid);

    if (entries.length >= 2) {
      const vocabQuestions = entries.slice(0, 3).map((entry, idx) => {
        const primary = entry.readings?.[0] || {};
        const answer = primary.fullDefinition || primary.definition || primary.pinyinTone || entry.simplified;
        const distractors = entries
          .filter((_, di) => di !== idx)
          .map((e) => e.readings?.[0]?.fullDefinition || e.readings?.[0]?.definition || '')
          .filter((d) => d && d !== answer)
          .slice(0, 3);
        const options = [answer, ...distractors].sort((a, b) => a.localeCompare(b));
        return {
          prompt: entry.simplified,
          promptLang: 'zh-Hans',
          answer,
          options,
        };
      });
      const vQuiz = buildMicroQuickCheckCard('Quick Check: Recall Vocabulary (3 Qs)', vocabQuestions);
      if (vQuiz) container.appendChild(vQuiz);
    }

    const recCb = el('input', { type: 'checkbox' });
    recCb.checked = true;
    const recallCb = el('input', { type: 'checkbox' });
    const hwCb = el('input', { type: 'checkbox' });
    const dictationCb = el('input', { type: 'checkbox' });
    const listenCb = el('input', { type: 'checkbox' });
    const speakCb = el('input', { type: 'checkbox' });
    const clozeCb = el('input', { type: 'checkbox' });
    const toneDrawCb = el('input', { type: 'checkbox' });

    apiRequest('/api/flashcards/settings')
      .then((settings) => {
        const defaults = Array.isArray(settings?.defaultFacets) ? settings.defaultFacets : [];
        if (defaults.length === 0) return;
        recCb.checked = defaults.includes('recognition');
        recallCb.checked = defaults.includes('recall');
        hwCb.checked = defaults.includes('handwriting');
        dictationCb.checked = defaults.includes('dictation');
        listenCb.checked = defaults.includes('listening');
        speakCb.checked = defaults.includes('speaking');
        clozeCb.checked = defaults.includes('cloze');
        toneDrawCb.checked = defaults.includes('tone_draw');
      })
      .catch(() => {});

    const enrollFeedback = el('div', {
      className: state.enrollFeedbackText
        ? `feedback-banner ${state.enrollFeedbackOk ? 'ok' : 'bad'}`
        : 'feedback-banner',
    }, []);
    if (state.enrollFeedbackText) {
      enrollFeedback.textContent = state.enrollFeedbackText;
    }

    const enrollBox = el('details', { className: 'card lesson-enroll-box' }, [
      el('summary', { className: 'lesson-enroll-summary' }, [
        el('span', {}, [`Opt-In Flashcard Enrollment (${entries.length} words)`]),
      ]),
      el('div', { className: 'lesson-enroll-body' }, [
        el('p', { className: 'muted' }, [
          `Add all ${entries.length} vocabulary items from this lesson to your spaced-repetition queue (pre-filled from your default facets).`,
        ]),
        el('div', { className: 'enroll-checkbox-row' }, [
          el('label', { className: 'checkbox-label' }, [recCb, 'Recognition (Hanzi → Meaning)']),
          el('label', { className: 'checkbox-label' }, [recallCb, 'Recall (Meaning → Hanzi)']),
          el('label', { className: 'checkbox-label' }, [hwCb, 'Writing (Strict Stroke)']),
          el('label', { className: 'checkbox-label' }, [dictationCb, 'Dictation (听写: Audio → Write)']),
          el('label', { className: 'checkbox-label' }, [listenCb, 'Listening (Audio → Meaning)']),
          el('label', { className: 'checkbox-label' }, [speakCb, 'Speaking (Say Word & Tones)']),
          el('label', { className: 'checkbox-label' }, [clozeCb, '1T Cloze (Sentence)']),
          el('label', { className: 'checkbox-label' }, [toneDrawCb, 'Tone Draw (Contours)']),
        ]),
        el('div', { className: 'toolbar-actions' }, [
          el('button', {
            type: 'button',
            className: 'btn secondary',
            onClick: async () => {
              const cardTypes = [];
              if (recCb.checked) cardTypes.push('recognition');
              if (recallCb.checked) cardTypes.push('recall');
              if (hwCb.checked) cardTypes.push('handwriting');
              if (dictationCb.checked) cardTypes.push('dictation');
              if (listenCb.checked) cardTypes.push('listening');
              if (speakCb.checked) cardTypes.push('speaking');
              if (clozeCb.checked) cardTypes.push('cloze');
              if (toneDrawCb.checked) cardTypes.push('tone_draw');
              if (cardTypes.length === 0) {
                state.enrollFeedbackOk = false;
                state.enrollFeedbackText = 'Select at least one flashcard mode.';
                enrollFeedback.className = 'feedback-banner bad';
                enrollFeedback.textContent = state.enrollFeedbackText;
                return;
              }
              try {
                const res = await apiRequest(`/api/lessons/${lesson.id}/enroll-srs`, {
                  method: 'POST',
                  body: JSON.stringify({ cardTypes }),
                });
                state.enrollFeedbackOk = true;
                state.enrollFeedbackText = `Enrolled ${res.enrolledCount} new flashcard(s) across ${cardTypes.join(', ')}.`;
                enrollFeedback.className = 'feedback-banner ok';
                enrollFeedback.textContent = state.enrollFeedbackText;
              } catch (err) {
                state.enrollFeedbackOk = false;
                state.enrollFeedbackText = err.message;
                enrollFeedback.className = 'feedback-banner bad';
                enrollFeedback.textContent = state.enrollFeedbackText;
              }
            },
          }, [`Enroll All ${entries.length} Words in Flashcards`]),
        ]),
        enrollFeedback,
      ]),
    ]);
    enrollBox.open = window.innerWidth > 640 || Boolean(state.enrollFeedbackText);
    container.appendChild(enrollBox);

    container.appendChild(el('div', { className: 'lesson-footer-nav' }, [
      el('button', { type: 'button', className: 'btn secondary', onClick: () => goToStep(0) }, ['← Overview']),
      el('button', {
        type: 'button',
        className: 'btn primary',
        onClick: () => goToStep(2, { vocabReviewed: true }),
      }, [
        el('span', { className: 'label-full' }, ['Mark Vocabulary Reviewed & Continue →']),
        el('span', { className: 'label-short' }, ['Done · Grammar →']),
      ]),
    ]));

    return container;
  }

  function renderGrammarPhrasesStep(lesson) {
    const container = el('div', { className: 'progress-stack' });
    const phrases = lesson.phrases || [];
    if (audioPlayer && typeof audioPlayer.playQueue === 'function' && phrases.length > 0) {
      container.appendChild(el('div', { className: 'card lesson-step-actions' }, [
        el('span', { className: 'muted' }, [`${phrases.length} contextual phrases`]),
        el('button', {
          type: 'button',
          className: 'btn secondary small',
          onClick: () => {
            const tracks = phrases.map((p) => ({
              clipKey: p.audioClipKey || null,
              title: p.chineseText || '',
              pinyin: p.pinyin || '',
              translation: p.englishTranslation || '',
            }));
            audioPlayer.playQueue(tracks, 0);
          },
        }, ['▶ Commute Play']),
      ]));
    }

    const grammarStack = el('div', { className: 'grammar-stack' }, (lesson.grammarNotes || []).map((note) => el('div', {
      className: 'card grammar-card',
    }, [
      el('h3', { className: 'grammar-title' }, [note.title]),
      el('div', { className: 'grammar-pattern', lang: 'zh-Hans' }, [note.pattern]),
      el('p', { className: 'grammar-explanation' }, [note.explanation]),
      el('div', { className: 'grammar-examples' }, (note.examples || []).map((ex) => {
        const exSpeakToggle = createSpeakToggle
          ? createSpeakToggle({
            targetType: 'lesson_phrase',
            expectedText: ex.chinese,
            expectedPinyin: ex.pinyin,
            audioClipKey: ex.audioClipKey || null,
          }, { scope: 'lessons', compact: true, label: 'Speak' })
          : null;
        return el('div', {
          className: 'grammar-example-item',
        }, [
          el('div', { className: 'entry-top grammar-example-top' }, [
            el('button', {
              type: 'button',
              className: 'grammar-example-cn',
              lang: 'zh-Hans',
              onClick: () => showWordLookupModal(ex.chinese.slice(0, 32)),
            }, [ex.chinese]),
            el('div', { className: 'phrase-meta-actions' }, [
              createAudioControls ? createAudioControls(el, ex.audioClipKey, {
                label: `Play example ${ex.chinese}`,
              }) : null,
              exSpeakToggle ? exSpeakToggle.button : null,
            ]),
          ]),
          el('div', { className: 'pinyin-text' }, [ex.pinyin]),
          el('div', { className: 'muted' }, [ex.english]),
          exSpeakToggle ? exSpeakToggle.slot : null,
        ]);
      })),
    ])));
    container.appendChild(grammarStack);

    const phrasesCard = el('div', { className: 'card progress-stack' }, [
      el('h3', { className: 'lesson-section-heading' }, ['Contextual Example Phrases']),
      el('p', { className: 'muted' }, ['Tap any segmented word to open its dictionary definition and character stroke order.']),
      ...(lesson.phrases || []).map((p) => renderPhraseElement(p, { scope: 'lessons' })),
    ]);
    container.appendChild(phrasesCard);

    const gSources = [
      ...(lesson.grammarNotes || []).flatMap((n) => (n.examples || []).map((ex) => ({
        chinese: ex.chinese,
        english: ex.english,
      }))),
      ...(lesson.phrases || []).map((p) => ({
        chinese: p.chineseText,
        english: p.englishTranslation,
      })),
    ].filter((item) => item.chinese && item.english);
    if (gSources.length >= 2) {
      const uniqueSources = [];
      const seen = new Set();
      for (const s of gSources) {
        if (!seen.has(s.chinese)) {
          seen.add(s.chinese);
          uniqueSources.push(s);
        }
      }
      const gQuestions = uniqueSources.slice(0, 3).map((item, idx) => {
        const distractors = uniqueSources
          .filter((_, di) => di !== idx)
          .map((s) => s.english)
          .filter((e) => e && e !== item.english)
          .slice(0, 3);
        const options = [item.english, ...distractors].sort((a, b) => a.localeCompare(b));
        return {
          prompt: item.chinese,
          promptLang: 'zh-Hans',
          answer: item.english,
          options,
        };
      });
      const gQuiz = buildMicroQuickCheckCard('Quick Check: Grammar & Phrases', gQuestions);
      if (gQuiz) container.appendChild(gQuiz);
    }

    container.appendChild(el('div', { className: 'lesson-footer-nav' }, [
      el('button', { type: 'button', className: 'btn secondary', onClick: () => goToStep(1) }, ['← Vocabulary']),
      el('button', {
        type: 'button',
        className: 'btn primary',
        onClick: () => goToStep(3, { grammarReviewed: true }),
      }, [
        el('span', { className: 'label-full' }, ['Mark Grammar Reviewed & Continue →']),
        el('span', { className: 'label-short' }, ['Done · Writing →']),
      ]),
    ]));

    return container;
  }

  function getFilteredLessonChars(lesson) {
    const chars = lesson.characters || [];
    if (state.hwFilter === 'new') {
      const onlyNew = chars.filter((c) => c.isNewInLesson);
      if (onlyNew.length > 0) return onlyNew;
    }
    return chars;
  }

  function updateHwStatsAndTile(ch, passed) {
    if (!state.activeLesson) return;
    const tile = state.hwTileEls.get(ch);
    if (tile && passed) {
      tile.classList.add('passed');
    }
    if (state.hwStatsPill) {
      const newChars = (state.activeLesson.characters || []).filter((c) => c.isNewInLesson);
      const passedNew = newChars.filter((c) => c.passedInLesson).length;
      state.hwStatsPill.textContent = newChars.length > 0
        ? `Passed ${passedNew} / ${newChars.length} new chars`
        : `Passed ${(state.activeLesson.characters || []).filter((c) => c.passedInLesson).length} / ${(state.activeLesson.characters || []).length} chars`;
    }
  }

  function renderWritingDrillStep(lesson) {
    const container = el('div', { className: 'progress-stack' });
    const allChars = lesson.characters || [];
    const newChars = allChars.filter((c) => c.isNewInLesson);
    const visibleChars = getFilteredLessonChars(lesson);

    if (!state.hwActiveChar || !visibleChars.some((c) => c.character === state.hwActiveChar)) {
      const firstUnpassed = visibleChars.find((c) => !c.passedInLesson) || visibleChars[0];
      state.hwActiveChar = firstUnpassed ? firstUnpassed.character : null;
    }

    const statsPill = el('span', { className: 'pill' });
    state.hwStatsPill = statsPill;

    const newFilterBtn = el('button', {
      className: `btn small ${state.hwFilter === 'new' ? 'primary' : 'secondary'}`,
      disabled: newChars.length === 0,
      onClick: () => {
        state.hwFilter = 'new';
        state.hwActiveChar = null;
        renderPlayer();
      },
    }, [`New in Lesson (${newChars.length})`]);

    const allFilterBtn = el('button', {
      className: `btn small ${state.hwFilter === 'all' ? 'primary' : 'secondary'}`,
      onClick: () => {
        state.hwFilter = 'all';
        state.hwActiveChar = null;
        renderPlayer();
      },
    }, [`All Characters (${allChars.length})`]);

    state.hwTileEls = new Map();
    const charGrid = el('div', { className: 'lesson-char-grid' });
    for (const item of visibleChars) {
      let cls = 'char-tile';
      if (item.isNewInLesson) cls += ' is-new';
      if (item.passedInLesson) cls += ' passed';
      if (item.character === state.hwActiveChar) cls += ' active';

      const tile = el('button', {
        className: cls,
        onClick: () => selectLessonChar(item.character),
      }, [
        el('span', { className: 'glyph', lang: 'zh-Hans' }, [item.character]),
        el('span', { className: 'strokes-meta' }, [`${item.strokeCount}s`]),
        item.isNewInLesson ? el('span', { className: 'new-tag' }, ['new']) : null,
      ]);
      state.hwTileEls.set(item.character, tile);
      charGrid.appendChild(tile);
    }

    const openCharPickerSheet = () => {
      const sheetGrid = el('div', { className: 'lesson-char-sheet-grid' });
      for (const item of visibleChars) {
        let cls = 'char-tile';
        if (item.isNewInLesson) cls += ' is-new';
        if (item.passedInLesson) cls += ' passed';
        if (item.character === state.hwActiveChar) cls += ' active';
        sheetGrid.appendChild(el('button', {
          type: 'button',
          className: cls,
          onClick: () => {
            if (closeModal) {
              closeModal();
            }
            selectLessonChar(item.character);
          },
        }, [
          el('span', { className: 'glyph', lang: 'zh-Hans' }, [item.character]),
          el('span', { className: 'strokes-meta' }, [`${item.strokeCount}s`]),
          item.isNewInLesson ? el('span', { className: 'new-tag' }, ['new']) : null,
        ]));
      }
      openModal(`Characters (${visibleChars.length})`, el('div', { className: 'progress-stack' }, [
        el('p', { className: 'muted' }, ['Tap any character to jump straight to it.']),
        sheetGrid,
      ]));
    };

    const gridPickerBtn = el('button', {
      type: 'button',
      className: 'btn secondary small lesson-hw-grid-btn',
      onClick: openCharPickerSheet,
    }, ['Grid']);

    const sidebar = el('div', { className: 'card lesson-hw-chars' }, [
      el('div', { className: 'lesson-hw-filter-row' }, [newFilterBtn, allFilterBtn, gridPickerBtn]),
      statsPill,
      charGrid,
    ]);

    const heroChar = el('span', { className: 'hanzi-hero', lang: 'zh-Hans' }, [state.hwActiveChar || '—']);
    const pinyinEl = el('div', { className: 'pinyin-lg' });
    const metaEl = el('div', { className: 'muted' });
    const feedbackEl = el('div', { className: 'feedback-banner', 'aria-live': 'polite' });
    state.hwFeedbackEl = feedbackEl;

    const guidedBtn = el('button', {
      className: `btn small ${state.hwMode === 'guided' ? 'primary' : 'secondary'}`,
    }, ['Guided Order']);
    const freehandBtn = el('button', {
      className: `btn small ${state.hwMode === 'freehand' ? 'primary' : 'secondary'}`,
    }, ['Freehand Recall']);

    const canvasEl = el('canvas', { width: 1024, height: 1024 });
    const canvasFrame = el('div', { className: 'canvas-frame' }, [canvasEl]);
    const canvasStage = el('div', { className: 'canvas-stage' }, [canvasFrame]);

    const setFeedback = (type, msg) => {
      feedbackEl.className = `feedback-banner ${type}`;
      feedbackEl.textContent = msg;
    };

    const findNextUnpassedChar = () => {
      const list = getFilteredLessonChars(lesson);
      const currentIdx = list.findIndex((c) => c.character === state.hwActiveChar);
      const ordered = currentIdx >= 0
        ? [...list.slice(currentIdx + 1), ...list.slice(0, currentIdx + 1)]
        : list;
      return ordered.find((c) => !c.passedInLesson && c.character !== state.hwActiveChar) || null;
    };

    const hwMissedIndices = new Set();
    let hwConsecutiveMisses = 0;

    const evaluateLessonCanvas = async () => {
      if (!state.hwActiveCharData) return;
      const strokes = canvas.getCanonicalStrokes();
      if (strokes.length === 0) {
        setFeedback('bad', 'Draw the character first.');
        return;
      }
      try {
        const res = await apiRequest('/api/handwriting/evaluate', {
          method: 'POST',
          body: JSON.stringify({
            character: state.hwActiveCharData.character,
            mode: state.hwMode,
            strokes,
            missedStrokeIndices: Array.from(hwMissedIndices),
          }),
        });
        for (const fb of res.strokeResults) {
          canvas.setStrokeStatus(fb.strokeIndex, fb.matched ? 'ok' : 'bad');
        }
        let feedbackText = `${res.feedbackSummary} (Score: ${Math.round(res.overallScore * 100)}%)`;
        if (res.passed) {
          await persistProgress({
            currentStep: 3,
            passedHandwritingChar: state.hwActiveCharData.character,
          });
          updateHwStatsAndTile(state.hwActiveCharData.character, true);
          const delayMs = getAutoAdvanceDelayMs();
          if (delayMs > 0) {
            const nextChar = findNextUnpassedChar();
            if (nextChar) {
              clearHwAutoAdvance();
              feedbackText += ` Advancing to '${nextChar.character}' in ${(delayMs / 1000).toFixed(1)}s… (tap canvas to pause)`;
              state.hwAutoAdvanceTimer = window.setTimeout(() => {
                state.hwAutoAdvanceTimer = null;
                selectLessonChar(nextChar.character);
              }, delayMs);
            }
          }
        }
        setFeedback(res.passed ? 'ok' : 'bad', feedbackText);
      } catch (err) {
        setFeedback('bad', err.message);
      }
    };

    const canvas = new HanziCanvas(canvasEl, {
      onPointerDown: () => clearHwAutoAdvance(),
      onStrokeComplete: async (strokeIndex, points) => {
        if (!state.hwActiveCharData) {
          return;
        }
        const settings = getCanvasSettings();
        if (settings.writingFidelity === 'rawest' || !settings.liveStrokeRecognition) {
          return;
        }
        if (state.hwMode !== 'guided') {
          return;
        }
        const medians = state.hwActiveCharData.medians || [];
        if (strokeIndex >= medians.length) {
          playRejectThud();
          if (typeof canvas.flashRejectLastStroke === 'function') {
            canvas.flashRejectLastStroke();
          } else {
            canvas.rejectLastStroke();
          }
          setFeedback('bad', 'All expected strokes for this character are already complete.');
          return;
        }
        const res = matchSingleStrokeClient(points, medians[strokeIndex], 'guided');
        if (res.matched) {
          hwConsecutiveMisses = 0;
          canvas.setStrokeStatus(strokeIndex, 'ok');
          playStrokeSnap();
          if (canvas.getStrokeCount() === state.hwActiveCharData.strokeCount) {
            await evaluateLessonCanvas();
          } else {
            setFeedback('ok', `Stroke ${strokeIndex + 1} matched. Draw stroke ${strokeIndex + 2}.`);
          }
        } else {
          hwConsecutiveMisses += 1;
          hwMissedIndices.add(strokeIndex);
          playRejectThud();
          if (typeof canvas.flashRejectLastStroke === 'function') {
            canvas.flashRejectLastStroke();
          } else {
            canvas.rejectLastStroke();
          }
          if (hwConsecutiveMisses >= 3 && typeof canvas.pulseStrokeHint === 'function') {
            canvas.pulseStrokeHint(strokeIndex);
            setFeedback('bad', `Hint shown for stroke ${strokeIndex + 1}. Follow the pulsed guide.`);
          } else {
            setFeedback('bad', `${formatStrokeFailureMessage(strokeIndex, res.reason)} (${hwConsecutiveMisses}/3 before hint)`);
          }
        }
      },
    });
    state.hwCanvas = canvas;

    const etymologyPanel = el('div', { className: 'hw-etymology-panel' });
    const formatGridLabel = (style) => (style === 'mizige' ? 'Grid: 米' : style === 'tianzige' ? 'Grid: 田' : 'Grid: Off');
    const colorCompBtn = el('button', {
      type: 'button',
      className: 'btn secondary hw-action-util',
      'aria-pressed': 'false',
    }, ['Color Parts: Off']);
    colorCompBtn.addEventListener('click', () => {
      updateCanvasSettings({ colorByComponent: !getCanvasSettings().colorByComponent });
    });

    const selectLessonChar = async (ch) => {
      if (!ch) return;
      clearHwAutoAdvance();
      hwMissedIndices.clear();
      hwConsecutiveMisses = 0;
      state.hwActiveChar = ch;
      for (const [key, tile] of state.hwTileEls.entries()) {
        const isActive = key === ch;
        tile.classList.toggle('active', isActive);
        if (isActive && window.innerWidth <= 640) {
          tile.scrollIntoView({ behavior: 'smooth', inline: 'center', block: 'nearest' });
        }
      }
      try {
        const data = await apiRequest(`/api/handwriting/character?char=${encodeURIComponent(ch)}`);
        state.hwActiveCharData = data;
        heroChar.textContent = data.character;
        pinyinEl.textContent = (data.pinyin || []).join(', ');
        clearNode(metaEl);
        metaEl.appendChild(document.createTextNode(`Strokes: ${data.strokeCount} · Radical: ${data.radical || '—'} · `));
        metaEl.appendChild(renderIdsDecomposition(data.decomposition, { prefix: 'Decomposition: ' }));
        clearNode(etymologyPanel);
        const etyCard = buildEtymologyCard(el, data, {
          onComponentClick: typeof onComponentClick === 'function' ? onComponentClick : undefined,
        });
        if (etyCard) {
          etymologyPanel.appendChild(etyCard);
        }
        canvas.setShowGuide(state.hwMode === 'guided');
        canvas.setColorByComponent(Boolean(getCanvasSettings().colorByComponent));
        canvas.setCharacter(data);
        setFeedback(
          'info',
          state.hwMode === 'guided'
            ? `Guided strict order: draw stroke 1 of ${data.strokeCount}.`
            : `Freehand recall: write '${data.character}' in strict stroke order (${data.strokeCount} strokes), then tap Check.`,
        );
      } catch (err) {
        setFeedback('bad', `Character '${ch}' not found in stroke dataset.`);
      }
    };

    guidedBtn.addEventListener('click', () => {
      clearHwAutoAdvance();
      state.hwMode = 'guided';
      guidedBtn.className = 'btn small primary';
      freehandBtn.className = 'btn small secondary';
      canvas.setShowGuide(true);
      canvas.clear();
      if (state.hwActiveCharData) {
        setFeedback('info', `Guided strict order: draw stroke 1 of ${state.hwActiveCharData.strokeCount}.`);
      }
    });

    freehandBtn.addEventListener('click', () => {
      clearHwAutoAdvance();
      state.hwMode = 'freehand';
      freehandBtn.className = 'btn small primary';
      guidedBtn.className = 'btn small secondary';
      canvas.setShowGuide(false);
      canvas.clear();
      if (state.hwActiveCharData) {
        setFeedback('info', `Freehand recall: write '${state.hwActiveCharData.character}' in strict stroke order, then tap Check.`);
      }
    });

    const gridBtn = el('button', { type: 'button', className: 'btn secondary hw-action-util' }, [formatGridLabel(getCanvasSettings().gridStyle)]);
    gridBtn.addEventListener('click', () => {
      const style = canvas.cycleGrid();
      gridBtn.textContent = formatGridLabel(style);
    });

    const syncLessonCanvasControls = () => {
      if (!gridBtn.isConnected) {
        window.removeEventListener('hsk:canvas-settings-changed', syncLessonCanvasControls);
        return;
      }
      const settings = getCanvasSettings();
      gridBtn.textContent = formatGridLabel(settings.gridStyle);
      const colorOn = Boolean(settings.colorByComponent);
      colorCompBtn.textContent = colorOn ? 'Color Parts: On' : 'Color Parts: Off';
      colorCompBtn.classList.toggle('is-on', colorOn);
      colorCompBtn.setAttribute('aria-pressed', colorOn ? 'true' : 'false');
    };
    const initSettings = getCanvasSettings();
    const initColorOn = Boolean(initSettings.colorByComponent);
    colorCompBtn.textContent = initColorOn ? 'Color Parts: On' : 'Color Parts: Off';
    colorCompBtn.classList.toggle('is-on', initColorOn);
    colorCompBtn.setAttribute('aria-pressed', initColorOn ? 'true' : 'false');
    window.addEventListener('hsk:canvas-settings-changed', syncLessonCanvasControls);

    const nextUnpassedBtn = el('button', {
      type: 'button',
      className: 'btn secondary hw-action-next',
      onClick: () => {
        clearHwAutoAdvance();
        const list = getFilteredLessonChars(lesson);
        const currentIdx = list.findIndex((c) => c.character === state.hwActiveChar);
        const ordered = currentIdx >= 0
          ? [...list.slice(currentIdx + 1), ...list.slice(0, currentIdx + 1)]
          : list;
        const nextChar = ordered.find((c) => !c.passedInLesson) || ordered[0];
        if (nextChar) {
          selectLessonChar(nextChar.character);
        }
      },
    }, [
      el('span', { className: 'label-full' }, ['Next Unpassed →']),
      el('span', { className: 'label-short' }, ['Next →']),
    ]);

    const autoAdvanceBtn = createAutoAdvanceToggle(el);
    autoAdvanceBtn.classList.add('hw-action-auto');
    const settingsBtn = createCanvasSettingsButton(el);
    settingsBtn.classList.add('small');

    const workspace = el('div', { className: 'card lesson-hw-canvas-col' }, [
      el('div', { className: 'hw-header' }, [
        el('div', { className: 'hw-title-row' }, [
          heroChar,
          el('div', {}, [pinyinEl, metaEl]),
        ]),
        el('div', { className: 'hw-header-controls' }, [
          el('div', { className: 'mode-toggle', role: 'group', 'aria-label': 'Drill mode' }, [
            guidedBtn,
            freehandBtn,
          ]),
          settingsBtn,
        ]),
      ]),
      canvasStage,
      el('div', { className: 'hw-actions' }, [
        el('button', {
          type: 'button',
          className: 'btn secondary hw-action-util',
          onClick: () => {
            clearHwAutoAdvance();
            canvas.playStrokeOrderAnimation();
          },
        }, [
          el('span', { className: 'label-full' }, ['Animate Order']),
          el('span', { className: 'label-short' }, ['Animate']),
        ]),
        el('button', {
          type: 'button',
          className: 'btn secondary hw-action-util',
          onClick: () => {
            clearHwAutoAdvance();
            canvas.undo();
          },
        }, ['Undo']),
        el('button', {
          type: 'button',
          className: 'btn secondary hw-action-util',
          onClick: () => {
            clearHwAutoAdvance();
            canvas.clear();
            if (state.hwActiveCharData) {
              setFeedback('info', `Cleared. Ready for '${state.hwActiveCharData.character}'.`);
            }
          },
        }, ['Clear']),
        gridBtn,
        colorCompBtn,
        autoAdvanceBtn,
        el('button', {
          type: 'button',
          className: 'btn primary hw-action-primary',
          onClick: evaluateLessonCanvas,
        }, [
          el('span', { className: 'label-full' }, ['Check Strict Order']),
          el('span', { className: 'label-short' }, ['Check Order']),
        ]),
        nextUnpassedBtn,
      ]),
      feedbackEl,
      etymologyPanel,
    ]);

    updateHwStatsAndTile(null, false);
    if (state.hwActiveChar) {
      selectLessonChar(state.hwActiveChar);
    }

    container.appendChild(el('div', { className: 'lesson-hw-layout' }, [sidebar, workspace]));
    container.appendChild(el('div', { className: 'lesson-footer-nav' }, [
      el('button', { type: 'button', className: 'btn secondary', onClick: () => goToStep(2) }, [
        el('span', { className: 'label-full' }, ['← Grammar & Phrases']),
        el('span', { className: 'label-short' }, ['← Grammar']),
      ]),
      el('button', { type: 'button', className: 'btn primary', onClick: () => goToStep(4) }, [
        el('span', { className: 'label-full' }, ['Continue to Checkpoint Quiz →']),
        el('span', { className: 'label-short' }, ['Checkpoint Quiz →']),
      ]),
    ]));

    return container;
  }

  function findNextLessonInCurriculum(currentLesson) {
    const list = state.directoryData?.lessons || [];
    const idx = list.findIndex((l) => l.id === currentLesson.id);
    if (idx >= 0 && idx + 1 < list.length) {
      return list[idx + 1];
    }
    return null;
  }

  async function startCheckpointQuiz(lesson, retryEntryIds = null) {
    try {
      state.quizResult = null;
      state.quizAnswers = [];
      state.quizIndex = 0;
      const reqOpts = { method: 'POST' };
      if (Array.isArray(retryEntryIds) && retryEntryIds.length > 0) {
        reqOpts.body = JSON.stringify({ retryEntryIds });
      }
      state.quizSession = await apiRequest(`/api/lessons/${lesson.id}/quiz/start`, reqOpts);
      renderPlayer();
    } catch (err) {
      openModal('Quiz Error', makeTextEl('p', 'muted', err?.message || 'Could not start checkpoint quiz.'));
    }
  }

  async function submitCheckpointQuiz(lesson) {
    try {
      const res = await apiRequest(`/api/lessons/${lesson.id}/quiz/submit`, {
        method: 'POST',
        body: JSON.stringify({
          sessionId: state.quizSession.sessionId,
          answers: state.quizAnswers,
        }),
      });
      state.quizResult = res;
      state.quizSession = null;
      state.activeLesson.progress = res.updatedProgress;
      if (res.passedCheckpoint) {
        loadDirectory().catch(() => {});
      }
      renderPlayer();
    } catch (err) {
      openModal('Quiz Submission Error', makeTextEl('p', 'muted', err?.message || 'Could not submit quiz.'));
    }
  }

  function renderCheckpointStep(lesson) {
    const container = el('div', { className: 'progress-stack' });
    const prog = lesson.progress || { attemptsCount: 0, bestQuizScore: 0, status: 'not_started' };

    if (state.quizResult) {
      const res = state.quizResult;
      const qr = res.quizResult;
      const pct = Math.round(qr.score * 100);
      const threshPct = Math.round(res.passThreshold * 100);

      const banner = el('div', {
        className: `feedback-banner ${res.passedCheckpoint ? 'ok' : 'bad'}`,
      }, [
        res.passedCheckpoint
          ? `✓ Lesson Completed! Score: ${qr.correctCount} / ${qr.totalQuestions} (${pct}%)`
          : `Score: ${qr.correctCount} / ${qr.totalQuestions} (${pct}%) — Need ${threshPct}% to complete this lesson.`,
      ]);

      const enrollBanner = el('div', { className: 'feedback-banner' });
      const resultsList = el('div', { className: 'progress-stack lesson-quiz-results' }, (qr.results || []).map((r) => {
        const charChips = r.characterResults?.length
          ? el('div', { className: 'char-result-chip-row' }, r.characterResults.map((cr) => el('span', {
            className: `char-result-chip ${cr.passed ? 'ok' : 'bad'}`,
            lang: 'zh-Hans',
          }, [
            `${cr.character} ${cr.passed ? `✓ ${Math.round((cr.score || 0) * 100)}%` : '✗'}`,
          ])))
          : null;
        return el('div', {
          className: `feedback-banner ${r.correct ? 'ok' : 'bad'}`,
        }, [
          el('div', {}, [`${r.correct ? '✓' : '✗'} ${r.explanation} (Your answer: ${r.submittedAnswer})`]),
          charChips,
        ]);
      }));

      const missedEntryIds = Array.from(new Set(
        (qr.results || [])
          .filter((r) => !r.correct && r.entryId)
          .map((r) => Number(r.entryId))
          .filter((id) => Number.isFinite(id) && id > 0),
      ));

      const actions = el('div', { className: 'toolbar-actions lesson-quiz-actions' }, [
        missedEntryIds.length > 0
          ? el('button', {
            type: 'button',
            className: 'btn primary',
            onClick: () => startCheckpointQuiz(lesson, missedEntryIds),
          }, [`Drill Missed Items Only (${missedEntryIds.length})`])
          : null,
        el('button', {
          className: missedEntryIds.length > 0 ? 'btn secondary' : 'btn primary',
          onClick: () => startCheckpointQuiz(lesson),
        }, ['Retake Checkpoint Quiz']),
        el('button', {
          className: 'btn secondary',
          onClick: async () => {
            try {
              const srsSettings = await apiRequest('/api/flashcards/settings').catch(() => null);
              const cardTypes = Array.isArray(srsSettings?.defaultFacets) && srsSettings.defaultFacets.length > 0
                ? srsSettings.defaultFacets
                : ['recognition'];
              const enrollRes = await apiRequest(`/api/lessons/${lesson.id}/enroll-srs`, {
                method: 'POST',
                body: JSON.stringify({ cardTypes }),
              });
              enrollBanner.className = 'feedback-banner ok';
              enrollBanner.textContent = `Enrolled ${enrollRes.enrolledCount} new flashcard(s) across ${cardTypes.join(', ')}.`;
            } catch (err) {
              enrollBanner.className = 'feedback-banner bad';
              enrollBanner.textContent = err.message;
            }
          },
        }, ['Enroll Lesson in Flashcards']),
        el('button', { className: 'btn secondary', onClick: backToDirectory }, ['← Back to All Lessons']),
      ]);

      const nextLesson = findNextLessonInCurriculum(lesson);
      if (nextLesson) {
        actions.appendChild(el('button', {
          className: 'btn good',
          onClick: () => openLesson(nextLesson.id),
        }, [`Next Lesson: ${nextLesson.title} →`]));
      }

      container.appendChild(el('div', { className: 'card' }, [
        el('h3', { className: 'lesson-section-heading' }, ['Checkpoint Results']),
        banner,
        actions,
        enrollBanner,
        resultsList,
      ]));
      return container;
    }

    if (state.quizSession) {
      const questions = state.quizSession.questions || [];
      if (questions.length === 0) {
        container.appendChild(el('div', { className: 'card' }, [
          el('p', { className: 'muted' }, ['No checkpoint questions could be generated for this lesson.']),
        ]));
        return container;
      }

      const q = questions[state.quizIndex];
      const stage = el('div', { className: 'card quiz-stage' }, [
        el('div', { className: 'entry-top' }, [
          el('span', { className: 'pill' }, [`Question ${state.quizIndex + 1} / ${questions.length}`]),
          el('span', { className: 'pill' }, [q.questionType.replaceAll('_', ' ')]),
        ]),
        el('progress', {
          className: 'curriculum-progress lesson-quiz-progress',
          value: String(state.quizIndex + 1),
          max: String(Math.max(1, questions.length)),
          'aria-label': 'Checkpoint quiz progress',
        }),
        el('h2', { className: 'lesson-quiz-prompt', lang: 'zh-Hans' }, [q.promptText]),
        (q.audioClipKey && createAudioControls) ? el('div', { className: 'audio-prompt-box' }, [
          createAudioControls(el, q.audioClipKey, { label: 'Play question audio' }),
        ]) : null,
        q.hintText ? el('div', { className: 'muted' }, [
          q.questionType === 'tone' ? `Meaning: ${q.hintText}` : q.hintText,
        ]) : null,
      ]);

      if (q.questionType === 'handwriting' || q.questionType === 'dictation') {
        if (state.quizWriter) {
          state.quizWriter.dispose();
          state.quizWriter = null;
        }
        const isDictation = q.questionType === 'dictation';
        const targetChars = isDictation
          ? []
          : (q.targetCharacters?.length ? q.targetCharacters : (q.targetCharacter ? [q.targetCharacter] : []));
        const charCount = Math.max(1, q.targetCharacterCount || targetChars.length || 1);

        const writer = createMultiCharWriter(el, {
          mode: 'capture',
          characters: targetChars,
          characterCount: charCount,
          maskCharacters: isDictation,
          compact: false,
          onSubmit: async (characterStrokes) => {
            state.quizAnswers.push({
              entryId: q.entryId,
              questionType: q.questionType,
              promptText: q.promptText,
              submittedAnswer: q.questionType,
              strokes: characterStrokes.length === 1 ? characterStrokes[0] : null,
              targetCharacter: q.targetCharacter || null,
              speechAttemptId: null,
              characterStrokes,
            });
            state.quizIndex += 1;
            if (state.quizIndex >= questions.length) {
              await submitCheckpointQuiz(lesson);
            } else {
              renderPlayer();
            }
          },
        });
        state.quizWriter = writer;
        stage.appendChild(writer.element);
      } else {
        const optGrid = el('div', { className: 'quiz-options' }, (q.options || []).map((opt) => el('button', {
          className: 'btn quiz-opt',
          lang: 'zh-Hans',
          onClick: async () => {
            state.quizAnswers.push({
              entryId: q.entryId,
              questionType: q.questionType,
              promptText: q.promptText,
              submittedAnswer: opt,
              strokes: null,
              targetCharacter: null,
              speechAttemptId: null,
              characterStrokes: null,
            });
            state.quizIndex += 1;
            if (state.quizIndex >= questions.length) {
              await submitCheckpointQuiz(lesson);
            } else {
              renderPlayer();
            }
          },
        }, [opt])));
        stage.appendChild(optGrid);
      }

      container.appendChild(stage);
      return container;
    }

    const introCard = el('div', { className: 'card' }, [
      el('h3', { className: 'lesson-section-heading' }, ['Lesson Checkpoint Quiz']),
      el('p', {}, [
        `Test your mastery of all ${(lesson.entries || []).length} words in "${lesson.title}" with a 10-question mixed checkpoint (meaning, cloze, tones, and strict handwriting). Score 80% or higher to complete the lesson.`,
      ]),
      prog.attemptsCount > 0 ? el('p', { className: 'muted' }, [
        `Previous attempts: ${prog.attemptsCount} · Best score: ${Math.round(prog.bestQuizScore * 100)}%`,
      ]) : null,
      el('div', { className: 'toolbar-actions lesson-quiz-actions' }, [
        el('button', {
          className: 'btn primary',
          onClick: () => startCheckpointQuiz(lesson),
        }, [prog.attemptsCount > 0 ? 'Retake Checkpoint Quiz' : 'Start Checkpoint Quiz']),
      ]),
    ]);
    container.appendChild(introCard);

    container.appendChild(el('div', { className: 'lesson-footer-nav' }, [
      el('button', { className: 'btn secondary', onClick: () => goToStep(3) }, ['← Writing Drill']),
      el('button', { className: 'btn secondary', onClick: backToDirectory }, ['← All Lessons']),
    ]));

    return container;
  }

  return {
    init: () => loadDirectory().catch((err) => {
      const root = getRoot();
      if (root) {
        clearNode(root);
        root.appendChild(makeTextEl('p', 'muted', err?.message || 'Could not load lessons.'));
      }
    }),
    onTabActivated: () => {
      syncMobileLessonChrome();
      if (!state.loadedOnce) {
        loadDirectory();
      } else if (!state.activeLesson) {
        loadDirectory();
      }
    },
    openLesson,
    stopAnimations,
    syncMobileChrome: syncMobileLessonChrome,
    reset: () => backToDirectory().catch((err) => {
      const root = getRoot();
      if (root) {
        clearNode(root);
        root.appendChild(makeTextEl('p', 'muted', err?.message || 'Could not load lessons.'));
      }
    }),
  };
}
