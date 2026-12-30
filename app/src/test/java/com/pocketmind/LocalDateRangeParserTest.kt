package com.pocketmind

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class LocalDateRangeParserTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val clock = Clock.fixed(Instant.parse("2026-12-24T07:00:00Z"), zone)

    private fun bounds(expression: String): Pair<Long, Long> =
        LocalDateRangeParser.resolve(expression, clock)!!

    private fun expected(date: LocalDate): Long =
        date.atStartOfDay(zone).toInstant().toEpochMilli()

    @Test fun missingYearUsesCurrentYear() {
        assertEquals(
            expected(LocalDate.of(2026, 9, 25)) to expected(LocalDate.of(2026, 9, 26)),
            bounds("25 sept")
        )
    }

    @Test fun explicitYearIsRespected() {
        assertEquals(
            expected(LocalDate.of(2025, 12, 22)) to expected(LocalDate.of(2025, 12, 23)),
            bounds("22 dec 2025")
        )
    }

    @Test fun lastYearPhraseUsesPreviousYear() {
        assertEquals(
            expected(LocalDate.of(2025, 12, 22)) to expected(LocalDate.of(2025, 12, 23)),
            bounds("22 december last year")
        )
    }

    @Test fun numericDateUsesDayMonthYearOrder() {
        assertEquals(
            expected(LocalDate.of(2026, 12, 20)) to expected(LocalDate.of(2026, 12, 21)),
            bounds("20/12/2026")
        )
    }

    @Test fun rangeIncludesEntireTillDay() {
        assertEquals(
            expected(LocalDate.of(2026, 12, 1)) to expected(LocalDate.of(2026, 12, 25)),
            bounds("from 1 dec till today")
        )
    }

    @Test fun rangeCanEndYesterday() {
        assertEquals(
            expected(LocalDate.of(2026, 12, 1)) to expected(LocalDate.of(2026, 12, 24)),
            bounds("from 1 december to yesterday")
        )
    }

    @Test fun parserExtractsDateRangeFromChatQuestion() {
        val value = LocalDateRangeParser.extractExpression("check sms from 1 dec till today")
        assertNotNull(value)
        assertEquals("from 1 dec to today", value)
    }

    @Test fun chatParserMarksDateRangeCountAsCountIntent() {
        val intent = LocalQuestionParser().parse("how many sms from 1 dec till yesterday")
        assertNotNull(intent)
        assertEquals(LocalIntentKind.SMS, intent!!.kind)
        assertEquals(LocalQueryAction.COUNT, intent.action)
        assertEquals("from 1 dec to yesterday", intent.datePhrase)
    }

    @Test fun chatParserRecognizesExplicitPreviousYear() {
        val intent = LocalQuestionParser().parse("count calls from 22 dec last year")
        assertNotNull(intent)
        assertEquals(LocalIntentKind.CALLS, intent!!.kind)
        assertEquals(LocalQueryAction.COUNT, intent.action)
        assertEquals("22 dec last year", intent.datePhrase)
    }
}
