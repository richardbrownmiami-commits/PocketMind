package com.pocketmind

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FoundationTest {
    @Test fun calculatorUsesPrecedenceAndParentheses() {
        assertEquals("14", Calculator.evaluate("2 + 3 * 4"))
        assertEquals("20", Calculator.evaluate("(2 + 3) * 4"))
        assertEquals("-2.5", Calculator.evaluate("-(5 / 2)"))
    }
    @Test fun calculatorRejectsInvalidInput() {
        assertTrue(runCatching { Calculator.evaluate("1 / 0") }.isFailure)
        assertTrue(runCatching { Calculator.evaluate("1 + system(2)") }.isFailure)
        assertTrue(runCatching { Calculator.evaluate("1".repeat(300)) }.isFailure)
    }
    @Test fun redactsOtpAndCardNumbers() {
        val safe = PrivacyRedactor.redact("OTP: 123456 card 4111111111111111")
        assertTrue(safe.contains("[REDACTED OTP]"))
        assertTrue(safe.contains("[REDACTED CARD/ACCOUNT]"))
        assertTrue(!safe.contains("123456"))
        assertTrue(!safe.contains("4111111111111111"))
    }
    @Test fun onlyParsesExplicitLocalTime() {
        assertEquals("2026-12-24T18:30", LocalTimeParser.parseIsoLocalDateTime("2026-12-24T18:30").toString())
        assertTrue(runCatching { LocalTimeParser.parseIsoLocalDateTime("tomorrow evening") }.isFailure)
    }
}
