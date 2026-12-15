CREATE TABLE IF NOT EXISTS speech_tone_references (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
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

CREATE TABLE IF NOT EXISTS speech_tone_reference_syllables (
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

CREATE INDEX IF NOT EXISTS idx_tone_ref_enabled ON speech_tone_references(enabled, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_tone_ref_phrase ON speech_tone_references(phrase_id, enabled);
CREATE INDEX IF NOT EXISTS idx_tone_ref_norm_text ON speech_tone_references(normalized_text, enabled);
CREATE INDEX IF NOT EXISTS idx_tone_ref_syl_ref ON speech_tone_reference_syllables(reference_id, syllable_index);
CREATE INDEX IF NOT EXISTS idx_tone_ref_syl_tone ON speech_tone_reference_syllables(spoken_tone, is_final, voiced);
