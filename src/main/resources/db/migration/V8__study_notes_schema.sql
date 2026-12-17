-- Personal study notes, mnemonics, and synonym comparisons scoped per learner profile
CREATE TABLE IF NOT EXISTS entry_notes (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    profile_id INTEGER NOT NULL DEFAULT 1 REFERENCES user_profiles(id) ON DELETE CASCADE,
    entry_id INTEGER NOT NULL REFERENCES hsk_entries(id) ON DELETE CASCADE,
    note_text TEXT NOT NULL,
    updated_at TEXT NOT NULL,
    UNIQUE (profile_id, entry_id)
);

CREATE INDEX IF NOT EXISTS idx_entry_notes_profile_entry ON entry_notes(profile_id, entry_id);
