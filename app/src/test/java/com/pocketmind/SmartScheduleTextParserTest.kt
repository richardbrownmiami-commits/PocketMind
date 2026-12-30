package com.pocketmind

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalTime

class SmartScheduleTextParserTest {
    @Test fun activationCommandMustBeTheOnlySupportedPrefix() {
        val plan = "set shedule for below\n7:00 AM - Water"
        assertEquals("7:00 AM - Water", SmartScheduleTextParser.extractCommandPayload(plan))
        assertEquals("7:00 AM - Water", SmartScheduleTextParser.extractCommandPayload("SET SHEDULE FOR BELOW:\n7:00 AM - Water"))
        assertNull(SmartScheduleTextParser.extractCommandPayload("set schedule for below\n7:00 AM - Water"))
        assertNull(SmartScheduleTextParser.extractCommandPayload("7:00 AM - Water\nset shedule for below"))
        assertNull(SmartScheduleTextParser.extractCommandPayload("Please set shedule for below this"))
        assertNull(SmartScheduleTextParser.extractCommandPayload("set shedule for below"))
        assertNull(SmartScheduleTextParser.extractCommandPayload("7:00 AM - Water"))
    }

    @Test fun extractsTimesActivitiesAndSelectedWeekdays() {
        val parsed = SmartScheduleTextParser.parse(
            """
            Monday, Wednesday and Friday

            7:00 AM - Drink water
            8:30 AM - Breakfast: 2 besan chillas + curd
            1:30 PM - Lunch: Dal, roti and salad
            19:30 - Dinner: Paneer bhurji
            """.trimIndent()
        )
        assertEquals(setOf(1, 3, 5), parsed.daysOfWeek)
        assertEquals(4, parsed.activities.size)
        assertEquals(LocalTime.of(7, 0), parsed.activities[0].time)
        assertEquals("Drink water", parsed.activities[0].description)
        assertEquals(LocalTime.of(8, 30), parsed.activities[1].time)
        assertTrue(parsed.activities[1].description.contains("2 besan chillas"))
        assertEquals(LocalTime.of(19, 30), parsed.activities[3].time)
    }

    @Test fun capturesActivityInstructionsAndSeparateSpecialNotes() {
        val parsed = SmartScheduleTextParser.parse(
            """
            8:00 AM - Study mathematics
            Complete chapter four.
            Practice 20 questions.

            Special Notes:
            Keep notebook ready.
            Revise yesterday's topics.
            """.trimIndent()
        )
        assertEquals(1, parsed.activities.size)
        assertEquals("Complete chapter four.\nPractice 20 questions.", parsed.activities.single().instructions)
        assertEquals(listOf("Keep notebook ready.", "Revise yesterday's topics."), parsed.specialNotes)
        assertFalse(parsed.hasExplicitDays)
    }

    @Test fun recognizesDailyAndDoesNotTreatQuantitiesAsTimes() {
        val parsed = SmartScheduleTextParser.parse(
            """
            Daily
            8:30 AM - Breakfast: 2 besan chillas
            1:30 PM - Lunch: 2 rotis + dal
            Special Instructions:
            Drink 2-3 litres of water.
            """.trimIndent()
        )
        assertEquals((1..7).toSet(), parsed.daysOfWeek)
        assertEquals(2, parsed.activities.size)
        assertEquals(listOf("Drink 2-3 litres of water."), parsed.specialNotes)
    }

    @Test fun supportsTwelveHourAndTwentyFourHourFormats() {
        val parsed = SmartScheduleTextParser.parse(
            """
            12:00 AM - Midnight task
            12 PM - Noon task
            7 PM - Evening task
            19:45 - Late task
            """.trimIndent()
        )
        assertEquals(listOf(
            LocalTime.MIDNIGHT,
            LocalTime.NOON,
            LocalTime.of(19, 0),
            LocalTime.of(19, 45)
        ), parsed.activities.map { it.time })
    }

    @Test fun ignoresInvalidTimesAndDoesNotInventAnActivity() {
        val parsed = SmartScheduleTextParser.parse(
            """
            25:90 - Invalid
            Prepare 2 meals and drink 3 litres of water.
            """.trimIndent()
        )
        assertTrue(parsed.activities.isEmpty())
        assertFalse(parsed.isValid())
    }
    @Test fun handlesWeekdayHeadingAndActivityOnNextLine() {
        val parsed = SmartScheduleTextParser.parse(
            """
            Every Monday, Wednesday and Friday
            7:00 AM
            Drink water
            8:30 AM
            Breakfast
            Special Notes:
            Prepare ingredients on Sunday.
            """.trimIndent()
        )
        assertEquals(setOf(1, 3, 5), parsed.daysOfWeek)
        assertEquals(2, parsed.activities.size)
        assertEquals("Drink water", parsed.activities[0].description)
        assertEquals("Breakfast", parsed.activities[1].description)
        assertEquals(listOf("Prepare ingredients on Sunday."), parsed.specialNotes)
    }

    @Test fun specialNoteWeekdaysDoNotBecomeScheduleDays() {
        val parsed = SmartScheduleTextParser.parse(
            """
            7:00 AM - Start the day
            Special planning:
            Prepare everything on Sunday.
            """.trimIndent()
        )
        assertFalse(parsed.hasExplicitDays)
        assertEquals(listOf("Prepare everything on Sunday."), parsed.specialNotes)
    }

}
