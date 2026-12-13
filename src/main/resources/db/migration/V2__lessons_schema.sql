CREATE TABLE IF NOT EXISTS lessons (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    slug TEXT NOT NULL UNIQUE,
    hsk_level INTEGER NOT NULL,
    lesson_number INTEGER NOT NULL,
    title TEXT NOT NULL,
    summary TEXT NOT NULL,
    objectives_json TEXT NOT NULL,
    grammar_notes_json TEXT NOT NULL,
    estimated_minutes INTEGER NOT NULL DEFAULT 15,
    UNIQUE (hsk_level, lesson_number)
);

CREATE INDEX IF NOT EXISTS idx_lessons_level ON lessons(hsk_level, lesson_number);

CREATE TABLE IF NOT EXISTS lesson_entries (
    lesson_id INTEGER NOT NULL REFERENCES lessons(id) ON DELETE CASCADE,
    entry_id INTEGER NOT NULL REFERENCES hsk_entries(id) ON DELETE CASCADE,
    display_order INTEGER NOT NULL,
    PRIMARY KEY (lesson_id, entry_id)
);

CREATE INDEX IF NOT EXISTS idx_lesson_entries_entry ON lesson_entries(entry_id);

CREATE TABLE IF NOT EXISTS lesson_characters (
    lesson_id INTEGER NOT NULL REFERENCES lessons(id) ON DELETE CASCADE,
    char_utf8 TEXT NOT NULL REFERENCES hanzi_characters(char_utf8),
    is_new_in_lesson INTEGER NOT NULL DEFAULT 1,
    display_order INTEGER NOT NULL,
    PRIMARY KEY (lesson_id, char_utf8)
);

CREATE TABLE IF NOT EXISTS lesson_phrases (
    lesson_id INTEGER NOT NULL REFERENCES lessons(id) ON DELETE CASCADE,
    phrase_id INTEGER NOT NULL REFERENCES example_phrases(id) ON DELETE CASCADE,
    display_order INTEGER NOT NULL,
    PRIMARY KEY (lesson_id, phrase_id)
);

CREATE TABLE IF NOT EXISTS lesson_progress (
    lesson_id INTEGER PRIMARY KEY REFERENCES lessons(id) ON DELETE CASCADE,
    status TEXT NOT NULL DEFAULT 'not_started',
    current_step INTEGER NOT NULL DEFAULT 0,
    vocab_reviewed INTEGER NOT NULL DEFAULT 0,
    grammar_reviewed INTEGER NOT NULL DEFAULT 0,
    handwriting_passed_json TEXT NOT NULL DEFAULT '[]',
    best_quiz_score REAL NOT NULL DEFAULT 0.0,
    attempts_count INTEGER NOT NULL DEFAULT 0,
    started_at TEXT,
    completed_at TEXT,
    updated_at TEXT NOT NULL
);

ALTER TABLE quiz_sessions ADD COLUMN lesson_id INTEGER;
