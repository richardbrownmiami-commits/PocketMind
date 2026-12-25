package com.pocketmind

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SkyFetchServiceTest {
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
