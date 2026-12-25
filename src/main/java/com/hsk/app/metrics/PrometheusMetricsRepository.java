package com.hsk.app.metrics;

import com.hsk.app.metrics.PrometheusMetricsModels.ActivityProfileStats;
import com.hsk.app.metrics.PrometheusMetricsModels.AudioClipCounts;
import com.hsk.app.metrics.PrometheusMetricsModels.HandwritingLevelCounts;
import com.hsk.app.metrics.PrometheusMetricsModels.HandwritingProfileStats;
import com.hsk.app.metrics.PrometheusMetricsModels.LessonLevelCounts;
import com.hsk.app.metrics.PrometheusMetricsModels.MetricsSnapshot;
import com.hsk.app.metrics.PrometheusMetricsModels.ProfileLevelKey;
import com.hsk.app.metrics.PrometheusMetricsModels.ProfileRatingKey;
import com.hsk.app.metrics.PrometheusMetricsModels.ProfileRef;
import com.hsk.app.metrics.PrometheusMetricsModels.QuizAnswerProfileStats;
import com.hsk.app.metrics.PrometheusMetricsModels.QuizProfileStats;
import com.hsk.app.metrics.PrometheusMetricsModels.ReviewProfileStats;
import com.hsk.app.metrics.PrometheusMetricsModels.SrsCardBucket;
import com.hsk.app.metrics.PrometheusMetricsModels.SrsCardProfileStats;
import com.hsk.app.metrics.PrometheusMetricsModels.SpeechProfileStats;
import com.hsk.app.metrics.PrometheusMetricsModels.VocabLevelCounts;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Parameterized JDBC repository computing a complete cross-profile metrics snapshot using a small,
 * bounded set of {@code GROUP BY} SQLite queries per scrape.
 */
@Repository
public class PrometheusMetricsRepository {

    /**
     * Passing score threshold for mock HSK exams (60%).
     */
    private static final double MOCK_EXAM_PASS_THRESHOLD = 0.60;

    /**
     * JDBC template connected to SQLite.
     */
    private final JdbcTemplate jdbcTemplate;

    /**
     * Constructs the Prometheus metrics repository.
     *
     * @param jdbcTemplate JDBC template
     */
    public PrometheusMetricsRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /**
     * Loads a consistent point-in-time snapshot of curriculum totals, per-profile learning progress,
     * and database/audio asset counts.
     *
     * @param now current UTC timestamp
     * @return aggregated {@link MetricsSnapshot}
     */
    public MetricsSnapshot loadSnapshot(Instant now) {
        LocalDate todayUtcDate = LocalDate.ofInstant(now, ZoneOffset.UTC);
        String todayUtc = todayUtcDate.toString();
        String nowIso = now.toString();

        return new MetricsSnapshot(
                loadProfiles(),
                loadLevelCounts("SELECT hsk_level, COUNT(*) AS cnt FROM hsk_entries "
                        + "GROUP BY hsk_level ORDER BY hsk_level ASC"),
                loadLevelCounts("SELECT hsk_level, COUNT(*) AS cnt FROM lessons "
                        + "GROUP BY hsk_level ORDER BY hsk_level ASC"),
                loadLevelCounts("SELECT first_hsk_level AS hsk_level, COUNT(*) AS cnt "
                        + "FROM hanzi_characters "
                        + "WHERE first_hsk_level IS NOT NULL AND first_hsk_level BETWEEN 1 AND 7 "
                        + "GROUP BY first_hsk_level ORDER BY first_hsk_level ASC"),
                loadVocabByProfileLevel(),
                loadLessonsByProfileLevel(),
                loadSrsStatsByProfile(nowIso, todayUtc),
                loadSrsCardBuckets(),
                loadReviewStatsByProfile(todayUtc),
                loadReviewRatingsByProfile(),
                loadActivityByProfile(todayUtcDate),
                loadHandwritingByProfile(),
                loadHandwritingByProfileLevel(),
                loadQuizStatsByProfile(),
                loadQuizAnswersByProfile(),
                loadSpeechByProfile(),
                loadProfileLongCounts("SELECT profile_id, COUNT(*) AS cnt FROM entry_notes "
                        + "GROUP BY profile_id"),
                loadProfileLongCounts("SELECT profile_id, COUNT(*) AS cnt FROM word_lists "
                        + "GROUP BY profile_id"),
                loadProfileLongCounts("SELECT wl.profile_id, COUNT(*) AS cnt "
                        + "FROM word_list_items wli "
                        + "INNER JOIN word_lists wl ON wl.id = wli.list_id "
                        + "GROUP BY wl.profile_id"),
                loadAudioClipCounts(),
                loadDatabaseSizeBytes());
    }

    /**
     * Loads all learner profiles ordered by ascending primary key.
     *
     * @return immutable list of profile references
     */
    private List<ProfileRef> loadProfiles() {
        List<ProfileRef> profiles = jdbcTemplate.query(
                "SELECT id, name FROM user_profiles ORDER BY id ASC",
                (rs, rowNum) -> new ProfileRef(rs.getLong("id"), rs.getString("name")));
        return List.copyOf(profiles);
    }

    /**
     * Executes a grouped query returning {@code (hsk_level, cnt)} rows into a map.
     *
     * @param sql query selecting integer {@code hsk_level} and count {@code cnt}
     * @return map of HSK level code to row count
     */
    private Map<Integer, Long> loadLevelCounts(String sql) {
        Map<Integer, Long> counts = new LinkedHashMap<>();
        jdbcTemplate.query(sql, rs -> {
            counts.put(rs.getInt("hsk_level"), rs.getLong("cnt"));
        });
        return counts;
    }

    /**
     * Loads distinct vocabulary mastery counts grouped by {@code (profile_id, hsk_level)},
     * matching the mastery rule used by {@code ProgressRepository.loadLevelMastery()}.
     *
     * @return map keyed by profile and HSK level
     */
    private Map<ProfileLevelKey, VocabLevelCounts> loadVocabByProfileLevel() {
        Map<ProfileLevelKey, VocabLevelCounts> result = new HashMap<>();
        jdbcTemplate.query(
                "WITH entry_status AS ("
                        + "  SELECT profile_id, entry_id, "
                        + "    MAX(CASE "
                        + "      WHEN state = 'review' AND ("
                        + "        interval_days >= 14 "
                        + "        OR (fsrs_stability IS NULL AND repetitions >= 3) "
                        + "        OR (fsrs_stability IS NOT NULL AND fsrs_stability >= 14.0)"
                        + "      ) THEN 2 "
                        + "      WHEN state != 'new' THEN 1 "
                        + "      ELSE 0 END) AS status_rank "
                        + "  FROM srs_cards "
                        + "  GROUP BY profile_id, entry_id"
                        + ") "
                        + "SELECT es.profile_id, e.hsk_level, "
                        + "COUNT(es.entry_id) AS enrolled_entries, "
                        + "SUM(CASE WHEN es.status_rank = 2 THEN 1 ELSE 0 END) AS mastered_entries, "
                        + "SUM(CASE WHEN es.status_rank = 1 THEN 1 ELSE 0 END) AS learning_entries "
                        + "FROM entry_status es "
                        + "INNER JOIN hsk_entries e ON e.id = es.entry_id "
                        + "GROUP BY es.profile_id, e.hsk_level",
                rs -> {
                    ProfileLevelKey key = new ProfileLevelKey(
                            rs.getLong("profile_id"),
                            rs.getInt("hsk_level"));
                    result.put(key, new VocabLevelCounts(
                            rs.getLong("enrolled_entries"),
                            rs.getLong("learning_entries"),
                            rs.getLong("mastered_entries")));
                });
        return result;
    }

    /**
     * Loads completed and in-progress lesson counts grouped by {@code (profile_id, hsk_level)}.
     *
     * @return map keyed by profile and HSK level
     */
    private Map<ProfileLevelKey, LessonLevelCounts> loadLessonsByProfileLevel() {
        Map<ProfileLevelKey, LessonLevelCounts> result = new HashMap<>();
        jdbcTemplate.query(
                "SELECT lp.profile_id, l.hsk_level, "
                        + "SUM(CASE WHEN lp.status = 'completed' THEN 1 ELSE 0 END) AS completed_lessons, "
                        + "SUM(CASE WHEN lp.status = 'in_progress' THEN 1 ELSE 0 END) AS in_progress_lessons "
                        + "FROM lesson_progress lp "
                        + "INNER JOIN lessons l ON l.id = lp.lesson_id "
                        + "GROUP BY lp.profile_id, l.hsk_level",
                rs -> {
                    ProfileLevelKey key = new ProfileLevelKey(
                            rs.getLong("profile_id"),
                            rs.getInt("hsk_level"));
                    result.put(key, new LessonLevelCounts(
                            rs.getLong("completed_lessons"),
                            rs.getLong("in_progress_lessons")));
                });
        return result;
    }

    /**
     * Loads profile-level SRS card status totals including active due, suspended, buried, and
     * cumulative lapses.
     *
     * @param nowIso current UTC ISO-8601 timestamp
     * @param todayUtc current UTC calendar date ({@code YYYY-MM-DD})
     * @return map keyed by profile ID
     */
    private Map<Long, SrsCardProfileStats> loadSrsStatsByProfile(String nowIso, String todayUtc) {
        Map<Long, SrsCardProfileStats> result = new HashMap<>();
        jdbcTemplate.query(
                "SELECT profile_id, "
                        + "COALESCE(SUM(CASE WHEN state != 'new' AND due_at <= ? "
                        + "  AND COALESCE(suspended, 0) = 0 "
                        + "  AND (buried_until IS NULL OR buried_until <= ?) THEN 1 ELSE 0 END), 0) AS due_cnt, "
                        + "COALESCE(SUM(CASE WHEN COALESCE(suspended, 0) != 0 THEN 1 ELSE 0 END), 0) "
                        + "  AS suspended_cnt, "
                        + "COALESCE(SUM(CASE WHEN buried_until IS NOT NULL AND buried_until > ? "
                        + "  THEN 1 ELSE 0 END), 0) AS buried_cnt, "
                        + "COALESCE(SUM(lapses), 0) AS total_lapses "
                        + "FROM srs_cards "
                        + "GROUP BY profile_id",
                rs -> {
                    result.put(rs.getLong("profile_id"), new SrsCardProfileStats(
                            rs.getLong("due_cnt"),
                            rs.getLong("suspended_cnt"),
                            rs.getLong("buried_cnt"),
                            rs.getLong("total_lapses")));
                },
                nowIso,
                todayUtc,
                todayUtc);
        return result;
    }

    /**
     * Loads SRS card counts grouped by {@code (profile_id, card_type, state)} in deterministic order.
     *
     * @return immutable list of card count buckets
     */
    private List<SrsCardBucket> loadSrsCardBuckets() {
        List<SrsCardBucket> buckets = new ArrayList<>();
        jdbcTemplate.query(
                "SELECT profile_id, card_type, state, COUNT(*) AS cnt "
                        + "FROM srs_cards "
                        + "GROUP BY profile_id, card_type, state "
                        + "ORDER BY profile_id ASC, card_type ASC, state ASC",
                rs -> {
                    buckets.add(new SrsCardBucket(
                            rs.getLong("profile_id"),
                            rs.getString("card_type"),
                            rs.getString("state"),
                            rs.getLong("cnt")));
                });
        return List.copyOf(buckets);
    }

    /**
     * Loads profile-level review log totals, today's review count, good/easy count, and cumulative
     * positive response time in seconds.
     *
     * @param todayUtc current UTC calendar date ({@code YYYY-MM-DD})
     * @return map keyed by profile ID
     */
    private Map<Long, ReviewProfileStats> loadReviewStatsByProfile(String todayUtc) {
        Map<Long, ReviewProfileStats> result = new HashMap<>();
        jdbcTemplate.query(
                "SELECT profile_id, "
                        + "COUNT(*) AS total_reviews, "
                        + "COALESCE(SUM(CASE WHEN reviewed_at LIKE ? THEN 1 ELSE 0 END), 0) AS reviews_today, "
                        + "COALESCE(SUM(CASE WHEN rating >= 3 THEN 1 ELSE 0 END), 0) AS good_or_easy, "
                        + "COALESCE(SUM(CASE WHEN response_time_ms > 0 THEN response_time_ms ELSE 0 END), 0) "
                        + "  AS response_ms "
                        + "FROM review_logs "
                        + "GROUP BY profile_id",
                rs -> {
                    double seconds = rs.getDouble("response_ms") / 1000.0;
                    result.put(rs.getLong("profile_id"), new ReviewProfileStats(
                            rs.getLong("total_reviews"),
                            rs.getLong("reviews_today"),
                            rs.getLong("good_or_easy"),
                            seconds));
                },
                todayUtc + "%");
        return result;
    }

    /**
     * Loads review log counts grouped by {@code (profile_id, rating)} for ratings {@code 1..4}.
     *
     * @return map keyed by profile ID and rating
     */
    private Map<ProfileRatingKey, Long> loadReviewRatingsByProfile() {
        Map<ProfileRatingKey, Long> result = new HashMap<>();
        jdbcTemplate.query(
                "SELECT profile_id, rating, COUNT(*) AS cnt "
                        + "FROM review_logs "
                        + "WHERE rating BETWEEN 1 AND 4 "
                        + "GROUP BY profile_id, rating",
                rs -> {
                    result.put(
                            new ProfileRatingKey(rs.getLong("profile_id"), rs.getInt("rating")),
                            rs.getLong("cnt"));
                });
        return result;
    }

    /**
     * Loads distinct active UTC study dates per profile across reviews, handwriting, quizzes,
     * lesson progress, and speech attempts, computing total active days and current streak length.
     *
     * @param todayUtc current UTC calendar date
     * @return map keyed by profile ID
     */
    private Map<Long, ActivityProfileStats> loadActivityByProfile(LocalDate todayUtc) {
        Map<Long, Set<LocalDate>> datesByProfile = new HashMap<>();
        jdbcTemplate.query(
                "SELECT profile_id, substr(reviewed_at, 1, 10) AS d FROM review_logs "
                        + "UNION SELECT profile_id, substr(attempted_at, 1, 10) AS d "
                        + "  FROM handwriting_attempts "
                        + "UNION SELECT qs.profile_id, substr(qa.answered_at, 1, 10) AS d "
                        + "  FROM quiz_answers qa "
                        + "  INNER JOIN quiz_sessions qs ON qs.id = qa.session_id "
                        + "UNION SELECT profile_id, substr(updated_at, 1, 10) AS d "
                        + "  FROM lesson_progress "
                        + "UNION SELECT profile_id, substr(attempted_at, 1, 10) AS d "
                        + "  FROM speech_attempts",
                rs -> {
                    long profileId = rs.getLong("profile_id");
                    String day = rs.getString("d");
                    if (day != null && day.length() == 10) {
                        try {
                            datesByProfile
                                    .computeIfAbsent(profileId, ignored -> new HashSet<>())
                                    .add(LocalDate.parse(day));
                        } catch (java.time.format.DateTimeParseException ignored) {
                            // Ignore malformed historical date strings rather than failing /metrics globally.
                        }
                    }
                });

        Map<Long, ActivityProfileStats> result = new HashMap<>();
        for (Map.Entry<Long, Set<LocalDate>> entry : datesByProfile.entrySet()) {
            Set<LocalDate> activeDates = entry.getValue();
            LocalDate cursor = activeDates.contains(todayUtc) ? todayUtc : todayUtc.minusDays(1);
            int streak = 0;
            while (activeDates.contains(cursor)) {
                streak++;
                cursor = cursor.minusDays(1);
            }
            result.put(entry.getKey(), new ActivityProfileStats(streak, activeDates.size()));
        }
        return result;
    }

    /**
     * Loads cumulative handwriting attempt, pass, and strict stroke-order match totals per profile.
     *
     * @return map keyed by profile ID
     */
    private Map<Long, HandwritingProfileStats> loadHandwritingByProfile() {
        Map<Long, HandwritingProfileStats> result = new HashMap<>();
        jdbcTemplate.query(
                "SELECT profile_id, "
                        + "COUNT(*) AS attempts, "
                        + "COALESCE(SUM(CASE WHEN passed = 1 THEN 1 ELSE 0 END), 0) AS passed, "
                        + "COALESCE(SUM(CASE WHEN order_matched = 1 THEN 1 ELSE 0 END), 0) AS order_matched "
                        + "FROM handwriting_attempts "
                        + "GROUP BY profile_id",
                rs -> {
                    result.put(rs.getLong("profile_id"), new HandwritingProfileStats(
                            rs.getLong("attempts"),
                            rs.getLong("passed"),
                            rs.getLong("order_matched")));
                });
        return result;
    }

    /**
     * Loads distinct practiced and passed character counts grouped by {@code (profile_id, hsk_level)}.
     *
     * @return map keyed by profile and HSK level
     */
    private Map<ProfileLevelKey, HandwritingLevelCounts> loadHandwritingByProfileLevel() {
        Map<ProfileLevelKey, HandwritingLevelCounts> result = new HashMap<>();
        jdbcTemplate.query(
                "SELECT ha.profile_id, hc.first_hsk_level AS hsk_level, "
                        + "COUNT(DISTINCT hc.char_utf8) AS practiced_chars, "
                        + "COUNT(DISTINCT CASE WHEN ha.passed = 1 THEN hc.char_utf8 END) AS passed_chars "
                        + "FROM handwriting_attempts ha "
                        + "INNER JOIN hanzi_characters hc ON hc.char_utf8 = ha.char_utf8 "
                        + "WHERE hc.first_hsk_level IS NOT NULL AND hc.first_hsk_level BETWEEN 1 AND 7 "
                        + "GROUP BY ha.profile_id, hc.first_hsk_level",
                rs -> {
                    ProfileLevelKey key = new ProfileLevelKey(
                            rs.getLong("profile_id"),
                            rs.getInt("hsk_level"));
                    result.put(key, new HandwritingLevelCounts(
                            rs.getLong("practiced_chars"),
                            rs.getLong("passed_chars")));
                });
        return result;
    }

    /**
     * Loads completed quiz and timed mock HSK exam aggregates grouped by {@code profile_id}.
     *
     * @return map keyed by profile ID
     */
    private Map<Long, QuizProfileStats> loadQuizStatsByProfile() {
        Map<Long, QuizProfileStats> result = new HashMap<>();
        jdbcTemplate.query(
                "SELECT profile_id, "
                        + "COUNT(*) AS completed_quizzes, "
                        + "COALESCE(AVG(CASE WHEN total_questions > 0 "
                        + "  THEN CAST(correct_count AS REAL) / total_questions ELSE 0.0 END), 0.0) AS avg_score, "
                        + "COALESCE(SUM(CASE WHEN quiz_mode LIKE 'mock_exam_hsk%' THEN 1 ELSE 0 END), 0) "
                        + "  AS mock_completed, "
                        + "COALESCE(SUM(CASE WHEN quiz_mode LIKE 'mock_exam_hsk%' AND total_questions > 0 "
                        + "  AND (CAST(correct_count AS REAL) / total_questions) >= ? THEN 1 ELSE 0 END), 0) "
                        + "  AS mock_passed "
                        + "FROM quiz_sessions "
                        + "WHERE completed_at IS NOT NULL "
                        + "GROUP BY profile_id",
                rs -> {
                    result.put(rs.getLong("profile_id"), new QuizProfileStats(
                            rs.getLong("completed_quizzes"),
                            rs.getDouble("avg_score"),
                            rs.getLong("mock_completed"),
                            rs.getLong("mock_passed")));
                },
                MOCK_EXAM_PASS_THRESHOLD);
        return result;
    }

    /**
     * Loads cumulative quiz answer and correct answer totals grouped by {@code profile_id}.
     *
     * @return map keyed by profile ID
     */
    private Map<Long, QuizAnswerProfileStats> loadQuizAnswersByProfile() {
        Map<Long, QuizAnswerProfileStats> result = new HashMap<>();
        jdbcTemplate.query(
                "SELECT qs.profile_id, "
                        + "COUNT(*) AS total_answers, "
                        + "COALESCE(SUM(CASE WHEN qa.is_correct = 1 THEN 1 ELSE 0 END), 0) AS correct_answers "
                        + "FROM quiz_answers qa "
                        + "INNER JOIN quiz_sessions qs ON qs.id = qa.session_id "
                        + "GROUP BY qs.profile_id",
                rs -> {
                    result.put(rs.getLong("profile_id"), new QuizAnswerProfileStats(
                            rs.getLong("total_answers"),
                            rs.getLong("correct_answers")));
                });
        return result;
    }

    /**
     * Loads offline speech evaluation attempt totals and average scores grouped by {@code profile_id}.
     *
     * @return map keyed by profile ID
     */
    private Map<Long, SpeechProfileStats> loadSpeechByProfile() {
        Map<Long, SpeechProfileStats> result = new HashMap<>();
        jdbcTemplate.query(
                "SELECT profile_id, "
                        + "COUNT(*) AS attempts, "
                        + "COALESCE(SUM(CASE WHEN passed = 1 THEN 1 ELSE 0 END), 0) AS passed, "
                        + "COALESCE(AVG(overall_score), 0.0) AS avg_overall, "
                        + "COALESCE(AVG(tone_score), 0.0) AS avg_tone "
                        + "FROM speech_attempts "
                        + "GROUP BY profile_id",
                rs -> {
                    result.put(rs.getLong("profile_id"), new SpeechProfileStats(
                            rs.getLong("attempts"),
                            rs.getLong("passed"),
                            rs.getDouble("avg_overall"),
                            rs.getDouble("avg_tone")));
                });
        return result;
    }

    /**
     * Executes a grouped query returning {@code (profile_id, cnt)} rows into a map.
     *
     * @param sql query selecting {@code profile_id} and {@code cnt}
     * @return map keyed by profile ID
     */
    private Map<Long, Long> loadProfileLongCounts(String sql) {
        Map<Long, Long> counts = new HashMap<>();
        jdbcTemplate.query(sql, rs -> {
            counts.put(rs.getLong("profile_id"), rs.getLong("cnt"));
        });
        return counts;
    }

    /**
     * Loads global indexed normal-speed and slow-speed offline audio clip counts.
     *
     * @return normal and slow audio clip counts
     */
    private AudioClipCounts loadAudioClipCounts() {
        AudioClipCounts counts = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) AS normal_cnt, "
                        + "COALESCE(SUM(CASE WHEN slow_file_path IS NOT NULL AND trim(slow_file_path) != '' "
                        + "  THEN 1 ELSE 0 END), 0) AS slow_cnt "
                        + "FROM audio_clips",
                (rs, rowNum) -> new AudioClipCounts(
                        rs.getLong("normal_cnt"),
                        rs.getLong("slow_cnt")));
        return counts == null ? new AudioClipCounts(0L, 0L) : counts;
    }

    /**
     * Computes the total SQLite database size in bytes from {@code PRAGMA page_count} and
     * {@code PRAGMA page_size}.
     *
     * @return database size in bytes, or {@code 0} if unavailable
     */
    private long loadDatabaseSizeBytes() {
        Long pageCount = jdbcTemplate.queryForObject("PRAGMA page_count", Long.class);
        Long pageSize = jdbcTemplate.queryForObject("PRAGMA page_size", Long.class);
        if (pageCount == null || pageSize == null || pageCount < 0L || pageSize < 0L) {
            return 0L;
        }
        return pageCount * pageSize;
    }
}
