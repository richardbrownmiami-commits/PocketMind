package com.pocketmind

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

class FoundationTest {
    @Test fun calculatorUsesPrecedenceAndParentheses() {
        assertEquals("14", Calculator.evaluate("2 + 3 * 4"))
        assertEquals("20", Calculator.evaluate("(2 + 3) * 4"))
        assertEquals("-2.5", Calculator.evaluate("-(5 / 2)"))
    }

    @Test fun calculatorSupportsPercentPowerAndSquareRoot() {
        assertEquals("360", Calculator.evaluate("15% of 2400"))
        assertEquals("360", Calculator.evaluate("2400 * 15%"))
        assertEquals("625", Calculator.evaluate("5 ^ 4"))
        assertEquals("0.25", Calculator.evaluate("2 ^ -2"))
        assertEquals("12", Calculator.evaluate("sqrt(144)"))
        assertEquals("3", Calculator.evaluate("√9"))
        assertEquals("50", Calculator.evaluate("(10 + 15)% of 200"))
    }

    @Test fun calculatorRejectsInvalidOrUnsafeInput() {
        listOf("1 / 0", "1 + system(2)", "1".repeat(300), "sqrt(-1)", "2 ^ 1.5", "0 ^ -1")
            .forEach { expression -> assertTrue("Should reject $expression", runCatching { Calculator.evaluate(expression) }.isFailure) }
    }

    @Test fun redactsRealisticOtpSmsAndCardFormats() {
        val messages = listOf(
            "Your OTP is 123456. Do not share it.",
            "Your verification code: 482913",
            "Use PIN 1234 to confirm.",
            "CVV: 1234",
            "Your card 4111 1111 1111 1111 was used",
            "Payment with card 4111-1111-1111-1111 declined"
        )
        messages.forEach { message ->
            val redacted = PrivacyRedactor.redact(message)
            assertTrue("Secret remained in: $redacted", !redacted.contains(Regex("\\d{4}")))
            assertTrue("Message should be redacted: $message", redacted.contains("[REDACTED"))
        }
    }

    @Test fun redactsCardAndAccountNumbersWithoutTouchingOrdinaryText() {
        val original = "Account number: 123456789012. Reference 2026. Thank you."
        val safe = PrivacyRedactor.redact(original)
        assertTrue(safe.contains("[REDACTED ACCOUNT]"))
        assertTrue(!safe.contains("123456789012"))
        assertTrue(safe.contains("Reference 2026"))
    }

    @Test fun parsesNaturalTimePhrasesUsingInjectedClock() {
        val zone = ZoneId.of("America/New_York")
        val clock = Clock.fixed(Instant.parse("2026-12-02T15:30:00Z"), zone)
        fun duration(phrase: String) = LocalTimeParser.parse(phrase, clock)
        val today = duration("today")
        assertEquals(Instant.parse("2026-12-02T05:00:00Z").toEpochMilli(), today.startMillis)
        assertEquals(Instant.parse("2026-12-03T04:59:59.999Z").toEpochMilli(), today.endMillis)
        assertEquals(24 * 60 * 60 * 1000L, today.endMillis - today.startMillis + 1)
        assertEquals(2 * 60 * 60 * 1000L, duration("last 2 hours").endMillis - duration("last 2 hours").startMillis)
        assertEquals(Instant.parse("2026-12-02T15:40:00Z").toEpochMilli(), duration("in 10 minutes").startMillis)
        assertEquals(Instant.parse("2026-12-02T21:30:00Z").toEpochMilli(), duration("in 6 hours").startMillis)
        assertEquals(Instant.parse("2026-12-03T05:00:00Z").toEpochMilli(), duration("tomorrow").startMillis)
        assertTrue(duration("tonight").startMillis < duration("tonight").endMillis)
        assertTrue(duration("yesterday evening").startMillis < duration("yesterday evening").endMillis)
        assertTrue(duration("this morning").startMillis < duration("this morning").endMillis)
        assertTrue(duration("last night").startMillis < duration("last night").endMillis)
        assertTrue(duration("after lunch").startMillis < duration("after lunch").endMillis)
        assertTrue(duration("last week").startMillis < duration("last week").endMillis)
        assertEquals(Instant.parse("2026-12-07T05:00:00Z").toEpochMilli(), duration("Monday").startMillis)
    }

    @Test fun dayRangesRespectSpringAndAutumnDstTransitions() {
        val zone = ZoneId.of("America/New_York")
        val springClock = Clock.fixed(Instant.parse("2026-03-08T16:00:00Z"), zone)
        val spring = LocalTimeParser.parse("today", springClock)
        assertEquals(Duration.ofHours(23).toMillis(), spring.endMillis - spring.startMillis + 1)

        val autumnClock = Clock.fixed(Instant.parse("2026-11-01T17:00:00Z"), zone)
        val autumn = LocalTimeParser.parse("today", autumnClock)
        assertEquals(Duration.ofHours(25).toMillis(), autumn.endMillis - autumn.startMillis + 1)
    }

    @Test fun parserHandlesMidnightAndRejectsUnknownPhrases() {
        val zone = ZoneId.of("Asia/Kolkata")
        val clock = Clock.fixed(Instant.parse("2026-12-02T18:31:00Z"), zone) // 00:01 local
        val yesterday = LocalTimeParser.parse("yesterday", clock)
        val today = LocalTimeParser.parse("today", clock)
        assertEquals(1L, today.startMillis - yesterday.endMillis)
        assertTrue(runCatching { LocalTimeParser.parse("sometime soon", clock) }.isFailure)
        assertEquals("2026-12-24T18:30", LocalTimeParser.parseIsoLocalDateTime("2026-12-24T18:30").toString())
    }
}
