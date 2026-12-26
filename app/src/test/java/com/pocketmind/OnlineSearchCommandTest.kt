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
        assertTrue(formatted.contains("Alexander Graham Bell"))
        assertTrue(formatted.indexOf("Alexander Graham Bell") < formatted.indexOf("Sources:"))
        assertTrue(formatted.contains("Telephone history"))
        assertTrue(formatted.contains("Updated: 20 Nov 2026"))
        assertTrue(formatted.contains("https://example.org/telephone"))
    }

    @Test fun displaysAtMostThreeSourcesByDefault() {
        val results = JSONArray()
        for (index in 1..5) {
            results.put(JSONObject()
                .put("title", "Source $index")
                .put("url", "https://example.org/$index"))
        }
        val formatted = OnlineSearchCommand.formatResults("test query",
            JSONObject().put("results", results))
        assertTrue(formatted.contains("Source 1"))
        assertTrue(formatted.contains("Source 2"))
        assertTrue(formatted.contains("Source 3"))
        assertTrue(!formatted.contains("Source 4"))
        assertTrue(!formatted.contains("Source 5"))
    }

    @Test fun sourcePostedDateIsShownWhenNoUpdatedDateWasFound() {
        val response = JSONObject().put("results", JSONArray().put(
            JSONObject().put("title", "Telephone history")
                .put("sourceDate", "12 Mar 2025")
                .put("sourceDateType", "Posted")
                .put("url", "https://example.org/telephone")
        ))
        val formatted = OnlineSearchCommand.formatResults("telephone", response)
        assertTrue(formatted.contains("Posted: 12 Mar 2025"))
    }
}
