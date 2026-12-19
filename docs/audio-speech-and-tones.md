# Audio, Speech Recognition, Tone Calibration & Tone-Pair Trainer

HSK 3.0 Practice runs pronunciation playback, Mandarin speech recognition, and acoustic tone grading completely offline. This guide covers how each system works and how to get the best results from them.

---

## Offline Pronunciation Audio

- **Format:** Pre-generated **48 kHz / 128 kbps MP3** clips stored locally in `data/audio/` (mounted read-only into `/app/audio` inside Docker).
- **Speeds:** Normal (`1.0×`) and **native slow** (`0.75×`, served via `?speed=slow` from dedicated `*_slow.mp3` clips rather than crude browser time-stretching).
- **Safari / iOS Compatibility:** Supports HTTP `Range` (`206 Partial Content`) streaming so audio plays reliably on iPhone and iPad Safari and bypasses the Service Worker for byte-range requests.
- **Coverage Tracking:** View per-level clip coverage bars for vocabulary, phrases, and lesson examples in **Progress**.
- **Where Audio Appears:** Dictionary entries and detail modals, Example Phrases, Guided Lessons, Flashcards (`R` normal / `S` slow), Handwriting sidebar header, Practice quizzes (`Listening` & `Dictation`), and Timed Mock HSK Exams.

For regenerating clips, adding Levels 4–7–9, or dropping in custom human recordings, see [Deployment & Configuration](./deployment-and-configuration.md#offline-pronunciation-audio-pack).

---

## Offline Mandarin Speech Recognition & Tone Evaluation

### How Evaluation Works
1. **Browser Capture:** Uses an in-browser `AudioWorklet` (`pcm-worklet.js`) to record **16 kHz mono WAV** audio (capped at `15 seconds` / `1.5 MiB` by default).
2. **Offline ASR:** Uploads the WAV to `/api/speech/evaluate`, where in-process **`sherpa-onnx` SenseVoice int8** transcribes the spoken Mandarin without sending audio off your LAN.
3. **Tone Sandhi Normalization:** Automatically adjusts expected tones for standard spoken Mandarin sandhi rules before grading:
   - Third-tone sandhi (`3+3 → 2+3`).
   - **`一` (`yī`)** sandhi rules.
   - **`不` (`bù`)** sandhi rules.
4. **Pitch-Contour Scoring:** Extracts F0 pitch contours with a pure-Java **YIN** estimator and compares each voiced syllable against canonical (or calibrated native speaker) tone contours. Multi-option slash-separated text/pinyin entries are also expanded automatically when grading.
5. **Pass Threshold:** An attempt passes when its combined score meets the threshold (default **`0.75`**, configurable via `HSK_SPEECH_PASS_THRESHOLD`).

### Where Speaking Practice Is Available
- **Dictionary** word detail modals.
- **Phrases** tab (toggle speaking practice on any sentence).
- **Lessons** (vocabulary and grammar phrase steps).
- **Flashcards** (`Speaking` mode, which suggests an SM-2/FSRS rating based on your score).
- **Practice** (`Speaking & Tones` quizzes and `Tone-Pair` drills).

> [!IMPORTANT]
> **HTTPS is required for microphone access.** Browsers block `getUserMedia()` on plain `http://` LAN origins (only `https://` and `localhost` are treated as secure contexts). The app sends `Permissions-Policy: microphone=(self)`. See [Deployment & Configuration](./deployment-and-configuration.md#nginx-https-reverse-proxy) for local HTTPS setup.

---

## Native Speaker Tone Calibration

Open **`Tone Calibration`** in the **Phrases** tab (or from speech calibration prompts) to supply recordings from a native Mandarin speaker (for example, a teacher, partner, or study buddy).

### Dual Calibration Effect
1. **Exact phrase matching:** When you practice a phrase that has an active native reference recording, your pitch contour is compared directly against that speaker's curve.
2. **Global tone profile calibration:** Every voiced syllable extracted from enabled native recordings refines the reference pitch profiles across **all** phrases for all six tone categories:
   - `T1` (high level)
   - `T2` (rising)
   - `T3 half` (non-final low dipping)
   - `T3 final` (utterance-final full third tone)
   - `T4` (falling)
   - `Neutral` (light tone)

### Managing References
- Enter a **Speaker label** (remembered locally in your browser), the **Chinese phrase**, and **pinyin**.
- Either **record live** from the microphone or **upload an audio file** (decoded in-browser to 16 kHz mono WAV).
- Inspect tone-coverage pills (`T1`, `T2`, `T3 half`, `T3 final`, `T4`, `Neutral`), play back saved reference clips, enable/disable individual recordings, or delete them.
- Enabled tone reference metadata is included in **Progress** JSON backups.

---

## 4×4 Tone-Pair & Sandhi Trainer

Open **Practice → `4×4 Tone-Pair & Sandhi Trainer`** (a compact summary matrix also appears inside **Progress**).

![4×4 Tone-Pair and Sandhi Trainer matrix](./screenshots/tone-pair-trainer.png)

### Reading the Matrix
- Rows represent the **1st syllable tone** (`T1`–`T4`) and columns represent the **2nd syllable tone** (`T1`–`T4`).
- Each cell shows historical pass rate and sample count (`n=...`) from your speech evaluations, color-coded by status:
  - **Strong:** `≥ 80%`
  - **Developing:** `60–79%`
  - **Weak:** `< 60%`
  - **Untested:** No samples recorded yet
- The weakest tested cell is highlighted automatically, with a one-tap **`Drill Weakest`** button.
- The `3+3` cell displays `3+3 → 2+3` as a reminder of spoken third-tone sandhi.

### Launching Focused Drills
1. Pick an **HSK Level** (`All HSK 1–9` or a specific level).
2. Choose a **Drill Style**: `Speaking & Tones`, `Listening Comprehension`, or `Tone Identification`.
3. Select **Drill Count** (`5`, `10`, or `15` words).
4. Tap any cell in the 4×4 matrix — or tap **`Drill Sandhi Rule`** on any of the **Mandarin Tone Sandhi Rules** cards (`3+3`, `不`, `一 → T2`, `一 → T4`) — to start a targeted 2-character drill immediately.
