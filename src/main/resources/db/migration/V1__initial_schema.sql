CREATE TABLE IF NOT EXISTS hsk_entries (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    simplified TEXT NOT NULL,
    hsk_level INTEGER NOT NULL,
    entry_type TEXT NOT NULL,
    source_order INTEGER NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_hsk_entries_simplified ON hsk_entries(simplified);
CREATE INDEX IF NOT EXISTS idx_hsk_entries_level ON hsk_entries(hsk_level, source_order);

CREATE TABLE IF NOT EXISTS hsk_entry_readings (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    entry_id INTEGER NOT NULL REFERENCES hsk_entries(id) ON DELETE CASCADE,
    is_primary INTEGER NOT NULL,
    pinyin_tone TEXT NOT NULL,
    pinyin_numbered TEXT NOT NULL,
    pinyin_plain TEXT NOT NULL,
    pos_tags TEXT NOT NULL,
    definition TEXT NOT NULL,
    full_definition TEXT NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_hsk_readings_entry ON hsk_entry_readings(entry_id);
CREATE INDEX IF NOT EXISTS idx_hsk_readings_plain ON hsk_entry_readings(pinyin_plain);

CREATE VIRTUAL TABLE IF NOT EXISTS hsk_fts USING fts5(
    entry_id UNINDEXED,
    simplified,
    pinyin_plain,
    pinyin_numbered,
    definition
);

CREATE TABLE IF NOT EXISTS cedict_entries (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    simplified TEXT NOT NULL,
    traditional TEXT NOT NULL,
    pinyin_tone TEXT NOT NULL,
    pinyin_numbered TEXT NOT NULL,
    pinyin_plain TEXT NOT NULL,
    definitions TEXT NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_cedict_simplified ON cedict_entries(simplified);
CREATE INDEX IF NOT EXISTS idx_cedict_plain ON cedict_entries(pinyin_plain);

CREATE VIRTUAL TABLE IF NOT EXISTS cedict_fts USING fts5(
    cedict_id UNINDEXED,
    simplified,
    pinyin_plain,
    definitions
);

CREATE TABLE IF NOT EXISTS hanzi_characters (
    char_utf8 TEXT PRIMARY KEY,
    first_hsk_level INTEGER,
    stroke_count INTEGER NOT NULL,
    pinyin_json TEXT NOT NULL,
    radical TEXT NOT NULL,
    decomposition TEXT NOT NULL,
    svg_paths_json TEXT NOT NULL,
    medians_json TEXT NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_hanzi_level ON hanzi_characters(first_hsk_level);

CREATE TABLE IF NOT EXISTS example_phrases (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    hsk_level INTEGER NOT NULL,
    chinese_text TEXT NOT NULL,
    pinyin_tone TEXT NOT NULL,
    english_translation TEXT NOT NULL,
    tokens_json TEXT NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_phrases_level ON example_phrases(hsk_level);

CREATE TABLE IF NOT EXISTS entry_phrases (
    entry_id INTEGER NOT NULL REFERENCES hsk_entries(id) ON DELETE CASCADE,
    phrase_id INTEGER NOT NULL REFERENCES example_phrases(id) ON DELETE CASCADE,
    PRIMARY KEY (entry_id, phrase_id)
);

CREATE TABLE IF NOT EXISTS srs_cards (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    entry_id INTEGER NOT NULL REFERENCES hsk_entries(id) ON DELETE CASCADE,
    card_type TEXT NOT NULL,
    state TEXT NOT NULL DEFAULT 'new',
    ease_factor REAL NOT NULL DEFAULT 2.5,
    interval_days INTEGER NOT NULL DEFAULT 0,
    repetitions INTEGER NOT NULL DEFAULT 0,
    lapses INTEGER NOT NULL DEFAULT 0,
    due_at TEXT NOT NULL,
    last_reviewed_at TEXT,
    UNIQUE (entry_id, card_type)
);

CREATE INDEX IF NOT EXISTS idx_srs_cards_due ON srs_cards(due_at, state);

CREATE TABLE IF NOT EXISTS review_logs (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    card_id INTEGER NOT NULL REFERENCES srs_cards(id) ON DELETE CASCADE,
    rating INTEGER NOT NULL,
    response_time_ms INTEGER NOT NULL DEFAULT 0,
    reviewed_at TEXT NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_review_logs_at ON review_logs(reviewed_at);

CREATE TABLE IF NOT EXISTS handwriting_attempts (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    char_utf8 TEXT NOT NULL REFERENCES hanzi_characters(char_utf8),
    mode TEXT NOT NULL,
    stroke_count_expected INTEGER NOT NULL,
    stroke_count_actual INTEGER NOT NULL,
    order_matched INTEGER NOT NULL,
    score REAL NOT NULL,
    passed INTEGER NOT NULL,
    attempted_at TEXT NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_hw_char_at ON handwriting_attempts(char_utf8, attempted_at);

CREATE TABLE IF NOT EXISTS quiz_sessions (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    hsk_level_filter INTEGER NOT NULL,
    quiz_mode TEXT NOT NULL,
    total_questions INTEGER NOT NULL,
    correct_count INTEGER NOT NULL DEFAULT 0,
    started_at TEXT NOT NULL,
    completed_at TEXT
);

CREATE TABLE IF NOT EXISTS quiz_answers (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    session_id INTEGER NOT NULL REFERENCES quiz_sessions(id) ON DELETE CASCADE,
    entry_id INTEGER NOT NULL REFERENCES hsk_entries(id) ON DELETE CASCADE,
    question_type TEXT NOT NULL,
    prompt_text TEXT NOT NULL,
    expected_answer TEXT NOT NULL,
    submitted_answer TEXT NOT NULL,
    is_correct INTEGER NOT NULL,
    answered_at TEXT NOT NULL
);
