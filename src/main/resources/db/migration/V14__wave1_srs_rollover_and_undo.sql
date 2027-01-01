-- Configurable daily rollover hour (0..6, default 0 for UTC/legacy compatibility; 4 AM recommended)
-- and client timezone offset in minutes (-720..840, default 0 = UTC).
ALTER TABLE user_settings ADD COLUMN rollover_hour INTEGER NOT NULL DEFAULT 0;
ALTER TABLE user_settings ADD COLUMN timezone_offset_minutes INTEGER NOT NULL DEFAULT 0;

-- Single-step durable SRS review undo snapshot per profile.
CREATE TABLE IF NOT EXISTS srs_undo_snapshots (
    profile_id INTEGER PRIMARY KEY REFERENCES user_profiles(id) ON DELETE CASCADE,
    card_id INTEGER NOT NULL REFERENCES srs_cards(id) ON DELETE CASCADE,
    review_log_id INTEGER,
    prev_state TEXT NOT NULL,
    prev_ease_factor REAL NOT NULL,
    prev_interval_days INTEGER NOT NULL,
    prev_repetitions INTEGER NOT NULL,
    prev_lapses INTEGER NOT NULL,
    prev_due_at TEXT NOT NULL,
    prev_last_reviewed_at TEXT,
    prev_fsrs_stability REAL,
    prev_fsrs_difficulty REAL,
    buried_sibling_ids_json TEXT NOT NULL DEFAULT '[]',
    created_at TEXT NOT NULL
);
