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

    @Test fun extractsArticleBodyWithoutNavigationOrHomepageBoilerplate() {
        val service = SkyFetchService(hostAllowed = { true }, resolveHost = { emptyList() })
        val article = "This is the actual report about a major event. ".repeat(8)
        val html = "<html><body><nav>Top stories and navigation links</nav><article><h1>Report</h1><p>$article</p></article><footer>Subscribe and follow us</footer></body></html>"
        val extracted = service.extractArticleText(html)
        assertTrue(extracted.contains("actual report"))
        assertTrue(!extracted.contains("Top stories"))
        assertTrue(!extracted.contains("Subscribe"))
    }

    @Test fun refusesToTreatGenericHomepageTextAsArticleContent() {
        val service = SkyFetchService(hostAllowed = { true }, resolveHost = { emptyList() })
        val html = "<html><body><nav>News Politics Sports</nav><main>Latest headlines today around the world. ".repeat(10) + "</main></body></html>"
        assertTrue(service.extractArticleText(html).isEmpty())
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
