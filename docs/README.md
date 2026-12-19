# HSK 3.0 Practice — User & Feature Documentation

Welcome to the documentation for **HSK 3.0 Practice**, an offline-first, self-hosted web application for mastering Mandarin Chinese across **HSK 3.0 Levels 1–9** on iPad (touch + Apple Pencil), iPhone, and desktop browsers.

Every dictionary lookup, stroke-order check, pronunciation clip, speech evaluation, lesson, quiz, and analytics chart runs **100% offline** on your local network with no external CDN requests or third-party cloud APIs.

![HSK 3.0 Practice — Lessons overview](./screenshots/lessons-overview.png)

## At a Glance

| Capability | Offline Coverage |
| --- | --- |
| Vocabulary (HSK 3.0) | **11,000 entries** across Levels 1–9 (`L1=300`, `L2=200`, `L3=500`, `L4=1,000`, `L5=1,600`, `L6=1,800`, `L7–9=5,600`) |
| Secondary Dictionary | **125,576 CC-CEDICT** entries searchable via SQLite FTS5 |
| Guided Curriculum | **386 thematic lessons** across Levels 1–9 (`L1=15`, `L2=10`, `L3=25`, `L4=40`, `L5=64`, `L6=72`, `L7–9=160`) |
| Strict Stroke Order | **3,088 characters** (100% of HSK 1–9) via bundled Make Me a Hanzi geometry |
| Example Sentences | **7,762 Tatoeba** Mandarin–English phrases with tap-to-define segmentation |
| Audio & Speech | Offline 48 kHz MP3 clips (`1.0×` & native `0.75×` slow) + in-process `sherpa-onnx` SenseVoice ASR & YIN F0 tone evaluation |
| Typography | Self-hosted subsetted **LXGW WenKai GB** (Simplified Chinese Mainland textbook forms, SIL OFL 1.1) |

## Documentation Guides

| Guide | What It Covers |
| --- | --- |
| [Learning & Spaced Repetition](./learning-and-srs.md) | 386 guided 5-step lessons, 6 flashcard modes, SM-2 vs. FSRS-5 schedulers, daily caps, leeches/bury/suspend management, keyboard shortcuts, and iPad ergonomics |
| [Handwriting & Component Explorer](./handwriting-and-components.md) | `1024×1024` touch & Apple Pencil canvas, Guided vs. Freehand modes, strict stroke-order grading, radical/stroke filters, IDS component browsing, and confusables |
| [Audio, Speech & Tones](./audio-speech-and-tones.md) | Offline MP3 playback (`1.0×` / `0.75×`), Mandarin ASR & YIN F0 tone scoring, Native Speaker Tone Calibration, and the 4×4 Tone-Pair & Sandhi Trainer |
| [Dictionary, Reader & Organization](./dictionary-reader-and-organization.md) | FTS5 dictionary search, tap-to-define phrases, Paste & Read offline Chinese reader, personal study notes, and custom word lists |
| [Practice Quizzes & Mock Exams](./practice-and-mock-exams.md) | All 11 quiz modes, weak-item drills, timed mock HSK mini-exams, flagging, Pre-Submission Question Review, and one-click missed-word enrollment |
| [Progress, Profiles & Backups](./progress-profiles-and-backups.md) | Mastery & audio coverage dashboards, 90/365-day heatmap, 7-day forecast, passwordless multi-user profiles, JSON backup/restore, themes, and offline PWA |
| [Deployment & Configuration](./deployment-and-configuration.md) | Docker Compose, NGINX HTTPS reverse proxy, `HSK_*` environment variables, offline asset scripts, security model, and build verification |

## Navigation Map

On desktop and landscape tablets, navigation lives in the top bar. On phones and narrow viewports (`≤ 820px`), it moves to a sticky bottom tab bar with compact labels:

| Desktop Tab | Mobile Label | Primary Purpose |
| --- | --- | --- |
| **Lessons** | Learn | Structured 5-step thematic lessons across HSK 1–9 |
| **Flashcards** | Cards | Spaced-repetition reviews across 6 study modes (SM-2 or FSRS-5) |
| **Handwriting** | Write | Interactive stroke-order pad, animation, radicals, and confusables |
| **Dictionary** | Dict | Offline HSK 1–9 + CC-CEDICT lookup, **All Notes**, and **Word Lists** |
| **Phrases** | Phrase | Searchable Tatoeba sentences, tap-to-define tokens, and **Tone Calibration** |
| **Reader** | Read | Paste any Chinese passage for segmentation, adaptive pinyin, and lookup |
| **Practice** | Quiz | Standard Quizzes, 4×4 Tone-Pair & Sandhi Trainer, and Timed Mock HSK Exams |
| **Progress** | Stats | Mastery bars, heatmaps, due forecast, exam history, and JSON backups |

The top bar also includes:
- **Profile switcher pill** (`Default` by default) to switch or manage passwordless learner profiles.
- **Theme toggle** (`◐ Auto` → `☀ Light` → `☾ Dark`).

## Suggested Daily Study Routine

1. **Warm up in Flashcards (`5–15 min`):** Clear due reviews first so SM-2 / FSRS-5 intervals stay on schedule. Use keyboard shortcuts on desktop (`Space`, `1`–`4`, `R`, `S`) or `Auto-advance` on iPad to keep momentum.
2. **Work through one Lesson (`10–15 min`):** Complete the 5-step flow (Overview, Vocabulary, Grammar & Phrases, Stroke-Order Drill, Checkpoint Quiz). Enroll only the words you want to retain long term into SRS.
3. **Target a weak skill (`5–10 min`):**
   - Trouble with tones or sandhi? Open **Practice → 4×4 Tone-Pair & Sandhi Trainer** and tap **Drill Weakest**.
   - Mixing up similar characters? Open a character in **Handwriting**, check **Confusables**, and launch a confusable drill.
   - Want real reading input? Paste an article excerpt into **Reader** with **Adaptive Pinyin** turned on.
4. **Check Progress & Mock Exams (weekly):** Review your weak items and 7-day forecast in **Progress**, then run a **Timed Mock HSK Exam** for your target level to spot weak sections under time pressure and enroll missed words in one tap.

## Device & Input Tips

- **iPad + Apple Pencil:** Turn on the handwriting `Auto-advance` delay (`0.8s` or `1.4s`) to reduce accidental palm smudges between characters. Install the app via Safari **Share → Add to Home Screen** for a full-screen PWA experience.
- **iPhone (portrait):** All buttons and touch targets are sized at least `44px` tall, and navigation shifts to the bottom bar for one-handed use.
- **Desktop:** Use `Space` (reveal), `1`–`4` (rate), `R` (normal audio), and `S` (slow audio) inside **Flashcards** for mouse-free reviewing.
- **Microphone features (Speaking & Tone Calibration):** Modern browsers require HTTPS (or `localhost`) for microphone capture. See [Deployment & Configuration](./deployment-and-configuration.md) for local HTTPS setup with NGINX.
