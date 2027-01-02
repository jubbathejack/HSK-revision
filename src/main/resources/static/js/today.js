import { apiRequest } from './api.js';

const SVG_NS = 'http://www.w3.org/2000/svg';
const RING_RADIUS = 48;
const RING_CIRCUMFERENCE = 2 * Math.PI * RING_RADIUS;

/**
 * Creates the Today Hub controller presenting the daily goal ring, streak & due pills,
 * adaptive study plan checklist, quick launch tiles, and curriculum progress snapshot.
 *
 * @param {{
 *   el: Function,
 *   clearNode: Function,
 *   formatHskLevel: Function,
 *   onDailyPlanAction: (step: any) => void,
 *   onSwitchTab: (tabName: string, opts?: any) => void,
 *   onOpenDictionary: () => void,
 * }} deps
 */
export function createTodayController({
  el,
  clearNode,
  formatHskLevel,
  onDailyPlanAction,
  onSwitchTab,
  onOpenDictionary,
  onOpenOnboarding,
  onOpenPlacement,
  onPlanLoaded,
}) {
  let rootEl = null;
  let loadedOnce = false;

  /**
   * Builds the inline SVG Daily Goal Ring using pure SVG attributes (strict CSP safe).
   * @param {number} completed
   * @param {number} total
   * @returns {HTMLElement}
   */
  function buildGoalRing(completed, total) {
    const safeTotal = Math.max(1, Number(total) || 1);
    const ratio = Math.max(0, Math.min(1, (Number(completed) || 0) / safeTotal));
    const pct = Math.round(ratio * 100);
    const offset = RING_CIRCUMFERENCE * (1 - ratio);

    const svg = document.createElementNS(SVG_NS, 'svg');
    svg.setAttribute('class', 'today-ring-svg');
    svg.setAttribute('viewBox', '0 0 120 120');
    svg.setAttribute('role', 'img');
    svg.setAttribute('aria-label', `Daily goal ${pct}% complete (${completed} of ${total} steps)`);

    const track = document.createElementNS(SVG_NS, 'circle');
    track.setAttribute('class', 'today-ring-track');
    track.setAttribute('cx', '60');
    track.setAttribute('cy', '60');
    track.setAttribute('r', String(RING_RADIUS));

    const fill = document.createElementNS(SVG_NS, 'circle');
    fill.setAttribute('class', 'today-ring-fill');
    fill.setAttribute('cx', '60');
    fill.setAttribute('cy', '60');
    fill.setAttribute('r', String(RING_RADIUS));
    fill.setAttribute('stroke-dasharray', RING_CIRCUMFERENCE.toFixed(2));
    fill.setAttribute('stroke-dashoffset', offset.toFixed(2));

    svg.appendChild(track);
    svg.appendChild(fill);

    return el('div', { className: 'today-ring-wrap' }, [
      svg,
      el('div', { className: 'today-ring-label' }, [
        el('span', { className: 'today-ring-pct' }, [`${pct}%`]),
        el('span', { className: 'today-ring-sub' }, [`${completed}/${total} steps`]),
      ]),
    ]);
  }

  /**
   * Fetches daily plan and summary data and renders the Today Hub.
   * @returns {Promise<void>}
   */
  async function loadAndRender() {
    rootEl = document.getElementById('today-root');
    if (!rootEl) {
      return;
    }
    loadedOnce = true;

    const [plan, summary] = await Promise.all([
      apiRequest('/api/progress/daily-plan').catch(() => null),
      apiRequest('/api/progress/summary').catch(() => null),
    ]);

    clearNode(rootEl);

    const streakDays = Number(plan?.streakDays ?? summary?.currentStreakDays ?? 0);
    const freezesAvailable = Number(plan?.streakFreezesAvailable ?? 0);
    const streakProtected = Boolean(plan?.streakProtectedByFreeze);
    const targetExamDate = plan?.targetExamDate || null;
    const dueNow = Number(plan?.dueNowCount ?? summary?.dueNowCount ?? 0);
    const completedSteps = Number(plan?.completedSteps ?? 0);
    const totalSteps = Number(plan?.totalSteps ?? 4);
    const estMinutes = Number(plan?.estimatedMinutesRemaining ?? 0);
    const recLevel = Math.max(1, Math.min(7, Number(plan?.targetHskLevel || plan?.recommendedLevel || 1)));
    const steps = Array.isArray(plan?.steps) ? plan.steps : [];
    const nextStep = steps.find((s) => !s.completed) || null;
    const allDone = totalSteps > 0 && completedSteps >= totalSteps;

    const headingText = allDone
      ? 'Daily plan complete — nice work!'
      : nextStep
        ? `Up next: ${nextStep.title}`
        : 'Ready for a calm Mandarin session?';

    const primaryBtn = el('button', {
      type: 'button',
      className: 'btn primary',
      onClick: () => {
        if (nextStep) {
          onDailyPlanAction(nextStep, { enterZen: true });
        } else {
          onSwitchTab('studio', { studioView: 'flashcards', enterZen: true });
        }
      },
    }, [allDone ? 'Extra Review Session' : 'Start Daily Session']);

    const dictBtn = el('button', {
      type: 'button',
      className: 'btn secondary',
      onClick: () => onOpenDictionary(),
    }, ['Search Dictionary']);

    const goalsBtn = typeof onOpenOnboarding === 'function'
      ? el('button', {
        type: 'button',
        className: 'btn secondary',
        onClick: () => onOpenOnboarding({
          targetHskLevel: recLevel,
          targetExamDate,
          dailyMinutesGoal: Number(plan?.dailyMinutesGoal || 15),
        }),
      }, ['Goals & Placement'])
      : null;

    const streakLabel = `${streakDays} ${streakDays === 1 ? 'day' : 'days'} streak`;
    const dueLabel = `${dueNow} due now`;
    const timeLabel = estMinutes > 0 ? `~${estMinutes} min left` : 'All caught up';

    const heroPills = [
      el('span', { className: 'pill' }, [streakLabel]),
      streakProtected
        ? el('span', { className: 'pill streak-freeze-pill' }, ['❄ Streak protected'])
        : (freezesAvailable > 0
          ? el('span', { className: 'pill streak-freeze-pill' }, [
            `❄ ${freezesAvailable} ${freezesAvailable === 1 ? 'freeze' : 'freezes'} ready`,
          ])
          : null),
      el('span', { className: 'pill' }, [dueLabel]),
      targetExamDate
        ? el('span', { className: 'pill' }, [`Exam: ${targetExamDate}`])
        : null,
      el('span', { className: `pill${allDone ? ' status-completed' : ''}` }, [timeLabel]),
    ];

    const heroCard = el('section', {
      className: 'card today-hero-card',
      'aria-label': 'Today overview',
    }, [
      buildGoalRing(completedSteps, totalSteps),
      el('div', { className: 'today-hero-content' }, [
        el('span', { className: 'today-eyebrow' }, [`Today · HSK ${formatHskLevel(recLevel)} Focus`]),
        el('h2', { className: 'today-heading' }, [headingText]),
        el('div', { className: 'pill-row today-pills' }, heroPills),
        el('div', { className: 'today-hero-actions' }, [
          primaryBtn,
          dictBtn,
          goalsBtn,
        ]),
      ]),
    ]);

    const shell = el('div', { className: 'today-shell' }, [heroCard]);

    if (typeof onPlanLoaded === 'function' && plan) {
      onPlanLoaded(plan, summary);
    }

    if (steps.length > 0) {
      const remaining = Math.max(0, totalSteps - completedSteps);
      const stepRows = steps.map((step, idx) => {
        const isNext = Boolean(nextStep && step.id === nextStep.id);
        return el('div', { className: `daily-plan-step${step.completed ? ' is-done' : ''}` }, [
          el('span', { className: 'daily-plan-step-index', 'aria-hidden': 'true' }, [
            step.completed ? '✓' : String(idx + 1),
          ]),
          el('div', { className: 'daily-plan-step-body' }, [
            el('div', { className: 'daily-plan-step-title' }, [step.title]),
            el('div', { className: 'daily-plan-step-sub muted' }, [step.subtitle]),
            el('div', { className: 'daily-plan-step-progress' }, [
              step.completed
                ? `${step.progressText} · Done`
                : `${step.progressText} · ~${step.estimatedMinutes} min`,
            ]),
          ]),
          el('button', {
            type: 'button',
            className: `btn ${isNext ? 'primary' : 'secondary'} small daily-plan-step-btn`,
            onClick: () => onDailyPlanAction(step, { enterZen: true }),
          }, [step.actionLabel]),
        ]);
      });

      shell.appendChild(el('section', {
        className: 'card daily-plan-card',
        'aria-label': "Today's Study Plan",
      }, [
        el('div', { className: 'daily-plan-header' }, [
          el('div', { className: 'daily-plan-heading-group' }, [
            el('h3', { className: 'today-section-heading' }, [
              remaining === 0
                ? 'All study steps complete'
                : `${remaining} ${remaining === 1 ? 'step' : 'steps'} left today`,
            ]),
          ]),
          el('span', { className: 'pill' }, [`HSK ${formatHskLevel(recLevel)} Focus`]),
        ]),
        el('div', { className: 'daily-plan-steps' }, stepRows),
      ]));
    }

    const quickGrid = el('section', { 'aria-label': 'Quick studio launch' }, [
      el('div', { className: 'today-quick-grid' }, [
        el('button', {
          type: 'button',
          className: 'today-quick-tile',
          onClick: () => onSwitchTab('studio', { studioView: 'flashcards', enterZen: true }),
        }, [
          el('span', { className: 'today-quick-title' }, ['Flashcards (Zen)']),
          el('span', { className: 'today-quick-sub' }, [`${dueNow} due · SM-2 / FSRS`]),
        ]),
        el('button', {
          type: 'button',
          className: 'today-quick-tile',
          onClick: () => onSwitchTab('studio', { studioView: 'handwriting', enterZen: true }),
        }, [
          el('span', { className: 'today-quick-title' }, ['Writing Lab (Zen)']),
          el('span', { className: 'today-quick-sub' }, ['Live stroke recognition']),
        ]),
        el('button', {
          type: 'button',
          className: 'today-quick-tile',
          onClick: () => onSwitchTab('read', { readView: 'reader' }),
        }, [
          el('span', { className: 'today-quick-title' }, ['Read & Mine']),
          el('span', { className: 'today-quick-sub' }, ['Paste & i+1 feed']),
        ]),
        el('button', {
          type: 'button',
          className: 'today-quick-tile',
          onClick: () => onSwitchTab('studio', { studioView: 'mock_exam' }),
        }, [
          el('span', { className: 'today-quick-title' }, ['Mock Exam']),
          el('span', { className: 'today-quick-sub' }, ['Timed HSK 3.0 check']),
        ]),
      ]),
    ]);
    shell.appendChild(quickGrid);

    const levelProgress = (summary?.lessonProgressByLevel || []).find((l) => Number(l.hskLevel) === recLevel);
    const completedLessons = Number(levelProgress?.completedLessons ?? summary?.completedLessons ?? 0);
    const totalLessons = Number(levelProgress?.totalLessons ?? summary?.totalLessons ?? 1);
    const lessonScopeLabel = levelProgress
      ? `HSK ${formatHskLevel(recLevel)}`
      : 'Curriculum';

    shell.appendChild(el('section', { className: 'card today-curriculum-card' }, [
      el('div', { className: 'today-curriculum-meta' }, [
        el('strong', {}, [`${lessonScopeLabel} Path · ${completedLessons} / ${totalLessons} lessons`]),
        el('progress', {
          className: 'curriculum-progress today-curriculum-progress',
          value: String(completedLessons),
          max: String(Math.max(1, totalLessons)),
          'aria-label': `${lessonScopeLabel} lesson progress`,
        }),
      ]),
      el('button', {
        type: 'button',
        className: 'btn secondary',
        onClick: () => onSwitchTab('learn'),
      }, ['Continue Learn →']),
    ]));

    rootEl.appendChild(shell);
  }

  return {
    loadAndRender,
    isLoaded: () => loadedOnce,
    reset: () => {
      loadedOnce = false;
    },
  };
}
