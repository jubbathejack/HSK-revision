CREATE TABLE IF NOT EXISTS speech_attempts (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    target_type TEXT NOT NULL,
    entry_id INTEGER REFERENCES hsk_entries(id) ON DELETE SET NULL,
    phrase_id INTEGER REFERENCES example_phrases(id) ON DELETE SET NULL,
    expected_text TEXT NOT NULL,
    expected_pinyin TEXT NOT NULL,
    recognized_text TEXT NOT NULL,
    recognized_pinyin TEXT NOT NULL,
    overall_score REAL NOT NULL,
    segmental_score REAL NOT NULL,
    tone_score REAL NOT NULL,
    passed INTEGER NOT NULL,
    syllable_details_json TEXT NOT NULL,
    attempted_at TEXT NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_speech_attempts_entry ON speech_attempts(entry_id, attempted_at);
CREATE INDEX IF NOT EXISTS idx_speech_attempts_at ON speech_attempts(attempted_at);
