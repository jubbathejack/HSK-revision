package com.hsk.app.srs;

import com.hsk.app.dictionary.DictionaryModels.PhraseDto;
import com.hsk.app.dictionary.DictionaryModels.ReadingDto;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;

/**
 * Immutable DTOs and request payloads for spaced-repetition flashcards, learner settings,
 * card status controls, and card management.
 */
public final class SrsModels {

    /**
     * Prevents instantiation of DTO container class.
     */
    private SrsModels() {
        // Container class.
    }

    /**
     * Request enrolling a single HSK entry, an entire HSK level, or a custom word list into flashcards.
     *
     * @param entryId optional single HSK entry ID
     * @param level optional HSK level ({@code 1..9}) when bulk-enrolling a level
     * @param cardType card mode ({@code recognition}, {@code recall}, {@code handwriting}, {@code dictation},
     *                 {@code listening}, or {@code speaking})
     * @param listId optional custom word list ID when bulk-enrolling a saved list
     */
    public record EnrollRequest(
            Long entryId,
            @Min(1) @Max(9) Integer level,
            @Pattern(regexp = "recognition|recall|handwriting|dictation|listening|speaking") String cardType,
            @Min(1) Long listId) {
    }

    /**
     * Request enrolling a batch of up to 100 HSK entry IDs into a single flashcard mode.
     *
     * @param entryIds non-empty list of HSK entry IDs to enroll
     * @param cardType optional card mode (defaults to {@code recognition} when omitted)
     */
    public record BatchEnrollRequest(
            @NotEmpty @Size(max = 100) List<@NotNull @Min(1) Long> entryIds,
            @Pattern(regexp = "recognition|recall|handwriting|dictation|listening|speaking") String cardType) {
    }

    /**
     * Summary returned after enrolling flashcards.
     *
     * @param enrolledCount number of new cards inserted
     * @param totalCardsForScope total cards now existing for the requested scope
     */
    public record EnrollResponse(int enrolledCount, long totalCardsForScope) {
    }

    /**
     * Hydrated flashcard item delivered to a study session.
     *
     * @param cardId SRS card ID
     * @param entryId linked HSK entry ID
     * @param cardType card mode ({@code recognition}, {@code recall}, {@code handwriting}, {@code dictation},
     *                 {@code listening}, or {@code speaking})
     * @param state current SRS state
     * @param intervalDays current scheduled interval in days
     * @param easeFactor current SM-2 ease factor
     * @param repetitions consecutive successful reviews
     * @param lapses historical lapse count
     * @param simplified simplified Chinese word
     * @param hskLevel HSK 3.0 level
     * @param readings word readings and definitions
     * @param characters single CJK characters within the word
     * @param phrases up to two example phrases
     * @param leech whether the card has reached the active profile's leech threshold
     * @param suspended whether the card is currently suspended
     * @param buriedUntil optional UTC date ({@code YYYY-MM-DD}) until which the card is buried
     * @param fsrsStability optional persisted FSRS memory stability in days
     * @param fsrsDifficulty optional persisted FSRS difficulty in {@code [1.0, 10.0]}
     * @param intervalPreviews predicted interval labels keyed by rating ({@code 1..4})
     */
    public record FlashcardItem(
            long cardId,
            long entryId,
            String cardType,
            String state,
            int intervalDays,
            double easeFactor,
            int repetitions,
            int lapses,
            String simplified,
            int hskLevel,
            List<ReadingDto> readings,
            List<String> characters,
            List<PhraseDto> phrases,
            boolean leech,
            boolean suspended,
            String buriedUntil,
            Double fsrsStability,
            Double fsrsDifficulty,
            Map<Integer, String> intervalPreviews) {

        /**
         * Backward-compatible constructor omitting {@code intervalPreviews}.
         *
         * @param cardId SRS card ID
         * @param entryId linked HSK entry ID
         * @param cardType card mode
         * @param state current SRS state
         * @param intervalDays current scheduled interval in days
         * @param easeFactor current SM-2 ease factor
         * @param repetitions consecutive successful reviews
         * @param lapses historical lapse count
         * @param simplified simplified Chinese word
         * @param hskLevel HSK 3.0 level
         * @param readings word readings and definitions
         * @param characters single CJK characters within the word
         * @param phrases up to two example phrases
         * @param leech whether the card has reached the active profile's leech threshold
         * @param suspended whether the card is currently suspended
         * @param buriedUntil optional UTC date until which the card is buried
         * @param fsrsStability optional persisted FSRS memory stability in days
         * @param fsrsDifficulty optional persisted FSRS difficulty
         */
        public FlashcardItem(
                long cardId,
                long entryId,
                String cardType,
                String state,
                int intervalDays,
                double easeFactor,
                int repetitions,
                int lapses,
                String simplified,
                int hskLevel,
                List<ReadingDto> readings,
                List<String> characters,
                List<PhraseDto> phrases,
                boolean leech,
                boolean suspended,
                String buriedUntil,
                Double fsrsStability,
                Double fsrsDifficulty) {
            this(cardId, entryId, cardType, state, intervalDays, easeFactor, repetitions, lapses,
                    simplified, hskLevel, readings, characters, phrases, leech, suspended, buriedUntil,
                    fsrsStability, fsrsDifficulty, Map.of());
        }
    }

    /**
     * Queue counts, daily budget telemetry, and cards returned when starting or refreshing a flashcard session.
     *
     * @param dueNowCount total active cards currently due across the filter
     * @param newAvailableCount total active unseen {@code new} cards across the filter
     * @param totalEnrolledCount total cards enrolled across the filter
     * @param cards cards queued for the current session
     * @param activeScheduler active scheduling algorithm ({@code sm2} or {@code fsrs})
     * @param leechCount total cards reaching the leech threshold in the current scope
     * @param suspendedCount total suspended cards in the current scope
     * @param buriedCount total currently buried cards in the current scope
     * @param dailyNewLimit configured daily new-card cap
     * @param dailyReviewLimit configured daily review cap
     * @param reviewsDoneToday total reviews logged today (UTC) for the active profile
     * @param newStudiedToday distinct new cards first studied today (UTC) for the active profile
     */
    public record StudySessionResponse(
            long dueNowCount,
            long newAvailableCount,
            long totalEnrolledCount,
            List<FlashcardItem> cards,
            String activeScheduler,
            long leechCount,
            long suspendedCount,
            long buriedCount,
            int dailyNewLimit,
            int dailyReviewLimit,
            long reviewsDoneToday,
            long newStudiedToday) {
    }

    /**
     * Request submitting a learner review rating for a flashcard.
     *
     * @param cardId SRS card ID
     * @param rating rating score ({@code 1=Again, 2=Hard, 3=Good, 4=Easy})
     * @param responseTimeMs optional client response duration in milliseconds
     */
    public record ReviewRequest(
            @Min(1) long cardId,
            @Min(1) @Max(4) int rating,
            @Min(0) @Max(600000) long responseTimeMs) {
    }

    /**
     * Updated scheduling snapshot returned after recording a flashcard review.
     *
     * @param cardId SRS card ID
     * @param state updated lifecycle state
     * @param easeFactor updated ease factor
     * @param intervalDays updated interval in days
     * @param repetitions updated consecutive repetitions
     * @param lapses updated lapse count
     * @param nextDueAt ISO-8601 UTC timestamp of next review
     * @param leech whether the updated lapse count meets or exceeds the leech threshold
     * @param fsrsStability persisted FSRS stability in days when scheduled by FSRS, or {@code null}
     * @param fsrsDifficulty persisted FSRS difficulty when scheduled by FSRS, or {@code null}
     * @param schedulerUsed scheduling engine applied for this review ({@code sm2} or {@code fsrs})
     * @param siblingsBuried count of sibling cards for the same entry buried until tomorrow UTC
     */
    public record ReviewResponse(
            long cardId,
            String state,
            double easeFactor,
            int intervalDays,
            int repetitions,
            int lapses,
            String nextDueAt,
            boolean leech,
            Double fsrsStability,
            Double fsrsDifficulty,
            String schedulerUsed,
            int siblingsBuried) {

        /**
         * Backward-compatible constructor omitting {@code siblingsBuried}.
         *
         * @param cardId SRS card ID
         * @param state updated lifecycle state
         * @param easeFactor updated ease factor
         * @param intervalDays updated interval in days
         * @param repetitions updated consecutive repetitions
         * @param lapses updated lapse count
         * @param nextDueAt ISO-8601 UTC timestamp of next review
         * @param leech whether the updated lapse count meets or exceeds the leech threshold
         * @param fsrsStability persisted FSRS stability in days, or {@code null}
         * @param fsrsDifficulty persisted FSRS difficulty, or {@code null}
         * @param schedulerUsed scheduling engine applied
         */
        public ReviewResponse(
                long cardId,
                String state,
                double easeFactor,
                int intervalDays,
                int repetitions,
                int lapses,
                String nextDueAt,
                boolean leech,
                Double fsrsStability,
                Double fsrsDifficulty,
                String schedulerUsed) {
            this(cardId, state, easeFactor, intervalDays, repetitions, lapses,
                    nextDueAt, leech, fsrsStability, fsrsDifficulty, schedulerUsed, 0);
        }
    }

    /**
     * Persisted SRS preferences combined with live daily usage and card status counters.
     *
     * @param dailyNewLimit daily cap for introducing new cards ({@code 0..200})
     * @param dailyReviewLimit daily cap for due review cards ({@code 1..500})
     * @param preferredScheduler selected scheduler ({@code sm2} or {@code fsrs})
     * @param leechThreshold lapse count threshold flagging a card as a leech ({@code 2..30})
     * @param reviewsDoneToday total reviews completed today (UTC) for the active profile
     * @param newStudiedToday distinct cards reviewed for the first time today (UTC)
     * @param suspendedCount total suspended cards for the active profile
     * @param buriedCount total currently buried cards for the active profile
     * @param leechCount total cards meeting or exceeding the leech threshold for the active profile
     * @param burySiblings whether reviewing a card automatically buries its sibling modes until tomorrow UTC
     * @param rolloverHour local daily rollover hour ({@code 0..6})
     * @param timezoneOffsetMinutes client timezone offset in minutes ({@code -720..840})
     */
    public record SrsSettingsDto(
            int dailyNewLimit,
            int dailyReviewLimit,
            String preferredScheduler,
            int leechThreshold,
            long reviewsDoneToday,
            long newStudiedToday,
            long suspendedCount,
            long buriedCount,
            long leechCount,
            boolean burySiblings,
            int rolloverHour,
            int timezoneOffsetMinutes) {

        /**
         * Backward-compatible constructor defaulting {@code burySiblings} to {@code true} and rollover
         * fields to UTC midnight.
         *
         * @param dailyNewLimit daily cap for new cards
         * @param dailyReviewLimit daily cap for review cards
         * @param preferredScheduler selected scheduler
         * @param leechThreshold lapse threshold
         * @param reviewsDoneToday total reviews completed today
         * @param newStudiedToday distinct cards first reviewed today
         * @param suspendedCount total suspended cards
         * @param buriedCount total buried cards
         * @param leechCount total leech cards
         */
        public SrsSettingsDto(
                int dailyNewLimit,
                int dailyReviewLimit,
                String preferredScheduler,
                int leechThreshold,
                long reviewsDoneToday,
                long newStudiedToday,
                long suspendedCount,
                long buriedCount,
                long leechCount) {
            this(dailyNewLimit, dailyReviewLimit, preferredScheduler, leechThreshold,
                    reviewsDoneToday, newStudiedToday, suspendedCount, buriedCount, leechCount, true, 0, 0);
        }

        /**
         * Backward-compatible constructor defaulting rollover fields to UTC midnight.
         *
         * @param dailyNewLimit daily cap for new cards
         * @param dailyReviewLimit daily cap for review cards
         * @param preferredScheduler selected scheduler
         * @param leechThreshold lapse threshold
         * @param reviewsDoneToday total reviews completed today
         * @param newStudiedToday distinct cards first reviewed today
         * @param suspendedCount total suspended cards
         * @param buriedCount total buried cards
         * @param leechCount total leech cards
         * @param burySiblings whether reviewing a card automatically buries its sibling modes
         */
        public SrsSettingsDto(
                int dailyNewLimit,
                int dailyReviewLimit,
                String preferredScheduler,
                int leechThreshold,
                long reviewsDoneToday,
                long newStudiedToday,
                long suspendedCount,
                long buriedCount,
                long leechCount,
                boolean burySiblings) {
            this(dailyNewLimit, dailyReviewLimit, preferredScheduler, leechThreshold,
                    reviewsDoneToday, newStudiedToday, suspendedCount, buriedCount, leechCount, burySiblings, 0, 0);
        }
    }

    /**
     * Request updating the active profile's SRS daily caps, scheduler choice, leech threshold,
     * automatic sibling burying preference, and daily study rollover configuration.
     *
     * @param dailyNewLimit daily cap for new cards ({@code 0..200})
     * @param dailyReviewLimit daily cap for reviews ({@code 1..500})
     * @param preferredScheduler scheduler identifier ({@code sm2} or {@code fsrs})
     * @param leechThreshold lapse threshold flagging leech cards ({@code 2..30})
     * @param burySiblings optional flag controlling automatic sibling burying (defaults to {@code true})
     * @param rolloverHour optional local daily rollover hour ({@code 0..6})
     * @param timezoneOffsetMinutes optional client timezone offset in minutes ({@code -720..840})
     */
    public record UpdateSrsSettingsRequest(
            @Min(0) @Max(200) int dailyNewLimit,
            @Min(1) @Max(500) int dailyReviewLimit,
            @NotNull @Pattern(regexp = "sm2|fsrs") String preferredScheduler,
            @Min(2) @Max(30) int leechThreshold,
            Boolean burySiblings,
            @Min(0) @Max(6) Integer rolloverHour,
            @Min(-720) @Max(840) Integer timezoneOffsetMinutes) {

        /**
         * Compact constructor defaulting omitted {@code burySiblings} to {@code true}.
         *
         * @param dailyNewLimit daily cap for new cards
         * @param dailyReviewLimit daily cap for reviews
         * @param preferredScheduler scheduler identifier
         * @param leechThreshold lapse threshold
         * @param burySiblings optional sibling burying preference
         * @param rolloverHour optional local daily rollover hour
         * @param timezoneOffsetMinutes optional client timezone offset in minutes
         */
        public UpdateSrsSettingsRequest {
            if (burySiblings == null) {
                burySiblings = Boolean.TRUE;
            }
        }

        /**
         * Backward-compatible constructor defaulting {@code burySiblings} to {@code true} and preserving
         * rollover defaults.
         *
         * @param dailyNewLimit daily cap for new cards
         * @param dailyReviewLimit daily cap for reviews
         * @param preferredScheduler scheduler identifier
         * @param leechThreshold lapse threshold
         */
        public UpdateSrsSettingsRequest(
                int dailyNewLimit,
                int dailyReviewLimit,
                String preferredScheduler,
                int leechThreshold) {
            this(dailyNewLimit, dailyReviewLimit, preferredScheduler, leechThreshold, Boolean.TRUE, null, null);
        }

        /**
         * Backward-compatible constructor omitting rollover configuration.
         *
         * @param dailyNewLimit daily cap for new cards
         * @param dailyReviewLimit daily cap for reviews
         * @param preferredScheduler scheduler identifier
         * @param leechThreshold lapse threshold
         * @param burySiblings optional sibling burying preference
         */
        public UpdateSrsSettingsRequest(
                int dailyNewLimit,
                int dailyReviewLimit,
                String preferredScheduler,
                int leechThreshold,
                Boolean burySiblings) {
            this(dailyNewLimit, dailyReviewLimit, preferredScheduler, leechThreshold, burySiblings, null, null);
        }
    }

    /**
     * Snapshot returned after undoing the active profile's most recent flashcard review.
     *
     * @param cardId restored SRS card ID
     * @param state restored lifecycle state
     * @param intervalDays restored interval in days
     * @param repetitions restored repetition count
     * @param lapses restored lapse count
     * @param siblingsUnburied count of sibling cards unburied as part of the undo
     */
    public record UndoReviewResponse(
            long cardId,
            String state,
            int intervalDays,
            int repetitions,
            int lapses,
            int siblingsUnburied) {
    }

    /**
     * Request updating a card's suspended state.
     *
     * @param suspended {@code true} to suspend the card, {@code false} to unsuspend it
     */
    public record SuspendCardRequest(boolean suspended) {
    }

    /**
     * Updated status flags returned after burying, unburying, or suspending a card.
     *
     * @param cardId SRS card ID
     * @param suspended whether the card is currently suspended
     * @param buriedUntil optional UTC date ({@code YYYY-MM-DD}) until which the card is buried
     * @param leech whether the card currently meets the active profile's leech threshold
     */
    public record CardStatusResponse(
            long cardId,
            boolean suspended,
            String buriedUntil,
            boolean leech) {
    }

    /**
     * Lightweight SRS card view returned by the card management browser.
     *
     * @param cardId SRS card ID
     * @param entryId linked HSK entry ID
     * @param simplified simplified Chinese word
     * @param hskLevel HSK 3.0 level
     * @param primaryPinyin primary tone-marked pinyin
     * @param primaryDefinition primary concise English definition
     * @param cardType card mode
     * @param state lifecycle state
     * @param intervalDays current scheduled interval in days
     * @param easeFactor current ease factor
     * @param repetitions consecutive successful review count
     * @param lapses historical lapse count
     * @param leech whether the card meets or exceeds the active profile's leech threshold
     * @param suspended whether the card is suspended
     * @param buriedUntil optional UTC date ({@code YYYY-MM-DD}) until which the card is buried
     * @param fsrsStability optional persisted FSRS stability in days
     * @param fsrsDifficulty optional persisted FSRS difficulty
     * @param dueAt ISO-8601 UTC timestamp when next due
     * @param lastReviewedAt optional ISO-8601 UTC timestamp of last review
     */
    public record ManagedCardDto(
            long cardId,
            long entryId,
            String simplified,
            int hskLevel,
            String primaryPinyin,
            String primaryDefinition,
            String cardType,
            String state,
            int intervalDays,
            double easeFactor,
            int repetitions,
            int lapses,
            boolean leech,
            boolean suspended,
            String buriedUntil,
            Double fsrsStability,
            Double fsrsDifficulty,
            String dueAt,
            String lastReviewedAt) {
    }

    /**
     * Paginated list of SRS cards for the card management modal.
     *
     * @param total total matching cards before pagination
     * @param leechThreshold active leech threshold applied for leech flags
     * @param cards page of managed cards
     */
    public record CardManageListResponse(
            long total,
            int leechThreshold,
            List<ManagedCardDto> cards) {
    }
}
