package com.hsk.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.hsk.app.srs.FsrsScheduler;
import com.hsk.app.srs.FsrsScheduler.FsrsCardState;
import com.hsk.app.srs.FsrsScheduler.FsrsState;
import com.hsk.app.srs.SrsScheduler.CardSchedule;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import org.junit.jupiter.api.Test;

class FsrsSchedulerTest {

    private final FsrsScheduler scheduler = new FsrsScheduler();
    private final Instant t0 = Instant.parse("2026-12-17T12:00:00Z");

    @Test
    void newCardRatingsProduceOrderedStabilitiesDifficultiesAndIntervals() {
        FsrsCardState fresh = scheduler.newCard(t0);

        FsrsCardState again = scheduler.schedule(fresh, 1, t0);
        FsrsCardState hard = scheduler.schedule(fresh, 2, t0);
        FsrsCardState good = scheduler.schedule(fresh, 3, t0);
        FsrsCardState easy = scheduler.schedule(fresh, 4, t0);

        assertEquals(FsrsState.LEARNING, again.state());
        assertEquals(0, again.scheduledDays());
        assertEquals(t0.plus(10, ChronoUnit.MINUTES), again.dueAt());
        assertEquals(1, again.reps());
        assertEquals(0, again.lapses());

        assertEquals(FsrsState.LEARNING, hard.state());
        assertEquals(1, hard.scheduledDays());
        assertEquals(t0.plus(1, ChronoUnit.DAYS), hard.dueAt());

        assertEquals(FsrsState.REVIEW, good.state());
        assertTrue(good.scheduledDays() >= 2 && good.scheduledDays() <= 5,
                "Expected Good initial interval near 3 days, got " + good.scheduledDays());
        assertEquals(t0.plus(good.scheduledDays(), ChronoUnit.DAYS), good.dueAt());

        assertEquals(FsrsState.REVIEW, easy.state());
        assertTrue(easy.scheduledDays() > good.scheduledDays(),
                "Easy interval should exceed Good interval");

        assertTrue(again.stability() < hard.stability());
        assertTrue(hard.stability() < good.stability());
        assertTrue(good.stability() < easy.stability());

        assertTrue(again.difficulty() > hard.difficulty());
        assertTrue(hard.difficulty() > good.difficulty());
        assertTrue(good.difficulty() > easy.difficulty());

        for (FsrsCardState state : new FsrsCardState[] {again, hard, good, easy}) {
            assertEquals(t0, state.lastReviewedAt());
            assertEquals(0, state.elapsedDays());
            assertTrue(state.difficulty() >= FsrsScheduler.MIN_DIFFICULTY
                    && state.difficulty() <= FsrsScheduler.MAX_DIFFICULTY);
        }
    }

    @Test
    void retrievabilityMatchesPowerLawCurveProperties() {
        double s = 10.0;
        assertEquals(1.0, scheduler.retrievability(0.0, s), 1e-9);
        assertEquals(0.9, scheduler.retrievability(s, s), 1e-9);

        double r5 = scheduler.retrievability(5.0, s);
        double r20 = scheduler.retrievability(20.0, s);
        double r100 = scheduler.retrievability(100.0, s);
        assertTrue(r5 > 0.9 && r5 < 1.0);
        assertTrue(r20 < 0.9 && r20 > r100);
        assertTrue(r100 > 0.0);

        // Negative elapsed time clamps cleanly to 0
        assertEquals(1.0, scheduler.retrievability(-5.0, s), 1e-9);
    }

    @Test
    void goodReviewProgressionGrowsStabilityAndIntervalsMonotonically() {
        FsrsCardState card = scheduler.newCard(t0);
        Instant current = t0;

        card = scheduler.schedule(card, 3, current);
        assertEquals(FsrsState.REVIEW, card.state());
        double prevStability = card.stability();
        int prevInterval = card.scheduledDays();

        for (int i = 0; i < 6; i++) {
            current = card.dueAt();
            card = scheduler.schedule(card, 3, current);
            assertEquals(FsrsState.REVIEW, card.state());
            assertEquals(i + 2, card.reps());
            assertEquals(0, card.lapses());
            assertTrue(card.stability() > prevStability,
                    "Stability should grow on each on-time Good review");
            assertTrue(card.scheduledDays() > prevInterval,
                    "Scheduled interval should grow on each on-time Good review");
            prevStability = card.stability();
            prevInterval = card.scheduledDays();
        }
    }

    @Test
    void reviewRatingsRespectHardGoodEasyOrdering() {
        FsrsCardState card = scheduler.schedule(scheduler.newCard(t0), 3, t0);
        Instant due = card.dueAt();

        Map<Integer, FsrsCardState> previews = scheduler.previewAllRatings(card, due);
        assertEquals(4, previews.size());

        FsrsCardState again = previews.get(1);
        FsrsCardState hard = previews.get(2);
        FsrsCardState good = previews.get(3);
        FsrsCardState easy = previews.get(4);

        assertEquals(FsrsState.RELEARNING, again.state());
        assertEquals(1, again.lapses());
        assertEquals(0, again.scheduledDays());
        assertTrue(again.stability() < card.stability());

        assertEquals(FsrsState.REVIEW, hard.state());
        assertEquals(FsrsState.REVIEW, good.state());
        assertEquals(FsrsState.REVIEW, easy.state());

        assertTrue(hard.stability() < good.stability());
        assertTrue(good.stability() < easy.stability());
        assertTrue(hard.scheduledDays() < good.scheduledDays());
        assertTrue(good.scheduledDays() < easy.scheduledDays());
    }

    @Test
    void lapseIncrementsLapsesReducesStabilityAndRelearnsBackToReview() {
        FsrsCardState card = scheduler.newCard(t0);
        Instant now = t0;

        // Build up a mature REVIEW card
        for (int i = 0; i < 3; i++) {
            card = scheduler.schedule(card, 3, now);
            now = card.dueAt();
        }
        double stabilityBeforeLapse = card.stability();
        assertTrue(stabilityBeforeLapse > 10.0);

        // Lapse on review
        FsrsCardState lapsed = scheduler.schedule(card, 1, now);
        assertEquals(FsrsState.RELEARNING, lapsed.state());
        assertEquals(1, lapsed.lapses());
        assertEquals(0, lapsed.scheduledDays());
        assertEquals(now.plus(10, ChronoUnit.MINUTES), lapsed.dueAt());
        assertTrue(lapsed.stability() < stabilityBeforeLapse,
                "Post-lapse stability must be strictly lower than pre-lapse stability");
        assertTrue(lapsed.stability() >= FsrsScheduler.MIN_STABILITY);
        assertTrue(lapsed.difficulty() > card.difficulty(),
                "Difficulty should increase after a lapse");

        // Another Again while relearning does not double-count lapse
        Instant tenMinLater = lapsed.dueAt();
        FsrsCardState failedAgain = scheduler.schedule(lapsed, 1, tenMinLater);
        assertEquals(FsrsState.RELEARNING, failedAgain.state());
        assertEquals(1, failedAgain.lapses());
        assertEquals(0, failedAgain.scheduledDays());

        // Good in relearning graduates back to REVIEW
        Instant relearnedAt = failedAgain.dueAt();
        FsrsCardState recovered = scheduler.schedule(failedAgain, 3, relearnedAt);
        assertEquals(FsrsState.REVIEW, recovered.state());
        assertEquals(1, recovered.lapses());
        assertTrue(recovered.scheduledDays() >= 1);
    }

    @Test
    void difficultyStaysBoundedUnderExtremeRepeatedRatings() {
        FsrsCardState card = scheduler.schedule(scheduler.newCard(t0), 3, t0);
        Instant now = card.dueAt();

        // Repeated Again ratings must never exceed MAX_DIFFICULTY (10.0)
        FsrsCardState hardCard = card;
        Instant hardTime = now;
        for (int i = 0; i < 25; i++) {
            hardCard = scheduler.schedule(hardCard, 1, hardTime);
            assertTrue(hardCard.difficulty() >= FsrsScheduler.MIN_DIFFICULTY
                    && hardCard.difficulty() <= FsrsScheduler.MAX_DIFFICULTY);
            hardTime = hardCard.dueAt();
        }
        assertTrue(hardCard.difficulty() <= FsrsScheduler.MAX_DIFFICULTY);

        // Repeated Easy ratings must never drop below MIN_DIFFICULTY (1.0)
        FsrsCardState easyCard = card;
        Instant easyTime = now;
        for (int i = 0; i < 25; i++) {
            easyCard = scheduler.schedule(easyCard, 4, easyTime);
            assertTrue(easyCard.difficulty() >= FsrsScheduler.MIN_DIFFICULTY
                    && easyCard.difficulty() <= FsrsScheduler.MAX_DIFFICULTY);
            easyTime = easyCard.dueAt();
        }
        assertTrue(easyCard.difficulty() >= FsrsScheduler.MIN_DIFFICULTY);
    }

    @Test
    void longTermIntervalsRespectMaximumIntervalCap() {
        FsrsScheduler capped = new FsrsScheduler(FsrsScheduler.DEFAULT_WEIGHTS, 0.90, 365);
        FsrsCardState card = capped.newCard(t0);
        Instant now = t0;

        for (int i = 0; i < 15; i++) {
            card = capped.schedule(card, 4, now);
            assertTrue(card.scheduledDays() <= 365,
                    "Scheduled interval exceeded cap: " + card.scheduledDays());
            assertTrue(card.scheduledDays() >= 1);
            now = card.dueAt();
        }
        assertEquals(365, card.scheduledDays());

        // Default 36500-day cap also holds for huge stability
        assertEquals(FsrsScheduler.DEFAULT_MAXIMUM_INTERVAL_DAYS,
                scheduler.nextInterval(1_000_000.0));
    }

    @Test
    void schedulingIsStrictlyDeterministicAndClampsOutOfRangeRatings() {
        FsrsCardState initial = scheduler.newCard(t0);
        FsrsCardState runA = scheduler.schedule(initial, 3, t0);
        FsrsCardState runB = scheduler.schedule(initial, 3, t0);
        assertEquals(runA, runB);

        // Ratings below 1 clamp to 1 (Again); ratings above 4 clamp to 4 (Easy)
        assertEquals(scheduler.schedule(initial, 1, t0), scheduler.schedule(initial, -3, t0));
        assertEquals(scheduler.schedule(initial, 4, t0), scheduler.schedule(initial, 99, t0));
    }

    @Test
    void srsSchedulerCardScheduleAdapterAndStoredStateBridgeWorkCleanly() {
        CardSchedule initialSm2 = new CardSchedule("new", 2.5, 0, 0, 0, t0);
        CardSchedule afterGood = scheduler.schedule(initialSm2, 3, t0);
        assertEquals("review", afterGood.state());
        assertTrue(afterGood.intervalDays() >= 2);
        assertEquals(1, afterGood.repetitions());
        assertEquals(0, afterGood.lapses());
        assertNotNull(afterGood.dueAt());

        Instant due = afterGood.dueAt();
        CardSchedule afterLapse = scheduler.schedule(afterGood, 1, due);
        assertEquals("relearning", afterLapse.state());
        assertEquals(0, afterLapse.intervalDays());
        assertEquals(1, afterLapse.lapses());
        assertEquals(due.plus(10, ChronoUnit.MINUTES), afterLapse.dueAt());

        // Migrated SM-2 card with null FSRS columns derives sensible state
        FsrsCardState migrated = scheduler.fromStoredState(
                "review", null, null, 2.5, 14, 3, 0, t0.minus(14, ChronoUnit.DAYS), t0);
        assertEquals(FsrsState.REVIEW, migrated.state());
        assertEquals(14.0, migrated.stability(), 1e-4);
        assertTrue(migrated.difficulty() >= FsrsScheduler.MIN_DIFFICULTY
                && migrated.difficulty() <= FsrsScheduler.MAX_DIFFICULTY);
    }

    @Test
    void constructorValidatesParameters() {
        assertThrows(IllegalArgumentException.class,
                () -> new FsrsScheduler(new double[5], 0.90, 36500));
        assertThrows(IllegalArgumentException.class,
                () -> new FsrsScheduler(FsrsScheduler.DEFAULT_WEIGHTS, 0.50, 36500));
        assertThrows(IllegalArgumentException.class,
                () -> new FsrsScheduler(FsrsScheduler.DEFAULT_WEIGHTS, 1.00, 36500));
        assertThrows(IllegalArgumentException.class,
                () -> new FsrsScheduler(FsrsScheduler.DEFAULT_WEIGHTS, 0.90, 0));
    }
}
