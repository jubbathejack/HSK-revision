import { apiRequest, apiUpload } from './api.js';
import {
  SpeechRecorder,
  decodeAudioFileToWav16kMono,
  drawPitchContours,
  getSpeechCapabilities,
} from './speech.js';

const SPEAKER_STORAGE_KEY = 'hsk_tone_ref_speaker';

const COVERAGE_LABELS = [
  ['tone1', 'T1'],
  ['tone2', 'T2'],
  ['tone3Half', 'T3 half'],
  ['tone3Full', 'T3 final'],
  ['tone4', 'T4'],
  ['tone5', 'Neutral'],
];

/**
 * Creates the native speaker tone calibration modal controller.
 * @param {{
 *   el: Function,
 *   clearNode: Function,
 *   openModal: Function,
 *   onReferencesChanged?: Function
 * }} deps
 * @returns {{ openCalibrationModal: Function, dispose: Function }}
 */
export function createToneCalibrationController({ el, clearNode, openModal, onReferencesChanged }) {
  let activeRecorder = null;
  let activeAudio = null;
  let modalOpen = false;
  let selectedPhraseId = null;

  const stopAudio = () => {
    if (activeAudio) {
      activeAudio.pause();
      activeAudio = null;
    }
  };

  const stopRecorder = () => {
    if (activeRecorder) {
      activeRecorder.abort();
      activeRecorder = null;
    }
  };

  const dispose = () => {
    modalOpen = false;
    stopRecorder();
    stopAudio();
  };

  const notifyChanged = async () => {
    await getSpeechCapabilities(true);
    window.dispatchEvent(new CustomEvent('hsk:tone-references-changed'));
    if (onReferencesChanged) {
      onReferencesChanged();
    }
  };

  async function openCalibrationModal(prefill = null) {
    dispose();
    modalOpen = true;
    selectedPhraseId = prefill?.phraseId ?? null;

    const root = el('div', { className: 'calibration-panel' }, [
      el('p', { className: 'muted' }, ['Loading native tone calibration data...']),
    ]);
    openModal('Native Tone Calibration', root);

    try {
      const [summary, caps] = await Promise.all([
        apiRequest('/api/speech/references'),
        getSpeechCapabilities(),
      ]);
      if (!modalOpen) return;
      renderPanel(root, summary, caps, prefill);
    } catch (err) {
      if (!modalOpen) return;
      clearNode(root);
      const errBanner = document.createElement('div');
      errBanner.className = 'feedback-banner bad';
      errBanner.textContent = err?.message || 'Failed to load tone reference calibration.';
      root.appendChild(errBanner);
    }
  }

  function renderPanel(root, summary, caps, prefill = null) {
    clearNode(root);

    // 1. Overview & tone coverage
    const coverageRow = el('div', { className: 'tone-coverage-row' });
    for (const [key, label] of COVERAGE_LABELS) {
      const count = summary.toneCoverage?.[key] ?? 0;
      coverageRow.appendChild(el('span', {
        className: `tone-coverage-pill${count > 0 ? ' covered' : ''}`,
      }, [`${label}: ${count}`]));
    }

    root.appendChild(el('div', { className: 'card' }, [
      el('div', { className: 'entry-top' }, [
        el('strong', {}, ['Calibration Status']),
        el('span', { className: 'pill' }, [
          `${summary.enabledReferences} active · ${summary.totalVoicedSyllables} voiced syllables`,
        ]),
      ]),
      el('p', { className: 'muted calibration-intro' }, [
        'Submit recordings from a native Mandarin speaker. Matching phrases use their exact pitch curve, and every voiced syllable calibrates Mandarin tone profiles across all phrases.',
      ]),
      coverageRow,
    ]));

    // 2. Add Native Reference Form
    const savedSpeaker = (window.localStorage?.getItem(SPEAKER_STORAGE_KEY) || '').trim() || 'Native Reference';
    const speakerInput = el('input', {
      type: 'text',
      maxlength: '40',
      value: savedSpeaker,
      placeholder: 'Speaker label (e.g. Partner)',
      'aria-label': 'Speaker label',
    });
    speakerInput.addEventListener('change', () => {
      const val = speakerInput.value.trim();
      if (val && window.localStorage) {
        window.localStorage.setItem(SPEAKER_STORAGE_KEY, val);
      }
    });

    const textInput = el('input', {
      type: 'text',
      maxlength: '120',
      lang: 'zh-Hans',
      value: prefill?.expectedText || '',
      placeholder: 'Chinese phrase (e.g. 你今天去哪儿？)',
      'aria-label': 'Chinese phrase',
    });
    const pinyinInput = el('input', {
      type: 'text',
      maxlength: '240',
      value: prefill?.expectedPinyin || '',
      placeholder: 'Pinyin (auto-filled for HSK phrases, or enter e.g. nǐ jīntiān qù nǎr)',
      'aria-label': 'Canonical pinyin',
    });
    textInput.addEventListener('input', () => {
      selectedPhraseId = null;
    });

    const selectTargetPhrase = (phraseId, chineseText, pinyinTone) => {
      selectedPhraseId = phraseId ?? null;
      textInput.value = chineseText || '';
      pinyinInput.value = pinyinTone || '';
    };

    if (!prefill && summary.recommendedPhrases?.length && !textInput.value) {
      const first = summary.recommendedPhrases[0];
      selectTargetPhrase(first.phraseId, first.chineseText, first.pinyinTone);
    }

    const recommendedGrid = el('div', { className: 'calibration-phrase-grid' });
    for (const rec of (summary.recommendedPhrases || [])) {
      recommendedGrid.appendChild(el('button', {
        type: 'button',
        className: 'calibration-phrase-chip',
        onClick: () => selectTargetPhrase(rec.phraseId, rec.chineseText, rec.pinyinTone),
      }, [
        el('span', { className: 'calibration-chip-cn', lang: 'zh-Hans' }, [rec.chineseText]),
        el('span', { className: 'muted calibration-chip-meta' }, [`${rec.pinyinTone} · ${rec.coverageNote}`]),
      ]));
    }

    const searchInput = el('input', {
      type: 'search',
      maxlength: '100',
      placeholder: 'Search bundled HSK phrases...',
      'aria-label': 'Search bundled HSK phrases',
    });
    const searchBtn = el('button', { type: 'button', className: 'btn secondary small' }, ['Find']);
    const searchResults = el('div', { className: 'calibration-search-results' });

    const runPhraseSearch = async () => {
      const q = searchInput.value.trim();
      clearNode(searchResults);
      if (!q) return;
      try {
        const res = await apiRequest(`/api/phrases?q=${encodeURIComponent(q)}&limit=6&offset=0`);
        if (!res.phrases?.length) {
          searchResults.appendChild(el('span', { className: 'muted' }, ['No matching HSK phrases found.']));
          return;
        }
        for (const p of res.phrases) {
          searchResults.appendChild(el('button', {
            type: 'button',
            className: 'calibration-search-item',
            onClick: () => {
              selectTargetPhrase(p.id, p.chineseText, p.pinyinTone);
              clearNode(searchResults);
            },
          }, [
            el('span', { lang: 'zh-Hans' }, [p.chineseText]),
            el('span', { className: 'muted' }, [` — ${p.pinyinTone}`]),
          ]));
        }
      } catch (err) {
        const errSpan = document.createElement('span');
        errSpan.className = 'muted';
        errSpan.textContent = err?.message || 'Search failed.';
        searchResults.appendChild(errSpan);
      }
    };
    searchBtn.addEventListener('click', runPhraseSearch);
    searchInput.addEventListener('keydown', (e) => {
      if (e.key === 'Enter') {
        e.preventDefault();
        runPhraseSearch();
      }
    });

    const recordBtn = el('button', { type: 'button', className: 'btn-record' }, ['● Record Reference']);
    const uploadBtn = el('button', { type: 'button', className: 'btn secondary' }, ['Upload Audio File']);
    const fileInput = el('input', {
      type: 'file',
      accept: 'audio/*,.wav,.m4a,.mp3,.ogg,.webm',
      className: 'sr-only',
      'aria-label': 'Upload native speaker audio file',
    });
    const levelBar = el('progress', {
      className: 'mic-level',
      value: '0',
      max: '1',
      'aria-label': 'Microphone input level',
    });
    const statusBox = el('div', { className: 'muted speech-status' }, [
      'Choose or enter a phrase, then record directly or upload a clip.',
    ]);

    let busy = false;

    const uploadReferenceBlob = async (wavBlob) => {
      const expectedText = textInput.value.trim();
      const expectedPinyin = pinyinInput.value.trim();
      const speakerLabel = speakerInput.value.trim() || 'Native Reference';
      if (!expectedText) {
        throw new Error('Please enter or select a Chinese phrase first.');
      }
      if (window.localStorage) {
        window.localStorage.setItem(SPEAKER_STORAGE_KEY, speakerLabel);
      }

      const form = new FormData();
      form.append('audio', wavBlob, 'reference.wav');
      form.append('expectedText', expectedText);
      if (expectedPinyin) form.append('expectedPinyin', expectedPinyin);
      if (selectedPhraseId) form.append('phraseId', String(selectedPhraseId));
      form.append('speakerLabel', speakerLabel);

      const saved = await apiUpload('/api/speech/references', form);
      await notifyChanged();
      const refreshed = await apiRequest('/api/speech/references');
      if (!modalOpen) return;
      const latestCaps = await getSpeechCapabilities();
      renderPanel(root, refreshed, latestCaps, {
        phraseId: selectedPhraseId,
        expectedText,
        expectedPinyin,
      });
      const banner = root.querySelector('.calibration-save-feedback');
      if (banner) {
        banner.className = 'feedback-banner ok calibration-save-feedback';
        const missedMsg = saved.baselineMissedTones > 0
          ? ` Uncalibrated detector had missed ${saved.baselineMissedTones} tone(s) — now calibrated.`
          : ' All tones captured cleanly.';
        banner.textContent = `Saved ${saved.voicedSyllableCount} voiced syllable(s) from ${saved.speakerLabel}.${missedMsg}`;
      }
    };

    const finishRecording = async () => {
      if (!activeRecorder || busy) return;
      busy = true;
      recordBtn.disabled = true;
      uploadBtn.disabled = true;
      recordBtn.classList.remove('is-recording');
      recordBtn.textContent = 'Extracting tones...';
      statusBox.textContent = 'Analyzing pitch contours...';
      try {
        const wavBlob = await activeRecorder.stop();
        activeRecorder = null;
        if (!wavBlob) {
          statusBox.textContent = 'No audio captured.';
          return;
        }
        await uploadReferenceBlob(wavBlob);
      } catch (err) {
        statusBox.textContent = err.message || 'Failed to save reference recording.';
      } finally {
        busy = false;
        recordBtn.disabled = false;
        uploadBtn.disabled = false;
        recordBtn.textContent = '● Record Reference';
      }
    };

    recordBtn.addEventListener('click', async () => {
      if (busy) return;
      if (activeRecorder && activeRecorder.recording) {
        await finishRecording();
        return;
      }
      if (!textInput.value.trim()) {
        statusBox.textContent = 'Please select or type a Chinese phrase first.';
        return;
      }
      stopAudio();
      activeRecorder = new SpeechRecorder({
        maxDurationSeconds: caps.maxDurationSeconds || 15,
        onLevel: (lvl) => {
          levelBar.value = lvl;
        },
        onAutoStop: () => {
          finishRecording();
        },
      });
      try {
        await activeRecorder.start();
        recordBtn.classList.add('is-recording');
        recordBtn.textContent = '■ Stop & Save';
        statusBox.textContent = 'Recording native reference... Tap Stop & Save when finished.';
      } catch (err) {
        activeRecorder.abort();
        activeRecorder = null;
        statusBox.textContent = err.message || 'Microphone access denied.';
      }
    });

    uploadBtn.addEventListener('click', () => {
      if (busy) return;
      if (!textInput.value.trim()) {
        statusBox.textContent = 'Please select or type a Chinese phrase first.';
        return;
      }
      fileInput.value = '';
      fileInput.click();
    });

    fileInput.addEventListener('change', async () => {
      const file = fileInput.files?.[0];
      if (!file || busy) return;
      busy = true;
      recordBtn.disabled = true;
      uploadBtn.disabled = true;
      statusBox.textContent = 'Decoding audio file to 16 kHz mono WAV...';
      try {
        const wavBlob = await decodeAudioFileToWav16kMono(file, caps.maxDurationSeconds || 15);
        statusBox.textContent = 'Extracting pitch contours...';
        await uploadReferenceBlob(wavBlob);
      } catch (err) {
        statusBox.textContent = err.message || 'Could not process uploaded audio file.';
      } finally {
        busy = false;
        recordBtn.disabled = false;
        uploadBtn.disabled = false;
      }
    });

    root.appendChild(el('div', { className: 'card calibration-form-card' }, [
      el('strong', {}, ['Submit Native Speaker Phrase']),
      el('div', { className: 'calibration-save-feedback hidden' }),
      el('div', { className: 'calibration-field-row' }, [
        el('label', { className: 'calibration-field' }, [
          el('span', { className: 'muted' }, ['Speaker Label']),
          speakerInput,
        ]),
      ]),
      summary.recommendedPhrases?.length
        ? el('div', { className: 'calibration-subblock' }, [
          el('div', { className: 'muted' }, ['Suggested calibration phrases (tap to select):']),
          recommendedGrid,
        ])
        : null,
      el('div', { className: 'calibration-search-row' }, [searchInput, searchBtn]),
      searchResults,
      el('div', { className: 'calibration-field-row' }, [
        el('label', { className: 'calibration-field' }, [
          el('span', { className: 'muted' }, ['Chinese Phrase']),
          textInput,
        ]),
        el('label', { className: 'calibration-field' }, [
          el('span', { className: 'muted' }, ['Pinyin']),
          pinyinInput,
        ]),
      ]),
      el('div', { className: 'speech-controls-row' }, [
        recordBtn,
        uploadBtn,
        fileInput,
        levelBar,
      ]),
      statusBox,
    ]));

    // 3. Saved References List
    const listCard = el('div', { className: 'card' }, [
      el('strong', {}, [`Saved Native References (${summary.references?.length || 0})`]),
    ]);

    if (!summary.references?.length) {
      listCard.appendChild(el('p', { className: 'muted' }, [
        'No native speaker recordings saved yet. Record or upload 3–6 phrases above to calibrate tone measurement.',
      ]));
    } else {
      const stack = el('div', { className: 'calibration-ref-list' });
      for (const ref of summary.references) {
        const previewCanvas = el('canvas', {
          className: 'pitch-canvas',
          width: 340,
          height: 92,
          'aria-label': `Extracted Chao contours for ${ref.expectedText}`,
        });
        const toggleBtn = el('button', {
          type: 'button',
          className: `btn small ${ref.enabled ? 'primary' : 'secondary'}`,
          onClick: async () => {
            await apiRequest(`/api/speech/references/${ref.id}`, {
              method: 'PATCH',
              body: JSON.stringify({ enabled: !ref.enabled }),
            });
            await notifyChanged();
            const refreshed = await apiRequest('/api/speech/references');
            if (modalOpen) renderPanel(root, refreshed, await getSpeechCapabilities());
          },
        }, [ref.enabled ? 'Active' : 'Paused']);

        const deleteBtn = el('button', {
          type: 'button',
          className: 'btn secondary small',
          onClick: async () => {
            await apiRequest(`/api/speech/references/${ref.id}`, { method: 'DELETE' });
            await notifyChanged();
            const refreshed = await apiRequest('/api/speech/references');
            if (modalOpen) renderPanel(root, refreshed, await getSpeechCapabilities());
          },
        }, ['Delete']);

        const actions = [toggleBtn, deleteBtn];
        if (ref.hasAudio) {
          actions.unshift(el('button', {
            type: 'button',
            className: 'btn secondary small',
            onClick: () => {
              stopAudio();
              activeAudio = new Audio(`/api/speech/references/${ref.id}/audio`);
              activeAudio.play().catch(() => {});
            },
          }, ['▶ Play']));
        }

        const item = el('div', { className: `calibration-ref-card${ref.enabled ? '' : ' paused'}` }, [
          el('div', { className: 'entry-top' }, [
            el('div', {}, [
              el('span', { className: 'hanzi-word', lang: 'zh-Hans' }, [ref.expectedText]),
              el('div', { className: 'pinyin-text' }, [ref.spokenExpectedPinyin || ref.expectedPinyin]),
            ]),
            el('div', { className: 'phrase-meta-actions' }, actions),
          ]),
          el('div', { className: 'muted' }, [
            `${ref.speakerLabel} · ${ref.voicedSyllableCount}/${ref.syllableCount} voiced · ${ref.durationSeconds.toFixed(1)}s · Baseline missed: ${ref.baselineMissedTones}`,
          ]),
          previewCanvas,
        ]);

        const previewSyllables = (ref.syllables || []).map((s) => ({
          pitchContour: s.pitchContour || [],
          toneCorrect: s.baselineToneScore >= 0.65,
        }));
        drawPitchContours(previewCanvas, previewSyllables);
        stack.appendChild(item);
      }
      listCard.appendChild(stack);
    }

    root.appendChild(listCard);
  }

  return { openCalibrationModal, dispose };
}
