# Handwriting & Component Explorer

The **Handwriting** tab provides a touch- and stylus-optimized drawing pad backed by strict sequential stroke-order grading across **100% of all 3,088 characters** in HSK 3.0 Levels 1–9.

---

## Interactive Canvas

![Strict stroke-order handwriting canvas and component explorer](./screenshots/handwriting.png)

- **Resolution & Touch Handling:** Draws in canonical `1024×1024` coordinates using Pointer Events with `touch-action: none`, preventing accidental scrolling or zooming on iPad (Apple Pencil + finger) and iPhone while capturing pressure data where supported.
- **Grid Cycling:** Tap **`Grid: 米`** to cycle between:
  - **Mǐzìgé (`米`):** Outer box with horizontal, vertical, and diagonal crosshairs (best for centering radicals and proportions).
  - **Tiánzìgé (`田`):** Outer box with horizontal and vertical midlines.
  - **Off:** Blank canvas for unassisted recall.
- **Canvas Controls:**
  - **Animate Order:** Plays a smooth directional stroke-order animation that progressively fills each stroke `1..N` along its writing direction inside the calligraphy outline (default). Can be overridden to `instant` whole-stroke highlighting via `hsk.handwriting.stroke-animation-mode` (`HSK_HANDWRITING_STROKE_ANIMATION_MODE`) in `application.yml`.
  - **Writing Canvas Settings (gear button):** Opens a Skritter-style drawer/sheet across Handwriting Studio, Lesson Step 4, and Multi-Char Writer with `localStorage`-persisted toggles whose server defaults live in `application.yml`:
    - **Snap strokes (`HSK_HANDWRITING_SNAP_STROKES`, default `true`):** Smoothly cross-fades accepted strokes into crisp calligraphy glyphs; toggle off to keep sleek quadratic-smoothed raw pen strokes ("raw squigs"). Original raw stroke points are preserved so toggling switches immediately.
    - **Stroke order numbers (`HSK_HANDWRITING_SHOW_ORDER_NUMBERS`, default `true`):** Shows an enlarged, contrast-haloed numbered badge on top of a directional arrow starting cleanly outside the badge edge; toggle off for a minimal start dot + arrow cue.
    - **Thin stylus ink (`HSK_HANDWRITING_THIN_STYLUS_INK`, default `false`):** Thinner pressure-sensitive raw stroke widths tailored for Apple Pencil.
    - **Smooth stroke animation**, **Color parts by radical**, **Practice grid**, **Auto-advance**, and **Reset defaults**.
  - **Undo:** Removes the last completed stroke.
  - **Clear:** Resets the pad for a fresh attempt.
  - **Auto-advance:** Cycles the palm/stylus auto-advance delay (`Off` → `0.8s` → `1.4s`), synced across Handwriting, Flashcards, and Lessons.
  - **Check Strict Order:** Evaluates your drawing against the character's reference geometry and colors each stroke green/teal (matched) or red (mismatch).

---

## Guided Order vs. Freehand Recall

Use the mode toggle in the top-right corner of the handwriting workspace:

| Mode | Visual Guide | Feedback Timing | Best For |
| --- | --- | --- | --- |
| **Guided Order** | Faint ghost strokes showing exact shape and placement | Immediate per-stroke check as you lift the pen | Learning a new character or fixing a stubborn stroke order habit |
| **Freehand Recall** | Blank practice grid (no ghost strokes) | Evaluated when you tap **Check Strict Order** | Testing genuine memory recall before quizzes or mock exams |

---

## How Strict Stroke-Order Grading Works

Server-side evaluation (`StrictStrokeMatcher`) checks your submitted `1024×1024` polylines against offline **Make Me a Hanzi** stroke medians:

1. **Exact stroke count:** Drawing fewer or extra strokes fails strict order.
2. **Strict sequential index (`0..N-1`):** Strokes cannot be swapped or drawn out of order—even if the final picture looks right.
3. **Stroke direction:** Each stroke must travel from the correct start toward the correct end (for example, top-to-bottom or left-to-right).
4. **Path similarity & placement:** Compares resampled trajectory shape and relative position inside the character frame.

Every attempt is logged (pass/fail and strict order match) for your profile's handwriting statistics and per-level character mastery in **Progress**.

---

## Radicals, Components & Confusables

### Sidebar Filtering (`Radicals & Strokes`)
Expand the **Radicals & Strokes** button above the character grid to narrow down all 3,088 characters:
- **Stroke count:** `All Strokes`, `1–4 Strokes`, `5–8 Strokes`, `9–12 Strokes`, or `13+ Strokes`.
- **Radical picker:** Tap any radical to list only characters built from that radical. Active filters display a badge you can clear anytime.
- **Direct lookup:** Type a single Hanzi character (e.g., `好`) into the input box and tap **Load**.

### Clickable Component Decomposition (IDS)
Under the active character's header, clickable chips show:
- The character's **radical**.
- Distinct structural **components** parsed from its offline Ideographic Description Sequence (IDS) decomposition.

Tapping any radical or component chip opens a lookup view of other HSK characters sharing that component—helpful for remembering character families and phonetic/semantic patterns.

### Confusable & Homophone Panel
Below the feedback banner, the **Confusables** panel surfaces visually similar characters and homophones related to the active character. From there you can:
- Inspect any related character or jump straight to practicing its stroke order.
- Launch a focused **Confusable & Homophone Choice** or **Confusable Handwriting Drill** in **Practice** to train yourself not to mix them up.
