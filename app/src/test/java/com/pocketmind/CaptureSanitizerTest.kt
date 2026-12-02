package com.pocketmind

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureSanitizerTest {
    @Test fun redactsOtpAndKeepsCapturedTextWithinLimit() {
        val safe = CaptureSanitizer.safeText("OTP 123456 " + "x".repeat(100), 24)
        assertTrue(safe.contains("[REDACTED CODE]") || safe.length == 24)
        assertTrue(safe.length <= 24)
        assertFalse(safe.contains("123456"))
    }

    @Test fun handlesNullAndBlankText() {
        assertEquals("", CaptureSanitizer.safeText(null))
        assertEquals("", CaptureSanitizer.safeText(""))
        assertEquals("", CaptureSanitizer.safeText("   "))
    }

    @Test fun rejectsUnboundedCaptureLimits() {
        assertTrue(runCatching { CaptureSanitizer.safeText("hello", 9000) }.isFailure)
        assertTrue(runCatching { CaptureSanitizer.safeText("hello", 0) }.isFailure)
    }
}
