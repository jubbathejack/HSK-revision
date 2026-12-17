package com.hsk.app.progress;

import java.util.List;

/**
 * Immutable DTOs returned by the extended progress analytics endpoints, covering the study
 * activity heatmap, 7-day SRS due forecast, per-tone speaking accuracy, distinct Hanzi handwriting
 * mastery, and recent timed mock HSK exam history.
 */
public final class ProgressAnalyticsModels {

    /**
     * Prevents instantiation of DTO container class.
     */
    private ProgressAnalyticsModels() {
        // Container class.
    }

    /**
     * Single UTC calendar day bucket in the study activity heatmap.
     *
     * @param date UTC date string in {@code YYYY-MM-DD} format
     * @param totalCount total study actions across reviews, handwriting, quizzes, and speech
     * @param level semantic intensity tier in {@code 0..4} for CSS heatmap styling
     * @param reviews flashcard review count on this date
     * @param handwriting handwriting attempt count on this date
     * @param quizzes completed quiz session count on this date
     * @param speech speech evaluation attempt count on this date
     */
    public record HeatmapDayDto(
            String date,
            int totalCount,
            int level,
            int reviews,
            int handwriting,
            int quizzes,
            int speech) {
    }

    /**
     * Single day bucket in the 7-day SRS due forecast.
     *
     * @param date UTC date string in {@code YYYY-MM-DD} format
     * @param label human-readable label (e.g. {@code "Today"}, {@code "Tomorrow"}, or weekday name)
     * @param dueCount number of active non-suspended review cards due on this day (today includes overdue)
     */
    public record DueForecastDayDto(
            String date,
            String label,
            long dueCount) {
    }

    /**
     * Aggregated pronunciation tone accuracy for one Mandarin tone category ({@code 1..5}).
     *
     * @param tone tone number ({@code 1..4} for lexical tones, {@code 5} for neutral tone)
     * @param label display label (e.g. {@code "Tone 1"} through {@code "Tone 4"}, {@code "Neutral"})
     * @param sampleCount total evaluated syllables recorded for this tone
     * @param passCount evaluated syllables whose spoken tone contour matched accurately
     * @param accuracy pass fraction in {@code [0.0, 1.0]}, or {@code null} when {@code sampleCount == 0}
     */
    public record ToneAccuracyDto(
            int tone,
            String label,
            int sampleCount,
            int passCount,
            Double accuracy) {
    }

    /**
     * Per-HSK-level distinct Hanzi handwriting mastery breakdown.
     *
     * @param hskLevel HSK level ({@code 1..7}, where {@code 7} represents HSK 7–9)
     * @param totalCharacters total distinct HSK characters introduced at this level
     * @param practicedCharacters distinct characters at this level attempted at least once
     * @param passedCharacters distinct characters at this level passed in strict stroke order
     */
    public record LevelHandwritingDto(
            int hskLevel,
            long totalCharacters,
            long practicedCharacters,
            long passedCharacters) {
    }

    /**
     * Overall distinct Hanzi handwriting mastery summary across all HSK 1–9 characters.
     *
     * @param distinctPassedChars distinct HSK 1–9 characters passed at least once
     * @param totalHskCharacters total distinct HSK 1–9 characters in the curriculum
     * @param distinctPracticedChars distinct HSK 1–9 characters attempted at least once
     * @param byLevel ordered per-level handwriting mastery breakdown ({@code 1..7})
     */
    public record HandwritingMasteryDto(
            long distinctPassedChars,
            long totalHskCharacters,
            long distinctPracticedChars,
            List<LevelHandwritingDto> byLevel) {
    }

    /**
     * Section-level accuracy breakdown persisted with a completed mock HSK exam.
     *
     * @param section machine-readable section key ({@code listening}, {@code reading}, {@code cloze},
     *                {@code tone}, or {@code writing})
     * @param label human-readable section label
     * @param total total questions in this section
     * @param correct correct answers in this section
     * @param accuracy section accuracy fraction in {@code [0.0, 1.0]}
     */
    public record SectionScoreDto(
            String section,
            String label,
            int total,
            int correct,
            double accuracy) {
    }

    /**
     * Summary row for a recently completed timed mock HSK exam session.
     *
     * @param sessionId persisted {@code quiz_sessions.id}
     * @param hskLevel HSK level tested ({@code 1..7})
     * @param totalQuestions total questions in the exam
     * @param correctCount total questions answered correctly
     * @param score overall accuracy fraction in {@code [0.0, 1.0]}
     * @param passed {@code true} when {@code score >= 0.60}
     * @param elapsedSeconds learner elapsed duration in seconds, or {@code null}
     * @param timeLimitSeconds configured exam time limit in seconds, or {@code null}
     * @param completedAt UTC completion timestamp string
     * @param sectionScores per-section score breakdown
     */
    public record MockExamHistoryDto(
            long sessionId,
            int hskLevel,
            int totalQuestions,
            int correctCount,
            double score,
            boolean passed,
            Integer elapsedSeconds,
            Integer timeLimitSeconds,
            String completedAt,
            List<SectionScoreDto> sectionScores) {
    }

    /**
     * Aggregate response returned by {@code GET /api/progress/analytics}.
     *
     * @param days number of UTC calendar days included in the heatmap window
     * @param heatmap chronological daily activity buckets covering the requested window
     * @param dueForecast 7-day upcoming SRS review load forecast starting today (UTC)
     * @param toneMastery per-tone speaking accuracy across tones {@code 1..5}
     * @param handwritingMastery distinct Hanzi handwriting mastery overall and per HSK level
     * @param recentMockExams up to 10 most recent completed timed mock HSK exams
     */
    public record ProgressAnalyticsResponse(
            int days,
            List<HeatmapDayDto> heatmap,
            List<DueForecastDayDto> dueForecast,
            List<ToneAccuracyDto> toneMastery,
            HandwritingMasteryDto handwritingMastery,
            List<MockExamHistoryDto> recentMockExams) {
    }
}
