package com.pocketmind

import java.math.BigDecimal
import java.math.MathContext
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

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
            var value: BigDecimal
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
            spaces()
            while (take('%')) value = value.divide(BigDecimal("100"), mc)
            return value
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
}

/** Only accepts explicit ISO local date/time; ambiguous natural language is never guessed. */
object LocalTimeParser {
    fun parseIsoLocalDateTime(value: String): LocalDateTime = try {
        LocalDateTime.parse(value.trim(), DateTimeFormatter.ISO_LOCAL_DATE_TIME)
    } catch (_: DateTimeParseException) {
        throw IllegalArgumentException("Use an explicit local date/time, e.g. 2026-12-24T18:30")
    }
}
