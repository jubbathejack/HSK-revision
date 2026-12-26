import { apiRequest as defaultApiRequest } from './api.js';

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
 * Formats seconds into mm:ss display format.
 * @param {number | null | undefined} totalSeconds
 * @returns {string}
 */
function formatDuration(totalSeconds) {
  if (totalSeconds === null || totalSeconds === undefined || Number.isNaN(Number(totalSeconds))) {
    return '—';
  }
  const safe = Math.max(0, Math.floor(Number(totalSeconds)));
  const mins = Math.floor(safe / 60);
  const secs = safe % 60;
  return `${String(mins).padStart(2, '0')}:${String(secs).padStart(2, '0')}`;
}

/**
 * Formats an ISO UTC timestamp into a short YYYY-MM-DD date string.
 * @param {string | null | undefined} iso
 * @returns {string}
 */
function formatShortDate(iso) {
  if (!iso || typeof iso !== 'string') {
    return '—';
  }
  return iso.length >= 10 ? iso.slice(0, 10) : iso;
}

/**
 * Creates a controller for the extended Progress Analytics dashboard:
 * 90/365-day study heatmap calendar, 7-day SRS due forecast, per-tone mastery bars,
 * distinct Hanzi handwriting mastery summary, and recent timed mock HSK exams table.
 *
 * @param {{
 *   apiRequest?: (url: string, options?: RequestInit) => Promise<any>,
 *   showToast?: (message: string, variant?: string) => void,
 *   onStartMockExam?: (level?: number) => void,
 * }} [options]
 */
export function createAnalyticsController(options = {}) {
  const request = options.apiRequest || defaultApiRequest;
  const notify = typeof options.showToast === 'function' ? options.showToast : () => {};
  const onStartMockExam = typeof options.onStartMockExam === 'function' ? options.onStartMockExam : null;

  let activeDays = 90;
  let lastContainer = null;
  let lastData = null;

  /**
   * Builds the 90/365-day study activity heatmap card using semantic CSS classes.
   * @param {any} data
   * @returns {HTMLElement}
   */
  function buildHeatmapCard(data) {
    const heatmap = Array.isArray(data.heatmap) ? data.heatmap : [];
    const windowDays = Number(data.days || activeDays || 90);
    const totalActions = heatmap.reduce((acc, d) => acc + (d.totalCount || 0), 0);
    const activeDayCount = heatmap.filter((d) => (d.totalCount || 0) > 0).length;

    const btn90 = el('button', {
      type: 'button',
      className: `btn secondary small${windowDays <= 90 ? ' active' : ''}`,
      'aria-pressed': windowDays <= 90 ? 'true' : 'false',
      onClick: () => {
        if (activeDays !== 90) {
          activeDays = 90;
          refresh();
        }
      },
    }, ['90 Days']);

    const btn365 = el('button', {
      type: 'button',
      className: `btn secondary small${windowDays > 90 ? ' active' : ''}`,
      'aria-pressed': windowDays > 90 ? 'true' : 'false',
      onClick: () => {
        if (activeDays !== 365) {
          activeDays = 365;
          refresh();
        }
      },
    }, ['365 Days']);

    const gridClass = windowDays > 90 ? 'heatmap-grid heatmap-days-365' : 'heatmap-grid heatmap-days-90';
    const grid = el('div', {
      className: gridClass,
      role: 'grid',
      'aria-label': `Study activity heatmap over the last ${windowDays} days`,
    });

    for (const day of heatmap) {
      const level = Math.max(0, Math.min(4, Number(day.level || 0)));
      const total = Number(day.totalCount || 0);
      const breakdown = `${day.reviews || 0} reviews, ${day.handwriting || 0} handwriting, `
        + `${day.quizzes || 0} quizzes, ${day.speech || 0} speech`;
      const tooltip = `${day.date}: ${total} action${total === 1 ? '' : 's'} (${breakdown})`;
      grid.appendChild(el('span', {
        className: `heatmap-cell heat-${level}`,
        role: 'gridcell',
        title: tooltip,
        'aria-label': tooltip,
      }));
    }

    const legend = el('div', { className: 'heatmap-legend muted' }, [
      el('span', {}, ['Less']),
      el('span', { className: 'heatmap-cell heat-0', 'aria-hidden': 'true' }),
      el('span', { className: 'heatmap-cell heat-1', 'aria-hidden': 'true' }),
      el('span', { className: 'heatmap-cell heat-2', 'aria-hidden': 'true' }),
      el('span', { className: 'heatmap-cell heat-3', 'aria-hidden': 'true' }),
      el('span', { className: 'heatmap-cell heat-4', 'aria-hidden': 'true' }),
      el('span', {}, ['More']),
    ]);

    return el('section', { className: 'card analytics-card analytics-heatmap-card' }, [
      el('div', { className: 'entry-top analytics-card-header' }, [
        el('div', {}, [
          el('h2', { className: 'lesson-section-heading' }, ['Study Activity Heatmap']),
          el('p', { className: 'muted' }, [
            `${totalActions} total actions across ${activeDayCount} active day${activeDayCount === 1 ? '' : 's'} `
              + `in the last ${windowDays} days`,
          ]),
        ]),
        el('div', { className: 'analytics-toggle-group', role: 'group', 'aria-label': 'Heatmap range' }, [
          btn90,
          btn365,
        ]),
      ]),
      el('div', { className: 'heatmap-scroll' }, [grid]),
      legend,
    ]);
  }

  /**
   * Builds the 7-day SRS due forecast card using native progress elements (no inline styles).
   * @param {any} data
   * @returns {HTMLElement}
   */
  function buildDueForecastCard(data) {
    const forecast = Array.isArray(data.dueForecast) ? data.dueForecast : [];
    const totalDueWeek = forecast.reduce((sum, d) => sum + Number(d.dueCount || 0), 0);
    const maxCount = Math.max(1, ...forecast.map((d) => Number(d.dueCount || 0)));

    const list = el('div', { className: 'forecast-list' });
    for (const day of forecast) {
      const count = Number(day.dueCount || 0);
      list.appendChild(el('div', { className: 'forecast-row' }, [
        el('div', { className: 'forecast-day-meta' }, [
          el('strong', {}, [day.label || day.date]),
          el('span', { className: 'muted forecast-date' }, [day.date || '']),
        ]),
        el('progress', {
          className: 'forecast-progress',
          value: String(count),
          max: String(maxCount),
          'aria-label': `${day.label}: ${count} due cards`,
        }),
        el('span', { className: 'pill forecast-count' }, [`${count} due`]),
      ]));
    }

    return el('section', { className: 'card analytics-card analytics-forecast-card' }, [
      el('h2', { className: 'lesson-section-heading' }, ['7-Day SRS Due Forecast']),
      el('p', { className: 'muted' }, [
        totalDueWeek > 0
          ? `${totalDueWeek} scheduled review card${totalDueWeek === 1 ? '' : 's'} over the next 7 days (Today includes overdue).`
          : 'No scheduled review cards due in the next 7 days.',
      ]),
      list,
    ]);
  }

  /**
   * Builds the per-tone speaking accuracy card (Tones 1–4 + Neutral).
   * @param {any} data
   * @returns {HTMLElement}
   */
  function buildToneMasteryCard(data) {
    const tones = Array.isArray(data.toneMastery) ? data.toneMastery : [];
    const totalSamples = tones.reduce((sum, t) => sum + Number(t.sampleCount || 0), 0);

    const list = el('div', { className: 'tone-mastery-list' });
    for (const item of tones) {
      const samples = Number(item.sampleCount || 0);
      const passes = Number(item.passCount || 0);
      const pct = samples > 0 && item.accuracy !== null && item.accuracy !== undefined
        ? Math.round(Number(item.accuracy) * 100)
        : 0;
      const metricText = samples > 0 ? `${pct}% (${passes}/${samples})` : 'Untested';

      list.appendChild(el('div', { className: 'tone-mastery-row' }, [
        el('span', { className: 'tone-mastery-label' }, [item.label || `Tone ${item.tone}`]),
        el('progress', {
          className: `tone-mastery-progress${samples === 0 ? ' is-untested' : ''}`,
          value: String(pct),
          max: '100',
          'aria-label': `${item.label}: ${metricText}`,
        }),
        el('span', { className: 'pill tone-mastery-metric' }, [metricText]),
      ]));
    }

    return el('section', { className: 'card analytics-card analytics-tone-card' }, [
      el('h2', { className: 'lesson-section-heading' }, ['Per-Tone Pronunciation Mastery']),
      el('p', { className: 'muted' }, [
        totalSamples > 0
          ? `Aggregated across ${totalSamples} evaluated Mandarin syllables.`
          : 'Complete speaking evaluations to track accuracy for Tones 1–4 and Neutral tone.',
      ]),
      list,
    ]);
  }

  /**
   * Builds the distinct Hanzi handwriting mastery card (overall + per-HSK-level bars).
   * @param {any} data
   * @returns {HTMLElement}
   */
  function buildHandwritingMasteryCard(data) {
    const hw = data.handwritingMastery || {
      distinctPassedChars: 0,
      totalHskCharacters: 0,
      distinctPracticedChars: 0,
      byLevel: [],
    };
    const passed = Number(hw.distinctPassedChars || 0);
    const total = Number(hw.totalHskCharacters || 0);
    const practiced = Number(hw.distinctPracticedChars || 0);
    const overallPct = total > 0 ? Math.round((passed / total) * 100) : 0;

    const levelList = el('div', { className: 'hw-mastery-levels' });
    for (const row of (hw.byLevel || [])) {
      const lvlTotal = Number(row.totalCharacters || 0);
      const lvlPassed = Number(row.passedCharacters || 0);
      const lvlPracticed = Number(row.practicedCharacters || 0);
      levelList.appendChild(el('div', { className: 'hw-level-row' }, [
        el('span', { className: 'hw-level-label' }, [formatHskLevel(row.hskLevel)]),
        el('progress', {
          className: 'hw-level-progress',
          value: String(lvlPassed),
          max: String(Math.max(1, lvlTotal)),
          'aria-label': `${formatHskLevel(row.hskLevel)}: ${lvlPassed} of ${lvlTotal} passed`,
        }),
        el('span', { className: 'muted hw-level-count' }, [
          `${lvlPassed}/${lvlTotal} passed · ${lvlPracticed} tried`,
        ]),
      ]));
    }

    return el('section', { className: 'card analytics-card analytics-handwriting-card' }, [
      el('div', { className: 'entry-top analytics-card-header' }, [
        el('div', {}, [
          el('h2', { className: 'lesson-section-heading' }, ['Handwriting Mastery']),
          el('p', { className: 'muted' }, [
            `${passed.toLocaleString()} / ${total.toLocaleString()} distinct HSK 1–9 Hanzi passed `
              + `(${overallPct}% · ${practiced.toLocaleString()} practiced)`,
          ]),
        ]),
        el('span', { className: 'pill' }, [`${passed} / ${total}`]),
      ]),
      el('progress', {
        className: 'hw-overall-progress',
        value: String(passed),
        max: String(Math.max(1, total)),
        'aria-label': `Overall handwriting mastery: ${passed} of ${total} characters passed`,
      }),
      levelList,
    ]);
  }

  /**
   * Builds the recent timed mock HSK exams history table card.
   * @param {any} data
   * @returns {HTMLElement}
   */
  function buildRecentMockExamsCard(data) {
    const exams = Array.isArray(data.recentMockExams) ? data.recentMockExams : [];
    const startBtn = onStartMockExam
      ? el('button', {
        type: 'button',
        className: 'btn primary small',
        onClick: () => onStartMockExam(),
      }, ['Take Mock Exam'])
      : null;

    let bodyNode;
    if (exams.length === 0) {
      bodyNode = el('p', { className: 'muted' }, [
        'No completed mock HSK exams yet. Start a timed mini-exam in the Practice tab to track your scores.',
      ]);
    } else {
      const tbody = el('tbody');
      for (const exam of exams) {
        const pct = Math.round(Number(exam.score || 0) * 100);
        const sectionsWrap = el('div', { className: 'pill-row exam-section-pills' });
        for (const sec of (exam.sectionScores || [])) {
          const secPct = Math.round(Number(sec.accuracy || 0) * 100);
          sectionsWrap.appendChild(el('span', { className: 'pill' }, [
            `${sec.label}: ${sec.correct}/${sec.total} (${secPct}%)`,
          ]));
        }

        tbody.appendChild(el('tr', {}, [
          el('td', {}, [formatShortDate(exam.completedAt)]),
          el('td', {}, [formatHskLevel(exam.hskLevel)]),
          el('td', {}, [`${exam.correctCount}/${exam.totalQuestions} (${pct}%)`]),
          el('td', {}, [
            el('span', {
              className: `pill ${exam.passed ? 'exam-badge-pass' : 'exam-badge-fail'}`,
            }, [exam.passed ? 'Passed' : 'Review']),
          ]),
          el('td', {}, [
            `${formatDuration(exam.elapsedSeconds)} / ${formatDuration(exam.timeLimitSeconds)}`,
          ]),
          el('td', {}, [sectionsWrap]),
        ]));
      }

      bodyNode = el('div', { className: 'table-scroll' }, [
        el('table', { className: 'analytics-table' }, [
          el('thead', {}, [
            el('tr', {}, [
              el('th', { scope: 'col' }, ['Date']),
              el('th', { scope: 'col' }, ['Level']),
              el('th', { scope: 'col' }, ['Score']),
              el('th', { scope: 'col' }, ['Result']),
              el('th', { scope: 'col' }, ['Time']),
              el('th', { scope: 'col' }, ['Sections']),
            ]),
          ]),
          tbody,
        ]),
      ]);
    }

    return el('section', { className: 'card analytics-card analytics-mock-exams-card' }, [
      el('div', { className: 'entry-top analytics-card-header' }, [
        el('h2', { className: 'lesson-section-heading' }, ['Recent Mock HSK Exams']),
        startBtn,
      ]),
      bodyNode,
    ]);
  }

  /**
   * Renders a previously fetched analytics payload into {@code container}.
   * @param {HTMLElement} container
   * @param {any} data
   */
  function render(container, data) {
    if (!container || !data) {
      return;
    }
    lastContainer = container;
    lastData = data;
    clearNode(container);

    const wrapper = el('div', { className: 'analytics-dashboard' }, [
      buildHeatmapCard(data),
      el('div', { className: 'analytics-two-col' }, [
        buildDueForecastCard(data),
        buildToneMasteryCard(data),
      ]),
      buildHandwritingMasteryCard(data),
      buildRecentMockExamsCard(data),
    ]);
    container.appendChild(wrapper);
  }

  /**
   * Fetches `/api/progress/analytics` for the configured day window and renders into {@code container}.
   * @param {HTMLElement} container
   * @param {{ days?: number }} [loadOptions]
   * @returns {Promise<any>}
   */
  async function loadAndRender(container, loadOptions = {}) {
    if (!container) {
      return null;
    }
    lastContainer = container;
    if (loadOptions.days !== undefined && loadOptions.days !== null) {
      activeDays = Number(loadOptions.days) > 90 ? 365 : 90;
    }
    try {
      const data = await request(`/api/progress/analytics?days=${encodeURIComponent(String(activeDays))}`);
      render(container, data);
      return data;
    } catch (err) {
      clearNode(container);
      const errBanner = document.createElement('div');
      errBanner.className = 'card feedback-banner bad';
      errBanner.textContent = err?.message || 'Could not load extended progress analytics.';
      container.appendChild(errBanner);
      notify(err?.message || 'Could not load progress analytics.', 'error');
      return null;
    }
  }

  /**
   * Reloads analytics into the last mounted container when connected to the DOM.
   * @returns {Promise<any>}
   */
  async function refresh() {
    if (lastContainer && lastContainer.isConnected) {
      return loadAndRender(lastContainer, { days: activeDays });
    }
    return null;
  }

  return {
    loadAndRender,
    render,
    refresh,
    getDays: () => activeDays,
    setDays: (days) => {
      activeDays = Number(days) > 90 ? 365 : 90;
    },
    getLastData: () => lastData,
  };
}
