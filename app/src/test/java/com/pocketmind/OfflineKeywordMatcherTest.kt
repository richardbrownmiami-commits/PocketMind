package com.pocketmind

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineKeywordMatcherTest {
    private val matcher = OfflineKeywordMatcher(
        javaClass.classLoader!!.getResource("pocketmind/keyword_index.json")!!.readText()
    )

    @Test fun reportCardSentenceDoesNotActivate() {
        val result = matcher.match("I checked today my report card")
        assertEquals(30, result.score)
        assertEquals(OfflineMatchStatus.NO_MATCH, result.status)
    }

    @Test fun actionAndAppAloneDoNotActivate() {
        val result = matcher.match("Check WhatsApp on another phone")
        assertEquals(60, result.score)
        assertEquals(OfflineMatchStatus.NO_MATCH, result.status)
    }

    @Test fun notificationRequestAsksForMissingDuration() {
        val result = matcher.match("Check WhatsApp notifications")
        assertEquals(90, result.score)
        assertEquals(OfflineMatchStatus.CLARIFY, result.status)
        assertEquals("whatsapp", result.source)
        assertTrue(result.clarification!!.contains("duration"))
    }

    @Test fun senderAndGenericMessagesAskWhichDataPage() {
        val result = matcher.match("Show Rahul messages")
        assertEquals(90, result.score)
        assertEquals("rahul", result.sender)
        assertEquals(OfflineMatchStatus.CLARIFY, result.status)
        assertTrue(result.clarification!!.contains("Which source"))
    }

    @Test fun twoWordCallRequestDoesNotRunAndAsksForDetails() {
        val result = matcher.match("Check calls")
        assertEquals(60, result.score)
        assertEquals(OfflineMatchStatus.CLARIFY, result.status)
        assertTrue(result.clarification!!.contains("missed, received or answered"))
    }

    @Test fun completeCallQueryIsReady() {
        val result = matcher.match("Show missed calls today")
        assertEquals(100, result.score)
        assertEquals(OfflineMatchStatus.READY, result.status)
        assertEquals("MISSED", result.callStatus)
        assertEquals("today", result.duration)
    }

    @Test fun followUpAnswersFillMissingCallFields() {
        val first = matcher.match("Check calls")
        assertEquals(OfflineMatchStatus.CLARIFY, first.status)
        val completed = matcher.match("Missed calls today", first)
        assertEquals(OfflineMatchStatus.READY, completed.status)
        assertEquals("MISSED", completed.callStatus)
        assertEquals("today", completed.duration)
    }

    @Test fun followUpDurationCompletesBankNotificationQuery() {
        val first = matcher.match("Show bank notifications")
        assertEquals(OfflineMatchStatus.CLARIFY, first.status)
        val completed = matcher.match("last 4 hours", first)
        assertEquals(OfflineMatchStatus.READY, completed.status)
        assertEquals("bank", completed.source)
        assertEquals("last 4 hours", completed.duration)
    }

    @Test fun durationAnswerIsNormalizedToPastRange() {
        val first = matcher.match("Show bank notifications")
        val completed = matcher.match("in 4 hours", first)
        assertEquals(OfflineMatchStatus.READY, completed.status)
        assertEquals("last 4 hours", completed.duration)
    }

    @Test fun followUpChoosesSourceForGenericMessages() {
        val first = matcher.match("Show Rahul messages")
        val source = matcher.match("WhatsApp", first)
        assertEquals(OfflineMatchStatus.CLARIFY, source.status)
        assertEquals("NOTIFICATIONS", source.category)
        assertEquals("whatsapp", source.source)
        assertEquals("rahul", source.sender)
    }

    @Test fun negatedRequestIsBlocked() {
        val result = matcher.match("Don't show my WhatsApp notifications")
        assertEquals(OfflineMatchStatus.BLOCKED, result.status)
    }

    @Test fun unrelatedStopWordInsideAnotherWordDoesNotBlock() {
        val result = matcher.match("Show my notifications today")
        assertTrue(result.status != OfflineMatchStatus.BLOCKED)
    }
}
