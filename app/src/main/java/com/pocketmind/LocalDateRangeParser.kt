package com.pocketmind

import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.Locale

/**
 * Resolves explicit calendar dates used in local SMS/call/notification questions.
 * A missing year means the current calendar year; "last year" means current year - 1.
 * Returned bounds are local-midnight inclusive / next-local-midnight exclusive.
 */
internal object LocalDateRangeParser {
    private const val MONTH = "(?:jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|jun(?:e)?|jul(?:y)?|aug(?:ust)?|sep(?:t|tember)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)"
    private const val YEAR = "(?:\\\\d{4}|last\\\\s+year|this\\\\s+year)"
    private const val TEXT_DATE = "\\\\d{1,2}(?:st|nd|rd|th)?\\\\s+$MONTH(?:\\\\s+$YEAR)?"
    private const val NUMERIC_DATE = "\\\\d{1,2}[/-]\\\\d{1,2}(?:[/-]\\\\d{2,4})?"
    private const val DATE_ATOM = "(?:today|yesterday|$TEXT_DATE|$NUMERIC_DATE)"

    fun extractExpression(normalizedText: String): String? {
        val range = Regex(
            "\\\\bfrom\\\\s+($DATE_ATOM)\\\\s+(?:to|till|until)\\\\s+($DATE_ATOM)\\\\b",
            RegexOption.IGNORE_CASE
        ).find(normalizedText)
        if (range != null) return "from \${range.groupValues[1]} to \${range.groupValues[2]}"

        val date = Regex("\\\\b$DATE_ATOM\\\\b", RegexOption.IGNORE_CASE).find(normalizedText)
        return date?.value
    }

    fun resolve(expression: String, clock: Clock): Pair<Long, Long>? {
        val zone = clock.zone
        val today = Instant.ofEpochMilli(clock.millis()).atZone(zone).toLocalDate()
        val rangeMatch = Regex(
            "^\\\\s*from\\\\s+($DATE_ATOM)\\\\s+(?:to|till|until)\\\\s+($DATE_ATOM)\\\\s*$",
            RegexOption.IGNORE_CASE
        ).matchEntire(expression)
        val start: LocalDate
        val end: LocalDate
        if (rangeMatch != null) {
            start = parseDate(rangeMatch.groupValues[1], today) ?: return null
            end = parseDate(rangeMatch.groupValues[2], today) ?: return null
            require(!end.isBefore(start)) { "The end date is before the start date." }
        } else {
            start = parseDate(expression, today) ?: return null
            end = start
        }
        return start.atStartOfDay(zone).toInstant().toEpochMilli() to
            end.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    }

    private fun parseDate(raw: String, today: LocalDate): LocalDate? {
        val value = raw.trim().lowercase(Locale.ROOT)
        if (value == "today") return today
        if (value == "yesterday") return today.minusDays(1)

        val numeric = Regex("^(\\\\d{1,2})[/-](\\\\d{1,2})(?:[/-](\\\\d{2,4}))?$").matchEntire(value)
        if (numeric != null) {
            val day = numeric.groupValues[1].toInt()
            val month = numeric.groupValues[2].toInt()
            val yearText = numeric.groupValues[3]
            val year = resolveYear(yearText, today.year) ?: today.year
            return runCatching { LocalDate.of(year, month, day) }.getOrNull()
        }

        val textual = Regex(
            "^(\\\\d{1,2})(?:st|nd|rd|th)?\\\\s+($MONTH)(?:\\\\s+(\\\\d{4}|last\\\\s+year|this\\\\s+year))?$",
            RegexOption.IGNORE_CASE
        ).matchEntire(value) ?: return null
        val day = textual.groupValues[1].toInt()
        val month = monthNumber(textual.groupValues[2]) ?: return null
        val year = resolveYear(textual.groupValues[3], today.year) ?: today.year
        return runCatching { LocalDate.of(year, month, day) }.getOrNull()
    }

    private fun resolveYear(raw: String, currentYear: Int): Int? = when (raw.trim().lowercase(Locale.ROOT)) {
        "" -> currentYear
        "last year" -> currentYear - 1
        "this year" -> currentYear
        else -> raw.toIntOrNull()?.let { if (it in 100..999) 2000 + it else it }
    }

    private fun monthNumber(raw: String): Int? = when (raw.lowercase(Locale.ROOT).take(3)) {
        "jan" -> 1
        "feb" -> 2
        "mar" -> 3
        "apr" -> 4
        "may" -> 5
        "jun" -> 6
        "jul" -> 7
        "aug" -> 8
        "sep" -> 9
        "oct" -> 10
        "nov" -> 11
        "dec" -> 12
        else -> null
    }
}
