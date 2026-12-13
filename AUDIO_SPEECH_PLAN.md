# HSK 3.0 Audio Clips & Speech Evaluation — Working Plan & Progress Tracker

- **Current Phase:** All Phases Complete (Phase 1 Audio, Phase 2 Offline Speech/Tone Evaluation, Phase 3 Deep Integration & Progress Analytics)
- **Current Active Step:** Complete — Verified via `mvn -B clean verify` (32/32 tests) and read-only Docker container smoke test (`hsk-revision:phase3`)
- **Last Updated:** 2026-12-13T23:35:00Z

## Resume Instructions
If work is interrupted, inspect the current `[ / ]` item in the checklist below and the Progress Log at the bottom, then run:
1. Audio pack regeneration (if `data/audio/audio-manifest.json` is missing or incomplete):
   ```bash
   ./data-prep/build_audio.sh
   ```
2. Full Maven build, Checkstyle (`scope=private`), Javadoc (`doclint=all`), and unit/integration tests:
   ```bash
   docker run --rm -v "$PWD:/build" -v hsk_m2_cache:/root/.m2 -w /build maven:3-eclipse-temurin-25-noble mvn -B clean verify
   ```
3. Full Docker runtime image build and verification:
   ```bash
   docker build -t hsk-revision:phase3 -t hsk-revision:latest .
   ```
4. Offline SenseVoice int8 ASR model fetch (if `data/models/asr/model.int8.onnx` is missing):
   ```bash
   ./data-prep/fetch_asr_model.sh
   ```

## Confirmed Decisions
- **Packaging:** Pre-generated audio pack (and Phase 2 ASR model) baked directly into the Docker image (`/app/audio`); volume mounting deferred unless image size becomes too large.
- **Build-time TTS Engine:** `sherpa-onnx` with `matcha-icefall-zh-baker` + `vocos-22khz-univ.onnx` (Mandarin Baker speaker, Apache 2.0, fast CPU flow-matching, explicit `lexicon.txt` phoneme overrides for polyphones), normalized in numpy/ffmpeg and encoded to **MP3 24 kHz mono, 48 kbps**.
- **Playback Controls:** Client-side normal (`1.0x`) and slow (`0.75x`, `preservesPitch = true`) via a singleton `HTMLAudioElement` (`src/main/resources/static/js/audio.js`) with HTTP `Range` / `206 Partial Content` support for iOS/iPadOS Safari.
- **Deterministic Clip Key Formula:**
  - `reading`: `rd_` + `sha256("reading|" + normText + "|" + normPinyinNumbered)[:16]`
  - `phrase`: `ph_` + `sha256("phrase|" + normText + "|")[:16]`
  - `grammar_example`: `gr_` + `sha256("grammar_example|" + normText + "|")[:16]`

---

## Roadmap Checklist

### Phase 1: Spoken Word & Phrase Audio Clips + Playback
- [x] **Step 1:** Create persistent working plan & progress tracker (`AUDIO_SPEECH_PLAN.md`).
- [x] **Step 2:** Build offline audio generation pipeline (`data-prep/Dockerfile.audio`, `data-prep/build_audio.py`, `data-prep/build_audio.sh`) and generate HSK 1–3 audio pack (`data/audio/`).
- [x] **Step 3:** Add Flyway migration `V3__audio_clips_schema.sql`, `application.yml` audio config, and `com.hsk.app.audio` package (`AudioProperties`, `AudioKeyGenerator`, `AudioModels`, `AudioRepository`, `AudioSeeder`, `AudioService`, `AudioController`).
- [x] **Step 4:** Wire `audioClipKey` into Dictionary, Lessons, Handwriting, SRS (`listening` card type), and Practice (`listening` quiz mode).
- [x] **Step 5:** Add frontend `static/js/audio.js`, integrate playback + listening UI across `index.html`, `app.js`, `lessons.js`, and `styles.css`.
- [x] **Step 6:** Update `Dockerfile`, `compose.yaml`, `README.md`, and `AGENTS.md`.
- [x] **Step 7:** Add unit & integration tests, run `mvn -B clean verify`, build Docker image, and run container smoke tests.

### Phase 2: Offline Speech Recognition & Tone Evaluation
- [x] **Step 2.1:** Vendor `sherpa-onnx-jvm` (`2.0.4`) in `libs/repo/` and fetch `sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2025-09-09` into `data/models/asr/` (`model.int8.onnx`: 227 MB, `tokens.txt`: 309 KB).
- [x] **Step 2.2:** Add `V4__speech_attempts_schema.sql`, update `application.yml` multipart/speech settings, `SecurityConfig` CSP (`media-src 'self' blob:; worker-src 'self';`) & `Permissions-Policy: microphone=(self)`, and NGINX `client_max_body_size 2m`.
- [x] **Step 2.3:** Implement `com.hsk.app.speech` (`SpeechProperties`, `SpeechModels`, `InvalidAudioException`, `WavAudioValidator`, `SpeechRecognizer`, `SherpaOnnxSpeechRecognizer`, `ToneSandhiNormalizer`, `ToneAnalyzer`, `PronunciationEvaluator`, `SpeechRepository`, `SpeechService`, `SpeechController`).
- [x] **Step 2.4:** Add frontend WAV capture & speech widget (`apiUpload()` in `api.js`, `pcm-worklet.js`, `speech.js`, `styles.css`).
- [x] **Step 2.5:** Update `Dockerfile` (JNI native libs + ASR model layer), `compose.yaml`, `README.md`, and `AGENTS.md`.
- [x] **Step 2.6:** Add unit & integration tests, run `mvn -B clean verify`, build `hsk-revision:phase2`, and run real-audio read-only Docker smoke test.

### Phase 3: Deep Speaking Integration & Progress Analytics
- [x] **Step 3.1:** Extend `SpeechRepository` with attempt lookup (`findAttemptSummary`), add `speaking` card type to SRS (`SrsModels`, `SrsService`, `SrsRepository`, `LessonModels`), and add `speaking` quiz mode to Practice (`PracticeModels`, `PracticeService`).
- [x] **Step 3.2:** Add speaking metrics, streak inclusion, weak-item speech failures, and backward-compatible JSON backup/restore (`ProgressModels`, `ProgressRepository`, `ProgressService`).
- [x] **Step 3.3:** Integrate reusable `createSpeechPracticeWidget()` and speak toggles across Dictionary modal, Phrases, Lessons, `speaking` Flashcards, `speaking` Practice quizzes, and Progress UI (`index.html`, `app.js`, `lessons.js`, `styles.css`).
- [x] **Step 3.4:** Expand `SpeechControllerIntegrationTest` for `speaking` SRS/quiz/progress/backup flows and verify `mvn -B clean verify`.
- [x] **Step 3.5:** Build `hsk-revision:phase3`, run read-only Docker smoke tests, and update `README.md`, `AGENTS.md`, and `AUDIO_SPEECH_PLAN.md`.

---

## Chronological Progress Log
- **2026-12-13T22:25:00Z** — Created `AUDIO_SPEECH_PLAN.md` and started Phase 1 implementation.
- **2026-12-13T22:28:30Z** — Completed Steps 2–5: generated 2,841 offline MP3 clips (`reading`: 1,009, `phrase`: 1,768, `grammar_example`: 64; 19.00 MiB payload / 26 MB on disk including manifest; verified polyphone `还` `hai2` vs `huan2` distinct clips), added `V3__audio_clips_schema.sql` & `com.hsk.app.audio`, wired `audioClipKey` + `listening` SRS/quiz modes, and built `static/js/audio.js` + UI controls.
- **2026-12-13T22:34:00Z** — Completed Steps 6–7: updated `Dockerfile`, `compose.yaml`, `README.md`, and `AGENTS.md`; added `AudioKeyGeneratorTest`, `AudioServiceTest`, `AudioStreamingIntegrationTest`, and `HskApplicationTests.audioClipsAndListeningModeWorkEndToEnd`; `mvn -B clean verify` passed (21/21 tests, Checkstyle `scope=private`, Javadoc `doclint=all`); built `hsk-revision:phase1` (182 MB content / 603 MB unpacked); verified read-only container startup (`Indexed 2841 offline audio clips`, `Linked 1030 readings and 1768 phrases`, `HTTP/1.1 206` Range streaming on both `还` polyphones).
- **2026-12-13T23:21:00Z** — Completed Phase 2 (Steps 2.1–2.6): vendored `sherpa-onnx-jvm-2.0.4.jar` (198 KB) in `libs/repo/`, fetched `sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2025-09-09` (`model.int8.onnx` 227 MB + `tokens.txt` 312 KB), added `V4__speech_attempts_schema.sql`, updated `SecurityConfig` CSP (`media-src 'self' blob:; worker-src 'self';`, `Permissions-Policy: microphone=(self)`), updated `nginx.conf.example`/`nginx.test.conf` (`client_max_body_size 2m`, `proxy_read_timeout 30s`), implemented `com.hsk.app.speech.*` (WAV validator, SenseVoice JNI loader, sandhi normalizer, YIN F0 Chao tone analyzer, DP segmental+tone evaluator, REST controller), built `pcm-worklet.js`/`speech.js`/`apiUpload()`, updated `Dockerfile`/`compose.yaml`/`README.md`/`AGENTS.md`; `mvn -B clean verify` passed (31/31 tests, 0 Checkstyle violations, 0 Javadoc warnings); built `hsk-revision:phase2` (347 MB content / 1.05 GB unpacked); verified read-only container ASR & tone evaluation (`GET /api/speech/capabilities` `modelLoaded: true`, `403` without CSRF, `你好` → `97%` `passed: true` with `3+3→2+3` sandhi & both tones `true`, `我爱你。` → `86%` `passed: true`, mismatch `我爱你` vs `你好` → `33%` `passed: false`).
- **2026-12-13T23:35:00Z** — Completed Phase 3 (Steps 3.1–3.5): added `SpeechRepository.findAttemptSummary`, `speaking` SRS card type & Lesson opt-in enrollment, `speaking` Practice quiz mode with server-side `speechAttemptId` validation, `ProgressModels`/`ProgressRepository`/`ProgressService` speech stats, streak union, `speechFails` weak items, and `BackupSpeechAttempt` export/idempotent import (preserving `schemaVersion=1` v1 compatibility); integrated speaking practice & lifecycle cleanup across Dictionary modal (with polyphone reading switcher), Phrases, Lessons (Step 2 vocab cards + Step 3 grammar examples & phrases), Flashcards (`speaking` deck with SM-2 rating suggestions), Practice quizzes, and Progress dashboard; `mvn -B clean verify` passed (32/32 tests, 0 Checkstyle violations, 0 Javadoc warnings); built `hsk-revision:phase3` / `latest` (1.05 GB total image size); verified read-only container smoke test (`index.html` speaking options: 2, `app.js`/`lessons.js` HTTP 200, `你好` MP3 → WAV evaluation `overallScore: 0.965`, `passed: true`, `/api/progress/summary` `speechAttempts: 1, speechPassRate: 1.0, averageToneScore: 0.9, currentStreakDays: 1`, `/api/progress/export` `schemaVersion=1`, idempotent `/api/progress/import` `importedSpeechAttempts: 0`); updated `README.md`, `AGENTS.md`, and `AUDIO_SPEECH_PLAN.md`.
