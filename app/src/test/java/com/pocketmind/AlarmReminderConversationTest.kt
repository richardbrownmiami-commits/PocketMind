package com.pocketmind

import org.junit.Assert.*
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class AlarmReminderConversationTest {
    private val clock = Clock.fixed(Instant.parse("2026-12-21T08:00:00Z"), ZoneOffset.UTC)

    @Test fun onlyRecognizesCommandsAtTheBeginningAndRequiresTaskOrDateTime() {
        val flow = AlarmReminderConversation(clock)
        assertNull(flow.begin("Please set alarm for 8 PM"))
        assertNull(flow.begin("I need a reminder tomorrow at 9 AM"))
        assertNull(flow.begin("Just mentioning Set alarm for 8 PM"))
        assertNull(flow.begin("Set alarm"))
        assertNull(flow.begin("Set reminder to take medicine"))
        assertNull(flow.begin("Set reminder taking medicine"))
    }

    @Test fun remindMeIsNoLongerAnAlarmOrReminderCommand() {
        val flow = AlarmReminderConversation(clock)
        assertNull(flow.begin("Remind me for take medicine tomorrow at 8 AM"))
        assertFalse(flow.hasPending)
    }

    @Test fun taskWithoutTimeAsksForDateAndTimeThenConfirmation() {
        val flow = AlarmReminderConversation(clock)
        val first = flow.begin("Set reminder for taking medicine") as AlarmReminderFlowResult.Reply
        assertTrue(first.message.contains("date and time", ignoreCase = true))

        val time = flow.respond("tomorrow at 8 AM") as AlarmReminderFlowResult.Reply
        assertTrue(time.message.contains("Save it?"))
        val saved = flow.respond("Yes") as AlarmReminderFlowResult.Save
        assertEquals(ScheduledActionKind.REMINDER, saved.draft.kind)
        assertEquals("taking medicine", saved.draft.task)
        assertEquals("tomorrow at 8 AM", saved.draft.whenText)
        assertEquals("", saved.draft.notes)
        assertFalse(flow.hasPending)
    }

    @Test fun dateWithoutClockTimeIsKeptAndOnlyTimeIsRequested() {
        val flow = AlarmReminderConversation(clock)
        val first = flow.begin("Set reminder for take bath tomorrow") as AlarmReminderFlowResult.Reply
        assertTrue(first.message.contains("time tomorrow", ignoreCase = true))

        val confirm = flow.respond("8 AM") as AlarmReminderFlowResult.Reply
        assertTrue(confirm.message.contains("When: tomorrow 8 AM"))
        val saved = flow.respond("confirm") as AlarmReminderFlowResult.Save
        assertEquals("take bath", saved.draft.task)
        assertEquals("tomorrow 8 AM", saved.draft.whenText)
    }

    @Test fun secondForIntroducesNotesAndSkipsNotesQuestion() {
        val flow = AlarmReminderConversation(clock)
        val result = flow.begin(
            "Set reminder for tomorrow at 8 AM for take medicine for after breakfast"
        ) as AlarmReminderFlowResult.Reply
        assertTrue(result.message.contains("Save it?"))
        val saved = flow.respond("Yes") as AlarmReminderFlowResult.Save
        assertEquals("take medicine", saved.draft.task)
        assertEquals("after breakfast", saved.draft.notes)
    }

    @Test fun dateOnlyFollowUpIsRememberedAndThenAsksForClockTime() {
        val flow = AlarmReminderConversation(clock)
        val first = flow.begin("Set reminder for taking medicine") as AlarmReminderFlowResult.Reply
        assertTrue(first.message.contains("date and time", ignoreCase = true))

        val date = flow.respond("tomorrow") as AlarmReminderFlowResult.Reply
        assertTrue(date.message.contains("time tomorrow", ignoreCase = true))

        val time = flow.respond("8 AM") as AlarmReminderFlowResult.Reply
        assertTrue(time.message.contains("Save it?", ignoreCase = true))
        val confirm = time
        assertTrue(confirm.message.contains("When: tomorrow 8 AM"))
        val saved = flow.respond("Yes") as AlarmReminderFlowResult.Save
        assertEquals("tomorrow 8 AM", saved.draft.whenText)
    }

    @Test fun cancellationWorksDuringTaskAndTimePhases() {
        val taskPhase = AlarmReminderConversation(clock)
        taskPhase.begin("Set reminder tomorrow")
        assertEquals(AlarmReminderFlowResult.Cancelled, taskPhase.respond("cancel"))
        assertFalse(taskPhase.hasPending)

        val timePhase = AlarmReminderConversation(clock)
        timePhase.begin("Set reminder for taking medicine")
        assertEquals(AlarmReminderFlowResult.Cancelled, timePhase.respond("never mind"))
        assertFalse(timePhase.hasPending)

    }

    @Test fun acceptsSupportedIsoDateTimeAndRelativeDurationFormats() {
        val iso = AlarmReminderConversation(clock)
        val isoStart = iso.begin(
            "Set reminder for submit report 2026-12-22T18:30"
        ) as AlarmReminderFlowResult.Reply
        assertTrue(isoStart.message.contains("Save it?", ignoreCase = true))
        val isoConfirm = isoStart
        assertTrue(isoConfirm.message.contains("2026-12-22T18:30"))
        assertTrue(iso.respond("Yes") is AlarmReminderFlowResult.Save)

        val relative = AlarmReminderConversation(clock)
        relative.begin("Set reminder for stretch")
        val relativeNext = relative.respond("in 30 minutes") as AlarmReminderFlowResult.Reply
        assertTrue(relativeNext.message.contains("Save it?", ignoreCase = true))
        assertTrue(relative.respond("Yes") is AlarmReminderFlowResult.Save)
    }

    @Test fun acceptsBare24HourTimeAndConfirmationUsesRealLineBreaks() {
        val flow = AlarmReminderConversation(clock)
        val first = flow.begin("Set reminder for submit report tomorrow at 18:30") as AlarmReminderFlowResult.Reply
        assertTrue(first.message.contains("Save it?"))
        val confirmation = first
        assertTrue(confirmation.message.contains("Task: 📝 submit report\nWhen: tomorrow at 18:30"))
        assertFalse(confirmation.message.contains("\\n"))
        assertTrue(flow.respond("Yes") is AlarmReminderFlowResult.Save)
    }

    @Test fun alarmTypoIsAcceptedAndCancellationDoesNotSave() {
        val flow = AlarmReminderConversation(clock)
        val first = flow.begin("Set alaram for 8 PM for take tablets") as AlarmReminderFlowResult.Reply
        assertTrue(first.message.contains("Save it?"))
        assertEquals(AlarmReminderFlowResult.Cancelled, flow.respond("No"))
        assertFalse(flow.hasPending)
    }
    @Test fun explicitForTaskIsUsedDirectlyWithoutAskingForNotes() {
        val flow = AlarmReminderConversation(clock)
        val confirmation = flow.begin("Set alarm for test tomorrow at 3:57 PM") as AlarmReminderFlowResult.Reply
        assertTrue(confirmation.message.contains("Task: 📌 test"))
        assertTrue(confirmation.message.contains("Save it?"))
        assertFalse(confirmation.message.contains("notes", ignoreCase = true))
        val saved = flow.respond("Yes") as AlarmReminderFlowResult.Save
        assertEquals("test", saved.draft.task)
        assertEquals("", saved.draft.notes)
    }

    @Test fun dateAndTimeWithoutForTaskAskForTaskDescription() {
        val flow = AlarmReminderConversation(clock)
        val first = flow.begin("Set alarm for tomorrow at 8 AM") as AlarmReminderFlowResult.Reply
        assertTrue(first.message.contains("What should I call this alarm?"))
        val next = flow.respond("take a bath") as AlarmReminderFlowResult.Reply
        assertTrue(next.message.contains("Task: 🛁 take a bath"))
        assertTrue(next.message.contains("When: tomorrow at 8 AM"))
        assertTrue(flow.respond("Yes") is AlarmReminderFlowResult.Save)
    }

    @Test fun datePhraseIsNotMistakenForTaskWhenTaskIsMissing() {
        val flow = AlarmReminderConversation(clock)
        val first = flow.begin("Set reminder for tomorrow") as AlarmReminderFlowResult.Reply
        assertTrue(first.message.contains("What should I call this reminder?"))
        val next = flow.respond("pay the bill") as AlarmReminderFlowResult.Reply
        assertTrue(next.message.contains("time tomorrow", ignoreCase = true))
    }

    @Test fun confirmationUsesTaskSpecificEmoji() {
        val bath = AlarmReminderConversation(clock)
        val bathConfirmation = bath.begin("Set reminder for take a bath tomorrow at 8 AM") as AlarmReminderFlowResult.Reply
        assertTrue(bathConfirmation.message.contains("Task: 🛁 take a bath"))

        val medicine = AlarmReminderConversation(clock)
        val medicineConfirmation = medicine.begin("Set reminder for take medicine tomorrow at 8 AM") as AlarmReminderFlowResult.Reply
        assertTrue(medicineConfirmation.message.contains("Task: 💊 take medicine"))
    }

    @Test fun taskEmojiFallbackIsNeutral() {
        assertEquals("📌", taskEmojiFor("review something"))
    }
}
