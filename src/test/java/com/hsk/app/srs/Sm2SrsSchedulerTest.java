package com.hsk.app.srs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.hsk.app.srs.SrsScheduler.CardSchedule;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.junit.jupiter.api.Test;

class Sm2SrsSchedulerTest {

    private final Sm2SrsScheduler scheduler = new Sm2SrsScheduler();
    private final Instant now = Instant.parse("2026-12-13T12:00:00Z");

    @Test
    void goodProgressionFollowsSm2Intervals() {
        CardSchedule initial = new CardSchedule("new", 2.5, 0, 0, 0, now);

        CardSchedule r1 = scheduler.schedule(initial, 3, now);
        assertEquals("learning", r1.state());
        assertEquals(1, r1.intervalDays());
        assertEquals(1, r1.repetitions());
        assertEquals(now.plus(1, ChronoUnit.DAYS), r1.dueAt());

        CardSchedule r2 = scheduler.schedule(r1, 3, now);
        assertEquals("learning", r2.state());
        assertEquals(6, r2.intervalDays());
        assertEquals(2, r2.repetitions());

        CardSchedule r3 = scheduler.schedule(r2, 3, now);
        assertEquals("review", r3.state());
        assertEquals(15, r3.intervalDays());
        assertEquals(3, r3.repetitions());
    }

    @Test
    void againResetsRepetitionsAndSchedulesRelearnDelay() {
        CardSchedule reviewCard = new CardSchedule("review", 2.5, 15, 3, 0, now);

        CardSchedule failed = scheduler.schedule(reviewCard, 1, now);
        assertEquals("relearning", failed.state());
        assertEquals(0, failed.repetitions());
        assertEquals(1, failed.lapses());
        assertTrue(failed.easeFactor() < 2.5);
        assertEquals(now.plus(10, ChronoUnit.MINUTES), failed.dueAt());
    }
}
