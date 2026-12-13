import { apiRequest } from './api.js';
import { HanziCanvas } from './canvas.js';
import { createLessonsController } from './lessons.js';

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

function hskBadge(level) {
  if (!level) {
    return el('span', { className: 'pill cedict' }, ['CC-CEDICT']);
  }
  return el('span', { className: `pill hsk${Math.min(level, 3)}` }, [`HSK ${level}`]);
}

// =========================================================================
// TAB NAVIGATION & MODAL
// =========================================================================

const modal = document.getElementById('detail-modal');
const modalTitle = document.getElementById('modal-title');
const modalBody = document.getElementById('modal-body');

function openModal(title, contentNode) {
  modalTitle.textContent = title;
  clearNode(modalBody);
  modalBody.appendChild(contentNode);
  modal.classList.remove('hidden');
}

function closeModal() {
  modal.classList.add('hidden');
}

document.getElementById('modal-close-btn').addEventListener('click', closeModal);
document.getElementById('modal-backdrop').addEventListener('click', closeModal);

function switchTab(tabName) {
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
    loadHandwritingCharacters();
  } else if (tabName === 'dictionary' && !dictState.loadedOnce) {
    searchDictionary(0);
  } else if (tabName === 'phrases' && !phraseState.loadedOnce) {
    searchPhrases(0);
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
          ...entry.readings.map((r) => el('p', {}, [
            el('span', { className: 'pinyin-text' }, [r.pinyinTone]),
            ` — ${r.fullDefinition}`,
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
      const charRow = el('div', { className: 'char-chip-row' }, data.characters.map((ch) => el('button', {
        className: 'btn secondary small',
        disabled: !ch.hasStrokeData,
        onClick: () => {
          closeModal();
          openCharacterInHandwriting(ch.character);
        },
      }, [`Write ${ch.character} (${ch.strokeCount} str)`])));
      container.appendChild(el('div', {}, [
        el('strong', {}, ['Practice Characters:']),
        charRow,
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
      ...detail.readings.map((r) => el('p', {}, [
        r.primary ? '' : 'also: ',
        el('span', { className: 'pinyin-text' }, [r.pinyinTone]),
        ` — ${r.fullDefinition}`,
      ])),
      el('div', { className: 'toolbar-actions' }, [
        el('button', {
          className: 'btn primary small',
          onClick: async () => {
            await enrollEntry(detail.id, 'recognition');
            await enrollEntry(detail.id, 'recall');
          },
        }, [detail.enrolledInSrs ? 'Enrolled in Flashcards ✓' : '+ Add to Flashcards']),
      ]),
    ]);
    container.appendChild(headerCard);

    if (detail.characters?.length) {
      container.appendChild(el('div', { className: 'card' }, [
        el('strong', {}, ['Character Breakdown (Tap to Practice Stroke Order)']),
        el('div', { className: 'char-chip-row' }, detail.characters.map((ch) => el('button', {
          className: 'btn secondary small',
          disabled: !ch.hasStrokeData,
          onClick: () => {
            closeModal();
            openCharacterInHandwriting(ch.character);
          },
        }, [`${ch.character} · ${ch.strokeCount} strokes${ch.radical ? ` · ${ch.radical}` : ''}`]))),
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

function renderPhraseElement(phrase) {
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

  return el('div', { className: 'card' }, [
    el('div', { className: 'entry-top' }, [
      tokenButtons,
      hskBadge(phrase.hskLevel),
    ]),
    el('div', { className: 'pinyin-text' }, [phrase.pinyinTone]),
    el('div', { className: 'muted' }, [phrase.englishTranslation]),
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
};

const hwCanvasEl = document.getElementById('hw-canvas');
const hwFeedback = document.getElementById('hw-feedback');

function setHwFeedback(type, msg) {
  hwFeedback.className = `feedback-banner ${type}`;
  hwFeedback.textContent = msg;
}

hwState.canvas = new HanziCanvas(hwCanvasEl, {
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

async function loadHandwritingCharacters() {
  hwState.loadedOnce = true;
  const level = document.getElementById('hw-level-filter').value;
  const chars = await apiRequest(`/api/handwriting/characters?level=${level}&limit=160`);
  const grid = document.getElementById('hw-char-grid');
  clearNode(grid);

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

  if (!hwState.activeCharData && chars.length > 0) {
    selectHandwritingChar(chars[0].character);
  }
}

async function selectHandwritingChar(ch) {
  if (!ch) {
    return;
  }
  try {
    const data = await apiRequest(`/api/handwriting/character?char=${encodeURIComponent(ch)}`);
    hwState.activeCharData = data;
    document.getElementById('hw-active-char').textContent = data.character;
    document.getElementById('hw-active-pinyin').textContent = (data.pinyin || []).join(', ');
    document.getElementById('hw-active-meta').textContent =
      `Strokes: ${data.strokeCount} · Radical: ${data.radical || '—'} · HSK ${data.firstHskLevel || 'Ext'}`;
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
    setHwFeedback(
      res.passed ? 'ok' : 'bad',
      `${res.feedbackSummary} (Score: ${Math.round(res.overallScore * 100)}%)`,
    );
  } catch (err) {
    setHwFeedback('bad', err.message);
  }
}

document.getElementById('hw-level-filter').addEventListener('change', loadHandwritingCharacters);
document.getElementById('hw-load-char-btn').addEventListener('click', () => {
  const val = document.getElementById('hw-char-input').value.trim();
  if (val) {
    selectHandwritingChar([...val][0]);
  }
});

document.getElementById('hw-mode-guided').addEventListener('click', () => {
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
  hwState.mode = 'freehand';
  document.getElementById('hw-mode-freehand').className = 'btn primary small';
  document.getElementById('hw-mode-guided').className = 'btn secondary small';
  hwState.canvas.setShowGuide(false);
  hwState.canvas.clear();
  if (hwState.activeCharData) {
    setHwFeedback('info', `Freehand recall: write '${hwState.activeCharData.character}' in strict stroke order, then tap Check.`);
  }
});

document.getElementById('hw-animate-btn').addEventListener('click', () => hwState.canvas.playStrokeOrderAnimation());
document.getElementById('hw-undo-btn').addEventListener('click', () => hwState.canvas.undo());
document.getElementById('hw-clear-btn').addEventListener('click', () => {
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
  hwCanvas: null,
  hwCharData: null,
  hwPassed: false,
};

async function loadFlashcardSession() {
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
  srsState.hwPassed = false;
  srsState.hwCharData = null;

  const primaryReading = card.readings[0] || { pinyinTone: '', fullDefinition: '' };
  const wrapper = el('div', { className: 'card flashcard' }, [
    el('div', { className: 'entry-top' }, [
      hskBadge(card.hskLevel),
      el('span', { className: 'pill' }, [`${card.cardType} · ${srsState.index + 1}/${srsState.queue.length}`]),
    ]),
  ]);

  if (card.cardType === 'recognition') {
    wrapper.appendChild(el('div', { className: 'flashcard-front', lang: 'zh-Hans' }, [card.simplified]));
  } else {
    wrapper.appendChild(el('div', { className: 'flashcard-prompt' }, [primaryReading.fullDefinition]));
    wrapper.appendChild(el('div', { className: 'pinyin-lg' }, [primaryReading.pinyinTone]));
  }

  // Optional inline scratchpad / handwriting check for recall & handwriting cards
  if (card.cardType === 'handwriting' || card.cardType === 'recall') {
    const firstChar = (card.characters && card.characters[0]) || null;
    if (firstChar) {
      const miniFrame = el('div', { className: 'canvas-frame', style: 'margin: 12px auto; width: min(100%, 280px);' });
      const miniCanvasEl = el('canvas', { width: 1024, height: 1024 });
      miniFrame.appendChild(miniCanvasEl);
      wrapper.appendChild(miniFrame);

      const hwMsg = el('div', { className: 'feedback-banner' });
      const miniCanvas = new HanziCanvas(miniCanvasEl);
      miniCanvas.setShowGuide(false);
      srsState.hwCanvas = miniCanvas;

      apiRequest(`/api/handwriting/character?char=${encodeURIComponent(firstChar)}`)
        .then((charData) => {
          srsState.hwCharData = charData;
          miniCanvas.setCharacter(charData);
        })
        .catch(() => {});

      wrapper.appendChild(el('div', { className: 'hw-actions' }, [
        el('button', { className: 'btn secondary small', onClick: () => miniCanvas.clear() }, ['Clear Pad']),
        el('button', {
          className: 'btn secondary small',
          onClick: async () => {
            if (!srsState.hwCharData) return;
            const res = await apiRequest('/api/handwriting/evaluate', {
              method: 'POST',
              body: JSON.stringify({
                character: firstChar,
                mode: 'freehand',
                strokes: miniCanvas.getCanonicalStrokes(),
              }),
            });
            srsState.hwPassed = res.passed;
            hwMsg.className = `feedback-banner ${res.passed ? 'ok' : 'bad'}`;
            hwMsg.textContent = res.feedbackSummary;
          },
        }, [`Verify '${firstChar}' Stroke Order`]),
      ]));
      wrapper.appendChild(hwMsg);
    }
  }

  if (!srsState.revealed) {
    wrapper.appendChild(el('div', { style: 'margin-top: 18px;' }, [
      el('button', {
        className: 'btn primary',
        onClick: () => {
          srsState.revealed = true;
          renderCurrentFlashcard();
        },
      }, ['Show Answer']),
    ]));
  } else {
    wrapper.appendChild(el('hr', { style: 'margin: 16px 0; border: 0; border-top: 1px solid var(--border);' }));
    if (card.cardType !== 'recognition') {
      wrapper.appendChild(el('div', { className: 'flashcard-front', lang: 'zh-Hans' }, [card.simplified]));
    }
    for (const r of card.readings) {
      wrapper.appendChild(el('p', {}, [
        el('span', { className: 'pinyin-text' }, [r.pinyinTone]),
        ` — ${r.fullDefinition}`,
      ]));
    }
    if (card.phrases?.length) {
      const p = card.phrases[0];
      wrapper.appendChild(el('div', { className: 'stat-box', style: 'text-align: left; margin-top: 10px;' }, [
        el('div', { className: 'token-row' }, (p.tokens || []).map((t) => el('button', {
          className: 'word-token',
          lang: 'zh-Hans',
          onClick: () => showWordLookupModal(t),
        }, [t]))),
        el('div', { className: 'pinyin-text' }, [p.pinyinTone]),
        el('div', { className: 'muted' }, [p.englishTranslation]),
      ]));
    }

    wrapper.appendChild(el('div', { className: 'rating-row' }, [
      el('button', { className: 'btn again', onClick: () => submitCardReview(card.cardId, 1) }, ['Again']),
      el('button', { className: 'btn hard', onClick: () => submitCardReview(card.cardId, 2) }, ['Hard']),
      el('button', { className: 'btn good', onClick: () => submitCardReview(card.cardId, 3) }, ['Good']),
      el('button', { className: 'btn primary', onClick: () => submitCardReview(card.cardId, 4) }, ['Easy']),
    ]));
  }

  stage.appendChild(wrapper);
}

async function submitCardReview(cardId, rating) {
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
    `Added ${res.enrolledCount} new ${cardType} cards for HSK Level ${levelVal} (Total in deck: ${res.totalCardsForScope}).`,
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
  summary.textContent = `Showing ${data.hskResults.length} of ${data.totalHsk} HSK 1–3 entries`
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
        hskBadge(entry.hskLevel),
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
  activeCanvas: null,
};

async function startQuiz() {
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
  renderQuizQuestion();
}

function renderQuizQuestion() {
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
  stage.appendChild(el('div', { className: 'entry-top' }, [
    el('span', { className: 'pill' }, [`Question ${quizState.currentIndex + 1} / ${questions.length}`]),
    el('span', { className: 'pill' }, [q.questionType.replaceAll('_', ' ')]),
  ]));
  stage.appendChild(el('h2', { className: 'lesson-quiz-prompt', lang: 'zh-Hans' }, [q.promptText]));
  if (q.hintText && q.questionType !== 'tone') {
    stage.appendChild(el('div', { className: 'muted' }, [q.hintText]));
  } else if (q.questionType === 'tone') {
    stage.appendChild(el('div', { className: 'muted' }, [`Meaning: ${q.hintText}`]));
  }

  if (q.questionType === 'handwriting') {
    const frame = el('div', { className: 'canvas-frame', style: 'margin: 14px auto; width: min(100%, 340px);' });
    const cEl = el('canvas', { width: 1024, height: 1024 });
    frame.appendChild(cEl);
    stage.appendChild(frame);

    const canvas = new HanziCanvas(cEl);
    canvas.setShowGuide(false);
    quizState.activeCanvas = canvas;

    stage.appendChild(el('div', { className: 'hw-actions' }, [
      el('button', { className: 'btn secondary', onClick: () => canvas.clear() }, ['Clear']),
      el('button', {
        className: 'btn primary',
        onClick: () => {
          quizState.answers.push({
            entryId: q.entryId,
            questionType: q.questionType,
            promptText: q.promptText,
            submittedAnswer: 'handwriting',
            strokes: canvas.getCanonicalStrokes(),
            targetCharacter: q.targetCharacter,
          });
          quizState.currentIndex += 1;
          renderQuizQuestion();
        },
      }, ['Submit Character']),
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
        });
        quizState.currentIndex += 1;
        renderQuizQuestion();
      },
    }, [opt])));
    stage.appendChild(optGrid);
  }
}

async function submitQuizAnswers() {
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
  const list = el('div', { className: 'progress-stack', style: 'margin-top: 12px;' });
  for (const r of res.results) {
    list.appendChild(el('div', { className: `feedback-banner ${r.correct ? 'ok' : 'bad'}` }, [
      `${r.correct ? '✓' : '✗'} ${r.explanation} (Your answer: ${r.submittedAnswer})`,
    ]));
  }
  stage.appendChild(list);
}

document.getElementById('quiz-start-btn').addEventListener('click', startQuiz);

// =========================================================================
// PROGRESS & JSON BACKUP
// =========================================================================

async function loadProgress() {
  const summary = await apiRequest('/api/progress/summary');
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
        el('strong', {}, [`HSK Level ${lvl.hskLevel}`]),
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
        el('strong', {}, [`HSK Level ${lvl.hskLevel}`]),
        el('span', { className: 'muted' }, [
          `${lvl.masteredEntries} mastered · ${lvl.learningEntries} learning · ${lvl.unseenEntries} unseen (of ${lvl.totalEntries})`,
        ]),
      ]),
      track,
    ]));
  }
  root.appendChild(masteryCard);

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
          `Lapses: ${w.lapses} · Quiz misses: ${w.quizMisses} · Stroke fails: ${w.handwritingFails}`,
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
        `Restored ${res.importedCards} SRS card(s), ${res.importedHandwritingAttempts} handwriting attempt(s), and ${res.importedLessons} lesson progress record(s).`,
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

const lessonsController = createLessonsController({
  el,
  clearNode,
  hskBadge,
  renderPhraseElement,
  openEntryDetailModal,
  showWordLookupModal,
  openModal,
  enrollEntry,
});

// Initial boot: load Lessons curriculum directory
lessonsController.init();
