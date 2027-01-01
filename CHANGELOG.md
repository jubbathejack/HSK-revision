# Changelog

All notable changes to **HSK 3.0 Offline Practice** are documented in this file.

The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html) with a **Git Flow** branching workflow:

- Changes land under `[Unreleased]` while developed on feature branches (`feat/*`, `fix/*`) and integrated into `develop`.
- When cutting a release, create a `release/x.y.z` branch, move `[Unreleased]` entries under `## [x.y.z] - YYYY-MM-DD`, bump the version in `pom.xml`, merge to `main` (tagged `vx.y.z`) and back into `develop`.

## [Unreleased]

## [0.7.1] - 2027-01-01

### Changed
- Bumped offline PWA Service Worker cache version to `hsk-pwa-v16` (`sw.js`).

### Removed
- **Stroke-Order Number Badge & Directional Arrow** (`HandwritingProperties`, `HandwritingModels`, `HandwritingService`, `application.yml`, `canvas.js`, `canvas-settings.js`, `styles.css`, `compose.yaml`, `templates/hsk-revision.xml`, `docs/handwriting-and-components.md`, `docs/deployment-and-configuration.md`): Removed the numbered start badge, directional arrow overlay, and `hsk.handwriting.show-order-numbers` (`HSK_HANDWRITING_SHOW_ORDER_NUMBERS`) setting to align with Skritter's clean, uncluttered writing canvas.

## [0.7.0] - 2027-01-01

### Added
- **Skritter-Inspired Writing Presentation, Stroke Snapping & Canvas Settings Drawer** (`HandwritingProperties`, `HandwritingModels`, `HandwritingService`, `application.yml`, `canvas.js`, `canvas-settings.js`, `index.html`, `app.js`, `lessons.js`, `multi-char-writer.js`, `styles.css`, `compose.yaml`, `templates/hsk-revision.xml`):
  - Enlarged, contrast-haloed stroke-order badges rendered on top of separated directional arrows (starting outside the badge edge and drawn above user ink so numbers are never obscured), toggleable down to a minimal dot + arrow.
  - Stroke snapping enabled by default (`snapStrokes: true`), cross-fading accepted strokes over 180 ms into crisp Make Me a Hanzi calligraphy glyphs while preserving raw stroke points; quadratic midpoint smoothing with refined stroke widths and an optional Apple Pencil **Thin stylus ink** toggle when raw ink is displayed.
  - Native `<dialog>` **Writing Canvas Settings** drawer/bottom sheet (gear button across Handwriting Studio, Lesson Step 4, and Multi-Char Writer) with accessible switches and segmented controls, persisted in `localStorage` with server defaults configurable via `hsk.handwriting.snap-strokes`, `hsk.handwriting.show-order-numbers`, and `hsk.handwriting.thin-stylus-ink` (`HSK_HANDWRITING_*`).

### Changed
- Bumped offline PWA Service Worker cache version to `hsk-pwa-v15` and added `/js/canvas-settings.js` to `APP_SHELL_ASSETS` (`sw.js`).

## [0.6.0] - 2027-01-01

### Added
- **Smooth Directional Stroke-Order Animation & Settings Override** (`HandwritingProperties`, `HandwritingModels`, `HandwritingService`, `HandwritingController`, `application.yml`, `canvas.js`, `app.js`, `compose.yaml`, `templates/hsk-revision.xml`, `docs/handwriting-and-components.md`, `docs/deployment-and-configuration.md`): Stroke-order animations on `HanziCanvas` now smoothly fill each stroke in red along its canonical writing direction (clipped to the exact Make Me a Hanzi calligraphy outline) by default. Configurable via `hsk.handwriting.stroke-animation-mode` (`HSK_HANDWRITING_STROKE_ANIMATION_MODE`: `smooth` default or `instant`/`step`/`discrete`) in `application.yml`, exposed read-only at `GET /api/handwriting/config`, and covered by unit and integration tests.

### Changed
- Bumped offline PWA Service Worker cache version to `hsk-pwa-v14` and added `/api/handwriting/config` to the profile-agnostic `RUNTIME_CACHE` prefixes (`sw.js`).

## [0.5.3] - 2026-12-27

### Fixed
- **iOS/iPadOS Home Screen App Icon** (`apple-touch-icon.png`, `icon-192.png`, `icon-512.png`, `data-prep/build_icons.py`, `index.html`, `manifest.webmanifest`, `sw.js`, `StaticAssetCacheConfig`, `nginx.conf.example`): Added opaque raster PNG icons rendered with the bundled `LXGW WenKai GB` font (`180×180`, `192×192`, `512×512`) and linked `apple-touch-icon` and `apple-mobile-web-app-title` so iOS Home Screen installs display the `汉` seal icon instead of a generic "H" monogram; added PNG ETag caching, bumped the offline PWA Service Worker cache to `hsk-pwa-v13`, and documented the optional NGINX Basic Auth icon/manifest exemption.

## [0.5.2] - 2026-12-26

### Security
- **Read-Only Flashcard Session (CWE-352)** (`SrsService`, `SrsController`, `app.js`): `GET /api/flashcards/session` no longer auto-enrolls cards; enrollment happens only via CSRF-protected `POST /api/flashcards/enroll`, which the frontend now calls automatically on first use.
- **Backup Import / Weak-Items DoS Hardening (CWE-407)** (`V13__progress_dedup_and_analytics_indexes.sql`, `ProgressRepository`): Adds composite unique dedup indexes for speech attempts and quiz sessions (`INSERT OR IGNORE` on import, so duplicate sessions no longer duplicate answers), partial analytics indexes, and a CTE pre-aggregated `findWeakItems` query with a 5-second timeout.
- **Private Data-Prep Caches (CWE-59, CWE-377)** (`data-prep/secure_cache.py`, `build_font.py`, `fetch_open_datasets.py`, `build_offline_datasets.py`): Caches moved from shared `/tmp` to private `0700` per-user directories under `~/.cache/hsk-revision` (overrides `HSK_DATA_CACHE`, `HSK_FONT_CACHE`) with symlink/ownership checks and exclusive atomic writes.
- **DOM-append XSS** (`app.js`, `sw.js`): Resolves CodeQL `js/xss-through-dom` and `js/xss-through-exception` on `el()`; Service Worker cache bumped to `hsk-pwa-v12`.

## [0.5.1] - 2026-12-26

### Security
- **Linear-Time Pinyin Parsing (`java/polynomial-redos`, CWE-1333)** (`PronunciationEvaluator`, `PronunciationEvaluatorTest`): Replaced backtracking regexes (`\s*/\s*` and `EDGE_PUNCTUATION`) in `expandPinyinOptions()` with linear-time character and Unicode code-point scans (`normalizeSpacesAroundSlashes`, `stripEdgePunctuation`) plus regression tests against adversarial whitespace and punctuation inputs.
- **Exception-to-DOM Hardening (`js/xss-through-exception`, CWE-79)** (`app.js`, `lessons.js`, `tone-calibration.js`, `analytics.js`, `mock-exam.js`, `notes.js`, `profiles.js`, `srs-controls.js`, `wordlists.js`, `sw.js`): Hardened `el()` across all 7 frontend modules to require `child instanceof Node` before `appendChild()` (coercing all other values to text nodes), routed caught exception messages directly through `.textContent` via `textEl()`/`makeTextEl()`, and bumped the offline PWA Service Worker cache version to `hsk-pwa-v10`.

## [0.5.0] - 2026-12-26

### Added
- **Hanzi Etymology & Component-Colored Strokes** (`V12__hanzi_etymology_and_srs_pedagogy.sql`, `build_offline_datasets.py`, `OfflineDataSeeder`, `HandwritingModels`, `HandwritingRepository`, `canvas.js`, `components.js`, `lessons.js`, `app.js`, `styles.css`): Persists Make Me a Hanzi etymology metadata (`type`, `hint`, `phonetic`, `semantic`) and per-stroke component indices (`matches`) with idempotent startup backfill; adds a reusable mnemonic etymology card and a theme-aware `"Color Parts"` stroke-group toggle in Handwriting Studio and Lesson Step 4.
- **SRS Learn-Ahead Relearning & Automatic Sibling Burying** (`SrsModels`, `SrsRepository`, `SrsService`, `srs-controls.js`, `app.js`): Adds a 20-minute learn-ahead window for `learning`/`relearning` cards (playable even when the daily review cap is reached), an in-session relearning queue with `"Relearning (N)"` pill and `"Review Relearning Cards Now"` action, and configurable automatic sibling burying until tomorrow UTC (`user_settings.bury_siblings`, enabled by default) with live client queue pruning.
- **Sentence Reordering Practice Mode (`连词成句`)** (`PracticeModels`, `PracticeRepository`, `PracticeService`, `index.html`, `app.js`, `styles.css`): Adds `sentence_reorder` to both standalone Practice mode and `mixed` mode (keeping Lesson Checkpoint quizzes unchanged), persisting authoritative `expected_answer` values in `quiz_session_questions`, rendering an index-tracked tap-to-assemble word-tile UI, and grading punctuation-stripped Chinese output server-side.
- **Offline Reader `i+1` Mining & Corpus Feed** (`ReaderModels`, `ReaderRepository`, `ReaderService`, `ReaderController`, `reader.js`, `styles.css`): Extracts `i+1` sentences and ranked unseen HSK mining candidates during `POST /api/reader/analyze` with batch flashcard enrollment (`POST /api/flashcards/enroll-batch`), and adds `GET /api/reader/i-plus-one` with a level-filtered corpus reading feed (with `i+2` fallback) and one-click mining/open-in-reader actions.
- **Maven Dependency Submission Workflow** (`.github/workflows/dependency-submission.yml`): Submits resolved transitive Maven dependency snapshots (`advanced-security/maven-dependency-submission-action@v6.0.1`, job ID `submit-maven`) on pushes to `main` and `develop` (plus manual `workflow_dispatch`) so GitHub's Dependency Graph and Dependabot alerts stay current after releases.
- **Today's Study Plan (`GET /api/progress/daily-plan`)** (`ProgressModels`, `ProgressRepository`, `ProgressService`, `ProgressController`, `lessons.js`, `app.js`, `styles.css`): Computes a dynamic, profile-scoped 4-step daily study checklist (SRS review quota, next/in-progress curriculum lesson, targeted weak-item or plateau drill, and strict stroke-order writing goal) rendered at the top of the default Lessons landing view with one-click launchers and quick intermediate-drill shortcuts.
- **Measure-Word (`量词`) & Polyphone (`多音字`) Practice Drills** (`PracticeModels`, `PracticeRepository`, `PracticeService`, `index.html`, `app.js`, `styles.css`): Adds `measure_word` (derived from CC-CEDICT `CL:` annotations, preferring specific non-`个` classifiers with strictly non-valid distractors) and `polyphone` (derived from HSK 1–9 compound words excluding sandhi-only `不`/`一` and neutral tones, suppressing pre-submit audio and showing contrast word readings on grading) to standalone Practice quizzes.
- **Authored HSK 4–9 Grammar Curriculum & Idempotent Refresh** (`data-prep/build_lessons.py`, `LessonSeeder`): Replaces generic boilerplate grammar templates across all 336 HSK 4–9 lessons with curated, level-calibrated grammar pattern banks (40 L4, 48 L5, 48 L6, 55 L7–9) anchored to each unit's vocabulary and grounded Tatoeba examples, and updates `LessonSeeder` to refresh changed lesson metadata/grammar notes on existing SQLite databases without disturbing `lesson_progress`.

### Changed
- **Mock Exam Validity & Timer Integrity** (`MockExamModels`, `MockExamRepository`, `MockExamService`, `mock-exam.js`): Matches real HSK exam conventions by keeping Reading pinyin hints on HSK 1–2 and hiding them on HSK 3–9, stripping `audioClipKey` on all Reading questions, keeping character-shown stroke-order Writing on HSK 1–2 while switching HSK 3–9 to recall-from-memory (with `targetWord` preserved server-side only), replacing all occurrences and preferring same-length distractors in Cloze, varying tones across multiple syllables on multi-syllable words, redacting target Hanzi from hints/prompts, and enforcing server-side elapsed timing with a `timedOut` result badge.
- Bumped offline PWA Service Worker cache version to `hsk-pwa-v9` (`sw.js`).

## [0.4.1] - 2026-12-26

### Added
- **Unraid Docker Template & Community Applications Metadata** (`templates/hsk-revision.xml`, `ca_profile.xml`, `templates/img/hsk-revision.png`, `docs/deployment-and-configuration.md`, `README.md`): Added a Docker Template v2 XML targeting `ghcr.io/jubbathejack/hsk-revision:latest` (with a `develop` branch tag option, `--user 99:100` Unraid appdata ownership, optional read-only `/app/audio` mount, and full `HSK_*` configuration fields), a root `ca_profile.xml` maintainer profile, a 256×256 PNG app icon matching `icon.svg`, and an Unraid deployment guide.

## [0.4.0] - 2026-12-25

### Security
- Upgraded Spring Boot from `4.1.3` to `4.1.4` (`pom.xml`), updating embedded Apache Tomcat from `11.0.27` to `11.0.30` to resolve critical vulnerability **CVE-2026-118028** (`GHSA-hjgg-fgrg-v37h`), along with Spring Boot `4.1.4` security fixes (`CVE-2026-59463`, `CVE-2026-59464`, `CVE-2026-59465`), Spring Framework `7.0.12`, Spring Security `7.1.4`, and Jackson `3.1.9`.

### Added
- **Authoritative Quiz Session Integrity** (`V11__quiz_session_questions_schema.sql`, `PracticeRepository`, `PracticeService`, `PracticeController`, `LessonController`): Persists generated quiz prompts per session in `quiz_session_questions`, grades submissions 1-to-1 against stored session questions over the full question count, rejects duplicate submissions with HTTP `409 Conflict`, and enforces single-use and session-freshness validation for `speechAttemptId` (`quiz_answers.speech_attempt_id`).
- **Expanded Progress Backups (`schemaVersion = 1`)** (`ProgressModels`, `ProgressRepository`, `ProgressService`, `ProgressController`): Added optional `reviewLogs` and `quizSessions` export/import using portable natural keys, `@Pattern` allowlists, finite-number and timestamp validation (HTTP `400 Bad Request` on invalid payloads), and handwriting attempt deduplication on import.
- **Offline PWA Range Audio Slicing** (`sw.js`, `ToneReferenceController`): Added HTTP `206 Partial Content` byte-range slicing from `AUDIO_CACHE` for iOS/iPadOS offline audio playback and switched `ToneReferenceController` to `ByteArrayResource` for Spring Range support.
- **Cloud Dev Environment Metadata** (`.agents/environment.json`): Added automated environment setup configuration for cloud agent workspaces.

### Changed
- **PWA Service Worker Cache Isolation (`hsk-pwa-v7`)** (`sw.js`, `profiles.js`): Split `RUNTIME_CACHE` (strictly profile-agnostic endpoints) from `PROFILE_CACHE` (profile-hydrated endpoints) with cache size caps and automatic `PROFILE_CACHE` purge on profile switch or deletion.
- **Non-Blocking Offline Speech Evaluation** (`SpeechService`, `ToneReferenceService`, `SherpaOnnxSpeechRecognizer`): Moved blocking ASR/F0 execution outside `@Transactional` boundaries using `TransactionTemplate` for SQLite writes with post-commit cache invalidation, and guarded native `sherpa-onnx` recognizer lifecycle and library loading with `ReentrantReadWriteLock` and atomic synchronization.
- Updated `AGENTS.md` to reference Spring Boot `4.1.4`.

### Fixed
- **FSRS Mastery & Disjoint Multi-Card Counts** (`ProgressRepository`, `PrometheusMetricsRepository`, `ReaderRepository`): Aggregated per-entry `MAX(status_rank)` and aligned mastery thresholds with FSRS stability/interval (`state = 'review'` with `interval_days >= 14`, FSRS stability `>= 14.0`, or legacy SM-2 `repetitions >= 3`).
- **Defensive Date & Instant Parsing** (`ProgressRepository`, `PrometheusMetricsRepository`, `SrsRepository`): Hardened `LocalDate.parse` and `Instant.parse` against malformed timestamps.
- **iPad, Touch & Microphone Ergonomics** (`lessons.js`, `canvas.js`, `speech.js`): Preserved `<input>` focus/keyboard during debounced Lessons directory search; added `pointercancel` palm rejection, cached palette/`Path2D` strokes, zero-rect guard, and `dispose()` to `HanziCanvas`; stopped caching failed speech capability probes and added abort-safe microphone cleanup across async awaits.
- **Dictation Prompt Answer Leaks & Flaky Test** (`PracticeService`, `HskApplicationTests`): Added `redactDictationPrompt()` to strip/mask target Hanzi from dictation glosses (342 HSK entries including `面` and `结果`) and switched the dictation pinyin hint test assertion to word-boundary matching.

## [0.3.0] - 2026-12-20

### Added
- **GitHub Actions Multi-Arch Docker & GHCR Workflow** (`.github/workflows/docker-publish.yml`): Native `linux/amd64` (`ubuntu-latest`) and `linux/arm64` (`ubuntu-24.04-arm`) builds with cached datasets, ASR model, and BuildKit layers, publishing merged multi-arch manifests to `ghcr.io/jubbathejack/hsk-revision` (`:main`, `:develop`, `:latest`, `:x.y.z`, `:x.y`, `:sha-*`).
- **Open-Licensed Dataset Bootstrapper** (`data-prep/fetch_open_datasets.py`): Stdlib-only Python script fetching `itsyujay/hsk3-vocabulary` (CC BY 4.0), CC-CEDICT, Make Me a Hanzi, and Tatoeba to build all offline datasets cleanly in CI and on fresh clones.

### Changed
- Updated `data-prep/build_lessons.py` to fall back cleanly to matching unassigned homographs when alternate dataset orderings are used.
- Updated `THIRD_PARTY_LICENSES.md`, `README.md`, and `docs/deployment-and-configuration.md` with GHCR pull instructions, open-dataset bootstrap commands, CC BY 4.0 attribution, and a disclosure highlighting that the application is agentically built exclusively in Google Antigravity.

## [0.2.0] - 2026-12-20

### Added
- **Native iPhone App Layout (`<= 640px`)** across all views (`index.html`, `styles.css`, `app.js`, `lessons.js`, `reader.js`, `theme.js`): compact iOS top bar with dynamic section titles and circular theme toggle, `env(safe-area-inset-*)` support, 5-tab icon bottom bar (`Learn`, `Cards`, `Write`, `Dict`, `More`) with a `More` bottom sheet (`Practice`, `Phrases`, `Reader`, `Progress`, plus `Word Lists`, `All Notes`, and `Tone Calibration`), universal iOS bottom-sheet modals with background scroll locking, focused Lesson push view (`‹ Lessons` \| title \| `ⓘ` info sheet, single-row 5-step strip, sticky bottom `← Prev / Continue →` bar), canvas-first Writing Drill and standalone Handwriting studio (horizontal character filmstrips with auto-centering, `Grid` picker sheet, viewport-fitted canvases, structured action grids), and streamlined mobile filters across all tabs.
- **Shared "Continue Learning" Hero Card** on the Lessons directory across desktop, iPad, and iPhone, plus a native `<progress>` bar on Lesson Checkpoint Quizzes.
- **Full HSK 3.0 Levels 1–9 Curriculum**: 11,000 vocabulary entries across 386 thematic 5-step guided lessons, strict stroke-order geometry for 100% of all 3,088 characters, and self-hosted GB-standard **LXGW WenKai GB** WOFF2 font (`SIL OFL 1.1`).
- **Offline Audio & Speech Stack**: 48 kHz / 128 kbps MP3 pronunciation clips with native `0.75×` slow clips and HTTP `206` Range streaming, in-process `sherpa-onnx` SenseVoice int8 Mandarin ASR, YIN F0 pitch-contour tone evaluation, tone sandhi normalization, slash-separated multi-option expansion, and native speaker **Tone Reference Calibration**.
- **Study & Practice Tools**: **Offline Paste & Read** Chinese reader, **Component, Radical & Confusable Explorer** (with inline SVG IDS glyphs), **4×4 Tone-Pair & Sandhi Trainer**, multi-character handwriting & dictation (`听写`), and **Timed Mock HSK Exams** with flagging and pre-submission review.
- **SRS Ergonomics, Profiles & Analytics**: **FSRS-5** scheduler option alongside SM-2, daily review/new caps, leeches/bury/suspend controls, keyboard shortcuts, **Passwordless Multi-User Profiles**, **Personal Study Notes**, **Custom Word Lists**, **Progress Analytics** (90/365-day heatmap & 7-day forecast), Light/Dark/Auto theme toggle, offline **PWA** service worker, comprehensive `docs/` guides with screenshots, and **Prometheus** metrics exporter (`/metrics` & `/actuator/prometheus`).
- **Public Release Documentation**: Added `THIRD_PARTY_LICENSES.md` and `CHANGELOG.md` (Keep a Changelog + SemVer + Git Flow).

### Changed
- Upgraded the iPad portrait (`641px–820px`) 8-tab `.mobile-nav` bar with crisp inline SVG icons.
- Wrapped Lesson Step 2 **Opt-In Flashcard Enrollment** in a collapsible `<details>` disclosure (collapsed by default on iPhone, expanded on iPad/desktop) and stacked Chinese sentence tokens above audio/speak/HSK controls on iPhone.
- Set form control font sizes to `16px` on iPhone (`<= 640px`) to prevent iOS Safari focus auto-zoom.
- Bumped offline PWA Service Worker `CACHE_VERSION` to `hsk-pwa-v6` (`sw.js`).
- Defaulted `PdfVocabularyExtractor` input directory to `.` instead of `/project`, updated `README.md` container-local links to relative paths, and documented fresh-clone data-prep steps.

### Fixed
- **CSS Cascade & Mobile Overflow (`styles.css`)**: Moved the misplaced `@media (max-width: 820px)` block below all desktop rules so responsive `.lesson-stepper`, `.lesson-hw-layout`, and `.lesson-char-grid` styles apply properly, contained horizontal character filmstrips and Lessons directory filter toolbars on iPhone, and hid the phone-only `More` button on iPad portrait so all 8 tablet tabs stay on one row.
- Resolved static-asset content ETag revalidation, always-visible PWA update banner defects, mock exam pre-submission review navigation, IDS operator glyph rendering, and 1280px desktop nav wrapping.

### Removed
- Purged third-party `HSK*-Vocabulary-3.0.pdf` source files from the repository and git history (not redistributed; see `THIRD_PARTY_LICENSES.md`).
- Removed tracked `data-prep/__pycache__/*.pyc` bytecode files and ignored `__pycache__/` and `*.pyc`.

## [0.1.0-alpha] - 2026-12-13

Initial alpha baseline tagged at `v0.1.0-alpha` with offline HSK 3.0 vocabulary, dictionary, strict stroke-order handwriting practice, spaced-repetition flashcards, example phrases, 386 thematic lessons, offline audio streaming, speech evaluation, and NGINX HTTPS reverse-proxy deployment support.
