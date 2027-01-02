import { createAnalyticsController } from './analytics.js';
import { apiRequest } from './api.js';
import { audioPlayer, createAudioControls } from './audio.js';
import { openCanvasSettingsDialog } from './canvas-settings.js';
import {
  HanziCanvas,
  getCanvasSettings,
  loadHandwritingConfig,
  updateCanvasSettings,
} from './canvas.js';
import {
  buildEtymologyCard,
  createComponentExplorerController,
  renderIdsDecomposition,
} from './components.js';
import { createDictionaryDrawerController } from './dict-drawer.js';
import { openInteropDialog } from './interop.js';
import { createLessonsController } from './lessons.js';
import { closeLookupSheet, openLookupSheet } from './lookup-sheet.js';
import { initAudioMiniPlayer } from './mini-player.js';
import { createMockExamController } from './mock-exam.js';
import {
  createMultiCharWriter,
  cycleAutoAdvanceDelayMs,
  formatAutoAdvanceLabel,
  getAutoAdvanceDelayMs,
} from './multi-char-writer.js';
import { createNotesWidget, openAllNotesModal } from './notes.js';
import { maybeShowFirstRunOnboarding, openOnboardingDialog } from './onboarding.js';
import { openPlacementDialog } from './placement.js';
import { createProfilesController } from './profiles.js';
import { initPwa } from './pwa.js';
import { createReaderController } from './reader.js';
import { renderSessionSummaryCard } from './session-summary.js';
import { playRejectThud, playStrokeSnap } from './sfx.js';
import { createSpeechPracticeWidget, getSpeechCapabilities } from './speech.js';
import { bindFlashcardShortcuts, createSrsControlsController } from './srs-controls.js';
import { formatStrokeFailureMessage, matchSingleStrokeClient } from './stroke-matcher.js';
import { initThemeToggle } from './theme.js';
import { createTodayController } from './today.js';
import { createToneCalibrationController } from './tone-calibration.js';
import { createToneDrawPad } from './tone-canvas.js';
import { renderToneColoredPinyin, renderToneColoredText } from './tone-colors.js';
import { createTonePairController } from './tone-pairs.js';
import { createEntryListTagger, createWordListsController } from './wordlists.js';
import { openPrintableWorksheetDialog } from './worksheet.js';
import { createZenStudioController } from './zen-studio.js';

window.addEventListener('hsk:tone-palette-changed', () => {
  if (dictState.loadedOnce && dictDrawer.isOpen()) {
    searchDictionary(dictState.offset).catch(() => {});
  }
  if (activeTab === 'studio' && studioSubView === 'flashcards' && srsState.activeCard) {
    renderCurrentFlashcard();
  }
});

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
    if (typeof child === 'object' && child instanceof Node) {
      node.append(child);
    } else {
      node.append(document.createTextNode(String(child)));
    }
  }
  return node;
}

/**
 * Builds a DOM element whose text is assigned strictly via textContent.
 * @param {string} tag
 * @param {string} className
 * @param {unknown} text
 * @returns {HTMLElement}
 */
function textEl(tag, className, text) {
  const node = document.createElement(tag);
  if (className) {
    node.className = className;
  }
  node.textContent = String(text ?? '');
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
// TOAST NOTIFICATIONS
// =========================================================================

function showToast(message, variant = 'info') {
  if (!message) return;
  const host = document.getElementById('toast-container');
  if (!host) return;
  const normalized = variant === 'ok' || variant === 'success'
    ? 'ok'
    : variant === 'error' || variant === 'bad'
      ? 'bad'
      : variant === 'warning' || variant === 'warn'
        ? 'warn'
        : 'info';
  const toast = document.createElement('div');
  toast.className = `toast toast-${normalized}`;
  toast.setAttribute('role', 'status');
  toast.addEventListener('click', () => toast.remove());
  toast.textContent = String(message);
  host.append(toast);
  while (host.childElementCount > 4) {
    host.removeChild(host.firstChild);
  }
  window.setTimeout(() => {
    if (toast.parentNode) {
      toast.remove();
    }
  }, 4200);
}

// =========================================================================
// TAB NAVIGATION & MODAL
// =========================================================================

const TAB_TITLES = {
  today: 'Today',
  learn: 'Learn',
  studio: 'Studio',
  read: 'Read',
  progress: 'Progress',
};

let activeTab = 'today';
let studioSubView = 'flashcards'; // 'flashcards' | 'handwriting' | 'quizzes' | 'tone_pairs' | 'mock_exam'
let readSubView = 'reader'; // 'reader' | 'phrases'

const modal = document.getElementById('detail-modal');
const modalTitle = document.getElementById('modal-title');
const modalBody = document.getElementById('modal-body');
const mobileSectionTitle = document.getElementById('mobile-section-title');
const activeModalWidgets = new Set();

const dictDrawer = createDictionaryDrawerController({
  dialogEl: document.getElementById('dict-drawer'),
  openBtnEl: document.getElementById('dict-drawer-open-btn'),
  closeBtnEl: document.getElementById('dict-drawer-close-btn'),
  queryInputEl: document.getElementById('dict-query'),
  onFirstOpen: () => {
    if (!dictState.loadedOnce) {
      searchDictionary(0).catch(() => {});
    }
  },
});

const zenStudio = createZenStudioController({
  onExit: (mode) => {
    if (mode === 'quiz') {
      syncPracticeQuizFocus(false);
    }
    hwState.canvas?.stopAnimation();
  },
});

function enterFlashcardsZen() {
  const total = srsState.queue.length;
  const current = total > 0 ? Math.min(srsState.index + 1, total) : 0;
  const settingsBtn = el('button', {
    type: 'button',
    className: 'btn secondary small',
    onClick: () => srsControlsController.openSettingsModal(),
  }, ['Settings']);
  zenStudio.enter({
    mode: 'flashcards',
    title: 'Flashcards',
    current,
    total,
    actions: [settingsBtn],
  });
}

function enterHandwritingZen() {
  const charsBtn = el('button', {
    type: 'button',
    className: 'btn secondary small',
    onClick: () => zenStudio.toggleCharsDrawer(),
  }, ['Chars']);
  const gearBtn = el('button', {
    type: 'button',
    className: 'btn secondary small',
    'aria-label': 'Writing Canvas Settings',
    onClick: () => openCanvasSettingsDialog(),
  }, ['⚙']);
  zenStudio.enter({
    mode: 'handwriting',
    title: hwState.activeCharData ? `Writing · ${hwState.activeCharData.character}` : 'Writing Lab',
    current: 0,
    total: 0,
    actions: [charsBtn, gearBtn],
  });
}

function registerModalWidget(widget) {
  if (widget && typeof widget.dispose === 'function') {
    activeModalWidgets.add(widget);
  }
  return widget;
}

function openModal(title, contentNode) {
  dictDrawer.suspendForOverlay();
  disposeSpeechWidgets('modal');
  modalTitle.textContent = title;
  clearNode(modalBody);
  modalBody.appendChild(contentNode);
  modal.classList.remove('hidden');
}

function disposeModalWidgets() {
  for (const widget of activeModalWidgets) {
    try {
      widget.dispose();
    } catch {
      // Ignore cleanup errors on detached nodes.
    }
  }
  activeModalWidgets.clear();
}

function closeModal() {
  disposeSpeechWidgets('modal');
  disposeModalWidgets();
  toneCalibration.dispose();
  if (audioPlayer.activeButton && modal.contains(audioPlayer.activeButton)) {
    audioPlayer.stop();
  }
  modal.classList.add('hidden');
  dictDrawer.resumeFromOverlay();
}

document.getElementById('modal-close-btn').addEventListener('click', closeModal);
document.getElementById('modal-backdrop').addEventListener('click', closeModal);
async function openInteropHelper() {
  const lists = await wordListsController.getLists().catch(() => []);
  openInteropDialog({
    apiRequest,
    showToast,
    wordLists: Array.isArray(lists) ? lists : [],
    onImported: async () => {
      await syncWordListSelects();
      srsState.loadedOnce = false;
      if (activeTab === 'progress') {
        await loadProgress().catch(() => {});
      }
    },
  });
}

document.getElementById('progress-interop-btn')?.addEventListener('click', openInteropHelper);
document.getElementById('progress-wordlists-btn')?.addEventListener('click', () => {
  wordListsController.openModal();
});
document.getElementById('progress-notes-btn')?.addEventListener('click', () => {
  openAllNotesModal({
    apiRequest,
    showToast,
    openEntryDetail: (entryId) => openEntryDetailModal(entryId),
  });
});
document.getElementById('progress-calibration-btn')?.addEventListener('click', () => {
  toneCalibration.openCalibrationModal();
});
document.addEventListener('keydown', (ev) => {
  if (ev.key !== 'Escape') return;
  if (modal && !modal.classList.contains('hidden')) {
    ev.preventDefault();
    closeModal();
  }
});

function setStudioSubView(nextView, options = {}) {
  const valid = ['flashcards', 'handwriting', 'quizzes', 'tone_pairs', 'mock_exam'];
  const target = valid.includes(nextView) ? nextView : 'flashcards';
  studioSubView = target;

  if (!audioPlayer.hasActiveQueue()) {
    audioPlayer.stop();
  }
  disposeSpeechWidgets('main');
  hwState.canvas?.stopAnimation();
  clearHwAutoAdvance();
  if (target !== 'mock_exam' && mockExamController) {
    mockExamController.dispose();
  }
  if (zenStudio.isActive() && zenStudio.getMode() !== target) {
    zenStudio.exit(false);
  }

  document.querySelectorAll('[data-studio-view]').forEach((btn) => {
    const active = btn.dataset.studioView === target;
    btn.classList.toggle('active', active);
    btn.setAttribute('aria-selected', active ? 'true' : 'false');
  });

  document.getElementById('tab-flashcards')?.classList.toggle('active', target === 'flashcards');
  document.getElementById('tab-handwriting')?.classList.toggle('active', target === 'handwriting');
  const isPractice = target === 'quizzes' || target === 'tone_pairs' || target === 'mock_exam';
  document.getElementById('tab-practice')?.classList.toggle('active', isPractice);

  if (target === 'flashcards') {
    if (!srsState.loadedOnce) {
      loadFlashcardSession().catch((err) => {
        const stage = document.getElementById('srs-stage');
        if (stage) {
          clearNode(stage);
          stage.appendChild(textEl('p', 'muted', err?.message || 'Could not load flashcards.'));
        }
      });
    }
  } else if (target === 'handwriting') {
    if (!hwState.loadedOnce) {
      loadHandwritingCharacters(0);
    }
  } else if (isPractice) {
    const mapped = target === 'quizzes' ? 'standard' : target;
    setPracticeSubView(mapped, options);
  }
}

function setReadSubView(nextView) {
  const target = nextView === 'phrases' ? 'phrases' : 'reader';
  readSubView = target;

  document.querySelectorAll('[data-read-view]').forEach((btn) => {
    const active = btn.dataset.readView === target;
    btn.classList.toggle('active', active);
    btn.setAttribute('aria-selected', active ? 'true' : 'false');
  });

  document.getElementById('tab-reader')?.classList.toggle('active', target === 'reader');
  document.getElementById('tab-phrases')?.classList.toggle('active', target === 'phrases');

  if (target === 'reader') {
    readerController.onTabActivated();
  } else if (!phraseState.loadedOnce) {
    searchPhrases(0);
  }
}

function switchTab(tabName, options = {}) {
  // Support legacy tab names cleanly across existing controllers & deep actions.
  let pillar = tabName;
  const nextOpts = { ...options };
  if (tabName === 'lessons') {
    pillar = 'learn';
  } else if (tabName === 'flashcards' || tabName === 'handwriting') {
    pillar = 'studio';
    nextOpts.studioView = tabName;
  } else if (tabName === 'practice') {
    pillar = 'studio';
    nextOpts.studioView = nextOpts.studioView || (quizState.subView === 'standard' ? 'quizzes' : quizState.subView);
  } else if (tabName === 'reader' || tabName === 'phrases') {
    pillar = 'read';
    nextOpts.readView = tabName;
  } else if (tabName === 'dictionary') {
    dictDrawer.open();
    return;
  }

  if (!TAB_TITLES[pillar]) {
    pillar = 'today';
  }

  dictDrawer.close();
  if (zenStudio.isActive()) {
    zenStudio.exit(false);
  }
  activeTab = pillar;
  if (!audioPlayer.hasActiveQueue()) {
    audioPlayer.stop();
  }
  disposeSpeechWidgets('main');
  lessonsController.stopAnimations();
  hwState.canvas?.stopAnimation();
  clearHwAutoAdvance();
  if (mockExamController && pillar !== 'studio') {
    mockExamController.dispose();
  }
  if (srsState.writer) {
    srsState.writer.dispose();
    srsState.writer = null;
  }
  if (srsState.tonePad) {
    srsState.tonePad.dispose();
    srsState.tonePad = null;
  }
  if (srsState.activeNotesWidget) {
    srsState.activeNotesWidget.dispose();
    srsState.activeNotesWidget = null;
  }
  if (quizState.activeWriter) {
    quizState.activeWriter.dispose();
    quizState.activeWriter = null;
  }

  document.querySelectorAll('.nav-btn[data-tab]').forEach((btn) => {
    btn.classList.toggle('active', btn.dataset.tab === pillar);
  });
  if (mobileSectionTitle) {
    mobileSectionTitle.textContent = TAB_TITLES[pillar] || 'Today';
  }

  const panelId = pillar === 'learn'
    ? 'tab-lessons'
    : pillar === 'studio'
      ? 'pillar-studio'
      : pillar === 'read'
        ? 'pillar-read'
        : `tab-${pillar}`;
  document.querySelectorAll('.main-content > .tab-panel').forEach((panel) => {
    panel.classList.toggle('active', panel.id === panelId);
  });
  lessonsController.syncMobileChrome();
  window.scrollTo({ top: 0, behavior: 'instant' });

  if (pillar === 'today') {
    todayController.loadAndRender().catch(() => {});
  } else if (pillar === 'learn') {
    lessonsController.onTabActivated();
  } else if (pillar === 'studio') {
    setStudioSubView(nextOpts.studioView || studioSubView, nextOpts);
  } else if (pillar === 'read') {
    setReadSubView(nextOpts.readView || readSubView);
  } else if (pillar === 'progress') {
    loadProgress();
  }
}

document.querySelectorAll('.nav-btn[data-tab]').forEach((btn) => {
  btn.addEventListener('click', () => switchTab(btn.dataset.tab));
});
document.querySelectorAll('[data-studio-view]').forEach((btn) => {
  btn.addEventListener('click', () => setStudioSubView(btn.dataset.studioView));
});
document.querySelectorAll('[data-read-view]').forEach((btn) => {
  btn.addEventListener('click', () => setReadSubView(btn.dataset.readView));
});

// =========================================================================
// TAP-TO-DEFINE & ENTRY DETAIL MODAL
// =========================================================================

async function showWordLookupModal(word) {
  try {
    disposeModalWidgets();
    const data = await apiRequest(`/api/dictionary/lookup?word=${encodeURIComponent(word)}`);
    const container = el('div', { className: 'progress-stack' });

    if (data.hskMatches?.length) {
      for (const entry of data.hskMatches) {
        const taggerSlot = el('div', { className: 'modal-tagger-slot' });
        const notesSlot = el('div', { className: 'modal-notes-slot' });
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
              onClick: async (ev) => {
                await enrollEntry(entry.id, 'recognition');
                ev.currentTarget.textContent = 'Enrolled ✓';
                showToast(`Added "${entry.simplified}" to Flashcards.`, 'ok');
              },
            }, ['+ Flashcards']),
          ]),
          taggerSlot,
          notesSlot,
        ]);
        if (entry.id) {
          registerModalWidget(createEntryListTagger(taggerSlot, entry.id, {
            apiRequest,
            showToast,
            onListsChanged: (lists) => syncWordListSelects(lists),
          }));
          registerModalWidget(createNotesWidget(notesSlot, entry.id, {
            apiRequest,
            showToast,
            compact: true,
          }));
        }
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
          ch.decomposition
            ? renderIdsDecomposition(ch.decomposition, { className: 'muted' })
            : el('span', { className: 'muted' }, ['']),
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
    openModal('Lookup Error', textEl('p', 'muted', err?.message || 'Lookup failed.'));
  }
}

const UNIFIED_FACETS = [
  { id: 'recognition', label: 'Recognition' },
  { id: 'recall', label: 'Recall' },
  { id: 'listening', label: 'Listening' },
  { id: 'handwriting', label: 'Writing' },
  { id: 'dictation', label: 'Dictation' },
  { id: 'speaking', label: 'Speaking' },
  { id: 'cloze', label: '1T Cloze' },
  { id: 'tone_draw', label: 'Tone Draw' },
];

function formatMasteryTier(tier) {
  const labels = {
    unseen: 'Unseen',
    seen: 'Seen',
    learning: 'Learning',
    familiar: 'Familiar',
    mastered: 'Mastered',
    burned: 'Burned',
  };
  const key = String(tier || 'unseen').toLowerCase();
  return labels[key] || 'Unseen';
}

function buildSentenceNodes(sentence, targetWord, mode) {
  const text = String(sentence || '');
  const target = String(targetWord || '');
  if (!target || !text.includes(target)) {
    return [text];
  }
  const parts = text.split(target);
  const nodes = [];
  for (let i = 0; i < parts.length; i++) {
    if (parts[i]) {
      nodes.push(parts[i]);
    }
    if (i < parts.length - 1) {
      if (mode === 'blank') {
        nodes.push(el('span', { className: 'cloze-blank-chip', 'aria-label': 'blank' }, ['____']));
      } else {
        nodes.push(el('mark', { className: 'mined-target-mark', lang: 'zh-Hans' }, [target]));
      }
    }
  }
  return nodes;
}

function mountWordFacetsWidget(host, detail) {
  let busy = false;
  const render = (status) => {
    clearNode(host);
    const tier = String((status && status.masteryTier) || (detail.enrolledInSrs ? 'seen' : 'unseen')).toLowerCase();
    const isKnown = Boolean(status && status.markedKnown);
    const enabledSet = new Set(Array.isArray(status && status.enabledFacets) ? status.enabledFacets : []);
    const byType = new Map();
    for (const f of (Array.isArray(status && status.facets) ? status.facets : [])) {
      byType.set(f.cardType, f);
    }

    const knownBtn = el('button', {
      type: 'button',
      className: `btn small ${isKnown ? 'primary' : 'secondary'}`,
      'aria-pressed': isKnown ? 'true' : 'false',
      disabled: busy,
      onClick: async () => {
        if (busy) return;
        busy = true;
        knownBtn.disabled = true;
        try {
          const next = await apiRequest(`/api/flashcards/words/${encodeURIComponent(detail.id)}/known`, {
            method: 'POST',
            body: JSON.stringify({ known: !isKnown }),
          });
          showToast(
            next.markedKnown
              ? `Marked "${detail.simplified}" as known.`
              : `Restored "${detail.simplified}" to active study.`,
            'ok',
          );
          busy = false;
          render(next);
        } catch (err) {
          busy = false;
          showToast(err?.message || 'Could not update word status.', 'error');
          render(status);
        }
      },
    }, [isKnown ? 'Known ✓' : 'Mark Known']);

    const chips = UNIFIED_FACETS.map((facet) => {
      const cardMeta = byType.get(facet.id);
      const active = enabledSet.has(facet.id) && !isKnown;
      let subLabel = 'Off';
      if (cardMeta) {
        if (isKnown) {
          subLabel = 'Known';
        } else if (cardMeta.suspended) {
          subLabel = 'Paused';
        } else if (cardMeta.state === 'review' && cardMeta.intervalDays > 0) {
          subLabel = `${cardMeta.intervalDays}d`;
        } else {
          subLabel = cardMeta.state || 'new';
        }
      }
      return el('button', {
        type: 'button',
        className: `facet-toggle-chip${active ? ' is-active' : ''}`,
        'aria-pressed': active ? 'true' : 'false',
        disabled: busy,
        onClick: async () => {
          if (busy) return;
          busy = true;
          const nextSet = new Set(active ? enabledSet : [...enabledSet]);
          if (active) {
            nextSet.delete(facet.id);
          } else {
            nextSet.add(facet.id);
          }
          try {
            const next = await apiRequest('/api/flashcards/words/enroll', {
              method: 'POST',
              body: JSON.stringify({
                entryId: detail.id,
                facets: Array.from(nextSet),
                replaceFacets: true,
              }),
            });
            busy = false;
            showToast(
              active
                ? `Paused ${facet.label} facet for "${detail.simplified}".`
                : `Enabled ${facet.label} facet for "${detail.simplified}".`,
              'ok',
            );
            render(next);
          } catch (err) {
            busy = false;
            showToast(err?.message || 'Could not update facets.', 'error');
            render(status);
          }
        },
      }, [
        el('span', { className: 'facet-toggle-label' }, [facet.label]),
        el('span', { className: 'facet-toggle-sub' }, [subLabel]),
      ]);
    });

    host.appendChild(el('div', { className: 'word-facets-panel' }, [
      el('div', { className: 'word-facets-header' }, [
        el('div', { className: 'pill-row' }, [
          el('span', { className: 'muted small-text' }, ['Word Mastery:']),
          el('span', { className: `pill tier-pill tier-${tier}` }, [formatMasteryTier(tier)]),
        ]),
        knownBtn,
      ]),
      el('div', { className: 'facet-toggle-grid', role: 'group', 'aria-label': 'SRS study facets' }, chips),
    ]));
  };

  host.appendChild(el('p', { className: 'muted small-text' }, ['Loading mastery & facets...']));
  apiRequest(`/api/flashcards/words/${encodeURIComponent(detail.id)}`)
    .then((status) => render(status))
    .catch(() => render(null));
}

async function openEntryDetailModal(entryId) {
  try {
    disposeModalWidgets();
    const detail = await apiRequest(`/api/dictionary/entries/${entryId}`);
    const container = el('div', { className: 'progress-stack' });

    const facetsHost = el('div', { className: 'modal-facets-slot' });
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
      facetsHost,
    ]);
    mountWordFacetsWidget(facetsHost, detail);

    const taggerHost = el('div', { className: 'modal-tagger-slot' });
    headerCard.appendChild(taggerHost);
    registerModalWidget(createEntryListTagger(taggerHost, detail.id, {
      apiRequest,
      showToast,
      onListsChanged: (lists) => syncWordListSelects(lists),
    }));

    const speechHost = el('div', { className: 'modal-speech-box hidden' });
    headerCard.appendChild(speechHost);
    container.appendChild(headerCard);

    const notesHost = el('div', { className: 'modal-notes-slot' });
    registerModalWidget(createNotesWidget(notesHost, detail.id, {
      apiRequest,
      showToast,
      compact: false,
    }));
    container.appendChild(notesHost);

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
              audioClipKey: reading.audioClipKey || null,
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
        el('div', { className: 'char-breakdown-list' }, detail.characters.map((ch) => {
          const etyCard = buildEtymologyCard(el, ch, {
            onComponentClick: (comp) => componentExplorer.openComponentModal(comp),
          });
          return el('div', {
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
              ch.decomposition
                ? renderIdsDecomposition(ch.decomposition, { prefix: 'IDS: ', className: 'muted' })
                : el('span', { className: 'muted' }, ['']),
            ]),
            componentExplorer.renderComponentPills(ch),
            etyCard,
          ]);
        })),
      ]));

      const compoundHost = el('div', { className: 'card hidden' });
      container.appendChild(compoundHost);
      const primaryChar = detail.characters[0]?.character;
      if (primaryChar) {
        apiRequest(`/api/dictionary/compounds?ch=${encodeURIComponent(primaryChar)}&limit=8`)
          .then((compData) => {
            const merged = [
              ...(Array.isArray(compData?.startsWith) ? compData.startsWith : []),
              ...(Array.isArray(compData?.contains) ? compData.contains : []),
              ...(Array.isArray(compData?.endsWith) ? compData.endsWith : []),
            ];
            const seen = new Set();
            const words = [];
            for (const w of merged) {
              if (!w || seen.has(w.id)) continue;
              seen.add(w.id);
              words.push(w);
              if (words.length >= 12) break;
            }
            if (!words.length) return;
            compoundHost.classList.remove('hidden');
            compoundHost.appendChild(el('strong', {}, [`Compound Words with "${primaryChar}"`]));
            compoundHost.appendChild(el('div', { className: 'char-chip-row compound-chip-row' }, words.map((w) => el('button', {
              type: 'button',
              className: 'btn secondary small',
              lang: 'zh-Hans',
              onClick: () => openEntryDetailModal(w.id),
            }, [`${w.simplified} · ${(w.readings?.[0]?.pinyinTone || '')}`]))));
          })
          .catch(() => {});
      }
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
    openModal('Error', textEl('p', 'muted', err?.message || 'Could not load entry.'));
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
      onClick: () => openLookupSheet(tok, {
        onOpenFull: (word, id) => (id ? openEntryDetailModal(id) : showWordLookupModal(word)),
        onPracticeWrite: (ch) => openCharacterInHandwriting(ch),
        onNotify: showToast,
      }),
    }, [tok]);
  }));

  const speakToggle = createSpeakToggle({
    targetType: 'phrase',
    phraseId: phrase.id ?? null,
    expectedText: phrase.chineseText,
    expectedPinyin: phrase.pinyinTone,
    audioClipKey: phrase.audioClipKey || null,
  }, { scope: opts.scope || 'main', compact: true, label: 'Speak' });

  return el('div', { className: 'card' }, [
    el('div', { className: 'entry-top phrase-card-top' }, [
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
  missedStrokeIndices: new Set(),
  consecutiveMisses: 0,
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
    if (!hwState.activeCharData) {
      return;
    }
    const settings = getCanvasSettings();
    if (settings.writingFidelity === 'rawest' || !settings.liveStrokeRecognition) {
      return;
    }
    if (hwState.mode !== 'guided') {
      return;
    }
    const medians = hwState.activeCharData.medians || [];
    if (strokeIndex >= medians.length) {
      playRejectThud();
      if (typeof hwState.canvas.flashRejectLastStroke === 'function') {
        hwState.canvas.flashRejectLastStroke();
      } else {
        hwState.canvas.rejectLastStroke();
      }
      setHwFeedback('bad', 'All expected strokes for this character are already complete.');
      return;
    }
    const res = matchSingleStrokeClient(points, medians[strokeIndex], 'guided');
    if (res.matched) {
      hwState.consecutiveMisses = 0;
      hwState.canvas.setStrokeStatus(strokeIndex, 'ok');
      playStrokeSnap();
      if (hwState.canvas.getStrokeCount() === hwState.activeCharData.strokeCount) {
        await evaluateFullHandwriting();
      } else {
        setHwFeedback('ok', `Stroke ${strokeIndex + 1} matched. Draw stroke ${strokeIndex + 2}.`);
      }
    } else {
      hwState.consecutiveMisses += 1;
      hwState.missedStrokeIndices.add(strokeIndex);
      playRejectThud();
      if (typeof hwState.canvas.flashRejectLastStroke === 'function') {
        hwState.canvas.flashRejectLastStroke();
      } else {
        hwState.canvas.rejectLastStroke();
      }
      if (hwState.consecutiveMisses >= 3 && typeof hwState.canvas.pulseStrokeHint === 'function') {
        hwState.canvas.pulseStrokeHint(strokeIndex);
        setHwFeedback('bad', `Hint shown for stroke ${strokeIndex + 1}. Follow the pulsed guide.`);
      } else {
        setHwFeedback('bad', `${formatStrokeFailureMessage(strokeIndex, res.reason)} (${hwState.consecutiveMisses}/3 before hint)`);
      }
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
    const isActive = hwState.activeCharData?.character === item.character;
    const tile = el('button', {
      type: 'button',
      className: `char-tile${item.passCount > 0 ? ' passed' : ''}${isActive ? ' active' : ''}`,
      'data-char': item.character,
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
  hwState.missedStrokeIndices.clear();
  hwState.consecutiveMisses = 0;
  try {
    const data = await apiRequest(`/api/handwriting/character?char=${encodeURIComponent(ch)}`);
    hwState.activeCharData = data;
    if (zenStudio.getMode() === 'handwriting') {
      zenStudio.updateProgress({ title: `Writing · ${data.character}` });
    }
    document.getElementById('hw-active-char').textContent = data.character;
    document.getElementById('hw-active-pinyin').textContent = (data.pinyin || []).join(', ');
    const hwWeakEl = document.getElementById('hw-weak-strokes');
    if (hwWeakEl) {
      const weak = Array.isArray(data.weakStrokeIndices) ? data.weakStrokeIndices : [];
      if (weak.length > 0) {
        hwWeakEl.textContent = `Historically tricky: stroke${weak.length === 1 ? '' : 's'} ${weak.map((i) => `#${i + 1}`).join(', ')}`;
        hwWeakEl.classList.remove('hidden');
      } else {
        hwWeakEl.textContent = '';
        hwWeakEl.classList.add('hidden');
      }
    }
    const hwMetaEl = document.getElementById('hw-active-meta');
    if (hwMetaEl) {
      clearNode(hwMetaEl);
      hwMetaEl.appendChild(document.createTextNode(
        `Strokes: ${data.strokeCount} · Radical: ${data.radical || '—'} · `,
      ));
      hwMetaEl.appendChild(renderIdsDecomposition(data.decomposition, { prefix: 'IDS: ' }));
      hwMetaEl.appendChild(document.createTextNode(
        ` · HSK ${data.firstHskLevel ? formatHskLevel(data.firstHskLevel) : 'Ext'}`,
      ));
    }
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
    const hwEtymologySlot = document.getElementById('hw-etymology-panel');
    if (hwEtymologySlot) {
      clearNode(hwEtymologySlot);
      const etyCard = buildEtymologyCard(el, data, {
        onComponentClick: (comp) => componentExplorer.openComponentModal(comp),
      });
      if (etyCard) {
        hwEtymologySlot.appendChild(etyCard);
      }
    }
    componentExplorer.renderWorkspaceConfusables(
      document.getElementById('hw-confusables-panel'),
      data.character,
    );
    document.getElementById('hw-char-input').value = data.character;
    document.querySelectorAll('#hw-char-grid .char-tile[data-char]').forEach((tile) => {
      const isActive = tile.dataset.char === data.character;
      tile.classList.toggle('active', isActive);
      if (isActive && window.innerWidth <= 640) {
        tile.scrollIntoView({ behavior: 'smooth', inline: 'center', block: 'nearest' });
      }
    });

    hwState.canvas.setShowGuide(hwState.mode === 'guided');
    hwState.canvas.setColorByComponent(Boolean(getCanvasSettings().colorByComponent));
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
        missedStrokeIndices: Array.from(hwState.missedStrokeIndices),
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
        feedbackText += ` Advancing to '${nextChar}' in ${(delayMs / 1000).toFixed(1)}s… (tap canvas to pause)`;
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
const hwGridBtn = document.getElementById('hw-grid-btn');
const formatGridLabel = (style) => (style === 'mizige' ? 'Grid: 米' : style === 'tianzige' ? 'Grid: 田' : 'Grid: Off');
hwGridBtn.addEventListener('click', () => {
  const style = hwState.canvas.cycleGrid();
  hwGridBtn.textContent = formatGridLabel(style);
});
const hwColorCompBtn = document.getElementById('hw-color-comp-btn');
const syncHwCanvasControls = () => {
  const settings = getCanvasSettings();
  hwGridBtn.textContent = formatGridLabel(settings.gridStyle);
  hwState.colorByComponent = Boolean(settings.colorByComponent);
  if (hwColorCompBtn) {
    hwColorCompBtn.textContent = hwState.colorByComponent ? 'Color Parts: On' : 'Color Parts: Off';
    hwColorCompBtn.classList.toggle('is-on', hwState.colorByComponent);
    hwColorCompBtn.setAttribute('aria-pressed', hwState.colorByComponent ? 'true' : 'false');
  }
};
if (hwColorCompBtn) {
  hwColorCompBtn.addEventListener('click', () => {
    const nextColor = !getCanvasSettings().colorByComponent;
    updateCanvasSettings({ colorByComponent: nextColor });
  });
}
window.addEventListener('hsk:canvas-settings-changed', syncHwCanvasControls);
syncHwCanvasControls();
const hwPrintSheetBtn = document.getElementById('hw-print-sheet-btn');
if (hwPrintSheetBtn) {
  hwPrintSheetBtn.addEventListener('click', () => {
    const activeChar = hwState.activeCharData?.character;
    if (!activeChar) {
      setHwFeedback('info', 'Select a character first to generate a printable sheet.');
      return;
    }
    openPrintableWorksheetDialog([activeChar], {
      apiRequest,
      title: `Stroke-Order Sheet · ${activeChar}`,
      pageCharacters: hwState.charList.slice(0, 8),
    });
  });
}
const hwZenBtn = document.getElementById('hw-zen-btn');
if (hwZenBtn) {
  hwZenBtn.addEventListener('click', () => enterHandwritingZen());
}
const hwCanvasSettingsBtn = document.getElementById('hw-canvas-settings-btn');
if (hwCanvasSettingsBtn) {
  hwCanvasSettingsBtn.addEventListener('click', () => openCanvasSettingsDialog());
}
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
// FLASHCARDS (SM-2 / FSRS)
// =========================================================================

const srsState = {
  loadedOnce: false,
  queue: [],
  relearnQueue: [],
  index: 0,
  revealed: false,
  cardStartedAt: Date.now(),
  pausedAt: null,
  pausedMs: 0,
  canUndo: false,
  lastReviewedCard: null,
  lastReviewedRating: null,
  writer: null,
  tonePad: null,
  activeNotesWidget: null,
  activeCard: null,
  activeAudioClipKey: null,
  revealCurrentCard: null,
  suggestedRating: null,
  submittingReview: false,
  sessionStats: {
    reviewed: 0,
    correct: 0,
    startedAt: Date.now(),
    promotions: [],
    missedCards: [],
  },
  lastPlanMeta: {
    streakDays: 0,
    streakFreezesAvailable: 0,
  },
  cramMode: false,
  cramSourceLabel: '',
};

const MASTERY_TIER_RANK = {
  seen: 0,
  learning: 1,
  familiar: 2,
  mastered: 3,
};

function resetSessionStats() {
  srsState.sessionStats = {
    reviewed: 0,
    correct: 0,
    startedAt: Date.now(),
    promotions: [],
    missedCards: [],
  };
}

function pauseFlashcardTimer() {
  if (srsState.pausedAt === null) {
    srsState.pausedAt = Date.now();
  }
}

function resumeFlashcardTimer() {
  if (srsState.pausedAt !== null) {
    srsState.pausedMs += Math.max(0, Date.now() - srsState.pausedAt);
    srsState.pausedAt = null;
  }
}

document.addEventListener('visibilitychange', () => {
  if (document.hidden) {
    pauseFlashcardTimer();
  } else {
    resumeFlashcardTimer();
  }
});
window.addEventListener('blur', pauseFlashcardTimer);
window.addEventListener('focus', resumeFlashcardTimer);

async function loadFlashcardSession() {
  audioPlayer.stop();
  disposeSpeechWidgets('main');
  if (srsState.writer) {
    srsState.writer.dispose();
    srsState.writer = null;
  }
  if (srsState.tonePad) {
    srsState.tonePad.dispose();
    srsState.tonePad = null;
  }
  if (srsState.activeNotesWidget) {
    srsState.activeNotesWidget.dispose();
    srsState.activeNotesWidget = null;
  }
  srsState.loadedOnce = true;
  const level = document.getElementById('srs-level').value;
  const cardType = document.getElementById('srs-type').value;
  const listIdVal = document.getElementById('srs-list-filter')?.value || '';
  const leechesOnly = Boolean(document.getElementById('srs-leeches-only')?.checked);

  const params = new URLSearchParams({ level, cardType });
  if (listIdVal) {
    params.set('listId', listIdVal);
  }
  if (leechesOnly) {
    params.set('leechesOnly', 'true');
  }
  let session = await apiRequest(`/api/flashcards/session?${params.toString()}`);
  if (!listIdVal && !leechesOnly && (session.totalEnrolledCount ?? 0) === 0) {
    const autoLevel = Number(level) > 0 ? Number(level) : 1;
    const autoType = cardType === 'all' ? 'recognition' : cardType;
    await apiRequest('/api/flashcards/enroll', {
      method: 'POST',
      body: JSON.stringify({ level: autoLevel, cardType: autoType }),
    });
    session = await apiRequest(`/api/flashcards/session?${params.toString()}`);
  }

  const metaPill = document.getElementById('srs-meta-pill');
  if (metaPill) {
    const schedLabel = session.activeScheduler === 'fsrs' ? 'FSRS-5' : 'SM-2';
    metaPill.textContent = `${schedLabel} · Reviews ${session.reviewsDoneToday ?? 0}/${session.dailyReviewLimit ?? 100} · New ${session.newStudiedToday ?? 0}/${session.dailyNewLimit ?? 20}`;
  }

  const counts = document.getElementById('srs-counts');
  clearNode(counts);
  counts.appendChild(el('span', { className: 'pill' }, [`Due: ${session.dueNowCount}`]));
  counts.appendChild(el('span', { className: 'pill' }, [`New: ${session.newAvailableCount}`]));
  counts.appendChild(el('span', { className: 'pill' }, [`Enrolled: ${session.totalEnrolledCount}`]));
  if (session.leechCount > 0) {
    counts.appendChild(el('span', { className: 'pill leech-pill' }, [`Leeches: ${session.leechCount}`]));
  }
  if (session.suspendedCount > 0) {
    counts.appendChild(el('span', { className: 'pill suspended-pill' }, [`Suspended: ${session.suspendedCount}`]));
  }
  if (session.buriedCount > 0) {
    counts.appendChild(el('span', { className: 'pill buried-pill' }, [`Buried: ${session.buriedCount}`]));
  }

  const mobileSummary = document.getElementById('srs-mobile-summary');
  if (mobileSummary) {
    const levelLabel = level === '0' ? 'All L1–9' : `HSK ${formatHskLevel(level)}`;
    const typeSelect = document.getElementById('srs-type');
    const shortType = typeSelect?.value === 'all'
      ? 'All'
      : (typeSelect?.selectedOptions?.[0]?.textContent?.split('(')[0]?.trim() || cardType);
    mobileSummary.textContent = `${levelLabel} · ${shortType}`;
  }
  const mobileDue = document.getElementById('srs-mobile-due');
  if (mobileDue) {
    mobileDue.textContent = `Due: ${session.dueNowCount ?? 0}`;
  }
  if (window.innerWidth <= 640) {
    const srsToolbar = document.getElementById('srs-toolbar');
    const srsFilterBtn = document.getElementById('srs-mobile-filter-btn');
    if (srsToolbar) {
      srsToolbar.classList.remove('is-open');
    }
    if (srsFilterBtn) {
      srsFilterBtn.setAttribute('aria-expanded', 'false');
    }
  }

  srsState.queue = session.cards || [];
  srsState.relearnQueue = [];
  srsState.index = 0;
  srsState.revealed = false;
  srsState.activeCard = null;
  srsState.cramMode = false;
  srsState.cramSourceLabel = '';
  resetSessionStats();
  srsState.activeAudioClipKey = null;
  srsState.revealCurrentCard = null;
  renderCurrentFlashcard();
}

async function startCramSession({
  level = 0,
  lessonId = null,
  listId = null,
  cardType = 'recognition',
  limit = 25,
  sourceLabel = '',
} = {}) {
  audioPlayer.stop();
  disposeSpeechWidgets('main');
  if (srsState.writer) {
    srsState.writer.dispose();
    srsState.writer = null;
  }
  if (srsState.tonePad) {
    srsState.tonePad.dispose();
    srsState.tonePad = null;
  }
  if (srsState.activeNotesWidget) {
    srsState.activeNotesWidget.dispose();
    srsState.activeNotesWidget = null;
  }
  const safeType = (!cardType || cardType === 'all') ? 'recognition' : cardType;
  const params = new URLSearchParams({ cardType: safeType, limit: String(limit) });
  if (lessonId != null) params.set('lessonId', String(lessonId));
  else if (listId != null) params.set('listId', String(listId));
  else params.set('level', String(level || 0));

  try {
    const res = await apiRequest(`/api/flashcards/cram?${params.toString()}`);
    srsState.loadedOnce = true;
    srsState.queue = Array.isArray(res.cards) ? res.cards : [];
    srsState.relearnQueue = [];
    srsState.index = 0;
    srsState.revealed = false;
    srsState.activeCard = null;
    srsState.canUndo = false;
    srsState.cramMode = true;
    srsState.cramSourceLabel = res.sourceLabel || sourceLabel || 'Cram';
    resetSessionStats();
    srsState.activeAudioClipKey = null;
    srsState.revealCurrentCard = null;

    const metaPill = document.getElementById('srs-meta-pill');
    if (metaPill) {
      metaPill.textContent = `Cram · ${srsState.cramSourceLabel} (SRS unchanged)`;
    }
    const counts = document.getElementById('srs-counts');
    if (counts) {
      clearNode(counts);
      counts.appendChild(el('span', { className: 'pill cram-mode-pill' }, [
        `Cram: ${srsState.queue.length} cards`,
      ]));
    }
    switchTab('studio', { studioView: 'flashcards' });
    renderCurrentFlashcard();
  } catch (err) {
    showToast(err?.message || 'Could not start Cram Mode.', 'error');
  }
}

async function renderCurrentFlashcard() {
  audioPlayer.stop();
  disposeSpeechWidgets('main');
  if (srsState.writer) {
    srsState.writer.dispose();
    srsState.writer = null;
  }
  if (srsState.activeNotesWidget) {
    srsState.activeNotesWidget.dispose();
    srsState.activeNotesWidget = null;
  }
  const stage = document.getElementById('srs-stage');
  clearNode(stage);

  if (zenStudio.getMode() === 'flashcards') {
    zenStudio.updateProgress({
      current: Math.min(srsState.index + 1, srsState.queue.length),
      total: srsState.queue.length,
    });
  }

  if (srsState.index >= srsState.queue.length) {
    srsState.activeCard = null;
    srsState.activeAudioClipKey = null;
    srsState.revealCurrentCard = null;
    if (srsState.relearnQueue.length > 0) {
      const relearnCount = srsState.relearnQueue.length;
      stage.appendChild(el('div', { className: 'card flashcard' }, [
        el('div', { className: 'pill-row' }, [
          el('span', { className: 'pill relearn-pill' }, [`Relearning (${relearnCount})`]),
        ]),
        el('h2', {}, ['Finish Your Relearning Cards']),
        el('p', { className: 'muted' }, [
          `You have ${relearnCount} missed card${relearnCount === 1 ? '' : 's'} queued for same-session relearning.`,
        ]),
        el('div', { className: 'toolbar-actions' }, [
          el('button', {
            type: 'button',
            className: 'btn primary',
            onClick: () => {
              const dueAgain = srsState.relearnQueue.splice(0);
              srsState.queue = dueAgain;
              srsState.index = 0;
              srsState.revealed = false;
              renderCurrentFlashcard();
            },
          }, [`Review Relearning Cards Now (${relearnCount})`]),
          srsState.canUndo
            ? el('button', {
              type: 'button',
              className: 'btn secondary',
              onClick: undoLastFlashcardReview,
            }, ['↶ Undo Last Review'])
            : null,
          el('button', {
            type: 'button',
            className: 'btn secondary',
            onClick: loadFlashcardSession,
          }, ['Load More Cards']),
        ]),
      ]));
      return;
    }
    if (srsState.sessionStats.reviewed > 0) {
      stage.appendChild(renderSessionSummaryCard(el, {
        stats: srsState.sessionStats,
        streakDays: srsState.lastPlanMeta.streakDays,
        streakFreezesAvailable: srsState.lastPlanMeta.streakFreezesAvailable,
        canUndo: srsState.canUndo,
        onUndo: undoLastFlashcardReview,
        onLoadMore: loadFlashcardSession,
        onDrillMissed: (cards) => {
          srsState.queue = cards.slice();
          srsState.relearnQueue = [];
          srsState.index = 0;
          srsState.revealed = false;
          resetSessionStats();
          renderCurrentFlashcard();
        },
      }));
      return;
    }
    stage.appendChild(el('div', { className: 'card flashcard' }, [
      el('h2', {}, ['Session Complete!']),
      el('p', { className: 'muted' }, ['All queued cards for this session are finished.']),
      el('div', { className: 'toolbar-actions' }, [
        srsState.canUndo
          ? el('button', {
            type: 'button',
            className: 'btn secondary',
            onClick: undoLastFlashcardReview,
          }, ['↶ Undo Last Review'])
          : null,
        el('button', { className: 'btn primary', onClick: loadFlashcardSession }, ['Load More Cards']),
      ]),
    ]));
    return;
  }

  const card = srsState.queue[srsState.index];
  srsState.activeCard = card;
  srsState.cardStartedAt = Date.now();
  srsState.pausedAt = document.hidden ? Date.now() : null;
  srsState.pausedMs = 0;
  srsState.suggestedRating = null;

  const primaryReading = card.readings[0] || { pinyinTone: '', fullDefinition: '' };
  srsState.activeAudioClipKey = primaryReading.audioClipKey || null;

  const tierKey = String(card.wordMasteryTier || 'seen').toLowerCase();
  const headerBadges = el('div', { className: 'flashcard-header-badges' }, [
    hskBadge(card.hskLevel),
    srsState.cramMode
      ? el('span', { className: 'pill cram-mode-pill' }, ['Cram Mode · Schedule Unchanged'])
      : el('span', { className: `pill tier-pill tier-${tierKey}` }, [formatMasteryTier(tierKey)]),
    !srsState.cramMode && card.leech
      ? el('span', { className: 'pill leech-pill' }, [`Leech · ${card.lapses} lapses`])
      : null,
    !srsState.cramMode && srsState.relearnQueue.length > 0
      ? el('span', { className: 'pill relearn-pill' }, [`Relearning (${srsState.relearnQueue.length})`])
      : null,
  ]);

  const wrapper = el('div', { className: 'card flashcard' }, [
    el('div', { className: 'entry-top' }, [
      headerBadges,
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
    wrapper.appendChild(el('div', { className: 'flashcard-front', lang: 'zh-Hans' }, [
      renderToneColoredText(card.simplified, primaryReading.pinyinTone),
    ]));
    const frontAudio = createAudioControls(el, primaryReading.audioClipKey, {
      label: `Play ${card.simplified}`,
    });
    if (frontAudio) {
      wrapper.appendChild(el('div', { className: 'audio-prompt-box' }, [frontAudio]));
    }
  } else if (card.cardType === 'cloze') {
    const mined = card.minedContext && card.minedContext.sentenceZh ? card.minedContext : null;
    const fallbackPhrase = card.phrases && card.phrases[0] ? card.phrases[0] : null;
    const sentenceZh = mined ? mined.sentenceZh : (fallbackPhrase ? fallbackPhrase.chineseText : card.simplified);
    const sentenceEn = mined ? mined.sentenceEn : (fallbackPhrase ? fallbackPhrase.englishTranslation : primaryReading.fullDefinition);
    const clozeAudioKey = (mined && mined.audioClipKey) || (fallbackPhrase && fallbackPhrase.audioClipKey) || null;
    const sourceBadgeText = mined
      ? `1T Context${mined.sourceTitle ? ` · ${mined.sourceTitle}` : ''}`
      : 'Sentence Cloze';

    wrapper.appendChild(el('div', { className: 'pill-row cloze-meta-row' }, [
      el('span', { className: 'pill reader-i1-pill' }, [sourceBadgeText]),
    ]));
    wrapper.appendChild(el('div', { className: 'flashcard-prompt cloze-sentence', lang: 'zh-Hans' },
      buildSentenceNodes(sentenceZh, card.simplified, 'blank')));
    if (clozeAudioKey) {
      const clozeAudio = createAudioControls(el, clozeAudioKey, {
        label: 'Play context sentence audio',
      });
      if (clozeAudio) {
        wrapper.appendChild(el('div', { className: 'audio-prompt-box' }, [clozeAudio]));
      }
    }
    if (sentenceEn) {
      const hintText = el('p', { className: 'muted cloze-hint-text hidden' }, [sentenceEn]);
      const hintBtn = el('button', {
        type: 'button',
        className: 'btn secondary small',
        onClick: () => {
          const hidden = hintText.classList.toggle('hidden');
          hintBtn.textContent = hidden ? 'Show English Hint' : 'Hide English Hint';
        },
      }, ['Show English Hint']);
      wrapper.appendChild(el('div', { className: 'cloze-hint-box' }, [hintBtn, hintText]));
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
    wrapper.appendChild(el('div', { className: 'muted', lang: 'zh-Hans' }, [
      `听写 Dictation · Write all ${charCount} character${charCount === 1 ? '' : 's'} freehand in strict stroke order`,
    ]));
  } else if (card.cardType === 'speaking') {
    wrapper.appendChild(el('div', { className: 'flashcard-front', lang: 'zh-Hans' }, [
      renderToneColoredText(card.simplified, primaryReading.pinyinTone),
    ]));
    wrapper.appendChild(el('div', { className: 'pinyin-lg' }, [renderToneColoredPinyin(primaryReading.pinyinTone)]));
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
      audioClipKey: primaryReading.audioClipKey || null,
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
        suggestionBanner.textContent = `Score ${pct}% — suggested rating: ${recLabel}`;
        updateSuggestedHighlight();
      },
    });
    registerSpeechWidget('main', widget);
    wrapper.appendChild(widget.element);
    wrapper.appendChild(suggestionBanner);
  } else if (card.cardType === 'tone_draw') {
    // Dedicated Tone-Drawing Canvas mounts below after revealCard is initialized (no tones leaked on front).
  } else {
    wrapper.appendChild(el('div', { className: 'flashcard-prompt' }, [primaryReading.fullDefinition]));
    wrapper.appendChild(el('div', { className: 'pinyin-lg' }, [renderToneColoredPinyin(primaryReading.pinyinTone)]));
  }

  const revealRow = el('div', { className: 'flashcard-reveal-row' });
  const backHost = el('div', { className: 'flashcard-back-host' });

  const renderBackContent = () => {
    clearNode(backHost);
    if (srsState.activeNotesWidget) {
      srsState.activeNotesWidget.dispose();
      srsState.activeNotesWidget = null;
    }
    backHost.appendChild(el('hr', { className: 'flashcard-divider' }));
    if (card.cardType !== 'recognition' && card.cardType !== 'speaking') {
      backHost.appendChild(el('div', { className: 'flashcard-front', lang: 'zh-Hans' }, [
        renderToneColoredText(card.simplified, primaryReading.pinyinTone),
      ]));
    }
    for (const r of card.readings) {
      backHost.appendChild(el('p', { className: 'reading-audio-row' }, [
        el('span', { className: 'pinyin-text' }, [renderToneColoredPinyin(r.pinyinTone)]),
        ` — ${r.fullDefinition}`,
        createAudioControls(el, r.audioClipKey, {
          label: `Play ${card.simplified} (${r.pinyinTone})`,
        }),
      ]));
    }
    if (card.minedContext && card.minedContext.sentenceZh) {
      const m = card.minedContext;
      backHost.appendChild(el('div', { className: 'stat-box flashcard-phrase-box mined-context-box' }, [
        el('div', { className: 'entry-top' }, [
          el('span', { className: 'pill reader-i1-pill' }, [
            m.sourceTitle ? `Mined from: ${m.sourceTitle}` : '1T Mined Context',
          ]),
          m.audioClipKey
            ? createAudioControls(el, m.audioClipKey, { label: `Play sentence ${m.sentenceZh}` })
            : null,
        ]),
        el('div', { className: 'mined-sentence-zh', lang: 'zh-Hans' },
          buildSentenceNodes(m.sentenceZh, card.simplified, 'highlight')),
        m.sentencePinyin
          ? el('div', { className: 'pinyin-text' }, [renderToneColoredPinyin(m.sentencePinyin)])
          : null,
        m.sentenceEn
          ? el('div', { className: 'muted' }, [m.sentenceEn])
          : null,
      ]));
    } else if (card.phrases?.length) {
      const p = card.phrases[0];
      backHost.appendChild(el('div', { className: 'stat-box flashcard-phrase-box' }, [
        el('div', { className: 'entry-top' }, [
          el('div', { className: 'token-row' }, (p.tokens || []).map((t) => el('button', {
            className: 'word-token',
            lang: 'zh-Hans',
            onClick: () => openLookupSheet(t, {
              minedContext: {
                sentenceZh: p.chineseText,
                sentencePinyin: p.pinyinTone || null,
                sentenceEn: p.englishTranslation || null,
                audioClipKey: p.audioClipKey || null,
                sourceTitle: 'Example Phrase',
              },
              onOpenFull: (word, id) => (id ? openEntryDetailModal(id) : showWordLookupModal(word)),
              onPracticeWrite: (ch) => openCharacterInHandwriting(ch),
              onNotify: showToast,
            }),
          }, [t]))),
          createAudioControls(el, p.audioClipKey, {
            label: `Play phrase ${p.chineseText}`,
          }),
        ]),
        el('div', { className: 'pinyin-text' }, [renderToneColoredPinyin(p.pinyinTone)]),
        el('div', { className: 'muted' }, [p.englishTranslation]),
      ]));
    }

    if (card.entryId) {
      const backNotesHost = el('div', { className: 'flashcard-notes-slot' });
      const noteDisclosure = el('details', { className: 'flashcard-note-disclosure' }, [
        el('summary', { className: 'flashcard-note-summary' }, ['Personal Note']),
        backNotesHost,
      ]);
      srsState.activeNotesWidget = createNotesWidget(backNotesHost, card.entryId, {
        apiRequest,
        showToast,
        compact: true,
      });
      apiRequest(`/api/notes/entry/${encodeURIComponent(card.entryId)}`)
        .then((note) => {
          if (note && note.exists && note.noteText && String(note.noteText).trim().length > 0) {
            noteDisclosure.open = true;
          }
        })
        .catch(() => {});
      backHost.appendChild(noteDisclosure);
    }

    const previews = card.intervalPreviews || {};
    const ratingButton = (rating, label, cls) => {
      const preview = previews[String(rating)] || previews[rating] || '';
      return el('button', {
        type: 'button',
        className: `btn ${cls}${srsState.suggestedRating === rating ? ' suggested-rating' : ''}`,
        'data-rating': String(rating),
        onClick: () => submitCardReview(card.cardId, rating),
      }, [
        el('span', { className: 'rating-label' }, [label]),
        preview ? el('span', { className: 'rating-interval' }, [String(preview)]) : null,
      ]);
    };

    if (srsState.cramMode) {
      backHost.appendChild(el('div', { className: 'rating-row cram-rating-row' }, [
        el('button', {
          type: 'button',
          className: 'btn hard',
          onClick: () => {
            srsState.sessionStats.reviewed += 1;
            const exists = srsState.sessionStats.missedCards.some(
              (c) => Number(c.entryId) === Number(card.entryId),
            );
            if (!exists) {
              srsState.sessionStats.missedCards.push(card);
            }
            srsState.queue.push({ ...card, state: 'relearning' });
            srsState.index += 1;
            srsState.revealed = false;
            renderCurrentFlashcard();
          },
        }, [el('span', { className: 'rating-label' }, ['Still Learning (Re-queue)'])]),
        el('button', {
          type: 'button',
          className: 'btn good',
          onClick: () => {
            srsState.sessionStats.reviewed += 1;
            srsState.sessionStats.correct += 1;
            srsState.index += 1;
            srsState.revealed = false;
            renderCurrentFlashcard();
          },
        }, [el('span', { className: 'rating-label' }, ['Got It'])]),
      ]));
      return;
    }

    backHost.appendChild(el('div', { className: 'rating-row' }, [
      ratingButton(1, 'Again', 'again'),
      ratingButton(2, 'Hard', 'hard'),
      ratingButton(3, 'Good', 'good'),
      ratingButton(4, 'Easy', 'easy'),
    ]));
  };

  const revealCard = () => {
    if (srsState.revealed) return;
    srsState.revealed = true;
    revealRow.classList.add('hidden');
    if (srsState.writer?.revealAll) {
      srsState.writer.revealAll();
    }
    if (srsState.tonePad?.revealAll) {
      srsState.tonePad.revealAll();
    }
    renderBackContent();
  };
  srsState.revealCurrentCard = revealCard;

  // Dedicated Tone-Drawing Canvas card (Skritter-style tones 1..5 with sandhi awareness)
  if (card.cardType === 'tone_draw') {
    const toneSuggestionBanner = el('div', { className: 'feedback-banner tone-suggestion-banner hidden' });
    const promptHeader = el('div', { className: 'flashcard-front tone-draw-front', lang: 'zh-Hans' }, [card.simplified]);
    const meaningHint = el('div', { className: 'muted tone-draw-meaning' }, [primaryReading.fullDefinition]);
    const tonePad = createToneDrawPad(el, {
      simplified: card.simplified,
      pinyinTone: primaryReading.pinyinTone || '',
      pinyinNumbered: primaryReading.pinyinNumbered || '',
      onProgressChange: (summary) => {
        const labels = { 1: 'Again', 2: 'Hard', 3: 'Good', 4: 'Easy' };
        srsState.suggestedRating = summary.suggestedRating;
        if (summary.allPassed) {
          toneSuggestionBanner.className = 'feedback-banner tone-suggestion-banner ok';
          toneSuggestionBanner.textContent =
            `All ${summary.totalCount} tone${summary.totalCount === 1 ? '' : 's'} matched (${summary.wrongCount} miss${summary.wrongCount === 1 ? '' : 'es'}) — suggested rating: ${labels[summary.suggestedRating]}`;
        } else {
          toneSuggestionBanner.className = 'feedback-banner tone-suggestion-banner info';
          toneSuggestionBanner.textContent =
            `${summary.passedCount}/${summary.totalCount} tones matched so far — suggested rating: ${labels[summary.suggestedRating]}`;
        }
        updateSuggestedHighlight();
      },
      onComplete: () => {
        revealCard();
      },
    });
    srsState.tonePad = tonePad;
    wrapper.appendChild(promptHeader);
    wrapper.appendChild(meaningHint);
    wrapper.appendChild(tonePad.element);
    wrapper.appendChild(toneSuggestionBanner);
  }

  // Multi-character sequential freehand writer for handwriting, recall, and dictation cards
  if (card.cardType === 'handwriting' || card.cardType === 'recall' || card.cardType === 'dictation') {
    const chars = card.characters || [];
    if (chars.length > 0) {
      const writingSentence = card.minedContext?.sentenceZh
        || (card.phrases && card.phrases[0] ? card.phrases[0].chineseText : '');
      const writingClozeContext = writingSentence
        ? {
          sentenceZh: writingSentence,
          targetWord: card.simplified,
          sentenceEn: card.minedContext?.sentenceEn || (card.phrases && card.phrases[0] ? card.phrases[0].englishTranslation : ''),
        }
        : null;
      const writingSuggestionBanner = el('div', { className: 'feedback-banner writing-suggestion-banner hidden' });
      const writer = createMultiCharWriter(el, {
        mode: 'verify',
        characters: chars,
        maskCharacters: true,
        compact: true,
        clozeContext: writingClozeContext,
        onProgressChange: (summary) => {
          const labels = { 1: 'Again', 2: 'Hard', 3: 'Good', 4: 'Easy' };
          const recRating = summary.suggestedRating || (summary.allPassed ? 3 : 2);
          const recLabel = labels[recRating] || 'Good';
          srsState.suggestedRating = recRating;
          if (summary.allPassed) {
            const avgPct = Math.round(summary.averageScore * 100);
            const missNote = summary.totalWrongStrokes > 0
              ? ` · ${summary.totalWrongStrokes} stroke miss${summary.totalWrongStrokes === 1 ? '' : 'es'}`
              : ' · clean';
            writingSuggestionBanner.className = 'feedback-banner writing-suggestion-banner ok';
            writingSuggestionBanner.textContent =
              `All ${summary.totalCount}/${summary.totalCount} chars passed (Avg ${avgPct}%${missNote}) — suggested rating: ${recLabel}`;
          } else if (summary.anyFailed) {
            writingSuggestionBanner.className = 'feedback-banner writing-suggestion-banner info';
            writingSuggestionBanner.textContent =
              `${summary.passedCount}/${summary.totalCount} chars passed so far — suggested rating: ${recLabel}`;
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
    if (srsState.tonePad?.revealAll) {
      srsState.tonePad.revealAll();
    }
    renderBackContent();
  }
  wrapper.appendChild(backHost);

  const undoBtn = el('button', {
    type: 'button',
    className: 'btn secondary small',
    disabled: !srsState.canUndo,
    onClick: undoLastFlashcardReview,
  }, ['↶ Undo']);

  const buryBtn = el('button', {
    type: 'button',
    className: 'btn secondary small',
    onClick: async () => {
      buryBtn.disabled = true;
      suspendBtn.disabled = true;
      try {
        await srsControlsController.buryCard(card.cardId);
        srsState.index += 1;
        srsState.revealed = false;
        renderCurrentFlashcard();
      } catch {
        buryBtn.disabled = false;
        suspendBtn.disabled = false;
      }
    },
  }, ['Bury until tomorrow']);

  const suspendBtn = el('button', {
    type: 'button',
    className: 'btn secondary small',
    onClick: async () => {
      buryBtn.disabled = true;
      suspendBtn.disabled = true;
      try {
        await srsControlsController.suspendCard(card.cardId, true);
        srsState.index += 1;
        srsState.revealed = false;
        renderCurrentFlashcard();
      } catch {
        buryBtn.disabled = false;
        suspendBtn.disabled = false;
      }
    },
  }, ['Suspend']);

  if (srsState.cramMode) {
    wrapper.appendChild(el('div', { className: 'flashcard-card-actions' }, [
      el('button', {
        type: 'button',
        className: 'btn secondary small',
        onClick: () => loadFlashcardSession(),
      }, ['Exit Cram']),
    ]));
  } else {
    wrapper.appendChild(el('div', { className: 'flashcard-card-actions' }, [
      undoBtn,
      buryBtn,
      suspendBtn,
    ]));
  }

  stage.appendChild(wrapper);
}

async function undoLastFlashcardReview() {
  if (srsState.submittingReview || !srsState.canUndo) return;
  srsState.submittingReview = true;
  try {
    const res = await apiRequest('/api/flashcards/review/undo', {
      method: 'POST',
    });
    if (!res || res.cardId == null) {
      srsState.canUndo = false;
      showToast('Nothing to undo.', 'info');
      renderCurrentFlashcard();
      return;
    }
    const restoredCard = srsState.lastReviewedCard;
    const undoneRating = srsState.lastReviewedRating;
    srsState.canUndo = false;
    srsState.lastReviewedCard = null;
    srsState.lastReviewedRating = null;
    if (srsState.sessionStats.reviewed > 0) {
      srsState.sessionStats.reviewed -= 1;
    }
    if (undoneRating != null && undoneRating >= 3 && srsState.sessionStats.correct > 0) {
      srsState.sessionStats.correct -= 1;
    }
    if (restoredCard && undoneRating === 1) {
      srsState.sessionStats.missedCards = srsState.sessionStats.missedCards.filter(
        (c) => c.cardId !== restoredCard.cardId,
      );
    }
    if (restoredCard) {
      srsState.relearnQueue = srsState.relearnQueue.filter((c) => c.cardId !== restoredCard.cardId);
      const insertAt = Math.max(0, srsState.index - 1);
      if (srsState.queue[insertAt]?.cardId !== restoredCard.cardId) {
        srsState.queue.splice(insertAt, 0, restoredCard);
      }
      srsState.index = insertAt;
    } else if (srsState.index > 0) {
      srsState.index -= 1;
    }
    srsState.revealed = false;
    showToast(
      res.siblingsUnburied > 0
        ? `Undid last review and restored ${res.siblingsUnburied} buried sibling(s).`
        : 'Undid last review.',
      'ok',
    );
    renderCurrentFlashcard();
  } catch (err) {
    const msg = String(err?.message || '');
    if (err?.status === 404 || msg.includes('404')) {
      srsState.canUndo = false;
      showToast('Nothing to undo.', 'info');
      renderCurrentFlashcard();
    } else {
      showToast(msg || 'Could not undo review.', 'error');
    }
  } finally {
    srsState.submittingReview = false;
  }
}

async function submitCardReview(cardId, rating) {
  if (srsState.submittingReview) return;
  srsState.submittingReview = true;
  try {
    if (srsState.writer) {
      srsState.writer.dispose();
      srsState.writer = null;
    }
    if (srsState.tonePad) {
      srsState.tonePad.dispose();
      srsState.tonePad = null;
    }
    if (srsState.activeNotesWidget) {
      srsState.activeNotesWidget.dispose();
      srsState.activeNotesWidget = null;
    }
    const reviewedCard = srsState.queue[srsState.index];
    resumeFlashcardTimer();
    const activeMs = Date.now() - srsState.cardStartedAt - srsState.pausedMs;
    const responseTimeMs = Math.min(600000, Math.max(0, activeMs));
    const reviewRes = await apiRequest('/api/flashcards/review', {
      method: 'POST',
      body: JSON.stringify({ cardId, rating, responseTimeMs }),
    });

    if (reviewedCard) {
      srsState.lastReviewedCard = reviewedCard;
      srsState.lastReviewedRating = rating;
      srsState.canUndo = true;
      srsState.sessionStats.reviewed += 1;
      if (rating >= 3) {
        srsState.sessionStats.correct += 1;
      }
      if (rating === 1) {
        const exists = srsState.sessionStats.missedCards.some(
          (c) => Number(c.cardId) === Number(reviewedCard.cardId),
        );
        if (!exists) {
          srsState.sessionStats.missedCards.push(reviewedCard);
        }
      }
      const nextTier = reviewRes?.wordMasteryTier;
      const prevTier = reviewedCard.wordMasteryTier;
      if (
        nextTier
        && prevTier
        && (MASTERY_TIER_RANK[nextTier] ?? -1) > (MASTERY_TIER_RANK[prevTier] ?? -1)
      ) {
        const alreadyLogged = srsState.sessionStats.promotions.some(
          (p) => p.simplified === reviewedCard.simplified,
        );
        if (!alreadyLogged) {
          srsState.sessionStats.promotions.push({
            simplified: reviewedCard.simplified,
            fromTier: prevTier,
            toTier: nextTier,
          });
        }
      }
    }

    if (reviewRes && reviewRes.siblingsBuried > 0 && reviewedCard) {
      const targetEntryId = reviewedCard.entryId;
      const buriedIdList = Array.isArray(reviewRes.buriedCardIds) ? reviewRes.buriedCardIds : [];
      const buriedSet = new Set(buriedIdList.map((id) => Number(id)));
      const head = srsState.queue.slice(0, srsState.index + 1);
      const shouldKeep = (c) => (buriedSet.size > 0
        ? !buriedSet.has(Number(c.cardId))
        : (c.entryId !== targetEntryId || c.cardId === cardId));
      const tail = srsState.queue.slice(srsState.index + 1).filter(shouldKeep);
      srsState.queue = head.concat(tail);
      srsState.relearnQueue = srsState.relearnQueue.filter(shouldKeep);
    }

    if (reviewRes && Number(reviewRes.crossSkillNudged || 0) > 0) {
      const nudged = Number(reviewRes.crossSkillNudged);
      showToast(`Cross-skill boost nudged ${nudged} sibling facet${nudged === 1 ? '' : 's'}.`, 'info');
    }

    if (rating === 1 && reviewedCard) {
      const remaining = srsState.queue.length - (srsState.index + 1);
      const relearnCard = { ...reviewedCard, state: 'relearning' };
      if (remaining >= 3) {
        const insertAt = Math.min(srsState.queue.length, srsState.index + 4);
        srsState.queue.splice(insertAt, 0, relearnCard);
      } else {
        srsState.relearnQueue.push(relearnCard);
      }
      showToast('Queued for relearning in this session.', 'info');
    }

    srsState.index += 1;
    srsState.revealed = false;
    renderCurrentFlashcard();
  } catch (err) {
    showToast(err.message || 'Could not record review.', 'error');
  } finally {
    srsState.submittingReview = false;
  }
}

document.getElementById('srs-refresh-btn').addEventListener('click', loadFlashcardSession);
document.getElementById('srs-cram-btn')?.addEventListener('click', () => {
  const level = Number(document.getElementById('srs-level')?.value || 0);
  const listVal = document.getElementById('srs-list-filter')?.value || '';
  const listId = listVal ? Number(listVal) : null;
  const cardType = document.getElementById('srs-type')?.value || 'recognition';
  startCramSession({ level, listId, cardType });
});
document.getElementById('srs-mobile-refresh-btn')?.addEventListener('click', loadFlashcardSession);
document.getElementById('srs-mobile-filter-btn')?.addEventListener('click', (ev) => {
  const srsToolbar = document.getElementById('srs-toolbar');
  if (!srsToolbar) return;
  const open = srsToolbar.classList.toggle('is-open');
  ev.currentTarget.setAttribute('aria-expanded', open ? 'true' : 'false');
});
document.getElementById('srs-list-filter')?.addEventListener('change', loadFlashcardSession);
document.getElementById('srs-leeches-only')?.addEventListener('change', loadFlashcardSession);
document.getElementById('srs-settings-btn')?.addEventListener('click', () => {
  srsControlsController.openSettingsModal();
});
document.getElementById('srs-zen-btn')?.addEventListener('click', () => {
  enterFlashcardsZen();
});
document.getElementById('srs-manage-btn')?.addEventListener('click', () => {
  srsControlsController.openManageModal('leeches');
});
document.getElementById('srs-enroll-btn').addEventListener('click', async () => {
  const listIdVal = document.getElementById('srs-list-filter')?.value || '';
  const levelVal = Number(document.getElementById('srs-level').value) || 1;
  const typeVal = document.getElementById('srs-type').value;
  const cardType = typeVal === 'all' ? 'recognition' : typeVal;
  const payload = listIdVal
    ? { listId: Number(listIdVal), cardType }
    : { level: levelVal, cardType };
  try {
    const res = await apiRequest('/api/flashcards/enroll', {
      method: 'POST',
      body: JSON.stringify(payload),
    });
    await loadFlashcardSession();
    const scopeLabel = listIdVal
      ? 'selected custom word list'
      : `HSK Level ${formatHskLevel(levelVal)}`;
    openModal('Deck Enrolled', el('p', {}, [
      `Added ${res.enrolledCount} new ${cardType} cards for ${scopeLabel} (Total in deck: ${res.totalCardsForScope}).`,
    ]));
  } catch (err) {
    showToast(err.message || 'Could not enroll flashcards.', 'error');
  }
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
    const badges = [hskBadge(entry.hskLevel)];
    if (entry.enrolledInSrs) {
      badges.push(el('span', { className: 'pill badge-srs' }, ['In SRS']));
    }
    const posText = Array.isArray(entry.posTags) && entry.posTags.length > 0
      ? entry.posTags[0]
      : (typeof entry.posTags === 'string' && entry.posTags.trim() ? entry.posTags.split(/[,;/]/)[0].trim() : '');
    if (posText) {
      badges.push(el('span', { className: 'pill dict-pos-pill' }, [posText]));
    }
    const quickEnrollBtn = el('button', {
      type: 'button',
      className: 'btn secondary small dict-quick-enroll',
      disabled: Boolean(entry.enrolledInSrs),
      onClick: async (ev) => {
        ev.stopPropagation();
        quickEnrollBtn.disabled = true;
        try {
          await enrollEntry(entry.id, 'recognition');
          entry.enrolledInSrs = true;
          quickEnrollBtn.textContent = 'Enrolled';
          showToast(`Added "${entry.simplified}" to Flashcards.`, 'ok');
        } catch (err) {
          quickEnrollBtn.disabled = false;
          showToast(err.message || 'Could not enroll word.', 'error');
        }
      },
    }, [entry.enrolledInSrs ? 'Enrolled' : '+ SRS']);

    const cardChildren = [
      el('div', { className: 'entry-top' }, [
        el('span', { className: 'hanzi-word', lang: 'zh-Hans' }, [
          renderToneColoredText(entry.simplified, primary.pinyinTone),
        ]),
        el('div', { className: 'phrase-meta-actions' }, [
          createAudioControls(el, primary.audioClipKey, {
            showSlow: false,
            compact: true,
            label: `Play ${entry.simplified}`,
          }),
          ...badges,
          quickEnrollBtn,
        ]),
      ]),
      el('div', { className: 'pinyin-text' }, [renderToneColoredPinyin(primary.pinyinTone)]),
      el('div', { className: 'muted' }, [primary.fullDefinition]),
    ];

    if (entry.examplePhrase && entry.examplePhrase.chineseText) {
      const exAudio = createAudioControls(el, entry.examplePhrase.audioClipKey, {
        showSlow: false,
        compact: true,
        label: `Play example ${entry.examplePhrase.chineseText}`,
      });
      cardChildren.push(el('div', { className: 'dict-example-line muted' }, [
        el('span', { className: 'dict-example-cn', lang: 'zh-Hans' }, [entry.examplePhrase.chineseText]),
        entry.examplePhrase.englishTranslation ? ` — ${entry.examplePhrase.englishTranslation}` : '',
        exAudio,
      ]));
    }

    const card = el('div', {
      className: 'card entry-card',
      onClick: () => openEntryDetailModal(entry.id),
    }, cardChildren);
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
  if (e.key === 'Enter') {
    if (e.isComposing || e.keyCode === 229) return;
    e.preventDefault();
    searchDictionary(0);
  }
});
document.getElementById('dict-level').addEventListener('change', () => {
  syncDictFilterBadge();
  searchDictionary(0);
});
document.getElementById('dict-type').addEventListener('change', () => {
  syncDictFilterBadge();
  searchDictionary(0);
});
document.getElementById('dict-cedict').addEventListener('change', () => {
  syncDictFilterBadge();
});
function syncDictFilterBadge() {
  const btn = document.getElementById('dict-filters-toggle-btn');
  if (!btn) return;
  let activeCount = 0;
  if (document.getElementById('dict-level')?.value !== '0') activeCount += 1;
  if (document.getElementById('dict-type')?.value !== 'all') activeCount += 1;
  if (!document.getElementById('dict-cedict')?.checked) activeCount += 1;
  btn.textContent = activeCount > 0 ? `Filters (${activeCount})` : 'Filters';
}
document.getElementById('dict-filters-toggle-btn')?.addEventListener('click', (ev) => {
  const panel = document.getElementById('dict-filters-panel');
  if (!panel) return;
  const open = panel.classList.toggle('is-open');
  ev.currentTarget.setAttribute('aria-expanded', open ? 'true' : 'false');
});
document.getElementById('open-all-notes-btn')?.addEventListener('click', () => {
  dictDrawer.suspendForOverlay();
  openAllNotesModal({
    apiRequest,
    showToast,
    openEntryDetail: (entryId) => openEntryDetailModal(entryId),
  });
});
document.getElementById('open-wordlists-btn')?.addEventListener('click', () => {
  dictDrawer.suspendForOverlay();
  wordListsController.openModal();
});

// =========================================================================
// PHRASES
// =========================================================================

const phraseState = { loadedOnce: false, offset: 0, limit: 15, lastPhrases: [] };

async function searchPhrases(offset = 0) {
  disposeSpeechWidgets('main');
  phraseState.loadedOnce = true;
  phraseState.offset = offset;
  const q = document.getElementById('phrase-query').value.trim();
  const level = document.getElementById('phrase-level').value;

  const data = await apiRequest(
    `/api/phrases?level=${level}&q=${encodeURIComponent(q)}&limit=${phraseState.limit}&offset=${offset}`,
  );
  phraseState.lastPhrases = Array.isArray(data.phrases) ? data.phrases : [];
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
document.getElementById('phrase-commute-btn')?.addEventListener('click', async () => {
  if (!phraseState.lastPhrases.length) {
    await searchPhrases(0).catch(() => {});
  }
  if (!phraseState.lastPhrases.length) {
    showToast('No example phrases loaded for Commute Play yet.', 'info');
    return;
  }
  const tracks = phraseState.lastPhrases.map((p) => ({
    clipKey: p.audioClipKey || null,
    title: p.chineseText || '',
    pinyin: p.pinyin || '',
    translation: p.englishTranslation || '',
  }));
  audioPlayer.playQueue(tracks, 0);
});
document.getElementById('phrase-query').addEventListener('keydown', (e) => {
  if (e.key === 'Enter') {
    if (e.isComposing || e.keyCode === 229) return;
    e.preventDefault();
    searchPhrases(0);
  }
});
document.getElementById('phrase-level').addEventListener('change', () => searchPhrases(0));

// =========================================================================
// PRACTICE QUIZZES
// =========================================================================

const quizState = {
  session: null,
  sessionSource: null,
  currentIndex: 0,
  answers: [],
  activeWriter: null,
  subView: 'standard',
  bannerText: '',
};

function syncPracticeQuizFocus(inProgress) {
  const tab = document.getElementById('tab-practice');
  const bar = document.getElementById('practice-mobile-quiz-bar');
  if (tab) {
    tab.classList.toggle('quiz-in-progress', Boolean(inProgress));
  }
  if (bar) {
    bar.classList.toggle('hidden', !inProgress);
  }
}

function resetQuizStagePrompt(stage) {
  syncPracticeQuizFocus(false);
  if (!stage) return;
  clearNode(stage);
  stage.appendChild(el('p', { className: 'muted' }, [
    'Configure your level and question style above, then tap ',
    el('strong', {}, ['Start Quiz']),
    '.',
  ]));
}

function setPracticeSubView(subView, options = {}) {
  const nextView = subView === 'tone_pairs' || subView === 'mock_exam' ? subView : 'standard';
  if (quizState.subView === 'mock_exam' && nextView !== 'mock_exam' && mockExamController) {
    mockExamController.dispose();
  }
  quizState.subView = nextView;

  const stdBtn = document.getElementById('practice-view-standard-btn');
  const tpBtn = document.getElementById('practice-view-tonepair-btn');
  const mockBtn = document.getElementById('practice-mode-mock-exam');
  const stdToolbar = document.getElementById('practice-standard-toolbar');
  const tpPanel = document.getElementById('tone-pair-trainer-panel');
  const mockRoot = document.getElementById('mock-exam-root');
  const quizStage = document.getElementById('quiz-stage');
  if (!stdBtn || !tpBtn || !stdToolbar || !tpPanel) return;

  const isStd = nextView === 'standard';
  const isTp = nextView === 'tone_pairs';
  const isMock = nextView === 'mock_exam';

  if (isStd && quizState.sessionSource === 'tone_pairs') {
    if (quizState.activeWriter) {
      quizState.activeWriter.dispose();
      quizState.activeWriter = null;
    }
    quizState.session = null;
    quizState.sessionSource = null;
    quizState.currentIndex = 0;
    quizState.answers = [];
    quizState.bannerText = '';
    resetQuizStagePrompt(quizStage);
  }

  stdBtn.className = isStd ? 'btn primary small' : 'btn secondary small';
  tpBtn.className = isTp ? 'btn primary small' : 'btn secondary small';
  if (mockBtn) {
    mockBtn.className = isMock ? 'btn primary small' : 'btn secondary small';
  }

  stdToolbar.classList.toggle('hidden', !isStd);
  tpPanel.classList.toggle('hidden', !isTp);
  if (mockRoot) {
    mockRoot.classList.toggle('hidden', !isMock);
  }
  if (quizStage) {
    const showStage = isStd || (isTp && quizState.sessionSource === 'tone_pairs');
    quizStage.classList.toggle('hidden', !showStage);
  }

  if (isTp) {
    syncPracticeQuizFocus(quizState.sessionSource === 'tone_pairs');
    tonePairController.loadAndRenderMatrix(tpPanel, { compact: false }).catch(() => {});
  } else if (isMock && mockRoot && mockExamController) {
    syncPracticeQuizFocus(false);
    mockExamController.mount(mockRoot, { initialLevel: options.initialLevel });
  } else if (isStd) {
    syncPracticeQuizFocus(quizState.sessionSource === 'standard' && Boolean(quizState.session));
  }
}

function startCustomQuizSession(session, bannerText = '') {
  if (quizState.activeWriter) {
    quizState.activeWriter.dispose();
    quizState.activeWriter = null;
  }
  quizState.session = session;
  quizState.sessionSource = 'tone_pairs';
  quizState.currentIndex = 0;
  quizState.answers = [];
  quizState.bannerText = bannerText;
  const stage = document.getElementById('quiz-stage');
  stage?.classList.remove('hidden');
  syncPracticeQuizFocus(true);
  renderQuizQuestion();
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
  const listIdVal = document.getElementById('quiz-list-filter')?.value || '';
  const payload = { level, mode, count, focusWeak };
  if (listIdVal) {
    payload.listId = Number(listIdVal);
  }

  try {
    const session = await apiRequest('/api/practice/start', {
      method: 'POST',
      body: JSON.stringify(payload),
    });

    quizState.session = session;
    quizState.sessionSource = 'standard';
    quizState.currentIndex = 0;
    quizState.answers = [];
    quizState.bannerText = '';
    document.getElementById('quiz-stage')?.classList.remove('hidden');
    syncPracticeQuizFocus(true);
    zenStudio.enter({
      mode: 'quiz',
      title: 'Practice Quiz',
      current: 1,
      total: session.questions?.length || 0,
    });
    renderQuizQuestion();
  } catch (err) {
    const stage = document.getElementById('quiz-stage');
    if (stage) {
      clearNode(stage);
      stage.appendChild(textEl('div', 'feedback-banner bad', err?.message || 'Could not start quiz.'));
    }
    showToast(err.message || 'Could not start quiz.', 'error');
  }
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

  if (zenStudio.getMode() === 'quiz') {
    zenStudio.updateProgress({
      current: quizState.currentIndex + 1,
      total: questions.length,
    });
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
    && q.questionType !== 'confusable_handwriting'
    && q.questionType !== 'sentence_reorder') {
    promptAttrs.lang = 'zh-Hans';
  }
  stage.appendChild(el('h2', promptAttrs, [q.promptText]));
  if (q.audioClipKey && q.questionType !== 'sentence_reorder' && q.questionType !== 'polyphone') {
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

  if (q.questionType === 'sentence_reorder') {
    const tiles = Array.isArray(q.options) ? q.options : [];
    const placedIndices = [];

    const trayEl = el('div', { className: 'reorder-tray', 'aria-label': 'Assembled sentence' });
    const bankEl = el('div', { className: 'reorder-bank', 'aria-label': 'Available word tiles' });
    const submitBtn = el('button', {
      type: 'button',
      className: 'btn primary',
      disabled: true,
      onClick: () => {
        const assembled = placedIndices.map((idx) => tiles[idx]).join('');
        quizState.answers.push({
          entryId: q.entryId,
          questionType: q.questionType,
          promptText: q.promptText,
          submittedAnswer: assembled,
          strokes: null,
          targetCharacter: null,
          speechAttemptId: null,
          characterStrokes: null,
        });
        quizState.currentIndex += 1;
        renderQuizQuestion();
      },
    }, ['Submit Sentence']);

    const undoBtn = el('button', {
      type: 'button',
      className: 'btn secondary',
      disabled: true,
      onClick: () => {
        if (placedIndices.length > 0) {
          placedIndices.pop();
          renderReorderState();
        }
      },
    }, ['Undo']);

    const clearBtn = el('button', {
      type: 'button',
      className: 'btn secondary',
      disabled: true,
      onClick: () => {
        placedIndices.length = 0;
        renderReorderState();
      },
    }, ['Clear']);

    const renderReorderState = () => {
      clearNode(trayEl);
      clearNode(bankEl);
      const used = new Set(placedIndices);

      if (placedIndices.length === 0) {
        trayEl.appendChild(el('span', { className: 'muted reorder-tray-placeholder' }, [
          'Tap tiles below in order to build the sentence…',
        ]));
      } else {
        placedIndices.forEach((tileIdx, pos) => {
          trayEl.appendChild(el('button', {
            type: 'button',
            className: 'btn reorder-tile reorder-tile-placed',
            lang: 'zh-Hans',
            onClick: () => {
              placedIndices.splice(pos, 1);
              renderReorderState();
            },
          }, [tiles[tileIdx]]));
        });
      }

      tiles.forEach((tok, tileIdx) => {
        if (used.has(tileIdx)) {
          return;
        }
        bankEl.appendChild(el('button', {
          type: 'button',
          className: 'btn secondary reorder-tile',
          lang: 'zh-Hans',
          onClick: () => {
            placedIndices.push(tileIdx);
            renderReorderState();
          },
        }, [tok]));
      });

      const hasPlaced = placedIndices.length > 0;
      undoBtn.disabled = !hasPlaced;
      clearBtn.disabled = !hasPlaced;
      submitBtn.disabled = placedIndices.length !== tiles.length || tiles.length === 0;
    };

    renderReorderState();
    stage.appendChild(el('div', { className: 'reorder-box' }, [
      trayEl,
      bankEl,
      el('div', { className: 'hw-actions reorder-actions' }, [undoBtn, clearBtn, submitBtn]),
    ]));
  } else if (q.questionType === 'handwriting'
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
      audioClipKey: q.audioClipKey || null,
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
    const isPinyinOpt = q.questionType === 'polyphone' || q.questionType === 'tone';
    const useZhLang = !isPinyinOpt
      && q.questionType !== 'hanzi_to_meaning'
      && q.questionType !== 'listening';
    const optGrid = el('div', { className: 'quiz-options' }, q.options.map((opt) => el('button', {
      className: `btn quiz-opt${isPinyinOpt ? ' pinyin-opt' : ''}`,
      lang: useZhLang ? 'zh-Hans' : null,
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
  syncPracticeQuizFocus(false);
  if (zenStudio.getMode() === 'quiz') {
    zenStudio.exit(false);
  }
  if (quizState.subView === 'tone_pairs') {
    tonePairController.loadAndRenderMatrix(
      document.getElementById('tone-pair-trainer-panel'),
      { compact: false },
    ).catch(() => {});
  }
}

document.getElementById('quiz-start-btn').addEventListener('click', startQuiz);
document.getElementById('practice-new-quiz-btn')?.addEventListener('click', () => {
  syncPracticeQuizFocus(false);
  if (zenStudio.getMode() === 'quiz') {
    zenStudio.exit(false);
  }
});
document.getElementById('practice-view-standard-btn')?.addEventListener('click', () => setStudioSubView('quizzes'));
document.getElementById('practice-view-tonepair-btn')?.addEventListener('click', () => setStudioSubView('tone_pairs'));
document.getElementById('practice-mode-mock-exam')?.addEventListener('click', () => setStudioSubView('mock_exam'));

// =========================================================================
// PROGRESS & JSON BACKUP
// =========================================================================

async function loadProgress() {
  const analyticsRoot = document.getElementById('progress-analytics-root');
  if (analyticsRoot) {
    analyticsController.loadAndRender(analyticsRoot).catch(() => {});
  }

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
    el('h2', { className: 'lesson-section-heading' }, ['Study Activity']),
    el('div', { className: 'stats-grid' }, [
      statBox(
        'Streak',
        `${summary.currentStreakDays} ${Number(summary.currentStreakDays) === 1 ? 'day' : 'days'}`,
      ),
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

  const lessonByLevel = new Map();
  for (const l of (summary.lessonProgressByLevel || [])) {
    lessonByLevel.set(Number(l.hskLevel), l);
  }
  const mergedCard = el('div', { className: 'card' }, [
    el('div', { className: 'entry-top' }, [
      el('h2', { className: 'lesson-section-heading' }, ['HSK 3.0 Level Mastery & Curriculum']),
      el('button', {
        type: 'button',
        className: 'btn secondary small',
        onClick: () => switchTab('learn'),
      }, ['Open Learn']),
    ]),
    el('div', { className: 'merged-level-grid' }, (summary.levelMastery || []).map((lvl) => {
      const levelNum = Number(lvl.hskLevel);
      const lessonRow = lessonByLevel.get(levelNum) || { completedLessons: 0, inProgressLessons: 0, totalLessons: 0 };
      const studied = (lvl.masteredEntries || 0) + (lvl.learningEntries || 0);
      const maxEntries = Math.max(1, lvl.totalEntries || 1);
      const maxLessons = Math.max(1, lessonRow.totalLessons || 1);
      return el('div', { className: 'merged-level-card' }, [
        el('div', { className: 'merged-level-header' }, [
          el('strong', {}, [`HSK ${formatHskLevel(levelNum)}`]),
          el('span', { className: 'pill' }, [
            `${Math.round(((lvl.masteredEntries || 0) * 100) / maxEntries)}% mastered`,
          ]),
        ]),
        el('div', { className: 'muted' }, [
          `Vocab: ${lvl.masteredEntries} mastered · ${lvl.learningEntries} learning / ${lvl.totalEntries}`,
        ]),
        el('div', { className: 'mastery-bar-stack' }, [
          el('progress', {
            className: 'curriculum-progress mastery-studied-progress',
            value: String(studied),
            max: String(maxEntries),
            'aria-label': `HSK ${formatHskLevel(levelNum)} studied vocabulary progress`,
          }),
          el('progress', {
            className: 'curriculum-progress mastery-mastered-progress',
            value: String(lvl.masteredEntries || 0),
            max: String(maxEntries),
            'aria-label': `HSK ${formatHskLevel(levelNum)} mastered vocabulary progress`,
          }),
        ]),
        el('div', { className: 'muted' }, [
          `Lessons: ${lessonRow.completedLessons} done · ${lessonRow.inProgressLessons} active / ${lessonRow.totalLessons}`,
        ]),
        el('progress', {
          className: 'curriculum-progress',
          value: String(lessonRow.completedLessons || 0),
          max: String(maxLessons),
          'aria-label': `HSK ${formatHskLevel(levelNum)} lesson progress`,
        }),
        el('div', { className: 'merged-level-actions' }, [
          el('button', {
            type: 'button',
            className: 'btn secondary small',
            onClick: () => switchTab('learn'),
          }, ['Learn']),
          el('button', {
            type: 'button',
            className: 'btn secondary small',
            onClick: () => startCramSession({
              level: levelNum,
              cardType: 'recognition',
              sourceLabel: `HSK ${formatHskLevel(levelNum)}`,
            }),
          }, ['Cram']),
        ]),
      ]);
    })),
  ]);
  root.appendChild(mergedCard);

  if (audioStatus) {
    root.appendChild(renderAudioCoverageCard(audioStatus));
  }

  const tonePairHost = el('div');
  root.appendChild(tonePairHost);
  tonePairController.loadAndRenderMatrix(tonePairHost, { compact: true }).catch(() => {});

  if (summary.weakItems?.length) {
    const weakCard = el('div', { className: 'card' }, [
      el('div', { className: 'entry-top' }, [
        el('h2', { className: 'lesson-section-heading' }, ['Weak Items Needing Review']),
        el('button', {
          className: 'btn primary small',
          onClick: () => {
            setPracticeSubView('standard');
            document.getElementById('quiz-weak').checked = true;
            switchTab('practice');
            startQuiz();
          },
        }, ['Drill Weak Items']),
      ]),
      el('div', { className: 'results-grid weak-items-grid' }, summary.weakItems.map((w) => el('div', {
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

  const fileInput = el('input', { type: 'file', accept: 'application/json', className: 'hidden' });
  fileInput.addEventListener('change', async () => {
    const file = fileInput.files?.[0];
    if (!file) return;
    try {
      const parsed = JSON.parse(await file.text());
      const res = await apiRequest('/api/progress/import', {
        method: 'POST',
        body: JSON.stringify(parsed),
      });
      await syncWordListSelects();
      await loadProgress();
      const parts = [
        `${res.importedCards} SRS card(s)`,
        `${res.importedHandwritingAttempts} handwriting attempt(s)`,
        `${res.importedLessons} lesson progress record(s)`,
        `${res.importedSpeechAttempts ?? 0} speech attempt(s)`,
        `${res.importedToneReferences ?? 0} tone reference(s)`,
      ];
      if (typeof res.importedNotes === 'number') {
        parts.push(`${res.importedNotes} study note(s)`);
      }
      if (typeof res.importedWordLists === 'number') {
        parts.push(`${res.importedWordLists} custom word list(s)`);
      }
      if (res.restoredSettings === true) {
        parts.push('SRS settings');
      }
      const restoreMsg = `Restored ${parts.join(', ')}.`;
      showToast(restoreMsg, 'ok');
      openModal('Backup Restored', el('p', {}, [restoreMsg]));
    } catch (err) {
      showToast(err.message || 'Backup import failed.', 'error');
      openModal('Import Failed', textEl('p', 'muted', err?.message || 'Backup import failed.'));
    }
  });

  root.appendChild(el('div', { className: 'card' }, [
    el('h2', { className: 'lesson-section-heading' }, ['Backup & Restore']),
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
      el('button', {
        type: 'button',
        className: 'btn secondary',
        onClick: openInteropHelper,
      }, ['Import / Export (Pleco · Skritter · Anki)']),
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

function updateCalibrationBadgeCount(forceRefresh = false) {
  const btn = document.getElementById('phrase-calibrate-btn');
  if (!btn) return;
  getSpeechCapabilities(forceRefresh)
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
  onReferencesChanged: () => updateCalibrationBadgeCount(true),
});

const phraseCalibrateBtn = document.getElementById('phrase-calibrate-btn');
if (phraseCalibrateBtn) {
  phraseCalibrateBtn.addEventListener('click', () => toneCalibration.openCalibrationModal());
}
window.addEventListener('hsk:tone-references-changed', () => updateCalibrationBadgeCount(true));
updateCalibrationBadgeCount();
initThemeToggle(document.getElementById('theme-toggle-btn'));

const readerController = createReaderController({
  el,
  clearNode,
  formatHskLevel,
  openEntryDetailModal,
  showWordLookupModal,
  onPracticeWrite: (ch) => openCharacterInHandwriting(ch),
  onOpenLesson: (lessonId) => {
    switchTab('learn');
    lessonsController.openLesson(lessonId);
  },
  onNotify: showToast,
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

function dispatchDailyPlanAction(step, { enterZen = false } = {}) {
  if (!step) return;
  if (step.actionType === 'open_flashcards') {
    switchTab('studio', { studioView: 'flashcards' });
    loadFlashcardSession().then(() => {
      if (enterZen) {
        enterFlashcardsZen();
      }
    }).catch(() => {});
  } else if (step.actionType === 'open_lesson' && step.lessonId) {
    switchTab('learn');
    lessonsController.openLesson(step.lessonId);
  } else if (step.actionType === 'open_lessons') {
    switchTab('learn');
  } else if (step.actionType === 'open_handwriting') {
    const hwLevel = document.getElementById('hw-level-filter');
    if (hwLevel && step.level >= 0 && step.level <= 7) {
      hwLevel.value = String(step.level);
    }
    switchTab('studio', { studioView: 'handwriting' });
    loadHandwritingCharacters(0);
    if (enterZen) {
      enterHandwritingZen();
    }
  } else if (step.actionType === 'start_quiz') {
    const quizLevel = document.getElementById('quiz-level');
    const quizList = document.getElementById('quiz-list-filter');
    const quizMode = document.getElementById('quiz-mode');
    const quizWeak = document.getElementById('quiz-weak');
    const quizCount = document.getElementById('quiz-count');
    if (quizLevel) quizLevel.value = String(step.level ?? 0);
    if (quizList) quizList.value = '';
    if (quizMode) quizMode.value = step.quizMode || 'mixed';
    if (quizWeak) quizWeak.checked = Boolean(step.focusWeak);
    if (quizCount) quizCount.value = '10';
    switchTab('studio', { studioView: 'quizzes' });
    startQuiz();
  }
}

const todayController = createTodayController({
  el,
  clearNode,
  formatHskLevel,
  onDailyPlanAction: (step, opts) => dispatchDailyPlanAction(step, opts),
  onSwitchTab: (tabName, opts) => {
    switchTab(tabName, opts);
    if (opts?.enterZen && opts.studioView === 'flashcards') {
      enterFlashcardsZen();
    } else if (opts?.enterZen && opts.studioView === 'handwriting') {
      enterHandwritingZen();
    }
  },
  onOpenDictionary: () => dictDrawer.open(),
  onOpenOnboarding: (prefs) => openOnboardingDialog({
    apiRequest,
    formatHskLevel,
    currentPrefs: prefs,
    onSaved: () => todayController.loadAndRender(),
    onLaunchPlacement: () => openPlacementDialog({
      apiRequest,
      formatHskLevel,
      onApplied: () => todayController.loadAndRender(),
    }),
  }),
  onOpenPlacement: () => openPlacementDialog({
    apiRequest,
    formatHskLevel,
    onApplied: () => todayController.loadAndRender(),
  }),
  onPlanLoaded: (plan, summary) => {
    srsState.lastPlanMeta = {
      streakDays: Number(plan.streakDays || 0),
      streakFreezesAvailable: Number(plan.streakFreezesAvailable || 0),
    };
    maybeShowFirstRunOnboarding({
      profileKey: String(profilesController?.getActiveProfile?.()?.id || 'default'),
      plan,
      summary,
      apiRequest,
      formatHskLevel,
      onSaved: () => todayController.loadAndRender(),
      onLaunchPlacement: () => openPlacementDialog({
        apiRequest,
        formatHskLevel,
        onApplied: () => todayController.loadAndRender(),
      }),
    });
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
  closeModal,
  enrollEntry,
  audioPlayer,
  createAudioControls,
  createSpeakToggle,
  disposeSpeechWidgets,
  showDailyPlan: false,
  onComponentClick: (comp) => componentExplorer.openComponentModal(comp),
  onCramLesson: (lesson) => startCramSession({
    lessonId: lesson.id,
    cardType: 'recognition',
    sourceLabel: lesson.title,
  }),
  onDailyPlanAction: (step) => dispatchDailyPlanAction(step),
});

// =========================================================================
// OPTIONS 6–9 CONTROLLERS: WORD LISTS, SRS CONTROLS, ANALYTICS, MOCK EXAM, PWA, PROFILES
// =========================================================================

function populateSelectWithLists(selectEl, lists, allLabel = 'All Words') {
  if (!selectEl) return;
  const previous = selectEl.value;
  clearNode(selectEl);
  selectEl.appendChild(el('option', { value: '' }, [allLabel]));
  for (const list of lists) {
    selectEl.appendChild(
      el('option', { value: String(list.id) }, [`${list.name} (${list.itemCount ?? 0})`]),
    );
  }
  if (Array.from(selectEl.options).some((opt) => opt.value === previous)) {
    selectEl.value = previous;
  }
}

async function syncWordListSelects(listsOverride = null) {
  const srsSelect = document.getElementById('srs-list-filter');
  const quizSelect = document.getElementById('quiz-list-filter');
  try {
    let lists;
    if (Array.isArray(listsOverride)) {
      wordListsController.invalidateCache();
      lists = listsOverride;
    } else {
      lists = await wordListsController.getLists(true);
    }
    populateSelectWithLists(srsSelect, lists, 'All Words');
    populateSelectWithLists(quizSelect, lists, 'All Words');
  } catch {
    // Keep existing options when offline or unavailable.
  }
}

const wordListsController = createWordListsController({
  apiRequest,
  showToast,
  openEntryDetail: (entryId) => openEntryDetailModal(entryId),
  onStudyList: async (list) => {
    dictDrawer.cancelResume();
    await syncWordListSelects();
    const srsSelect = document.getElementById('srs-list-filter');
    const srsLevel = document.getElementById('srs-level');
    if (srsLevel) srsLevel.value = '0';
    if (srsSelect && list?.id) srsSelect.value = String(list.id);
    switchTab('studio', { studioView: 'flashcards' });
    await loadFlashcardSession();
  },
  onQuizList: async (list) => {
    dictDrawer.cancelResume();
    await syncWordListSelects();
    const quizSelect = document.getElementById('quiz-list-filter');
    const quizLevel = document.getElementById('quiz-level');
    if (quizLevel) quizLevel.value = '0';
    if (quizSelect && list?.id) quizSelect.value = String(list.id);
    switchTab('studio', { studioView: 'quizzes' });
    await startQuiz();
  },
  onCramList: (list) => {
    dictDrawer.cancelResume();
    startCramSession({
      listId: list.id,
      cardType: 'recognition',
      sourceLabel: list.name,
    });
  },
  onListsChanged: (lists) => {
    syncWordListSelects(lists);
  },
});

const srsControlsController = createSrsControlsController({
  apiRequest,
  showToast,
  onSettingsSaved: () => {
    if (activeTab === 'studio' && studioSubView === 'flashcards') {
      loadFlashcardSession().catch(() => {});
    } else {
      srsState.loadedOnce = false;
    }
  },
  onCardChanged: () => {
    if (!(activeTab === 'studio' && studioSubView === 'flashcards')) {
      srsState.loadedOnce = false;
    }
  },
});

bindFlashcardShortcuts({
  isFlashcardsActive: () => activeTab === 'studio'
    && studioSubView === 'flashcards'
    && !dictDrawer.isOpen()
    && srsState.index < srsState.queue.length,
  isRevealed: () => Boolean(
    srsState.revealed || (srsState.activeCard && srsState.activeCard.cardType === 'speaking'),
  ),
  onReveal: () => {
    if (typeof srsState.revealCurrentCard === 'function') {
      srsState.revealCurrentCard();
    }
  },
  onRate: (rating) => {
    if (!srsState.activeCard || srsState.submittingReview) return;
    if (srsState.cramMode) {
      const card = srsState.activeCard;
      srsState.sessionStats.reviewed += 1;
      if (rating >= 3) {
        srsState.sessionStats.correct += 1;
      } else {
        const exists = srsState.sessionStats.missedCards.some(
          (c) => Number(c.entryId) === Number(card.entryId),
        );
        if (!exists) {
          srsState.sessionStats.missedCards.push(card);
        }
        srsState.queue.push({ ...card, state: 'relearning' });
      }
      srsState.index += 1;
      srsState.revealed = false;
      renderCurrentFlashcard();
      return;
    }
    submitCardReview(srsState.activeCard.cardId, rating);
  },
  onUndo: () => {
    if (!srsState.cramMode && srsState.canUndo && !srsState.submittingReview) {
      undoLastFlashcardReview();
    }
  },
  onPlayNormal: () => {
    if (srsState.activeAudioClipKey) {
      audioPlayer.play(srsState.activeAudioClipKey, { rate: 1.0 });
    }
  },
  onPlaySlow: () => {
    if (srsState.activeAudioClipKey) {
      audioPlayer.play(srsState.activeAudioClipKey, { rate: 0.75 });
    }
  },
});

const analyticsController = createAnalyticsController({
  apiRequest,
  showToast,
  onStartMockExam: (level) => {
    switchTab('practice');
    setPracticeSubView('mock_exam', { initialLevel: level || 1 });
  },
});

function buildMockExamController() {
  return createMockExamController({
    apiRequest,
    showToast,
    audioPlayer,
    createMultiCharWriter,
    onExamCompleted: () => {
      if (activeTab === 'progress') {
        loadProgress().catch(() => {});
      } else {
        analyticsController.refresh().catch(() => {});
      }
    },
    onEnrolledMissed: () => {
      srsState.loadedOnce = false;
    },
  });
}

let mockExamController = buildMockExamController();

async function handleProfileChanged() {
  // Close any open modals/drawers & stop active media/animations/timers
  dictDrawer.close();
  zenStudio.exit(false);
  closeModal();
  closeLookupSheet();
  wordListsController.closeModal();
  srsControlsController.closeModal();
  document.getElementById('all-notes-modal')?.remove();

  audioPlayer.clearQueue();
  disposeSpeechWidgets();
  lessonsController.stopAnimations();
  hwState.canvas?.stopAnimation();
  clearHwAutoAdvance();

  if (mockExamController) {
    mockExamController.dispose();
  }
  mockExamController = buildMockExamController();

  if (srsState.writer) {
    srsState.writer.dispose();
    srsState.writer = null;
  }
  if (srsState.tonePad) {
    srsState.tonePad.dispose();
    srsState.tonePad = null;
  }
  if (srsState.activeNotesWidget) {
    srsState.activeNotesWidget.dispose();
    srsState.activeNotesWidget = null;
  }
  srsState.loadedOnce = false;
  srsState.queue = [];
  srsState.relearnQueue = [];
  srsState.index = 0;
  srsState.revealed = false;
  srsState.canUndo = false;
  srsState.lastReviewedCard = null;
  srsState.activeCard = null;
  srsState.activeAudioClipKey = null;
  srsState.revealCurrentCard = null;
  srsState.cramMode = false;
  srsState.cramSourceLabel = '';
  resetSessionStats();

  if (quizState.activeWriter) {
    quizState.activeWriter.dispose();
    quizState.activeWriter = null;
  }
  quizState.session = null;
  quizState.sessionSource = null;
  quizState.currentIndex = 0;
  quizState.answers = [];
  quizState.bannerText = '';
  const quizStage = document.getElementById('quiz-stage');
  if (quizStage) {
    resetQuizStagePrompt(quizStage);
    quizStage.classList.toggle('hidden', quizState.subView !== 'standard');
  }

  hwState.loadedOnce = false;
  hwState.activeCharData = null;
  dictState.loadedOnce = false;
  phraseState.loadedOnce = false;
  todayController.reset();

  wordListsController.invalidateCache();
  await syncWordListSelects();
  updateCalibrationBadgeCount(true);

  // Reload currently visible pillar
  if (activeTab === 'today') {
    await todayController.loadAndRender().catch(() => {});
  } else if (activeTab === 'learn') {
    await lessonsController.reset();
    lessonsController.syncMobileChrome();
  } else if (activeTab === 'studio') {
    if (studioSubView === 'flashcards') {
      await loadFlashcardSession().catch(() => {});
    } else if (studioSubView === 'handwriting') {
      await loadHandwritingCharacters(0).catch(() => {});
    } else if (studioSubView === 'mock_exam') {
      mockExamController.mount(document.getElementById('mock-exam-root'));
    } else if (studioSubView === 'tone_pairs') {
      await tonePairController.loadAndRenderMatrix(
        document.getElementById('tone-pair-trainer-panel'),
        { compact: false },
      ).catch(() => {});
    }
  } else if (activeTab === 'read') {
    if (readSubView === 'phrases') {
      await searchPhrases(0).catch(() => {});
    } else {
      await readerController.reloadIfAnalyzed().catch(() => {});
    }
  } else if (activeTab === 'progress') {
    await loadProgress().catch(() => {});
  }
}

const profilesController = createProfilesController({
  apiRequest,
  showToast,
  onProfileChanged: () => handleProfileChanged(),
});

// PWA Service Worker, offline banner, update prompt, and offline write notifications
const offlineBanner = document.getElementById('offline-banner');
const pwaUpdateBanner = document.getElementById('pwa-update-banner');
const pwaUpdateReloadBtn = document.getElementById('pwa-update-reload-btn');
let pendingPwaUpdate = null;

pwaUpdateReloadBtn?.addEventListener('click', () => {
  // applyUpdate() returns true when a waiting worker was told to activate;
  // pwa.js then reloads on controllerchange. Otherwise reload directly.
  if (typeof pendingPwaUpdate === 'function' && pendingPwaUpdate() === true) {
    return;
  }
  document.getElementById('pwa-update-banner')?.classList.add('hidden');
  window.location.reload();
});

initPwa({
  onOfflineChange: (offline) => {
    if (offlineBanner) {
      offlineBanner.classList.toggle('hidden', !offline);
    }
  },
  onUpdateAvailable: (applyUpdate) => {
    pendingPwaUpdate = applyUpdate;
    if (pwaUpdateBanner) {
      pwaUpdateBanner.classList.remove('hidden');
    }
  },
  showToast,
});

window.addEventListener('hsk:offline-write', (ev) => {
  const msg = ev?.detail?.message || 'You are offline. Changes cannot be saved until the server is reachable.';
  showToast(msg, 'warning');
});

// Initial boot: load handwriting config, Mini-Player dock, Profiles, Word Lists dropdowns, and Today Hub
loadHandwritingConfig();
initAudioMiniPlayer({ el, clearNode, audioPlayer });
profilesController.init(document.getElementById('profile-switcher-btn'));
syncWordListSelects();
todayController.loadAndRender().catch(() => {});
