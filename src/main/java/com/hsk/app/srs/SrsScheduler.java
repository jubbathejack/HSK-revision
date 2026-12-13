package com.hsk.app.srs;

import java.time.Instant;

/**
 * Strategy interface for spaced-repetition flashcard scheduling algorithms.
 */
public interface SrsScheduler {

    /**
     * Computes the next card scheduling state given the current state and learner review rating.
     *
     * @param current current card scheduling state
     * @param rating learner rating ({@code 1=Again, 2=Hard, 3=Good, 4=Easy})
     * @param now current UTC timestamp
     * @return updated card scheduling state
     */
    CardSchedule schedule(CardSchedule current, int rating, Instant now);

    /**
     * Immutable snapshot of an SRS card's scheduling parameters.
     *
     * @param state card lifecycle state ({@code new}, {@code learning}, {@code review}, {@code relearning})
     * @param easeFactor SM-2 ease multiplier
     * @param intervalDays scheduled interval in days
     * @param repetitions consecutive successful review count
     * @param lapses total lapse count
     * @param dueAt next scheduled due timestamp
     */
    record CardSchedule(
            String state,
            double easeFactor,
            int intervalDays,
            int repetitions,
            int lapses,
            Instant dueAt) {
    }
}
