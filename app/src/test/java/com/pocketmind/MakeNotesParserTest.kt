package com.pocketmind

import com.pocketmind.attention.MakeNotesParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MakeNotesParserTest {
    @Test fun splitsExampleIntoTwoChecklistTasks() {
        val parsed = MakeNotesParser.parse(
            "Make a note for to work on this and read a book"
        )
        assertNotNull(parsed)
        assertEquals(
            listOf("Need to work on this", "Need to read a book"),
            parsed!!.tasks
        )
    }

    @Test fun acceptsAllThreeTaskCommandPrefixes() {
        assertEquals(
            listOf("Need to read a book"),
            MakeNotesParser.parse("make note for read a book")!!.tasks
        )
        assertEquals(
            listOf("Need to read a book"),
            MakeNotesParser.parse("remind me for read a book")!!.tasks
        )
    }

    @Test fun acceptsPluralMakeNotesAndCommaSeparatedTasks() {
        val parsed = MakeNotesParser.parse(
            "make notes for finish the report, call Alex; buy groceries"
        )
        assertEquals(
            listOf("Need to finish the report", "Need to call Alex", "Need to buy groceries"),
            parsed!!.tasks
        )
    }

    @Test fun commandMustStartTheMessageAndUseFor() {
        assertNull(MakeNotesParser.parse("Please remember to make a note for read a book"))
        val parsed = MakeNotesParser.parse("make a note read a book")
        assertNotNull(parsed)
        assertTrue(parsed!!.needsForPhrase)
        assertTrue(parsed.tasks.isEmpty())
    }

    @Test fun doesNotCreateBlankTasks() {
        val parsed = MakeNotesParser.parse("make a note for to and ,")
        assertTrue(parsed!!.tasks.isEmpty())
    }

    @Test fun repeatedTestKeywordSchedulesTwoMinuteTestPrompt() {
        assertTrue(TaskPromptScheduler.hasRepeatedTestKeyword("Need to test test"))
        assertTrue(TaskPromptScheduler.hasRepeatedTestKeyword("TEST something test"))
        assertFalse(TaskPromptScheduler.hasRepeatedTestKeyword("Need to test this"))
        assertFalse(TaskPromptScheduler.hasRepeatedTestKeyword("Need to contest this"))
        assertEquals(122_000L, TaskPromptScheduler.testPromptAt(2_000L))
    }
}
