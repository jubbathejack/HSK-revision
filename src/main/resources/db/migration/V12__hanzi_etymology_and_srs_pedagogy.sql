-- Make Me a Hanzi etymology and stroke-component matching metadata
ALTER TABLE hanzi_characters ADD COLUMN etymology_type TEXT;
ALTER TABLE hanzi_characters ADD COLUMN etymology_hint TEXT;
ALTER TABLE hanzi_characters ADD COLUMN etymology_phonetic TEXT;
ALTER TABLE hanzi_characters ADD COLUMN etymology_semantic TEXT;
ALTER TABLE hanzi_characters ADD COLUMN stroke_matches_json TEXT;

-- Automatic sibling-card burying preference (enabled by default)
ALTER TABLE user_settings ADD COLUMN bury_siblings INTEGER NOT NULL DEFAULT 1;

-- Authoritative expected answer storage for phrase-based practice questions (e.g. sentence_reorder)
ALTER TABLE quiz_session_questions ADD COLUMN expected_answer TEXT;
