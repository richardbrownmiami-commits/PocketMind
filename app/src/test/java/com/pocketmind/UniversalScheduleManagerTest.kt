package com.pocketmind

import org.junit.Assert.assertEquals
import org.junit.Test

class UniversalScheduleManagerTest {
    @Test fun upcomingActivityNotificationIncludesClockTimeAndRemainingDuration() {
        val scheduledAt = java.time.LocalDateTime.of(2027, 1, 1, 10, 0)
            .atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        val now = scheduledAt - 2L * 60L * 60L * 1000L

        assertEquals(
            "Upcoming at 10:00 AM: Exercise in 2 hrs",
            UniversalScheduleManager.formatUpcomingActivity("Exercise", scheduledAt, now)
        )
    }

    @Test fun durationFormattingOmitsZeroUnits() {
        assertEquals("3 hrs", UniversalScheduleManager.formatDuration(3L * 60L * 60L * 1000L))
        assertEquals("45 mins", UniversalScheduleManager.formatDuration(45L * 60L * 1000L))
        assertEquals("1 day 2 hrs", UniversalScheduleManager.formatDuration(26L * 60L * 60L * 1000L))
    }

    @Test fun sameTimeActivitiesUseThirtySecondSlots() {
        assertEquals(0L, UniversalScheduleManager.collisionOffsetMillis(0))
        assertEquals(30_000L, UniversalScheduleManager.collisionOffsetMillis(1))
        assertEquals(60_000L, UniversalScheduleManager.collisionOffsetMillis(2))
        assertEquals(90_000L, UniversalScheduleManager.collisionOffsetMillis(3))
    }

    @Test fun negativeCollisionCountDoesNotMoveAlarmEarlier() {
        assertEquals(0L, UniversalScheduleManager.collisionOffsetMillis(-1))
    }
}
