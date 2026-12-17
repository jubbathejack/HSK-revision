-- Timed Mock HSK Exam metadata columns on quiz_sessions and authoritative question storage.
ALTER TABLE quiz_sessions ADD COLUMN time_limit_seconds INTEGER;
ALTER TABLE quiz_sessions ADD COLUMN elapsed_seconds INTEGER;
ALTER TABLE quiz_sessions ADD COLUMN section_scores_json TEXT;

CREATE TABLE IF NOT EXISTS mock_exam_questions (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    session_id INTEGER NOT NULL REFERENCES quiz_sessions(id) ON DELETE CASCADE,
    question_index INTEGER NOT NULL,
    section TEXT NOT NULL,
    entry_id INTEGER NOT NULL REFERENCES hsk_entries(id) ON DELETE CASCADE,
    question_type TEXT NOT NULL,
    prompt_text TEXT NOT NULL,
    expected_answer TEXT NOT NULL,
    target_word TEXT,
    UNIQUE (session_id, question_index)
);

CREATE INDEX IF NOT EXISTS idx_mock_exam_questions_session
    ON mock_exam_questions(session_id, question_index);
