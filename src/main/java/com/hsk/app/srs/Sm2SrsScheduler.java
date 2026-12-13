package com.hsk.app.srs;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.springframework.stereotype.Component;

/**
 * SM-2 spaced-repetition scheduler implementation supporting four review ratings
 * ({@code 1=Again, 2=Hard, 3=Good, 4=Easy}).
 */
@Component
public class Sm2SrsScheduler implements SrsScheduler {

    /**
     * Minimum ease factor floor preventing intervals from collapsing indefinitely.
     */
    private static final double MIN_EASE_FACTOR = 1.3;

    /**
     * Maximum ease factor cap preventing runaway intervals.
     */
    private static final double MAX_EASE_FACTOR = 3.0;

    /**
     * Threshold in days at which a card transitions from {@code learning} to {@code review}.
     */
    private static final int GRADUATION_INTERVAL_DAYS = 7;

    /**
     * Relearning delay in minutes when the learner rates a card {@code Again (1)}.
     */
    private static final long AGAIN_DELAY_MINUTES = 10L;

    /**
     * Constructs the SM-2 scheduler.
     */
    public Sm2SrsScheduler() {
        // Default constructor.
    }

    /**
     * Computes the updated SM-2 schedule for a flashcard review.
     *
     * @param current current scheduling parameters
     * @param rating learner grade ({@code 1..4})
     * @param now current UTC timestamp
     * @return next {@link CardSchedule}
     */
    @Override
    public CardSchedule schedule(CardSchedule current, int rating, Instant now) {
        int clampedRating = Math.clamp(rating, 1, 4);
        double ease = current.easeFactor();
        int reps = current.repetitions();
        int interval = current.intervalDays();
        int lapses = current.lapses();

        if (clampedRating == 1) {
            String nextState = "new".equals(current.state()) ? "learning" : "relearning";
            double nextEase = Math.max(MIN_EASE_FACTOR, ease - 0.20);
            return new CardSchedule(
                    nextState,
                    roundTwoDecimals(nextEase),
                    0,
                    0,
                    lapses + 1,
                    now.plus(AGAIN_DELAY_MINUTES, ChronoUnit.MINUTES));
        }

        int nextInterval;
        double nextEase = ease;
        if (clampedRating == 2) {
            nextInterval = reps == 0 ? 1 : Math.max(1, (int) Math.round(interval * 1.2));
            nextEase = Math.max(MIN_EASE_FACTOR, ease - 0.15);
        } else if (clampedRating == 3) {
            if (reps == 0) {
                nextInterval = 1;
            } else if (reps == 1) {
                nextInterval = 6;
            } else {
                nextInterval = Math.max(1, (int) Math.round(interval * ease));
            }
        } else {
            if (reps == 0) {
                nextInterval = 4;
            } else {
                nextInterval = Math.max(2, (int) Math.round(Math.max(1, interval) * ease * 1.3));
            }
            nextEase = Math.min(MAX_EASE_FACTOR, ease + 0.15);
        }

        int nextReps = reps + 1;
        String nextState = nextInterval >= GRADUATION_INTERVAL_DAYS ? "review" : "learning";
        Instant nextDue = now.plus(nextInterval, ChronoUnit.DAYS);

        return new CardSchedule(
                nextState,
                roundTwoDecimals(nextEase),
                nextInterval,
                nextReps,
                lapses,
                nextDue);
    }

    /**
     * Rounds a floating-point ease factor to two decimal places for clean storage.
     *
     * @param value raw ease factor
     * @return rounded value
     */
    private double roundTwoDecimals(double value) {
        return Math.round(value * 100.0) / 100.0;
    }
}
