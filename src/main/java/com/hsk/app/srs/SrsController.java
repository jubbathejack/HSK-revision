package com.hsk.app.srs;

import com.hsk.app.srs.SrsModels.BatchEnrollRequest;
import com.hsk.app.srs.SrsModels.CardManageListResponse;
import com.hsk.app.srs.SrsModels.CardStatusResponse;
import com.hsk.app.srs.SrsModels.EnrollRequest;
import com.hsk.app.srs.SrsModels.EnrollResponse;
import com.hsk.app.srs.SrsModels.MarkKnownRequest;
import com.hsk.app.srs.SrsModels.ReviewRequest;
import com.hsk.app.srs.SrsModels.ReviewResponse;
import com.hsk.app.srs.SrsModels.SrsSettingsDto;
import com.hsk.app.srs.SrsModels.StudySessionResponse;
import com.hsk.app.srs.SrsModels.SuspendCardRequest;
import com.hsk.app.srs.SrsModels.UpdateSrsSettingsRequest;
import com.hsk.app.srs.SrsModels.WordEnrollRequest;
import com.hsk.app.srs.SrsModels.WordSrsStatusDto;
import com.hsk.app.srs.SrsService.SrsNotFoundException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST endpoints for spaced-repetition flashcard enrollment, unified word mastery and facet
 * toggling, learner SRS settings, study queue retrieval, SM-2/FSRS review grading, bury/suspend
 * controls, and card management.
 */
@RestController
@RequestMapping("/api/flashcards")
@Validated
public class SrsController {

    /**
     * Service coordinating flashcard decks, settings, and spaced-repetition scheduling.
     */
    private final SrsService srsService;

    /**
     * Constructs the flashcard controller.
     *
     * @param srsService SRS service bean
     */
    public SrsController(SrsService srsService) {
        this.srsService = srsService;
    }

    /**
     * Returns the active profile's SRS settings and live daily progress/status counts.
     *
     * @return settings and live counts DTO
     */
    @GetMapping("/settings")
    public SrsSettingsDto getSettings() {
        return srsService.getSettings();
    }

    /**
     * Updates the active profile's SRS daily caps, scheduler algorithm, leech threshold,
     * default facets, and desired retention probability.
     *
     * @param request validated settings payload
     * @return persisted settings and live counts DTO
     */
    @PutMapping("/settings")
    public SrsSettingsDto updateSettings(@Valid @RequestBody UpdateSrsSettingsRequest request) {
        return srsService.updateSettings(request);
    }

    /**
     * Returns unified word-level mastery status and per-facet schedule summaries for an HSK entry.
     *
     * @param entryId HSK entry primary key
     * @return unified word SRS status or HTTP 404 if the entry does not exist
     */
    @GetMapping("/words/{entryId}")
    public ResponseEntity<WordSrsStatusDto> getWordStatus(@PathVariable @Min(1) long entryId) {
        return srsService.getWordStatus(entryId)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /**
     * Enrolls or updates a word's active SRS facets and optionally attaches a {@code 1T} mined
     * sentence context snapshot.
     *
     * @param request validated unified word enrollment payload
     * @return updated unified word SRS status
     */
    @PostMapping("/words/enroll")
    public WordSrsStatusDto enrollWord(@Valid @RequestBody WordEnrollRequest request) {
        return srsService.enrollWord(request);
    }

    /**
     * Marks a vocabulary word as already known (suspending its active facets) or unmarks it to
     * restore SRS study.
     *
     * @param entryId HSK entry primary key
     * @param request known-status toggle payload
     * @return updated unified word SRS status or HTTP 404 if the entry does not exist
     */
    @PostMapping("/words/{entryId}/known")
    public ResponseEntity<WordSrsStatusDto> markWordKnown(
            @PathVariable @Min(1) long entryId,
            @Valid @RequestBody MarkKnownRequest request) {
        return srsService.setWordKnown(entryId, request.known())
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /**
     * Enrolls a single vocabulary entry, a custom word list, or an entire HSK level into
     * spaced-repetition flashcards.
     *
     * @param request enrollment payload
     * @return enrollment count summary
     */
    @PostMapping("/enroll")
    public EnrollResponse enroll(@Valid @RequestBody EnrollRequest request) {
        return srsService.enroll(request);
    }

    /**
     * Enrolls a batch of up to 100 vocabulary entries into a single flashcard mode.
     *
     * @param request batch enrollment payload
     * @return enrollment count summary
     */
    @PostMapping("/enroll-batch")
    public EnrollResponse enrollBatch(@Valid @RequestBody BatchEnrollRequest request) {
        return srsService.enrollBatch(request);
    }

    /**
     * Returns due and new flashcards for an active study session, honoring daily settings caps when
     * {@code dueLimit}/{@code newLimit} are omitted and always excluding suspended or buried cards.
     * This endpoint is strictly read-only and never auto-enrolls cards.
     *
     * @param level HSK level filter ({@code 0} for all levels 1–9)
     * @param cardType card mode filter ({@code all}, {@code recognition}, {@code recall}, {@code handwriting},
     *                 {@code dictation}, {@code listening}, {@code speaking}, {@code cloze}, or {@code tone_draw})
     * @param dueLimit optional explicit maximum due cards to return
     * @param newLimit optional explicit maximum new cards to return
     * @param listId optional custom word list ID filter
     * @param leechesOnly whether to restrict the session to active leech cards
     * @return session queue, deck statistics, and daily budget telemetry
     */
    @GetMapping("/session")
    public StudySessionResponse getSession(
            @RequestParam(defaultValue = "0") @Min(0) @Max(9) int level,
            @RequestParam(defaultValue = "all") @Size(max = 20) String cardType,
            @RequestParam(required = false) @Min(0) @Max(500) Integer dueLimit,
            @RequestParam(required = false) @Min(0) @Max(200) Integer newLimit,
            @RequestParam(required = false) @Min(1) Long listId,
            @RequestParam(defaultValue = "false") boolean leechesOnly) {
        return srsService.getStudySession(level, cardType, dueLimit, newLimit, listId, leechesOnly);
    }

    /**
     * Returns hydrated cards for an off-schedule read-only Cram Mode session without mutating SRS
     * schedules, enrollment, or review logs.
     *
     * @param level optional HSK level filter ({@code 0} for all levels, or {@code 1..7})
     * @param lessonId optional lesson primary key scope
     * @param listId optional custom word list primary key scope
     * @param cardType requested cram card mode (default {@code recognition})
     * @param limit maximum number of cards to return ({@code 1..100}, default {@code 25})
     * @return read-only cram session payload
     */
    @GetMapping("/cram")
    public SrsModels.CramSessionResponse getCramSession(
            @RequestParam(defaultValue = "0") @Min(0) @Max(9) int level,
            @RequestParam(required = false) @Min(1) Long lessonId,
            @RequestParam(required = false) @Min(1) Long listId,
            @RequestParam(defaultValue = "recognition") @Size(max = 20) String cardType,
            @RequestParam(defaultValue = "25") @Min(1) @Max(100) Integer limit) {
        return srsService.getCramSession(level, lessonId, listId, cardType, limit);
    }

    /**
     * Grades a flashcard review using the active profile's preferred scheduler ({@code sm2} or
     * {@code fsrs}) and schedules its next due timestamp.
     *
     * @param request review rating payload
     * @return updated card schedule or HTTP 404 if card ID does not exist in active profile
     */
    @PostMapping("/review")
    public ResponseEntity<ReviewResponse> review(@Valid @RequestBody ReviewRequest request) {
        return srsService.recordReview(request)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /**
     * Undoes the active profile's most recent flashcard review, restoring its previous schedule,
     * removing the review log entry, and unburying siblings buried by that review.
     *
     * @return restored card summary or HTTP 404 when no undo snapshot is available
     */
    @PostMapping("/review/undo")
    public ResponseEntity<SrsModels.UndoReviewResponse> undoLastReview() {
        return srsService.undoLastReview()
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /**
     * Buries a card until tomorrow (logical study day) so it is skipped for the rest of today's sessions.
     *
     * @param cardId card primary key
     * @return updated card status or HTTP 404 if card ID does not exist in active profile
     */
    @PostMapping("/cards/{cardId}/bury")
    public ResponseEntity<CardStatusResponse> buryCard(@PathVariable @Min(1) long cardId) {
        return srsService.buryCard(cardId)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /**
     * Clears any active bury date on a card so it returns to active study sessions immediately.
     *
     * @param cardId card primary key
     * @return updated card status or HTTP 404 if card ID does not exist in active profile
     */
    @PostMapping("/cards/{cardId}/unbury")
    public ResponseEntity<CardStatusResponse> unburyCard(@PathVariable @Min(1) long cardId) {
        return srsService.unburyCard(cardId)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /**
     * Clears any active bury date on a card via HTTP DELETE.
     *
     * @param cardId card primary key
     * @return updated card status or HTTP 404 if card ID does not exist in active profile
     */
    @DeleteMapping("/cards/{cardId}/bury")
    public ResponseEntity<CardStatusResponse> clearCardBury(@PathVariable @Min(1) long cardId) {
        return srsService.unburyCard(cardId)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /**
     * Suspends or unsuspends a card for the active profile.
     *
     * @param cardId card primary key
     * @param request suspend state toggle payload
     * @return updated card status or HTTP 404 if card ID does not exist in active profile
     */
    @PostMapping("/cards/{cardId}/suspend")
    public ResponseEntity<CardStatusResponse> suspendCard(
            @PathVariable @Min(1) long cardId,
            @Valid @RequestBody SuspendCardRequest request) {
        return srsService.suspendCard(cardId, request.suspended())
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /**
     * Lists enrolled flashcards filtered by management category ({@code all}, {@code leeches},
     * {@code suspended}, or {@code buried}), optional keyword query, and sort mode.
     *
     * @param filter category filter
     * @param level HSK level filter ({@code 0} for all)
     * @param q optional keyword query matching simplified Hanzi, pinyin, or definition
     * @param sort optional sort mode ({@code lapses}, {@code difficulty}, {@code due}, or {@code alpha})
     * @param limit page size ({@code 1..200})
     * @param offset zero-based pagination offset
     * @return paginated managed cards response
     */
    @GetMapping("/manage")
    public CardManageListResponse manageCards(
            @RequestParam(defaultValue = "all") @Size(max = 20) String filter,
            @RequestParam(defaultValue = "0") @Min(0) @Max(9) int level,
            @RequestParam(defaultValue = "") @Size(max = 100) String q,
            @RequestParam(defaultValue = "") @Size(max = 20) String sort,
            @RequestParam(defaultValue = "50") @Min(1) @Max(200) int limit,
            @RequestParam(defaultValue = "0") @Min(0) int offset) {
        return srsService.listManagedCards(filter, level, q, sort, limit, offset);
    }

    /**
     * Maps missing SRS scope resources (such as unknown word lists) to HTTP 404 JSON errors.
     *
     * @param ex not-found exception
     * @return HTTP 404 error payload
     */
    @ExceptionHandler(SrsNotFoundException.class)
    public ResponseEntity<Map<String, String>> handleNotFound(SrsNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", ex.getMessage()));
    }
}
