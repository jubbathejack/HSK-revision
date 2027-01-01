import { apiRequest } from './api.js';

const SVG_NS = 'http://www.w3.org/2000/svg';

/**
 * Geometric SVG primitives describing all 12 Unicode Ideographic Description Characters
 * (U+2FF0..U+2FFB) so IDS structures render cleanly without relying on font glyph coverage.
 */
const IDS_OPERATORS = {
  '\u2FF0': {
    label: 'Left-to-right',
    shapes: [
      { tag: 'rect', attrs: { x: '1.5', y: '1.5', width: '13', height: '13' } },
      { tag: 'line', attrs: { x1: '8', y1: '1.5', x2: '8', y2: '14.5' } },
    ],
  },
  '\u2FF1': {
    label: 'Top-to-bottom',
    shapes: [
      { tag: 'rect', attrs: { x: '1.5', y: '1.5', width: '13', height: '13' } },
      { tag: 'line', attrs: { x1: '1.5', y1: '8', x2: '14.5', y2: '8' } },
    ],
  },
  '\u2FF2': {
    label: 'Left-to-middle-and-right',
    shapes: [
      { tag: 'rect', attrs: { x: '1.5', y: '1.5', width: '13', height: '13' } },
      { tag: 'line', attrs: { x1: '5.8', y1: '1.5', x2: '5.8', y2: '14.5' } },
      { tag: 'line', attrs: { x1: '10.2', y1: '1.5', x2: '10.2', y2: '14.5' } },
    ],
  },
  '\u2FF3': {
    label: 'Above-to-middle-and-below',
    shapes: [
      { tag: 'rect', attrs: { x: '1.5', y: '1.5', width: '13', height: '13' } },
      { tag: 'line', attrs: { x1: '1.5', y1: '5.8', x2: '14.5', y2: '5.8' } },
      { tag: 'line', attrs: { x1: '1.5', y1: '10.2', x2: '14.5', y2: '10.2' } },
    ],
  },
  '\u2FF4': {
    label: 'Full surround',
    shapes: [
      { tag: 'rect', attrs: { x: '1.5', y: '1.5', width: '13', height: '13' } },
      { tag: 'rect', attrs: { x: '5', y: '5', width: '6', height: '6' } },
    ],
  },
  '\u2FF5': {
    label: 'Surround from above',
    shapes: [
      { tag: 'path', attrs: { d: 'M1.5 14.5 V1.5 H14.5 V14.5' } },
      { tag: 'rect', attrs: { x: '5', y: '6.5', width: '6', height: '7.5' } },
    ],
  },
  '\u2FF6': {
    label: 'Surround from below',
    shapes: [
      { tag: 'path', attrs: { d: 'M1.5 1.5 V14.5 H14.5 V1.5' } },
      { tag: 'rect', attrs: { x: '5', y: '2', width: '6', height: '7.5' } },
    ],
  },
  '\u2FF7': {
    label: 'Surround from left',
    shapes: [
      { tag: 'path', attrs: { d: 'M14.5 1.5 H1.5 V14.5 H14.5' } },
      { tag: 'rect', attrs: { x: '6.5', y: '5', width: '7.5', height: '6' } },
    ],
  },
  '\u2FF8': {
    label: 'Surround from upper left',
    shapes: [
      { tag: 'path', attrs: { d: 'M1.5 14.5 V1.5 H14.5' } },
      { tag: 'rect', attrs: { x: '6', y: '6', width: '8', height: '8' } },
    ],
  },
  '\u2FF9': {
    label: 'Surround from upper right',
    shapes: [
      { tag: 'path', attrs: { d: 'M1.5 1.5 H14.5 V14.5' } },
      { tag: 'rect', attrs: { x: '2', y: '6', width: '8', height: '8' } },
    ],
  },
  '\u2FFA': {
    label: 'Surround from lower left',
    shapes: [
      { tag: 'path', attrs: { d: 'M1.5 1.5 V14.5 H14.5' } },
      { tag: 'rect', attrs: { x: '6', y: '2', width: '8', height: '8' } },
    ],
  },
  '\u2FFB': {
    label: 'Overlaid',
    shapes: [
      { tag: 'rect', attrs: { x: '1.5', y: '1.5', width: '9', height: '9' } },
      { tag: 'rect', attrs: { x: '5.5', y: '5.5', width: '9', height: '9' } },
    ],
  },
};

/**
 * Renders a Make Me a Hanzi IDS decomposition string using crisp inline SVG icons for
 * Ideographic Description Characters (U+2FF0..U+2FFB) instead of relying on font glyphs.
 * @param {string} decomposition
 * @param {{prefix?: string, className?: string}} [options]
 * @returns {HTMLSpanElement}
 */
export function renderIdsDecomposition(decomposition, { prefix = '', className = '' } = {}) {
  const wrapper = document.createElement('span');
  wrapper.className = className ? `ids-decomposition ${className}` : 'ids-decomposition';
  wrapper.setAttribute('lang', 'zh-Hans');

  if (prefix) {
    wrapper.appendChild(document.createTextNode(prefix));
  }

  if (!decomposition) {
    wrapper.appendChild(document.createTextNode('—'));
    return wrapper;
  }

  for (const ch of decomposition) {
    const op = IDS_OPERATORS[ch];
    if (op) {
      const iconWrap = document.createElement('span');
      iconWrap.className = 'ids-op-wrap';
      iconWrap.setAttribute('title', `${op.label} (${ch})`);

      const svg = document.createElementNS(SVG_NS, 'svg');
      svg.setAttribute('class', 'ids-op-icon');
      svg.setAttribute('viewBox', '0 0 16 16');
      svg.setAttribute('role', 'img');
      svg.setAttribute('aria-label', op.label);
      for (const shape of op.shapes) {
        const node = document.createElementNS(SVG_NS, shape.tag);
        for (const [k, v] of Object.entries(shape.attrs)) {
          node.setAttribute(k, v);
        }
        svg.appendChild(node);
      }
      iconWrap.appendChild(svg);
      wrapper.appendChild(iconWrap);
    } else if (ch === '？' || ch === '?') {
      const unk = document.createElement('span');
      unk.className = 'ids-unknown';
      unk.setAttribute('title', 'Unencoded component');
      unk.textContent = '?';
      wrapper.appendChild(unk);
    } else {
      wrapper.appendChild(document.createTextNode(ch));
    }
  }

  return wrapper;
}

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

const ETYMOLOGY_LABELS = {
  pictophonetic: 'Pictophonetic 形声',
  ideographic: 'Ideographic 会意',
  pictographic: 'Pictographic 象形',
};

/**
 * Builds a reusable etymology & mnemonic card showing character formation type, phonetic and
 * semantic component chips, mnemonic hint, and optional component color legend swatches.
 * @param {Function} el
 * @param {{ etymology?: { type?: string, hint?: string, phonetic?: string, semantic?: string } | null, strokeComponents?: Array<number|null> }} charData
 * @param {{ onComponentClick?: (comp: string) => void }} [options]
 * @returns {HTMLElement | null}
 */
export function buildEtymologyCard(el, charData, { onComponentClick } = {}) {
  const ety = charData?.etymology;
  const strokeComps = Array.isArray(charData?.strokeComponents)
    ? charData.strokeComponents.filter((v) => Number.isInteger(v) && v >= 0)
    : [];
  const distinctComps = [...new Set(strokeComps)].sort((a, b) => a - b);
  const hasEty = Boolean(ety && (ety.type || ety.hint || ety.phonetic || ety.semantic));
  if (!hasEty && distinctComps.length < 2) {
    return null;
  }

  const card = el('div', { className: 'etymology-card' });

  if (hasEty) {
    const headerRow = el('div', { className: 'etymology-chip-row' });
    if (ety.type) {
      const label = ETYMOLOGY_LABELS[ety.type.toLowerCase()] || ety.type;
      headerRow.appendChild(el('span', { className: 'pill etymology-type-pill', lang: 'zh-Hans' }, [label]));
    }
    if (ety.phonetic) {
      const phonText = `🔊 Sound: ${ety.phonetic}`;
      headerRow.appendChild(onComponentClick
        ? el('button', {
          type: 'button',
          className: 'component-pill etymology-phonetic-pill',
          lang: 'zh-Hans',
          onClick: () => onComponentClick(ety.phonetic),
        }, [phonText])
        : el('span', { className: 'component-pill etymology-phonetic-pill', lang: 'zh-Hans' }, [phonText]));
    }
    if (ety.semantic) {
      const semText = `💡 Meaning: ${ety.semantic}`;
      headerRow.appendChild(onComponentClick
        ? el('button', {
          type: 'button',
          className: 'component-pill etymology-semantic-pill',
          lang: 'zh-Hans',
          onClick: () => onComponentClick(ety.semantic),
        }, [semText])
        : el('span', { className: 'component-pill etymology-semantic-pill', lang: 'zh-Hans' }, [semText]));
    }
    card.appendChild(headerRow);
    if (ety.hint) {
      card.appendChild(el('p', { className: 'etymology-hint' }, [ety.hint]));
    }
  }

  if (distinctComps.length >= 2) {
    const idsParts = extractIdsComponents(charData?.decomposition || '', '');
    const legendRow = el('div', { className: 'etymology-legend-row' }, [
      el('span', { className: 'muted' }, ['Stroke components:']),
      ...distinctComps.slice(0, 4).map((idx) => {
        const glyph = idsParts[idx] || '';
        let roleHint = '';
        if (glyph && ety?.semantic && glyph === ety.semantic) {
          roleHint = ' · meaning';
        } else if (glyph && ety?.phonetic && glyph === ety.phonetic) {
          roleHint = ' · sound';
        }
        const label = glyph ? `${glyph}${roleHint}` : `Part ${idx + 1}`;
        return onComponentClick && glyph
          ? el('button', {
            type: 'button',
            className: `etymology-comp-swatch comp-${idx % 4}`,
            lang: 'zh-Hans',
            onClick: () => onComponentClick(glyph),
          }, [label])
          : el('span', {
            className: `etymology-comp-swatch comp-${idx % 4}`,
            lang: glyph ? 'zh-Hans' : null,
          }, [label]);
      }),
    ]);
    card.appendChild(legendRow);
  }

  return card;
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
            el('div', { className: 'muted component-def-line' }, item.primaryDefinition
              ? [item.primaryDefinition]
              : (item.decomposition ? [renderIdsDecomposition(item.decomposition)] : [''])),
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
