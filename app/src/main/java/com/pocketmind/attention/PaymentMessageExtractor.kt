package com.pocketmind.attention

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

data class PaymentMessageDetails(
    val dueAt: Long? = null,
    val amount: String = "",
    val paymentUrl: String = ""
)

/** Conservative extraction: dates require a due/pay-by context and URLs must be explicit. */
object PaymentMessageExtractor {
    private val numericDueDate = Regex(
        """(?:due(?: date)?|pay by|pay before|last date)\\s*[:\\-]?\\s*(\\d{1,2})[/-](\\d{1,2})(?:[/-](\\d{2,4}))?""",
        RegexOption.IGNORE_CASE
    )
    private val namedDueDate = Regex(
        """(?:due(?: date)?|pay by|pay before|last date)\\s*[:\\-]?\\s*(\\d{1,2})(?:st|nd|rd|th)?\\s+(jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|jun(?:e)?|jul(?:y)?|aug(?:ust)?|sep(?:tember)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)(?:\\s+(\\d{4}))?""",
        RegexOption.IGNORE_CASE
    )
    private val amountWithCurrency = Regex(
        """(?:₹|rs\\.?\\s*|inr\\s*)([0-9][0-9,]*(?:\\.[0-9]{1,2})?)""",
        RegexOption.IGNORE_CASE
    )
    private val explicitAmount = Regex(
        """(?:amount due|total due|payable amount)\\s*(?:is|of|:)?\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)""",
        RegexOption.IGNORE_CASE
    )
    private val url = Regex("""https?://[^\\s<>]+""", RegexOption.IGNORE_CASE)

    fun extract(message: String, receivedAt: Long): PaymentMessageDetails {
        val dueAt = extractDueDate(message, receivedAt)
        val amount = amountWithCurrency.find(message)?.let { match ->
            val prefix = message.substring(match.range.first, match.groups[1]!!.range.first)
            (prefix + match.groupValues[1]).trim()
        } ?: explicitAmount.find(message)?.groupValues?.get(1).orEmpty()
        val paymentUrl = url.find(message)?.value?.trimEnd('.', ',', ';', ')', ']', '}').orEmpty()
        return PaymentMessageDetails(dueAt, amount.take(40), paymentUrl.take(500))
    }

    private fun extractDueDate(message: String, receivedAt: Long): Long? {
        val zone = ZoneId.systemDefault()
        val messageDate = Instant.ofEpochMilli(receivedAt).atZone(zone).toLocalDate()
        val lower = message.lowercase(Locale.ROOT)
        val relative = when {
            Regex("""\\bday after tomorrow\\b""").containsMatchIn(lower) -> messageDate.plusDays(2)
            Regex("""\\btomorrow\\b""").containsMatchIn(lower) -> messageDate.plusDays(1)
            Regex("""\\btoday\\b""").containsMatchIn(lower) && Regex("""\\b(due|pay|payment)\\b""").containsMatchIn(lower) -> messageDate
            else -> null
        }
        if (relative != null) return relative.atStartOfDay(zone).toInstant().toEpochMilli()

        numericDueDate.find(message)?.let { match ->
            val day = match.groupValues[1].toIntOrNull() ?: return@let null
            val month = match.groupValues[2].toIntOrNull() ?: return@let null
            val rawYear = match.groupValues[3]
            val year = if (rawYear.isBlank()) messageDate.year else rawYear.toIntOrNull()?.let {
                if (it < 100) 2000 + it else it
            } ?: return@let null
            return@let runCatching {
                LocalDate.of(year, month, day).let { date ->
                    val resolved = if (rawYear.isBlank() && date.isBefore(messageDate.minusDays(30))) date.plusYears(1) else date
                    resolved.atStartOfDay(zone).toInstant().toEpochMilli()
                }
            }.getOrNull()
        }?.let { return it }

        namedDueDate.find(message)?.let { match ->
            val day = match.groupValues[1].toIntOrNull() ?: return@let null
            val monthText = match.groupValues[2].take(3).lowercase(Locale.ROOT)
            val month = listOf("jan","feb","mar","apr","may","jun","jul","aug","sep","oct","nov","dec").indexOf(monthText) + 1
            val rawYear = match.groupValues[3]
            val year = rawYear.toIntOrNull() ?: messageDate.year
            return@let runCatching {
                LocalDate.of(year, month, day).let { date ->
                    val resolved = if (rawYear.isBlank() && date.isBefore(messageDate.minusDays(30))) date.plusYears(1) else date
                    resolved.atStartOfDay(zone).toInstant().toEpochMilli()
                }
            }.getOrNull()
        }?.let { return it }
        return null
    }
}
