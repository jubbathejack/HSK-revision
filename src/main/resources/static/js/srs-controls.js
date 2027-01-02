import { apiRequest as defaultApiRequest } from './api.js';

/**
 * Safe DOM element builder using createElement and text nodes without raw HTML injection.
 * @param {string} tag
 * @param {Record<string, any>} [attrs]
 * @param {Array<Node|string|number|null|undefined>} [children]
 * @returns {HTMLElement}
 */
function el(tag, attrs = {}, children = []) {
  const node = document.createElement(tag);
  for (const [key, value] of Object.entries(attrs)) {
    if (value === undefined || value === null) {
      continue;
    }
    if (key === 'className') {
      node.className = value;
    } else if (key === 'onClick') {
      node.addEventListener('click', value);
    } else if (key === 'onChange') {
      node.addEventListener('change', value);
    } else if (key === 'onSubmit') {
      node.addEventListener('submit', value);
    } else if (key === 'disabled') {
      node.disabled = Boolean(value);
    } else if (key === 'value') {
      node.value = String(value);
    } else {
      node.setAttribute(key, String(value));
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
 * Removes all child nodes from a DOM container.
 * @param {HTMLElement} node
 */
function clearNode(node) {
  while (node.firstChild) {
    node.removeChild(node.firstChild);
  }
}

/**
 * Formats an HSK 3.0 numeric level for display.
 * @param {number} level
 * @returns {string}
 */
function formatHskLevel(level) {
  return Number(level) === 7 ? '7–9' : String(level);
}

/**
 * Creates an HSK level badge pill.
 * @param {number} level
 * @returns {HTMLElement}
 */
function hskBadge(level) {
  const clamped = Math.min(Math.max(Number(level) || 1, 1), 7);
  return el('span', { className: `pill hsk${clamped}` }, [`HSK ${formatHskLevel(clamped)}`]);
}

/**
 * Extracts a human-readable error message from a failed API Error.
 * @param {unknown} err
 * @param {string} fallback
 * @returns {string}
 */
function parseErrorMessage(err, fallback = 'Request failed') {
  const raw = err && typeof err === 'object' && 'message' in err ? String(err.message || '') : '';
  if (!raw) {
    return fallback;
  }
  try {
    const parsed = JSON.parse(raw);
    if (parsed && typeof parsed.error === 'string' && parsed.error.trim()) {
      return parsed.error.trim();
    }
    if (parsed && typeof parsed.message === 'string' && parsed.message.trim()) {
      return parsed.message.trim();
    }
  } catch {
    // Non-JSON error body.
  }
  return raw;
}

/**
 * Returns today's UTC date formatted as YYYY-MM-DD.
 * @returns {string}
 */
function getTodayUtcDate() {
  return new Date().toISOString().slice(0, 10);
}

/**
 * Checks whether a buriedUntil UTC date string is currently active (strictly after today UTC).
 * @param {string|null|undefined} buriedUntil
 * @returns {boolean}
 */
function isCurrentlyBuried(buriedUntil) {
  return Boolean(buriedUntil && String(buriedUntil) > getTodayUtcDate());
}

/**
 * Controller for SRS daily cap / scheduler / leech settings, card management modal
 * (leeches, suspended, buried cards), and direct bury/unbury/suspend card actions.
 *
 * @param {object} [options]
 * @param {(url: string, init?: RequestInit) => Promise<any>} [options.apiRequest]
 * @param {(message: string, variant?: string) => void} [options.showToast]
 * @param {(settings: any) => void} [options.onSettingsSaved]
 * @param {(status: any) => void} [options.onCardChanged]
 */
export function createSrsControlsController({
  apiRequest = defaultApiRequest,
  showToast = null,
  onSettingsSaved = null,
  onCardChanged = null,
} = {}) {
  const MANAGE_PAGE_SIZE = 30;
  let modalEl = null;
  let modalTitleEl = null;
  let modalBodyEl = null;
  let manageFilter = 'leeches';
  let manageLevel = 0;
  let manageQuery = '';
  let manageSort = 'default';
  let manageOffset = 0;
  let bannerText = '';
  let bannerVariant = '';

  function notify(message, variant = 'info') {
    bannerText = message;
    bannerVariant = variant;
    if (typeof showToast === 'function') {
      showToast(message, variant);
    }
  }

  function ensureModal() {
    if (modalEl) {
      return modalEl;
    }
    modalTitleEl = el('h2', { id: 'srs-controls-modal-title' }, ['SRS Settings']);
    const closeBtn = el('button', {
      type: 'button',
      className: 'btn secondary small',
      'aria-label': 'Close SRS modal',
      onClick: closeModal,
    }, ['Close']);
    modalBodyEl = el('div', { className: 'modal-body srs-controls-modal-body' });

    modalEl = el('div', {
      id: 'srs-controls-modal',
      className: 'modal srs-controls-modal hidden',
      role: 'dialog',
      'aria-modal': 'true',
      'aria-labelledby': 'srs-controls-modal-title',
    }, [
      el('div', { className: 'modal-backdrop', onClick: closeModal }),
      el('div', { className: 'modal-card srs-controls-modal-card' }, [
        el('div', { className: 'modal-header' }, [modalTitleEl, closeBtn]),
        modalBodyEl,
      ]),
    ]);

    document.body.appendChild(modalEl);
    document.addEventListener('keydown', (event) => {
      if (event.key === 'Escape' && modalEl && !modalEl.classList.contains('hidden')) {
        closeModal();
      }
    });
    return modalEl;
  }

  function closeModal() {
    if (modalEl) {
      modalEl.classList.add('hidden');
    }
  }

  function renderBanner() {
    if (!bannerText) {
      return null;
    }
    const extraClass = bannerVariant === 'error'
      ? ' bad'
      : bannerVariant === 'ok'
        ? ' ok'
        : '';
    return el('div', {
      className: `feedback-banner srs-controls-feedback${extraClass}`,
      role: 'status',
      'aria-live': 'polite',
    }, [bannerText]);
  }

  async function getSettings() {
    return apiRequest('/api/flashcards/settings');
  }

  async function openSettingsModal() {
    bannerText = '';
    bannerVariant = '';
    const modal = ensureModal();
    modal.classList.remove('hidden');
    await renderSettingsView();
  }

  async function renderSettingsView() {
    ensureModal();
    modalTitleEl.textContent = 'SRS Settings & Daily Caps';
    clearNode(modalBodyEl);

    const stack = el('div', { className: 'progress-stack srs-settings-view' });
    const banner = renderBanner();
    if (banner) {
      stack.appendChild(banner);
    }

    let settings;
    try {
      settings = await getSettings();
    } catch (err) {
      stack.appendChild(el('p', { className: 'muted' }, [
        parseErrorMessage(err, 'Could not load SRS settings.'),
      ]));
      modalBodyEl.appendChild(stack);
      return;
    }

    stack.appendChild(el('div', { className: 'card srs-settings-summary' }, [
      el('div', { className: 'pill-row' }, [
        el('span', { className: 'pill' }, [
          `Reviews today: ${settings.reviewsDoneToday} / ${settings.dailyReviewLimit}`,
        ]),
        el('span', { className: 'pill' }, [
          `New today: ${settings.newStudiedToday} / ${settings.dailyNewLimit}`,
        ]),
        el('span', { className: 'pill leech-pill' }, [`Leeches: ${settings.leechCount}`]),
        el('span', { className: 'pill suspended-pill' }, [`Suspended: ${settings.suspendedCount}`]),
        el('span', { className: 'pill buried-pill' }, [`Buried: ${settings.buriedCount}`]),
      ]),
    ]));

    const newLimitInput = el('input', {
      id: 'srs-setting-daily-new',
      type: 'number',
      min: '0',
      max: '200',
      required: 'required',
      value: String(settings.dailyNewLimit),
    });
    const reviewLimitInput = el('input', {
      id: 'srs-setting-daily-review',
      type: 'number',
      min: '1',
      max: '500',
      required: 'required',
      value: String(settings.dailyReviewLimit),
    });
    const schedulerSelect = el('select', {
      id: 'srs-setting-scheduler',
    }, [
      el('option', { value: 'sm2' }, ['SM-2 (Classic interval growth)']),
      el('option', { value: 'fsrs' }, ['FSRS-5 (Adaptive memory stability)']),
    ]);
    schedulerSelect.value = settings.preferredScheduler === 'fsrs' ? 'fsrs' : 'sm2';

    const leechThresholdInput = el('input', {
      id: 'srs-setting-leech-threshold',
      type: 'number',
      min: '2',
      max: '30',
      required: 'required',
      value: String(settings.leechThreshold),
    });

    const burySiblingsInput = el('input', {
      id: 'srs-setting-bury-siblings',
      type: 'checkbox',
    });
    burySiblingsInput.checked = settings.burySiblings !== false;

    const FACET_OPTIONS = [
      { id: 'recognition', label: 'Recognition' },
      { id: 'recall', label: 'Recall (Write)' },
      { id: 'listening', label: 'Listening' },
      { id: 'handwriting', label: 'Writing (Stroke)' },
      { id: 'dictation', label: 'Dictation (听写)' },
      { id: 'speaking', label: 'Speaking' },
      { id: 'cloze', label: '1T Cloze' },
      { id: 'tone_draw', label: 'Tone Draw' },
    ];
    const activeDefaultFacets = new Set(
      Array.isArray(settings.defaultFacets) && settings.defaultFacets.length
        ? settings.defaultFacets
        : ['recognition'],
    );
    const facetCheckboxes = FACET_OPTIONS.map((opt) => {
      const input = el('input', {
        id: `srs-setting-facet-${opt.id}`,
        type: 'checkbox',
        value: opt.id,
      });
      input.checked = activeDefaultFacets.has(opt.id);
      return {
        opt,
        input,
        label: el('label', { className: 'checkbox-label srs-facet-checkbox', for: `srs-setting-facet-${opt.id}` }, [
          input,
          el('span', {}, [opt.label]),
        ]),
      };
    });

    const initialRetention = Number.isFinite(Number(settings.desiredRetention))
      ? Math.max(0.80, Math.min(0.95, Number(settings.desiredRetention)))
      : 0.90;
    const retentionOutput = el('output', {
      id: 'srs-setting-desired-retention-out',
      className: 'pill srs-retention-output',
      for: 'srs-setting-desired-retention',
    }, [`${Math.round(initialRetention * 100)}%`]);
    const retentionInput = el('input', {
      id: 'srs-setting-desired-retention',
      type: 'range',
      min: '0.80',
      max: '0.95',
      step: '0.01',
      value: initialRetention.toFixed(2),
    });
    retentionInput.addEventListener('input', () => {
      const val = Number(retentionInput.value) || 0.90;
      retentionOutput.textContent = `${Math.round(val * 100)}%`;
      if (typeof CSS === 'undefined' || !CSS.supports('accent-color', 'auto')) {
        const pct = Math.round(((val - 0.80) / 0.15) * 100);
        retentionInput.dataset.pct = String(pct);
      }
    });

    const rolloverHourInput = el('input', {
      id: 'srs-setting-rollover-hour',
      type: 'number',
      min: '0',
      max: '6',
      required: 'required',
      value: String(settings.rolloverHour ?? 0),
    });
    let timezoneOffsetMinutes = Number(settings.timezoneOffsetMinutes ?? 0);
    const localFourAmBtn = el('button', {
      type: 'button',
      className: 'btn secondary small',
      onClick: () => {
        rolloverHourInput.value = '4';
        timezoneOffsetMinutes = -new Date().getTimezoneOffset();
        notify(`Configured 4:00 AM local rollover (UTC${timezoneOffsetMinutes >= 0 ? '+' : ''}${Math.round(timezoneOffsetMinutes / 60)}). Save to apply.`, 'info');
      },
    }, ['Use Local 4 AM']);

    const saveBtn = el('button', { type: 'submit', className: 'btn primary' }, ['Save Settings']);
    const form = el('form', {
      className: 'card srs-settings-form',
      onSubmit: async (event) => {
        event.preventDefault();
        const selectedFacets = facetCheckboxes
          .filter((item) => item.input.checked)
          .map((item) => item.opt.id);
        if (!selectedFacets.length) {
          notify('Select at least one default facet for new words.', 'error');
          await renderSettingsView();
          return;
        }
        const payload = {
          dailyNewLimit: Number(newLimitInput.value),
          dailyReviewLimit: Number(reviewLimitInput.value),
          preferredScheduler: schedulerSelect.value,
          leechThreshold: Number(leechThresholdInput.value),
          burySiblings: burySiblingsInput.checked,
          rolloverHour: Math.max(0, Math.min(6, Number(rolloverHourInput.value) || 0)),
          timezoneOffsetMinutes,
          defaultFacets: selectedFacets,
          desiredRetention: Math.max(0.80, Math.min(0.95, Number(retentionInput.value) || 0.90)),
        };
        saveBtn.disabled = true;
        try {
          const updated = await apiRequest('/api/flashcards/settings', {
            method: 'PUT',
            body: JSON.stringify(payload),
          });
          notify('Saved SRS settings.', 'ok');
          if (typeof onSettingsSaved === 'function') {
            onSettingsSaved(updated);
          }
          await renderSettingsView();
        } catch (err) {
          notify(parseErrorMessage(err, 'Could not save SRS settings.'), 'error');
          await renderSettingsView();
        }
      },
    }, [
      el('div', { className: 'srs-settings-field' }, [
        el('label', { for: 'srs-setting-daily-new' }, ['Daily new-card cap (0–200)']),
        newLimitInput,
      ]),
      el('div', { className: 'srs-settings-field' }, [
        el('label', { for: 'srs-setting-daily-review' }, ['Daily review cap (1–500)']),
        reviewLimitInput,
      ]),
      el('div', { className: 'srs-settings-field' }, [
        el('label', { for: 'srs-setting-scheduler' }, ['Scheduling algorithm']),
        schedulerSelect,
        el('p', { className: 'muted srs-setting-help' }, [
          'SM-2 uses classic ease factors; FSRS-5 adapts memory stability and difficulty across large decks.',
        ]),
      ]),
      el('div', { className: 'srs-settings-field' }, [
        el('label', { for: 'srs-setting-desired-retention' }, ['FSRS desired retention (80%–95%)']),
        el('div', { className: 'srs-retention-row' }, [retentionInput, retentionOutput]),
        el('p', { className: 'muted srs-setting-help' }, [
          'Higher retention schedules reviews more frequently; lower retention reduces daily workload.',
        ]),
      ]),
      el('fieldset', { className: 'srs-facets-fieldset' }, [
        el('legend', {}, ['Default facets for new words']),
        el('div', { className: 'srs-facets-grid' }, facetCheckboxes.map((item) => item.label)),
      ]),
      el('div', { className: 'srs-settings-field' }, [
        el('label', { for: 'srs-setting-leech-threshold' }, ['Leech lapse threshold (2–30)']),
        leechThresholdInput,
      ]),
      el('div', { className: 'srs-settings-field' }, [
        el('label', { for: 'srs-setting-rollover-hour' }, ['Study-day rollover hour (0–6)']),
        el('div', { className: 'toolbar-actions' }, [rolloverHourInput, localFourAmBtn]),
        el('p', { className: 'muted srs-setting-help' }, [
          'Choose when your study day resets so late-night reviews count toward the same day.',
        ]),
      ]),
      el('div', { className: 'srs-settings-field' }, [
        el('label', { className: 'checkbox-label', for: 'srs-setting-bury-siblings' }, [
          burySiblingsInput,
          el('span', {}, ['Bury closely related sibling cards until tomorrow']),
        ]),
        el('p', { className: 'muted srs-setting-help' }, [
          'Asymmetric burying hides spoiler siblings while leaving writing and speaking drills available after passive recognition.',
        ]),
      ]),
      el('div', { className: 'toolbar-actions srs-settings-actions' }, [
        saveBtn,
        el('button', {
          type: 'button',
          className: 'btn secondary',
          onClick: () => openManageModal('leeches'),
        }, ['Manage Leeches & Suspended']),
      ]),
    ]);

    stack.appendChild(form);
    modalBodyEl.appendChild(stack);
  }

  async function openManageModal(initialFilter = 'leeches') {
    bannerText = '';
    bannerVariant = '';
    manageFilter = ['all', 'leeches', 'suspended', 'buried'].includes(initialFilter)
      ? initialFilter
      : 'leeches';
    manageLevel = 0;
    manageQuery = '';
    manageSort = 'default';
    manageOffset = 0;
    const modal = ensureModal();
    modal.classList.remove('hidden');
    await renderManageView();
  }

  async function renderManageView() {
    ensureModal();
    modalTitleEl.textContent = 'Manage Flashcards';
    clearNode(modalBodyEl);

    const stack = el('div', { className: 'progress-stack srs-manage-view' });
    const banner = renderBanner();
    if (banner) {
      stack.appendChild(banner);
    }

    const filterTabs = el('div', { className: 'toolbar-actions srs-manage-filters', role: 'tablist' });
    const filters = [
      { id: 'leeches', label: 'Leeches' },
      { id: 'suspended', label: 'Suspended' },
      { id: 'buried', label: 'Buried' },
      { id: 'all', label: 'All Cards' },
    ];
    for (const tab of filters) {
      filterTabs.appendChild(el('button', {
        type: 'button',
        role: 'tab',
        'aria-selected': manageFilter === tab.id ? 'true' : 'false',
        className: `btn small srs-manage-tab ${manageFilter === tab.id ? 'primary' : 'secondary'}`,
        onClick: () => {
          manageFilter = tab.id;
          manageOffset = 0;
          bannerText = '';
          renderManageView();
        },
      }, [tab.label]));
    }

    const levelSelect = el('select', {
      'aria-label': 'Filter managed cards by HSK level',
      onChange: () => {
        manageLevel = Number(levelSelect.value) || 0;
        manageOffset = 0;
        renderManageView();
      },
    }, [
      el('option', { value: '0' }, ['All Levels']),
      el('option', { value: '1' }, ['HSK 1']),
      el('option', { value: '2' }, ['HSK 2']),
      el('option', { value: '3' }, ['HSK 3']),
      el('option', { value: '4' }, ['HSK 4']),
      el('option', { value: '5' }, ['HSK 5']),
      el('option', { value: '6' }, ['HSK 6']),
      el('option', { value: '7' }, ['HSK 7–9']),
    ]);
    levelSelect.value = String(manageLevel);

    const searchInput = el('input', {
      type: 'search',
      className: 'search-input',
      placeholder: 'Filter by Hanzi, pinyin, or meaning...',
      'aria-label': 'Search managed flashcards',
      value: manageQuery,
    });
    const runManageSearch = () => {
      manageQuery = searchInput.value.trim();
      manageOffset = 0;
      renderManageView();
    };
    searchInput.addEventListener('keydown', (event) => {
      if (event.key === 'Enter') {
        event.preventDefault();
        runManageSearch();
      }
    });
    const searchBtn = el('button', {
      type: 'button',
      className: 'btn secondary small',
      onClick: runManageSearch,
    }, ['Search']);

    const sortSelect = el('select', {
      'aria-label': 'Sort managed cards',
      onChange: () => {
        manageSort = sortSelect.value || 'default';
        manageOffset = 0;
        renderManageView();
      },
    }, [
      el('option', { value: 'default' }, ['Sort: Default']),
      el('option', { value: 'lapses' }, ['Sort: Most Lapses']),
      el('option', { value: 'difficulty' }, ['Sort: Hardest']),
      el('option', { value: 'due' }, ['Sort: Next Due']),
      el('option', { value: 'alpha' }, ['Sort: Alphabetical']),
    ]);
    sortSelect.value = manageSort;

    stack.appendChild(el('div', { className: 'card srs-manage-toolbar' }, [
      filterTabs,
      el('div', { className: 'toolbar-actions' }, [
        searchInput,
        searchBtn,
        levelSelect,
        sortSelect,
        el('button', {
          type: 'button',
          className: 'btn secondary small',
          onClick: () => openSettingsModal(),
        }, ['SRS Settings']),
      ]),
    ]));

    let data;
    try {
      const params = new URLSearchParams({
        filter: manageFilter,
        level: String(manageLevel),
        limit: String(MANAGE_PAGE_SIZE),
        offset: String(manageOffset),
      });
      if (manageQuery) {
        params.set('q', manageQuery);
      }
      if (manageSort && manageSort !== 'default') {
        params.set('sort', manageSort);
      }
      data = await apiRequest(`/api/flashcards/manage?${params.toString()}`);
    } catch (err) {
      stack.appendChild(el('p', { className: 'muted' }, [
        parseErrorMessage(err, 'Could not load managed cards.'),
      ]));
      modalBodyEl.appendChild(stack);
      return;
    }

    const total = Number(data.total || 0);
    const cards = Array.isArray(data.cards) ? data.cards : [];
    stack.appendChild(el('div', { className: 'muted srs-manage-summary' }, [
      `Showing ${cards.length} of ${total} card${total === 1 ? '' : 's'} (leech threshold: ${data.leechThreshold} lapses)`,
    ]));

    if (!cards.length) {
      stack.appendChild(el('div', { className: 'card srs-manage-empty' }, [
        el('p', { className: 'muted' }, ['No flashcards match this filter.']),
      ]));
    } else {
      const list = el('div', { className: 'progress-stack srs-manage-list' });
      for (const card of cards) {
        const buriedActive = isCurrentlyBuried(card.buriedUntil);
        const pills = el('div', { className: 'pill-row' }, [
          hskBadge(card.hskLevel),
          el('span', { className: 'pill' }, [card.cardType]),
          el('span', { className: 'pill' }, [card.state]),
          el('span', { className: `pill${card.leech ? ' leech-pill' : ''}` }, [
            card.leech ? `Leech · ${card.lapses} lapses` : `${card.lapses} lapses`,
          ]),
        ]);
        if (card.suspended) {
          pills.appendChild(el('span', { className: 'pill suspended-pill' }, ['Suspended']));
        }
        if (buriedActive) {
          pills.appendChild(el('span', { className: 'pill buried-pill' }, [
            `Buried until ${card.buriedUntil}`,
          ]));
        }
        if (card.fsrsStability !== null && card.fsrsStability !== undefined) {
          pills.appendChild(el('span', { className: 'pill' }, [
            `FSRS S:${Number(card.fsrsStability).toFixed(1)}d · D:${Number(card.fsrsDifficulty || 0).toFixed(1)}`,
          ]));
        }

        const actions = el('div', { className: 'toolbar-actions srs-manage-card-actions' }, [
          el('button', {
            type: 'button',
            className: `btn small ${card.suspended ? 'primary' : 'secondary'}`,
            onClick: async () => {
              await suspendCard(card.cardId, !card.suspended);
              await renderManageView();
            },
          }, [card.suspended ? 'Unsuspend' : 'Suspend']),
          el('button', {
            type: 'button',
            className: 'btn secondary small',
            onClick: async () => {
              if (buriedActive) {
                await unburyCard(card.cardId);
              } else {
                await buryCard(card.cardId);
              }
              await renderManageView();
            },
          }, [buriedActive ? 'Unbury' : 'Bury until tomorrow']),
        ]);

        list.appendChild(el('div', { className: 'card srs-manage-card' }, [
          el('div', { className: 'entry-top' }, [
            el('div', { className: 'srs-manage-word' }, [
              el('span', { className: 'hanzi-word', lang: 'zh-Hans' }, [card.simplified]),
              el('span', { className: 'pinyin-text' }, [card.primaryPinyin || '']),
            ]),
            el('span', { className: 'muted' }, [`Interval: ${card.intervalDays}d`]),
          ]),
          card.primaryDefinition
            ? el('div', { className: 'muted srs-manage-def' }, [card.primaryDefinition])
            : null,
          pills,
          actions,
        ]));
      }
      stack.appendChild(list);
    }

    if (total > MANAGE_PAGE_SIZE) {
      const prevBtn = el('button', {
        type: 'button',
        className: 'btn secondary small',
        disabled: manageOffset <= 0,
        onClick: () => {
          manageOffset = Math.max(0, manageOffset - MANAGE_PAGE_SIZE);
          renderManageView();
        },
      }, ['Previous']);
      const nextBtn = el('button', {
        type: 'button',
        className: 'btn secondary small',
        disabled: manageOffset + MANAGE_PAGE_SIZE >= total,
        onClick: () => {
          manageOffset += MANAGE_PAGE_SIZE;
          renderManageView();
        },
      }, ['Next']);
      stack.appendChild(el('div', { className: 'pagination-row' }, [prevBtn, nextBtn]));
    }

    modalBodyEl.appendChild(stack);
  }

  async function buryCard(cardId) {
    try {
      const result = await apiRequest(`/api/flashcards/cards/${encodeURIComponent(cardId)}/bury`, {
        method: 'POST',
      });
      notify(`Card buried until ${result.buriedUntil}.`, 'ok');
      if (typeof onCardChanged === 'function') {
        onCardChanged(result);
      }
      return result;
    } catch (err) {
      notify(parseErrorMessage(err, 'Could not bury card.'), 'error');
      throw err;
    }
  }

  async function unburyCard(cardId) {
    try {
      const result = await apiRequest(`/api/flashcards/cards/${encodeURIComponent(cardId)}/unbury`, {
        method: 'POST',
      });
      notify('Card unburied and returned to queue.', 'ok');
      if (typeof onCardChanged === 'function') {
        onCardChanged(result);
      }
      return result;
    } catch (err) {
      notify(parseErrorMessage(err, 'Could not unbury card.'), 'error');
      throw err;
    }
  }

  async function suspendCard(cardId, suspended = true) {
    try {
      const result = await apiRequest(`/api/flashcards/cards/${encodeURIComponent(cardId)}/suspend`, {
        method: 'POST',
        body: JSON.stringify({ suspended: Boolean(suspended) }),
      });
      notify(result.suspended ? 'Card suspended.' : 'Card unsuspended.', 'ok');
      if (typeof onCardChanged === 'function') {
        onCardChanged(result);
      }
      return result;
    } catch (err) {
      notify(parseErrorMessage(err, 'Could not update card suspension.'), 'error');
      throw err;
    }
  }

  return {
    openSettingsModal,
    openManageModal,
    closeModal,
    getSettings,
    buryCard,
    unburyCard,
    suspendCard,
  };
}

/**
 * Checks whether keyboard input is currently directed at an editable field.
 * @param {EventTarget|null} target
 * @returns {boolean}
 */
function isEditableTarget(target) {
  const candidates = [target, document.activeElement];
  for (const node of candidates) {
    if (!node || !(node instanceof HTMLElement)) {
      continue;
    }
    const tag = node.tagName;
    if (tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT') {
      return true;
    }
    if (node.isContentEditable || node.closest('[contenteditable="true"], [contenteditable=""]')) {
      return true;
    }
  }
  return false;
}

/**
 * Checks whether any modal dialog is currently open on the page.
 * @returns {boolean}
 */
function isAnyModalOpen() {
  return Boolean(document.querySelector('.modal:not(.hidden), [role="dialog"]:not(.hidden)'));
}

/**
 * Binds desktop keyboard shortcuts for active Flashcards study sessions:
 * - `Space`: reveal answer when not yet revealed
 * - `1`–`4`: rate Again / Hard / Good / Easy when revealed
 * - `Z`: undo last review
 * - `R`: replay normal-speed audio
 * - `S`: replay slow-speed audio
 *
 * Strictly ignores keystrokes when any modal is open, when focus is inside
 * `INPUT`/`TEXTAREA`/`SELECT`/`contentEditable`, during IME composition, or when modifier keys are held.
 *
 * @param {object} handlers
 * @param {() => boolean} handlers.isFlashcardsActive
 * @param {() => boolean} handlers.isRevealed
 * @param {() => void} handlers.onReveal
 * @param {(rating: number) => void} handlers.onRate
 * @param {() => void} [handlers.onUndo]
 * @param {() => void} handlers.onPlayNormal
 * @param {() => void} handlers.onPlaySlow
 * @returns {() => void} unbind cleanup function
 */
export function bindFlashcardShortcuts({
  isFlashcardsActive = () => false,
  isRevealed = () => false,
  onReveal = null,
  onRate = null,
  onUndo = null,
  onPlayNormal = null,
  onPlaySlow = null,
} = {}) {
  function handleKeyDown(event) {
    if (event.defaultPrevented || event.isComposing) {
      return;
    }
    if (event.ctrlKey || event.metaKey || event.altKey) {
      return;
    }
    if (isEditableTarget(event.target) || isAnyModalOpen()) {
      return;
    }
    if (!isFlashcardsActive()) {
      return;
    }

    const key = event.key;
    if (event.code === 'Space' || key === ' ') {
      if (!isRevealed() && typeof onReveal === 'function') {
        event.preventDefault();
        onReveal();
      }
      return;
    }

    if (key === '1' || key === '2' || key === '3' || key === '4') {
      if (isRevealed() && typeof onRate === 'function') {
        event.preventDefault();
        onRate(Number(key));
      }
      return;
    }

    if (key === 'z' || key === 'Z') {
      if (typeof onUndo === 'function') {
        event.preventDefault();
        onUndo();
      }
      return;
    }

    if (key === 'r' || key === 'R') {
      if (typeof onPlayNormal === 'function') {
        event.preventDefault();
        onPlayNormal();
      }
      return;
    }

    if (key === 's' || key === 'S') {
      if (typeof onPlaySlow === 'function') {
        event.preventDefault();
        onPlaySlow();
      }
    }
  }

  document.addEventListener('keydown', handleKeyDown);
  return () => {
    document.removeEventListener('keydown', handleKeyDown);
  };
}
