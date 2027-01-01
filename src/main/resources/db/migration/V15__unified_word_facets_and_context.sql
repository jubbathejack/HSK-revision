-- Phase 2B: Unified Word -> Multi-Facet SRS model, 1T mined sentence context, and retention preferences.

CREATE TABLE IF NOT EXISTS srs_words (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    profile_id INTEGER NOT NULL DEFAULT 1 REFERENCES user_profiles(id) ON DELETE CASCADE,
    entry_id INTEGER NOT NULL REFERENCES hsk_entries(id) ON DELETE CASCADE,
    enabled_facets_json TEXT NOT NULL DEFAULT '["recognition"]',
    mastery_tier TEXT NOT NULL DEFAULT 'seen',
    marked_known INTEGER NOT NULL DEFAULT 0,
    first_seen_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%SZ', 'now')),
    burned_at TEXT,
    updated_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%SZ', 'now')),
    UNIQUE (profile_id, entry_id)
);

CREATE INDEX IF NOT EXISTS idx_srs_words_profile_entry ON srs_words(profile_id, entry_id);
CREATE INDEX IF NOT EXISTS idx_srs_words_profile_known ON srs_words(profile_id, marked_known);
CREATE INDEX IF NOT EXISTS idx_srs_words_profile_tier ON srs_words(profile_id, mastery_tier);

-- Non-destructively backfill srs_words from existing srs_cards grouped by (profile_id, entry_id).
INSERT OR IGNORE INTO srs_words (profile_id, entry_id, enabled_facets_json, mastery_tier, marked_known, burned_at)
SELECT
    profile_id,
    entry_id,
    '["' || group_concat(card_type, '","') || '"]',
    CASE
        WHEN MAX(CASE
            WHEN state = 'review' AND (
                interval_days >= 180
                OR (fsrs_stability IS NOT NULL AND fsrs_stability >= 180.0)
            ) THEN 1 ELSE 0 END) = 1 THEN 'burned'
        WHEN MAX(CASE
            WHEN state = 'review' AND (
                interval_days >= 14
                OR (fsrs_stability IS NULL AND repetitions >= 3)
                OR (fsrs_stability IS NOT NULL AND fsrs_stability >= 14.0)
            ) THEN 1 ELSE 0 END) = 1 THEN 'mastered'
        WHEN MAX(CASE
            WHEN state = 'review' AND interval_days >= 4 THEN 1 ELSE 0 END) = 1 THEN 'familiar'
        WHEN MAX(CASE WHEN state != 'new' THEN 1 ELSE 0 END) = 1 THEN 'learning'
        ELSE 'seen'
    END,
    0,
    CASE
        WHEN MAX(CASE
            WHEN state = 'review' AND (
                interval_days >= 180
                OR (fsrs_stability IS NOT NULL AND fsrs_stability >= 180.0)
            ) THEN 1 ELSE 0 END) = 1 THEN strftime('%Y-%m-%dT%H:%M:%SZ', 'now')
        ELSE NULL
    END
FROM (
    SELECT profile_id, entry_id, card_type, state, interval_days, repetitions, fsrs_stability
    FROM srs_cards
    ORDER BY profile_id ASC, entry_id ASC, card_type ASC
)
GROUP BY profile_id, entry_id;

-- Link individual facet cards to their parent srs_words row and store optional 1T mined sentence context.
ALTER TABLE srs_cards ADD COLUMN word_id INTEGER REFERENCES srs_words(id) ON DELETE SET NULL;
ALTER TABLE srs_cards ADD COLUMN mined_sentence_zh TEXT;
ALTER TABLE srs_cards ADD COLUMN mined_sentence_pinyin TEXT;
ALTER TABLE srs_cards ADD COLUMN mined_sentence_en TEXT;
ALTER TABLE srs_cards ADD COLUMN mined_audio_key TEXT;
ALTER TABLE srs_cards ADD COLUMN mined_source_title TEXT;

UPDATE srs_cards
SET word_id = (
    SELECT w.id
    FROM srs_words w
    WHERE w.profile_id = srs_cards.profile_id AND w.entry_id = srs_cards.entry_id
)
WHERE word_id IS NULL;

CREATE INDEX IF NOT EXISTS idx_srs_cards_word_id ON srs_cards(word_id);

-- Default facets for new words and target FSRS desired retention probability.
ALTER TABLE user_settings ADD COLUMN default_facets_json TEXT NOT NULL DEFAULT '["recognition"]';
ALTER TABLE user_settings ADD COLUMN desired_retention REAL NOT NULL DEFAULT 0.90;
