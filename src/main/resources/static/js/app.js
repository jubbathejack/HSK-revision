import { apiRequest } from './api.js';
import { audioPlayer, createAudioControls } from './audio.js';
import { HanziCanvas } from './canvas.js';
import { createComponentExplorerController } from './components.js';
import { createLessonsController } from './lessons.js';
import {
  createMultiCharWriter,
  cycleAutoAdvanceDelayMs,
  formatAutoAdvanceLabel,
  getAutoAdvanceDelayMs,
} from './multi-char-writer.js';
import { createReaderController } from './reader.js';
import { createSpeechPracticeWidget, getSpeechCapabilities } from './speech.js';
import { initThemeToggle } from './theme.js';
import { createToneCalibrationController } from './tone-calibration.js';
import { createTonePairController } from './tone-pairs.js';

const activeSpeechWidgets = {
  modal: new Set(),
  main: new Set(),
  lessons: new Set(),
};

function registerSpeechWidget(scope, widget) {
  const bucket = activeSpeechWidgets[scope] || activeSpeechWidgets.main;
  bucket.add(widget);
  return widget;
}

function disposeSpeechWidgets(scope = null) {
  const keys = scope ? [scope] : Object.keys(activeSpeechWidgets);
  for (const key of keys) {
    const bucket = activeSpeechWidgets[key];
    if (!bucket) continue;
    for (const widget of bucket) {
      try {
        widget.dispose();
      } catch {
        // Ignore cleanup errors on detached nodes.
      }
    }
    bucket.clear();
  }
}

function createSpeakToggle(speechOpts, { scope = 'main', compact = false, label = 'Speak' } = {}) {
  const button = el('button', {
    type: 'button',
    className: `btn-speak-toggle hidden${compact ? ' btn-speak-compact' : ''}`,
    'aria-expanded': 'false',
    'aria-label': `Practice speaking ${speechOpts.expectedText}`,
  }, [`● ${label}`]);
  const slot = el('div', { className: 'speech-toggle-slot hidden' });
  let mountedWidget = null;

  button.addEventListener('click', (ev) => {
    ev.stopPropagation();
    const open = slot.classList.contains('hidden');
    if (open) {
      if (!mountedWidget) {
        mountedWidget = createSpeechPracticeWidget(el, speechOpts);
        registerSpeechWidget(scope, mountedWidget);
        slot.appendChild(mountedWidget.element);
      }
      slot.classList.remove('hidden');
      button.classList.add('active');
      button.setAttribute('aria-expanded', 'true');
    } else {
      slot.classList.add('hidden');
      button.classList.remove('active');
      button.setAttribute('aria-expanded', 'false');
    }
  });

  getSpeechCapabilities()
    .then((caps) => {
      if (caps && caps.enabled && caps.modelLoaded) {
        button.classList.remove('hidden');
      }
    })
    .catch(() => {});

  return { button, slot };
}

/**
 * Safe DOM element builder avoiding raw innerHTML injection.
 * @param {string} tag
 * @param {Record<string, any>} [attrs]
 * @param {Array<Node|string|null|undefined>} [children]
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

function clearNode(node) {
  while (node.firstChild) {
    node.removeChild(node.firstChild);
  }
}

function formatHskLevel(level) {
  return Number(level) === 7 ? '7–9' : String(level);
}

function hskBadge(level) {
  if (!level) {
    return el('span', { className: 'pill cedict' }, ['CC-CEDICT']);
  }
  const clamped = Math.min(Math.max(Number(level), 1), 7);
  return el('span', { className: `pill hsk${clamped}` }, [`HSK ${formatHskLevel(clamped)}`]);
}

// =========================================================================
// TAB NAVIGATION & MODAL
// =========================================================================

const modal = document.getElementById('detail-modal');
const modalTitle = document.getElementById('modal-title');
const modalBody = document.getElementById('modal-body');

function openModal(title, contentNode) {
  disposeSpeechWidgets('modal');
  modalTitle.textContent = title;
  clearNode(modalBody);
  modalBody.appendChild(contentNode);
  modal.classList.remove('hidden');
}

function closeModal() {
  disposeSpeechWidgets('modal');
  toneCalibration.dispose();
  audioPlayer.stop();
  modal.classList.add('hidden');
}

document.getElementById('modal-close-btn').addEventListener('click', closeModal);
document.getElementById('modal-backdrop').addEventListener('click', closeModal);

function switchTab(tabName) {
  audioPlayer.stop();
  disposeSpeechWidgets('main');
  lessonsController.stopAnimations();
  hwState.canvas?.stopAnimation();
  clearHwAutoAdvance();
  if (srsState.writer) {
    srsState.writer.dispose();
    srsState.writer = null;
  }
  if (quizState.activeWriter) {
    quizState.activeWriter.dispose();
    quizState.activeWriter = null;
  }
  document.querySelectorAll('.nav-btn').forEach((btn) => {
    btn.classList.toggle('active', btn.dataset.tab === tabName);
  });
  document.querySelectorAll('.tab-panel').forEach((panel) => {
    panel.classList.toggle('active', panel.id === `tab-${tabName}`);
  });

  if (tabName === 'lessons') {
    lessonsController.onTabActivated();
  } else if (tabName === 'flashcards' && !srsState.loadedOnce) {
    loadFlashcardSession().catch((err) => {
      const stage = document.getElementById('srs-stage');
      clearNode(stage);
      stage.appendChild(el('p', { className: 'muted' }, [err.message]));
    });
  } else if (tabName === 'handwriting' && !hwState.loadedOnce) {
    loadHandwritingCharacters(0);
  } else if (tabName === 'dictionary' && !dictState.loadedOnce) {
    searchDictionary(0);
  } else if (tabName === 'phrases' && !phraseState.loadedOnce) {
    searchPhrases(0);
  } else if (tabName === 'reader') {
    readerController.onTabActivated();
  } else if (tabName === 'practice' && quizState.subView === 'tone_pairs') {
    tonePairController.loadAndRenderMatrix(
      document.getElementById('tone-pair-trainer-panel'),
      { compact: false },
    ).catch(() => {});
  } else if (tabName === 'progress') {
    loadProgress();
  }
}

document.querySelectorAll('.nav-btn').forEach((btn) => {
  btn.addEventListener('click', () => switchTab(btn.dataset.tab));
});

// =========================================================================
// TAP-TO-DEFINE & ENTRY DETAIL MODAL
// =========================================================================

async function showWordLookupModal(word) {
  try {
    const data = await apiRequest(`/api/dictionary/lookup?word=${encodeURIComponent(word)}`);
    const container = el('div', { className: 'progress-stack' });

    if (data.hskMatches?.length) {
      for (const entry of data.hskMatches) {
        const card = el('div', { className: 'card' }, [
          el('div', { className: 'entry-top' }, [
            el('span', { className: 'hanzi-word', lang: 'zh-Hans' }, [entry.simplified]),
            hskBadge(entry.hskLevel),
          ]),
          ...entry.readings.map((r) => el('p', { className: 'reading-audio-row' }, [
            el('span', { className: 'pinyin-text' }, [r.pinyinTone]),
            ` — ${r.fullDefinition}`,
            createAudioControls(el, r.audioClipKey, {
              label: `Play ${entry.simplified} (${r.pinyinTone})`,
            }),
          ])),
          el('div', { className: 'toolbar-actions' }, [
            el('button', {
              className: 'btn secondary small',
              onClick: () => openEntryDetailModal(entry.id),
            }, ['Full Entry & Phrases']),
            el('button', {
              className: 'btn primary small',
              onClick: async () => {
                await enrollEntry(entry.id, 'recognition');
              },
            }, ['+ Flashcards']),
          ]),
        ]);
        container.appendChild(card);
      }
    }

    if (data.cedictMatches?.length) {
      const cedictCard = el('div', { className: 'card' }, [
        el('div', { className: 'entry-top' }, [
          el('strong', {}, ['CC-CEDICT']),
          hskBadge(null),
        ]),
        ...data.cedictMatches.slice(0, 4).map((c) => el('p', {}, [
          el('span', { className: 'pinyin-text' }, [c.pinyinTone]),
          ` (${c.traditional}) — ${c.definitions}`,
        ])),
      ]);
      container.appendChild(cedictCard);
    }

    if (data.characters?.length) {
      const charList = el('div', { className: 'char-breakdown-list' }, data.characters.map((ch) => el('div', {
        className: 'char-breakdown-item',
      }, [
        el('div', { className: 'entry-top' }, [
          el('button', {
            className: 'btn secondary small',
            disabled: !ch.hasStrokeData,
            onClick: () => {
              closeModal();
              openCharacterInHandwriting(ch.character);
            },
          }, [`Write ${ch.character} (${ch.strokeCount} str)`]),
          el('span', { className: 'muted' }, [ch.decomposition || '']),
        ]),
        componentExplorer.renderComponentPills(ch),
      ])));
      container.appendChild(el('div', { className: 'card' }, [
        el('strong', {}, ['Characters, Components & Confusables:']),
        charList,
      ]));
    }

    if (!data.hskMatches?.length && !data.cedictMatches?.length) {
      container.appendChild(el('p', { className: 'muted' }, ['No dictionary entry found for this token.']));
    }

    openModal(`Lookup: ${word}`, container);
  } catch (err) {
    openModal('Lookup Error', el('p', { className: 'muted' }, [err.message]));
  }
}

async function openEntryDetailModal(entryId) {
  try {
    const detail = await apiRequest(`/api/dictionary/entries/${entryId}`);
    const container = el('div', { className: 'progress-stack' });

    const headerCard = el('div', { className: 'card' }, [
      el('div', { className: 'entry-top' }, [
        el('span', { className: 'hanzi-hero', lang: 'zh-Hans' }, [detail.simplified]),
        hskBadge(detail.hskLevel),
      ]),
      ...detail.readings.map((r) => el('p', { className: 'reading-audio-row' }, [
        r.primary ? '' : 'also: ',
        el('span', { className: 'pinyin-text' }, [r.pinyinTone]),
        ` — ${r.fullDefinition}`,
        createAudioControls(el, r.audioClipKey, {
          label: `Play ${detail.simplified} (${r.pinyinTone})`,
        }),
      ])),
      el('div', { className: 'toolbar-actions' }, [
        el('button', {
          className: 'btn primary small',
          onClick: async () => {
            await enrollEntry(detail.id, 'recognition');
            await enrollEntry(detail.id, 'recall');
          },
        }, [detail.enrolledInSrs ? 'Enrolled in Flashcards ✓' : '+ Add to Flashcards']),
        el('button', {
          className: 'btn secondary small',
          onClick: async (ev) => {
            await enrollEntry(detail.id, 'speaking');
            ev.currentTarget.textContent = 'Speaking Card Enrolled ✓';
          },
        }, ['+ Speaking Card']),
        el('button', {
          className: 'btn secondary small',
          onClick: async (ev) => {
            await enrollEntry(detail.id, 'dictation');
            ev.currentTarget.textContent = 'Dictation Card Enrolled ✓';
          },
        }, ['+ Dictation Card']),
      ]),
    ]);

    const speechHost = el('div', { className: 'modal-speech-box hidden' });
    headerCard.appendChild(speechHost);
    container.appendChild(headerCard);

    if (detail.readings?.length) {
      getSpeechCapabilities()
        .then((caps) => {
          if (!caps || !caps.enabled || !caps.modelLoaded) {
            return;
          }
          speechHost.classList.remove('hidden');
          const mountReadingWidget = (reading) => {
            disposeSpeechWidgets('modal');
            clearNode(speechHost);
            speechHost.appendChild(el('strong', {}, ['Pronunciation Practice']));
            if (detail.readings.length > 1) {
              const picker = el('div', { className: 'reading-picker-row' });
              for (const r of detail.readings) {
                picker.appendChild(el('button', {
                  type: 'button',
                  className: `reading-pill-btn${r.id === reading.id ? ' active' : ''}`,
                  onClick: () => mountReadingWidget(r),
                }, [`${r.pinyinTone}`]));
              }
              speechHost.appendChild(picker);
            }
            const widget = createSpeechPracticeWidget(el, {
              targetType: 'entry',
              entryId: detail.id,
              expectedText: detail.simplified,
              expectedPinyin: reading.pinyinTone || reading.pinyinNumbered,
            });
            registerSpeechWidget('modal', widget);
            speechHost.appendChild(widget.element);
          };
          const initialReading = detail.readings.find((r) => r.primary) || detail.readings[0];
          mountReadingWidget(initialReading);
        })
        .catch(() => {});
    }

    if (detail.characters?.length) {
      container.appendChild(el('div', { className: 'card' }, [
        el('strong', {}, ['Character Breakdown, Radicals & Confusables']),
        el('div', { className: 'char-breakdown-list' }, detail.characters.map((ch) => el('div', {
          className: 'char-breakdown-item',
        }, [
          el('div', { className: 'entry-top' }, [
            el('button', {
              className: 'btn secondary small',
              disabled: !ch.hasStrokeData,
              onClick: () => {
                closeModal();
                openCharacterInHandwriting(ch.character);
              },
            }, [`Write ${ch.character} · ${ch.strokeCount} strokes`]),
            el('span', { className: 'muted' }, [
              ch.decomposition ? `IDS: ${ch.decomposition}` : '',
            ]),
          ]),
          componentExplorer.renderComponentPills(ch),
        ]))),
      ]));
    }

    if (detail.phrases?.length) {
      const phrasesBox = el('div', { className: 'card' }, [
        el('strong', {}, ['Example Phrases']),
        ...detail.phrases.map((p) => renderPhraseElement(p)),
      ]);
      container.appendChild(phrasesBox);
    }

    openModal(detail.simplified, container);
  } catch (err) {
    openModal('Error', el('p', { className: 'muted' }, [err.message]));
  }
}

function renderPhraseElement(phrase, opts = {}) {
  const tokenButtons = el('div', { className: 'token-row' }, (phrase.tokens || []).map((tok) => {
    const isPunc = /^[，。！？；：、“”‘’（）\s,.!?;:'"()]+$/.test(tok);
    if (isPunc) {
      return el('span', { className: 'muted' }, [tok]);
    }
    return el('button', {
      className: 'word-token',
      lang: 'zh-Hans',
      onClick: () => showWordLookupModal(tok),
    }, [tok]);
  }));

  const speakToggle = createSpeakToggle({
    targetType: 'phrase',
    phraseId: phrase.id ?? null,
    expectedText: phrase.chineseText,
    expectedPinyin: phrase.pinyinTone,
  }, { scope: opts.scope || 'main', compact: true, label: 'Speak' });

  return el('div', { className: 'card' }, [
    el('div', { className: 'entry-top' }, [
      tokenButtons,
      el('div', { className: 'phrase-meta-actions' }, [
        createAudioControls(el, phrase.audioClipKey, {
          label: `Play phrase ${phrase.chineseText}`,
        }),
        speakToggle.button,
        hskBadge(phrase.hskLevel),
      ]),
    ]),
    el('div', { className: 'pinyin-text' }, [phrase.pinyinTone]),
    el('div', { className: 'muted' }, [phrase.englishTranslation]),
    speakToggle.slot,
  ]);
}

async function enrollEntry(entryId, cardType) {
  const res = await apiRequest('/api/flashcards/enroll', {
    method: 'POST',
    body: JSON.stringify({ entryId, cardType }),
  });
  return res;
}

// =========================================================================
// HANDWRITING PRACTICE
// =========================================================================

const hwState = {
  loadedOnce: false,
  mode: 'guided', // 'guided' | 'freehand'
  activeCharData: null,
  canvas: null,
  charList: [],
  autoAdvanceTimer: null,
  offset: 0,
  limit: 120,
  radical: '',
  component: '',
  minStrokes: 0,
  maxStrokes: 0,
  radicalsLoadedLevel: null,
};

const hwCanvasEl = document.getElementById('hw-canvas');
const hwFeedback = document.getElementById('hw-feedback');

function clearHwAutoAdvance() {
  if (hwState.autoAdvanceTimer !== null) {
    window.clearTimeout(hwState.autoAdvanceTimer);
    hwState.autoAdvanceTimer = null;
  }
}

function setHwFeedback(type, msg) {
  hwFeedback.className = `feedback-banner ${type}`;
  hwFeedback.textContent = msg;
}

hwState.canvas = new HanziCanvas(hwCanvasEl, {
  onPointerDown: () => clearHwAutoAdvance(),
  onStrokeComplete: async (strokeIndex, points) => {
    if (hwState.mode !== 'guided' || !hwState.activeCharData) {
      return;
    }
    try {
      const res = await apiRequest('/api/handwriting/check-stroke', {
        method: 'POST',
        body: JSON.stringify({
          character: hwState.activeCharData.character,
          strokeIndex,
          points,
        }),
      });
      if (res.accepted) {
        hwState.canvas.setStrokeStatus(strokeIndex, 'ok');
        if (hwState.canvas.getStrokeCount() === hwState.activeCharData.strokeCount) {
          await evaluateFullHandwriting();
        } else {
          setHwFeedback('ok', `${res.message} Draw stroke ${strokeIndex + 2}.`);
        }
      } else {
        hwState.canvas.rejectLastStroke();
        setHwFeedback('bad', res.message);
      }
    } catch (err) {
      setHwFeedback('bad', err.message);
    }
  },
});

function renderHwActiveFilterBadge() {
  const slot = document.getElementById('hw-active-component-filter');
  if (!slot) return;
  clearNode(slot);
  if (hwState.component) {
    slot.appendChild(el('button', {
      type: 'button',
      className: 'component-pill active-filter-pill',
      lang: 'zh-Hans',
      onClick: () => {
        hwState.component = '';
        loadHandwritingCharacters(0);
      },
    }, [`Part: ${hwState.component} ×`]));
  } else if (hwState.radical) {
    slot.appendChild(el('button', {
      type: 'button',
      className: 'component-pill active-filter-pill',
      lang: 'zh-Hans',
      onClick: () => {
        hwState.radical = '';
        hwState.radicalsLoadedLevel = null;
        loadHandwritingCharacters(0);
      },
    }, [`Radical: ${hwState.radical} ×`]));
  }
}

async function loadHandwritingCharacters(offset = hwState.offset) {
  hwState.loadedOnce = true;
  hwState.offset = Math.max(0, offset);
  const level = document.getElementById('hw-level-filter').value;
  renderHwActiveFilterBadge();

  const params = new URLSearchParams({
    level: String(level),
    limit: String(hwState.limit),
    offset: String(hwState.offset),
  });
  if (hwState.radical) params.set('radical', hwState.radical);
  if (hwState.component) params.set('component', hwState.component);
  if (hwState.minStrokes > 0) params.set('minStrokes', String(hwState.minStrokes));
  if (hwState.maxStrokes > 0) params.set('maxStrokes', String(hwState.maxStrokes));

  const chars = await apiRequest(`/api/handwriting/characters?${params.toString()}`);
  hwState.charList = chars.map((c) => c.character);
  const grid = document.getElementById('hw-char-grid');
  clearNode(grid);

  if (chars.length === 0) {
    grid.appendChild(el('p', { className: 'muted' }, ['No characters match the active filters.']));
  }

  for (const item of chars) {
    const tile = el('button', {
      className: `char-tile ${item.passCount > 0 ? 'passed' : ''}`,
      onClick: () => selectHandwritingChar(item.character),
    }, [
      el('span', { className: 'glyph', lang: 'zh-Hans' }, [item.character]),
      el('span', { className: 'strokes-meta' }, [`${item.strokeCount}s`]),
    ]);
    grid.appendChild(tile);
  }

  const filterPanel = document.getElementById('hw-filter-panel');
  if (filterPanel && !filterPanel.classList.contains('hidden') && hwState.radicalsLoadedLevel !== level) {
    hwState.radicalsLoadedLevel = level;
    componentExplorer.loadRadicals(
      level,
      document.getElementById('hw-radical-grid'),
      hwState.radical,
      (rad) => {
        hwState.radical = rad;
        hwState.component = '';
        hwState.radicalsLoadedLevel = null;
        loadHandwritingCharacters(0);
      },
    );
  }

  const pag = document.getElementById('hw-char-pagination');
  if (pag) {
    clearNode(pag);
    const pageNum = Math.floor(hwState.offset / hwState.limit) + 1;
    if (hwState.offset > 0) {
      pag.appendChild(el('button', {
        type: 'button',
        className: 'btn secondary small',
        onClick: () => loadHandwritingCharacters(Math.max(0, hwState.offset - hwState.limit)),
      }, ['Prev']));
    }
    pag.appendChild(el('span', { className: 'pagination-meta' }, [`Page ${pageNum}`]));
    if (chars.length === hwState.limit) {
      pag.appendChild(el('button', {
        type: 'button',
        className: 'btn secondary small',
        onClick: () => loadHandwritingCharacters(hwState.offset + hwState.limit),
      }, ['Next']));
    }
  }

  if (!hwState.activeCharData && chars.length > 0) {
    selectHandwritingChar(chars[0].character);
  }
}

async function selectHandwritingChar(ch) {
  if (!ch) {
    return;
  }
  clearHwAutoAdvance();
  try {
    const data = await apiRequest(`/api/handwriting/character?char=${encodeURIComponent(ch)}`);
    hwState.activeCharData = data;
    document.getElementById('hw-active-char').textContent = data.character;
    document.getElementById('hw-active-pinyin').textContent = (data.pinyin || []).join(', ');
    document.getElementById('hw-active-meta').textContent =
      `Strokes: ${data.strokeCount} · Radical: ${data.radical || '—'} · IDS: ${data.decomposition || '—'} · HSK ${data.firstHskLevel ? formatHskLevel(data.firstHskLevel) : 'Ext'}`;
    const hwAudioSlot = document.getElementById('hw-active-audio');
    if (hwAudioSlot) {
      clearNode(hwAudioSlot);
      const audioCtrl = createAudioControls(el, data.audioClipKey, {
        label: `Play pronunciation for ${data.character}`,
      });
      if (audioCtrl) {
        hwAudioSlot.appendChild(audioCtrl);
      }
    }
    const hwComponentsSlot = document.getElementById('hw-active-components');
    if (hwComponentsSlot) {
      clearNode(hwComponentsSlot);
      hwComponentsSlot.appendChild(componentExplorer.renderComponentPills(data));
    }
    componentExplorer.renderWorkspaceConfusables(
      document.getElementById('hw-confusables-panel'),
      data.character,
    );
    document.getElementById('hw-char-input').value = data.character;

    hwState.canvas.setShowGuide(hwState.mode === 'guided');
    hwState.canvas.setCharacter(data);
    setHwFeedback('info', hwState.mode === 'guided'
      ? `Guided strict order: draw stroke 1 of ${data.strokeCount}.`
      : `Freehand recall: write '${data.character}' in strict stroke order (${data.strokeCount} strokes), then press Check.`);
  } catch (err) {
    setHwFeedback('bad', `Character '${ch}' not found in stroke dataset.`);
  }
}

function openCharacterInHandwriting(ch) {
  switchTab('handwriting');
  selectHandwritingChar(ch);
}

async function evaluateFullHandwriting() {
  if (!hwState.activeCharData) {
    return;
  }
  const strokes = hwState.canvas.getCanonicalStrokes();
  if (strokes.length === 0) {
    setHwFeedback('bad', 'Draw the character first.');
    return;
  }
  try {
    const res = await apiRequest('/api/handwriting/evaluate', {
      method: 'POST',
      body: JSON.stringify({
        character: hwState.activeCharData.character,
        mode: hwState.mode,
        strokes,
      }),
    });
    for (const fb of res.strokeResults) {
      hwState.canvas.setStrokeStatus(fb.strokeIndex, fb.matched ? 'ok' : 'bad');
    }
    let feedbackText = `${res.feedbackSummary} (Score: ${Math.round(res.overallScore * 100)}%)`;
    const delayMs = getAutoAdvanceDelayMs();
    if (res.passed && delayMs > 0 && hwState.charList.length > 0) {
      const idx = hwState.charList.indexOf(hwState.activeCharData.character);
      const nextChar = idx >= 0 && idx + 1 < hwState.charList.length ? hwState.charList[idx + 1] : null;
      if (nextChar) {
        clearHwAutoAdvance();
        feedbackText += ` Advancing to '${nextChar}' in ${(delayMs / 1000).toFixed(1)}s…`;
        hwState.autoAdvanceTimer = window.setTimeout(() => {
          hwState.autoAdvanceTimer = null;
          selectHandwritingChar(nextChar);
        }, delayMs);
      }
    }
    setHwFeedback(res.passed ? 'ok' : 'bad', feedbackText);
  } catch (err) {
    setHwFeedback('bad', err.message);
  }
}

document.getElementById('hw-level-filter').addEventListener('change', () => {
  hwState.radicalsLoadedLevel = null;
  loadHandwritingCharacters(0);
});
const hwFilterToggleBtn = document.getElementById('hw-filter-toggle-btn');
const hwFilterPanel = document.getElementById('hw-filter-panel');
if (hwFilterToggleBtn && hwFilterPanel) {
  hwFilterToggleBtn.addEventListener('click', () => {
    const isHidden = hwFilterPanel.classList.toggle('hidden');
    hwFilterToggleBtn.setAttribute('aria-expanded', isHidden ? 'false' : 'true');
    if (!isHidden) {
      const level = document.getElementById('hw-level-filter').value;
      hwState.radicalsLoadedLevel = level;
      componentExplorer.loadRadicals(
        level,
        document.getElementById('hw-radical-grid'),
        hwState.radical,
        (rad) => {
          hwState.radical = rad;
          hwState.component = '';
          hwState.radicalsLoadedLevel = null;
          loadHandwritingCharacters(0);
        },
      );
    }
  });
}
const hwStrokeRange = document.getElementById('hw-stroke-range');
if (hwStrokeRange) {
  hwStrokeRange.addEventListener('change', () => {
    const [minStr, maxStr] = hwStrokeRange.value.split('-').map(Number);
    hwState.minStrokes = minStr || 0;
    hwState.maxStrokes = maxStr || 0;
    loadHandwritingCharacters(0);
  });
}
document.getElementById('hw-load-char-btn').addEventListener('click', () => {
  const val = document.getElementById('hw-char-input').value.trim();
  if (val) {
    selectHandwritingChar([...val][0]);
  }
});

document.getElementById('hw-mode-guided').addEventListener('click', () => {
  clearHwAutoAdvance();
  hwState.mode = 'guided';
  document.getElementById('hw-mode-guided').className = 'btn primary small';
  document.getElementById('hw-mode-freehand').className = 'btn secondary small';
  hwState.canvas.setShowGuide(true);
  hwState.canvas.clear();
  if (hwState.activeCharData) {
    setHwFeedback('info', `Guided strict order: draw stroke 1 of ${hwState.activeCharData.strokeCount}.`);
  }
});

document.getElementById('hw-mode-freehand').addEventListener('click', () => {
  clearHwAutoAdvance();
  hwState.mode = 'freehand';
  document.getElementById('hw-mode-freehand').className = 'btn primary small';
  document.getElementById('hw-mode-guided').className = 'btn secondary small';
  hwState.canvas.setShowGuide(false);
  hwState.canvas.clear();
  if (hwState.activeCharData) {
    setHwFeedback('info', `Freehand recall: write '${hwState.activeCharData.character}' in strict stroke order, then tap Check.`);
  }
});

document.getElementById('hw-animate-btn').addEventListener('click', () => {
  clearHwAutoAdvance();
  hwState.canvas.playStrokeOrderAnimation();
});
document.getElementById('hw-undo-btn').addEventListener('click', () => {
  clearHwAutoAdvance();
  hwState.canvas.undo();
});
document.getElementById('hw-clear-btn').addEventListener('click', () => {
  clearHwAutoAdvance();
  hwState.canvas.clear();
  if (hwState.activeCharData) {
    setHwFeedback('info', `Cleared. Ready for '${hwState.activeCharData.character}'.`);
  }
});
document.getElementById('hw-grid-btn').addEventListener('click', (ev) => {
  const style = hwState.canvas.cycleGrid();
  const label = style === 'mizige' ? 'Grid: 米' : style === 'tianzige' ? 'Grid: 田' : 'Grid: Off';
  ev.target.textContent = label;
});
const hwAutoAdvanceBtn = document.getElementById('hw-auto-advance-btn');
if (hwAutoAdvanceBtn) {
  const syncHwAutoAdvanceBtn = () => {
    const delayMs = getAutoAdvanceDelayMs();
    hwAutoAdvanceBtn.textContent = formatAutoAdvanceLabel(delayMs);
    hwAutoAdvanceBtn.classList.toggle('is-on', delayMs > 0);
    hwAutoAdvanceBtn.setAttribute('aria-pressed', delayMs > 0 ? 'true' : 'false');
  };
  hwAutoAdvanceBtn.addEventListener('click', () => {
    cycleAutoAdvanceDelayMs();
    syncHwAutoAdvanceBtn();
  });
  window.addEventListener('hsk:auto-advance-changed', syncHwAutoAdvanceBtn);
  syncHwAutoAdvanceBtn();
}
document.getElementById('hw-submit-btn').addEventListener('click', evaluateFullHandwriting);

// =========================================================================
// FLASHCARDS (SM-2)
// =========================================================================

const srsState = {
  loadedOnce: false,
  queue: [],
  index: 0,
  revealed: false,
  cardStartedAt: Date.now(),
  writer: null,
  suggestedRating: null,
};

async function loadFlashcardSession() {
  audioPlayer.stop();
  disposeSpeechWidgets('main');
  if (srsState.writer) {
    srsState.writer.dispose();
    srsState.writer = null;
  }
  srsState.loadedOnce = true;
  const level = document.getElementById('srs-level').value;
  const cardType = document.getElementById('srs-type').value;
  const session = await apiRequest(
    `/api/flashcards/session?level=${level}&cardType=${cardType}&dueLimit=30&newLimit=15`,
  );

  const counts = document.getElementById('srs-counts');
  clearNode(counts);
  counts.appendChild(el('span', { className: 'pill' }, [`Due: ${session.dueNowCount}`]));
  counts.appendChild(el('span', { className: 'pill' }, [`New: ${session.newAvailableCount}`]));
  counts.appendChild(el('span', { className: 'pill' }, [`Enrolled: ${session.totalEnrolledCount}`]));

  srsState.queue = session.cards || [];
  srsState.index = 0;
  srsState.revealed = false;
  renderCurrentFlashcard();
}

async function renderCurrentFlashcard() {
  audioPlayer.stop();
  disposeSpeechWidgets('main');
  if (srsState.writer) {
    srsState.writer.dispose();
    srsState.writer = null;
  }
  const stage = document.getElementById('srs-stage');
  clearNode(stage);

  if (srsState.index >= srsState.queue.length) {
    stage.appendChild(el('div', { className: 'card flashcard' }, [
      el('h2', {}, ['Session Complete!']),
      el('p', { className: 'muted' }, ['All queued cards for this session are finished.']),
      el('button', { className: 'btn primary', onClick: loadFlashcardSession }, ['Load More Cards']),
    ]));
    return;
  }

  const card = srsState.queue[srsState.index];
  srsState.cardStartedAt = Date.now();
  srsState.suggestedRating = null;

  const primaryReading = card.readings[0] || { pinyinTone: '', fullDefinition: '' };
  const wrapper = el('div', { className: 'card flashcard' }, [
    el('div', { className: 'entry-top' }, [
      hskBadge(card.hskLevel),
      el('span', { className: 'pill' }, [`${card.cardType} · ${srsState.index + 1}/${srsState.queue.length}`]),
    ]),
  ]);

  const updateSuggestedHighlight = () => {
    const buttons = wrapper.querySelectorAll('.rating-row button[data-rating]');
    for (const b of buttons) {
      b.classList.toggle('suggested-rating', Number(b.dataset.rating) === srsState.suggestedRating);
    }
  };

  if (card.cardType === 'recognition') {
    wrapper.appendChild(el('div', { className: 'flashcard-front', lang: 'zh-Hans' }, [card.simplified]));
    const frontAudio = createAudioControls(el, primaryReading.audioClipKey, {
      label: `Play ${card.simplified}`,
    });
    if (frontAudio) {
      wrapper.appendChild(el('div', { className: 'audio-prompt-box' }, [frontAudio]));
    }
  } else if (card.cardType === 'listening') {
    wrapper.appendChild(el('div', { className: 'flashcard-prompt' }, ['Listen and recall the word & meaning']));
    const listenAudio = createAudioControls(el, primaryReading.audioClipKey, {
      label: 'Play flashcard audio',
    });
    wrapper.appendChild(el('div', { className: 'audio-prompt-box' }, [
      listenAudio || el('span', { className: 'muted' }, ['Audio unavailable for this entry']),
    ]));
  } else if (card.cardType === 'dictation') {
    const charCount = (card.characters && card.characters.length) || 1;
    wrapper.appendChild(el('div', { className: 'flashcard-prompt' }, [primaryReading.fullDefinition]));
    const dictAudio = createAudioControls(el, primaryReading.audioClipKey, {
      label: 'Play dictation audio',
    });
    wrapper.appendChild(el('div', { className: 'audio-prompt-box' }, [
      dictAudio || el('span', { className: 'muted' }, ['Audio unavailable for this entry — write from definition']),
    ]));
    wrapper.appendChild(el('div', { className: 'muted' }, [
      `听写 Dictation · Write all ${charCount} character${charCount === 1 ? '' : 's'} freehand in strict stroke order`,
    ]));
  } else if (card.cardType === 'speaking') {
    wrapper.appendChild(el('div', { className: 'flashcard-front', lang: 'zh-Hans' }, [card.simplified]));
    wrapper.appendChild(el('div', { className: 'pinyin-lg' }, [primaryReading.pinyinTone]));
    wrapper.appendChild(el('div', { className: 'muted' }, [primaryReading.fullDefinition]));
    const refAudio = createAudioControls(el, primaryReading.audioClipKey, {
      label: `Play ${card.simplified}`,
    });
    if (refAudio) {
      wrapper.appendChild(el('div', { className: 'audio-prompt-box' }, [refAudio]));
    }
    const suggestionBanner = el('div', { className: 'feedback-banner speech-suggestion-banner hidden' });
    const widget = createSpeechPracticeWidget(el, {
      targetType: 'entry',
      entryId: card.entryId,
      expectedText: card.simplified,
      expectedPinyin: primaryReading.pinyinTone || primaryReading.pinyinNumbered,
      onEvaluated: (res) => {
        const pct = Math.round((res.overallScore || 0) * 100);
        let recRating = 1;
        let recLabel = 'Again';
        if (res.passed && res.overallScore >= 0.90) {
          recRating = 4;
          recLabel = 'Easy';
        } else if (res.passed) {
          recRating = 3;
          recLabel = 'Good';
        } else if (res.overallScore >= 0.55) {
          recRating = 2;
          recLabel = 'Hard';
        }
        srsState.suggestedRating = recRating;
        suggestionBanner.className = `feedback-banner speech-suggestion-banner ${res.passed ? 'ok' : 'bad'}`;
        suggestionBanner.textContent = `Score ${pct}% — suggested SM-2 rating: ${recLabel}`;
        updateSuggestedHighlight();
      },
    });
    registerSpeechWidget('main', widget);
    wrapper.appendChild(widget.element);
    wrapper.appendChild(suggestionBanner);
  } else {
    wrapper.appendChild(el('div', { className: 'flashcard-prompt' }, [primaryReading.fullDefinition]));
    wrapper.appendChild(el('div', { className: 'pinyin-lg' }, [primaryReading.pinyinTone]));
  }

  const revealRow = el('div', { className: 'flashcard-reveal-row' });
  const backHost = el('div', { className: 'flashcard-back-host' });

  const renderBackContent = () => {
    clearNode(backHost);
    backHost.appendChild(el('hr', { className: 'flashcard-divider' }));
    if (card.cardType !== 'recognition' && card.cardType !== 'speaking') {
      backHost.appendChild(el('div', { className: 'flashcard-front', lang: 'zh-Hans' }, [card.simplified]));
    }
    for (const r of card.readings) {
      backHost.appendChild(el('p', { className: 'reading-audio-row' }, [
        el('span', { className: 'pinyin-text' }, [r.pinyinTone]),
        ` — ${r.fullDefinition}`,
        createAudioControls(el, r.audioClipKey, {
          label: `Play ${card.simplified} (${r.pinyinTone})`,
        }),
      ]));
    }
    if (card.phrases?.length) {
      const p = card.phrases[0];
      backHost.appendChild(el('div', { className: 'stat-box flashcard-phrase-box' }, [
        el('div', { className: 'entry-top' }, [
          el('div', { className: 'token-row' }, (p.tokens || []).map((t) => el('button', {
            className: 'word-token',
            lang: 'zh-Hans',
            onClick: () => showWordLookupModal(t),
          }, [t]))),
          createAudioControls(el, p.audioClipKey, {
            label: `Play phrase ${p.chineseText}`,
          }),
        ]),
        el('div', { className: 'pinyin-text' }, [p.pinyinTone]),
        el('div', { className: 'muted' }, [p.englishTranslation]),
      ]));
    }

    backHost.appendChild(el('div', { className: 'rating-row' }, [
      el('button', {
        className: `btn again${srsState.suggestedRating === 1 ? ' suggested-rating' : ''}`,
        'data-rating': '1',
        onClick: () => submitCardReview(card.cardId, 1),
      }, ['Again']),
      el('button', {
        className: `btn hard${srsState.suggestedRating === 2 ? ' suggested-rating' : ''}`,
        'data-rating': '2',
        onClick: () => submitCardReview(card.cardId, 2),
      }, ['Hard']),
      el('button', {
        className: `btn good${srsState.suggestedRating === 3 ? ' suggested-rating' : ''}`,
        'data-rating': '3',
        onClick: () => submitCardReview(card.cardId, 3),
      }, ['Good']),
      el('button', {
        className: `btn primary${srsState.suggestedRating === 4 ? ' suggested-rating' : ''}`,
        'data-rating': '4',
        onClick: () => submitCardReview(card.cardId, 4),
      }, ['Easy']),
    ]));
  };

  const revealCard = () => {
    if (srsState.revealed) return;
    srsState.revealed = true;
    revealRow.classList.add('hidden');
    if (srsState.writer?.revealAll) {
      srsState.writer.revealAll();
    }
    renderBackContent();
  };

  // Multi-character sequential freehand writer for handwriting, recall, and dictation cards
  if (card.cardType === 'handwriting' || card.cardType === 'recall' || card.cardType === 'dictation') {
    const chars = card.characters || [];
    if (chars.length > 0) {
      const writingSuggestionBanner = el('div', { className: 'feedback-banner writing-suggestion-banner hidden' });
      const writer = createMultiCharWriter(el, {
        mode: 'verify',
        characters: chars,
        maskCharacters: true,
        compact: true,
        onProgressChange: (summary) => {
          if (summary.allPassed) {
            const firstTryClean = summary.attempts === summary.totalCount && summary.averageScore >= 0.85;
            srsState.suggestedRating = firstTryClean ? 4 : 3;
            const recLabel = firstTryClean ? 'Easy' : 'Good';
            const avgPct = Math.round(summary.averageScore * 100);
            writingSuggestionBanner.className = 'feedback-banner writing-suggestion-banner ok';
            writingSuggestionBanner.textContent =
              `All ${summary.totalCount}/${summary.totalCount} chars passed (Avg ${avgPct}%) — suggested rating: ${recLabel}`;
          } else if (summary.anyFailed) {
            srsState.suggestedRating = 2;
            writingSuggestionBanner.className = 'feedback-banner writing-suggestion-banner info';
            writingSuggestionBanner.textContent =
              `${summary.passedCount}/${summary.totalCount} chars passed so far — suggested rating: Hard`;
          }
          updateSuggestedHighlight();
        },
        onAllPassedAutoAdvance: () => {
          revealCard();
        },
      });
      srsState.writer = writer;
      wrapper.appendChild(writer.element);
      wrapper.appendChild(writingSuggestionBanner);
    }
  }

  const showBack = srsState.revealed || card.cardType === 'speaking';
  if (!showBack) {
    revealRow.appendChild(el('button', {
      type: 'button',
      className: 'btn primary',
      onClick: revealCard,
    }, ['Show Answer']));
    wrapper.appendChild(revealRow);
  } else {
    if (srsState.writer?.revealAll) {
      srsState.writer.revealAll();
    }
    renderBackContent();
  }
  wrapper.appendChild(backHost);

  stage.appendChild(wrapper);
}

async function submitCardReview(cardId, rating) {
  if (srsState.writer) {
    srsState.writer.dispose();
    srsState.writer = null;
  }
  const responseTimeMs = Math.min(600000, Math.max(0, Date.now() - srsState.cardStartedAt));
  await apiRequest('/api/flashcards/review', {
    method: 'POST',
    body: JSON.stringify({ cardId, rating, responseTimeMs }),
  });
  srsState.index += 1;
  srsState.revealed = false;
  renderCurrentFlashcard();
}

document.getElementById('srs-refresh-btn').addEventListener('click', loadFlashcardSession);
document.getElementById('srs-enroll-btn').addEventListener('click', async () => {
  const levelVal = Number(document.getElementById('srs-level').value) || 1;
  const typeVal = document.getElementById('srs-type').value;
  const cardType = typeVal === 'all' ? 'recognition' : typeVal;
  const res = await apiRequest('/api/flashcards/enroll', {
    method: 'POST',
    body: JSON.stringify({ level: levelVal, cardType }),
  });
  await loadFlashcardSession();
  openModal('Deck Enrolled', el('p', {}, [
    `Added ${res.enrolledCount} new ${cardType} cards for HSK Level ${formatHskLevel(levelVal)} (Total in deck: ${res.totalCardsForScope}).`,
  ]));
});

// =========================================================================
// DICTIONARY
// =========================================================================

const dictState = { loadedOnce: false, offset: 0, limit: 24 };

async function searchDictionary(offset = 0) {
  dictState.loadedOnce = true;
  dictState.offset = offset;
  const q = document.getElementById('dict-query').value.trim();
  const level = document.getElementById('dict-level').value;
  const type = document.getElementById('dict-type').value;
  const includeCedict = document.getElementById('dict-cedict').checked;

  const data = await apiRequest(
    `/api/dictionary/search?q=${encodeURIComponent(q)}&level=${level}&type=${type}&includeCedict=${includeCedict}&limit=${dictState.limit}&offset=${offset}`,
  );

  const summary = document.getElementById('dict-summary');
  summary.textContent = `Showing ${data.hskResults.length} of ${data.totalHsk} HSK 1–9 entries`
    + (data.cedictResults.length ? ` + ${data.cedictResults.length} CC-CEDICT matches` : '');

  const grid = document.getElementById('dict-results');
  clearNode(grid);

  for (const entry of data.hskResults) {
    const primary = entry.readings[0] || { pinyinTone: '', fullDefinition: '' };
    const card = el('div', {
      className: 'card entry-card',
      onClick: () => openEntryDetailModal(entry.id),
    }, [
      el('div', { className: 'entry-top' }, [
        el('span', { className: 'hanzi-word', lang: 'zh-Hans' }, [entry.simplified]),
        el('div', { className: 'phrase-meta-actions' }, [
          createAudioControls(el, primary.audioClipKey, {
            showSlow: false,
            compact: true,
            label: `Play ${entry.simplified}`,
          }),
          hskBadge(entry.hskLevel),
        ]),
      ]),
      el('div', { className: 'pinyin-text' }, [primary.pinyinTone]),
      el('div', { className: 'muted' }, [primary.fullDefinition]),
    ]);
    grid.appendChild(card);
  }

  for (const ce of data.cedictResults) {
    const card = el('div', {
      className: 'card entry-card',
      onClick: () => showWordLookupModal(ce.simplified),
    }, [
      el('div', { className: 'entry-top' }, [
        el('span', { className: 'hanzi-word', lang: 'zh-Hans' }, [ce.simplified]),
        hskBadge(null),
      ]),
      el('div', { className: 'pinyin-text' }, [ce.pinyinTone]),
      el('div', { className: 'muted' }, [ce.definitions]),
    ]);
    grid.appendChild(card);
  }

  const pag = document.getElementById('dict-pagination');
  clearNode(pag);
  if (offset > 0) {
    pag.appendChild(el('button', {
      className: 'btn secondary',
      onClick: () => searchDictionary(Math.max(0, offset - dictState.limit)),
    }, ['Previous']));
  }
  if (offset + dictState.limit < data.totalHsk) {
    pag.appendChild(el('button', {
      className: 'btn secondary',
      onClick: () => searchDictionary(offset + dictState.limit),
    }, ['Next']));
  }
}

document.getElementById('dict-search-btn').addEventListener('click', () => searchDictionary(0));
document.getElementById('dict-query').addEventListener('keydown', (e) => {
  if (e.key === 'Enter') searchDictionary(0);
});
document.getElementById('dict-level').addEventListener('change', () => searchDictionary(0));
document.getElementById('dict-type').addEventListener('change', () => searchDictionary(0));

// =========================================================================
// PHRASES
// =========================================================================

const phraseState = { loadedOnce: false, offset: 0, limit: 15 };

async function searchPhrases(offset = 0) {
  disposeSpeechWidgets('main');
  phraseState.loadedOnce = true;
  phraseState.offset = offset;
  const q = document.getElementById('phrase-query').value.trim();
  const level = document.getElementById('phrase-level').value;

  const data = await apiRequest(
    `/api/phrases?level=${level}&q=${encodeURIComponent(q)}&limit=${phraseState.limit}&offset=${offset}`,
  );
  const list = document.getElementById('phrase-list');
  clearNode(list);

  for (const p of data.phrases) {
    list.appendChild(renderPhraseElement(p));
  }

  const pag = document.getElementById('phrase-pagination');
  clearNode(pag);
  if (offset > 0) {
    pag.appendChild(el('button', {
      className: 'btn secondary',
      onClick: () => searchPhrases(Math.max(0, offset - phraseState.limit)),
    }, ['Previous']));
  }
  if (offset + phraseState.limit < data.total) {
    pag.appendChild(el('button', {
      className: 'btn secondary',
      onClick: () => searchPhrases(offset + phraseState.limit),
    }, ['Next']));
  }
}

document.getElementById('phrase-search-btn').addEventListener('click', () => searchPhrases(0));
document.getElementById('phrase-query').addEventListener('keydown', (e) => {
  if (e.key === 'Enter') searchPhrases(0);
});
document.getElementById('phrase-level').addEventListener('change', () => searchPhrases(0));

// =========================================================================
// PRACTICE QUIZZES
// =========================================================================

const quizState = {
  session: null,
  currentIndex: 0,
  answers: [],
  activeWriter: null,
  subView: 'standard',
  bannerText: '',
};

function setPracticeSubView(subView) {
  quizState.subView = subView === 'tone_pairs' ? 'tone_pairs' : 'standard';
  const stdBtn = document.getElementById('practice-view-standard-btn');
  const tpBtn = document.getElementById('practice-view-tonepair-btn');
  const stdToolbar = document.getElementById('practice-standard-toolbar');
  const tpPanel = document.getElementById('tone-pair-trainer-panel');
  if (!stdBtn || !tpBtn || !stdToolbar || !tpPanel) return;

  const isTp = quizState.subView === 'tone_pairs';
  stdBtn.className = isTp ? 'btn secondary small' : 'btn primary small';
  tpBtn.className = isTp ? 'btn primary small' : 'btn secondary small';
  stdToolbar.classList.toggle('hidden', isTp);
  tpPanel.classList.toggle('hidden', !isTp);

  if (isTp) {
    tonePairController.loadAndRenderMatrix(tpPanel, { compact: false }).catch(() => {});
  }
}

function startCustomQuizSession(session, bannerText = '') {
  if (quizState.activeWriter) {
    quizState.activeWriter.dispose();
    quizState.activeWriter = null;
  }
  quizState.session = session;
  quizState.currentIndex = 0;
  quizState.answers = [];
  quizState.bannerText = bannerText;
  renderQuizQuestion();
  const stage = document.getElementById('quiz-stage');
  stage?.scrollIntoView({ behavior: 'smooth', block: 'start' });
}

async function startQuiz() {
  if (quizState.activeWriter) {
    quizState.activeWriter.dispose();
    quizState.activeWriter = null;
  }
  const level = Number(document.getElementById('quiz-level').value);
  const mode = document.getElementById('quiz-mode').value;
  const count = Number(document.getElementById('quiz-count').value);
  const focusWeak = document.getElementById('quiz-weak').checked;

  const session = await apiRequest('/api/practice/start', {
    method: 'POST',
    body: JSON.stringify({ level, mode, count, focusWeak }),
  });

  quizState.session = session;
  quizState.currentIndex = 0;
  quizState.answers = [];
  quizState.bannerText = '';
  renderQuizQuestion();
}

function renderQuizQuestion() {
  audioPlayer.stop();
  disposeSpeechWidgets('main');
  if (quizState.activeWriter) {
    quizState.activeWriter.dispose();
    quizState.activeWriter = null;
  }
  const stage = document.getElementById('quiz-stage');
  clearNode(stage);

  const questions = quizState.session?.questions || [];
  if (questions.length === 0) {
    stage.appendChild(el('p', { className: 'muted' }, ['No matching questions found for this filter.']));
    return;
  }

  if (quizState.currentIndex >= questions.length) {
    submitQuizAnswers();
    return;
  }

  const q = questions[quizState.currentIndex];
  if (quizState.bannerText) {
    stage.appendChild(el('div', { className: 'feedback-banner info' }, [quizState.bannerText]));
  }
  stage.appendChild(el('div', { className: 'entry-top' }, [
    el('span', { className: 'pill' }, [`Question ${quizState.currentIndex + 1} / ${questions.length}`]),
    el('span', { className: 'pill' }, [q.questionType.replaceAll('_', ' ')]),
  ]));
  const promptAttrs = { className: 'lesson-quiz-prompt' };
  if (q.questionType !== 'dictation'
    && q.questionType !== 'listening'
    && q.questionType !== 'meaning_to_hanzi'
    && q.questionType !== 'confusable_choice'
    && q.questionType !== 'confusable_handwriting') {
    promptAttrs.lang = 'zh-Hans';
  }
  stage.appendChild(el('h2', promptAttrs, [q.promptText]));
  if (q.audioClipKey) {
    const qAudio = createAudioControls(el, q.audioClipKey, {
      label: 'Play question audio',
    });
    if (qAudio) {
      stage.appendChild(el('div', { className: 'audio-prompt-box' }, [qAudio]));
    }
  }
  if (q.hintText && q.questionType !== 'tone') {
    stage.appendChild(el('div', { className: 'muted' }, [q.hintText]));
  } else if (q.questionType === 'tone') {
    stage.appendChild(el('div', { className: 'muted' }, [`Meaning: ${q.hintText}`]));
  }

  if (q.questionType === 'handwriting'
    || q.questionType === 'dictation'
    || q.questionType === 'confusable_handwriting') {
    const isMasked = q.questionType === 'dictation' || q.questionType === 'confusable_handwriting';
    const targetChars = isMasked
      ? []
      : (q.targetCharacters?.length ? q.targetCharacters : (q.targetCharacter ? [q.targetCharacter] : []));
    const charCount = Math.max(1, q.targetCharacterCount || targetChars.length || 1);

    const writer = createMultiCharWriter(el, {
      mode: 'capture',
      characters: targetChars,
      characterCount: charCount,
      maskCharacters: isMasked,
      compact: false,
      onSubmit: (characterStrokes) => {
        quizState.answers.push({
          entryId: q.entryId,
          questionType: q.questionType,
          promptText: q.promptText,
          submittedAnswer: q.questionType,
          strokes: characterStrokes.length === 1 ? characterStrokes[0] : null,
          targetCharacter: q.targetCharacter || null,
          speechAttemptId: null,
          characterStrokes,
        });
        quizState.currentIndex += 1;
        renderQuizQuestion();
      },
    });
    quizState.activeWriter = writer;
    stage.appendChild(writer.element);
  } else if (q.questionType === 'speaking') {
    let latestAttemptId = null;
    const hintParts = (q.hintText || '').split(' — ');
    const expectedPinyin = hintParts[0] || '';
    const submitSpeechBtn = el('button', {
      type: 'button',
      className: 'btn primary',
      disabled: true,
      onClick: () => {
        quizState.answers.push({
          entryId: q.entryId,
          questionType: q.questionType,
          promptText: q.promptText,
          submittedAnswer: 'speaking',
          strokes: null,
          targetCharacter: null,
          speechAttemptId: latestAttemptId,
          characterStrokes: null,
        });
        quizState.currentIndex += 1;
        renderQuizQuestion();
      },
    }, ['Submit Pronunciation']);

    const widget = createSpeechPracticeWidget(el, {
      targetType: 'quiz',
      entryId: q.entryId,
      expectedText: q.promptText,
      expectedPinyin,
      allowSaveReference: false,
      onEvaluated: (res) => {
        if (res && res.attemptId) {
          latestAttemptId = res.attemptId;
          submitSpeechBtn.disabled = false;
        }
      },
    });
    registerSpeechWidget('main', widget);

    stage.appendChild(el('div', { className: 'speech-quiz-box' }, [
      widget.element,
      el('div', { className: 'hw-actions' }, [
        el('button', {
          type: 'button',
          className: 'btn secondary',
          onClick: () => {
            quizState.answers.push({
              entryId: q.entryId,
              questionType: q.questionType,
              promptText: q.promptText,
              submittedAnswer: 'skipped',
              strokes: null,
              targetCharacter: null,
              speechAttemptId: null,
              characterStrokes: null,
            });
            quizState.currentIndex += 1;
            renderQuizQuestion();
          },
        }, ['Skip / Cannot Speak']),
        submitSpeechBtn,
      ]),
    ]));
  } else {
    const optGrid = el('div', { className: 'quiz-options' }, q.options.map((opt) => el('button', {
      className: 'btn quiz-opt',
      lang: 'zh-Hans',
      onClick: () => {
        quizState.answers.push({
          entryId: q.entryId,
          questionType: q.questionType,
          promptText: q.promptText,
          submittedAnswer: opt,
          strokes: null,
          targetCharacter: null,
          speechAttemptId: null,
          characterStrokes: null,
        });
        quizState.currentIndex += 1;
        renderQuizQuestion();
      },
    }, [opt])));
    stage.appendChild(optGrid);
  }
}

async function submitQuizAnswers() {
  audioPlayer.stop();
  disposeSpeechWidgets('main');
  if (quizState.activeWriter) {
    quizState.activeWriter.dispose();
    quizState.activeWriter = null;
  }
  const stage = document.getElementById('quiz-stage');
  clearNode(stage);
  stage.appendChild(el('p', { className: 'muted' }, ['Grading quiz...']));

  const res = await apiRequest('/api/practice/submit', {
    method: 'POST',
    body: JSON.stringify({
      sessionId: quizState.session.sessionId,
      answers: quizState.answers,
    }),
  });

  clearNode(stage);
  stage.appendChild(el('h2', {}, [
    `Score: ${res.correctCount} / ${res.totalQuestions} (${Math.round(res.score * 100)}%)`,
  ]));
  const list = el('div', { className: 'progress-stack lesson-quiz-results' });
  for (const r of res.results) {
    const charChips = r.characterResults?.length
      ? el('div', { className: 'char-result-chip-row' }, r.characterResults.map((cr) => el('span', {
        className: `char-result-chip ${cr.passed ? 'ok' : 'bad'}`,
        lang: 'zh-Hans',
      }, [
        `${cr.character} ${cr.passed ? `✓ ${Math.round((cr.score || 0) * 100)}%` : '✗'}`,
      ])))
      : null;
    list.appendChild(el('div', { className: `feedback-banner ${r.correct ? 'ok' : 'bad'}` }, [
      el('div', {}, [`${r.correct ? '✓' : '✗'} ${r.explanation} (Your answer: ${r.submittedAnswer})`]),
      charChips,
    ]));
  }
  stage.appendChild(list);
  if (quizState.subView === 'tone_pairs') {
    tonePairController.loadAndRenderMatrix(
      document.getElementById('tone-pair-trainer-panel'),
      { compact: false },
    ).catch(() => {});
  }
}

document.getElementById('quiz-start-btn').addEventListener('click', startQuiz);
document.getElementById('practice-view-standard-btn')?.addEventListener('click', () => setPracticeSubView('standard'));
document.getElementById('practice-view-tonepair-btn')?.addEventListener('click', () => setPracticeSubView('tone_pairs'));

// =========================================================================
// PROGRESS & JSON BACKUP
// =========================================================================

async function loadProgress() {
  const [summary, audioStatus] = await Promise.all([
    apiRequest('/api/progress/summary'),
    apiRequest('/api/audio/status').catch(() => null),
  ]);
  if (audioStatus) {
    audioPlayer.updateCapabilities(audioStatus);
  }
  const root = document.getElementById('progress-dashboard');
  clearNode(root);

  root.appendChild(el('div', { className: 'card' }, [
    el('h2', { style: 'margin-top: 0;' }, ['Study Activity']),
    el('div', { className: 'stats-grid' }, [
      statBox('Streak', `${summary.currentStreakDays} day(s)`),
      statBox('Reviews Today', summary.reviewsToday),
      statBox('Due Now', summary.dueNowCount),
      statBox('Retention', `${Math.round(summary.retentionRate * 100)}%`),
      statBox('Handwriting Pass', `${Math.round(summary.handwritingPassRate * 100)}%`),
      statBox('Strict Order Match', `${Math.round(summary.handwritingOrderMatchRate * 100)}%`),
      statBox('Quizzes Done', summary.completedQuizzes),
      statBox('Quiz Avg', `${Math.round(summary.averageQuizScore * 100)}%`),
      statBox('Lessons Done', `${summary.completedLessons} / ${summary.totalLessons}`),
      statBox('Speech Attempts', summary.speechAttempts ?? 0),
      statBox('Speech Pass', `${Math.round((summary.speechPassRate || 0) * 100)}%`),
      statBox('Speech Tone Avg', `${Math.round((summary.averageToneScore || 0) * 100)}%`),
    ]),
  ]));

  const lessonsCard = el('div', { className: 'card' }, [
    el('div', { className: 'entry-top' }, [
      el('h2', { className: 'lesson-section-heading' }, ['Lesson Curriculum Progress']),
      el('button', {
        className: 'btn secondary small',
        onClick: () => switchTab('lessons'),
      }, ['Open Lessons']),
    ]),
  ]);
  for (const lvl of (summary.lessonProgressByLevel || [])) {
    const bar = el('progress', {
      className: 'curriculum-progress',
      value: String(lvl.completedLessons),
      max: String(Math.max(1, lvl.totalLessons)),
    });
    lessonsCard.appendChild(el('div', { className: 'progress-level-block' }, [
      el('div', { className: 'entry-top' }, [
        el('strong', {}, [`HSK Level ${formatHskLevel(lvl.hskLevel)}`]),
        el('span', { className: 'muted' }, [
          `${lvl.completedLessons} completed · ${lvl.inProgressLessons} in progress (of ${lvl.totalLessons} lessons)`,
        ]),
      ]),
      bar,
    ]));
  }
  root.appendChild(lessonsCard);

  const masteryCard = el('div', { className: 'card' }, [
    el('h2', { style: 'margin-top: 0;' }, ['HSK 3.0 Level Mastery']),
  ]);
  for (const lvl of summary.levelMastery) {
    const pctMastered = lvl.totalEntries ? (lvl.masteredEntries / lvl.totalEntries) * 100 : 0;
    const pctLearning = lvl.totalEntries ? (lvl.learningEntries / lvl.totalEntries) * 100 : 0;
    const track = el('div', { className: 'bar-track' }, [
      el('div', { className: 'bar-mastered', style: `width: ${pctMastered}%` }),
      el('div', { className: 'bar-learning', style: `width: ${pctLearning}%` }),
    ]);
    masteryCard.appendChild(el('div', { style: 'margin-bottom: 12px;' }, [
      el('div', { className: 'entry-top' }, [
        el('strong', {}, [`HSK Level ${formatHskLevel(lvl.hskLevel)}`]),
        el('span', { className: 'muted' }, [
          `${lvl.masteredEntries} mastered · ${lvl.learningEntries} learning · ${lvl.unseenEntries} unseen (of ${lvl.totalEntries})`,
        ]),
      ]),
      track,
    ]));
  }
  root.appendChild(masteryCard);

  if (audioStatus) {
    root.appendChild(renderAudioCoverageCard(audioStatus));
  }

  const tonePairHost = el('div');
  root.appendChild(tonePairHost);
  tonePairController.loadAndRenderMatrix(tonePairHost, { compact: true }).catch(() => {});

  if (summary.weakItems?.length) {
    const weakCard = el('div', { className: 'card' }, [
      el('div', { className: 'entry-top' }, [
        el('h2', { style: 'margin: 0;' }, ['Weak Items Needing Review']),
        el('button', {
          className: 'btn primary small',
          onClick: () => {
            document.getElementById('quiz-weak').checked = true;
            switchTab('practice');
            startQuiz();
          },
        }, ['Drill Weak Items']),
      ]),
      el('div', { className: 'results-grid', style: 'margin-top: 12px;' }, summary.weakItems.map((w) => el('div', {
        className: 'card entry-card',
        onClick: () => openEntryDetailModal(w.entryId),
      }, [
        el('div', { className: 'entry-top' }, [
          el('span', { className: 'hanzi-word', lang: 'zh-Hans' }, [w.simplified]),
          hskBadge(w.hskLevel),
        ]),
        el('div', { className: 'pinyin-text' }, [w.pinyinTone]),
        el('div', { className: 'muted' }, [w.definition]),
        el('div', { className: 'muted' }, [
          `Lapses: ${w.lapses} · Quiz misses: ${w.quizMisses} · Stroke fails: ${w.handwritingFails} · Speech fails: ${w.speechFails ?? 0}`,
        ]),
      ]))),
    ]);
    root.appendChild(weakCard);
  }

  const fileInput = el('input', { type: 'file', accept: 'application/json', style: 'display: none;' });
  fileInput.addEventListener('change', async () => {
    const file = fileInput.files?.[0];
    if (!file) return;
    try {
      const parsed = JSON.parse(await file.text());
      const res = await apiRequest('/api/progress/import', {
        method: 'POST',
        body: JSON.stringify(parsed),
      });
      await loadProgress();
      openModal('Backup Restored', el('p', {}, [
        `Restored ${res.importedCards} SRS card(s), ${res.importedHandwritingAttempts} handwriting attempt(s), ${res.importedLessons} lesson progress record(s), ${res.importedSpeechAttempts ?? 0} speech attempt(s), and ${res.importedToneReferences ?? 0} tone reference(s).`,
      ]));
    } catch (err) {
      openModal('Import Failed', el('p', { className: 'muted' }, [err.message]));
    }
  });

  root.appendChild(el('div', { className: 'card' }, [
    el('h2', { style: 'margin-top: 0;' }, ['Backup & Restore']),
    el('div', { className: 'toolbar-actions' }, [
      el('button', {
        className: 'btn secondary',
        onClick: async () => {
          const payload = await apiRequest('/api/progress/export');
          const blob = new Blob([JSON.stringify(payload, null, 2)], { type: 'application/json' });
          const url = URL.createObjectURL(blob);
          const a = document.createElement('a');
          a.href = url;
          a.download = `hsk3-progress-${new Date().toISOString().slice(0, 10)}.json`;
          a.click();
          URL.revokeObjectURL(url);
        },
      }, ['Export JSON Backup']),
      el('button', {
        className: 'btn secondary',
        onClick: () => fileInput.click(),
      }, ['Import JSON Backup']),
      el('button', {
        type: 'button',
        className: 'btn secondary',
        onClick: () => toneCalibration.openCalibrationModal(),
      }, ['Tone Reference Calibration']),
      fileInput,
    ]),
  ]));
}

function statBox(label, value) {
  return el('div', { className: 'stat-box' }, [
    el('div', { className: 'muted' }, [label]),
    el('div', { className: 'stat-value' }, [String(value)]),
  ]);
}

function renderAudioCoverageCard(audioStatus) {
  const sampleRateLabel = audioStatus.sampleRateHz
    ? `${(audioStatus.sampleRateHz / 1000).toFixed(audioStatus.sampleRateHz % 1000 === 0 ? 0 : 1)} kHz`
    : '—';
  let statusPillText = 'Inactive';
  if (audioStatus.enabled) {
    if (audioStatus.slowClips > 0 && audioStatus.sampleRateHz) {
      statusPillText = `${sampleRateLabel} · Native 0.75×`;
    } else if (audioStatus.slowClips > 0) {
      statusPillText = 'Native 0.75×';
    } else {
      statusPillText = 'Enabled';
    }
  }

  const card = el('div', { className: 'card' }, [
    el('div', { className: 'entry-top' }, [
      el('h2', { className: 'lesson-section-heading' }, ['Offline Audio Coverage']),
      el('span', { className: 'audio-status-pill' }, [statusPillText]),
    ]),
    el('div', { className: 'stats-grid audio-coverage-stats' }, [
      statBox('Total Clips', (audioStatus.totalClips ?? 0).toLocaleString()),
      statBox(
        'Readings / Phrases / Grammar',
        `${(audioStatus.readingClips ?? 0).toLocaleString()} / ${(audioStatus.phraseClips ?? 0).toLocaleString()} / ${(audioStatus.grammarClips ?? 0).toLocaleString()}`,
      ),
      statBox(
        'Native 0.75× Slow',
        (audioStatus.slowClips ?? 0) > 0
          ? `${audioStatus.slowClips.toLocaleString()} / ${(audioStatus.totalClips ?? 0).toLocaleString()}`
          : 'Browser 0.75× fallback',
      ),
      statBox('Sample Rate', sampleRateLabel),
    ]),
  ]);

  let hasUncovered = false;
  for (const lvl of (audioStatus.coverageByLevel || [])) {
    const totalItems = (lvl.totalReadings ?? 0) + (lvl.totalPhrases ?? 0);
    const coveredItems = (lvl.coveredReadings ?? 0) + (lvl.coveredPhrases ?? 0);
    const slowItems = (lvl.slowReadings ?? 0) + (lvl.slowPhrases ?? 0);
    if (coveredItems < totalItems) {
      hasUncovered = true;
    }
    const pct = totalItems ? Math.round((coveredItems / totalItems) * 100) : 0;
    const detailParts = [
      `${pct}%`,
      `${(lvl.coveredReadings ?? 0).toLocaleString()}/${(lvl.totalReadings ?? 0).toLocaleString()} readings`,
      `${(lvl.coveredPhrases ?? 0).toLocaleString()}/${(lvl.totalPhrases ?? 0).toLocaleString()} phrases`,
    ];
    if (slowItems > 0) {
      detailParts.push(`${slowItems.toLocaleString()} slow`);
    }
    const bar = el('progress', {
      className: 'curriculum-progress audio-coverage-progress',
      value: String(coveredItems),
      max: String(Math.max(1, totalItems)),
    });
    card.appendChild(el('div', { className: 'progress-level-block' }, [
      el('div', { className: 'entry-top' }, [
        el('strong', {}, [`HSK Level ${formatHskLevel(lvl.hskLevel)}`]),
        el('span', { className: 'muted' }, [detailParts.join(' · ')]),
      ]),
      bar,
    ]));
  }

  if (hasUncovered) {
    card.appendChild(el('p', { className: 'muted audio-coverage-hint' }, [
      'Expand offline audio coverage for remaining levels with ',
      el('code', {}, ['./data-prep/build_audio.sh --levels 4,5,6,7']),
      '.',
    ]));
  }

  return card;
}

function updateCalibrationBadgeCount() {
  const btn = document.getElementById('phrase-calibrate-btn');
  if (!btn) return;
  getSpeechCapabilities()
    .then((caps) => {
      const count = caps?.activeReferenceCount ?? 0;
      btn.textContent = count > 0 ? `Tone Calibration (${count})` : 'Tone Calibration';
    })
    .catch(() => {});
}

const toneCalibration = createToneCalibrationController({
  el,
  clearNode,
  openModal,
  onReferencesChanged: updateCalibrationBadgeCount,
});

const phraseCalibrateBtn = document.getElementById('phrase-calibrate-btn');
if (phraseCalibrateBtn) {
  phraseCalibrateBtn.addEventListener('click', () => toneCalibration.openCalibrationModal());
}
window.addEventListener('hsk:tone-references-changed', updateCalibrationBadgeCount);
updateCalibrationBadgeCount();
initThemeToggle(document.getElementById('theme-toggle-btn'));

const readerController = createReaderController({
  el,
  clearNode,
  formatHskLevel,
  openEntryDetailModal,
  showWordLookupModal,
});

const componentExplorer = createComponentExplorerController({
  el,
  clearNode,
  hskBadge,
  formatHskLevel,
  openModal,
  closeModal,
  openEntryDetailModal,
  openCharacterInHandwriting,
  startConfusableQuiz: (mode) => {
    setPracticeSubView('standard');
    const modeSel = document.getElementById('quiz-mode');
    if (modeSel) modeSel.value = mode;
    switchTab('practice');
    startQuiz();
  },
  onComponentFilterSelected: (component) => {
    hwState.component = component;
    hwState.radical = '';
    switchTab('handwriting');
    loadHandwritingCharacters(0);
  },
});

const tonePairController = createTonePairController({
  el,
  clearNode,
  onStartDrillSession: (session, bannerText) => {
    startCustomQuizSession(session, bannerText);
  },
  onOpenTrainerAndDrill: async (spec) => {
    switchTab('practice');
    setPracticeSubView('tone_pairs');
    if (spec) {
      await tonePairController.launchDrill(spec);
    }
  },
});

const lessonsController = createLessonsController({
  el,
  clearNode,
  hskBadge,
  formatHskLevel,
  renderPhraseElement,
  openEntryDetailModal,
  showWordLookupModal,
  openModal,
  enrollEntry,
  audioPlayer,
  createAudioControls,
  createSpeakToggle,
  disposeSpeechWidgets,
});

// Initial boot: load Lessons curriculum directory
lessonsController.init();
