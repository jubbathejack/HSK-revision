package com.hsk.app.progress;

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
import com.hsk.app.progress.ProgressModels.BackupWordList;
import com.hsk.app.progress.ProgressModels.BackupWordListEntry;
import com.hsk.app.progress.ProgressModels.DailyPlanResponse;
import com.hsk.app.progress.ProgressModels.DailyPlanStepDto;
import com.hsk.app.progress.ProgressModels.LearnerPreferencesDto;
import com.hsk.app.progress.ProgressModels.LessonLevelProgressDto;
import com.hsk.app.progress.ProgressModels.ProgressBackupPayload;
import com.hsk.app.progress.ProgressModels.ProgressImportResult;
import com.hsk.app.progress.ProgressModels.ProgressSummaryResponse;
import com.hsk.app.progress.ProgressModels.UpdateLearnerPreferencesRequest;
import com.hsk.app.progress.ProgressModels.WeakItemDto;
import com.hsk.app.progress.ProgressRepository.HandwritingStats;
import com.hsk.app.progress.ProgressRepository.QuizStats;
import com.hsk.app.progress.ProgressRepository.RecommendedLessonSnapshot;
import com.hsk.app.progress.ProgressRepository.SpeechStats;
import com.hsk.app.progress.ProgressRepository.StreakStatus;
import com.hsk.app.speech.ToneReferenceService;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Service building learner progress analytics and handling JSON progress export/import.
 */
@Service
public class ProgressService {

    /**
     * Formatter accepting SQLite {@code datetime('now')} UTC timestamp strings on backup import.
     */
    private static final DateTimeFormatter SQLITE_UTC_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    /**
     * Repository backing progress queries and backup persistence.
     */
    private final ProgressRepository repository;

    /**
     * Service managing native tone reference caching.
     */
    private final ToneReferenceService toneReferenceService;

    /**
     * Constructs the progress service.
     *
     * @param repository progress repository
     * @param toneReferenceService tone reference service
     */
    public ProgressService(ProgressRepository repository, ToneReferenceService toneReferenceService) {
        this.repository = repository;
        this.toneReferenceService = toneReferenceService;
    }

    /**
     * Aggregates level mastery, review streaks, retention, handwriting accuracy, quiz stats,
     * and weak items across HSK 1–9.
     *
     * @return complete progress summary response
     */
    public ProgressSummaryResponse getSummary() {
        Instant now = Instant.now();
        String todayUtc = LocalDate.now(ZoneOffset.UTC).toString();
        HandwritingStats hwStats = repository.loadHandwritingStats();
        QuizStats quizStats = repository.loadQuizStats();
        SpeechStats speechStats = repository.loadSpeechStats();
        List<LessonLevelProgressDto> lessonLevels = repository.loadLessonProgressByLevel();
        long totalLessons = 0L;
        long completedLessons = 0L;
        long inProgressLessons = 0L;
        for (LessonLevelProgressDto lvl : lessonLevels) {
            totalLessons += lvl.totalLessons();
            completedLessons += lvl.completedLessons();
            inProgressLessons += lvl.inProgressLessons();
        }

        return new ProgressSummaryResponse(
                repository.loadLevelMastery(),
                repository.countReviewsToday(todayUtc),
                repository.countTotalReviews(),
                repository.computeRetentionRate(),
                repository.computeCurrentStreakDays(),
                repository.countDueNow(now),
                hwStats.attempts(),
                hwStats.passRate(),
                hwStats.orderRate(),
                hwStats.charsCount(),
                quizStats.completed(),
                quizStats.avgScore(),
                repository.findWeakItems(12),
                totalLessons,
                completedLessons,
                inProgressLessons,
                lessonLevels,
                speechStats.attempts(),
                speechStats.passRate(),
                speechStats.avgOverallScore(),
                speechStats.avgToneScore());
    }

    /**
     * Returns onboarding completion, target HSK goal, optional exam date, and streak-freeze status
     * for the active learner profile.
     *
     * @return learner preferences DTO
     */
    public LearnerPreferencesDto getLearnerPreferences() {
        return repository.loadLearnerPreferences();
    }

    /**
     * Updates onboarding completion, target HSK level, optional exam date, and daily minutes goal
     * for the active learner profile.
     *
     * @param request validated update payload
     * @return updated learner preferences DTO
     */
    @Transactional
    public LearnerPreferencesDto updateLearnerPreferences(UpdateLearnerPreferencesRequest request) {
        return repository.upsertLearnerPreferences(request);
    }

    /**
     * Computes a dynamic, profile-scoped "Today's Study Plan" guiding the learner through SRS
     * review, their next curriculum lesson, a targeted weak-item or plateau drill, and strict
     * stroke-order handwriting practice.
     *
     * @return daily study plan payload for the active profile
     */
    public DailyPlanResponse getDailyPlan() {
        Instant now = Instant.now();
        LocalDate today = LocalDate.ofInstant(now, ZoneOffset.UTC);
        String todayUtc = today.toString();

        StreakStatus streakStatus = repository.computeStreakStatus();
        int streakDays = streakStatus.streakDays();
        LearnerPreferencesDto prefs = repository.loadLearnerPreferences();
        long reviewsToday = repository.countReviewsToday(todayUtc);
        int dailyReviewLimit = repository.loadDailyReviewLimit();
        long dueNowCount = repository.countDueNow(now);
        List<WeakItemDto> weakItems = repository.findWeakItems(5);
        Optional<RecommendedLessonSnapshot> nextLesson = repository.findNextRecommendedLesson();
        boolean lessonActivityToday = repository.hasLessonActivityToday(todayUtc);
        long quizzesToday = repository.countCompletedQuizzesToday(todayUtc);
        long hwToday = repository.countHandwritingAttemptsToday(todayUtc);

        int recommendedLevel = nextLesson
                .map(rec -> "in_progress".equals(rec.status()) ? rec.hskLevel() : prefs.targetHskLevel())
                .orElse(prefs.targetHskLevel());

        boolean srsCompleted = (reviewsToday >= dailyReviewLimit) || (dueNowCount == 0 && reviewsToday > 0);
        String srsSubtitle;
        if (srsCompleted) {
            srsSubtitle = reviewsToday + " reviewed today · queue clear";
        } else if (dueNowCount > 0) {
            srsSubtitle = dueNowCount + " card(s) due now · daily goal up to " + dailyReviewLimit;
        } else {
            srsSubtitle = "Start a fresh spaced-repetition review session";
        }
        int srsMinutes = srsCompleted
                ? 0
                : (dueNowCount == 0 ? 5 : Math.clamp((int) Math.ceil(dueNowCount / 4.0), 3, 20));
        DailyPlanStepDto srsStep = new DailyPlanStepDto(
                "srs_review",
                "Review Due Flashcards",
                srsSubtitle,
                dueNowCount > 0 ? "Review Cards" : "Open Flashcards",
                "flashcards",
                "open_flashcards",
                recommendedLevel,
                null,
                null,
                false,
                srsCompleted,
                srsMinutes,
                reviewsToday + "/" + dailyReviewLimit + " today");

        DailyPlanStepDto lessonStep;
        if (nextLesson.isPresent()) {
            RecommendedLessonSnapshot rec = nextLesson.get();
            boolean resuming = "in_progress".equals(rec.status());
            String levelLabel = rec.hskLevel() == 7 ? "7–9" : String.valueOf(rec.hskLevel());
            int stepDisplay = Math.min(5, rec.currentStep() + 1);
            String lessonSubtitle = "HSK " + levelLabel + " · Unit " + rec.lessonNumber() + ": " + rec.title()
                    + (resuming ? " (Step " + stepDisplay + "/5)" : "");
            lessonStep = new DailyPlanStepDto(
                    "next_lesson",
                    resuming ? "Continue Guided Lesson" : "Start Next Lesson",
                    lessonSubtitle,
                    resuming ? "Continue Lesson" : "Start Lesson",
                    "lessons",
                    "open_lesson",
                    rec.hskLevel(),
                    rec.lessonId(),
                    null,
                    false,
                    lessonActivityToday,
                    lessonActivityToday ? 0 : rec.estimatedMinutes(),
                    lessonActivityToday ? "Studied today" : (resuming ? "Step " + stepDisplay + "/5" : "New unit"));
        } else {
            lessonStep = new DailyPlanStepDto(
                    "next_lesson",
                    "Curriculum Complete",
                    "All 386 HSK 1–9 lessons completed!",
                    "Browse Lessons",
                    "lessons",
                    "open_lessons",
                    0,
                    null,
                    null,
                    false,
                    true,
                    0,
                    "386/386");
        }

        boolean drillCompleted = quizzesToday > 0;
        String drillTitle;
        String drillSubtitle;
        String drillActionLabel;
        String drillMode;
        boolean drillFocusWeak;
        int drillLevel;
        if (!weakItems.isEmpty()) {
            drillTitle = "Drill Weak Vocabulary";
            drillSubtitle = weakItems.size() + "+ item(s) with recent lapses or misses";
            drillActionLabel = "Drill Weak Items";
            drillMode = "mixed";
            drillFocusWeak = true;
            drillLevel = 0;
        } else if ((today.getDayOfYear() % 2 == 0) || recommendedLevel <= 2) {
            drillTitle = "Measure-Word Collocation Drill (量词)";
            drillSubtitle = "Match HSK nouns with their natural classifiers";
            drillActionLabel = "Start 量词 Drill";
            drillMode = "measure_word";
            drillFocusWeak = false;
            drillLevel = recommendedLevel;
        } else {
            drillTitle = "Polyphone Reading Drill (多音字)";
            drillSubtitle = "Disambiguate multi-reading characters in compound words";
            drillActionLabel = "Start 多音字 Drill";
            drillMode = "polyphone";
            drillFocusWeak = false;
            drillLevel = recommendedLevel;
        }
        DailyPlanStepDto drillStep = new DailyPlanStepDto(
                "plateau_drill",
                drillTitle,
                drillSubtitle,
                drillActionLabel,
                "practice",
                "start_quiz",
                drillLevel,
                null,
                drillMode,
                drillFocusWeak,
                drillCompleted,
                drillCompleted ? 0 : 5,
                drillCompleted ? quizzesToday + " quiz done" : "0/1 today");

        boolean hwCompleted = hwToday >= 3;
        DailyPlanStepDto hwStep = new DailyPlanStepDto(
                "handwriting_practice",
                "Strict Stroke-Order Writing",
                "Write 3 characters with guided or freehand stroke validation",
                "Practice Writing",
                "handwriting",
                "open_handwriting",
                recommendedLevel,
                null,
                null,
                false,
                hwCompleted,
                hwCompleted ? 0 : 5,
                Math.min(hwToday, 3) + "/3 chars");

        List<DailyPlanStepDto> steps = List.of(srsStep, lessonStep, drillStep, hwStep);
        int completedSteps = 0;
        int minutesRemaining = 0;
        for (DailyPlanStepDto step : steps) {
            if (step.completed()) {
                completedSteps++;
            } else {
                minutesRemaining += step.estimatedMinutes();
            }
        }

        return new DailyPlanResponse(
                todayUtc,
                streakDays,
                reviewsToday,
                dailyReviewLimit,
                dueNowCount,
                completedSteps,
                steps.size(),
                minutesRemaining,
                recommendedLevel,
                steps,
                prefs.targetHskLevel(),
                prefs.targetExamDate(),
                prefs.dailyMinutesGoal(),
                prefs.onboardingCompleted(),
                streakStatus.freezesAvailable(),
                streakStatus.protectedByFreeze());
    }

    /**
     * Exports all learner SRS card schedules, unified word mastery records, handwriting history,
     * lesson progress, speech attempts, native speaker tone reference contours, SRS study settings,
     * personal study notes, custom word lists, review logs, and quiz/mock-exam sessions as a
     * portable JSON backup.
     *
     * @return backup payload
     */
    public ProgressBackupPayload exportBackup() {
        return new ProgressBackupPayload(
                1,
                Instant.now().toString(),
                repository.exportSrsCards(),
                repository.exportHandwritingAttempts(),
                repository.exportLessonProgress(),
                repository.exportSpeechAttempts(),
                repository.exportToneReferences(),
                repository.exportUserSettings(),
                repository.exportEntryNotes(),
                repository.exportWordLists(),
                repository.exportReviewLogs(),
                repository.exportQuizSessions(),
                repository.exportSrsWords());
    }

    /**
     * Restores SRS card schedules, unified word mastery records, handwriting attempts, lesson
     * progress, speech attempts, native tone references, user settings, personal study notes,
     * custom word lists, review logs, and quiz/mock-exam sessions from a validated JSON backup payload.
     *
     * @param payload validated backup payload
     * @return counts of restored records across all backup sections
     */
    @Transactional
    public ProgressImportResult importBackup(ProgressBackupPayload payload) {
        validateBackupPayload(payload);

        int restoredSrsWords = 0;
        if (payload.srsWords() != null) {
            for (BackupSrsWord word : payload.srsWords()) {
                restoredSrsWords += repository.upsertBackupSrsWord(word);
            }
        }
        int restoredCards = 0;
        for (BackupSrsCard card : payload.srsCards()) {
            restoredCards += repository.upsertBackupSrsCard(card);
        }
        if (restoredCards > 0 || restoredSrsWords > 0) {
            repository.syncBackupSrsWordsAndLinks(Instant.now());
        }
        int restoredAttempts = 0;
        for (BackupHandwritingAttempt attempt : payload.handwritingAttempts()) {
            restoredAttempts += repository.insertBackupHandwritingAttempt(attempt);
        }
        int restoredLessons = 0;
        if (payload.lessonProgress() != null) {
            for (BackupLessonProgress lesson : payload.lessonProgress()) {
                restoredLessons += repository.upsertBackupLessonProgress(lesson);
            }
        }
        int restoredSpeech = 0;
        if (payload.speechAttempts() != null) {
            for (BackupSpeechAttempt speechAttempt : payload.speechAttempts()) {
                restoredSpeech += repository.insertBackupSpeechAttempt(speechAttempt);
            }
        }
        int restoredToneRefs = 0;
        if (payload.toneReferences() != null) {
            for (BackupToneReference toneRef : payload.toneReferences()) {
                restoredToneRefs += repository.insertBackupToneReference(toneRef);
            }
        }
        if (restoredToneRefs > 0) {
            toneReferenceService.invalidateCache();
        }
        boolean restoredSettings = false;
        if (payload.userSettings() != null) {
            restoredSettings = repository.upsertBackupUserSettings(payload.userSettings()) > 0;
        }
        int restoredNotes = 0;
        if (payload.entryNotes() != null) {
            for (BackupEntryNote note : payload.entryNotes()) {
                restoredNotes += repository.upsertBackupEntryNote(note);
            }
        }
        int restoredWordLists = 0;
        if (payload.wordLists() != null) {
            for (BackupWordList wordList : payload.wordLists()) {
                restoredWordLists += repository.upsertBackupWordList(wordList);
            }
        }
        int restoredReviewLogs = 0;
        if (payload.reviewLogs() != null) {
            for (BackupReviewLog reviewLog : payload.reviewLogs()) {
                restoredReviewLogs += repository.insertBackupReviewLog(reviewLog);
            }
        }
        int restoredQuizSessions = 0;
        if (payload.quizSessions() != null) {
            for (BackupQuizSession quizSession : payload.quizSessions()) {
                restoredQuizSessions += repository.insertBackupQuizSession(quizSession);
            }
        }
        return new ProgressImportResult(
                restoredCards,
                restoredAttempts,
                restoredLessons,
                restoredSpeech,
                restoredToneRefs,
                restoredNotes,
                restoredWordLists,
                restoredSettings,
                restoredReviewLogs,
                restoredQuizSessions,
                restoredSrsWords);
    }

    /**
     * Validates all timestamps, dates, and floating-point fields inside a backup payload before
     * any rows are written to SQLite.
     *
     * @param payload backup payload to verify
     * @throws InvalidBackupException if any timestamp, date, or float is malformed or non-finite
     */
    private void validateBackupPayload(ProgressBackupPayload payload) {
        requireValidTimestamp(payload.exportedAt(), "exportedAt");
        for (BackupSrsCard card : payload.srsCards()) {
            requireFinite(card.easeFactor(), "srsCards.easeFactor");
            requireValidTimestamp(card.dueAt(), "srsCards.dueAt");
            requireOptionalTimestamp(card.lastReviewedAt(), "srsCards.lastReviewedAt");
            requireOptionalLocalDate(card.buriedUntil(), "srsCards.buriedUntil");
            if (card.fsrsStability() != null) {
                requireFinite(card.fsrsStability(), "srsCards.fsrsStability");
            }
            if (card.fsrsDifficulty() != null) {
                requireFinite(card.fsrsDifficulty(), "srsCards.fsrsDifficulty");
            }
        }
        if (payload.srsWords() != null) {
            for (BackupSrsWord word : payload.srsWords()) {
                requireOptionalTimestamp(word.firstSeenAt(), "srsWords.firstSeenAt");
                requireOptionalTimestamp(word.burnedAt(), "srsWords.burnedAt");
                requireOptionalTimestamp(word.updatedAt(), "srsWords.updatedAt");
            }
        }
        for (BackupHandwritingAttempt attempt : payload.handwritingAttempts()) {
            requireFinite(attempt.score(), "handwritingAttempts.score");
            requireValidTimestamp(attempt.attemptedAt(), "handwritingAttempts.attemptedAt");
        }
        if (payload.lessonProgress() != null) {
            for (BackupLessonProgress lesson : payload.lessonProgress()) {
                requireFinite(lesson.bestQuizScore(), "lessonProgress.bestQuizScore");
                requireOptionalTimestamp(lesson.startedAt(), "lessonProgress.startedAt");
                requireOptionalTimestamp(lesson.completedAt(), "lessonProgress.completedAt");
                requireValidTimestamp(lesson.updatedAt(), "lessonProgress.updatedAt");
            }
        }
        if (payload.speechAttempts() != null) {
            for (BackupSpeechAttempt attempt : payload.speechAttempts()) {
                requireFinite(attempt.overallScore(), "speechAttempts.overallScore");
                requireFinite(attempt.segmentalScore(), "speechAttempts.segmentalScore");
                requireFinite(attempt.toneScore(), "speechAttempts.toneScore");
                requireValidTimestamp(attempt.attemptedAt(), "speechAttempts.attemptedAt");
            }
        }
        if (payload.toneReferences() != null) {
            for (BackupToneReference ref : payload.toneReferences()) {
                requireFinite(ref.durationSeconds(), "toneReferences.durationSeconds");
                requireFinite(ref.utteranceSpanSemitones(), "toneReferences.utteranceSpanSemitones");
                requireFinite(ref.baselineToneScore(), "toneReferences.baselineToneScore");
                requireValidTimestamp(ref.createdAt(), "toneReferences.createdAt");
                for (BackupToneReferenceSyllable syl : ref.syllables()) {
                    requireFinite(syl.startMean(), "toneReferences.syllables.startMean");
                    requireFinite(syl.endMean(), "toneReferences.syllables.endMean");
                    requireFinite(syl.meanChao(), "toneReferences.syllables.meanChao");
                    requireFinite(syl.minChao(), "toneReferences.syllables.minChao");
                    requireFinite(syl.maxChao(), "toneReferences.syllables.maxChao");
                    requireFinite(syl.slope(), "toneReferences.syllables.slope");
                    requireFinite(syl.dip(), "toneReferences.syllables.dip");
                    requireFinite(syl.minPosFraction(), "toneReferences.syllables.minPosFraction");
                    requireFinite(syl.baselineToneScore(), "toneReferences.syllables.baselineToneScore");
                }
            }
        }
        if (payload.userSettings() != null) {
            requireOptionalTimestamp(payload.userSettings().updatedAt(), "userSettings.updatedAt");
            if (payload.userSettings().desiredRetention() != null) {
                requireFinite(payload.userSettings().desiredRetention(), "userSettings.desiredRetention");
            }
        }
        if (payload.entryNotes() != null) {
            for (BackupEntryNote note : payload.entryNotes()) {
                requireOptionalTimestamp(note.updatedAt(), "entryNotes.updatedAt");
            }
        }
        if (payload.wordLists() != null) {
            for (BackupWordList wordList : payload.wordLists()) {
                requireOptionalTimestamp(wordList.createdAt(), "wordLists.createdAt");
                requireOptionalTimestamp(wordList.updatedAt(), "wordLists.updatedAt");
                if (wordList.items() != null) {
                    for (BackupWordListEntry item : wordList.items()) {
                        requireOptionalTimestamp(item.addedAt(), "wordLists.items.addedAt");
                    }
                }
            }
        }
        if (payload.reviewLogs() != null) {
            for (BackupReviewLog log : payload.reviewLogs()) {
                requireValidTimestamp(log.reviewedAt(), "reviewLogs.reviewedAt");
            }
        }
        if (payload.quizSessions() != null) {
            for (BackupQuizSession session : payload.quizSessions()) {
                requireValidTimestamp(session.startedAt(), "quizSessions.startedAt");
                requireOptionalTimestamp(session.completedAt(), "quizSessions.completedAt");
                if (session.answers() != null) {
                    for (BackupQuizAnswer answer : session.answers()) {
                        requireValidTimestamp(answer.answeredAt(), "quizSessions.answers.answeredAt");
                    }
                }
            }
        }
    }

    /**
     * Ensures a required timestamp string parses as ISO-8601 UTC or SQLite UTC datetime format.
     *
     * @param raw raw timestamp string
     * @param field field path used in error reporting
     */
    private void requireValidTimestamp(String raw, String field) {
        if (raw == null || raw.isBlank()) {
            throw new InvalidBackupException("Backup field '" + field + "' must be a valid ISO-8601 timestamp.");
        }
        String trimmed = raw.trim();
        try {
            Instant.parse(trimmed);
            return;
        } catch (DateTimeParseException ignored) {
            // Fall through to SQLite datetime('now') format check.
        }
        try {
            LocalDateTime.parse(trimmed, SQLITE_UTC_FORMATTER).toInstant(ZoneOffset.UTC);
        } catch (DateTimeParseException ex) {
            throw new InvalidBackupException(
                    "Backup field '" + field + "' has invalid timestamp: " + trimmed);
        }
    }

    /**
     * Validates an optional timestamp string when non-null and non-blank.
     *
     * @param raw optional timestamp string
     * @param field field path used in error reporting
     */
    private void requireOptionalTimestamp(String raw, String field) {
        if (raw != null && !raw.isBlank()) {
            requireValidTimestamp(raw, field);
        }
    }

    /**
     * Validates an optional {@code YYYY-MM-DD} calendar date string when non-null and non-blank.
     *
     * @param raw optional date string
     * @param field field path used in error reporting
     */
    private void requireOptionalLocalDate(String raw, String field) {
        if (raw == null || raw.isBlank()) {
            return;
        }
        try {
            LocalDate.parse(raw.trim());
        } catch (DateTimeParseException ex) {
            throw new InvalidBackupException(
                    "Backup field '" + field + "' must be a valid YYYY-MM-DD date: " + raw.trim());
        }
    }

    /**
     * Ensures a floating-point value is neither {@code NaN} nor infinite.
     *
     * @param value numeric value
     * @param field field path used in error reporting
     */
    private void requireFinite(double value, String field) {
        if (!Double.isFinite(value)) {
            throw new InvalidBackupException("Backup field '" + field + "' must be a finite number.");
        }
    }

    /**
     * Exception raised when an imported progress backup contains invalid timestamps, dates, or
     * non-finite numeric values.
     */
    public static class InvalidBackupException extends RuntimeException {

        /**
         * Constructs the exception with a clear validation message.
         *
         * @param message human-readable validation error message
         */
        public InvalidBackupException(String message) {
            super(message);
        }
    }
}
