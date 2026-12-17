import { apiRequest } from './api.js';

/**
 * Controller for the 4×4 Tone-Pair Mastery Matrix & Sandhi Trainer UI across Practice and Progress tabs.
 */
export function createTonePairController({
  el,
  clearNode,
  onStartDrillSession,
  onOpenTrainerAndDrill,
}) {
  let lastLevel = 0;
  let lastDrillMode = 'speaking';
  let lastCount = 10;

  async function launchDrill({ firstTone, secondTone, sandhiRule = '' }) {
    const session = await apiRequest('/api/practice/tone-pair/start', {
      method: 'POST',
      body: JSON.stringify({
        level: lastLevel,
        firstTone,
        secondTone,
        drillMode: lastDrillMode,
        sandhiRule,
        count: lastCount,
      }),
    });
    if (onStartDrillSession) {
      const label = sandhiRule
        ? sandhiRule.replaceAll('_', ' ')
        : `T${firstTone} + T${secondTone}`;
      onStartDrillSession(session, `Tone-Pair Drill: ${label} (${lastDrillMode})`);
    }
  }

  function formatPassRate(cell) {
    if (!cell || cell.sampleCount === 0 || cell.passRate === null || cell.passRate === undefined) {
      return '—';
    }
    return `${Math.round(cell.passRate * 100)}%`;
  }

  function buildMatrixGrid(matrix, { compact = false, onCellClick }) {
    const grid = el('div', {
      className: `tone-matrix-grid${compact ? ' compact' : ''}`,
      role: 'grid',
      'aria-label': '4 by 4 Mandarin tone-pair mastery matrix',
    });

    grid.appendChild(el('div', { className: 'tone-matrix-corner' }, ['1st \\ 2nd']));
    for (let t2 = 1; t2 <= 4; t2++) {
      grid.appendChild(el('div', { className: 'tone-matrix-header' }, [`T${t2}`]));
    }

    const cellMap = new Map();
    for (const c of (matrix.cells || [])) {
      cellMap.set(`${c.firstTone}+${c.secondTone}`, c);
    }

    for (let t1 = 1; t1 <= 4; t1++) {
      grid.appendChild(el('div', { className: 'tone-matrix-row-label' }, [`T${t1}`]));
      for (let t2 = 1; t2 <= 4; t2++) {
        const cell = cellMap.get(`${t1}+${t2}`) || {
          firstTone: t1,
          secondTone: t2,
          pairCode: `${t1}+${t2}`,
          spokenPairCode: `${t1}+${t2}`,
          sandhiPair: t1 === 3 && t2 === 3,
          sampleCount: 0,
          passCount: 0,
          passRate: null,
          status: 'untested',
        };
        const isWeakest = Boolean(matrix.weakestPairCode && matrix.weakestPairCode === cell.pairCode);
        const cls = `tone-matrix-cell tp-${cell.status}${isWeakest ? ' tp-weakest' : ''}`;
        const children = [
          el('div', { className: 'tp-code' }, [
            cell.sandhiPair ? `${cell.pairCode} → ${cell.spokenPairCode}` : cell.pairCode,
          ]),
          el('div', { className: 'tp-rate' }, [formatPassRate(cell)]),
          el('div', { className: 'tp-count' }, [`n=${cell.sampleCount}`]),
        ];
        const btn = el('button', {
          type: 'button',
          className: cls,
          title: `Drill ${cell.pairCode} (${cell.sampleCount} samples)`,
          onClick: () => onCellClick(cell),
        }, children);
        grid.appendChild(btn);
      }
    }
    return grid;
  }

  /**
   * Loads historical tone-pair accuracy from the backend and renders either the full trainer
   * (in Practice) or a compact summary card (in Progress).
   * @param {HTMLElement} container
   * @param {{compact?: boolean}} [options]
   */
  async function loadAndRenderMatrix(container, { compact = false } = {}) {
    if (!container) return;
    const matrix = await apiRequest('/api/speech/tone-pairs/matrix');
    clearNode(container);

    if (compact) {
      const card = el('div', { className: 'card' }, [
        el('div', { className: 'entry-top' }, [
          el('h2', { className: 'lesson-section-heading' }, ['4×4 Tone-Pair & Sandhi Mastery']),
          el('button', {
            type: 'button',
            className: 'btn secondary small',
            onClick: () => {
              if (onOpenTrainerAndDrill) {
                onOpenTrainerAndDrill(null);
              }
            },
          }, ['Open Trainer']),
        ]),
        el('p', { className: 'muted' }, [
          matrix.totalPairSamples > 0
            ? `${matrix.totalPairSamples} tone-pair samples across ${matrix.totalAttemptsAnalyzed} speech attempts`
              + (matrix.weakestPairCode ? ` · Weakest tested pair: ${matrix.weakestPairCode}` : '')
            : 'Record speech evaluations to populate your 4×4 tone-pair accuracy matrix, or tap any cell below to drill.',
        ]),
        buildMatrixGrid(matrix, {
          compact: true,
          onCellClick: (cell) => {
            if (onOpenTrainerAndDrill) {
              onOpenTrainerAndDrill({ firstTone: cell.firstTone, secondTone: cell.secondTone, sandhiRule: '' });
            }
          },
        }),
        el('div', { className: 'pill-row sandhi-summary-pills' }, (matrix.sandhiStats || []).map((s) => el('span', {
          className: `pill tp-pill-${s.status}`,
        }, [`${s.label}: ${formatPassRate(s)} (${s.sampleCount})`]))),
      ]);
      container.appendChild(card);
      return;
    }

    const levelSel = el('select', { id: 'tp-level', 'aria-label': 'Tone-pair HSK level' }, [
      el('option', { value: '0' }, ['All HSK 1–9']),
      el('option', { value: '1' }, ['Level 1']),
      el('option', { value: '2' }, ['Level 2']),
      el('option', { value: '3' }, ['Level 3']),
      el('option', { value: '4' }, ['Level 4']),
      el('option', { value: '5' }, ['Level 5']),
      el('option', { value: '6' }, ['Level 6']),
      el('option', { value: '7' }, ['Level 7–9']),
    ]);
    levelSel.value = String(lastLevel);
    levelSel.addEventListener('change', () => {
      lastLevel = Number(levelSel.value);
    });

    const modeSel = el('select', { id: 'tp-mode', 'aria-label': 'Tone-pair drill style' }, [
      el('option', { value: 'speaking' }, ['Speaking & Tones']),
      el('option', { value: 'listening' }, ['Listening Comprehension']),
      el('option', { value: 'tone' }, ['Tone Identification']),
    ]);
    modeSel.value = lastDrillMode;
    modeSel.addEventListener('change', () => {
      lastDrillMode = modeSel.value;
    });

    const countSel = el('select', { id: 'tp-count', 'aria-label': 'Tone-pair drill count' }, [
      el('option', { value: '5' }, ['5 Words']),
      el('option', { value: '10' }, ['10 Words']),
      el('option', { value: '15' }, ['15 Words']),
    ]);
    countSel.value = String(lastCount);
    countSel.addEventListener('change', () => {
      lastCount = Number(countSel.value);
    });

    const weakestBtn = matrix.weakestPairCode
      ? el('button', {
          type: 'button',
          className: 'btn primary small',
          onClick: () => {
            const [f, s] = matrix.weakestPairCode.split('+').map(Number);
            launchDrill({ firstTone: f || 2, secondTone: s || 3 });
          },
        }, [`Drill Weakest (${matrix.weakestPairCode})`])
      : null;

    const statusBanner = el('div', { className: 'feedback-banner hidden', 'aria-live': 'polite' });

    const triggerDrill = async (spec) => {
      try {
        statusBanner.className = 'feedback-banner hidden';
        await launchDrill(spec);
      } catch (err) {
        statusBanner.className = 'feedback-banner bad';
        statusBanner.textContent = err.message || 'Could not start tone-pair drill.';
      }
    };

    const headerCard = el('div', { className: 'card' }, [
      el('div', { className: 'entry-top' }, [
        el('div', {}, [
          el('h2', { className: 'lesson-section-heading' }, ['4×4 Tone-Pair & Sandhi Trainer']),
          el('p', { className: 'muted reader-subtitle' }, [
            'Tap any tone combination (1st syllable × 2nd syllable) or sandhi rule below to launch a focused 2-character HSK drill.',
          ]),
        ]),
        weakestBtn,
      ]),
      el('div', { className: 'toolbar tone-pair-toolbar' }, [
        levelSel,
        modeSel,
        countSel,
        el('button', {
          type: 'button',
          className: 'btn secondary',
          onClick: () => loadAndRenderMatrix(container, { compact: false }),
        }, ['Refresh Matrix']),
      ]),
      el('div', { className: 'pill-row' }, [
        el('span', { className: 'pill' }, [`Attempts analyzed: ${matrix.totalAttemptsAnalyzed}`]),
        el('span', { className: 'pill' }, [`Pair samples: ${matrix.totalPairSamples}`]),
        el('span', { className: 'pill tp-pill-strong' }, ['Strong ≥ 80%']),
        el('span', { className: 'pill tp-pill-developing' }, ['Developing 60–79%']),
        el('span', { className: 'pill tp-pill-weak' }, ['Weak < 60%']),
      ]),
      statusBanner,
      buildMatrixGrid(matrix, {
        compact: false,
        onCellClick: (cell) => triggerDrill({
          firstTone: cell.firstTone,
          secondTone: cell.secondTone,
          sandhiRule: '',
        }),
      }),
    ]);

    const sandhiGrid = el('div', { className: 'sandhi-grid' });
    for (const stat of (matrix.sandhiStats || [])) {
      const rulePair = stat.ruleKey === 'third_tone_sandhi'
        ? { firstTone: 3, secondTone: 3 }
        : stat.ruleKey === 'bu_sandhi'
          ? { firstTone: 4, secondTone: 4 }
          : stat.ruleKey === 'yi_to_t2'
            ? { firstTone: 1, secondTone: 4 }
            : { firstTone: 1, secondTone: 3 };

      sandhiGrid.appendChild(el('div', { className: `sandhi-card tp-${stat.status}` }, [
        el('div', { className: 'entry-top' }, [
          el('strong', { lang: 'zh-Hans' }, [stat.label]),
          el('span', { className: 'pill' }, [
            `${formatPassRate(stat)} · n=${stat.sampleCount}`,
          ]),
        ]),
        el('p', { className: 'muted sandhi-desc' }, [stat.description]),
        el('button', {
          type: 'button',
          className: 'btn secondary small',
          onClick: () => triggerDrill({
            firstTone: rulePair.firstTone,
            secondTone: rulePair.secondTone,
            sandhiRule: stat.ruleKey,
          }),
        }, ['Drill Sandhi Rule']),
      ]));
    }

    const sandhiCard = el('div', { className: 'card' }, [
      el('h3', { className: 'lesson-section-heading' }, ['Mandarin Tone Sandhi Rules']),
      sandhiGrid,
    ]);

    container.appendChild(headerCard);
    container.appendChild(sandhiCard);
  }

  return {
    loadAndRenderMatrix,
    launchDrill,
  };
}
