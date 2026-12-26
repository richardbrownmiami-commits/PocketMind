package com.pocketmind

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import okhttp3.HttpUrl.Companion.toHttpUrl

class SkyFetchServiceTest {
    @Test fun parsesGoogleStyleRedirectLinksFromPublicHtml() {
        val service = SkyFetchService(hostAllowed = { true }, resolveHost = { emptyList() })
        val base = "https://www.google.com/search?q=android".toHttpUrl()
        val rows = service.parsePublicSearchHtml(
            """<a href="/url?q=https%3A%2F%2Fdeveloper.android.com%2Fguide">Android guide</a>""",
            base,
            setOf("google.com")
        )
        assertEquals(1, rows.length())
        assertEquals("https://developer.android.com/guide", rows.getJSONObject(0).getString("url"))
    }

    @Test fun rejectsSearchEngineSelfLinksFromPublicHtml() {
        val service = SkyFetchService(hostAllowed = { true }, resolveHost = { emptyList() })
        val base = "https://search.brave.com/search?q=android".toHttpUrl()
        val rows = service.parsePublicSearchHtml(
            """<a href="https://search.brave.com/search?q=other">More search</a><a href="https://example.org/page">Example result</a>""",
            base,
            setOf("search.brave.com", "brave.com")
        )
        assertEquals(1, rows.length())
        assertEquals("https://example.org/page", rows.getJSONObject(0).getString("url"))
    }

    @Test fun decodesNamedAndNumericHtmlEntitiesInExtractedText() {
        val service = SkyFetchService(hostAllowed = { true }, resolveHost = { emptyList() })
        assertEquals("It's a useful guide — updated © 2026",
            service.cleanHtml("It&#x27;s a useful guide &mdash; updated &copy; 2026"))
        assertEquals("A & B < C", service.cleanHtml("A &amp; B &lt; C"))
    }

    @Test fun ranksQueryRelevantSourcesBeforeApplyingThreeSourceLimit() {
        val service = SkyFetchService(hostAllowed = { true }, resolveHost = { emptyList() })
        val unrelated = JSONArray().put(JSONObject()
            .put("title", "General homepage").put("url", "https://example.org/home").put("snippet", "Welcome"))
        val relevant = JSONArray().put(JSONObject()
            .put("title", "Android 11 permissions guide").put("url", "https://developer.android.com/guide")
            .put("snippet", "Android permissions overview"))
        val results = service.mergeResults(listOf(unrelated, relevant), "Android 11 permissions")
        assertEquals(2, results.length())
        assertEquals("Android 11 permissions guide", results.getJSONObject(0).getString("title"))
    }

    @Test fun removesTrackingParametersWhenDeduplicatingSources() {
        val service = SkyFetchService(hostAllowed = { true }, resolveHost = { emptyList() })
        val first = JSONArray().put(JSONObject().put("title", "Article")
            .put("url", "https://example.org/story?utm_source=one"))
        val second = JSONArray().put(JSONObject().put("title", "Same article")
            .put("url", "https://example.org/story?utm_source=two"))
        val results = service.mergeResults(listOf(first, second), "story")
        assertEquals(1, results.length())
        assertEquals("https://example.org/story", results.getJSONObject(0).getString("url"))
    }

    @Test fun extractsQueryRelevantPassagesFromFetchedPageText() {
        val service = SkyFetchService(hostAllowed = { true }, resolveHost = { emptyList() })
        val answer = service.extractAnswer(
            "who invented the telephone",
            listOf(
                "History" to "The telephone changed communication around the world. Alexander Graham Bell is widely credited with patenting the first practical telephone in 1876. His work helped establish long-distance voice communication."
            )
        )
        assertTrue(answer.contains("Alexander Graham Bell"))
        assertTrue(answer.contains("1876"))
    }

    @Test fun prefersSentencesCoveringMoreQueryTermsOverRepeatedSingleTerms() {
        val service = SkyFetchService(hostAllowed = { true }, resolveHost = { emptyList() })
        val answer = service.extractAnswer(
            "invented telephone",
            listOf("History" to
                "The telephone telephone telephone transformed communication around the world for many people. " +
                "Alexander Graham Bell invented the telephone and patented an early practical design.")
        )
        assertTrue(answer.indexOf("Alexander Graham Bell") >= 0)
        assertTrue(answer.indexOf("Alexander Graham Bell") < answer.indexOf("The telephone telephone"))
    }

    @Test fun returnsNoExtractiveAnswerWhenThereAreNoQueryTerms() {
        val service = SkyFetchService(hostAllowed = { true }, resolveHost = { emptyList() })
        assertTrue(service.extractAnswer("the and or", listOf("Page" to "A sufficiently long sentence with several words in it, which should not be selected.")).isEmpty())
    }

    @Test fun extractsPublishedAndUpdatedDatesFromPageMetadata() {
        val dates = SourceDateExtractor.fromHtml(
            """<meta property="article:published_time" content="2025-03-12T10:00:00Z"><meta property="article:modified_time" content="2026-11-20T08:30:00Z">"""
        )
        assertEquals("12 Mar 2025", dates.published)
        assertEquals("20 Nov 2026", dates.updated)
    }

    @Test fun fallsBackToPostedDateWhenPageHasNoUpdatedDate() {
        val dates = SourceDateExtractor.fromHtml(
            """<meta property="article:published_time" content="2025-03-12T10:00:00Z">"""
        )
        assertEquals("12 Mar 2025", dates.published)
        assertEquals(null, dates.updated)
    }

    @Test fun readsSchemaOrgDatesWhenMetaTagsAreAbsent() {
        val dates = SourceDateExtractor.fromHtml(
            """<script type="application/ld+json">{"datePublished":"2025-03-12","dateModified":"2026-11-20"}</script>"""
        )
        assertEquals("12 Mar 2025", dates.published)
        assertEquals("20 Nov 2026", dates.updated)
    }
}
