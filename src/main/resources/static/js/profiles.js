import { apiRequest as defaultApiRequest } from './api.js';

/**
 * Preset avatar palette matching backend ProfileService defaults plus two accents.
 * Mapped strictly to semantic CSS classes `.profile-color-0..7` (zero inline styles).
 */
const PRESET_COLORS = [
  { hex: '#b53a2d', label: 'Cinnabar Red', cls: 'profile-color-0' },
  { hex: '#2d6a4f', label: 'Jade Green', cls: 'profile-color-1' },
  { hex: '#1d5f8a', label: 'Indigo Blue', cls: 'profile-color-2' },
  { hex: '#7b4b94', label: 'Plum Purple', cls: 'profile-color-3' },
  { hex: '#b5651d', label: 'Ochre Amber', cls: 'profile-color-4' },
  { hex: '#2a7f7f', label: 'Teal', cls: 'profile-color-5' },
  { hex: '#9d4edd', label: 'Orchid', cls: 'profile-color-6' },
  { hex: '#495057', label: 'Ink Slate', cls: 'profile-color-7' },
];

/**
 * Safe DOM element builder using standard DOM APIs with zero HTML injection or inline styles.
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
    } else if (key === 'onSubmit') {
      node.addEventListener('submit', value);
    } else if (key === 'disabled') {
      node.disabled = Boolean(value);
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
    if (typeof child === 'string' || typeof child === 'number') {
      node.appendChild(document.createTextNode(String(child)));
    } else {
      node.appendChild(child);
    }
  }
  return node;
}

/**
 * Clears all child nodes from a DOM container safely.
 * @param {HTMLElement} node
 */
function clearNode(node) {
  while (node.firstChild) {
    node.removeChild(node.firstChild);
  }
}

/**
 * Maps a hex avatar color string to one of `.profile-color-0..7` without inline styles.
 * @param {string|null|undefined} avatarColor
 * @returns {string}
 */
function resolveColorClass(avatarColor) {
  const normalized = typeof avatarColor === 'string' ? avatarColor.trim().toLowerCase() : '';
  const exact = PRESET_COLORS.find((c) => c.hex === normalized);
  if (exact) {
    return exact.cls;
  }
  if (!normalized) {
    return PRESET_COLORS[0].cls;
  }
  let hash = 0;
  for (let i = 0; i < normalized.length; i++) {
    hash = ((hash << 5) - hash + normalized.charCodeAt(i)) | 0;
  }
  const idx = Math.abs(hash) % PRESET_COLORS.length;
  return PRESET_COLORS[idx].cls;
}

/**
 * Builds a clickable swatch palette for choosing a profile avatar color without inline styles.
 * @param {string} initialHex
 * @param {(hex: string) => void} onSelect
 * @returns {HTMLElement}
 */
function buildColorSwatchRow(initialHex, onSelect) {
  let selectedHex = (initialHex || PRESET_COLORS[0].hex).toLowerCase();
  if (!PRESET_COLORS.some((c) => c.hex === selectedHex)) {
    selectedHex = PRESET_COLORS[0].hex;
  }
  const buttons = [];
  const row = el('div', {
    className: 'profile-swatch-row',
    role: 'radiogroup',
    'aria-label': 'Profile avatar color',
  });

  const syncSelection = () => {
    for (const item of buttons) {
      const isSelected = item.hex === selectedHex;
      item.btn.classList.toggle('is-selected', isSelected);
      item.btn.setAttribute('aria-checked', isSelected ? 'true' : 'false');
    }
  };

  for (const preset of PRESET_COLORS) {
    const btn = el('button', {
      type: 'button',
      role: 'radio',
      className: `profile-swatch-btn ${preset.cls}`,
      'aria-label': preset.label,
      title: preset.label,
      onClick: (ev) => {
        ev.stopPropagation();
        selectedHex = preset.hex;
        syncSelection();
        onSelect(preset.hex);
      },
    }, [
      el('span', { className: 'sr-only' }, [preset.label]),
    ]);
    buttons.push({ hex: preset.hex, btn });
    row.appendChild(btn);
  }
  syncSelection();
  return row;
}

/**
 * Creates the controller managing passwordless household learner profiles:
 * top-bar profile switcher pill button and accessible Profile Switcher & Manager modal.
 *
 * @param {object} [options]
 * @param {(url: string, init?: RequestInit) => Promise<any>} [options.apiRequest]
 * @param {(message: string, variant?: string) => void} [options.showToast]
 * @param {(profile: any) => void | Promise<void>} [options.onProfileChanged]
 */
export function createProfilesController({
  apiRequest = defaultApiRequest,
  showToast = null,
  onProfileChanged = null,
} = {}) {
  let triggerBtn = null;
  let modalEl = null;
  let modalBodyEl = null;
  let previouslyFocused = null;

  let activeProfileId = 1;
  let profiles = [];
  let fromHeader = false;
  let resolutionSource = 'default';

  let editingProfileId = null;
  let pendingDeleteId = null;
  let newProfileColor = PRESET_COLORS[1].hex;
  let bannerText = '';
  let bannerVariant = '';

  function notify(message, variant = 'info') {
    bannerText = message;
    bannerVariant = variant;
    if (typeof showToast === 'function') {
      showToast(message, variant);
    }
  }

  function getActiveProfile() {
    return profiles.find((p) => Number(p.id) === Number(activeProfileId)) || profiles[0] || null;
  }

  /**
   * Updates the top-bar profile pill button with the active profile's avatar dot and name.
   */
  function updateTriggerButton() {
    if (!triggerBtn) {
      return;
    }
    const active = getActiveProfile();
    clearNode(triggerBtn);
    const colorCls = resolveColorClass(active && active.avatarColor);
    const label = active && active.name ? active.name : 'Default';
    triggerBtn.appendChild(el('span', {
      className: `profile-avatar-dot ${colorCls}`,
      'aria-hidden': 'true',
    }));
    triggerBtn.appendChild(el('span', { className: 'profile-pill-name' }, [label]));
    triggerBtn.appendChild(el('span', { className: 'profile-pill-caret', 'aria-hidden': 'true' }, ['▾']));
    triggerBtn.setAttribute('aria-label', `Active profile: ${label}. Switch or manage profiles`);
    triggerBtn.title = `Profile: ${label}`;
  }

  /**
   * Fetches GET /api/profiles and updates local state and the top-bar button.
   * @returns {Promise<any>}
   */
  async function loadProfiles() {
    const data = await apiRequest('/api/profiles');
    activeProfileId = Number(data && (data.activeProfileId ?? data.currentProfileId ?? 1));
    profiles = Array.isArray(data && data.profiles) ? data.profiles : [];
    fromHeader = Boolean(data && data.fromHeader);
    resolutionSource = (data && data.resolutionSource) || 'default';
    updateTriggerButton();
    return data;
  }

  function ensureModal() {
    if (modalEl) {
      return modalEl;
    }
    const titleEl = el('h2', { id: 'profiles-modal-title' }, ['Learner Profiles']);
    const closeBtn = el('button', {
      type: 'button',
      className: 'btn secondary small',
      'aria-label': 'Close learner profiles',
      onClick: closeModal,
    }, ['Close']);
    modalBodyEl = el('div', { className: 'modal-body profiles-modal-body' });

    modalEl = el('div', {
      id: 'profiles-modal',
      className: 'modal profiles-modal hidden',
      role: 'dialog',
      'aria-modal': 'true',
      'aria-labelledby': 'profiles-modal-title',
    }, [
      el('div', { className: 'modal-backdrop', onClick: closeModal }),
      el('div', { className: 'modal-card profiles-modal-card' }, [
        el('div', { className: 'modal-header' }, [titleEl, closeBtn]),
        modalBodyEl,
      ]),
    ]);

    document.body.appendChild(modalEl);
    document.addEventListener('keydown', (event) => {
      if (event.key === 'Escape' && modalEl && !modalEl.classList.contains('hidden')) {
        event.preventDefault();
        closeModal();
      }
    });
    return modalEl;
  }

  function closeModal() {
    if (modalEl) {
      modalEl.classList.add('hidden');
    }
    editingProfileId = null;
    pendingDeleteId = null;
    if (previouslyFocused && typeof previouslyFocused.focus === 'function') {
      previouslyFocused.focus();
      previouslyFocused = null;
    }
  }

  function renderBanner() {
    if (!bannerText) {
      return null;
    }
    const cls = bannerVariant === 'error'
      ? ' bad'
      : bannerVariant === 'ok'
        ? ' ok'
        : ' info';
    return el('div', {
      className: `feedback-banner profiles-feedback${cls}`,
      role: 'status',
      'aria-live': 'polite',
    }, [bannerText]);
  }

  async function clearServiceWorkerProfileCache() {
    if (window.caches && typeof window.caches.keys === 'function') {
      try {
        const names = await window.caches.keys();
        await Promise.all(
          names.filter((name) => name.endsWith('-profile')).map((name) => window.caches.delete(name)),
        );
      } catch (_err) {
        // Ignore cache API failures in restricted browsing contexts.
      }
    }
    const controller = navigator.serviceWorker && navigator.serviceWorker.controller;
    if (!controller) {
      return;
    }
    await new Promise((resolve) => {
      const channel = new MessageChannel();
      const timer = window.setTimeout(resolve, 300);
      channel.port1.onmessage = () => {
        window.clearTimeout(timer);
        resolve();
      };
      try {
        controller.postMessage({ type: 'CLEAR_PROFILE_CACHE' }, [channel.port2]);
      } catch (_err) {
        window.clearTimeout(timer);
        resolve();
      }
    });
  }

  async function selectProfile(profile) {
    if (!profile || Number(profile.id) === Number(activeProfileId)) {
      return;
    }
    try {
      const selected = await apiRequest(`/api/profiles/${encodeURIComponent(profile.id)}/select`, {
        method: 'POST',
      });
      await clearServiceWorkerProfileCache();
      activeProfileId = Number(selected.id);
      await loadProfiles().catch(() => {
        updateTriggerButton();
      });
      notify(`Switched to profile "${selected.name}".`, 'ok');
      closeModal();
      if (typeof onProfileChanged === 'function') {
        await onProfileChanged(selected);
      }
    } catch (err) {
      notify(err && err.message ? err.message : 'Could not switch profile.', 'error');
      await renderModalContent();
    }
  }

  function renderEditForm(profile) {
    let editColor = profile.avatarColor || PRESET_COLORS[0].hex;
    const nameInput = el('input', {
      type: 'text',
      className: 'profile-name-input',
      maxlength: '40',
      required: 'required',
      value: profile.name,
      'aria-label': 'Edit profile name',
    });
    const saveBtn = el('button', { type: 'submit', className: 'btn primary small' }, ['Save']);

    return el('form', {
      className: 'card profile-edit-card',
      onSubmit: async (ev) => {
        ev.preventDefault();
        const trimmed = nameInput.value.trim();
        if (!trimmed) {
          notify('Profile name cannot be empty.', 'error');
          await renderModalContent();
          return;
        }
        saveBtn.disabled = true;
        try {
          const updated = await apiRequest(`/api/profiles/${encodeURIComponent(profile.id)}`, {
            method: 'PUT',
            body: JSON.stringify({
              name: trimmed,
              avatarColor: editColor,
            }),
          });
          editingProfileId = null;
          await loadProfiles();
          notify(`Updated profile "${updated.name}".`, 'ok');
          await renderModalContent();
        } catch (err) {
          saveBtn.disabled = false;
          notify(err && err.message ? err.message : 'Could not update profile.', 'error');
          await renderModalContent();
        }
      },
    }, [
      el('div', { className: 'profile-form-stack' }, [
        nameInput,
        buildColorSwatchRow(editColor, (hex) => {
          editColor = hex;
        }),
        el('div', { className: 'toolbar-actions' }, [
          saveBtn,
          el('button', {
            type: 'button',
            className: 'btn secondary small',
            onClick: () => {
              editingProfileId = null;
              renderModalContent();
            },
          }, ['Cancel']),
        ]),
      ]),
    ]);
  }

  async function renderModalContent() {
    ensureModal();
    clearNode(modalBodyEl);

    const stack = el('div', { className: 'progress-stack profiles-modal-stack' });
    const banner = renderBanner();
    if (banner) {
      stack.appendChild(banner);
    }

    stack.appendChild(el('p', { className: 'muted profiles-intro' }, [
      'Each profile keeps its own flashcards, lessons, study notes, word lists, handwriting history, and progress stats while sharing the offline dictionary and audio library.',
    ]));

    if (fromHeader) {
      stack.appendChild(el('div', { className: 'feedback-banner info' }, [
        `Active profile is currently selected via reverse-proxy header (${resolutionSource}).`,
      ]));
    }

    // Profile list
    const listWrap = el('div', { className: 'progress-stack profiles-list' });
    const canDelete = profiles.length > 1;

    for (const profile of profiles) {
      if (editingProfileId === profile.id) {
        listWrap.appendChild(renderEditForm(profile));
        continue;
      }

      const isActive = Number(profile.id) === Number(activeProfileId);
      const colorCls = resolveColorClass(profile.avatarColor);

      const metaBadges = el('div', { className: 'profile-badges' });
      if (isActive) {
        metaBadges.appendChild(el('span', { className: 'pill status-completed' }, ['Active']));
      }
      if (profile.externalUser) {
        metaBadges.appendChild(el('span', { className: 'pill' }, [`Proxy: ${profile.externalUser}`]));
      }

      const switchArea = el('button', {
        type: 'button',
        className: `profile-select-btn${isActive ? ' is-active' : ''}`,
        'aria-current': isActive ? 'true' : null,
        onClick: () => selectProfile(profile),
      }, [
        el('span', { className: `profile-avatar-dot profile-avatar-lg ${colorCls}`, 'aria-hidden': 'true' }),
        el('span', { className: 'profile-row-info' }, [
          el('strong', { className: 'profile-row-name' }, [profile.name]),
          el('span', { className: 'muted profile-row-hint' }, [
            isActive ? 'Currently active profile' : 'Tap to switch to this profile',
          ]),
        ]),
        metaBadges,
      ]);

      const actionRow = el('div', { className: 'toolbar-actions profile-row-actions' });
      if (!isActive) {
        actionRow.appendChild(el('button', {
          type: 'button',
          className: 'btn primary small',
          onClick: (ev) => {
            ev.stopPropagation();
            selectProfile(profile);
          },
        }, ['Switch']));
      }
      actionRow.appendChild(el('button', {
        type: 'button',
        className: 'btn secondary small',
        onClick: (ev) => {
          ev.stopPropagation();
          editingProfileId = profile.id;
          pendingDeleteId = null;
          renderModalContent();
        },
      }, ['Edit']));

      if (pendingDeleteId === profile.id) {
        actionRow.appendChild(el('button', {
          type: 'button',
          className: 'btn again small',
          onClick: async (ev) => {
            ev.stopPropagation();
            const deletingActive = isActive;
            try {
              await apiRequest(`/api/profiles/${encodeURIComponent(profile.id)}`, {
                method: 'DELETE',
              });
              await clearServiceWorkerProfileCache();
              pendingDeleteId = null;
              await loadProfiles();
              notify(`Deleted profile "${profile.name}".`, 'ok');
              if (deletingActive) {
                const fallback = getActiveProfile();
                closeModal();
                if (typeof onProfileChanged === 'function') {
                  await onProfileChanged(fallback);
                }
                return;
              }
              await renderModalContent();
            } catch (err) {
              notify(err && err.message ? err.message : 'Could not delete profile.', 'error');
              await renderModalContent();
            }
          },
        }, ['Confirm Delete']));
        actionRow.appendChild(el('button', {
          type: 'button',
          className: 'btn secondary small',
          onClick: (ev) => {
            ev.stopPropagation();
            pendingDeleteId = null;
            renderModalContent();
          },
        }, ['Cancel']));
      } else {
        actionRow.appendChild(el('button', {
          type: 'button',
          className: 'btn secondary small',
          disabled: !canDelete,
          title: canDelete ? `Delete ${profile.name}` : 'At least one profile must remain',
          onClick: (ev) => {
            ev.stopPropagation();
            pendingDeleteId = profile.id;
            editingProfileId = null;
            renderModalContent();
          },
        }, ['Delete']));
      }

      listWrap.appendChild(el('div', {
        className: `card profile-row-card${isActive ? ' is-active' : ''}`,
      }, [
        switchArea,
        actionRow,
      ]));
    }
    stack.appendChild(listWrap);

    // Create new profile form
    const newNameInput = el('input', {
      type: 'text',
      className: 'profile-name-input',
      maxlength: '40',
      required: 'required',
      placeholder: 'New learner name (e.g. Alex, Partner, Kids)',
      'aria-label': 'New learner profile name',
    });
    const createBtn = el('button', { type: 'submit', className: 'btn primary' }, ['Create Profile']);

    const createForm = el('form', {
      className: 'card profile-create-card',
      onSubmit: async (ev) => {
        ev.preventDefault();
        const trimmed = newNameInput.value.trim();
        if (!trimmed) {
          notify('Please enter a profile name.', 'error');
          await renderModalContent();
          return;
        }
        createBtn.disabled = true;
        try {
          const created = await apiRequest('/api/profiles', {
            method: 'POST',
            body: JSON.stringify({
              name: trimmed,
              avatarColor: newProfileColor,
            }),
          });
          newProfileColor = PRESET_COLORS[(profiles.length + 1) % PRESET_COLORS.length].hex;
          await loadProfiles();
          notify(`Created profile "${created.name}". Tap it to switch.`, 'ok');
          await renderModalContent();
        } catch (err) {
          createBtn.disabled = false;
          notify(err && err.message ? err.message : 'Could not create profile.', 'error');
          await renderModalContent();
        }
      },
    }, [
      el('h3', { className: 'profile-section-heading' }, ['Add New Profile']),
      el('div', { className: 'profile-form-stack' }, [
        newNameInput,
        buildColorSwatchRow(newProfileColor, (hex) => {
          newProfileColor = hex;
        }),
        el('div', { className: 'toolbar-actions' }, [createBtn]),
      ]),
    ]);

    stack.appendChild(createForm);
    modalBodyEl.appendChild(stack);
  }

  async function openModal() {
    previouslyFocused = document.activeElement instanceof HTMLElement
      ? document.activeElement
      : null;
    bannerText = '';
    bannerVariant = '';
    editingProfileId = null;
    pendingDeleteId = null;
    const modal = ensureModal();
    modal.classList.remove('hidden');
    clearNode(modalBodyEl);
    modalBodyEl.appendChild(el('p', { className: 'muted' }, ['Loading learner profiles…']));
    try {
      await loadProfiles();
    } catch (err) {
      notify(err && err.message ? err.message : 'Could not load learner profiles.', 'error');
    }
    await renderModalContent();
  }

  /**
   * Binds the top-bar profile switcher button and loads the initial profile list.
   * @param {HTMLElement|null} buttonEl
   * @returns {Promise<void>}
   */
  async function init(buttonEl) {
    triggerBtn = buttonEl;
    if (triggerBtn) {
      triggerBtn.addEventListener('click', () => {
        openModal();
      });
    }
    try {
      await loadProfiles();
    } catch {
      updateTriggerButton();
    }
  }

  return {
    init,
    refresh: loadProfiles,
    openModal,
    closeModal,
    getActiveProfile,
    getProfiles: () => profiles.slice(),
  };
}
