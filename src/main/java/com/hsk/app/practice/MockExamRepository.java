package com.hsk.app.practice;

import com.hsk.app.profile.ProfileContext;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

/**
 * Profile-scoped JDBC repository supporting timed mock HSK exam candidate queries, authoritative
 * question persistence, and deferred exam completion updates.
 */
@Repository
public class MockExamRepository {

    /**
     * JDBC template connected to SQLite.
     */
    private final JdbcTemplate jdbcTemplate;

    /**
     * Constructs the mock exam repository.
     *
     * @param jdbcTemplate JDBC template
     */
    public MockExamRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /**
     * Loads randomized candidate entries for a specific HSK level, optionally requiring an indexed
     * offline audio clip.
     *
     * @param level HSK level ({@code 1..7})
     * @param requireAudio whether to require a non-null {@code audio_clip_key}
     * @param limit maximum candidates to return
     * @return candidate projections
     */
    public List<ExamCandidate> findCandidates(int level, boolean requireAudio, int limit) {
        StringBuilder sql = new StringBuilder(
                "SELECT e.id, e.simplified, e.hsk_level, r.pinyin_tone, r.pinyin_numbered, "
                        + "r.definition, r.audio_clip_key "
                        + "FROM hsk_entries e "
                        + "INNER JOIN hsk_entry_readings r ON r.entry_id = e.id AND r.is_primary = 1 "
                        + "WHERE e.hsk_level = ?");
        if (requireAudio) {
            sql.append(" AND r.audio_clip_key IS NOT NULL AND TRIM(r.audio_clip_key) != ''");
        }
        sql.append(" ORDER BY RANDOM() LIMIT ?");
        return jdbcTemplate.query(sql.toString(), this::mapCandidate, level, Math.max(1, limit));
    }

    /**
     * Loads randomized candidate entries for a specific HSK level that have at least one linked
     * example sentence in {@code entry_phrases}, suitable for sentence cloze questions.
     *
     * @param level HSK level ({@code 1..7})
     * @param limit maximum candidates to return
     * @return cloze-capable candidate projections
     */
    public List<ExamCandidate> findClozeCandidates(int level, int limit) {
        return jdbcTemplate.query(
                "SELECT e.id, e.simplified, e.hsk_level, r.pinyin_tone, r.pinyin_numbered, "
                        + "r.definition, r.audio_clip_key "
                        + "FROM hsk_entries e "
                        + "INNER JOIN hsk_entry_readings r ON r.entry_id = e.id AND r.is_primary = 1 "
                        + "WHERE e.hsk_level = ? "
                        + "AND EXISTS (SELECT 1 FROM entry_phrases ep WHERE ep.entry_id = e.id) "
                        + "ORDER BY RANDOM() LIMIT ?",
                this::mapCandidate,
                level,
                Math.max(1, limit));
    }

    /**
     * Loads randomized candidate entries for writing questions, preferring concise 1–2 character
     * words first before longer entries.
     *
     * @param level HSK level ({@code 1..7})
     * @param limit maximum candidates to return
     * @return writing candidate projections
     */
    public List<ExamCandidate> findWritingCandidates(int level, int limit) {
        return jdbcTemplate.query(
                "SELECT e.id, e.simplified, e.hsk_level, r.pinyin_tone, r.pinyin_numbered, "
                        + "r.definition, r.audio_clip_key "
                        + "FROM hsk_entries e "
                        + "INNER JOIN hsk_entry_readings r ON r.entry_id = e.id AND r.is_primary = 1 "
                        + "WHERE e.hsk_level = ? "
                        + "ORDER BY CASE WHEN LENGTH(e.simplified) <= 2 THEN 0 ELSE 1 END ASC, "
                        + "RANDOM() LIMIT ?",
                this::mapCandidate,
                level,
                Math.max(1, limit));
    }

    /**
     * Loads a single HSK entry candidate by ID.
     *
     * @param entryId HSK entry ID
     * @return optional candidate projection
     */
    public Optional<ExamCandidate> findCandidateById(long entryId) {
        List<ExamCandidate> rows = jdbcTemplate.query(
                "SELECT e.id, e.simplified, e.hsk_level, r.pinyin_tone, r.pinyin_numbered, "
                        + "r.definition, r.audio_clip_key "
                        + "FROM hsk_entries e "
                        + "INNER JOIN hsk_entry_readings r ON r.entry_id = e.id AND r.is_primary = 1 "
                        + "WHERE e.id = ?",
                this::mapCandidate,
                entryId);
        return rows.stream().findFirst();
    }

    /**
     * Loads random distractor entries at the target HSK level excluding {@code excludeId}.
     *
     * @param excludeId entry ID to exclude
     * @param level HSK level ({@code 1..7})
     * @param limit maximum distractors to return
     * @return distractor candidates
     */
    public List<ExamCandidate> findDistractors(long excludeId, int level, int limit) {
        return jdbcTemplate.query(
                "SELECT e.id, e.simplified, e.hsk_level, r.pinyin_tone, r.pinyin_numbered, "
                        + "r.definition, r.audio_clip_key "
                        + "FROM hsk_entries e "
                        + "INNER JOIN hsk_entry_readings r ON r.entry_id = e.id AND r.is_primary = 1 "
                        + "WHERE e.id != ? AND e.hsk_level = ? "
                        + "ORDER BY RANDOM() LIMIT ?",
                this::mapCandidate,
                excludeId,
                level,
                Math.max(1, limit));
    }

    /**
     * Loads random distractor entries at the target HSK level matching the target word's character
     * length first so cloze options do not leak length cues, falling back to same-level entries if
     * insufficient matches exist.
     *
     * @param excludeId entry ID to exclude
     * @param level HSK level ({@code 1..7})
     * @param charLength target simplified character length
     * @param limit maximum distractors to return
     * @return distractor candidates ordered with same-length matches first
     */
    public List<ExamCandidate> findSameLengthDistractors(long excludeId, int level, int charLength, int limit) {
        return jdbcTemplate.query(
                "SELECT e.id, e.simplified, e.hsk_level, r.pinyin_tone, r.pinyin_numbered, "
                        + "r.definition, r.audio_clip_key "
                        + "FROM hsk_entries e "
                        + "INNER JOIN hsk_entry_readings r ON r.entry_id = e.id AND r.is_primary = 1 "
                        + "WHERE e.id != ? AND e.hsk_level = ? "
                        + "ORDER BY CASE WHEN LENGTH(e.simplified) = ? THEN 0 ELSE 1 END ASC, "
                        + "RANDOM() LIMIT ?",
                this::mapCandidate,
                excludeId,
                level,
                Math.max(1, charLength),
                Math.max(1, limit));
    }

    /**
     * Finds one example phrase linked to {@code entryId} whose Chinese text contains the entry's
     * simplified form.
     *
     * @param entryId HSK entry ID
     * @param simplified simplified Chinese word to locate in the sentence
     * @return optional phrase projection
     */
    public Optional<ExamClozePhrase> findClozePhraseForEntry(long entryId, String simplified) {
        List<ExamClozePhrase> rows = jdbcTemplate.query(
                "SELECT p.chinese_text, p.english_translation, p.audio_clip_key "
                        + "FROM example_phrases p "
                        + "INNER JOIN entry_phrases ep ON ep.phrase_id = p.id "
                        + "WHERE ep.entry_id = ? AND instr(p.chinese_text, ?) > 0 "
                        + "ORDER BY RANDOM() LIMIT 1",
                (rs, rowNum) -> new ExamClozePhrase(
                        rs.getString("chinese_text"),
                        rs.getString("english_translation"),
                        rs.getString("audio_clip_key")),
                entryId,
                simplified);
        return rows.stream().findFirst();
    }

    /**
     * Checks whether stroke geometry exists in {@code hanzi_characters} for every character in the
     * supplied list.
     *
     * @param characters ordered single-character strings
     * @return {@code true} if {@code characters} is non-empty and all characters have stroke data
     */
    public boolean hasStrokeDataForAll(List<String> characters) {
        if (characters == null || characters.isEmpty()) {
            return false;
        }
        List<String> distinct = new ArrayList<>(characters.stream().distinct().toList());
        String placeholders = String.join(",", java.util.Collections.nCopies(distinct.size(), "?"));
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM hanzi_characters WHERE char_utf8 IN (" + placeholders + ")",
                Integer.class,
                distinct.toArray());
        return count != null && count == distinct.size();
    }

    /**
     * Inserts a new mock exam {@code quiz_sessions} record scoped to the active learner profile.
     *
     * @param hskLevel HSK level ({@code 1..7})
     * @param totalQuestions total generated questions
     * @param timeLimitSeconds configured time limit in seconds
     * @param startedAt UTC start timestamp
     * @return generated {@code quiz_sessions.id}
     */
    public long createMockExamSession(int hskLevel, int totalQuestions, int timeLimitSeconds, Instant startedAt) {
        long profileId = ProfileContext.currentProfileId();
        String quizMode = "mock_exam_hsk" + hskLevel;
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO quiz_sessions "
                            + "(profile_id, hsk_level_filter, quiz_mode, total_questions, "
                            + "started_at, time_limit_seconds) "
                            + "VALUES (?, ?, ?, ?, ?, ?)",
                    new String[]{"id"});
            ps.setLong(1, profileId);
            ps.setInt(2, hskLevel);
            ps.setString(3, quizMode);
            ps.setInt(4, totalQuestions);
            ps.setString(5, startedAt.toString());
            ps.setInt(6, timeLimitSeconds);
            return ps;
        }, keyHolder);
        Number key = keyHolder.getKey();
        return key == null ? 0L : key.longValue();
    }

    /**
     * Batch-persists authoritative generated exam questions for tamper-resistant deferred grading.
     *
     * @param sessionId owning mock exam session ID
     * @param questions ordered list of stored question definitions
     */
    public void saveExamQuestions(long sessionId, List<StoredExamQuestion> questions) {
        if (questions.isEmpty()) {
            return;
        }
        jdbcTemplate.batchUpdate(
                "INSERT INTO mock_exam_questions "
                        + "(session_id, question_index, section, entry_id, question_type, "
                        + "prompt_text, expected_answer, target_word) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                new BatchPreparedStatementSetter() {
                    @Override
                    public void setValues(PreparedStatement ps, int i) throws SQLException {
                        StoredExamQuestion q = questions.get(i);
                        ps.setLong(1, sessionId);
                        ps.setInt(2, q.questionIndex());
                        ps.setString(3, q.section());
                        ps.setLong(4, q.entryId());
                        ps.setString(5, q.questionType());
                        ps.setString(6, q.promptText());
                        ps.setString(7, q.expectedAnswer());
                        if (q.targetWord() == null) {
                            ps.setNull(8, Types.VARCHAR);
                        } else {
                            ps.setString(8, q.targetWord());
                        }
                    }

                    @Override
                    public int getBatchSize() {
                        return questions.size();
                    }
                });
    }

    /**
     * Loads a mock exam session header scoped strictly to the active learner profile.
     *
     * @param sessionId mock exam session ID
     * @return optional session header if owned by the active profile and created as a mock exam
     */
    public Optional<MockExamSessionHeader> findMockExamSession(long sessionId) {
        List<MockExamSessionHeader> rows = jdbcTemplate.query(
                "SELECT id, hsk_level_filter, total_questions, time_limit_seconds, started_at, completed_at "
                        + "FROM quiz_sessions "
                        + "WHERE id = ? AND profile_id = ? AND quiz_mode LIKE 'mock_exam_hsk%'",
                (rs, rowNum) -> {
                    int rawLimit = rs.getInt("time_limit_seconds");
                    int limit = rs.wasNull() ? 900 : rawLimit;
                    return new MockExamSessionHeader(
                            rs.getLong("id"),
                            rs.getInt("hsk_level_filter"),
                            rs.getInt("total_questions"),
                            limit,
                            rs.getString("started_at"),
                            rs.getString("completed_at"));
                },
                sessionId,
                ProfileContext.currentProfileId());
        return rows.stream().findFirst();
    }

    /**
     * Loads all authoritative stored questions for a mock exam session in question-index order.
     *
     * @param sessionId mock exam session ID
     * @return ordered list of stored exam questions
     */
    public List<StoredExamQuestion> findStoredQuestions(long sessionId) {
        return jdbcTemplate.query(
                "SELECT question_index, section, entry_id, question_type, prompt_text, "
                        + "expected_answer, target_word "
                        + "FROM mock_exam_questions WHERE session_id = ? ORDER BY question_index ASC",
                (rs, rowNum) -> new StoredExamQuestion(
                        rs.getInt("question_index"),
                        rs.getString("section"),
                        rs.getLong("entry_id"),
                        rs.getString("question_type"),
                        rs.getString("prompt_text"),
                        rs.getString("expected_answer"),
                        rs.getString("target_word")),
                sessionId);
    }

    /**
     * Inserts one graded answer row into {@code quiz_answers}.
     *
     * @param sessionId mock exam session ID
     * @param entryId HSK entry ID
     * @param questionType concrete question type
     * @param promptText question prompt
     * @param expectedAnswer canonical expected answer
     * @param submittedAnswer learner submitted answer (or {@code "(unanswered)"})
     * @param correct whether graded correct
     */
    public void saveAnswer(
            long sessionId,
            long entryId,
            String questionType,
            String promptText,
            String expectedAnswer,
            String submittedAnswer,
            boolean correct) {
        jdbcTemplate.update(
                "INSERT INTO quiz_answers "
                        + "(session_id, entry_id, question_type, prompt_text, expected_answer, "
                        + "submitted_answer, is_correct, answered_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                sessionId,
                entryId,
                questionType,
                promptText,
                expectedAnswer,
                submittedAnswer,
                correct ? 1 : 0,
                Instant.now().toString());
    }

    /**
     * Marks a mock exam {@code quiz_sessions} record completed with its final score, elapsed time,
     * and serialized section score breakdown.
     *
     * @param sessionId mock exam session ID
     * @param totalQuestions total exam questions graded
     * @param correctCount total questions answered correctly
     * @param elapsedSeconds recorded elapsed time in seconds
     * @param sectionScoresJson serialized JSON array of section scores
     */
    public void completeMockExamSession(
            long sessionId,
            int totalQuestions,
            int correctCount,
            int elapsedSeconds,
            String sectionScoresJson) {
        jdbcTemplate.update(
                "UPDATE quiz_sessions "
                        + "SET total_questions = ?, correct_count = ?, completed_at = ?, "
                        + "elapsed_seconds = ?, section_scores_json = ? "
                        + "WHERE id = ? AND profile_id = ?",
                totalQuestions,
                correctCount,
                Instant.now().toString(),
                elapsedSeconds,
                sectionScoresJson,
                sessionId,
                ProfileContext.currentProfileId());
    }

    /**
     * Maps a JDBC result-set row into an {@link ExamCandidate}.
     *
     * @param rs active result set
     * @param rowNum row index
     * @return mapped candidate projection
     * @throws SQLException if column extraction fails
     */
    private ExamCandidate mapCandidate(java.sql.ResultSet rs, int rowNum) throws SQLException {
        return new ExamCandidate(
                rs.getLong("id"),
                rs.getString("simplified"),
                rs.getInt("hsk_level"),
                rs.getString("pinyin_tone"),
                rs.getString("pinyin_numbered"),
                rs.getString("definition"),
                rs.getString("audio_clip_key"));
    }

    /**
     * Candidate vocabulary entry projection for mock exam question building and grading.
     *
     * @param id HSK entry ID
     * @param simplified simplified Chinese word
     * @param hskLevel HSK level ({@code 1..7})
     * @param pinyinTone tone-marked pinyin
     * @param pinyinNumbered tone-numbered pinyin
     * @param definition primary English definition
     * @param audioClipKey offline audio clip key, or {@code null}
     */
    public record ExamCandidate(
            long id,
            String simplified,
            int hskLevel,
            String pinyinTone,
            String pinyinNumbered,
            String definition,
            String audioClipKey) {
    }

    /**
     * Example sentence projection used to build cloze questions.
     *
     * @param chineseText Simplified Chinese sentence
     * @param englishTranslation English translation
     * @param audioClipKey optional offline phrase audio clip key
     */
    public record ExamClozePhrase(String chineseText, String englishTranslation, String audioClipKey) {
    }

    /**
     * Persisted mock exam session header metadata.
     *
     * @param sessionId {@code quiz_sessions.id}
     * @param hskLevel HSK level tested
     * @param totalQuestions total generated questions
     * @param timeLimitSeconds configured countdown limit in seconds
     * @param startedAt ISO-8601 UTC start timestamp
     * @param completedAt completion timestamp if already submitted, otherwise {@code null}
     */
    public record MockExamSessionHeader(
            long sessionId,
            int hskLevel,
            int totalQuestions,
            int timeLimitSeconds,
            String startedAt,
            String completedAt) {

        /**
         * Backward-compatible constructor omitting {@code startedAt}.
         *
         * @param sessionId {@code quiz_sessions.id}
         * @param hskLevel HSK level tested
         * @param totalQuestions total generated questions
         * @param timeLimitSeconds configured countdown limit in seconds
         * @param completedAt completion timestamp if already submitted, otherwise {@code null}
         */
        public MockExamSessionHeader(
                long sessionId,
                int hskLevel,
                int totalQuestions,
                int timeLimitSeconds,
                String completedAt) {
            this(sessionId, hskLevel, totalQuestions, timeLimitSeconds, null, completedAt);
        }
    }

    /**
     * Authoritative stored mock exam question definition persisted in {@code mock_exam_questions}.
     *
     * @param questionIndex zero-based question index
     * @param section section key
     * @param entryId HSK entry ID
     * @param questionType concrete question type
     * @param promptText prompt shown to the learner
     * @param expectedAnswer canonical expected answer
     * @param targetWord full simplified Chinese word for writing questions, or {@code null}
     */
    public record StoredExamQuestion(
            int questionIndex,
            String section,
            long entryId,
            String questionType,
            String promptText,
            String expectedAnswer,
            String targetWord) {
    }
}
