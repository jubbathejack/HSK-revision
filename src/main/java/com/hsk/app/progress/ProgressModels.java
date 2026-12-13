package com.hsk.app.progress;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * Immutable DTOs for learning progress analytics, weak-item tracking, and JSON backup/restore.
 */
public final class ProgressModels {

    /**
     * Prevents instantiation of DTO container class.
     */
    private ProgressModels() {
        // Container class.
    }

    /**
     * Vocabulary mastery breakdown for a single HSK 3.0 level.
     *
     * @param hskLevel HSK level number (1–9)
     * @param totalEntries total vocabulary entries in this level
     * @param enrolledEntries entries enrolled in SRS flashcards
     * @param learningEntries entries actively in learning/relearning or short intervals
     * @param masteredEntries entries with interval {@code >= 14} days or {@code repetitions >= 3}
     * @param unseenEntries entries not yet studied
     */
    public record LevelMasteryDto(
            int hskLevel,
            long totalEntries,
            long enrolledEntries,
            long learningEntries,
            long masteredEntries,
            long unseenEntries) {
    }

    /**
     * Vocabulary item identified as needing targeted review based on lapses, quiz misses, or handwriting fails.
     *
     * @param entryId HSK entry primary key
     * @param simplified simplified Chinese word
     * @param hskLevel HSK 3.0 level
     * @param pinyinTone primary tone-marked pinyin
     * @param definition primary English definition
     * @param lapses total SRS lapses
     * @param quizMisses total incorrect practice question answers
     * @param handwritingFails total failed character handwriting attempts
     */
    public record WeakItemDto(
            long entryId,
            String simplified,
            int hskLevel,
            String pinyinTone,
            String definition,
            long lapses,
            long quizMisses,
            long handwritingFails) {
    }

    /**
     * Complete learner progress overview rendered by the Progress Dashboard.
     *
     * @param levelMastery per-level mastery breakdowns
     * @param reviewsToday flashcard reviews logged on the current UTC date
     * @param totalReviews cumulative flashcard reviews logged
     * @param retentionRate fraction of reviews graded Good or Easy ({@code 0.0..1.0})
     * @param currentStreakDays consecutive UTC days with at least one flashcard review or quiz or handwriting attempt
     * @param dueNowCount cards currently due for review
     * @param handwritingAttempts total handwriting attempts
     * @param handwritingPassRate fraction of passed handwriting attempts ({@code 0.0..1.0})
     * @param handwritingOrderMatchRate fraction of attempts matching strict stroke order ({@code 0.0..1.0})
     * @param practicedCharactersCount distinct characters practiced
     * @param completedQuizzes completed practice quiz sessions
     * @param averageQuizScore average quiz score ({@code 0.0..1.0})
     * @param weakItems top weak items needing focused review
     */
    public record ProgressSummaryResponse(
            List<LevelMasteryDto> levelMastery,
            long reviewsToday,
            long totalReviews,
            double retentionRate,
            int currentStreakDays,
            long dueNowCount,
            long handwritingAttempts,
            double handwritingPassRate,
            double handwritingOrderMatchRate,
            long practicedCharactersCount,
            long completedQuizzes,
            double averageQuizScore,
            List<WeakItemDto> weakItems) {
    }

    /**
     * Portable SRS card record for JSON progress backups.
     *
     * @param simplified simplified Chinese word
     * @param hskLevel HSK level
     * @param cardType card mode
     * @param state lifecycle state
     * @param easeFactor ease factor
     * @param intervalDays interval in days
     * @param repetitions consecutive repetitions
     * @param lapses lapse count
     * @param dueAt ISO-8601 due timestamp
     * @param lastReviewedAt ISO-8601 last review timestamp, or {@code null}
     */
    public record BackupSrsCard(
            @NotBlank @Size(max = 32) String simplified,
            @Min(1) @Max(9) int hskLevel,
            @NotBlank @Size(max = 20) String cardType,
            @NotBlank @Size(max = 20) String state,
            double easeFactor,
            @Min(0) int intervalDays,
            @Min(0) int repetitions,
            @Min(0) int lapses,
            @NotBlank @Size(max = 64) String dueAt,
            @Size(max = 64) String lastReviewedAt) {
    }

    /**
     * Portable handwriting attempt record for JSON progress backups.
     *
     * @param charUtf8 single CJK character
     * @param mode practice mode
     * @param strokeCountExpected expected strokes
     * @param strokeCountActual actual strokes
     * @param orderMatched whether strict stroke order matched
     * @param score similarity score
     * @param passed whether passed
     * @param attemptedAt ISO-8601 timestamp
     */
    public record BackupHandwritingAttempt(
            @NotBlank @Size(max = 4) String charUtf8,
            @NotBlank @Size(max = 20) String mode,
            @Min(1) int strokeCountExpected,
            @Min(0) int strokeCountActual,
            boolean orderMatched,
            double score,
            boolean passed,
            @NotBlank @Size(max = 64) String attemptedAt) {
    }

    /**
     * Complete portable JSON backup of learner progress across SRS and handwriting.
     *
     * @param schemaVersion backup format version ({@code 1})
     * @param exportedAt ISO-8601 export timestamp
     * @param srsCards saved SRS card schedules
     * @param handwritingAttempts saved handwriting attempts
     */
    public record ProgressBackupPayload(
            @Min(1) @Max(10) int schemaVersion,
            @NotBlank @Size(max = 64) String exportedAt,
            @NotNull @Size(max = 20000) List<@Valid BackupSrsCard> srsCards,
            @NotNull @Size(max = 50000) List<@Valid BackupHandwritingAttempt> handwritingAttempts) {
    }

    /**
     * Result returned after importing a progress backup.
     *
     * @param importedCards number of SRS cards restored
     * @param importedHandwritingAttempts number of handwriting attempts restored
     */
    public record ProgressImportResult(int importedCards, int importedHandwritingAttempts) {
    }
}
