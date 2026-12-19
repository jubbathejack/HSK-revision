# Progress Analytics, Multi-User Profiles, Backups & PWA

This guide covers tracking your study in **Progress**, managing multiple learners on one home server, backing up and restoring data, switching themes, and installing the offline PWA on iPad/iPhone.

---

## Progress Dashboard (`Progress` tab)

![Progress dashboard showing mastery, coverage, and study analytics](./screenshots/progress-dashboard.png)

### Core Overview
- **HSK 1–9 Vocabulary Mastery Bars:** Breaks each level down into **mastered** (`intervalDays ≥ 14` or `repetitions ≥ 3`), **learning**, **enrolled**, and **unseen** entries.
- **Lesson Completion by Level:** Tracks `completed` and `in progress` counts across all 386 thematic lessons.
- **Offline Audio Coverage Bars:** Shows how many vocabulary entries, phrases, and lesson examples have indexed offline MP3 clips at each level.
- **Headline Metrics:** Daily streak (consecutive UTC days with at least one SRS review, handwriting attempt, quiz, or speech attempt), reviews today, total reviews, retention rate (fraction graded **Good** or **Easy**), cards due now, handwriting pass & strict-order match rates, completed quizzes & average score, and speech pass rate / average speech & tone scores.
- **Compact 4×4 Tone-Pair Matrix:** Quick view of tone-pair accuracy with an **`Open Trainer`** button jumping to **Practice**.
- **Weak Items List:** Ranks words with the most SRS lapses, quiz misses, handwriting fails, and speech fails, with a drill launcher to target them immediately.

### Extended Analytics
- **Activity Heatmap (`90 Days` / `365 Days`):** Daily intensity grid showing tooltip/aria breakdowns of SRS reviews, handwriting attempts, quizzes, and speech evaluations.
- **7-Day SRS Due Forecast:** Shows how many scheduled reviews fall on each of the next seven days so you can plan your study load.
- **Per-Tone Mastery Bars:** Accuracy breakdown across Mandarin tones (`T1`–`T5`).
- **Handwriting Mastery by Level:** Distinct HSK characters passed strictly across all 3,088 characters.
- **Recent Mock Exams:** History table of completed Timed Mock HSK Exams (date, level, score, duration, pass/fail) with a quick launcher to start another exam.

---

## Multi-User Passwordless Profiles

Multiple family members or learners can share one self-hosted container with completely isolated progress.

### Using the Profile Switcher
Tap the **profile pill** in the top bar (defaults to **`Default`**) to:
- Switch between existing profiles.
- Create a new profile with a unique display name (`1–40` characters) and one of **8 preset avatar colors** (Cinnabar Red, Jade Green, Indigo Blue, Plum Purple, Ochre Amber, Teal, Orchid, Ink Slate).
- Rename or recolor an existing profile.
- Delete a profile you no longer need.

### What Is Isolated Per Profile
Each profile has its own separate:
- SRS flashcards, review logs, scheduler preference (`SM-2` / `FSRS-5`), daily caps, and leech threshold.
- Lesson progress and checkpoint quizzes.
- Standard quiz sessions, timed mock exams, and analytics history.
- Handwriting attempts, speech evaluations, and native speaker tone references.
- Personal study notes and custom word lists.

### How the Active Profile Is Resolved
On every `/api/**` request, the backend resolves the active profile in strict priority order:
1. **`X-Profile-Id` HTTP header** (if it references an existing profile).
2. **`hsk_profile_id` cookie** (set automatically when you switch profiles in the UI).
3. **`X-Forwarded-User` or `Remote-User` header** (automatically binds to or creates a profile matching an upstream reverse-proxy username such as NGINX Basic Auth).
4. **Default seeded profile** (`id = 1`, or the lowest remaining profile ID).

---

## Portable JSON Backups & Restore

Export or import your active profile's progress from the **Progress** tab.

### What Is Included
Backups use `schemaVersion: 1` JSON and match records using portable **natural keys** (such as `simplified` + `hskLevel`, `charUtf8`, lesson `slug`, and phrase `chineseText`) rather than internal database row IDs—making them safe across container rebuilds, schema upgrades, and separate profiles.

| JSON Field | Contents |
| --- | --- |
| `srsCards` | Flashcard schedules, states, ease/FSRS parameters, lapses, bury/suspend flags |
| `handwritingAttempts` | Historical strict stroke-order attempts |
| `lessonProgress` | *(optional on import)* Completed / in-progress lessons |
| `speechAttempts` | *(optional on import)* Pronunciation and tone evaluation history |
| `toneReferences` | *(optional on import)* Native speaker tone calibration metadata |
| `userSettings` | *(optional on import)* Daily caps, scheduler choice, leech threshold |
| `entryNotes` | *(optional on import)* Personal study notes and mnemonics |
| `wordLists` | *(optional on import)* Custom word lists and tagged entries |

> [!TIP]
> Back up regularly before major upgrades or device changes. Older `schemaVersion: 1` backup files that omit newer optional sections import cleanly without errors.

---

## Themes

Tap the theme button in the top bar to cycle through:
- **`◐ Auto`** — follows your device's light/dark OS preference.
- **`☀ Light`** — warm paper light theme.
- **`☾ Dark`** — low-glare dark theme.

Your selection is saved in browser storage and updates the canvas grids, pitch charts, and browser `theme-color` metadata immediately without flashing on reload.

![Dark theme appearance](./screenshots/dark-mode.png)

---

## Offline PWA (iPad, iPhone & Desktop)

HSK 3.0 Practice registers a same-origin Service Worker (`/sw.js`) and web app manifest (`/manifest.webmanifest`):
- **Network-first app shell:** Picks up LAN server updates immediately when online while falling back to cached HTML, CSS, JS, and fonts when offline.
- **Cached fonts & bounded audio cache:** Fonts (`LXGW WenKai GB`) load cache-first; non-Range audio clips cache up to 120 recent entries, while HTTP `Range` requests pass straight through so iOS/iPadOS Safari streaming works cleanly.
- **Status banners:**
  - **Offline banner** appears automatically when the browser loses connectivity—cached content stays readable while mutations wait for server connectivity.
  - **Update banner** appears when a new Service Worker version is ready, offering a one-tap **`Update ready — Reload`** button.
- **Install on iPad / iPhone:** Open the app over HTTPS in Safari, tap **Share → Add to Home Screen**, and launch it as a full-screen app.
