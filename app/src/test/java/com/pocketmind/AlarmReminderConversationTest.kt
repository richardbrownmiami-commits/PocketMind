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

    @Test fun taskWithoutTimeAsksForDateAndTimeThenNotesAndConfirmation() {
        val flow = AlarmReminderConversation(clock)
        val first = flow.begin("Set reminder for taking medicine") as AlarmReminderFlowResult.Reply
        assertTrue(first.message.contains("date and time", ignoreCase = true))

        val time = flow.respond("tomorrow at 8 AM") as AlarmReminderFlowResult.Reply
        assertTrue(time.message.contains("notes", ignoreCase = true))

        val confirm = flow.respond("No") as AlarmReminderFlowResult.Reply
        assertTrue(confirm.message.contains("Save it?"))
        val saved = flow.respond("Yes") as AlarmReminderFlowResult.Save
        assertEquals(ScheduledActionKind.REMINDER, saved.draft.kind)
        assertEquals("taking medicine", saved.draft.task)
        assertEquals("tomorrow at 8 AM", saved.draft.whenText)
        assertEquals("", saved.draft.notes)
        assertFalse(flow.hasPending)
    }

    @Test fun dateWithoutClockTimeIsKeptAndOnlyTimeIsRequested() {
        val flow = AlarmReminderConversation(clock)
        val first = flow.begin("Remind me for take bath tomorrow") as AlarmReminderFlowResult.Reply
        assertTrue(first.message.contains("time tomorrow", ignoreCase = true))

        val notes = flow.respond("8 AM") as AlarmReminderFlowResult.Reply
        assertTrue(notes.message.contains("notes", ignoreCase = true))
        val confirm = flow.respond("after breakfast") as AlarmReminderFlowResult.Reply
        assertTrue(confirm.message.contains("When: tomorrow 8 AM"))
        assertTrue(confirm.message.contains("Notes: after breakfast"))
        val saved = flow.respond("confirm") as AlarmReminderFlowResult.Save
        assertEquals("take bath", saved.draft.task)
        assertEquals("tomorrow 8 AM", saved.draft.whenText)
        assertEquals("after breakfast", saved.draft.notes)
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
        assertTrue(time.message.contains("notes", ignoreCase = true))
        val confirm = flow.respond("No") as AlarmReminderFlowResult.Reply
        assertTrue(confirm.message.contains("When: tomorrow 8 AM"))
        val saved = flow.respond("Yes") as AlarmReminderFlowResult.Save
        assertEquals("tomorrow 8 AM", saved.draft.whenText)
    }

    @Test fun cancellationWorksDuringTaskTimeAndNotesPhases() {
        val taskPhase = AlarmReminderConversation(clock)
        taskPhase.begin("Set reminder tomorrow")
        assertEquals(AlarmReminderFlowResult.Cancelled, taskPhase.respond("cancel"))
        assertFalse(taskPhase.hasPending)

        val timePhase = AlarmReminderConversation(clock)
        timePhase.begin("Set reminder for taking medicine")
        assertEquals(AlarmReminderFlowResult.Cancelled, timePhase.respond("never mind"))
        assertFalse(timePhase.hasPending)

        val notesPhase = AlarmReminderConversation(clock)
        notesPhase.begin("Set reminder for taking medicine tomorrow at 8 AM")
        assertEquals(AlarmReminderFlowResult.Cancelled, notesPhase.respond("stop this"))
        assertFalse(notesPhase.hasPending)
    }

    @Test fun acceptsSupportedIsoDateTimeAndRelativeDurationFormats() {
        val iso = AlarmReminderConversation(clock)
        val isoStart = iso.begin(
            "Set reminder for submit report 2026-12-22T18:30"
        ) as AlarmReminderFlowResult.Reply
        assertTrue(isoStart.message.contains("notes", ignoreCase = true))
        val isoConfirm = iso.respond("No") as AlarmReminderFlowResult.Reply
        assertTrue(isoConfirm.message.contains("2026-12-22T18:30"))
        assertTrue(iso.respond("Yes") is AlarmReminderFlowResult.Save)

        val relative = AlarmReminderConversation(clock)
        relative.begin("Set reminder for stretch")
        val relativeNext = relative.respond("in 30 minutes") as AlarmReminderFlowResult.Reply
        assertTrue(relativeNext.message.contains("notes", ignoreCase = true))
        assertTrue(relative.respond("No") is AlarmReminderFlowResult.Reply)
        assertTrue(relative.respond("Yes") is AlarmReminderFlowResult.Save)
    }

    @Test fun acceptsBare24HourTimeAndConfirmationUsesRealLineBreaks() {
        val flow = AlarmReminderConversation(clock)
        val first = flow.begin("Set reminder for submit report tomorrow at 18:30") as AlarmReminderFlowResult.Reply
        assertTrue(first.message.contains("Would you like to add any notes?"))
        val confirmation = flow.respond("No") as AlarmReminderFlowResult.Reply
        assertTrue(confirmation.message.contains("Task: submit report\nWhen: tomorrow at 18:30"))
        assertFalse(confirmation.message.contains("\\n"))
        assertTrue(flow.respond("Yes") is AlarmReminderFlowResult.Save)
    }

    @Test fun alarmTypoIsAcceptedAndCancellationDoesNotSave() {
        val flow = AlarmReminderConversation(clock)
        val first = flow.begin("Set alaram for 8 PM for take tablets") as AlarmReminderFlowResult.Reply
        assertTrue(first.message.contains("notes", ignoreCase = true))
        assertTrue((flow.respond("No") as AlarmReminderFlowResult.Reply).message.contains("Save it?"))
        assertEquals(AlarmReminderFlowResult.Cancelled, flow.respond("No"))
        assertFalse(flow.hasPending)
    }
}
