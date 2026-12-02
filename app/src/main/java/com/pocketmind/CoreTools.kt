package com.pocketmind

import java.math.BigDecimal
import java.math.MathContext
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

/** Deterministic arithmetic parser: deliberately does not use eval or a scripting engine. */
object Calculator {
    fun evaluate(expression: String): String {
        require(expression.length <= 256) { "Expression is too long" }
        val result = Parser(expression).parse()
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
                    take('+') -> value.add(term(), MathContext.DECIMAL64)
                    take('-') -> value.subtract(term(), MathContext.DECIMAL64)
                    else -> return value
                }
            }
        }
        private fun term(): BigDecimal {
            var value = factor()
            while (true) {
                spaces()
                value = when {
                    take('*') || take('×') -> value.multiply(factor(), MathContext.DECIMAL64)
                    take('/') || take('÷') -> {
                        val divisor = factor()
                        require(divisor.compareTo(BigDecimal.ZERO) != 0) { "Division by zero" }
                        value.divide(divisor, MathContext.DECIMAL64)
                    }
                    else -> return value
                }
            }
        }
        private fun factor(): BigDecimal {
            spaces()
            if (take('+')) return factor()
            if (take('-')) return factor().negate()
            if (take('(')) {
                val value = expression()
                spaces()
                require(take(')')) { "Missing closing parenthesis" }
                return value
            }
            val start = pos
            var dot = false
            while (pos < source.length) {
                val c = source[pos]
                if (c.isDigit()) pos++
                else if (c == '.' && !dot) { dot = true; pos++ }
                else break
            }
            require(pos > start && source.substring(start, pos) != ".") { "Expected a number at position $pos" }
            return source.substring(start, pos).toBigDecimal()
        }
        private fun spaces() { while (pos < source.length && source[pos].isWhitespace()) pos++ }
        private fun take(c: Char): Boolean {
            if (pos < source.length && source[pos] == c) { pos++; return true }
            return false
        }
    }
}

/** Redacts common secrets before persistence or model submission. */
object PrivacyRedactor {
    private val rules = listOf(
        Regex("(?i)\\b(?:otp|one[- ]time code|verification code)\\s*[:=-]?\\s*\\d{4,8}\\b") to "[REDACTED OTP]",
        Regex("\\b\\d{13,19}\\b") to "[REDACTED CARD/ACCOUNT]",
        Regex("(?i)\\b(?:account|acct)\\s*(?:number|no\\.?|#)?\\s*[:=-]?\\s*\\d{6,20}\\b") to "[REDACTED ACCOUNT]"
    )
    fun redact(text: String): String = rules.fold(text) { value, (regex, replacement) ->
        regex.replace(value, replacement)
    }
}

/** Only accepts explicit ISO local date/time; ambiguous natural language is never guessed. */
object LocalTimeParser {
    fun parseIsoLocalDateTime(value: String): LocalDateTime = try {
        LocalDateTime.parse(value.trim(), DateTimeFormatter.ISO_LOCAL_DATE_TIME)
    } catch (_: DateTimeParseException) {
        throw IllegalArgumentException("Use an explicit local date/time, e.g. 2026-12-24T18:30")
    }
}
