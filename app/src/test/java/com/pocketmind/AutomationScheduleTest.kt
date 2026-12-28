package com.pocketmind

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class AutomationScheduleTest {
    @Test fun skipsUnselectedDays() {
        val zone = ZoneId.of("UTC")
        val mondayMorning = LocalDate.of(2026, 12, 21).atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
        val expected = LocalDate.of(2026, 12, 22).atTime(8, 0).atZone(zone).toInstant().toEpochMilli()
        assertEquals(expected, AutomationAlarmScheduler.nextOccurrenceMillis(LocalTime.of(8, 0), setOf(2), mondayMorning, zone))
    }

    @Test fun schedulesTodayWhenTimeIsStillAhead() {
        val zone = ZoneId.of("UTC")
        val now = LocalDate.of(2026, 12, 21).atTime(7, 30).atZone(zone).toInstant().toEpochMilli()
        val expected = LocalDate.of(2026, 12, 21).atTime(8, 0).atZone(zone).toInstant().toEpochMilli()
        assertEquals(expected, AutomationAlarmScheduler.nextOccurrenceMillis(LocalTime.of(8, 0), setOf(1), now, zone))
    }

    @Test fun emptyDaySelectionHasNoSchedule() {
        assertNull(AutomationAlarmScheduler.nextOccurrenceMillis(LocalTime.NOON, emptySet(), 0L, ZoneId.of("UTC")))
    }
}
