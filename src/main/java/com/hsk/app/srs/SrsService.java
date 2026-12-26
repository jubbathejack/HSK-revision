package com.hsk.app.srs;

import com.hsk.app.srs.FsrsScheduler.FsrsCardState;
import com.hsk.app.srs.SrsModels.BatchEnrollRequest;
import com.hsk.app.srs.SrsModels.CardManageListResponse;
import com.hsk.app.srs.SrsModels.CardStatusResponse;
import com.hsk.app.srs.SrsModels.EnrollRequest;
import com.hsk.app.srs.SrsModels.EnrollResponse;
import com.hsk.app.srs.SrsModels.FlashcardItem;
import com.hsk.app.srs.SrsModels.ManagedCardDto;
import com.hsk.app.srs.SrsModels.ReviewRequest;
import com.hsk.app.srs.SrsModels.ReviewResponse;
import com.hsk.app.srs.SrsModels.SrsSettingsDto;
import com.hsk.app.srs.SrsModels.StudySessionResponse;
import com.hsk.app.srs.SrsModels.UpdateSrsSettingsRequest;
import com.hsk.app.srs.SrsRepository.StoredCardSchedule;
import com.hsk.app.srs.SrsRepository.UserSettingsRow;
import com.hsk.app.srs.SrsScheduler.CardSchedule;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Service coordinating flashcard enrollment, study queue generation, daily budgets,
 * leech/bury/suspend controls, and SM-2/FSRS-5 spaced-repetition scheduling.
 */
@Service
public class SrsService {

    /**
     * Repository for SRS card storage, settings, and review logs.
     */
    private final SrsRepository repository;

    /**
     * Default SM-2 spaced-repetition scheduling algorithm.
     */
    private final SrsScheduler scheduler;

    /**
     * Offline FSRS-5 spaced-repetition scheduler used when the active profile selects {@code fsrs}.
     */
    private final FsrsScheduler fsrsScheduler;

    /**
     * Constructs the SRS service.
     *
     * @param repository SRS repository
     * @param scheduler default spaced-repetition scheduler (SM-2)
     */
    public SrsService(SrsRepository repository, SrsScheduler scheduler) {
        this.repository = repository;
        this.scheduler = scheduler;
        this.fsrsScheduler = new FsrsScheduler();
    }

    /**
     * Returns the active profile's SRS settings together with today's UTC review counts and
     * card status totals.
     *
     * @return settings and live telemetry DTO
     */
    public SrsSettingsDto getSettings() {
        Instant now = Instant.now();
        UserSettingsRow settings = repository.findUserSettings();
        return buildSettingsDto(settings, now);
    }

    /**
     * Persists updated SRS daily caps, scheduler preference, and leech threshold for the active profile.
     *
     * @param request validated settings update payload
     * @return persisted settings and live telemetry DTO
     */
    @Transactional
    public SrsSettingsDto updateSettings(UpdateSrsSettingsRequest request) {
        Instant now = Instant.now();
        String preferredScheduler = normalizeScheduler(request.preferredScheduler());
        boolean burySiblings = !Boolean.FALSE.equals(request.burySiblings());
        UserSettingsRow saved = repository.upsertUserSettings(
                request.dailyNewLimit(),
                request.dailyReviewLimit(),
                preferredScheduler,
                request.leechThreshold(),
                burySiblings,
                now);
        return buildSettingsDto(saved, now);
    }

    /**
     * Enrolls a single vocabulary entry, a custom word list, or an entire HSK level into flashcards.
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
        Long scopeListId = null;

        if (request.entryId() != null) {
            inserted = repository.enrollEntry(request.entryId(), cardType, now);
        } else if (request.listId() != null) {
            if (!repository.wordListExistsForProfile(request.listId())) {
                throw new SrsNotFoundException("Word list not found: " + request.listId());
            }
            scopeListId = request.listId();
            inserted = repository.enrollWordList(scopeListId, cardType, now);
        } else if (request.level() != null) {
            scopeLevel = request.level();
            inserted = repository.enrollLevel(scopeLevel, cardType, now);
        }
        long total = repository.countEnrolled(scopeLevel, cardType, scopeListId);
        return new EnrollResponse(inserted, total);
    }

    /**
     * Enrolls a batch of up to 100 vocabulary entry IDs into a single flashcard mode.
     *
     * @param request batch enrollment payload
     * @return count of newly enrolled cards and total cards now enrolled among the requested entries
     */
    @Transactional
    public EnrollResponse enrollBatch(BatchEnrollRequest request) {
        String cardType = normalizeCardType(request.cardType(), "recognition");
        Instant now = Instant.now();
        int inserted = repository.enrollEntries(request.entryIds(), cardType, now);
        long total = repository.countEnrolledForEntries(request.entryIds(), cardType);
        return new EnrollResponse(inserted, total);
    }

    /**
     * Builds a study session queue for the requested HSK level and card type with explicit limits.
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
        return getStudySession(level, cardType, Integer.valueOf(dueLimit), Integer.valueOf(newLimit), null, false);
    }

    /**
     * Builds a study session queue supporting optional daily-cap budgeting, custom word list scoping,
     * and leech-only drills while excluding suspended and currently buried cards.
     *
     * <p>When {@code dueLimit} or {@code newLimit} is {@code null}, the active profile's remaining
     * daily UTC budget from {@code user_settings} is applied. When explicitly provided, the requested
     * cap is honored directly.
     *
     * @param level HSK level filter ({@code 0} for all)
     * @param cardType card type filter ({@code all} or specific mode)
     * @param dueLimit optional explicit due-card cap; when {@code null}, uses remaining daily review budget
     * @param newLimit optional explicit new-card cap; when {@code null}, uses remaining daily new budget
     * @param listId optional custom word list ID filter
     * @param leechesOnly whether to restrict the queue to active leech cards
     * @return study queue, deck counts, and daily budget telemetry
     */
    @Transactional
    public StudySessionResponse getStudySession(
            int level,
            String cardType,
            Integer dueLimit,
            Integer newLimit,
            Long listId,
            boolean leechesOnly) {
        if (listId != null && !repository.wordListExistsForProfile(listId)) {
            throw new SrsNotFoundException("Word list not found: " + listId);
        }

        String safeType = normalizeCardType(cardType, "all");
        Instant now = Instant.now();
        LocalDate todayDate = LocalDate.ofInstant(now, ZoneOffset.UTC);
        String todayUtc = todayDate.toString();
        Instant todayStartUtc = todayDate.atStartOfDay(ZoneOffset.UTC).toInstant();
        Instant tomorrowStartUtc = todayDate.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();

        UserSettingsRow settings = repository.findUserSettings();
        long reviewsDoneToday = repository.countReviewsToday(todayStartUtc, tomorrowStartUtc);
        long newStudiedToday = repository.countNewStudiedToday(todayStartUtc, tomorrowStartUtc);

        int effectiveDueLimit = dueLimit != null
                ? Math.clamp(dueLimit, 0, 500)
                : (int) Math.clamp(settings.dailyReviewLimit() - reviewsDoneToday, 0L, 500L);
        int effectiveNewLimit = newLimit != null
                ? Math.clamp(newLimit, 0, 200)
                : (int) Math.clamp(settings.dailyNewLimit() - newStudiedToday, 0L, 200L);

        long enrolled = repository.countEnrolled(level, safeType, listId);
        if (listId == null && !leechesOnly && enrolled == 0) {
            int autoLevel = level > 0 ? level : 1;
            String autoType = "all".equals(safeType) ? "recognition" : safeType;
            repository.enrollLevel(autoLevel, autoType, now);
            enrolled = repository.countEnrolled(level, safeType, null);
        }

        long dueNow = repository.countDueNow(level, safeType, listId, now, todayUtc);
        long newAvailable = repository.countNewCards(level, safeType, listId, todayUtc);
        long leechCount = repository.countLeeches(level, safeType, listId, settings.leechThreshold());
        long suspendedCount = repository.countSuspended(level, safeType, listId);
        long buriedCount = repository.countBuried(level, safeType, listId, todayUtc);

        boolean dedupeSiblings = settings.burySiblings() && "all".equals(safeType);
        List<FlashcardItem> cards = repository.findStudyQueue(
                level,
                safeType,
                listId,
                leechesOnly,
                settings.leechThreshold(),
                effectiveDueLimit,
                effectiveNewLimit,
                dedupeSiblings,
                now,
                todayUtc);
        if (!leechesOnly && dueLimit == null && effectiveDueLimit == 0 && dueNow > 0) {
            List<FlashcardItem> learnAhead = repository.findLearnAheadQueue(
                    level,
                    safeType,
                    listId,
                    settings.leechThreshold(),
                    20,
                    dedupeSiblings,
                    now,
                    todayUtc);
            if (!learnAhead.isEmpty()) {
                java.util.ArrayList<FlashcardItem> merged = new java.util.ArrayList<>(
                        learnAhead.size() + cards.size());
                merged.addAll(learnAhead);
                merged.addAll(cards);
                cards = merged;
            }
        }

        return new StudySessionResponse(
                dueNow,
                newAvailable,
                enrolled,
                cards,
                normalizeScheduler(settings.preferredScheduler()),
                leechCount,
                suspendedCount,
                buriedCount,
                settings.dailyNewLimit(),
                settings.dailyReviewLimit(),
                reviewsDoneToday,
                newStudiedToday);
    }

    /**
     * Applies a learner review rating to a flashcard using the active profile's preferred scheduler
     * ({@code sm2} by default or {@code fsrs} when configured) and persists the updated schedule.
     *
     * @param request review rating payload
     * @return optional updated schedule, empty if the card ID does not exist in the active profile
     */
    @Transactional
    public Optional<ReviewResponse> recordReview(ReviewRequest request) {
        Optional<StoredCardSchedule> existingOpt = repository.findStoredCardSchedule(request.cardId());
        if (existingOpt.isEmpty()) {
            return Optional.empty();
        }
        StoredCardSchedule existing = existingOpt.get();
        UserSettingsRow settings = repository.findUserSettings();
        String activeScheduler = normalizeScheduler(settings.preferredScheduler());
        Instant now = Instant.now();

        CardSchedule updated;
        Double nextStability;
        Double nextDifficulty;

        if ("fsrs".equals(activeScheduler)) {
            FsrsCardState currentFsrs = fsrsScheduler.fromStoredState(
                    existing.state(),
                    existing.fsrsStability(),
                    existing.fsrsDifficulty(),
                    existing.easeFactor(),
                    existing.intervalDays(),
                    existing.repetitions(),
                    existing.lapses(),
                    existing.lastReviewedAt(),
                    existing.dueAt());
            FsrsCardState nextFsrs = fsrsScheduler.schedule(currentFsrs, request.rating(), now);
            updated = fsrsScheduler.toCardSchedule(nextFsrs);
            nextStability = nextFsrs.stability();
            nextDifficulty = nextFsrs.difficulty();
        } else {
            CardSchedule currentSm2 = new CardSchedule(
                    existing.state(),
                    existing.easeFactor(),
                    existing.intervalDays(),
                    existing.repetitions(),
                    existing.lapses(),
                    existing.dueAt());
            updated = scheduler.schedule(currentSm2, request.rating(), now);
            nextStability = existing.fsrsStability();
            nextDifficulty = existing.fsrsDifficulty();
        }

        repository.saveReview(
                request.cardId(),
                updated,
                nextStability,
                nextDifficulty,
                request.rating(),
                request.responseTimeMs(),
                now);

        int siblingsBuried = 0;
        if (settings.burySiblings()) {
            String tomorrowUtc = LocalDate.ofInstant(now, ZoneOffset.UTC).plusDays(1).toString();
            siblingsBuried = repository.burySiblingCards(request.cardId(), existing.entryId(), tomorrowUtc);
        }

        boolean isLeech = updated.lapses() >= settings.leechThreshold();
        return Optional.of(new ReviewResponse(
                request.cardId(),
                updated.state(),
                updated.easeFactor(),
                updated.intervalDays(),
                updated.repetitions(),
                updated.lapses(),
                updated.dueAt().toString(),
                isLeech,
                nextStability,
                nextDifficulty,
                activeScheduler,
                siblingsBuried));
    }

    /**
     * Buries a card until tomorrow (UTC) so it is skipped for the remainder of today's study sessions.
     *
     * @param cardId card primary key
     * @return updated card status, or empty if card does not exist in active profile
     */
    @Transactional
    public Optional<CardStatusResponse> buryCard(long cardId) {
        UserSettingsRow settings = repository.findUserSettings();
        String tomorrowUtc = LocalDate.now(ZoneOffset.UTC).plusDays(1).toString();
        return repository.buryCard(cardId, tomorrowUtc, settings.leechThreshold());
    }

    /**
     * Clears any active bury date on a card so it can immediately re-enter the study queue.
     *
     * @param cardId card primary key
     * @return updated card status, or empty if card does not exist in active profile
     */
    @Transactional
    public Optional<CardStatusResponse> unburyCard(long cardId) {
        UserSettingsRow settings = repository.findUserSettings();
        return repository.unburyCard(cardId, settings.leechThreshold());
    }

    /**
     * Updates a card's suspended flag for the active profile.
     *
     * @param cardId card primary key
     * @param suspended {@code true} to suspend, {@code false} to unsuspend
     * @return updated card status, or empty if card does not exist in active profile
     */
    @Transactional
    public Optional<CardStatusResponse> suspendCard(long cardId, boolean suspended) {
        UserSettingsRow settings = repository.findUserSettings();
        return repository.setSuspended(cardId, suspended, settings.leechThreshold());
    }

    /**
     * Returns a paginated list of cards matching the requested management filter.
     *
     * @param filter filter token ({@code all}, {@code leeches}, {@code suspended}, or {@code buried})
     * @param level HSK level filter ({@code 0} for all)
     * @param limit page size
     * @param offset pagination offset
     * @return paginated managed cards response
     */
    public CardManageListResponse listManagedCards(String filter, int level, int limit, int offset) {
        String safeFilter = normalizeManageFilter(filter);
        int safeLimit = Math.clamp(limit, 1, 200);
        int safeOffset = Math.max(0, offset);
        UserSettingsRow settings = repository.findUserSettings();
        String todayUtc = LocalDate.now(ZoneOffset.UTC).toString();

        long total = repository.countManagedCards(safeFilter, level, settings.leechThreshold(), todayUtc);
        List<ManagedCardDto> cards = repository.findManagedCards(
                safeFilter, level, settings.leechThreshold(), todayUtc, safeLimit, safeOffset);
        return new CardManageListResponse(total, settings.leechThreshold(), cards);
    }

    /**
     * Builds a live {@link SrsSettingsDto} combining persisted settings with today's counts and deck status totals.
     *
     * @param settings persisted user settings row
     * @param now current UTC timestamp
     * @return populated {@link SrsSettingsDto}
     */
    private SrsSettingsDto buildSettingsDto(UserSettingsRow settings, Instant now) {
        LocalDate todayDate = LocalDate.ofInstant(now, ZoneOffset.UTC);
        String todayUtc = todayDate.toString();
        Instant todayStartUtc = todayDate.atStartOfDay(ZoneOffset.UTC).toInstant();
        Instant tomorrowStartUtc = todayDate.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();

        long reviewsDoneToday = repository.countReviewsToday(todayStartUtc, tomorrowStartUtc);
        long newStudiedToday = repository.countNewStudiedToday(todayStartUtc, tomorrowStartUtc);
        long suspendedCount = repository.countSuspended(0, "all", null);
        long buriedCount = repository.countBuried(0, "all", null, todayUtc);
        long leechCount = repository.countLeeches(0, "all", null, settings.leechThreshold());

        return new SrsSettingsDto(
                settings.dailyNewLimit(),
                settings.dailyReviewLimit(),
                normalizeScheduler(settings.preferredScheduler()),
                settings.leechThreshold(),
                reviewsDoneToday,
                newStudiedToday,
                suspendedCount,
                buriedCount,
                leechCount,
                settings.burySiblings());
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

    /**
     * Normalizes the scheduler token to {@code sm2} or {@code fsrs}.
     *
     * @param raw raw scheduler string
     * @return normalized scheduler identifier
     */
    private String normalizeScheduler(String raw) {
        return "fsrs".equals(raw) ? "fsrs" : "sm2";
    }

    /**
     * Normalizes the card management filter token to a valid whitelist value.
     *
     * @param raw raw filter query parameter
     * @return normalized filter token
     */
    private String normalizeManageFilter(String raw) {
        if ("leeches".equals(raw) || "suspended".equals(raw) || "buried".equals(raw)) {
            return raw;
        }
        return "all";
    }

    /**
     * Exception thrown when a referenced SRS scope resource (such as a custom word list) does not exist
     * for the active learner profile.
     */
    public static class SrsNotFoundException extends RuntimeException {

        /**
         * Constructs a not-found exception with an explanatory message.
         *
         * @param message error detail
         */
        public SrsNotFoundException(String message) {
            super(message);
        }
    }
}
