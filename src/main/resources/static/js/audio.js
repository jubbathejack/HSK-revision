const PLAYBACK_RATES = [0.6, 0.75, 0.9, 1.0, 1.15, 1.25, 1.5];
const AUTO_PAUSE_STEPS = [0, 1500, 3000];

/**
 * Singleton offline audio player backed by a single HTMLAudioElement for reliable
 * playback, HTTP Range streaming on iOS/iPadOS Safari, and persistent Commute Mode
 * playlists with continuous speed, loop, auto-pause, MediaSession, and WakeLock support.
 */
class AudioPlayer {
  constructor() {
    this.audio = new Audio();
    this.audio.preload = 'none';
    this.activeButton = null;
    this.activeClipKey = null;
    this.playSequence = 0;
    this.nativeSlowAvailable = null;
    this.missingSlowKeys = new Set();
    this.isAttemptingNativeSlow = false;

    this.playbackRate = 1.0;
    this.loopTrack = false;
    this.autoPauseMs = 0;
    this.queue = [];
    this.queueIndex = -1;
    this.autoPauseTimer = null;
    this.dockVisible = false;
    this.isPlaying = false;
    this.statusMessage = '';
    this.currentMeta = null;
    this.listeners = new Set();
    this.wakeLock = null;

    this.audio.addEventListener('play', () => {
      this.isPlaying = true;
      this.statusMessage = '';
      this.syncMediaSessionPlayback();
      this.emit();
    });
    this.audio.addEventListener('pause', () => {
      this.isPlaying = false;
      this.syncMediaSessionPlayback();
      if (this.audio.ended || this.audio.currentTime === 0) {
        this.clearActiveButtonState();
      }
      this.emit();
    });
    this.audio.addEventListener('ended', () => {
      this.handleTrackEnded();
    });
    this.audio.addEventListener('error', () => {
      if (!this.isAttemptingNativeSlow) {
        this.isPlaying = false;
        this.clearActiveButtonState();
        if (this.dockVisible) {
          this.statusMessage = 'Audio clip unavailable offline';
        }
        this.emit();
      }
    });

    this.initMediaSessionHandlers();
    this.refreshCapabilities();
  }

  /**
   * Registers a state observer receiving snapshots of mini-player state.
   * @param {(state: object) => void} listener
   * @returns {() => void} unsubscribe callback
   */
  subscribe(listener) {
    if (typeof listener !== 'function') return () => {};
    this.listeners.add(listener);
    listener(this.getState());
    return () => this.listeners.delete(listener);
  }

  /**
   * Returns a shallow snapshot of player and Commute Mode state.
   */
  getState() {
    const activeTrack = this.hasActiveQueue() ? this.queue[this.queueIndex] : null;
    return {
      visible: this.dockVisible,
      isPlaying: this.isPlaying,
      playbackRate: this.playbackRate,
      loopTrack: this.loopTrack,
      autoPauseMs: this.autoPauseMs,
      queueLength: this.queue.length,
      queueIndex: this.queueIndex,
      hasQueue: this.hasActiveQueue(),
      activeClipKey: this.activeClipKey,
      title: activeTrack?.title || this.currentMeta?.title || '',
      pinyin: activeTrack?.pinyin || this.currentMeta?.pinyin || '',
      translation: activeTrack?.translation || this.currentMeta?.translation || '',
      statusMessage: this.statusMessage,
    };
  }

  /**
   * Returns true when a Commute Mode playlist is active.
   * @returns {boolean}
   */
  hasActiveQueue() {
    return this.queue.length > 0 && this.queueIndex >= 0 && this.queueIndex < this.queue.length;
  }

  /**
   * Emits state snapshots to all subscribers.
   */
  emit() {
    const snapshot = this.getState();
    for (const fn of this.listeners) {
      try {
        fn(snapshot);
      } catch (_err) {
        // Ignore observer errors so playback continues smoothly.
      }
    }
  }

  /**
   * Wires MediaSession lock-screen / AirPods transport handlers when supported.
   */
  initMediaSessionHandlers() {
    if (typeof navigator === 'undefined' || !('mediaSession' in navigator)) return;
    const ms = navigator.mediaSession;
    const trySet = (action, fn) => {
      try {
        ms.setActionHandler(action, fn);
      } catch (_err) {
        // Action unsupported in this browser.
      }
    };
    trySet('play', () => this.togglePlayPause());
    trySet('pause', () => this.togglePlayPause());
    trySet('previoustrack', () => this.prev());
    trySet('nexttrack', () => this.next());
  }

  /**
   * Updates MediaSession metadata for the active track.
   * @param {{ title?: string, pinyin?: string, translation?: string } | null} meta
   */
  syncMediaSessionMetadata(meta) {
    if (typeof navigator === 'undefined' || !('mediaSession' in navigator) || typeof MediaMetadata === 'undefined') {
      return;
    }
    if (!meta || (!meta.title && !meta.translation)) return;
    try {
      navigator.mediaSession.metadata = new MediaMetadata({
        title: meta.title || 'HSK 3.0 Audio',
        artist: meta.pinyin || 'HSK 3.0 Practice',
        album: meta.translation || 'Offline Study Studio',
      });
    } catch (_err) {
      // Ignore metadata errors on restricted browsers.
    }
  }

  /**
   * Keeps MediaSession playbackState aligned with HTMLAudioElement.
   */
  syncMediaSessionPlayback() {
    if (typeof navigator === 'undefined' || !('mediaSession' in navigator)) return;
    try {
      navigator.mediaSession.playbackState = this.isPlaying ? 'playing' : 'paused';
    } catch (_err) {
      // Ignore.
    }
  }

  /**
   * Best-effort screen wake lock request while playing a Commute Mode playlist.
   */
  async acquireWakeLock() {
    if (typeof navigator === 'undefined' || !navigator.wakeLock || this.wakeLock) return;
    try {
      this.wakeLock = await navigator.wakeLock.request('screen');
      this.wakeLock.addEventListener('release', () => {
        this.wakeLock = null;
      });
    } catch (_err) {
      this.wakeLock = null;
    }
  }

  /**
   * Releases any held screen wake lock.
   */
  releaseWakeLock() {
    if (!this.wakeLock) return;
    const lock = this.wakeLock;
    this.wakeLock = null;
    lock.release().catch(() => {});
  }

  /**
   * Cancels any pending inter-track auto-pause timer.
   */
  clearAutoPauseTimer() {
    if (this.autoPauseTimer !== null) {
      window.clearTimeout(this.autoPauseTimer);
      this.autoPauseTimer = null;
    }
  }

  /**
   * Updates cached native-slow capability state from an /api/audio/status payload.
   * @param {{ slowClips?: number } | null | undefined} status
   */
  updateCapabilities(status) {
    if (!status) return;
    this.nativeSlowAvailable = Boolean(status.slowClips && status.slowClips > 0);
  }

  /**
   * Non-blocking probe to detect whether native slow clips are indexed on the server.
   */
  async refreshCapabilities() {
    try {
      const res = await fetch('/api/audio/status', { credentials: 'same-origin' });
      if (!res.ok) return;
      const status = await res.json();
      this.updateCapabilities(status);
    } catch (_err) {
      // Ignore offline/startup probe failures; play() handles fallback dynamically.
    }
  }

  /**
   * Ensures browser pitch preservation is enabled when time-stretching fallback is used.
   */
  applyPreservesPitch() {
    if ('preservesPitch' in this.audio) {
      this.audio.preservesPitch = true;
    }
    if ('webkitPreservesPitch' in this.audio) {
      this.audio.webkitPreservesPitch = true;
    }
  }

  /**
   * Plays a Commute Mode playlist of tracks and opens the persistent mini-player dock.
   * @param {Array<{ clipKey?: string | null, title?: string, pinyin?: string, translation?: string }>} tracks
   * @param {number} [startIndex=0]
   */
  async playQueue(tracks, startIndex = 0) {
    const normalized = (Array.isArray(tracks) ? tracks : [])
      .filter((t) => t && (t.clipKey || t.title))
      .map((t) => ({
        clipKey: t.clipKey || null,
        title: String(t.title || ''),
        pinyin: String(t.pinyin || ''),
        translation: String(t.translation || ''),
      }));
    if (normalized.length === 0) return;

    this.clearAutoPauseTimer();
    this.queue = normalized;
    this.queueIndex = Math.max(0, Math.min(normalized.length - 1, Number(startIndex) || 0));
    this.dockVisible = true;
    this.statusMessage = '';
    this.acquireWakeLock();
    this.emit();
    await this.playCurrentQueueTrack();
  }

  /**
   * Plays the track at {@code this.queueIndex}.
   */
  async playCurrentQueueTrack() {
    if (!this.hasActiveQueue()) return;
    const track = this.queue[this.queueIndex];
    this.currentMeta = track;
    this.syncMediaSessionMetadata(track);
    if (!track.clipKey) {
      this.stopAudioElementOnly();
      this.statusMessage = 'No offline audio clip for this item';
      this.emit();
      return;
    }
    await this.playInternal(track.clipKey, {
      rate: this.playbackRate,
      buttonEl: null,
      meta: track,
      preserveQueue: true,
    });
  }

  /**
   * Plays an offline pronunciation clip by key at the requested speed.
   * @param {string} clipKey
   * @param {{ rate?: number, buttonEl?: HTMLElement | null, title?: string, pinyin?: string, translation?: string }} [options]
   */
  async play(clipKey, options = {}) {
    if (!clipKey) return;
    const buttonEl = options.buttonEl || null;
    if (buttonEl && this.activeButton === buttonEl && !this.audio.paused) {
      this.stop();
      return;
    }
    await this.playInternal(clipKey, {
      rate: options.rate || this.playbackRate,
      buttonEl,
      meta: {
        title: options.title || '',
        pinyin: options.pinyin || '',
        translation: options.translation || '',
      },
      preserveQueue: false,
    });
  }

  /**
   * Core clip loader supporting native slow fallback while preserving active Commute queue state.
   * @param {string} clipKey
   * @param {{ rate: number, buttonEl: HTMLElement | null, meta?: object, preserveQueue: boolean }} opts
   */
  async playInternal(clipKey, { rate, buttonEl, meta, preserveQueue }) {
    this.clearAutoPauseTimer();
    this.stopAudioElementOnly();
    const seq = ++this.playSequence;
    if (!preserveQueue) {
      this.queue = [];
      this.queueIndex = -1;
      if (meta && (meta.title || meta.pinyin || meta.translation)) {
        this.currentMeta = meta;
        this.dockVisible = true;
        this.syncMediaSessionMetadata(meta);
      }
    }
    this.activeClipKey = clipKey;
    this.activeButton = buttonEl;
    if (this.activeButton) {
      this.activeButton.classList.add('is-playing');
    }

    const wantsNativeSlow = Math.abs(rate - 0.75) < 0.01
      && this.nativeSlowAvailable !== false
      && !this.missingSlowKeys.has(clipKey);

    const normalSrc = `/api/audio/${encodeURIComponent(clipKey)}`;
    const src = wantsNativeSlow ? `${normalSrc}?speed=slow` : normalSrc;

    if (this.audio.getAttribute('src') !== src) {
      this.audio.src = src;
    }
    this.audio.currentTime = 0;
    if (wantsNativeSlow) {
      this.audio.playbackRate = 1.0;
    } else {
      this.audio.playbackRate = rate;
      this.applyPreservesPitch();
    }

    this.isAttemptingNativeSlow = wantsNativeSlow;
    this.emit();
    try {
      await this.audio.play();
      this.isAttemptingNativeSlow = false;
    } catch (_err) {
      this.isAttemptingNativeSlow = false;
      if (wantsNativeSlow && seq === this.playSequence) {
        this.missingSlowKeys.add(clipKey);
        this.activeClipKey = clipKey;
        this.activeButton = buttonEl;
        if (this.activeButton) {
          this.activeButton.classList.add('is-playing');
        }
        if (this.audio.getAttribute('src') !== normalSrc) {
          this.audio.src = normalSrc;
        }
        this.audio.currentTime = 0;
        this.audio.playbackRate = rate;
        this.applyPreservesPitch();
        try {
          await this.audio.play();
          return;
        } catch (_fallbackErr) {
          if (seq === this.playSequence) {
            this.clearActiveButtonState();
            this.isPlaying = false;
            if (this.dockVisible) {
              this.statusMessage = 'Audio clip unavailable offline';
            }
            this.emit();
          }
          return;
        }
      }
      if (seq === this.playSequence) {
        this.clearActiveButtonState();
        this.isPlaying = false;
        if (this.dockVisible) {
          this.statusMessage = 'Audio clip unavailable offline';
        }
        this.emit();
      }
    }
  }

  /**
   * Handles end-of-track transitions for looping and Commute Mode auto-advance.
   */
  handleTrackEnded() {
    this.clearActiveButtonState();
    this.isPlaying = false;
    if (this.loopTrack && this.activeClipKey) {
      const key = this.activeClipKey;
      this.playInternal(key, {
        rate: this.playbackRate,
        buttonEl: null,
        meta: this.currentMeta,
        preserveQueue: this.hasActiveQueue(),
      });
      return;
    }
    if (this.hasActiveQueue() && this.queueIndex + 1 < this.queue.length) {
      const advance = () => {
        this.autoPauseTimer = null;
        if (this.hasActiveQueue() && this.queueIndex + 1 < this.queue.length) {
          this.queueIndex += 1;
          this.playCurrentQueueTrack();
        }
      };
      if (this.autoPauseMs > 0) {
        this.statusMessage = `Pausing ${(this.autoPauseMs / 1000).toFixed(1).replace(/\.0$/, '')}s…`;
        this.emit();
        this.autoPauseTimer = window.setTimeout(advance, this.autoPauseMs);
      } else {
        advance();
      }
      return;
    }
    this.releaseWakeLock();
    this.emit();
  }

  /**
   * Toggles play/pause on the active track or restarts the current queue track.
   */
  async togglePlayPause() {
    this.clearAutoPauseTimer();
    if (!this.audio.paused) {
      this.audio.pause();
      return;
    }
    if (this.audio.getAttribute('src') && !this.audio.ended) {
      try {
        await this.audio.play();
        return;
      } catch (_err) {
        // Fall through to reload current track.
      }
    }
    if (this.hasActiveQueue()) {
      await this.playCurrentQueueTrack();
    } else if (this.activeClipKey) {
      await this.playInternal(this.activeClipKey, {
        rate: this.playbackRate,
        buttonEl: null,
        meta: this.currentMeta,
        preserveQueue: false,
      });
    }
  }

  /**
   * Jumps to the next track in the active Commute Mode playlist.
   */
  async next() {
    if (!this.hasActiveQueue() || this.queueIndex + 1 >= this.queue.length) return;
    this.clearAutoPauseTimer();
    this.queueIndex += 1;
    await this.playCurrentQueueTrack();
  }

  /**
   * Jumps to the previous track in the active Commute Mode playlist.
   */
  async prev() {
    if (!this.hasActiveQueue() || this.queueIndex <= 0) return;
    this.clearAutoPauseTimer();
    this.queueIndex -= 1;
    await this.playCurrentQueueTrack();
  }

  /**
   * Cycles continuous playback speed across preset rates (0.6×–1.5×).
   * @returns {number} updated playback rate
   */
  cyclePlaybackRate() {
    const idx = PLAYBACK_RATES.findIndex((r) => Math.abs(r - this.playbackRate) < 0.02);
    const nextIdx = (idx + 1) % PLAYBACK_RATES.length;
    this.playbackRate = PLAYBACK_RATES[nextIdx];
    if (!this.isAttemptingNativeSlow) {
      this.audio.playbackRate = this.playbackRate;
      this.applyPreservesPitch();
    }
    this.emit();
    return this.playbackRate;
  }

  /**
   * Toggles single-track A–B looping.
   * @returns {boolean} updated loop state
   */
  toggleLoopTrack() {
    this.loopTrack = !this.loopTrack;
    this.emit();
    return this.loopTrack;
  }

  /**
   * Cycles inter-track shadowing pause delay (Off / 1.5s / 3s).
   * @returns {number} updated pause duration in ms
   */
  cycleAutoPause() {
    const idx = AUTO_PAUSE_STEPS.indexOf(this.autoPauseMs);
    this.autoPauseMs = AUTO_PAUSE_STEPS[(idx + 1) % AUTO_PAUSE_STEPS.length];
    this.emit();
    return this.autoPauseMs;
  }

  /**
   * Stops playback, clears the active playlist queue, and hides the mini-player dock.
   */
  clearQueue() {
    this.clearAutoPauseTimer();
    this.queue = [];
    this.queueIndex = -1;
    this.currentMeta = null;
    this.dockVisible = false;
    this.statusMessage = '';
    this.stop();
    this.releaseWakeLock();
    this.emit();
  }

  /**
   * Pauses and resets the underlying audio element without clearing queue metadata.
   */
  stopAudioElementOnly() {
    this.playSequence += 1;
    this.isAttemptingNativeSlow = false;
    if (!this.audio.paused) {
      this.audio.pause();
    }
    if (this.audio.currentTime !== 0) {
      try {
        this.audio.currentTime = 0;
      } catch (_err) {
        // Ignore seek reset errors when metadata is not yet loaded.
      }
    }
    this.clearActiveButtonState();
    this.isPlaying = false;
  }

  /**
   * Stops any active audio playback and resets button highlight state.
   */
  stop() {
    this.clearAutoPauseTimer();
    this.stopAudioElementOnly();
    this.activeClipKey = null;
    this.emit();
  }

  /**
   * Clears playing visual indicator on the previously active inline button.
   */
  clearActiveButtonState() {
    if (this.activeButton) {
      this.activeButton.classList.remove('is-playing');
    }
    this.activeButton = null;
  }
}

export const audioPlayer = new AudioPlayer();

/**
 * Builds touch-friendly normal (1.0x) and optional slow (0.75x) audio playback buttons
 * using safe DOM element creation without raw HTML injection or inline styles.
 * @param {Function} el
 * @param {string | null | undefined} clipKey
 * @param {{ showSlow?: boolean, label?: string, compact?: boolean }} [options]
 * @returns {HTMLElement | null}
 */
export function createAudioControls(el, clipKey, options = {}) {
  if (!clipKey) {
    return null;
  }
  const showSlow = options.showSlow !== false;
  const compact = Boolean(options.compact);
  const label = options.label || 'Play pronunciation';

  const group = el('span', {
    className: compact ? 'audio-controls audio-controls-compact' : 'audio-controls',
  });

  const playBtn = el('button', {
    type: 'button',
    className: compact ? 'btn-audio btn-audio-compact' : 'btn-audio',
    'aria-label': label,
    title: label,
  }, [compact ? '▶' : '▶ Listen']);

  playBtn.addEventListener('click', (ev) => {
    ev.stopPropagation();
    audioPlayer.play(clipKey, { rate: 1.0, buttonEl: playBtn });
  });
  group.appendChild(playBtn);

  if (showSlow) {
    const slowBtn = el('button', {
      type: 'button',
      className: 'btn-audio btn-audio-slow',
      'aria-label': `${label} (slow 0.75x)`,
      title: 'Play slowly (0.75x)',
    }, ['0.75×']);
    slowBtn.addEventListener('click', (ev) => {
      ev.stopPropagation();
      audioPlayer.play(clipKey, { rate: 0.75, buttonEl: slowBtn });
    });
    group.appendChild(slowBtn);
  }

  return group;
}
