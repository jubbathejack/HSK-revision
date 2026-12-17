package com.hsk.app.srs;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Deterministic, offline FSRS-5 spaced-repetition scheduler supporting four learner review ratings
 * ({@code 1=Again, 2=Hard, 3=Good, 4=Easy}).
 *
 * <p>Implements the power-law forgetting curve {@code R(t, S) = (1 + FACTOR * t / S)^DECAY},
 * bounded card difficulty in {@code [1.0, 10.0]}, short-term same-day stability transitions,
 * post-lapse stability reduction, and an adapter to {@link SrsScheduler.CardSchedule}.
 */
public class FsrsScheduler implements SrsScheduler {

    /**
     * Default FSRS-5 model weights (19 parameters).
     */
    public static final double[] DEFAULT_WEIGHTS = {
        0.40255,   // w[0]: initial stability for Again (1)
        1.18385,   // w[1]: initial stability for Hard (2)
        3.173,     // w[2]: initial stability for Good (3)
        15.69105,  // w[3]: initial stability for Easy (4)
        7.1949,    // w[4]: initial difficulty baseline
        0.5345,    // w[5]: initial difficulty exponential slope
        1.4604,    // w[6]: difficulty delta per rating step
        0.0046,    // w[7]: difficulty mean reversion weight
        1.54575,   // w[8]: recall stability exponential base
        0.1192,    // w[9]: recall stability S^-w[9] decay exponent
        1.01925,   // w[10]: recall stability retrievability multiplier
        1.9395,    // w[11]: forget stability base multiplier
        0.11,      // w[12]: forget stability D^-w[12] exponent
        0.29605,   // w[13]: forget stability ((S + 1)^w[13] - 1) exponent
        2.2698,    // w[14]: forget stability exp((1 - R) * w[14]) multiplier
        0.2315,    // w[15]: Hard rating stability penalty
        2.9898,    // w[16]: Easy rating stability bonus
        0.51655,   // w[17]: short-term stability scale
        0.6621     // w[18]: short-term stability rating offset
    };

    /**
     * Expected parameter count for FSRS-5 weight arrays.
     */
    public static final int WEIGHT_COUNT = 19;

    /**
     * Default target retention probability ({@code 0.90}).
     */
    public static final double DEFAULT_DESIRED_RETENTION = 0.90;

    /**
     * Default maximum review interval cap in days (100 years).
     */
    public static final int DEFAULT_MAXIMUM_INTERVAL_DAYS = 36500;

    /**
     * Minimum allowed card difficulty.
     */
    public static final double MIN_DIFFICULTY = 1.0;

    /**
     * Maximum allowed card difficulty.
     */
    public static final double MAX_DIFFICULTY = 10.0;

    /**
     * Minimum allowed memory stability in days.
     */
    public static final double MIN_STABILITY = 0.1;

    /**
     * Power-law forgetting curve decay exponent ({@code -0.5}).
     */
    public static final double DECAY = -0.5;

    /**
     * Power-law forgetting curve scaling factor ({@code 19 / 81}), calibrated so
     * {@code R(S, S) = 0.90}.
     */
    public static final double FACTOR = 19.0 / 81.0;

    /**
     * Relearning delay in minutes when a learner rates a card {@code Again (1)}.
     */
    private static final long AGAIN_DELAY_MINUTES = 10L;

    /**
     * Number of seconds in a standard 24-hour day.
     */
    private static final double SECONDS_PER_DAY = 86400.0;

    /**
     * Minimum SM-2 ease factor used when adapting to and from {@link CardSchedule}.
     */
    private static final double MIN_EASE_FACTOR = 1.3;

    /**
     * Maximum SM-2 ease factor used when adapting to and from {@link CardSchedule}.
     */
    private static final double MAX_EASE_FACTOR = 3.0;

    /**
     * Defensive copy of the active FSRS-5 parameter weights.
     */
    private final double[] weights;

    /**
     * Target retention probability in {@code (0.5, 1.0)}.
     */
    private final double desiredRetention;

    /**
     * Maximum scheduled review interval in days.
     */
    private final int maximumIntervalDays;

    /**
     * Constructs an FSRS-5 scheduler using {@link #DEFAULT_WEIGHTS},
     * {@link #DEFAULT_DESIRED_RETENTION}, and {@link #DEFAULT_MAXIMUM_INTERVAL_DAYS}.
     */
    public FsrsScheduler() {
        this(DEFAULT_WEIGHTS, DEFAULT_DESIRED_RETENTION, DEFAULT_MAXIMUM_INTERVAL_DAYS);
    }

    /**
     * Constructs an FSRS-5 scheduler with custom parameters.
     *
     * @param weights FSRS-5 weight vector of length {@value #WEIGHT_COUNT}
     * @param desiredRetention target recall probability strictly between {@code 0.5} and {@code 1.0}
     * @param maximumIntervalDays maximum scheduled review interval in days (at least {@code 1})
     * @throws IllegalArgumentException if any parameter is out of range
     */
    public FsrsScheduler(double[] weights, double desiredRetention, int maximumIntervalDays) {
        Objects.requireNonNull(weights, "weights must not be null");
        if (weights.length != WEIGHT_COUNT) {
            throw new IllegalArgumentException(
                    "FSRS weights must contain exactly " + WEIGHT_COUNT + " parameters");
        }
        for (int i = 0; i < weights.length; i++) {
            if (!Double.isFinite(weights[i])) {
                throw new IllegalArgumentException("FSRS weight at index " + i + " must be finite");
            }
        }
        if (!Double.isFinite(desiredRetention) || desiredRetention <= 0.5 || desiredRetention >= 1.0) {
            throw new IllegalArgumentException(
                    "desiredRetention must be strictly between 0.5 and 1.0");
        }
        if (maximumIntervalDays < 1) {
            throw new IllegalArgumentException("maximumIntervalDays must be at least 1");
        }
        this.weights = Arrays.copyOf(weights, weights.length);
        this.desiredRetention = desiredRetention;
        this.maximumIntervalDays = maximumIntervalDays;
    }

    /**
     * Creates a fresh {@link FsrsCardState} representing an unseen {@link FsrsState#NEW} card.
     *
     * @param now UTC timestamp at which the card becomes available
     * @return new card scheduling state
     */
    public FsrsCardState newCard(Instant now) {
        Objects.requireNonNull(now, "now must not be null");
        return new FsrsCardState(0.0, 0.0, FsrsState.NEW, 0, 0, 0, 0, null, now);
    }

    /**
     * Computes the updated FSRS card state for a review rating at the specified timestamp.
     *
     * @param current current FSRS card state
     * @param rating learner rating ({@code 1=Again, 2=Hard, 3=Good, 4=Easy}; clamped to {@code 1..4})
     * @param now current UTC timestamp
     * @return updated immutable {@link FsrsCardState}
     */
    public FsrsCardState schedule(FsrsCardState current, int rating, Instant now) {
        Objects.requireNonNull(current, "current must not be null");
        Objects.requireNonNull(now, "now must not be null");

        int clampedRating = Math.clamp(rating, 1, 4);
        if (current.state() == FsrsState.NEW) {
            return scheduleNewCard(current, clampedRating, now);
        }

        double exactElapsedDays = computeExactElapsedDays(current.lastReviewedAt(), now);
        int elapsedWholeDays = (int) Math.floor(exactElapsedDays);
        double currentStability = Math.max(MIN_STABILITY, current.stability());
        double currentDifficulty = current.difficulty() > 0.0
                ? clampDifficulty(current.difficulty())
                : initialDifficulty(3);

        if (current.state() == FsrsState.LEARNING || current.state() == FsrsState.RELEARNING) {
            return scheduleLearningCard(
                    current,
                    clampedRating,
                    now,
                    currentStability,
                    currentDifficulty,
                    exactElapsedDays,
                    elapsedWholeDays);
        }

        return scheduleReviewCard(
                current,
                clampedRating,
                now,
                currentStability,
                currentDifficulty,
                exactElapsedDays,
                elapsedWholeDays);
    }

    /**
     * Adapts an SM-2 {@link CardSchedule} through the FSRS-5 scheduler and maps the result back to
     * {@link CardSchedule}.
     *
     * @param current current SM-2 scheduling snapshot
     * @param rating learner rating ({@code 1=Again, 2=Hard, 3=Good, 4=Easy})
     * @param now current UTC timestamp
     * @return updated {@link CardSchedule}
     */
    @Override
    public CardSchedule schedule(CardSchedule current, int rating, Instant now) {
        Objects.requireNonNull(current, "current must not be null");
        Objects.requireNonNull(now, "now must not be null");
        FsrsCardState fsrsCurrent = fromCardSchedule(current, now);
        FsrsCardState fsrsNext = schedule(fsrsCurrent, rating, now);
        return toCardSchedule(fsrsNext);
    }

    /**
     * Previews the resulting {@link FsrsCardState} for all four learner ratings
     * ({@code 1=Again, 2=Hard, 3=Good, 4=Easy}) without mutating state.
     *
     * @param current current FSRS card state
     * @param now current UTC timestamp
     * @return unmodifiable ordered map from rating ({@code 1..4}) to projected {@link FsrsCardState}
     */
    public Map<Integer, FsrsCardState> previewAllRatings(FsrsCardState current, Instant now) {
        Map<Integer, FsrsCardState> previews = new LinkedHashMap<>();
        for (int rating = 1; rating <= 4; rating++) {
            previews.put(rating, schedule(current, rating, now));
        }
        return Collections.unmodifiableMap(previews);
    }

    /**
     * Computes recall probability (retrievability) after {@code elapsedDays} for a card with the
     * given memory stability using {@code R(t, S) = (1 + FACTOR * t / S)^DECAY}.
     *
     * @param elapsedDays elapsed days since last review (values below {@code 0} are clamped to {@code 0})
     * @param stability memory stability in days (must be positive; values below {@value #MIN_STABILITY}
     *                  are clamped)
     * @return recall probability in {@code (0.0, 1.0]}
     */
    public double retrievability(double elapsedDays, double stability) {
        double safeElapsed = Math.max(0.0, elapsedDays);
        double safeStability = Math.max(MIN_STABILITY, stability);
        return Math.pow(1.0 + FACTOR * safeElapsed / safeStability, DECAY);
    }

    /**
     * Computes the scheduled review interval in days for a given stability at this scheduler's
     * target retention probability, clamped to {@code [1, maximumIntervalDays]}.
     *
     * @param stability memory stability in days
     * @return scheduled interval in whole days
     */
    public int nextInterval(double stability) {
        double safeStability = Math.max(MIN_STABILITY, stability);
        double rawInterval = (safeStability / FACTOR)
                * (Math.pow(desiredRetention, 1.0 / DECAY) - 1.0);
        long rounded = Math.round(rawInterval);
        return (int) Math.clamp(rounded, 1L, maximumIntervalDays);
    }

    /**
     * Converts a persisted SM-2 {@link CardSchedule} into an equivalent {@link FsrsCardState}.
     *
     * @param schedule existing SM-2 scheduling snapshot
     * @param now current UTC timestamp used to bound inferred {@code lastReviewedAt}
     * @return mapped {@link FsrsCardState}
     */
    public FsrsCardState fromCardSchedule(CardSchedule schedule, Instant now) {
        Objects.requireNonNull(schedule, "schedule must not be null");
        Objects.requireNonNull(now, "now must not be null");

        FsrsState fsrsState = FsrsState.fromStorageValue(schedule.state());
        if (fsrsState == FsrsState.NEW) {
            return new FsrsCardState(
                    0.0,
                    0.0,
                    FsrsState.NEW,
                    Math.max(0, schedule.repetitions()),
                    Math.max(0, schedule.lapses()),
                    0,
                    0,
                    null,
                    schedule.dueAt() != null ? schedule.dueAt() : now);
        }

        double stability = schedule.intervalDays() > 0
                ? Math.max(MIN_STABILITY, schedule.intervalDays())
                : weights[0];
        double difficulty = easeFactorToDifficulty(schedule.easeFactor());
        Instant dueAt = schedule.dueAt() != null ? schedule.dueAt() : now;
        Instant inferredLastReview = schedule.intervalDays() > 0
                ? dueAt.minus(schedule.intervalDays(), ChronoUnit.DAYS)
                : dueAt.minus(AGAIN_DELAY_MINUTES, ChronoUnit.MINUTES);
        if (inferredLastReview.isAfter(now)) {
            inferredLastReview = now;
        }
        int elapsedWholeDays = (int) Math.floor(computeExactElapsedDays(inferredLastReview, now));

        return new FsrsCardState(
                roundFourDecimals(stability),
                roundFourDecimals(difficulty),
                fsrsState,
                Math.max(0, schedule.repetitions()),
                Math.max(0, schedule.lapses()),
                elapsedWholeDays,
                Math.max(0, schedule.intervalDays()),
                inferredLastReview,
                dueAt);
    }

    /**
     * Builds an {@link FsrsCardState} directly from persisted FSRS columns.
     *
     * @param state persisted lowercase state string ({@code new}, {@code learning}, {@code review},
     *              or {@code relearning})
     * @param stability persisted stability in days
     * @param difficulty persisted difficulty in {@code [1.0, 10.0]} (or {@code 0.0} for new cards)
     * @param reps total review count
     * @param lapses total lapse count
     * @param scheduledDays last scheduled interval in days
     * @param lastReviewedAt timestamp of most recent review, or {@code null} for new cards
     * @param dueAt scheduled due timestamp
     * @return immutable {@link FsrsCardState}
     */
    public FsrsCardState fromStoredState(
            String state,
            double stability,
            double difficulty,
            int reps,
            int lapses,
            int scheduledDays,
            Instant lastReviewedAt,
            Instant dueAt) {
        Objects.requireNonNull(dueAt, "dueAt must not be null");
        FsrsState parsedState = FsrsState.fromStorageValue(state);
        if (parsedState == FsrsState.NEW) {
            return new FsrsCardState(
                    0.0,
                    0.0,
                    FsrsState.NEW,
                    Math.max(0, reps),
                    Math.max(0, lapses),
                    0,
                    0,
                    null,
                    dueAt);
        }
        return new FsrsCardState(
                roundFourDecimals(Math.max(MIN_STABILITY, stability)),
                roundFourDecimals(difficulty > 0.0 ? clampDifficulty(difficulty) : initialDifficulty(3)),
                parsedState,
                Math.max(0, reps),
                Math.max(0, lapses),
                0,
                Math.max(0, scheduledDays),
                lastReviewedAt,
                dueAt);
    }

    /**
     * Builds an {@link FsrsCardState} from persisted card columns where FSRS stability and
     * difficulty may be {@code null} on cards originally scheduled under SM-2.
     *
     * @param state persisted lowercase state string ({@code new}, {@code learning}, {@code review},
     *              or {@code relearning})
     * @param fsrsStability nullable persisted FSRS stability in days
     * @param fsrsDifficulty nullable persisted FSRS difficulty in {@code [1.0, 10.0]}
     * @param fallbackEaseFactor SM-2 ease factor used to derive difficulty when {@code fsrsDifficulty} is null
     * @param scheduledDays last scheduled interval in days
     * @param reps total review count
     * @param lapses total lapse count
     * @param lastReviewedAt timestamp of most recent review, or {@code null} for new cards
     * @param dueAt scheduled due timestamp
     * @return immutable {@link FsrsCardState}
     */
    public FsrsCardState fromStoredState(
            String state,
            Double fsrsStability,
            Double fsrsDifficulty,
            double fallbackEaseFactor,
            int scheduledDays,
            int reps,
            int lapses,
            Instant lastReviewedAt,
            Instant dueAt) {
        Objects.requireNonNull(dueAt, "dueAt must not be null");
        FsrsState parsedState = FsrsState.fromStorageValue(state);
        if (parsedState == FsrsState.NEW) {
            return new FsrsCardState(
                    0.0,
                    0.0,
                    FsrsState.NEW,
                    Math.max(0, reps),
                    Math.max(0, lapses),
                    0,
                    0,
                    null,
                    dueAt);
        }
        double resolvedStability = (fsrsStability != null && fsrsStability > 0.0)
                ? Math.max(MIN_STABILITY, fsrsStability)
                : (scheduledDays > 0 ? Math.max(MIN_STABILITY, scheduledDays) : weights[0]);
        double resolvedDifficulty = (fsrsDifficulty != null && fsrsDifficulty > 0.0)
                ? clampDifficulty(fsrsDifficulty)
                : easeFactorToDifficulty(fallbackEaseFactor);
        return new FsrsCardState(
                roundFourDecimals(resolvedStability),
                roundFourDecimals(resolvedDifficulty),
                parsedState,
                Math.max(0, reps),
                Math.max(0, lapses),
                0,
                Math.max(0, scheduledDays),
                lastReviewedAt,
                dueAt);
    }

    /**
     * Converts an {@link FsrsCardState} into the legacy {@link CardSchedule} record.
     *
     * @param fsrsState FSRS scheduling snapshot
     * @return adapted {@link CardSchedule}
     */
    public CardSchedule toCardSchedule(FsrsCardState fsrsState) {
        Objects.requireNonNull(fsrsState, "fsrsState must not be null");
        double easeFactor = fsrsState.state() == FsrsState.NEW
                ? 2.5
                : difficultyToEaseFactor(fsrsState.difficulty());
        return new CardSchedule(
                fsrsState.state().toStorageValue(),
                roundTwoDecimals(easeFactor),
                fsrsState.scheduledDays(),
                fsrsState.reps(),
                fsrsState.lapses(),
                fsrsState.dueAt());
    }

    /**
     * Returns a defensive copy of the active FSRS-5 model weights.
     *
     * @return copy of weight array
     */
    public double[] getWeights() {
        return Arrays.copyOf(weights, weights.length);
    }

    /**
     * Returns the configured desired retention probability.
     *
     * @return target retention probability
     */
    public double getDesiredRetention() {
        return desiredRetention;
    }

    /**
     * Returns the configured maximum review interval cap in days.
     *
     * @return maximum interval in days
     */
    public int getMaximumIntervalDays() {
        return maximumIntervalDays;
    }

    /**
     * Schedules the first review of a {@link FsrsState#NEW} card.
     *
     * @param current current new card state
     * @param rating clamped learner rating ({@code 1..4})
     * @param now current UTC timestamp
     * @return updated {@link FsrsCardState}
     */
    private FsrsCardState scheduleNewCard(FsrsCardState current, int rating, Instant now) {
        double stability = initialStability(rating);
        double difficulty = initialDifficulty(rating);
        int nextReps = current.reps() + 1;

        if (rating == 1) {
            return new FsrsCardState(
                    roundFourDecimals(stability),
                    roundFourDecimals(difficulty),
                    FsrsState.LEARNING,
                    nextReps,
                    current.lapses(),
                    0,
                    0,
                    now,
                    now.plus(AGAIN_DELAY_MINUTES, ChronoUnit.MINUTES));
        }

        int hardInterval = nextInterval(initialStability(2));
        int goodInterval = Math.min(maximumIntervalDays, Math.max(nextInterval(initialStability(3)), hardInterval));
        int easyInterval = Math.min(
                maximumIntervalDays,
                Math.max(nextInterval(initialStability(4)), goodInterval + 1));

        int scheduledDays;
        FsrsState nextState;
        if (rating == 2) {
            scheduledDays = hardInterval;
            nextState = FsrsState.LEARNING;
        } else if (rating == 3) {
            scheduledDays = goodInterval;
            nextState = FsrsState.REVIEW;
        } else {
            scheduledDays = easyInterval;
            nextState = FsrsState.REVIEW;
        }

        return new FsrsCardState(
                roundFourDecimals(stability),
                roundFourDecimals(difficulty),
                nextState,
                nextReps,
                current.lapses(),
                0,
                scheduledDays,
                now,
                now.plus(scheduledDays, ChronoUnit.DAYS));
    }

    /**
     * Schedules a card currently in {@link FsrsState#LEARNING} or {@link FsrsState#RELEARNING}.
     *
     * @param current current card state
     * @param rating clamped learner rating ({@code 1..4})
     * @param now current UTC timestamp
     * @param currentStability sanitized current stability
     * @param currentDifficulty sanitized current difficulty
     * @param exactElapsedDays exact fractional days elapsed since last review
     * @param elapsedWholeDays whole days elapsed since last review
     * @return updated {@link FsrsCardState}
     */
    private FsrsCardState scheduleLearningCard(
            FsrsCardState current,
            int rating,
            Instant now,
            double currentStability,
            double currentDifficulty,
            double exactElapsedDays,
            int elapsedWholeDays) {
        double nextDifficulty = nextDifficulty(currentDifficulty, rating);
        double nextStability = computeTransitionStability(
                currentStability,
                currentDifficulty,
                nextDifficulty,
                exactElapsedDays,
                rating);
        int nextReps = current.reps() + 1;

        if (rating == 1) {
            return new FsrsCardState(
                    roundFourDecimals(nextStability),
                    roundFourDecimals(nextDifficulty),
                    current.state(),
                    nextReps,
                    current.lapses(),
                    elapsedWholeDays,
                    0,
                    now,
                    now.plus(AGAIN_DELAY_MINUTES, ChronoUnit.MINUTES));
        }

        int hardInterval = nextInterval(computeTransitionStability(
                currentStability,
                currentDifficulty,
                nextDifficulty(currentDifficulty, 2),
                exactElapsedDays,
                2));
        int goodInterval = Math.min(
                maximumIntervalDays,
                Math.max(
                        nextInterval(computeTransitionStability(
                                currentStability,
                                currentDifficulty,
                                nextDifficulty(currentDifficulty, 3),
                                exactElapsedDays,
                                3)),
                        hardInterval));
        int easyInterval = Math.min(
                maximumIntervalDays,
                Math.max(
                        nextInterval(computeTransitionStability(
                                currentStability,
                                currentDifficulty,
                                nextDifficulty(currentDifficulty, 4),
                                exactElapsedDays,
                                4)),
                        goodInterval + 1));

        int scheduledDays;
        FsrsState nextState;
        if (rating == 2) {
            scheduledDays = hardInterval;
            nextState = current.state();
        } else if (rating == 3) {
            scheduledDays = goodInterval;
            nextState = FsrsState.REVIEW;
        } else {
            scheduledDays = easyInterval;
            nextState = FsrsState.REVIEW;
        }

        return new FsrsCardState(
                roundFourDecimals(nextStability),
                roundFourDecimals(nextDifficulty),
                nextState,
                nextReps,
                current.lapses(),
                elapsedWholeDays,
                scheduledDays,
                now,
                now.plus(scheduledDays, ChronoUnit.DAYS));
    }

    /**
     * Schedules a card currently in {@link FsrsState#REVIEW}.
     *
     * @param current current review card state
     * @param rating clamped learner rating ({@code 1..4})
     * @param now current UTC timestamp
     * @param currentStability sanitized current stability
     * @param currentDifficulty sanitized current difficulty
     * @param exactElapsedDays exact fractional days elapsed since last review
     * @param elapsedWholeDays whole days elapsed since last review
     * @return updated {@link FsrsCardState}
     */
    private FsrsCardState scheduleReviewCard(
            FsrsCardState current,
            int rating,
            Instant now,
            double currentStability,
            double currentDifficulty,
            double exactElapsedDays,
            int elapsedWholeDays) {
        double nextDifficulty = nextDifficulty(currentDifficulty, rating);
        int nextReps = current.reps() + 1;

        if (rating == 1) {
            double r = retrievability(exactElapsedDays, currentStability);
            double lapsedStability = forgetStability(nextDifficulty, currentStability, r);
            return new FsrsCardState(
                    roundFourDecimals(lapsedStability),
                    roundFourDecimals(nextDifficulty),
                    FsrsState.RELEARNING,
                    nextReps,
                    current.lapses() + 1,
                    elapsedWholeDays,
                    0,
                    now,
                    now.plus(AGAIN_DELAY_MINUTES, ChronoUnit.MINUTES));
        }

        double hardStability = computeTransitionStability(
                currentStability,
                currentDifficulty,
                nextDifficulty(currentDifficulty, 2),
                exactElapsedDays,
                2);
        double goodStability = computeTransitionStability(
                currentStability,
                currentDifficulty,
                nextDifficulty(currentDifficulty, 3),
                exactElapsedDays,
                3);
        double easyStability = computeTransitionStability(
                currentStability,
                currentDifficulty,
                nextDifficulty(currentDifficulty, 4),
                exactElapsedDays,
                4);

        int hardInterval = nextInterval(hardStability);
        int goodInterval = Math.min(
                maximumIntervalDays,
                Math.max(nextInterval(goodStability), hardInterval + 1));
        int easyInterval = Math.min(
                maximumIntervalDays,
                Math.max(nextInterval(easyStability), goodInterval + 1));

        double chosenStability;
        int scheduledDays;
        if (rating == 2) {
            chosenStability = hardStability;
            scheduledDays = hardInterval;
        } else if (rating == 3) {
            chosenStability = goodStability;
            scheduledDays = goodInterval;
        } else {
            chosenStability = easyStability;
            scheduledDays = easyInterval;
        }

        return new FsrsCardState(
                roundFourDecimals(chosenStability),
                roundFourDecimals(nextDifficulty),
                FsrsState.REVIEW,
                nextReps,
                current.lapses(),
                elapsedWholeDays,
                scheduledDays,
                now,
                now.plus(scheduledDays, ChronoUnit.DAYS));
    }

    /**
     * Computes updated stability for a non-new card, selecting the FSRS-5 short-term stability
     * formula when less than one full day has elapsed and the long-term recall/forget formulas
     * otherwise.
     *
     * @param currentStability current memory stability in days
     * @param currentDifficulty current card difficulty
     * @param nextDifficulty updated card difficulty for this review
     * @param exactElapsedDays exact fractional days elapsed since last review
     * @param rating clamped learner rating ({@code 1..4})
     * @return updated stability in days, bounded at least {@value #MIN_STABILITY}
     */
    private double computeTransitionStability(
            double currentStability,
            double currentDifficulty,
            double nextDifficulty,
            double exactElapsedDays,
            int rating) {
        if (exactElapsedDays < 1.0) {
            return shortTermStability(currentStability, rating);
        }
        double r = retrievability(exactElapsedDays, currentStability);
        if (rating == 1) {
            return forgetStability(nextDifficulty, currentStability, r);
        }
        return recallStability(currentDifficulty, currentStability, r, rating);
    }

    /**
     * Computes initial stability {@code S0(G)} for a new card rated {@code G}.
     *
     * @param rating learner rating ({@code 1..4})
     * @return initial stability in days
     */
    private double initialStability(int rating) {
        return Math.max(MIN_STABILITY, weights[rating - 1]);
    }

    /**
     * Computes initial difficulty {@code D0(G)} for a new card rated {@code G}, clamped to
     * {@code [1.0, 10.0]}.
     *
     * @param rating learner rating ({@code 1..4})
     * @return initial difficulty in {@code [1.0, 10.0]}
     */
    private double initialDifficulty(int rating) {
        double raw = weights[4] - Math.exp(weights[5] * (rating - 1)) + 1.0;
        return clampDifficulty(raw);
    }

    /**
     * Computes the updated card difficulty using FSRS-5 linear damping and mean reversion toward
     * {@code D0(4)}, clamped to {@code [1.0, 10.0]}.
     *
     * @param currentDifficulty current difficulty
     * @param rating learner rating ({@code 1..4})
     * @return updated difficulty in {@code [1.0, 10.0]}
     */
    private double nextDifficulty(double currentDifficulty, int rating) {
        double delta = -weights[6] * (rating - 3);
        double damped = currentDifficulty + delta * ((10.0 - currentDifficulty) / 9.0);
        double reverted = weights[7] * initialDifficulty(4) + (1.0 - weights[7]) * damped;
        return clampDifficulty(reverted);
    }

    /**
     * Computes FSRS-5 short-term stability update for same-day reviews ({@code elapsedDays < 1}).
     *
     * @param stability current memory stability in days
     * @param rating learner rating ({@code 1..4})
     * @return updated stability in days
     */
    private double shortTermStability(double stability, int rating) {
        double updated = stability * Math.exp(weights[17] * (rating - 3 + weights[18]));
        return Math.max(MIN_STABILITY, updated);
    }

    /**
     * Computes FSRS-5 post-recall stability {@code S'r(D, S, R, G)} for ratings {@code 2..4}.
     *
     * @param difficulty card difficulty
     * @param stability current memory stability in days
     * @param retrievability recall probability at review time
     * @param rating learner rating ({@code 2=Hard, 3=Good, 4=Easy})
     * @return updated stability in days
     */
    private double recallStability(
            double difficulty,
            double stability,
            double retrievability,
            int rating) {
        double hardPenalty = rating == 2 ? weights[15] : 1.0;
        double easyBonus = rating == 4 ? weights[16] : 1.0;
        double growth = Math.exp(weights[8])
                * (11.0 - difficulty)
                * Math.pow(stability, -weights[9])
                * (Math.exp(weights[10] * (1.0 - retrievability)) - 1.0)
                * hardPenalty
                * easyBonus;
        return Math.max(MIN_STABILITY, stability * (1.0 + growth));
    }

    /**
     * Computes FSRS-5 post-lapse stability {@code S'f(D, S, R)}, clamped so stability never drops
     * below {@value #MIN_STABILITY} and never increases on a lapse.
     *
     * @param difficulty updated card difficulty
     * @param stability pre-lapse memory stability in days
     * @param retrievability recall probability at lapse time
     * @return reduced stability in days
     */
    private double forgetStability(double difficulty, double stability, double retrievability) {
        double raw = weights[11]
                * Math.pow(difficulty, -weights[12])
                * (Math.pow(stability + 1.0, weights[13]) - 1.0)
                * Math.exp(weights[14] * (1.0 - retrievability));
        double upperBound = Math.max(MIN_STABILITY, stability);
        return Math.clamp(raw, MIN_STABILITY, upperBound);
    }

    /**
     * Computes exact non-negative elapsed days between {@code lastReviewedAt} and {@code now}.
     *
     * @param lastReviewedAt previous review timestamp, or {@code null}
     * @param now current review timestamp
     * @return non-negative fractional elapsed days
     */
    private double computeExactElapsedDays(Instant lastReviewedAt, Instant now) {
        if (lastReviewedAt == null || !now.isAfter(lastReviewedAt)) {
            return 0.0;
        }
        return Duration.between(lastReviewedAt, now).toMillis() / (SECONDS_PER_DAY * 1000.0);
    }

    /**
     * Clamps difficulty to {@code [MIN_DIFFICULTY, MAX_DIFFICULTY]}.
     *
     * @param value raw difficulty value
     * @return clamped difficulty
     */
    private double clampDifficulty(double value) {
        return Math.clamp(value, MIN_DIFFICULTY, MAX_DIFFICULTY);
    }

    /**
     * Maps an SM-2 ease factor in {@code [1.3, 3.0]} inversely to FSRS difficulty in
     * {@code [1.0, 10.0]}.
     *
     * @param easeFactor SM-2 ease factor
     * @return mapped FSRS difficulty
     */
    private double easeFactorToDifficulty(double easeFactor) {
        double clampedEase = Math.clamp(easeFactor, MIN_EASE_FACTOR, MAX_EASE_FACTOR);
        double ratio = (MAX_EASE_FACTOR - clampedEase) / (MAX_EASE_FACTOR - MIN_EASE_FACTOR);
        return clampDifficulty(MIN_DIFFICULTY + ratio * (MAX_DIFFICULTY - MIN_DIFFICULTY));
    }

    /**
     * Maps an FSRS difficulty in {@code [1.0, 10.0]} inversely to an SM-2 ease factor in
     * {@code [1.3, 3.0]}.
     *
     * @param difficulty FSRS difficulty
     * @return mapped SM-2 ease factor
     */
    private double difficultyToEaseFactor(double difficulty) {
        double clampedDiff = clampDifficulty(difficulty);
        double ratio = (clampedDiff - MIN_DIFFICULTY) / (MAX_DIFFICULTY - MIN_DIFFICULTY);
        return Math.clamp(
                MAX_EASE_FACTOR - ratio * (MAX_EASE_FACTOR - MIN_EASE_FACTOR),
                MIN_EASE_FACTOR,
                MAX_EASE_FACTOR);
    }

    /**
     * Rounds a floating-point value to two decimal places.
     *
     * @param value raw number
     * @return rounded value
     */
    private double roundTwoDecimals(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    /**
     * Rounds a floating-point value to four decimal places for deterministic persistence.
     *
     * @param value raw number
     * @return rounded value
     */
    private double roundFourDecimals(double value) {
        return Math.round(value * 10000.0) / 10000.0;
    }

    /**
     * Lifecycle states of an FSRS spaced-repetition card.
     */
    public enum FsrsState {

        /**
         * Card has never been reviewed yet.
         */
        NEW("new"),

        /**
         * Card is in initial acquisition after first exposure.
         */
        LEARNING("learning"),

        /**
         * Card has graduated to long-term spaced repetition review.
         */
        REVIEW("review"),

        /**
         * Card lapsed from {@link #REVIEW} and is being relearned.
         */
        RELEARNING("relearning");

        /**
         * Lowercase persistence value matching {@code srs_cards.state}.
         */
        private final String storageValue;

        /**
         * Constructs an FSRS lifecycle state enum constant.
         *
         * @param storageValue lowercase database token
         */
        FsrsState(String storageValue) {
            this.storageValue = storageValue;
        }

        /**
         * Returns the lowercase string persisted in {@code srs_cards.state}.
         *
         * @return lowercase storage token
         */
        public String toStorageValue() {
            return storageValue;
        }

        /**
         * Parses a persisted state token into its {@link FsrsState}, defaulting to {@link #NEW}
         * for null or unrecognized strings.
         *
         * @param value persisted state string
         * @return matching {@link FsrsState}
         */
        public static FsrsState fromStorageValue(String value) {
            if (value == null) {
                return NEW;
            }
            return switch (value.toLowerCase(Locale.ROOT)) {
                case "learning" -> LEARNING;
                case "review" -> REVIEW;
                case "relearning" -> RELEARNING;
                default -> NEW;
            };
        }
    }

    /**
     * Immutable snapshot of an FSRS card's memory and scheduling state.
     *
     * @param stability estimated days until recall probability drops to 90%
     * @param difficulty intrinsic card difficulty bounded to {@code [1.0, 10.0]} (or {@code 0.0} when new)
     * @param state lifecycle state ({@link FsrsState#NEW}, {@link FsrsState#LEARNING},
     *              {@link FsrsState#REVIEW}, or {@link FsrsState#RELEARNING})
     * @param reps total review count recorded for this card
     * @param lapses total number of times this card lapsed from {@link FsrsState#REVIEW}
     * @param elapsedDays whole days elapsed since the previous review
     * @param scheduledDays scheduled interval in days until the next review ({@code 0} for intraday steps)
     * @param lastReviewedAt UTC timestamp of the most recent review, or {@code null} if unseen
     * @param dueAt UTC timestamp when the card is next due for review
     */
    public record FsrsCardState(
            double stability,
            double difficulty,
            FsrsState state,
            int reps,
            int lapses,
            int elapsedDays,
            int scheduledDays,
            Instant lastReviewedAt,
            Instant dueAt) {
    }
}
