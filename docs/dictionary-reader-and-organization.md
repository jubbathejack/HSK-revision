# Dictionary, Phrases, Offline Reader, Notes & Word Lists

This guide covers all reference, reading, and personal organization tools across the **Dictionary**, **Phrases**, and **Reader** tabs.

---

## Offline Dictionary (`Dictionary` tab)

The built-in SQLite FTS5 dictionary indexes:
- **11,000 HSK 3.0 entries** extracted from official HSK 1–9 vocabulary lists (`L1=300`, `L2=200`, `L3=500`, `L4=1,000`, `L5=1,600`, `L6=1,800`, `L7–9=5,600`), including `also:` alternate pronunciations and homographs.
- **125,576 CC-CEDICT** secondary entries for broader reading and lookup coverage.

### Searching & Filtering
- Search by **Hanzi** (`学习`), **tone-less pinyin** (`nihao`), **tone-numbered pinyin** (`ni3`), or **English** (`hospital`).
- User queries are safely tokenized before FTS5 matching so punctuation or special characters will not break searches.
- Filter results by:
  - **HSK level:** `All HSK 1–9` or a specific level (`Level 1`–`Level 7–9`).
  - **Entry type:** `All Types`, `Characters`, or `Words`.
  - **`Include CC-CEDICT`:** Toggle secondary non-HSK definitions on or off.

### Word Detail Modal
Tapping any entry card (or any tap-to-define word token inside **Phrases**, **Lessons**, or **Reader**) opens the detail modal featuring:
- All readings, alternate pronunciations, and English definitions.
- Normal (`1.0×`) and slow (`0.75×`) offline audio playback.
- Speaking & tone evaluation practice.
- Character stroke-order links and component breakdowns.
- **Personal study note** editor for that entry.
- **Custom word list** checkboxes to tag/untag the word.

![Offline dictionary search and Word Detail modal](./screenshots/dictionary-detail.png)

---

## Example Phrases (`Phrases` tab)

Browse **7,762 offline Tatoeba Mandarin–English example sentences**:
- Search in Chinese, pinyin, or English and filter by HSK level (`All Levels`, `Level 1`–`Level 7–9`).
- Every Chinese sentence is segmented into **tap-to-define tokens**—tap any word to open its dictionary definition and stroke order without losing your place.
- Each phrase supports offline audio playback (when clips are indexed) and a speaking practice toggle.
- The **`Tone Calibration`** button in the toolbar opens [Native Speaker Tone Calibration](./audio-speech-and-tones.md#native-speaker-tone-calibration).

![Example phrases with tap-to-define tokens and offline audio](./screenshots/phrases.png)

---

## Offline Chinese Reader (`Reader` tab)

The **Paste & Read** reader turns any Simplified Chinese text into an interactive, HSK-annotated study passage—100% offline.

![Offline Paste & Read Chinese reader with HSK highlighting and Adaptive Pinyin](./screenshots/reader.png)

### Analyzing a Passage
1. Paste or type up to **5,000 characters** of Simplified Chinese (a live character counter tracks usage), or tap one of the built-in samples (**`HSK 1–3 Sample`** / **`HSK 4–6 Sample`**).
2. Tap **`Analyze Passage`**. The backend segments the text against HSK 1–9 and CC-CEDICT and cross-references your active profile's SRS state.

### Readability Summary & Display Controls
- **Level distribution pills:** Percentage and word counts for `HSK 1–3`, `HSK 4–6`, `HSK 7–9`, and `Non-HSK`, plus total words, unique words, and character count.
- **Your SRS familiarity:** Counts of `mastered`, `learning`, and `unseen` words in the passage.
- **`Highlight HSK Levels`:** Toggle color-coded level highlighting on/off.
- **Pinyin Ruby Modes:**
  - **`Adaptive Pinyin (HSK 4+ & Non-HSK)`** *(default)* — shows ruby pinyin above HSK 4–9 and non-HSK words while hiding pinyin on words you have already **mastered** in SRS and HSK 1–3 words.
  - **`Pinyin: All Words`** — displays ruby pinyin above every word with a reading.
  - **`Pinyin: Off`** — clean Hanzi-only reading practice.
- **Tap-to-define:** Tap any Chinese token to open its dictionary entry modal (or fallback lookup modal for non-HSK / CC-CEDICT tokens).

---

## Personal Study Notes

Attach private mnemonics, grammar reminders, usage tips, or synonym comparisons directly to any HSK entry:
- **Scope:** Strictly scoped to your active learner profile.
- **Per-entry editing:** Open any word's detail modal to write or edit a note (up to **2,000 characters**). Saving blank text deletes the existing note.
- **Global search (`Dictionary → All Notes`):** Browse and search all saved notes ordered by most recently updated first.
- **Backups:** Included automatically in **Progress** JSON exports and imports (`entryNotes`).

---

## Custom Word Lists

Group vocabulary around a topic, book chapter, exam weak spot, or workplace theme using **`Dictionary → Word Lists`**:
- **Create & edit:** Give each list a unique name (up to **60 characters**) and optional description (up to **300 characters**).
- **Add / remove words:** Manage items from the Word Lists modal or directly inside any word's detail modal.
- **Study a list in Flashcards:** Pick the list in **Flashcards → List** to review only those words.
- **Quiz a list in Practice:** Pick the list in **Practice → Standard Quizzes** to drill only those words.
- **Bulk SRS enrollment:** Enroll an entire word list into one or more flashcard modes (`recognition`, `recall`, `handwriting`, `dictation`, `listening`, `speaking`) in one action.
- **Backups:** Custom lists and their tagged entries are included in **Progress** JSON backups (`wordLists`).
