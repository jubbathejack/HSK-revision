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
    } else if (key === 'checked') {
      node.checked = Boolean(value);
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
 * Creates a color-coded HSK level pill badge.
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
 * Controller for managing per-profile custom vocabulary word lists via an accessible modal UI.
 *
 * @param {object} [options]
 * @param {(url: string, init?: RequestInit) => Promise<any>} [options.apiRequest]
 * @param {(message: string, variant?: string) => void} [options.showToast]
 * @param {(entryId: number) => void} [options.openEntryDetail]
 * @param {(list: {id: number, name: string}) => void} [options.onStudyList]
 * @param {(list: {id: number, name: string}) => void} [options.onQuizList]
 * @param {(list: {id: number, name: string}) => void} [options.onCramList]
 * @param {(lists: Array<any>) => void} [options.onListsChanged]
 */
export function createWordListsController({
  apiRequest = defaultApiRequest,
  showToast = null,
  openEntryDetail = null,
  onStudyList = null,
  onQuizList = null,
  onCramList = null,
  onListsChanged = null,
} = {}) {
  let cachedLists = null;
  let activeModal = null;
  let modalTitleEl = null;
  let modalBodyEl = null;
  let activeDetailId = null;
  let editingListId = null;
  let pendingDeleteId = null;
  let statusBannerText = '';
  let statusBannerVariant = '';

  function notify(message, variant = 'info') {
    statusBannerText = message;
    statusBannerVariant = variant;
    if (typeof showToast === 'function') {
      showToast(message, variant);
    }
  }

  function ensureModal() {
    if (activeModal) {
      return activeModal;
    }
    modalTitleEl = el('h2', { id: 'wordlists-modal-title' }, ['Custom Word Lists']);
    const closeBtn = el('button', {
      type: 'button',
      className: 'btn secondary small',
      'aria-label': 'Close Word Lists',
      onClick: closeModal,
    }, ['Close']);
    modalBodyEl = el('div', { className: 'modal-body wordlist-modal-body' });

    const backdrop = el('div', {
      className: 'modal-backdrop',
      onClick: closeModal,
    });
    const card = el('div', { className: 'modal-card wordlist-modal-card' }, [
      el('div', { className: 'modal-header' }, [modalTitleEl, closeBtn]),
      modalBodyEl,
    ]);

    activeModal = el('div', {
      id: 'wordlists-modal',
      className: 'modal wordlist-modal hidden',
      role: 'dialog',
      'aria-modal': 'true',
      'aria-labelledby': 'wordlists-modal-title',
    }, [backdrop, card]);

    document.body.appendChild(activeModal);
    document.addEventListener('keydown', (event) => {
      if (event.key === 'Escape' && activeModal && !activeModal.classList.contains('hidden')) {
        closeModal();
      }
    });
    return activeModal;
  }

  function closeModal() {
    if (activeModal) {
      activeModal.classList.add('hidden');
    }
    editingListId = null;
    pendingDeleteId = null;
  }

  async function getLists(forceRefresh = false) {
    if (!forceRefresh && Array.isArray(cachedLists)) {
      return cachedLists;
    }
    const lists = await apiRequest('/api/wordlists');
    cachedLists = Array.isArray(lists) ? lists : [];
    return cachedLists;
  }

  function invalidateCache() {
    cachedLists = null;
  }

  async function refreshListsAndNotify() {
    const lists = await getLists(true);
    if (typeof onListsChanged === 'function') {
      onListsChanged(lists);
    }
    return lists;
  }

  /**
   * Populates a `<select>` element with the active profile's custom word lists,
   * preserving the current selection when still present.
   * @param {HTMLSelectElement} selectEl
   * @param {{includeAllOption?: boolean, allLabel?: string}} [opts]
   */
  async function populateListSelect(
    selectEl,
    { includeAllOption = true, allLabel = 'All Words' } = {},
  ) {
    if (!selectEl) {
      return;
    }
    const previousValue = selectEl.value;
    const lists = await getLists(false);
    clearNode(selectEl);
    if (includeAllOption) {
      selectEl.appendChild(el('option', { value: '' }, [allLabel]));
    }
    for (const list of lists) {
      selectEl.appendChild(
        el('option', { value: String(list.id) }, [`${list.name} (${list.itemCount})`]),
      );
    }
    const exists = Array.from(selectEl.options).some((opt) => opt.value === previousValue);
    if (exists) {
      selectEl.value = previousValue;
    }
  }

  function renderBanner() {
    if (!statusBannerText) {
      return null;
    }
    const variantClass = statusBannerVariant === 'error'
      ? ' bad'
      : statusBannerVariant === 'ok'
        ? ' ok'
        : '';
    return el('div', {
      className: `feedback-banner wordlist-feedback${variantClass}`,
      role: 'status',
      'aria-live': 'polite',
    }, [statusBannerText]);
  }

  async function renderOverview() {
    activeDetailId = null;
    ensureModal();
    modalTitleEl.textContent = 'Custom Word Lists';
    clearNode(modalBodyEl);

    const stack = el('div', { className: 'progress-stack wordlist-overview' });
    const banner = renderBanner();
    if (banner) {
      stack.appendChild(banner);
    }

    // Create form
    const nameInput = el('input', {
      type: 'text',
      className: 'wordlist-input',
      maxlength: '60',
      required: 'required',
      placeholder: 'New list name (e.g. Business Chinese, Weak Synonyms)',
      'aria-label': 'New word list name',
    });
    const descInput = el('input', {
      type: 'text',
      className: 'wordlist-input',
      maxlength: '300',
      placeholder: 'Optional description',
      'aria-label': 'Word list description',
    });
    const createBtn = el('button', {
      type: 'submit',
      className: 'btn primary',
    }, ['Create List']);

    const createForm = el('form', {
      className: 'card wordlist-create-form',
      onSubmit: async (event) => {
        event.preventDefault();
        const trimmedName = nameInput.value.trim();
        if (!trimmedName) {
          notify('Please enter a list name.', 'error');
          await renderOverview();
          return;
        }
        createBtn.disabled = true;
        try {
          const created = await apiRequest('/api/wordlists', {
            method: 'POST',
            body: JSON.stringify({
              name: trimmedName,
              description: descInput.value.trim(),
            }),
          });
          notify(`Created list "${created.name}".`, 'ok');
          await refreshListsAndNotify();
          await renderOverview();
        } catch (err) {
          notify(parseErrorMessage(err, 'Could not create list.'), 'error');
          await renderOverview();
        }
      },
    }, [
      el('div', { className: 'wordlist-form-grid' }, [nameInput, descInput, createBtn]),
    ]);
    stack.appendChild(createForm);

    let lists = [];
    try {
      lists = await getLists(true);
    } catch (err) {
      stack.appendChild(el('p', { className: 'muted' }, [
        parseErrorMessage(err, 'Unable to load word lists.'),
      ]));
      modalBodyEl.appendChild(stack);
      return;
    }

    if (!lists.length) {
      stack.appendChild(el('div', { className: 'card wordlist-empty' }, [
        el('p', { className: 'muted' }, [
          'No custom word lists yet. Create a list above or tag words from Dictionary, Reader, or Lessons.',
        ]),
      ]));
      modalBodyEl.appendChild(stack);
      return;
    }

    const listStack = el('div', { className: 'progress-stack wordlist-cards' });
    for (const list of lists) {
      if (editingListId === list.id) {
        listStack.appendChild(renderInlineEditCard(list));
        continue;
      }

      const actions = el('div', { className: 'toolbar-actions wordlist-card-actions' }, [
        el('button', {
          type: 'button',
          className: 'btn primary small',
          onClick: () => renderDetail(list.id),
        }, ['Open']),
      ]);

      if (typeof onStudyList === 'function') {
        actions.appendChild(el('button', {
          type: 'button',
          className: 'btn secondary small',
          disabled: list.itemCount === 0,
          onClick: () => {
            closeModal();
            onStudyList(list);
          },
        }, ['Flashcards']));
      }

      if (typeof onQuizList === 'function') {
        actions.appendChild(el('button', {
          type: 'button',
          className: 'btn secondary small',
          disabled: list.itemCount === 0,
          onClick: () => {
            closeModal();
            onQuizList(list);
          },
        }, ['Quiz']));
      }

      actions.appendChild(el('button', {
        type: 'button',
        className: 'btn secondary small',
        onClick: () => {
          editingListId = list.id;
          pendingDeleteId = null;
          renderOverview();
        },
      }, ['Rename']));

      if (pendingDeleteId === list.id) {
        actions.appendChild(el('button', {
          type: 'button',
          className: 'btn primary small wordlist-delete-confirm-btn',
          onClick: async () => {
            try {
              await apiRequest(`/api/wordlists/${list.id}`, { method: 'DELETE' });
              pendingDeleteId = null;
              notify(`Deleted list "${list.name}".`, 'ok');
              await refreshListsAndNotify();
              await renderOverview();
            } catch (err) {
              notify(parseErrorMessage(err, 'Could not delete list.'), 'error');
              await renderOverview();
            }
          },
        }, ['Confirm Delete']));
        actions.appendChild(el('button', {
          type: 'button',
          className: 'btn secondary small',
          onClick: () => {
            pendingDeleteId = null;
            renderOverview();
          },
        }, ['Cancel']));
      } else {
        actions.appendChild(el('button', {
          type: 'button',
          className: 'btn secondary small',
          onClick: () => {
            pendingDeleteId = list.id;
            renderOverview();
          },
        }, ['Delete']));
      }

      listStack.appendChild(el('div', { className: 'card wordlist-summary-card' }, [
        el('div', { className: 'entry-top' }, [
          el('div', { className: 'wordlist-summary-heading' }, [
            el('strong', { className: 'wordlist-name' }, [list.name]),
            list.description
              ? el('div', { className: 'muted wordlist-desc' }, [list.description])
              : null,
          ]),
          el('span', { className: 'pill' }, [
            `${list.itemCount} word${list.itemCount === 1 ? '' : 's'}`,
          ]),
        ]),
        actions,
      ]));
    }
    stack.appendChild(listStack);
    modalBodyEl.appendChild(stack);
  }

  function renderInlineEditCard(list) {
    const editName = el('input', {
      type: 'text',
      className: 'wordlist-input',
      maxlength: '60',
      required: 'required',
      value: list.name,
      'aria-label': 'Edit list name',
    });
    const editDesc = el('input', {
      type: 'text',
      className: 'wordlist-input',
      maxlength: '300',
      value: list.description || '',
      placeholder: 'Optional description',
      'aria-label': 'Edit list description',
    });

    return el('form', {
      className: 'card wordlist-edit-form',
      onSubmit: async (event) => {
        event.preventDefault();
        const trimmedName = editName.value.trim();
        if (!trimmedName) {
          notify('List name cannot be empty.', 'error');
          await renderOverview();
          return;
        }
        try {
          const updated = await apiRequest(`/api/wordlists/${list.id}`, {
            method: 'PUT',
            body: JSON.stringify({
              name: trimmedName,
              description: editDesc.value.trim(),
            }),
          });
          editingListId = null;
          notify(`Renamed list to "${updated.name}".`, 'ok');
          await refreshListsAndNotify();
          await renderOverview();
        } catch (err) {
          notify(parseErrorMessage(err, 'Could not update list.'), 'error');
          await renderOverview();
        }
      },
    }, [
      el('div', { className: 'wordlist-form-grid' }, [
        editName,
        editDesc,
        el('div', { className: 'toolbar-actions' }, [
          el('button', { type: 'submit', className: 'btn primary small' }, ['Save']),
          el('button', {
            type: 'button',
            className: 'btn secondary small',
            onClick: () => {
              editingListId = null;
              renderOverview();
            },
          }, ['Cancel']),
        ]),
      ]),
    ]);
  }

  async function renderDetail(listId) {
    activeDetailId = listId;
    ensureModal();
    clearNode(modalBodyEl);

    let detail;
    try {
      detail = await apiRequest(`/api/wordlists/${listId}`);
    } catch (err) {
      modalTitleEl.textContent = 'Word List';
      modalBodyEl.appendChild(el('div', { className: 'progress-stack' }, [
        el('p', { className: 'muted' }, [parseErrorMessage(err, 'Could not load word list.')]),
        el('button', {
          type: 'button',
          className: 'btn secondary',
          onClick: renderOverview,
        }, ['Back to Lists']),
      ]));
      return;
    }

    modalTitleEl.textContent = detail.name;
    const stack = el('div', { className: 'progress-stack wordlist-detail' });
    const banner = renderBanner();
    if (banner) {
      stack.appendChild(banner);
    }

    const modeSelect = el('select', {
      className: 'wordlist-enroll-select',
      'aria-label': 'Card type for SRS enrollment',
    }, [
      el('option', { value: 'recognition' }, ['Recognition']),
      el('option', { value: 'recall' }, ['Recall']),
      el('option', { value: 'handwriting' }, ['Writing']),
      el('option', { value: 'dictation' }, ['Dictation']),
      el('option', { value: 'listening' }, ['Listening']),
      el('option', { value: 'speaking' }, ['Speaking']),
    ]);

    const enrollBtn = el('button', {
      type: 'button',
      className: 'btn secondary small',
      disabled: !detail.items || detail.items.length === 0,
      onClick: async () => {
        enrollBtn.disabled = true;
        try {
          const res = await apiRequest(`/api/wordlists/${detail.id}/enroll-srs`, {
            method: 'POST',
            body: JSON.stringify({ cardTypes: [modeSelect.value] }),
          });
          notify(
            `Enrolled ${res.enrolledCount} new card${res.enrolledCount === 1 ? '' : 's'} (${res.totalCardsForScope} total in list).`,
            'ok',
          );
          await renderDetail(detail.id);
        } catch (err) {
          notify(parseErrorMessage(err, 'Could not enroll list.'), 'error');
          await renderDetail(detail.id);
        }
      },
    }, ['Enroll List in SRS']);

    const topActions = el('div', { className: 'toolbar-actions wordlist-detail-actions' }, [
      el('button', {
        type: 'button',
        className: 'btn secondary small',
        onClick: () => {
          statusBannerText = '';
          renderOverview();
        },
      }, ['← All Lists']),
    ]);

    if (typeof onStudyList === 'function') {
      topActions.appendChild(el('button', {
        type: 'button',
        className: 'btn primary small',
        disabled: !detail.items || detail.items.length === 0,
        onClick: () => {
          closeModal();
          onStudyList(detail);
        },
      }, ['Study Flashcards']));
    }
    if (typeof onQuizList === 'function') {
      topActions.appendChild(el('button', {
        type: 'button',
        className: 'btn secondary small',
        disabled: !detail.items || detail.items.length === 0,
        onClick: () => {
          closeModal();
          onQuizList(detail);
        },
      }, ['Quiz List']));
    }
    if (typeof onCramList === 'function') {
      topActions.appendChild(el('button', {
        type: 'button',
        className: 'btn secondary small',
        disabled: !detail.items || detail.items.length === 0,
        onClick: () => {
          closeModal();
          onCramList(detail);
        },
      }, ['Cram List']));
    }

    stack.appendChild(el('div', { className: 'card wordlist-detail-header' }, [
      detail.description ? el('p', { className: 'muted' }, [detail.description]) : null,
      el('div', { className: 'pill-row' }, [
        el('span', { className: 'pill' }, [
          `${detail.itemCount} word${detail.itemCount === 1 ? '' : 's'}`,
        ]),
      ]),
      topActions,
      el('div', { className: 'toolbar-actions wordlist-enroll-bar' }, [modeSelect, enrollBtn]),
    ]));

    if (!detail.items || !detail.items.length) {
      stack.appendChild(el('div', { className: 'card wordlist-empty' }, [
        el('p', { className: 'muted' }, [
          'This list has no words yet. Open any word in Dictionary, Reader, or Lessons to tag it here.',
        ]),
      ]));
    } else {
      const itemsBox = el('div', { className: 'progress-stack wordlist-items' });
      for (const item of detail.items) {
        const itemActions = el('div', { className: 'toolbar-actions' });
        if (typeof openEntryDetail === 'function') {
          itemActions.appendChild(el('button', {
            type: 'button',
            className: 'btn secondary small',
            onClick: () => {
              closeModal();
              openEntryDetail(item.entryId);
            },
          }, ['Inspect']));
        }
        itemActions.appendChild(el('button', {
          type: 'button',
          className: 'btn secondary small',
          onClick: async () => {
            try {
              await apiRequest(`/api/wordlists/${detail.id}/items/${item.entryId}`, {
                method: 'DELETE',
              });
              notify(`Removed ${item.simplified} from "${detail.name}".`, 'ok');
              await refreshListsAndNotify();
              await renderDetail(detail.id);
            } catch (err) {
              notify(parseErrorMessage(err, 'Could not remove item.'), 'error');
              await renderDetail(detail.id);
            }
          },
        }, ['Remove']));

        itemsBox.appendChild(el('div', { className: 'card wordlist-item-row' }, [
          el('div', { className: 'entry-top' }, [
            el('div', { className: 'wordlist-item-word' }, [
              el('span', { className: 'hanzi-word', lang: 'zh-Hans' }, [item.simplified]),
              el('span', { className: 'pinyin-text' }, [item.primaryPinyin || '']),
            ]),
            hskBadge(item.hskLevel),
          ]),
          item.primaryDefinition
            ? el('div', { className: 'muted wordlist-item-def' }, [item.primaryDefinition])
            : null,
          itemActions,
        ]));
      }
      stack.appendChild(itemsBox);
    }

    modalBodyEl.appendChild(stack);
  }

  async function openModal(initialListId = null) {
    statusBannerText = '';
    statusBannerVariant = '';
    editingListId = null;
    pendingDeleteId = null;
    const modal = ensureModal();
    modal.classList.remove('hidden');
    if (initialListId) {
      await renderDetail(initialListId);
    } else {
      await renderOverview();
    }
  }

  return {
    openModal,
    openManager: openModal,
    closeModal,
    getLists,
    invalidateCache,
    populateListSelect,
    getActiveListId: () => activeDetailId,
  };
}

/**
 * Renders an inline word-list bookmark/tagger control inside a container element
 * (e.g., Dictionary entry detail modal, Reader word lookup modal, or Lesson word card).
 *
 * @param {HTMLElement} container
 * @param {number} entryId
 * @param {object} [options]
 * @param {(url: string, init?: RequestInit) => Promise<any>} [options.apiRequest]
 * @param {(message: string, variant?: string) => void} [options.showToast]
 * @param {(lists: Array<any>) => void} [options.onListsChanged]
 * @returns {{element: HTMLElement, refresh: () => Promise<void>, dispose: () => void}}
 */
export function createEntryListTagger(
  container,
  entryId,
  {
    apiRequest = defaultApiRequest,
    showToast = null,
    onListsChanged = null,
  } = {},
) {
  let disposed = false;
  let showQuickCreate = false;

  const root = el('div', { className: 'wordlist-tagger' });
  const headerRow = el('div', { className: 'wordlist-tagger-header' }, [
    el('strong', { className: 'wordlist-tagger-title' }, ['Word Lists']),
  ]);
  const newListToggle = el('button', {
    type: 'button',
    className: 'btn secondary small wordlist-quick-toggle',
    onClick: () => {
      showQuickCreate = !showQuickCreate;
      quickForm.classList.toggle('hidden', !showQuickCreate);
      if (showQuickCreate) {
        quickInput.focus();
      }
    },
  }, ['+ New list']);
  headerRow.appendChild(newListToggle);

  const chipList = el('div', { className: 'wordlist-tagger-list' });
  const statusEl = el('div', { className: 'muted wordlist-tagger-status', 'aria-live': 'polite' });

  const quickInput = el('input', {
    type: 'text',
    className: 'wordlist-input',
    maxlength: '60',
    placeholder: 'List name...',
    'aria-label': 'New word list name',
  });
  const quickSubmit = el('button', { type: 'submit', className: 'btn primary small' }, ['Create & Tag']);
  const quickForm = el('form', {
    className: 'wordlist-quick-form hidden',
    onSubmit: async (event) => {
      event.preventDefault();
      const name = quickInput.value.trim();
      if (!name) {
        statusEl.textContent = 'Enter a list name.';
        return;
      }
      quickSubmit.disabled = true;
      statusEl.textContent = '';
      try {
        const created = await apiRequest('/api/wordlists', {
          method: 'POST',
          body: JSON.stringify({ name, description: '' }),
        });
        await apiRequest(`/api/wordlists/${created.id}/items`, {
          method: 'POST',
          body: JSON.stringify({ entryId: Number(entryId) }),
        });
        quickInput.value = '';
        showQuickCreate = false;
        quickForm.classList.add('hidden');
        if (typeof showToast === 'function') {
          showToast(`Added word to "${created.name}".`, 'ok');
        }
        await refresh(true);
      } catch (err) {
        statusEl.textContent = parseErrorMessage(err, 'Could not create list.');
      } finally {
        quickSubmit.disabled = false;
      }
    },
  }, [quickInput, quickSubmit]);

  root.appendChild(headerRow);
  root.appendChild(chipList);
  root.appendChild(quickForm);
  root.appendChild(statusEl);

  if (container) {
    container.appendChild(root);
  }

  async function refresh(notifyParent = false) {
    if (disposed) {
      return;
    }
    clearNode(chipList);
    chipList.appendChild(el('span', { className: 'muted' }, ['Loading lists...']));
    try {
      const [lists, memberIds] = await Promise.all([
        apiRequest('/api/wordlists'),
        apiRequest(`/api/wordlists/by-entry/${encodeURIComponent(entryId)}`),
      ]);
      if (disposed) {
        return;
      }
      const safeLists = Array.isArray(lists) ? lists : [];
      const memberSet = new Set(Array.isArray(memberIds) ? memberIds.map(Number) : []);

      clearNode(chipList);
      if (!safeLists.length) {
        chipList.appendChild(el('span', { className: 'muted' }, [
          'No lists yet — tap "+ New list" to bookmark this word.',
        ]));
      } else {
        for (const list of safeLists) {
          const isChecked = memberSet.has(Number(list.id));
          const checkbox = el('input', {
            type: 'checkbox',
            checked: isChecked,
            onChange: async () => {
              checkbox.disabled = true;
              statusEl.textContent = '';
              try {
                if (checkbox.checked) {
                  await apiRequest(`/api/wordlists/${list.id}/items`, {
                    method: 'POST',
                    body: JSON.stringify({ entryId: Number(entryId) }),
                  });
                  if (typeof showToast === 'function') {
                    showToast(`Added to "${list.name}".`, 'ok');
                  }
                } else {
                  await apiRequest(`/api/wordlists/${list.id}/items/${encodeURIComponent(entryId)}`, {
                    method: 'DELETE',
                  });
                  if (typeof showToast === 'function') {
                    showToast(`Removed from "${list.name}".`, 'ok');
                  }
                }
                if (typeof onListsChanged === 'function') {
                  const updatedLists = await apiRequest('/api/wordlists');
                  onListsChanged(Array.isArray(updatedLists) ? updatedLists : []);
                }
              } catch (err) {
                checkbox.checked = !checkbox.checked;
                statusEl.textContent = parseErrorMessage(err, 'Could not update list membership.');
              } finally {
                checkbox.disabled = false;
              }
            },
          });
          chipList.appendChild(el('label', { className: 'checkbox-label wordlist-tagger-chip' }, [
            checkbox,
            el('span', {}, [list.name]),
          ]));
        }
      }

      if (notifyParent && typeof onListsChanged === 'function') {
        onListsChanged(safeLists);
      }
    } catch (err) {
      if (disposed) {
        return;
      }
      clearNode(chipList);
      statusEl.textContent = parseErrorMessage(err, 'Unable to load word lists.');
    }
  }

  refresh(false);

  return {
    element: root,
    refresh: () => refresh(false),
    dispose: () => {
      disposed = true;
      if (root.parentNode) {
        root.parentNode.removeChild(root);
      }
    },
  };
}
