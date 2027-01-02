/**
 * Persistent bottom Audio Mini-Player & Commute Mode dock surviving pillar switches.
 * Strictly CSP-safe: DOM built via safe element builders, zero raw HTML injection, zero inline styles.
 */

function formatRate(rate) {
  const num = Number(rate) || 1.0;
  return `${num.toFixed(num % 0.5 === 0 ? 1 : 2).replace(/\.00$/, '.0')}×`;
}

function formatPause(ms) {
  if (!ms || ms <= 0) return 'Pause: Off';
  return `Pause: ${(ms / 1000).toFixed(1).replace(/\.0$/, '')}s`;
}

/**
 * Mounts the sticky audio mini-player dock inside `#audio-mini-player` and subscribes to
 * `audioPlayer` state updates.
 * @param {{
 *   el: Function,
 *   clearNode: Function,
 *   audioPlayer: any
 * }} deps
 * @returns {{ dispose: () => void }}
 */
export function initAudioMiniPlayer({ el, clearNode, audioPlayer }) {
  const host = document.getElementById('audio-mini-player');
  if (!host || !audioPlayer || typeof audioPlayer.subscribe !== 'function') {
    return { dispose: () => {} };
  }

  const unsubscribe = audioPlayer.subscribe((state) => {
    const visible = Boolean(state && state.visible);
    host.classList.toggle('hidden', !visible);
    document.body.classList.toggle('has-mini-player', visible);
    if (!visible) {
      clearNode(host);
      return;
    }

    clearNode(host);
    const subParts = [];
    if (state.pinyin) subParts.push(state.pinyin);
    if (state.translation) subParts.push(state.translation);
    const subText = state.statusMessage || subParts.join(' · ') || 'Offline audio playback';

    const metaChildren = [
      el('div', { className: 'mini-player-title-row' }, [
        el('strong', { className: 'mini-player-title', lang: 'zh-Hans' }, [state.title || 'Audio Track']),
        state.hasQueue
          ? el('span', { className: 'pill mini-player-count' }, [`${state.queueIndex + 1} / ${state.queueLength}`])
          : null,
      ]),
      el('div', { className: 'muted mini-player-sub' }, [subText]),
    ];

    const prevBtn = el('button', {
      type: 'button',
      className: 'btn secondary small mini-player-btn',
      'aria-label': 'Previous track',
      disabled: !state.hasQueue || state.queueIndex <= 0,
      onClick: () => audioPlayer.prev(),
    }, ['⏮']);

    const playBtn = el('button', {
      type: 'button',
      className: 'btn primary small mini-player-btn mini-player-play-btn',
      'aria-label': state.isPlaying ? 'Pause audio' : 'Play audio',
      onClick: () => audioPlayer.togglePlayPause(),
    }, [state.isPlaying ? '⏸' : '▶']);

    const nextBtn = el('button', {
      type: 'button',
      className: 'btn secondary small mini-player-btn',
      'aria-label': 'Next track',
      disabled: !state.hasQueue || state.queueIndex + 1 >= state.queueLength,
      onClick: () => audioPlayer.next(),
    }, ['⏭']);

    const speedBtn = el('button', {
      type: 'button',
      className: 'btn secondary small mini-player-btn mini-player-pill-btn',
      'aria-label': 'Cycle playback speed',
      onClick: () => audioPlayer.cyclePlaybackRate(),
    }, [formatRate(state.playbackRate)]);

    const loopBtn = el('button', {
      type: 'button',
      className: `btn small mini-player-btn mini-player-pill-btn ${state.loopTrack ? 'primary' : 'secondary'}`,
      'aria-pressed': state.loopTrack ? 'true' : 'false',
      'aria-label': 'Toggle single-track loop',
      onClick: () => audioPlayer.toggleLoopTrack(),
    }, [state.loopTrack ? 'Loop: On' : 'Loop']);

    const pauseBtn = el('button', {
      type: 'button',
      className: `btn small mini-player-btn mini-player-pill-btn ${state.autoPauseMs > 0 ? 'primary' : 'secondary'}`,
      'aria-label': 'Cycle inter-track auto-pause',
      onClick: () => audioPlayer.cycleAutoPause(),
    }, [formatPause(state.autoPauseMs)]);

    const closeBtn = el('button', {
      type: 'button',
      className: 'btn secondary small mini-player-btn',
      'aria-label': 'Close mini-player',
      onClick: () => audioPlayer.clearQueue(),
    }, ['✕']);

    host.appendChild(el('div', { className: 'mini-player-inner' }, [
      el('div', { className: 'mini-player-meta' }, metaChildren),
      el('div', { className: 'mini-player-controls' }, [
        prevBtn,
        playBtn,
        nextBtn,
        speedBtn,
        loopBtn,
        pauseBtn,
        closeBtn,
      ]),
    ]));
  });

  return {
    dispose: () => {
      unsubscribe();
      document.body.classList.remove('has-mini-player');
    },
  };
}
