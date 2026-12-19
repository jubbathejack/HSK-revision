# Practice Quizzes & Timed Mock HSK Exams

The **Practice** tab hosts three sub-views:
1. **Standard Quizzes** — customizable drills across 11 question formats.
2. **4×4 Tone-Pair & Sandhi Trainer** — documented in [Audio, Speech & Tones](./audio-speech-and-tones.md#44-tone-pair--sandhi-trainer).
3. **Timed Mock HSK Exam** — balanced multi-section simulated exams with deferred grading and pre-submission review.

---

## Standard Quizzes (`Practice → Standard Quizzes`)

![Standard practice quiz prompt](./screenshots/practice-quiz.png)

### Available Quiz Modes (11)

| Mode | Prompt Style | Grading |
| --- | --- | --- |
| **Mixed Practice** | Rotates across multiple question types | Server-side per question type |
| **Hanzi → Meaning** | Simplified Chinese word → English meaning | Multiple choice |
| **Meaning → Hanzi** | English meaning → Simplified Chinese word | Multiple choice |
| **Sentence Fill-in-the-Blank** | Masked example sentence (`____`) → missing word | Multiple choice |
| **Tone Identification** | Word & meaning → correct tone-marked pinyin | Multiple choice |
| **Strict Handwriting** | Prompt → draw every character in strict stroke order | `StrictStrokeMatcher` |
| **Audio Dictation (听写)** | Spoken clip → draw the matching word in strict order | `StrictStrokeMatcher` |
| **Listening Comprehension** | Audio clip (`1.0×` / `0.75×`) → English meaning | Multiple choice |
| **Speaking & Tones** | Word prompt → record pronunciation | Verified `speechAttemptId` (offline ASR + YIN F0) |
| **Confusable & Homophone Choice** | Visually similar / homophone distractor set | Multiple choice |
| **Confusable Handwriting Drill** | Write target characters chosen from confusable sets | `StrictStrokeMatcher` |

### Quiz Filters
- **Level:** `All HSK 1–9` or a specific level (`Level 1`–`Level 7–9`).
- **List:** Scope questions to one of your custom word lists.
- **Question Count:** `5`, `10` (default), `15`, or `20` questions.
- **`Focus Weak Items`:** Prioritizes vocabulary with SRS lapses, quiz misses, handwriting failures, or speech failures.

---

## Timed Mock HSK Mini-Exams (`Practice → Timed Mock HSK Exam`)

Simulate an HSK exam with a live countdown timer, five balanced sections, deferred grading, question flagging, and a **Pre-Submission Question Review** screen modeled after computer-based (iBT) HSK exams.

### Level Defaults & Presets

| Preset / Level | Questions | Time Limit | Pass Threshold |
| --- | --- | --- | --- |
| **Standard — HSK 1–3** | 20 | 15 min (`900 s`) | 60% |
| **Standard — HSK 4–6** | 25 | 20 min (`1,200 s`) | 60% |
| **Standard — HSK 7–9** | 30 | 25 min (`1,500 s`) | 60% |
| **Quick Mini-Exam** | 10 | 7 min (`420 s`) | 60% |
| **Extended Exam** | 35 | 30 min (`1,800 s`) | 60% |

### Balanced Five-Section Structure
Exams allocate questions proportionally across five sections:
- **Listening** (~20%, minimum 2) — uses indexed offline audio clips.
- **Reading** (~30%, minimum 2) — alternates `hanzi_to_meaning` and `meaning_to_hanzi`.
- **Cloze** (~20%, minimum 2) — sentence fill-in-the-blank from example phrases.
- **Tones** (~15%, minimum 2) — pinyin tone-variant identification.
- **Writing** (~15%, minimum 2) — strict stroke-order multi-character drawing (prefers concise 1–2 character words).

If a level lacks enough indexed audio clips, cloze sentences, tone variants, or stroke items, the shortfall falls back gracefully into **Reading** so every HSK level produces a complete exam.

### Taking the Exam

![Timed Mock HSK Exam with live countdown timer and flagged question pills](./screenshots/mock-exam.png)

- **Live Countdown Timer:** Displays `mm:ss` in the header bar; shifts to amber warning at `≤ 2:00`, red urgent at `≤ 0:30`, and automatically submits at `00:00`.
- **Deferred Grading:** No right/wrong feedback is revealed until final submission.
- **Section Jump Tabs & Question Pills:** Jump freely between sections or any question number; pills show **answered** (green), **current** (accent), and **flagged** (amber dashed border) states.
- **Flagging for Review:** Tap **`⚑ Flag for Review`** on any question to mark it for follow-up. Toggling the flag updates the button and navigator pill in place so an in-progress handwriting canvas is **never** cleared or reset.
- **Automatic Handwriting Draft Preservation:** Drawn strokes on a Writing question are automatically captured when you navigate to another question, open the review screen, or hit the timeout—so work is never lost even if you forget to tap Save first.

### Pre-Submission Question Review

![Pre-Submission Question Review screen before final mock exam submission](./screenshots/mock-exam-review.png)

Saving the final question (including Writing) or tapping **`Review & Submit`** in the header opens the **Review Before Submitting** screen instead of submitting immediately:
- **Summary Pills:** `Answered`, `Unanswered`, and `Flagged` totals, plus a clear status/warning banner (unanswered questions count as missed).
- **Filter Tabs:** Narrow the list to **`All`**, **`Unanswered`**, or **`Flagged`**.
- **Section-Grouped Previews:** Each row shows the question number, prompt preview, your saved answer (or character/stroke count for Writing, e.g., `Drawing saved (1/1 char, 5 strokes)`), and status pills.
- **One-Tap Edit & Return:** Tap any row to jump back to that question—re-opening a Writing question restores your previously drawn strokes right onto the canvas—then tap **`Save & Return to Review`** (or **`Return to Review`**) to come straight back.
- **Final Submission:** Tap **`Submit Final Exam`** to lock the exam and send all answers in one authoritative batch to `/api/practice/mock-exam/submit`. If a network error occurs while submitting, your answers remain intact and the countdown resumes if time remains.

### Graded Results & Follow-Up
After submission, the results view displays:
- Overall score, elapsed time vs. time limit, and **`PASSED (≥ 60%)`** or **`NEEDS REVIEW (< 60%)`** badge.
- Per-section accuracy progress bars.
- **Missed Words** card with one-click **`Review & Enroll Missed Words`** to batch-enroll missed vocabulary into SRS (`recognition`).
- Question-by-question review showing expected vs. submitted answers, explanations, and per-character pass/fail badges for Writing questions.
- Completed exams also appear in **Progress → Recent Mock Exams**.
