/**
 * Singleton offline audio player backed by a single HTMLAudioElement for reliable
 * playback and HTTP Range streaming on iOS/iPadOS Safari and desktop browsers.
 * Prefers dedicated native 0.75x TTS slow clips (?speed=slow) when available and
 * falls back seamlessly to browser playbackRate = 0.75 if a slow clip is absent.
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

    this.audio.addEventListener('ended', () => this.clearActiveState());
    this.audio.addEventListener('error', () => {
      if (!this.isAttemptingNativeSlow) {
        this.clearActiveState();
      }
    });
    this.audio.addEventListener('pause', () => {
      if (this.audio.ended || this.audio.currentTime === 0) {
        this.clearActiveState();
      }
    });

    this.refreshCapabilities();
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
   * Plays an offline pronunciation clip by key at the requested speed.
   * When rate < 1.0 and native slow audio is available, streams ?speed=slow at 1.0x
   * playbackRate so formants remain smooth without WSOLA artifacts.
   * @param {string} clipKey
   * @param {{ rate?: number, buttonEl?: HTMLElement | null }} [options]
   */
  async play(clipKey, options = {}) {
    if (!clipKey) return;
    const rate = options.rate || 1.0;
    const buttonEl = options.buttonEl || null;

    if (this.activeButton === buttonEl && !this.audio.paused) {
      this.stop();
      return;
    }

    this.stop();
    const seq = ++this.playSequence;
    this.activeClipKey = clipKey;
    this.activeButton = buttonEl;
    if (this.activeButton) {
      this.activeButton.classList.add('is-playing');
    }

    const wantsSlow = rate < 1.0;
    const tryNativeSlow = wantsSlow
      && this.nativeSlowAvailable !== false
      && !this.missingSlowKeys.has(clipKey);

    const normalSrc = `/api/audio/${encodeURIComponent(clipKey)}`;
    const src = tryNativeSlow ? `${normalSrc}?speed=slow` : normalSrc;

    if (this.audio.getAttribute('src') !== src) {
      this.audio.src = src;
    }
    this.audio.currentTime = 0;
    if (tryNativeSlow) {
      this.audio.playbackRate = 1.0;
    } else {
      this.audio.playbackRate = rate;
      this.applyPreservesPitch();
    }

    this.isAttemptingNativeSlow = tryNativeSlow;
    try {
      await this.audio.play();
      this.isAttemptingNativeSlow = false;
    } catch (_err) {
      this.isAttemptingNativeSlow = false;
      if (tryNativeSlow && seq === this.playSequence) {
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
            this.clearActiveState();
          }
          return;
        }
      }
      if (seq === this.playSequence) {
        this.clearActiveState();
      }
    }
  }

  /**
   * Stops any active audio playback and resets button highlight state.
   */
  stop() {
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
    this.clearActiveState();
  }

  /**
   * Clears playing visual indicator on the previously active button.
   */
  clearActiveState() {
    if (this.activeButton) {
      this.activeButton.classList.remove('is-playing');
    }
    this.activeButton = null;
    this.activeClipKey = null;
  }
}

export const audioPlayer = new AudioPlayer();

/**
 * Builds touch-friendly normal (1.0x) and optional slow (0.75x) audio playback buttons
 * using safe DOM element creation without innerHTML or inline styles.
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
