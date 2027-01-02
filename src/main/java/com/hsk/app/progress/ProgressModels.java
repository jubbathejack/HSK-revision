package com.hsk.app.progress;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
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
     * Single actionable step inside the learner's Today's Study Plan checklist.
     *
     * @param id stable step identifier ({@code srs_review}, {@code next_lesson},
     *           {@code plateau_drill}, or {@code handwriting_practice})
     * @param title concise human-readable step heading
     * @param subtitle secondary description with contextual counts or unit details
     * @param actionLabel button label launching the step
     * @param targetTab frontend tab identifier to activate
     * @param actionType action dispatch hint ({@code open_flashcards}, {@code open_lesson},
     *                   {@code open_lessons}, {@code start_quiz}, or {@code open_handwriting})
     * @param level recommended HSK level filter ({@code 0} for all levels, or {@code 1..7})
     * @param lessonId optional target lesson primary key when {@code actionType} is {@code open_lesson}
     * @param quizMode optional practice quiz mode when {@code actionType} is {@code start_quiz}
     * @param focusWeak whether to enable weak-item focus when launching a quiz
     * @param completed {@code true} if today's goal for this step has been satisfied
     * @param estimatedMinutes estimated remaining minutes to finish this step ({@code 0} when completed)
     * @param progressText compact progress indicator label (e.g., {@code "12/100 today"})
     */
    public record DailyPlanStepDto(
            String id,
            String title,
            String subtitle,
            String actionLabel,
            String targetTab,
            String actionType,
            int level,
            Long lessonId,
            String quizMode,
            boolean focusWeak,
            boolean completed,
            int estimatedMinutes,
            String progressText) {
    }

    /**
     * Learner onboarding, target goal, and earned streak-freeze preferences for the active profile.
     *
     * @param onboardingCompleted whether the learner completed or skipped initial onboarding
     * @param targetHskLevel target HSK 3.0 level ({@code 1..7}, where {@code 7} represents HSK 7–9)
     * @param targetExamDate optional ISO-8601 date ({@code YYYY-MM-DD}) of a target exam, or {@code null}
     * @param dailyMinutesGoal desired daily study time target in minutes ({@code 5..120})
     * @param streakFreezesAvailable earned streak freezes ready to protect a missed day ({@code 0..2})
     * @param streakFreezesUsedCount number of streak freezes historically used by this profile
     */
    public record LearnerPreferencesDto(
            boolean onboardingCompleted,
            int targetHskLevel,
            String targetExamDate,
            int dailyMinutesGoal,
            int streakFreezesAvailable,
            int streakFreezesUsedCount) {
    }

    /**
     * Request payload updating onboarding completion, target HSK level, optional exam date, and
     * daily study minutes goal for the active profile.
     *
     * @param onboardingCompleted optional onboarding completion flag
     * @param targetHskLevel optional target HSK level ({@code 1..7})
     * @param targetExamDate optional ISO-8601 target exam date ({@code YYYY-MM-DD}), blank clears it
     * @param dailyMinutesGoal optional daily study goal in minutes ({@code 5..120})
     */
    public record UpdateLearnerPreferencesRequest(
            Boolean onboardingCompleted,
            @Min(1) @Max(7) Integer targetHskLevel,
            @Size(max = 16) String targetExamDate,
            @Min(5) @Max(120) Integer dailyMinutesGoal) {
    }

    /**
     * Personalized daily study plan summary computed dynamically for the active learner profile.
     *
     * @param dateUtc current UTC date in {@code YYYY-MM-DD} format
     * @param streakDays consecutive UTC study streak length in days
     * @param reviewsToday flashcard reviews logged on {@code dateUtc}
     * @param dailyReviewLimit profile's configured daily SRS review limit
     * @param dueNowCount active SRS cards currently due for review
     * @param completedSteps number of completed steps in {@code steps}
     * @param totalSteps total number of steps in {@code steps}
     * @param estimatedMinutesRemaining total estimated minutes across incomplete steps
     * @param recommendedLevel recommended HSK level derived from the active or next lesson
     * @param steps ordered list of daily study plan steps
     * @param targetHskLevel learner's configured target HSK level ({@code 1..7})
     * @param targetExamDate optional configured exam date ({@code YYYY-MM-DD})
     * @param dailyMinutesGoal configured daily study goal in minutes
     * @param onboardingCompleted whether initial onboarding has been completed or skipped
     * @param streakFreezesAvailable earned streak freezes currently available ({@code 0..2})
     * @param streakProtectedByFreeze whether the active streak is currently bridged by a streak freeze
     */
    public record DailyPlanResponse(
            String dateUtc,
            int streakDays,
            long reviewsToday,
            int dailyReviewLimit,
            long dueNowCount,
            int completedSteps,
            int totalSteps,
            int estimatedMinutesRemaining,
            int recommendedLevel,
            List<DailyPlanStepDto> steps,
            int targetHskLevel,
            String targetExamDate,
            int dailyMinutesGoal,
            boolean onboardingCompleted,
            int streakFreezesAvailable,
            boolean streakProtectedByFreeze) {

        /**
         * Backward-compatible constructor omitting Phase 2D goal and streak-freeze fields.
         *
         * @param dateUtc current UTC date
         * @param streakDays consecutive UTC study streak length
         * @param reviewsToday reviews logged today
         * @param dailyReviewLimit configured daily review limit
         * @param dueNowCount cards due now
         * @param completedSteps completed step count
         * @param totalSteps total step count
         * @param estimatedMinutesRemaining remaining estimated minutes
         * @param recommendedLevel recommended HSK level
         * @param steps daily plan step list
         */
        public DailyPlanResponse(
                String dateUtc,
                int streakDays,
                long reviewsToday,
                int dailyReviewLimit,
                long dueNowCount,
                int completedSteps,
                int totalSteps,
                int estimatedMinutesRemaining,
                int recommendedLevel,
                List<DailyPlanStepDto> steps) {
            this(dateUtc, streakDays, reviewsToday, dailyReviewLimit, dueNowCount,
                    completedSteps, totalSteps, estimatedMinutesRemaining, recommendedLevel, steps,
                    Math.max(1, recommendedLevel), null, 15, false, 1, false);
        }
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
     * @param suspended optional suspended flag (nullable for legacy v1 compatibility; defaults to {@code false})
     * @param buriedUntil optional UTC date ({@code YYYY-MM-DD}) until which card is buried, or {@code null}
     * @param fsrsStability optional persisted FSRS stability in days, or {@code null}
     * @param fsrsDifficulty optional persisted FSRS difficulty, or {@code null}
     * @param minedSentenceZh optional {@code 1T} mined Chinese sentence text
     * @param minedSentencePinyin optional {@code 1T} mined sentence pinyin
     * @param minedSentenceEn optional {@code 1T} mined sentence English translation
     * @param minedAudioKey optional {@code 1T} mined sentence audio clip key
     * @param minedSourceTitle optional {@code 1T} mined sentence source label
     */
    public record BackupSrsCard(
            @NotBlank @Size(max = 32) String simplified,
            @Min(1) @Max(9) int hskLevel,
            @NotBlank @Pattern(regexp = "recognition|recall|handwriting|dictation|listening|speaking|cloze|tone_draw") String cardType,
            @NotBlank @Pattern(regexp = "new|learning|relearning|review") String state,
            double easeFactor,
            @Min(0) int intervalDays,
            @Min(0) int repetitions,
            @Min(0) int lapses,
            @NotBlank @Size(max = 64) String dueAt,
            @Size(max = 64) String lastReviewedAt,
            Boolean suspended,
            @Size(max = 64) String buriedUntil,
            Double fsrsStability,
            Double fsrsDifficulty,
            @Size(max = 400) String minedSentenceZh,
            @Size(max = 500) String minedSentencePinyin,
            @Size(max = 500) String minedSentenceEn,
            @Size(max = 120) String minedAudioKey,
            @Size(max = 120) String minedSourceTitle) {

        /**
         * Backward-compatible constructor omitting optional SRS ergonomics, FSRS state, and mined context fields.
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
        public BackupSrsCard(
                String simplified,
                int hskLevel,
                String cardType,
                String state,
                double easeFactor,
                int intervalDays,
                int repetitions,
                int lapses,
                String dueAt,
                String lastReviewedAt) {
            this(
                    simplified,
                    hskLevel,
                    cardType,
                    state,
                    easeFactor,
                    intervalDays,
                    repetitions,
                    lapses,
                    dueAt,
                    lastReviewedAt,
                    Boolean.FALSE,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null);
        }

        /**
         * Backward-compatible constructor omitting optional mined context fields.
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
         * @param suspended optional suspended flag
         * @param buriedUntil optional UTC date until which card is buried
         * @param fsrsStability optional persisted FSRS stability in days
         * @param fsrsDifficulty optional persisted FSRS difficulty
         */
        public BackupSrsCard(
                String simplified,
                int hskLevel,
                String cardType,
                String state,
                double easeFactor,
                int intervalDays,
                int repetitions,
                int lapses,
                String dueAt,
                String lastReviewedAt,
                Boolean suspended,
                String buriedUntil,
                Double fsrsStability,
                Double fsrsDifficulty) {
            this(
                    simplified,
                    hskLevel,
                    cardType,
                    state,
                    easeFactor,
                    intervalDays,
                    repetitions,
                    lapses,
                    dueAt,
                    lastReviewedAt,
                    suspended,
                    buriedUntil,
                    fsrsStability,
                    fsrsDifficulty,
                    null,
                    null,
                    null,
                    null,
                    null);
        }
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
            @NotBlank @Pattern(regexp = "guided|freehand") String mode,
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
     * Portable per-profile SRS study settings record for JSON progress backups.
     *
     * @param dailyNewLimit daily cap for introducing new cards ({@code 0..200})
     * @param dailyReviewLimit daily cap for due review cards ({@code 1..500})
     * @param preferredScheduler preferred scheduling algorithm ({@code sm2} or {@code fsrs})
     * @param leechThreshold lapse count threshold flagging a card as a leech ({@code 2..30})
     * @param updatedAt optional ISO-8601 UTC last-modified timestamp
     * @param rolloverHour optional local daily rollover hour ({@code 0..6})
     * @param timezoneOffsetMinutes optional client timezone offset in minutes ({@code -720..840})
     * @param defaultFacets optional default facets enrolled for newly added words
     * @param desiredRetention optional FSRS target recall retention probability ({@code 0.70..0.97})
     * @param onboardingCompleted optional onboarding completion flag
     * @param targetHskLevel optional target HSK level ({@code 1..7})
     * @param targetExamDate optional ISO-8601 target exam date ({@code YYYY-MM-DD})
     * @param dailyMinutesGoal optional daily study goal in minutes ({@code 5..120})
     * @param streakFreezesAvailable optional available streak freeze count ({@code 0..2})
     * @param streakFreezesUsed optional list of UTC dates bridged by a streak freeze
     */
    public record BackupUserSettings(
            @Min(0) @Max(200) int dailyNewLimit,
            @Min(1) @Max(500) int dailyReviewLimit,
            @NotBlank @Pattern(regexp = "sm2|fsrs") String preferredScheduler,
            @Min(2) @Max(30) int leechThreshold,
            @Size(max = 64) String updatedAt,
            @Min(0) @Max(6) Integer rolloverHour,
            @Min(-720) @Max(840) Integer timezoneOffsetMinutes,
            @Size(max = 10) List<@NotBlank @Pattern(regexp = "recognition|recall|handwriting|dictation|listening|speaking|cloze|tone_draw") String> defaultFacets,
            @DecimalMin("0.70") @DecimalMax("0.97") Double desiredRetention,
            Boolean onboardingCompleted,
            @Min(1) @Max(7) Integer targetHskLevel,
            @Size(max = 16) String targetExamDate,
            @Min(5) @Max(120) Integer dailyMinutesGoal,
            @Min(0) @Max(2) Integer streakFreezesAvailable,
            @Size(max = 64) List<@Size(max = 16) String> streakFreezesUsed) {

        /**
         * Backward-compatible constructor omitting rollover hour, timezone offset, default facets,
         * desired retention, and Phase 2D preferences.
         *
         * @param dailyNewLimit daily new-card cap
         * @param dailyReviewLimit daily review cap
         * @param preferredScheduler preferred scheduling algorithm
         * @param leechThreshold leech lapse threshold
         * @param updatedAt optional ISO-8601 UTC update timestamp
         */
        public BackupUserSettings(
                int dailyNewLimit,
                int dailyReviewLimit,
                String preferredScheduler,
                int leechThreshold,
                String updatedAt) {
            this(dailyNewLimit, dailyReviewLimit, preferredScheduler, leechThreshold,
                    updatedAt, null, null, null, null, null, null, null, null, null, null);
        }

        /**
         * Backward-compatible constructor omitting default facets, desired retention, and Phase 2D preferences.
         *
         * @param dailyNewLimit daily new-card cap
         * @param dailyReviewLimit daily review cap
         * @param preferredScheduler preferred scheduling algorithm
         * @param leechThreshold leech lapse threshold
         * @param updatedAt optional ISO-8601 UTC update timestamp
         * @param rolloverHour optional local daily rollover hour
         * @param timezoneOffsetMinutes optional client timezone offset in minutes
         */
        public BackupUserSettings(
                int dailyNewLimit,
                int dailyReviewLimit,
                String preferredScheduler,
                int leechThreshold,
                String updatedAt,
                Integer rolloverHour,
                Integer timezoneOffsetMinutes) {
            this(dailyNewLimit, dailyReviewLimit, preferredScheduler, leechThreshold,
                    updatedAt, rolloverHour, timezoneOffsetMinutes, null, null,
                    null, null, null, null, null, null);
        }

        /**
         * Backward-compatible constructor omitting Phase 2D onboarding, goal, and streak-freeze fields.
         *
         * @param dailyNewLimit daily new-card cap
         * @param dailyReviewLimit daily review cap
         * @param preferredScheduler preferred scheduling algorithm
         * @param leechThreshold leech lapse threshold
         * @param updatedAt optional ISO-8601 UTC update timestamp
         * @param rolloverHour optional local daily rollover hour
         * @param timezoneOffsetMinutes optional client timezone offset in minutes
         * @param defaultFacets optional default facets list
         * @param desiredRetention optional FSRS desired retention probability
         */
        public BackupUserSettings(
                int dailyNewLimit,
                int dailyReviewLimit,
                String preferredScheduler,
                int leechThreshold,
                String updatedAt,
                Integer rolloverHour,
                Integer timezoneOffsetMinutes,
                List<String> defaultFacets,
                Double desiredRetention) {
            this(dailyNewLimit, dailyReviewLimit, preferredScheduler, leechThreshold,
                    updatedAt, rolloverHour, timezoneOffsetMinutes, defaultFacets, desiredRetention,
                    null, null, null, null, null, null);
        }
    }

    /**
     * Portable unified SRS word record for JSON progress backups, matched on import by
     * {@code (simplified, hskLevel)}.
     *
     * @param simplified simplified Chinese word
     * @param hskLevel HSK level ({@code 1..9})
     * @param enabledFacets optional list of enabled facet names
     * @param masteryTier unified mastery tier
     * @param markedKnown whether the learner marked this word as already known
     * @param firstSeenAt optional ISO-8601 timestamp when first tracked
     * @param burnedAt optional ISO-8601 timestamp when the word reached {@code burned}
     * @param updatedAt optional ISO-8601 timestamp of last update
     */
    public record BackupSrsWord(
            @NotBlank @Size(max = 32) String simplified,
            @Min(1) @Max(9) int hskLevel,
            @Size(max = 10) List<@NotBlank @Pattern(regexp = "recognition|recall|handwriting|dictation|listening|speaking|cloze|tone_draw") String> enabledFacets,
            @NotBlank @Pattern(regexp = "seen|learning|familiar|mastered|burned") String masteryTier,
            boolean markedKnown,
            @Size(max = 64) String firstSeenAt,
            @Size(max = 64) String burnedAt,
            @Size(max = 64) String updatedAt) {
    }

    /**
     * Portable personal study note record for JSON progress backups, matched on import by
     * {@code (simplified, hskLevel)}.
     *
     * @param simplified simplified Chinese word or character
     * @param hskLevel HSK 3.0 level ({@code 1..9})
     * @param noteText saved personal note text
     * @param updatedAt optional ISO-8601 UTC last-modified timestamp
     */
    public record BackupEntryNote(
            @NotBlank @Size(max = 32) String simplified,
            @Min(1) @Max(9) int hskLevel,
            @NotBlank @Size(max = 2000) String noteText,
            @Size(max = 64) String updatedAt) {
    }

    /**
     * Portable vocabulary entry reference inside a {@link BackupWordList}, matched on import by
     * {@code (simplified, hskLevel)}.
     *
     * @param simplified simplified Chinese word or character
     * @param hskLevel HSK 3.0 level ({@code 1..9})
     * @param addedAt optional ISO-8601 UTC timestamp when the entry was tagged
     */
    public record BackupWordListEntry(
            @NotBlank @Size(max = 32) String simplified,
            @Min(1) @Max(9) int hskLevel,
            @Size(max = 64) String addedAt) {
    }

    /**
     * Portable custom word list record for JSON progress backups, matched on import by list
     * {@code name} within the active profile.
     *
     * @param name list display name
     * @param description optional short list description
     * @param createdAt optional ISO-8601 UTC creation timestamp
     * @param updatedAt optional ISO-8601 UTC last-modified timestamp
     * @param items optional ordered list of tagged vocabulary entries
     */
    public record BackupWordList(
            @NotBlank @Size(max = 60) String name,
            @Size(max = 300) String description,
            @Size(max = 64) String createdAt,
            @Size(max = 64) String updatedAt,
            @Size(max = 20000) List<@Valid BackupWordListEntry> items) {
    }

    /**
     * Portable SRS review log record for JSON progress backups, matched on import by
     * {@code (simplified, hskLevel, cardType, reviewedAt)}.
     *
     * @param simplified simplified Chinese word
     * @param hskLevel HSK level ({@code 1..9})
     * @param cardType SRS card mode
     * @param rating learner rating ({@code 1..4})
     * @param responseTimeMs response latency in milliseconds
     * @param reviewedAt ISO-8601 review timestamp
     */
    public record BackupReviewLog(
            @NotBlank @Size(max = 32) String simplified,
            @Min(1) @Max(9) int hskLevel,
            @NotBlank @Pattern(regexp = "recognition|recall|handwriting|dictation|listening|speaking|cloze|tone_draw") String cardType,
            @Min(1) @Max(4) int rating,
            @Min(0) long responseTimeMs,
            @NotBlank @Size(max = 64) String reviewedAt) {
    }

    /**
     * Portable quiz or mock exam answer record inside a {@link BackupQuizSession}, matched on
     * import by {@code (simplified, hskLevel)}.
     *
     * @param simplified simplified Chinese word
     * @param hskLevel HSK level ({@code 1..9})
     * @param questionType question format identifier
     * @param promptText question prompt text
     * @param expectedAnswer canonical expected answer
     * @param submittedAnswer learner's submitted answer
     * @param correct whether the answer was graded correct
     * @param answeredAt ISO-8601 answer timestamp
     */
    public record BackupQuizAnswer(
            @NotBlank @Size(max = 32) String simplified,
            @Min(1) @Max(9) int hskLevel,
            @NotBlank @Size(max = 40) String questionType,
            @NotBlank @Size(max = 300) String promptText,
            @NotNull @Size(max = 300) String expectedAnswer,
            @NotNull @Size(max = 300) String submittedAnswer,
            boolean correct,
            @NotBlank @Size(max = 64) String answeredAt) {
    }

    /**
     * Portable quiz or timed mock HSK exam session record for JSON progress backups, deduplicated
     * on import by {@code (quizMode, startedAt)}.
     *
     * @param hskLevelFilter HSK level filter ({@code 0} for mixed/all levels)
     * @param quizMode quiz or mock exam mode string
     * @param totalQuestions total question count
     * @param correctCount number of correct answers
     * @param startedAt ISO-8601 start timestamp
     * @param completedAt optional ISO-8601 completion timestamp
     * @param lessonSlug optional owning lesson slug for checkpoint quizzes
     * @param timeLimitSeconds optional mock exam time limit in seconds
     * @param elapsedSeconds optional mock exam elapsed duration in seconds
     * @param sectionScoresJson optional serialized mock exam section score breakdown
     * @param answers optional list of graded answers for this session
     */
    public record BackupQuizSession(
            @Min(0) @Max(9) int hskLevelFilter,
            @NotBlank @Size(max = 64) String quizMode,
            @Min(0) int totalQuestions,
            @Min(0) int correctCount,
            @NotBlank @Size(max = 64) String startedAt,
            @Size(max = 64) String completedAt,
            @Size(max = 80) String lessonSlug,
            Integer timeLimitSeconds,
            Integer elapsedSeconds,
            @Size(max = 16000) String sectionScoresJson,
            @Size(max = 100) List<@Valid BackupQuizAnswer> answers) {
    }

    /**
     * Complete portable JSON backup of learner progress across SRS, handwriting, lessons, speaking,
     * native speaker tone calibration references, study settings, notes, custom word lists, review
     * logs, and quiz/mock-exam sessions.
     *
     * @param schemaVersion backup format version ({@code 1})
     * @param exportedAt ISO-8601 export timestamp
     * @param srsCards saved SRS card schedules
     * @param handwritingAttempts saved handwriting attempts
     * @param lessonProgress optional saved lesson progress records (nullable for v1 compatibility)
     * @param speechAttempts optional saved speech evaluation attempts (nullable for v1 compatibility)
     * @param toneReferences optional saved native speaker tone references (nullable for v1 compatibility)
     * @param userSettings optional saved SRS preferences (nullable for v1 compatibility)
     * @param entryNotes optional saved personal study notes (nullable for v1 compatibility)
     * @param wordLists optional saved custom word lists and tagged items (nullable for v1 compatibility)
     * @param reviewLogs optional saved SRS review log entries (nullable for v1 compatibility)
     * @param quizSessions optional saved quiz and mock exam sessions (nullable for v1 compatibility)
     * @param srsWords optional saved unified word mastery records (nullable for v1 compatibility)
     */
    public record ProgressBackupPayload(
            @Min(1) @Max(10) int schemaVersion,
            @NotBlank @Size(max = 64) String exportedAt,
            @NotNull @Size(max = 100000) List<@Valid BackupSrsCard> srsCards,
            @NotNull @Size(max = 50000) List<@Valid BackupHandwritingAttempt> handwritingAttempts,
            @Size(max = 2000) List<@Valid BackupLessonProgress> lessonProgress,
            @Size(max = 50000) List<@Valid BackupSpeechAttempt> speechAttempts,
            @Size(max = 500) List<@Valid BackupToneReference> toneReferences,
            @Valid BackupUserSettings userSettings,
            @Size(max = 20000) List<@Valid BackupEntryNote> entryNotes,
            @Size(max = 500) List<@Valid BackupWordList> wordLists,
            @Size(max = 200000) List<@Valid BackupReviewLog> reviewLogs,
            @Size(max = 10000) List<@Valid BackupQuizSession> quizSessions,
            @Size(max = 50000) List<@Valid BackupSrsWord> srsWords) {

        /**
         * Backward-compatible constructor omitting optional {@code srsWords}.
         *
         * @param schemaVersion backup format version ({@code 1})
         * @param exportedAt ISO-8601 export timestamp
         * @param srsCards saved SRS card schedules
         * @param handwritingAttempts saved handwriting attempts
         * @param lessonProgress optional saved lesson progress records
         * @param speechAttempts optional saved speech evaluation attempts
         * @param toneReferences optional saved native speaker tone references
         * @param userSettings optional saved SRS preferences
         * @param entryNotes optional saved personal study notes
         * @param wordLists optional saved custom word lists and tagged items
         * @param reviewLogs optional saved SRS review log entries
         * @param quizSessions optional saved quiz and mock exam sessions
         */
        public ProgressBackupPayload(
                int schemaVersion,
                String exportedAt,
                List<BackupSrsCard> srsCards,
                List<BackupHandwritingAttempt> handwritingAttempts,
                List<BackupLessonProgress> lessonProgress,
                List<BackupSpeechAttempt> speechAttempts,
                List<BackupToneReference> toneReferences,
                BackupUserSettings userSettings,
                List<BackupEntryNote> entryNotes,
                List<BackupWordList> wordLists,
                List<BackupReviewLog> reviewLogs,
                List<BackupQuizSession> quizSessions) {
            this(
                    schemaVersion,
                    exportedAt,
                    srsCards,
                    handwritingAttempts,
                    lessonProgress,
                    speechAttempts,
                    toneReferences,
                    userSettings,
                    entryNotes,
                    wordLists,
                    reviewLogs,
                    quizSessions,
                    null);
        }

        /**
         * Backward-compatible constructor omitting optional review logs, quiz sessions, and unified words.
         *
         * @param schemaVersion backup format version ({@code 1})
         * @param exportedAt ISO-8601 export timestamp
         * @param srsCards saved SRS card schedules
         * @param handwritingAttempts saved handwriting attempts
         * @param lessonProgress optional saved lesson progress records
         * @param speechAttempts optional saved speech evaluation attempts
         * @param toneReferences optional saved native speaker tone references
         * @param userSettings optional saved SRS preferences
         * @param entryNotes optional saved personal study notes
         * @param wordLists optional saved custom word lists and tagged items
         */
        public ProgressBackupPayload(
                int schemaVersion,
                String exportedAt,
                List<BackupSrsCard> srsCards,
                List<BackupHandwritingAttempt> handwritingAttempts,
                List<BackupLessonProgress> lessonProgress,
                List<BackupSpeechAttempt> speechAttempts,
                List<BackupToneReference> toneReferences,
                BackupUserSettings userSettings,
                List<BackupEntryNote> entryNotes,
                List<BackupWordList> wordLists) {
            this(
                    schemaVersion,
                    exportedAt,
                    srsCards,
                    handwritingAttempts,
                    lessonProgress,
                    speechAttempts,
                    toneReferences,
                    userSettings,
                    entryNotes,
                    wordLists,
                    null,
                    null,
                    null);
        }

        /**
         * Backward-compatible constructor omitting optional user settings, study notes, word lists,
         * review logs, quiz sessions, and unified words.
         *
         * @param schemaVersion backup format version ({@code 1})
         * @param exportedAt ISO-8601 export timestamp
         * @param srsCards saved SRS card schedules
         * @param handwritingAttempts saved handwriting attempts
         * @param lessonProgress optional saved lesson progress records
         * @param speechAttempts optional saved speech evaluation attempts
         * @param toneReferences optional saved native speaker tone references
         */
        public ProgressBackupPayload(
                int schemaVersion,
                String exportedAt,
                List<BackupSrsCard> srsCards,
                List<BackupHandwritingAttempt> handwritingAttempts,
                List<BackupLessonProgress> lessonProgress,
                List<BackupSpeechAttempt> speechAttempts,
                List<BackupToneReference> toneReferences) {
            this(
                    schemaVersion,
                    exportedAt,
                    srsCards,
                    handwritingAttempts,
                    lessonProgress,
                    speechAttempts,
                    toneReferences,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null);
        }
    }

    /**
     * Result returned after importing a progress backup.
     *
     * @param importedCards number of SRS cards restored
     * @param importedHandwritingAttempts number of handwriting attempts restored
     * @param importedLessons number of lesson progress records restored
     * @param importedSpeechAttempts number of speech evaluation attempts restored
     * @param importedToneReferences number of native speaker tone references restored
     * @param importedNotes number of personal study notes restored
     * @param importedWordLists number of custom word lists restored
     * @param restoredSettings {@code true} if user SRS settings were restored from the backup
     * @param importedReviewLogs number of SRS review log entries restored
     * @param importedQuizSessions number of quiz and mock exam sessions restored
     * @param importedSrsWords number of unified word mastery records restored
     */
    public record ProgressImportResult(
            int importedCards,
            int importedHandwritingAttempts,
            int importedLessons,
            int importedSpeechAttempts,
            int importedToneReferences,
            int importedNotes,
            int importedWordLists,
            boolean restoredSettings,
            int importedReviewLogs,
            int importedQuizSessions,
            int importedSrsWords) {

        /**
         * Backward-compatible constructor omitting {@code importedSrsWords}.
         *
         * @param importedCards number of SRS cards restored
         * @param importedHandwritingAttempts number of handwriting attempts restored
         * @param importedLessons number of lesson progress records restored
         * @param importedSpeechAttempts number of speech evaluation attempts restored
         * @param importedToneReferences number of native speaker tone references restored
         * @param importedNotes number of personal study notes restored
         * @param importedWordLists number of custom word lists restored
         * @param restoredSettings {@code true} if user SRS settings were restored from the backup
         * @param importedReviewLogs number of SRS review log entries restored
         * @param importedQuizSessions number of quiz and mock exam sessions restored
         */
        public ProgressImportResult(
                int importedCards,
                int importedHandwritingAttempts,
                int importedLessons,
                int importedSpeechAttempts,
                int importedToneReferences,
                int importedNotes,
                int importedWordLists,
                boolean restoredSettings,
                int importedReviewLogs,
                int importedQuizSessions) {
            this(
                    importedCards,
                    importedHandwritingAttempts,
                    importedLessons,
                    importedSpeechAttempts,
                    importedToneReferences,
                    importedNotes,
                    importedWordLists,
                    restoredSettings,
                    importedReviewLogs,
                    importedQuizSessions,
                    0);
        }

        /**
         * Backward-compatible constructor omitting review log, quiz session, and unified word counters.
         *
         * @param importedCards number of SRS cards restored
         * @param importedHandwritingAttempts number of handwriting attempts restored
         * @param importedLessons number of lesson progress records restored
         * @param importedSpeechAttempts number of speech evaluation attempts restored
         * @param importedToneReferences number of native speaker tone references restored
         * @param importedNotes number of personal study notes restored
         * @param importedWordLists number of custom word lists restored
         * @param restoredSettings {@code true} if user SRS settings were restored from the backup
         */
        public ProgressImportResult(
                int importedCards,
                int importedHandwritingAttempts,
                int importedLessons,
                int importedSpeechAttempts,
                int importedToneReferences,
                int importedNotes,
                int importedWordLists,
                boolean restoredSettings) {
            this(
                    importedCards,
                    importedHandwritingAttempts,
                    importedLessons,
                    importedSpeechAttempts,
                    importedToneReferences,
                    importedNotes,
                    importedWordLists,
                    restoredSettings,
                    0,
                    0,
                    0);
        }

        /**
         * Backward-compatible constructor omitting study note, word list, settings, review log,
         * quiz session, and unified word restoration counters.
         *
         * @param importedCards number of SRS cards restored
         * @param importedHandwritingAttempts number of handwriting attempts restored
         * @param importedLessons number of lesson progress records restored
         * @param importedSpeechAttempts number of speech evaluation attempts restored
         * @param importedToneReferences number of native speaker tone references restored
         */
        public ProgressImportResult(
                int importedCards,
                int importedHandwritingAttempts,
                int importedLessons,
                int importedSpeechAttempts,
                int importedToneReferences) {
            this(
                    importedCards,
                    importedHandwritingAttempts,
                    importedLessons,
                    importedSpeechAttempts,
                    importedToneReferences,
                    0,
                    0,
                    false,
                    0,
                    0,
                    0);
        }
    }
}
