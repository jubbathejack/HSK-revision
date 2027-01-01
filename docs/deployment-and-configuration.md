# Deployment & Configuration

This guide covers self-hosting **HSK 3.0 Practice** on a local network with Docker Compose and NGINX HTTPS, configuring environment variables, regenerating offline assets, and running verification checks.

---

## Docker Compose Deployment

### Production Stack (`compose.yaml`)
The production container runs with a **read-only root filesystem**, `no-new-privileges:true`, a `128m` `/tmp` tmpfs, a persistent named volume for SQLite (`/data`), and a read-only mount for offline audio clips (`/app/audio`):

```bash
docker compose up -d --build
```

- Container name: `hsk-revision`
- Internal port: `8080` (exposed on Docker bridge network `hsk_proxy_net`)
- Database volume: `hsk_data` mounted at `/data` (`HSK_DB_PATH=/data/hsk.db`)
- Audio mount: `${HSK_AUDIO_VOLUME:-./data/audio}` mounted read-only at `/app/audio`
- Health check: `GET /api/health`

### Local Self-Signed HTTPS Test Stack (`compose.test-nginx.yaml`)
To test HTTPS features (such as microphone access for Speaking and Tone Calibration) locally on `https://localhost:8443`:

```bash
docker compose -f compose.test-nginx.yaml up -d --build
```

To also test HTTP Basic Auth in NGINX (defaults to `hsk` / `hsktest`):

```bash
ENABLE_BASIC_AUTH=true docker compose -f compose.test-nginx.yaml up -d --force-recreate nginx-proxy
```

---

## Unraid Deployment

A ready-to-use Unraid Docker template lives at [`templates/hsk-revision.xml`](../templates/hsk-revision.xml) alongside the Community Applications maintainer profile ([`ca_profile.xml`](../ca_profile.xml)) and icon ([`templates/img/hsk-revision.png`](../templates/img/hsk-revision.png)). It pulls the pre-built multi-arch image `ghcr.io/jubbathejack/hsk-revision:latest` (with a `develop` branch tag option).

### Quick Install via User Templates
1. Download the template to Unraid's user templates directory via the Unraid WebTerminal or SSH:
   ```bash
   # Stable release (once merged to main):
   curl -fsSL https://raw.githubusercontent.com/jubbathejack/HSK-revision/main/templates/hsk-revision.xml \
     -o /boot/config/plugins/dockerMan/templates-user/my-hsk-revision.xml

   # Or before the next release to main (from develop):
   curl -fsSL https://raw.githubusercontent.com/jubbathejack/HSK-revision/develop/templates/hsk-revision.xml \
     -o /boot/config/plugins/dockerMan/templates-user/my-hsk-revision.xml
   ```
2. Open **Docker → Add Container**, select **`hsk-revision`** from the **Template** dropdown, adjust the host port or appdata path if needed, and click **Apply**.

### Permissions & Appdata
The template sets `--user 99:100` in **Extra Parameters** to match Unraid's standard `nobody:users` appdata ownership. If you pre-create the persistent directory manually (or migrate an existing database), ensure it is writable by `99:100`:

```bash
mkdir -p /mnt/user/appdata/hsk-revision/data /mnt/user/appdata/hsk-revision/audio
chown -R 99:100 /mnt/user/appdata/hsk-revision/data
```

### Optional Offline Audio Pack & Reverse Proxy
- **Audio pack:** Place `audio-manifest.json` and generated MP3 clips under `/mnt/user/appdata/hsk-revision/audio` (mounted read-only at `/app/audio`). Leave empty if you do not need offline audio clips.
- **HTTPS reverse proxy:** Place the container behind SWAG, Nginx Proxy Manager, or Caddy with HTTPS enabled so iPad/iPhone browsers allow microphone access (Speaking & Tone Calibration) and PWA installation. Set `client_max_body_size 2m;` and strip the `Authorization` header if using proxy Basic Auth.

### Community Applications Submission
To list the app in the public Unraid Community Applications catalog, submit the repository via [`https://ca.unraid.net/submit/new`](https://ca.unraid.net/submit/new) (**Validate → Scan → Preview → Submit**) after releasing to `main` and confirming the GHCR package is **Public**. Note that Unraid recommends a dedicated templates repository (based on `unraid/unraid-community-apps-starter`) if you host multiple apps or want to avoid scanning non-template XML files such as `pom.xml`.

---

## NGINX HTTPS Reverse Proxy

Use `nginx.conf.example` as a starting point when placing the container behind your own LAN NGINX proxy:

- **HTTPS required for microphone features:** Speaking evaluation, Tone Calibration, and PWA installation require a secure HTTPS origin (or `localhost`).
- **Upload size limit:** Set `client_max_body_size 2m;` so 16 kHz mono WAV speech evaluation uploads (up to `1.5 MiB`) are accepted.
- **Passwordless upstream compatibility:** Strip `Authorization` headers (`proxy_set_header Authorization "";`) when using NGINX Basic Auth so Spring Security never triggers an unexpected upstream `401`.
- **Optional automatic profile binding:** Forward `X-Forwarded-User` (or `Remote-User`) from your proxy if you want each authenticated proxy user mapped automatically to their own learner profile.
- **Forwarded headers:** Keep `Host`, `X-Real-IP`, `X-Forwarded-For`, `X-Forwarded-Proto`, and `X-Forwarded-Host` intact (Spring Boot is configured with `forward-headers-strategy: framework`).

---

## Environment Variables

| Variable | Default | Description |
| --- | --- | --- |
| `HSK_DB_PATH` | `/tmp/hsk-dev.db` (`/data/hsk.db` in Docker) | Path to the SQLite database file |
| `HSK_AUDIO_ENABLED` | `true` | Enables indexing and streaming offline MP3 audio clips |
| `HSK_AUDIO_DIR` | `data/audio` (`/app/audio` in Docker) | Directory containing `audio-manifest.json` and MP3 clips |
| `HSK_AUDIO_VOLUME` | `./data/audio` | Host directory mounted read-only into `/app/audio` by `compose.yaml` |
| `HSK_SPEECH_ENABLED` | `true` | Enables offline `sherpa-onnx` speech recognition & tone evaluation |
| `HSK_SPEECH_MODEL_DIR` | `data/models/asr` (`/app/models/asr` in Docker) | Directory holding the SenseVoice int8 ASR model |
| `HSK_SPEECH_NATIVE_DIR` | `data/native` (`/app/native` in Docker) | Directory holding `sherpa-onnx` native `.so` libraries |
| `HSK_SPEECH_THREADS` | `2` | Worker threads used by `sherpa-onnx` inference |
| `HSK_SPEECH_MAX_CONCURRENT` | `2` | Maximum concurrent speech evaluations allowed |
| `HSK_SPEECH_MAX_BYTES` | `1572864` | Maximum WAV upload size in bytes (`1.5 MiB`) |
| `HSK_SPEECH_MAX_DURATION_SECONDS` | `15` | Maximum accepted speech recording length in seconds |
| `HSK_SPEECH_PASS_THRESHOLD` | `0.75` | Combined score threshold (`0.0–1.0`) to pass speaking evaluation |
| `HSK_HANDWRITING_STROKE_ANIMATION_MODE` | `smooth` | Stroke-order animation style on the handwriting canvas: `smooth` (progressive directional fill, default) or `instant` (whole-stroke highlight; also accepts `step`/`discrete`) |
| `HSK_HANDWRITING_SNAP_STROKES` | `true` | Snap accepted handwriting strokes into crisp calligraphy glyphs by default (`false` = raw smoothed pen strokes) |
| `HSK_HANDWRITING_SHOW_ORDER_NUMBERS` | `true` | Show enlarged numbered start badges on guided strokes by default |
| `HSK_HANDWRITING_THIN_STYLUS_INK` | `false` | Use thinner pressure-sensitive raw pen strokes tailored for Apple Pencil by default |
| `HSK_METRICS_ENABLED` | `true` | Enables the Prometheus metrics exporter (`/metrics` and `/actuator/prometheus`) |
| `HSK_METRICS_TOKEN` | _(empty)_ | Optional bearer token required on `Authorization: Bearer <token>` for metrics scrapes |

> [!NOTE]
> Spring Boot also enforces `spring.servlet.multipart.max-file-size: 2MB` and `max-request-size: 2MB`, keeping uploaded audio bounded in memory.

---

## Data Preparation & Offline Assets

Because `data/` is untracked in git—and source HSK vocabulary PDFs (`HSK*-Vocabulary-3.0.pdf`) are not redistributed in this repository—use the helper scripts under `data-prep/` to bootstrap openly licensed datasets and rebuild offline packs when needed. Note that pre-built multi-arch (`linux/amd64` and `linux/arm64`) images are also published to `ghcr.io/jubbathejack/hsk-revision` (`:latest`, `:main`, `:develop`, `:x.y.z`).

### Open-Licensed Offline Datasets (`src/main/resources/data/`)
Fetch and generate `hsk-vocab-1-9.json`, `cedict-simplified.tsv.gz`, `example-phrases.json.gz`, `hanzi-strokes.json.gz`, and `lessons-1-9.json`:

```bash
python3 data-prep/fetch_open_datasets.py
python3 data-prep/build_offline_datasets.py
python3 data-prep/build_lessons.py
```

Note that `./data-prep/fetch_asr_model.sh` is required before `docker compose up -d --build` because `Dockerfile` copies `data/models/asr` into the runtime image.

### Offline Pronunciation Audio Pack
Regenerate or expand offline MP3 clips (`1.0×` and native `0.75×` `*_slow.mp3`) using the isolated `data-prep/Dockerfile.audio` container (`sherpa-onnx` `matcha-icefall-zh-baker` + `ffmpeg` SoXR 48 kHz resampling):

```bash
./data-prep/build_audio.sh
# Optional: add higher levels (4, 5, 6, 7–9)
./data-prep/build_audio.sh --levels 4,5,6,7
```

To replace specific synthesized clips with human recordings, place override files at:
- `data-prep/audio-overrides/<clip_key>.mp3`
- `data-prep/audio-overrides/<clip_key>_slow.mp3`

### Offline Mandarin ASR Model
Download the quantized `sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2025-09-09` model into `data/models/asr/` (copied into `/app/models/asr` by `Dockerfile`):

```bash
./data-prep/fetch_asr_model.sh
```

### Lesson Curriculum JSON
Regenerate `src/main/resources/data/lessons-1-9.json` (386 lessons covering all 11,000 HSK 1–9 entries):

```bash
python3 data-prep/build_lessons.py
```

### Bundled GB-Standard Chinese Font
Regenerate the subsetted **LXGW WenKai GB** WOFF2 font (`src/main/resources/static/fonts/LXGWWenKaiGB-Regular.woff2`):

```bash
uv run --with fonttools --with brotli python3 data-prep/build_font.py
```

---

## Prometheus Metrics Exporter

The application exposes a built-in Prometheus text exposition (`0.0.4`) exporter with zero external dependencies at both:

- `GET /metrics` (standard Prometheus default path)
- `GET /actuator/prometheus` (Spring Boot convention)

Scrapes return `text/plain;version=0.0.4;charset=utf-8` with `Cache-Control: no-store`, aggregate across all configured learner profiles (labeled with `profile_id` and `profile`), and cover curriculum totals, vocabulary mastery (`enrolled`, `learning`, `mastered`, `unseen`), completed/in-progress lessons, SRS card states/reviews/retention/lapses, study streaks & active days, handwriting accuracy & distinct characters, quizzes & mock HSK exams, speech & tone averages, study notes/word lists, audio clip counts, SQLite database size, uptime, and scrape duration.

Example `prometheus.yml` scrape job:

```yaml
scrape_configs:
  - job_name: hsk-revision
    scrape_interval: 60s
    metrics_path: /metrics
    static_configs:
      - targets: ["hsk-revision:8080"]
    # Optional if HSK_METRICS_TOKEN is set:
    # authorization:
    #   credentials: "your-secret-token"
```

Example PromQL queries:

- Total mastered words per learner: `sum by (profile) (hsk_vocabulary_mastered)`
- Total completed lessons per learner: `sum by (profile) (hsk_lessons_completed)`
- Reviews completed over the last 7 days: `sum by (profile) (increase(hsk_srs_reviews_total[7d]))`
- Current study streak: `hsk_study_streak_days`

---

## Startup Seeding & Database

- Uses SQLite in **WAL mode** with `foreign_keys=ON`, `busy_timeout=5000`, `synchronous=NORMAL`, and a single-writer Hikari pool (`maximum-pool-size: 1`).
- Flyway manages schema migrations (`V1` through `V10`) automatically on startup.
- Startup seeders are idempotent and strictly ordered:
  1. `OfflineDataSeeder` (`@Order(1)`) — HSK 1–9 vocabulary, character stroke geometry, example phrases, and CC-CEDICT.
  2. `LessonSeeder` (`@Order(2)`) — 386 thematic lessons and link tables.
  3. `AudioSeeder` (`@Order(3)`) — indexes `audio-manifest.json` from `HSK_AUDIO_DIR` when present.

---

## Security & Local Build Verification

### Security Highlights
- **Zero runtime online dependencies:** No external CDN scripts, stylesheets, fonts, or cloud APIs.
- **Strict Content Security Policy:** `default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data:; media-src 'self' blob:; worker-src 'self';` with `Permissions-Policy: microphone=(self)`.
- **CSRF protection:** Cookie-based `XSRF-TOKEN` / `X-XSRF-TOKEN` on mutating requests.
- **SQL safety:** Parameterized `JdbcTemplate` queries everywhere and safe FTS5 query tokenization.

### Full Verification Command
Requires Java 25 and Maven:

```bash
mvn -B clean verify
```

This runs compilation, Checkstyle (`scope=private` Javadoc rules), strict `maven-javadoc-plugin` (`doclint=all`), unit tests, and Spring MockMvc integration tests.

## Data-prep cache locations

`data-prep/` scripts cache downloads in private (mode `0700`, owner-checked, symlink-refusing) per-user directories instead of shared `/tmp`:

| Variable | Default | Purpose |
|---|---|---|
| `HSK_DATA_CACHE` | `~/.cache/hsk-revision/datasets-cache` | Open dataset downloads |
| `HSK_FONT_CACHE` | `~/.cache/hsk-revision/font-cache` | Font source downloads for `build_font.py` |
