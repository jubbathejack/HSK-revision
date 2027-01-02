/**
 * Onboarding & Study Goals wizard dialog for target HSK level, daily time target,
 * optional exam date, and default study facets preset.
 * Strictly CSP-safe: createElement/textContent only, zero raw HTML injection, zero inline styles.
 */

const ONBOARD_SESSION_KEY = 'hsk_onboarding_offered_v1';

const FACET_PRESETS = [
  {
    id: 'balanced',
    label: 'Balanced (Recognition + Listening)',
    facets: ['recognition', 'listening'],
  },
  {
    id: 'studio',
    label: 'Full Studio (+ Writing & Tone Draw)',
    facets: ['recognition', 'listening', 'handwriting', 'tone_draw'],
  },
  {
    id: 'reading',
    label: 'Reading First (Recognition + 1T Cloze)',
    facets: ['recognition', 'cloze'],
  },
];

function el(tag, attrs = {}, children = []) {
  const node = document.createElement(tag);
  for (const [k, v] of Object.entries(attrs)) {
    if (v === undefined || v === null) continue;
    if (k === 'className') node.className = v;
    else if (k === 'onClick') node.addEventListener('click', v);
    else if (k === 'onChange') node.addEventListener('change', v);
    else if (k === 'disabled') node.disabled = Boolean(v);
    else if (k === 'value') node.value = String(v);
    else node.setAttribute(k, String(v));
  }
  for (const child of children) {
    if (child === undefined || child === null) continue;
    node.append(child instanceof Node ? child : document.createTextNode(String(child)));
  }
  return node;
}

let activeDialog = null;

/**
 * Opens the Onboarding & Goals native modal dialog.
 * @param {{
 *   apiRequest: Function,
 *   formatHskLevel: Function,
 *   currentPrefs?: object,
 *   onSaved?: (prefs: object) => void,
 *   onLaunchPlacement?: () => void
 * }} options
 */
export function openOnboardingDialog({
  apiRequest,
  formatHskLevel,
  currentPrefs = {},
  onSaved,
  onLaunchPlacement,
}) {
  if (activeDialog && activeDialog.isConnected) {
    activeDialog.remove();
    activeDialog = null;
  }

  let selectedLevel = Math.max(1, Math.min(7, Number(currentPrefs.targetHskLevel || 1)));
  let selectedMinutes = Number(currentPrefs.dailyMinutesGoal || 15);
  let selectedPresetId = '';

  const levelButtons = new Map();
  const levelGrid = el('div', { className: 'onboarding-pill-grid', role: 'group', 'aria-label': 'Target HSK Level' });
  for (let lvl = 1; lvl <= 7; lvl += 1) {
    const btn = el('button', {
      type: 'button',
      className: `btn small ${selectedLevel === lvl ? 'primary' : 'secondary'}`,
      'aria-pressed': selectedLevel === lvl ? 'true' : 'false',
      onClick: () => {
        selectedLevel = lvl;
        for (const [k, b] of levelButtons.entries()) {
          const active = k === selectedLevel;
          b.className = `btn small ${active ? 'primary' : 'secondary'}`;
          b.setAttribute('aria-pressed', active ? 'true' : 'false');
        }
      },
    }, [`HSK ${formatHskLevel(lvl)}`]);
    levelButtons.set(lvl, btn);
    levelGrid.appendChild(btn);
  }

  const minuteButtons = new Map();
  const minuteGrid = el('div', { className: 'onboarding-pill-grid', role: 'group', 'aria-label': 'Daily Study Goal' });
  for (const mins of [5, 10, 15, 30]) {
    const btn = el('button', {
      type: 'button',
      className: `btn small ${selectedMinutes === mins ? 'primary' : 'secondary'}`,
      'aria-pressed': selectedMinutes === mins ? 'true' : 'false',
      onClick: () => {
        selectedMinutes = mins;
        for (const [k, b] of minuteButtons.entries()) {
          const active = k === selectedMinutes;
          b.className = `btn small ${active ? 'primary' : 'secondary'}`;
          b.setAttribute('aria-pressed', active ? 'true' : 'false');
        }
      },
    }, [`${mins} min`]);
    minuteButtons.set(mins, btn);
    minuteGrid.appendChild(btn);
  }

  const examDateInput = el('input', {
    id: 'onboarding-exam-date',
    type: 'date',
    className: 'onboarding-date-input',
    value: currentPrefs.targetExamDate || '',
  });

  const presetButtons = new Map();
  const presetGrid = el('div', { className: 'onboarding-preset-list', role: 'group', 'aria-label': 'Default facet preset' });
  for (const preset of FACET_PRESETS) {
    const btn = el('button', {
      type: 'button',
      className: 'btn secondary small onboarding-preset-btn',
      'aria-pressed': 'false',
      onClick: () => {
        selectedPresetId = selectedPresetId === preset.id ? '' : preset.id;
        for (const [k, b] of presetButtons.entries()) {
          const active = k === selectedPresetId;
          b.className = `btn small onboarding-preset-btn ${active ? 'primary' : 'secondary'}`;
          b.setAttribute('aria-pressed', active ? 'true' : 'false');
        }
      },
    }, [preset.label]);
    presetButtons.set(preset.id, btn);
    presetGrid.appendChild(btn);
  }

  const status = el('div', { className: 'feedback-banner hidden', 'aria-live': 'polite' });

  const saveBtn = el('button', {
    type: 'button',
    className: 'btn primary',
    onClick: async () => {
      saveBtn.disabled = true;
      try {
        const updated = await apiRequest('/api/progress/preferences', {
          method: 'PUT',
          body: JSON.stringify({
            onboardingCompleted: true,
            targetHskLevel: selectedLevel,
            dailyMinutesGoal: selectedMinutes,
            targetExamDate: examDateInput.value || '',
          }),
        });
        if (selectedPresetId) {
          const preset = FACET_PRESETS.find((p) => p.id === selectedPresetId);
          if (preset) {
            const currentSettings = await apiRequest('/api/flashcards/settings').catch(() => null);
            if (currentSettings) {
              await apiRequest('/api/flashcards/settings', {
                method: 'PUT',
                body: JSON.stringify({
                  dailyNewLimit: currentSettings.dailyNewLimit ?? 20,
                  dailyReviewLimit: currentSettings.dailyReviewLimit ?? 100,
                  preferredScheduler: currentSettings.preferredScheduler || 'sm2',
                  leechThreshold: currentSettings.leechThreshold ?? 6,
                  burySiblings: currentSettings.burySiblings !== false,
                  rolloverHour: currentSettings.rolloverHour ?? 0,
                  timezoneOffsetMinutes: currentSettings.timezoneOffsetMinutes ?? 0,
                  defaultFacets: preset.facets,
                  desiredRetention: currentSettings.desiredRetention ?? 0.90,
                }),
              }).catch(() => {});
            }
          }
        }
        if (typeof onSaved === 'function') onSaved(updated);
        dialog.close();
      } catch (err) {
        saveBtn.disabled = false;
        status.className = 'feedback-banner bad';
        status.textContent = err.message || 'Could not save study goals.';
      }
    },
  }, ['Save My Plan']);

  const skipBtn = el('button', {
    type: 'button',
    className: 'btn secondary',
    onClick: async () => {
      try {
        const updated = await apiRequest('/api/progress/preferences', {
          method: 'PUT',
          body: JSON.stringify({ onboardingCompleted: true }),
        });
        if (typeof onSaved === 'function') onSaved(updated);
      } catch {
        // Ignore skip persistence failures and allow closing cleanly.
      }
      dialog.close();
    },
  }, ['Skip for now']);

  const placementBtn = typeof onLaunchPlacement === 'function'
    ? el('button', {
      type: 'button',
      className: 'btn secondary small',
      onClick: () => {
        dialog.close();
        onLaunchPlacement();
      },
    }, ['Take 3-Min Placement Check'])
    : null;

  const closeForm = el('form', { method: 'dialog' }, [
    el('button', { type: 'submit', className: 'btn secondary small' }, ['Close']),
  ]);

  const dialog = el('dialog', {
    id: 'onboarding-dialog',
    className: 'onboarding-dialog',
    closedby: 'any',
    'aria-labelledby': 'onboarding-dialog-title',
  }, [
    el('div', { className: 'onboarding-dialog-header' }, [
      el('h2', { id: 'onboarding-dialog-title', className: 'dialog-title' }, ['Study Goals & Placement']),
      closeForm,
    ]),
    el('div', { className: 'onboarding-body' }, [
      el('div', { className: 'onboarding-section' }, [
        el('div', { className: 'entry-top' }, [
          el('strong', {}, ['Target HSK 3.0 Level']),
          placementBtn,
        ]),
        levelGrid,
      ]),
      el('div', { className: 'onboarding-section' }, [
        el('strong', {}, ['Daily Study Goal']),
        minuteGrid,
      ]),
      el('div', { className: 'onboarding-section' }, [
        el('label', { for: 'onboarding-exam-date', className: 'onboarding-label' }, [
          'Optional Target Exam Date',
        ]),
        examDateInput,
      ]),
      el('div', { className: 'onboarding-section' }, [
        el('strong', {}, ['Default Flashcard Facet Preset (optional)']),
        el('p', { className: 'muted onboarding-note' }, [
          'Select a preset to update which skills enroll by default for new words.',
        ]),
        presetGrid,
      ]),
      status,
      el('div', { className: 'onboarding-footer' }, [skipBtn, saveBtn]),
    ]),
  ]);

  if (typeof HTMLDialogElement !== 'undefined' && !('closedBy' in HTMLDialogElement.prototype)) {
    dialog.addEventListener('click', (ev) => {
      if (ev.target !== dialog) return;
      const r = dialog.getBoundingClientRect();
      const inside = r.top <= ev.clientY && ev.clientY <= r.top + r.height
        && r.left <= ev.clientX && ev.clientX <= r.left + r.width;
      if (!inside) dialog.close();
    });
  }

  dialog.addEventListener('close', () => {
    dialog.remove();
    if (activeDialog === dialog) activeDialog = null;
  });

  document.body.appendChild(dialog);
  activeDialog = dialog;
  if (typeof dialog.showModal === 'function') dialog.showModal();
}

/**
 * Calmly offers onboarding once per browser session for brand-new profiles with zero activity.
 * @param {{
 *   profileKey: string,
 *   plan: object,
 *   summary: object,
 *   apiRequest: Function,
 *   formatHskLevel: Function,
 *   onSaved?: (prefs: object) => void,
 *   onLaunchPlacement?: () => void
 * }} opts
 */
export function maybeShowFirstRunOnboarding(opts) {
  const { plan, summary, profileKey } = opts;
  if (!plan || plan.onboardingCompleted) return;
  if ((summary?.totalReviews ?? 0) > 0 || (summary?.completedLessons ?? 0) > 0) return;
  const key = `${ONBOARD_SESSION_KEY}_${profileKey || 'default'}`;
  try {
    if (window.sessionStorage.getItem(key)) return;
    window.sessionStorage.setItem(key, '1');
  } catch {
    return;
  }
  openOnboardingDialog({
    apiRequest: opts.apiRequest,
    formatHskLevel: opts.formatHskLevel,
    currentPrefs: {
      targetHskLevel: plan.targetHskLevel,
      targetExamDate: plan.targetExamDate,
      dailyMinutesGoal: plan.dailyMinutesGoal,
    },
    onSaved: opts.onSaved,
    onLaunchPlacement: opts.onLaunchPlacement,
  });
}
