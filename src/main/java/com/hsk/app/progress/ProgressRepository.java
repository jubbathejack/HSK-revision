package com.hsk.app.progress;

import com.hsk.app.profile.ProfileContext;
import com.hsk.app.progress.ProgressModels.BackupEntryNote;
import com.hsk.app.progress.ProgressModels.BackupHandwritingAttempt;
import com.hsk.app.progress.ProgressModels.BackupLessonProgress;
import com.hsk.app.progress.ProgressModels.BackupQuizAnswer;
import com.hsk.app.progress.ProgressModels.BackupQuizSession;
import com.hsk.app.progress.ProgressModels.BackupReviewLog;
import com.hsk.app.progress.ProgressModels.BackupSpeechAttempt;
import com.hsk.app.progress.ProgressModels.BackupSrsCard;
import com.hsk.app.progress.ProgressModels.BackupSrsWord;
import com.hsk.app.progress.ProgressModels.BackupToneReference;
import com.hsk.app.progress.ProgressModels.BackupToneReferenceSyllable;
import com.hsk.app.progress.ProgressModels.BackupUserSettings;
import com.hsk.app.progress.ProgressModels.BackupWordList;
import com.hsk.app.progress.ProgressModels.BackupWordListEntry;
import com.hsk.app.progress.ProgressModels.LearnerPreferencesDto;
import com.hsk.app.progress.ProgressModels.LessonLevelProgressDto;
import com.hsk.app.progress.ProgressModels.LevelMasteryDto;
import com.hsk.app.progress.ProgressModels.UpdateLearnerPreferencesRequest;
import com.hsk.app.progress.ProgressModels.WeakItemDto;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * JDBC repository aggregating HSK 3.0 progress analytics, streaks, weak items,
 * and portable backup export/import queries.
 */
@Repository
public class ProgressRepository {

    /**
     * Execution budget in seconds for heavy progress analytics queries so a slow statement
     * cannot monopolize the single-writer SQLite connection indefinitely.
     */
    private static final int ANALYTICS_QUERY_TIMEOUT_SECONDS = 5;

    /**
     * Allowed facet card modes for backup JSON sanitization.
     */
    private static final Set<String> VALID_BACKUP_FACETS = Set.of(
            "recognition", "recall", "handwriting", "dictation", "listening", "speaking", "cloze", "tone_draw");

    /**
     * JDBC template connected to SQLite.
     */
    private final JdbcTemplate jdbcTemplate;

    /**
     * Jackson mapper used for serializing and deserializing lesson progress JSON fields.
     */
    private final ObjectMapper objectMapper;

    /**
     * Constructs the progress repository.
     *
     * @param jdbcTemplate JDBC template
     * @param objectMapper Jackson JSON object mapper
     */
    public ProgressRepository(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    /**
     * Queries mastery breakdown per HSK level present in {@code hsk_entries}, treating words
     * explicitly marked known in {@code srs_words} as mastered.
     *
     * @return ordered list of per-level mastery metrics
     */
    public List<LevelMasteryDto> loadLevelMastery() {
        long profileId = ProfileContext.currentProfileId();
        return jdbcTemplate.query(
                "WITH entry_status AS ("
                        + "  SELECT entry_id, MAX(status_rank) AS status_rank FROM ("
                        + "    SELECT entry_id, "
                        + "      CASE "
                        + "        WHEN state = 'review' AND ("
                        + "          interval_days >= 14 "
                        + "          OR (fsrs_stability IS NULL AND repetitions >= 3) "
                        + "          OR (fsrs_stability IS NOT NULL AND fsrs_stability >= 14.0)"
                        + "        ) THEN 2 "
                        + "        WHEN state != 'new' THEN 1 "
                        + "        ELSE 0 END AS status_rank "
                        + "    FROM srs_cards "
                        + "    WHERE profile_id = ? "
                        + "    UNION ALL "
                        + "    SELECT entry_id, 2 AS status_rank "
                        + "    FROM srs_words "
                        + "    WHERE profile_id = ? AND marked_known = 1"
                        + "  ) GROUP BY entry_id"
                        + ") "
                        + "SELECT e.hsk_level, "
                        + "COUNT(e.id) AS total_entries, "
                        + "COUNT(es.status_rank) AS enrolled_entries, "
                        + "SUM(CASE WHEN es.status_rank = 2 THEN 1 ELSE 0 END) AS mastered_entries, "
                        + "SUM(CASE WHEN es.status_rank = 1 THEN 1 ELSE 0 END) AS learning_entries "
                        + "FROM hsk_entries e "
                        + "LEFT JOIN entry_status es ON es.entry_id = e.id "
                        + "GROUP BY e.hsk_level ORDER BY e.hsk_level ASC",
                (rs, rowNum) -> {
                    long total = rs.getLong("total_entries");
                    long enrolled = rs.getLong("enrolled_entries");
                    long mastered = rs.getLong("mastered_entries");
                    long learning = rs.getLong("learning_entries");
                    long unseen = Math.max(0L, total - learning - mastered);
                    return new LevelMasteryDto(
                            rs.getInt("hsk_level"),
                            total,
                            enrolled,
                            learning,
                            mastered,
                            unseen);
                },
                profileId,
                profileId);
    }

    /**
     * Counts flashcard reviews recorded today (UTC date prefix).
     *
     * @param utcDatePrefix {@code YYYY-MM-DD} UTC date string
     * @return review count today
     */
    public long countReviewsToday(String utcDatePrefix) {
        Long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM review_logs WHERE profile_id = ? AND reviewed_at LIKE ?",
                Long.class,
                ProfileContext.currentProfileId(),
                utcDatePrefix + "%");
        return count == null ? 0L : count;
    }

    /**
     * Counts total cumulative flashcard reviews.
     *
     * @return total review count
     */
    public long countTotalReviews() {
        Long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM review_logs WHERE profile_id = ?",
                Long.class,
                ProfileContext.currentProfileId());
        return count == null ? 0L : count;
    }

    /**
     * Computes overall retention rate (fraction of reviews with rating {@code >= 3}).
     *
     * @return retention rate in {@code [0.0, 1.0]}
     */
    public double computeRetentionRate() {
        Double rate = jdbcTemplate.queryForObject(
                "SELECT COALESCE(AVG(CASE WHEN rating >= 3 THEN 1.0 ELSE 0.0 END), 0.0) "
                        + "FROM review_logs WHERE profile_id = ?",
                Double.class,
                ProfileContext.currentProfileId());
        return rate == null ? 0.0 : roundThreeDecimals(rate);
    }

    /**
     * Counts active (non-suspended, non-buried) cards currently due for review.
     *
     * @param now current UTC timestamp
     * @return due card count
     */
    public long countDueNow(Instant now) {
        String todayUtc = LocalDate.ofInstant(now, ZoneOffset.UTC).toString();
        Long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM srs_cards WHERE profile_id = ? AND state != 'new' AND due_at <= ? "
                        + "AND COALESCE(suspended, 0) = 0 AND (buried_until IS NULL OR buried_until <= ?)",
                Long.class,
                ProfileContext.currentProfileId(),
                now.toString(),
                todayUtc);
        return count == null ? 0L : count;
    }

    /**
     * Snapshot of active-profile streak length and earned streak-freeze usage.
     *
     * @param streakDays consecutive UTC study days including any single-day freeze bridges
     * @param freezesAvailable remaining earned streak freezes ({@code 0..2})
     * @param protectedByFreeze whether the active streak is currently bridged by a freeze near today
     * @param freezesUsedDates ISO-8601 UTC dates bridged by streak freezes
     */
    public record StreakStatus(
            int streakDays,
            int freezesAvailable,
            boolean protectedByFreeze,
            List<String> freezesUsedDates) {
    }

    /**
     * Computes consecutive UTC study days for the active profile with earned streak-freeze bridging.
     *
     * @return consecutive streak length in days
     */
    public int computeCurrentStreakDays() {
        return computeStreakStatus().streakDays();
    }

    /**
     * Computes full streak and earned streak-freeze state across flashcards, handwriting, quizzes,
     * lessons, and speech attempts. Profiles start with 1 freeze and earn 1 additional freeze per
     * 7 cumulative active study days (capped at 2 available).
     *
     * @return streak status snapshot
     */
    public StreakStatus computeStreakStatus() {
        long profileId = ProfileContext.currentProfileId();
        Set<LocalDate> activeDates = new HashSet<>();
        jdbcTemplate.query(
                "SELECT DISTINCT substr(reviewed_at, 1, 10) AS d FROM review_logs WHERE profile_id = ? "
                        + "UNION SELECT DISTINCT substr(attempted_at, 1, 10) AS d FROM handwriting_attempts "
                        + "WHERE profile_id = ? "
                        + "UNION SELECT DISTINCT substr(qa.answered_at, 1, 10) AS d FROM quiz_answers qa "
                        + "INNER JOIN quiz_sessions qs ON qs.id = qa.session_id WHERE qs.profile_id = ? "
                        + "UNION SELECT DISTINCT substr(updated_at, 1, 10) AS d FROM lesson_progress "
                        + "WHERE profile_id = ? "
                        + "UNION SELECT DISTINCT substr(attempted_at, 1, 10) AS d FROM speech_attempts "
                        + "WHERE profile_id = ?",
                rs -> {
                    String day = rs.getString("d");
                    if (day != null && day.length() == 10) {
                        try {
                            activeDates.add(LocalDate.parse(day));
                        } catch (DateTimeParseException ignored) {
                            // Ignore malformed historical date strings when computing streak.
                        }
                    }
                },
                profileId,
                profileId,
                profileId,
                profileId,
                profileId);

        Set<LocalDate> usedFreezeDates = loadUsedFreezeDates(profileId);
        int earnedTotal = Math.min(2, 1 + (activeDates.size() / 7));
        int remainingFreezes = Math.max(0, Math.min(2, earnedTotal - usedFreezeDates.size()));

        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        LocalDate cursor = activeDates.contains(today) ? today : today.minusDays(1);
        int streak = 0;
        boolean protectedByFreeze = false;
        Set<LocalDate> effectiveUsed = new LinkedHashSet<>(usedFreezeDates);

        while (true) {
            if (activeDates.contains(cursor)) {
                streak++;
                cursor = cursor.minusDays(1);
                continue;
            }
            LocalDate prevDay = cursor.minusDays(1);
            boolean canBridge = activeDates.contains(prevDay)
                    && (effectiveUsed.contains(cursor) || remainingFreezes > 0);
            if (canBridge) {
                if (!effectiveUsed.contains(cursor)) {
                    remainingFreezes--;
                    effectiveUsed.add(cursor);
                }
                if (cursor.equals(today.minusDays(1)) || cursor.equals(today.minusDays(2))) {
                    protectedByFreeze = true;
                }
                streak++;
                cursor = prevDay;
                continue;
            }
            break;
        }

        List<String> usedStrings = effectiveUsed.stream()
                .map(LocalDate::toString)
                .sorted()
                .toList();
        return new StreakStatus(streak, remainingFreezes, protectedByFreeze, usedStrings);
    }

    /**
     * Loads previously persisted streak-freeze dates for the given profile.
     *
     * @param profileId profile primary key
     * @return set of valid ISO-8601 UTC dates
     */
    private Set<LocalDate> loadUsedFreezeDates(long profileId) {
        List<String> rows = jdbcTemplate.queryForList(
                "SELECT streak_freezes_used_json FROM user_settings WHERE profile_id = ?",
                String.class,
                profileId);
        if (rows.isEmpty() || rows.get(0) == null || rows.get(0).isBlank()) {
            return Set.of();
        }
        try {
            List<String> raw = objectMapper.readValue(rows.get(0), new TypeReference<>() {
            });
            Set<LocalDate> parsed = new LinkedHashSet<>();
            if (raw != null) {
                for (String s : raw) {
                    if (s != null && s.length() == 10) {
                        try {
                            parsed.add(LocalDate.parse(s));
                        } catch (DateTimeParseException ignored) {
                            // Ignore malformed date tokens defensively.
                        }
                    }
                }
            }
            return parsed;
        } catch (RuntimeException ignored) {
            return Set.of();
        }
    }

    /**
     * Loads aggregate handwriting statistics.
     *
     * @return internal handwriting metrics snapshot
     */
    public HandwritingStats loadHandwritingStats() {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) AS attempts, "
                        + "COALESCE(AVG(CASE WHEN passed = 1 THEN 1.0 ELSE 0.0 END), 0.0) AS pass_rate, "
                        + "COALESCE(AVG(CASE WHEN order_matched = 1 THEN 1.0 ELSE 0.0 END), 0.0) AS order_rate, "
                        + "COUNT(DISTINCT char_utf8) AS chars_count "
                        + "FROM handwriting_attempts WHERE profile_id = ?",
                (rs, rowNum) -> new HandwritingStats(
                        rs.getLong("attempts"),
                        roundThreeDecimals(rs.getDouble("pass_rate")),
                        roundThreeDecimals(rs.getDouble("order_rate")),
                        rs.getLong("chars_count")),
                ProfileContext.currentProfileId());
    }

    /**
     * Loads aggregate quiz completion count and average accuracy.
     *
     * @return internal quiz metrics snapshot
     */
    public QuizStats loadQuizStats() {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) AS completed, "
                        + "COALESCE(AVG(CASE WHEN total_questions > 0 "
                        + "  THEN CAST(correct_count AS REAL) / total_questions ELSE 0.0 END), 0.0) AS avg_score "
                        + "FROM quiz_sessions WHERE profile_id = ? AND completed_at IS NOT NULL",
                (rs, rowNum) -> new QuizStats(
                        rs.getLong("completed"),
                        roundThreeDecimals(rs.getDouble("avg_score"))),
                ProfileContext.currentProfileId());
    }

    /**
     * Loads aggregate offline speech evaluation statistics.
     *
     * @return internal speech metrics snapshot
     */
    public SpeechStats loadSpeechStats() {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) AS attempts, "
                        + "COALESCE(AVG(CASE WHEN passed = 1 THEN 1.0 ELSE 0.0 END), 0.0) AS pass_rate, "
                        + "COALESCE(AVG(overall_score), 0.0) AS avg_overall, "
                        + "COALESCE(AVG(tone_score), 0.0) AS avg_tone "
                        + "FROM speech_attempts WHERE profile_id = ?",
                (rs, rowNum) -> new SpeechStats(
                        rs.getLong("attempts"),
                        roundThreeDecimals(rs.getDouble("pass_rate")),
                        roundThreeDecimals(rs.getDouble("avg_overall")),
                        roundThreeDecimals(rs.getDouble("avg_tone"))),
                ProfileContext.currentProfileId());
    }

    /**
     * Finds up to {@code limit} weak vocabulary entries ranked by SRS lapses, quiz misses,
     * failed handwriting attempts, and failed speech attempts using pre-aggregated CTEs
     * and a bounded query execution timeout.
     *
     * @param limit max items to return
     * @return list of weak items
     */
    public List<WeakItemDto> findWeakItems(int limit) {
        long profileId = ProfileContext.currentProfileId();
        String sql = "WITH RECURSIVE "
                + "srs_lapses AS ("
                + "  SELECT entry_id, SUM(lapses) AS lapse_sum "
                + "  FROM srs_cards "
                + "  WHERE profile_id = ? AND lapses > 0 "
                + "  GROUP BY entry_id"
                + "), "
                + "quiz_misses AS ("
                + "  SELECT qa.entry_id, COUNT(*) AS quiz_misses "
                + "  FROM quiz_sessions qs "
                + "  INNER JOIN quiz_answers qa ON qa.session_id = qs.id "
                + "  WHERE qs.profile_id = ? AND qa.is_correct = 0 "
                + "  GROUP BY qa.entry_id"
                + "), "
                + "hw_by_char AS ("
                + "  SELECT char_utf8, COUNT(*) AS fail_count "
                + "  FROM handwriting_attempts "
                + "  WHERE profile_id = ? AND passed = 0 "
                + "  GROUP BY char_utf8"
                + "), "
                + "entry_chars(entry_id, ch, rest) AS ("
                + "  SELECT e.id, substr(e.simplified, 1, 1), substr(e.simplified, 2) "
                + "  FROM hsk_entries e "
                + "  WHERE e.simplified <> '' AND EXISTS (SELECT 1 FROM hw_by_char) "
                + "  UNION ALL "
                + "  SELECT entry_id, substr(rest, 1, 1), substr(rest, 2) "
                + "  FROM entry_chars "
                + "  WHERE rest <> ''"
                + "), "
                + "hw_by_entry AS ("
                + "  SELECT ec.entry_id, SUM(hc.fail_count) AS hw_fails "
                + "  FROM (SELECT DISTINCT entry_id, ch FROM entry_chars) ec "
                + "  INNER JOIN hw_by_char hc ON hc.char_utf8 = ec.ch "
                + "  GROUP BY ec.entry_id"
                + "), "
                + "speech_fails AS ("
                + "  SELECT entry_id, COUNT(*) AS speech_fails "
                + "  FROM speech_attempts "
                + "  WHERE profile_id = ? AND passed = 0 AND entry_id IS NOT NULL "
                + "  GROUP BY entry_id"
                + "), "
                + "weak_entries AS ("
                + "  SELECT entry_id FROM srs_lapses "
                + "  UNION "
                + "  SELECT entry_id FROM quiz_misses "
                + "  UNION "
                + "  SELECT entry_id FROM hw_by_entry "
                + "  UNION "
                + "  SELECT entry_id FROM speech_fails"
                + ") "
                + "SELECT e.id, e.simplified, e.hsk_level, r.pinyin_tone, r.definition, "
                + "COALESCE(sl.lapse_sum, 0) AS lapse_sum, "
                + "COALESCE(qm.quiz_misses, 0) AS quiz_misses, "
                + "COALESCE(hw.hw_fails, 0) AS hw_fails, "
                + "COALESCE(sf.speech_fails, 0) AS speech_fails "
                + "FROM weak_entries w "
                + "INNER JOIN hsk_entries e ON e.id = w.entry_id "
                + "INNER JOIN hsk_entry_readings r ON r.entry_id = e.id AND r.is_primary = 1 "
                + "LEFT JOIN srs_lapses sl ON sl.entry_id = e.id "
                + "LEFT JOIN quiz_misses qm ON qm.entry_id = e.id "
                + "LEFT JOIN hw_by_entry hw ON hw.entry_id = e.id "
                + "LEFT JOIN speech_fails sf ON sf.entry_id = e.id "
                + "ORDER BY (COALESCE(sl.lapse_sum, 0) * 2 + COALESCE(qm.quiz_misses, 0) * 2 "
                + "  + COALESCE(hw.hw_fails, 0) + COALESCE(sf.speech_fails, 0) * 2) DESC, "
                + "e.hsk_level ASC, e.id ASC LIMIT ?";
        return jdbcTemplate.query(
                con -> {
                    PreparedStatement ps = con.prepareStatement(sql);
                    ps.setQueryTimeout(ANALYTICS_QUERY_TIMEOUT_SECONDS);
                    ps.setLong(1, profileId);
                    ps.setLong(2, profileId);
                    ps.setLong(3, profileId);
                    ps.setLong(4, profileId);
                    ps.setInt(5, limit);
                    return ps;
                },
                (rs, rowNum) -> new WeakItemDto(
                        rs.getLong("id"),
                        rs.getString("simplified"),
                        rs.getInt("hsk_level"),
                        rs.getString("pinyin_tone"),
                        rs.getString("definition"),
                        rs.getLong("lapse_sum"),
                        rs.getLong("quiz_misses"),
                        rs.getLong("hw_fails"),
                        rs.getLong("speech_fails")));
    }

    /**
     * Exports all saved SRS card schedules joined with their simplified word, level, and optional
     * {@code 1T} mined sentence context fields.
     *
     * @return list of portable SRS card backup records
     */
    public List<BackupSrsCard> exportSrsCards() {
        return jdbcTemplate.query(
                "SELECT e.simplified, e.hsk_level, c.card_type, c.state, c.ease_factor, "
                        + "c.interval_days, c.repetitions, c.lapses, c.due_at, c.last_reviewed_at, "
                        + "c.suspended, c.buried_until, c.fsrs_stability, c.fsrs_difficulty, "
                        + "c.mined_sentence_zh, c.mined_sentence_pinyin, c.mined_sentence_en, "
                        + "c.mined_audio_key, c.mined_source_title "
                        + "FROM srs_cards c INNER JOIN hsk_entries e ON e.id = c.entry_id "
                        + "WHERE c.profile_id = ?",
                (rs, rowNum) -> new BackupSrsCard(
                        rs.getString("simplified"),
                        rs.getInt("hsk_level"),
                        rs.getString("card_type"),
                        rs.getString("state"),
                        rs.getDouble("ease_factor"),
                        rs.getInt("interval_days"),
                        rs.getInt("repetitions"),
                        rs.getInt("lapses"),
                        rs.getString("due_at"),
                        rs.getString("last_reviewed_at"),
                        rs.getInt("suspended") != 0,
                        rs.getString("buried_until"),
                        getNullableDouble(rs, "fsrs_stability"),
                        getNullableDouble(rs, "fsrs_difficulty"),
                        rs.getString("mined_sentence_zh"),
                        rs.getString("mined_sentence_pinyin"),
                        rs.getString("mined_sentence_en"),
                        rs.getString("mined_audio_key"),
                        rs.getString("mined_source_title")),
                ProfileContext.currentProfileId());
    }

    /**
     * Exports all saved handwriting attempts.
     *
     * @return list of portable handwriting attempt records
     */
    public List<BackupHandwritingAttempt> exportHandwritingAttempts() {
        return jdbcTemplate.query(
                "SELECT char_utf8, mode, stroke_count_expected, stroke_count_actual, "
                        + "order_matched, score, passed, attempted_at FROM handwriting_attempts "
                        + "WHERE profile_id = ?",
                (rs, rowNum) -> new BackupHandwritingAttempt(
                        rs.getString("char_utf8"),
                        rs.getString("mode"),
                        rs.getInt("stroke_count_expected"),
                        rs.getInt("stroke_count_actual"),
                        rs.getInt("order_matched") == 1,
                        rs.getDouble("score"),
                        rs.getInt("passed") == 1,
                        rs.getString("attempted_at")),
                ProfileContext.currentProfileId());
    }

    /**
     * Upserts a restored SRS card schedule matched by simplified word and HSK level.
     *
     * @param card backup card record
     * @return number of affected rows
     */
    public int upsertBackupSrsCard(BackupSrsCard card) {
        List<Long> ids = jdbcTemplate.queryForList(
                "SELECT id FROM hsk_entries WHERE simplified = ? AND hsk_level = ? ORDER BY id ASC LIMIT 1",
                Long.class,
                card.simplified(),
                card.hskLevel());
        if (ids.isEmpty()) {
            return 0;
        }
        long entryId = ids.get(0);
        int suspended = Boolean.TRUE.equals(card.suspended()) ? 1 : 0;
        String buriedUntil = (card.buriedUntil() == null || card.buriedUntil().isBlank())
                ? null
                : card.buriedUntil().trim();
        Double fsrsStability = sanitizeFiniteDouble(card.fsrsStability());
        Double fsrsDifficulty = sanitizeFiniteDouble(card.fsrsDifficulty());
        String minedZh = trimToNull(card.minedSentenceZh());
        String minedPinyin = minedZh != null ? trimToNull(card.minedSentencePinyin()) : null;
        String minedEn = minedZh != null ? trimToNull(card.minedSentenceEn()) : null;
        String minedAudio = minedZh != null ? trimToNull(card.minedAudioKey()) : null;
        String minedSource = minedZh != null ? trimToNull(card.minedSourceTitle()) : null;
        return jdbcTemplate.update(
                "INSERT INTO srs_cards "
                        + "(profile_id, entry_id, card_type, state, ease_factor, interval_days, repetitions, "
                        + "lapses, due_at, last_reviewed_at, suspended, buried_until, fsrs_stability, "
                        + "fsrs_difficulty, mined_sentence_zh, mined_sentence_pinyin, mined_sentence_en, "
                        + "mined_audio_key, mined_source_title) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) "
                        + "ON CONFLICT(profile_id, entry_id, card_type) DO UPDATE SET "
                        + "state = excluded.state, ease_factor = excluded.ease_factor, "
                        + "interval_days = excluded.interval_days, repetitions = excluded.repetitions, "
                        + "lapses = excluded.lapses, due_at = excluded.due_at, "
                        + "last_reviewed_at = excluded.last_reviewed_at, "
                        + "suspended = excluded.suspended, buried_until = excluded.buried_until, "
                        + "fsrs_stability = excluded.fsrs_stability, fsrs_difficulty = excluded.fsrs_difficulty, "
                        + "mined_sentence_zh = COALESCE(excluded.mined_sentence_zh, srs_cards.mined_sentence_zh), "
                        + "mined_sentence_pinyin = COALESCE(excluded.mined_sentence_pinyin, srs_cards.mined_sentence_pinyin), "
                        + "mined_sentence_en = COALESCE(excluded.mined_sentence_en, srs_cards.mined_sentence_en), "
                        + "mined_audio_key = COALESCE(excluded.mined_audio_key, srs_cards.mined_audio_key), "
                        + "mined_source_title = COALESCE(excluded.mined_source_title, srs_cards.mined_source_title)",
                ProfileContext.currentProfileId(),
                entryId,
                card.cardType(),
                card.state(),
                clampFinite(card.easeFactor(), 1.3, 3.0, 2.5),
                card.intervalDays(),
                card.repetitions(),
                card.lapses(),
                card.dueAt(),
                card.lastReviewedAt(),
                suspended,
                buriedUntil,
                fsrsStability,
                fsrsDifficulty,
                minedZh,
                minedPinyin,
                minedEn,
                minedAudio,
                minedSource);
    }

    /**
     * Idempotently inserts a restored handwriting attempt if the target character exists in
     * {@code hanzi_characters} and no identical attempt already exists for the active profile.
     *
     * @param attempt backup handwriting attempt
     * @return number of inserted rows ({@code 0} if already present or character missing)
     */
    public int insertBackupHandwritingAttempt(BackupHandwritingAttempt attempt) {
        long profileId = ProfileContext.currentProfileId();
        return jdbcTemplate.update(
                "INSERT INTO handwriting_attempts "
                        + "(profile_id, char_utf8, mode, stroke_count_expected, stroke_count_actual, "
                        + "order_matched, score, passed, attempted_at) "
                        + "SELECT ?, char_utf8, ?, ?, ?, ?, ?, ?, ? FROM hanzi_characters "
                        + "WHERE char_utf8 = ? "
                        + "AND NOT EXISTS ("
                        + "  SELECT 1 FROM handwriting_attempts "
                        + "  WHERE profile_id = ? AND char_utf8 = ? AND mode = ? AND attempted_at = ?"
                        + ")",
                profileId,
                attempt.mode(),
                attempt.strokeCountExpected(),
                attempt.strokeCountActual(),
                attempt.orderMatched() ? 1 : 0,
                clampFinite(attempt.score(), 0.0, 1.0, 0.0),
                attempt.passed() ? 1 : 0,
                attempt.attemptedAt(),
                attempt.charUtf8(),
                profileId,
                attempt.charUtf8(),
                attempt.mode(),
                attempt.attemptedAt());
    }

    /**
     * Queries lesson completion counts grouped by HSK level.
     *
     * @return ordered list of per-level lesson progress metrics
     */
    public List<LessonLevelProgressDto> loadLessonProgressByLevel() {
        return jdbcTemplate.query(
                "SELECT l.hsk_level, "
                        + "COUNT(l.id) AS total_lessons, "
                        + "COUNT(CASE WHEN p.status = 'completed' THEN 1 END) AS completed_lessons, "
                        + "COUNT(CASE WHEN p.status = 'in_progress' THEN 1 END) AS in_progress_lessons "
                        + "FROM lessons l "
                        + "LEFT JOIN lesson_progress p ON p.lesson_id = l.id AND p.profile_id = ? "
                        + "GROUP BY l.hsk_level ORDER BY l.hsk_level ASC",
                (rs, rowNum) -> new LessonLevelProgressDto(
                        rs.getInt("hsk_level"),
                        rs.getLong("total_lessons"),
                        rs.getLong("completed_lessons"),
                        rs.getLong("in_progress_lessons")),
                ProfileContext.currentProfileId());
    }

    /**
     * Exports all saved lesson progress rows keyed by portable lesson slug.
     *
     * @return list of portable lesson progress backup records
     */
    public List<BackupLessonProgress> exportLessonProgress() {
        return jdbcTemplate.query(
                "SELECT l.slug, p.status, p.current_step, p.vocab_reviewed, p.grammar_reviewed, "
                        + "p.handwriting_passed_json, p.best_quiz_score, p.attempts_count, "
                        + "p.started_at, p.completed_at, p.updated_at "
                        + "FROM lesson_progress p "
                        + "INNER JOIN lessons l ON l.id = p.lesson_id "
                        + "WHERE p.profile_id = ? "
                        + "ORDER BY l.hsk_level ASC, l.lesson_number ASC",
                (rs, rowNum) -> {
                    List<String> chars = objectMapper.readValue(
                            rs.getString("handwriting_passed_json"), new TypeReference<>() {
                            });
                    return new BackupLessonProgress(
                            rs.getString("slug"),
                            rs.getString("status"),
                            rs.getInt("current_step"),
                            rs.getInt("vocab_reviewed") == 1,
                            rs.getInt("grammar_reviewed") == 1,
                            new ArrayList<>(new LinkedHashSet<>(chars)),
                            rs.getDouble("best_quiz_score"),
                            rs.getInt("attempts_count"),
                            rs.getString("started_at"),
                            rs.getString("completed_at"),
                            rs.getString("updated_at"));
                },
                ProfileContext.currentProfileId());
    }

    /**
     * Upserts a restored lesson progress record matched by its portable lesson slug.
     *
     * @param item backup lesson progress record
     * @return number of affected rows ({@code 0} if slug is unknown)
     */
    public int upsertBackupLessonProgress(BackupLessonProgress item) {
        List<Long> ids = jdbcTemplate.queryForList(
                "SELECT id FROM lessons WHERE slug = ? LIMIT 1",
                Long.class,
                item.slug());
        if (ids.isEmpty()) {
            return 0;
        }
        long lessonId = ids.get(0);
        String passedJson = objectMapper.writeValueAsString(
                new ArrayList<>(new LinkedHashSet<>(item.handwritingPassedChars())));
        double clampedScore = clampFinite(item.bestQuizScore(), 0.0, 1.0, 0.0);
        return jdbcTemplate.update(
                "INSERT INTO lesson_progress "
                        + "(profile_id, lesson_id, status, current_step, vocab_reviewed, grammar_reviewed, "
                        + "handwriting_passed_json, best_quiz_score, attempts_count, "
                        + "started_at, completed_at, updated_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) "
                        + "ON CONFLICT(profile_id, lesson_id) DO UPDATE SET "
                        + "status = excluded.status, "
                        + "current_step = excluded.current_step, "
                        + "vocab_reviewed = excluded.vocab_reviewed, "
                        + "grammar_reviewed = excluded.grammar_reviewed, "
                        + "handwriting_passed_json = excluded.handwriting_passed_json, "
                        + "best_quiz_score = excluded.best_quiz_score, "
                        + "attempts_count = excluded.attempts_count, "
                        + "started_at = COALESCE(excluded.started_at, lesson_progress.started_at), "
                        + "completed_at = excluded.completed_at, "
                        + "updated_at = excluded.updated_at",
                ProfileContext.currentProfileId(),
                lessonId,
                item.status(),
                item.currentStep(),
                item.vocabReviewed() ? 1 : 0,
                item.grammarReviewed() ? 1 : 0,
                passedJson,
                clampedScore,
                item.attemptsCount(),
                item.startedAt(),
                item.completedAt(),
                item.updatedAt());
    }

    /**
     * Exports all saved speech evaluation attempts with portable natural keys for entries and phrases.
     *
     * @return list of portable speech attempt backup records
     */
    public List<BackupSpeechAttempt> exportSpeechAttempts() {
        return jdbcTemplate.query(
                "SELECT sa.target_type, e.simplified, e.hsk_level, p.chinese_text AS phrase_text, "
                        + "sa.expected_text, sa.expected_pinyin, sa.recognized_text, sa.recognized_pinyin, "
                        + "sa.overall_score, sa.segmental_score, sa.tone_score, sa.passed, "
                        + "sa.syllable_details_json, sa.attempted_at "
                        + "FROM speech_attempts sa "
                        + "LEFT JOIN hsk_entries e ON e.id = sa.entry_id "
                        + "LEFT JOIN example_phrases p ON p.id = sa.phrase_id "
                        + "WHERE sa.profile_id = ? "
                        + "ORDER BY sa.id ASC",
                (rs, rowNum) -> {
                    int rawLevel = rs.getInt("hsk_level");
                    Integer hskLevel = rs.wasNull() ? null : rawLevel;
                    return new BackupSpeechAttempt(
                            rs.getString("target_type"),
                            rs.getString("simplified"),
                            hskLevel,
                            rs.getString("phrase_text"),
                            rs.getString("expected_text"),
                            rs.getString("expected_pinyin"),
                            rs.getString("recognized_text"),
                            rs.getString("recognized_pinyin"),
                            rs.getDouble("overall_score"),
                            rs.getDouble("segmental_score"),
                            rs.getDouble("tone_score"),
                            rs.getInt("passed") == 1,
                            rs.getString("syllable_details_json"),
                            rs.getString("attempted_at"));
                },
                ProfileContext.currentProfileId());
    }

    /**
     * Idempotently inserts a restored speech evaluation attempt using conflict-safe insertion
     * backed by the composite unique index on
     * {@code (profile_id, target_type, expected_text, attempted_at)}.
     *
     * @param attempt backup speech attempt record
     * @return number of inserted rows ({@code 0} if already present)
     */
    public int insertBackupSpeechAttempt(BackupSpeechAttempt attempt) {
        long profileId = ProfileContext.currentProfileId();
        Long entryId = null;
        if (attempt.simplified() != null && !attempt.simplified().isBlank() && attempt.hskLevel() != null) {
            List<Long> ids = jdbcTemplate.queryForList(
                    "SELECT id FROM hsk_entries WHERE simplified = ? AND hsk_level = ? ORDER BY id ASC LIMIT 1",
                    Long.class,
                    attempt.simplified(),
                    attempt.hskLevel());
            if (!ids.isEmpty()) {
                entryId = ids.get(0);
            }
        }
        Long phraseId = null;
        if (attempt.phraseText() != null && !attempt.phraseText().isBlank()) {
            List<Long> ids = jdbcTemplate.queryForList(
                    "SELECT id FROM example_phrases WHERE chinese_text = ? ORDER BY id ASC LIMIT 1",
                    Long.class,
                    attempt.phraseText());
            if (!ids.isEmpty()) {
                phraseId = ids.get(0);
            }
        }
        return jdbcTemplate.update(
                "INSERT OR IGNORE INTO speech_attempts "
                        + "(profile_id, target_type, entry_id, phrase_id, expected_text, expected_pinyin, "
                        + "recognized_text, recognized_pinyin, overall_score, segmental_score, tone_score, "
                        + "passed, syllable_details_json, attempted_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                profileId,
                attempt.targetType(),
                entryId,
                phraseId,
                attempt.expectedText(),
                attempt.expectedPinyin(),
                attempt.recognizedText(),
                attempt.recognizedPinyin(),
                Math.clamp(attempt.overallScore(), 0.0, 1.0),
                Math.clamp(attempt.segmentalScore(), 0.0, 1.0),
                Math.clamp(attempt.toneScore(), 0.0, 1.0),
                attempt.passed() ? 1 : 0,
                attempt.syllableDetailsJson(),
                attempt.attemptedAt());
    }

    /**
     * Exports all saved native speaker tone references and extracted syllable contours (without
     * binary WAV BLOBs) for portable JSON backups.
     *
     * @return list of portable tone reference backup records
     */
    public List<BackupToneReference> exportToneReferences() {
        long profileId = ProfileContext.currentProfileId();
        Map<Long, List<BackupToneReferenceSyllable>> syllablesByRef = new LinkedHashMap<>();
        jdbcTemplate.query(
                "SELECT s.reference_id, s.syllable_index, s.character, s.base_syllable, s.canonical_tone, "
                        + "s.spoken_tone, s.is_final, s.prev_tone, s.next_tone, s.voiced, s.contour_json, "
                        + "s.start_mean, s.end_mean, s.mean_chao, s.min_chao, s.max_chao, s.slope, s.dip, "
                        + "s.min_pos_fraction, s.baseline_detected_tone, s.baseline_tone_score "
                        + "FROM speech_tone_reference_syllables s "
                        + "INNER JOIN speech_tone_references r ON r.id = s.reference_id "
                        + "WHERE r.profile_id = ? "
                        + "ORDER BY s.reference_id ASC, s.syllable_index ASC",
                rs -> {
                    long refId = rs.getLong("reference_id");
                    int rawDet = rs.getInt("baseline_detected_tone");
                    Integer detected = rs.wasNull() ? null : rawDet;
                    syllablesByRef.computeIfAbsent(refId, k -> new ArrayList<>())
                            .add(new BackupToneReferenceSyllable(
                                    rs.getInt("syllable_index"),
                                    rs.getString("character"),
                                    rs.getString("base_syllable"),
                                    rs.getInt("canonical_tone"),
                                    rs.getInt("spoken_tone"),
                                    rs.getInt("is_final") != 0,
                                    rs.getInt("prev_tone"),
                                    rs.getInt("next_tone"),
                                    rs.getInt("voiced") != 0,
                                    rs.getString("contour_json"),
                                    rs.getDouble("start_mean"),
                                    rs.getDouble("end_mean"),
                                    rs.getDouble("mean_chao"),
                                    rs.getDouble("min_chao"),
                                    rs.getDouble("max_chao"),
                                    rs.getDouble("slope"),
                                    rs.getDouble("dip"),
                                    rs.getDouble("min_pos_fraction"),
                                    detected,
                                    rs.getDouble("baseline_tone_score")));
                },
                profileId);

        return jdbcTemplate.query(
                "SELECT r.id, r.speaker_label, p.chinese_text AS phrase_text, r.expected_text, "
                        + "r.normalized_text, r.expected_pinyin, r.spoken_expected_pinyin, "
                        + "r.recognized_text, r.syllable_count, r.duration_seconds, "
                        + "r.utterance_span_semitones, r.baseline_tone_score, r.enabled, r.created_at "
                        + "FROM speech_tone_references r "
                        + "LEFT JOIN example_phrases p ON p.id = r.phrase_id "
                        + "WHERE r.profile_id = ? "
                        + "ORDER BY r.id ASC",
                (rs, rowNum) -> {
                    long id = rs.getLong("id");
                    return new BackupToneReference(
                            rs.getString("speaker_label"),
                            rs.getString("phrase_text"),
                            rs.getString("expected_text"),
                            rs.getString("normalized_text"),
                            rs.getString("expected_pinyin"),
                            rs.getString("spoken_expected_pinyin"),
                            rs.getString("recognized_text"),
                            rs.getInt("syllable_count"),
                            rs.getDouble("duration_seconds"),
                            rs.getDouble("utterance_span_semitones"),
                            rs.getDouble("baseline_tone_score"),
                            rs.getInt("enabled") != 0,
                            rs.getString("created_at"),
                            List.copyOf(syllablesByRef.getOrDefault(id, List.of())));
                },
                profileId);
    }

    /**
     * Idempotently inserts a restored contour-only native speaker tone reference if no matching
     * record exists for the same normalized text, speaker label, and creation timestamp.
     *
     * @param ref backup tone reference record
     * @return number of inserted reference rows ({@code 0} if already present)
     */
    public int insertBackupToneReference(BackupToneReference ref) {
        long profileId = ProfileContext.currentProfileId();
        Long existing = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM speech_tone_references "
                        + "WHERE profile_id = ? AND normalized_text = ? AND speaker_label = ? AND created_at = ?",
                Long.class,
                profileId,
                ref.normalizedText(),
                ref.speakerLabel(),
                ref.createdAt());
        if (existing != null && existing > 0) {
            return 0;
        }
        Long phraseId = null;
        if (ref.phraseText() != null && !ref.phraseText().isBlank()) {
            List<Long> ids = jdbcTemplate.queryForList(
                    "SELECT id FROM example_phrases WHERE chinese_text = ? ORDER BY id ASC LIMIT 1",
                    Long.class,
                    ref.phraseText());
            if (!ids.isEmpty()) {
                phraseId = ids.get(0);
            }
        }

        Long finalPhraseId = phraseId;
        KeyHolder keyHolder = new GeneratedKeyHolder();
        int inserted = jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO speech_tone_references "
                            + "(profile_id, speaker_label, phrase_id, expected_text, normalized_text, "
                            + "expected_pinyin, spoken_expected_pinyin, recognized_text, syllable_count, "
                            + "duration_seconds, utterance_span_semitones, baseline_tone_score, enabled, "
                            + "audio_wav, created_at) "
                            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, NULL, ?)",
                    new String[]{"id"});
            ps.setLong(1, profileId);
            ps.setString(2, ref.speakerLabel());
            if (finalPhraseId == null) {
                ps.setNull(3, Types.INTEGER);
            } else {
                ps.setLong(3, finalPhraseId);
            }
            ps.setString(4, ref.expectedText());
            ps.setString(5, ref.normalizedText());
            ps.setString(6, ref.expectedPinyin());
            ps.setString(7, ref.spokenExpectedPinyin());
            ps.setString(8, ref.recognizedText());
            ps.setInt(9, ref.syllableCount());
            ps.setDouble(10, ref.durationSeconds());
            ps.setDouble(11, ref.utteranceSpanSemitones());
            ps.setDouble(12, clampFinite(ref.baselineToneScore(), 0.0, 1.0, 0.0));
            ps.setInt(13, ref.enabled() ? 1 : 0);
            ps.setString(14, ref.createdAt());
            return ps;
        }, keyHolder);

        Number key = keyHolder.getKey();
        if (key != null) {
            long refId = key.longValue();
            for (BackupToneReferenceSyllable syl : ref.syllables()) {
                jdbcTemplate.update(con -> {
                    PreparedStatement ps = con.prepareStatement(
                            "INSERT INTO speech_tone_reference_syllables "
                                    + "(reference_id, syllable_index, character, base_syllable, canonical_tone, "
                                    + "spoken_tone, is_final, prev_tone, next_tone, voiced, contour_json, "
                                    + "start_mean, end_mean, mean_chao, min_chao, max_chao, slope, dip, "
                                    + "min_pos_fraction, baseline_detected_tone, baseline_tone_score) "
                                    + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)");
                    ps.setLong(1, refId);
                    ps.setInt(2, syl.syllableIndex());
                    ps.setString(3, syl.character());
                    ps.setString(4, syl.baseSyllable());
                    ps.setInt(5, syl.canonicalTone());
                    ps.setInt(6, syl.spokenTone());
                    ps.setInt(7, syl.finalSyllable() ? 1 : 0);
                    ps.setInt(8, syl.prevTone());
                    ps.setInt(9, syl.nextTone());
                    ps.setInt(10, syl.voiced() ? 1 : 0);
                    ps.setString(11, syl.contourJson());
                    ps.setDouble(12, syl.startMean());
                    ps.setDouble(13, syl.endMean());
                    ps.setDouble(14, syl.meanChao());
                    ps.setDouble(15, syl.minChao());
                    ps.setDouble(16, syl.maxChao());
                    ps.setDouble(17, syl.slope());
                    ps.setDouble(18, syl.dip());
                    ps.setDouble(19, syl.minPosFraction());
                    if (syl.baselineDetectedTone() == null) {
                        ps.setNull(20, Types.INTEGER);
                    } else {
                        ps.setInt(20, syl.baselineDetectedTone());
                    }
                    ps.setDouble(21, clampFinite(syl.baselineToneScore(), 0.0, 1.0, 0.0));
                    return ps;
                });
            }
        }
        return inserted;
    }

    /**
     * Loads onboarding, goal, exam date, and streak-freeze preferences for the active profile.
     *
     * @return learner preferences DTO with safe defaults when no settings row exists
     */
    public LearnerPreferencesDto loadLearnerPreferences() {
        long profileId = ProfileContext.currentProfileId();
        StreakStatus streak = computeStreakStatus();
        List<LearnerPreferencesDto> rows = jdbcTemplate.query(
                "SELECT onboarding_completed, target_hsk_level, target_exam_date, daily_minutes_goal, "
                        + "streak_freezes_used_json FROM user_settings WHERE profile_id = ?",
                (rs, rowNum) -> {
                    int usedCount = 0;
                    String usedJson = rs.getString("streak_freezes_used_json");
                    if (usedJson != null && !usedJson.isBlank()) {
                        try {
                            List<String> list = objectMapper.readValue(usedJson, new TypeReference<>() {
                            });
                            usedCount = list == null ? 0 : list.size();
                        } catch (RuntimeException ignored) {
                            usedCount = 0;
                        }
                    }
                    int rawLevel = rs.getInt("target_hsk_level");
                    int targetLevel = rs.wasNull() ? 1 : Math.clamp(rawLevel, 1, 7);
                    int rawMinutes = rs.getInt("daily_minutes_goal");
                    int minutesGoal = rs.wasNull() ? 15 : Math.clamp(rawMinutes, 5, 120);
                    String examDate = rs.getString("target_exam_date");
                    return new LearnerPreferencesDto(
                            rs.getInt("onboarding_completed") != 0,
                            targetLevel,
                            (examDate == null || examDate.isBlank()) ? null : examDate.trim(),
                            minutesGoal,
                            streak.freezesAvailable(),
                            Math.max(usedCount, streak.freezesUsedDates().size()));
                },
                profileId);
        if (rows.isEmpty()) {
            return new LearnerPreferencesDto(false, 1, null, 15, streak.freezesAvailable(),
                    streak.freezesUsedDates().size());
        }
        return rows.get(0);
    }

    /**
     * Upserts onboarding completion, target HSK level, optional exam date, and daily minutes goal
     * for the active profile while preserving existing SRS scheduler settings.
     *
     * @param req validated update payload
     * @return updated learner preferences DTO
     */
    public LearnerPreferencesDto upsertLearnerPreferences(UpdateLearnerPreferencesRequest req) {
        long profileId = ProfileContext.currentProfileId();
        LearnerPreferencesDto existing = loadLearnerPreferences();
        boolean onboardingCompleted = req.onboardingCompleted() != null
                ? req.onboardingCompleted()
                : existing.onboardingCompleted();
        int targetHskLevel = req.targetHskLevel() != null
                ? Math.clamp(req.targetHskLevel(), 1, 7)
                : existing.targetHskLevel();
        String targetExamDate = existing.targetExamDate();
        if (req.targetExamDate() != null) {
            String trimmed = req.targetExamDate().trim();
            if (trimmed.isEmpty()) {
                targetExamDate = null;
            } else {
                try {
                    targetExamDate = LocalDate.parse(trimmed).toString();
                } catch (DateTimeParseException ignored) {
                    targetExamDate = existing.targetExamDate();
                }
            }
        }
        int dailyMinutesGoal = req.dailyMinutesGoal() != null
                ? Math.clamp(req.dailyMinutesGoal(), 5, 120)
                : existing.dailyMinutesGoal();
        String updatedAt = Instant.now().toString();

        jdbcTemplate.update(
                "INSERT INTO user_settings "
                        + "(profile_id, onboarding_completed, target_hsk_level, target_exam_date, "
                        + "daily_minutes_goal, updated_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?) "
                        + "ON CONFLICT(profile_id) DO UPDATE SET "
                        + "onboarding_completed = excluded.onboarding_completed, "
                        + "target_hsk_level = excluded.target_hsk_level, "
                        + "target_exam_date = excluded.target_exam_date, "
                        + "daily_minutes_goal = excluded.daily_minutes_goal, "
                        + "updated_at = excluded.updated_at",
                profileId,
                onboardingCompleted ? 1 : 0,
                targetHskLevel,
                targetExamDate,
                dailyMinutesGoal,
                updatedAt);
        return loadLearnerPreferences();
    }

    /**
     * Exports the active profile's SRS and learner goal settings for portable JSON backups,
     * or {@code null} if no settings row exists yet for the active profile.
     *
     * @return portable user settings backup record, or {@code null}
     */
    public BackupUserSettings exportUserSettings() {
        List<BackupUserSettings> rows = jdbcTemplate.query(
                "SELECT daily_new_limit, daily_review_limit, preferred_scheduler, leech_threshold, "
                        + "rollover_hour, timezone_offset_minutes, default_facets_json, "
                        + "desired_retention, onboarding_completed, target_hsk_level, "
                        + "target_exam_date, daily_minutes_goal, streak_freezes_available, "
                        + "streak_freezes_used_json, updated_at "
                        + "FROM user_settings WHERE profile_id = ?",
                (rs, rowNum) -> {
                    double rawRetention = rs.getDouble("desired_retention");
                    Double retention = rs.wasNull() || !Double.isFinite(rawRetention)
                            ? 0.90
                            : Math.clamp(rawRetention, 0.70, 0.97);
                    List<String> usedDates = List.of();
                    String usedJson = rs.getString("streak_freezes_used_json");
                    if (usedJson != null && !usedJson.isBlank()) {
                        try {
                            List<String> parsed = objectMapper.readValue(usedJson, new TypeReference<>() {
                            });
                            usedDates = parsed == null ? List.of() : parsed;
                        } catch (RuntimeException ignored) {
                            usedDates = List.of();
                        }
                    }
                    String examDate = rs.getString("target_exam_date");
                    int rawTarget = rs.getInt("target_hsk_level");
                    int targetLevel = rs.wasNull() ? 1 : Math.clamp(rawTarget, 1, 7);
                    int rawMins = rs.getInt("daily_minutes_goal");
                    int minsGoal = rs.wasNull() ? 15 : Math.clamp(rawMins, 5, 120);
                    int rawFreezes = rs.getInt("streak_freezes_available");
                    int freezes = rs.wasNull() ? 1 : Math.clamp(rawFreezes, 0, 2);
                    return new BackupUserSettings(
                            rs.getInt("daily_new_limit"),
                            rs.getInt("daily_review_limit"),
                            rs.getString("preferred_scheduler"),
                            rs.getInt("leech_threshold"),
                            rs.getString("updated_at"),
                            rs.getInt("rollover_hour"),
                            rs.getInt("timezone_offset_minutes"),
                            parseFacetListJson(rs.getString("default_facets_json"), List.of("recognition")),
                            retention,
                            rs.getInt("onboarding_completed") != 0,
                            targetLevel,
                            (examDate == null || examDate.isBlank()) ? null : examDate.trim(),
                            minsGoal,
                            freezes,
                            usedDates);
                },
                ProfileContext.currentProfileId());
        return rows.isEmpty() ? null : rows.get(0);
    }

    /**
     * Upserts restored SRS study and learner goal settings for the active learner profile.
     *
     * @param settings backup user settings record
     * @return number of affected rows
     */
    public int upsertBackupUserSettings(BackupUserSettings settings) {
        String updatedAt = (settings.updatedAt() == null || settings.updatedAt().isBlank())
                ? Instant.now().toString()
                : settings.updatedAt().trim();
        int rolloverHour = settings.rolloverHour() == null ? 0 : Math.clamp(settings.rolloverHour(), 0, 6);
        int tzOffset = settings.timezoneOffsetMinutes() == null
                ? 0
                : Math.clamp(settings.timezoneOffsetMinutes(), -720, 840);
        List<String> defaultFacets = sanitizeBackupFacets(settings.defaultFacets(), List.of("recognition"));
        String defaultFacetsJson = writeFacetListJson(defaultFacets);
        double desiredRetention = settings.desiredRetention() == null || !Double.isFinite(settings.desiredRetention())
                ? 0.90
                : Math.clamp(settings.desiredRetention(), 0.70, 0.97);
        int onboardingCompleted = Boolean.TRUE.equals(settings.onboardingCompleted()) ? 1 : 0;
        int targetHskLevel = settings.targetHskLevel() == null
                ? 1
                : Math.clamp(settings.targetHskLevel(), 1, 7);
        String targetExamDate = null;
        if (settings.targetExamDate() != null && !settings.targetExamDate().isBlank()) {
            try {
                targetExamDate = LocalDate.parse(settings.targetExamDate().trim()).toString();
            } catch (DateTimeParseException ignored) {
                targetExamDate = null;
            }
        }
        int dailyMinutesGoal = settings.dailyMinutesGoal() == null
                ? 15
                : Math.clamp(settings.dailyMinutesGoal(), 5, 120);
        int freezesAvailable = settings.streakFreezesAvailable() == null
                ? 1
                : Math.clamp(settings.streakFreezesAvailable(), 0, 2);
        String freezesUsedJson = "[]";
        if (settings.streakFreezesUsed() != null && !settings.streakFreezesUsed().isEmpty()) {
            freezesUsedJson = objectMapper.writeValueAsString(settings.streakFreezesUsed());
        }
        return jdbcTemplate.update(
                "INSERT INTO user_settings "
                        + "(profile_id, daily_new_limit, daily_review_limit, preferred_scheduler, "
                        + "leech_threshold, rollover_hour, timezone_offset_minutes, "
                        + "default_facets_json, desired_retention, onboarding_completed, "
                        + "target_hsk_level, target_exam_date, daily_minutes_goal, "
                        + "streak_freezes_available, streak_freezes_used_json, updated_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) "
                        + "ON CONFLICT(profile_id) DO UPDATE SET "
                        + "daily_new_limit = excluded.daily_new_limit, "
                        + "daily_review_limit = excluded.daily_review_limit, "
                        + "preferred_scheduler = excluded.preferred_scheduler, "
                        + "leech_threshold = excluded.leech_threshold, "
                        + "rollover_hour = excluded.rollover_hour, "
                        + "timezone_offset_minutes = excluded.timezone_offset_minutes, "
                        + "default_facets_json = excluded.default_facets_json, "
                        + "desired_retention = excluded.desired_retention, "
                        + "onboarding_completed = excluded.onboarding_completed, "
                        + "target_hsk_level = excluded.target_hsk_level, "
                        + "target_exam_date = excluded.target_exam_date, "
                        + "daily_minutes_goal = excluded.daily_minutes_goal, "
                        + "streak_freezes_available = excluded.streak_freezes_available, "
                        + "streak_freezes_used_json = excluded.streak_freezes_used_json, "
                        + "updated_at = excluded.updated_at",
                ProfileContext.currentProfileId(),
                Math.clamp(settings.dailyNewLimit(), 0, 200),
                Math.clamp(settings.dailyReviewLimit(), 1, 500),
                settings.preferredScheduler(),
                Math.clamp(settings.leechThreshold(), 2, 30),
                rolloverHour,
                tzOffset,
                defaultFacetsJson,
                desiredRetention,
                onboardingCompleted,
                targetHskLevel,
                targetExamDate,
                dailyMinutesGoal,
                freezesAvailable,
                freezesUsedJson,
                updatedAt);
    }

    /**
     * Exports all unified {@code srs_words} records for the active profile keyed by portable
     * {@code (simplified, hskLevel)}.
     *
     * @return list of portable unified word backup records
     */
    public List<BackupSrsWord> exportSrsWords() {
        return jdbcTemplate.query(
                "SELECT e.simplified, e.hsk_level, w.enabled_facets_json, w.mastery_tier, "
                        + "w.marked_known, w.first_seen_at, w.burned_at, w.updated_at "
                        + "FROM srs_words w INNER JOIN hsk_entries e ON e.id = w.entry_id "
                        + "WHERE w.profile_id = ? "
                        + "ORDER BY e.hsk_level ASC, e.source_order ASC, w.id ASC",
                (rs, rowNum) -> new BackupSrsWord(
                        rs.getString("simplified"),
                        rs.getInt("hsk_level"),
                        parseFacetListJson(rs.getString("enabled_facets_json"), List.of()),
                        rs.getString("mastery_tier"),
                        rs.getInt("marked_known") != 0,
                        rs.getString("first_seen_at"),
                        rs.getString("burned_at"),
                        rs.getString("updated_at")),
                ProfileContext.currentProfileId());
    }

    /**
     * Upserts a restored unified {@code srs_words} record matched by {@code (simplified, hskLevel)}.
     *
     * @param word backup unified word record
     * @return number of affected rows ({@code 0} if entry is unknown)
     */
    public int upsertBackupSrsWord(BackupSrsWord word) {
        List<Long> ids = jdbcTemplate.queryForList(
                "SELECT id FROM hsk_entries WHERE simplified = ? AND hsk_level = ? ORDER BY id ASC LIMIT 1",
                Long.class,
                word.simplified(),
                word.hskLevel());
        if (ids.isEmpty()) {
            return 0;
        }
        String nowTs = Instant.now().toString();
        String firstSeenAt = trimToNull(word.firstSeenAt()) != null ? trimToNull(word.firstSeenAt()) : nowTs;
        String updatedAt = trimToNull(word.updatedAt()) != null ? trimToNull(word.updatedAt()) : firstSeenAt;
        String burnedAt = trimToNull(word.burnedAt());
        String enabledJson = writeFacetListJson(sanitizeBackupFacets(word.enabledFacets(), List.of()));
        return jdbcTemplate.update(
                "INSERT INTO srs_words "
                        + "(profile_id, entry_id, enabled_facets_json, mastery_tier, marked_known, "
                        + "first_seen_at, burned_at, updated_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?) "
                        + "ON CONFLICT(profile_id, entry_id) DO UPDATE SET "
                        + "enabled_facets_json = excluded.enabled_facets_json, "
                        + "mastery_tier = excluded.mastery_tier, "
                        + "marked_known = excluded.marked_known, "
                        + "burned_at = COALESCE(excluded.burned_at, srs_words.burned_at), "
                        + "updated_at = excluded.updated_at",
                ProfileContext.currentProfileId(),
                ids.get(0),
                enabledJson,
                word.masteryTier(),
                word.markedKnown() ? 1 : 0,
                firstSeenAt,
                burnedAt,
                updatedAt);
    }

    /**
     * Ensures every imported {@code srs_cards} row in the active profile has a corresponding
     * {@code srs_words} parent row and non-null {@code word_id} link (supporting legacy v1 backups).
     *
     * @param now current UTC timestamp
     */
    public void syncBackupSrsWordsAndLinks(Instant now) {
        long profileId = ProfileContext.currentProfileId();
        String nowStr = now.toString();
        jdbcTemplate.update(
                "INSERT OR IGNORE INTO srs_words "
                        + "(profile_id, entry_id, enabled_facets_json, mastery_tier, marked_known, "
                        + "first_seen_at, burned_at, updated_at) "
                        + "SELECT profile_id, entry_id, '[\"' || group_concat(card_type, '\",\"') || '\"]', "
                        + "CASE "
                        + "  WHEN MAX(CASE WHEN state = 'review' AND (interval_days >= 180 "
                        + "    OR (fsrs_stability IS NOT NULL AND fsrs_stability >= 180.0)) THEN 1 ELSE 0 END) = 1 THEN 'burned' "
                        + "  WHEN MAX(CASE WHEN state = 'review' AND (interval_days >= 14 "
                        + "    OR (fsrs_stability IS NULL AND repetitions >= 3) "
                        + "    OR (fsrs_stability IS NOT NULL AND fsrs_stability >= 14.0)) THEN 1 ELSE 0 END) = 1 THEN 'mastered' "
                        + "  WHEN MAX(CASE WHEN state = 'review' AND interval_days >= 4 THEN 1 ELSE 0 END) = 1 THEN 'familiar' "
                        + "  WHEN MAX(CASE WHEN state != 'new' THEN 1 ELSE 0 END) = 1 THEN 'learning' "
                        + "  ELSE 'seen' "
                        + "END, 0, ?, NULL, ? "
                        + "FROM ("
                        + "  SELECT profile_id, entry_id, card_type, state, interval_days, repetitions, fsrs_stability "
                        + "  FROM srs_cards WHERE profile_id = ? "
                        + "  ORDER BY entry_id ASC, card_type ASC"
                        + ") GROUP BY profile_id, entry_id",
                nowStr,
                nowStr,
                profileId);
        jdbcTemplate.update(
                "UPDATE srs_cards SET word_id = ("
                        + "  SELECT w.id FROM srs_words w "
                        + "  WHERE w.profile_id = srs_cards.profile_id AND w.entry_id = srs_cards.entry_id"
                        + ") WHERE profile_id = ? AND word_id IS NULL",
                profileId);
    }

    /**
     * Sanitizes a list of facet tokens from JSON or backup payloads against {@link #VALID_BACKUP_FACETS}.
     *
     * @param raw raw facet list
     * @param fallback fallback list when input is null or yields no valid facets
     * @return immutable sanitized facet list
     */
    private List<String> sanitizeBackupFacets(List<String> raw, List<String> fallback) {
        if (raw == null || raw.isEmpty()) {
            return fallback;
        }
        LinkedHashSet<String> clean = new LinkedHashSet<>();
        for (String item : raw) {
            if (item != null) {
                String trimmed = item.trim();
                if (VALID_BACKUP_FACETS.contains(trimmed)) {
                    clean.add(trimmed);
                }
            }
        }
        return clean.isEmpty() ? fallback : List.copyOf(clean);
    }

    /**
     * Parses a JSON array string of facet names safely.
     *
     * @param raw JSON array string
     * @param fallback fallback list when parsing fails or yields no valid facets
     * @return sanitized list of facet names
     */
    private List<String> parseFacetListJson(String raw, List<String> fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            List<String> parsed = objectMapper.readValue(raw, new TypeReference<>() {
            });
            return sanitizeBackupFacets(parsed, fallback);
        } catch (RuntimeException ignored) {
            return fallback;
        }
    }

    /**
     * Serializes a list of facet names into a JSON array string.
     *
     * @param facets facet list to serialize
     * @return JSON array string
     */
    private String writeFacetListJson(List<String> facets) {
        try {
            return objectMapper.writeValueAsString(facets == null ? List.of() : facets);
        } catch (RuntimeException ignored) {
            return "[\"recognition\"]";
        }
    }

    /**
     * Trims a nullable string and converts blank values to {@code null}.
     *
     * @param value nullable string
     * @return trimmed non-empty string or {@code null}
     */
    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /**
     * Exports all personal vocabulary study notes for the active learner profile keyed by
     * {@code (simplified, hskLevel)}.
     *
     * @return list of portable entry note backup records
     */
    public List<BackupEntryNote> exportEntryNotes() {
        return jdbcTemplate.query(
                "SELECT e.simplified, e.hsk_level, n.note_text, n.updated_at "
                        + "FROM entry_notes n "
                        + "INNER JOIN hsk_entries e ON e.id = n.entry_id "
                        + "WHERE n.profile_id = ? "
                        + "ORDER BY e.hsk_level ASC, e.source_order ASC, n.id ASC",
                (rs, rowNum) -> new BackupEntryNote(
                        rs.getString("simplified"),
                        rs.getInt("hsk_level"),
                        rs.getString("note_text"),
                        rs.getString("updated_at")),
                ProfileContext.currentProfileId());
    }

    /**
     * Upserts a restored personal vocabulary study note matched by {@code (simplified, hskLevel)}
     * for the active learner profile.
     *
     * @param note backup entry note record
     * @return number of affected rows ({@code 0} if entry is unknown or note is blank)
     */
    public int upsertBackupEntryNote(BackupEntryNote note) {
        String trimmedNote = note.noteText() == null ? "" : note.noteText().trim();
        if (trimmedNote.isEmpty()) {
            return 0;
        }
        List<Long> ids = jdbcTemplate.queryForList(
                "SELECT id FROM hsk_entries WHERE simplified = ? AND hsk_level = ? ORDER BY id ASC LIMIT 1",
                Long.class,
                note.simplified(),
                note.hskLevel());
        if (ids.isEmpty()) {
            return 0;
        }
        String updatedAt = (note.updatedAt() == null || note.updatedAt().isBlank())
                ? Instant.now().toString()
                : note.updatedAt().trim();
        return jdbcTemplate.update(
                "INSERT INTO entry_notes (profile_id, entry_id, note_text, updated_at) "
                        + "VALUES (?, ?, ?, ?) "
                        + "ON CONFLICT(profile_id, entry_id) DO UPDATE SET "
                        + "note_text = excluded.note_text, updated_at = excluded.updated_at",
                ProfileContext.currentProfileId(),
                ids.get(0),
                trimmedNote,
                updatedAt);
    }

    /**
     * Exports all custom word lists and their tagged entries for the active learner profile using
     * portable natural keys.
     *
     * @return list of portable word list backup records
     */
    public List<BackupWordList> exportWordLists() {
        long profileId = ProfileContext.currentProfileId();
        Map<Long, List<BackupWordListEntry>> itemsByList = new LinkedHashMap<>();
        jdbcTemplate.query(
                "SELECT wli.list_id, e.simplified, e.hsk_level, wli.added_at "
                        + "FROM word_list_items wli "
                        + "INNER JOIN word_lists wl ON wl.id = wli.list_id "
                        + "INNER JOIN hsk_entries e ON e.id = wli.entry_id "
                        + "WHERE wl.profile_id = ? "
                        + "ORDER BY wli.list_id ASC, e.hsk_level ASC, e.source_order ASC",
                rs -> {
                    long listId = rs.getLong("list_id");
                    itemsByList.computeIfAbsent(listId, k -> new ArrayList<>())
                            .add(new BackupWordListEntry(
                                    rs.getString("simplified"),
                                    rs.getInt("hsk_level"),
                                    rs.getString("added_at")));
                },
                profileId);

        return jdbcTemplate.query(
                "SELECT id, name, description, created_at, updated_at "
                        + "FROM word_lists WHERE profile_id = ? ORDER BY id ASC",
                (rs, rowNum) -> {
                    long id = rs.getLong("id");
                    return new BackupWordList(
                            rs.getString("name"),
                            rs.getString("description"),
                            rs.getString("created_at"),
                            rs.getString("updated_at"),
                            List.copyOf(itemsByList.getOrDefault(id, List.of())));
                },
                profileId);
    }

    /**
     * Idempotently upserts a restored custom word list matched by list {@code name} within the
     * active learner profile, and restores each tagged vocabulary item matched by
     * {@code (simplified, hskLevel)}.
     *
     * @param wordList backup word list record
     * @return {@code 1} if the list was restored, or {@code 0} if name was blank
     */
    public int upsertBackupWordList(BackupWordList wordList) {
        long profileId = ProfileContext.currentProfileId();
        String name = wordList.name() == null ? "" : wordList.name().trim();
        if (name.isEmpty()) {
            return 0;
        }
        String description = wordList.description() == null ? "" : wordList.description().trim();
        String nowTs = Instant.now().toString();
        String createdAt = (wordList.createdAt() == null || wordList.createdAt().isBlank())
                ? nowTs
                : wordList.createdAt().trim();
        String updatedAt = (wordList.updatedAt() == null || wordList.updatedAt().isBlank())
                ? createdAt
                : wordList.updatedAt().trim();

        List<Long> existingIds = jdbcTemplate.queryForList(
                "SELECT id FROM word_lists WHERE profile_id = ? AND LOWER(name) = LOWER(?) "
                        + "ORDER BY id ASC LIMIT 1",
                Long.class,
                profileId,
                name);

        long listId;
        if (!existingIds.isEmpty()) {
            listId = existingIds.get(0);
            jdbcTemplate.update(
                    "UPDATE word_lists SET description = ?, updated_at = ? WHERE id = ? AND profile_id = ?",
                    description,
                    updatedAt,
                    listId,
                    profileId);
        } else {
            KeyHolder keyHolder = new GeneratedKeyHolder();
            jdbcTemplate.update(con -> {
                PreparedStatement ps = con.prepareStatement(
                        "INSERT INTO word_lists (profile_id, name, description, created_at, updated_at) "
                                + "VALUES (?, ?, ?, ?, ?)",
                        new String[]{"id"});
                ps.setLong(1, profileId);
                ps.setString(2, name);
                ps.setString(3, description);
                ps.setString(4, createdAt);
                ps.setString(5, updatedAt);
                return ps;
            }, keyHolder);
            Number key = keyHolder.getKey();
            if (key == null) {
                return 0;
            }
            listId = key.longValue();
        }

        if (wordList.items() != null) {
            for (BackupWordListEntry item : wordList.items()) {
                List<Long> entryIds = jdbcTemplate.queryForList(
                        "SELECT id FROM hsk_entries WHERE simplified = ? AND hsk_level = ? ORDER BY id ASC LIMIT 1",
                        Long.class,
                        item.simplified(),
                        item.hskLevel());
                if (entryIds.isEmpty()) {
                    continue;
                }
                String addedAt = (item.addedAt() == null || item.addedAt().isBlank())
                        ? updatedAt
                        : item.addedAt().trim();
                jdbcTemplate.update(
                        "INSERT INTO word_list_items (list_id, entry_id, added_at) VALUES (?, ?, ?) "
                                + "ON CONFLICT(list_id, entry_id) DO UPDATE SET added_at = excluded.added_at",
                        listId,
                        entryIds.get(0),
                        addedAt);
            }
        }
        return 1;
    }

    /**
     * Exports all SRS review logs for the active profile keyed by portable card identity
     * {@code (simplified, hskLevel, cardType)}.
     *
     * @return list of portable review log backup records
     */
    public List<BackupReviewLog> exportReviewLogs() {
        return jdbcTemplate.query(
                "SELECT e.simplified, e.hsk_level, c.card_type, rl.rating, rl.response_time_ms, rl.reviewed_at "
                        + "FROM review_logs rl "
                        + "INNER JOIN srs_cards c ON c.id = rl.card_id "
                        + "INNER JOIN hsk_entries e ON e.id = c.entry_id "
                        + "WHERE rl.profile_id = ? "
                        + "ORDER BY rl.id ASC",
                (rs, rowNum) -> new BackupReviewLog(
                        rs.getString("simplified"),
                        rs.getInt("hsk_level"),
                        rs.getString("card_type"),
                        rs.getInt("rating"),
                        rs.getLong("response_time_ms"),
                        rs.getString("reviewed_at")),
                ProfileContext.currentProfileId());
    }

    /**
     * Idempotently inserts a restored SRS review log row matched by {@code (simplified, hskLevel, cardType)}
     * and deduplicated on {@code (profile_id, card_id, reviewed_at)}.
     *
     * @param log backup review log record
     * @return number of inserted rows ({@code 0} if card is missing or row already exists)
     */
    public int insertBackupReviewLog(BackupReviewLog log) {
        long profileId = ProfileContext.currentProfileId();
        List<Long> cardIds = jdbcTemplate.queryForList(
                "SELECT c.id FROM srs_cards c "
                        + "INNER JOIN hsk_entries e ON e.id = c.entry_id "
                        + "WHERE c.profile_id = ? AND e.simplified = ? AND e.hsk_level = ? AND c.card_type = ? "
                        + "ORDER BY c.id ASC LIMIT 1",
                Long.class,
                profileId,
                log.simplified(),
                log.hskLevel(),
                log.cardType());
        if (cardIds.isEmpty()) {
            return 0;
        }
        long cardId = cardIds.get(0);
        return jdbcTemplate.update(
                "INSERT INTO review_logs (profile_id, card_id, rating, response_time_ms, reviewed_at) "
                        + "SELECT ?, ?, ?, ?, ? "
                        + "WHERE NOT EXISTS ("
                        + "  SELECT 1 FROM review_logs WHERE profile_id = ? AND card_id = ? AND reviewed_at = ?"
                        + ")",
                profileId,
                cardId,
                Math.clamp(log.rating(), 1, 4),
                Math.max(0L, log.responseTimeMs()),
                log.reviewedAt(),
                profileId,
                cardId,
                log.reviewedAt());
    }

    /**
     * Exports all quiz and timed mock HSK exam sessions (including graded answers) for the active
     * profile using portable natural keys.
     *
     * @return list of portable quiz session backup records
     */
    public List<BackupQuizSession> exportQuizSessions() {
        long profileId = ProfileContext.currentProfileId();
        Map<Long, List<BackupQuizAnswer>> answersBySession = new LinkedHashMap<>();
        jdbcTemplate.query(
                "SELECT qa.session_id, e.simplified, e.hsk_level, qa.question_type, qa.prompt_text, "
                        + "qa.expected_answer, qa.submitted_answer, qa.is_correct, qa.answered_at "
                        + "FROM quiz_answers qa "
                        + "INNER JOIN quiz_sessions qs ON qs.id = qa.session_id "
                        + "INNER JOIN hsk_entries e ON e.id = qa.entry_id "
                        + "WHERE qs.profile_id = ? "
                        + "ORDER BY qa.session_id ASC, qa.id ASC",
                rs -> {
                    long sessionId = rs.getLong("session_id");
                    answersBySession.computeIfAbsent(sessionId, ignored -> new ArrayList<>())
                            .add(new BackupQuizAnswer(
                                    rs.getString("simplified"),
                                    rs.getInt("hsk_level"),
                                    rs.getString("question_type"),
                                    rs.getString("prompt_text"),
                                    rs.getString("expected_answer"),
                                    rs.getString("submitted_answer"),
                                    rs.getInt("is_correct") != 0,
                                    rs.getString("answered_at")));
                },
                profileId);

        return jdbcTemplate.query(
                "SELECT qs.id, qs.hsk_level_filter, qs.quiz_mode, qs.total_questions, qs.correct_count, "
                        + "qs.started_at, qs.completed_at, l.slug AS lesson_slug, "
                        + "qs.time_limit_seconds, qs.elapsed_seconds, qs.section_scores_json "
                        + "FROM quiz_sessions qs "
                        + "LEFT JOIN lessons l ON l.id = qs.lesson_id "
                        + "WHERE qs.profile_id = ? "
                        + "ORDER BY qs.id ASC",
                (rs, rowNum) -> {
                    long id = rs.getLong("id");
                    int rawTimeLimit = rs.getInt("time_limit_seconds");
                    Integer timeLimit = rs.wasNull() ? null : rawTimeLimit;
                    int rawElapsed = rs.getInt("elapsed_seconds");
                    Integer elapsed = rs.wasNull() ? null : rawElapsed;
                    return new BackupQuizSession(
                            rs.getInt("hsk_level_filter"),
                            rs.getString("quiz_mode"),
                            rs.getInt("total_questions"),
                            rs.getInt("correct_count"),
                            rs.getString("started_at"),
                            rs.getString("completed_at"),
                            rs.getString("lesson_slug"),
                            timeLimit,
                            elapsed,
                            rs.getString("section_scores_json"),
                            List.copyOf(answersBySession.getOrDefault(id, List.of())));
                },
                profileId);
    }

    /**
     * Idempotently inserts a restored quiz or mock exam session (and its child answers) using
     * conflict-safe insertion backed by the composite unique index on
     * {@code (profile_id, quiz_mode, started_at)}.
     *
     * @param session backup quiz session record
     * @return {@code 1} if inserted, or {@code 0} if already present
     */
    public int insertBackupQuizSession(BackupQuizSession session) {
        long profileId = ProfileContext.currentProfileId();
        Long lessonId = null;
        if (session.lessonSlug() != null && !session.lessonSlug().isBlank()) {
            List<Long> lessonIds = jdbcTemplate.queryForList(
                    "SELECT id FROM lessons WHERE slug = ? LIMIT 1",
                    Long.class,
                    session.lessonSlug().trim());
            if (!lessonIds.isEmpty()) {
                lessonId = lessonIds.get(0);
            }
        }
        Long finalLessonId = lessonId;
        String completedAt = (session.completedAt() == null || session.completedAt().isBlank())
                ? null
                : session.completedAt().trim();
        KeyHolder keyHolder = new GeneratedKeyHolder();
        int inserted = jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT OR IGNORE INTO quiz_sessions "
                            + "(profile_id, hsk_level_filter, quiz_mode, total_questions, correct_count, "
                            + "started_at, completed_at, lesson_id, time_limit_seconds, elapsed_seconds, "
                            + "section_scores_json) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    new String[]{"id"});
            ps.setLong(1, profileId);
            ps.setInt(2, session.hskLevelFilter());
            ps.setString(3, session.quizMode());
            ps.setInt(4, session.totalQuestions());
            ps.setInt(5, Math.min(session.correctCount(), session.totalQuestions()));
            ps.setString(6, session.startedAt());
            if (completedAt == null) {
                ps.setNull(7, Types.VARCHAR);
            } else {
                ps.setString(7, completedAt);
            }
            if (finalLessonId == null) {
                ps.setNull(8, Types.INTEGER);
            } else {
                ps.setLong(8, finalLessonId);
            }
            if (session.timeLimitSeconds() == null) {
                ps.setNull(9, Types.INTEGER);
            } else {
                ps.setInt(9, Math.max(0, session.timeLimitSeconds()));
            }
            if (session.elapsedSeconds() == null) {
                ps.setNull(10, Types.INTEGER);
            } else {
                ps.setInt(10, Math.max(0, session.elapsedSeconds()));
            }
            if (session.sectionScoresJson() == null) {
                ps.setNull(11, Types.VARCHAR);
            } else {
                ps.setString(11, session.sectionScoresJson());
            }
            return ps;
        }, keyHolder);
        if (inserted == 0) {
            return 0;
        }

        Number key = keyHolder.getKey();
        if (key != null && session.answers() != null) {
            long sessionId = key.longValue();
            for (BackupQuizAnswer ans : session.answers()) {
                List<Long> entryIds = jdbcTemplate.queryForList(
                        "SELECT id FROM hsk_entries WHERE simplified = ? AND hsk_level = ? ORDER BY id ASC LIMIT 1",
                        Long.class,
                        ans.simplified(),
                        ans.hskLevel());
                if (entryIds.isEmpty()) {
                    continue;
                }
                jdbcTemplate.update(
                        "INSERT INTO quiz_answers "
                                + "(session_id, entry_id, question_type, prompt_text, expected_answer, "
                                + "submitted_answer, is_correct, answered_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                        sessionId,
                        entryIds.get(0),
                        ans.questionType(),
                        ans.promptText(),
                        ans.expectedAnswer(),
                        ans.submittedAnswer(),
                        ans.correct() ? 1 : 0,
                        ans.answeredAt());
            }
        }
        return inserted;
    }

    /**
     * Reads a nullable {@code REAL} column as a boxed {@link Double}.
     *
     * @param rs JDBC result set
     * @param column column name
     * @return boxed double value, or {@code null} if SQL {@code NULL}
     * @throws SQLException if column reading fails
     */
    private Double getNullableDouble(ResultSet rs, String column) throws SQLException {
        double value = rs.getDouble(column);
        return rs.wasNull() ? null : value;
    }

    /**
     * Returns the supplied finite double value or {@code null} when null or non-finite.
     *
     * @param value candidate boxed double
     * @return finite double value, or {@code null}
     */
    private Double sanitizeFiniteDouble(Double value) {
        return (value == null || !Double.isFinite(value)) ? null : value;
    }

    /**
     * Clamps a finite double to {@code [min, max]}, substituting {@code fallback} if {@code NaN} or
     * infinite.
     *
     * @param value candidate double
     * @param min inclusive lower bound
     * @param max inclusive upper bound
     * @param fallback default value when {@code value} is non-finite
     * @return bounded finite double
     */
    private double clampFinite(double value, double min, double max, double fallback) {
        return Double.isFinite(value) ? Math.clamp(value, min, max) : fallback;
    }

    /**
     * Rounds a floating-point metric to three decimal places.
     *
     * @param value raw ratio
     * @return rounded value
     */
    private double roundThreeDecimals(double value) {
        return Math.round(value * 1000.0) / 1000.0;
    }

    /**
     * Loads the active learner profile's configured daily SRS review limit, defaulting to
     * {@code 100} when no custom settings row exists.
     *
     * @return daily review limit
     */
    public int loadDailyReviewLimit() {
        List<Integer> rows = jdbcTemplate.queryForList(
                "SELECT daily_review_limit FROM user_settings WHERE profile_id = ?",
                Integer.class,
                ProfileContext.currentProfileId());
        if (rows.isEmpty() || rows.get(0) == null || rows.get(0) < 1) {
            return 100;
        }
        return rows.get(0);
    }

    /**
     * Counts handwriting attempts logged by the active learner profile on a UTC date.
     *
     * @param utcDatePrefix {@code YYYY-MM-DD} UTC date string
     * @return handwriting attempt count today
     */
    public long countHandwritingAttemptsToday(String utcDatePrefix) {
        Long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM handwriting_attempts WHERE profile_id = ? AND attempted_at LIKE ?",
                Long.class,
                ProfileContext.currentProfileId(),
                utcDatePrefix + "%");
        return count == null ? 0L : count;
    }

    /**
     * Counts completed practice quiz sessions logged by the active learner profile on a UTC date.
     *
     * @param utcDatePrefix {@code YYYY-MM-DD} UTC date string
     * @return completed quiz count today
     */
    public long countCompletedQuizzesToday(String utcDatePrefix) {
        Long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM quiz_sessions "
                        + "WHERE profile_id = ? AND completed_at IS NOT NULL AND completed_at LIKE ?",
                Long.class,
                ProfileContext.currentProfileId(),
                utcDatePrefix + "%");
        return count == null ? 0L : count;
    }

    /**
     * Checks whether the active learner profile recorded any lesson progress update on a UTC date.
     *
     * @param utcDatePrefix {@code YYYY-MM-DD} UTC date string
     * @return {@code true} if at least one lesson progress row was updated on {@code utcDatePrefix}
     */
    public boolean hasLessonActivityToday(String utcDatePrefix) {
        Long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM lesson_progress WHERE profile_id = ? AND updated_at LIKE ?",
                Long.class,
                ProfileContext.currentProfileId(),
                utcDatePrefix + "%");
        return count != null && count > 0L;
    }

    /**
     * Finds the active profile's next recommended lesson, preferring the earliest
     * {@code in_progress} lesson before falling back to the earliest {@code not_started} lesson.
     *
     * @return optional recommended lesson snapshot, empty when all lessons are completed
     */
    public Optional<RecommendedLessonSnapshot> findNextRecommendedLesson() {
        long profileId = ProfileContext.currentProfileId();
        List<RecommendedLessonSnapshot> inProgress = jdbcTemplate.query(
                "SELECT l.id, l.hsk_level, l.lesson_number, l.title, p.status, p.current_step, l.estimated_minutes "
                        + "FROM lessons l "
                        + "INNER JOIN lesson_progress p ON p.lesson_id = l.id AND p.profile_id = ? "
                        + "WHERE p.status = 'in_progress' "
                        + "ORDER BY l.hsk_level ASC, l.lesson_number ASC LIMIT 1",
                (rs, rowNum) -> new RecommendedLessonSnapshot(
                        rs.getLong("id"),
                        rs.getInt("hsk_level"),
                        rs.getInt("lesson_number"),
                        rs.getString("title"),
                        rs.getString("status"),
                        rs.getInt("current_step"),
                        rs.getInt("estimated_minutes")),
                profileId);
        if (!inProgress.isEmpty()) {
            return Optional.of(inProgress.get(0));
        }
        List<RecommendedLessonSnapshot> notStarted = jdbcTemplate.query(
                "SELECT l.id, l.hsk_level, l.lesson_number, l.title, "
                        + "COALESCE(p.status, 'not_started') AS status, "
                        + "COALESCE(p.current_step, 0) AS current_step, "
                        + "l.estimated_minutes "
                        + "FROM lessons l "
                        + "LEFT JOIN lesson_progress p ON p.lesson_id = l.id AND p.profile_id = ? "
                        + "WHERE COALESCE(p.status, 'not_started') = 'not_started' "
                        + "ORDER BY l.hsk_level ASC, l.lesson_number ASC LIMIT 1",
                (rs, rowNum) -> new RecommendedLessonSnapshot(
                        rs.getLong("id"),
                        rs.getInt("hsk_level"),
                        rs.getInt("lesson_number"),
                        rs.getString("title"),
                        rs.getString("status"),
                        rs.getInt("current_step"),
                        rs.getInt("estimated_minutes")),
                profileId);
        return notStarted.stream().findFirst();
    }

    /**
     * Internal handwriting statistics projection.
     *
     * @param attempts total attempt count
     * @param passRate pass rate in {@code [0, 1]}
     * @param orderRate strict stroke order match rate in {@code [0, 1]}
     * @param charsCount distinct practiced characters
     */
    public record HandwritingStats(long attempts, double passRate, double orderRate, long charsCount) {
    }

    /**
     * Internal quiz statistics projection.
     *
     * @param completed completed quiz count
     * @param avgScore average quiz score in {@code [0, 1]}
     */
    public record QuizStats(long completed, double avgScore) {
    }

    /**
     * Internal speech evaluation statistics projection.
     *
     * @param attempts total speech attempt count
     * @param passRate pass rate in {@code [0, 1]}
     * @param avgOverallScore average overall pronunciation score in {@code [0, 1]}
     * @param avgToneScore average tone accuracy score in {@code [0, 1]}
     */
    public record SpeechStats(long attempts, double passRate, double avgOverallScore, double avgToneScore) {
    }

    /**
     * Lightweight projection of the learner's next recommended curriculum lesson.
     *
     * @param lessonId lesson primary key
     * @param hskLevel HSK level ({@code 1..7})
     * @param lessonNumber unit number within the level
     * @param title lesson title
     * @param status progress status ({@code in_progress} or {@code not_started})
     * @param currentStep zero-based current step index
     * @param estimatedMinutes estimated lesson duration in minutes
     */
    public record RecommendedLessonSnapshot(
            long lessonId,
            int hskLevel,
            int lessonNumber,
            String title,
            String status,
            int currentStep,
            int estimatedMinutes) {
    }
}
