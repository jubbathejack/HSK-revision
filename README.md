# HSK 3.0 Offline Practice Application

An offline-first, Dockerized **Java 25 / Spring Boot** web application for practicing **HSK 3.0 (Levels 1–3 initially, extensible to 4–9)** on a local network—designed for iPad (touch + Apple Pencil), iPhone, and desktop browsers behind an external NGINX HTTPS reverse proxy.

## Implemented Features

- **Guided Lessons (`/lessons`):** 50 offline thematic lessons across HSK Levels 1–3 (15 Level 1, 10 Level 2, 25 Level 3) covering all 1,000 vocabulary entries, with a 5-step guided flow (Overview, Vocabulary, Grammar & Phrases, Strict Stroke-Order Drill, and Lesson Checkpoint Quiz), opt-in SRS flashcard enrollment, and lesson progress backup/restore.
- **Strict Stroke-Order Handwriting Practice (`/handwriting`):** HTML5 Pointer-Events `<canvas>` (`touch-action: none`, Apple Pencil pressure, Mǐzìgé / Tiánzìgé grids, stroke-order animation) backed by `StrictStrokeMatcher` enforcing strict sequential stroke order (`0..N-1`), stroke count, direction, and path similarity using bundled Make Me a Hanzi data.
- **Offline Dictionary (`/dictionary`):** Indexes all **1,000 entries** from `HSK1-Vocabulary-3.0.pdf` (300), `HSK2-Vocabulary-3.0.pdf` (200), and `HSK3-Vocabulary-3.0.pdf` (500), including `also:` alternate pronunciations, homographs, and **125,576 CC-CEDICT** secondary entries via SQLite FTS5.
- **Spaced-Repetition Flashcards (`/flashcards`):** SM-2 scheduler supporting Recognition, Recall (with inline scratchpad), and Strict Handwriting cards.
- **Example Phrases (`/phrases`):** 1,768 offline Tatoeba Mandarin–English sentences segmented into tap-to-define word tokens.
- **Practice Quizzes (`/practice`):** Mixed, Hanzi → Meaning, Meaning → Hanzi, Sentence Cloze, Tone Identification, and Strict Handwriting prompts graded server-side.
- **Progress Tracking (`/progress`):** HSK Level 1–3 mastery bars, daily streak, retention rate, handwriting strict-order accuracy, weak-item drill launcher, and JSON backup export/import.
- **Offline GB-Standard Chinese Typography:** Self-hosted subsetted **LXGW WenKai GB** (`src/main/resources/static/fonts/LXGWWenKaiGB-Regular.woff2`, SIL OFL 1.1) with `lang="zh-Hans"` tagging so Simplified Chinese characters render cleanly in Mainland textbook style across iPad, iPhone, and desktop browsers (regenerated via `data-prep/build_font.py`).
- **Security & Javadoc:** Strict CSP (`default-src 'self'`), CSRF cookie protection, parameterized SQLite queries, NGINX reverse-proxy compatibility (`Authorization` header ignored in passwordless mode), and 100% `public` + `private` Javadoc enforced via Checkstyle and `maven-javadoc-plugin`.

## Building & Running

### Local Build & Verification

```bash
mvn clean verify
```

### Docker Deployment (Behind Your NGINX HTTPS Proxy)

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
