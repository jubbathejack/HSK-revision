# HSK 3.0 Offline Practice Application — Feature & Upgrade Options

A reference plan capturing candidate enhancements now that the full **HSK 3.0 Levels 1–9** curriculum is implemented. All options assume the app's core constraints: **100% offline runtime**, **strict CSP (`default-src 'self'`, no `innerHTML` or inline scripts/styles)**, **touch/Apple Pencil ergonomics (`>= 44px` targets)**, and **backward-compatible SQLite migrations + JSON backups**.

---

## Current Baseline
- **Curriculum & Lexicon:** 11,000 HSK 1–9 entries (`L1=300, L2=200, L3=500, L4=1,000, L5=1,600, L6=1,800, L7–9=5,600`), 386 thematic lessons (`lessons-1-9.json`), 125,576 CC-CEDICT entries, 7,762 Tatoeba example phrases, and 4,438 Hanzi stroke records covering 100% of all 3,088 HSK 1–9 characters.
- **Core Trainers:** Guided 5-step lesson player, strict stroke-order `HanziCanvas` (Guided & Freehand), SM-2 SRS flashcards (Recognition, Recall, Handwriting, Listening, Speaking), mixed/mode-specific quizzes, offline SenseVoice ASR + YIN F0 pitch evaluation + native speaker tone calibration, self-hosted `LXGW WenKai GB` font, and 2,841 L1–3 MP3 clips.

---

## Quick-Reference Priority Matrix

| Option | Focus Area | Impact | Effort | Flyway Migration? | Primary Areas Touched |
| --- | --- | --- | --- | --- | --- |
| **1** | Higher-Sample-Rate Audio & Smooth Slow Playback | High | Low–Med | Optional (`slow_file_path`) | `data-prep/build_audio.py`, `AudioController/Service/Seeder`, `audio.js`, `compose.yaml` |
| **2** | Multi-Character Handwriting & Audio Dictation (`听写`) | High | Medium | No | `app.js`, `lessons.js`, `PracticeService`, `SrsRepository` |
| **3** | Offline "Paste & Read" Chinese Reader | High | Medium | Optional (`reader_texts`) | `DictionaryController/Service/Repository`, new `reader.js`, `index.html`, `styles.css` |
| **4** | Character Component, Radical & Confusable Explorer | Med–High | Medium | No | `HandwritingController/Repository`, `DictionaryService`, `app.js`, `styles.css` |
| **5** | 4×4 Tone-Pair & Sandhi Trainer | High | Medium | No | `SpeechRepository`, `PracticeService`, `speech.js` / `app.js` |
| **6** | Personal Study Notes, Mnemonics & Comparisons | Medium | Low–Med | Yes (`V6`: `entry_notes`) | `ProgressModels`, new notes controller/repo, `DictionaryService`, `app.js` |
| **7** | SRS Scale & Ergonomics (Caps, Lists, Leeches, FSRS, Keys) | High | Med–High | Yes (`V6`/`V7`: settings, lists) | `SrsScheduler`, `SrsService/Repository`, `app.js` |
| **8** | Richer Progress Analytics & Timed Mock HSK Exams | Medium | Medium | No | `ProgressRepository/Service`, `PracticeService`, `app.js` |
| **9** | Offline PWA Service Worker & Optional User Profiles | Med–High | Low / High | Optional (`user_id` scoping) | `sw.js`, `SecurityConfig` CSP, or auth/profile filter |

---

## Option 1: Higher-Sample-Rate Audio & Smooth Slow Playback

### Why Current Slow Playback Sounds Rough
Currently, [build_audio.py](file:///home/jack/git/HSK-revision/data-prep/build_audio.py) synthesizes speech with `sherpa-onnx` (`matcha-icefall-zh-baker` + `vocos-22khz-univ.onnx` at ~22.05 kHz), resamples to `-ar 24000`, and encodes MP3 at `-b:a 48k`. When [audio.js](file:///home/jack/git/HSK-revision/src/main/resources/static/js/audio.js) plays a clip at `playbackRate = 0.75` with `preservesPitch = true`, browser WSOLA time-stretching operates on a low-sample-rate, heavily quantized 48 kbps MP3 stream, amplifying metallic phase/ringing artifacts.

### Upgrade Approaches (Combinable)

1. **1A — Higher Sample Rate & Bitrate Pipeline (`44.1 kHz` / `48 kHz`, `96–128 kbps` or AAC/M4A):**
   - Update `encode_pcm_to_mp3()` in `data-prep/build_audio.py` to upsample cleanly with `ffmpeg` (`aresample=resampler=soxr:precision=28` -> `-ar 48000` or `-ar 44100`, `-b:a 128k`, or switch to 48 kHz AAC-LC `.m4a` / MP3) and record the updated `sampleRateHz` in `audio-manifest.json`.
   - Evaluate whether a higher-native-sample-rate offline Mandarin TTS vocoder/model (e.g., Kokoro/VITS or higher-band vocoder supported by `sherpa-onnx`) further improves high-frequency consonant clarity (`sh`, `x`, `q`, `ch`, `s`) before stretching.
   - Regenerate L1–3 clips with `--force` and synthesize L4–9 clips incrementally with `./data-prep/build_audio.sh --levels 4,5,6,7`.

2. **1B — Dedicated Native `0.75×` TTS Slow Clips (`*_slow.mp3`):**
   - Best perceptual smoothness: instead of stretching `1.0×` audio in the browser, have `build_audio.py` synthesize a second clip per entry/phrase using `tts.generate(tts_input, sid=0, speed=0.75)` (slowing acoustic duration natively inside the TTS model, which preserves formants cleanly with zero WSOLA artifacts!).
   - Serve via `/api/audio/{clipKey}?speed=slow` (or a `slow_file_path` column in `audio_clips` added via Flyway migration), falling back seamlessly to `playbackRate = 0.75` if a slow file is absent.

3. **1C — Persistent `/data/audio` Volume & Audio Coverage Status:**
   - Mount `/app/audio` as a persistent Docker volume alongside `/data` (in [compose.yaml](file:///home/jack/git/HSK-revision/compose.yaml)) so full HSK 1–9 audio (~18k+ clips across readings, phrases, and grammar examples) does not bloat application image rebuilds.
   - Enhance `/api/audio/status` + Progress/Settings UI to report per-level audio clip coverage (`L1..L7`).

---

## Option 2: Multi-Character Handwriting & Audio Dictation (`听写`)

- **Current State:** `HanziCanvas` already supports canonical `1024×1024` pointer-event capture and strict stroke-order grading, but flashcard `handwriting`/`recall` cards and `PracticeService` quizzes only test the *first* character of multi-character words.
- **Enhancements:**
  - **Multi-character step-through:** Sequence through all characters of 2–4 character words and HSK 6–9 idioms (`成语`), showing a character stepper indicator (`[好] [了]`, `[四] [面] [楚] [歌]`) on the flashcard/quiz stage and grading each character sequentially in strict stroke order.
  - **Dictation (`听写`) Quiz & SRS Mode:** Prompt with audio + English definition (hiding both Hanzi and pinyin), requiring the learner to recall the word and write every character freehand on `HanziCanvas`.
  - **iPad UX polish:** Add an optional palm/stylus auto-advance delay toggle after passing a character cleanly.

---

## Option 3: Offline "Paste & Read" Chinese Reader

- **Current State:** You already have the exact greedy longest-match segmentation logic in Python (`build_offline_datasets.py`) and 11,000 HSK + 125,576 CC-CEDICT entries in SQLite.
- **Enhancements:**
  - **Backend (`POST /api/reader/analyze`):** Segment arbitrary pasted Chinese paragraphs (up to e.g. 5,000 characters) server-side in Java against `hsk_entries` + `cedict_entries`, returning tokens tagged with `text`, `hskLevel` (`1..7` or `null`), `primaryPinyin`, `primaryDefinition`, `entryId`, and learner `srsStatus` (`unseen` / `learning` / `mastered`).
  - **Frontend (`Reader` tab):**
    - Color-coded HSK level highlights (`L1–3`, `L4–6`, `L7–9`, non-HSK).
    - **Adaptive Ruby Pinyin:** Toggle pinyin annotations off, all-on, or *only on unknown/HSK 4+ words*.
    - Tap any token to open the existing `showWordLookupModal` / `openEntryDetailModal` (with audio, stroke drill jump, and `+ Flashcards`), plus an optional **Readability Breakdown** pill (`78% HSK 1–4 · 14% HSK 5–6 · 8% HSK 7–9`).

---

## Option 4: Character Component, Radical & Confusable-Character Explorer

- **Current State:** `hanzi_characters` stores `radical`, `decomposition` (IDS structure, e.g. `⿰氵青`), `stroke_count`, and `pinyin_json` for 4,438 characters (including all 3,088 HSK 1–9 Hanzi), currently displayed only as static text.
- **Enhancements:**
  - **Interactive Component Lookup:** Make radicals and IDS component characters clickable in Dictionary modals and Handwriting view—tapping `青` shows all characters sharing component `青` (`请, 清, 情, 晴, 精, 静`) grouped by HSK level.
  - **Radical & Stroke Browser:** Add a collapsible radical/stroke-count filter alongside level filtering in the Handwriting tab.
  - **Confusable-Character & Homophone Drills:** Automatically pair visually similar characters (`已/己/巳`, `辩/辨/瓣`, `末/未`) or same-pinyin homophones (`做/作`, `再/在`, `必须/必需`) for targeted multiple-choice and handwriting discrimination quizzes.

---

## Option 5: 4×4 Tone-Pair & Sandhi Trainer

- **Current State:** The offline speech pipeline (`SherpaOnnxSpeechRecognizer` + `ToneSandhiNormalizer` + `ToneAnalyzer` + `ToneReferenceService`) already extracts per-syllable canonical and sandhi-adjusted tones (`1..5`) and persists `syllable_details_json` in `speech_attempts`.
- **Enhancements:**
  - **4×4 Tone-Pair Mastery Matrix:** Aggregate historical `speech_attempts` by adjacent `(tone_i, tone_{i+1})` pairs (`1+1`, `2+3`, `3+3 → 2+3`, `4+2`, etc.) and render a color-coded grid showing pass rate and sample count per combination.
  - **Targeted Tone-Pair Drill:** Clicking any weak cell (e.g. `T2 + T3`) starts a focused 10-item speaking or listening drill drawing 2-character HSK words matching that exact tone pair.

---

## Option 6: Personal Study Notes, Mnemonics & Synonym Comparisons

- **Current State:** All vocabulary meanings come strictly from the imported PDFs and CC-CEDICT, with no space for learner annotations.
- **Enhancements:**
  - **Schema (`V6__study_notes_schema.sql`):** `entry_notes (id, entry_id UNIQUE, note_text, updated_at)` (or natural key lookup for export).
  - **API & UI:** Inline editable note box inside Dictionary detail modals and on the revealed back of Flashcards—ideal for capturing HSK 4–9 register notes or near-synonym distinctions (`终于` vs `到底`, `以后` vs `后来`).
  - **Backup Compatibility:** Add optional nullable `entryNotes` list to `ProgressBackupPayload` (`schemaVersion = 1`) matched by `(simplified, hskLevel)`.

---

## Option 7: SRS Scale & Ergonomics (11,000-Card Workflow)

- **Daily New-Card & Review Caps:** Persist learner preferences (`dailyNewLimit`, `dailyReviewLimit`, `preferredScheduler`) in a `user_settings` table instead of relying on fixed `30` due / `15` new query params.
- **Leech Detection & Suspend/Bury:** Flag cards with repeated lapses (`lapses >= 6`) and allow one-tap **Bury until tomorrow** or **Suspend** during flashcard sessions.
- **Custom Word Lists / Bookmarks:** Allow tagging/starring words from Dictionary, Reader, or Lessons into named lists (e.g. *"Business Chinese"*, *"Weak Synonyms"*) and reviewing/quizzing scoped to a list.
- **Optional FSRS Scheduler:** Add an `FsrsScheduler` alongside `Sm2SrsScheduler` behind a common interface for smoother long-term intervals across 5,000+ upper-level cards.
- **Desktop Keyboard Shortcuts:** In Flashcards view, bind `Space` (reveal answer), `1`–`4` (Again/Hard/Good/Easy), `R` (play normal audio), and `S` (play slow audio), ignoring keystrokes when modals or text inputs are focused.

---

## Option 8: Richer Progress Analytics & Timed Mock HSK Exams

- **Expanded Progress Dashboard:**
  - **Study Heatmap Calendar:** 90- or 365-day activity grid built from `review_logs`, `handwriting_attempts`, `quiz_sessions`, and `speech_attempts` dates (rendered with semantic CSS grid classes—no inline styles).
  - **7-Day Due Forecast:** Bar chart predicting upcoming SRS review load from `srs_cards.due_at`.
  - **Per-Tone & Handwriting Mastery:** Accuracy bars for Tone 1 / Tone 2 / Tone 3 / Tone 4 / Neutral plus distinct Hanzi passed (`X / 3,088`).
- **Timed Mock HSK Mini-Exams:**
  - Simulated level exams (`HSK 1..7–9`) combining fixed sections (Listening, Cloze, Meaning/Hanzi, Tone, Writing) with a countdown timer, deferred feedback until completion, and a one-click "Review & Enroll Missed Words" summary.

---

## Option 9: Offline PWA Service Worker & Optional Multi-User Profiles

- **True Offline PWA Cache (`sw.js`):**
  - Register a lightweight Service Worker (same-origin, permitted by `worker-src 'self'`) precaching `index.html`, `styles.css`, ES modules under `/js/`, and `LXGWWenKaiGB-Regular.woff2` so iPad/iPhone Home Screen launches feel instant even when temporarily away from the LAN server, while gracefully notifying on offline API writes.
- **Optional Multi-User Profiles:**
  - If multiple household learners share one container, add lightweight profile selection (or honor an NGINX-forwarded `X-Forwarded-User` / `Remote-User` header) scoping `srs_cards`, `handwriting_attempts`, `lesson_progress`, `speech_attempts`, and `speech_tone_references` per profile while sharing the read-only dictionary, strokes, phrases, lessons, and audio clips.
