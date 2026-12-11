package com.pocketmind

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

enum class OfflineMatchStatus { NO_MATCH, BLOCKED, CLARIFY, READY }

data class OfflineMatchResult(
    val status: OfflineMatchStatus,
    val score: Int,
    val meaningfulMatches: Int,
    val matchedGroups: Set<String> = emptySet(),
    val category: String? = null,
    val source: String? = null,
    val sender: String? = null,
    val duration: String? = null,
    val callStatus: String? = null,
    val clarification: String? = null
)

/**
 * Small deterministic first gate for PocketMind's local-data requests.
 *
 * A match can only select a candidate. It never executes a database query or Android action.
 * Queries require three distinct semantic groups and the configured score threshold.
 */
class OfflineKeywordMatcher(indexJson: String) {
    private val index = JSONObject(indexJson)
    private val minimumMatches = index.optInt("minimum_meaningful_matches", 3)
    private val activationScore = index.optInt("activation_score", 80)
    private val pointsPerGroup = index.optInt("points_per_match", 30)

    fun match(rawText: String): OfflineMatchResult {
        if (rawText.isBlank() || rawText.length > 4000) return noMatch()
        val text = normalize(rawText)

        if (matchesAny(text, phrases("stop_phrases"))) {
            return OfflineMatchResult(OfflineMatchStatus.BLOCKED, 0, 0, clarification = null)
        }

        val groups = linkedSetOf<String>()
        val action = matchesAny(text, phrases("action_phrases"))
        if (action) groups += "ACTION"

        val categoryMatches = mutableListOf<String>()
        val dataTypes = index.optJSONObject("data_types") ?: JSONObject()
        val categoryKeys = dataTypes.keys()
        while (categoryKeys.hasNext()) {
            val key = categoryKeys.next()
            val values = stringList(dataTypes.optJSONArray(key))
            if (matchesAny(text, values)) categoryMatches += key
        }
        val category = categoryMatches.singleOrNull()
        if (categoryMatches.isNotEmpty()) groups += "DATA_TYPE"

        val source = findAlias(text, index.optJSONObject("source_aliases"))
        if (source != null) groups += "SOURCE"

        val sender = if (source == null) extractSender(text) else null
        if (sender != null) groups += "SENDER"

        val duration = findDuration(text)
        // A time expression only contributes when the sentence already identifies a PocketMind data type.
        if (duration != null && categoryMatches.isNotEmpty()) groups += "DURATION"

        val callStatus = findAlias(text, index.optJSONObject("call_status_aliases"))
        if (callStatus != null && categoryMatches.contains("CALLS")) groups += "CALL_STATUS"

        val score = (groups.size * pointsPerGroup).coerceAtMost(100)
        val resultBase = OfflineMatchResult(
            status = OfflineMatchStatus.NO_MATCH,
            score = score,
            meaningfulMatches = groups.size,
            matchedGroups = groups,
            category = category,
            source = source,
            sender = sender,
            duration = duration,
            callStatus = callStatus
        )

        if (!action) return resultBase
        if (categoryMatches.size > 1) {
            return resultBase.copy(status = OfflineMatchStatus.CLARIFY,
                clarification = index.optJSONObject("clarifications")?.optString("multiple_categories"))
        }

        // Generic "messages" is intentionally not mapped to a specific table.
        if (category == "GENERIC_MESSAGES") {
            return resultBase.copy(status = OfflineMatchStatus.CLARIFY,
                clarification = index.optJSONObject("clarifications")?.optString("message_source"))
        }

        // A source/app without a data type is not enough to start a query.
        if (category == null) return resultBase

        val hasMinimum = groups.size >= minimumMatches
        val hasScore = score >= activationScore

        // A two-part request can receive a clarification, but never executes a query.
        if (!hasMinimum || !hasScore) {
            val question = when (category) {
                "CALLS" -> index.optJSONObject("clarifications")?.optString("call_type_and_duration")
                else -> index.optJSONObject("clarifications")?.optString("duration")
            }
            return resultBase.copy(status = OfflineMatchStatus.CLARIFY, clarification = question)
        }

        // All query fields needed by the current category must be explicit.
        val missing = when (category) {
            "CALLS" -> when {
                callStatus == null -> index.optJSONObject("clarifications")?.optString("call_type")
                duration == null -> index.optJSONObject("clarifications")?.optString("duration")
                else -> null
            }
            "NOTIFICATIONS", "SMS" -> if (duration == null)
                index.optJSONObject("clarifications")?.optString("duration") else null
            "REMINDERS", "ALARMS", "TASKS", "CONTACTS" -> null
            else -> index.optJSONObject("clarifications")?.optString("message_source")
        }
        if (missing != null) {
            return resultBase.copy(status = OfflineMatchStatus.CLARIFY, clarification = missing)
        }

        return resultBase.copy(status = OfflineMatchStatus.READY)
    }

    private fun findDuration(text: String): String? {
        val phrases = phrases("duration_phrases")
        phrases.sortedByDescending { it.length }.firstOrNull { containsPhrase(text, it) }?.let { return it }
        val relative = Regex("\\b(?:last|past)\\s+\\d{1,5}\\s+(?:minutes?|mins?|hours?|hrs?|days?|weeks?)\\b")
        return relative.find(text)?.value
    }

    private fun extractSender(text: String): String? {
        val explicit = Regex("\\b(?:from|by|sender)\\s+([\\p{L}][\\p{L}\\p{N}'_-]*(?:\\s+[\\p{L}][\\p{L}\\p{N}'_-]*){0,2})\\b")
            .find(text)?.groupValues?.getOrNull(1)
        if (!explicit.isNullOrBlank() && explicit !in setOf("me", "my", "the", "another", "this")) return explicit

        // Supports natural phrasing such as "show Rahul messages" without requiring "from".
        val messageIndex = text.indexOf(" messages")
        if (messageIndex < 0) return null
        val prefix = text.substring(0, messageIndex).trim()
        val actionPhrase = phrases("action_phrases").sortedByDescending { it.length }
            .firstOrNull { prefix.startsWith("$it ") } ?: return null
        val candidate = prefix.removePrefix(actionPhrase).trim()
        if (candidate.isBlank() || candidate in setOf("my", "me", "all", "the", "our")) return null
        if (candidate.split(' ').size > 3) return null
        return candidate
    }

    private fun findAlias(text: String, aliases: JSONObject?): String? {
        if (aliases == null) return null
        val keys = aliases.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            if (matchesAny(text, stringList(aliases.optJSONArray(key)))) return key
        }
        return null
    }

    private fun phrases(key: String): List<String> = stringList(index.optJSONArray(key))

    private fun stringList(array: JSONArray?): List<String> {
        if (array == null) return emptyList()
        return (0 until array.length()).mapNotNull { array.optString(it).takeIf(String::isNotBlank) }
    }

    private fun matchesAny(text: String, values: List<String>): Boolean =
        values.any { containsPhrase(text, normalize(it)) }

    private fun containsPhrase(text: String, phrase: String): Boolean {
        if (phrase.isBlank()) return false
        val pattern = Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(phrase) + "(?![\\p{L}\\p{N}])")
        return pattern.containsMatchIn(text)
    }

    private fun normalize(value: String): String = value
        .lowercase(Locale.ROOT)
        .replace('’', '\'')
        .replace(Regex("[^\\p{L}\\p{N}' ]+"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()

    private fun noMatch() = OfflineMatchResult(OfflineMatchStatus.NO_MATCH, 0, 0)
}
