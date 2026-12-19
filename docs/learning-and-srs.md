# Learning & Spaced Repetition

This guide covers the **Lessons** and **Flashcards** tabs, including the 5-step curriculum workflow, all six spaced-repetition card modes, SM-2 vs. FSRS-5 scheduling, daily limits, card management, and study ergonomics.

---

## Guided Lessons (`Lessons` tab)

HSK 3.0 Practice includes **386 offline thematic lessons** covering all **11,000 HSK 1–9 vocabulary entries**:

| Level | Lessons | Vocabulary Entries |
| --- | --- | --- |
| HSK 1 | 15 | 300 |
| HSK 2 | 10 | 200 |
| HSK 3 | 25 | 500 |
| HSK 4 | 40 | 1,000 |
| HSK 5 | 64 | 1,600 |
| HSK 6 | 72 | 1,800 |
| HSK 7–9 | 160 | 5,600 |

### Browsing & Filtering
- Filter lessons by HSK level or search by title and topic.
- Each lesson tracks completion status (`not started`, `in progress`, or `completed`), which rolls up into per-level completion bars in **Progress** and is preserved in JSON backups.

### The 5-Step Guided Flow
Every lesson walks through five structured steps:
1. **Overview:** Theme summary, learning objectives, and scope for the lesson.
2. **Vocabulary:** Lesson words with tone-marked pinyin, definitions, normal/slow audio playback, speaking practice, and one-tap dictionary inspection.
3. **Grammar & Phrases:** Contextual sentences and grammar examples with audio playback and tap-to-define word tokens.
4. **Strict Stroke-Order Drill:** Embedded multi-character handwriting practice checking every character in the lesson's target set in strict stroke order.
5. **Lesson Checkpoint Quiz:** A short graded check covering the lesson's vocabulary to reinforce retention and mark the lesson complete.

![Guided lesson 5-step vocabulary flow](./screenshots/lesson-guided-flow.png)

### Opt-In SRS Enrollment
Completing or reading a lesson does not flood your flashcard queue automatically. Use the lesson's **Enroll in SRS** action when you are ready to add that lesson's vocabulary into spaced repetition.

---

## Spaced-Repetition Flashcards (`Flashcards` tab)

![Spaced-repetition flashcard review](./screenshots/flashcards.png)

### Six Card Modes
Choose a specific mode or review **All Enrolled** cards together:

| Mode | Prompt → Recall Target | Details |
| --- | --- | --- |
| **Recognition** | Hanzi → Meaning | Classic reading card showing Chinese characters first. |
| **Recall** | Meaning → Hanzi | Includes an inline scratchpad for sketching the characters from memory before revealing. |
| **Writing (Strict Stroke)** | Meaning / Cue → Draw Hanzi | Multi-character strict stroke-order verification; every character in the word is graded sequentially. |
| **Dictation (听写)** | Audio → Write Hanzi | Listen to the spoken clip (normal or slow) and write the matching word in strict stroke order. |
| **Listening** | Audio → Meaning | Ear-training card hiding the Hanzi until reveal. |
| **Speaking** | Prompt → Say Word & Tones | Record your pronunciation for offline ASR + tone scoring with an automatic rating suggestion. |

### Filters & Controls
- **Level:** Study `All (L1–9)` or focus on a single level (`HSK 1` through `HSK 7–9`).
- **Mode:** Filter to one of the six modes above or `All Enrolled`.
- **List:** Scope your session to a saved custom word list created in **Dictionary → Word Lists**.
- **Leeches only:** Show only cards that have reached your profile's leech lapse threshold.
- **Enroll Level:** Bulk-enroll all vocabulary from the selected HSK level into the selected card mode.
- **Start / Refresh:** Rebuild the active queue using the current filters and display live due/new/total counts alongside the active scheduler badge (`SM-2` or `FSRS`).

> [!NOTE]
> When starting a Level 1 **Recognition** session on a fresh profile with zero enrolled Level 1 recognition cards, the app auto-enrolls HSK Level 1 recognition cards so you can begin studying immediately.

---

## Schedulers: SM-2 vs. FSRS-5

You can switch schedulers at any time inside **Flashcards → SRS Settings**. The preference is stored per profile and preserved in JSON backups.

### SM-2 (`sm2`, default)
- Classic ease-factor algorithm tracking `intervalDays`, `easeFactor`, `repetitions`, and `lapses`.
- Predictable, simple interval growth driven by your 1–4 ratings (**Again**, **Hard**, **Good**, **Easy**).

### FSRS-5 (`fsrs`)
- Modern memory-model scheduler storing per-card **stability** (`fsrsStability`, in days) and **difficulty** (`fsrsDifficulty`, `1.0–10.0`).
- Adapts intervals more accurately to how easy or stubborn a specific word is for you, especially over longer review histories.

**Which should you pick?**
- Start with **SM-2** if you want familiar, predictable Anki-classic intervals.
- Switch to **FSRS-5** if you review consistently and want intervals tuned per card to reduce over-reviewing easy words while catching hard ones sooner.

---

## SRS Settings & Card Management

### SRS Settings (`SRS Settings` button)
All settings are saved per learner profile and apply immediately to future sessions:

| Setting | Valid Range | Purpose |
| --- | --- | --- |
| **Daily New-Card Limit** | `0–200` | Maximum distinct new cards introduced per UTC day |
| **Daily Review Limit** | `1–500` | Maximum total review cards served per UTC day |
| **Preferred Scheduler** | `sm2` / `fsrs` | Active spacing algorithm |
| **Leech Threshold** | `2–30` | Lapse count at which a card is flagged as a leech |

The settings modal also shows live UTC-day usage (`reviewsDoneToday`, `newStudiedToday`) and total counts for **suspended**, **buried**, and **leech** cards.

### Manage Cards (`Manage Cards` button)
Browse and maintain problem cards without leaving the **Flashcards** tab:
- Filter by **Leeches**, **Suspended**, or **Buried**, plus optional HSK level filter (paginated 30 cards per page).
- **Bury:** Temporarily hide a card until the next UTC day (useful for siblings or words you just saw in another mode).
- **Unbury:** Immediately return a buried card to the active queue.
- **Suspend / Unsuspend:** Pause a card indefinitely without deleting its review history or lapses.

---

## Keyboard Shortcuts & Multi-Character Writing

### Desktop Keyboard Shortcuts
A compact shortcut bar appears beneath the flashcard stage on desktop screens (hidden on narrow mobile screens):

| Key | Action |
| --- | --- |
| `Space` | Reveal the card answer |
| `1` – `4` | Rate the revealed card (**1** Again, **2** Hard, **3** Good, **4** Easy) |
| `R` | Play normal (`1.0×`) pronunciation audio |
| `S` | Play slow (`0.75×`) pronunciation audio |

### iPad Multi-Character Writing & Auto-Advance
Multi-character writing cards (in **Flashcards**, **Lessons**, and **Quizzes**) use a character stepper so you write one character at a time on the full-size pad:
- Tap any character chip in the stepper or use `← Prev` / `Next Char →` to move between slots.
- Toggle **`Auto-advance: Off`** → **`0.8s`** → **`1.4s`** to automatically move to the next character (or finish after passing all characters) with a brief delay that helps prevent accidental Apple Pencil or palm smudges. The setting persists across views.
- Tapping the canvas cancels a pending auto-advance timer immediately so you never lose control mid-stroke.
