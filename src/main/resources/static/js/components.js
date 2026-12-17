import { apiRequest } from './api.js';

/**
 * Extracts distinct component characters from a Make Me a Hanzi IDS decomposition string,
 * skipping Ideographic Description Characters (U+2FF0..U+2FFF) and unknown placeholders.
 * @param {string} decomposition
 * @param {string} [radical]
 * @returns {string[]}
 */
export function extractIdsComponents(decomposition, radical = '') {
  const seen = new Set();
  if (decomposition) {
    for (const ch of decomposition) {
      const cp = ch.codePointAt(0);
      if ((cp >= 0x2ff0 && cp <= 0x2fff) || ch === '？' || ch === '?' || /\s/.test(ch)) {
        continue;
      }
      seen.add(ch);
    }
  }
  if (radical) {
    const cleanRad = radical.trim();
    if (cleanRad && cleanRad !== '？' && cleanRad !== '?') {
      seen.add(cleanRad);
    }
  }
  return [...seen];
}

/**
 * Controller for interactive radical, IDS component, and confusable-character exploration.
 */
export function createComponentExplorerController({
  el,
  clearNode,
  hskBadge,
  formatHskLevel,
  openModal,
  closeModal,
  openEntryDetailModal,
  openCharacterInHandwriting,
  startConfusableQuiz,
  onComponentFilterSelected,
}) {
  /**
   * Builds clickable radical and IDS component chips plus a Similar/Homophones trigger
   * for a single character summary or practice DTO.
   * @param {{character: string, radical?: string, decomposition?: string}} charMeta
   * @returns {HTMLElement}
   */
  function renderComponentPills(charMeta) {
    const row = el('div', { className: 'component-pill-row' });
    const radical = (charMeta.radical || '').trim();
    const parts = extractIdsComponents(charMeta.decomposition || '', radical);

    if (radical && radical !== '？' && radical !== '?') {
      row.appendChild(el('button', {
        type: 'button',
        className: 'component-pill radical-pill',
        lang: 'zh-Hans',
        onClick: (ev) => {
          ev.stopPropagation();
          openComponentModal(radical);
        },
      }, [`Radical ${radical}`]));
    }

    for (const comp of parts) {
      if (comp === radical) continue;
      row.appendChild(el('button', {
        type: 'button',
        className: 'component-pill',
        lang: 'zh-Hans',
        onClick: (ev) => {
          ev.stopPropagation();
          openComponentModal(comp);
        },
      }, [`Part ${comp}`]));
    }

    row.appendChild(el('button', {
      type: 'button',
      className: 'component-pill confusable-trigger-pill',
      onClick: (ev) => {
        ev.stopPropagation();
        openConfusablesModal(charMeta.character);
      },
    }, ['Similar & Homophones']));

    return row;
  }

  /**
   * Opens a modal listing all characters containing the clicked radical or IDS component,
   * grouped by HSK level.
   * @param {string} component
   */
  async function openComponentModal(component) {
    try {
      const data = await apiRequest(
        `/api/handwriting/components/lookup?component=${encodeURIComponent(component)}&level=0`,
      );
      const container = el('div', { className: 'progress-stack' });

      container.appendChild(el('div', { className: 'card' }, [
        el('div', { className: 'entry-top' }, [
          el('div', {}, [
            el('span', { className: 'hanzi-word', lang: 'zh-Hans' }, [data.component]),
            el('span', { className: 'muted' }, [
              ` · Found in ${data.totalCharacters} character${data.totalCharacters === 1 ? '' : 's'}`,
            ]),
          ]),
          el('button', {
            type: 'button',
            className: 'btn secondary small',
            onClick: () => {
              closeModal();
              if (onComponentFilterSelected) {
                onComponentFilterSelected(data.component);
              }
            },
          }, [`Filter Handwriting Grid by ${data.component}`]),
        ]),
      ]));

      if (!data.groups?.length) {
        container.appendChild(el('p', { className: 'muted' }, [
          'No characters found sharing this component.',
        ]));
      }

      for (const group of (data.groups || [])) {
        const groupGrid = el('div', { className: 'component-group-grid' });
        for (const item of (group.characters || [])) {
          const actionRow = el('div', { className: 'component-card-actions' }, [
            el('button', {
              type: 'button',
              className: 'btn secondary small',
              onClick: () => {
                closeModal();
                openCharacterInHandwriting(item.character);
              },
            }, ['Write']),
          ]);
          if (item.primaryEntryId) {
            actionRow.appendChild(el('button', {
              type: 'button',
              className: 'btn secondary small',
              onClick: () => openEntryDetailModal(item.primaryEntryId),
            }, ['Dict']));
          }

          groupGrid.appendChild(el('div', { className: 'component-char-card' }, [
            el('div', { className: 'entry-top' }, [
              el('span', { className: 'hanzi-word', lang: 'zh-Hans' }, [item.character]),
              el('span', { className: 'muted' }, [`${item.strokeCount} str`]),
            ]),
            el('div', { className: 'pinyin-text' }, [item.primaryPinyin || '—']),
            el('div', { className: 'muted component-def-line' }, [item.primaryDefinition || item.decomposition || '']),
            actionRow,
          ]));
        }

        container.appendChild(el('div', { className: 'card' }, [
          el('div', { className: 'entry-top' }, [
            group.hskLevel
              ? hskBadge(group.hskLevel)
              : el('span', { className: 'pill cedict' }, ['Extended Hanzi']),
            el('span', { className: 'muted' }, [
              `${group.characters.length} character${group.characters.length === 1 ? '' : 's'}`,
            ]),
          ]),
          groupGrid,
        ]));
      }

      openModal(`Component Explorer: ${component}`, container);
    } catch (err) {
      openModal('Component Lookup Error', el('p', { className: 'muted' }, [err.message]));
    }
  }

  /**
   * Opens a modal displaying visually similar characters and same-pinyin homophones
   * alongside quick links to Confusable Practice drills.
   * @param {string} ch
   */
  async function openConfusablesModal(ch) {
    try {
      const data = await apiRequest(`/api/handwriting/confusables?char=${encodeURIComponent(ch)}`);
      const container = el('div', { className: 'progress-stack' });

      container.appendChild(el('div', { className: 'card' }, [
        el('div', { className: 'entry-top' }, [
          el('span', { className: 'hanzi-hero', lang: 'zh-Hans' }, [data.character]),
          el('div', { className: 'toolbar-actions' }, [
            el('button', {
              type: 'button',
              className: 'btn primary small',
              onClick: () => {
                closeModal();
                startConfusableQuiz('confusable_choice');
              },
            }, ['Drill Confusable Choice']),
            el('button', {
              type: 'button',
              className: 'btn secondary small',
              onClick: () => {
                closeModal();
                startConfusableQuiz('confusable_handwriting');
              },
            }, ['Drill Confusable Writing']),
          ]),
        ]),
      ]));

      container.appendChild(renderConfusableSection(
        'Visually Similar Characters',
        data.visuallySimilar,
        'No close visual peers found in the HSK 1–9 stroke set.',
      ));
      container.appendChild(renderConfusableSection(
        'Same-Pinyin Homophones',
        data.homophones,
        'No single-character HSK homophones found.',
      ));

      openModal(`Confusables & Homophones: ${ch}`, container);
    } catch (err) {
      openModal('Confusable Lookup Error', el('p', { className: 'muted' }, [err.message]));
    }
  }

  function renderConfusableSection(title, items, emptyMessage) {
    const section = el('div', { className: 'card' }, [
      el('strong', {}, [title]),
    ]);
    if (!items?.length) {
      section.appendChild(el('p', { className: 'muted' }, [emptyMessage]));
      return section;
    }
    const grid = el('div', { className: 'component-group-grid' });
    for (const item of items) {
      const actions = el('div', { className: 'component-card-actions' }, [
        el('button', {
          type: 'button',
          className: 'btn secondary small',
          onClick: () => {
            closeModal();
            openCharacterInHandwriting(item.character);
          },
        }, ['Write']),
      ]);
      if (item.entryId) {
        actions.appendChild(el('button', {
          type: 'button',
          className: 'btn secondary small',
          onClick: () => openEntryDetailModal(item.entryId),
        }, ['Dict']));
      }
      grid.appendChild(el('div', { className: 'component-char-card' }, [
        el('div', { className: 'entry-top' }, [
          el('span', { className: 'hanzi-word', lang: 'zh-Hans' }, [item.character]),
          item.hskLevel ? hskBadge(item.hskLevel) : el('span', { className: 'pill' }, [`${item.strokeCount} str`]),
        ]),
        el('div', { className: 'pinyin-text' }, [item.pinyinTone || '—']),
        el('div', { className: 'muted component-def-line' }, [item.definition || '']),
        el('div', { className: 'pill confusable-reason-pill' }, [item.reason]),
        actions,
      ]));
    }
    section.appendChild(grid);
    return section;
  }

  /**
   * Populates the inline confusable & homophone comparison strip inside the Handwriting tab.
   * @param {HTMLElement} container
   * @param {string} ch
   */
  async function renderWorkspaceConfusables(container, ch) {
    if (!container) return;
    clearNode(container);
    if (!ch) return;
    try {
      const data = await apiRequest(`/api/handwriting/confusables?char=${encodeURIComponent(ch)}`);
      const hasVisual = Boolean(data.visuallySimilar?.length);
      const hasHom = Boolean(data.homophones?.length);
      if (!hasVisual && !hasHom) {
        return;
      }

      const box = el('div', { className: 'confusable-strip card' }, [
        el('div', { className: 'entry-top' }, [
          el('strong', {}, ['Confusable & Homophone Explorer']),
          el('div', { className: 'toolbar-actions' }, [
            el('button', {
              type: 'button',
              className: 'btn secondary small',
              onClick: () => openConfusablesModal(ch),
            }, ['Compare All']),
            el('button', {
              type: 'button',
              className: 'btn primary small',
              onClick: () => startConfusableQuiz('confusable_choice'),
            }, ['Drill Confusables']),
          ]),
        ]),
      ]);

      if (hasVisual) {
        box.appendChild(el('div', { className: 'confusable-chip-group' }, [
          el('span', { className: 'muted' }, ['Visually similar:']),
          el('div', { className: 'char-chip-row' }, data.visuallySimilar.slice(0, 6).map((item) => el('button', {
            type: 'button',
            className: 'btn secondary small confusable-chip',
            lang: 'zh-Hans',
            title: `${item.character} (${item.pinyinTone}) — ${item.reason}`,
            onClick: () => openCharacterInHandwriting(item.character),
          }, [`${item.character} · ${item.pinyinTone || '?'} (${item.reason})`]))),
        ]));
      }

      if (hasHom) {
        box.appendChild(el('div', { className: 'confusable-chip-group' }, [
          el('span', { className: 'muted' }, ['Homophones:']),
          el('div', { className: 'char-chip-row' }, data.homophones.slice(0, 6).map((item) => el('button', {
            type: 'button',
            className: 'btn secondary small confusable-chip',
            lang: 'zh-Hans',
            title: `${item.character} (${item.pinyinTone}) — ${item.definition}`,
            onClick: () => openCharacterInHandwriting(item.character),
          }, [`${item.character} · ${item.pinyinTone}`]))),
        ]));
      }

      container.appendChild(box);
    } catch {
      // Ignore if character has no confusable data.
    }
  }

  /**
   * Loads distinct Kangxi radicals for the Handwriting sidebar filter panel.
   * @param {number|string} level
   * @param {HTMLElement} container
   * @param {string} activeRadical
   * @param {(radical: string) => void} onSelectRadical
   */
  async function loadRadicals(level, container, activeRadical, onSelectRadical) {
    if (!container) return;
    try {
      const radicals = await apiRequest(`/api/handwriting/radicals?level=${level}`);
      clearNode(container);
      container.appendChild(el('button', {
        type: 'button',
        className: `radical-chip${!activeRadical ? ' active' : ''}`,
        onClick: () => onSelectRadical(''),
      }, ['All']));

      for (const rad of radicals) {
        container.appendChild(el('button', {
          type: 'button',
          className: `radical-chip${activeRadical === rad.radical ? ' active' : ''}`,
          lang: 'zh-Hans',
          title: `Radical ${rad.radical} (${rad.characterCount} chars, ${rad.minStrokes}–${rad.maxStrokes} strokes)`,
          onClick: () => onSelectRadical(rad.radical === activeRadical ? '' : rad.radical),
        }, [`${rad.radical} (${rad.characterCount})`]));
      }
    } catch {
      clearNode(container);
    }
  }

  return {
    renderComponentPills,
    openComponentModal,
    openConfusablesModal,
    renderWorkspaceConfusables,
    loadRadicals,
  };
}
