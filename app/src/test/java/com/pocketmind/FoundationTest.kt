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

    @Test fun onlyParsesExplicitLocalTime() {
        assertEquals("2026-12-24T18:30", LocalTimeParser.parseIsoLocalDateTime("2026-12-24T18:30").toString())
        assertTrue(runCatching { LocalTimeParser.parseIsoLocalDateTime("tomorrow evening") }.isFailure)
    }
}
