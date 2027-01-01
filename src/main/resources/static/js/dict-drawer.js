/**
 * Global Dictionary, Notes & Word Lists slide-over drawer controller backed by a native
 * modal `<dialog>` element so it opens cleanly from any pillar via header trigger or Cmd/Ctrl+K.
 *
 * @param {{
 *   dialogEl: HTMLDialogElement | null,
 *   openBtnEl: HTMLButtonElement | null,
 *   closeBtnEl: HTMLButtonElement | null,
 *   queryInputEl: HTMLInputElement | null,
 *   onFirstOpen?: () => void,
 * }} deps
 */
export function createDictionaryDrawerController({
  dialogEl,
  openBtnEl,
  closeBtnEl,
  queryInputEl,
  onFirstOpen,
}) {
  let openedOnce = false;
  let resumeAfterOverlay = false;

  function syncExpanded(expanded) {
    if (openBtnEl) {
      openBtnEl.setAttribute('aria-expanded', expanded ? 'true' : 'false');
    }
  }

  function isOpen() {
    return Boolean(dialogEl && dialogEl.open);
  }

  function open({ focusInput = true } = {}) {
    if (!dialogEl) {
      return;
    }
    resumeAfterOverlay = false;
    if (!dialogEl.open) {
      dialogEl.showModal();
    }
    syncExpanded(true);
    if (!openedOnce) {
      openedOnce = true;
      if (typeof onFirstOpen === 'function') {
        onFirstOpen();
      }
    }
    if (focusInput && queryInputEl) {
      window.setTimeout(() => {
        if (dialogEl.open) {
          queryInputEl.focus();
          queryInputEl.select();
        }
      }, 20);
    }
  }

  function close() {
    resumeAfterOverlay = false;
    if (dialogEl && dialogEl.open) {
      dialogEl.close();
    }
    syncExpanded(false);
  }

  function toggle() {
    if (isOpen()) {
      close();
    } else {
      open();
    }
  }

  /**
   * Temporarily closes the native top-layer `<dialog>` when launching a legacy modal
   * overlay (`#detail-modal`, Notes, Word Lists) so the overlay renders on top cleanly.
   */
  function suspendForOverlay() {
    if (isOpen()) {
      resumeAfterOverlay = true;
      dialogEl.close();
      syncExpanded(false);
    }
  }

  /**
   * Re-opens the drawer after a child overlay closes unless cancelled by navigation.
   */
  function resumeFromOverlay() {
    if (!resumeAfterOverlay || !dialogEl) {
      return;
    }
    resumeAfterOverlay = false;
    if (!dialogEl.open) {
      dialogEl.showModal();
      syncExpanded(true);
    }
  }

  function cancelResume() {
    resumeAfterOverlay = false;
  }

  openBtnEl?.addEventListener('click', () => open());
  closeBtnEl?.addEventListener('click', () => close());

  if (dialogEl) {
    // Light-dismiss when tapping/clicking directly on the backdrop area outside dialog contents.
    dialogEl.addEventListener('click', (ev) => {
      if (ev.target === dialogEl) {
        close();
      }
    });
    dialogEl.addEventListener('cancel', () => {
      resumeAfterOverlay = false;
      syncExpanded(false);
    });
    dialogEl.addEventListener('close', () => {
      syncExpanded(false);
    });
  }

  document.addEventListener('keydown', (ev) => {
    const isCmdK = (ev.metaKey || ev.ctrlKey) && !ev.altKey && !ev.shiftKey
      && String(ev.key || '').toLowerCase() === 'k';
    if (!isCmdK) {
      return;
    }
    ev.preventDefault();
    toggle();
  });

  return {
    open,
    close,
    toggle,
    isOpen,
    suspendForOverlay,
    resumeFromOverlay,
    cancelResume,
  };
}
