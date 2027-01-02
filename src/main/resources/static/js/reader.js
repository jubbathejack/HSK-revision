import { apiRequest } from './api.js';
import { audioPlayer, createAudioControls } from './audio.js';
import { openLookupSheet } from './lookup-sheet.js';
import { renderToneColoredPinyin, renderToneColoredText } from './tone-colors.js';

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

const READER_TARGET_LEVEL_KEY = 'hsk_reader_target_level';
const READER_SEPIA_KEY = 'hsk_reader_sepia';

/**
 * Reads persisted reader preference safely.
 * @param {string} key
 * @param {string} fallback
 * @returns {string}
 */
function readPref(key, fallback) {
  try {
    return window.localStorage.getItem(key) || fallback;
  } catch {
    return fallback;
  }
}

/**
 * Persists a reader preference safely.
 * @param {string} key
 * @param {string} value
 */
function writePref(key, value) {
  try {
    window.localStorage.setItem(key, value);
  } catch {
    // Ignore storage errors.
  }
}

/**
 * Controller for the offline "Paste & Read" Chinese Reader tab.
 */
export function createReaderController({
  el,
  clearNode,
  formatHskLevel,
  openEntryDetailModal,
  showWordLookupModal,
  onPracticeWrite,
  onNotify,
  onOpenLesson,
}) {
  let rootEl = null;
  let initialized = false;
  let lastAnalysis = null;
  let highlightLevels = true;
  let rubyMode = 'adaptive'; // 'adaptive' | 'all' | 'off'
  let targetHskLevel = Math.max(1, Math.min(7, Number(readPref(READER_TARGET_LEVEL_KEY, '1')) || 1));
  let sepiaEnabled = readPref(READER_SEPIA_KEY, '0') === '1';
  let miningFilter = 'all'; // 'all' | 'i1'
  let selectedMiningIds = new Set();
  let feedLevel = '0';
  let feedItems = [];
  let passageHost = null;
  let summaryHost = null;
  let miningHost = null;
  let feedHost = null;
  let statusEl = null;
  let textareaEl = null;
  let charCounterEl = null;
  let inputDisclosureEl = null;
  let inputSummaryLabelEl = null;

  function init() {
    rootEl = document.getElementById('reader-root');
    if (!rootEl || initialized) {
      return;
    }
    initialized = true;
    window.addEventListener('hsk:tone-palette-changed', () => {
      if (lastAnalysis) {
        renderTokensOnly();
      }
    });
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

  function setInputDisclosureOpen(isOpen) {
    if (!inputDisclosureEl) return;
    inputDisclosureEl.open = Boolean(isOpen);
    if (inputSummaryLabelEl) {
      inputSummaryLabelEl.textContent = isOpen ? 'Hide Passage Editor' : 'Edit / New Passage';
    }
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
      selectedMiningIds = new Set();
      statusEl.className = 'feedback-banner hidden';
      statusEl.textContent = '';
      // Auto-collapse paste editor after analysis so the passage claims the viewport.
      setInputDisclosureOpen(false);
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

    inputSummaryLabelEl = el('span', { className: 'reader-disclosure-action' }, ['Hide Passage Editor']);
    const summaryEl = el('summary', { className: 'reader-input-summary' }, [
      el('span', { className: 'reader-input-summary-title' }, ['Offline Chinese Reader']),
      inputSummaryLabelEl,
    ]);

    inputDisclosureEl = el('details', {
      className: 'card reader-input-card reader-input-disclosure',
      open: true,
    }, [
      summaryEl,
      el('div', { className: 'reader-input-body' }, [
        el('div', { className: 'entry-top' }, [
          el('p', { className: 'muted reader-subtitle' }, [
            'Paste any Simplified Chinese paragraph for offline word segmentation, comprehension scoring, adaptive pinyin, non-modal tap-to-define lookup, and i+1 mining.',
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
              selectedMiningIds = new Set();
              updateCharCounter();
              statusEl.className = 'feedback-banner hidden';
              clearNode(summaryHost);
              clearNode(passageHost);
              clearNode(miningHost);
              setInputDisclosureOpen(true);
            },
          }, ['Clear']),
        ]),
        statusEl,
      ]),
    ]);

    inputDisclosureEl.addEventListener('toggle', () => {
      if (inputSummaryLabelEl) {
        inputSummaryLabelEl.textContent = inputDisclosureEl.open ? 'Hide Passage Editor' : 'Edit / New Passage';
      }
    });

    summaryHost = el('div', { className: 'reader-summary-host' });
    passageHost = el('div', { className: 'reader-passage-host' });
    miningHost = el('div', { className: 'reader-mining-host' });
    feedHost = el('div', { className: 'reader-feed-host' });

    rootEl.appendChild(inputDisclosureEl);
    rootEl.appendChild(summaryHost);
    rootEl.appendChild(passageHost);
    rootEl.appendChild(miningHost);
    rootEl.appendChild(feedHost);

    renderFeedShell();
  }

  function renderAnalysis() {
    clearNode(summaryHost);
    clearNode(passageHost);
    clearNode(miningHost);
    if (!lastAnalysis) {
      return;
    }

    const r = lastAnalysis.readability || {};
    const totalSrs = (r.masteredCount ?? 0) + (r.learningCount ?? 0) + (r.unseenCount ?? 0);
    const knownCount = r.knownCount ?? ((r.masteredCount ?? 0) + (r.learningCount ?? 0));
    const knownPct = r.knownPercent ?? (totalSrs > 0 ? Math.round((knownCount * 100) / totalSrs) : 0);
    const difficultyLabel = r.difficultyLabel
      || (knownPct >= 95 ? 'Comfortable' : knownPct >= 85 ? 'i+1 Sweet Spot' : 'Challenging');
    const diffClass = knownPct >= 95
      ? 'reader-comprehension-good'
      : knownPct >= 85
        ? 'reader-comprehension-mid'
        : 'reader-comprehension-hard';

    const highlightCheckbox = el('input', {
      id: 'reader-highlight-toggle',
      type: 'checkbox',
    });
    highlightCheckbox.checked = highlightLevels;
    highlightCheckbox.addEventListener('change', () => {
      highlightLevels = highlightCheckbox.checked;
      renderTokensOnly();
    });

    const sepiaBtn = el('button', {
      type: 'button',
      className: `btn secondary small${sepiaEnabled ? ' is-on' : ''}`,
      'aria-pressed': sepiaEnabled ? 'true' : 'false',
      onClick: () => {
        sepiaEnabled = !sepiaEnabled;
        writePref(READER_SEPIA_KEY, sepiaEnabled ? '1' : '0');
        sepiaBtn.classList.toggle('is-on', sepiaEnabled);
        sepiaBtn.setAttribute('aria-pressed', sepiaEnabled ? 'true' : 'false');
        sepiaBtn.textContent = sepiaEnabled ? 'Paper: Sepia' : 'Paper: Default';
        renderTokensOnly();
      },
    }, [sepiaEnabled ? 'Paper: Sepia' : 'Paper: Default']);

    const rubySelect = el('select', {
      id: 'reader-ruby-mode',
      'aria-label': 'Pinyin annotation mode',
    }, [
      el('option', { value: 'adaptive' }, ['Adaptive (Unseen / Above Target)']),
      el('option', { value: 'all' }, ['Pinyin: All Words']),
      el('option', { value: 'off' }, ['Pinyin: Off']),
    ]);
    rubySelect.value = rubyMode;
    rubySelect.addEventListener('change', () => {
      rubyMode = rubySelect.value;
      renderTokensOnly();
    });

    const targetSelect = el('select', {
      id: 'reader-target-level',
      'aria-label': 'Target HSK level for adaptive pinyin',
    }, [
      el('option', { value: '1' }, ['Target: HSK 1']),
      el('option', { value: '2' }, ['Target: HSK 2']),
      el('option', { value: '3' }, ['Target: HSK 3']),
      el('option', { value: '4' }, ['Target: HSK 4']),
      el('option', { value: '5' }, ['Target: HSK 5']),
      el('option', { value: '6' }, ['Target: HSK 6']),
      el('option', { value: '7' }, ['Target: HSK 7–9']),
    ]);
    targetSelect.value = String(targetHskLevel);
    targetSelect.addEventListener('change', () => {
      targetHskLevel = Math.max(1, Math.min(7, Number(targetSelect.value) || 1));
      writePref(READER_TARGET_LEVEL_KEY, String(targetHskLevel));
      renderTokensOnly();
    });

    const controlsCard = el('div', { className: 'card reader-controls-card' }, [
      el('div', { className: 'reader-controls-row' }, [
        el('span', { className: `pill reader-comprehension-pill ${diffClass}` }, [
          `${knownPct}% Known · ${difficultyLabel}`,
        ]),
        el('label', { className: 'checkbox-label' }, [
          highlightCheckbox,
          'Level Underlines',
        ]),
        el('div', { className: 'toolbar-group' }, [
          el('label', { for: 'reader-ruby-mode' }, ['Pinyin']),
          rubySelect,
        ]),
        targetSelect,
        sepiaBtn,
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

    const spottedGrammar = Array.isArray(lastAnalysis.spottedGrammar) ? lastAnalysis.spottedGrammar : [];
    if (spottedGrammar.length > 0) {
      const grammarItems = spottedGrammar.map((g) => el('div', { className: 'reader-grammar-item' }, [
        el('div', { className: 'reader-grammar-header' }, [
          el('div', { className: 'pill-row reader-grammar-pills' }, [
            el('span', { className: 'pill' }, [`HSK ${formatHskLevel(g.hskLevel)}`]),
            el('span', { className: 'pill reader-i1-pill', lang: 'zh-Hans' }, [g.matchedCue]),
          ]),
          typeof onOpenLesson === 'function'
            ? el('button', {
              type: 'button',
              className: 'btn secondary small reader-grammar-open-btn',
              onClick: () => onOpenLesson(g.lessonId),
            }, ['Open Lesson →'])
            : null,
        ]),
        el('strong', { className: 'reader-grammar-title' }, [g.title]),
        el('div', { className: 'grammar-pattern reader-grammar-pattern', lang: 'zh-Hans' }, [g.pattern]),
        g.explanation ? el('p', { className: 'muted reader-grammar-explanation' }, [g.explanation]) : null,
      ]));

      summaryHost.appendChild(el('details', { className: 'card reader-grammar-card' }, [
        el('summary', { className: 'reader-grammar-summary' }, [
          `Grammar Patterns Spotted (${spottedGrammar.length})`,
        ]),
        el('div', { className: 'reader-grammar-list' }, grammarItems),
      ]));
    }

    renderTokensOnly();
    renderMiningPanel();
  }

  function renderMiningPanel() {
    clearNode(miningHost);
    if (!lastAnalysis) return;
    const allCandidates = Array.isArray(lastAnalysis.miningCandidates) ? lastAnalysis.miningCandidates : [];
    const i1Sentences = Array.isArray(lastAnalysis.iPlusOneSentences) ? lastAnalysis.iPlusOneSentences : [];
    if (allCandidates.length === 0 && i1Sentences.length === 0) {
      return;
    }

    const card = el('section', { className: 'card reader-mining-card' });
    const filtered = miningFilter === 'i1'
      ? allCandidates.filter((c) => c.inIPlusOne)
      : allCandidates;

    const mineStatus = el('div', { className: 'feedback-banner hidden', 'aria-live': 'polite' });

    const allBtn = el('button', {
      type: 'button',
      className: `btn small ${miningFilter === 'all' ? 'primary' : 'secondary'}`,
      onClick: () => {
        miningFilter = 'all';
        renderMiningPanel();
      },
    }, [`All Unseen (${allCandidates.length})`]);

    const i1Count = allCandidates.filter((c) => c.inIPlusOne).length;
    const i1Btn = el('button', {
      type: 'button',
      className: `btn small ${miningFilter === 'i1' ? 'primary' : 'secondary'}`,
      onClick: () => {
        miningFilter = 'i1';
        renderMiningPanel();
      },
    }, [`i+1 Only (${i1Count})`]);

    const enrollBtn = el('button', {
      type: 'button',
      className: 'btn primary small',
      disabled: selectedMiningIds.size === 0,
      onClick: async () => {
        if (selectedMiningIds.size === 0) return;
        enrollBtn.disabled = true;
        try {
          const entryIds = [...selectedMiningIds].slice(0, 100);
          const res = await apiRequest('/api/flashcards/enroll-batch', {
            method: 'POST',
            body: JSON.stringify({ entryIds, cardType: 'recognition' }),
          });
          mineStatus.className = 'feedback-banner ok';
          mineStatus.textContent = `Enrolled ${res.enrolledCount ?? 0} new card${res.enrolledCount === 1 ? '' : 's'} into recognition flashcards.`;
          selectedMiningIds = new Set();
        } catch (err) {
          mineStatus.className = 'feedback-banner bad';
          mineStatus.textContent = err.message || 'Could not enroll selected words.';
        } finally {
          enrollBtn.disabled = selectedMiningIds.size === 0;
        }
      },
    }, [`Enroll Selected (${selectedMiningIds.size})`]);

    const selectAllBtn = el('button', {
      type: 'button',
      className: 'btn secondary small',
      disabled: filtered.length === 0,
      onClick: () => {
        const allSelected = filtered.length > 0 && filtered.every((c) => selectedMiningIds.has(c.entryId));
        if (allSelected) {
          for (const c of filtered) selectedMiningIds.delete(c.entryId);
        } else {
          for (const c of filtered) selectedMiningIds.add(c.entryId);
        }
        renderMiningPanel();
      },
    }, [filtered.length > 0 && filtered.every((c) => selectedMiningIds.has(c.entryId)) ? 'Deselect All' : 'Select All']);

    card.appendChild(el('div', { className: 'entry-top' }, [
      el('div', {}, [
        el('h3', { className: 'lesson-section-heading' }, ['i+1 Vocabulary Mining']),
        el('p', { className: 'muted' }, [
          'Select unseen HSK words from this passage to enroll into your spaced-repetition deck.',
        ]),
      ]),
      el('div', { className: 'toolbar-actions' }, [allBtn, i1Btn]),
    ]));

    if (i1Sentences.length > 0) {
      const sentList = el('div', { className: 'reader-i1-sentences' }, i1Sentences.map((s) => el('div', {
        className: 'reader-i1-sentence-item',
      }, [
        el('div', { className: 'reader-i1-sentence-text', lang: 'zh-Hans' }, [s.sentenceText]),
        el('div', { className: 'pill-row' }, [
          el('span', { className: 'pill reader-i1-pill' }, ['i+1']),
          el('span', { className: 'pill', lang: 'zh-Hans' }, [`${s.targetWord} · ${s.targetPinyin || ''}`]),
          el('span', { className: 'muted' }, [s.targetDefinition || '']),
        ]),
      ])));
      card.appendChild(sentList);
    }

    if (filtered.length > 0) {
      card.appendChild(el('div', { className: 'toolbar-actions reader-mining-actions' }, [
        selectAllBtn,
        enrollBtn,
      ]));
      card.appendChild(mineStatus);

      const listEl = el('div', { className: 'reader-mining-list' }, filtered.map((cand) => {
        const cb = el('input', { type: 'checkbox' });
        cb.checked = selectedMiningIds.has(cand.entryId);
        cb.addEventListener('change', () => {
          if (cb.checked) {
            selectedMiningIds.add(cand.entryId);
          } else {
            selectedMiningIds.delete(cand.entryId);
          }
          enrollBtn.disabled = selectedMiningIds.size === 0;
          enrollBtn.textContent = `Enroll Selected (${selectedMiningIds.size})`;
        });
        return el('label', { className: 'reader-mining-row' }, [
          cb,
          el('span', { className: 'reader-mining-word', lang: 'zh-Hans' }, [
            renderToneColoredText(cand.simplified, cand.pinyin || ''),
          ]),
          el('span', { className: 'pill' }, [`HSK ${formatHskLevel(cand.hskLevel)}`]),
          cand.inIPlusOne ? el('span', { className: 'pill reader-i1-pill' }, ['i+1']) : null,
          el('span', { className: 'pinyin-text' }, [renderToneColoredPinyin(cand.pinyin || '')]),
          el('span', { className: 'muted reader-mining-def' }, [cand.definition || '']),
          cand.frequency > 1 ? el('span', { className: 'pill' }, [`×${cand.frequency}`]) : null,
        ]);
      }));
      card.appendChild(listEl);
    } else {
      card.appendChild(el('p', { className: 'muted' }, ['No i+1-only candidates in this passage. Switch to All Unseen to view all new HSK words.']));
    }

    miningHost.appendChild(card);
  }

  function renderFeedShell() {
    clearNode(feedHost);
    const levelSelect = el('select', {
      id: 'reader-i1-level',
      'aria-label': 'i+1 feed HSK level',
    }, [
      el('option', { value: '0' }, ['All HSK 1–9']),
      el('option', { value: '1' }, ['HSK 1']),
      el('option', { value: '2' }, ['HSK 2']),
      el('option', { value: '3' }, ['HSK 3']),
      el('option', { value: '4' }, ['HSK 4']),
      el('option', { value: '5' }, ['HSK 5']),
      el('option', { value: '6' }, ['HSK 6']),
      el('option', { value: '7' }, ['HSK 7–9']),
    ]);
    levelSelect.value = feedLevel;
    levelSelect.addEventListener('change', () => {
      feedLevel = levelSelect.value;
    });

    const feedStatus = el('div', { className: 'feedback-banner hidden', 'aria-live': 'polite' });
    const feedListHost = el('div', { className: 'reader-feed-list' });

    const loadBtn = el('button', {
      type: 'button',
      className: 'btn secondary',
      onClick: async () => {
        loadBtn.disabled = true;
        feedStatus.className = 'feedback-banner info';
        feedStatus.textContent = 'Scanning offline sentence corpus for i+1 matches...';
        try {
          const data = await apiRequest(`/api/reader/i-plus-one?level=${encodeURIComponent(feedLevel)}&limit=15`);
          feedItems = Array.isArray(data.sentences) ? data.sentences : [];
          feedStatus.className = 'feedback-banner hidden';
          renderFeedItems(feedListHost, feedStatus);
        } catch (err) {
          feedStatus.className = 'feedback-banner bad';
          feedStatus.textContent = err.message || 'Could not load i+1 feed.';
        } finally {
          loadBtn.disabled = false;
        }
      },
    }, ['Load i+1 Feed']);

    const commuteBtn = el('button', {
      type: 'button',
      className: 'btn secondary',
      onClick: () => {
        if (!feedItems.length) {
          feedStatus.className = 'feedback-banner info';
          feedStatus.textContent = 'Load the i+1 feed first to start Commute Play.';
          return;
        }
        const tracks = feedItems.map((item) => ({
          clipKey: item.audioClipKey || null,
          title: item.sentenceText || item.targetWord || '',
          pinyin: item.targetPinyin || '',
          translation: item.englishTranslation || item.targetDefinition || '',
        }));
        audioPlayer.playQueue(tracks, 0);
      },
    }, ['▶ Commute Play']);

    const feedCard = el('section', { className: 'card reader-feed-card' }, [
      el('div', { className: 'entry-top' }, [
        el('div', {}, [
          el('h3', { className: 'lesson-section-heading' }, ['Corpus i+1 Reading Feed']),
          el('p', { className: 'muted' }, [
            'Discover offline example sentences with exactly 1 unseen HSK word and zero unknown non-HSK words (with optional offline audio playback).',
          ]),
        ]),
        el('div', { className: 'toolbar-actions' }, [levelSelect, loadBtn, commuteBtn]),
      ]),
      feedStatus,
      feedListHost,
    ]);

    feedHost.appendChild(feedCard);
    if (feedItems.length > 0) {
      renderFeedItems(feedListHost, feedStatus);
    }
  }

  function renderFeedItems(feedListHost, feedStatus) {
    clearNode(feedListHost);
    if (!feedItems.length) {
      feedListHost.appendChild(el('p', { className: 'muted' }, [
        'No i+1 sentences found yet for this level. Review more flashcards or try another HSK level.',
      ]));
      return;
    }

    for (const item of feedItems) {
      const mineBtn = el('button', {
        type: 'button',
        className: 'btn primary small',
        onClick: async () => {
          mineBtn.disabled = true;
          try {
            await apiRequest('/api/flashcards/words/enroll', {
              method: 'POST',
              body: JSON.stringify({
                entryId: item.targetEntryId,
                facets: ['recognition', 'cloze'],
                replaceFacets: false,
                minedContext: {
                  sentenceZh: item.sentenceText,
                  sentenceEn: item.englishTranslation || null,
                  audioClipKey: item.audioClipKey || null,
                  sourceTitle: 'i+1 Reading Feed',
                },
              }),
            });
            mineBtn.textContent = 'Mined 1T ✓';
            feedStatus.className = 'feedback-banner ok';
            feedStatus.textContent = `Mined "${item.targetWord}" with sentence context (recognition + cloze).`;
          } catch (err) {
            mineBtn.disabled = false;
            feedStatus.className = 'feedback-banner bad';
            feedStatus.textContent = err.message || 'Could not mine word.';
          }
        },
      }, ['+1T Mine']);

      const openBtn = el('button', {
        type: 'button',
        className: 'btn secondary small',
        onClick: () => {
          if (textareaEl) {
            textareaEl.value = item.sentenceText;
            updateCharCounter();
            analyzePassage();
            rootEl.scrollIntoView({ behavior: 'smooth', block: 'start' });
          }
        },
      }, ['Open in Reader']);

      const audioControls = item.audioClipKey
        ? createAudioControls(el, item.audioClipKey, { compact: true })
        : null;

      feedListHost.appendChild(el('div', { className: 'reader-feed-item' }, [
        el('div', { className: 'entry-top' }, [
          el('div', { className: 'reader-feed-sentence', lang: 'zh-Hans' }, [item.sentenceText]),
          el('span', { className: 'pill reader-i1-pill' }, [`i+${item.unknownCount || 1}`]),
        ]),
        item.englishTranslation
          ? el('p', { className: 'muted reader-feed-en' }, [item.englishTranslation])
          : null,
        el('div', { className: 'pill-row reader-feed-meta' }, [
          el('span', { className: 'pill', lang: 'zh-Hans' }, [`Target: ${item.targetWord}`]),
          el('span', { className: 'pill' }, [`HSK ${formatHskLevel(item.targetHskLevel)}`]),
          item.targetPinyin ? el('span', { className: 'pinyin-text' }, [renderToneColoredPinyin(item.targetPinyin)]) : null,
          item.targetDefinition ? el('span', { className: 'muted' }, [item.targetDefinition]) : null,
        ]),
        el('div', { className: 'toolbar-actions reader-feed-actions' }, [
          audioControls,
          mineBtn,
          openBtn,
        ]),
      ]));
    }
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
    // Always show ruby on non-HSK words, words above the learner's target level,
    // and unseen words inside or above the target level (fixes HSK 1-3 blind spot).
    if (token.hskLevel === null || token.hskLevel === undefined) {
      return true;
    }
    if (token.hskLevel > targetHskLevel) {
      return true;
    }
    return token.srsStatus === 'unseen' && token.hskLevel >= targetHskLevel;
  }

  function levelUnderlineClass(token) {
    if (!highlightLevels) {
      return '';
    }
    if (!token.hskLevel) {
      return 'reader-ul-none';
    }
    if (token.hskLevel <= 3) {
      return 'reader-ul-1-3';
    }
    if (token.hskLevel <= 6) {
      return 'reader-ul-4-6';
    }
    return 'reader-ul-7-9';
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

  function extractSentenceForToken(tokens, targetIndex) {
    const isBoundary = (text) => /[。！？!?\n]/.test(String(text || ''));
    let start = targetIndex;
    while (start > 0 && !isBoundary(tokens[start - 1].text)) {
      start--;
    }
    let end = targetIndex;
    while (end < tokens.length - 1 && !isBoundary(tokens[end].text)) {
      end++;
    }
    let out = '';
    for (let i = start; i <= end; i++) {
      const piece = tokens[i].text || '';
      if (piece === '\n') {
        break;
      }
      out += piece;
    }
    return out.trim().slice(0, 380);
  }

  function renderTokensOnly() {
    clearNode(passageHost);
    if (!lastAnalysis) {
      return;
    }
    const surfaceClass = sepiaEnabled
      ? 'card reader-passage reader-prose reader-surface-sepia'
      : 'card reader-passage reader-prose';
    const passageCard = el('div', { className: surfaceClass });
    let currentParagraph = el('p', { className: 'reader-paragraph reader-prose-paragraph' });
    const allTokens = lastAnalysis.tokens || [];

    for (let tokenIndex = 0; tokenIndex < allTokens.length; tokenIndex++) {
      const token = allTokens[tokenIndex];
      if (token.text === '\n') {
        passageCard.appendChild(currentParagraph);
        currentParagraph = el('p', { className: 'reader-paragraph reader-prose-paragraph' });
        continue;
      }
      if (!token.cjk) {
        currentParagraph.appendChild(el('span', { className: 'reader-non-cjk' }, [token.text]));
        continue;
      }

      const showRuby = shouldShowRuby(token);
      const classes = ['reader-token', 'reader-prose-token', levelUnderlineClass(token), srsStatusClass(token)]
        .filter(Boolean)
        .join(' ');

      const hskTag = token.hskLevel ? `HSK ${formatHskLevel(token.hskLevel)}` : 'CC-CEDICT / Non-HSK';
      const titleParts = [token.text, hskTag];
      if (token.primaryPinyin) titleParts.push(token.primaryPinyin);
      if (token.primaryDefinition) titleParts.push(token.primaryDefinition);

      const hanziNode = renderToneColoredText(token.text, token.primaryPinyin || '');
      const contentNode = showRuby
        ? el('ruby', { lang: 'zh-Hans' }, [
            el('span', { className: 'reader-token-hanzi' }, [hanziNode]),
            el('rt', {}, [renderToneColoredPinyin(token.primaryPinyin || '')]),
          ])
        : el('span', { className: 'reader-token-hanzi', lang: 'zh-Hans' }, [hanziNode]);

      const sentenceZh = extractSentenceForToken(allTokens, tokenIndex);
      const btn = el('button', {
        type: 'button',
        className: classes,
        title: titleParts.join(' · '),
        onClick: () => {
          openLookupSheet(token.text, {
            minedContext: sentenceZh
              ? { sentenceZh, sourceTitle: 'Offline Reader' }
              : null,
            onWordStatusChanged: () => {
              if (textareaEl && textareaEl.value.trim()) {
                analyzePassage();
              }
            },
            onPracticeWrite,
            onNotify,
            onOpenFull: (word, entryId) => {
              if (entryId) {
                openEntryDetailModal(entryId);
              } else if (token.entryId) {
                openEntryDetailModal(token.entryId);
              } else {
                showWordLookupModal(word);
              }
            },
          });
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
