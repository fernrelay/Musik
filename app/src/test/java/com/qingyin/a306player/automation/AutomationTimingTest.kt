package com.qingyin.a306player.automation

import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class AutomationTimingTest {
    private fun instant(value: String) = Instant.parse(value).toEpochMilli()

    @Test fun selectedMinuteIsFutureOnlyAndDoesNotImmediatelyRunOnEnable() {
        val zone = ZoneId.of("Asia/Shanghai")
        assertEquals(instant("2026-11-09T00:00:00Z"), AutomationTiming.nextDaily(instant("2026-11-08T23:59:59Z"), 8, 0, zone))
        assertEquals(instant("2026-11-10T00:00:00Z"), AutomationTiming.nextDaily(instant("2026-11-09T00:00:00Z"), 8, 0, zone))
    }

    @Test fun calendarScheduleDoesNotDriftAcrossSpringDst() {
        val zone = ZoneId.of("America/New_York")
        assertEquals(instant("2026-03-08T12:00:00Z"), AutomationTiming.nextDaily(instant("2026-03-07T13:00:00Z"), 8, 0, zone))
        // A non-existent 02:30 moves to 03:30 on the gap day.
        assertEquals(instant("2026-03-08T07:30:00Z"), AutomationTiming.nextDaily(instant("2026-03-08T05:00:00Z"), 2, 30, zone))
    }

    @Test fun fallOverlapDoesNotScheduleTwiceOnTheSameDay() {
        val zone = ZoneId.of("America/New_York")
        // The first 01:30 has passed; do not use the second 01:30 as another daily run.
        assertEquals(instant("2026-11-02T06:30:00Z"), AutomationTiming.nextDaily(instant("2026-11-01T05:45:00Z"), 1, 30, zone))
    }

    @Test fun zoneChangeRecomputesLocalTime() {
        val now = instant("2026-11-09T00:00:00Z")
        assertEquals(instant("2026-11-10T00:00:00Z"), AutomationTiming.nextDaily(now, 8, 0, ZoneId.of("Asia/Shanghai")))
        assertEquals(instant("2026-11-09T13:00:00Z"), AutomationTiming.nextDaily(now, 8, 0, ZoneId.of("America/New_York")))
    }

    @Test fun crashedOrFailedPaidAttemptCannotBeRepeatedByDuplicateDeliveryOrClockRollback() {
        assertTrue(AutomationTiming.mayAttempt("2026-11-09", null))
        assertFalse(AutomationTiming.mayAttempt("2026-11-09", "2026-11-09"))
        assertFalse(AutomationTiming.mayAttempt("2026-11-08", "2026-11-09"))
        assertTrue(AutomationTiming.mayAttempt("2026-11-10", "2026-11-09"))
    }

    @Test fun sleepRecoveryUsesPersistedWallDeadlineInsteadOfRestartingDuration() {
        val deadline = instant("2026-11-09T01:30:00Z")
        assertEquals(60_000L, AutomationTiming.sleepRemaining(deadline, instant("2026-11-09T01:29:00Z")))
        assertEquals(0L, AutomationTiming.sleepRemaining(deadline, deadline))
        assertEquals(0L, AutomationTiming.sleepRemaining(deadline, instant("2026-11-09T03:00:00Z")))
        assertNull(AutomationTiming.sleepRemaining(null, deadline))
    }
}
