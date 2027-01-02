package com.hsk.app.srs;

import com.hsk.app.srs.FsrsScheduler.FsrsCardState;
import com.hsk.app.srs.SrsModels.BatchEnrollRequest;
import com.hsk.app.srs.SrsModels.CardManageListResponse;
import com.hsk.app.srs.SrsModels.CardStatusResponse;
import com.hsk.app.srs.SrsModels.CramSessionResponse;
import com.hsk.app.srs.SrsModels.EnrollRequest;
import com.hsk.app.srs.SrsModels.EnrollResponse;
import com.hsk.app.srs.SrsModels.FacetCardSummaryDto;
import com.hsk.app.srs.SrsModels.FlashcardItem;
import com.hsk.app.srs.SrsModels.ManagedCardDto;
import com.hsk.app.srs.SrsModels.ReviewRequest;
import com.hsk.app.srs.SrsModels.ReviewResponse;
import com.hsk.app.srs.SrsModels.SrsSettingsDto;
import com.hsk.app.srs.SrsModels.StudySessionResponse;
import com.hsk.app.srs.SrsModels.UndoReviewResponse;
import com.hsk.app.srs.SrsModels.UpdateSrsSettingsRequest;
import com.hsk.app.srs.SrsModels.WordEnrollRequest;
import com.hsk.app.srs.SrsModels.WordSrsStatusDto;
import com.hsk.app.srs.SrsRepository.StoredCardSchedule;
import com.hsk.app.srs.SrsRepository.UndoSnapshotRow;
import com.hsk.app.srs.SrsRepository.UserSettingsRow;
import com.hsk.app.srs.SrsRepository.WordRow;
import com.hsk.app.srs.SrsScheduler.CardSchedule;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Service coordinating flashcard enrollment, unified multi-facet words, study queue generation,
 * daily budgets, leech/bury/suspend controls, single-step undo, asymmetric sibling burying,
 * cross-skill nudges, and SM-2/FSRS-5 spaced-repetition scheduling.
 */
@Service
public class SrsService {

    /**
     * Repository for SRS card storage, unified word records, settings, and review logs.
     */
    private final SrsRepository repository;

    /**
     * Default SM-2 spaced-repetition scheduling algorithm.
     */
    private final SrsScheduler scheduler;

    /**
     * Offline FSRS-5 spaced-repetition scheduler used when the active profile selects {@code fsrs}
     * at the default {@code 0.90} desired retention probability.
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
     * Returns the active profile's SRS settings together with today's logical-day review counts and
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
     * Persists updated SRS daily caps, scheduler preference, leech threshold, sibling burying,
     * rollover configuration, default facets, and FSRS desired retention for the active profile.
     *
     * @param request validated settings update payload
     * @return persisted settings and live telemetry DTO
     */
    @Transactional
    public SrsSettingsDto updateSettings(UpdateSrsSettingsRequest request) {
        Instant now = Instant.now();
        UserSettingsRow existing = repository.findUserSettings();
        String preferredScheduler = normalizeScheduler(request.preferredScheduler());
        boolean burySiblings = !Boolean.FALSE.equals(request.burySiblings());
        int rolloverHour = request.rolloverHour() != null ? request.rolloverHour() : existing.rolloverHour();
        int timezoneOffsetMinutes = request.timezoneOffsetMinutes() != null
                ? request.timezoneOffsetMinutes()
                : existing.timezoneOffsetMinutes();
        List<String> defaultFacets = request.defaultFacets() != null && !request.defaultFacets().isEmpty()
                ? repository.sanitizeFacetList(request.defaultFacets(), SrsRepository.DEFAULT_FACETS)
                : existing.defaultFacets();
        double desiredRetention = request.desiredRetention() != null
                ? Math.clamp(request.desiredRetention(), 0.70, 0.97)
                : existing.desiredRetention();
        UserSettingsRow saved = repository.upsertUserSettings(
                request.dailyNewLimit(),
                request.dailyReviewLimit(),
                preferredScheduler,
                request.leechThreshold(),
                burySiblings,
                rolloverHour,
                timezoneOffsetMinutes,
                defaultFacets,
                desiredRetention,
                now);
        return buildSettingsDto(saved, now);
    }

    /**
     * Returns the unified word-level SRS status for an HSK vocabulary entry, including its mastery
     * tier, {@code markedKnown} flag, enabled facets, and per-facet schedule summaries.
     *
     * @param entryId HSK entry primary key
     * @return optional word status, empty if the HSK entry does not exist
     */
    @Transactional(readOnly = true)
    public Optional<WordSrsStatusDto> getWordStatus(long entryId) {
        if (!repository.hskEntryExists(entryId)) {
            return Optional.empty();
        }
        UserSettingsRow settings = repository.findUserSettings();
        return Optional.of(buildWordStatusDto(entryId, settings));
    }

    /**
     * Enrolls or updates the active facet cards for a single vocabulary word and optionally attaches
     * a {@code 1T} mined sentence context snapshot.
     *
     * @param request validated unified word enrollment payload
     * @return updated unified word SRS status
     */
    @Transactional
    public WordSrsStatusDto enrollWord(WordEnrollRequest request) {
        long entryId = request.entryId();
        if (!repository.hskEntryExists(entryId)) {
            throw new SrsNotFoundException("HSK entry not found: " + entryId);
        }
        Instant now = Instant.now();
        UserSettingsRow settings = repository.findUserSettings();
        Optional<WordRow> existingOpt = repository.findWord(entryId);
        boolean replaceFacets = Boolean.TRUE.equals(request.replaceFacets());

        List<String> targetFacets;
        if (request.facets() != null) {
            targetFacets = request.facets().isEmpty() && !replaceFacets
                    ? settings.defaultFacets()
                    : repository.sanitizeFacetList(request.facets(), List.of());
        } else {
            targetFacets = settings.defaultFacets();
        }
        if (!replaceFacets && targetFacets.isEmpty()) {
            targetFacets = SrsRepository.DEFAULT_FACETS;
        }

        String initialTier = existingOpt.map(WordRow::masteryTier).orElse("seen");
        String existingBurnedAt = existingOpt.map(WordRow::burnedAt).orElse(null);
        List<String> mergedEnabled = new ArrayList<>();
        if (!replaceFacets && existingOpt.isPresent()) {
            mergedEnabled.addAll(existingOpt.get().enabledFacets());
        }
        mergedEnabled.addAll(targetFacets);
        List<String> dedupedEnabled = repository.sanitizeFacetList(mergedEnabled, List.of());

        long wordId = repository.upsertWord(
                entryId,
                dedupedEnabled,
                initialTier,
                false,
                existingBurnedAt,
                now);

        for (String facet : targetFacets) {
            repository.enrollOrActivateFacet(entryId, wordId, facet, request.minedContext(), true, now);
        }
        if (replaceFacets) {
            repository.setSuspendedForEntryFacets(entryId, new LinkedHashSet<>(targetFacets), true);
        }
        repository.syncWordFromCards(entryId, now);
        return buildWordStatusDto(entryId, settings);
    }

    /**
     * Marks a vocabulary word as already known (suspending all active facet cards) or restores it
     * back to active SRS study.
     *
     * @param entryId HSK entry primary key
     * @param known {@code true} to mark as known, {@code false} to unmark and restore facets
     * @return optional updated word SRS status, empty if the HSK entry does not exist
     */
    @Transactional
    public Optional<WordSrsStatusDto> setWordKnown(long entryId, boolean known) {
        if (!repository.hskEntryExists(entryId)) {
            return Optional.empty();
        }
        Instant now = Instant.now();
        UserSettingsRow settings = repository.findUserSettings();
        Optional<WordRow> existingOpt = repository.findWord(entryId);
        List<FacetCardSummaryDto> existingFacets = repository.findFacetsForEntry(entryId);
        String existingBurnedAt = existingOpt.map(WordRow::burnedAt).orElse(null);

        if (known) {
            repository.setAllEntryCardsSuspended(entryId, true);
            List<String> keptFacets = existingOpt
                    .map(WordRow::enabledFacets)
                    .filter(list -> !list.isEmpty())
                    .orElseGet(() -> existingFacets.stream().map(FacetCardSummaryDto::cardType).toList());
            String nextTier = "burned".equals(repository.computeMasteryTier(existingFacets, true))
                    ? "burned"
                    : "mastered";
            repository.upsertWord(entryId, keptFacets, nextTier, true, existingBurnedAt, now);
        } else {
            List<String> restoreFacets = existingOpt
                    .map(WordRow::enabledFacets)
                    .filter(list -> !list.isEmpty())
                    .orElseGet(() -> existingFacets.stream().map(FacetCardSummaryDto::cardType).toList());
            if (!restoreFacets.isEmpty()) {
                repository.setSuspendedForEntryFacets(entryId, new LinkedHashSet<>(restoreFacets), false);
            } else {
                repository.setAllEntryCardsSuspended(entryId, false);
            }
            String nextTier = repository.computeMasteryTier(repository.findFacetsForEntry(entryId), false);
            repository.upsertWord(entryId, restoreFacets, nextTier, false, existingBurnedAt, now);
        }
        return Optional.of(buildWordStatusDto(entryId, settings));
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
    @Transactional(readOnly = true)
    public StudySessionResponse getStudySession(int level, String cardType, int dueLimit, int newLimit) {
        return getStudySession(level, cardType, Integer.valueOf(dueLimit), Integer.valueOf(newLimit), null, false);
    }

    /**
     * Builds a read-only study session queue supporting optional daily-cap budgeting, custom word
     * list scoping, and leech-only drills while excluding suspended and currently buried cards.
     *
     * <p>When {@code dueLimit} or {@code newLimit} is {@code null}, the active profile's remaining
     * daily UTC budget from {@code user_settings} is applied. When explicitly provided, the requested
     * cap is honored directly. This query performs no persistent writes; callers must enroll cards
     * explicitly via the CSRF-protected enrollment endpoints.
     *
     * @param level HSK level filter ({@code 0} for all)
     * @param cardType card type filter ({@code all} or specific mode)
     * @param dueLimit optional explicit due-card cap; when {@code null}, uses remaining daily review budget
     * @param newLimit optional explicit new-card cap; when {@code null}, uses remaining daily new budget
     * @param listId optional custom word list ID filter
     * @param leechesOnly whether to restrict the queue to active leech cards
     * @return study queue, deck counts, and daily budget telemetry
     */
    @Transactional(readOnly = true)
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
        UserSettingsRow settings = repository.findUserSettings();
        StudyDayWindow dayWindow = computeStudyDayWindow(now, settings);
        String todayLogical = dayWindow.logicalDate().toString();

        long reviewsDoneToday = repository.countReviewsToday(dayWindow.startUtc(), dayWindow.endUtc());
        long newStudiedToday = repository.countNewStudiedToday(dayWindow.startUtc(), dayWindow.endUtc());

        int effectiveDueLimit = dueLimit != null
                ? Math.clamp(dueLimit, 0, 500)
                : (int) Math.clamp(settings.dailyReviewLimit() - reviewsDoneToday, 0L, 500L);
        int effectiveNewLimit = newLimit != null
                ? Math.clamp(newLimit, 0, 200)
                : (int) Math.clamp(settings.dailyNewLimit() - newStudiedToday, 0L, 200L);

        long enrolled = repository.countEnrolled(level, safeType, listId);

        long dueNow = repository.countDueNow(level, safeType, listId, now, todayLogical);
        long newAvailable = repository.countNewCards(level, safeType, listId, todayLogical);
        long leechCount = repository.countLeeches(level, safeType, listId, settings.leechThreshold());
        long suspendedCount = repository.countSuspended(level, safeType, listId);
        long buriedCount = repository.countBuried(level, safeType, listId, todayLogical);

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
                todayLogical);
        if (!leechesOnly && dueLimit == null && effectiveDueLimit == 0 && dueNow > 0) {
            List<FlashcardItem> learnAhead = repository.findLearnAheadQueue(
                    level,
                    safeType,
                    listId,
                    settings.leechThreshold(),
                    20,
                    dedupeSiblings,
                    now,
                    todayLogical);
            if (!learnAhead.isEmpty()) {
                ArrayList<FlashcardItem> merged = new ArrayList<>(learnAhead.size() + cards.size());
                merged.addAll(learnAhead);
                merged.addAll(cards);
                cards = merged;
            }
        }

        String activeScheduler = normalizeScheduler(settings.preferredScheduler());
        List<FlashcardItem> cardsWithPreviews = attachIntervalPreviews(cards, activeScheduler, settings, now);

        return new StudySessionResponse(
                dueNow,
                newAvailable,
                enrolled,
                cardsWithPreviews,
                activeScheduler,
                leechCount,
                suspendedCount,
                buriedCount,
                settings.dailyNewLimit(),
                settings.dailyReviewLimit(),
                reviewsDoneToday,
                newStudiedToday);
    }

    /**
     * Returns hydrated cards for a read-only off-schedule Cram Mode session without enrolling cards,
     * modifying SRS schedules, or writing review logs.
     *
     * @param level optional HSK level filter ({@code 0} for all levels, or {@code 1..7})
     * @param lessonId optional lesson primary key scope
     * @param listId optional profile-owned custom word list primary key scope
     * @param cardType requested cram card mode (defaults to {@code recognition})
     * @param limit optional maximum card count (clamped to {@code 1..100}, default {@code 25})
     * @return {@link CramSessionResponse} containing hydrated cards
     */
    @Transactional(readOnly = true)
    public CramSessionResponse getCramSession(
            int level,
            Long lessonId,
            Long listId,
            String cardType,
            Integer limit) {
        if (listId != null && !repository.wordListExistsForProfile(listId)) {
            throw new SrsNotFoundException("Word list not found: " + listId);
        }
        String safeType = normalizeCardType(cardType, "recognition");
        if ("all".equals(safeType)) {
            safeType = "recognition";
        }
        int safeLimit = limit == null ? 25 : Math.clamp(limit, 1, 100);
        int safeLevel = level == 0 ? 0 : Math.clamp(level, 1, 7);
        UserSettingsRow settings = repository.findUserSettings();
        List<FlashcardItem> cards = repository.findCramCards(
                safeLevel, lessonId, listId, safeType, safeLimit, settings.leechThreshold());

        String sourceLabel;
        if (lessonId != null) {
            sourceLabel = repository.findLessonTitle(lessonId)
                    .orElse("Lesson #" + lessonId);
        } else if (listId != null) {
            sourceLabel = repository.findWordListName(listId)
                    .orElse("Word List #" + listId);
        } else if (safeLevel >= 7) {
            sourceLabel = "HSK 7–9";
        } else if (safeLevel >= 1) {
            sourceLabel = "HSK " + safeLevel;
        } else {
            sourceLabel = "All HSK 1–9";
        }

        return new CramSessionResponse(sourceLabel, safeType, cards.size(), cards);
    }

    /**
     * Applies a learner review rating to a flashcard using the active profile's preferred scheduler
     * ({@code sm2} by default or {@code fsrs} when configured), applies asymmetric sibling burying
     * and cross-skill nudges, synchronizes the parent word's mastery tier, and records a single-step
     * undo snapshot.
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
            FsrsScheduler activeFsrs = resolveFsrsScheduler(settings);
            FsrsCardState currentFsrs = activeFsrs.fromStoredState(
                    existing.state(),
                    existing.fsrsStability(),
                    existing.fsrsDifficulty(),
                    existing.easeFactor(),
                    existing.intervalDays(),
                    existing.repetitions(),
                    existing.lapses(),
                    existing.lastReviewedAt(),
                    existing.dueAt());
            FsrsCardState nextFsrs = activeFsrs.schedule(currentFsrs, request.rating(), now);
            updated = activeFsrs.toCardSchedule(nextFsrs);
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

        Long reviewLogId = repository.saveReviewReturningLogId(
                request.cardId(),
                updated,
                nextStability,
                nextDifficulty,
                request.rating(),
                request.responseTimeMs(),
                now);

        List<Long> buriedSiblingIds = List.of();
        if (settings.burySiblings()) {
            Set<String> buryTargets = asymmetricBuryTargets(existing.cardType());
            if (!buryTargets.isEmpty()) {
                String tomorrowLogical = computeStudyDayWindow(now, settings).logicalDate().plusDays(1).toString();
                buriedSiblingIds = repository.burySiblingCardsByTypesReturningIds(
                        request.cardId(), existing.entryId(), buryTargets, tomorrowLogical);
            }
        }

        int crossSkillNudged = 0;
        if (request.rating() >= 3) {
            Set<String> nudgeTargets = crossSkillNudgeTargets(existing.cardType());
            if (!nudgeTargets.isEmpty()) {
                crossSkillNudged = repository.nudgeSiblingCards(existing.entryId(), nudgeTargets, now);
            }
        }

        String wordMasteryTier = repository.syncWordFromCards(existing.entryId(), now);

        String buriedJson = buriedSiblingIds.stream()
                .map(String::valueOf)
                .collect(Collectors.joining(",", "[", "]"));
        repository.saveUndoSnapshot(existing, reviewLogId, buriedJson, now);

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
                buriedSiblingIds.size(),
                crossSkillNudged,
                wordMasteryTier,
                buriedSiblingIds));
    }

    /**
     * Reverts the active profile's most recent flashcard review, deleting its review log row,
     * unburying any siblings that were automatically buried by that review, and resynchronizing
     * the parent word's mastery tier.
     *
     * @return restored card summary, or empty if no undo snapshot is stored
     */
    @Transactional
    public Optional<UndoReviewResponse> undoLastReview() {
        Optional<UndoSnapshotRow> snapshotOpt = repository.findUndoSnapshot();
        if (snapshotOpt.isEmpty()) {
            return Optional.empty();
        }
        UndoSnapshotRow snapshot = snapshotOpt.get();
        int restoredRows = repository.restoreCardSchedule(snapshot);
        if (snapshot.reviewLogId() != null) {
            repository.deleteReviewLogById(snapshot.reviewLogId());
        }
        List<Long> buriedIds = parseSiblingIdArray(snapshot.buriedSiblingIdsJson());
        int unburiedCount = repository.unburyCardsByIds(buriedIds);
        repository.deleteUndoSnapshot();
        if (restoredRows == 0) {
            return Optional.empty();
        }
        repository.findStoredCardSchedule(snapshot.cardId())
                .ifPresent(restored -> repository.syncWordFromCards(restored.entryId(), Instant.now()));
        return Optional.of(new UndoReviewResponse(
                snapshot.cardId(),
                snapshot.prevState(),
                snapshot.prevIntervalDays(),
                snapshot.prevRepetitions(),
                snapshot.prevLapses(),
                unburiedCount));
    }

    /**
     * Buries a card until the next logical study day so it is skipped for the remainder of today's
     * study sessions.
     *
     * @param cardId card primary key
     * @return updated card status, or empty if card does not exist in active profile
     */
    @Transactional
    public Optional<CardStatusResponse> buryCard(long cardId) {
        UserSettingsRow settings = repository.findUserSettings();
        String tomorrowLogical = computeStudyDayWindow(Instant.now(), settings).logicalDate().plusDays(1).toString();
        return repository.buryCard(cardId, tomorrowLogical, settings.leechThreshold());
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
        return listManagedCards(filter, level, null, null, limit, offset);
    }

    /**
     * Returns a paginated list of cards matching the requested management filter, keyword query,
     * and sort mode.
     *
     * @param filter filter token ({@code all}, {@code leeches}, {@code suspended}, or {@code buried})
     * @param level HSK level filter ({@code 0} for all)
     * @param query optional keyword query
     * @param sort optional sort mode ({@code lapses}, {@code difficulty}, {@code due}, or {@code alpha})
     * @param limit page size
     * @param offset pagination offset
     * @return paginated managed cards response
     */
    public CardManageListResponse listManagedCards(
            String filter,
            int level,
            String query,
            String sort,
            int limit,
            int offset) {
        String safeFilter = normalizeManageFilter(filter);
        String safeQuery = query == null ? "" : query.trim();
        String safeSort = normalizeManageSort(sort);
        int safeLimit = Math.clamp(limit, 1, 200);
        int safeOffset = Math.max(0, offset);
        UserSettingsRow settings = repository.findUserSettings();
        String todayLogical = computeStudyDayWindow(Instant.now(), settings).logicalDate().toString();

        long total = repository.countManagedCards(safeFilter, level, settings.leechThreshold(), todayLogical, safeQuery);
        List<ManagedCardDto> cards = repository.findManagedCards(
                safeFilter, level, settings.leechThreshold(), todayLogical, safeQuery, safeSort, safeLimit, safeOffset);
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
        StudyDayWindow dayWindow = computeStudyDayWindow(now, settings);
        String todayLogical = dayWindow.logicalDate().toString();

        long reviewsDoneToday = repository.countReviewsToday(dayWindow.startUtc(), dayWindow.endUtc());
        long newStudiedToday = repository.countNewStudiedToday(dayWindow.startUtc(), dayWindow.endUtc());
        long suspendedCount = repository.countSuspended(0, "all", null);
        long buriedCount = repository.countBuried(0, "all", null, todayLogical);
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
                settings.burySiblings(),
                settings.rolloverHour(),
                settings.timezoneOffsetMinutes(),
                settings.defaultFacets(),
                settings.desiredRetention());
    }

    /**
     * Builds a unified {@link WordSrsStatusDto} combining {@code srs_words} state with per-facet
     * schedule summaries and the active profile's default facets.
     *
     * @param entryId HSK entry primary key
     * @param settings active profile SRS settings
     * @return unified word SRS status DTO
     */
    private WordSrsStatusDto buildWordStatusDto(long entryId, UserSettingsRow settings) {
        Optional<WordRow> wordOpt = repository.findWord(entryId);
        List<FacetCardSummaryDto> facets = repository.findFacetsForEntry(entryId);
        boolean markedKnown = wordOpt.map(WordRow::markedKnown).orElse(false);
        boolean enrolled = wordOpt.isPresent() || !facets.isEmpty();
        String masteryTier = enrolled
                ? wordOpt.map(WordRow::masteryTier)
                        .orElseGet(() -> repository.computeMasteryTier(facets, markedKnown))
                : "unseen";
        List<String> enabledFacets = markedKnown
                ? wordOpt.map(WordRow::enabledFacets).orElse(List.of())
                : facets.stream()
                        .filter(f -> !f.suspended())
                        .map(FacetCardSummaryDto::cardType)
                        .toList();
        String burnedAt = wordOpt.map(WordRow::burnedAt).orElse(null);
        return new WordSrsStatusDto(
                entryId,
                enrolled,
                masteryTier,
                markedKnown,
                enabledFacets,
                facets,
                settings.defaultFacets(),
                burnedAt);
    }

    /**
     * Returns an {@link FsrsScheduler} calibrated to the active profile's {@code desiredRetention},
     * reusing the default instance when retention equals {@code 0.90}.
     *
     * @param settings active profile SRS settings
     * @return configured {@link FsrsScheduler}
     */
    private FsrsScheduler resolveFsrsScheduler(UserSettingsRow settings) {
        double retention = Math.clamp(settings.desiredRetention(), 0.70, 0.97);
        if (Math.abs(retention - FsrsScheduler.DEFAULT_DESIRED_RETENTION) < 1e-6) {
            return this.fsrsScheduler;
        }
        return new FsrsScheduler(
                FsrsScheduler.DEFAULT_WEIGHTS,
                retention,
                FsrsScheduler.DEFAULT_MAXIMUM_INTERVAL_DAYS);
    }

    /**
     * Resolves sibling facets to bury asymmetrically after reviewing {@code cardType}. Passive
     * recognition reviews avoid burying productive writing/dictation/speaking facets, while
     * productive reviews bury closely coupled passive spoiler facets.
     *
     * @param cardType facet card mode just reviewed
     * @return set of sibling facet modes eligible for burying
     */
    private Set<String> asymmetricBuryTargets(String cardType) {
        return switch (cardType == null ? "" : cardType) {
            case "recognition" -> Set.of("recall", "listening", "cloze");
            case "listening" -> Set.of("recognition", "recall", "cloze");
            case "cloze" -> Set.of("recognition", "recall", "listening");
            case "recall" -> Set.of("recognition", "listening", "cloze", "handwriting", "dictation");
            case "handwriting" -> Set.of("dictation", "recall", "recognition", "cloze");
            case "dictation" -> Set.of("handwriting", "recall", "recognition", "listening", "cloze");
            case "speaking" -> Set.of("listening", "recognition", "cloze", "tone_draw");
            case "tone_draw" -> Set.of("speaking", "listening");
            default -> Set.of();
        };
    }

    /**
     * Resolves sibling passive facets eligible for a gentle cross-skill boost when a learner
     * passes ({@code rating >= 3}) a productive facet.
     *
     * @param cardType facet card mode just passed
     * @return set of sibling facet modes to nudge forward
     */
    private Set<String> crossSkillNudgeTargets(String cardType) {
        return switch (cardType == null ? "" : cardType) {
            case "handwriting", "dictation" -> Set.of("recognition", "cloze");
            case "speaking" -> Set.of("listening", "recognition", "tone_draw");
            case "tone_draw" -> Set.of("listening", "speaking");
            default -> Set.of();
        };
    }

    /**
     * Attaches formatted interval preview labels ({@code 1..4}) to each flashcard in a session,
     * honoring the active profile's configured FSRS {@code desiredRetention}.
     *
     * @param cards hydrated flashcard list
     * @param activeScheduler active scheduler identifier ({@code sm2} or {@code fsrs})
     * @param settings active profile SRS settings
     * @param now current UTC timestamp
     * @return list of flashcards enriched with {@code intervalPreviews}
     */
    private List<FlashcardItem> attachIntervalPreviews(
            List<FlashcardItem> cards,
            String activeScheduler,
            UserSettingsRow settings,
            Instant now) {
        if (cards.isEmpty()) {
            return cards;
        }
        FsrsScheduler activeFsrs = "fsrs".equals(activeScheduler) ? resolveFsrsScheduler(settings) : null;
        List<Long> cardIds = cards.stream().map(FlashcardItem::cardId).toList();
        Map<Long, StoredCardSchedule> snapshots = repository.findStoredCardSchedules(cardIds);
        List<FlashcardItem> enriched = new ArrayList<>(cards.size());
        for (FlashcardItem card : cards) {
            StoredCardSchedule snap = snapshots.get(card.cardId());
            Map<Integer, String> previews = new LinkedHashMap<>();
            if (snap != null) {
                if (activeFsrs != null) {
                    FsrsCardState fsrsState = activeFsrs.fromStoredState(
                            snap.state(),
                            snap.fsrsStability(),
                            snap.fsrsDifficulty(),
                            snap.easeFactor(),
                            snap.intervalDays(),
                            snap.repetitions(),
                            snap.lapses(),
                            snap.lastReviewedAt(),
                            snap.dueAt());
                    Map<Integer, FsrsCardState> projected = activeFsrs.previewAllRatings(fsrsState, now);
                    for (int rating = 1; rating <= 4; rating++) {
                        CardSchedule nextSchedule = activeFsrs.toCardSchedule(projected.get(rating));
                        previews.put(rating, formatInterval(now, nextSchedule.dueAt(), nextSchedule.intervalDays()));
                    }
                } else {
                    CardSchedule sm2State = new CardSchedule(
                            snap.state(),
                            snap.easeFactor(),
                            snap.intervalDays(),
                            snap.repetitions(),
                            snap.lapses(),
                            snap.dueAt());
                    for (int rating = 1; rating <= 4; rating++) {
                        CardSchedule next = scheduler.schedule(sm2State, rating, now);
                        previews.put(rating, formatInterval(now, next.dueAt(), next.intervalDays()));
                    }
                }
            }
            enriched.add(new FlashcardItem(
                    card.cardId(),
                    card.entryId(),
                    card.cardType(),
                    card.state(),
                    card.intervalDays(),
                    card.easeFactor(),
                    card.repetitions(),
                    card.lapses(),
                    card.simplified(),
                    card.hskLevel(),
                    card.readings(),
                    card.characters(),
                    card.phrases(),
                    card.leech(),
                    card.suspended(),
                    card.buriedUntil(),
                    card.fsrsStability(),
                    card.fsrsDifficulty(),
                    previews,
                    card.minedContext(),
                    card.wordMasteryTier()));
        }
        return enriched;
    }

    /**
     * Formats a projected next-review interval concisely for rating button sublabels.
     *
     * @param now current UTC timestamp
     * @param dueAt projected due timestamp
     * @param intervalDays projected interval in whole days
     * @return concise human-readable label (for example {@code 10m}, {@code 4d}, {@code 1.5mo})
     */
    private String formatInterval(Instant now, Instant dueAt, int intervalDays) {
        if (intervalDays <= 0) {
            long mins = Math.max(1L, Duration.between(now, dueAt).toMinutes());
            if (mins < 60L) {
                return mins + "m";
            }
            long hours = Math.max(1L, Math.round(mins / 60.0));
            return hours + "h";
        }
        if (intervalDays < 30) {
            return intervalDays + "d";
        }
        if (intervalDays < 365) {
            double months = intervalDays / 30.0;
            return (months >= 10.0
                    ? String.format(Locale.ROOT, "%.0fmo", months)
                    : String.format(Locale.ROOT, "%.1fmo", months));
        }
        double years = intervalDays / 365.0;
        return String.format(Locale.ROOT, "%.1fy", years);
    }

    /**
     * Computes the active profile's logical study day boundaries using configured local timezone
     * offset and rollover hour. When both are {@code 0}, this matches exact UTC midnight boundaries.
     *
     * @param now current UTC timestamp
     * @param settings active profile SRS settings
     * @return logical day date and inclusive/exclusive UTC bounds
     */
    private StudyDayWindow computeStudyDayWindow(Instant now, UserSettingsRow settings) {
        int safeOffsetMinutes = Math.clamp(settings.timezoneOffsetMinutes(), -720, 840);
        int safeRolloverHour = Math.clamp(settings.rolloverHour(), 0, 6);
        ZoneOffset offset = ZoneOffset.ofTotalSeconds(safeOffsetMinutes * 60);
        ZonedDateTime shifted = now.atOffset(offset).toZonedDateTime().minusHours(safeRolloverHour);
        LocalDate logicalDate = shifted.toLocalDate();
        Instant startUtc = logicalDate.atTime(safeRolloverHour, 0).toInstant(offset);
        Instant endUtc = logicalDate.plusDays(1).atTime(safeRolloverHour, 0).toInstant(offset);
        return new StudyDayWindow(logicalDate, startUtc, endUtc);
    }

    /**
     * Parses a compact JSON array string of integer card IDs (for example {@code [12,34]}).
     *
     * @param raw JSON array string
     * @return parsed list of positive card IDs
     */
    private List<Long> parseSiblingIdArray(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        String trimmed = raw.trim();
        if (trimmed.startsWith("[")) {
            trimmed = trimmed.substring(1);
        }
        if (trimmed.endsWith("]")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        if (trimmed.isBlank()) {
            return List.of();
        }
        List<Long> ids = new ArrayList<>();
        for (String part : trimmed.split(",")) {
            String token = part.trim();
            if (!token.isEmpty()) {
                try {
                    long id = Long.parseLong(token);
                    if (id > 0L) {
                        ids.add(id);
                    }
                } catch (NumberFormatException ignored) {
                    // Ignore malformed tokens safely.
                }
            }
        }
        return ids;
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
                || "listening".equals(raw) || "speaking".equals(raw)
                || "cloze".equals(raw) || "tone_draw".equals(raw)) {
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
     * Normalizes the card management sort mode to a valid whitelist value.
     *
     * @param raw raw sort query parameter
     * @return normalized sort token or empty string for default ordering
     */
    private String normalizeManageSort(String raw) {
        if ("lapses".equals(raw) || "difficulty".equals(raw) || "due".equals(raw) || "alpha".equals(raw)) {
            return raw;
        }
        return "";
    }

    /**
     * Logical study day window derived from local timezone offset and rollover hour.
     *
     * @param logicalDate local study date label
     * @param startUtc inclusive UTC start instant
     * @param endUtc exclusive UTC end instant
     */
    private record StudyDayWindow(LocalDate logicalDate, Instant startUtc, Instant endUtc) {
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
