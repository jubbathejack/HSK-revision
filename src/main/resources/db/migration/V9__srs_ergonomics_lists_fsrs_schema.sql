-- SRS ergonomics (user settings, suspend/bury, FSRS state columns) and custom word lists
CREATE TABLE IF NOT EXISTS user_settings (
    profile_id INTEGER PRIMARY KEY REFERENCES user_profiles(id) ON DELETE CASCADE,
    daily_new_limit INTEGER NOT NULL DEFAULT 15,
    daily_review_limit INTEGER NOT NULL DEFAULT 30,
    preferred_scheduler TEXT NOT NULL DEFAULT 'sm2',
    leech_threshold INTEGER NOT NULL DEFAULT 6,
    updated_at TEXT NOT NULL
);

INSERT OR IGNORE INTO user_settings (
    profile_id, daily_new_limit, daily_review_limit, preferred_scheduler, leech_threshold, updated_at
)
VALUES (1, 15, 30, 'sm2', 6, datetime('now'));

ALTER TABLE srs_cards ADD COLUMN suspended INTEGER NOT NULL DEFAULT 0;
ALTER TABLE srs_cards ADD COLUMN buried_until TEXT;
ALTER TABLE srs_cards ADD COLUMN fsrs_stability REAL;
ALTER TABLE srs_cards ADD COLUMN fsrs_difficulty REAL;

CREATE INDEX IF NOT EXISTS idx_srs_cards_active
    ON srs_cards(profile_id, suspended, buried_until, due_at);

CREATE TABLE IF NOT EXISTS word_lists (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    profile_id INTEGER NOT NULL DEFAULT 1 REFERENCES user_profiles(id) ON DELETE CASCADE,
    name TEXT NOT NULL,
    description TEXT NOT NULL DEFAULT '',
    created_at TEXT NOT NULL,
    updated_at TEXT NOT NULL,
    UNIQUE (profile_id, name)
);

CREATE TABLE IF NOT EXISTS word_list_items (
    list_id INTEGER NOT NULL REFERENCES word_lists(id) ON DELETE CASCADE,
    entry_id INTEGER NOT NULL REFERENCES hsk_entries(id) ON DELETE CASCADE,
    added_at TEXT NOT NULL,
    PRIMARY KEY (list_id, entry_id)
);

CREATE INDEX IF NOT EXISTS idx_word_list_items_entry
    ON word_list_items(entry_id);
