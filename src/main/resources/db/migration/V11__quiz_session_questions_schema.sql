-- Authoritative per-session question storage for practice and lesson checkpoint quizzes,
-- plus speech attempt single-use tracking on quiz_answers.
CREATE TABLE IF NOT EXISTS quiz_session_questions (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    session_id INTEGER NOT NULL REFERENCES quiz_sessions(id) ON DELETE CASCADE,
    question_index INTEGER NOT NULL,
    entry_id INTEGER NOT NULL REFERENCES hsk_entries(id) ON DELETE CASCADE,
    question_type TEXT NOT NULL,
    prompt_text TEXT NOT NULL,
    target_character TEXT,
    UNIQUE (session_id, question_index)
);

ALTER TABLE quiz_answers ADD COLUMN speech_attempt_id INTEGER REFERENCES speech_attempts(id) ON DELETE SET NULL;

CREATE INDEX IF NOT EXISTS idx_quiz_answers_speech_attempt
    ON quiz_answers(speech_attempt_id);
