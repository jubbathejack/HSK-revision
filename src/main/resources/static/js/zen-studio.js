/**
 * Manages Zen Studio Mode (`body.zen-session-active`) hiding persistent navigation chrome
 * and showing the slim 48px session bar with progress tracking and quick actions.
 *
 * @param {{ onExit?: (mode: string | null) => void }} [options]
 */
export function createZenStudioController({ onExit } = {}) {
  const exitBtn = document.getElementById('zen-exit-btn');
  const titleEl = document.getElementById('zen-title');
  const counterEl = document.getElementById('zen-counter');
  const progressEl = document.getElementById('zen-progress');
  const actionsEl = document.getElementById('zen-actions');

  let activeMode = null;

  function clearActions() {
    if (!actionsEl) return;
    while (actionsEl.firstChild) {
      actionsEl.removeChild(actionsEl.firstChild);
    }
  }

  function applyModeClasses(mode) {
    document.body.classList.remove(
      'zen-mode-flashcards',
      'zen-mode-handwriting',
      'zen-mode-quiz',
      'zen-mode-mock_exam',
      'zen-chars-open',
    );
    if (mode) {
      document.body.classList.add(`zen-mode-${mode}`);
    }
  }

  function updateProgress({ current = 0, total = 0, title = null } = {}) {
    if (title !== null && titleEl) {
      titleEl.textContent = String(title);
    }
    const safeTotal = Math.max(0, Number(total) || 0);
    const safeCurrent = Math.max(0, Math.min(safeTotal || Number(current) || 0, Number(current) || 0));
    if (counterEl) {
      counterEl.textContent = safeTotal > 0 ? `${safeCurrent}/${safeTotal}` : '';
    }
    if (progressEl) {
      progressEl.max = String(Math.max(1, safeTotal));
      progressEl.value = String(safeTotal > 0 ? safeCurrent : 0);
    }
  }

  function enter({ mode = 'flashcards', title = 'Studio', current = 0, total = 0, actions = [] } = {}) {
    activeMode = mode;
    document.body.classList.add('zen-session-active');
    applyModeClasses(mode);
    updateProgress({ current, total, title });
    clearActions();
    if (actionsEl && Array.isArray(actions)) {
      for (const node of actions) {
        if (node instanceof Node) {
          actionsEl.appendChild(node);
        }
      }
    }
  }

  function toggleCharsDrawer(force) {
    if (typeof force === 'boolean') {
      document.body.classList.toggle('zen-chars-open', force);
    } else {
      document.body.classList.toggle('zen-chars-open');
    }
    return document.body.classList.contains('zen-chars-open');
  }

  function exit(notifyCallback = true) {
    const previousMode = activeMode;
    activeMode = null;
    document.body.classList.remove('zen-session-active');
    applyModeClasses(null);
    clearActions();
    if (notifyCallback && previousMode && typeof onExit === 'function') {
      onExit(previousMode);
    }
  }

  exitBtn?.addEventListener('click', () => exit(true));

  return {
    enter,
    updateProgress,
    toggleCharsDrawer,
    exit,
    isActive: () => Boolean(activeMode),
    getMode: () => activeMode,
  };
}
