/**
 * Pleco (.txt / XML), Skritter CSV, and Anki TSV import/export modal dialog.
 * Strictly CSP-safe: DOM built via createElement/textContent, zero raw HTML injection, zero inline styles.
 */

function el(tag, attrs = {}, children = []) {
  const node = document.createElement(tag);
  for (const [k, v] of Object.entries(attrs)) {
    if (v === undefined || v === null) continue;
    if (k === 'className') node.className = v;
    else if (k === 'onClick') node.addEventListener('click', v);
    else if (k === 'onChange') node.addEventListener('change', v);
    else if (k === 'disabled') node.disabled = Boolean(v);
    else if (k === 'checked') node.checked = Boolean(v);
    else if (k === 'value') node.value = String(v);
    else node.setAttribute(k, String(v));
  }
  for (const child of children) {
    if (child === undefined || child === null) continue;
    node.append(child instanceof Node ? child : document.createTextNode(String(child)));
  }
  return node;
}

function clearNode(node) {
  while (node.firstChild) {
    node.removeChild(node.firstChild);
  }
}

let activeDialog = null;

/**
 * Opens the native modal Import / Export Interop dialog.
 * @param {{
 *   apiRequest: Function,
 *   showToast?: (message: string, variant?: string) => void,
 *   wordLists?: Array<{ id: number, name: string }>,
 *   onImported?: () => void
 * }} options
 */
export function openInteropDialog({
  apiRequest,
  showToast = () => {},
  wordLists = [],
  onImported,
}) {
  if (activeDialog && activeDialog.isConnected) {
    activeDialog.remove();
    activeDialog = null;
  }

  let activeTab = 'export';
  const body = el('div', { className: 'interop-body' });

  const exportTabBtn = el('button', {
    type: 'button',
    className: 'btn primary small',
    onClick: () => {
      activeTab = 'export';
      syncTabs();
      renderBody();
    },
  }, ['Export Decks']);

  const importTabBtn = el('button', {
    type: 'button',
    className: 'btn secondary small',
    onClick: () => {
      activeTab = 'import';
      syncTabs();
      renderBody();
    },
  }, ['Import Decks']);

  function syncTabs() {
    exportTabBtn.className = `btn small ${activeTab === 'export' ? 'primary' : 'secondary'}`;
    importTabBtn.className = `btn small ${activeTab === 'import' ? 'primary' : 'secondary'}`;
    exportTabBtn.setAttribute('aria-pressed', activeTab === 'export' ? 'true' : 'false');
    importTabBtn.setAttribute('aria-pressed', activeTab === 'import' ? 'true' : 'false');
  }

  function renderExportPane() {
    const formatSelect = el('select', { id: 'interop-export-format', 'aria-label': 'Export format' }, [
      el('option', { value: 'pleco_txt' }, ['Pleco Flashcards (.txt)']),
      el('option', { value: 'pleco_xml' }, ['Pleco Flashcards XML (.xml)']),
      el('option', { value: 'skritter_csv' }, ['Skritter CSV (.csv)']),
      el('option', { value: 'anki_tsv' }, ['Anki TSV (.tsv)']),
    ]);

    const scopeSelect = el('select', { id: 'interop-export-scope', 'aria-label': 'Export scope' }, [
      el('option', { value: 'srs' }, ['My Enrolled SRS Words']),
      el('option', { value: 'level' }, ['HSK 3.0 Level']),
      wordLists.length > 0 ? el('option', { value: 'list' }, ['Custom Word List']) : null,
    ]);

    const levelSelect = el('select', { id: 'interop-export-level', 'aria-label': 'HSK level to export' }, [
      el('option', { value: '1' }, ['HSK 1']),
      el('option', { value: '2' }, ['HSK 2']),
      el('option', { value: '3' }, ['HSK 3']),
      el('option', { value: '4' }, ['HSK 4']),
      el('option', { value: '5' }, ['HSK 5']),
      el('option', { value: '6' }, ['HSK 6']),
      el('option', { value: '7' }, ['HSK 7–9']),
    ]);

    const listSelect = el('select', { id: 'interop-export-list', 'aria-label': 'Word list to export' },
      wordLists.map((l) => el('option', { value: String(l.id) }, [l.name])));

    const levelWrap = el('div', { className: 'interop-field hidden' }, [
      el('label', { for: 'interop-export-level', className: 'onboarding-label' }, ['HSK Level']),
      levelSelect,
    ]);
    const listWrap = el('div', { className: 'interop-field hidden' }, [
      el('label', { for: 'interop-export-list', className: 'onboarding-label' }, ['Custom Word List']),
      listSelect,
    ]);

    const syncScope = () => {
      levelWrap.classList.toggle('hidden', scopeSelect.value !== 'level');
      listWrap.classList.toggle('hidden', scopeSelect.value !== 'list');
    };
    scopeSelect.addEventListener('change', syncScope);
    syncScope();

    const status = el('div', { className: 'feedback-banner hidden', 'aria-live': 'polite' });

    const downloadBtn = el('button', {
      type: 'button',
      className: 'btn primary',
      onClick: async () => {
        downloadBtn.disabled = true;
        status.className = 'feedback-banner info';
        status.textContent = 'Generating offline export file…';
        try {
          const params = new URLSearchParams({
            format: formatSelect.value,
            scope: scopeSelect.value,
          });
          if (scopeSelect.value === 'level') params.set('level', levelSelect.value);
          if (scopeSelect.value === 'list' && listSelect.value) params.set('listId', listSelect.value);

          const res = await fetch(`/api/interop/export?${params.toString()}`, {
            credentials: 'same-origin',
          });
          if (!res.ok) {
            const msg = await res.text();
            throw new Error(msg || `Export failed (HTTP ${res.status})`);
          }
          const blob = await res.blob();
          const disp = res.headers.get('Content-Disposition') || '';
          const match = /filename="([^"]+)"/.exec(disp);
          const filename = match ? match[1] : `hsk3-export-${formatSelect.value}`;
          const url = URL.createObjectURL(blob);
          const a = document.createElement('a');
          a.href = url;
          a.download = filename;
          document.body.appendChild(a);
          a.click();
          a.remove();
          URL.revokeObjectURL(url);

          status.className = 'feedback-banner ok';
          status.textContent = `Downloaded ${filename}.`;
          showToast(`Exported ${filename}.`, 'ok');
        } catch (err) {
          status.className = 'feedback-banner bad';
          status.textContent = err?.message || 'Could not export vocabulary.';
        } finally {
          downloadBtn.disabled = false;
        }
      },
    }, ['Download Export']);

    body.appendChild(el('p', { className: 'muted interop-intro' }, [
      'Export your enrolled SRS words, any custom list, or a full HSK 3.0 level into Pleco, Skritter, or Anki format — 100% locally.',
    ]));
    body.appendChild(el('div', { className: 'interop-field' }, [
      el('label', { for: 'interop-export-format', className: 'onboarding-label' }, ['Format']),
      formatSelect,
    ]));
    body.appendChild(el('div', { className: 'interop-field' }, [
      el('label', { for: 'interop-export-scope', className: 'onboarding-label' }, ['Scope']),
      scopeSelect,
    ]));
    body.appendChild(levelWrap);
    body.appendChild(listWrap);
    body.appendChild(status);
    body.appendChild(el('div', { className: 'interop-footer' }, [downloadBtn]));
  }

  function renderImportPane() {
    const fileInput = el('input', {
      type: 'file',
      id: 'interop-import-file',
      accept: '.txt,.csv,.tsv,.xml',
      className: 'interop-file-input',
    });

    const formatSelect = el('select', { id: 'interop-import-format', 'aria-label': 'Import format' }, [
      el('option', { value: 'auto' }, ['Auto-Detect Format']),
      el('option', { value: 'pleco_txt' }, ['Pleco Flashcards (.txt)']),
      el('option', { value: 'pleco_xml' }, ['Pleco XML (.xml)']),
      el('option', { value: 'skritter_csv' }, ['Skritter CSV (.csv)']),
      el('option', { value: 'anki_tsv' }, ['Anki TSV (.tsv)']),
    ]);

    const textarea = el('textarea', {
      id: 'interop-import-text',
      className: 'interop-textarea',
      rows: '6',
      lang: 'zh-Hans',
      placeholder: 'Paste Pleco .txt, Pleco XML, Skritter CSV, or Anki TSV rows here…',
    });

    fileInput.addEventListener('change', async () => {
      const file = fileInput.files?.[0];
      if (!file) return;
      try {
        textarea.value = await file.text();
      } catch (_err) {
        showToast('Could not read the selected file.', 'error');
      }
    });

    const listNameInput = el('input', {
      type: 'text',
      id: 'interop-list-name',
      className: 'onboarding-date-input interop-list-input',
      maxlength: '120',
      placeholder: 'Optional Word List name (e.g. Pleco Imports)',
    });

    const enrollCheckbox = el('input', { type: 'checkbox', id: 'interop-enroll-srs', checked: true });
    const markKnownCheckbox = el('input', { type: 'checkbox', id: 'interop-mark-known' });
    markKnownCheckbox.addEventListener('change', () => {
      if (markKnownCheckbox.checked) enrollCheckbox.checked = false;
    });

    const status = el('div', { className: 'feedback-banner hidden', 'aria-live': 'polite' });
    const previewBox = el('div', { className: 'interop-preview-box hidden' });

    const renderPreview = (res) => {
      clearNode(previewBox);
      previewBox.classList.remove('hidden');
      const pills = [
        el('span', { className: 'pill' }, [`Format: ${res.detectedFormat}`]),
        el('span', { className: 'pill status-completed' }, [`${res.matchedCount} matched`]),
        el('span', { className: 'pill' }, [`${res.unmatchedCount} unmatched`]),
      ];
      previewBox.appendChild(el('div', { className: 'pill-row interop-preview-pills' }, pills));

      if (Array.isArray(res.sampleMatched) && res.sampleMatched.length > 0) {
        previewBox.appendChild(el('div', { className: 'interop-sample-label muted' }, ['Sample matches:']));
        previewBox.appendChild(el('div', { className: 'interop-sample-chips' },
          res.sampleMatched.slice(0, 12).map((m) => el('span', {
            className: 'pill',
            lang: 'zh-Hans',
          }, [`${m.simplified} (HSK ${m.hskLevel >= 7 ? '7–9' : m.hskLevel})`]))));
      }
      if (Array.isArray(res.sampleUnmatched) && res.sampleUnmatched.length > 0) {
        previewBox.appendChild(el('div', { className: 'interop-sample-label muted' }, [
          `Unmatched: ${res.sampleUnmatched.slice(0, 8).join(', ')}`,
        ]));
      }
    };

    const runImport = async (dryRun) => {
      const content = textarea.value.trim();
      if (!content) {
        status.className = 'feedback-banner bad';
        status.textContent = 'Paste text or choose a file before running preview/import.';
        return;
      }
      previewBtn.disabled = true;
      importBtn.disabled = true;
      status.className = 'feedback-banner info';
      status.textContent = dryRun ? 'Checking matches against HSK 3.0…' : 'Importing matched words…';
      try {
        const res = await apiRequest('/api/interop/import', {
          method: 'POST',
          body: JSON.stringify({
            content,
            format: formatSelect.value,
            listName: listNameInput.value.trim() || null,
            enrollSrs: Boolean(enrollCheckbox.checked),
            markKnown: Boolean(markKnownCheckbox.checked),
            dryRun,
          }),
        });
        renderPreview(res);
        if (dryRun) {
          status.className = 'feedback-banner ok';
          status.textContent = `Preview complete: ${res.matchedCount} HSK 3.0 match${res.matchedCount === 1 ? '' : 'es'} ready to import.`;
        } else {
          const parts = [`Matched ${res.matchedCount} words`];
          if (res.addedToListCount > 0 && res.targetListName) {
            parts.push(`added ${res.addedToListCount} to "${res.targetListName}"`);
          }
          if (res.enrolledCardsCount > 0) {
            parts.push(`enrolled ${res.enrolledCardsCount} into SRS`);
          }
          if (res.markedKnownCount > 0) {
            parts.push(`marked ${res.markedKnownCount} known`);
          }
          const msg = `${parts.join(' · ')}.`;
          status.className = 'feedback-banner ok';
          status.textContent = msg;
          showToast(msg, 'ok');
          if (typeof onImported === 'function') onImported(res);
        }
      } catch (err) {
        status.className = 'feedback-banner bad';
        status.textContent = err?.message || 'Import failed.';
      } finally {
        previewBtn.disabled = false;
        importBtn.disabled = false;
      }
    };

    const previewBtn = el('button', {
      type: 'button',
      className: 'btn secondary',
      onClick: () => runImport(true),
    }, ['Preview Match']);

    const importBtn = el('button', {
      type: 'button',
      className: 'btn primary',
      onClick: () => runImport(false),
    }, ['Import Matched Words']);

    body.appendChild(el('p', { className: 'muted interop-intro' }, [
      'Upload or paste Pleco .txt/XML, Skritter CSV, or Anki TSV lists. Traditional variants automatically map to Simplified HSK 3.0 entries via CC-CEDICT.',
    ]));
    body.appendChild(el('div', { className: 'interop-field' }, [
      el('label', { for: 'interop-import-file', className: 'onboarding-label' }, ['Choose File (optional)']),
      fileInput,
    ]));
    body.appendChild(el('div', { className: 'interop-field' }, [
      el('label', { for: 'interop-import-format', className: 'onboarding-label' }, ['Format']),
      formatSelect,
    ]));
    body.appendChild(el('div', { className: 'interop-field' }, [
      el('label', { for: 'interop-import-text', className: 'onboarding-label' }, ['Deck Text']),
      textarea,
    ]));
    body.appendChild(el('div', { className: 'interop-field' }, [
      el('label', { for: 'interop-list-name', className: 'onboarding-label' }, ['Save Into Word List (optional)']),
      listNameInput,
    ]));
    body.appendChild(el('div', { className: 'interop-checks' }, [
      el('label', { className: 'checkbox-label' }, [enrollCheckbox, 'Enroll matched words into SRS']),
      el('label', { className: 'checkbox-label' }, [markKnownCheckbox, 'Mark matched words as Known']),
    ]));
    body.appendChild(status);
    body.appendChild(previewBox);
    body.appendChild(el('div', { className: 'interop-footer' }, [previewBtn, importBtn]));
  }

  function renderBody() {
    clearNode(body);
    if (activeTab === 'export') {
      renderExportPane();
    } else {
      renderImportPane();
    }
  }

  const closeForm = el('form', { method: 'dialog' }, [
    el('button', { type: 'submit', className: 'btn secondary small' }, ['Close']),
  ]);

  const dialog = el('dialog', {
    className: 'interop-dialog',
    closedby: 'any',
    'aria-labelledby': 'interop-dialog-title',
  }, [
    el('div', { className: 'onboarding-dialog-header' }, [
      el('h2', { id: 'interop-dialog-title', className: 'dialog-title' }, ['Pleco / Skritter / Anki Interop']),
      closeForm,
    ]),
    el('div', { className: 'interop-tabs', role: 'group', 'aria-label': 'Interop mode' }, [
      exportTabBtn,
      importTabBtn,
    ]),
    body,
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

  syncTabs();
  renderBody();
  document.body.appendChild(dialog);
  activeDialog = dialog;
  if (typeof dialog.showModal === 'function') dialog.showModal();
}
