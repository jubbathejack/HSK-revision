/**
 * WaniKani-inspired calm Session-End Summary card rendered in #srs-stage when a flashcard
 * session completes. Shows accuracy, elapsed time, tier promotions, streak freeze status,
 * and one-tap drilling of missed items.
 * Strictly CSP-safe: createElement/textContent only, zero raw HTML injection, zero inline styles.
 */

function formatElapsed(ms) {
  const totalSec = Math.max(1, Math.round((Number(ms) || 0) / 1000));
  const min = Math.floor(totalSec / 60);
  const sec = totalSec % 60;
  if (min <= 0) return `${sec}s`;
  return `${min}m ${sec}s`;
}

function formatTier(tier) {
  const key = String(tier || 'seen').toLowerCase();
  return key.charAt(0).toUpperCase() + key.slice(1);
}

/**
 * Renders the session summary card node.
 * @param {Function} el
 * @param {{
 *   stats: {
 *     reviewed: number,
 *     correct: number,
 *     startedAt: number,
 *     promotions: Array<{ simplified: string, fromTier: string, toTier: string }>,
 *     missedCards: Array<any>
 *   },
 *   streakDays?: number,
 *   streakFreezesAvailable?: number,
 *   canUndo?: boolean,
 *   onUndo?: () => void,
 *   onDrillMissed?: (cards: Array<any>) => void,
 *   onLoadMore?: () => void
 * }} options
 * @returns {HTMLElement}
 */
export function renderSessionSummaryCard(el, {
  stats,
  streakDays = 0,
  streakFreezesAvailable = 0,
  canUndo = false,
  onUndo,
  onDrillMissed,
  onLoadMore,
}) {
  const reviewed = Math.max(0, Number(stats?.reviewed) || 0);
  const correct = Math.max(0, Number(stats?.correct) || 0);
  const accuracyPct = reviewed > 0 ? Math.round((correct * 100) / reviewed) : 0;
  const elapsedLabel = formatElapsed(Date.now() - (stats?.startedAt || Date.now()));
  const promotions = Array.isArray(stats?.promotions) ? stats.promotions : [];
  const missedCards = Array.isArray(stats?.missedCards) ? stats.missedCards : [];

  const headline = accuracyPct >= 90
    ? 'Crisp session — great retention!'
    : accuracyPct >= 70
      ? 'Solid session complete!'
      : 'Good reps — review your misses to lock them in.';

  const pills = [
    el('span', { className: 'pill status-completed' }, ['Session Complete']),
    streakDays > 0
      ? el('span', { className: 'pill' }, [`${streakDays} ${streakDays === 1 ? 'day' : 'days'} streak`])
      : null,
    streakFreezesAvailable > 0
      ? el('span', { className: 'pill streak-freeze-pill' }, [
        `❄ ${streakFreezesAvailable} streak ${streakFreezesAvailable === 1 ? 'freeze' : 'freezes'} ready`,
      ])
      : null,
  ];

  const statsRow = el('div', { className: 'summary-stats-grid' }, [
    el('div', { className: 'stat-box' }, [
      el('div', { className: 'muted' }, ['Reviewed']),
      el('div', { className: 'stat-value' }, [String(reviewed)]),
    ]),
    el('div', { className: 'stat-box' }, [
      el('div', { className: 'muted' }, ['Accuracy']),
      el('div', { className: 'stat-value' }, [`${accuracyPct}%`]),
    ]),
    el('div', { className: 'stat-box' }, [
      el('div', { className: 'muted' }, ['Time']),
      el('div', { className: 'stat-value' }, [elapsedLabel]),
    ]),
  ]);

  let promoSection = null;
  if (promotions.length > 0) {
    promoSection = el('div', { className: 'summary-section' }, [
      el('h3', { className: 'summary-section-title' }, [`Tier Promotions (${promotions.length})`]),
      el('div', { className: 'summary-promo-row' }, promotions.slice(0, 12).map((p) => el('span', {
        className: `pill tier-pill tier-${String(p.toTier || 'learning').toLowerCase()}`,
      }, [
        el('span', { lang: 'zh-Hans' }, [p.simplified]),
        ` · ${formatTier(p.fromTier)} → ${formatTier(p.toTier)}`,
      ]))),
    ]);
  }

  let missedSection = null;
  if (missedCards.length > 0) {
    missedSection = el('div', { className: 'summary-section' }, [
      el('h3', { className: 'summary-section-title' }, [`Missed Items (${missedCards.length})`]),
      el('div', { className: 'summary-missed-grid' }, missedCards.slice(0, 12).map((card) => {
        const reading = (card.readings && card.readings[0]) || {};
        return el('div', { className: 'summary-missed-tile' }, [
          el('div', { className: 'summary-missed-hanzi', lang: 'zh-Hans' }, [card.simplified || '']),
          reading.pinyinTone ? el('div', { className: 'pinyin-text' }, [reading.pinyinTone]) : null,
          reading.fullDefinition ? el('div', { className: 'muted summary-missed-def' }, [reading.fullDefinition]) : null,
        ]);
      })),
    ]);
  }

  const actions = el('div', { className: 'toolbar-actions summary-actions' }, [
    missedCards.length > 0 && typeof onDrillMissed === 'function'
      ? el('button', {
        type: 'button',
        className: 'btn primary',
        onClick: () => onDrillMissed(missedCards),
      }, [`Drill ${missedCards.length} Missed ${missedCards.length === 1 ? 'Item' : 'Items'}`])
      : null,
    canUndo && typeof onUndo === 'function'
      ? el('button', {
        type: 'button',
        className: 'btn secondary',
        onClick: onUndo,
      }, ['↶ Undo Last Review'])
      : null,
    typeof onLoadMore === 'function'
      ? el('button', {
        type: 'button',
        className: missedCards.length > 0 ? 'btn secondary' : 'btn primary',
        onClick: onLoadMore,
      }, ['Load More Cards'])
      : null,
  ]);

  return el('div', { className: 'card flashcard session-summary-card' }, [
    el('div', { className: 'pill-row summary-pills' }, pills),
    el('h2', { className: 'summary-heading' }, [headline]),
    statsRow,
    promoSection,
    missedSection,
    actions,
  ]);
}
