# HSK 3.0 Offline Practice Application

An offline-first, Dockerized **Java 25 / Spring Boot** web application for practicing **HSK 3.0 (Levels 1–9)** on a local network—designed for iPad (touch + Apple Pencil), iPhone, and desktop browsers behind an external NGINX HTTPS reverse proxy.

## Implemented Features

- **Guided Lessons (`/lessons`):** 386 offline thematic lessons across HSK Levels 1–9 (15 Level 1, 10 Level 2, 25 Level 3, 40 Level 4, 64 Level 5, 72 Level 6, 160 Level 7–9) covering all 11,000 vocabulary entries, with search/pagination, a 5-step guided flow (Overview, Vocabulary, Grammar & Phrases, Strict Stroke-Order Drill, and Lesson Checkpoint Quiz), opt-in SRS flashcard enrollment, and lesson progress backup/restore.
- **Strict Stroke-Order Handwriting Practice (`/handwriting`):** HTML5 Pointer-Events `<canvas>` (`touch-action: none`, Apple Pencil pressure, Mǐzìgé / Tiánzìgé grids, stroke-order animation) backed by `StrictStrokeMatcher` enforcing strict sequential stroke order (`0..N-1`), stroke count, direction, and path similarity using bundled Make Me a Hanzi data (100% coverage of all 3,088 HSK 1–9 characters).
- **Offline Dictionary (`/dictionary`):** Indexes all **11,000 entries** from `HSK1-Vocabulary-3.0.pdf` (300), `HSK2-Vocabulary-3.0.pdf` (200), `HSK3-Vocabulary-3.0.pdf` (500), `HSK4-Vocabulary-3.0.pdf` (1,000), `HSK5-Vocabulary-3.0.pdf` (1,600), `HSK6-Vocabulary-3.0.pdf` (1,800), and `HSK7-9-Vocabulary-3.0.pdf` (5,600), including `also:` alternate pronunciations, homographs, and **125,576 CC-CEDICT** secondary entries via SQLite FTS5.
- **Spaced-Repetition Flashcards (`/flashcards`):** SM-2 scheduler supporting Recognition, Recall (with inline scratchpad), Strict Handwriting, Listening (Audio → Meaning), and Speaking (Pronunciation & Tone evaluation with SM-2 rating suggestions) cards.
- **Example Phrases (`/phrases`):** 7,762 offline Tatoeba Mandarin–English sentences segmented into tap-to-define word tokens with spoken playback and pronunciation practice toggles.
- **Practice Quizzes (`/practice`):** Mixed, Hanzi → Meaning, Meaning → Hanzi, Sentence Cloze, Tone Identification, Listening Comprehension, Strict Handwriting, and Speaking & Tones prompts graded server-side (`speechAttemptId` verification).
- **Offline Pronunciation Audio (`/api/audio/**`):** Pre-generated offline 48 kHz / 128 kbps MP3 clips (`data/audio/`, L1–3 bundled with native `0.75×` slow clips; expand with `./data-prep/build_audio.sh --levels 4,5,6,7`) covering vocabulary readings, example phrases, and lesson grammar examples with normal (`1.0×`), native slow (`0.75×`, `?speed=slow`), HTTP `Range` (`206 Partial Content`) streaming for iOS/iPadOS Safari, and per-level coverage tracking in `/progress`.
- **Offline Speech Recognition & Tone Evaluation (`/api/speech/**`):** In-browser `AudioWorklet` 16 kHz mono WAV capture paired with in-process `sherpa-onnx` SenseVoice int8 Mandarin ASR, Mandarin tone sandhi normalization (`3+3→2+3`, `一`, `不`), and pure-Java YIN F0 pitch-contour evaluation integrated across Dictionary detail modals, Phrases, Lessons, Flashcards, and Practice quizzes.
- **Progress Tracking (`/progress`):** HSK Level 1–9 mastery bars, per-level offline audio coverage bars, daily streak (including speech attempts), retention rate, handwriting strict-order accuracy, speaking pass rate & tone averages, weak-item drill launcher, and backward-compatible JSON backup export/import (`srsCards`, `handwritingAttempts`, `lessonProgress`, and `speechAttempts`).
- **Offline GB-Standard Chinese Typography:** Self-hosted subsetted **LXGW WenKai GB** (`src/main/resources/static/fonts/LXGWWenKaiGB-Regular.woff2`, SIL OFL 1.1) with `lang="zh-Hans"` tagging so Simplified Chinese characters render cleanly in Mainland textbook style across iPad, iPhone, and desktop browsers (regenerated via `data-prep/build_font.py`).
- **Security & Javadoc:** Strict CSP (`default-src 'self'`), CSRF cookie protection, parameterized SQLite queries, NGINX reverse-proxy compatibility (`Authorization` header ignored in passwordless mode), and 100% `public` + `private` Javadoc enforced via Checkstyle and `maven-javadoc-plugin`.

## Documentation

Full user, feature, and self-hosting guides live in [`docs/`](docs/README.md):

- [Documentation Hub & Quick Start](docs/README.md) — overview, navigation map, daily routine, and device tips
- [Learning & Spaced Repetition](docs/learning-and-srs.md) — guided 5-step lessons, 6 flashcard modes, SM-2 vs. FSRS-5, caps, leeches, and shortcuts
- [Handwriting & Component Explorer](docs/handwriting-and-components.md) — canvas controls, strict stroke-order grading, radicals, IDS components, and confusables
- [Audio, Speech & Tones](docs/audio-speech-and-tones.md) — offline audio, Mandarin ASR/tone scoring, Tone Calibration, and 4×4 Tone-Pair & Sandhi Trainer
- [Dictionary, Reader & Organization](docs/dictionary-reader-and-organization.md) — FTS5 search, example phrases, Paste & Read reader, notes, and custom word lists
- [Practice Quizzes & Mock Exams](docs/practice-and-mock-exams.md) — 11 quiz modes, timed mock HSK exams, flagging, and Pre-Submission Question Review
- [Progress, Profiles & Backups](docs/progress-profiles-and-backups.md) — dashboards, heatmaps, multi-user profiles, JSON backups, themes, and offline PWA
- [Deployment & Configuration](docs/deployment-and-configuration.md) — Docker Compose, NGINX HTTPS, `HSK_*` env vars, data prep scripts, and build verification

## Building & Running

### Local Build & Verification

```bash
mvn clean verify
```

### Regenerating the Offline Pronunciation Audio Pack

```bash
./data-prep/build_audio.sh
```

Uses an isolated helper container (`data-prep/Dockerfile.audio` with `sherpa-onnx` `matcha-icefall-zh-baker` + `ffmpeg` SoXR 48 kHz resampling) to generate `data/audio/` (normal `1.0×` and native `0.75×` `*_slow.mp3` clips), mounted read-only into `/app/audio` by [compose.yaml](file:///project/compose.yaml) (`HSK_AUDIO_VOLUME`, default `./data/audio`). Place optional human-recorded overrides at `data-prep/audio-overrides/<clip_key>.mp3` (and `<clip_key>_slow.mp3`) before running.

### Fetching the Offline Mandarin ASR Model

```bash
./data-prep/fetch_asr_model.sh
```

Downloads the quantized `sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2025-09-09` model into `data/models/asr/` (baked into `/app/models/asr` by `Dockerfile`).

```bash
docker compose up -d --build
```

See [compose.yaml](file:///project/compose.yaml) and [nginx.conf.example](file:///project/nginx.conf.example) for wiring the container (`hsk-revision:8080`) behind your NGINX HTTPS proxy (with optional HTTP Basic Auth).

### Testing With a Self-Signed NGINX HTTPS Proxy

Use [compose.test-nginx.yaml](file:///project/compose.test-nginx.yaml) and [nginx.test.conf](file:///project/nginx.test.conf) to spin up both `hsk-app` and a local test NGINX proxy on `https://localhost:8443` (with automatic self-signed TLS cert generation):

```bash
docker compose -f compose.test-nginx.yaml up -d --build
```

To also test HTTP Basic Auth in NGINX (defaults to `hsk` / `hsktest`):

```bash
ENABLE_BASIC_AUTH=true docker compose -f compose.test-nginx.yaml up -d --force-recreate nginx-proxy
```
