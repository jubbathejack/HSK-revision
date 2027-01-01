import { apiRequest, apiUpload } from './api.js';

const TARGET_SAMPLE_RATE = 16000;
let cachedCapabilities = null;

/**
 * Fetches and caches backend offline speech recognition capabilities.
 * @param {boolean} [forceRefresh]
 * @returns {Promise<{enabled: boolean, modelLoaded: boolean, modelName: string, sampleRateHz: number, maxDurationSeconds: number, maxAudioBytes: number, passThreshold: number, activeReferenceCount: number}>}
 */
export async function getSpeechCapabilities(forceRefresh = false) {
  if (cachedCapabilities && !forceRefresh) {
    return cachedCapabilities;
  }
  try {
    cachedCapabilities = await apiRequest('/api/speech/capabilities');
    return cachedCapabilities;
  } catch (_err) {
    return {
      enabled: false,
      modelLoaded: false,
      modelName: 'unavailable',
      sampleRateHz: TARGET_SAMPLE_RATE,
      maxDurationSeconds: 15,
      maxAudioBytes: 1572864,
      passThreshold: 0.75,
      activeReferenceCount: 0,
    };
  }
}

if (typeof window !== 'undefined' && typeof window.addEventListener === 'function') {
  window.addEventListener('online', () => {
    cachedCapabilities = null;
  });
}

/**
 * Decodes an uploaded browser audio file (WAV, M4A, MP3, OGG, WebM, etc.) into a 16 kHz mono
 * 16-bit PCM WAV Blob suitable for backend tone calibration.
 * @param {File} file
 * @param {number} [maxDurationSeconds]
 * @returns {Promise<Blob>}
 */
export async function decodeAudioFileToWav16kMono(file, maxDurationSeconds = 15) {
  if (!file) {
    throw new Error('Please choose an audio file.');
  }
  const arrayBuffer = await file.arrayBuffer();
  const AudioCtx = window.AudioContext || window.webkitAudioContext;
  if (!AudioCtx) {
    throw new Error('Web Audio decoding is not supported in this browser.');
  }
  const ctx = new AudioCtx();
  try {
    const decoded = await ctx.decodeAudioData(arrayBuffer);
    if (!decoded || decoded.length === 0) {
      throw new Error('Could not decode audio samples from this file.');
    }
    if (decoded.duration < 0.15) {
      throw new Error('Audio clip is too short (minimum 0.15 seconds).');
    }
    if (decoded.duration > maxDurationSeconds) {
      throw new Error(`Audio clip exceeds maximum ${maxDurationSeconds}s duration (${decoded.duration.toFixed(1)}s).`);
    }

    const channelCount = Math.max(1, decoded.numberOfChannels || 1);
    const mono = new Float32Array(decoded.length);
    if (channelCount === 1) {
      mono.set(decoded.getChannelData(0));
    } else {
      for (let ch = 0; ch < channelCount; ch++) {
        const chData = decoded.getChannelData(ch);
        for (let i = 0; i < decoded.length; i++) {
          mono[i] += chData[i] / channelCount;
        }
      }
    }
    return encodeWav16kMono([mono], decoded.sampleRate);
  } finally {
    ctx.close().catch(() => {});
  }
}

/**
 * Concatenates Float32 PCM chunks, linearly resamples to 16 kHz mono, and encodes a 44-byte RIFF/WAVE
 * 16-bit signed little-endian PCM Blob.
 * @param {Float32Array[]} chunks
 * @param {number} sourceSampleRate
 * @returns {Blob}
 */
export function encodeWav16kMono(chunks, sourceSampleRate) {
  let totalLen = 0;
  for (const chunk of chunks) {
    totalLen += chunk.length;
  }
  const merged = new Float32Array(totalLen);
  let offset = 0;
  for (const chunk of chunks) {
    merged.set(chunk, offset);
    offset += chunk.length;
  }

  let resampled;
  if (!sourceSampleRate || sourceSampleRate === TARGET_SAMPLE_RATE || totalLen === 0) {
    resampled = merged;
  } else {
    const ratio = sourceSampleRate / TARGET_SAMPLE_RATE;
    const outLen = Math.max(1, Math.round(totalLen / ratio));
    resampled = new Float32Array(outLen);
    for (let i = 0; i < outLen; i++) {
      const srcPos = i * ratio;
      const idx0 = Math.floor(srcPos);
      const idx1 = Math.min(totalLen - 1, idx0 + 1);
      const frac = srcPos - idx0;
      resampled[i] = merged[idx0] * (1 - frac) + merged[idx1] * frac;
    }
  }

  const dataByteLen = resampled.length * 2;
  const buffer = new ArrayBuffer(44 + dataByteLen);
  const view = new DataView(buffer);

  writeAscii(view, 0, 'RIFF');
  view.setUint32(4, 36 + dataByteLen, true);
  writeAscii(view, 8, 'WAVE');
  writeAscii(view, 12, 'fmt ');
  view.setUint32(16, 16, true);
  view.setUint16(20, 1, true); // PCM
  view.setUint16(22, 1, true); // Mono
  view.setUint32(24, TARGET_SAMPLE_RATE, true);
  view.setUint32(28, TARGET_SAMPLE_RATE * 2, true);
  view.setUint16(32, 2, true);
  view.setUint16(34, 16, true);
  writeAscii(view, 36, 'data');
  view.setUint32(40, dataByteLen, true);

  let pos = 44;
  for (let i = 0; i < resampled.length; i++) {
    const s = Math.max(-1, Math.min(1, resampled[i]));
    view.setInt16(pos, s < 0 ? Math.round(s * 32768) : Math.round(s * 32767), true);
    pos += 2;
  }

  return new Blob([buffer], { type: 'audio/wav' });
}

function writeAscii(view, offset, text) {
  for (let i = 0; i < text.length; i++) {
    view.setUint8(offset + i, text.charCodeAt(i));
  }
}

/**
 * Browser microphone recorder capturing 16 kHz mono WAV via AudioWorklet (with ScriptProcessorNode
 * fallback for older Safari/WebKit releases).
 */
export class SpeechRecorder {
  constructor({ maxDurationSeconds = 15, onLevel = null, onAutoStop = null } = {}) {
    this.maxDurationSeconds = maxDurationSeconds;
    this.onLevel = onLevel;
    this.onAutoStop = onAutoStop;
    this.stream = null;
    this.audioCtx = null;
    this.sourceNode = null;
    this.workletNode = null;
    this.scriptNode = null;
    this.muteGain = null;
    this.chunks = [];
    this.recording = false;
    this.aborted = false;
    this.autoStopTimer = null;
  }

  async start() {
    if (this.recording) return;
    if (!navigator.mediaDevices || !navigator.mediaDevices.getUserMedia) {
      throw new Error('Microphone capture requires HTTPS and a supported browser.');
    }

    this.aborted = false;
    this.chunks = [];
    try {
      this.stream = await navigator.mediaDevices.getUserMedia({
        audio: {
          channelCount: 1,
          echoCancellation: true,
          noiseSuppression: true,
          autoGainControl: true,
        },
      });
      if (this.aborted) {
        this.cleanupNodes();
        return;
      }

      const AudioCtx = window.AudioContext || window.webkitAudioContext;
      this.audioCtx = new AudioCtx();
      if (this.audioCtx.state === 'suspended') {
        await this.audioCtx.resume();
        if (this.aborted) {
          this.cleanupNodes();
          return;
        }
      }

      this.sourceNode = this.audioCtx.createMediaStreamSource(this.stream);
      this.muteGain = this.audioCtx.createGain();
      this.muteGain.gain.value = 0;
      this.muteGain.connect(this.audioCtx.destination);

      const handleChunk = (samples) => {
        if (!this.recording) return;
        this.chunks.push(samples);
        if (this.onLevel) {
          let sumSq = 0;
          for (let i = 0; i < samples.length; i++) {
            sumSq += samples[i] * samples[i];
          }
          const rms = Math.sqrt(sumSq / Math.max(1, samples.length));
          this.onLevel(Math.min(1, rms * 5));
        }
      };

      if (this.audioCtx.audioWorklet && typeof AudioWorkletNode !== 'undefined') {
        await this.audioCtx.audioWorklet.addModule('/js/pcm-worklet.js');
        if (this.aborted) {
          this.cleanupNodes();
          return;
        }
        this.workletNode = new AudioWorkletNode(this.audioCtx, 'hsk-pcm-processor');
        this.workletNode.port.onmessage = (ev) => handleChunk(ev.data);
        this.sourceNode.connect(this.workletNode);
        this.workletNode.connect(this.muteGain);
      } else {
        this.scriptNode = this.audioCtx.createScriptProcessor(2048, 1, 1);
        this.scriptNode.onaudioprocess = (ev) => {
          const input = ev.inputBuffer.getChannelData(0);
          handleChunk(new Float32Array(input));
        };
        this.sourceNode.connect(this.scriptNode);
        this.scriptNode.connect(this.muteGain);
      }

      if (this.aborted) {
        this.cleanupNodes();
        return;
      }

      this.recording = true;
      this.autoStopTimer = window.setTimeout(() => {
        if (this.recording && this.onAutoStop) {
          this.onAutoStop();
        }
      }, this.maxDurationSeconds * 1000);
    } catch (err) {
      this.cleanupNodes();
      throw err;
    }
  }

  async stop() {
    if (!this.recording) {
      return null;
    }
    this.recording = false;
    const sampleRate = this.audioCtx ? this.audioCtx.sampleRate : TARGET_SAMPLE_RATE;
    const captured = this.chunks.slice();
    this.cleanupNodes();
    return encodeWav16kMono(captured, sampleRate);
  }

  abort() {
    this.aborted = true;
    this.recording = false;
    this.chunks = [];
    this.cleanupNodes();
  }

  cleanupNodes() {
    if (this.autoStopTimer) {
      clearTimeout(this.autoStopTimer);
      this.autoStopTimer = null;
    }
    if (this.workletNode) {
      this.workletNode.port.onmessage = null;
      this.workletNode.disconnect();
      this.workletNode = null;
    }
    if (this.scriptNode) {
      this.scriptNode.onaudioprocess = null;
      this.scriptNode.disconnect();
      this.scriptNode = null;
    }
    if (this.sourceNode) {
      this.sourceNode.disconnect();
      this.sourceNode = null;
    }
    if (this.muteGain) {
      this.muteGain.disconnect();
      this.muteGain = null;
    }
    if (this.stream) {
      for (const track of this.stream.getTracks()) {
        track.stop();
      }
      this.stream = null;
    }
    if (this.audioCtx) {
      this.audioCtx.close().catch(() => {});
      this.audioCtx = null;
    }
    if (this.onLevel) {
      this.onLevel(0);
    }
  }
}

/**
 * Creates a reusable, CSP-safe speaking practice widget that records 16 kHz mono WAV audio,
 * lets the learner replay their own take, evaluates pronunciation via `/api/speech/evaluate`,
 * and renders per-syllable scores + Chao pitch contours.
 * @param {Function} el
 * @param {{
 *   targetType?: string,
 *   entryId?: number | null,
 *   phraseId?: number | null,
 *   expectedText: string,
 *   expectedPinyin?: string,
 *   allowSaveReference?: boolean,
 *   onEvaluated?: Function,
 *   onReferenceSaved?: Function
 * }} opts
 * @returns {{ element: HTMLElement, dispose: Function }}
 */
export function createSpeechPracticeWidget(el, opts) {
  const allowSaveReference = opts.allowSaveReference !== false;
  const root = el('div', { className: 'speech-widget' });
  const controlsRow = el('div', { className: 'speech-controls-row' });
  const recordBtn = el('button', {
    type: 'button',
    className: 'btn-record',
  }, ['● Speak & Check']);
  const nativeBtn = opts.audioClipKey
    ? el('button', {
      type: 'button',
      className: 'btn secondary small',
    }, ['▶ Native'])
    : null;
  const replayBtn = el('button', {
    type: 'button',
    className: 'btn secondary small hidden',
  }, ['▶ My Recording']);
  const abBtn = opts.audioClipKey
    ? el('button', {
      type: 'button',
      className: 'btn secondary small hidden',
    }, ['⇄ A/B Compare'])
    : null;
  const saveRefBtn = allowSaveReference
    ? el('button', {
      type: 'button',
      className: 'btn secondary small hidden',
    }, ['★ Save as Reference'])
    : null;
  const levelBar = el('progress', {
    className: 'mic-level',
    value: '0',
    max: '1',
    'aria-label': 'Microphone input level',
  });

  controlsRow.appendChild(recordBtn);
  if (nativeBtn) {
    controlsRow.appendChild(nativeBtn);
  }
  controlsRow.appendChild(replayBtn);
  if (abBtn) {
    controlsRow.appendChild(abBtn);
  }
  if (saveRefBtn) {
    controlsRow.appendChild(saveRefBtn);
  }
  controlsRow.appendChild(levelBar);

  const statusLine = el('div', { className: 'muted speech-status' }, ['Tap Speak & Check to record your pronunciation.']);
  const resultBox = el('div', { className: 'speech-result hidden' });

  root.appendChild(controlsRow);
  root.appendChild(statusLine);
  root.appendChild(resultBox);

  let recorder = null;
  let localAudio = null;
  let localBlobUrl = null;
  let localWavBlob = null;
  let abTimer = null;
  let busy = false;

  const stopLocalPlayback = () => {
    if (abTimer !== null) {
      window.clearTimeout(abTimer);
      abTimer = null;
    }
    if (localAudio) {
      localAudio.pause();
      localAudio = null;
    }
  };

  const clearLocalBlob = () => {
    stopLocalPlayback();
    if (localBlobUrl) {
      URL.revokeObjectURL(localBlobUrl);
      localBlobUrl = null;
    }
    localWavBlob = null;
    replayBtn.classList.add('hidden');
    if (abBtn) {
      abBtn.classList.add('hidden');
    }
    if (saveRefBtn) {
      saveRefBtn.classList.add('hidden');
      saveRefBtn.disabled = false;
      saveRefBtn.textContent = '★ Save as Reference';
    }
  };

  if (nativeBtn && opts.audioClipKey) {
    nativeBtn.addEventListener('click', () => {
      stopLocalPlayback();
      localAudio = new Audio(`/api/audio/${encodeURIComponent(opts.audioClipKey)}`);
      localAudio.play().catch(() => {});
    });
  }

  replayBtn.addEventListener('click', () => {
    if (!localBlobUrl) return;
    stopLocalPlayback();
    localAudio = new Audio(localBlobUrl);
    localAudio.play().catch(() => {});
  });

  if (abBtn && opts.audioClipKey) {
    abBtn.addEventListener('click', () => {
      if (!localBlobUrl) return;
      stopLocalPlayback();
      const nativeClip = new Audio(`/api/audio/${encodeURIComponent(opts.audioClipKey)}`);
      localAudio = nativeClip;
      nativeClip.addEventListener('ended', () => {
        abTimer = window.setTimeout(() => {
          abTimer = null;
          if (!localBlobUrl) return;
          localAudio = new Audio(localBlobUrl);
          localAudio.play().catch(() => {});
        }, 400);
      }, { once: true });
      nativeClip.play().catch(() => {
        if (localBlobUrl) {
          localAudio = new Audio(localBlobUrl);
          localAudio.play().catch(() => {});
        }
      });
    });
  }

  if (saveRefBtn) {
    saveRefBtn.addEventListener('click', async () => {
      if (!localWavBlob || busy) return;
      busy = true;
      saveRefBtn.disabled = true;
      saveRefBtn.textContent = 'Saving...';
      try {
        const speakerLabel = (window.localStorage?.getItem('hsk_tone_ref_speaker') || '').trim() || 'Native Reference';
        const form = new FormData();
        form.append('audio', localWavBlob, 'reference.wav');
        form.append('expectedText', opts.expectedText);
        if (opts.expectedPinyin) form.append('expectedPinyin', opts.expectedPinyin);
        if (opts.phraseId) form.append('phraseId', String(opts.phraseId));
        form.append('speakerLabel', speakerLabel);

        const saved = await apiUpload('/api/speech/references', form);
        saveRefBtn.textContent = '★ Saved as Reference ✓';
        statusLine.textContent = `Saved ${saved.voicedSyllableCount} voiced syllable(s) as native tone reference.`;
        await getSpeechCapabilities(true);
        window.dispatchEvent(new CustomEvent('hsk:tone-references-changed'));
        if (opts.onReferenceSaved) {
          opts.onReferenceSaved(saved);
        }
      } catch (err) {
        saveRefBtn.disabled = false;
        saveRefBtn.textContent = '★ Save as Reference';
        statusLine.textContent = err.message || 'Could not save reference recording.';
      } finally {
        busy = false;
      }
    });
  }

  const finishRecording = async () => {
    if (!recorder || busy) return;
    busy = true;
    recordBtn.disabled = true;
    recordBtn.classList.remove('is-recording');
    recordBtn.textContent = 'Analyzing...';
    statusLine.textContent = 'Evaluating pronunciation and Mandarin tones...';

    try {
      const wavBlob = await recorder.stop();
      recorder = null;
      if (!wavBlob) {
        statusLine.textContent = 'No audio captured.';
        return;
      }

      clearLocalBlob();
      localWavBlob = wavBlob;
      localBlobUrl = URL.createObjectURL(wavBlob);
      replayBtn.classList.remove('hidden');
      if (abBtn) {
        abBtn.classList.remove('hidden');
      }
      if (saveRefBtn) {
        saveRefBtn.classList.remove('hidden');
        saveRefBtn.disabled = false;
        saveRefBtn.textContent = '★ Save as Reference';
      }

      const form = new FormData();
      form.append('audio', wavBlob, 'utterance.wav');
      form.append('targetType', opts.targetType || 'entry');
      if (opts.entryId) form.append('entryId', String(opts.entryId));
      if (opts.phraseId) form.append('phraseId', String(opts.phraseId));
      form.append('expectedText', opts.expectedText);
      if (opts.expectedPinyin) form.append('expectedPinyin', opts.expectedPinyin);

      const res = await apiUpload('/api/speech/evaluate', form);
      renderEvaluationResult(el, resultBox, res);
      statusLine.textContent = res.feedbackSummary;
      if (opts.onEvaluated) {
        opts.onEvaluated(res);
      }
    } catch (err) {
      statusLine.textContent = err.message || 'Speech evaluation failed.';
    } finally {
      busy = false;
      recordBtn.disabled = false;
      recordBtn.textContent = '● Speak & Check';
    }
  };

  recordBtn.addEventListener('click', async () => {
    if (busy) return;
    if (recorder && recorder.recording) {
      await finishRecording();
      return;
    }

    stopLocalPlayback();
    const caps = await getSpeechCapabilities();
    if (!caps.enabled || !caps.modelLoaded) {
      statusLine.textContent = 'Offline speech recognition model is not available on this server.';
      return;
    }

    recorder = new SpeechRecorder({
      maxDurationSeconds: caps.maxDurationSeconds || 15,
      onLevel: (lvl) => {
        levelBar.value = lvl;
      },
      onAutoStop: () => {
        finishRecording();
      },
    });

    try {
      await recorder.start();
      recordBtn.classList.add('is-recording');
      recordBtn.textContent = '■ Stop & Score';
      statusLine.textContent = 'Listening... Tap Stop & Score when finished.';
    } catch (err) {
      recorder.abort();
      recorder = null;
      statusLine.textContent = err.message || 'Microphone access denied.';
    }
  });

  return {
    element: root,
    dispose: () => {
      if (recorder) {
        recorder.abort();
        recorder = null;
      }
      clearLocalBlob();
    },
  };
}

function renderEvaluationResult(el, container, res) {
  while (container.firstChild) {
    container.removeChild(container.firstChild);
  }
  container.classList.remove('hidden');

  const overallPct = Math.round((res.overallScore || 0) * 100);
  const segPct = Math.round((res.segmentalScore || 0) * 100);
  const tonePct = Math.round((res.toneScore || 0) * 100);

  container.appendChild(el('div', {
    className: `feedback-banner ${res.passed ? 'ok' : 'bad'}`,
  }, [
    `${res.passed ? '✓ Passed' : 'Keep Practicing'} · Overall ${overallPct}% (Sounds ${segPct}% · Tones ${tonePct}%)`,
  ]));

  if (res.referenceCalibrationUsed) {
    const calLabel = (res.referenceCalibrationMode === 'phrase' || res.referenceCalibrationMode === 'phrase+profile')
      ? 'Calibrated with native phrase reference'
      : 'Calibrated with native tone profile';
    container.appendChild(el('div', { className: 'calibration-badge' }, [calLabel]));
  }

  container.appendChild(el('div', { className: 'speech-transcript-row' }, [
    el('span', { className: 'muted' }, ['Heard: ']),
    el('strong', { lang: 'zh-Hans' }, [res.recognizedText || '(nothing recognized)']),
    res.recognizedPinyin ? el('span', { className: 'pinyin-text' }, [` (${res.recognizedPinyin})`]) : null,
  ]));

  if (res.spokenExpectedPinyin && res.spokenExpectedPinyin !== res.expectedPinyin) {
    container.appendChild(el('div', { className: 'muted' }, [
      `Natural spoken sandhi target: ${res.spokenExpectedPinyin}`,
    ]));
  }

  for (const warn of (res.audioWarnings || [])) {
    container.appendChild(el('div', { className: 'feedback-banner info' }, [warn]));
  }

  if (res.syllables?.length) {
    const chipRow = el('div', { className: 'syllable-chip-row' });
    const tips = [];
    for (const syl of res.syllables) {
      let cls = 'syllable-chip bad';
      if (syl.syllableScore >= 0.8) {
        cls = 'syllable-chip ok';
      } else if (syl.syllableScore >= 0.55) {
        cls = 'syllable-chip warn';
      }
      const toneLabel = syl.detectedTone ? `T${syl.detectedTone}` : '—';
      chipRow.appendChild(el('div', { className: cls }, [
        el('span', { className: 'syllable-char', lang: 'zh-Hans' }, [syl.character || '?']),
        el('span', { className: 'syllable-meta' }, [
          `${syl.expectedSyllable} (spoken T${syl.spokenExpectedTone} · heard ${toneLabel})`,
        ]),
      ]));
      if (syl.sandhiNote) tips.push(`${syl.character}: ${syl.sandhiNote}`);
      if (syl.feedbackNote) tips.push(`${syl.character}: ${syl.feedbackNote}`);
    }
    container.appendChild(chipRow);

    if (tips.length > 0) {
      const tipList = el('ul', { className: 'speech-tips-list' }, tips.map((t) => el('li', {}, [t])));
      container.appendChild(tipList);
    }

    const pitchCanvas = el('canvas', {
      className: 'pitch-canvas',
      width: 360,
      height: 110,
      'aria-label': 'Chao 1 to 5 Mandarin tone pitch contour chart',
    });
    container.appendChild(pitchCanvas);
    drawPitchContours(pitchCanvas, res.syllables);

    if (res.syllables.some((s) => s.referencePitchContour?.length >= 2)) {
      const hasNative = res.syllables.some((s) => s.referenceSource === 'phrase' || s.referenceSource === 'profile');
      container.appendChild(el('div', { className: 'muted pitch-legend' }, [
        hasNative
          ? 'Solid: your pitch · Dashed: native reference'
          : 'Solid: your pitch · Dashed: canonical tone target (5 High · 3 Mid · 1 Low)',
      ]));
    }
  }
}

const activePitchCanvases = new Map();

if (typeof window !== 'undefined') {
  window.addEventListener('hsk:theme-changed', () => {
    for (const [canvas, syllables] of activePitchCanvases.entries()) {
      if (!canvas.isConnected) {
        activePitchCanvases.delete(canvas);
        continue;
      }
      drawPitchContours(canvas, syllables);
    }
  });
}

/**
 * Draws a smooth quadratic curve connecting normalized pitch points.
 * @param {CanvasRenderingContext2D} ctx
 * @param {Array<{x: number, y: number}>} pts
 */
function traceSmoothLine(ctx, pts) {
  if (pts.length < 2) return;
  ctx.beginPath();
  ctx.moveTo(pts[0].x, pts[0].y);
  if (pts.length === 2) {
    ctx.lineTo(pts[1].x, pts[1].y);
    return;
  }
  for (let i = 1; i < pts.length - 1; i++) {
    const mx = (pts[i].x + pts[i + 1].x) / 2;
    const my = (pts[i].y + pts[i + 1].y) / 2;
    ctx.quadraticCurveTo(pts[i].x, pts[i].y, mx, my);
  }
  const last = pts[pts.length - 1];
  ctx.lineTo(last.x, last.y);
}

/**
 * Draws Chao 1–5 pitch contours onto a DPR-scaled Retina canvas, overlaying dashed canonical
 * or native reference contours behind the learner's curve.
 * @param {HTMLCanvasElement} canvas
 * @param {Array<{pitchContour?: Array<{timeFraction: number, chaoValue: number}>, referencePitchContour?: Array<{timeFraction: number, chaoValue: number}>, toneCorrect?: boolean}>} syllables
 */
export function drawPitchContours(canvas, syllables) {
  const ctx = canvas.getContext('2d');
  if (!ctx || !syllables.length) return;
  activePitchCanvases.set(canvas, syllables);

  const dpr = Math.min(3, Math.max(1, window.devicePixelRatio || 1));
  const logicalW = 360;
  const logicalH = 120;
  if (canvas.width !== Math.round(logicalW * dpr) || canvas.height !== Math.round(logicalH * dpr)) {
    canvas.width = Math.round(logicalW * dpr);
    canvas.height = Math.round(logicalH * dpr);
  }
  ctx.save();
  ctx.setTransform(dpr, 0, 0, dpr, 0, 0);

  const styles = window.getComputedStyle ? window.getComputedStyle(canvas) : null;
  const pick = (name, fallback) => {
    const val = styles ? styles.getPropertyValue(name).trim() : '';
    return val || fallback;
  };
  const gridColor = pick('--pitch-grid', '#e5ded5');
  const labelColor = pick('--pitch-label', '#6f665d');
  const refColor = pick('--pitch-ref', '#6f665d');
  const okColor = pick('--pitch-ok', '#216e43');
  const badColor = pick('--pitch-bad', '#b42b23');

  const w = logicalW;
  const h = logicalH;
  ctx.clearRect(0, 0, w, h);

  const padX = 34;
  const padY = 14;
  const plotW = w - padX - 16;
  const plotH = h - padY * 2;

  ctx.strokeStyle = gridColor;
  ctx.lineWidth = 1;
  ctx.font = '10px sans-serif';
  ctx.fillStyle = labelColor;
  const guideLabels = { 5: '5 Hi', 4: '4', 3: '3 Mid', 2: '2', 1: '1 Lo' };
  for (let chao = 1; chao <= 5; chao++) {
    const y = padY + plotH - ((chao - 1) / 4) * plotH;
    ctx.beginPath();
    ctx.moveTo(padX, y);
    ctx.lineTo(w - 16, y);
    ctx.stroke();
    ctx.fillText(guideLabels[chao], 4, y + 3);
  }

  const slotW = plotW / syllables.length;
  syllables.forEach((syl, idx) => {
    const x0 = padX + idx * slotW + 6;
    const xSpan = Math.max(12, slotW - 12);

    const refPts = syl.referencePitchContour || [];
    if (refPts.length >= 2) {
      ctx.save();
      ctx.setLineDash([4, 3]);
      ctx.strokeStyle = refColor;
      ctx.lineWidth = 1.9;
      traceSmoothLine(ctx, refPts.map((pt) => ({
        x: x0 + pt.timeFraction * xSpan,
        y: padY + plotH - ((pt.chaoValue - 1) / 4) * plotH,
      })));
      ctx.stroke();
      ctx.restore();
    }

    const pts = syl.pitchContour || [];
    if (pts.length < 2) return;

    ctx.strokeStyle = syl.toneCorrect ? okColor : badColor;
    ctx.lineWidth = 2.6;
    traceSmoothLine(ctx, pts.map((pt) => ({
      x: x0 + pt.timeFraction * xSpan,
      y: padY + plotH - ((pt.chaoValue - 1) / 4) * plotH,
    })));
    ctx.stroke();
  });
  ctx.restore();
}
