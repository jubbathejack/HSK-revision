package com.hsk.app.metrics;

import java.util.List;
import java.util.Map;

/**
 * Immutable snapshot records aggregated from SQLite during a single Prometheus scrape.
 */
public final class PrometheusMetricsModels {

    /**
     * Prevents instantiation of this DTO container class.
     */
    private PrometheusMetricsModels() {
        // Container class.
    }

    /**
     * Lightweight learner profile identifier and display name used as Prometheus labels.
     *
     * @param id profile primary key
     * @param name profile display name
     */
    public record ProfileRef(long id, String name) {
    }

    /**
     * Composite key identifying a learner profile and HSK level code ({@code 1..7}).
     *
     * @param profileId learner profile primary key
     * @param hskLevel HSK level code ({@code 7} represents HSK 7–9)
     */
    public record ProfileLevelKey(long profileId, int hskLevel) {
    }

    /**
     * Composite key identifying a learner profile and SM-2/FSRS review rating ({@code 1..4}).
     *
     * @param profileId learner profile primary key
     * @param rating review rating value ({@code 1=Again, 2=Hard, 3=Good, 4=Easy})
     */
    public record ProfileRatingKey(long profileId, int rating) {
    }

    /**
     * Distinct vocabulary mastery counts for a single profile and HSK level.
     *
     * @param enrolled entries with at least one SRS card
     * @param learning entries in active learning/relearning (non-new and not yet mastered)
     * @param mastered entries meeting mastery criteria ({@code interval_days >= 14} or
     *                 {@code repetitions >= 3})
     */
    public record VocabLevelCounts(long enrolled, long learning, long mastered) {
    }

    /**
     * Lesson progress counts for a single profile and HSK level.
     *
     * @param completed lessons marked completed
     * @param inProgress lessons currently in progress
     */
    public record LessonLevelCounts(long completed, long inProgress) {
    }

    /**
     * SRS card count grouped by profile, card type, and lifecycle state.
     *
     * @param profileId learner profile primary key
     * @param cardType SRS card mode (e.g. {@code recognition}, {@code recall})
     * @param state card lifecycle state (e.g. {@code new}, {@code learning}, {@code review})
     * @param count number of cards in this bucket
     */
    public record SrsCardBucket(long profileId, String cardType, String state, long count) {
    }

    /**
     * Profile-level SRS card summary counts.
     *
     * @param dueCount active (non-suspended, non-buried) non-new cards due now
     * @param suspendedCount cards marked suspended
     * @param buriedCount cards currently buried past today's UTC date
     * @param totalLapses cumulative lapse count across all cards
     */
    public record SrsCardProfileStats(
            long dueCount,
            long suspendedCount,
            long buriedCount,
            long totalLapses) {
    }

    /**
     * Profile-level SRS review log aggregates.
     *
     * @param totalReviews total cumulative flashcard reviews
     * @param reviewsToday flashcard reviews logged on the current UTC date
     * @param goodOrEasyCount cumulative reviews rated Good ({@code 3}) or Easy ({@code 4})
     * @param responseTimeSecondsTotal cumulative positive review response time in seconds
     */
    public record ReviewProfileStats(
            long totalReviews,
            long reviewsToday,
            long goodOrEasyCount,
            double responseTimeSecondsTotal) {
    }

    /**
     * Profile-level study streak and active UTC day counts.
     *
     * @param currentStreakDays consecutive UTC days with activity ending today or yesterday
     * @param activeDaysTotal total distinct UTC days with recorded study activity
     */
    public record ActivityProfileStats(int currentStreakDays, long activeDaysTotal) {
    }

    /**
     * Profile-level handwriting practice attempt aggregates.
     *
     * @param attemptsTotal total handwriting attempts
     * @param passedTotal total passed handwriting attempts
     * @param orderMatchedTotal total attempts matching strict stroke order
     */
    public record HandwritingProfileStats(
            long attemptsTotal,
            long passedTotal,
            long orderMatchedTotal) {
    }

    /**
     * Distinct character handwriting mastery counts for a single profile and HSK level.
     *
     * @param practicedCharacters distinct characters attempted at least once
     * @param passedCharacters distinct characters passed at least once
     */
    public record HandwritingLevelCounts(long practicedCharacters, long passedCharacters) {
    }

    /**
     * Profile-level completed quiz and timed mock HSK exam aggregates.
     *
     * @param completedQuizzes total completed quiz sessions (including mock exams)
     * @param averageScoreRatio average score across completed quizzes in {@code [0.0, 1.0]}
     * @param mockExamsCompleted total completed timed mock HSK exams
     * @param mockExamsPassed total completed mock HSK exams scoring at least 60%
     */
    public record QuizProfileStats(
            long completedQuizzes,
            double averageScoreRatio,
            long mockExamsCompleted,
            long mockExamsPassed) {
    }

    /**
     * Profile-level cumulative quiz answer totals.
     *
     * @param answersTotal total submitted quiz answers
     * @param correctTotal total correct quiz answers
     */
    public record QuizAnswerProfileStats(long answersTotal, long correctTotal) {
    }

    /**
     * Profile-level offline speech evaluation aggregates.
     *
     * @param attemptsTotal total speech evaluation attempts
     * @param passedTotal total passed speech evaluation attempts
     * @param averageOverallScore average overall pronunciation score in {@code [0.0, 1.0]}
     * @param averageToneScore average tone accuracy score in {@code [0.0, 1.0]}
     */
    public record SpeechProfileStats(
            long attemptsTotal,
            long passedTotal,
            double averageOverallScore,
            double averageToneScore) {
    }

    /**
     * Global offline pronunciation audio clip counts.
     *
     * @param normalClips total indexed normal-speed ({@code 1.0x}) audio clips
     * @param slowClips total indexed native slow-speed ({@code 0.75x}) audio clips
     */
    public record AudioClipCounts(long normalClips, long slowClips) {
    }

    /**
     * Complete point-in-time snapshot of application and learner progress metrics.
     *
     * @param profiles ordered list of all learner profiles
     * @param curriculumVocabByLevel total vocabulary entries per HSK level code
     * @param curriculumLessonsByLevel total lessons per HSK level code
     * @param curriculumCharactersByLevel total Hanzi characters per HSK level code
     * @param vocabByProfileLevel vocabulary mastery counts keyed by profile and HSK level
     * @param lessonsByProfileLevel lesson completion counts keyed by profile and HSK level
     * @param srsStatsByProfile SRS card summary stats keyed by profile ID
     * @param srsCardBuckets SRS card counts grouped by profile, card type, and state
     * @param reviewStatsByProfile review log aggregates keyed by profile ID
     * @param reviewRatingsByProfile review counts keyed by profile ID and rating ({@code 1..4})
     * @param activityByProfile streak and active day counts keyed by profile ID
     * @param handwritingByProfile handwriting attempt aggregates keyed by profile ID
     * @param handwritingByProfileLevel distinct character handwriting counts keyed by profile and level
     * @param quizStatsByProfile completed quiz and mock exam stats keyed by profile ID
     * @param quizAnswersByProfile cumulative quiz answer totals keyed by profile ID
     * @param speechByProfile speech evaluation aggregates keyed by profile ID
     * @param notesByProfile study note counts keyed by profile ID
     * @param wordListsByProfile custom word list counts keyed by profile ID
     * @param wordListItemsByProfile custom word list item counts keyed by profile ID
     * @param audioClipCounts global normal and slow offline audio clip counts
     * @param databaseSizeBytes total SQLite database size in bytes
     */
    public record MetricsSnapshot(
            List<ProfileRef> profiles,
            Map<Integer, Long> curriculumVocabByLevel,
            Map<Integer, Long> curriculumLessonsByLevel,
            Map<Integer, Long> curriculumCharactersByLevel,
            Map<ProfileLevelKey, VocabLevelCounts> vocabByProfileLevel,
            Map<ProfileLevelKey, LessonLevelCounts> lessonsByProfileLevel,
            Map<Long, SrsCardProfileStats> srsStatsByProfile,
            List<SrsCardBucket> srsCardBuckets,
            Map<Long, ReviewProfileStats> reviewStatsByProfile,
            Map<ProfileRatingKey, Long> reviewRatingsByProfile,
            Map<Long, ActivityProfileStats> activityByProfile,
            Map<Long, HandwritingProfileStats> handwritingByProfile,
            Map<ProfileLevelKey, HandwritingLevelCounts> handwritingByProfileLevel,
            Map<Long, QuizProfileStats> quizStatsByProfile,
            Map<Long, QuizAnswerProfileStats> quizAnswersByProfile,
            Map<Long, SpeechProfileStats> speechByProfile,
            Map<Long, Long> notesByProfile,
            Map<Long, Long> wordListsByProfile,
            Map<Long, Long> wordListItemsByProfile,
            AudioClipCounts audioClipCounts,
            long databaseSizeBytes) {
    }
}
