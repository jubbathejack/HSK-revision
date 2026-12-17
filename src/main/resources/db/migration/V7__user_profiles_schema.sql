-- Multi-user learner profiles (passwordless household switching + NGINX header auto-binding)
CREATE TABLE IF NOT EXISTS user_profiles (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    name TEXT NOT NULL UNIQUE,
    avatar_color TEXT NOT NULL DEFAULT '#b53a2d',
    external_user TEXT UNIQUE,
    created_at TEXT NOT NULL,
    updated_at TEXT NOT NULL
);

INSERT OR IGNORE INTO user_profiles (id, name, avatar_color, external_user, created_at, updated_at)
VALUES (1, 'Default', '#b53a2d', NULL, datetime('now'), datetime('now'));

-- 1. Rebuild srs_cards (scoping UNIQUE by profile_id) and review_logs (preserving FK + rows)
CREATE TABLE review_logs_v7_tmp (
    id INTEGER PRIMARY KEY,
    card_id INTEGER NOT NULL,
    rating INTEGER NOT NULL,
    response_time_ms INTEGER NOT NULL DEFAULT 0,
    reviewed_at TEXT NOT NULL
);

INSERT INTO review_logs_v7_tmp (id, card_id, rating, response_time_ms, reviewed_at)
SELECT id, card_id, rating, response_time_ms, reviewed_at FROM review_logs;

DROP TABLE review_logs;

CREATE TABLE srs_cards_v7_new (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    profile_id INTEGER NOT NULL DEFAULT 1 REFERENCES user_profiles(id) ON DELETE CASCADE,
    entry_id INTEGER NOT NULL REFERENCES hsk_entries(id) ON DELETE CASCADE,
    card_type TEXT NOT NULL,
    state TEXT NOT NULL DEFAULT 'new',
    ease_factor REAL NOT NULL DEFAULT 2.5,
    interval_days INTEGER NOT NULL DEFAULT 0,
    repetitions INTEGER NOT NULL DEFAULT 0,
    lapses INTEGER NOT NULL DEFAULT 0,
    due_at TEXT NOT NULL,
    last_reviewed_at TEXT,
    UNIQUE (profile_id, entry_id, card_type)
);

INSERT INTO srs_cards_v7_new (
    id, profile_id, entry_id, card_type, state, ease_factor,
    interval_days, repetitions, lapses, due_at, last_reviewed_at
)
SELECT
    id, 1, entry_id, card_type, state, ease_factor,
    interval_days, repetitions, lapses, due_at, last_reviewed_at
FROM srs_cards;

DROP TABLE srs_cards;
ALTER TABLE srs_cards_v7_new RENAME TO srs_cards;

CREATE INDEX IF NOT EXISTS idx_srs_cards_due ON srs_cards(due_at, state);
CREATE INDEX IF NOT EXISTS idx_srs_cards_profile_due ON srs_cards(profile_id, due_at, state);
CREATE INDEX IF NOT EXISTS idx_srs_cards_profile_entry ON srs_cards(profile_id, entry_id);

CREATE TABLE review_logs (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    profile_id INTEGER NOT NULL DEFAULT 1 REFERENCES user_profiles(id) ON DELETE CASCADE,
    card_id INTEGER NOT NULL REFERENCES srs_cards(id) ON DELETE CASCADE,
    rating INTEGER NOT NULL,
    response_time_ms INTEGER NOT NULL DEFAULT 0,
    reviewed_at TEXT NOT NULL
);

INSERT INTO review_logs (id, profile_id, card_id, rating, response_time_ms, reviewed_at)
SELECT id, 1, card_id, rating, response_time_ms, reviewed_at FROM review_logs_v7_tmp;

DROP TABLE review_logs_v7_tmp;

CREATE INDEX IF NOT EXISTS idx_review_logs_at ON review_logs(reviewed_at);
CREATE INDEX IF NOT EXISTS idx_review_logs_profile_at ON review_logs(profile_id, reviewed_at);

-- 2. Rebuild handwriting_attempts with profile_id
CREATE TABLE handwriting_attempts_v7_new (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    profile_id INTEGER NOT NULL DEFAULT 1 REFERENCES user_profiles(id) ON DELETE CASCADE,
    char_utf8 TEXT NOT NULL REFERENCES hanzi_characters(char_utf8),
    mode TEXT NOT NULL,
    stroke_count_expected INTEGER NOT NULL,
    stroke_count_actual INTEGER NOT NULL,
    order_matched INTEGER NOT NULL,
    score REAL NOT NULL,
    passed INTEGER NOT NULL,
    attempted_at TEXT NOT NULL
);

INSERT INTO handwriting_attempts_v7_new (
    id, profile_id, char_utf8, mode, stroke_count_expected, stroke_count_actual,
    order_matched, score, passed, attempted_at
)
SELECT
    id, 1, char_utf8, mode, stroke_count_expected, stroke_count_actual,
    order_matched, score, passed, attempted_at
FROM handwriting_attempts;

DROP TABLE handwriting_attempts;
ALTER TABLE handwriting_attempts_v7_new RENAME TO handwriting_attempts;

CREATE INDEX IF NOT EXISTS idx_hw_char_at ON handwriting_attempts(char_utf8, attempted_at);
CREATE INDEX IF NOT EXISTS idx_hw_profile_char_at ON handwriting_attempts(profile_id, char_utf8, attempted_at);

-- 3. Rebuild quiz_sessions with profile_id while preserving quiz_answers FK
CREATE TABLE quiz_answers_v7_tmp (
    id INTEGER PRIMARY KEY,
    session_id INTEGER NOT NULL,
    entry_id INTEGER NOT NULL,
    question_type TEXT NOT NULL,
    prompt_text TEXT NOT NULL,
    expected_answer TEXT NOT NULL,
    submitted_answer TEXT NOT NULL,
    is_correct INTEGER NOT NULL,
    answered_at TEXT NOT NULL
);

INSERT INTO quiz_answers_v7_tmp (
    id, session_id, entry_id, question_type, prompt_text,
    expected_answer, submitted_answer, is_correct, answered_at
)
SELECT
    id, session_id, entry_id, question_type, prompt_text,
    expected_answer, submitted_answer, is_correct, answered_at
FROM quiz_answers;

DROP TABLE quiz_answers;

CREATE TABLE quiz_sessions_v7_new (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    profile_id INTEGER NOT NULL DEFAULT 1 REFERENCES user_profiles(id) ON DELETE CASCADE,
    hsk_level_filter INTEGER NOT NULL,
    quiz_mode TEXT NOT NULL,
    total_questions INTEGER NOT NULL,
    correct_count INTEGER NOT NULL DEFAULT 0,
    started_at TEXT NOT NULL,
    completed_at TEXT,
    lesson_id INTEGER
);

INSERT INTO quiz_sessions_v7_new (
    id, profile_id, hsk_level_filter, quiz_mode, total_questions,
    correct_count, started_at, completed_at, lesson_id
)
SELECT
    id, 1, hsk_level_filter, quiz_mode, total_questions,
    correct_count, started_at, completed_at, lesson_id
FROM quiz_sessions;

DROP TABLE quiz_sessions;
ALTER TABLE quiz_sessions_v7_new RENAME TO quiz_sessions;

CREATE INDEX IF NOT EXISTS idx_quiz_sessions_profile ON quiz_sessions(profile_id, completed_at);

CREATE TABLE quiz_answers (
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

INSERT INTO quiz_answers (
    id, session_id, entry_id, question_type, prompt_text,
    expected_answer, submitted_answer, is_correct, answered_at
)
SELECT
    id, session_id, entry_id, question_type, prompt_text,
    expected_answer, submitted_answer, is_correct, answered_at
FROM quiz_answers_v7_tmp;

DROP TABLE quiz_answers_v7_tmp;

CREATE INDEX IF NOT EXISTS idx_quiz_answers_session ON quiz_answers(session_id);

-- 4. Rebuild lesson_progress scoping PRIMARY KEY by (profile_id, lesson_id)
CREATE TABLE lesson_progress_v7_new (
    profile_id INTEGER NOT NULL DEFAULT 1 REFERENCES user_profiles(id) ON DELETE CASCADE,
    lesson_id INTEGER NOT NULL REFERENCES lessons(id) ON DELETE CASCADE,
    status TEXT NOT NULL DEFAULT 'not_started',
    current_step INTEGER NOT NULL DEFAULT 0,
    vocab_reviewed INTEGER NOT NULL DEFAULT 0,
    grammar_reviewed INTEGER NOT NULL DEFAULT 0,
    handwriting_passed_json TEXT NOT NULL DEFAULT '[]',
    best_quiz_score REAL NOT NULL DEFAULT 0.0,
    attempts_count INTEGER NOT NULL DEFAULT 0,
    started_at TEXT,
    completed_at TEXT,
    updated_at TEXT NOT NULL,
    PRIMARY KEY (profile_id, lesson_id)
);

INSERT INTO lesson_progress_v7_new (
    profile_id, lesson_id, status, current_step, vocab_reviewed, grammar_reviewed,
    handwriting_passed_json, best_quiz_score, attempts_count, started_at, completed_at, updated_at
)
SELECT
    1, lesson_id, status, current_step, vocab_reviewed, grammar_reviewed,
    handwriting_passed_json, best_quiz_score, attempts_count, started_at, completed_at, updated_at
FROM lesson_progress;

DROP TABLE lesson_progress;
ALTER TABLE lesson_progress_v7_new RENAME TO lesson_progress;

CREATE INDEX IF NOT EXISTS idx_lesson_progress_profile ON lesson_progress(profile_id, status);

-- 5. Rebuild speech_attempts with profile_id
CREATE TABLE speech_attempts_v7_new (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    profile_id INTEGER NOT NULL DEFAULT 1 REFERENCES user_profiles(id) ON DELETE CASCADE,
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

INSERT INTO speech_attempts_v7_new (
    id, profile_id, target_type, entry_id, phrase_id, expected_text, expected_pinyin,
    recognized_text, recognized_pinyin, overall_score, segmental_score, tone_score,
    passed, syllable_details_json, attempted_at
)
SELECT
    id, 1, target_type, entry_id, phrase_id, expected_text, expected_pinyin,
    recognized_text, recognized_pinyin, overall_score, segmental_score, tone_score,
    passed, syllable_details_json, attempted_at
FROM speech_attempts;

DROP TABLE speech_attempts;
ALTER TABLE speech_attempts_v7_new RENAME TO speech_attempts;

CREATE INDEX IF NOT EXISTS idx_speech_attempts_entry ON speech_attempts(entry_id, attempted_at);
CREATE INDEX IF NOT EXISTS idx_speech_attempts_at ON speech_attempts(attempted_at);
CREATE INDEX IF NOT EXISTS idx_speech_attempts_profile_at ON speech_attempts(profile_id, attempted_at);
CREATE INDEX IF NOT EXISTS idx_speech_attempts_profile_entry ON speech_attempts(profile_id, entry_id, attempted_at);

-- 6. Rebuild speech_tone_references with profile_id while preserving speech_tone_reference_syllables FK
CREATE TABLE speech_tone_ref_syl_v7_tmp (
    id INTEGER PRIMARY KEY,
    reference_id INTEGER NOT NULL,
    syllable_index INTEGER NOT NULL,
    character TEXT NOT NULL,
    base_syllable TEXT NOT NULL,
    canonical_tone INTEGER NOT NULL,
    spoken_tone INTEGER NOT NULL,
    is_final INTEGER NOT NULL,
    prev_tone INTEGER NOT NULL DEFAULT 0,
    next_tone INTEGER NOT NULL DEFAULT 0,
    voiced INTEGER NOT NULL,
    contour_json TEXT NOT NULL,
    start_mean REAL NOT NULL,
    end_mean REAL NOT NULL,
    mean_chao REAL NOT NULL,
    min_chao REAL NOT NULL,
    max_chao REAL NOT NULL,
    slope REAL NOT NULL,
    dip REAL NOT NULL,
    min_pos_fraction REAL NOT NULL,
    baseline_detected_tone INTEGER,
    baseline_tone_score REAL NOT NULL
);

INSERT INTO speech_tone_ref_syl_v7_tmp (
    id, reference_id, syllable_index, character, base_syllable, canonical_tone,
    spoken_tone, is_final, prev_tone, next_tone, voiced, contour_json,
    start_mean, end_mean, mean_chao, min_chao, max_chao, slope, dip,
    min_pos_fraction, baseline_detected_tone, baseline_tone_score
)
SELECT
    id, reference_id, syllable_index, character, base_syllable, canonical_tone,
    spoken_tone, is_final, prev_tone, next_tone, voiced, contour_json,
    start_mean, end_mean, mean_chao, min_chao, max_chao, slope, dip,
    min_pos_fraction, baseline_detected_tone, baseline_tone_score
FROM speech_tone_reference_syllables;

DROP TABLE speech_tone_reference_syllables;

CREATE TABLE speech_tone_references_v7_new (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    profile_id INTEGER NOT NULL DEFAULT 1 REFERENCES user_profiles(id) ON DELETE CASCADE,
    speaker_label TEXT NOT NULL DEFAULT 'Native Reference',
    phrase_id INTEGER REFERENCES example_phrases(id) ON DELETE SET NULL,
    expected_text TEXT NOT NULL,
    normalized_text TEXT NOT NULL,
    expected_pinyin TEXT NOT NULL,
    spoken_expected_pinyin TEXT NOT NULL,
    recognized_text TEXT NOT NULL,
    syllable_count INTEGER NOT NULL,
    duration_seconds REAL NOT NULL,
    utterance_span_semitones REAL NOT NULL,
    baseline_tone_score REAL NOT NULL,
    enabled INTEGER NOT NULL DEFAULT 1,
    audio_wav BLOB,
    created_at TEXT NOT NULL
);

INSERT INTO speech_tone_references_v7_new (
    id, profile_id, speaker_label, phrase_id, expected_text, normalized_text,
    expected_pinyin, spoken_expected_pinyin, recognized_text, syllable_count,
    duration_seconds, utterance_span_semitones, baseline_tone_score, enabled,
    audio_wav, created_at
)
SELECT
    id, 1, speaker_label, phrase_id, expected_text, normalized_text,
    expected_pinyin, spoken_expected_pinyin, recognized_text, syllable_count,
    duration_seconds, utterance_span_semitones, baseline_tone_score, enabled,
    audio_wav, created_at
FROM speech_tone_references;

DROP TABLE speech_tone_references;
ALTER TABLE speech_tone_references_v7_new RENAME TO speech_tone_references;

CREATE INDEX IF NOT EXISTS idx_tone_ref_enabled ON speech_tone_references(enabled, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_tone_ref_profile_enabled ON speech_tone_references(profile_id, enabled, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_tone_ref_phrase ON speech_tone_references(phrase_id, enabled);
CREATE INDEX IF NOT EXISTS idx_tone_ref_norm_text ON speech_tone_references(normalized_text, enabled);

CREATE TABLE speech_tone_reference_syllables (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    reference_id INTEGER NOT NULL REFERENCES speech_tone_references(id) ON DELETE CASCADE,
    syllable_index INTEGER NOT NULL,
    character TEXT NOT NULL,
    base_syllable TEXT NOT NULL,
    canonical_tone INTEGER NOT NULL,
    spoken_tone INTEGER NOT NULL,
    is_final INTEGER NOT NULL,
    prev_tone INTEGER NOT NULL DEFAULT 0,
    next_tone INTEGER NOT NULL DEFAULT 0,
    voiced INTEGER NOT NULL,
    contour_json TEXT NOT NULL,
    start_mean REAL NOT NULL,
    end_mean REAL NOT NULL,
    mean_chao REAL NOT NULL,
    min_chao REAL NOT NULL,
    max_chao REAL NOT NULL,
    slope REAL NOT NULL,
    dip REAL NOT NULL,
    min_pos_fraction REAL NOT NULL,
    baseline_detected_tone INTEGER,
    baseline_tone_score REAL NOT NULL
);

INSERT INTO speech_tone_reference_syllables (
    id, reference_id, syllable_index, character, base_syllable, canonical_tone,
    spoken_tone, is_final, prev_tone, next_tone, voiced, contour_json,
    start_mean, end_mean, mean_chao, min_chao, max_chao, slope, dip,
    min_pos_fraction, baseline_detected_tone, baseline_tone_score
)
SELECT
    id, reference_id, syllable_index, character, base_syllable, canonical_tone,
    spoken_tone, is_final, prev_tone, next_tone, voiced, contour_json,
    start_mean, end_mean, mean_chao, min_chao, max_chao, slope, dip,
    min_pos_fraction, baseline_detected_tone, baseline_tone_score
FROM speech_tone_ref_syl_v7_tmp;

DROP TABLE speech_tone_ref_syl_v7_tmp;

CREATE INDEX IF NOT EXISTS idx_tone_ref_syl_ref ON speech_tone_reference_syllables(reference_id, syllable_index);
CREATE INDEX IF NOT EXISTS idx_tone_ref_syl_tone ON speech_tone_reference_syllables(spoken_tone, is_final, voiced);
