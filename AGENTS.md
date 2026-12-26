# AGENTS.md — HSK 3.0 Practice Application

High-signal context for AI coding agents working in the repository root.

## 1. Project Overview & Hard Constraints
- **Stack:** Java 25, Spring Boot `4.1.4`, Spring Security, Spring JDBC (`JdbcTemplate`) + SQLite (`sqlite-jdbc:3.55.0.0`), Flyway migrations, vanilla ES-module frontend (no Node/npm build step).
- **Zero Runtime Online Dependencies:** Everything—dictionary, stroke vectors, example sentences, lessons, CSS, and JS—must work 100% offline. Never add external CDN links (`https://...`) or online API calls.
- **Target Deployment:** Local-network Docker container (`hsk-revision:8080`, read-only rootfs + `/data` volume) behind an NGINX HTTPS reverse proxy, usable on iPad (touch + Apple Pencil), iPhone, and desktop browsers.
- **HSK 3.0 Levels 1–9:** Full curriculum spanning **11,000 vocabulary entries** (`L1=300, L2=200, L3=500, L4=1,000, L5=1,600, L6=1,800, L7–9=5,600`) across **386 thematic lessons** (`HSK 7–9` stored as `hsk_level = 7`), with strict stroke-order geometry for **100% of all 3,088 HSK 1–9 characters**.

---

## 2. Repository Map
- `src/main/java/com/hsk/app/`
  - `audio/`: Offline MP3 clip indexing & Range-capable streaming (`AudioProperties`, `AudioKeyGenerator`, `AudioModels`, `AudioRepository`, `AudioSeeder` `@Order(3)`, `AudioService`, `AudioController` `/api/audio/**`).
  - `config/`: `SecurityConfig` (CSP, CSRF cookie, passwordless NGINX compatibility), `HealthController` (`GET /api/health`).
  - `dataprep/`: `PdfVocabularyExtractor`, `PinyinNormalizer`.
  - `dictionary/`: HSK 1–9 + CC-CEDICT search, FTS5 queries, phrase lookup, `OfflineDataSeeder` (`@Order(1)`, incrementally idempotent across upgrades).
  - `handwriting/`: `StrictStrokeMatcher` (strict sequential stroke order `0..N-1`, count, direction, path similarity), `HandwritingController`/`Service`/`Repository`.
  - `lesson/`: 386 thematic lessons across Levels 1–9 (`L1=15, L2=10, L3=25, L4=40, L5=64, L6=72, L7–9=160`), `LessonSeeder` (`@Order(2)`), `LessonController` (`/api/lessons/**`), `LessonService`, `LessonRepository`, `LessonModels`.
  - `practice/`: Mixed/mode-specific quizzes (`hanzi_to_meaning`, `meaning_to_hanzi`, `cloze`, `tone`, `handwriting`, `listening`, `speaking`) and lesson checkpoint quizzes.
  - `progress/`: Study analytics, streaks (SRS, handwriting, quizzes, lessons, speaking), weak items (`speechFails`), per-level mastery & lesson completion, JSON export/import backup (`lessonProgress`, `speechAttempts`).
  - `speech/`: Offline Mandarin ASR (`SherpaOnnxSpeechRecognizer` via `sherpa-onnx-jvm`), `WavAudioValidator`, `ToneSandhiNormalizer`, YIN F0 `ToneAnalyzer`, `PronunciationEvaluator`, `SpeechRepository`, `SpeechController` (`/api/speech/**`).
  - `srs/`: SM-2 spaced-repetition scheduler (`Sm2SrsScheduler`), decks (`recognition`, `recall`, `handwriting`, `listening`, `speaking`), and review logs.
- `src/main/resources/`
  - `application.yml`: Port `8080`, SQLite datasource (`HSK_DB_PATH`, default `/tmp/hsk-dev.db`), audio directory (`HSK_AUDIO_DIR`, default `data/audio`), speech config (`HSK_SPEECH_*`), Hikari `maximum-pool-size: 1`, SQLite PRAGMAs (`WAL`, `foreign_keys=ON`, `busy_timeout=5000`).
  - `db/migration/`: `V1__initial_schema.sql` (core vocab, strokes, phrases, SRS, handwriting, quizzes), `V2__lessons_schema.sql` (`lessons`, `lesson_entries`, `lesson_characters`, `lesson_phrases`, `lesson_progress`, `quiz_sessions.lesson_id`), `V3__audio_clips_schema.sql` (`audio_clips`, `audio_clip_key` columns on readings and phrases), `V4__speech_attempts_schema.sql` (`speech_attempts`).
  - `data/`: Bundled offline datasets (`hsk-vocab-1-9.json`, `lessons-1-9.json`, `hanzi-strokes.json.gz`, `example-phrases.json.gz`, `cedict-simplified.tsv.gz`). **Note:** `.gitignore` has `data/`, so `src/main/resources/data/`, `data/audio/`, and `data/models/asr/` files are untracked by git; regenerate lessons with `data-prep/build_lessons.py`, audio clips with `./data-prep/build_audio.sh [--levels 4,5,6,7]`, and ASR model with `./data-prep/fetch_asr_model.sh`.
  - `static/`: `index.html`, `styles.css`, `manifest.webmanifest`, `icon.svg`, `fonts/` (`LXGWWenKaiGB-Regular.woff2` + `OFL-LXGW-WenKai-GB.txt`), and `js/` (`api.js`, `audio.js`, `canvas.js`, `lessons.js`, `pcm-worklet.js`, `speech.js`, `app.js`).
- `src/test/java/com/hsk/app/`: `HskApplicationTests` (MockMvc integration), `AudioKeyGeneratorTest`, `AudioServiceTest`, `AudioStreamingIntegrationTest`, `WavAudioValidatorTest`, `ToneSandhiNormalizerTest`, `ToneAnalyzerTest`, `PronunciationEvaluatorTest`, `SpeechControllerIntegrationTest`, `LessonServiceTest`, `StrictStrokeMatcherTest`, `Sm2SrsSchedulerTest`, `PinyinNormalizerTest`.
- `data-prep/`: `build_offline_datasets.py`, `build_lessons.py`, `build_font.py`, `build_audio.py`, `build_audio.sh`, `Dockerfile.audio`, `fetch_asr_model.sh`.
- `config/checkstyle/checkstyle.xml`: Enforces Javadoc on all scopes down to `private`.
- Deployment: `Dockerfile`, `compose.yaml`, `compose.test-nginx.yaml`, `nginx.conf.example`, `nginx.test.conf`.

---

## 3. Build, Verification & Quality Gates
- **Full verification command:**
  ```bash
  mvn -B clean verify
  ```
  - **Environment note:** `mvn` may not be on the default shell `PATH` (for example, it may live in JetBrains Toolbox under `~/.local/share/JetBrains/.../mvn` outside standard sandbox mounts). Check `PATH` or Toolbox locations if `mvn: command not found`.
- **Strict Javadoc & Checkstyle (`verify` fails on any violation):**
  - `maven-checkstyle-plugin` checks `src/main/java` (test sources excluded) with `MissingJavadocType`, `MissingJavadocMethod`, `JavadocVariable`, `JavadocMethod`, `JavadocStyle` all configured at **`scope=private`**.
  - `maven-javadoc-plugin` runs with `<show>private</show>`, `<doclint>all</doclint>`, `<failOnError>true</failOnError>`, `<failOnWarnings>true</failOnWarnings>`.
  - **Rule for every file in `src/main/java`:** Add Javadoc on **every** class, record, interface, field (including `private`), constructor, and method (including `private`), with all `@param` and `@return` tags, valid HTML/links, and a period ending the first sentence.
- **Regenerating lesson curriculum JSON:**
  ```bash
  python3 data-prep/build_lessons.py
  ```
  Produces `src/main/resources/data/lessons-1-9.json` (386 lessons covering all 11,000 HSK 1–9 entries).
- **Regenerating bundled WOFF2 font subset (`LXGW WenKai GB`):**
  ```bash
  uv run --with fonttools --with brotli python3 data-prep/build_font.py
  ```
  Produces `src/main/resources/static/fonts/LXGWWenKaiGB-Regular.woff2` and `OFL-LXGW-WenKai-GB.txt`. Keep `lang="zh-Hans"` on Chinese UI elements so browsers use Simplified Chinese glyph forms.
- **Docker / NGINX test stack:**
  - Production compose: `docker compose up -d --build` (`compose.yaml`).
  - Local HTTPS proxy test (`https://localhost:8443`): `docker compose -f compose.test-nginx.yaml up -d --build` (set `ENABLE_BASIC_AUTH=true` to test NGINX Basic Auth).

---

## 4. Key Conventions & Gotchas

### Spring Boot 4 / Jackson 3
- Spring Boot `4.1.4` uses **Jackson 3** packages: import `tools.jackson.databind.*` and `tools.jackson.core.type.TypeReference`, **not** `com.fasterxml.jackson.*`.
- MockMvc test autoconfiguration import is `org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc`.

### SQLite, Seeders & Data Access
- Single-writer SQLite pool (`maximum-pool-size: 1`) with `PRAGMA foreign_keys=ON`. Keep transactions concise and use parameterized `JdbcTemplate` queries everywhere.
- FTS5 user queries must go through safe tokenization (see `DictionaryService.buildSafeFtsQuery`) to prevent FTS5 syntax errors or operator injection.
- Startup seeders are strictly ordered and idempotent:
  1. `OfflineDataSeeder` (`@Order(1)`) populates `hsk_entries`, `hanzi_characters`, `example_phrases`, and `cedict_entries` if `hsk_entries` is empty.
  2. `LessonSeeder` (`@Order(2)`) populates `lessons` and link tables if `lessons` is empty.
  3. `AudioSeeder` (`@Order(3)`) indexes `audio-manifest.json` from `HSK_AUDIO_DIR` (when present) into `audio_clips` and links `audio_clip_key` on `hsk_entry_readings` and `example_phrases`.

### Security, CSRF & Content-Security-Policy
- **NGINX Basic Auth compatibility:** `SecurityConfig` disables `httpBasic`, `formLogin`, and `logout`, and excludes `UserDetailsServiceAutoConfiguration` so forwarded `Authorization` headers do not trigger upstream 401 challenges.
- **CSRF:** Cookie-based `CookieCsrfTokenRepository.withHttpOnlyFalse()` + `CsrfCookieFilter` materializing `XSRF-TOKEN`.
  - Frontend: always use `apiRequest()` in `src/main/resources/static/js/api.js` (auto-fetches `/api/health` if `XSRF-TOKEN` cookie is absent and attaches `X-XSRF-TOKEN`).
  - Tests: all mutating MockMvc requests (`POST`, etc.) require `.with(csrf())`.
- **Strict CSP (`SecurityConfig.STRICT_CSP`):** `default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data:; ... media-src 'self' blob:; worker-src 'self';` + `Permissions-Policy: microphone=(self)`.
  - **Do NOT** use `innerHTML`, inline `<script>`, external URLs, or inline `style="..."` attributes in new HTML/JS. Build DOM via `el()` in `app.js`, put styles in `styles.css`, and use native `<progress>` or CSS classes instead of inline styles.
  - **File uploads:** Use `apiUpload()` in `src/main/resources/static/js/api.js` for multipart `FormData` requests so `X-XSRF-TOKEN` is attached without forcing `Content-Type: application/json`.

### Frontend & Touch Support
- `HanziCanvas` (`src/main/resources/static/js/canvas.js`) operates in canonical `1024x1024` coordinates using Pointer Events (`touch-action: none` for iPad/Apple Pencil & iPhone).
- Call `canvas.stopAnimation()` whenever switching views, lessons, or steps away from a handwriting canvas.
- Keep interactive controls at least `44px` tall for touch ergonomics (`@media (max-width: 820px)` uses a sticky bottom `.mobile-nav`).

### Progress Backups & Integration Test Isolation
- **Backups (`ProgressModels`):** `schemaVersion` remains `1`. New backup fields (`lessonProgress`, `speechAttempts`) must stay optional/nullable on import and match records by portable natural keys (`simplified`+`hskLevel`, `charUtf8`, lesson `slug`, `chineseText`) rather than auto-increment IDs.
- **Test isolation (`HskApplicationTests`):** All integration tests share `/tmp/hsk-integration-test.db` (cleaned once in `@BeforeAll`). `GET /api/flashcards/session` is read-only (no auto-enroll, CSRF-safe); enrollment happens via `POST /api/flashcards/enroll` (the frontend does this automatically on first use), so tests must enroll explicitly with `.with(csrf())`. Migration `V13` adds backup-dedup unique indexes and analytics partial indexes. Data-prep caches live in private `~/.cache/hsk-revision/` dirs (`data-prep/secure_cache.py`, overrides `HSK_DATA_CACHE`/`HSK_FONT_CACHE`).
