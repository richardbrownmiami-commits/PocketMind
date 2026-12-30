package com.pocketmind

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class OnlineSearchCommandTest {
    @Test fun onlyExplicitOnlineSearchPrefixesAreCaptured() {
        assertEquals("who invented the telephone", OnlineSearchCommand.parse("search online who invented the telephone")?.query)
        assertEquals("weather in Delhi", OnlineSearchCommand.parse("Search web for weather in Delhi")?.query)
        assertEquals("gold price", OnlineSearchCommand.parse("search internet gold price")?.query)
        assertNull(OnlineSearchCommand.parse("who invented the telephone"))
        assertNull(OnlineSearchCommand.parse("search my messages"))
    }

    @Test fun emptyExplicitCommandIsRecognizedForUsageReply() {
        assertEquals("", OnlineSearchCommand.parse("search online")?.query)
    }

    @Test fun resultsShowExtractedAnswerBeforeSourceLinksAndIncludeSourceDates() {
        val response = JSONObject()
            .put("answer", "Alexander Graham Bell is associated with the invention of the telephone.")
            .put("results", JSONArray().put(
                JSONObject().put("title", "Telephone history")
                    .put("snippet", "Alexander Graham Bell is associated with the telephone.")
                    .put("sourceDate", "20 Nov 2026")
                    .put("sourceDateType", "Updated")
                    .put("url", "https://example.org/telephone")
            ))
        val formatted = OnlineSearchCommand.formatResults("who invented the telephone", response)
        assertTrue(formatted.startsWith(OnlineSearchCommand.MESSAGE_PREFIX))
        val payload = JSONObject(formatted.removePrefix(OnlineSearchCommand.MESSAGE_PREFIX))
        assertEquals("who invented the telephone", payload.getString("query"))
        assertTrue(payload.getString("answer").contains("Alexander Graham Bell"))
        val source = payload.getJSONArray("sources").getJSONObject(0)
        assertEquals("Telephone history", source.getString("title"))
        assertEquals("Updated", source.getString("sourceDateType"))
        assertEquals("20 Nov 2026", source.getString("sourceDate"))
        assertEquals("https://example.org/telephone", source.getString("url"))
    }

    @Test fun sourcePostedDateIsShownWhenNoUpdatedDateWasFound() {
        val response = JSONObject().put("results", JSONArray().put(
            JSONObject().put("title", "Telephone history")
                .put("sourceDate", "12 Mar 2025")
                .put("sourceDateType", "Posted")
                .put("url", "https://example.org/telephone")
        ))
        val formatted = OnlineSearchCommand.formatResults("telephone", response)
        val payload = JSONObject(formatted.removePrefix(OnlineSearchCommand.MESSAGE_PREFIX))
        val source = payload.getJSONArray("sources").getJSONObject(0)
        assertEquals("Posted", source.getString("sourceDateType"))
        assertEquals("12 Mar 2025", source.getString("sourceDate"))
    }
}
