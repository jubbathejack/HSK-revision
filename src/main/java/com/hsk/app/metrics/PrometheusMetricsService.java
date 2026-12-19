package com.hsk.app.metrics;

import com.hsk.app.metrics.PrometheusMetricsModels.ActivityProfileStats;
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
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;

/**
 * Service rendering HSK 3.0 learning progress and application metrics in Prometheus
 * text exposition format {@code 0.0.4}.
 */
@Service
public class PrometheusMetricsService {

    /**
     * Ordered HSK level codes stored in SQLite ({@code 7} represents HSK 7–9).
     */
    private static final int[] HSK_LEVELS = {1, 2, 3, 4, 5, 6, 7};

    /**
     * Valid SM-2/FSRS review rating values ({@code 1=Again, 2=Hard, 3=Good, 4=Easy}).
     */
    private static final int[] RATINGS = {1, 2, 3, 4};

    /**
     * Empty vocabulary level counts used to emit continuous zero-valued series.
     */
    private static final VocabLevelCounts ZERO_VOCAB = new VocabLevelCounts(0L, 0L, 0L);

    /**
     * Empty lesson level counts used to emit continuous zero-valued series.
     */
    private static final LessonLevelCounts ZERO_LESSONS = new LessonLevelCounts(0L, 0L);

    /**
     * Empty SRS card summary stats used when a profile has no enrolled cards.
     */
    private static final SrsCardProfileStats ZERO_SRS = new SrsCardProfileStats(0L, 0L, 0L, 0L);

    /**
     * Empty review stats used when a profile has no review logs.
     */
    private static final ReviewProfileStats ZERO_REVIEWS = new ReviewProfileStats(0L, 0L, 0L, 0.0);

    /**
     * Empty activity stats used when a profile has no recorded activity.
     */
    private static final ActivityProfileStats ZERO_ACTIVITY = new ActivityProfileStats(0, 0L);

    /**
     * Empty handwriting stats used when a profile has no handwriting attempts.
     */
    private static final HandwritingProfileStats ZERO_HANDWRITING = new HandwritingProfileStats(0L, 0L, 0L);

    /**
     * Empty handwriting level counts used to emit continuous zero-valued series.
     */
    private static final HandwritingLevelCounts ZERO_HANDWRITING_LEVEL = new HandwritingLevelCounts(0L, 0L);

    /**
     * Empty quiz stats used when a profile has no completed quizzes.
     */
    private static final QuizProfileStats ZERO_QUIZZES = new QuizProfileStats(0L, 0.0, 0L, 0L);

    /**
     * Empty quiz answer stats used when a profile has no submitted answers.
     */
    private static final QuizAnswerProfileStats ZERO_QUIZ_ANSWERS = new QuizAnswerProfileStats(0L, 0L);

    /**
     * Empty speech stats used when a profile has no speech attempts.
     */
    private static final SpeechProfileStats ZERO_SPEECH = new SpeechProfileStats(0L, 0L, 0.0, 0.0);

    /**
     * Repository loading aggregated SQLite metric snapshots.
     */
    private final PrometheusMetricsRepository repository;

    /**
     * Monotonic start instant captured when the service bean is initialized for uptime reporting.
     */
    private final long startedAtNanos;

    /**
     * Constructs the Prometheus metrics service.
     *
     * @param repository Prometheus metrics repository
     */
    public PrometheusMetricsService(PrometheusMetricsRepository repository) {
        this.repository = repository;
        this.startedAtNanos = System.nanoTime();
    }

    /**
     * Queries a fresh metrics snapshot and formats all families in deterministic order using
     * Prometheus text exposition format {@code 0.0.4}.
     *
     * @return formatted Prometheus exposition text payload
     */
    public String renderMetrics() {
        long scrapeStartNanos = System.nanoTime();
        MetricsSnapshot snapshot = repository.loadSnapshot(Instant.now());
        List<ProfileRef> profiles = snapshot.profiles();

        PrometheusTextFormatter out = new PrometheusTextFormatter();
        writeCurriculumMetrics(out, snapshot);
        writeVocabularyMetrics(out, profiles, snapshot);
        writeLessonMetrics(out, profiles, snapshot);
        writeSrsMetrics(out, profiles, snapshot);
        writeActivityMetrics(out, profiles, snapshot);
        writeHandwritingMetrics(out, profiles, snapshot);
        writeQuizMetrics(out, profiles, snapshot);
        writeSpeechMetrics(out, profiles, snapshot);
        writeOrganizationMetrics(out, profiles, snapshot);

        double uptimeSeconds = Math.max(0.0, (System.nanoTime() - startedAtNanos) / 1_000_000_000.0);
        double scrapeDurationSeconds = Math.max(0.0, (System.nanoTime() - scrapeStartNanos) / 1_000_000_000.0);
        writeRuntimeMetrics(out, snapshot, uptimeSeconds, scrapeDurationSeconds);

        return out.toString();
    }

    /**
     * Writes global curriculum size gauges per HSK level.
     *
     * @param out target formatter
     * @param snapshot metrics snapshot
     */
    private void writeCurriculumMetrics(PrometheusTextFormatter out, MetricsSnapshot snapshot) {
        out.header("hsk_curriculum_vocabulary_entries", "gauge",
                "Total curriculum vocabulary entries per HSK level.");
        for (int level : HSK_LEVELS) {
            out.sample("hsk_curriculum_vocabulary_entries",
                    snapshot.curriculumVocabByLevel().getOrDefault(level, 0L),
                    "level", PrometheusTextFormatter.formatHskLevel(level));
        }

        out.header("hsk_curriculum_lessons", "gauge",
                "Total curriculum lessons per HSK level.");
        for (int level : HSK_LEVELS) {
            out.sample("hsk_curriculum_lessons",
                    snapshot.curriculumLessonsByLevel().getOrDefault(level, 0L),
                    "level", PrometheusTextFormatter.formatHskLevel(level));
        }

        out.header("hsk_curriculum_characters", "gauge",
                "Total Hanzi characters assigned to each initial HSK level.");
        for (int level : HSK_LEVELS) {
            out.sample("hsk_curriculum_characters",
                    snapshot.curriculumCharactersByLevel().getOrDefault(level, 0L),
                    "level", PrometheusTextFormatter.formatHskLevel(level));
        }
    }

    /**
     * Writes per-profile, per-level vocabulary mastery gauges.
     *
     * @param out target formatter
     * @param profiles ordered learner profiles
     * @param snapshot metrics snapshot
     */
    private void writeVocabularyMetrics(
            PrometheusTextFormatter out,
            List<ProfileRef> profiles,
            MetricsSnapshot snapshot) {
        Map<Integer, Long> totals = snapshot.curriculumVocabByLevel();
        Map<ProfileLevelKey, VocabLevelCounts> byProfileLevel = snapshot.vocabByProfileLevel();

        out.header("hsk_vocabulary_enrolled", "gauge",
                "Distinct vocabulary entries enrolled in SRS flashcards per profile and HSK level.");
        for (ProfileRef profile : profiles) {
            String profileId = Long.toString(profile.id());
            for (int level : HSK_LEVELS) {
                VocabLevelCounts counts = byProfileLevel.getOrDefault(
                        new ProfileLevelKey(profile.id(), level), ZERO_VOCAB);
                out.sample("hsk_vocabulary_enrolled", counts.enrolled(),
                        "profile_id", profileId,
                        "profile", profile.name(),
                        "level", PrometheusTextFormatter.formatHskLevel(level));
            }
        }

        out.header("hsk_vocabulary_learning", "gauge",
                "Distinct vocabulary entries actively learning per profile and HSK level.");
        for (ProfileRef profile : profiles) {
            String profileId = Long.toString(profile.id());
            for (int level : HSK_LEVELS) {
                VocabLevelCounts counts = byProfileLevel.getOrDefault(
                        new ProfileLevelKey(profile.id(), level), ZERO_VOCAB);
                out.sample("hsk_vocabulary_learning", counts.learning(),
                        "profile_id", profileId,
                        "profile", profile.name(),
                        "level", PrometheusTextFormatter.formatHskLevel(level));
            }
        }

        out.header("hsk_vocabulary_mastered", "gauge",
                "Distinct vocabulary entries mastered (interval >= 14 days or repetitions >= 3) "
                        + "per profile and HSK level.");
        for (ProfileRef profile : profiles) {
            String profileId = Long.toString(profile.id());
            for (int level : HSK_LEVELS) {
                VocabLevelCounts counts = byProfileLevel.getOrDefault(
                        new ProfileLevelKey(profile.id(), level), ZERO_VOCAB);
                out.sample("hsk_vocabulary_mastered", counts.mastered(),
                        "profile_id", profileId,
                        "profile", profile.name(),
                        "level", PrometheusTextFormatter.formatHskLevel(level));
            }
        }

        out.header("hsk_vocabulary_unseen", "gauge",
                "Distinct vocabulary entries not yet studied per profile and HSK level.");
        for (ProfileRef profile : profiles) {
            String profileId = Long.toString(profile.id());
            for (int level : HSK_LEVELS) {
                VocabLevelCounts counts = byProfileLevel.getOrDefault(
                        new ProfileLevelKey(profile.id(), level), ZERO_VOCAB);
                long total = totals.getOrDefault(level, 0L);
                long unseen = Math.max(0L, total - counts.learning() - counts.mastered());
                out.sample("hsk_vocabulary_unseen", unseen,
                        "profile_id", profileId,
                        "profile", profile.name(),
                        "level", PrometheusTextFormatter.formatHskLevel(level));
            }
        }
    }

    /**
     * Writes per-profile, per-level lesson completion gauges.
     *
     * @param out target formatter
     * @param profiles ordered learner profiles
     * @param snapshot metrics snapshot
     */
    private void writeLessonMetrics(
            PrometheusTextFormatter out,
            List<ProfileRef> profiles,
            MetricsSnapshot snapshot) {
        Map<ProfileLevelKey, LessonLevelCounts> byProfileLevel = snapshot.lessonsByProfileLevel();

        out.header("hsk_lessons_completed", "gauge",
                "Lessons marked completed per profile and HSK level.");
        for (ProfileRef profile : profiles) {
            String profileId = Long.toString(profile.id());
            for (int level : HSK_LEVELS) {
                LessonLevelCounts counts = byProfileLevel.getOrDefault(
                        new ProfileLevelKey(profile.id(), level), ZERO_LESSONS);
                out.sample("hsk_lessons_completed", counts.completed(),
                        "profile_id", profileId,
                        "profile", profile.name(),
                        "level", PrometheusTextFormatter.formatHskLevel(level));
            }
        }

        out.header("hsk_lessons_in_progress", "gauge",
                "Lessons currently in progress per profile and HSK level.");
        for (ProfileRef profile : profiles) {
            String profileId = Long.toString(profile.id());
            for (int level : HSK_LEVELS) {
                LessonLevelCounts counts = byProfileLevel.getOrDefault(
                        new ProfileLevelKey(profile.id(), level), ZERO_LESSONS);
                out.sample("hsk_lessons_in_progress", counts.inProgress(),
                        "profile_id", profileId,
                        "profile", profile.name(),
                        "level", PrometheusTextFormatter.formatHskLevel(level));
            }
        }
    }

    /**
     * Writes SRS card state gauges and cumulative review counters per profile.
     *
     * @param out target formatter
     * @param profiles ordered learner profiles
     * @param snapshot metrics snapshot
     */
    private void writeSrsMetrics(
            PrometheusTextFormatter out,
            List<ProfileRef> profiles,
            MetricsSnapshot snapshot) {
        Map<Long, SrsCardProfileStats> srsByProfile = snapshot.srsStatsByProfile();
        Map<Long, ReviewProfileStats> reviewsByProfile = snapshot.reviewStatsByProfile();
        Map<ProfileRatingKey, Long> ratingsByProfile = snapshot.reviewRatingsByProfile();
        Map<Long, String> profileNames = profiles.stream()
                .collect(java.util.stream.Collectors.toMap(ProfileRef::id, ProfileRef::name));

        out.header("hsk_srs_cards_due", "gauge",
                "Active (non-suspended, non-buried) SRS cards currently due per profile.");
        for (ProfileRef profile : profiles) {
            SrsCardProfileStats stats = srsByProfile.getOrDefault(profile.id(), ZERO_SRS);
            out.sample("hsk_srs_cards_due", stats.dueCount(),
                    "profile_id", Long.toString(profile.id()),
                    "profile", profile.name());
        }

        out.header("hsk_srs_cards_suspended", "gauge",
                "Suspended SRS cards per profile.");
        for (ProfileRef profile : profiles) {
            SrsCardProfileStats stats = srsByProfile.getOrDefault(profile.id(), ZERO_SRS);
            out.sample("hsk_srs_cards_suspended", stats.suspendedCount(),
                    "profile_id", Long.toString(profile.id()),
                    "profile", profile.name());
        }

        out.header("hsk_srs_cards_buried", "gauge",
                "Buried SRS cards per profile.");
        for (ProfileRef profile : profiles) {
            SrsCardProfileStats stats = srsByProfile.getOrDefault(profile.id(), ZERO_SRS);
            out.sample("hsk_srs_cards_buried", stats.buriedCount(),
                    "profile_id", Long.toString(profile.id()),
                    "profile", profile.name());
        }

        out.header("hsk_srs_cards", "gauge",
                "Enrolled SRS cards grouped by profile, card type, and lifecycle state.");
        for (SrsCardBucket bucket : snapshot.srsCardBuckets()) {
            String name = profileNames.getOrDefault(bucket.profileId(), "unknown");
            out.sample("hsk_srs_cards", bucket.count(),
                    "profile_id", Long.toString(bucket.profileId()),
                    "profile", name,
                    "card_type", bucket.cardType(),
                    "state", bucket.state());
        }

        out.header("hsk_srs_reviews_total", "counter",
                "Total cumulative SRS flashcard reviews logged per profile.");
        for (ProfileRef profile : profiles) {
            ReviewProfileStats stats = reviewsByProfile.getOrDefault(profile.id(), ZERO_REVIEWS);
            out.sample("hsk_srs_reviews_total", stats.totalReviews(),
                    "profile_id", Long.toString(profile.id()),
                    "profile", profile.name());
        }

        out.header("hsk_srs_reviews_by_rating_total", "counter",
                "Total cumulative SRS flashcard reviews by rating (1=Again, 2=Hard, 3=Good, 4=Easy).");
        for (ProfileRef profile : profiles) {
            String profileId = Long.toString(profile.id());
            for (int rating : RATINGS) {
                long count = ratingsByProfile.getOrDefault(
                        new ProfileRatingKey(profile.id(), rating), 0L);
                out.sample("hsk_srs_reviews_by_rating_total", count,
                        "profile_id", profileId,
                        "profile", profile.name(),
                        "rating", Integer.toString(rating));
            }
        }

        out.header("hsk_srs_reviews_today", "gauge",
                "SRS flashcard reviews logged on the current UTC date per profile.");
        for (ProfileRef profile : profiles) {
            ReviewProfileStats stats = reviewsByProfile.getOrDefault(profile.id(), ZERO_REVIEWS);
            out.sample("hsk_srs_reviews_today", stats.reviewsToday(),
                    "profile_id", Long.toString(profile.id()),
                    "profile", profile.name());
        }

        out.header("hsk_srs_review_duration_seconds_total", "counter",
                "Cumulative positive SRS review response time in seconds per profile.");
        for (ProfileRef profile : profiles) {
            ReviewProfileStats stats = reviewsByProfile.getOrDefault(profile.id(), ZERO_REVIEWS);
            out.sample("hsk_srs_review_duration_seconds_total", stats.responseTimeSecondsTotal(),
                    "profile_id", Long.toString(profile.id()),
                    "profile", profile.name());
        }

        out.header("hsk_srs_retention_ratio", "gauge",
                "Fraction of SRS reviews rated Good or Easy (0.0 to 1.0) per profile.");
        for (ProfileRef profile : profiles) {
            ReviewProfileStats stats = reviewsByProfile.getOrDefault(profile.id(), ZERO_REVIEWS);
            double ratio = stats.totalReviews() <= 0L
                    ? 0.0
                    : (double) stats.goodOrEasyCount() / stats.totalReviews();
            out.sample("hsk_srs_retention_ratio", ratio,
                    "profile_id", Long.toString(profile.id()),
                    "profile", profile.name());
        }

        out.header("hsk_srs_lapses_total", "counter",
                "Total cumulative SRS card lapses per profile.");
        for (ProfileRef profile : profiles) {
            SrsCardProfileStats stats = srsByProfile.getOrDefault(profile.id(), ZERO_SRS);
            out.sample("hsk_srs_lapses_total", stats.totalLapses(),
                    "profile_id", Long.toString(profile.id()),
                    "profile", profile.name());
        }
    }

    /**
     * Writes study streak and distinct active UTC day metrics per profile.
     *
     * @param out target formatter
     * @param profiles ordered learner profiles
     * @param snapshot metrics snapshot
     */
    private void writeActivityMetrics(
            PrometheusTextFormatter out,
            List<ProfileRef> profiles,
            MetricsSnapshot snapshot) {
        Map<Long, ActivityProfileStats> byProfile = snapshot.activityByProfile();

        out.header("hsk_study_streak_days", "gauge",
                "Consecutive UTC days with study activity ending today or yesterday per profile.");
        for (ProfileRef profile : profiles) {
            ActivityProfileStats stats = byProfile.getOrDefault(profile.id(), ZERO_ACTIVITY);
            out.sample("hsk_study_streak_days", stats.currentStreakDays(),
                    "profile_id", Long.toString(profile.id()),
                    "profile", profile.name());
        }

        out.header("hsk_study_active_days_total", "counter",
                "Total distinct UTC calendar days with recorded study activity per profile.");
        for (ProfileRef profile : profiles) {
            ActivityProfileStats stats = byProfile.getOrDefault(profile.id(), ZERO_ACTIVITY);
            out.sample("hsk_study_active_days_total", stats.activeDaysTotal(),
                    "profile_id", Long.toString(profile.id()),
                    "profile", profile.name());
        }
    }

    /**
     * Writes handwriting attempt counters, accuracy ratios, and distinct character gauges.
     *
     * @param out target formatter
     * @param profiles ordered learner profiles
     * @param snapshot metrics snapshot
     */
    private void writeHandwritingMetrics(
            PrometheusTextFormatter out,
            List<ProfileRef> profiles,
            MetricsSnapshot snapshot) {
        Map<Long, HandwritingProfileStats> byProfile = snapshot.handwritingByProfile();
        Map<ProfileLevelKey, HandwritingLevelCounts> byProfileLevel = snapshot.handwritingByProfileLevel();

        out.header("hsk_handwriting_attempts_total", "counter",
                "Total cumulative handwriting practice attempts per profile.");
        for (ProfileRef profile : profiles) {
            HandwritingProfileStats stats = byProfile.getOrDefault(profile.id(), ZERO_HANDWRITING);
            out.sample("hsk_handwriting_attempts_total", stats.attemptsTotal(),
                    "profile_id", Long.toString(profile.id()),
                    "profile", profile.name());
        }

        out.header("hsk_handwriting_passed_total", "counter",
                "Total cumulative passed handwriting attempts per profile.");
        for (ProfileRef profile : profiles) {
            HandwritingProfileStats stats = byProfile.getOrDefault(profile.id(), ZERO_HANDWRITING);
            out.sample("hsk_handwriting_passed_total", stats.passedTotal(),
                    "profile_id", Long.toString(profile.id()),
                    "profile", profile.name());
        }

        out.header("hsk_handwriting_order_matched_total", "counter",
                "Total cumulative handwriting attempts matching strict stroke order per profile.");
        for (ProfileRef profile : profiles) {
            HandwritingProfileStats stats = byProfile.getOrDefault(profile.id(), ZERO_HANDWRITING);
            out.sample("hsk_handwriting_order_matched_total", stats.orderMatchedTotal(),
                    "profile_id", Long.toString(profile.id()),
                    "profile", profile.name());
        }

        out.header("hsk_handwriting_pass_ratio", "gauge",
                "Fraction of passed handwriting attempts (0.0 to 1.0) per profile.");
        for (ProfileRef profile : profiles) {
            HandwritingProfileStats stats = byProfile.getOrDefault(profile.id(), ZERO_HANDWRITING);
            double ratio = stats.attemptsTotal() <= 0L
                    ? 0.0
                    : (double) stats.passedTotal() / stats.attemptsTotal();
            out.sample("hsk_handwriting_pass_ratio", ratio,
                    "profile_id", Long.toString(profile.id()),
                    "profile", profile.name());
        }

        out.header("hsk_handwriting_order_match_ratio", "gauge",
                "Fraction of handwriting attempts matching strict stroke order (0.0 to 1.0) per profile.");
        for (ProfileRef profile : profiles) {
            HandwritingProfileStats stats = byProfile.getOrDefault(profile.id(), ZERO_HANDWRITING);
            double ratio = stats.attemptsTotal() <= 0L
                    ? 0.0
                    : (double) stats.orderMatchedTotal() / stats.attemptsTotal();
            out.sample("hsk_handwriting_order_match_ratio", ratio,
                    "profile_id", Long.toString(profile.id()),
                    "profile", profile.name());
        }

        out.header("hsk_handwriting_characters_practiced", "gauge",
                "Distinct Hanzi characters practiced at least once per profile and HSK level.");
        for (ProfileRef profile : profiles) {
            String profileId = Long.toString(profile.id());
            for (int level : HSK_LEVELS) {
                HandwritingLevelCounts counts = byProfileLevel.getOrDefault(
                        new ProfileLevelKey(profile.id(), level), ZERO_HANDWRITING_LEVEL);
                out.sample("hsk_handwriting_characters_practiced", counts.practicedCharacters(),
                        "profile_id", profileId,
                        "profile", profile.name(),
                        "level", PrometheusTextFormatter.formatHskLevel(level));
            }
        }

        out.header("hsk_handwriting_characters_passed", "gauge",
                "Distinct Hanzi characters passed at least once per profile and HSK level.");
        for (ProfileRef profile : profiles) {
            String profileId = Long.toString(profile.id());
            for (int level : HSK_LEVELS) {
                HandwritingLevelCounts counts = byProfileLevel.getOrDefault(
                        new ProfileLevelKey(profile.id(), level), ZERO_HANDWRITING_LEVEL);
                out.sample("hsk_handwriting_characters_passed", counts.passedCharacters(),
                        "profile_id", profileId,
                        "profile", profile.name(),
                        "level", PrometheusTextFormatter.formatHskLevel(level));
            }
        }
    }

    /**
     * Writes practice quiz and timed mock HSK exam metrics per profile.
     *
     * @param out target formatter
     * @param profiles ordered learner profiles
     * @param snapshot metrics snapshot
     */
    private void writeQuizMetrics(
            PrometheusTextFormatter out,
            List<ProfileRef> profiles,
            MetricsSnapshot snapshot) {
        Map<Long, QuizProfileStats> quizzesByProfile = snapshot.quizStatsByProfile();
        Map<Long, QuizAnswerProfileStats> answersByProfile = snapshot.quizAnswersByProfile();

        out.header("hsk_quizzes_completed_total", "counter",
                "Total cumulative completed practice quiz sessions per profile.");
        for (ProfileRef profile : profiles) {
            QuizProfileStats stats = quizzesByProfile.getOrDefault(profile.id(), ZERO_QUIZZES);
            out.sample("hsk_quizzes_completed_total", stats.completedQuizzes(),
                    "profile_id", Long.toString(profile.id()),
                    "profile", profile.name());
        }

        out.header("hsk_quiz_average_score_ratio", "gauge",
                "Average score across completed practice quizzes (0.0 to 1.0) per profile.");
        for (ProfileRef profile : profiles) {
            QuizProfileStats stats = quizzesByProfile.getOrDefault(profile.id(), ZERO_QUIZZES);
            out.sample("hsk_quiz_average_score_ratio", stats.averageScoreRatio(),
                    "profile_id", Long.toString(profile.id()),
                    "profile", profile.name());
        }

        out.header("hsk_quiz_answers_total", "counter",
                "Total cumulative quiz answers submitted per profile.");
        for (ProfileRef profile : profiles) {
            QuizAnswerProfileStats stats = answersByProfile.getOrDefault(profile.id(), ZERO_QUIZ_ANSWERS);
            out.sample("hsk_quiz_answers_total", stats.answersTotal(),
                    "profile_id", Long.toString(profile.id()),
                    "profile", profile.name());
        }

        out.header("hsk_quiz_answers_correct_total", "counter",
                "Total cumulative correct quiz answers submitted per profile.");
        for (ProfileRef profile : profiles) {
            QuizAnswerProfileStats stats = answersByProfile.getOrDefault(profile.id(), ZERO_QUIZ_ANSWERS);
            out.sample("hsk_quiz_answers_correct_total", stats.correctTotal(),
                    "profile_id", Long.toString(profile.id()),
                    "profile", profile.name());
        }

        out.header("hsk_mock_exams_completed_total", "counter",
                "Total cumulative completed timed mock HSK exams per profile.");
        for (ProfileRef profile : profiles) {
            QuizProfileStats stats = quizzesByProfile.getOrDefault(profile.id(), ZERO_QUIZZES);
            out.sample("hsk_mock_exams_completed_total", stats.mockExamsCompleted(),
                    "profile_id", Long.toString(profile.id()),
                    "profile", profile.name());
        }

        out.header("hsk_mock_exams_passed_total", "counter",
                "Total cumulative completed timed mock HSK exams passed (>= 60%) per profile.");
        for (ProfileRef profile : profiles) {
            QuizProfileStats stats = quizzesByProfile.getOrDefault(profile.id(), ZERO_QUIZZES);
            out.sample("hsk_mock_exams_passed_total", stats.mockExamsPassed(),
                    "profile_id", Long.toString(profile.id()),
                    "profile", profile.name());
        }
    }

    /**
     * Writes offline speech pronunciation evaluation metrics per profile.
     *
     * @param out target formatter
     * @param profiles ordered learner profiles
     * @param snapshot metrics snapshot
     */
    private void writeSpeechMetrics(
            PrometheusTextFormatter out,
            List<ProfileRef> profiles,
            MetricsSnapshot snapshot) {
        Map<Long, SpeechProfileStats> byProfile = snapshot.speechByProfile();

        out.header("hsk_speech_attempts_total", "counter",
                "Total cumulative offline speech evaluation attempts per profile.");
        for (ProfileRef profile : profiles) {
            SpeechProfileStats stats = byProfile.getOrDefault(profile.id(), ZERO_SPEECH);
            out.sample("hsk_speech_attempts_total", stats.attemptsTotal(),
                    "profile_id", Long.toString(profile.id()),
                    "profile", profile.name());
        }

        out.header("hsk_speech_passed_total", "counter",
                "Total cumulative passed offline speech evaluation attempts per profile.");
        for (ProfileRef profile : profiles) {
            SpeechProfileStats stats = byProfile.getOrDefault(profile.id(), ZERO_SPEECH);
            out.sample("hsk_speech_passed_total", stats.passedTotal(),
                    "profile_id", Long.toString(profile.id()),
                    "profile", profile.name());
        }

        out.header("hsk_speech_pass_ratio", "gauge",
                "Fraction of passed offline speech attempts (0.0 to 1.0) per profile.");
        for (ProfileRef profile : profiles) {
            SpeechProfileStats stats = byProfile.getOrDefault(profile.id(), ZERO_SPEECH);
            double ratio = stats.attemptsTotal() <= 0L
                    ? 0.0
                    : (double) stats.passedTotal() / stats.attemptsTotal();
            out.sample("hsk_speech_pass_ratio", ratio,
                    "profile_id", Long.toString(profile.id()),
                    "profile", profile.name());
        }

        out.header("hsk_speech_average_score_ratio", "gauge",
                "Average overall speech pronunciation score (0.0 to 1.0) per profile.");
        for (ProfileRef profile : profiles) {
            SpeechProfileStats stats = byProfile.getOrDefault(profile.id(), ZERO_SPEECH);
            out.sample("hsk_speech_average_score_ratio", stats.averageOverallScore(),
                    "profile_id", Long.toString(profile.id()),
                    "profile", profile.name());
        }

        out.header("hsk_speech_average_tone_score_ratio", "gauge",
                "Average Mandarin tone accuracy score (0.0 to 1.0) per profile.");
        for (ProfileRef profile : profiles) {
            SpeechProfileStats stats = byProfile.getOrDefault(profile.id(), ZERO_SPEECH);
            out.sample("hsk_speech_average_tone_score_ratio", stats.averageToneScore(),
                    "profile_id", Long.toString(profile.id()),
                    "profile", profile.name());
        }
    }

    /**
     * Writes study notes and custom word list gauges per profile.
     *
     * @param out target formatter
     * @param profiles ordered learner profiles
     * @param snapshot metrics snapshot
     */
    private void writeOrganizationMetrics(
            PrometheusTextFormatter out,
            List<ProfileRef> profiles,
            MetricsSnapshot snapshot) {
        out.header("hsk_study_notes", "gauge",
                "Total personal study notes saved per profile.");
        for (ProfileRef profile : profiles) {
            out.sample("hsk_study_notes", snapshot.notesByProfile().getOrDefault(profile.id(), 0L),
                    "profile_id", Long.toString(profile.id()),
                    "profile", profile.name());
        }

        out.header("hsk_word_lists", "gauge",
                "Total custom word lists created per profile.");
        for (ProfileRef profile : profiles) {
            out.sample("hsk_word_lists", snapshot.wordListsByProfile().getOrDefault(profile.id(), 0L),
                    "profile_id", Long.toString(profile.id()),
                    "profile", profile.name());
        }

        out.header("hsk_word_list_items", "gauge",
                "Total vocabulary entries tagged across custom word lists per profile.");
        for (ProfileRef profile : profiles) {
            out.sample("hsk_word_list_items",
                    snapshot.wordListItemsByProfile().getOrDefault(profile.id(), 0L),
                    "profile_id", Long.toString(profile.id()),
                    "profile", profile.name());
        }
    }

    /**
     * Writes global application, audio asset, SQLite size, uptime, and scrape duration gauges.
     *
     * @param out target formatter
     * @param snapshot metrics snapshot
     * @param uptimeSeconds process uptime since bean initialization in seconds
     * @param scrapeDurationSeconds snapshot query duration in seconds
     */
    private void writeRuntimeMetrics(
            PrometheusTextFormatter out,
            MetricsSnapshot snapshot,
            double uptimeSeconds,
            double scrapeDurationSeconds) {
        out.header("hsk_profiles", "gauge",
                "Total number of configured learner profiles.");
        out.sample("hsk_profiles", snapshot.profiles().size());

        out.header("hsk_audio_clips", "gauge",
                "Total indexed offline pronunciation audio clips by speed.");
        out.sample("hsk_audio_clips", snapshot.audioClipCounts().normalClips(), "speed", "normal");
        out.sample("hsk_audio_clips", snapshot.audioClipCounts().slowClips(), "speed", "slow");

        out.header("hsk_database_size_bytes", "gauge",
                "Total SQLite database size in bytes (page_count * page_size).");
        out.sample("hsk_database_size_bytes", snapshot.databaseSizeBytes());

        out.header("hsk_app_uptime_seconds", "gauge",
                "Application uptime since metrics service initialization in seconds.");
        out.sample("hsk_app_uptime_seconds", uptimeSeconds);

        out.header("hsk_metrics_scrape_duration_seconds", "gauge",
                "Duration spent querying and formatting this metrics scrape in seconds.");
        out.sample("hsk_metrics_scrape_duration_seconds", scrapeDurationSeconds);
    }
}
