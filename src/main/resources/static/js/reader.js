import { apiRequest } from './api.js';

const SAMPLE_PASSAGES = [
  {
    label: 'HSK 1–3 Sample',
    text: '今天天气很好，我和朋友一起去公园散步。我们在茶馆喝了绿茶，聊了很多关于学习汉语和旅游的事情。',
  },
  {
    label: 'HSK 4–6 Sample',
    text: '随着人工智能技术的迅速发展，越来越多人开始关注终身学习的重要性。无论遇到什么困难，只要保持耐心并坚持练习，就一定能够取得进步。',
  },
];

/**
 * Controller for the offline "Paste & Read" Chinese Reader tab.
 */
export function createReaderController({
  el,
  clearNode,
  formatHskLevel,
  openEntryDetailModal,
  showWordLookupModal,
}) {
  let rootEl = null;
  let initialized = false;
  let lastAnalysis = null;
  let highlightLevels = true;
  let rubyMode = 'adaptive'; // 'adaptive' | 'all' | 'off'
  let passageHost = null;
  let summaryHost = null;
  let statusEl = null;
  let textareaEl = null;
  let charCounterEl = null;
  let inputCardEl = null;
  let inputCollapsed = false;

  function init() {
    rootEl = document.getElementById('reader-root');
    if (!rootEl || initialized) {
      return;
    }
    initialized = true;
    renderShell();
  }

  function onTabActivated() {
    init();
  }

  function updateCharCounter() {
    if (!textareaEl || !charCounterEl) return;
    const len = textareaEl.value.length;
    charCounterEl.textContent = `${len.toLocaleString()} / 5,000`;
  }

  async function analyzePassage() {
    if (!textareaEl) return;
    const text = textareaEl.value.trim();
    if (!text) {
      statusEl.className = 'feedback-banner bad';
      statusEl.textContent = 'Paste or type a Chinese passage first.';
      return;
    }
    statusEl.className = 'feedback-banner info';
    statusEl.textContent = 'Segmenting passage offline against HSK 1–9 and CC-CEDICT...';
    try {
      const data = await apiRequest('/api/reader/analyze', {
        method: 'POST',
        body: JSON.stringify({ text }),
      });
      lastAnalysis = data;
      statusEl.className = 'feedback-banner hidden';
      statusEl.textContent = '';
      if (window.innerWidth <= 640 && inputCardEl) {
        inputCollapsed = true;
        inputCardEl.classList.add('is-mobile-collapsed');
      }
      renderAnalysis();
    } catch (err) {
      statusEl.className = 'feedback-banner bad';
      statusEl.textContent = err.message || 'Could not analyze passage.';
    }
  }

  function renderShell() {
    clearNode(rootEl);

    textareaEl = el('textarea', {
      id: 'reader-input',
      className: 'reader-textarea',
      maxlength: '5000',
      rows: '5',
      lang: 'zh-Hans',
      placeholder: 'Paste or type Simplified Chinese text here (up to 5,000 characters)...',
    });
    charCounterEl = el('span', { className: 'muted' }, ['0 / 5,000']);
    textareaEl.addEventListener('input', updateCharCounter);

    statusEl = el('div', { className: 'feedback-banner hidden', 'aria-live': 'polite' });

    const sampleBtns = SAMPLE_PASSAGES.map((sample) => el('button', {
      type: 'button',
      className: 'btn secondary small',
      onClick: () => {
        textareaEl.value = sample.text;
        updateCharCounter();
        analyzePassage();
      },
    }, [sample.label]));

    const inputCard = el('div', { className: 'card reader-input-card' }, [
      el('div', { className: 'entry-top' }, [
        el('div', {}, [
          el('h2', { className: 'lesson-section-heading' }, ['Offline Chinese Reader']),
          el('p', { className: 'muted reader-subtitle' }, [
            'Paste any Simplified Chinese paragraph for offline word segmentation, HSK readability analysis, adaptive pinyin, and tap-to-define lookup.',
          ]),
        ]),
        charCounterEl,
      ]),
      textareaEl,
      el('div', { className: 'toolbar-actions reader-input-actions' }, [
        el('button', {
          id: 'reader-analyze-btn',
          type: 'button',
          className: 'btn primary',
          onClick: analyzePassage,
        }, ['Analyze Passage']),
        ...sampleBtns,
        el('button', {
          type: 'button',
          className: 'btn secondary small',
          onClick: () => {
            textareaEl.value = '';
            lastAnalysis = null;
            updateCharCounter();
            statusEl.className = 'feedback-banner hidden';
            clearNode(summaryHost);
            clearNode(passageHost);
          },
        }, ['Clear']),
      ]),
      statusEl,
    ]);

    inputCardEl = inputCard;
    summaryHost = el('div', { className: 'reader-summary-host' });
    passageHost = el('div', { className: 'reader-passage-host' });

    rootEl.appendChild(inputCard);
    rootEl.appendChild(summaryHost);
    rootEl.appendChild(passageHost);
  }

  function renderAnalysis() {
    clearNode(summaryHost);
    clearNode(passageHost);
    if (!lastAnalysis) {
      return;
    }

    const r = lastAnalysis.readability || {};
    const highlightCheckbox = el('input', {
      id: 'reader-highlight-toggle',
      type: 'checkbox',
    });
    highlightCheckbox.checked = highlightLevels;
    highlightCheckbox.addEventListener('change', () => {
      highlightLevels = highlightCheckbox.checked;
      renderTokensOnly();
    });

    const rubySelect = el('select', {
      id: 'reader-ruby-mode',
      'aria-label': 'Pinyin annotation mode',
    }, [
      el('option', { value: 'adaptive' }, ['Adaptive Pinyin (HSK 4+ & Non-HSK)']),
      el('option', { value: 'all' }, ['Pinyin: All Words']),
      el('option', { value: 'off' }, ['Pinyin: Off']),
    ]);
    rubySelect.value = rubyMode;
    rubySelect.addEventListener('change', () => {
      rubyMode = rubySelect.value;
      renderTokensOnly();
    });

    const editPassageBtn = el('button', {
      type: 'button',
      className: 'btn secondary small reader-edit-toggle-btn',
      onClick: () => {
        inputCollapsed = !inputCollapsed;
        if (inputCardEl) {
          inputCardEl.classList.toggle('is-mobile-collapsed', inputCollapsed);
        }
        editPassageBtn.textContent = inputCollapsed ? 'Edit Passage' : 'Hide Editor';
        if (!inputCollapsed && textareaEl) {
          textareaEl.focus();
        }
      },
    }, [inputCollapsed ? 'Edit Passage' : 'Hide Editor']);

    const controlsCard = el('div', { className: 'card reader-controls-card' }, [
      el('div', { className: 'reader-controls-row' }, [
        editPassageBtn,
        el('label', { className: 'checkbox-label' }, [
          highlightCheckbox,
          'Highlight HSK Levels',
        ]),
        el('div', { className: 'toolbar-group' }, [
          el('label', { for: 'reader-ruby-mode' }, ['Pinyin']),
          rubySelect,
        ]),
        el('div', { className: 'reader-legend' }, [
          el('span', { className: 'reader-legend-chip reader-hsk-1-3' }, ['HSK 1–3']),
          el('span', { className: 'reader-legend-chip reader-hsk-4-6' }, ['HSK 4–6']),
          el('span', { className: 'reader-legend-chip reader-hsk-7-9' }, ['HSK 7–9']),
          el('span', { className: 'reader-legend-chip reader-non-hsk' }, ['Non-HSK']),
        ]),
      ]),
      el('div', { className: 'pill-row reader-readability-row' }, [
        el('span', { className: 'pill reader-pill-1-3' }, [`${r.hsk1To3Pct ?? 0}% HSK 1–3 (${r.hsk1To3Count ?? 0})`]),
        el('span', { className: 'pill reader-pill-4-6' }, [`${r.hsk4To6Pct ?? 0}% HSK 4–6 (${r.hsk4To6Count ?? 0})`]),
        el('span', { className: 'pill reader-pill-7-9' }, [`${r.hsk7To9Pct ?? 0}% HSK 7–9 (${r.hsk7To9Count ?? 0})`]),
        el('span', { className: 'pill reader-pill-non' }, [`${r.nonHskPct ?? 0}% Non-HSK (${r.nonHskCount ?? 0})`]),
        el('span', { className: 'pill' }, [
          `${lastAnalysis.totalWordTokens} words · ${lastAnalysis.uniqueWords} unique · ${lastAnalysis.characterCount} chars`,
        ]),
        el('span', { className: 'pill' }, [
          `SRS: ${r.masteredCount ?? 0} mastered · ${r.learningCount ?? 0} learning · ${r.unseenCount ?? 0} unseen`,
        ]),
      ]),
    ]);

    summaryHost.appendChild(controlsCard);
    renderTokensOnly();
  }

  function shouldShowRuby(token) {
    if (!token.primaryPinyin) {
      return false;
    }
    if (rubyMode === 'all') {
      return true;
    }
    if (rubyMode === 'off') {
      return false;
    }
    if (token.srsStatus === 'mastered') {
      return false;
    }
    return token.hskLevel === null || token.hskLevel === undefined || token.hskLevel >= 4;
  }

  function levelHighlightClass(token) {
    if (!highlightLevels) {
      return '';
    }
    if (!token.hskLevel) {
      return 'reader-hsk-none';
    }
    if (token.hskLevel <= 3) {
      return 'reader-hsk-1-3';
    }
    if (token.hskLevel <= 6) {
      return 'reader-hsk-4-6';
    }
    return 'reader-hsk-7-9';
  }

  function srsStatusClass(token) {
    if (token.srsStatus === 'mastered') {
      return 'reader-status-mastered';
    }
    if (token.srsStatus === 'learning') {
      return 'reader-status-learning';
    }
    return '';
  }

  function renderTokensOnly() {
    clearNode(passageHost);
    if (!lastAnalysis) {
      return;
    }
    const passageCard = el('div', { className: 'card reader-passage' });
    let currentParagraph = el('p', { className: 'reader-paragraph' });

    for (const token of (lastAnalysis.tokens || [])) {
      if (token.text === '\n') {
        passageCard.appendChild(currentParagraph);
        currentParagraph = el('p', { className: 'reader-paragraph' });
        continue;
      }
      if (!token.cjk) {
        currentParagraph.appendChild(el('span', { className: 'reader-non-cjk' }, [token.text]));
        continue;
      }

      const showRuby = shouldShowRuby(token);
      const classes = ['reader-token', levelHighlightClass(token), srsStatusClass(token)]
        .filter(Boolean)
        .join(' ');

      const hskTag = token.hskLevel ? `HSK ${formatHskLevel(token.hskLevel)}` : 'CC-CEDICT / Non-HSK';
      const titleParts = [token.text, hskTag];
      if (token.primaryPinyin) titleParts.push(token.primaryPinyin);
      if (token.primaryDefinition) titleParts.push(token.primaryDefinition);

      const contentNode = showRuby
        ? el('ruby', { lang: 'zh-Hans' }, [
            token.text,
            el('rt', {}, [token.primaryPinyin]),
          ])
        : el('span', { lang: 'zh-Hans' }, [token.text]);

      const btn = el('button', {
        type: 'button',
        className: classes,
        title: titleParts.join(' · '),
        onClick: () => {
          if (token.entryId) {
            openEntryDetailModal(token.entryId);
          } else {
            showWordLookupModal(token.text);
          }
        },
      }, [contentNode]);

      currentParagraph.appendChild(btn);
    }

    passageCard.appendChild(currentParagraph);
    passageHost.appendChild(passageCard);
  }

  return {
    init,
    onTabActivated,
    reloadIfAnalyzed: () => {
      if (lastAnalysis && textareaEl && textareaEl.value.trim()) {
        return analyzePassage();
      }
      return Promise.resolve();
    },
  };
}
