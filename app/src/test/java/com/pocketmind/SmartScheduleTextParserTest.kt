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

    @Test fun infersOneWeekForWeekdaysAndWeeklyPlans() {
        val weekdayPlan = SmartScheduleTextParser.parse("Monday, Wednesday and Friday\n7:00 AM - Exercise")
        assertEquals(7, weekdayPlan.inferredDurationDays)
        val weeklyPlan = SmartScheduleTextParser.parse("Weekly plan\n7:00 AM - Exercise")
        assertEquals(7, weeklyPlan.inferredDurationDays)
    }

    @Test fun infersExplicitDurationAndDateRange() {
        assertEquals(21, SmartScheduleTextParser.parse("For 3 weeks\n7:00 AM - Exercise").inferredDurationDays)
        assertEquals(7, SmartScheduleTextParser.parse("From 2026-12-01 to 2026-12-07\n7:00 AM - Exercise").inferredDurationDays)
    }

    @Test fun infersMonthDurations() {
        assertEquals(30, SmartScheduleTextParser.parse("For 1 month\\n7:00 AM - Exercise").inferredDurationDays)
        assertEquals(60, SmartScheduleTextParser.parse("For two months\\n7:00 AM - Exercise").inferredDurationDays)
    }

    @Test fun weekdaysAndDailyWordsInsideActivitiesDoNotChangeRecurrence() {
        val weekdayInActivity = SmartScheduleTextParser.parse(
            "7:00 AM - Prepare Monday's meeting notes\\n8:00 AM - Exercise"
        )
        assertTrue(weekdayInActivity.daysOfWeek.isEmpty())
        assertFalse(weekdayInActivity.hasExplicitDays)
        assertTrue(weekdayInActivity.activities.first().description.contains("Monday"))

        val dailyInActivity = SmartScheduleTextParser.parse("7:00 AM - Review daily priorities")
        assertTrue(dailyInActivity.daysOfWeek.isEmpty())
    }

    @Test fun durationMentionedOnlyInSpecialNotesDoesNotSetScheduleDuration() {
        val parsed = SmartScheduleTextParser.parse(
            "7:00 AM - Exercise\\nSpecial Notes:\\nContinue drinking water for 30 days.\\n" +
                "Review the dates 2026-12-01 and 2026-12-07."
        )
        assertNull(parsed.inferredDurationDays)
        assertEquals(1, parsed.activities.size)
    }

    @Test fun leavesDurationUnspecifiedWhenPlanOnlyContainsTimes() {
        assertNull(SmartScheduleTextParser.parse("7:00 AM - Exercise\n8:00 AM - Breakfast").inferredDurationDays)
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


    @Test fun suggestsDietLabelFromRepeatedFoodAndMealTermsAcrossPlan() {
        val parsed = SmartScheduleTextParser.parse(
            """
            8:00 AM - Breakfast: oats, milk and fruit
            1:00 PM - Lunch: rice, dal, roti and sabzi
            7:00 PM - Dinner: paneer and vegetables
            Special Notes:
            Track calories and keep meal portions consistent.
            """.trimIndent()
        )
        val suggestion = SmartScheduleLabelSuggester.suggest(parsed)
        assertEquals("Diet Schedule", suggestion.label)
        assertTrue(suggestion.isConfident)
        assertTrue(suggestion.scores.getValue("Diet Schedule") >= 3)
    }

    @Test fun suggestsSelfCareForMedicineAndExerciseLanguage() {
        val parsed = SmartScheduleTextParser.parse(
            """
            7:00 AM - Take medicine and vitamin tablet
            8:00 AM - Exercise and stretching
            6:00 PM - Workout and walk
            Special Notes:
            Follow the medication dose prescribed by doctor.
            """.trimIndent()
        )
        val suggestion = SmartScheduleLabelSuggester.suggest(parsed)
        assertEquals("Self Care Schedule", suggestion.label)
        assertTrue(suggestion.isConfident)
    }

    @Test fun suggestsSelfFocusForMotivationWorkAndPlanningLanguage() {
        val parsed = SmartScheduleTextParser.parse(
            """
            8:00 AM - Read motivational goals and plan work
            10:00 AM - Focus on project tasks
            2:00 PM - Productivity planning and priorities
            """.trimIndent()
        )
        val suggestion = SmartScheduleLabelSuggester.suggest(parsed)
        assertEquals("Self Focus Schedule", suggestion.label)
        assertTrue(suggestion.isConfident)
    }

    @Test fun ambiguousOrUnmatchedPlanUsesNewScheduleFallback() {
        val parsed = SmartScheduleTextParser.parse(
            """
            8:00 AM - Water the plants
            9:00 AM - Check the weather
            """.trimIndent()
        )
        val suggestion = SmartScheduleLabelSuggester.suggest(parsed)
        assertEquals("New Scheduler", suggestion.label)
        assertFalse(suggestion.isConfident)
    }

}
