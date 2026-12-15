package com.hsk.app.progress;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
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
     * @param speechFails total failed speaking pronunciation attempts
     */
    public record WeakItemDto(
            long entryId,
            String simplified,
            int hskLevel,
            String pinyinTone,
            String definition,
            long lapses,
            long quizMisses,
            long handwritingFails,
            long speechFails) {
    }

    /**
     * Lesson completion breakdown for a single HSK 3.0 level.
     *
     * @param hskLevel HSK level number (1–9)
     * @param totalLessons total lessons available in this level
     * @param completedLessons lessons marked completed in this level
     * @param inProgressLessons lessons currently in progress in this level
     */
    public record LessonLevelProgressDto(
            int hskLevel,
            long totalLessons,
            long completedLessons,
            long inProgressLessons) {
    }

    /**
     * Complete learner progress overview rendered by the Progress Dashboard.
     *
     * @param levelMastery per-level mastery breakdowns
     * @param reviewsToday flashcard reviews logged on the current UTC date
     * @param totalReviews cumulative flashcard reviews logged
     * @param retentionRate fraction of reviews graded Good or Easy ({@code 0.0..1.0})
     * @param currentStreakDays consecutive UTC days with at least one flashcard review, quiz, handwriting,
     *                          or speaking attempt
     * @param dueNowCount cards currently due for review
     * @param handwritingAttempts total handwriting attempts
     * @param handwritingPassRate fraction of passed handwriting attempts ({@code 0.0..1.0})
     * @param handwritingOrderMatchRate fraction of attempts matching strict stroke order ({@code 0.0..1.0})
     * @param practicedCharactersCount distinct characters practiced
     * @param completedQuizzes completed practice quiz sessions
     * @param averageQuizScore average quiz score ({@code 0.0..1.0})
     * @param weakItems top weak items needing focused review
     * @param totalLessons total available lessons across HSK levels
     * @param completedLessons total completed lessons
     * @param inProgressLessons total lessons currently in progress
     * @param lessonProgressByLevel per-level lesson completion breakdowns
     * @param speechAttempts total speech pronunciation attempts
     * @param speechPassRate fraction of passed speech attempts ({@code 0.0..1.0})
     * @param averageSpeechScore average overall speech pronunciation score ({@code 0.0..1.0})
     * @param averageToneScore average Mandarin tone accuracy score ({@code 0.0..1.0})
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
            List<WeakItemDto> weakItems,
            long totalLessons,
            long completedLessons,
            long inProgressLessons,
            List<LessonLevelProgressDto> lessonProgressByLevel,
            long speechAttempts,
            double speechPassRate,
            double averageSpeechScore,
            double averageToneScore) {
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
     * Portable lesson progress record for JSON progress backups.
     *
     * @param slug stable portable lesson identifier
     * @param status lesson completion status ({@code not_started}, {@code in_progress}, or {@code completed})
     * @param currentStep zero-based stepper index ({@code 0..4})
     * @param vocabReviewed whether vocabulary step has been reviewed
     * @param grammarReviewed whether grammar step has been reviewed
     * @param handwritingPassedChars list of passed handwriting characters
     * @param bestQuizScore best checkpoint score in {@code [0.0, 1.0]}
     * @param attemptsCount total checkpoint quiz attempts
     * @param startedAt ISO-8601 start timestamp, or {@code null}
     * @param completedAt ISO-8601 completion timestamp, or {@code null}
     * @param updatedAt ISO-8601 last updated timestamp
     */
    public record BackupLessonProgress(
            @NotBlank @Size(max = 80) String slug,
            @NotBlank @Pattern(regexp = "not_started|in_progress|completed") String status,
            @Min(0) @Max(4) int currentStep,
            boolean vocabReviewed,
            boolean grammarReviewed,
            @NotNull @Size(max = 200) List<@NotBlank @Size(max = 4) String> handwritingPassedChars,
            double bestQuizScore,
            @Min(0) int attemptsCount,
            @Size(max = 64) String startedAt,
            @Size(max = 64) String completedAt,
            @NotBlank @Size(max = 64) String updatedAt) {
    }

    /**
     * Portable speech pronunciation attempt record for JSON progress backups.
     *
     * @param targetType target context ({@code entry}, {@code phrase}, {@code lesson_phrase}, or {@code quiz})
     * @param simplified optional simplified Chinese word for matching {@code hsk_entries}
     * @param hskLevel optional HSK level for matching {@code hsk_entries}
     * @param phraseText optional Chinese example phrase text for matching {@code example_phrases}
     * @param expectedText expected Chinese text evaluated
     * @param expectedPinyin expected tone-numbered pinyin sequence
     * @param recognizedText recognized ASR transcript
     * @param recognizedPinyin recognized tone-numbered pinyin sequence
     * @param overallScore overall pronunciation score in {@code [0.0, 1.0]}
     * @param segmentalScore segmental pinyin accuracy score in {@code [0.0, 1.0]}
     * @param toneScore tone accuracy score in {@code [0.0, 1.0]}
     * @param passed whether evaluation passed threshold
     * @param syllableDetailsJson serialized JSON array of per-syllable feedback
     * @param attemptedAt ISO-8601 attempt timestamp
     */
    public record BackupSpeechAttempt(
            @NotBlank @Pattern(regexp = "entry|phrase|lesson_phrase|quiz") String targetType,
            @Size(max = 32) String simplified,
            @Min(1) @Max(9) Integer hskLevel,
            @Size(max = 300) String phraseText,
            @NotBlank @Size(max = 300) String expectedText,
            @NotBlank @Size(max = 400) String expectedPinyin,
            @NotNull @Size(max = 300) String recognizedText,
            @NotNull @Size(max = 400) String recognizedPinyin,
            double overallScore,
            double segmentalScore,
            double toneScore,
            boolean passed,
            @NotNull @Size(max = 8000) String syllableDetailsJson,
            @NotBlank @Size(max = 64) String attemptedAt) {
    }

    /**
     * Portable syllable contour record inside a {@link BackupToneReference}.
     *
     * @param syllableIndex zero-based syllable index
     * @param character Chinese character
     * @param baseSyllable toneless pinyin letters
     * @param canonicalTone canonical citation tone ({@code 1..5})
     * @param spokenTone sandhi-adjusted spoken tone ({@code 1..5})
     * @param finalSyllable whether syllable is utterance-final
     * @param prevTone preceding spoken tone ({@code 0} if first)
     * @param nextTone following spoken tone ({@code 0} if final)
     * @param voiced whether voiced pitch contour was captured
     * @param contourJson JSON array string of 7 Chao values
     * @param startMean initial-third mean Chao value
     * @param endMean final-third mean Chao value
     * @param meanChao overall mean Chao value
     * @param minChao minimum Chao value
     * @param maxChao maximum Chao value
     * @param slope pitch slope
     * @param dip pitch dip depth
     * @param minPosFraction normalized minimum pitch position
     * @param baselineDetectedTone uncalibrated baseline detected tone
     * @param baselineToneScore uncalibrated baseline tone score
     */
    public record BackupToneReferenceSyllable(
            @Min(0) int syllableIndex,
            @NotNull @Size(max = 8) String character,
            @NotNull @Size(max = 24) String baseSyllable,
            @Min(1) @Max(5) int canonicalTone,
            @Min(1) @Max(5) int spokenTone,
            boolean finalSyllable,
            @Min(0) @Max(5) int prevTone,
            @Min(0) @Max(5) int nextTone,
            boolean voiced,
            @NotNull @Size(max = 256) String contourJson,
            double startMean,
            double endMean,
            double meanChao,
            double minChao,
            double maxChao,
            double slope,
            double dip,
            double minPosFraction,
            @Min(1) @Max(5) Integer baselineDetectedTone,
            double baselineToneScore) {
    }

    /**
     * Portable contour-only native speaker tone reference record for JSON progress backups
     * (excludes raw WAV BLOB audio).
     *
     * @param speakerLabel speaker identifier
     * @param phraseText optional linked {@code example_phrases.chinese_text}
     * @param expectedText expected Chinese text
     * @param normalizedText Hanzi-only normalized text
     * @param expectedPinyin canonical tone-marked pinyin
     * @param spokenExpectedPinyin sandhi-adjusted spoken pinyin
     * @param recognizedText recognized ASR transcript
     * @param syllableCount expected syllable count
     * @param durationSeconds recorded duration in seconds
     * @param utteranceSpanSemitones speaker utterance pitch range in semitones
     * @param baselineToneScore average baseline tone score
     * @param enabled whether this reference is enabled
     * @param createdAt ISO-8601 creation timestamp
     * @param syllables extracted syllable contours
     */
    public record BackupToneReference(
            @NotBlank @Size(max = 40) String speakerLabel,
            @Size(max = 300) String phraseText,
            @NotBlank @Size(max = 300) String expectedText,
            @NotBlank @Size(max = 300) String normalizedText,
            @NotBlank @Size(max = 400) String expectedPinyin,
            @NotBlank @Size(max = 400) String spokenExpectedPinyin,
            @NotNull @Size(max = 300) String recognizedText,
            @Min(1) @Max(120) int syllableCount,
            double durationSeconds,
            double utteranceSpanSemitones,
            double baselineToneScore,
            boolean enabled,
            @NotBlank @Size(max = 64) String createdAt,
            @NotNull @Size(max = 120) List<@Valid BackupToneReferenceSyllable> syllables) {
    }

    /**
     * Complete portable JSON backup of learner progress across SRS, handwriting, lessons, speaking,
     * and native speaker tone calibration references.
     *
     * @param schemaVersion backup format version ({@code 1})
     * @param exportedAt ISO-8601 export timestamp
     * @param srsCards saved SRS card schedules
     * @param handwritingAttempts saved handwriting attempts
     * @param lessonProgress optional saved lesson progress records (nullable for v1 compatibility)
     * @param speechAttempts optional saved speech evaluation attempts (nullable for v1 compatibility)
     * @param toneReferences optional saved native speaker tone references (nullable for v1 compatibility)
     */
    public record ProgressBackupPayload(
            @Min(1) @Max(10) int schemaVersion,
            @NotBlank @Size(max = 64) String exportedAt,
            @NotNull @Size(max = 100000) List<@Valid BackupSrsCard> srsCards,
            @NotNull @Size(max = 50000) List<@Valid BackupHandwritingAttempt> handwritingAttempts,
            @Size(max = 2000) List<@Valid BackupLessonProgress> lessonProgress,
            @Size(max = 50000) List<@Valid BackupSpeechAttempt> speechAttempts,
            @Size(max = 500) List<@Valid BackupToneReference> toneReferences) {
    }

    /**
     * Result returned after importing a progress backup.
     *
     * @param importedCards number of SRS cards restored
     * @param importedHandwritingAttempts number of handwriting attempts restored
     * @param importedLessons number of lesson progress records restored
     * @param importedSpeechAttempts number of speech evaluation attempts restored
     * @param importedToneReferences number of native speaker tone references restored
     */
    public record ProgressImportResult(
            int importedCards,
            int importedHandwritingAttempts,
            int importedLessons,
            int importedSpeechAttempts,
            int importedToneReferences) {
    }
}
