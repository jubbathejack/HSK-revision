/**
 * Optional zero-asset Web Audio synthesized micro-feedback chimes for handwriting
 * and study interactions. Disabled by default until enabled in Writing Canvas Settings.
 */

let audioCtx = null;
let sfxEnabled = false;

/**
 * Updates whether synthesized sound effects are enabled.
 * @param {boolean} enabled
 */
export function setSfxEnabled(enabled) {
  sfxEnabled = Boolean(enabled);
}

/**
 * Returns whether synthesized sound effects are currently enabled.
 * @returns {boolean}
 */
export function isSfxEnabled() {
  return sfxEnabled;
}

/**
 * Lazily creates or resumes the shared Web Audio context.
 * @returns {AudioContext | null}
 */
function getContext() {
  if (!sfxEnabled || typeof window === 'undefined') {
    return null;
  }
  const AudioCtx = window.AudioContext || window.webkitAudioContext;
  if (!AudioCtx) {
    return null;
  }
  try {
    if (!audioCtx) {
      audioCtx = new AudioCtx();
    }
    if (audioCtx.state === 'suspended') {
      audioCtx.resume().catch(() => {});
    }
    return audioCtx;
  } catch {
    return null;
  }
}

/**
 * Schedules a short enveloped sine/triangle tone.
 * @param {AudioContext} ctx
 * @param {number} freqHz
 * @param {number} startOffsetSec
 * @param {number} durationSec
 * @param {number} gainPeak
 * @param {'sine' | 'triangle'} [type]
 */
function playTone(ctx, freqHz, startOffsetSec, durationSec, gainPeak, type = 'sine') {
  const now = ctx.currentTime + startOffsetSec;
  const osc = ctx.createOscillator();
  const gain = ctx.createGain();
  osc.type = type;
  osc.frequency.setValueAtTime(freqHz, now);
  gain.gain.setValueAtTime(0.0001, now);
  gain.gain.exponentialRampToValueAtTime(gainPeak, now + 0.01);
  gain.gain.exponentialRampToValueAtTime(0.0001, now + durationSec);
  osc.connect(gain);
  gain.connect(ctx.destination);
  osc.start(now);
  osc.stop(now + durationSec + 0.02);
}

/**
 * Soft wooden/bamboo tick played when a drawn stroke snaps cleanly into place.
 */
export function playStrokeSnap() {
  const ctx = getContext();
  if (!ctx) return;
  playTone(ctx, 520, 0, 0.065, 0.06, 'triangle');
  playTone(ctx, 780, 0.012, 0.05, 0.035, 'sine');
}

/**
 * Warm pentatonic chord played when a character or word is completed successfully.
 */
export function playPassChime() {
  const ctx = getContext();
  if (!ctx) return;
  playTone(ctx, 523.25, 0.0, 0.22, 0.055, 'sine');
  playTone(ctx, 659.25, 0.055, 0.24, 0.05, 'sine');
  playTone(ctx, 783.99, 0.11, 0.30, 0.045, 'sine');
}

/**
 * Subtle muted low thud played when a stroke is rejected for order/direction/position.
 */
export function playRejectThud() {
  const ctx = getContext();
  if (!ctx) return;
  playTone(ctx, 185, 0, 0.11, 0.065, 'triangle');
  playTone(ctx, 140, 0.03, 0.10, 0.04, 'sine');
}
