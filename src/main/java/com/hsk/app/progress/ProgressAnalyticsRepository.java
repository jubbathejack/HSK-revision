package com.hsk.app.progress;

import com.hsk.app.profile.ProfileContext;
import com.hsk.app.progress.ProgressAnalyticsModels.DueForecastDayDto;
import com.hsk.app.progress.ProgressAnalyticsModels.ExamReadinessDto;
import com.hsk.app.progress.ProgressAnalyticsModels.HandwritingMasteryDto;
import com.hsk.app.progress.ProgressAnalyticsModels.HeatmapDayDto;
import com.hsk.app.progress.ProgressAnalyticsModels.LevelHandwritingDto;
import com.hsk.app.progress.ProgressAnalyticsModels.MockExamHistoryDto;
import com.hsk.app.progress.ProgressAnalyticsModels.SectionScoreDto;
import com.hsk.app.progress.ProgressAnalyticsModels.SkillAxisDto;
import com.hsk.app.progress.ProgressAnalyticsModels.ToneAccuracyDto;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.time.format.TextStyle;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * JDBC repository computing profile-scoped study analytics: daily activity heatmaps, 7-day SRS due
 * forecasts, per-tone speaking accuracy, distinct Hanzi handwriting mastery, and recent mock HSK
 * exam history.
 */
@Repository
public class ProgressAnalyticsRepository {

    /**
     * Passing score threshold for mock HSK exams (60%).
     */
    private static final double MOCK_EXAM_PASS_THRESHOLD = 0.60;

    /**
     * Number of forecast days returned in the SRS due forecast (today + next 6 days).
     */
    private static final int FORECAST_DAYS = 7;

    /**
     * Maximum number of recent completed mock exams returned.
     */
    private static final int RECENT_MOCK_EXAMS_LIMIT = 10;

    /**
     * Maximum historical speech attempt rows inspected when aggregating per-tone mastery.
     */
    private static final int MAX_SPEECH_ATTEMPTS_FOR_TONES = 5000;

    /**
     * Human-readable labels for Mandarin tones {@code 1..5}.
     */
    private static final String[] TONE_LABELS = {
        "",
        "Tone 1",
        "Tone 2",
        "Tone 3",
        "Tone 4",
        "Neutral"
    };

    /**
     * JDBC template connected to SQLite.
     */
    private final JdbcTemplate jdbcTemplate;

    /**
     * Jackson 3 JSON mapper used to parse persisted syllable and mock exam section JSON payloads.
     */
    private final ObjectMapper objectMapper;

    /**
     * Constructs the progress analytics repository.
     *
     * @param jdbcTemplate JDBC template
     * @param objectMapper Jackson 3 JSON mapper
     */
    public ProgressAnalyticsRepository(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    /**
     * Aggregates daily study activity across flashcard reviews, handwriting attempts, completed quiz
     * sessions, and speech evaluation attempts for the active learner profile over the trailing
     * {@code days} UTC calendar days (inclusive of today).
     *
     * @param days number of UTC days to include
     * @return chronologically ordered daily heatmap entries
     */
    public List<HeatmapDayDto> loadStudyHeatmap(int days) {
        long profileId = ProfileContext.currentProfileId();
        LocalDate todayUtc = LocalDate.now(ZoneOffset.UTC);
        LocalDate startDate = todayUtc.minusDays(days - 1L);
        String startPrefix = startDate.toString();

        Map<String, int[]> countsByDay = new HashMap<>();

        queryDayCounts(
                "SELECT substr(reviewed_at, 1, 10) AS d, COUNT(*) AS cnt FROM review_logs "
                        + "WHERE profile_id = ? AND substr(reviewed_at, 1, 10) >= ? GROUP BY d",
                profileId, startPrefix, countsByDay, 0);

        queryDayCounts(
                "SELECT substr(attempted_at, 1, 10) AS d, COUNT(*) AS cnt FROM handwriting_attempts "
                        + "WHERE profile_id = ? AND substr(attempted_at, 1, 10) >= ? GROUP BY d",
                profileId, startPrefix, countsByDay, 1);

        queryDayCounts(
                "SELECT substr(COALESCE(completed_at, started_at), 1, 10) AS d, COUNT(*) AS cnt "
                        + "FROM quiz_sessions "
                        + "WHERE profile_id = ? AND completed_at IS NOT NULL "
                        + "AND substr(COALESCE(completed_at, started_at), 1, 10) >= ? GROUP BY d",
                profileId, startPrefix, countsByDay, 2);

        queryDayCounts(
                "SELECT substr(attempted_at, 1, 10) AS d, COUNT(*) AS cnt FROM speech_attempts "
                        + "WHERE profile_id = ? AND substr(attempted_at, 1, 10) >= ? GROUP BY d",
                profileId, startPrefix, countsByDay, 3);

        List<HeatmapDayDto> result = new ArrayList<>(days);
        for (int i = 0; i < days; i++) {
            String dateStr = startDate.plusDays(i).toString();
            int[] buckets = countsByDay.get(dateStr);
            int reviews = buckets == null ? 0 : buckets[0];
            int handwriting = buckets == null ? 0 : buckets[1];
            int quizzes = buckets == null ? 0 : buckets[2];
            int speech = buckets == null ? 0 : buckets[3];
            int total = reviews + handwriting + quizzes + speech;
            result.add(new HeatmapDayDto(
                    dateStr,
                    total,
                    computeIntensityLevel(total),
                    reviews,
                    handwriting,
                    quizzes,
                    speech));
        }
        return List.copyOf(result);
    }

    /**
     * Computes a 7-day SRS due forecast starting today (UTC), where today's bucket includes overdue
     * review cards and days 1..6 count cards scheduled for each respective UTC date. Automatically
     * excludes suspended cards when the {@code srs_cards.suspended} column is present.
     *
     * @return 7-element forecast list starting today
     */
    public List<DueForecastDayDto> loadDueForecast() {
        long profileId = ProfileContext.currentProfileId();
        LocalDate todayUtc = LocalDate.now(ZoneOffset.UTC);
        String todayStr = todayUtc.toString();
        String endStr = todayUtc.plusDays(FORECAST_DAYS - 1L).toString();

        boolean hasSuspended = hasSrsSuspendedColumn();
        String suspendedClause = hasSuspended ? " AND COALESCE(suspended, 0) = 0" : "";

        Long todayAndOverdue = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM srs_cards "
                        + "WHERE profile_id = ? AND state != 'new' "
                        + "AND substr(due_at, 1, 10) <= ?" + suspendedClause,
                Long.class,
                profileId,
                todayStr);

        Map<String, Long> futureCounts = new HashMap<>();
        jdbcTemplate.query(
                "SELECT substr(due_at, 1, 10) AS d, COUNT(*) AS cnt FROM srs_cards "
                        + "WHERE profile_id = ? AND state != 'new' "
                        + "AND substr(due_at, 1, 10) > ? AND substr(due_at, 1, 10) <= ?"
                        + suspendedClause + " GROUP BY d",
                rs -> {
                    String day = rs.getString("d");
                    if (day != null) {
                        futureCounts.put(day, rs.getLong("cnt"));
                    }
                },
                profileId,
                todayStr,
                endStr);

        List<DueForecastDayDto> forecast = new ArrayList<>(FORECAST_DAYS);
        for (int offset = 0; offset < FORECAST_DAYS; offset++) {
            LocalDate day = todayUtc.plusDays(offset);
            String dateStr = day.toString();
            String label = formatForecastLabel(day, offset);
            long count = offset == 0
                    ? (todayAndOverdue == null ? 0L : todayAndOverdue)
                    : futureCounts.getOrDefault(dateStr, 0L);
            forecast.add(new DueForecastDayDto(dateStr, label, count));
        }
        return List.copyOf(forecast);
    }

    /**
     * Aggregates per-tone pronunciation accuracy for tones {@code 1..5} by parsing
     * {@code speech_attempts.syllable_details_json} for the active learner profile.
     *
     * @return 5-element ordered list for Tone 1, Tone 2, Tone 3, Tone 4, and Neutral
     */
    public List<ToneAccuracyDto> loadToneMastery() {
        long profileId = ProfileContext.currentProfileId();
        List<String> rawPayloads = jdbcTemplate.queryForList(
                "SELECT syllable_details_json FROM speech_attempts "
                        + "WHERE profile_id = ? ORDER BY id DESC LIMIT ?",
                String.class,
                profileId,
                MAX_SPEECH_ATTEMPTS_FOR_TONES);

        int[] samples = new int[6];
        int[] passes = new int[6];

        for (String json : rawPayloads) {
            if (json == null || json.isBlank()) {
                continue;
            }
            try {
                JsonNode root = objectMapper.readTree(json);
                if (root == null || !root.isArray()) {
                    continue;
                }
                for (JsonNode syllable : root) {
                    int tone = syllable.path("spokenExpectedTone").asInt(0);
                    if (tone < 1 || tone > 5) {
                        tone = syllable.path("expectedTone").asInt(0);
                    }
                    if (tone >= 1 && tone <= 5) {
                        samples[tone]++;
                        if (syllable.path("toneCorrect").asBoolean(false)) {
                            passes[tone]++;
                        }
                    }
                }
            } catch (Exception ignored) {
                // Skip malformed legacy JSON payloads defensively.
            }
        }

        List<ToneAccuracyDto> results = new ArrayList<>(5);
        for (int tone = 1; tone <= 5; tone++) {
            int sampleCount = samples[tone];
            int passCount = passes[tone];
            Double accuracy = sampleCount == 0
                    ? null
                    : roundThreeDecimals((double) passCount / sampleCount);
            results.add(new ToneAccuracyDto(tone, TONE_LABELS[tone], sampleCount, passCount, accuracy));
        }
        return List.copyOf(results);
    }

    /**
     * Loads distinct Hanzi handwriting mastery overall and per HSK level ({@code 1..7}) for the
     * active learner profile by joining {@code hanzi_characters} with {@code handwriting_attempts}.
     *
     * @return overall and per-level distinct handwriting mastery summary
     */
    public HandwritingMasteryDto loadHandwritingMastery() {
        long profileId = ProfileContext.currentProfileId();
        List<LevelHandwritingDto> byLevel = jdbcTemplate.query(
                "SELECT hc.first_hsk_level AS hsk_level, "
                        + "COUNT(DISTINCT hc.char_utf8) AS total_chars, "
                        + "COUNT(DISTINCT CASE WHEN ha.id IS NOT NULL THEN hc.char_utf8 END) AS practiced_chars, "
                        + "COUNT(DISTINCT CASE WHEN ha.passed = 1 THEN hc.char_utf8 END) AS passed_chars "
                        + "FROM hanzi_characters hc "
                        + "LEFT JOIN handwriting_attempts ha "
                        + "  ON ha.char_utf8 = hc.char_utf8 AND ha.profile_id = ? "
                        + "WHERE hc.first_hsk_level IS NOT NULL AND hc.first_hsk_level BETWEEN 1 AND 7 "
                        + "GROUP BY hc.first_hsk_level "
                        + "ORDER BY hc.first_hsk_level ASC",
                (rs, rowNum) -> new LevelHandwritingDto(
                        rs.getInt("hsk_level"),
                        rs.getLong("total_chars"),
                        rs.getLong("practiced_chars"),
                        rs.getLong("passed_chars")),
                profileId);

        long totalHsk = 0L;
        long totalPracticed = 0L;
        long totalPassed = 0L;
        for (LevelHandwritingDto row : byLevel) {
            totalHsk += row.totalCharacters();
            totalPracticed += row.practicedCharacters();
            totalPassed += row.passedCharacters();
        }
        return new HandwritingMasteryDto(totalPassed, totalHsk, totalPracticed, List.copyOf(byLevel));
    }

    /**
     * Loads up to the 10 most recent completed timed mock HSK exams for the active learner profile,
     * decoding persisted {@code section_scores_json} arrays.
     *
     * @return recent mock exam history entries ordered most recent first
     */
    public List<MockExamHistoryDto> loadRecentMockExams() {
        long profileId = ProfileContext.currentProfileId();
        return jdbcTemplate.query(
                "SELECT id, hsk_level_filter, total_questions, correct_count, "
                        + "elapsed_seconds, time_limit_seconds, completed_at, section_scores_json "
                        + "FROM quiz_sessions "
                        + "WHERE profile_id = ? AND completed_at IS NOT NULL "
                        + "AND quiz_mode LIKE 'mock_exam_hsk%' "
                        + "ORDER BY completed_at DESC, id DESC LIMIT ?",
                (rs, rowNum) -> {
                    int total = rs.getInt("total_questions");
                    int correct = rs.getInt("correct_count");
                    double score = total <= 0 ? 0.0 : roundThreeDecimals((double) correct / total);
                    int rawElapsed = rs.getInt("elapsed_seconds");
                    Integer elapsed = rs.wasNull() ? null : rawElapsed;
                    int rawLimit = rs.getInt("time_limit_seconds");
                    Integer limit = rs.wasNull() ? null : rawLimit;
                    List<SectionScoreDto> sections = parseSectionScores(rs.getString("section_scores_json"));
                    return new MockExamHistoryDto(
                            rs.getLong("id"),
                            rs.getInt("hsk_level_filter"),
                            total,
                            correct,
                            score,
                            score >= MOCK_EXAM_PASS_THRESHOLD,
                            elapsed,
                            limit,
                            rs.getString("completed_at"),
                            sections);
                },
                profileId,
                RECENT_MOCK_EXAMS_LIMIT);
    }

    /**
     * Executes a grouped date-count SQL query and adds counts into the specified bucket index of
     * {@code countsByDay}.
     *
     * @param sql grouped query selecting {@code d} and {@code cnt}
     * @param profileId active profile ID
     * @param startDatePrefix inclusive minimum {@code YYYY-MM-DD} UTC date
     * @param countsByDay accumulator map from UTC date to 4-element counter array
     * @param bucketIndex index in {@code 0..3} (reviews, handwriting, quizzes, speech)
     */
    private void queryDayCounts(
            String sql,
            long profileId,
            String startDatePrefix,
            Map<String, int[]> countsByDay,
            int bucketIndex) {
        jdbcTemplate.query(
                sql,
                rs -> {
                    String dateStr = rs.getString("d");
                    int count = rs.getInt("cnt");
                    if (dateStr != null && dateStr.length() == 10 && count > 0) {
                        int[] buckets = countsByDay.computeIfAbsent(dateStr, k -> new int[4]);
                        buckets[bucketIndex] += count;
                    }
                },
                profileId,
                startDatePrefix);
    }

    /**
     * Checks SQLite table metadata to determine whether {@code srs_cards} contains the optional
     * {@code suspended} column added by SRS ergonomics migrations.
     *
     * @return {@code true} if {@code srs_cards.suspended} exists
     */
    private boolean hasSrsSuspendedColumn() {
        List<String> columnNames = jdbcTemplate.query(
                "PRAGMA table_info(srs_cards)",
                (rs, rowNum) -> rs.getString("name"));
        for (String col : columnNames) {
            if ("suspended".equalsIgnoreCase(col)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Parses a persisted {@code section_scores_json} string into an immutable list of
     * {@link SectionScoreDto} items.
     *
     * @param json serialized JSON array or {@code null}
     * @return decoded section scores, or an empty list if blank or invalid
     */
    private List<SectionScoreDto> parseSectionScores(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<SectionScoreDto> parsed = objectMapper.readValue(json, new TypeReference<>() {
            });
            return parsed == null ? List.of() : List.copyOf(parsed);
        } catch (Exception ignored) {
            return List.of();
        }
    }

    /**
     * Maps a daily total activity count to a discrete heatmap intensity tier in {@code 0..4}.
     *
     * @param totalCount total actions recorded on one UTC day
     * @return intensity level ({@code 0} for none, {@code 1..4} for increasing activity)
     */
    private int computeIntensityLevel(int totalCount) {
        if (totalCount <= 0) {
            return 0;
        }
        if (totalCount <= 4) {
            return 1;
        }
        if (totalCount <= 14) {
            return 2;
        }
        if (totalCount <= 29) {
            return 3;
        }
        return 4;
    }

    /**
     * Builds a short human-readable label for a forecast day offset from today.
     *
     * @param day UTC forecast date
     * @param offset zero-based day offset from today
     * @return {@code "Today"}, {@code "Tomorrow"}, or 3-letter English weekday name
     */
    private String formatForecastLabel(LocalDate day, int offset) {
        if (offset == 0) {
            return "Today";
        }
        if (offset == 1) {
            return "Tomorrow";
        }
        return day.getDayOfWeek().getDisplayName(TextStyle.SHORT, Locale.ENGLISH);
    }

    /**
     * Loads target-level exam readiness percentage, rolling 14d/30d study velocity, projected ready
     * date, target exam daily pacing, and 5-axis skill radar metrics for the active learner profile.
     *
     * @return immutable {@link ExamReadinessDto} snapshot
     */
    public ExamReadinessDto loadExamReadiness() {
        long profileId = ProfileContext.currentProfileId();
        TargetPrefs prefs = loadTargetPrefs(profileId);
        int targetLevel = Math.clamp(prefs.targetHskLevel(), 1, 7);
        String targetLabel = targetLevel >= 7 ? "HSK 7–9" : "HSK " + targetLevel;

        long totalTargetWords = queryCount(
                "SELECT COUNT(*) FROM hsk_entries WHERE hsk_level = ?", targetLevel);
        long masteredTargetWords = queryCount(
                "SELECT COUNT(DISTINCT sc.entry_id) FROM srs_cards sc "
                        + "INNER JOIN hsk_entries e ON e.id = sc.entry_id "
                        + "WHERE sc.profile_id = ? AND e.hsk_level = ? "
                        + "AND (sc.interval_days >= 14 OR sc.repetitions >= 3)",
                profileId, targetLevel);
        long learningTargetWords = queryCount(
                "SELECT COUNT(DISTINCT sc.entry_id) FROM srs_cards sc "
                        + "INNER JOIN hsk_entries e ON e.id = sc.entry_id "
                        + "WHERE sc.profile_id = ? AND e.hsk_level = ? "
                        + "AND sc.state != 'new' "
                        + "AND NOT (sc.interval_days >= 14 OR sc.repetitions >= 3) "
                        + "AND sc.entry_id NOT IN ("
                        + "  SELECT sc2.entry_id FROM srs_cards sc2 "
                        + "  WHERE sc2.profile_id = ? AND (sc2.interval_days >= 14 OR sc2.repetitions >= 3)"
                        + ")",
                profileId, targetLevel, profileId);

        long totalTargetLessons = queryCount(
                "SELECT COUNT(*) FROM lessons WHERE hsk_level = ?", targetLevel);
        long completedTargetLessons = queryCount(
                "SELECT COUNT(*) FROM lesson_progress lp "
                        + "INNER JOIN lessons l ON l.id = lp.lesson_id "
                        + "WHERE lp.profile_id = ? AND l.hsk_level = ? AND lp.status = 'completed'",
                profileId, targetLevel);

        long totalTargetChars = queryCount(
                "SELECT COUNT(*) FROM hanzi_characters WHERE first_hsk_level = ?", targetLevel);
        long passedTargetChars = queryCount(
                "SELECT COUNT(DISTINCT ha.char_utf8) FROM handwriting_attempts ha "
                        + "INNER JOIN hanzi_characters hc ON hc.char_utf8 = ha.char_utf8 "
                        + "WHERE ha.profile_id = ? AND hc.first_hsk_level = ? AND ha.passed = 1",
                profileId, targetLevel);

        Instant now = Instant.now();
        LocalDate todayUtc = LocalDate.ofInstant(now, ZoneOffset.UTC);
        String cutoff14d = todayUtc.minusDays(14).atStartOfDay(ZoneOffset.UTC).toInstant().toString();
        String cutoff30d = todayUtc.minusDays(30).atStartOfDay(ZoneOffset.UTC).toInstant().toString();

        long reviews14d = queryCount(
                "SELECT COUNT(*) FROM review_logs WHERE profile_id = ? AND reviewed_at >= ?",
                profileId, cutoff14d);
        long mastered14d = queryCount(
                "SELECT COUNT(DISTINCT entry_id) FROM srs_cards "
                        + "WHERE profile_id = ? AND (interval_days >= 14 OR repetitions >= 3) "
                        + "AND last_reviewed_at >= ?",
                profileId, cutoff14d);
        long mastered30d = queryCount(
                "SELECT COUNT(DISTINCT entry_id) FROM srs_cards "
                        + "WHERE profile_id = ? AND (interval_days >= 14 OR repetitions >= 3) "
                        + "AND last_reviewed_at >= ?",
                profileId, cutoff30d);
        long passedWords14d = queryCount(
                "SELECT COUNT(DISTINCT sc.entry_id) FROM review_logs rl "
                        + "INNER JOIN srs_cards sc ON sc.id = rl.card_id "
                        + "WHERE rl.profile_id = ? AND rl.rating >= 3 AND rl.reviewed_at >= ?",
                profileId, cutoff14d);
        long lessons30d = queryCount(
                "SELECT COUNT(*) FROM lesson_progress "
                        + "WHERE profile_id = ? AND status = 'completed' AND completed_at >= ?",
                profileId, cutoff30d);

        double reviewsPerDay14d = roundTwoDecimals(reviews14d / 14.0);
        double wordsMasteredPerDay14d = roundTwoDecimals(mastered14d / 14.0);
        double wordsMasteredPerDay30d = roundTwoDecimals(mastered30d / 30.0);
        double lessonsPerWeek30d = roundTwoDecimals(lessons30d / (30.0 / 7.0));

        int readingScore = clampPct(
                (masteredTargetWords + 0.5 * learningTargetWords) * 100.0 / Math.max(1L, totalTargetWords));
        SkillAxisDto readingAxis = new SkillAxisDto(
                "recognition",
                "Reading",
                readingScore,
                masteredTargetWords + "/" + totalTargetWords + " words mastered");

        SkillAxisDto listeningAxis = computeListeningAxis(profileId);
        int writingScore = clampPct(passedTargetChars * 100.0 / Math.max(1L, totalTargetChars));
        SkillAxisDto writingAxis = new SkillAxisDto(
                "writing",
                "Writing",
                writingScore,
                passedTargetChars + "/" + totalTargetChars + " chars passed");
        SkillAxisDto speakingAxis = computeSpeakingAxis(profileId);
        int lessonsScore = clampPct(completedTargetLessons * 100.0 / Math.max(1L, totalTargetLessons));
        SkillAxisDto lessonsAxis = new SkillAxisDto(
                "lessons",
                "Curriculum",
                lessonsScore,
                completedTargetLessons + "/" + totalTargetLessons + " lessons done");

        double listenSpeakAvg = (listeningAxis.score() + speakingAxis.score()) / 2.0;
        int readinessPct = targetLevel == 1
                ? clampPct(readingScore * 0.60 + lessonsScore * 0.30 + listenSpeakAvg * 0.10)
                : clampPct(readingScore * 0.50 + lessonsScore * 0.25 + writingScore * 0.15 + listenSpeakAvg * 0.10);

        double effectivePace = wordsMasteredPerDay30d > 0.0
                ? wordsMasteredPerDay30d
                : (wordsMasteredPerDay14d > 0.0 ? wordsMasteredPerDay14d : (passedWords14d / 14.0) * 0.5);
        long remainingWords = Math.max(0L, Math.round(totalTargetWords * 0.90) - masteredTargetWords);
        String estimatedReadyDate;
        if (remainingWords == 0L) {
            estimatedReadyDate = todayUtc.toString();
        } else if (effectivePace > 0.05) {
            long daysNeeded = Math.min(3650L, (long) Math.ceil(remainingWords / effectivePace));
            estimatedReadyDate = todayUtc.plusDays(daysNeeded).toString();
        } else {
            estimatedReadyDate = null;
        }

        Integer requiredPerDay = null;
        if (prefs.targetExamDate() != null && remainingWords > 0L) {
            try {
                LocalDate examDate = LocalDate.parse(prefs.targetExamDate());
                long daysUntilExam = ChronoUnit.DAYS.between(todayUtc, examDate);
                if (daysUntilExam > 0L) {
                    requiredPerDay = (int) Math.ceil((double) remainingWords / daysUntilExam);
                }
            } catch (DateTimeParseException ignored) {
                requiredPerDay = null;
            }
        }

        String summaryText = buildReadinessSummary(targetLabel, readinessPct, estimatedReadyDate, requiredPerDay);
        List<SkillAxisDto> radar = List.of(
                readingAxis, listeningAxis, writingAxis, speakingAxis, lessonsAxis);

        return new ExamReadinessDto(
                targetLevel,
                targetLabel,
                prefs.targetExamDate(),
                readinessPct,
                totalTargetWords,
                masteredTargetWords,
                learningTargetWords,
                totalTargetLessons,
                completedTargetLessons,
                wordsMasteredPerDay14d,
                wordsMasteredPerDay30d,
                reviewsPerDay14d,
                lessonsPerWeek30d,
                estimatedReadyDate,
                requiredPerDay,
                summaryText,
                radar);
    }

    /**
     * Minimal projection of target level and optional target exam date from {@code user_settings}.
     *
     * @param targetHskLevel target HSK level ({@code 1..7})
     * @param targetExamDate optional ISO-8601 target exam date
     */
    private record TargetPrefs(int targetHskLevel, String targetExamDate) {
    }

    /**
     * Loads target HSK level and optional target exam date for the active profile.
     *
     * @param profileId active profile primary key
     * @return target preference projection
     */
    private TargetPrefs loadTargetPrefs(long profileId) {
        List<TargetPrefs> rows = jdbcTemplate.query(
                "SELECT COALESCE(target_hsk_level, 1) AS lvl, target_exam_date "
                        + "FROM user_settings WHERE profile_id = ?",
                (rs, rowNum) -> {
                    String rawDate = rs.getString("target_exam_date");
                    String safeDate = (rawDate == null || rawDate.isBlank()) ? null : rawDate.trim();
                    return new TargetPrefs(rs.getInt("lvl"), safeDate);
                },
                profileId);
        return rows.isEmpty() ? new TargetPrefs(1, null) : rows.get(0);
    }

    /**
     * Computes the Listening radar axis from listening SRS reviews and listening/dictation quiz answers.
     *
     * @param profileId active profile primary key
     * @return Listening {@link SkillAxisDto}
     */
    private SkillAxisDto computeListeningAxis(long profileId) {
        long srsTotal = queryCount(
                "SELECT COUNT(*) FROM review_logs rl "
                        + "INNER JOIN srs_cards sc ON sc.id = rl.card_id "
                        + "WHERE rl.profile_id = ? AND sc.card_type = 'listening'",
                profileId);
        long srsPass = queryCount(
                "SELECT COUNT(*) FROM review_logs rl "
                        + "INNER JOIN srs_cards sc ON sc.id = rl.card_id "
                        + "WHERE rl.profile_id = ? AND sc.card_type = 'listening' AND rl.rating >= 3",
                profileId);
        long quizTotal = queryCount(
                "SELECT COUNT(*) FROM quiz_answers qa "
                        + "INNER JOIN quiz_sessions qs ON qs.id = qa.session_id "
                        + "WHERE qs.profile_id = ? AND qa.question_type IN ('listening', 'dictation')",
                profileId);
        long quizPass = queryCount(
                "SELECT COUNT(*) FROM quiz_answers qa "
                        + "INNER JOIN quiz_sessions qs ON qs.id = qa.session_id "
                        + "WHERE qs.profile_id = ? AND qa.question_type IN ('listening', 'dictation') "
                        + "AND qa.is_correct = 1",
                profileId);
        long total = srsTotal + quizTotal;
        if (total <= 0L) {
            return new SkillAxisDto("listening", "Listening", 0, "Not tested yet");
        }
        int score = clampPct((srsPass + quizPass) * 100.0 / total);
        return new SkillAxisDto("listening", "Listening", score, (srsPass + quizPass) + "/" + total + " correct");
    }

    /**
     * Computes the Speaking radar axis from speech tone scores, falling back to tone/tone-draw
     * review accuracy when no recorded speech evaluations exist.
     *
     * @param profileId active profile primary key
     * @return Speaking {@link SkillAxisDto}
     */
    private SkillAxisDto computeSpeakingAxis(long profileId) {
        long speechCount = queryCount(
                "SELECT COUNT(*) FROM speech_attempts WHERE profile_id = ?", profileId);
        if (speechCount > 0L) {
            Double avgTone = jdbcTemplate.queryForObject(
                    "SELECT COALESCE(AVG(tone_score), 0.0) FROM speech_attempts WHERE profile_id = ?",
                    Double.class,
                    profileId);
            int score = clampPct((avgTone == null ? 0.0 : avgTone) * 100.0);
            return new SkillAxisDto("speaking", "Speaking", score, speechCount + " speaking reps");
        }
        long toneTotal = queryCount(
                "SELECT COUNT(*) FROM review_logs rl "
                        + "INNER JOIN srs_cards sc ON sc.id = rl.card_id "
                        + "WHERE rl.profile_id = ? AND sc.card_type = 'tone_draw'",
                profileId);
        long tonePass = queryCount(
                "SELECT COUNT(*) FROM review_logs rl "
                        + "INNER JOIN srs_cards sc ON sc.id = rl.card_id "
                        + "WHERE rl.profile_id = ? AND sc.card_type = 'tone_draw' AND rl.rating >= 3",
                profileId);
        if (toneTotal <= 0L) {
            return new SkillAxisDto("speaking", "Speaking", 0, "Not tested yet");
        }
        int score = clampPct(tonePass * 100.0 / toneTotal);
        return new SkillAxisDto("speaking", "Speaking", score, tonePass + "/" + toneTotal + " tone draws");
    }

    /**
     * Executes a single scalar COUNT query returning {@code 0L} on null.
     *
     * @param sql parameterized SQL query
     * @param args query parameters
     * @return non-negative count
     */
    private long queryCount(String sql, Object... args) {
        Long value = jdbcTemplate.queryForObject(sql, Long.class, args);
        return value == null ? 0L : value;
    }

    /**
     * Builds a calm human-readable summary string for the Exam Readiness card.
     *
     * @param targetLabel display label for target level
     * @param readinessPct readiness percentage ({@code 0..100})
     * @param estimatedReadyDate projected ready date or {@code null}
     * @param requiredPerDay optional daily mastery target for a future exam date
     * @return concise summary sentence
     */
    private String buildReadinessSummary(
            String targetLabel,
            int readinessPct,
            String estimatedReadyDate,
            Integer requiredPerDay) {
        if (estimatedReadyDate == null) {
            return targetLabel + " Readiness: " + readinessPct
                    + "% · Review consistently to unlock your estimated ready date.";
        }
        String base = targetLabel + " Readiness: " + readinessPct + "% · Est. ready " + estimatedReadyDate;
        if (requiredPerDay != null && requiredPerDay > 0) {
            return base + " · Target pace: ~" + requiredPerDay + " new/day";
        }
        return base;
    }

    /**
     * Clamps a percentage calculation into integer range {@code 0..100}.
     *
     * @param pct raw percentage value
     * @return rounded percentage in {@code 0..100}
     */
    private int clampPct(double pct) {
        return (int) Math.clamp(Math.round(pct), 0L, 100L);
    }

    /**
     * Rounds a floating-point velocity metric to two decimal places.
     *
     * @param value input velocity value
     * @return rounded value
     */
    private double roundTwoDecimals(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    /**
     * Rounds a floating-point fraction to three decimal places.
     *
     * @param value input fraction
     * @return rounded fraction
     */
    private double roundThreeDecimals(double value) {
        return Math.round(value * 1000.0) / 1000.0;
    }
}
