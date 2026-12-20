# Changelog

All notable changes to **HSK 3.0 Offline Practice** are documented in this file.

The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html) with a **Git Flow** branching workflow:

- Changes land under `[Unreleased]` while developed on feature branches (`feat/*`, `fix/*`) and integrated into `develop`.
- When cutting a release, create a `release/x.y.z` branch, move `[Unreleased]` entries under `## [x.y.z] - YYYY-MM-DD`, bump the version in `pom.xml`, merge to `main` (tagged `vx.y.z`) and back into `develop`.

## [Unreleased]

### Added
- **Native iPhone App Layout (`<= 640px`)** across all views (`index.html`, `styles.css`, `app.js`, `lessons.js`, `reader.js`, `theme.js`), keeping iPad portrait (`641px–820px`) and desktop layouts intact.
- **Compact iOS Top Bar** with dynamic active section titles (`#mobile-section-title`), a circular icon-only theme toggle, and `env(safe-area-inset-*)` padding for standalone Home-Screen PWA launches.
- **5-Tab iPhone Bottom Bar & `More` Sheet**: Pinned primary tabs (`Learn`, `Cards`, `Write`, `Dict`, `More`) with crisp inline SVG icons and a `More` bottom sheet containing `Practice`, `Phrases`, `Reader`, and `Progress` tiles plus quick-tool shortcuts (`Word Lists`, `All Notes`, `Tone Calibration`).
- **Universal iOS Bottom Sheets**: Bottom-anchored modal styling with centered grabber handles, sticky headers, internally scrollable bodies, and background scroll locking (`body:has(.modal:not(.hidden))`) across word detail, profiles, notes, word lists, SRS controls, lesson info, and character picker sheets.
- **Focused Lesson Push View on iPhone**: Opening a lesson hides the outer top bar and bottom tab bar (`body.mobile-lesson-active`), replacing them with a sticky compact Lesson Nav Bar (`‹ Lessons` | title + meta | `ⓘ` info bottom sheet), a single-row 5-step bar (`Intro`, `Vocab`, `Grammar`, `Write`, `Quiz`) with step/check badges, and a sticky bottom `← Prev / Continue →` action bar.
- **Canvas-First Writing Drill & Handwriting Studio on iPhone**: Single-row horizontal scrollable character filmstrips with active-tile auto-centering, a `Grid` character picker bottom sheet inside Lesson Step 4, viewport-fitted canvases, and structured action button grids.
- **Shared "Continue Learning" Hero Card** on the Lessons directory across all viewports, displaying recommended/resumable lesson status, progress dots, overall completion count, and a prominent `Continue Lesson →` / `Start Lesson →` button.
- **Mobile Filter Streamlining**: Horizontal scrollable HSK level pills on the Lessons directory, compact 1-line deck bar with collapsible `Deck & Filters` drawer on Flashcards, collapsible `Filters` drawer with active count badge on Dictionary, collapsible `Edit Passage` toggle on Reader, single-row 3-segment switcher (`Quizzes`, `Tone Pairs`, `Mock Exam`) and active-quiz focus bar on Practice, and compact 2-column stats grid on Progress.
- **Lesson Checkpoint Quiz Progress Bar**: Native `<progress>` indicator above active checkpoint quiz questions, with the 5-step strip tucked away on iPhone while answering.

### Changed
- Upgraded the iPad portrait (`641px–820px`) 8-tab `.mobile-nav` bar with crisp inline SVG icons.
- Wrapped Lesson Step 2 **Opt-In Flashcard Enrollment** in a collapsible `<details>` disclosure (collapsed by default on iPhone, expanded on iPad/desktop).
- Stacked Chinese sentence tokens above audio/speak/HSK action rows on iPhone in Phrases and Lesson Grammar examples.
- Set form control font sizes (`select`, `input`, `textarea`) to `16px` on iPhone (`<= 640px`) to prevent iOS Safari focus auto-zoom.
- Bumped offline PWA Service Worker `CACHE_VERSION` from `hsk-pwa-v5` to `hsk-pwa-v6` (`sw.js`) so installed PWAs prompt to update.

### Fixed
- **CSS Cascade Bug (`styles.css`)**: Moved the misplaced `@media (max-width: 820px)` block (formerly placed before the Lessons base rules) below all desktop rules so responsive `.lesson-stepper`, `.lesson-hw-layout`, and `.lesson-char-grid` styles apply properly on mobile and iPad portrait instead of colliding or pushing the canvas offscreen.
- **iPhone Horizontal Overflow**: Contained horizontal character filmstrips in Lesson Step 4 and standalone Handwriting with `minmax(0, 1fr)` grid tracks and `min-width: 0` / `overflow: hidden` ancestors, and constrained the Lessons directory filter toolbar width so all mobile screens stay flush within the viewport.
- **iPad Portrait Bottom Bar Wrapping**: Hid the phone-only `More` button inside `@media (max-width: 820px)` so all 8 tablet tabs sit evenly on a single row.

## [0.1.0-alpha] - 2026-12-13

Initial alpha baseline tagged at `v0.1.0-alpha` (`b15a1cd`) with offline HSK 3.0 vocabulary, dictionary, strict stroke-order handwriting practice, spaced-repetition flashcards, example phrases, 386 thematic lessons, offline audio streaming, speech evaluation, and NGINX HTTPS reverse-proxy deployment support.

> **Note:** Subsequent pre-release features landed on `main` (including the Offline Reader, Component & Radical Explorer, 4×4 Tone-Pair Trainer, FSRS-5 scheduler, passwordless profiles, personal study notes, custom word lists, progress analytics, timed mock HSK exams, PWA support, docs, and Prometheus metrics) prior to adopting Git Flow; review and summarize those when cutting the next versioned release.
