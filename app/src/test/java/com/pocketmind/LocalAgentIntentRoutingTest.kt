package com.pocketmind

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LocalAgentIntentRoutingTest {
    private val parser = LocalQuestionParser()

    @Test
    fun inferredIntentUnderstandsParaphraseWithoutEntityKeyword() {
        val result = parser.parse(
            "did somebody try to reach me earlier",
            inferredKind = LocalIntentKind.CALLS
        )
        assertEquals(LocalIntentKind.CALLS, result?.kind)
    }

    @Test
    fun inferredIntentRetainsExistingSlotsAndActions() {
        val result = parser.parse(
            "how many unread alerts came in today",
            inferredKind = LocalIntentKind.NOTIFICATIONS
        )
        assertEquals(LocalIntentKind.NOTIFICATIONS, result?.kind)
        assertEquals(LocalQueryAction.COUNT, result?.action)
        assertEquals(true, result?.unreadOnly)
        assertEquals("today", result?.datePhrase)
    }

    @Test
    fun inferredIntentDoesNotTurnDefinitionsIntoDatabaseLookups() {
        assertNull(parser.parse("what is an sms message", inferredKind = LocalIntentKind.SMS))
    }

    @Test
    fun inferredIntentDoesNotTurnAdviceIntoDatabaseLookups() {
        assertNull(parser.parse("how do i send a text message", inferredKind = LocalIntentKind.SMS))
    }


    @Test
    fun inferredIntentDoesNotTurnStatementsIntoDatabaseLookups() {
        assertNull(parser.parse("I like calls", inferredKind = LocalIntentKind.CALLS))
        assertNull(parser.parse("notifications are annoying", inferredKind = LocalIntentKind.NOTIFICATIONS))
    }

    @Test
    fun vectorizerUsesTrainingVocabularyAndBinaryFeatures() {
        val vector = LocalAgentIntentClassifier.vectorize(
            "Calls, CALLS and messages!",
            mapOf("calls" to 0, "messages" to 1, "calls__and" to 2, "and__messages" to 3)
        )
        assertEquals(1f, vector[0])
        assertEquals(1f, vector[1])
        assertEquals(1f, vector[2])
        assertEquals(1f, vector[3])
    }
}
