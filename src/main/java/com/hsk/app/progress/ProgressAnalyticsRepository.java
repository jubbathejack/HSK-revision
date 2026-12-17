package com.hsk.app.progress;

import com.hsk.app.profile.ProfileContext;
import com.hsk.app.progress.ProgressAnalyticsModels.DueForecastDayDto;
import com.hsk.app.progress.ProgressAnalyticsModels.HandwritingMasteryDto;
import com.hsk.app.progress.ProgressAnalyticsModels.HeatmapDayDto;
import com.hsk.app.progress.ProgressAnalyticsModels.LevelHandwritingDto;
import com.hsk.app.progress.ProgressAnalyticsModels.MockExamHistoryDto;
import com.hsk.app.progress.ProgressAnalyticsModels.SectionScoreDto;
import com.hsk.app.progress.ProgressAnalyticsModels.ToneAccuracyDto;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.TextStyle;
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
     * Rounds a floating-point fraction to three decimal places.
     *
     * @param value input fraction
     * @return rounded fraction
     */
    private double roundThreeDecimals(double value) {
        return Math.round(value * 1000.0) / 1000.0;
    }
}
