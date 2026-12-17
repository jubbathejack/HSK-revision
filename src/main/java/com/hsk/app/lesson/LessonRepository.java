package com.hsk.app.lesson;

import com.hsk.app.audio.AudioKeyGenerator;
import com.hsk.app.audio.AudioRepository;
import com.hsk.app.dictionary.DictionaryModels.HskEntrySummary;
import com.hsk.app.dictionary.DictionaryModels.PhraseDto;
import com.hsk.app.dictionary.DictionaryRepository;
import com.hsk.app.lesson.LessonModels.GrammarExampleDto;
import com.hsk.app.lesson.LessonModels.GrammarNoteDto;
import com.hsk.app.lesson.LessonModels.LessonCharacterDto;
import com.hsk.app.lesson.LessonModels.LessonProgressDto;
import com.hsk.app.lesson.LessonModels.LessonSummaryDto;
import com.hsk.app.profile.ProfileContext;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * JDBC repository for loading HSK 3.0 lessons, linked vocabulary, characters, phrases,
 * and persisting per-lesson learner progress.
 */
@Repository
public class LessonRepository {

    /**
     * JDBC template connected to SQLite.
     */
    private final JdbcTemplate jdbcTemplate;

    /**
     * Jackson mapper for decoding JSON arrays stored in lesson tables.
     */
    private final ObjectMapper objectMapper;

    /**
     * Dictionary repository reused to hydrate lesson vocabulary entries.
     */
    private final DictionaryRepository dictionaryRepository;

    /**
     * Audio repository used to resolve available grammar example clip keys.
     */
    private final AudioRepository audioRepository;

    /**
     * Constructs the lesson repository.
     *
     * @param jdbcTemplate JDBC template
     * @param objectMapper Jackson JSON object mapper
     * @param dictionaryRepository dictionary repository
     * @param audioRepository audio repository
     */
    public LessonRepository(
            JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper,
            DictionaryRepository dictionaryRepository,
            AudioRepository audioRepository) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
        this.dictionaryRepository = dictionaryRepository;
        this.audioRepository = audioRepository;
    }

    /**
     * Lists ordered lesson summaries optionally filtered by HSK level.
     *
     * @param level HSK level filter ({@code 0} for all levels 1–9)
     * @return ordered list of lesson summaries with progress snapshots
     */
    public List<LessonSummaryDto> findSummaries(int level) {
        StringBuilder sql = new StringBuilder(
                "SELECT l.id, l.slug, l.hsk_level, l.lesson_number, l.title, l.summary, l.estimated_minutes, "
                        + "(SELECT COUNT(*) FROM lesson_entries le WHERE le.lesson_id = l.id) AS word_count, "
                        + "(SELECT COUNT(*) FROM lesson_characters lc WHERE lc.lesson_id = l.id "
                        + "  AND lc.is_new_in_lesson = 1) AS new_char_count, "
                        + "COALESCE(p.status, 'not_started') AS status, "
                        + "COALESCE(p.current_step, 0) AS current_step, "
                        + "COALESCE(p.vocab_reviewed, 0) AS vocab_reviewed, "
                        + "COALESCE(p.grammar_reviewed, 0) AS grammar_reviewed, "
                        + "COALESCE(p.handwriting_passed_json, '[]') AS handwriting_passed_json, "
                        + "COALESCE(p.best_quiz_score, 0.0) AS best_quiz_score, "
                        + "COALESCE(p.attempts_count, 0) AS attempts_count, "
                        + "p.completed_at "
                        + "FROM lessons l "
                        + "LEFT JOIN lesson_progress p ON p.lesson_id = l.id AND p.profile_id = ? "
                        + "WHERE 1=1");
        List<Object> params = new ArrayList<>();
        params.add(ProfileContext.currentProfileId());
        if (level > 0) {
            sql.append(" AND l.hsk_level = ?");
            params.add(level);
        }
        sql.append(" ORDER BY l.hsk_level ASC, l.lesson_number ASC");

        return jdbcTemplate.query(sql.toString(), (rs, rowNum) -> {
            LessonProgressDto progress = mapProgressColumns(rs);
            return new LessonSummaryDto(
                    rs.getLong("id"),
                    rs.getString("slug"),
                    rs.getInt("hsk_level"),
                    rs.getInt("lesson_number"),
                    rs.getString("title"),
                    rs.getString("summary"),
                    rs.getInt("estimated_minutes"),
                    rs.getInt("word_count"),
                    rs.getInt("new_char_count"),
                    progress);
        }, params.toArray());
    }

    /**
     * Loads header metadata, objectives, and grammar notes for a single lesson.
     *
     * @param lessonId lesson primary key
     * @return optional lesson header metadata
     */
    public Optional<LessonHeader> findLessonHeader(long lessonId) {
        List<LessonHeader> rows = jdbcTemplate.query(
                "SELECT id, slug, hsk_level, lesson_number, title, summary, "
                        + "objectives_json, grammar_notes_json, estimated_minutes "
                        + "FROM lessons WHERE id = ?",
                (rs, rowNum) -> {
                    List<String> objectives = objectMapper.readValue(
                            rs.getString("objectives_json"), new TypeReference<>() {
                            });
                    List<GrammarNoteDto> grammarNotes = objectMapper.readValue(
                            rs.getString("grammar_notes_json"), new TypeReference<>() {
                            });
                    return new LessonHeader(
                            rs.getLong("id"),
                            rs.getString("slug"),
                            rs.getInt("hsk_level"),
                            rs.getInt("lesson_number"),
                            rs.getString("title"),
                            rs.getString("summary"),
                            rs.getInt("estimated_minutes"),
                            objectives,
                            grammarNotes);
                },
                lessonId);
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        LessonHeader raw = rows.get(0);
        return Optional.of(new LessonHeader(
                raw.id(),
                raw.slug(),
                raw.hskLevel(),
                raw.lessonNumber(),
                raw.title(),
                raw.summary(),
                raw.estimatedMinutes(),
                raw.objectives(),
                hydrateGrammarAudio(raw.grammarNotes())));
    }

    /**
     * Returns ordered HSK entry IDs belonging to a lesson.
     *
     * @param lessonId lesson primary key
     * @return ordered list of {@code hsk_entries.id}
     */
    public List<Long> findLessonEntryIds(long lessonId) {
        return jdbcTemplate.queryForList(
                "SELECT entry_id FROM lesson_entries WHERE lesson_id = ? ORDER BY display_order ASC",
                Long.class,
                lessonId);
    }

    /**
     * Loads hydrated vocabulary entries for a lesson in curriculum order.
     *
     * @param lessonId lesson primary key
     * @return ordered list of hydrated HSK entry summaries
     */
    public List<HskEntrySummary> findLessonEntries(long lessonId) {
        List<Long> ids = findLessonEntryIds(lessonId);
        return dictionaryRepository.findHskByIdsOrdered(ids);
    }

    /**
     * Loads characters appearing in a lesson along with stroke counts and pass flags.
     *
     * @param lessonId lesson primary key
     * @param passedChars set of characters already passed in this lesson's handwriting drill
     * @return ordered list of {@link LessonCharacterDto}
     */
    public List<LessonCharacterDto> findLessonCharacters(long lessonId, Set<String> passedChars) {
        return jdbcTemplate.query(
                "SELECT lc.char_utf8, lc.is_new_in_lesson, hc.stroke_count, hc.radical, hc.decomposition "
                        + "FROM lesson_characters lc "
                        + "INNER JOIN hanzi_characters hc ON hc.char_utf8 = lc.char_utf8 "
                        + "WHERE lc.lesson_id = ? "
                        + "ORDER BY lc.is_new_in_lesson DESC, lc.display_order ASC",
                (rs, rowNum) -> {
                    String ch = rs.getString("char_utf8");
                    return new LessonCharacterDto(
                            ch,
                            rs.getInt("stroke_count"),
                            rs.getString("radical"),
                            rs.getString("decomposition"),
                            rs.getInt("is_new_in_lesson") == 1,
                            passedChars.contains(ch));
                },
                lessonId);
    }

    /**
     * Checks whether a single CJK character belongs to a lesson's character list.
     *
     * @param lessonId lesson primary key
     * @param charUtf8 single UTF-8 CJK character
     * @return {@code true} if the character is part of the lesson
     */
    public boolean isCharacterInLesson(long lessonId, String charUtf8) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM lesson_characters WHERE lesson_id = ? AND char_utf8 = ?",
                Integer.class,
                lessonId,
                charUtf8);
        return count != null && count > 0;
    }

    /**
     * Loads contextual example phrases linked to a lesson.
     *
     * @param lessonId lesson primary key
     * @return ordered list of example phrases
     */
    public List<PhraseDto> findLessonPhrases(long lessonId) {
        return jdbcTemplate.query(
                "SELECT p.id, p.hsk_level, p.chinese_text, p.pinyin_tone, p.english_translation, "
                        + "p.tokens_json, p.audio_clip_key "
                        + "FROM example_phrases p "
                        + "INNER JOIN lesson_phrases lp ON lp.phrase_id = p.id "
                        + "WHERE lp.lesson_id = ? ORDER BY lp.display_order ASC",
                (rs, rowNum) -> {
                    List<String> tokens = objectMapper.readValue(
                            rs.getString("tokens_json"), new TypeReference<>() {
                            });
                    return new PhraseDto(
                            rs.getLong("id"),
                            rs.getInt("hsk_level"),
                            rs.getString("chinese_text"),
                            rs.getString("pinyin_tone"),
                            rs.getString("english_translation"),
                            tokens,
                            rs.getString("audio_clip_key"));
                },
                lessonId);
    }

    /**
     * Loads learner progress for a lesson, returning default {@code not_started} state when absent.
     *
     * @param lessonId lesson primary key
     * @return current {@link LessonProgressDto}
     */
    public LessonProgressDto findProgress(long lessonId) {
        List<LessonProgressDto> rows = jdbcTemplate.query(
                "SELECT status, current_step, vocab_reviewed, grammar_reviewed, "
                        + "handwriting_passed_json, best_quiz_score, attempts_count, completed_at "
                        + "FROM lesson_progress WHERE profile_id = ? AND lesson_id = ?",
                (rs, rowNum) -> mapProgressColumns(rs),
                ProfileContext.currentProfileId(),
                lessonId);
        if (rows.isEmpty()) {
            return new LessonProgressDto("not_started", 0, false, false, List.of(), 0.0, 0, null);
        }
        return rows.get(0);
    }

    /**
     * Upserts incremental step progress and passed handwriting characters for a lesson.
     *
     * @param lessonId lesson primary key
     * @param status updated status
     * @param currentStep step index {@code 0..4}
     * @param vocabReviewed vocabulary review flag
     * @param grammarReviewed grammar review flag
     * @param passedChars deduplicated passed handwriting characters
     * @param now current UTC timestamp
     */
    public void upsertStepProgress(
            long lessonId,
            String status,
            int currentStep,
            boolean vocabReviewed,
            boolean grammarReviewed,
            Set<String> passedChars,
            Instant now) {
        String passedJson = objectMapper.writeValueAsString(new ArrayList<>(passedChars));
        String nowStr = now.toString();
        jdbcTemplate.update(
                "INSERT INTO lesson_progress "
                        + "(profile_id, lesson_id, status, current_step, vocab_reviewed, grammar_reviewed, "
                        + "handwriting_passed_json, started_at, updated_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?) "
                        + "ON CONFLICT(profile_id, lesson_id) DO UPDATE SET "
                        + "status = excluded.status, "
                        + "current_step = excluded.current_step, "
                        + "vocab_reviewed = excluded.vocab_reviewed, "
                        + "grammar_reviewed = excluded.grammar_reviewed, "
                        + "handwriting_passed_json = excluded.handwriting_passed_json, "
                        + "started_at = COALESCE(lesson_progress.started_at, excluded.started_at), "
                        + "updated_at = excluded.updated_at",
                ProfileContext.currentProfileId(),
                lessonId,
                status,
                currentStep,
                vocabReviewed ? 1 : 0,
                grammarReviewed ? 1 : 0,
                passedJson,
                nowStr,
                nowStr);
    }

    /**
     * Records a checkpoint quiz attempt and updates best score and completion status.
     *
     * @param lessonId lesson primary key
     * @param score score fraction in {@code [0.0, 1.0]}
     * @param passed {@code true} if the score met the completion threshold
     * @param now current UTC timestamp
     */
    public void recordCheckpointOutcome(long lessonId, double score, boolean passed, Instant now) {
        String nowStr = now.toString();
        String initialStatus = passed ? "completed" : "in_progress";
        String completedAt = passed ? nowStr : null;
        jdbcTemplate.update(
                "INSERT INTO lesson_progress "
                        + "(profile_id, lesson_id, status, current_step, best_quiz_score, attempts_count, "
                        + "started_at, completed_at, updated_at) "
                        + "VALUES (?, ?, ?, 4, ?, 1, ?, ?, ?) "
                        + "ON CONFLICT(profile_id, lesson_id) DO UPDATE SET "
                        + "status = CASE WHEN lesson_progress.status = 'completed' OR excluded.status = 'completed' "
                        + "  THEN 'completed' ELSE 'in_progress' END, "
                        + "current_step = 4, "
                        + "best_quiz_score = MAX(lesson_progress.best_quiz_score, excluded.best_quiz_score), "
                        + "attempts_count = lesson_progress.attempts_count + 1, "
                        + "started_at = COALESCE(lesson_progress.started_at, excluded.started_at), "
                        + "completed_at = COALESCE(lesson_progress.completed_at, excluded.completed_at), "
                        + "updated_at = excluded.updated_at",
                ProfileContext.currentProfileId(),
                lessonId,
                initialStatus,
                score,
                nowStr,
                completedAt,
                nowStr);
    }

    /**
     * Populates {@code audioClipKey} on each lesson grammar example whose deterministic key exists in
     * {@code audio_clips}.
     *
     * @param notes deserialized grammar note DTOs
     * @return grammar notes with resolved {@code audioClipKey} fields
     */
    private List<GrammarNoteDto> hydrateGrammarAudio(List<GrammarNoteDto> notes) {
        if (notes == null || notes.isEmpty()) {
            return List.of();
        }
        List<String> candidateKeys = new ArrayList<>();
        for (GrammarNoteDto note : notes) {
            if (note.examples() == null) {
                continue;
            }
            for (GrammarExampleDto ex : note.examples()) {
                candidateKeys.add(AudioKeyGenerator.forGrammarExample(ex.chinese()));
            }
        }
        Set<String> existingKeys = audioRepository.findExistingClipKeys(candidateKeys);
        List<GrammarNoteDto> hydrated = new ArrayList<>(notes.size());
        for (GrammarNoteDto note : notes) {
            List<GrammarExampleDto> examples = note.examples() == null ? List.of() : note.examples().stream()
                    .map(ex -> {
                        String key = AudioKeyGenerator.forGrammarExample(ex.chinese());
                        return new GrammarExampleDto(
                                ex.chinese(),
                                ex.pinyin(),
                                ex.english(),
                                existingKeys.contains(key) ? key : null);
                    })
                    .toList();
            hydrated.add(new GrammarNoteDto(note.title(), note.pattern(), note.explanation(), examples));
        }
        return hydrated;
    }

    /**
     * Maps {@code lesson_progress} result columns into a {@link LessonProgressDto}.
     *
     * @param rs result set positioned on a row
     * @return mapped progress DTO
     * @throws SQLException if column reading fails
     */
    private LessonProgressDto mapProgressColumns(ResultSet rs) throws SQLException {
        List<String> passed = objectMapper.readValue(
                rs.getString("handwriting_passed_json"), new TypeReference<>() {
                });
        Set<String> deduped = new LinkedHashSet<>(passed);
        return new LessonProgressDto(
                rs.getString("status"),
                rs.getInt("current_step"),
                rs.getInt("vocab_reviewed") == 1,
                rs.getInt("grammar_reviewed") == 1,
                new ArrayList<>(deduped),
                rs.getDouble("best_quiz_score"),
                rs.getInt("attempts_count"),
                rs.getString("completed_at"));
    }

    /**
     * Internal projection of a lesson row without hydrated entries/phrases.
     *
     * @param id lesson primary key
     * @param slug stable lesson slug
     * @param hskLevel HSK level
     * @param lessonNumber lesson sequence number
     * @param title lesson title
     * @param summary lesson summary
     * @param estimatedMinutes estimated duration
     * @param objectives learning objectives
     * @param grammarNotes grammar notes
     */
    public record LessonHeader(
            long id,
            String slug,
            int hskLevel,
            int lessonNumber,
            String title,
            String summary,
            int estimatedMinutes,
            List<String> objectives,
            List<GrammarNoteDto> grammarNotes) {
    }
}
