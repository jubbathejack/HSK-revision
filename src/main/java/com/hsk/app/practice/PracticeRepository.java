package com.hsk.app.practice;

import com.hsk.app.practice.PracticeModels.QuizQuestionDto;
import com.hsk.app.profile.ProfileContext;
import java.sql.PreparedStatement;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

/**
 * JDBC repository supporting practice quiz question generation, answer verification,
 * and quiz session persistence.
 */
@Repository
public class PracticeRepository {

    /**
     * JDBC template connected to SQLite.
     */
    private final JdbcTemplate jdbcTemplate;

    /**
     * Constructs the practice repository.
     *
     * @param jdbcTemplate JDBC template
     */
    public PracticeRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /**
     * Loads candidate HSK entries with primary readings for quiz generation.
     *
     * @param level HSK level filter ({@code 0} for all levels 1–9)
     * @param focusWeak whether to sort weak items first
     * @param limit max candidate rows
     * @return list of candidate entries
     */
    public List<QuizCandidate> findCandidates(int level, boolean focusWeak, int limit) {
        return findCandidates(level, focusWeak, false, limit);
    }

    /**
     * Loads candidate HSK entries with primary readings for quiz generation, optionally requiring an
     * indexed offline audio clip.
     *
     * @param level HSK level filter ({@code 0} for all levels 1–9)
     * @param focusWeak whether to sort weak items first
     * @param requireAudio whether to restrict candidates to readings with an {@code audio_clip_key}
     * @param limit max candidate rows
     * @return list of candidate entries
     */
    public List<QuizCandidate> findCandidates(int level, boolean focusWeak, boolean requireAudio, int limit) {
        StringBuilder sql = new StringBuilder(
                "SELECT e.id, e.simplified, e.hsk_level, r.pinyin_tone, r.pinyin_numbered, "
                        + "r.definition, r.audio_clip_key "
                        + "FROM hsk_entries e "
                        + "INNER JOIN hsk_entry_readings r ON r.entry_id = e.id AND r.is_primary = 1 "
                        + "LEFT JOIN srs_cards c ON c.entry_id = e.id AND c.profile_id = ? "
                        + "WHERE 1=1");
        List<Object> params = new ArrayList<>();
        params.add(ProfileContext.currentProfileId());
        if (level > 0) {
            sql.append(" AND e.hsk_level = ?");
            params.add(level);
        }
        if (requireAudio) {
            sql.append(" AND r.audio_clip_key IS NOT NULL");
        }
        sql.append(" GROUP BY e.id ");
        if (focusWeak) {
            sql.append("ORDER BY COALESCE(SUM(c.lapses), 0) DESC, RANDOM() LIMIT ?");
        } else {
            sql.append("ORDER BY RANDOM() LIMIT ?");
        }
        params.add(limit);

        return jdbcTemplate.query(
                sql.toString(),
                (rs, rowNum) -> new QuizCandidate(
                        rs.getLong("id"),
                        rs.getString("simplified"),
                        rs.getInt("hsk_level"),
                        rs.getString("pinyin_tone"),
                        rs.getString("pinyin_numbered"),
                        rs.getString("definition"),
                        rs.getString("audio_clip_key")),
                params.toArray());
    }

    /**
     * Checks whether a custom word list exists and belongs to the currently active learner profile.
     *
     * @param listId custom word list primary key
     * @return {@code true} if the word list exists for the active profile
     */
    public boolean wordListExistsForProfile(long listId) {
        Long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM word_lists WHERE id = ? AND profile_id = ?",
                Long.class,
                listId,
                ProfileContext.currentProfileId());
        return count != null && count > 0;
    }

    /**
     * Counts vocabulary entries tagged in a custom word list owned by the active learner profile.
     *
     * @param listId custom word list primary key
     * @return number of tagged entries in the word list
     */
    public long countEntriesInWordList(long listId) {
        Long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM word_list_items wli "
                        + "INNER JOIN word_lists wl ON wl.id = wli.list_id "
                        + "WHERE wl.id = ? AND wl.profile_id = ?",
                Long.class,
                listId,
                ProfileContext.currentProfileId());
        return count == null ? 0L : count;
    }

    /**
     * Loads candidate HSK entries belonging strictly to a custom word list owned by the active
     * learner profile.
     *
     * @param listId custom word list primary key
     * @param focusWeak whether to sort weak items with higher SRS lapses first
     * @param requireAudio whether to restrict candidates to readings with an {@code audio_clip_key}
     * @param limit max candidate rows
     * @return list of candidate entries from the specified word list
     */
    public List<QuizCandidate> findCandidatesForWordList(
            long listId,
            boolean focusWeak,
            boolean requireAudio,
            int limit) {
        long profileId = ProfileContext.currentProfileId();
        StringBuilder sql = new StringBuilder(
                "SELECT e.id, e.simplified, e.hsk_level, r.pinyin_tone, r.pinyin_numbered, "
                        + "r.definition, r.audio_clip_key "
                        + "FROM word_list_items wli "
                        + "INNER JOIN word_lists wl ON wl.id = wli.list_id "
                        + "INNER JOIN hsk_entries e ON e.id = wli.entry_id "
                        + "INNER JOIN hsk_entry_readings r ON r.entry_id = e.id AND r.is_primary = 1 "
                        + "LEFT JOIN srs_cards c ON c.entry_id = e.id AND c.profile_id = ? "
                        + "WHERE wl.id = ? AND wl.profile_id = ?");
        List<Object> params = new ArrayList<>();
        params.add(profileId);
        params.add(listId);
        params.add(profileId);
        if (requireAudio) {
            sql.append(" AND r.audio_clip_key IS NOT NULL");
        }
        sql.append(" GROUP BY e.id ");
        if (focusWeak) {
            sql.append("ORDER BY COALESCE(SUM(c.lapses), 0) DESC, RANDOM() LIMIT ?");
        } else {
            sql.append("ORDER BY RANDOM() LIMIT ?");
        }
        params.add(limit);

        return jdbcTemplate.query(
                sql.toString(),
                (rs, rowNum) -> new QuizCandidate(
                        rs.getLong("id"),
                        rs.getString("simplified"),
                        rs.getInt("hsk_level"),
                        rs.getString("pinyin_tone"),
                        rs.getString("pinyin_numbered"),
                        rs.getString("definition"),
                        rs.getString("audio_clip_key")),
                params.toArray());
    }

    /**
     * Finds same-length HSK homophone distractors sharing the target's base plain pinyin,
     * preferring exact-tone matches first.
     *
     * @param excludeId entry ID to exclude
     * @param pinyinPlain toneless plain pinyin
     * @param pinyinNumbered tone-numbered pinyin for exact-tone preference
     * @param charLength required simplified character count
     * @param limit maximum distractors to return
     * @return homophone distractor candidates
     */
    public List<QuizCandidate> findHomophoneDistractors(
            long excludeId,
            String pinyinPlain,
            String pinyinNumbered,
            int charLength,
            int limit) {
        if (pinyinPlain == null || pinyinPlain.isBlank() || charLength <= 0) {
            return List.of();
        }
        String numbered = pinyinNumbered == null ? "" : pinyinNumbered.trim();
        return jdbcTemplate.query(
                "SELECT e.id, e.simplified, e.hsk_level, r.pinyin_tone, r.pinyin_numbered, "
                        + "r.definition, r.audio_clip_key "
                        + "FROM hsk_entries e "
                        + "INNER JOIN hsk_entry_readings r ON r.entry_id = e.id AND r.is_primary = 1 "
                        + "WHERE e.id != ? AND LENGTH(e.simplified) = ? AND r.pinyin_plain = ? "
                        + "ORDER BY CASE WHEN r.pinyin_numbered = ? THEN 0 ELSE 1 END ASC, RANDOM() LIMIT ?",
                (rs, rowNum) -> new QuizCandidate(
                        rs.getLong("id"),
                        rs.getString("simplified"),
                        rs.getInt("hsk_level"),
                        rs.getString("pinyin_tone"),
                        rs.getString("pinyin_numbered"),
                        rs.getString("definition"),
                        rs.getString("audio_clip_key")),
                excludeId,
                charLength,
                pinyinPlain.trim(),
                numbered,
                limit);
    }

    /**
     * Loads candidate HSK entries that have at least one same-length homophone in {@code hsk_entries}.
     *
     * @param level HSK level filter ({@code 0} for all levels 1–9)
     * @param limit maximum candidates to return
     * @return homophone-bearing quiz candidates
     */
    public List<QuizCandidate> findCandidatesWithHomophones(int level, int limit) {
        StringBuilder sql = new StringBuilder(
                "SELECT e.id, e.simplified, e.hsk_level, r.pinyin_tone, r.pinyin_numbered, "
                        + "r.definition, r.audio_clip_key "
                        + "FROM hsk_entries e "
                        + "INNER JOIN hsk_entry_readings r ON r.entry_id = e.id AND r.is_primary = 1 "
                        + "WHERE EXISTS ("
                        + "  SELECT 1 FROM hsk_entries e2 "
                        + "  INNER JOIN hsk_entry_readings r2 ON r2.entry_id = e2.id AND r2.is_primary = 1 "
                        + "  WHERE e2.id != e.id AND LENGTH(e2.simplified) = LENGTH(e.simplified) "
                        + "  AND r2.pinyin_plain = r.pinyin_plain"
                        + ")");
        List<Object> params = new ArrayList<>();
        if (level > 0) {
            sql.append(" AND e.hsk_level = ?");
            params.add(level);
        }
        sql.append(" ORDER BY RANDOM() LIMIT ?");
        params.add(limit);

        return jdbcTemplate.query(
                sql.toString(),
                (rs, rowNum) -> new QuizCandidate(
                        rs.getLong("id"),
                        rs.getString("simplified"),
                        rs.getInt("hsk_level"),
                        rs.getString("pinyin_tone"),
                        rs.getString("pinyin_numbered"),
                        rs.getString("definition"),
                        rs.getString("audio_clip_key")),
                params.toArray());
    }

    /**
     * Loads candidate HSK entries matching an explicit collection of simplified Chinese forms.
     *
     * @param simplifiedList simplified Chinese words or characters
     * @param level optional HSK level filter ({@code 0} for all levels)
     * @return matching quiz candidates
     */
    public List<QuizCandidate> findCandidatesBySimplifiedList(Collection<String> simplifiedList, int level) {
        if (simplifiedList == null || simplifiedList.isEmpty()) {
            return List.of();
        }
        List<String> list = new ArrayList<>(simplifiedList);
        String placeholders = String.join(",", Collections.nCopies(list.size(), "?"));
        StringBuilder sql = new StringBuilder(
                "SELECT e.id, e.simplified, e.hsk_level, r.pinyin_tone, r.pinyin_numbered, "
                        + "r.definition, r.audio_clip_key "
                        + "FROM hsk_entries e "
                        + "INNER JOIN hsk_entry_readings r ON r.entry_id = e.id AND r.is_primary = 1 "
                        + "WHERE e.simplified IN (" + placeholders + ")");
        List<Object> params = new ArrayList<>(list);
        if (level > 0) {
            sql.append(" AND e.hsk_level = ?");
            params.add(level);
        }
        sql.append(" ORDER BY RANDOM()");
        return jdbcTemplate.query(
                sql.toString(),
                (rs, rowNum) -> new QuizCandidate(
                        rs.getLong("id"),
                        rs.getString("simplified"),
                        rs.getInt("hsk_level"),
                        rs.getString("pinyin_tone"),
                        rs.getString("pinyin_numbered"),
                        rs.getString("definition"),
                        rs.getString("audio_clip_key")),
                params.toArray());
    }

    /**
     * Loads 2-character HSK entries with primary readings for tone-pair and sandhi drill filtering.
     *
     * @param level HSK level filter ({@code 0} for all levels 1–9)
     * @param requireAudio whether to require an indexed offline audio clip
     * @return shuffled list of 2-character quiz candidates
     */
    public List<QuizCandidate> findTwoCharCandidates(int level, boolean requireAudio) {
        StringBuilder sql = new StringBuilder(
                "SELECT e.id, e.simplified, e.hsk_level, r.pinyin_tone, r.pinyin_numbered, "
                        + "r.definition, r.audio_clip_key "
                        + "FROM hsk_entries e "
                        + "INNER JOIN hsk_entry_readings r ON r.entry_id = e.id AND r.is_primary = 1 "
                        + "WHERE LENGTH(e.simplified) = 2");
        List<Object> params = new ArrayList<>();
        if (level > 0) {
            sql.append(" AND e.hsk_level = ?");
            params.add(level);
        }
        if (requireAudio) {
            sql.append(" AND r.audio_clip_key IS NOT NULL");
        }
        sql.append(" ORDER BY RANDOM()");
        return jdbcTemplate.query(
                sql.toString(),
                (rs, rowNum) -> new QuizCandidate(
                        rs.getLong("id"),
                        rs.getString("simplified"),
                        rs.getInt("hsk_level"),
                        rs.getString("pinyin_tone"),
                        rs.getString("pinyin_numbered"),
                        rs.getString("definition"),
                        rs.getString("audio_clip_key")),
                params.toArray());
    }

    /**
     * Loads candidate HSK entries with primary readings restricted to an explicit entry ID list.
     *
     * @param entryIds non-empty list of HSK entry IDs
     * @return matching candidate entries
     */
    public List<QuizCandidate> findCandidatesByIds(List<Long> entryIds) {
        if (entryIds == null || entryIds.isEmpty()) {
            return List.of();
        }
        String placeholders = String.join(",", Collections.nCopies(entryIds.size(), "?"));
        return jdbcTemplate.query(
                "SELECT e.id, e.simplified, e.hsk_level, r.pinyin_tone, r.pinyin_numbered, "
                        + "r.definition, r.audio_clip_key "
                        + "FROM hsk_entries e "
                        + "INNER JOIN hsk_entry_readings r ON r.entry_id = e.id AND r.is_primary = 1 "
                        + "WHERE e.id IN (" + placeholders + ") ORDER BY RANDOM()",
                (rs, rowNum) -> new QuizCandidate(
                        rs.getLong("id"),
                        rs.getString("simplified"),
                        rs.getInt("hsk_level"),
                        rs.getString("pinyin_tone"),
                        rs.getString("pinyin_numbered"),
                        rs.getString("definition"),
                        rs.getString("audio_clip_key")),
                entryIds.toArray());
    }

    /**
     * Loads a specific candidate entry by ID for server-side answer grading.
     *
     * @param entryId HSK entry ID
     * @return optional candidate projection
     */
    public Optional<QuizCandidate> findCandidateById(long entryId) {
        List<QuizCandidate> rows = jdbcTemplate.query(
                "SELECT e.id, e.simplified, e.hsk_level, r.pinyin_tone, r.pinyin_numbered, "
                        + "r.definition, r.audio_clip_key "
                        + "FROM hsk_entries e "
                        + "INNER JOIN hsk_entry_readings r ON r.entry_id = e.id AND r.is_primary = 1 "
                        + "WHERE e.id = ?",
                (rs, rowNum) -> new QuizCandidate(
                        rs.getLong("id"),
                        rs.getString("simplified"),
                        rs.getInt("hsk_level"),
                        rs.getString("pinyin_tone"),
                        rs.getString("pinyin_numbered"),
                        rs.getString("definition"),
                        rs.getString("audio_clip_key")),
                entryId);
        return rows.stream().findFirst();
    }

    /**
     * Loads random distractor entries distinct from {@code excludeId}.
     *
     * @param excludeId entry ID to exclude
     * @param level HSK level filter ({@code 0} for all)
     * @param limit number of distractors to return
     * @return distractor candidates
     */
    public List<QuizCandidate> findDistractors(long excludeId, int level, int limit) {
        StringBuilder sql = new StringBuilder(
                "SELECT e.id, e.simplified, e.hsk_level, r.pinyin_tone, r.pinyin_numbered, "
                        + "r.definition, r.audio_clip_key "
                        + "FROM hsk_entries e "
                        + "INNER JOIN hsk_entry_readings r ON r.entry_id = e.id AND r.is_primary = 1 "
                        + "WHERE e.id != ?");
        List<Object> params = new ArrayList<>();
        params.add(excludeId);
        if (level > 0) {
            sql.append(" AND e.hsk_level = ?");
            params.add(level);
        }
        sql.append(" ORDER BY RANDOM() LIMIT ?");
        params.add(limit);

        return jdbcTemplate.query(
                sql.toString(),
                (rs, rowNum) -> new QuizCandidate(
                        rs.getLong("id"),
                        rs.getString("simplified"),
                        rs.getInt("hsk_level"),
                        rs.getString("pinyin_tone"),
                        rs.getString("pinyin_numbered"),
                        rs.getString("definition"),
                        rs.getString("audio_clip_key")),
                params.toArray());
    }

    /**
     * Finds one example sentence containing the target entry's simplified word for cloze questions.
     *
     * @param entryId HSK entry ID
     * @return optional phrase text and translation
     */
    public Optional<ClozePhrase> findClozePhraseForEntry(long entryId) {
        List<ClozePhrase> rows = jdbcTemplate.query(
                "SELECT p.chinese_text, p.english_translation, p.audio_clip_key FROM example_phrases p "
                        + "INNER JOIN entry_phrases ep ON ep.phrase_id = p.id "
                        + "WHERE ep.entry_id = ? ORDER BY RANDOM() LIMIT 1",
                (rs, rowNum) -> new ClozePhrase(
                        rs.getString("chinese_text"),
                        rs.getString("english_translation"),
                        rs.getString("audio_clip_key")),
                entryId);
        return rows.stream().findFirst();
    }

    /**
     * Finds up to {@code limit} randomized example phrases linked to {@code entryId} that contain
     * stored segmentation tokens suitable for {@code sentence_reorder} questions.
     *
     * @param entryId HSK entry ID
     * @param limit maximum linked phrases to return
     * @return list of candidate reorder phrase projections
     */
    public List<ReorderPhrase> findReorderPhrasesForEntry(long entryId, int limit) {
        return jdbcTemplate.query(
                "SELECT ep.entry_id, p.chinese_text, p.english_translation, p.tokens_json, p.audio_clip_key "
                        + "FROM example_phrases p "
                        + "INNER JOIN entry_phrases ep ON ep.phrase_id = p.id "
                        + "WHERE ep.entry_id = ? "
                        + "AND p.tokens_json IS NOT NULL AND TRIM(p.tokens_json) != '' "
                        + "AND p.english_translation IS NOT NULL AND TRIM(p.english_translation) != '' "
                        + "ORDER BY RANDOM() LIMIT ?",
                (rs, rowNum) -> new ReorderPhrase(
                        rs.getLong("entry_id"),
                        rs.getString("chinese_text"),
                        rs.getString("english_translation"),
                        rs.getString("tokens_json"),
                        rs.getString("audio_clip_key")),
                entryId,
                Math.max(1, limit));
    }

    /**
     * Loads candidate example phrases with stored {@code tokens_json} filtered by optional HSK
     * level for dedicated {@code sentence_reorder} practice sessions.
     *
     * @param level HSK level filter ({@code 0} for all levels)
     * @param limit maximum candidate rows
     * @return list of reorder phrase projections
     */
    public List<ReorderPhrase> findReorderPhrasesByLevel(int level, int limit) {
        StringBuilder sql = new StringBuilder(
                "SELECT e.id AS entry_id, p.chinese_text, p.english_translation, p.tokens_json, p.audio_clip_key "
                        + "FROM example_phrases p "
                        + "INNER JOIN entry_phrases ep ON ep.phrase_id = p.id "
                        + "INNER JOIN hsk_entries e ON e.id = ep.entry_id "
                        + "WHERE p.tokens_json IS NOT NULL AND TRIM(p.tokens_json) != '' "
                        + "AND p.english_translation IS NOT NULL AND TRIM(p.english_translation) != ''");
        List<Object> params = new ArrayList<>();
        if (level > 0) {
            sql.append(" AND e.hsk_level = ?");
            params.add(level);
        }
        sql.append(" ORDER BY RANDOM() LIMIT ?");
        params.add(Math.max(1, limit));
        return jdbcTemplate.query(
                sql.toString(),
                (rs, rowNum) -> new ReorderPhrase(
                        rs.getLong("entry_id"),
                        rs.getString("chinese_text"),
                        rs.getString("english_translation"),
                        rs.getString("tokens_json"),
                        rs.getString("audio_clip_key")),
                params.toArray());
    }

    /**
     * Creates a new {@code quiz_sessions} record and returns its generated ID.
     *
     * @param levelFilter HSK level filter
     * @param quizMode quiz mode name
     * @param totalQuestions total generated questions
     * @return generated session ID
     */
    public long createSession(int levelFilter, String quizMode, int totalQuestions) {
        return createSession(levelFilter, quizMode, totalQuestions, null);
    }

    /**
     * Creates a new {@code quiz_sessions} record optionally linked to a lesson and returns its generated ID.
     *
     * @param levelFilter HSK level filter
     * @param quizMode quiz mode name
     * @param totalQuestions total generated questions
     * @param lessonId optional owning lesson ID, or {@code null} for standalone quizzes
     * @return generated session ID
     */
    public long createSession(int levelFilter, String quizMode, int totalQuestions, Long lessonId) {
        long profileId = ProfileContext.currentProfileId();
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO quiz_sessions "
                            + "(profile_id, hsk_level_filter, quiz_mode, total_questions, started_at, lesson_id) "
                            + "VALUES (?, ?, ?, ?, ?, ?)",
                    new String[]{"id"});
            ps.setLong(1, profileId);
            ps.setInt(2, levelFilter);
            ps.setString(3, quizMode);
            ps.setInt(4, totalQuestions);
            ps.setString(5, Instant.now().toString());
            if (lessonId == null) {
                ps.setNull(6, java.sql.Types.INTEGER);
            } else {
                ps.setLong(6, lessonId);
            }
            return ps;
        }, keyHolder);
        Number key = keyHolder.getKey();
        return key == null ? 0L : key.longValue();
    }

    /**
     * Checks whether a quiz session exists and belongs to a specific lesson.
     *
     * @param sessionId session ID
     * @param lessonId owning lesson ID
     * @return {@code true} if present and linked to {@code lessonId}
     */
    public boolean sessionBelongsToLesson(long sessionId, long lessonId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM quiz_sessions WHERE id = ? AND lesson_id = ? AND profile_id = ?",
                Integer.class,
                sessionId,
                lessonId,
                ProfileContext.currentProfileId());
        return count != null && count > 0;
    }

    /**
     * Checks whether a quiz session exists.
     *
     * @param sessionId session ID
     * @return {@code true} if present
     */
    public boolean sessionExists(long sessionId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM quiz_sessions "
                        + "WHERE id = ? AND profile_id = ? AND quiz_mode NOT LIKE 'mock_exam_hsk%'",
                Integer.class,
                sessionId,
                ProfileContext.currentProfileId());
        return count != null && count > 0;
    }

    /**
     * Loads metadata for a non-mock-exam quiz session owned by the active learner profile.
     *
     * @param sessionId quiz session ID
     * @return optional session metadata, empty if missing, cross-profile, or a mock exam session
     */
    public Optional<QuizSessionMeta> findSessionMeta(long sessionId) {
        List<QuizSessionMeta> rows = jdbcTemplate.query(
                "SELECT id, quiz_mode, total_questions, started_at, completed_at, lesson_id "
                        + "FROM quiz_sessions "
                        + "WHERE id = ? AND profile_id = ? AND quiz_mode NOT LIKE 'mock_exam_hsk%'",
                (rs, rowNum) -> {
                    long rawLessonId = rs.getLong("lesson_id");
                    Long lessonId = rs.wasNull() ? null : rawLessonId;
                    return new QuizSessionMeta(
                            rs.getLong("id"),
                            rs.getString("quiz_mode"),
                            rs.getInt("total_questions"),
                            parseInstantOrNull(rs.getString("started_at")),
                            parseInstantOrNull(rs.getString("completed_at")),
                            lessonId);
                },
                sessionId,
                ProfileContext.currentProfileId());
        return rows.stream().findFirst();
    }

    /**
     * Persists the authoritative ordered questions generated for a practice or lesson checkpoint quiz.
     *
     * @param sessionId owning quiz session ID
     * @param questions generated quiz questions
     */
    public void saveSessionQuestions(long sessionId, List<QuizQuestionDto> questions) {
        saveSessionQuestions(sessionId, questions, Collections.nCopies(questions.size(), null));
    }

    /**
     * Persists the authoritative ordered questions generated for a practice or lesson checkpoint quiz
     * along with optional authoritative {@code expected_answer} values (used by {@code sentence_reorder}).
     *
     * @param sessionId owning quiz session ID
     * @param questions generated quiz questions
     * @param expectedAnswers parallel list of nullable authoritative expected answers
     */
    public void saveSessionQuestions(
            long sessionId,
            List<QuizQuestionDto> questions,
            List<String> expectedAnswers) {
        for (int i = 0; i < questions.size(); i++) {
            QuizQuestionDto q = questions.get(i);
            String expected = expectedAnswers != null && i < expectedAnswers.size() ? expectedAnswers.get(i) : null;
            jdbcTemplate.update(
                    "INSERT INTO quiz_session_questions "
                            + "(session_id, question_index, entry_id, question_type, prompt_text, "
                            + "target_character, expected_answer) "
                            + "VALUES (?, ?, ?, ?, ?, ?, ?)",
                    sessionId,
                    i,
                    q.entryId(),
                    q.questionType(),
                    q.promptText(),
                    q.targetCharacter(),
                    expected);
        }
    }

    /**
     * Loads the stored authoritative questions for a quiz session in question order.
     *
     * @param sessionId quiz session ID
     * @return ordered list of stored questions
     */
    public List<StoredQuizQuestion> findSessionQuestions(long sessionId) {
        return jdbcTemplate.query(
                "SELECT question_index, entry_id, question_type, prompt_text, target_character, expected_answer "
                        + "FROM quiz_session_questions "
                        + "WHERE session_id = ? "
                        + "ORDER BY question_index ASC",
                (rs, rowNum) -> new StoredQuizQuestion(
                        rs.getInt("question_index"),
                        rs.getLong("entry_id"),
                        rs.getString("question_type"),
                        rs.getString("prompt_text"),
                        rs.getString("target_character"),
                        rs.getString("expected_answer")),
                sessionId);
    }

    /**
     * Checks whether a persisted speech evaluation attempt has already been consumed by a quiz answer.
     *
     * @param speechAttemptId speech attempt primary key
     * @return {@code true} if already linked to a row in {@code quiz_answers}
     */
    public boolean isSpeechAttemptAlreadyUsed(long speechAttemptId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM quiz_answers WHERE speech_attempt_id = ?",
                Integer.class,
                speechAttemptId);
        return count != null && count > 0;
    }

    /**
     * Records a graded quiz answer row without a linked speech attempt ID.
     *
     * @param sessionId quiz session ID
     * @param entryId entry ID
     * @param questionType question format
     * @param promptText question prompt
     * @param expectedAnswer expected answer
     * @param submittedAnswer submitted answer
     * @param correct whether correct
     */
    public void saveAnswer(
            long sessionId,
            long entryId,
            String questionType,
            String promptText,
            String expectedAnswer,
            String submittedAnswer,
            boolean correct) {
        saveAnswer(sessionId, entryId, questionType, promptText, expectedAnswer, submittedAnswer, correct, null);
    }

    /**
     * Records a graded quiz answer row, optionally linking a verified single-use speech attempt ID.
     *
     * @param sessionId quiz session ID
     * @param entryId entry ID
     * @param questionType question format
     * @param promptText question prompt
     * @param expectedAnswer expected answer
     * @param submittedAnswer submitted answer
     * @param correct whether correct
     * @param speechAttemptId optional verified speech attempt ID consumed by this answer
     */
    public void saveAnswer(
            long sessionId,
            long entryId,
            String questionType,
            String promptText,
            String expectedAnswer,
            String submittedAnswer,
            boolean correct,
            Long speechAttemptId) {
        jdbcTemplate.update(
                "INSERT INTO quiz_answers "
                        + "(session_id, entry_id, question_type, prompt_text, expected_answer, "
                        + "submitted_answer, is_correct, answered_at, speech_attempt_id) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                sessionId,
                entryId,
                questionType,
                promptText,
                expectedAnswer,
                submittedAnswer,
                correct ? 1 : 0,
                Instant.now().toString(),
                speechAttemptId);
    }

    /**
     * Marks a quiz session completed with its final correct count.
     *
     * @param sessionId quiz session ID
     * @param totalQuestions total questions graded
     * @param correctCount total correct answers
     */
    public void completeSession(long sessionId, int totalQuestions, int correctCount) {
        jdbcTemplate.update(
                "UPDATE quiz_sessions SET total_questions = ?, correct_count = ?, completed_at = ? "
                        + "WHERE id = ? AND profile_id = ?",
                totalQuestions,
                correctCount,
                Instant.now().toString(),
                sessionId,
                ProfileContext.currentProfileId());
    }

    /**
     * Parses a nullable ISO-8601 UTC timestamp string safely.
     *
     * @param raw timestamp string or {@code null}
     * @return parsed {@link Instant} or {@code null}
     */
    private Instant parseInstantOrNull(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Instant.parse(raw.trim());
        } catch (DateTimeParseException ex) {
            return null;
        }
    }

    /**
     * Metadata projection for a practice or lesson checkpoint quiz session.
     *
     * @param id session ID
     * @param quizMode quiz mode string
     * @param totalQuestions stored total question count
     * @param startedAt UTC start timestamp
     * @param completedAt UTC completion timestamp, or {@code null} while in progress
     * @param lessonId optional owning lesson ID
     */
    public record QuizSessionMeta(
            long id,
            String quizMode,
            int totalQuestions,
            Instant startedAt,
            Instant completedAt,
            Long lessonId) {
    }

    /**
     * Authoritative stored question projection from {@code quiz_session_questions}.
     *
     * @param questionIndex zero-based question index
     * @param entryId linked HSK entry ID
     * @param questionType authoritative question type
     * @param promptText authoritative prompt text
     * @param targetCharacter optional single target character for handwriting prompts
     * @param expectedAnswer optional authoritative expected answer (used by {@code sentence_reorder})
     */
    public record StoredQuizQuestion(
            int questionIndex,
            long entryId,
            String questionType,
            String promptText,
            String targetCharacter,
            String expectedAnswer) {

        /**
         * Backward-compatible constructor omitting {@code expectedAnswer}.
         *
         * @param questionIndex zero-based question index
         * @param entryId linked HSK entry ID
         * @param questionType authoritative question type
         * @param promptText authoritative prompt text
         * @param targetCharacter optional single target character for handwriting prompts
         */
        public StoredQuizQuestion(
                int questionIndex,
                long entryId,
                String questionType,
                String promptText,
                String targetCharacter) {
            this(questionIndex, entryId, questionType, promptText, targetCharacter, null);
        }
    }

    /**
     * Candidate vocabulary entry projection for quiz generation and grading.
     *
     * @param id entry ID
     * @param simplified simplified Chinese word
     * @param hskLevel HSK level
     * @param pinyinTone tone-marked pinyin
     * @param pinyinNumbered tone-numbered pinyin
     * @param definition primary English definition
     * @param audioClipKey deterministic offline audio clip key, or {@code null}
     */
    public record QuizCandidate(
            long id,
            String simplified,
            int hskLevel,
            String pinyinTone,
            String pinyinNumbered,
            String definition,
            String audioClipKey) {
    }

    /**
     * Sentence and English translation pair used for cloze questions.
     *
     * @param chineseText Simplified Chinese sentence
     * @param englishTranslation English translation
     * @param audioClipKey deterministic offline phrase clip key, or {@code null}
     */
    public record ClozePhrase(String chineseText, String englishTranslation, String audioClipKey) {
    }

    /**
     * Loads HSK entries that have at least one CC-CEDICT classifier ({@code CL:}) annotation,
     * aggregating all matching CC-CEDICT definition strings for unambiguous grading.
     *
     * @param level HSK level filter ({@code 0} for all levels, ignored when {@code listId} is set)
     * @param listId optional custom word list ID owned by the active learner profile
     * @param focusWeak whether to sort entries with SRS lapses first
     * @param limit maximum candidate rows to return
     * @return candidate measure-word noun projections
     */
    public List<MeasureWordCandidate> findMeasureWordCandidates(
            int level,
            Long listId,
            boolean focusWeak,
            int limit) {
        long profileId = ProfileContext.currentProfileId();
        StringBuilder sql = new StringBuilder(
                "SELECT e.id, e.simplified, e.hsk_level, r.pinyin_tone, r.definition, r.audio_clip_key, "
                        + "GROUP_CONCAT(c.definitions, ' || ') AS cedict_defs "
                        + "FROM hsk_entries e "
                        + "INNER JOIN hsk_entry_readings r ON r.entry_id = e.id AND r.is_primary = 1 "
                        + "INNER JOIN cedict_entries c ON c.simplified = e.simplified ");
        List<Object> params = new ArrayList<>();
        if (listId != null) {
            sql.append("INNER JOIN word_list_items wli ON wli.entry_id = e.id "
                    + "INNER JOIN word_lists wl ON wl.id = wli.list_id AND wl.id = ? AND wl.profile_id = ? ");
            params.add(listId);
            params.add(profileId);
        }
        sql.append("LEFT JOIN srs_cards s ON s.entry_id = e.id AND s.profile_id = ? ");
        params.add(profileId);
        sql.append("WHERE c.definitions LIKE '%CL:%'");
        if (listId == null && level > 0) {
            sql.append(" AND e.hsk_level = ?");
            params.add(level);
        }
        sql.append(" GROUP BY e.id ");
        if (focusWeak) {
            sql.append("ORDER BY COALESCE(SUM(s.lapses), 0) DESC, RANDOM() LIMIT ?");
        } else {
            sql.append("ORDER BY RANDOM() LIMIT ?");
        }
        params.add(Math.max(1, limit));

        return jdbcTemplate.query(
                sql.toString(),
                (rs, rowNum) -> new MeasureWordCandidate(
                        rs.getLong("id"),
                        rs.getString("simplified"),
                        rs.getInt("hsk_level"),
                        rs.getString("pinyin_tone"),
                        rs.getString("definition"),
                        rs.getString("audio_clip_key"),
                        rs.getString("cedict_defs")),
                params.toArray());
    }

    /**
     * Concatenates all CC-CEDICT definition strings for a simplified Chinese headword so grading
     * recognizes every documented valid classifier.
     *
     * @param simplified simplified Chinese headword
     * @return concatenated definitions string, or empty string when absent
     */
    public String findAllCedictDefinitionsForSimplified(String simplified) {
        if (simplified == null || simplified.isBlank()) {
            return "";
        }
        String defs = jdbcTemplate.queryForObject(
                "SELECT COALESCE(GROUP_CONCAT(definitions, ' || '), '') FROM cedict_entries WHERE simplified = ?",
                String.class,
                simplified.trim());
        return defs == null ? "" : defs;
    }

    /**
     * Loads all multi-character HSK compound words with primary tone-marked pinyin for building
     * the in-memory polyphone index.
     *
     * @return ordered list of compound word rows
     */
    public List<PolyphoneWordRow> findAllCompoundWordsForPolyphones() {
        return jdbcTemplate.query(
                "SELECT e.id, e.simplified, e.hsk_level, r.pinyin_tone, r.definition "
                        + "FROM hsk_entries e "
                        + "INNER JOIN hsk_entry_readings r ON r.entry_id = e.id AND r.is_primary = 1 "
                        + "WHERE LENGTH(e.simplified) >= 2 "
                        + "ORDER BY e.hsk_level ASC, e.source_order ASC",
                (rs, rowNum) -> new PolyphoneWordRow(
                        rs.getLong("id"),
                        rs.getString("simplified"),
                        rs.getInt("hsk_level"),
                        rs.getString("pinyin_tone"),
                        rs.getString("definition")));
    }

    /**
     * Loads all entry IDs belonging to a custom word list owned by the active learner profile.
     *
     * @param listId custom word list primary key
     * @return list of entry IDs in the word list
     */
    public List<Long> findWordListEntryIds(long listId) {
        return jdbcTemplate.queryForList(
                "SELECT wli.entry_id FROM word_list_items wli "
                        + "INNER JOIN word_lists wl ON wl.id = wli.list_id "
                        + "WHERE wl.id = ? AND wl.profile_id = ?",
                Long.class,
                listId,
                ProfileContext.currentProfileId());
    }

    /**
     * Loads entry IDs with recorded SRS lapses for the active learner profile ordered by lapse count.
     *
     * @param limit maximum entry IDs to return
     * @return list of weak entry IDs
     */
    public List<Long> findWeakEntryIds(int limit) {
        return jdbcTemplate.queryForList(
                "SELECT entry_id FROM srs_cards "
                        + "WHERE profile_id = ? AND lapses > 0 "
                        + "GROUP BY entry_id "
                        + "ORDER BY SUM(lapses) DESC LIMIT ?",
                Long.class,
                ProfileContext.currentProfileId(),
                Math.max(1, limit));
    }

    /**
     * Tokenized example sentence projection used for {@code sentence_reorder} questions.
     *
     * @param entryId linked HSK entry ID
     * @param chineseText full Simplified Chinese sentence
     * @param englishTranslation English translation prompt
     * @param tokensJson raw JSON array of segmented tokens
     * @param audioClipKey deterministic offline phrase clip key, or {@code null}
     */
    public record ReorderPhrase(
            long entryId,
            String chineseText,
            String englishTranslation,
            String tokensJson,
            String audioClipKey) {
    }

    /**
     * HSK noun candidate carrying aggregated CC-CEDICT definition text containing {@code CL:} tags.
     *
     * @param entryId HSK entry primary key
     * @param simplified simplified Chinese noun
     * @param hskLevel HSK level
     * @param pinyinTone primary tone-marked pinyin
     * @param definition primary English definition
     * @param audioClipKey deterministic offline audio clip key, or {@code null}
     * @param cedictDefinitions concatenated CC-CEDICT definitions containing {@code CL:} entries
     */
    public record MeasureWordCandidate(
            long entryId,
            String simplified,
            int hskLevel,
            String pinyinTone,
            String definition,
            String audioClipKey,
            String cedictDefinitions) {
    }

    /**
     * Compound word projection used to construct the polyphone reading index.
     *
     * @param entryId HSK entry primary key
     * @param simplified simplified Chinese compound word
     * @param hskLevel HSK level
     * @param pinyinTone primary tone-marked pinyin
     * @param definition primary English definition
     */
    public record PolyphoneWordRow(
            long entryId,
            String simplified,
            int hskLevel,
            String pinyinTone,
            String definition) {
    }
}
