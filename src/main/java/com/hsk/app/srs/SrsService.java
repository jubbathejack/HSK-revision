package com.hsk.app.srs;

import com.hsk.app.srs.SrsModels.EnrollRequest;
import com.hsk.app.srs.SrsModels.EnrollResponse;
import com.hsk.app.srs.SrsModels.FlashcardItem;
import com.hsk.app.srs.SrsModels.ReviewRequest;
import com.hsk.app.srs.SrsModels.ReviewResponse;
import com.hsk.app.srs.SrsModels.StudySessionResponse;
import com.hsk.app.srs.SrsScheduler.CardSchedule;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Service coordinating flashcard enrollment, study queue generation, and SM-2 scheduling.
 */
@Service
public class SrsService {

    /**
     * Repository for SRS card storage and review logs.
     */
    private final SrsRepository repository;

    /**
     * Spaced-repetition scheduling algorithm.
     */
    private final SrsScheduler scheduler;

    /**
     * Constructs the SRS service.
     *
     * @param repository SRS repository
     * @param scheduler spaced-repetition scheduler
     */
    public SrsService(SrsRepository repository, SrsScheduler scheduler) {
        this.repository = repository;
        this.scheduler = scheduler;
    }

    /**
     * Enrolls either a single vocabulary entry or an entire HSK level into flashcards.
     *
     * @param request enrollment parameters
     * @return count of newly enrolled cards and total scope count
     */
    @Transactional
    public EnrollResponse enroll(EnrollRequest request) {
        String cardType = normalizeCardType(request.cardType(), "recognition");
        Instant now = Instant.now();
        int inserted = 0;
        int scopeLevel = 0;

        if (request.entryId() != null) {
            inserted = repository.enrollEntry(request.entryId(), cardType, now);
        } else if (request.level() != null) {
            scopeLevel = request.level();
            inserted = repository.enrollLevel(scopeLevel, cardType, now);
        }
        long total = repository.countEnrolled(scopeLevel, cardType);
        return new EnrollResponse(inserted, total);
    }

    /**
     * Builds a study session queue for the requested HSK level and card type.
     * If no cards are enrolled yet for the requested scope, automatically enrolls the target level
     * (defaulting to Level 1 when {@code level == 0}) so new learners can start studying immediately.
     *
     * @param level HSK level filter ({@code 0} for all)
     * @param cardType card type filter ({@code all}, {@code recognition}, {@code recall}, {@code handwriting},
     *                 {@code dictation}, {@code listening}, or {@code speaking})
     * @param dueLimit maximum due cards to serve
     * @param newLimit maximum unseen new cards to serve
     * @return study queue and deck counts
     */
    @Transactional
    public StudySessionResponse getStudySession(int level, String cardType, int dueLimit, int newLimit) {
        String safeType = normalizeCardType(cardType, "all");
        Instant now = Instant.now();

        long enrolled = repository.countEnrolled(level, safeType);
        if (enrolled == 0) {
            int autoLevel = level > 0 ? level : 1;
            String autoType = "all".equals(safeType) ? "recognition" : safeType;
            repository.enrollLevel(autoLevel, autoType, now);
            enrolled = repository.countEnrolled(level, safeType);
        }

        long dueNow = repository.countDueNow(level, safeType, now);
        long newAvailable = repository.countNewCards(level, safeType);
        List<FlashcardItem> cards = repository.findStudyQueue(
                level,
                safeType,
                Math.clamp(dueLimit, 0, 100),
                Math.clamp(newLimit, 0, 50),
                now);
        return new StudySessionResponse(dueNow, newAvailable, enrolled, cards);
    }

    /**
     * Applies an SM-2 review rating to a flashcard and persists the new schedule.
     *
     * @param request review rating payload
     * @return optional updated schedule, empty if the card ID does not exist
     */
    @Transactional
    public Optional<ReviewResponse> recordReview(ReviewRequest request) {
        Optional<CardSchedule> existing = repository.findCardSchedule(request.cardId());
        if (existing.isEmpty()) {
            return Optional.empty();
        }
        Instant now = Instant.now();
        CardSchedule updated = scheduler.schedule(existing.get(), request.rating(), now);
        repository.saveReview(request.cardId(), updated, request.rating(), request.responseTimeMs(), now);
        return Optional.of(new ReviewResponse(
                request.cardId(),
                updated.state(),
                updated.easeFactor(),
                updated.intervalDays(),
                updated.repetitions(),
                updated.lapses(),
                updated.dueAt().toString()));
    }

    /**
     * Normalizes a requested card type to a valid whitelist token.
     *
     * @param raw raw card type string
     * @param fallback fallback token when raw is null or invalid
     * @return normalized card type
     */
    private String normalizeCardType(String raw, String fallback) {
        if ("recognition".equals(raw) || "recall".equals(raw)
                || "handwriting".equals(raw) || "dictation".equals(raw)
                || "listening".equals(raw) || "speaking".equals(raw)) {
            return raw;
        }
        if ("all".equals(raw) && "all".equals(fallback)) {
            return "all";
        }
        return fallback;
    }
}
