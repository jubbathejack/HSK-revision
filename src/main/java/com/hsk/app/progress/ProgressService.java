package com.hsk.app.progress;

import com.hsk.app.progress.ProgressModels.BackupEntryNote;
import com.hsk.app.progress.ProgressModels.BackupHandwritingAttempt;
import com.hsk.app.progress.ProgressModels.BackupLessonProgress;
import com.hsk.app.progress.ProgressModels.BackupSpeechAttempt;
import com.hsk.app.progress.ProgressModels.BackupSrsCard;
import com.hsk.app.progress.ProgressModels.BackupToneReference;
import com.hsk.app.progress.ProgressModels.BackupWordList;
import com.hsk.app.progress.ProgressModels.LessonLevelProgressDto;
import com.hsk.app.progress.ProgressModels.ProgressBackupPayload;
import com.hsk.app.progress.ProgressModels.ProgressImportResult;
import com.hsk.app.progress.ProgressModels.ProgressSummaryResponse;
import com.hsk.app.progress.ProgressRepository.HandwritingStats;
import com.hsk.app.progress.ProgressRepository.QuizStats;
import com.hsk.app.progress.ProgressRepository.SpeechStats;
import com.hsk.app.speech.ToneReferenceService;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Service building learner progress analytics and handling JSON progress export/import.
 */
@Service
public class ProgressService {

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
     * Exports all learner SRS card schedules, handwriting history, lesson progress, speech attempts,
     * native speaker tone reference contours, SRS study settings, personal study notes, and custom
     * word lists as a portable JSON backup.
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
                repository.exportWordLists());
    }

    /**
     * Restores SRS card schedules, handwriting attempts, lesson progress, speech attempts, native
     * tone references, user settings, personal study notes, and custom word lists from a validated
     * JSON backup payload.
     *
     * @param payload validated backup payload
     * @return counts of restored records across all backup sections
     */
    @Transactional
    public ProgressImportResult importBackup(ProgressBackupPayload payload) {
        int restoredCards = 0;
        for (BackupSrsCard card : payload.srsCards()) {
            restoredCards += repository.upsertBackupSrsCard(card);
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
        return new ProgressImportResult(
                restoredCards,
                restoredAttempts,
                restoredLessons,
                restoredSpeech,
                restoredToneRefs,
                restoredNotes,
                restoredWordLists,
                restoredSettings);
    }
}
