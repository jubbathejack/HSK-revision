import { apiRequest as defaultApiRequest } from './api.js';

const MAX_NOTE_LENGTH = 2000;
const MODAL_PAGE_SIZE = 20;
const SEARCH_DEBOUNCE_MS = 250;

let widgetIdCounter = 0;

/**
 * Safely constructs a DOM element via standard DOM APIs without raw HTML string injection or inline styles.
 * @param {string} tag
 * @param {Record<string, any>} [attrs]
 * @param {Array<Node|string|number|null|undefined>} [children]
 * @returns {HTMLElement}
 */
function createEl(tag, attrs = {}, children = []) {
  const node = document.createElement(tag);
  for (const [key, value] of Object.entries(attrs)) {
    if (value === undefined || value === null) {
      continue;
    }
    if (key === 'className') {
      node.className = value;
    } else if (key === 'disabled') {
      node.disabled = Boolean(value);
    } else if (key === 'onClick') {
      node.addEventListener('click', value);
    } else if (key === 'onInput') {
      node.addEventListener('input', value);
    } else if (key === 'onKeydown') {
      node.addEventListener('keydown', value);
    } else {
      node.setAttribute(key, String(value));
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

/**
 * Removes all child nodes from a DOM container safely.
 * @param {Node} node
 */
function clearChildren(node) {
  while (node.firstChild) {
    node.removeChild(node.firstChild);
  }
}

/**
 * Formats an HSK level integer into a human-readable label (mapping 7 to 7–9).
 * @param {number} level
 * @returns {string}
 */
function formatHskLevel(level) {
  const num = Number(level);
  return num === 7 ? '7–9' : String(num);
}

/**
 * Creates a styled HSK level badge pill element.
 * @param {number} level
 * @returns {HTMLElement}
 */
function createHskPill(level) {
  const clamped = Math.min(Math.max(Number(level) || 1, 1), 7);
  return createEl('span', { className: `pill hsk${clamped}` }, [`HSK ${formatHskLevel(clamped)}`]);
}

/**
 * Formats an ISO-8601 UTC timestamp for compact local display.
 * @param {string|null|undefined} isoString
 * @returns {string}
 */
function formatUpdatedAt(isoString) {
  if (!isoString) {
    return '';
  }
  const parsed = new Date(isoString);
  if (Number.isNaN(parsed.getTime())) {
    return String(isoString);
  }
  return parsed.toLocaleString(undefined, {
    year: 'numeric',
    month: 'short',
    day: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
  });
}

/**
 * Notifies an optional toast callback without throwing if omitted.
 * @param {Function|null|undefined} showToast
 * @param {string} message
 */
function notifyToast(showToast, message) {
  if (typeof showToast === 'function' && message) {
    try {
      showToast(message);
    } catch {
      // Ignore host toast errors so note persistence flow remains resilient.
    }
  }
}

/**
 * Creates and mounts an inline personal study notes widget for a single HSK entry.
 * Ideal for Dictionary detail modals and revealed Flashcard backs.
 *
 * @param {HTMLElement|null} container Parent element to append the widget into
 * @param {number|string} entryId HSK vocabulary entry primary key
 * @param {object} [options]
 * @param {Function} [options.apiRequest] JSON API request helper (defaults to ./api.js apiRequest)
 * @param {Function} [options.showToast] Optional toast notification callback
 * @param {boolean} [options.compact=false] Compact layout flag (e.g. for Flashcard backs)
 * @param {Function} [options.onChange] Optional callback invoked with updated NoteDto after save/clear
 * @returns {{element: HTMLElement, reload: () => Promise<void>, dispose: () => void, getNoteText: () => string}}
 */
export function createNotesWidget(container, entryId, options = {}) {
  const {
    apiRequest = defaultApiRequest,
    showToast = null,
    compact = false,
    onChange = null,
  } = options;

  const numericEntryId = Number(entryId);
  const textareaId = `entry-note-input-${++widgetIdCounter}`;

  let savedText = '';
  let hasSavedNote = false;
  let busy = false;
  let disposed = false;
  let loadSeq = 0;

  const labelEl = createEl('label', {
    for: textareaId,
    className: 'notes-label',
  }, [compact ? 'Personal Note' : 'Study Notes, Mnemonics & Synonyms']);

  const statusEl = createEl('span', {
    className: 'notes-status muted',
    role: 'status',
    'aria-live': 'polite',
  }, ['Loading…']);

  const counterEl = createEl('span', {
    className: 'notes-char-count muted',
  }, [`0 / ${MAX_NOTE_LENGTH}`]);

  const metaGroup = createEl('div', { className: 'notes-meta' }, [statusEl, counterEl]);
  const headerEl = createEl('div', { className: 'notes-header' }, [labelEl, metaGroup]);

  const textareaEl = createEl('textarea', {
    id: textareaId,
    className: `notes-textarea reader-textarea${compact ? ' notes-textarea-compact' : ''}`,
    rows: compact ? 2 : 3,
    maxlength: MAX_NOTE_LENGTH,
    lang: 'zh-Hans',
    placeholder: 'Add a mnemonic, usage note, or synonym comparison (e.g. 终于 vs 到底)…',
    'aria-label': 'Personal study note',
  });

  const saveBtn = createEl('button', {
    type: 'button',
    className: 'btn primary notes-save-btn',
    disabled: true,
  }, ['Save Note']);

  const clearBtn = createEl('button', {
    type: 'button',
    className: 'btn secondary notes-clear-btn',
    disabled: true,
  }, ['Clear']);

  const updatedEl = createEl('span', {
    className: 'notes-updated muted',
  });

  const actionsEl = createEl('div', { className: 'notes-actions' }, [
    saveBtn,
    clearBtn,
    updatedEl,
  ]);

  const rootEl = createEl('section', {
    className: `card notes-widget${compact ? ' notes-widget-compact' : ''}`,
    'data-entry-id': String(numericEntryId),
  }, [headerEl, textareaEl, actionsEl]);

  /**
   * Updates the inline status text and optional error styling.
   * @param {string} message
   * @param {boolean} [isError=false]
   */
  function setStatus(message, isError = false) {
    statusEl.textContent = message;
    statusEl.classList.toggle('notes-status-error', Boolean(isError));
  }

  /**
   * Synchronizes character count and Save/Clear button disabled states.
   */
  function syncUiState() {
    const currentValue = textareaEl.value;
    const trimmed = currentValue.trim();
    counterEl.textContent = `${currentValue.length} / ${MAX_NOTE_LENGTH}`;
    const dirty = trimmed !== savedText;

    textareaEl.disabled = busy;
    saveBtn.disabled = busy || (!dirty && !(trimmed === '' && hasSavedNote));
    clearBtn.disabled = busy || (!hasSavedNote && currentValue.length === 0);
  }

  /**
   * Applies a NoteDto response to the widget state.
   * @param {{noteText?: string, updatedAt?: string|null, exists?: boolean}} note
   * @param {string} statusLabel
   */
  function applyNoteResponse(note, statusLabel) {
    const text = note && typeof note.noteText === 'string' ? note.noteText : '';
    hasSavedNote = Boolean(note && note.exists && text.length > 0);
    savedText = hasSavedNote ? text : '';
    textareaEl.value = savedText;
    updatedEl.textContent = hasSavedNote && note.updatedAt
      ? `Updated ${formatUpdatedAt(note.updatedAt)}`
      : '';
    setStatus(statusLabel, false);
    syncUiState();
  }

  /**
   * Loads the saved note for this entry from the backend.
   * @returns {Promise<void>}
   */
  async function reload() {
    if (disposed || !Number.isFinite(numericEntryId) || numericEntryId < 1) {
      setStatus('Invalid entry ID', true);
      return;
    }
    const seq = ++loadSeq;
    busy = true;
    setStatus('Loading…', false);
    syncUiState();
    try {
      const note = await apiRequest(`/api/notes/entry/${encodeURIComponent(numericEntryId)}`);
      if (disposed || seq !== loadSeq) {
        return;
      }
      busy = false;
      applyNoteResponse(note, note && note.exists ? 'Saved' : 'No note yet');
    } catch (err) {
      if (disposed || seq !== loadSeq) {
        return;
      }
      busy = false;
      setStatus(err && err.message ? err.message : 'Failed to load note', true);
      syncUiState();
    }
  }

  /**
   * Persists the current textarea content (or deletes the note if blank).
   * @returns {Promise<void>}
   */
  async function handleSave() {
    if (disposed || busy) {
      return;
    }
    const noteText = textareaEl.value;
    busy = true;
    setStatus('Saving…', false);
    syncUiState();
    try {
      const updated = await apiRequest(`/api/notes/entry/${encodeURIComponent(numericEntryId)}`, {
        method: 'PUT',
        body: JSON.stringify({ noteText }),
      });
      if (disposed) {
        return;
      }
      busy = false;
      const statusMsg = updated && updated.exists ? 'Saved' : 'Note cleared';
      applyNoteResponse(updated, statusMsg);
      notifyToast(showToast, updated && updated.exists ? 'Study note saved' : 'Study note cleared');
      if (typeof onChange === 'function') {
        onChange(updated);
      }
    } catch (err) {
      if (disposed) {
        return;
      }
      busy = false;
      const msg = err && err.message ? err.message : 'Failed to save note';
      setStatus(msg, true);
      notifyToast(showToast, msg);
      syncUiState();
    }
  }

  /**
   * Clears the note both locally and on the server when a saved note exists.
   * @returns {Promise<void>}
   */
  async function handleClear() {
    if (disposed || busy) {
      return;
    }
    if (!hasSavedNote) {
      textareaEl.value = '';
      setStatus('Cleared', false);
      syncUiState();
      return;
    }
    busy = true;
    setStatus('Clearing…', false);
    syncUiState();
    try {
      await apiRequest(`/api/notes/entry/${encodeURIComponent(numericEntryId)}`, {
        method: 'DELETE',
      });
      if (disposed) {
        return;
      }
      busy = false;
      const emptyDto = { entryId: numericEntryId, noteText: '', updatedAt: null, exists: false };
      applyNoteResponse(emptyDto, 'Note cleared');
      notifyToast(showToast, 'Study note deleted');
      if (typeof onChange === 'function') {
        onChange(emptyDto);
      }
    } catch (err) {
      if (disposed) {
        return;
      }
      busy = false;
      const msg = err && err.message ? err.message : 'Failed to delete note';
      setStatus(msg, true);
      notifyToast(showToast, msg);
      syncUiState();
    }
  }

  textareaEl.addEventListener('input', () => {
    const dirty = textareaEl.value.trim() !== savedText;
    setStatus(dirty ? 'Unsaved changes' : (hasSavedNote ? 'Saved' : 'No note yet'), false);
    syncUiState();
  });

  textareaEl.addEventListener('keydown', (ev) => {
    // Prevent global flashcard shortcuts (Space, 1-4, R, S) while typing a note.
    ev.stopPropagation();
    if ((ev.ctrlKey || ev.metaKey) && ev.key === 'Enter' && !saveBtn.disabled) {
      ev.preventDefault();
      handleSave();
    }
  });

  saveBtn.addEventListener('click', (ev) => {
    ev.stopPropagation();
    handleSave();
  });

  clearBtn.addEventListener('click', (ev) => {
    ev.stopPropagation();
    handleClear();
  });

  if (container) {
    container.appendChild(rootEl);
  }

  reload();

  return {
    element: rootEl,
    reload,
    dispose() {
      disposed = true;
    },
    getNoteText() {
      return textareaEl.value;
    },
  };
}

/**
 * Opens an accessible, searchable modal listing all personal study notes for the active profile.
 * Supports searching by note text, Hanzi, pinyin, or English definition, opening an entry's detail
 * view, and deleting individual notes.
 *
 * @param {object} [options]
 * @param {Function} [options.apiRequest] JSON API request helper (defaults to ./api.js apiRequest)
 * @param {Function} [options.showToast] Optional toast notification callback
 * @param {Function} [options.openEntryDetail] Optional callback invoked with entryId when opening an entry
 * @returns {{close: () => void, refresh: () => Promise<void>, element: HTMLElement}}
 */
export function openAllNotesModal(options = {}) {
  const {
    apiRequest = defaultApiRequest,
    showToast = null,
    openEntryDetail = null,
  } = options;

  const existingModal = document.getElementById('all-notes-modal');
  if (existingModal) {
    existingModal.remove();
  }

  const previouslyFocused = document.activeElement instanceof HTMLElement
    ? document.activeElement
    : null;

  let currentQuery = '';
  let currentOffset = 0;
  let currentTotal = 0;
  let debounceTimer = null;
  let fetchSeq = 0;
  let closed = false;

  const titleEl = createEl('h2', { id: 'all-notes-modal-title' }, ['My Study Notes']);
  const closeBtn = createEl('button', {
    type: 'button',
    className: 'btn secondary notes-modal-close-btn',
    'aria-label': 'Close study notes',
  }, ['Close']);

  const headerEl = createEl('div', { className: 'modal-header' }, [titleEl, closeBtn]);

  const searchInput = createEl('input', {
    type: 'search',
    className: 'search-input notes-search-input',
    placeholder: 'Search notes, Hanzi, pinyin, or meanings…',
    'aria-label': 'Search personal study notes',
    lang: 'zh-Hans',
  });

  const searchBtn = createEl('button', {
    type: 'button',
    className: 'btn primary notes-search-btn',
  }, ['Search']);

  const searchBar = createEl('div', { className: 'toolbar notes-search-bar' }, [
    searchInput,
    searchBtn,
  ]);

  const summaryEl = createEl('div', {
    className: 'notes-summary muted',
    role: 'status',
    'aria-live': 'polite',
  }, ['Loading notes…']);

  const listEl = createEl('div', { className: 'notes-list progress-stack' });

  const prevBtn = createEl('button', {
    type: 'button',
    className: 'btn secondary notes-page-prev',
    disabled: true,
  }, ['Previous']);

  const pageLabelEl = createEl('span', { className: 'notes-page-label muted' });

  const nextBtn = createEl('button', {
    type: 'button',
    className: 'btn secondary notes-page-next',
    disabled: true,
  }, ['Next']);

  const paginationEl = createEl('div', { className: 'toolbar notes-pagination hidden' }, [
    prevBtn,
    pageLabelEl,
    nextBtn,
  ]);

  const bodyEl = createEl('div', { className: 'modal-body notes-modal-body' }, [
    searchBar,
    summaryEl,
    listEl,
    paginationEl,
  ]);

  const backdropEl = createEl('div', { className: 'modal-backdrop' });
  const cardEl = createEl('div', { className: 'modal-card notes-modal-card' }, [headerEl, bodyEl]);
  const modalEl = createEl('div', {
    id: 'all-notes-modal',
    className: 'modal notes-modal',
    role: 'dialog',
    'aria-modal': 'true',
    'aria-labelledby': 'all-notes-modal-title',
  }, [backdropEl, cardEl]);

  /**
   * Closes and removes the modal, cleaning up listeners and restoring prior focus.
   */
  function close() {
    if (closed) {
      return;
    }
    closed = true;
    if (debounceTimer !== null) {
      window.clearTimeout(debounceTimer);
      debounceTimer = null;
    }
    document.removeEventListener('keydown', onDocumentKeydown);
    modalEl.remove();
    if (previouslyFocused && typeof previouslyFocused.focus === 'function') {
      previouslyFocused.focus();
    }
  }

  /**
   * Closes the modal when Escape is pressed.
   * @param {KeyboardEvent} ev
   */
  function onDocumentKeydown(ev) {
    if (ev.key === 'Escape') {
      ev.preventDefault();
      close();
    }
  }

  /**
   * Deletes a note from the list and refreshes the active page.
   * @param {number} entryId
   * @param {HTMLButtonElement} deleteBtn
   */
  async function deleteNoteItem(entryId, deleteBtn) {
    deleteBtn.disabled = true;
    try {
      await apiRequest(`/api/notes/entry/${encodeURIComponent(entryId)}`, {
        method: 'DELETE',
      });
      notifyToast(showToast, 'Study note deleted');
      if (currentOffset > 0 && currentTotal - 1 <= currentOffset) {
        currentOffset = Math.max(0, currentOffset - MODAL_PAGE_SIZE);
      }
      await loadNotes();
    } catch (err) {
      deleteBtn.disabled = false;
      const msg = err && err.message ? err.message : 'Failed to delete note';
      summaryEl.textContent = msg;
      notifyToast(showToast, msg);
    }
  }

  /**
   * Renders a single note card inside the modal list.
   * @param {{entryId: number, simplified: string, hskLevel: number, primaryPinyin: string, primaryDefinition: string, noteText: string, updatedAt: string}} item
   * @returns {HTMLElement}
   */
  function renderNoteCard(item) {
    const titleGroup = createEl('div', { className: 'notes-item-heading' }, [
      createEl('span', { className: 'hanzi-word', lang: 'zh-Hans' }, [item.simplified || '']),
      createHskPill(item.hskLevel),
      item.primaryPinyin
        ? createEl('span', { className: 'pinyin' }, [item.primaryPinyin])
        : null,
    ]);

    const itemActions = createEl('div', { className: 'notes-item-actions' });
    if (typeof openEntryDetail === 'function') {
      itemActions.appendChild(createEl('button', {
        type: 'button',
        className: 'btn secondary notes-open-btn',
        onClick: () => {
          close();
          openEntryDetail(item.entryId);
        },
      }, ['Open Word']));
    }

    const deleteBtn = createEl('button', {
      type: 'button',
      className: 'btn again notes-delete-btn',
      'aria-label': `Delete note for ${item.simplified || 'entry'}`,
    }, ['Delete']);
    deleteBtn.addEventListener('click', () => {
      deleteNoteItem(item.entryId, deleteBtn);
    });
    itemActions.appendChild(deleteBtn);

    const topRow = createEl('div', { className: 'entry-top notes-item-top' }, [
      titleGroup,
      itemActions,
    ]);

    const defEl = item.primaryDefinition
      ? createEl('div', { className: 'muted notes-item-def' }, [item.primaryDefinition])
      : null;

    const noteBodyEl = createEl('p', {
      className: 'notes-item-text',
      lang: 'zh-Hans',
    }, [item.noteText || '']);

    const updatedText = formatUpdatedAt(item.updatedAt);
    const updatedRow = updatedText
      ? createEl('div', { className: 'muted notes-item-updated' }, [`Updated ${updatedText}`])
      : null;

    return createEl('article', {
      className: 'card notes-list-item',
      'data-entry-id': String(item.entryId),
    }, [topRow, defEl, noteBodyEl, updatedRow]);
  }

  /**
   * Fetches the current page of study notes matching the active search filter.
   * @returns {Promise<void>}
   */
  async function loadNotes() {
    if (closed) {
      return;
    }
    const seq = ++fetchSeq;
    summaryEl.textContent = 'Loading notes…';
    try {
      const params = new URLSearchParams({
        q: currentQuery,
        limit: String(MODAL_PAGE_SIZE),
        offset: String(currentOffset),
      });
      const response = await apiRequest(`/api/notes?${params.toString()}`);
      if (closed || seq !== fetchSeq) {
        return;
      }
      const notes = Array.isArray(response && response.notes) ? response.notes : [];
      currentTotal = Number(response && response.total) || 0;

      clearChildren(listEl);

      if (notes.length === 0) {
        summaryEl.textContent = currentQuery
          ? `No study notes matching "${currentQuery}".`
          : 'No personal study notes yet. Open any word in Dictionary or Flashcards to add one.';
        paginationEl.classList.add('hidden');
        return;
      }

      const startIdx = currentOffset + 1;
      const endIdx = currentOffset + notes.length;
      summaryEl.textContent = `Showing ${startIdx}–${endIdx} of ${currentTotal} note${currentTotal === 1 ? '' : 's'}`;

      for (const item of notes) {
        listEl.appendChild(renderNoteCard(item));
      }

      const hasPagination = currentTotal > MODAL_PAGE_SIZE;
      paginationEl.classList.toggle('hidden', !hasPagination);
      if (hasPagination) {
        const currentPage = Math.floor(currentOffset / MODAL_PAGE_SIZE) + 1;
        const totalPages = Math.max(1, Math.ceil(currentTotal / MODAL_PAGE_SIZE));
        pageLabelEl.textContent = `Page ${currentPage} of ${totalPages}`;
        prevBtn.disabled = currentOffset <= 0;
        nextBtn.disabled = currentOffset + MODAL_PAGE_SIZE >= currentTotal;
      }
    } catch (err) {
      if (closed || seq !== fetchSeq) {
        return;
      }
      clearChildren(listEl);
      paginationEl.classList.add('hidden');
      const msg = err && err.message ? err.message : 'Failed to load study notes';
      summaryEl.textContent = msg;
      notifyToast(showToast, msg);
    }
  }

  /**
   * Triggers a fresh search starting from the first page.
   */
  function triggerSearch() {
    currentQuery = searchInput.value.trim();
    currentOffset = 0;
    loadNotes();
  }

  searchInput.addEventListener('input', () => {
    if (debounceTimer !== null) {
      window.clearTimeout(debounceTimer);
    }
    debounceTimer = window.setTimeout(() => {
      debounceTimer = null;
      triggerSearch();
    }, SEARCH_DEBOUNCE_MS);
  });

  searchInput.addEventListener('keydown', (ev) => {
    ev.stopPropagation();
    if (ev.key === 'Enter') {
      ev.preventDefault();
      if (debounceTimer !== null) {
        window.clearTimeout(debounceTimer);
        debounceTimer = null;
      }
      triggerSearch();
    } else if (ev.key === 'Escape') {
      ev.preventDefault();
      close();
    }
  });

  searchBtn.addEventListener('click', () => {
    if (debounceTimer !== null) {
      window.clearTimeout(debounceTimer);
      debounceTimer = null;
    }
    triggerSearch();
  });

  prevBtn.addEventListener('click', () => {
    if (currentOffset <= 0) {
      return;
    }
    currentOffset = Math.max(0, currentOffset - MODAL_PAGE_SIZE);
    loadNotes();
  });

  nextBtn.addEventListener('click', () => {
    if (currentOffset + MODAL_PAGE_SIZE >= currentTotal) {
      return;
    }
    currentOffset += MODAL_PAGE_SIZE;
    loadNotes();
  });

  closeBtn.addEventListener('click', close);
  backdropEl.addEventListener('click', close);
  document.addEventListener('keydown', onDocumentKeydown);

  document.body.appendChild(modalEl);
  searchInput.focus();
  loadNotes();

  return {
    close,
    refresh: loadNotes,
    element: modalEl,
  };
}
