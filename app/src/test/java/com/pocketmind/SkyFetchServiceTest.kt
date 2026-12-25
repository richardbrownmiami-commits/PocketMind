package com.pocketmind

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
        assertTrue(service.extractAnswer("the and or", listOf("Page" to "A sufficiently long sentence with several words in it, which should not be selected." )).isEmpty())
    }
}
