package com.pocketmind

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutomationEventMatcherTest {
    private fun rule(
        sources: List<String> = listOf("SMS"), keywords: List<String> = listOf("payment due"),
        matchAll: Boolean = false, callTypes: List<String> = emptyList(), sender: String = "",
        contact: String = "", number: String = "", app: String = "", excluded: List<String> = emptyList()
    ) = JSONObject().put("enabled", true).put("scheduleMode", "On match")
        .put("sources", JSONArray(sources)).put("keywords", JSONArray(keywords)).put("matchAll", matchAll)
        .put("callTypes", JSONArray(callTypes)).put("senderNameFilter", sender).put("contactFilter", contact)
        .put("senderFilter", number).put("appFilter", app).put("excludedWords", JSONArray(excluded))

    @Test fun phraseMatchingIsCaseInsensitive() {
        assertTrue(AutomationEventMatcher.matches(rule(), AutomationMatchEvent("SMS", text = "Your PAYMENT DUE date is tomorrow", timestamp = 100L)))
    }

    @Test fun anyAndAllKeywordModesAreRespected() {
        val event = AutomationMatchEvent("SMS", text = "electricity bill due", timestamp = 100L)
        assertTrue(AutomationEventMatcher.matches(rule(keywords = listOf("electricity", "water")), event))
        assertFalse(AutomationEventMatcher.matches(rule(keywords = listOf("electricity", "water"), matchAll = true), event))
    }

    @Test fun excludedWordsBlockMatchingText() {
        val event = AutomationMatchEvent("SMS", text = "payment due - already paid", timestamp = 100L)
        assertFalse(AutomationEventMatcher.matches(rule(excluded = listOf("already paid")), event))
    }

    @Test fun senderNumberAndAppFiltersAreChecked() {
        val sms = AutomationMatchEvent("SMS", text = "payment due", number = "+1 305 555 0100", timestamp = 100L)
        assertTrue(AutomationEventMatcher.matches(rule(number = "5550100"), sms))
        assertFalse(AutomationEventMatcher.matches(rule(number = "5559999"), sms))
        val notification = AutomationMatchEvent("App notifications", text = "payment due", appName = "Bank App", packageName = "com.bank", timestamp = 100L)
        assertTrue(AutomationEventMatcher.matches(rule(sources = listOf("App notifications"), app = "bank"), notification))
    }

    @Test fun callsMatchByTypeAndNumberWithoutMessageText() {
        val event = AutomationMatchEvent("Calls", number = "+1 305 555 0100", callType = "Missed", timestamp = 100L)
        assertTrue(AutomationEventMatcher.matches(rule(sources = listOf("Calls"), keywords = emptyList(), callTypes = listOf("Missed"), number = "5550100"), event))
        assertFalse(AutomationEventMatcher.matches(rule(sources = listOf("Calls"), keywords = emptyList(), callTypes = listOf("Incoming")), event))
    }
}
