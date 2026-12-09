package com.pocketmind

import java.math.BigDecimal
import java.math.MathContext
import java.time.Clock
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.temporal.TemporalAdjusters

/** Deterministic arithmetic parser: deliberately does not use eval or a scripting engine. */
object Calculator {
    private val mc = MathContext.DECIMAL64

    fun evaluate(expression: String): String {
        require(expression.length <= 256) { "Expression is too long" }
        val normalized = expression.replace(Regex("(?i)\\bof\\b"), "*")
        val result = Parser(normalized).parse()
        require(result.abs() <= BigDecimal("1E100")) { "Result is out of range" }
        return result.stripTrailingZeros().toPlainString()
    }

    private class Parser(private val source: String) {
        private var pos = 0
        fun parse(): BigDecimal {
            val value = expression()
            spaces()
            require(pos == source.length) { "Unexpected character at position $pos" }
            return value
        }
        private fun expression(): BigDecimal {
            var value = term()
            while (true) {
                spaces()
                value = when {
                    take('+') -> value.add(term(), mc)
                    take('-') -> value.subtract(term(), mc)
                    else -> return value
                }
            }
        }
        private fun term(): BigDecimal {
            var value = unary()
            while (true) {
                spaces()
                value = when {
                    take('*') || take('×') -> value.multiply(unary(), mc)
                    take('/') || take('÷') -> {
                        val divisor = unary()
                        require(divisor.compareTo(BigDecimal.ZERO) != 0) { "Division by zero" }
                        value.divide(divisor, mc)
                    }
                    else -> return value
                }
            }
        }
        private fun unary(): BigDecimal {
            spaces()
            if (take('+')) return unary()
            if (take('-')) return unary().negate()
            if (source.regionMatches(pos, "sqrt", 0, 4, ignoreCase = true)) {
                pos += 4
                val value = unary()
                require(value.signum() >= 0) { "Square root of a negative number" }
                return squareRoot(value)
            }
            if (take('√')) {
                val value = unary()
                require(value.signum() >= 0) { "Square root of a negative number" }
                return squareRoot(value)
            }
            return power()
        }
        private fun power(): BigDecimal {
            var value = primary()
            spaces()
            if (take('^')) {
                val exponent = unary()
                require(exponent.stripTrailingZeros().scale() <= 0) { "Exponent must be an integer" }
                require(exponent.abs() <= BigDecimal("1000")) { "Exponent is too large" }
                val n = exponent.toInt()
                value = if (n >= 0) value.pow(n, mc) else {
                    require(value.compareTo(BigDecimal.ZERO) != 0) { "Division by zero" }
                    BigDecimal.ONE.divide(value.pow(-n, mc), mc)
                }
            }
            return value
        }
        private fun primary(): BigDecimal {
            spaces()
            val value: BigDecimal
            if (take('(')) {
                value = expression()
                spaces()
                require(take(')')) { "Missing closing parenthesis" }
            } else {
                val start = pos
                var dot = false
                while (pos < source.length) {
                    val c = source[pos]
                    if (c.isDigit()) pos++
                    else if (c == '.' && !dot) { dot = true; pos++ }
                    else break
                }
                require(pos > start && source.substring(start, pos) != ".") {
                    "Expected a number at position $pos"
                }
                value = source.substring(start, pos).toBigDecimal()
            }
            var scaled = value
            spaces()
            while (take('%')) scaled = scaled.divide(BigDecimal("100"), mc)
            return scaled
        }
        private fun squareRoot(value: BigDecimal): BigDecimal {
            if (value.compareTo(BigDecimal.ZERO) == 0) return BigDecimal.ZERO
            var guess = BigDecimal(Math.sqrt(value.toDouble()).toString())
            repeat(32) {
                val next = guess.add(value.divide(guess, mc), mc).divide(BigDecimal("2"), mc)
                if (next.compareTo(guess) == 0) return next
                guess = next
            }
            return guess
        }
        private fun spaces() { while (pos < source.length && source[pos].isWhitespace()) pos++ }
        private fun take(c: Char): Boolean {
            if (pos < source.length && source[pos] == c) { pos++; return true }
            return false
        }
    }
}

/** Redacts one-time codes and payment-card numbers before persistence or model submission. */
object PrivacyRedactor {
    private val rules = listOf(
        Regex("(?i)\\b(?:otp|one[- ]time code|verification code|verify code|code|pin|cvv)\\b\\s*(?:is|:|=|-)?\\s*(?:[:=-]\\s*)?\\d(?:[\\s-]*\\d){3,7}\\b") to "[REDACTED CODE]",
        Regex("(?<!\\d)(?:\\d[ -]?){12,18}\\d(?!\\d)") to "[REDACTED CARD]",
        Regex("(?i)\\b(?:account|acct)\\s*(?:number|no\\.?|#)?\\s*[:=-]?\\s*\\d{6,20}\\b") to "[REDACTED ACCOUNT]"
    )
    fun redact(text: String): String = rules.fold(text) { value, (regex, replacement) ->
        regex.replace(value, replacement)
    }

    /** Masks contact identifiers when the user enables the private-data network safeguard. */
    fun redactPrivateData(text: String): String {
        val withoutEmails = Regex("(?i)\\b[A-Z0-9._%+-]+@[A-Z0-9.-]+\\.[A-Z]{2,}\\b")
            .replace(text, "[REDACTED EMAIL]")
        return Regex("(?<![A-Za-z0-9])\\+?\\d[\\d ()-]{8,}\\d(?![A-Za-z0-9])")
            .replace(withoutEmails) { match ->
                if (match.value.count(Char::isDigit) >= 10) "[REDACTED PHONE]" else match.value
            }
    }
}

data class TimeRange(val startMillis: Long, val endMillis: Long) {
    init { require(startMillis <= endMillis) { "Time range start must not be after its end" } }
}

/**
 * Parses common date/time phrases using the supplied clock's timezone.
 * Day and week boundaries are local-calendar boundaries (DST-safe); endMillis is inclusive.
 */
object LocalTimeParser {
    private val weekdays = mapOf(
        "monday" to DayOfWeek.MONDAY, "tuesday" to DayOfWeek.TUESDAY,
        "wednesday" to DayOfWeek.WEDNESDAY, "thursday" to DayOfWeek.THURSDAY,
        "friday" to DayOfWeek.FRIDAY, "saturday" to DayOfWeek.SATURDAY,
        "sunday" to DayOfWeek.SUNDAY
    )
    private val durationPattern = Regex("^in (\\d{1,6}) (minutes?|hours?)$")
    private val pastHoursPattern = Regex("^(?:last|past) (\\d{1,4}) hours?$")
    private val pastMinutesPattern = Regex("^(?:last|past) (\\d{1,5}) minutes?$")
    private val pastDaysPattern = Regex("^(?:last|past) (\\d{1,5}) days?$")
    private val clockTimePattern = Regex("^(?:(today|tomorrow|tonight|yesterday)\\s+)?(?:at\\s+)?(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm)$")

    fun parse(value: String, clock: Clock = Clock.systemDefaultZone()): TimeRange {
        val phrase = value.trim().lowercase().replace(Regex("(\\d)(hours?|hrs?|minutes?|mins?|days?)\\b"), "$1 $2").replace(Regex("\\s+"), " ")
        require(phrase.isNotEmpty()) { "Time expression is empty" }
        Regex("^between (.+) and (.+)$").matchEntire(phrase)?.let { match ->
            val startText = match.groupValues[1].trim()
            val endText = match.groupValues[2].trim()
            val start = parse(if (startText.startsWith("today ") || startText.startsWith("tomorrow ")) startText else "today at " + startText, clock).startMillis
            var end = parse(if (endText.startsWith("today ") || endText.startsWith("tomorrow ")) endText else "today at " + endText, clock).startMillis
            if (end < start) end += Duration.ofDays(1).toMillis()
            return TimeRange(start, end)
        }
        val zone = clock.zone
        val now = ZonedDateTime.ofInstant(clock.instant(), zone)
        val today = now.toLocalDate()

        fun instantRange(start: Instant, end: Instant = start) =
            TimeRange(start.toEpochMilli(), end.toEpochMilli())
        fun day(date: LocalDate): TimeRange {
            val start = date.atStartOfDay(zone).toInstant()
            val end = date.plusDays(1).atStartOfDay(zone).toInstant().minusMillis(1)
            return instantRange(start, end)
        }
        fun localRange(date: LocalDate, start: LocalTime, end: LocalTime): TimeRange {
            val from = ZonedDateTime.of(date, start, zone).toInstant()
            val to = ZonedDateTime.of(date, end, zone).toInstant()
            return instantRange(from, to.minusMillis(1))
        }

        clockTimePattern.matchEntire(phrase)?.let { match ->
            val dateWord = match.groupValues[1]
            val hourValue = match.groupValues[2].toInt()
            val minuteValue = match.groupValues[3].ifBlank { "0" }.toInt()
            val meridiem = match.groupValues[4]
            require(hourValue in 1..12 && minuteValue in 0..59) { "Invalid clock time" }
            val hour24 = when {
                meridiem == "am" && hourValue == 12 -> 0
                meridiem == "pm" && hourValue != 12 -> hourValue + 12
                else -> hourValue
            }
            val time = LocalTime.of(hour24, minuteValue)
            val date = when (dateWord) {
                "tomorrow" -> today.plusDays(1)
                "yesterday" -> today.minusDays(1)
                "today", "tonight" -> today
                else -> if (time.isAfter(now.toLocalTime())) today else today.plusDays(1)
            }
            val instant = ZonedDateTime.of(date, time, zone).toInstant()
            return instantRange(instant)
        }

        when (phrase) {
            "today" -> return day(today)
            "yesterday" -> return day(today.minusDays(1))
            "tomorrow" -> return day(today.plusDays(1))
            "tonight" -> {
                val from = ZonedDateTime.of(today, LocalTime.of(18, 0), zone).toInstant()
                val to = ZonedDateTime.of(today.plusDays(1), LocalTime.of(6, 0), zone).toInstant()
                return instantRange(from, to.minusMillis(1))
            }
            "this morning" -> return localRange(today, LocalTime.of(6, 0), LocalTime.NOON)
            "yesterday morning" -> return localRange(today.minusDays(1), LocalTime.of(6, 0), LocalTime.NOON)
            "yesterday evening" -> return localRange(today.minusDays(1), LocalTime.of(18, 0), LocalTime.MAX)
            "last night" -> {
                val from = ZonedDateTime.of(today.minusDays(1), LocalTime.of(18, 0), zone).toInstant()
                val to = ZonedDateTime.of(today, LocalTime.of(6, 0), zone).toInstant()
                return instantRange(from, to.minusMillis(1))
            }
            "after lunch" -> return localRange(today, LocalTime.of(13, 0), LocalTime.of(17, 0))
            "last week" -> {
                val thisMonday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                val previousMonday = thisMonday.minusWeeks(1)
                val start = previousMonday.atStartOfDay(zone).toInstant()
                val end = thisMonday.atStartOfDay(zone).toInstant().minusMillis(1)
                return instantRange(start, end)
            }
            "this week" -> {
                val monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                return instantRange(monday.atStartOfDay(zone).toInstant(), clock.instant())
            }
            "last month" -> {
                val thisMonth = today.withDayOfMonth(1)
                val previousMonth = thisMonth.minusMonths(1)
                return instantRange(
                    previousMonth.atStartOfDay(zone).toInstant(),
                    thisMonth.atStartOfDay(zone).toInstant().minusMillis(1)
                )
            }
            "last year" -> {
                val thisYear = today.withDayOfYear(1)
                val previousYear = thisYear.minusYears(1)
                return instantRange(
                    previousYear.atStartOfDay(zone).toInstant(),
                    thisYear.atStartOfDay(zone).toInstant().minusMillis(1)
                )
            }
            "this month" -> {
                val monthStart = today.withDayOfMonth(1).atStartOfDay(zone).toInstant()
                return instantRange(monthStart, clock.instant())
            }
            "day before yesterday" -> return day(today.minusDays(2))
            "this afternoon" -> return localRange(today, LocalTime.of(13, 0), LocalTime.of(17, 0))
            "this evening" -> {
                val start = ZonedDateTime.of(today, LocalTime.of(18, 0), zone).toInstant()
                val end = today.plusDays(1).atStartOfDay(zone).toInstant().minusMillis(1)
                return instantRange(start, end)
            }
            "since evening" -> {
                val start = ZonedDateTime.of(today, LocalTime.of(18, 0), zone).toInstant()
                val now = clock.instant()
                return instantRange(if (start.isAfter(now)) now else start, now)
            }
            "since morning" -> {
                val start = ZonedDateTime.of(today, LocalTime.of(6, 0), zone).toInstant()
                return instantRange(start, clock.instant())
            }
            "since noon" -> {
                val start = ZonedDateTime.of(today, LocalTime.NOON, zone).toInstant()
                return instantRange(start, clock.instant())
            }
        }

        val weekdayPhrase = phrase.removePrefix("on ").trim()
        weekdays[weekdayPhrase]?.let { weekday ->
            val target = if (phrase.startsWith("on ")) {
                today.with(TemporalAdjusters.previousOrSame(weekday))
            } else {
                today.with(TemporalAdjusters.next(weekday))
            }
            return day(target)
        }
        durationPattern.matchEntire(phrase)?.let { match ->
            val amount = match.groupValues[1].toLong()
            val duration = if (match.groupValues[2].startsWith("hour")) Duration.ofHours(amount) else Duration.ofMinutes(amount)
            require(amount in 1..525600 && duration.toMinutes() <= 525600) { "Duration must be between 1 minute and 365 days" }
            val target = clock.instant().plus(duration)
            return instantRange(target)
        }
        if (phrase == "last hour" || phrase == "past hour") {
            val end = clock.instant()
            return instantRange(end.minus(Duration.ofHours(1)), end)
        }
        Regex("^(\\d{1,4})\\s+hours? ago$").matchEntire(phrase)?.let { match ->
            val hours = match.groupValues[1].toLong()
            require(hours in 1..8760) { "Hours must be between 1 and 8760" }
            val end = clock.instant()
            return instantRange(end.minus(Duration.ofHours(hours)), end)
        }
        Regex("^(\\d{1,5})\\s+minutes? ago$").matchEntire(phrase)?.let { match ->
            val minutes = match.groupValues[1].toLong()
            require(minutes in 1..525600) { "Minutes must be between 1 and 525600" }
            val end = clock.instant()
            return instantRange(end.minus(Duration.ofMinutes(minutes)), end)
        }
        pastHoursPattern.matchEntire(phrase)?.let { match ->
            val hours = match.groupValues[1].toLong()
            require(hours in 1..8760) { "Hours must be between 1 and 8760" }
            val end = clock.instant()
            return instantRange(end.minus(Duration.ofHours(hours)), end)
        }

        pastMinutesPattern.matchEntire(phrase)?.let { match ->
            val minutes = match.groupValues[1].toLong()
            require(minutes in 1..525600) { "Minutes must be between 1 and 525600" }
            val end = clock.instant()
            return instantRange(end.minus(Duration.ofMinutes(minutes)), end)
        }
        pastDaysPattern.matchEntire(phrase)?.let { match ->
            val days = match.groupValues[1].toLong()
            require(days in 1..3650) { "Days must be between 1 and 3650" }
            val end = clock.instant()
            return instantRange(end.minus(Duration.ofDays(days)), end)
        }
        try {
            val local = LocalDateTime.parse(value.trim(), DateTimeFormatter.ISO_LOCAL_DATE_TIME)
            val instant = local.atZone(zone).toInstant()
            return instantRange(instant)
        } catch (_: DateTimeParseException) {
            throw IllegalArgumentException("Unsupported time expression: $value")
        }
    }

    fun parseIsoLocalDateTime(value: String): LocalDateTime = try {
        LocalDateTime.parse(value.trim(), DateTimeFormatter.ISO_LOCAL_DATE_TIME)
    } catch (_: DateTimeParseException) {
        throw IllegalArgumentException("Use an explicit local date/time, e.g. 2026-12-24T18:30")
    }
}
