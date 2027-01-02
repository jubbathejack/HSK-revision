package com.hsk.app.srs;

import com.hsk.app.dictionary.DictionaryModels.PhraseDto;
import com.hsk.app.dictionary.DictionaryModels.ReadingDto;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;

/**
 * Immutable DTOs and request payloads for spaced-repetition flashcards, learner settings,
 * card status controls, unified word mastery, and card management.
 */
public final class SrsModels {

    /**
     * Prevents instantiation of DTO container class.
     */
    private SrsModels() {
        // Container class.
    }

    /**
     * Optional {@code 1T} mined sentence context snapshot attached to a flashcard facet.
     *
     * @param sentenceZh Chinese sentence text containing the target word
     * @param sentencePinyin optional tone-marked pinyin for the sentence
     * @param sentenceEn optional English translation for the sentence
     * @param audioClipKey optional offline audio clip key for the sentence
     * @param sourceTitle optional source label (for example {@code Offline Reader} or {@code i+1 Reading Feed})
     */
    public record MinedContextDto(
            @Size(max = 400) String sentenceZh,
            @Size(max = 500) String sentencePinyin,
            @Size(max = 500) String sentenceEn,
            @Size(max = 120) String audioClipKey,
            @Size(max = 120) String sourceTitle) {
    }

    /**
     * Request enrolling or updating the active facets for a single vocabulary word, optionally
     * attaching a {@code 1T} mined sentence context snapshot.
     *
     * @param entryId target HSK entry primary key
     * @param facets optional list of facet modes to enroll or activate (defaults to profile {@code defaultFacets})
     * @param replaceFacets when {@code true}, suspends any existing facets for the entry not in {@code facets}
     * @param minedContext optional {@code 1T} mined sentence context snapshot
     */
    public record WordEnrollRequest(
            @NotNull @Min(1) Long entryId,
            @Size(max = 10) List<@NotBlank @Pattern(regexp = "recognition|recall|handwriting|dictation|listening|speaking|cloze|tone_draw") String> facets,
            Boolean replaceFacets,
            @Valid MinedContextDto minedContext) {
    }

    /**
     * Request toggling a vocabulary word's {@code markedKnown} status for the active profile.
     *
     * @param known {@code true} to mark the word as known and suspend active facets; {@code false} to restore them
     */
    public record MarkKnownRequest(boolean known) {
    }

    /**
     * Lightweight per-facet scheduling snapshot belonging to a unified word record.
     *
     * @param cardId SRS card primary key
     * @param cardType facet card mode
     * @param state lifecycle state ({@code new}, {@code learning}, {@code relearning}, or {@code review})
     * @param intervalDays current interval in days
     * @param repetitions consecutive successful repetitions
     * @param lapses historical lapse count
     * @param suspended whether this facet card is suspended
     * @param buriedUntil optional logical date ({@code YYYY-MM-DD}) until which this facet is buried
     * @param dueAt ISO-8601 UTC timestamp when next due
     * @param fsrsStability optional persisted FSRS stability in days
     * @param fsrsDifficulty optional persisted FSRS difficulty
     * @param minedContext optional {@code 1T} mined sentence context attached to this facet
     */
    public record FacetCardSummaryDto(
            long cardId,
            String cardType,
            String state,
            int intervalDays,
            int repetitions,
            int lapses,
            boolean suspended,
            String buriedUntil,
            String dueAt,
            Double fsrsStability,
            Double fsrsDifficulty,
            MinedContextDto minedContext) {
    }

    /**
     * Unified word-level SRS status aggregating mastery tier, known flag, enabled facets, and
     * per-facet schedule summaries for a single HSK vocabulary entry.
     *
     * @param entryId HSK entry primary key
     * @param enrolled whether at least one facet card or {@code srs_words} record exists for the profile
     * @param masteryTier unified tier ({@code unseen}, {@code seen}, {@code learning}, {@code familiar},
     *                    {@code mastered}, or {@code burned})
     * @param markedKnown whether the learner explicitly marked this word as already known
     * @param enabledFacets ordered list of enabled facet names
     * @param facets per-facet schedule summaries
     * @param defaultFacets active profile's configured default facets for new words
     * @param burnedAt optional ISO-8601 UTC timestamp when the word reached {@code burned}
     */
    public record WordSrsStatusDto(
            long entryId,
            boolean enrolled,
            String masteryTier,
            boolean markedKnown,
            List<String> enabledFacets,
            List<FacetCardSummaryDto> facets,
            List<String> defaultFacets,
            String burnedAt) {
    }

    /**
     * Request enrolling a single HSK entry, an entire HSK level, or a custom word list into flashcards.
     *
     * @param entryId optional single HSK entry ID
     * @param level optional HSK level ({@code 1..9}) when bulk-enrolling a level
     * @param cardType card mode ({@code recognition}, {@code recall}, {@code handwriting}, {@code dictation},
     *                 {@code listening}, {@code speaking}, {@code cloze}, or {@code tone_draw})
     * @param listId optional custom word list ID when bulk-enrolling a saved list
     */
    public record EnrollRequest(
            Long entryId,
            @Min(1) @Max(9) Integer level,
            @Pattern(regexp = "recognition|recall|handwriting|dictation|listening|speaking|cloze|tone_draw") String cardType,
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
            @Pattern(regexp = "recognition|recall|handwriting|dictation|listening|speaking|cloze|tone_draw") String cardType) {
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
     *                 {@code listening}, {@code speaking}, {@code cloze}, or {@code tone_draw})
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
     * @param minedContext optional {@code 1T} mined sentence context snapshot attached to this card
     * @param wordMasteryTier unified word-level mastery tier ({@code seen}, {@code learning}, {@code familiar},
     *                        {@code mastered}, or {@code burned})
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
            Map<Integer, String> intervalPreviews,
            MinedContextDto minedContext,
            String wordMasteryTier) {

        /**
         * Backward-compatible constructor omitting {@code intervalPreviews}, {@code minedContext},
         * and {@code wordMasteryTier}.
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
                    fsrsStability, fsrsDifficulty, Map.of(), null, "seen");
        }

        /**
         * Backward-compatible constructor omitting {@code minedContext} and {@code wordMasteryTier}.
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
         * @param intervalPreviews predicted interval labels keyed by rating ({@code 1..4})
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
                Double fsrsDifficulty,
                Map<Integer, String> intervalPreviews) {
            this(cardId, entryId, cardType, state, intervalDays, easeFactor, repetitions, lapses,
                    simplified, hskLevel, readings, characters, phrases, leech, suspended, buriedUntil,
                    fsrsStability, fsrsDifficulty, intervalPreviews, null, "seen");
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
     * @param crossSkillNudged count of sibling cards nudged forward by a cross-skill boost
     * @param wordMasteryTier updated unified word-level mastery tier
     * @param buriedCardIds IDs of sibling cards newly buried by this review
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
            int siblingsBuried,
            int crossSkillNudged,
            String wordMasteryTier,
            List<Long> buriedCardIds) {

        /**
         * Backward-compatible constructor omitting {@code siblingsBuried}, {@code crossSkillNudged},
         * {@code wordMasteryTier}, and {@code buriedCardIds}.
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
                    nextDueAt, leech, fsrsStability, fsrsDifficulty, schedulerUsed, 0, 0, "seen", List.of());
        }

        /**
         * Backward-compatible constructor omitting {@code crossSkillNudged}, {@code wordMasteryTier},
         * and {@code buriedCardIds}.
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
         * @param siblingsBuried count of sibling cards buried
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
                String schedulerUsed,
                int siblingsBuried) {
            this(cardId, state, easeFactor, intervalDays, repetitions, lapses,
                    nextDueAt, leech, fsrsStability, fsrsDifficulty, schedulerUsed,
                    siblingsBuried, 0, "seen", List.of());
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
     * @param defaultFacets default facets enrolled for newly mined or added words
     * @param desiredRetention FSRS target recall retention probability ({@code 0.70..0.97})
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
            int timezoneOffsetMinutes,
            List<String> defaultFacets,
            double desiredRetention) {

        /**
         * Backward-compatible constructor defaulting {@code burySiblings} to {@code true}, rollover
         * fields to UTC midnight, {@code defaultFacets} to {@code ["recognition"]}, and
         * {@code desiredRetention} to {@code 0.90}.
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
                    reviewsDoneToday, newStudiedToday, suspendedCount, buriedCount, leechCount,
                    true, 0, 0, List.of("recognition"), 0.90);
        }

        /**
         * Backward-compatible constructor defaulting rollover, default facets, and desired retention.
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
                    reviewsDoneToday, newStudiedToday, suspendedCount, buriedCount, leechCount,
                    burySiblings, 0, 0, List.of("recognition"), 0.90);
        }

        /**
         * Backward-compatible constructor defaulting {@code defaultFacets} and {@code desiredRetention}.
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
         * @param rolloverHour local daily rollover hour ({@code 0..6})
         * @param timezoneOffsetMinutes client timezone offset in minutes ({@code -720..840})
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
                boolean burySiblings,
                int rolloverHour,
                int timezoneOffsetMinutes) {
            this(dailyNewLimit, dailyReviewLimit, preferredScheduler, leechThreshold,
                    reviewsDoneToday, newStudiedToday, suspendedCount, buriedCount, leechCount,
                    burySiblings, rolloverHour, timezoneOffsetMinutes, List.of("recognition"), 0.90);
        }
    }

    /**
     * Request updating the active profile's SRS daily caps, scheduler choice, leech threshold,
     * automatic sibling burying preference, daily study rollover configuration, default facets,
     * and FSRS target retention probability.
     *
     * @param dailyNewLimit daily cap for new cards ({@code 0..200})
     * @param dailyReviewLimit daily cap for reviews ({@code 1..500})
     * @param preferredScheduler scheduler identifier ({@code sm2} or {@code fsrs})
     * @param leechThreshold lapse threshold flagging leech cards ({@code 2..30})
     * @param burySiblings optional flag controlling automatic sibling burying (defaults to {@code true})
     * @param rolloverHour optional local daily rollover hour ({@code 0..6})
     * @param timezoneOffsetMinutes optional client timezone offset in minutes ({@code -720..840})
     * @param defaultFacets optional default facets enrolled for newly added words
     * @param desiredRetention optional FSRS target recall retention probability ({@code 0.70..0.97})
     */
    public record UpdateSrsSettingsRequest(
            @Min(0) @Max(200) int dailyNewLimit,
            @Min(1) @Max(500) int dailyReviewLimit,
            @NotNull @Pattern(regexp = "sm2|fsrs") String preferredScheduler,
            @Min(2) @Max(30) int leechThreshold,
            Boolean burySiblings,
            @Min(0) @Max(6) Integer rolloverHour,
            @Min(-720) @Max(840) Integer timezoneOffsetMinutes,
            @Size(max = 10) List<@NotBlank @Pattern(regexp = "recognition|recall|handwriting|dictation|listening|speaking|cloze|tone_draw") String> defaultFacets,
            @DecimalMin("0.70") @DecimalMax("0.97") Double desiredRetention) {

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
         * @param defaultFacets optional default facets list
         * @param desiredRetention optional FSRS desired retention probability
         */
        public UpdateSrsSettingsRequest {
            if (burySiblings == null) {
                burySiblings = Boolean.TRUE;
            }
        }

        /**
         * Backward-compatible constructor defaulting {@code burySiblings} to {@code true} and preserving
         * rollover, default facet, and retention defaults.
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
            this(dailyNewLimit, dailyReviewLimit, preferredScheduler, leechThreshold,
                    Boolean.TRUE, null, null, null, null);
        }

        /**
         * Backward-compatible constructor omitting rollover, default facets, and desired retention.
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
            this(dailyNewLimit, dailyReviewLimit, preferredScheduler, leechThreshold,
                    burySiblings, null, null, null, null);
        }

        /**
         * Backward-compatible constructor omitting default facets and desired retention.
         *
         * @param dailyNewLimit daily cap for new cards
         * @param dailyReviewLimit daily cap for reviews
         * @param preferredScheduler scheduler identifier
         * @param leechThreshold lapse threshold
         * @param burySiblings optional sibling burying preference
         * @param rolloverHour optional local daily rollover hour
         * @param timezoneOffsetMinutes optional client timezone offset in minutes
         */
        public UpdateSrsSettingsRequest(
                int dailyNewLimit,
                int dailyReviewLimit,
                String preferredScheduler,
                int leechThreshold,
                Boolean burySiblings,
                Integer rolloverHour,
                Integer timezoneOffsetMinutes) {
            this(dailyNewLimit, dailyReviewLimit, preferredScheduler, leechThreshold,
                    burySiblings, rolloverHour, timezoneOffsetMinutes, null, null);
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

    /**
     * Read-only off-schedule cram session payload returning hydrated cards without modifying SRS state.
     *
     * @param sourceLabel human-readable label identifying the lesson, word list, or HSK level
     * @param cardType requested cram card mode
     * @param totalReturned number of cram cards returned
     * @param cards hydrated flashcards (synthetic negative {@code cardId} when not enrolled)
     */
    public record CramSessionResponse(
            String sourceLabel,
            String cardType,
            int totalReturned,
            List<FlashcardItem> cards) {
    }
}
