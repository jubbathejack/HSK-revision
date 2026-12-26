-- Composite deduplication unique indexes and pre-aggregation analytics indexes
-- to prevent quadratic backup import scans and correlated weak-item full-table scans.

-- 1. Deduplicate any legacy duplicate speech_attempts before enforcing composite uniqueness.
DELETE FROM speech_attempts
WHERE id NOT IN (
    SELECT MIN(id)
    FROM speech_attempts
    GROUP BY profile_id, target_type, expected_text, attempted_at
);

CREATE UNIQUE INDEX IF NOT EXISTS idx_speech_attempts_profile_dedup
    ON speech_attempts(profile_id, target_type, expected_text, attempted_at);

-- 2. Deduplicate any legacy duplicate quiz_sessions before enforcing composite uniqueness.
--    Child quiz_answers, quiz_session_questions, and mock_exam_questions cascade on delete.
DELETE FROM quiz_sessions
WHERE id NOT IN (
    SELECT MIN(id)
    FROM quiz_sessions
    GROUP BY profile_id, quiz_mode, started_at
);

CREATE UNIQUE INDEX IF NOT EXISTS idx_quiz_sessions_profile_mode_started
    ON quiz_sessions(profile_id, quiz_mode, started_at);

-- 3. Partial analytics indexes for O(failed_rows) pre-aggregation in findWeakItems.
CREATE INDEX IF NOT EXISTS idx_hw_profile_failed_char
    ON handwriting_attempts(profile_id, char_utf8)
    WHERE passed = 0;

CREATE INDEX IF NOT EXISTS idx_quiz_answers_incorrect_session_entry
    ON quiz_answers(session_id, entry_id)
    WHERE is_correct = 0;

CREATE INDEX IF NOT EXISTS idx_speech_attempts_profile_failed_entry
    ON speech_attempts(profile_id, entry_id)
    WHERE passed = 0 AND entry_id IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_srs_cards_profile_lapses
    ON srs_cards(profile_id, entry_id, lapses)
    WHERE lapses > 0;

-- 4. Additional backup import lookup indexes to guarantee O(log N) per-row restoration.
CREATE INDEX IF NOT EXISTS idx_review_logs_profile_card_at
    ON review_logs(profile_id, card_id, reviewed_at);

CREATE INDEX IF NOT EXISTS idx_tone_ref_profile_dedup
    ON speech_tone_references(profile_id, normalized_text, speaker_label, created_at);

CREATE INDEX IF NOT EXISTS idx_example_phrases_chinese_text
    ON example_phrases(chinese_text);
