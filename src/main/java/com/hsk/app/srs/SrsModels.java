package com.hsk.app.srs;

import com.hsk.app.dictionary.DictionaryModels.PhraseDto;
import com.hsk.app.dictionary.DictionaryModels.ReadingDto;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import java.util.List;

/**
 * Immutable DTOs and request payloads for spaced-repetition flashcards.
 */
public final class SrsModels {

    /**
     * Prevents instantiation of DTO container class.
     */
    private SrsModels() {
        // Container class.
    }

    /**
     * Request enrolling either a single HSK entry or an entire HSK level into flashcards.
     *
     * @param entryId optional single HSK entry ID
     * @param level optional HSK level ({@code 1..9}) when bulk-enrolling a level
     * @param cardType card mode ({@code recognition}, {@code recall}, {@code handwriting}, {@code dictation},
     *                 {@code listening}, or {@code speaking})
     */
    public record EnrollRequest(
            Long entryId,
            @Min(1) @Max(9) Integer level,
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
            List<PhraseDto> phrases) {
    }

    /**
     * Queue counts and cards returned when starting or refreshing a flashcard session.
     *
     * @param dueNowCount total cards currently due across the filter
     * @param newAvailableCount total unseen {@code new} cards across the filter
     * @param totalEnrolledCount total cards enrolled across the filter
     * @param cards cards queued for the current session
     */
    public record StudySessionResponse(
            long dueNowCount,
            long newAvailableCount,
            long totalEnrolledCount,
            List<FlashcardItem> cards) {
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
     */
    public record ReviewResponse(
            long cardId,
            String state,
            double easeFactor,
            int intervalDays,
            int repetitions,
            int lapses,
            String nextDueAt) {
    }
}
