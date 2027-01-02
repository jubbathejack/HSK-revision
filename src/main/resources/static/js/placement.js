/**
 * 3-minute adaptive staircase HSK 3.0 placement test dialog.
 * Strictly CSP-safe: DOM built via createElement/textContent, zero raw HTML injection, zero inline styles.
 */

/**
 * Minimal safe DOM builder.
 * @param {string} tag
 * @param {Record<string, any>} [attrs]
 * @param {Array<Node|string|null|undefined>} [children]
 * @returns {HTMLElement}
 */
function el(tag, attrs = {}, children = []) {
  const node = document.createElement(tag);
  for (const [k, v] of Object.entries(attrs)) {
    if (v === undefined || v === null) continue;
    if (k === 'className') node.className = v;
    else if (k === 'onClick') node.addEventListener('click', v);
    else if (k === 'disabled') node.disabled = Boolean(v);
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
 * Opens the native modal adaptive placement test dialog.
 * @param {{
 *   apiRequest: Function,
 *   formatHskLevel: Function,
 *   onApplied?: (prefs: object) => void
 * }} options
 */
export function openPlacementDialog({ apiRequest, formatHskLevel, onApplied }) {
  if (activeDialog && activeDialog.isConnected) {
    activeDialog.remove();
    activeDialog = null;
  }

  const body = el('div', { className: 'placement-body' }, [
    el('p', { className: 'muted' }, ['Preparing your adaptive placement check…']),
  ]);

  const titleEl = el('h2', { id: 'placement-dialog-title', className: 'dialog-title' }, [
    '3-Min Adaptive Placement Check',
  ]);
  const closeForm = el('form', { method: 'dialog' }, [
    el('button', { type: 'submit', className: 'btn secondary small' }, ['Close']),
  ]);

  const dialog = el('dialog', {
    id: 'placement-dialog',
    className: 'placement-dialog',
    closedby: 'any',
    'aria-labelledby': 'placement-dialog-title',
  }, [
    el('div', { className: 'placement-dialog-header' }, [titleEl, closeForm]),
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

  document.body.appendChild(dialog);
  activeDialog = dialog;
  if (typeof dialog.showModal === 'function') dialog.showModal();

  let sessionId = '';
  let answering = false;

  const renderResult = (result) => {
    clearNode(body);
    const levelLabel = result.recommendedLabel || `HSK ${formatHskLevel(result.recommendedLevel)}`;
    const breakdownRows = (result.breakdown || []).map((row) => el('div', { className: 'placement-breakdown-row' }, [
      el('span', { className: 'pill' }, [`HSK ${formatHskLevel(row.hskLevel)}`]),
      el('progress', {
        className: 'curriculum-progress',
        value: String(row.correct),
        max: String(Math.max(1, row.asked)),
      }),
      el('span', { className: 'muted' }, [`${row.correct}/${row.asked}`]),
    ]));

    const status = el('div', { className: 'feedback-banner hidden', 'aria-live': 'polite' });
    const applyBtn = el('button', {
      type: 'button',
      className: 'btn primary',
      onClick: async () => {
        applyBtn.disabled = true;
        try {
          const prefs = await apiRequest('/api/placement/apply', {
            method: 'POST',
            body: JSON.stringify({ recommendedLevel: result.recommendedLevel }),
          });
          if (typeof onApplied === 'function') onApplied(prefs);
          dialog.close();
        } catch (err) {
          applyBtn.disabled = false;
          status.className = 'feedback-banner bad';
          status.textContent = err.message || 'Could not apply placement recommendation.';
        }
      },
    }, [`Apply ${levelLabel} as My Focus`]);

    body.appendChild(el('div', { className: 'placement-result' }, [
      el('div', { className: 'pill-row' }, [
        el('span', { className: 'pill status-completed' }, ['Calibration Complete']),
        el('span', { className: 'pill' }, [`${result.accuracyPct}% accuracy (${result.correctCount}/${result.totalQuestions})`]),
      ]),
      el('h3', { className: 'placement-result-heading' }, [`Recommended Start: ${levelLabel}`]),
      el('p', { className: 'muted' }, [
        'We will focus your Today hub, study recommendations, and target level on this band. You can always jump freely to any HSK level.',
      ]),
      breakdownRows.length ? el('div', { className: 'placement-breakdown' }, breakdownRows) : null,
      status,
      el('div', { className: 'placement-actions' }, [
        applyBtn,
        el('button', { type: 'button', className: 'btn secondary', onClick: () => dialog.close() }, ['Keep Current Goal']),
      ]),
    ]));
  };

  const renderQuestion = (q) => {
    clearNode(body);
    const feedback = el('div', { className: 'feedback-banner hidden', 'aria-live': 'polite' });
    const nextBtn = el('button', {
      type: 'button',
      className: 'btn primary hidden',
    }, ['Next Question →']);

    const optionButtons = (q.options || []).map((opt) => el('button', {
      type: 'button',
      className: 'btn secondary placement-option-btn',
      lang: q.questionType === 'meaning_to_hanzi' ? 'zh-Hans' : undefined,
      onClick: async () => {
        if (answering) return;
        answering = true;
        optionButtons.forEach((b) => { b.disabled = true; });
        try {
          const res = await apiRequest('/api/placement/answer', {
            method: 'POST',
            body: JSON.stringify({ sessionId, selectedOption: opt.value }),
          });
          optionButtons.forEach((b, i) => {
            const val = q.options[i]?.value;
            if (val === res.expectedAnswer) b.classList.add('placement-opt-correct');
            else if (val === opt.value && !res.correct) b.classList.add('placement-opt-wrong');
          });
          feedback.className = `feedback-banner ${res.correct ? 'ok' : 'bad'}`;
          feedback.textContent = res.explanation || (res.correct ? 'Correct!' : `Answer: ${res.expectedAnswer}`);
          nextBtn.textContent = res.done ? 'See Recommendation →' : 'Next Question →';
          nextBtn.classList.remove('hidden');
          nextBtn.onclick = () => {
            answering = false;
            if (res.done && res.result) renderResult(res.result);
            else if (res.nextQuestion) renderQuestion(res.nextQuestion);
          };
        } catch (err) {
          answering = false;
          optionButtons.forEach((b) => { b.disabled = false; });
          feedback.className = 'feedback-banner bad';
          feedback.textContent = err.message || 'Could not submit answer.';
        }
      },
    }, [opt.label]));

    body.appendChild(el('div', { className: 'placement-step-meta' }, [
      el('span', { className: 'pill' }, [`Question ${q.stepIndex + 1} / ${q.totalSteps}`]),
      el('span', { className: 'pill' }, [`Probing HSK ${formatHskLevel(q.hskLevel)}`]),
    ]));
    body.appendChild(el('progress', {
      className: 'curriculum-progress placement-progress',
      value: String(q.stepIndex + 1),
      max: String(Math.max(1, q.totalSteps)),
    }));
    body.appendChild(el('div', {
      className: q.questionType === 'meaning_to_hanzi' ? 'placement-prompt' : 'placement-prompt placement-prompt-hanzi',
      lang: q.questionType === 'meaning_to_hanzi' ? undefined : 'zh-Hans',
    }, [q.prompt]));
    body.appendChild(el('p', { className: 'muted placement-subprompt' }, [q.subPrompt || '']));
    body.appendChild(el('div', { className: 'placement-option-grid' }, optionButtons));
    body.appendChild(feedback);
    body.appendChild(el('div', { className: 'placement-actions' }, [nextBtn]));
  };

  apiRequest('/api/placement/start', { method: 'POST' })
    .then((res) => {
      if (!dialog.isConnected) return;
      sessionId = res.sessionId;
      renderQuestion(res.question);
    })
    .catch((err) => {
      if (!dialog.isConnected) return;
      clearNode(body);
      body.appendChild(el('div', { className: 'feedback-banner bad' }, [
        err.message || 'Could not start placement test.',
      ]));
    });
}
