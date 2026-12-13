package com.hsk.app.progress;

import com.hsk.app.progress.ProgressModels.BackupHandwritingAttempt;
import com.hsk.app.progress.ProgressModels.BackupSrsCard;
import com.hsk.app.progress.ProgressModels.ProgressBackupPayload;
import com.hsk.app.progress.ProgressModels.ProgressImportResult;
import com.hsk.app.progress.ProgressModels.ProgressSummaryResponse;
import com.hsk.app.progress.ProgressRepository.HandwritingStats;
import com.hsk.app.progress.ProgressRepository.QuizStats;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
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
                repository.findWeakItems(12));
    }

    /**
     * Exports all learner SRS card schedules and handwriting history as a portable JSON backup.
     *
     * @return backup payload
     */
    public ProgressBackupPayload exportBackup() {
        return new ProgressBackupPayload(
                1,
                Instant.now().toString(),
                repository.exportSrsCards(),
                repository.exportHandwritingAttempts());
    }

    /**
     * Restores SRS card schedules and handwriting attempts from a validated JSON backup payload.
     *
     * @param payload validated backup payload
     * @return counts of restored cards and attempts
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
        return new ProgressImportResult(restoredCards, restoredAttempts);
    }
}
