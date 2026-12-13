package com.hsk.app.progress;

import com.hsk.app.progress.ProgressModels.BackupHandwritingAttempt;
import com.hsk.app.progress.ProgressModels.BackupLessonProgress;
import com.hsk.app.progress.ProgressModels.BackupSpeechAttempt;
import com.hsk.app.progress.ProgressModels.BackupSrsCard;
import com.hsk.app.progress.ProgressModels.LessonLevelProgressDto;
import com.hsk.app.progress.ProgressModels.ProgressBackupPayload;
import com.hsk.app.progress.ProgressModels.ProgressImportResult;
import com.hsk.app.progress.ProgressModels.ProgressSummaryResponse;
import com.hsk.app.progress.ProgressRepository.HandwritingStats;
import com.hsk.app.progress.ProgressRepository.QuizStats;
import com.hsk.app.progress.ProgressRepository.SpeechStats;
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
     * Constructs the progress service.
     *
     * @param repository progress repository
     */
    public ProgressService(ProgressRepository repository) {
        this.repository = repository;
    }

    /**
     * Aggregates level mastery, review streaks, retention, handwriting accuracy, quiz stats,
     * and weak items across HSK 1–3.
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
     * Exports all learner SRS card schedules, handwriting history, lesson progress, and speech attempts
     * as a portable JSON backup.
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
                repository.exportSpeechAttempts());
    }

    /**
     * Restores SRS card schedules, handwriting attempts, lesson progress, and speech attempts from
     * a validated JSON backup payload.
     *
     * @param payload validated backup payload
     * @return counts of restored cards, attempts, lessons, and speech attempts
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
        return new ProgressImportResult(restoredCards, restoredAttempts, restoredLessons, restoredSpeech);
    }
}
